package com.shadow.dixeolauncher.service.updater;

import javafx.application.Platform;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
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
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

// Gestiona la verificacion de version (Java 21) e instalacion portatil automatica de OpenJDK 21 JRE dentro de <instanceDir>/runtime
public final class JavaRuntimeService {

	public static final int REQUIRED_JAVA_MAJOR = 21;
	public static final String JAVA_21_JRE_URL = "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.6%2B7/OpenJDK21U-jre_x64_windows_hotspot_21.0.6_7.zip";

	private static final Pattern VERSION_QUOTE_PATTERN = Pattern.compile("\"([^\"]+)\"");
	private static final ExecutorService JAVA_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "DixeoLauncher-JavaVerify");
		t.setDaemon(true);
		return t;
	});

	private final HttpClient httpClient;

	public JavaRuntimeService() {
		this.httpClient = HttpClient.newBuilder()
				.version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(Duration.ofSeconds(15))
				.followRedirects(HttpClient.Redirect.ALWAYS)
				.build();
	}

	public Path resolveJavaExecutable(Path instanceDir) {
		return instanceDir.resolve("runtime").resolve("bin").resolve("javaw.exe");
	}

	public Path resolveConsoleJavaExecutable(Path instanceDir) {
		return instanceDir.resolve("runtime").resolve("bin").resolve("java.exe");
	}

	public boolean isRuntimeInstalled(Path instanceDir) {
		Path runtimeDir = instanceDir.resolve("runtime");
		Path javawExe = resolveJavaExecutable(instanceDir);
		Path javaExe = resolveConsoleJavaExecutable(instanceDir);

		if (!Files.isRegularFile(javawExe) || !Files.isRegularFile(javaExe)) {
			return false;
		}

		// 1. Verificar archivo 'release' mediante Runtime.Version
		int releaseMajor = readReleaseMajorVersion(runtimeDir);
		if (releaseMajor != REQUIRED_JAVA_MAJOR) {
			return false;
		}

		// 2. Verificar ejecutable real con `java.exe -version`
		return detectExecutableMajorVersion(javaExe) == REQUIRED_JAVA_MAJOR;
	}

	// Busca Java 21 valido primero en runtime portable y luego en instalaciones del
	// sistema
	public Path resolveAnyValidJava21(Path instanceDir) {
		if (instanceDir != null && isRuntimeInstalled(instanceDir)) {
			return resolveJavaExecutable(instanceDir).toAbsolutePath().normalize();
		}
		return findSystemJava21();
	}

	public Path findSystemJava21() {
		Set<Path> candidateRoots = new LinkedHashSet<>();

		String envJavaHome = System.getenv("JAVA_HOME");
		if (envJavaHome != null && !envJavaHome.isBlank()) {
			candidateRoots.add(Path.of(envJavaHome.trim()));
		}

		String propJavaHome = System.getProperty("java.home");
		if (propJavaHome != null && !propJavaHome.isBlank()) {
			candidateRoots.add(Path.of(propJavaHome.trim()));
		}

		String programFiles = System.getenv("ProgramFiles");
		if (programFiles == null || programFiles.isBlank()) {
			programFiles = "C:\\Program Files";
		}
		String localAppData = System.getenv("LOCALAPPDATA");

		List<Path> vendorBases = new ArrayList<>(List.of(
				Path.of(programFiles, "Java"),
				Path.of(programFiles, "Eclipse Adoptium"),
				Path.of(programFiles, "Adoptium"),
				Path.of(programFiles, "Zulu"),
				Path.of(programFiles, "Microsoft"),
				Path.of(programFiles, "BellSoft"),
				Path.of(programFiles, "Amazon Corretto")));
		if (localAppData != null && !localAppData.isBlank()) {
			vendorBases.add(Path.of(localAppData, "Programs", "Eclipse Adoptium"));
		}

		for (Path vendorDir : vendorBases) {
			if (!Files.isDirectory(vendorDir)) {
				continue;
			}
			try (Stream<Path> children = Files.list(vendorDir)) {
				children.filter(Files::isDirectory).forEach(candidateRoots::add);
			} catch (IOException ignored) {
			}
		}

		for (Path root : candidateRoots) {
			Path javaw = root.resolve("bin").resolve("javaw.exe");
			Path java = root.resolve("bin").resolve("java.exe");
			if (Files.isRegularFile(javaw) && Files.isRegularFile(java)) {
				if (detectExecutableMajorVersion(java) == REQUIRED_JAVA_MAJOR) {
					return javaw.toAbsolutePath().normalize();
				}
			}
		}
		return null;
	}

	public CompletableFuture<Boolean> isRuntimeInstalledAsync(Path instanceDir) {
		return CompletableFuture.supplyAsync(() -> isRuntimeInstalled(instanceDir), JAVA_EXECUTOR);
	}

	public CompletableFuture<Path> ensureJavaRuntimeAsync(Path instanceDir,
			BiConsumer<Double, String> progressCallback) {
		return CompletableFuture.supplyAsync(() -> {
			try {
				return ensureJavaRuntime(instanceDir, progressCallback);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new RuntimeException("Instalacion de Java 21 interrumpida.", ex);
			} catch (IOException ex) {
				throw new RuntimeException(ex.getMessage(), ex);
			}
		}, JAVA_EXECUTOR);
	}

	public Path ensureJavaRuntime(Path instanceDir, BiConsumer<Double, String> progressCallback)
			throws IOException, InterruptedException {
		Path javawExe = resolveJavaExecutable(instanceDir);
		if (isRuntimeInstalled(instanceDir)) {
			report(progressCallback, 1.0, "Java 21 verificado.");
			return javawExe;
		}

		Files.createDirectories(instanceDir);
		Path runtimeDir = instanceDir.resolve("runtime");
		if (Files.exists(runtimeDir)) {
			report(progressCallback, -1.0, "Limpiando runtime anterior...");
			deleteDirectoryRecursively(runtimeDir);
		}

		Path tempZip = instanceDir.resolve("java21_runtime.zip");
		try {
			report(progressCallback, 0.0, "Descargando Java 21 Interno... 0%");
			downloadWithProgress(JAVA_21_JRE_URL, tempZip, progressCallback);

			report(progressCallback, -1.0, "Instalando Java 21...");
			extractZip(tempZip, runtimeDir);
			flattenNestedJdkFolder(runtimeDir);

			if (!isRuntimeInstalled(instanceDir)) {
				throw new IOException("La verificacion de Java 21 fallo tras instalar runtime/bin/javaw.exe.");
			}

			report(progressCallback, 1.0, "Java 21 instalado correctamente.");
			return javawExe;
		} catch (IOException | InterruptedException ex) {
			Path fallbackSystemJava = findSystemJava21();
			if (fallbackSystemJava != null) {
				report(progressCallback, 1.0, "Usando Java 21 detectado en el sistema.");
				return fallbackSystemJava;
			}
			throw ex;
		} finally {
			Files.deleteIfExists(tempZip);
		}
	}

	private int readReleaseMajorVersion(Path runtimeDir) {
		Path releaseFile = runtimeDir.resolve("release");
		if (!Files.isRegularFile(releaseFile)) {
			return -1;
		}
		Properties props = new Properties();
		try (InputStream in = Files.newInputStream(releaseFile)) {
			props.load(in);
			String rawVersion = props.getProperty("JAVA_VERSION");
			if (rawVersion == null || rawVersion.isBlank()) {
				return -1;
			}
			String cleaned = rawVersion.replace("\"", "").trim();
			return parseMajorVersion(cleaned);
		} catch (Exception ex) {
			return -1;
		}
	}

	private int detectExecutableMajorVersion(Path javaExe) {
		Process process = null;
		try {
			ProcessBuilder pb = new ProcessBuilder(javaExe.toAbsolutePath().toString(), "-version");
			pb.redirectErrorStream(true);
			process = pb.start();

			StringBuilder output = new StringBuilder();
			try (BufferedReader reader = new BufferedReader(
					new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
				String line;
				while ((line = reader.readLine()) != null) {
					output.append(line).append('\n');
				}
			}

			boolean finished = process.waitFor(5, TimeUnit.SECONDS);
			if (!finished || process.exitValue() != 0) {
				return -1;
			}

			Matcher matcher = VERSION_QUOTE_PATTERN.matcher(output.toString());
			if (matcher.find()) {
				return parseMajorVersion(matcher.group(1));
			}
			return -1;
		} catch (Exception ex) {
			return -1;
		} finally {
			if (process != null && process.isAlive()) {
				process.destroyForcibly();
			}
		}
	}

	private static int parseMajorVersion(String versionStr) {
		if (versionStr == null || versionStr.isBlank()) {
			return -1;
		}
		try {
			Runtime.Version parsed = Runtime.Version.parse(versionStr.trim());
			return parsed.feature();
		} catch (IllegalArgumentException ex) {
			// Fallback para formatos antiguos como 1.8.0_xxx
			String[] parts = versionStr.trim().split("\\.");
			if (parts.length >= 2 && "1".equals(parts[0])) {
				try {
					return Integer.parseInt(parts[1].replaceAll("[^0-9].*$", ""));
				} catch (NumberFormatException ignored) {
				}
			}
			return -1;
		}
	}

	private void downloadWithProgress(String url, Path targetZip, BiConsumer<Double, String> progressCallback)
			throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofMinutes(5))
				.header("User-Agent", "DixeoLauncher/1.0")
				.GET()
				.build();

		HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
		if (response.statusCode() < 200 || response.statusCode() >= 300) {
			throw new IOException("HTTP " + response.statusCode() + " al descargar Java 21");
		}

		long totalBytes = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
		long downloaded = 0L;
		int lastPercent = -1;
		long startNanos = System.nanoTime();

		try (InputStream in = new BufferedInputStream(response.body());
				OutputStream out = Files.newOutputStream(targetZip)) {
			byte[] buffer = new byte[32768];
			int read;
			while ((read = in.read(buffer)) != -1) {
				out.write(buffer, 0, read);
				downloaded += read;
				if (totalBytes > 0) {
					int percent = (int) Math.min(100L, (downloaded * 100L) / totalBytes);
					if (percent != lastPercent) {
						lastPercent = percent;
						double barProgress = percent / 100.0;
						double elapsedSec = Math.max(0.25, (System.nanoTime() - startNanos) / 1_000_000_000.0);
						double speedMb = (downloaded / (1024.0 * 1024.0)) / elapsedSec;
						String msg = String.format(Locale.US, "Descargando Java 21 Interno... %d%% · %.1f MB/s",
								percent, speedMb);
						report(progressCallback, barProgress, msg);
					}
				}
			}
		}
	}

	private void extractZip(Path zipPath, Path destDir) throws IOException {
		Files.createDirectories(destDir);
		Path normalizedDest = destDir.toAbsolutePath().normalize();

		try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(Files.newInputStream(zipPath)))) {
			ZipEntry entry;
			byte[] buffer = new byte[16384];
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
					try (OutputStream out = Files.newOutputStream(target)) {
						int len;
						while ((len = zis.read(buffer)) > 0) {
							out.write(buffer, 0, len);
						}
					}
				}
				zis.closeEntry();
			}
		}
	}

	// Aplana la subcarpeta interna jdk-21* directamente dentro de runtime/
	private void flattenNestedJdkFolder(Path runtimeDir) throws IOException {
		Path nestedDir;
		try (Stream<Path> list = Files.list(runtimeDir)) {
			nestedDir = list
					.filter(Files::isDirectory)
					.filter(p -> p.getFileName().toString().startsWith("jdk-21"))
					.findFirst()
					.orElse(null);
		}
		if (nestedDir == null) {
			return;
		}

		try (Stream<Path> children = Files.list(nestedDir)) {
			for (Path child : children.toList()) {
				Path dest = runtimeDir.resolve(child.getFileName());
				Files.move(child, dest, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		Files.deleteIfExists(nestedDir);
	}

	private static void deleteDirectoryRecursively(Path dir) throws IOException {
		if (!Files.exists(dir)) {
			return;
		}
		try (Stream<Path> walk = Files.walk(dir)) {
			for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(path);
			}
		}
	}

	private void report(BiConsumer<Double, String> callback, double progress, String message) {
		if (callback == null) {
			return;
		}
		double normalized = progress < 0.0 ? -1.0 : Math.max(0.0, Math.min(1.0, progress));
		Platform.runLater(() -> callback.accept(normalized, message));
	}
}
