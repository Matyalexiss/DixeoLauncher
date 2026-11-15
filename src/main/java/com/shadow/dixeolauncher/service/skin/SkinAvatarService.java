package com.shadow.dixeolauncher.service.skin;

import javafx.scene.image.Image;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Servicio asincrono con cache en memoria para obtener la cara de la skin de Minecraft en tiempo real
public final class SkinAvatarService {

	private static final String MC_HEADS_URL = "https://mc-heads.net/avatar/%s/64";
	private static final String MINOTAR_URL = "https://minotar.net/helm/%s/64.png";
	private static final int AVATAR_SIZE = 64;

	private static final ExecutorService SKIN_EXECUTOR = Executors.newFixedThreadPool(4, r -> {
		Thread t = new Thread(r, "DixeoLauncher-SkinAvatar");
		t.setDaemon(true);
		return t;
	});

	private final HttpClient httpClient;
	private final ConcurrentHashMap<String, Image> cache = new ConcurrentHashMap<>();
	private final Image defaultAvatar;

	public SkinAvatarService() {
		this.httpClient = HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(4))
				.followRedirects(HttpClient.Redirect.ALWAYS)
				.build();
		this.defaultAvatar = createDefaultSteveAvatar();
	}

	public Image getDefaultAvatar() {
		return defaultAvatar;
	}

	public CompletableFuture<Image> fetchAvatarAsync(String rawUsername) {
		String username = rawUsername != null ? rawUsername.trim() : "";
		if (username.isEmpty() || !username.matches("^[A-Za-z0-9_]{3,16}$")) {
			return CompletableFuture.completedFuture(defaultAvatar);
		}

		String cacheKey = username.toLowerCase(Locale.ROOT);
		Image cached = cache.get(cacheKey);
		if (cached != null) {
			return CompletableFuture.completedFuture(cached);
		}

		return CompletableFuture.supplyAsync(() -> {
			String encoded = URLEncoder.encode(username, StandardCharsets.UTF_8);
			Image downloaded = tryDownloadImage(String.format(MC_HEADS_URL, encoded));
			if (downloaded == null) {
				downloaded = tryDownloadImage(String.format(MINOTAR_URL, encoded));
			}
			if (downloaded != null) {
				cache.put(cacheKey, downloaded);
				return downloaded;
			}
			return defaultAvatar;
		}, SKIN_EXECUTOR);
	}

	private Image tryDownloadImage(String url) {
		try {
			HttpRequest request = HttpRequest.newBuilder(URI.create(url))
					.timeout(Duration.ofSeconds(4))
					.header("User-Agent", "DixeoLauncher/1.0")
					.GET()
					.build();

			HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
			if (response.statusCode() < 200 || response.statusCode() >= 300) {
				return null;
			}
			byte[] bytes = response.body();
			if (bytes == null || bytes.length < 32) {
				return null;
			}

			// Carga nativa sin reescalado y muestreo nearest-neighbor 32x32 para pixel-art
			// nitido
			Image raw = new Image(new ByteArrayInputStream(bytes));
			if (raw.isError() || raw.getWidth() <= 0) {
				return null;
			}
			return toCrispPixelArt(raw, 32);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return null;
		} catch (IOException ex) {
			return null;
		}
	}

	private static Image toCrispPixelArt(Image src, int targetSize) {
		int srcW = (int) src.getWidth();
		int srcH = (int) src.getHeight();
		if (srcW <= 0 || srcH <= 0 || src.getPixelReader() == null) {
			return src;
		}
		WritableImage out = new WritableImage(targetSize, targetSize);
		PixelWriter pw = out.getPixelWriter();
		var pr = src.getPixelReader();
		for (int y = 0; y < targetSize; y++) {
			int sy = Math.min(srcH - 1, (y * srcH) / targetSize);
			for (int x = 0; x < targetSize; x++) {
				int sx = Math.min(srcW - 1, (x * srcW) / targetSize);
				pw.setArgb(x, y, pr.getArgb(sx, sy));
			}
		}
		return out;
	}

	// Genera un avatar pixel-art 8x8 estilo Steve minimalista como fallback
	// inmediato
	private static Image createDefaultSteveAvatar() {
		WritableImage img = new WritableImage(8, 8);
		PixelWriter pw = img.getPixelWriter();

		Color hair = Color.web("#2B1E16");
		Color skin = Color.web("#C6906B");
		Color skinShade = Color.web("#B07A57");
		Color eyeWhite = Color.web("#F8FAFC");
		Color eyeBlue = Color.web("#38BDF8");
		Color nose = Color.web("#9A6345");
		Color mouth = Color.web("#6B3E2E");

		for (int y = 0; y < 8; y++) {
			for (int x = 0; x < 8; x++) {
				pw.setColor(x, y, skin);
			}
		}

		// Pelo superior y laterales
		for (int x = 0; x < 8; x++) {
			pw.setColor(x, 0, hair);
			pw.setColor(x, 1, hair);
		}
		pw.setColor(0, 2, hair);
		pw.setColor(7, 2, hair);

		// Ojos
		pw.setColor(1, 4, eyeWhite);
		pw.setColor(2, 4, eyeBlue);
		pw.setColor(5, 4, eyeBlue);
		pw.setColor(6, 4, eyeWhite);

		// Nariz y boca
		pw.setColor(3, 5, nose);
		pw.setColor(4, 5, nose);
		pw.setColor(2, 6, skinShade);
		pw.setColor(3, 6, mouth);
		pw.setColor(4, 6, mouth);
		pw.setColor(5, 6, skinShade);
		pw.setColor(2, 7, mouth);
		pw.setColor(3, 7, skinShade);
		pw.setColor(4, 7, skinShade);
		pw.setColor(5, 7, mouth);

		return toCrispPixelArt(img, 32);
	}
}
