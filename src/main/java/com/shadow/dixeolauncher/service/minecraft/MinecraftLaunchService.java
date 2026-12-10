package com.shadow.dixeolauncher.service.minecraft;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.shadow.dixeolauncher.model.LauncherConfig;
import com.shadow.dixeolauncher.service.diagnostic.DiagnosticService;
import com.shadow.dixeolauncher.service.updater.JavaRuntimeService;
import com.shadow.dixeolauncher.service.updater.MojangLibrariesService;
import javafx.application.Platform;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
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
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

// Servicio de resolucion de librerias Fabric/1.21.4 con Gson y lanzamiento optimizado mediante ProcessBuilder
public final class MinecraftLaunchService {

	public static final String MINECRAFT_VERSION = "1.21.4";
	public static final String FABRIC_MAIN_CLASS = "net.fabricmc.loader.impl.launch.knot.KnotClient";
	public static final String EVENT_SERVER_ADDRESS = "";
	public static final String OPTIMAL_JVM_ARGS = "-XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=50 "
			+ "-XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC "
			+ "-XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 "
			+ "-XX:G1HeapRegionSize=8M -XX:G1ReservePercent=20 "
			+ "-XX:InitiatingHeapOccupancyPercent=15";

	private static final List<String> PREFERRED_VERSION_IDS = List.of(
			"Escondidas",
			"EscondidasMola",
			"1.21.4-fabric");

	public record LaunchOutcome(
			boolean processStarted,
			String statusMessage,
			Path commandScriptPath,
			Process process) {
	}

