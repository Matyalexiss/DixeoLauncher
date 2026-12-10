package com.shadow.dixeolauncher.service.diagnostic;

import com.shadow.dixeolauncher.model.LauncherConfig;
import com.shadow.dixeolauncher.service.updater.JavaRuntimeService;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

// Utilidad de autodiagnostico del sistema, memoria fisica, reporte en un clic y apertura segura de logs
public final class DiagnosticService {

	private static final DateTimeFormatter TS_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

	private DiagnosticService() {
	}

	public static long detectTotalSystemRamMb() {
		try {
			var osBean = ManagementFactory.getOperatingSystemMXBean();
			if (osBean instanceof com.sun.management.OperatingSystemMXBean sunBean) {
				long totalBytes = sunBean.getTotalMemorySize();
				if (totalBytes > 0) {
					return totalBytes / (1024L * 1024L);
				}
			}
		} catch (Throwable ignored) {
		}
		return 8192L;
	}

	public static int computeSafeMaxRamMb() {
		long totalMb = detectTotalSystemRamMb();
		// Reserva al menos 2048 MB (o 25% en equipos grandes) para Windows y procesos del sistema
		long reserveMb = Math.max(2048L, totalMb / 4L);
		long safeMb = Math.max(LauncherConfig.MIN_RAM_MB, totalMb - reserveMb);
		int clamped = (int) Math.min(LauncherConfig.MAX_RAM_MB, safeMb);
		// Redondea hacia abajo a multiplos de 512 MB
		return Math.max(LauncherConfig.MIN_RAM_MB, (clamped / 512) * 512);
	}

	public static int computeRecommendedRamMb() {
		int safeMax = computeSafeMaxRamMb();
		return Math.min(safeMax, LauncherConfig.DEFAULT_RAM_MB);
	}

	public static String buildFullDiagnosticReport(LauncherConfig config, String serverStatusText) {
		StringBuilder sb = new StringBuilder();
		Path instanceDir = Paths.get(config.getInstanceDirectory()).toAbsolutePath().normalize();
		Path logsDir = instanceDir.resolve("logs");

		sb.append("=== DIAGNOSTICO DIXEO LAUNCHER ===").append(System.lineSeparator());
		sb.append("Fecha: ").append(LocalDateTime.now().format(TS_FORMAT)).append(System.lineSeparator());
		sb.append("Sistema: ").append(System.getProperty("os.name")).append(" ")
			.append(System.getProperty("os.arch")).append(" (")
			.append(System.getProperty("os.version")).append(")").append(System.lineSeparator());
		sb.append("Java Launcher: ").append(System.getProperty("java.version")).append(" (")
			.append(System.getProperty("java.vendor")).append(")").append(System.lineSeparator());

		long totalRamMb = detectTotalSystemRamMb();
		sb.append(String.format(Locale.US, "RAM Sistema: %.1f GB (%d MB) | Asignada MC: %d MB | Max Seguro: %d MB",
			totalRamMb / 1024.0, totalRamMb, config.getRamMb(), computeSafeMaxRamMb())).append(System.lineSeparator());

		JavaRuntimeService javaService = new JavaRuntimeService();
		Path resolvedJava21 = javaService.resolveAnyValidJava21(instanceDir);
		sb.append("Runtime Java 21 MC: ")
			.append(resolvedJava21 != null ? resolvedJava21.toAbsolutePath() : "No detectado aun")
			.append(System.lineSeparator());
		sb.append("Instancia: ").append(instanceDir).append(System.lineSeparator());
		sb.append("Version Modpack Config: ").append(config.getInstalledModpackVersion()).append(System.lineSeparator());
		sb.append("Mods .jar en instancia: ").append(countJars(instanceDir.resolve("mods"))).append(System.lineSeparator());
		sb.append("Librerias .jar en instancia: ").append(countJars(instanceDir.resolve("libraries"))).append(System.lineSeparator());
		sb.append("Estado Servidor: ").append(serverStatusText != null ? serverStatusText : "N/D").append(System.lineSeparator());

		String envWarn = collectJavaEnvWarnings();
		sb.append("Variables globales Java externas: ").append(envWarn.isEmpty() ? "Limpias" : envWarn)
			.append(System.lineSeparator());

		appendFileTail(sb, "ULTIMO launcher-game.log", logsDir.resolve("launcher-game.log"), 35);
		appendFileTail(sb, "ULTIMO latest.log", logsDir.resolve("latest.log"), 25);
		return sb.toString();
	}

