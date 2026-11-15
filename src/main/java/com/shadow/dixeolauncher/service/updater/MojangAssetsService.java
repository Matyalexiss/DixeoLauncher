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
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

// Descarga y verifica los assets oficiales de Mojang para 1.21.4 en paralelo usando Gson
public final class MojangAssetsService {

	public static final String MINECRAFT_VERSION = "1.21.4";
	public static final String MOJANG_VERSION_MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
	public static final String RESOURCES_BASE_URL = "https://resources.download.minecraft.net/";
	public static final String ASSET_INDEX_URL = "";
	public static final int PARALLEL_THREADS = 16;

	private final HttpClient httpClient;

	public MojangAssetsService() {
		this.httpClient = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10))
			.followRedirects(HttpClient.Redirect.ALWAYS)
			.build();
	}

	public String syncAssets(Path instanceDir, BiConsumer<Double, String> progressCallback)
		throws IOException, InterruptedException {
		Path assetsDir = instanceDir.resolve("assets");
		Path indexesDir = assetsDir.resolve("indexes");
		Path objectsDir = assetsDir.resolve("objects");
		Files.createDirectories(indexesDir);
		Files.createDirectories(objectsDir);

		ResolvedIndex resolved = resolveAndEnsureAssetIndex(instanceDir, indexesDir, progressCallback);
		String indexJsonText = Files.readString(resolved.indexFile(), StandardCharsets.UTF_8);
		List<String> hashes = parseAssetHashesWithGson(indexJsonText);

		if (hashes.isEmpty()) {
			report(progressCallback, 1.0, "Assets verificados.");
			return resolved.indexId();
		}

		int total = hashes.size();
		AtomicInteger completed = new AtomicInteger(0);
		ExecutorService pool = Executors.newFixedThreadPool(PARALLEL_THREADS, r -> {
			Thread t = new Thread(r, "DixeoLauncher-Assets");
			t.setDaemon(true);
			return t;
		});

		try {
			for (String hash : hashes) {
				if (hash == null || hash.length() < 4) {
					completed.incrementAndGet();
					continue;
				}
				pool.submit(() -> {
					try {
						String prefix = hash.substring(0, 2);
						Path objectFile = objectsDir.resolve(prefix).resolve(hash);
						if (!Files.isRegularFile(objectFile)) {
							if (objectFile.getParent() != null) {
								Files.createDirectories(objectFile.getParent());
							}
							String url = RESOURCES_BASE_URL + prefix + "/" + hash;
							downloadFileAtomic(url, objectFile);
						}
					} catch (Exception ignored) {
						// Si un asset puntual falla por red transitoria, se reintenta en el siguiente arranque
					} finally {
						int current = completed.incrementAndGet();
						if (current % 25 == 0 || current == total) {
							double pct = (double) current / total;
							report(progressCallback, pct, "Sincronizando Assets [" + current + "/" + total + "]");
						}
					}
				});
			}
		} finally {
			pool.shutdown();
			pool.awaitTermination(20, TimeUnit.MINUTES);
		}

		return resolved.indexId();
	}

	public String resolveInstalledAssetIndexId(Path instanceDir) {
		Path indexesDir = instanceDir.resolve("assets").resolve("indexes");
		Path index17 = indexesDir.resolve("17.json");
		if (Files.isRegularFile(index17)) {
			return "17";
		}
		Path index19 = indexesDir.resolve("19.json");
		if (Files.isRegularFile(index19)) {
			return "19";
		}
		String fromVersionJson = readAssetIndexIdFromVersionJson(instanceDir);
		if (fromVersionJson != null) {
			return fromVersionJson;
		}
		return "17";
	}

	private ResolvedIndex resolveAndEnsureAssetIndex(
		Path instanceDir,
		Path indexesDir,
		BiConsumer<Double, String> progressCallback
	) throws IOException, InterruptedException {
		Path index17 = indexesDir.resolve("17.json");
		if (!ASSET_INDEX_URL.isBlank()) {
			if (!Files.isRegularFile(index17)) {
				report(progressCallback, 0.02, "Descargando indice de assets...");
				downloadFileAtomic(ASSET_INDEX_URL, index17);
			}
			return new ResolvedIndex("17", index17);
		}

		if (Files.isRegularFile(index17)) {
			return new ResolvedIndex("17", index17);
		}

		Path index19 = indexesDir.resolve("19.json");
		if (Files.isRegularFile(index19)) {
			return new ResolvedIndex("19", index19);
		}

		// Busca metadata del indice oficial desde versions/1.21.4/1.21.4.json o Mojang piston-meta
		AssetIndexMeta meta = readAssetIndexMetaFromLocalVersion(instanceDir);
		if (meta == null) {
			report(progressCallback, 0.02, "Consultando indice de assets 1.21.4...");
			meta = fetchAssetIndexMetaFromMojang();
		}

		String indexId = (meta != null && meta.id() != null && !meta.id().isBlank()) ? meta.id() : "19";
		Path targetFile = indexesDir.resolve(indexId + ".json");
		if (!Files.isRegularFile(targetFile) && meta != null && meta.url() != null && !meta.url().isBlank()) {
			report(progressCallback, 0.04, "Descargando indice de assets (" + indexId + ")...");
			downloadFileAtomic(meta.url(), targetFile);
		}

		if (!Files.isRegularFile(targetFile)) {
			throw new IOException("No se pudo obtener el indice de assets de Mojang para 1.21.4");
		}
		return new ResolvedIndex(indexId, targetFile);
	}

	private List<String> parseAssetHashesWithGson(String jsonText) {
		List<String> hashes = new ArrayList<>();
		JsonElement rootEl = JsonParser.parseString(jsonText);
		if (!rootEl.isJsonObject()) {
			return hashes;
		}
		JsonObject rootObj = rootEl.getAsJsonObject();
		if (!rootObj.has("objects") || !rootObj.get("objects").isJsonObject()) {
			return hashes;
		}
		JsonObject objects = rootObj.getAsJsonObject("objects");
		for (Map.Entry<String, JsonElement> entry : objects.entrySet()) {
			JsonElement val = entry.getValue();
			if (val != null && val.isJsonObject()) {
				JsonObject assetObj = val.getAsJsonObject();
				if (assetObj.has("hash")) {
					hashes.add(assetObj.get("hash").getAsString());
				}
			}
		}
		return hashes;
	}

	private String readAssetIndexIdFromVersionJson(Path instanceDir) {
		AssetIndexMeta meta = readAssetIndexMetaFromLocalVersion(instanceDir);
		return meta != null ? meta.id() : null;
	}

	private AssetIndexMeta readAssetIndexMetaFromLocalVersion(Path instanceDir) {
		Path vanillaJson = instanceDir.resolve("versions").resolve(MINECRAFT_VERSION).resolve(MINECRAFT_VERSION + ".json");
		if (!Files.isRegularFile(vanillaJson)) {
			return null;
		}
		try {
			String text = Files.readString(vanillaJson, StandardCharsets.UTF_8);
			JsonObject obj = JsonParser.parseString(text).getAsJsonObject();
			if (obj.has("assetIndex") && obj.get("assetIndex").isJsonObject()) {
				JsonObject ai = obj.getAsJsonObject("assetIndex");
				String id = ai.has("id") ? ai.get("id").getAsString() : null;
				String url = ai.has("url") ? ai.get("url").getAsString() : null;
				if (id != null && url != null) {
					return new AssetIndexMeta(id, url);
				}
			}
		} catch (Exception ignored) {
		}
		return null;
	}

	private AssetIndexMeta fetchAssetIndexMetaFromMojang() throws IOException, InterruptedException {
		String manifestBody = fetchString(MOJANG_VERSION_MANIFEST_URL);
		JsonObject manifestObj = JsonParser.parseString(manifestBody).getAsJsonObject();
		JsonArray versions = manifestObj.getAsJsonArray("versions");
		String versionJsonUrl = null;
		for (JsonElement el : versions) {
			JsonObject v = el.getAsJsonObject();
			if (v.has("id") && MINECRAFT_VERSION.equals(v.get("id").getAsString())) {
				versionJsonUrl = v.get("url").getAsString();
				break;
			}
		}
		if (versionJsonUrl == null) {
			return null;
		}
		String versionBody = fetchString(versionJsonUrl);
		JsonObject vObj = JsonParser.parseString(versionBody).getAsJsonObject();
		if (vObj.has("assetIndex") && vObj.get("assetIndex").isJsonObject()) {
			JsonObject ai = vObj.getAsJsonObject("assetIndex");
			return new AssetIndexMeta(ai.get("id").getAsString(), ai.get("url").getAsString());
		}
		return null;
	}

	private String fetchString(String url) throws IOException, InterruptedException {
		HttpRequest req = HttpRequest.newBuilder(URI.create(url))
			.timeout(Duration.ofSeconds(15))
			.header("User-Agent", "DixeoLauncher/1.0")
			.GET()
			.build();
		HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
			throw new IOException("HTTP " + resp.statusCode() + " consultando " + url);
		}
		return resp.body();
	}

	private void downloadFileAtomic(String url, Path targetFile) throws IOException, InterruptedException {
		HttpRequest req = HttpRequest.newBuilder(URI.create(url))
			.timeout(Duration.ofSeconds(20))
			.header("User-Agent", "DixeoLauncher/1.0")
			.GET()
			.build();
		Path temp = targetFile.resolveSibling(targetFile.getFileName() + ".part");
		HttpResponse<Path> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofFile(temp));
		if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
			Files.deleteIfExists(temp);
			throw new IOException("HTTP " + resp.statusCode() + " descargando asset " + url);
		}
		Files.move(temp, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
	}

	private void report(BiConsumer<Double, String> callback, double progress, String message) {
		if (callback == null) {
			return;
		}
		double clamped = Math.max(0.0, Math.min(1.0, progress));
		Platform.runLater(() -> callback.accept(clamped, message));
	}

	private record AssetIndexMeta(String id, String url) {
	}

	private record ResolvedIndex(String indexId, Path indexFile) {
	}
}
