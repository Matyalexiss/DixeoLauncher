package com.shadow.dixeolauncher.service.updater;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import javafx.application.Platform;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

// Descarga e instala automaticamente Minecraft 1.21.4 (JSON + client.jar + librerias) y Fabric Loader 0.16.x
public final class MojangLibrariesService {

	public static final String MINECRAFT_VERSION = "1.21.4";
	public static final String DEFAULT_FABRIC_LOADER_VERSION = "0.18.4";
	public static final String PREFERRED_VERSION_ID = "Escondidas";
	public static final String FABRIC_MAIN_CLASS = "net.fabricmc.loader.impl.launch.knot.KnotClient";
	public static final int PARALLEL_THREADS = 12;

	private static final String VERSION_MANIFEST_V2_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
	private static final String FABRIC_META_LOADERS_URL = "https://meta.fabricmc.net/v2/versions/loader/" + MINECRAFT_VERSION;
	private static final String LIBRARIES_URL_PREFIX = "https://libraries.minecraft.net/";
	private static final String MAVEN_CENTRAL_URL_PREFIX = "https://repo1.maven.org/maven2/";

	private record LibraryDownloadTask(String name, String url, Path targetPath) {
	}

	private final HttpClient httpClient;

	public MojangLibrariesService() {
		this.httpClient = HttpClient.newBuilder()
			.version(HttpClient.Version.HTTP_1_1)
			.connectTimeout(Duration.ofSeconds(15))
			.followRedirects(HttpClient.Redirect.ALWAYS)
			.build();
	}

	public int syncLibraries(Path instanceDir, BiConsumer<Double, String> progressCallback)
		throws IOException, InterruptedException {
		Path versionsDir = instanceDir.resolve("versions");
		Path librariesDir = instanceDir.resolve("libraries");
		Files.createDirectories(versionsDir);
		Files.createDirectories(librariesDir);

		// 1. Asegurar versions/1.21.4/1.21.4.json y versions/1.21.4/1.21.4.jar desde piston-meta.mojang.com
		report(progressCallback, 0.05, "Verificando Minecraft " + MINECRAFT_VERSION + "...");
		Path vanillaJson = ensureVanillaVersionJson(versionsDir);
		JsonObject vanillaRoot = JsonParser.parseString(Files.readString(vanillaJson, StandardCharsets.UTF_8)).getAsJsonObject();

		int downloadedCount = 0;
		if (ensureVanillaClientJar(versionsDir, vanillaRoot)) {
			downloadedCount++;
		}

		// 2. Asegurar perfil Fabric Loader 0.16.x para 1.21.4 desde meta.fabricmc.net
		report(progressCallback, 0.15, "Verificando Fabric Loader " + MINECRAFT_VERSION + "...");
		Path fabricJson = ensureFabricVersionJson(versionsDir);
		JsonObject fabricRoot = JsonParser.parseString(Files.readString(fabricJson, StandardCharsets.UTF_8)).getAsJsonObject();

		// 3. Recolectar librerias faltantes tanto de 1.21.4.json como de Fabric JSON
		Map<String, LibraryDownloadTask> missingByPath = new LinkedHashMap<>();
		if (vanillaRoot.has("libraries") && vanillaRoot.get("libraries").isJsonArray()) {
			collectMissingLibraries(vanillaRoot.getAsJsonArray("libraries"), librariesDir, LIBRARIES_URL_PREFIX, missingByPath);
		}
		if (fabricRoot.has("libraries") && fabricRoot.get("libraries").isJsonArray()) {
			collectMissingLibraries(fabricRoot.getAsJsonArray("libraries"), librariesDir, "https://maven.fabricmc.net/", missingByPath);
		}

		if (missingByPath.isEmpty()) {
			report(progressCallback, 1.0, "Librerias 1.21.4 + Fabric verificadas.");
			return downloadedCount;
		}

		List<LibraryDownloadTask> missingTasks = new ArrayList<>(missingByPath.values());
		int total = missingTasks.size();
		AtomicInteger completed = new AtomicInteger(0);
		AtomicInteger downloaded = new AtomicInteger(downloadedCount);
		AtomicReference<IOException> firstError = new AtomicReference<>();

		ExecutorService pool = Executors.newFixedThreadPool(PARALLEL_THREADS, r -> {
			Thread t = new Thread(r, "DixeoLauncher-MojangLibs");
			t.setDaemon(true);
			return t;
		});

		try {
			for (LibraryDownloadTask task : missingTasks) {
				pool.submit(() -> {
					if (firstError.get() != null) {
						return;
					}
					try {
						downloadWithFallback(task.url(), task.targetPath());
						downloaded.incrementAndGet();
					} catch (IOException ex) {
						firstError.compareAndSet(null, ex);
					} catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
					} finally {
						int current = completed.incrementAndGet();
						double pct = 0.20 + (0.80 * current / total);
						report(progressCallback, pct, "Descargando librerias [" + current + "/" + total + "]");
					}
				});
			}
		} finally {
			pool.shutdown();
			pool.awaitTermination(20, TimeUnit.MINUTES);
		}

