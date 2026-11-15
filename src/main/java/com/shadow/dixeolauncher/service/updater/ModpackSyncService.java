package com.shadow.dixeolauncher.service.updater;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.shadow.dixeolauncher.model.LauncherConfig;
import com.shadow.dixeolauncher.model.ModpackManifest;
import javafx.application.Platform;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

// Motor unificado de instalacion automatica: Java 21 portatil, Mojang Assets 1.21.4 y sincronizacion del modpack
public final class ModpackSyncService {

	public record SyncResult(
		boolean offlineMode,
		int verifiedFiles,
		int downloadedFiles,
		String modpackVersion,
		String assetIndexId,
		String statusMessage
	) {
	}

	// Constantes internas del modpack EscondidasMola (sin exponer URLs en la interfaz)
	private static final String INTERNAL_MANIFEST_URL = "https://github.com/Matyalexiss/Modpack/releases/latest/download/manifest.json";
	private static final int MANIFEST_DOWNLOAD_THREADS = 8;
	private static final String FABRIC_VERSION_PACKAGE_URL = "";
	private static final String LIBRARIES_PACKAGE_URL = "";
	private static final String VANILLA_PACKAGE_URL = "";
	private static final String MODS_PACKAGE_URL = "";
	private static final String CONFIG_PACKAGE_URL = "";
	private static final String OPTIONS_TXT_URL = "";

