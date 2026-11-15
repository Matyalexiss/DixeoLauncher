package com.shadow.dixeolauncher.util;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.shadow.dixeolauncher.model.ModpackManifest;
import com.shadow.dixeolauncher.service.updater.ModpackSyncService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

// Utilidad CLI para escanear ExportModpack, aplanar assets sin colisiones y generar manifest.json
public final class ManifestGenerator {

	private static final Path DEFAULT_SOURCE_DIR = Paths.get("C:\\Users\\Mathias\\Desktop\\ExportModpack");
	private static final Path DEFAULT_OUTPUT_DIR = Paths
			.get("C:\\Users\\Mathias\\Desktop\\ExportModpack_ReleaseAssets");
	private static final String RELEASE_DOWNLOAD_BASE_URL = "https://github.com/Matyalexiss/Modpack/releases/download/v1.0.2.1/";
	private static final String MODPACK_VERSION = "1.0.2.1";
	private static final String MINECRAFT_VERSION = "1.21.4";

	private ManifestGenerator() {
	}

	public static void main(String[] args) throws IOException {
		Path sourceDir = args.length > 0 ? Paths.get(args[0]) : DEFAULT_SOURCE_DIR;
		Path outputDir = args.length > 1 ? Paths.get(args[1]) : DEFAULT_OUTPUT_DIR;

		if (!Files.isDirectory(sourceDir)) {
			throw new IllegalStateException("No existe la carpeta origen: " + sourceDir);
		}

		// Limpia o crea carpeta de salida para evitar archivos obsoletos de ejecuciones
		// previas
		prepareOutputDirectory(outputDir);

		List<Path> files;
		try (Stream<Path> walk = Files.walk(sourceDir)) {
			files = walk
					.filter(Files::isRegularFile)
					.filter(p -> !shouldIgnore(p))
					.sorted(Comparator.comparing(p -> normalizeRelativePath(sourceDir, p)))
					.toList();
		}

		// Conteo previo por nombre base (normalizado sin espacios) para detectar
		// colisiones
		Map<String, Integer> baseNameCounts = new HashMap<>();
		for (Path file : files) {
			String sanitizedBase = sanitizeForReleaseAsset(file.getFileName().toString());
			baseNameCounts.merge(sanitizedBase.toLowerCase(Locale.ROOT), 1, Integer::sum);
		}

		Set<String> usedFlatNames = new HashSet<>();
		List<ModpackManifest.ModEntry> entries = new ArrayList<>(files.size());

		for (Path file : files) {
			String relativePath = normalizeRelativePath(sourceDir, file);
			String originalName = file.getFileName().toString();
			String flatName = resolveUniqueFlatName(sourceDir, file, baseNameCounts, usedFlatNames);

			Path flatTarget = outputDir.resolve(flatName);
			Files.copy(file, flatTarget, StandardCopyOption.REPLACE_EXISTING);

			String sha256 = ModpackSyncService.computeSha256(file);
			long sizeBytes = Files.size(file);
			String url = RELEASE_DOWNLOAD_BASE_URL + flatName;

			entries.add(new ModpackManifest.ModEntry(
					originalName,
					relativePath,
					url,
					sha256,
					sizeBytes));
		}

		ModpackManifest manifest = new ModpackManifest();
		manifest.setModpackVersion(MODPACK_VERSION);
		manifest.setMinecraftVersion(MINECRAFT_VERSION);
		manifest.setMods(entries);

		Path manifestPath = outputDir.resolve("manifest.json");
		Gson gson = new GsonBuilder().setPrettyPrinting().create();
		Files.writeString(manifestPath, gson.toJson(manifest) + System.lineSeparator(), StandardCharsets.UTF_8);

		System.out.println("ManifestGenerator completado:");
		System.out.println("  Origen: " + sourceDir);
		System.out.println("  Salida: " + outputDir);
		System.out.println("  Archivos procesados: " + entries.size());
		System.out.println("  Manifest generado: " + manifestPath);
	}

	private static boolean shouldIgnore(Path file) {
		String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
		return name.equals("manifest.json") || name.endsWith(".psd") || name.endsWith(".tmp");
	}

	private static String normalizeRelativePath(Path root, Path file) {
		return root.relativize(file).toString().replace('\\', '/');
	}

	private static String sanitizeForReleaseAsset(String name) {
		// GitHub Releases reemplaza espacios por puntos; normalizarlos a '_' evita 404
		// al descargar
		return name.replace(' ', '_');
	}

	private static String resolveUniqueFlatName(
			Path sourceDir,
			Path file,
			Map<String, Integer> baseNameCounts,
			Set<String> usedFlatNames) {
		String baseName = sanitizeForReleaseAsset(file.getFileName().toString());
		boolean hasCollision = baseNameCounts.getOrDefault(baseName.toLowerCase(Locale.ROOT), 0) > 1;

		String candidate = baseName;
		if (hasCollision || usedFlatNames.contains(candidate.toLowerCase(Locale.ROOT))) {
			Path rel = sourceDir.relativize(file);
			int count = rel.getNameCount();
			// Antepone carpeta padre (y ancestros adicionales si persiste colision en
			// arboles profundos)
			StringBuilder prefix = new StringBuilder();
			for (int i = count - 2; i >= 0; i--) {
				String segment = sanitizeForReleaseAsset(rel.getName(i).toString());
				if (prefix.isEmpty()) {
					prefix.append(segment);
				} else {
					prefix.insert(0, segment + "_");
				}
				candidate = prefix + "_" + baseName;
				if (!usedFlatNames.contains(candidate.toLowerCase(Locale.ROOT))) {
					break;
				}
			}
		}

		// Respaldo final si aun hubiera colision exacta
		if (usedFlatNames.contains(candidate.toLowerCase(Locale.ROOT))) {
			int suffix = 2;
			String uniqueCandidate;
			do {
				uniqueCandidate = suffix + "_" + candidate;
				suffix++;
			} while (usedFlatNames.contains(uniqueCandidate.toLowerCase(Locale.ROOT)));
			candidate = uniqueCandidate;
		}

		usedFlatNames.add(candidate.toLowerCase(Locale.ROOT));
		return candidate;
	}

	private static void prepareOutputDirectory(Path outputDir) throws IOException {
		if (Files.isDirectory(outputDir)) {
			try (Stream<Path> walk = Files.walk(outputDir)) {
				List<Path> toDelete = walk
						.filter(p -> !p.equals(outputDir))
						.sorted(Comparator.reverseOrder())
						.toList();
				for (Path path : toDelete) {
					Files.deleteIfExists(path);
				}
			}
		} else {
			Files.createDirectories(outputDir);
		}
	}
}