		if (firstError.get() != null) {
			throw firstError.get();
		}

		report(progressCallback, 1.0, "Librerias 1.21.4 + Fabric instaladas.");
		return downloaded.get();
	}

	private Path ensureVanillaVersionJson(Path versionsDir) throws IOException, InterruptedException {
		Path vanillaDir = versionsDir.resolve(MINECRAFT_VERSION);
		Path vanillaJson = vanillaDir.resolve(MINECRAFT_VERSION + ".json");
		if (isValidJsonFile(vanillaJson)) {
			return vanillaJson;
		}

		Files.createDirectories(vanillaDir);
		String manifestText = fetchString(VERSION_MANIFEST_V2_URL);
		JsonObject manifest = JsonParser.parseString(manifestText).getAsJsonObject();
		JsonArray versions = manifest.getAsJsonArray("versions");
		String versionUrl = null;
		for (JsonElement el : versions) {
			if (!el.isJsonObject()) continue;
			JsonObject v = el.getAsJsonObject();
			if (v.has("id") && MINECRAFT_VERSION.equals(v.get("id").getAsString())) {
				versionUrl = v.get("url").getAsString();
				break;
			}
		}
		if (versionUrl == null || versionUrl.isBlank()) {
			throw new IOException("No se encontro Minecraft " + MINECRAFT_VERSION + " en piston-meta.mojang.com");
		}

		downloadFileAtomic(versionUrl, vanillaJson);
		return vanillaJson;
	}

	private boolean ensureVanillaClientJar(Path versionsDir, JsonObject vanillaRoot) throws IOException, InterruptedException {
		Path vanillaJar = versionsDir.resolve(MINECRAFT_VERSION).resolve(MINECRAFT_VERSION + ".jar");
		if (isValidNonEmptyFile(vanillaJar)) {
			return false;
		}
		if (!vanillaRoot.has("downloads") || !vanillaRoot.getAsJsonObject("downloads").has("client")) {
			throw new IOException("1.21.4.json no contiene downloads.client.url");
		}
		String clientUrl = vanillaRoot.getAsJsonObject("downloads").getAsJsonObject("client").get("url").getAsString();
		downloadFileAtomic(clientUrl, vanillaJar);
		return true;
	}

	private Path ensureFabricVersionJson(Path versionsDir) throws IOException, InterruptedException {
		Path escondidasDir = versionsDir.resolve(PREFERRED_VERSION_ID);
		Path escondidasJson = escondidasDir.resolve(PREFERRED_VERSION_ID + ".json");
		if (isValidJsonFile(escondidasJson)) {
			String content = Files.readString(escondidasJson, StandardCharsets.UTF_8);
			if (content.contains(FABRIC_MAIN_CLASS)) {
				return escondidasJson;
			}
		}

		Path existing = findExistingFabricJson(versionsDir);
		if (existing != null) {
			return existing;
		}

		Files.createDirectories(escondidasDir);
		String profileUrl = "https://meta.fabricmc.net/v2/versions/loader/"
			+ MINECRAFT_VERSION + "/" + DEFAULT_FABRIC_LOADER_VERSION + "/profile/json";
		downloadFileAtomic(profileUrl, escondidasJson);
		return escondidasJson;
	}

	private Path findExistingFabricJson(Path versionsDir) {
		if (!Files.isDirectory(versionsDir)) {
			return null;
		}
		try (Stream<Path> dirs = Files.list(versionsDir)) {
			for (Path dir : dirs.filter(Files::isDirectory).toList()) {
				Path json = dir.resolve(dir.getFileName() + ".json");
				if (isValidJsonFile(json)) {
					String content = Files.readString(json, StandardCharsets.UTF_8);
					if (content.contains(FABRIC_MAIN_CLASS)) {
						return json;
					}
				}
			}
		} catch (IOException ignored) {
		}
		return null;
	}

	private String resolveFabricLoaderVersion() {
		try {
			String body = fetchString(FABRIC_META_LOADERS_URL);
			JsonArray arr = JsonParser.parseString(body).getAsJsonArray();
			String fallbackFirst = null;
			for (JsonElement el : arr) {
				if (!el.isJsonObject()) continue;
				JsonObject obj = el.getAsJsonObject();
				if (!obj.has("loader") || !obj.get("loader").isJsonObject()) continue;
				JsonObject loader = obj.getAsJsonObject("loader");
				String ver = loader.has("version") ? loader.get("version").getAsString() : "";
				if (ver.isBlank()) continue;
				if (fallbackFirst == null) {
					fallbackFirst = ver;
				}
				if (ver.startsWith("0.16.")) {
					return ver;
				}
			}
			if (fallbackFirst != null) {
				return fallbackFirst;
			}
		} catch (Exception ignored) {
		}
		return DEFAULT_FABRIC_LOADER_VERSION;
	}

	private void collectMissingLibraries(
		JsonArray librariesArray,
		Path librariesDir,
		String defaultRepoUrl,
		Map<String, LibraryDownloadTask> missingByPath
	) {
		for (JsonElement element : librariesArray) {
			if (!element.isJsonObject()) {
				continue;
			}
			JsonObject libObj = element.getAsJsonObject();
			if (!isAllowedOnWindowsX64(libObj)) {
				continue;
			}

			String coords = libObj.has("name") && !libObj.get("name").isJsonNull()
				? libObj.get("name").getAsString()
				: "";

			Path targetFile = null;
			String url = null;

			// Formato Mojang (downloads.artifact)
			if (libObj.has("downloads") && libObj.get("downloads").isJsonObject()) {
				JsonObject downloads = libObj.getAsJsonObject("downloads");
				if (downloads.has("artifact") && downloads.get("artifact").isJsonObject()) {
					JsonObject artifact = downloads.getAsJsonObject("artifact");
					url = artifact.has("url") ? artifact.get("url").getAsString() : "";
					targetFile = resolveTargetPath(librariesDir, artifact, coords, url);
				}
			}

			// Formato Fabric / Maven (name + url base)
			if (targetFile == null && !coords.isBlank()) {
				String relMavenPath = resolveMavenRelativePath(coords);
				if (relMavenPath != null) {
					targetFile = librariesDir.resolve(relMavenPath).normalize();
					if (url == null || url.isBlank()) {
						String baseUrl = libObj.has("url") && !libObj.get("url").isJsonNull()
							? libObj.get("url").getAsString()
							: defaultRepoUrl;
						if (!baseUrl.endsWith("/")) {
							baseUrl += "/";
						}
						url = baseUrl + relMavenPath;
					}
				}
			}

			if (targetFile != null && url != null && !url.isBlank() && !isValidNonEmptyFile(targetFile)) {
				String key = targetFile.toAbsolutePath().normalize().toString();
				missingByPath.putIfAbsent(key, new LibraryDownloadTask(coords, url, targetFile));
			}
		}
	}

	private boolean isAllowedOnWindowsX64(JsonObject libObj) {
		String coords = libObj.has("name") ? libObj.get("name").getAsString().toLowerCase(Locale.ROOT) : "";
		if (coords.endsWith(":natives-windows-arm64") || coords.endsWith(":natives-windows-x86")) {
			return false;
		}
		if (!libObj.has("rules") || !libObj.get("rules").isJsonArray()) {
			return true;
		}

		boolean allowed = false;
		for (JsonElement el : libObj.getAsJsonArray("rules")) {
			if (!el.isJsonObject()) {
				continue;
			}
			JsonObject rule = el.getAsJsonObject();
			String action = rule.has("action") ? rule.get("action").getAsString() : "allow";
			boolean matchesOs = true;
			if (rule.has("os") && rule.get("os").isJsonObject()) {
				JsonObject os = rule.getAsJsonObject("os");
				if (os.has("name")) {
					matchesOs = "windows".equalsIgnoreCase(os.get("name").getAsString());
				}
				if (matchesOs && os.has("arch")) {
					String arch = os.get("arch").getAsString().toLowerCase(Locale.ROOT);
					matchesOs = arch.equals("x64") || arch.equals("x86_64") || arch.equals("amd64");
				}
			}
			if (matchesOs) {
				allowed = "allow".equalsIgnoreCase(action);
			}
		}
		return allowed;
	}

	private Path resolveTargetPath(Path librariesDir, JsonObject artifact, String coords, String url) {
		if (artifact.has("path") && !artifact.get("path").getAsString().isBlank()) {
			String relPath = artifact.get("path").getAsString().replace('\\', '/');
			Path resolved = librariesDir.resolve(relPath).normalize();
			if (resolved.startsWith(librariesDir)) {
				return resolved;
			}
		}

		if (coords != null && !coords.isBlank()) {
			String rel = resolveMavenRelativePath(coords);
			if (rel != null) {
				return librariesDir.resolve(rel).normalize();
			}
		}

		if (url != null && url.startsWith(LIBRARIES_URL_PREFIX)) {
			String rel = url.substring(LIBRARIES_URL_PREFIX.length());
			Path resolved = librariesDir.resolve(rel).normalize();
			if (resolved.startsWith(librariesDir)) {
				return resolved;
			}
		}
		return null;
	}

	private String resolveMavenRelativePath(String coords) {
		String[] parts = coords.split(":");
		if (parts.length < 3) {
			return null;
		}
		String groupPath = parts[0].replace('.', '/');
		String artifact = parts[1];
		String versionAndExt = parts[2];
		String classifier = parts.length > 3 ? parts[3] : "";

		String ext = "jar";
		String version = versionAndExt;
		int atIdx = versionAndExt.indexOf('@');
		if (atIdx > 0) {
			version = versionAndExt.substring(0, atIdx);
			ext = versionAndExt.substring(atIdx + 1);
		}
		if (!classifier.isEmpty()) {
			int clsAt = classifier.indexOf('@');
			if (clsAt > 0) {
				ext = classifier.substring(clsAt + 1);
				classifier = classifier.substring(0, clsAt);
			}
		}

		String jarName = classifier.isEmpty()
			? artifact + "-" + version + "." + ext
			: artifact + "-" + version + "-" + classifier + "." + ext;
		return groupPath + "/" + artifact + "/" + version + "/" + jarName;
	}

	private void downloadWithFallback(String url, Path targetFile) throws IOException, InterruptedException {
		try {
			downloadFileAtomic(url, targetFile);
		} catch (IOException primaryEx) {
			if (url.startsWith(LIBRARIES_URL_PREFIX)) {
				String fallbackUrl = MAVEN_CENTRAL_URL_PREFIX + url.substring(LIBRARIES_URL_PREFIX.length());
				downloadFileAtomic(fallbackUrl, targetFile);
				return;
			}
			if (url.startsWith("https://maven.fabricmc.net/")) {
				String fallbackUrl = MAVEN_CENTRAL_URL_PREFIX + url.substring("https://maven.fabricmc.net/".length());
				downloadFileAtomic(fallbackUrl, targetFile);
				return;
			}
			throw primaryEx;
		}
	}

	private String fetchString(String url) throws IOException, InterruptedException {
		IOException lastEx = null;
		for (int attempt = 1; attempt <= 3; attempt++) {
			try {
				HttpRequest request = HttpRequest.newBuilder(URI.create(url))
					.timeout(Duration.ofSeconds(30))
					.header("User-Agent", "DixeoLauncher/1.0")
					.GET()
					.build();
				HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
				if (response.statusCode() < 200 || response.statusCode() >= 300) {
					throw new IOException("HTTP " + response.statusCode() + " consultando " + url);
				}
				return response.body();
			} catch (IOException ex) {
				lastEx = ex;
				if (attempt < 3) {
					Thread.sleep(350L * attempt);
				}
			}
		}
		throw lastEx;
	}

	private void downloadFileAtomic(String url, Path targetFile) throws IOException, InterruptedException {
		if (targetFile.getParent() != null) {
			Files.createDirectories(targetFile.getParent());
		}

		IOException lastEx = null;
		for (int attempt = 1; attempt <= 3; attempt++) {
			Path tempFile = targetFile.resolveSibling(targetFile.getFileName() + ".part");
			try {
				HttpRequest request = HttpRequest.newBuilder(URI.create(url))
					.timeout(Duration.ofMinutes(2))
					.header("User-Agent", "DixeoLauncher/1.0")
					.GET()
					.build();

				HttpResponse<Path> response = httpClient.send(request, HttpResponse.BodyHandlers.ofFile(tempFile));
				if (response.statusCode() < 200 || response.statusCode() >= 300) {
					Files.deleteIfExists(tempFile);
					throw new IOException("HTTP " + response.statusCode() + " descargando " + url);
				}
				if (!Files.isRegularFile(tempFile) || Files.size(tempFile) <= 0L) {
					Files.deleteIfExists(tempFile);
					throw new IOException("Archivo vacio descargado desde " + url);
				}
				if (targetFile.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar") && !isValidJarFile(tempFile)) {
					Files.deleteIfExists(tempFile);
					throw new IOException("JAR corrupto descargado desde " + url);
				}
				Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
				return;
			} catch (IOException ex) {
				Files.deleteIfExists(tempFile);
				lastEx = ex;
				if (attempt < 3) {
					Thread.sleep(400L * attempt);
				}
			}
		}
		throw lastEx;
	}

	private static boolean isValidNonEmptyFile(Path file) {
		try {
			if (!Files.isRegularFile(file) || Files.size(file) <= 0L) {
				return false;
			}
			if (file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
				return isValidJarFile(file);
			}
			return true;
		} catch (IOException ex) {
			return false;
		}
	}

	private static boolean isValidJarFile(Path file) {
		try (ZipFile zip = new ZipFile(file.toFile())) {
			return zip.size() > 0;
		} catch (IOException ex) {
			return false;
		}
	}

	private static boolean isValidJsonFile(Path file) {
		if (!isValidNonEmptyFile(file)) {
			return false;
		}
		try {
			JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
			return true;
		} catch (Exception ex) {
			return false;
		}
	}

	private void report(BiConsumer<Double, String> callback, double progress, String message) {
		if (callback == null) {
			return;
		}
		double clamped = Math.max(0.0, Math.min(1.0, progress));
		Platform.runLater(() -> callback.accept(clamped, message));
	}
}
