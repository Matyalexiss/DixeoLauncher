package com.shadow.dixeolauncher.service.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.shadow.dixeolauncher.model.LauncherConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Servicio de lectura y escritura asincrona de la configuracion en %APPDATA%/.dixeolauncher/launcher_config.json
public final class ConfigService {

	private static final String CONFIG_FILE_NAME = "launcher_config.json";
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "DixeoLauncher-ConfigIO");
		t.setDaemon(true);
		return t;
	});

	public Path getLauncherRootDir() {
		String appData = System.getenv("APPDATA");
		if (appData != null && !appData.isBlank()) {
			return Paths.get(appData, ".dixeolauncher");
		}
		return Paths.get(System.getProperty("user.home"), ".dixeolauncher");
	}

	public Path getConfigFilePath() {
		return getLauncherRootDir().resolve(CONFIG_FILE_NAME);
	}

	public LauncherConfig loadConfig() {
		Path configPath = getConfigFilePath();
		if (Files.exists(configPath)) {
			try {
				String json = Files.readString(configPath, StandardCharsets.UTF_8);
				LauncherConfig loaded = GSON.fromJson(json, LauncherConfig.class);
				if (loaded != null) {
					loaded.validate();
					return loaded;
				}
			} catch (IOException | JsonParseException ignored) {
				// Si el archivo esta danado, se regenera con valores por defecto
			}
		}

		LauncherConfig defaults = LauncherConfig.createDefault();
		defaults.validate();
		writeConfigSync(defaults);
		return defaults;
	}

	public CompletableFuture<Void> saveConfigAsync(LauncherConfig config) {
		LauncherConfig snapshot = config != null ? config.copy() : LauncherConfig.createDefault();
		return CompletableFuture.runAsync(() -> writeConfigSync(snapshot), IO_EXECUTOR);
	}

	private synchronized void writeConfigSync(LauncherConfig config) {
		try {
			Path configPath = getConfigFilePath();
			Files.createDirectories(configPath.getParent());
			String json = GSON.toJson(config);
			Files.writeString(configPath, json, StandardCharsets.UTF_8);
		} catch (IOException ex) {
			System.err.println("Error guardando launcher_config.json: " + ex.getMessage());
		}
	}
}
