package com.shadow.dixeolauncher.service.minecraft;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.shadow.dixeolauncher.model.LauncherConfig;
import javafx.application.Platform;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

// Servicio de resolucion de librerias Fabric/1.21.4 con Gson y lanzamiento optimizado mediante ProcessBuilder
public final class MinecraftLaunchService {

	public static final String MINECRAFT_VERSION = "1.21.4";
	public static final String FABRIC_MAIN_CLASS = "net.fabricmc.loader.impl.launch.knot.KnotClient";
	public static final String EVENT_SERVER_ADDRESS = "";
	public static final String OPTIMAL_JVM_ARGS =
		"-XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=50 "
		+ "-XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC "
		+ "-XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 "
		+ "-XX:G1HeapRegionSize=8M -XX:G1ReservePercent=20 "
		+ "-XX:InitiatingHeapOccupancyPercent=15";

	private static final List<String> PREFERRED_VERSION_IDS = List.of(
		"Escondidas",
		"EscondidasMola",
		"fabric-loader-0.16.10-1.21.4",
		"1.21.4-fabric",
		"1.21.4"
	);

	public record LaunchOutcome(
		boolean processStarted,
		String statusMessage,
		Path commandScriptPath
	) {
	}

	private static final ExecutorService LAUNCH_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "DixeoLauncher-McLaunch");
		t.setDaemon(true);
		return t;
	});

	public CompletableFuture<LaunchOutcome> launchGameAsync(
		LauncherConfig config,
		String resolvedAssetIndexId,
		Consumer<String> statusCallback
	) {
		return launchGameAsync(config, resolvedAssetIndexId, statusCallback, null);
	}

	public CompletableFuture<LaunchOutcome> launchGameAsync(
		LauncherConfig config,
		String resolvedAssetIndexId,
		Consumer<String> statusCallback,
		Consumer<String> onEarlyCrash
	) {
		return CompletableFuture.supplyAsync(
			() -> launchInternal(config, resolvedAssetIndexId, statusCallback, onEarlyCrash),
			LAUNCH_EXECUTOR
		);
	}

	private LaunchOutcome launchInternal(
		LauncherConfig config,
		String resolvedAssetIndexId,
		Consumer<String> statusCallback,
		Consumer<String> onEarlyCrash
	) {
		Path instanceDir = Paths.get(config.getInstanceDirectory()).toAbsolutePath().normalize();
		Path baseDir = instanceDir.getParent() != null ? instanceDir.getParent() : instanceDir;
		Path versionsDir = instanceDir.resolve("versions");
		Path librariesDir = instanceDir.resolve("libraries");
		Path assetsDir = instanceDir.resolve("assets");
		Path logsDir = instanceDir.resolve("logs");

		try {
			Files.createDirectories(instanceDir);
			Files.createDirectories(versionsDir);
			Files.createDirectories(librariesDir);
			Files.createDirectories(assetsDir);
			Files.createDirectories(logsDir);
		} catch (IOException ex) {
			return new LaunchOutcome(false, "Error creando carpetas de instancia: " + ex.getMessage(), null);
		}

		reportStatus(statusCallback, "Resolviendo classpath Fabric 1.21.4...");

		Path activeVersionJson = findActiveVersionJson(versionsDir);
		Path nativesDir = resolveNativesDir(versionsDir, activeVersionJson, instanceDir);
		ensureNativesExtracted(librariesDir, nativesDir);

		VersionResolution resolution = new VersionResolution();
		if (activeVersionJson != null) {
			parseVersionJsonRecursive(activeVersionJson, versionsDir, librariesDir, resolution, new HashSet<>());
		}

		String effectiveAssetIndex = resolveEffectiveAssetIndex(resolution.assetIndexId, resolvedAssetIndexId, assetsDir);
		List<String> command = buildLaunchCommand(config, instanceDir, nativesDir, assetsDir, versionsDir, activeVersionJson, resolution, effectiveAssetIndex);

		Path scriptPath = logsDir.resolve("last_launch_command.txt");
		writeLaunchPreview(scriptPath, command);

		boolean hasExecutableGame = activeVersionJson != null && !resolution.libraryJars.isEmpty();
		if (!hasExecutableGame) {
			String readyMsg = "Listo (faltan archivos Fabric 1.21.4 en instancia)";
			reportStatus(statusCallback, readyMsg);
			return new LaunchOutcome(false, readyMsg, scriptPath);
		}

		try {
			ensureOfficialServerInServersDat(instanceDir, config.getServerAddress());
			reportStatus(statusCallback, "Iniciando Minecraft 1.21.4 (Fabric)...");
			Path logFile = baseDir.resolve("minecraft_log.txt");
			ProcessBuilder pb = new ProcessBuilder(command);
			pb.directory(instanceDir.toFile());
			pb.environment().put("JAVA_TOOL_OPTIONS", "-Dorg.lwjgl.librarypath=" + nativesDir.toAbsolutePath());
			pb.redirectErrorStream(true);
			pb.redirectOutput(logFile.toFile());
			Process process = pb.start();

			if (onEarlyCrash != null) {
				monitorEarlyCrash(process, logFile, onEarlyCrash);
			}

			String launchedMsg = "Minecraft 1.21.4 iniciado para " + config.getUsername();
			reportStatus(statusCallback, launchedMsg);
			return new LaunchOutcome(true, launchedMsg, scriptPath);
		} catch (IOException ex) {
			String errMsg = "No se pudo lanzar Minecraft: " + ex.getMessage();
			reportStatus(statusCallback, errMsg);
			return new LaunchOutcome(false, errMsg, scriptPath);
		}
	}

	private List<String> buildLaunchCommand(
		LauncherConfig config,
		Path instanceDir,
		Path nativesDir,
		Path assetsDir,
		Path versionsDir,
		Path activeVersionJson,
		VersionResolution resolution,
		String assetIndexId
	) {
		List<String> cmd = new ArrayList<>();
		cmd.add(resolveJavaExecutable(instanceDir));

		// Memoria RAM y argumentos JVM internos de alto rendimiento (-Xms512M evita fallo de pagefile en Windows)
		int ramMb = config.getRamMb();
		if (ramMb % 1024 == 0) {
			int ramGb = ramMb / 1024;
			cmd.add("-Xmx" + ramGb + "G");
		} else {
			cmd.add("-Xmx" + ramMb + "M");
		}
		cmd.add("-Xms512M");
		cmd.add("-Xss4M");

		Arrays.stream(OPTIMAL_JVM_ARGS.split("\\s+"))
			.filter(arg -> !arg.isBlank())
			.forEach(cmd::add);

		cmd.add("-DFabricMcEmu=net.minecraft.client.main.Main");
		cmd.add("-Djava.library.path=" + nativesDir.toAbsolutePath());
		cmd.add("-Dminecraft.launcher.brand=DixeoLauncher");
		cmd.add("-Dminecraft.launcher.version=1.0.0");

		// Classpath construido desde JSON de Fabric + 1.21.4
		cmd.add("-cp");
		cmd.add(buildClasspath(versionsDir, activeVersionJson, resolution));

		String mainClass = resolution.mainClass != null && !resolution.mainClass.isBlank()
			? resolution.mainClass
			: FABRIC_MAIN_CLASS;
		cmd.add(mainClass);

		String username = config.getUsername() != null && !config.getUsername().isBlank()
			? config.getUsername().trim()
			: "Jugador";
		String offlineUuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + username).getBytes(StandardCharsets.UTF_8))
			.toString()
			.replace("-", "");

		cmd.add("--username");
		cmd.add(username);
		cmd.add("--version");
		cmd.add(MINECRAFT_VERSION);
		cmd.add("--gameDir");
		cmd.add(instanceDir.toString());
		cmd.add("--assetsDir");
		cmd.add(assetsDir.toString());
		cmd.add("--assetIndex");
		cmd.add(assetIndexId);
		cmd.add("--uuid");
		cmd.add(offlineUuid);
		cmd.add("--accessToken");
		cmd.add("0");
		cmd.add("--userType");
		cmd.add("legacy");
		cmd.add("--versionType");
		cmd.add("release");
		cmd.add("--width");
		cmd.add(String.valueOf(config.getResolutionWidth()));
		cmd.add("--height");
		cmd.add(String.valueOf(config.getResolutionHeight()));

		if (!EVENT_SERVER_ADDRESS.isBlank()) {
			cmd.add("--quickPlayMultiplayer");
			cmd.add(EVENT_SERVER_ADDRESS);
		}

		return cmd;
	}

	private void parseVersionJsonRecursive(
		Path jsonFile,
		Path versionsDir,
		Path librariesDir,
		VersionResolution resolution,
		Set<String> visited
	) {
		if (jsonFile == null || !Files.isRegularFile(jsonFile)) {
			return;
		}
		String canonicalKey = jsonFile.toAbsolutePath().normalize().toString();
		if (!visited.add(canonicalKey)) {
			return;
		}

		try {
			String content = Files.readString(jsonFile, StandardCharsets.UTF_8);
			JsonObject root = JsonParser.parseString(content).getAsJsonObject();

			if (root.has("inheritsFrom") && !root.get("inheritsFrom").isJsonNull()) {
				String parentId = root.get("inheritsFrom").getAsString();
				Path parentJson = versionsDir.resolve(parentId).resolve(parentId + ".json");
				parseVersionJsonRecursive(parentJson, versionsDir, librariesDir, resolution, visited);
			}

			if (root.has("mainClass") && !root.get("mainClass").isJsonNull()) {
				resolution.mainClass = root.get("mainClass").getAsString();
			}

			if (root.has("assetIndex") && root.get("assetIndex").isJsonObject()) {
				JsonObject ai = root.getAsJsonObject("assetIndex");
				if (ai.has("id") && !ai.get("id").isJsonNull()) {
					resolution.assetIndexId = ai.get("id").getAsString();
				}
			} else if (root.has("assets") && !root.get("assets").isJsonNull()) {
				resolution.assetIndexId = root.get("assets").getAsString();
			}

			if (root.has("libraries") && root.get("libraries").isJsonArray()) {
				JsonArray libs = root.getAsJsonArray("libraries");
				for (JsonElement el : libs) {
					if (!el.isJsonObject()) {
						continue;
					}
					JsonObject libObj = el.getAsJsonObject();
					if (!isLibraryAllowedOnWindows(libObj)) {
						continue;
					}
					if (!libObj.has("name") || libObj.get("name").isJsonNull()) {
						continue;
					}
					String coords = libObj.get("name").getAsString();
					Path jarPath = resolveMavenJarPath(librariesDir, coords);
					if (jarPath != null && Files.isRegularFile(jarPath)) {
						String dedupKey = extractArtifactKey(coords);
						resolution.libraryJars.put(dedupKey, jarPath);
					}
				}
			}
		} catch (Exception ignored) {
		}
	}

	private boolean isLibraryAllowedOnWindows(JsonObject libObj) {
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
				String osName = os.has("name") ? os.get("name").getAsString() : "";
				matchesOs = "windows".equalsIgnoreCase(osName);
			}
			if (matchesOs) {
				allowed = "allow".equalsIgnoreCase(action);
			}
		}
		return allowed;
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

	private String extractArtifactKey(String coords) {
		String[] parts = coords.split(":");
		if (parts.length < 2) {
			return coords;
		}
		String classifier = parts.length > 3 ? parts[3] : "";
		return parts[0] + ":" + parts[1] + ":" + classifier;
	}

	private Path findActiveVersionJson(Path versionsDir) {
		for (String id : PREFERRED_VERSION_IDS) {
			Path candidate = versionsDir.resolve(id).resolve(id + ".json");
			if (Files.isRegularFile(candidate)) {
				return candidate;
			}
		}

		if (!Files.isDirectory(versionsDir)) {
			return null;
		}
		try (Stream<Path> dirs = Files.list(versionsDir)) {
			for (Path dir : dirs.filter(Files::isDirectory).toList()) {
				Path json = dir.resolve(dir.getFileName() + ".json");
				if (Files.isRegularFile(json)) {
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

	private Path resolveNativesDir(Path versionsDir, Path activeVersionJson, Path instanceDir) {
		if (activeVersionJson != null && activeVersionJson.getParent() != null) {
			Path candidate = activeVersionJson.getParent().resolve("natives");
			try {
				Files.createDirectories(candidate);
				return candidate;
			} catch (IOException ignored) {
			}
		}
		Path fallback = instanceDir.resolve("natives");
		try {
			Files.createDirectories(fallback);
		} catch (IOException ignored) {
		}
		return fallback;
	}

	private String buildClasspath(Path versionsDir, Path activeVersionJson, VersionResolution resolution) {
		List<String> cpEntries = new ArrayList<>();
		if (activeVersionJson != null && activeVersionJson.getParent() != null) {
			String folderName = activeVersionJson.getParent().getFileName().toString();
			Path activeJar = activeVersionJson.getParent().resolve(folderName + ".jar");
			if (Files.isRegularFile(activeJar)) {
				cpEntries.add(activeJar.toAbsolutePath().toString());
			}
		}
		Path vanillaJar = versionsDir.resolve(MINECRAFT_VERSION).resolve(MINECRAFT_VERSION + ".jar");
		if (Files.isRegularFile(vanillaJar)) {
			String vanillaPath = vanillaJar.toAbsolutePath().toString();
			if (!cpEntries.contains(vanillaPath)) {
				cpEntries.add(vanillaPath);
			}
		}
		for (Path libJar : resolution.libraryJars.values()) {
			cpEntries.add(libJar.toAbsolutePath().toString());
		}
		return String.join(File.pathSeparator, cpEntries);
	}

	private String resolveEffectiveAssetIndex(String fromVersionJson, String fromSync, Path assetsDir) {
		if (fromVersionJson != null && !fromVersionJson.isBlank()) {
			return fromVersionJson;
		}
		if (fromSync != null && !fromSync.isBlank()) {
			return fromSync;
		}
		if (Files.isRegularFile(assetsDir.resolve("indexes").resolve("17.json"))) {
			return "17";
		}
		if (Files.isRegularFile(assetsDir.resolve("indexes").resolve("19.json"))) {
			return "19";
		}
		return "17";
	}

	private String resolveJavaExecutable(Path instanceDir) {
		Path portableJavaw = instanceDir.resolve("runtime").resolve("bin").resolve("javaw.exe");
		if (Files.isRegularFile(portableJavaw)) {
			return portableJavaw.toAbsolutePath().toString();
		}

		String javaHome = System.getProperty("java.home");
		Path binDir = Paths.get(javaHome, "bin");
		Path winExe = binDir.resolve("javaw.exe");
		if (Files.isRegularFile(winExe)) {
			return winExe.toString();
		}
		return binDir.resolve("java").toString();
	}

	private void writeLaunchPreview(Path scriptPath, List<String> command) {
		try {
			String formatted = command.stream()
				.map(arg -> arg.contains(" ") ? "\"" + arg + "\"" : arg)
				.collect(Collectors.joining(" "));
			Files.writeString(scriptPath, formatted + System.lineSeparator(), StandardCharsets.UTF_8);
		} catch (IOException ignored) {
		}
	}

	private void ensureNativesExtracted(Path librariesDir, Path nativesDir) {
		try {
			Files.createDirectories(nativesDir);
			if (Files.isRegularFile(nativesDir.resolve("lwjgl.dll")) || !Files.isDirectory(librariesDir)) {
				return;
			}

			List<Path> nativeJars;
			try (Stream<Path> walk = Files.walk(librariesDir)) {
				nativeJars = walk
					.filter(Files::isRegularFile)
					.filter(p -> {
						String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
						return name.endsWith("-natives-windows.jar");
					})
					.toList();
			}

			for (Path jar : nativeJars) {
				try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(jar))) {
					ZipEntry entry;
					while ((entry = zis.getNextEntry()) != null) {
						if (!entry.isDirectory() && entry.getName().toLowerCase(Locale.ROOT).endsWith(".dll")) {
							String fileName = Paths.get(entry.getName()).getFileName().toString();
							Path target = nativesDir.resolve(fileName);
							Files.copy(zis, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
						}
						zis.closeEntry();
					}
				} catch (IOException ignored) {
				}
			}
		} catch (IOException ignored) {
		}
	}

	private void monitorEarlyCrash(Process process, Path logFile, Consumer<String> onEarlyCrash) {
		Thread watcher = new Thread(() -> {
			try {
				boolean exited = process.waitFor(5, TimeUnit.SECONDS);
				if (exited && process.exitValue() != 0) {
					String tail = readLogTail(logFile, 20);
					Platform.runLater(() -> onEarlyCrash.accept(tail));
				}
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}, "DixeoLauncher-CrashWatcher");
		watcher.setDaemon(true);
		watcher.start();
	}

	private String readLogTail(Path logFile, int maxLines) {
		if (!Files.isRegularFile(logFile)) {
			return "No se encontro minecraft_log.txt.";
		}
		try {
			List<String> lines = Files.readAllLines(logFile, StandardCharsets.ISO_8859_1);
			int fromIndex = Math.max(0, lines.size() - maxLines);
			return String.join(System.lineSeparator(), lines.subList(fromIndex, lines.size()));
		} catch (IOException ex) {
			return "No se pudo leer minecraft_log.txt: " + ex.getMessage();
		}
	}

	private void ensureOfficialServerInServersDat(Path instanceDir, String configuredAddress) {
		String serverIp = (configuredAddress == null || configuredAddress.isBlank())
				? LauncherConfig.DEFAULT_SERVER_ADDRESS
				: configuredAddress.trim();
		Path serversDat = instanceDir.resolve("servers.dat");
		try {
			if (Files.exists(serversDat)) {
				byte[] existing = Files.readAllBytes(serversDat);
				String raw = new String(existing, StandardCharsets.UTF_8);
				if (raw.contains(serverIp)) {
					return;
				}
			}
			try (java.io.DataOutputStream dos = new java.io.DataOutputStream(
					new java.io.BufferedOutputStream(Files.newOutputStream(serversDat)))) {
				// TAG_Compound raíz ""
				dos.writeByte(0x0A);
				dos.writeUTF("");
				// TAG_List "servers" de TAG_Compound (1 elemento)
				dos.writeByte(0x09);
				dos.writeUTF("servers");
				dos.writeByte(0x0A);
				dos.writeInt(1);
				// Entrada del servidor oficial
				dos.writeByte(0x08);
				dos.writeUTF("name");
				dos.writeUTF("Las Escondidas Simbólicas");
				dos.writeByte(0x08);
				dos.writeUTF("ip");
				dos.writeUTF(serverIp);
				dos.writeByte(0x01);
				dos.writeUTF("acceptTextures");
				dos.writeByte(1);
				// TAG_End del elemento y de la raíz
				dos.writeByte(0x00);
				dos.writeByte(0x00);
			}
		} catch (IOException ignored) {
			// No bloquea el lanzamiento si servers.dat no se pudo escribir
		}
	}

	private void reportStatus(Consumer<String> statusCallback, String message) {
		if (statusCallback != null) {
			Platform.runLater(() -> statusCallback.accept(message));
		}
	}

	private static final class VersionResolution {
		String mainClass;
		String assetIndexId;
		final Map<String, Path> libraryJars = new LinkedHashMap<>();
	}
}
