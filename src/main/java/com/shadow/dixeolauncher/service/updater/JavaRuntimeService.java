package com.shadow.dixeolauncher.service.updater;

import javafx.application.Platform;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

// Gestiona la instalacion portatil automatica de OpenJDK 21 JRE dentro de <instanceDir>/runtime
public final class JavaRuntimeService {

	public static final String JAVA_21_JRE_URL =
		"https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.6%2B7/OpenJDK21U-jre_x64_windows_hotspot_21.0.6_7.zip";

	private final HttpClient httpClient;

	public JavaRuntimeService() {
		this.httpClient = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(15))
			.followRedirects(HttpClient.Redirect.ALWAYS)
			.build();
	}

	public Path resolveJavaExecutable(Path instanceDir) {
		return instanceDir.resolve("runtime").resolve("bin").resolve("javaw.exe");
	}

	public boolean isRuntimeInstalled(Path instanceDir) {
		return Files.isRegularFile(resolveJavaExecutable(instanceDir));
	}

	public Path ensureJavaRuntime(Path instanceDir, BiConsumer<Double, String> progressCallback)
		throws IOException, InterruptedException {
		Path javawExe = resolveJavaExecutable(instanceDir);
		if (Files.isRegularFile(javawExe)) {
			return javawExe;
		}

		Files.createDirectories(instanceDir);
		Path runtimeDir = instanceDir.resolve("runtime");
		Path tempZip = instanceDir.resolve("java21_runtime.zip");

		try {
			report(progressCallback, 0.02, "Descargando Java 21... 0%");
			downloadWithProgress(JAVA_21_JRE_URL, tempZip, progressCallback);

			report(progressCallback, 0.88, "Extrayendo Java 21 portatil...");
			extractZip(tempZip, runtimeDir);
			flattenNestedJdkFolder(runtimeDir);

			if (!Files.isRegularFile(javawExe)) {
				throw new IOException("No se encontro runtime/bin/javaw.exe tras instalar Java 21.");
			}

			report(progressCallback, 1.0, "Java 21 listo.");
			return javawExe;
		} finally {
			Files.deleteIfExists(tempZip);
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

		try (InputStream in = new BufferedInputStream(response.body());
			 OutputStream out = Files.newOutputStream(targetZip)) {
			byte[] buffer = new byte[16384];
			int read;
			while ((read = in.read(buffer)) != -1) {
				out.write(buffer, 0, read);
				downloaded += read;
				if (totalBytes > 0) {
					int percent = (int) Math.min(100L, (downloaded * 100L) / totalBytes);
					if (percent != lastPercent) {
						lastPercent = percent;
						double barProgress = (percent / 100.0) * 0.85;
						String msg = "Descargando Java 21... " + percent + "%";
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

	private void report(BiConsumer<Double, String> callback, double progress, String message) {
		if (callback == null) {
			return;
		}
		double clamped = Math.max(0.0, Math.min(1.0, progress));
		Platform.runLater(() -> callback.accept(clamped, message));
	}
}