	private static final ExecutorService LAUNCH_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "DixeoLauncher-McLaunch");
		t.setDaemon(true);
		return t;
	});

	public CompletableFuture<LaunchOutcome> launchGameAsync(
			LauncherConfig config,
			String resolvedAssetIndexId,
			Consumer<String> statusCallback) {
		return launchGameAsync(config, resolvedAssetIndexId, statusCallback, null);
	}

	public CompletableFuture<LaunchOutcome> launchGameAsync(
			LauncherConfig config,
			String resolvedAssetIndexId,
			Consumer<String> statusCallback,
			Consumer<String> onEarlyCrash) {
		return CompletableFuture.supplyAsync(
				() -> launchInternal(config, resolvedAssetIndexId, statusCallback, onEarlyCrash),
				LAUNCH_EXECUTOR);
	}

	private LaunchOutcome launchInternal(
			LauncherConfig config,
			String resolvedAssetIndexId,
			Consumer<String> statusCallback,
			Consumer<String> onEarlyCrash) {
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
			return new LaunchOutcome(false, "Error creando carpetas de instancia: " + ex.getMessage(), null, null);
		}

		reportStatus(statusCallback, "Validando entorno Java 21 y classpath Fabric 1.21.4...");

		Path javaExecutable = resolveValidJava21Executable(instanceDir);
		if (javaExecutable == null) {
			String err = "No se encontro una instalacion valida de Java 21 (portable ni del sistema).";
			writeLaunchLogError(logsDir.resolve("launcher-game.log"), err);
			reportStatus(statusCallback, err);
			return new LaunchOutcome(false, err, null, null);
		}

		Path activeVersionJson = findActiveVersionJson(versionsDir);
		VersionResolution resolution = new VersionResolution();
		if (activeVersionJson != null) {
			parseVersionJsonRecursive(activeVersionJson, versionsDir, librariesDir, resolution, new HashSet<>());
		}

		Path vanillaJar = versionsDir.resolve(MINECRAFT_VERSION).resolve(MINECRAFT_VERSION + ".jar");
		List<Path> corruptToDelete = deleteCorruptLibraries(resolution);
		List<Path> missingLibraries = findMissingRequiredLibraries(resolution);
		List<Path> classpathEntries = collectClasspathEntries(versionsDir, activeVersionJson, resolution);

		// Red de seguridad: si falta 1.21.4.jar, Fabric o alguna libreria requerida
		// esta ausente/corrupta, re-descargar
		if (activeVersionJson == null
				|| !isValidJarFile(vanillaJar)
				|| !corruptToDelete.isEmpty()
				|| !missingLibraries.isEmpty()
				|| resolution.libraryJars.isEmpty()
				|| !hasFabricLoaderAndKnot(classpathEntries)) {
			if (!isValidJarFile(vanillaJar) && Files.isRegularFile(vanillaJar)) {
				try {
					Files.deleteIfExists(vanillaJar);
				} catch (IOException ignored) {
				}
			}
			reportStatus(statusCallback, "Descargando librerias faltantes de Minecraft 1.21.4 + Fabric...");
			try {
				new MojangLibrariesService().syncLibraries(instanceDir,
						(pct, msg) -> reportStatus(statusCallback, msg));
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return new LaunchOutcome(false, "Descarga de librerias interrumpida.", null, null);
			} catch (Exception ex) {
				String err = "Error descargando librerias 1.21.4 + Fabric: " + ex.getMessage();
				writeLaunchLogError(logsDir.resolve("launcher-game.log"), err);
				reportStatus(statusCallback, err);
				return new LaunchOutcome(false, err, null, null);
			}

			activeVersionJson = findActiveVersionJson(versionsDir);
			resolution = new VersionResolution();
			if (activeVersionJson != null) {
				parseVersionJsonRecursive(activeVersionJson, versionsDir, librariesDir, resolution, new HashSet<>());
			}
			deleteCorruptLibraries(resolution);
			missingLibraries = findMissingRequiredLibraries(resolution);
			classpathEntries = collectClasspathEntries(versionsDir, activeVersionJson, resolution);
		}

		Path nativesDir = resolveNativesDir(versionsDir, activeVersionJson, instanceDir);
		ensureNativesExtracted(librariesDir, nativesDir);

		String effectiveAssetIndex = resolveEffectiveAssetIndex(resolution.assetIndexId, resolvedAssetIndexId,
				assetsDir);
		String classpath = classpathEntries.stream()
				.map(p -> p.toAbsolutePath().normalize().toString())
				.collect(Collectors.joining(File.pathSeparator));
		List<String> command = buildLaunchCommand(
				javaExecutable.toAbsolutePath().toString(),
				config,
				instanceDir,
				nativesDir,
				assetsDir,
				classpath,
				resolution,
				effectiveAssetIndex);

		Path scriptPath = logsDir.resolve("last_launch_command.txt");
		writeLaunchPreview(scriptPath, command);

		String validationError = validateLaunchClasspath(activeVersionJson, vanillaJar, classpath, classpathEntries,
				missingLibraries);
		if (validationError != null) {
			writeLaunchLogError(logsDir.resolve("launcher-game.log"), validationError);
			reportStatus(statusCallback, validationError);
			return new LaunchOutcome(false, validationError, scriptPath, null);
		}

		try {
			ensureOfficialServerInServersDat(instanceDir, config.getServerAddress());
			reportStatus(statusCallback, "Iniciando Minecraft 1.21.4 (Fabric)...");
			Path logFile = logsDir.resolve("launcher-game.log");
			writeLaunchLogHeader(logFile, javaExecutable, config.getRamMb(), classpathEntries.size());

			ProcessBuilder pb = new ProcessBuilder(command);
			pb.directory(instanceDir.toFile());
			sanitizeJavaEnvironment(pb.environment());
			pb.redirectErrorStream(true);
			pb.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()));
			Process process = pb.start();

			if (onEarlyCrash != null) {
				monitorEarlyCrash(process, logFile, onEarlyCrash);
			}

			String launchedMsg = "Minecraft 1.21.4 iniciado para " + config.getUsername();
			reportStatus(statusCallback, launchedMsg);
			return new LaunchOutcome(true, launchedMsg, scriptPath, process);
		} catch (IOException ex) {
			String errMsg = "No se pudo lanzar Minecraft: " + ex.getMessage();
			writeLaunchLogError(logsDir.resolve("launcher-game.log"), errMsg);
			reportStatus(statusCallback, errMsg);
			return new LaunchOutcome(false, errMsg, scriptPath, null);
		}
	}

	private List<String> buildLaunchCommand(
			String javaExecutable,
			LauncherConfig config,
			Path instanceDir,
			Path nativesDir,
			Path assetsDir,
			String classpath,
			VersionResolution resolution,
			String assetIndexId) {
		List<String> cmd = new ArrayList<>();
		cmd.add(javaExecutable);

		// Memoria RAM y argumentos JVM internos de alto rendimiento (-Xms512M evita
		// fallo de pagefile en Windows)
		int ramMb = config.getRamMb();
		if (ramMb % 1024 == 0) {
			int ramGb = ramMb / 1024;
			cmd.add("-Xmx" + ramGb + "G");
		} else {
			cmd.add("-Xmx" + ramMb + "M");
		}
		cmd.add("-Xms512M");
		cmd.add("-Xss4M");

		if (config.isOptimizeJvm()) {
			Arrays.stream(OPTIMAL_JVM_ARGS.split("\\s+"))
					.filter(arg -> !arg.isBlank())
					.forEach(cmd::add);
		}

		cmd.add("-DFabricMcEmu=net.minecraft.client.main.Main");
		cmd.add("-Djava.library.path=" + nativesDir.toAbsolutePath());
		cmd.add("-Dorg.lwjgl.librarypath=" + nativesDir.toAbsolutePath());
		cmd.add("-Dminecraft.launcher.brand=DixeoLauncher");
		cmd.add("-Dminecraft.launcher.version=1.0.3");

		// Classpath construido desde JSON de Fabric + 1.21.4
		cmd.add("-cp");
		cmd.add(classpath);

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
		if (config.isFullscreen()) {
			cmd.add("--fullscreen");
		}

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
			Set<String> visited) {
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
					Path jarPath = resolveLibraryJarPath(librariesDir, libObj, coords);
					if (jarPath != null) {
						String dedupKey = extractArtifactKey(coords);
						resolution.requiredLibraries.put(dedupKey, jarPath);
						if (isNonEmptyFile(jarPath)) {
							resolution.libraryJars.put(dedupKey, jarPath);
						}
					}
				}
			}
		} catch (Exception ignored) {
		}
	}

	private boolean isLibraryAllowedOnWindows(JsonObject libObj) {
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

	private Path resolveLibraryJarPath(Path librariesDir, JsonObject libObj, String coords) {
		if (libObj.has("downloads") && libObj.get("downloads").isJsonObject()) {
			JsonObject downloads = libObj.getAsJsonObject("downloads");
			if (downloads.has("artifact") && downloads.get("artifact").isJsonObject()) {
				JsonObject artifact = downloads.getAsJsonObject("artifact");
				if (artifact.has("path") && !artifact.get("path").getAsString().isBlank()) {
					String relPath = artifact.get("path").getAsString().replace('\\', '/');
					Path resolved = librariesDir.resolve(relPath).normalize();
					if (resolved.startsWith(librariesDir)) {
						return resolved;
					}
				}
			}
		}
		return resolveMavenJarPath(librariesDir, coords);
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
		Path vanillaFallback = versionsDir.resolve(MINECRAFT_VERSION).resolve(MINECRAFT_VERSION + ".json");
		return Files.isRegularFile(vanillaFallback) ? vanillaFallback : null;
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

	private List<Path> collectClasspathEntries(Path versionsDir, Path activeVersionJson, VersionResolution resolution) {
		Map<String, Path> orderedUnique = new LinkedHashMap<>();
		if (activeVersionJson != null && activeVersionJson.getParent() != null) {
			String folderName = activeVersionJson.getParent().getFileName().toString();
			Path activeJar = activeVersionJson.getParent().resolve(folderName + ".jar");
			if (isNonEmptyFile(activeJar)) {
				Path norm = activeJar.toAbsolutePath().normalize();
				orderedUnique.putIfAbsent(norm.toString(), norm);
			}
		}
		Path vanillaJar = versionsDir.resolve(MINECRAFT_VERSION).resolve(MINECRAFT_VERSION + ".jar");
		if (isNonEmptyFile(vanillaJar)) {
			Path norm = vanillaJar.toAbsolutePath().normalize();
			orderedUnique.putIfAbsent(norm.toString(), norm);
		}
		for (Path libJar : resolution.libraryJars.values()) {
			if (isNonEmptyFile(libJar)) {
				Path norm = libJar.toAbsolutePath().normalize();
				orderedUnique.putIfAbsent(norm.toString(), norm);
			}
		}
		return new ArrayList<>(orderedUnique.values());
	}

	private String validateLaunchClasspath(
			Path activeVersionJson,
			Path vanillaJar,
			String classpath,
			List<Path> classpathEntries,
			List<Path> missingLibraries) {
		if (activeVersionJson == null || !Files.isRegularFile(activeVersionJson)) {
			return "Falta el JSON de perfil Fabric para Minecraft " + MINECRAFT_VERSION + " en versions/.";
		}
		if (missingLibraries != null && !missingLibraries.isEmpty()) {
			String sample = missingLibraries.stream()
					.limit(3)
					.map(p -> p.getFileName().toString())
					.collect(Collectors.joining(", "));
			return "Faltan " + missingLibraries.size() + " librerias requeridas (" + sample
					+ "). Revisa tu conexion a internet.";
		}
		if (classpath == null || classpath.isBlank() || classpathEntries.isEmpty()) {
			return "El classpath (-cp) de Minecraft esta vacio. Revisa la conexion para descargar las librerias.";
		}
		Path normalizedVanilla = vanillaJar.toAbsolutePath().normalize();
		if (!isValidJarFile(normalizedVanilla) || !classpathEntries.contains(normalizedVanilla)) {
			return "Falta o esta corrupto el archivo principal versions/" + MINECRAFT_VERSION + "/" + MINECRAFT_VERSION
					+ ".jar.";
		}
		boolean hasFabricLoader = classpathEntries.stream()
				.anyMatch(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).contains("fabric-loader"));
		if (!hasFabricLoader) {
			return "Falta la libreria fabric-loader en el classpath (libraries/net/fabricmc/fabric-loader).";
		}
		if (!containsKnotClientClass(classpathEntries)) {
			return "No se encontro net.fabricmc.loader.impl.launch.knot.KnotClient dentro del classpath.";
		}
		return null;
	}

	private List<Path> deleteCorruptLibraries(VersionResolution resolution) {
		List<Path> corrupt = new ArrayList<>();
		for (Path lib : resolution.requiredLibraries.values()) {
			if (Files.isRegularFile(lib) && !isValidJarFile(lib)) {
				corrupt.add(lib);
				try {
					Files.deleteIfExists(lib);
				} catch (IOException ignored) {
				}
			}
		}
		return corrupt;
	}

	private List<Path> findMissingRequiredLibraries(VersionResolution resolution) {
		List<Path> missing = new ArrayList<>();
		for (Path lib : resolution.requiredLibraries.values()) {
			if (!isValidJarFile(lib)) {
				missing.add(lib);
			}
		}
		return missing;
	}

	private static boolean isValidJarFile(Path path) {
		if (!isNonEmptyFile(path)) {
			return false;
		}
		if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
			return true;
		}
		try (ZipFile zip = new ZipFile(path.toFile())) {
			return zip.size() > 0;
		} catch (Exception ex) {
			return false;
		}
	}

	private void sanitizeJavaEnvironment(Map<String, String> env) {
		List<String> keysToRemove = env.keySet().stream()
				.filter(k -> {
					String upper = k.toUpperCase(Locale.ROOT);
					return upper.equals("JAVA_TOOL_OPTIONS")
							|| upper.equals("_JAVA_OPTIONS")
							|| upper.equals("JAVA_OPTIONS")
							|| upper.equals("JDK_JAVA_OPTIONS")
							|| upper.equals("CLASSPATH");
				})
				.toList();
		for (String key : keysToRemove) {
			env.remove(key);
		}
	}

	private void writeLaunchLogHeader(Path logFile, Path javaExecutable, int ramMb, int cpCount) {
		try {
			if (logFile.getParent() != null) {
				Files.createDirectories(logFile.getParent());
			}
			StringBuilder sb = new StringBuilder();
			sb.append("====================================================================")
					.append(System.lineSeparator());
			sb.append("DixeoLauncher Launch - ")
					.append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))
					.append(System.lineSeparator());
			sb.append("Java 21: ").append(javaExecutable.toAbsolutePath()).append(System.lineSeparator());
			sb.append("RAM Asignada: ").append(ramMb).append(" MB | Jars en Classpath: ").append(cpCount)
					.append(System.lineSeparator());
			sb.append("====================================================================")
					.append(System.lineSeparator());
			Files.writeString(logFile, sb.toString(), StandardCharsets.UTF_8);
		} catch (IOException ignored) {
		}
	}

	private boolean hasFabricLoaderAndKnot(List<Path> classpathEntries) {
		boolean hasLoader = classpathEntries.stream()
				.anyMatch(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).contains("fabric-loader"));
		return hasLoader && containsKnotClientClass(classpathEntries);
	}

	private boolean containsKnotClientClass(List<Path> classpathEntries) {
		String knotEntry = FABRIC_MAIN_CLASS.replace('.', '/') + ".class";
		for (Path jarPath : classpathEntries) {
			String name = jarPath.getFileName().toString().toLowerCase(Locale.ROOT);
			if (!name.contains("fabric-loader") || !name.endsWith(".jar")) {
				continue;
			}
			try (ZipFile zip = new ZipFile(jarPath.toFile())) {
				if (zip.getEntry(knotEntry) != null) {
					return true;
				}
			} catch (IOException ignored) {
			}
		}
		return false;
	}

	private static boolean isNonEmptyFile(Path path) {
		try {
			return path != null && Files.isRegularFile(path) && Files.size(path) > 0L;
		} catch (IOException ex) {
			return false;
		}
	}

	private static void writeLaunchLogError(Path logFile, String message) {
		try {
			if (logFile.getParent() != null) {
				Files.createDirectories(logFile.getParent());
			}
			Files.writeString(logFile, "[DixeoLauncher ERROR] " + message + System.lineSeparator(),
					StandardCharsets.UTF_8);
		} catch (IOException ignored) {
		}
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

	private Path resolveValidJava21Executable(Path instanceDir) {
		return new JavaRuntimeService().resolveAnyValidJava21(instanceDir);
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
				boolean exited = process.waitFor(7, TimeUnit.SECONDS);
				if (exited && process.exitValue() != 0) {
					String tail = readLogTail(logFile, 24);
					String diagnosis = DiagnosticService.analyzeCrashReason(tail);
					String cleanMsg = (diagnosis != null && !diagnosis.isBlank())
							? diagnosis
							: "Minecraft se cerró inesperadamente al iniciar. Intenta verificar los archivos del modpack desde Configuración.";
					Platform.runLater(() -> onEarlyCrash.accept(cleanMsg));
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
			return "No se encontro launcher-game.log.";
		}
		try {
			List<String> lines = Files.readAllLines(logFile, StandardCharsets.ISO_8859_1);
			int fromIndex = Math.max(0, lines.size() - maxLines);
			return String.join(System.lineSeparator(), lines.subList(fromIndex, lines.size()));
		} catch (IOException ex) {
			return "No se pudo leer launcher-game.log: " + ex.getMessage();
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
		final Map<String, Path> requiredLibraries = new LinkedHashMap<>();
	}
}