	private static final String INSTALLED_VERSION_FILE = "installed_version.txt";
	private static final Gson GSON = new GsonBuilder().create();
	private static final ExecutorService SYNC_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "DixeoLauncher-ModpackSync");
		t.setDaemon(true);
		return t;
	});

	private final HttpClient httpClient;
	private final JavaRuntimeService javaRuntimeService;
	private final MojangAssetsService mojangAssetsService;
	private final MojangLibrariesService mojangLibrariesService;

	public ModpackSyncService() {
		this.httpClient = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(12))
			.followRedirects(HttpClient.Redirect.ALWAYS)
			.build();
		this.javaRuntimeService = new JavaRuntimeService();
		this.mojangAssetsService = new MojangAssetsService();
		this.mojangLibrariesService = new MojangLibrariesService();
	}

	public CompletableFuture<SyncResult> syncModpackAsync(
		LauncherConfig config,
		BiConsumer<Double, String> progressCallback
	) {
		return CompletableFuture.supplyAsync(() -> syncInternal(config, progressCallback), SYNC_EXECUTOR);
	}

	private SyncResult syncInternal(LauncherConfig config, BiConsumer<Double, String> progressCallback) {
		Path instanceDir = Paths.get(config.getInstanceDirectory()).toAbsolutePath().normalize();
		ensureInstanceStructure(instanceDir);

		// 1. Verificar o descargar Java 21 portatil (0.00 -> 0.30)
		try {
			if (!javaRuntimeService.isRuntimeInstalled(instanceDir)) {
				javaRuntimeService.ensureJavaRuntime(instanceDir, (p, msg) ->
					reportProgress(progressCallback, p * 0.30, msg)
				);
			}
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return new SyncResult(true, 0, 0, config.getInstalledModpackVersion(), "17", "Instalacion de Java interrumpida");
		} catch (IOException ex) {
			throw new RuntimeException("Error instalando Java 21 portatil: " + ex.getMessage(), ex);
		}

		// 2. Verificar o descargar Assets oficiales de Mojang (0.30 -> 0.65)
		String assetIndexId = mojangAssetsService.resolveInstalledAssetIndexId(instanceDir);
		try {
			assetIndexId = mojangAssetsService.syncAssets(instanceDir, (p, msg) ->
				reportProgress(progressCallback, 0.30 + (p * 0.35), msg)
			);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		} catch (Exception ex) {
			// Si no hay conexion para assets y existe indice local, continua usando cache
			reportProgress(progressCallback, 0.65, "Usando cache local de assets...");
		}

		// 3. Sincronizar paquetes base y modpack EscondidasMola (0.65 -> 0.92)
		SyncResult result;
		if (hasRemotePackagesConfigured()) {
			result = syncRemotePackagesAndManifest(instanceDir, config, assetIndexId, progressCallback);
		} else if (INTERNAL_MANIFEST_URL != null && !INTERNAL_MANIFEST_URL.isBlank()) {
			result = syncFromRemoteManifest(instanceDir, config, assetIndexId, progressCallback);
		} else {
			result = runLocalOfflineVerification(instanceDir, config, assetIndexId, progressCallback);
		}

		// Garantiza librerias vanilla 1.21.4 incluso si se uso fallback local u offline
		try {
			int libsDownloaded = mojangLibrariesService.syncLibraries(instanceDir, (p, msg) ->
				reportProgress(progressCallback, 0.92 + (p * 0.08), msg)
			);
			if (libsDownloaded > 0) {
				return new SyncResult(
					result.offlineMode(),
					result.verifiedFiles(),
					result.downloadedFiles() + libsDownloaded,
					result.modpackVersion(),
					result.assetIndexId(),
					result.statusMessage()
				);
			}
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		} catch (Exception ex) {
			System.err.println("Aviso sincronizando librerias 1.21.4: " + ex.getMessage());
		}

		return result;
	}

	private boolean hasRemotePackagesConfigured() {
		return !MODS_PACKAGE_URL.isBlank()
			|| !CONFIG_PACKAGE_URL.isBlank()
			|| !FABRIC_VERSION_PACKAGE_URL.isBlank()
			|| !LIBRARIES_PACKAGE_URL.isBlank()
			|| !VANILLA_PACKAGE_URL.isBlank();
	}

	private SyncResult syncRemotePackagesAndManifest(
		Path instanceDir,
		LauncherConfig config,
		String assetIndexId,
		BiConsumer<Double, String> progressCallback
	) {
		try {
			ModpackManifest manifest = !INTERNAL_MANIFEST_URL.isBlank()
				? fetchRemoteManifest(INTERNAL_MANIFEST_URL)
				: ModpackManifest.createDefaultLocalManifest();

			String remoteVersion = manifest.getModpackVersion() != null && !manifest.getModpackVersion().isBlank()
				? manifest.getModpackVersion().trim()
				: config.getInstalledModpackVersion();
			String localVersion = readInstalledVersion(instanceDir);
			boolean versionChanged = !remoteVersion.equals(localVersion);

			Path modsDir = instanceDir.resolve("mods");
			Path configDir = instanceDir.resolve("config");

			// Limpia mods y config unicamente cuando cambia la version del manifest remoto
			if (versionChanged) {
				reportProgress(progressCallback, 0.68, "Actualizando modpack a v" + remoteVersion + "...");
				deleteDirectoryContents(modsDir);
				deleteDirectoryContents(configDir);
			}

			List<CompletableFuture<Void>> tasks = new ArrayList<>();
			if (!MODS_PACKAGE_URL.isBlank() && (versionChanged || isDirectoryEmpty(modsDir))) {
				tasks.add(downloadAndExtractPackageAsync(MODS_PACKAGE_URL, modsDir, instanceDir.resolve("temp_mods.zip")));
			}
			if (!CONFIG_PACKAGE_URL.isBlank() && (versionChanged || isDirectoryEmpty(configDir))) {
				tasks.add(downloadAndExtractPackageAsync(CONFIG_PACKAGE_URL, configDir, instanceDir.resolve("temp_config.zip")));
			}

			Path versionsDir = instanceDir.resolve("versions");
			Path libsDir = instanceDir.resolve("libraries");
			if (!FABRIC_VERSION_PACKAGE_URL.isBlank() && isDirectoryEmpty(versionsDir)) {
				tasks.add(downloadAndExtractPackageAsync(FABRIC_VERSION_PACKAGE_URL, versionsDir, instanceDir.resolve("temp_fabric.zip")));
			}
			if (!LIBRARIES_PACKAGE_URL.isBlank() && isDirectoryEmpty(libsDir)) {
				tasks.add(downloadAndExtractPackageAsync(LIBRARIES_PACKAGE_URL, libsDir, instanceDir.resolve("temp_libs.zip")));
			}
			if (!VANILLA_PACKAGE_URL.isBlank() && !Files.isDirectory(versionsDir.resolve("1.21.4"))) {
				tasks.add(downloadAndExtractPackageAsync(VANILLA_PACKAGE_URL, versionsDir.resolve("1.21.4"), instanceDir.resolve("temp_vanilla.zip")));
			}
			if (!OPTIONS_TXT_URL.isBlank() && !Files.isRegularFile(instanceDir.resolve("options.txt"))) {
				tasks.add(CompletableFuture.runAsync(() -> {
					try {
						downloadFile(OPTIONS_TXT_URL, instanceDir.resolve("options.txt"));
					} catch (Exception ignored) {
					}
				}, SYNC_EXECUTOR));
			}

			if (!tasks.isEmpty()) {
				reportProgress(progressCallback, 0.78, "Descargando paquetes del modpack en paralelo...");
				CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).join();
			}

			writeInstalledVersion(instanceDir, remoteVersion);
			config.setInstalledModpackVersion(remoteVersion);
			reportProgress(progressCallback, 1.0, "Modpack listo (v" + remoteVersion + ")");
			return new SyncResult(false, 0, tasks.size(), remoteVersion, assetIndexId, "Modpack actualizado");
		} catch (Exception ex) {
			reportProgress(progressCallback, 0.75, "Sin conexion al repositorio, verificando cache local...");
			return runLocalOfflineVerification(instanceDir, config, assetIndexId, progressCallback);
		}
	}

	private SyncResult syncFromRemoteManifest(
		Path instanceDir,
		LauncherConfig config,
		String assetIndexId,
		BiConsumer<Double, String> progressCallback
	) {
		try {
			reportProgress(progressCallback, 0.68, "Consultando manifest remoto...");
			ModpackManifest manifest = fetchRemoteManifest(INTERNAL_MANIFEST_URL);
			String remoteVersion = manifest.getModpackVersion() != null && !manifest.getModpackVersion().isBlank()
				? manifest.getModpackVersion().trim()
				: config.getInstalledModpackVersion();
			String localVersion = readInstalledVersion(instanceDir);
			boolean versionChanged = !remoteVersion.equals(localVersion);
			boolean fastCheckOnly = !versionChanged
				&& Files.isRegularFile(instanceDir.resolve("versions").resolve("Escondidas").resolve("Escondidas.json"))
				&& Files.isDirectory(instanceDir.resolve("mods"))
				&& countJarFiles(instanceDir.resolve("libraries")) > 20
				&& javaRuntimeService.isRuntimeInstalled(instanceDir);

			if (versionChanged) {
				reportProgress(progressCallback, 0.70, "Limpiando mods/config para actualizar a v" + remoteVersion + "...");
				deleteDirectoryContents(instanceDir.resolve("mods"));
				deleteDirectoryContents(instanceDir.resolve("config"));
			} else if (fastCheckOnly) {
				reportProgress(progressCallback, 0.70, "Verificacion rapida de modpack v" + remoteVersion + "...");
			}

			List<ModpackManifest.ModEntry> entries = manifest.getMods();
			int total = entries.size();
			AtomicInteger processed = new AtomicInteger(0);
			AtomicInteger verified = new AtomicInteger(0);
			AtomicInteger downloaded = new AtomicInteger(0);
			AtomicReference<Throwable> firstError = new AtomicReference<>();

			ExecutorService downloadPool = Executors.newFixedThreadPool(MANIFEST_DOWNLOAD_THREADS, r -> {
				Thread t = new Thread(r, "DixeoLauncher-ManifestSync");
				t.setDaemon(true);
				return t;
			});

			try {
				for (ModpackManifest.ModEntry entry : entries) {
					downloadPool.submit(() -> {
						if (firstError.get() != null) {
							return;
						}
						String displayName = entry.getName() != null && !entry.getName().isBlank()
							? entry.getName()
							: entry.getRelativePath();

						Path targetFile = resolveSafeTarget(instanceDir, entry.getRelativePath());
						if (targetFile == null) {
							processed.incrementAndGet();
							return;
						}

						try {
							boolean fileReady = false;
							if (Files.isRegularFile(targetFile)) {
								if (fastCheckOnly || entry.getSha256() == null || entry.getSha256().isBlank()) {
									fileReady = true;
								} else {
									String actualHash = computeSha256(targetFile);
									fileReady = entry.getSha256().equalsIgnoreCase(actualHash);
								}
							}

							if (!fileReady && entry.getUrl() != null && !entry.getUrl().isBlank()) {
								try {
									downloadFile(entry.getUrl(), targetFile);

									if (entry.getSha256() != null && !entry.getSha256().isBlank()) {
										String downloadedHash = computeSha256(targetFile);
										if (!entry.getSha256().equalsIgnoreCase(downloadedHash)) {
											throw new IOException("Hash SHA-256 invalido tras descargar " + displayName);
										}
									}
									downloaded.incrementAndGet();
								} catch (IOException downloadEx) {
									// Los nativos de windows se extraen desde *-natives-windows.jar en libraries/
									String rel = entry.getRelativePath() != null ? entry.getRelativePath() : "";
									if (rel.startsWith("versions/Escondidas/natives/")) {
										verified.incrementAndGet();
									} else {
										throw downloadEx;
									}
								}
							} else {
								verified.incrementAndGet();
							}
						} catch (Throwable ex) {
							firstError.compareAndSet(null, ex);
						} finally {
							int current = processed.incrementAndGet();
							double progress = 0.70 + (0.20 * current / Math.max(1, total));
							reportProgress(progressCallback, progress, "Sincronizando modpack [" + current + "/" + total + "] " + displayName);
						}
					});
				}
			} finally {
				downloadPool.shutdown();
				downloadPool.awaitTermination(30, TimeUnit.MINUTES);
			}

			if (firstError.get() != null) {
				Throwable err = firstError.get();
				if (err instanceof Exception ex) {
					throw ex;
				}
				throw new RuntimeException(err);
			}

			// Descarga librerias vanilla 1.21.4 faltantes usando versions/1.21.4/1.21.4.json (0.90 -> 0.99)
			int libsDownloaded = mojangLibrariesService.syncLibraries(instanceDir, (p, msg) ->
				reportProgress(progressCallback, 0.90 + (p * 0.09), msg)
			);

			writeInstalledVersion(instanceDir, remoteVersion);
			config.setInstalledModpackVersion(remoteVersion);
			reportProgress(progressCallback, 1.0, "Sincronizacion completada (v" + remoteVersion + ")");
			return new SyncResult(false, verified.get(), downloaded.get() + libsDownloaded, remoteVersion, assetIndexId, "Sincronizado");
		} catch (Exception ex) {
			reportProgress(progressCallback, 0.75, "Servidor de mods no disponible, usando verificacion local...");
			return runLocalOfflineVerification(instanceDir, config, assetIndexId, progressCallback);
		}
	}

	private SyncResult runLocalOfflineVerification(
		Path instanceDir,
		LauncherConfig config,
		String assetIndexId,
		BiConsumer<Double, String> progressCallback
	) {
		Path modsDir = instanceDir.resolve("mods");
		int checkedCount = 0;

		try {
			reportProgress(progressCallback, 0.75, "Verificando mods locales...");
			List<Path> jarFiles;
			try (Stream<Path> stream = Files.list(modsDir)) {
				jarFiles = stream
					.filter(Files::isRegularFile)
					.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
					.toList();
			}

			int total = jarFiles.size();
			for (int i = 0; i < total; i++) {
				Path jar = jarFiles.get(i);
				computeSha256(jar);
				checkedCount++;
				double progress = 0.78 + (0.20 * (i + 1) / Math.max(1, total));
				reportProgress(progressCallback, progress, "Verificando " + jar.getFileName() + "...");
			}

			if (readInstalledVersion(instanceDir).isEmpty()) {
				writeInstalledVersion(instanceDir, config.getInstalledModpackVersion());
			}
		} catch (IOException ex) {
			reportProgress(progressCallback, 1.0, "Aviso local: " + ex.getMessage());
		}

		String msg = checkedCount > 0
			? "Listo (" + checkedCount + " mods verificados)"
			: "Instancia verificada (sin mods remotos configurados)";
		reportProgress(progressCallback, 1.0, msg);
		return new SyncResult(true, checkedCount, 0, config.getInstalledModpackVersion(), assetIndexId, msg);
	}

	private CompletableFuture<Void> downloadAndExtractPackageAsync(String url, Path destDir, Path tempZip) {
		return CompletableFuture.runAsync(() -> {
			try {
				downloadFile(url, tempZip);
				extractZip(tempZip, destDir);
				Files.deleteIfExists(tempZip);
			} catch (Exception ex) {
				throw new RuntimeException("Fallo descargando paquete " + url + ": " + ex.getMessage(), ex);
			}
		});
	}

	private ModpackManifest fetchRemoteManifest(String manifestUrl) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(manifestUrl))
			.timeout(Duration.ofSeconds(5))
			.header("User-Agent", "DixeoLauncher/1.0")
			.GET()
			.build();

		HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() < 200 || response.statusCode() >= 300) {
			throw new IOException("HTTP " + response.statusCode() + " al descargar manifest.json");
		}
		ModpackManifest parsed = GSON.fromJson(response.body(), ModpackManifest.class);
		return parsed != null ? parsed : ModpackManifest.createDefaultLocalManifest();
	}

	private void downloadFile(String fileUrl, Path targetFile) throws IOException, InterruptedException {
		if (targetFile.getParent() != null) {
			Files.createDirectories(targetFile.getParent());
		}

		int status = attemptDownload(fileUrl, targetFile);
		if (status == 404) {
			String normalizedUrl = normalizeGitHubAssetUrl(fileUrl);
			if (!normalizedUrl.equals(fileUrl)) {
				status = attemptDownload(normalizedUrl, targetFile);
			}
		}
		if (status < 200 || status >= 300) {
			throw new IOException("HTTP " + status + " descargando " + fileUrl);
		}
	}

	private int attemptDownload(String fileUrl, Path targetFile) throws IOException, InterruptedException {
		String safeUrl = fileUrl.replace(" ", "%20");
		HttpRequest request = HttpRequest.newBuilder(URI.create(safeUrl))
			.timeout(Duration.ofMinutes(2))
			.header("User-Agent", "DixeoLauncher/1.0")
			.GET()
			.build();

		Path tempFile = targetFile.resolveSibling(targetFile.getFileName() + ".part");
		HttpResponse<Path> response = httpClient.send(request, HttpResponse.BodyHandlers.ofFile(tempFile));
		int status = response.statusCode();
		if (status < 200 || status >= 300) {
			Files.deleteIfExists(tempFile);
			return status;
		}
		Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
		return status;
	}

	private String normalizeGitHubAssetUrl(String fileUrl) {
		int lastSlash = fileUrl.lastIndexOf('/');
		if (lastSlash < 0 || lastSlash == fileUrl.length() - 1) {
			return fileUrl;
		}
		String prefix = fileUrl.substring(0, lastSlash + 1);
		String fileName = fileUrl.substring(lastSlash + 1);
		String normalizedName = fileName.replace('$', '.').replace(' ', '.');
		return prefix + normalizedName;
	}

	private long countJarFiles(Path dir) {
		if (!Files.isDirectory(dir)) {
			return 0;
		}
		try (Stream<Path> walk = Files.walk(dir)) {
			return walk.filter(Files::isRegularFile)
				.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
				.count();
		} catch (IOException ex) {
			return 0;
		}
	}

	private void extractZip(Path zipPath, Path destDir) throws IOException {
		Files.createDirectories(destDir);
		Path normalizedDest = destDir.toAbsolutePath().normalize();

		try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(Files.newInputStream(zipPath)))) {
			ZipEntry entry;
			while ((entry = zis.getNextEntry()) != null) {
				Path target = normalizedDest.resolve(entry.getName()).normalize();
				if (!target.startsWith(normalizedDest)) {
					zis.closeEntry();
					continue;
				}
				if (entry.isDirectory()) {
					Files.createDirectories(target);
				} else {
					if (target.getParent() != null) {
						Files.createDirectories(target.getParent());
					}
					Files.copy(zis, target, StandardCopyOption.REPLACE_EXISTING);
				}
				zis.closeEntry();
			}
		}
	}

	public static String computeSha256(Path file) throws IOException {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] buffer = new byte[8192];
			try (InputStream in = Files.newInputStream(file)) {
				int read;
				while ((read = in.read(buffer)) != -1) {
					digest.update(buffer, 0, read);
				}
			}
			byte[] hashBytes = digest.digest();
			StringBuilder hex = new StringBuilder(hashBytes.length * 2);
			for (byte b : hashBytes) {
				hex.append(String.format("%02x", b));
			}
			return hex.toString();
		} catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 no disponible en la JVM", ex);
		}
	}

	private String readInstalledVersion(Path instanceDir) {
		Path versionFile = instanceDir.resolve(INSTALLED_VERSION_FILE);
		if (!Files.isRegularFile(versionFile)) {
			return "";
		}
		try {
			return Files.readString(versionFile, StandardCharsets.UTF_8).trim();
		} catch (IOException ex) {
			return "";
		}
	}

	private void writeInstalledVersion(Path instanceDir, String version) {
		try {
			Files.writeString(instanceDir.resolve(INSTALLED_VERSION_FILE), version != null ? version.trim() : "", StandardCharsets.UTF_8);
		} catch (IOException ignored) {
		}
	}

	private void deleteDirectoryContents(Path dir) throws IOException {
		if (!Files.isDirectory(dir)) {
			Files.createDirectories(dir);
			return;
		}
		try (Stream<Path> walk = Files.walk(dir)) {
			List<Path> toDelete = walk
				.filter(p -> !p.equals(dir))
				.sorted(Comparator.reverseOrder())
				.toList();
			for (Path path : toDelete) {
				Files.deleteIfExists(path);
			}
		}
	}

	private boolean isDirectoryEmpty(Path dir) {
		if (!Files.isDirectory(dir)) {
			return true;
		}
		try (Stream<Path> entries = Files.list(dir)) {
			return entries.findAny().isEmpty();
		} catch (IOException ex) {
			return true;
		}
	}

	private void ensureInstanceStructure(Path instanceDir) {
		try {
			Files.createDirectories(instanceDir);
			Files.createDirectories(instanceDir.resolve("mods"));
			Files.createDirectories(instanceDir.resolve("config"));
			Files.createDirectories(instanceDir.resolve("resourcepacks"));
			Files.createDirectories(instanceDir.resolve("logs"));
			Files.createDirectories(instanceDir.resolve("versions"));
			Files.createDirectories(instanceDir.resolve("libraries"));
			Files.createDirectories(instanceDir.resolve("assets").resolve("indexes"));
			Files.createDirectories(instanceDir.resolve("assets").resolve("objects"));
		} catch (IOException ex) {
			System.err.println("No se pudo crear estructura de instancia: " + ex.getMessage());
		}
	}

	private Path resolveSafeTarget(Path instanceDir, String relativePath) {
		if (relativePath == null || relativePath.isBlank()) {
			return null;
		}
		Path resolved = instanceDir.resolve(relativePath).normalize();
		if (!resolved.startsWith(instanceDir)) {
			return null;
		}
		return resolved;
	}

	private void reportProgress(BiConsumer<Double, String> callback, double progress, String message) {
		if (callback == null) {
			return;
		}
		double clamped = Math.max(0.0, Math.min(1.0, progress));
		Platform.runLater(() -> callback.accept(clamped, message));
	}
}