	public static String collectJavaEnvWarnings() {
		StringBuilder sb = new StringBuilder();
		for (String key : List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JAVA_OPTIONS", "JDK_JAVA_OPTIONS")) {
			String val = System.getenv(key);
			if (val != null && !val.isBlank()) {
				if (!sb.isEmpty()) sb.append("; ");
				sb.append(key).append("=").append(val);
			}
		}
		return sb.toString();
	}

	public static String analyzeCrashReason(String logText) {
		if (logText == null || logText.isBlank()) {
			return "Minecraft se detuvo inesperadamente antes de completar el inicio.";
		}
		String lower = logText.toLowerCase(Locale.ROOT);
		if (lower.contains("could not reserve enough space") || lower.contains("outofmemoryerror")) {
			return "Memoria RAM insuficiente o demasiado alta para tu PC: ajusta la RAM asignada en Configuración (ej. 3.0 o 4.0 GB).";
		}
		if (lower.contains("noclassdeffounderror") || lower.contains("classnotfoundexception")) {
			return "Falta una librería o recurso de Fabric/Minecraft: usa 'Verificar archivos' en Configuración o pulsa JUGAR de nuevo.";
		}
		if (lower.contains("glfw error") || lower.contains("pixel format not accelerated") || lower.contains("opengl")) {
			return "Error gráfico / OpenGL: actualiza los drivers de tu tarjeta de video e intenta nuevamente.";
		}
		if (lower.contains("incompatible mod") || lower.contains("modresolutionexception")) {
			return "Conflicto de mods detectado en la instancia. Usa 'Verificar archivos' en Configuración para restaurar el modpack.";
		}
		if (lower.contains("unsupportedclassversionerror")) {
			return "Versión de Java incompatible: se requiere Java 21 para Minecraft 1.21.4.";
		}
		return "Minecraft se cerró inesperadamente al iniciar. Intenta verificar los archivos del modpack desde Configuración.";
	}

	public static boolean openDirectory(Path dir) {
		if (dir == null) {
			return false;
		}
		try {
			Files.createDirectories(dir);
		} catch (IOException ignored) {
		}
		File file = dir.toFile();
		try {
			if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
				Desktop.getDesktop().open(file);
				return true;
			}
		} catch (Exception ignored) {
		}
		try {
			String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
			if (os.contains("win")) {
				new ProcessBuilder("explorer.exe", file.getAbsolutePath()).start();
				return true;
			} else if (os.contains("mac")) {
				new ProcessBuilder("open", file.getAbsolutePath()).start();
				return true;
			} else {
				new ProcessBuilder("xdg-open", file.getAbsolutePath()).start();
				return true;
			}
		} catch (Exception ex) {
			return false;
		}
	}

	private static long countJars(Path dir) {
		if (!Files.isDirectory(dir)) {
			return 0L;
		}
		try (Stream<Path> walk = Files.walk(dir)) {
			return walk.filter(Files::isRegularFile)
				.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
				.count();
		} catch (IOException ex) {
			return 0L;
		}
	}

	private static void appendFileTail(StringBuilder sb, String header, Path file, int maxLines) {
		sb.append(System.lineSeparator()).append("--- ").append(header).append(" ---").append(System.lineSeparator());
		if (!Files.isRegularFile(file)) {
			sb.append("(Archivo no encontrado)").append(System.lineSeparator());
			return;
		}
		try {
			List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
			int from = Math.max(0, lines.size() - maxLines);
			for (int i = from; i < lines.size(); i++) {
				sb.append(lines.get(i)).append(System.lineSeparator());
			}
		} catch (IOException ex) {
			try {
				List<String> lines = Files.readAllLines(file, StandardCharsets.ISO_8859_1);
				int from = Math.max(0, lines.size() - maxLines);
				for (int i = from; i < lines.size(); i++) {
					sb.append(lines.get(i)).append(System.lineSeparator());
				}
			} catch (IOException ex2) {
				sb.append("(Error leyendo archivo: ").append(ex2.getMessage()).append(")").append(System.lineSeparator());
			}
		}
	}
}
