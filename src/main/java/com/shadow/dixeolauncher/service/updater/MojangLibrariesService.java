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
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

// Descarga en paralelo las librerias vanilla de Minecraft 1.21.4 definidas en versions/1.21.4/1.21.4.json
public final class MojangLibrariesService {

	public static final String MINECRAFT_VERSION = "1.21.4";
	public static final int PARALLEL_THREADS = 12;
	private static final String LIBRARIES_URL_PREFIX = "https://libraries.minecraft.net/";

	private record LibraryDownloadTask(String name, String url, Path targetPath) {
	}

	private final HttpClient httpClient;

	public MojangLibrariesService() {
		this.httpClient = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(12))
			.followRedirects(HttpClient.Redirect.ALWAYS)
			.build();
	}

	public int syncLibraries(Path instanceDir, BiConsumer<Double, String> progressCallback)
		throws IOException, InterruptedException {
		Path versionJson = instanceDir.resolve("versions").resolve(MINECRAFT_VERSION).resolve(MINECRAFT_VERSION + ".json");
		if (!Files.isRegularFile(versionJson)) {
			report(progressCallback, 1.0, "1.21.4.json no presente aun; omitiendo librerias vanilla.");
			return 0;
		}

		Path librariesDir = instanceDir.resolve("libraries");
		Files.createDirectories(librariesDir);

		String jsonText = Files.readString(versionJson, StandardCharsets.UTF_8);
		JsonObject root = JsonParser.parseString(jsonText).getAsJsonObject();
		if (!root.has("libraries") || !root.get("libraries").isJsonArray()) {
			report(progressCallback, 1.0, "Librerias vanilla verificadas.");
			return 0;
		}

		List<LibraryDownloadTask> missingTasks = collectMissingLibraries(root.getAsJsonArray("libraries"), librariesDir);
		if (missingTasks.isEmpty()) {
			report(progressCallback, 1.0, "Librerias vanilla 1.21.4 verificadas.");
			return 0;
		}

		int total = missingTasks.size();
		AtomicInteger completed = new AtomicInteger(0);
		AtomicInteger downloaded = new AtomicInteger(0);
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
						downloadFileAtomic(task.url(), task.targetPath());
						downloaded.incrementAndGet();
					} catch (IOException ex) {
						firstError.compareAndSet(null, ex);
					} catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
					} finally {
						int current = completed.incrementAndGet();
						double pct = (double) current / total;
						report(progressCallback, pct, "Descargando librerias 1.21.4 [" + current + "/" + total + "]");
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

		return downloaded.get();
	}

	private List<LibraryDownloadTask> collectMissingLibraries(JsonArray librariesArray, Path librariesDir) {
		List<LibraryDownloadTask> missing = new ArrayList<>();
		for (JsonElement element : librariesArray) {
			if (!element.isJsonObject()) {
				continue;
			}
			JsonObject libObj = element.getAsJsonObject();
			if (!isAllowedOnWindowsX64(libObj)) {
				continue;
			}
			if (!libObj.has("downloads") || !libObj.get("downloads").isJsonObject()) {
				continue;
			}
			JsonObject downloads = libObj.getAsJsonObject("downloads");
			if (!downloads.has("artifact") || !downloads.get("artifact").isJsonObject()) {
				continue;
			}
			JsonObject artifact = downloads.getAsJsonObject("artifact");
			String url = artifact.has("url") ? artifact.get("url").getAsString() : "";
			if (url == null || url.isBlank()) {
				continue;
			}

			String coords = libObj.has("name") ? libObj.get("name").getAsString() : "";
			Path targetFile = resolveTargetPath(librariesDir, artifact, coords, url);
			if (targetFile != null && !Files.isRegularFile(targetFile)) {
				missing.add(new LibraryDownloadTask(coords, url, targetFile));
			}
		}
		return missing;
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
			Path fromCoords = resolveMavenJarPath(librariesDir, coords);
			if (fromCoords != null) {
				return fromCoords;
			}
		}

		if (url.startsWith(LIBRARIES_URL_PREFIX)) {
			String rel = url.substring(LIBRARIES_URL_PREFIX.length());
			Path resolved = librariesDir.resolve(rel).normalize();
			if (resolved.startsWith(librariesDir)) {
				return resolved;
			}
		}
		return null;
	}

	private Path resolveMavenJarPath(Path librariesDir, String coords) {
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
		return librariesDir.resolve(groupPath).resolve(artifact).resolve(version).resolve(jarName);
	}

	private void downloadFileAtomic(String url, Path targetFile) throws IOException, InterruptedException {
		if (targetFile.getParent() != null) {
			Files.createDirectories(targetFile.getParent());
		}

		HttpRequest request = HttpRequest.newBuilder(URI.create(url))
			.timeout(Duration.ofMinutes(2))
			.header("User-Agent", "DixeoLauncher/1.0")
			.GET()
			.build();

		Path tempFile = targetFile.resolveSibling(targetFile.getFileName() + ".part");
		HttpResponse<Path> response = httpClient.send(request, HttpResponse.BodyHandlers.ofFile(tempFile));
		if (response.statusCode() < 200 || response.statusCode() >= 300) {
			Files.deleteIfExists(tempFile);
			throw new IOException("HTTP " + response.statusCode() + " descargando libreria " + url);
		}
		Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
	}

	private void report(BiConsumer<Double, String> callback, double progress, String message) {
		if (callback == null) {
			return;
		}
		double clamped = Math.max(0.0, Math.min(1.0, progress));
		Platform.runLater(() -> callback.accept(clamped, message));
	}
}
