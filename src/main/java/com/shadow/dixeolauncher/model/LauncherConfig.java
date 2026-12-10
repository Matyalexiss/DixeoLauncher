package com.shadow.dixeolauncher.model;

import java.nio.file.Paths;

// Configuracion persistente del lanzador almacenada en JSON
public class LauncherConfig {

	public static final int MIN_RAM_MB = 2048;
	public static final int MAX_RAM_MB = 16384;
	public static final int DEFAULT_RAM_MB = 4096;
	public static final int DEFAULT_WIDTH = 1280;
	public static final int DEFAULT_HEIGHT = 720;
	public static final int DEFAULT_UI_VOLUME = 80;
	public static final String DEFAULT_SERVER_ADDRESS = "kanosquidgames.ddns.net";
	public static final String DEFAULT_DISCORD_URL = "https://discord.gg/bH7yfdatn";

	private String username;
	private int ramMb;
	private String instanceDirectory;
	private int resolutionWidth;
	private int resolutionHeight;
	private Integer uiVolume;
	private boolean closeOnLaunch;
	private boolean fullscreen;
	private Boolean optimizeJvm;
	private String discordInviteUrl;
	private String serverAddress;
	private String installedModpackVersion;

	public LauncherConfig() {
		applyDefaults();
	}

	public static LauncherConfig createDefault() {
		return new LauncherConfig();
	}

	public static String resolveDefaultInstanceDirectory() {
		String appData = System.getenv("APPDATA");
		if (appData != null && !appData.isBlank()) {
			return Paths.get(appData, ".dixeolauncher", "instance").toString();
		}
		return Paths.get(System.getProperty("user.home"), ".dixeolauncher", "instance").toString();
	}

	public final void applyDefaults() {
		this.username = "";
		this.ramMb = DEFAULT_RAM_MB;
		this.instanceDirectory = resolveDefaultInstanceDirectory();
		this.resolutionWidth = DEFAULT_WIDTH;
		this.resolutionHeight = DEFAULT_HEIGHT;
		this.uiVolume = DEFAULT_UI_VOLUME;
		this.closeOnLaunch = false;
		this.fullscreen = false;
		this.optimizeJvm = Boolean.TRUE;
		this.discordInviteUrl = DEFAULT_DISCORD_URL;
		this.serverAddress = DEFAULT_SERVER_ADDRESS;
		this.installedModpackVersion = "1.0.3-EVENTO";
	}

	// Valida y sanea valores nulos o fuera de rango tras deserializar desde JSON
	public void validate() {
		if (username == null || "Jugador".equals(username.trim())) {
			username = "";
		} else {
			username = username.trim();
		}
		if (ramMb < MIN_RAM_MB) {
			ramMb = MIN_RAM_MB;
		} else if (ramMb > MAX_RAM_MB) {
			ramMb = MAX_RAM_MB;
		}
		if (instanceDirectory == null || instanceDirectory.isBlank()) {
			instanceDirectory = resolveDefaultInstanceDirectory();
		}
		if (resolutionWidth < 640) {
			resolutionWidth = DEFAULT_WIDTH;
		}
		if (resolutionHeight < 480) {
			resolutionHeight = DEFAULT_HEIGHT;
		}
		if (uiVolume == null) {
			uiVolume = DEFAULT_UI_VOLUME;
		} else if (uiVolume < 0) {
			uiVolume = 0;
		} else if (uiVolume > 100) {
			uiVolume = 100;
		}
		if (discordInviteUrl == null || discordInviteUrl.isBlank()) {
			discordInviteUrl = DEFAULT_DISCORD_URL;
		}
		if (optimizeJvm == null) {
			optimizeJvm = Boolean.TRUE;
		}
		if (serverAddress == null || serverAddress.isBlank() || "localhost".equalsIgnoreCase(serverAddress.trim())) {
			serverAddress = DEFAULT_SERVER_ADDRESS;
		} else {
			serverAddress = serverAddress.trim();
		}
		if (installedModpackVersion == null || installedModpackVersion.isBlank()) {
			installedModpackVersion = "1.0.3-EVENTO";
		}
	}

	public LauncherConfig copy() {
		LauncherConfig clone = new LauncherConfig();
		clone.username = this.username;
		clone.ramMb = this.ramMb;
		clone.instanceDirectory = this.instanceDirectory;
		clone.resolutionWidth = this.resolutionWidth;
		clone.resolutionHeight = this.resolutionHeight;
		clone.uiVolume = this.uiVolume;
		clone.closeOnLaunch = this.closeOnLaunch;
		clone.fullscreen = this.fullscreen;
		clone.optimizeJvm = this.optimizeJvm;
		clone.discordInviteUrl = this.discordInviteUrl;
		clone.serverAddress = this.serverAddress;
		clone.installedModpackVersion = this.installedModpackVersion;
		clone.validate();
		return clone;
	}

	public String getUsername() {
		return username;
	}

	public void setUsername(String username) {
		this.username = username;
	}

	public int getRamMb() {
		return ramMb;
	}

	public void setRamMb(int ramMb) {
		this.ramMb = ramMb;
	}

	public String getInstanceDirectory() {
		return instanceDirectory;
	}

	public void setInstanceDirectory(String instanceDirectory) {
		this.instanceDirectory = instanceDirectory;
	}

	public int getResolutionWidth() {
		return resolutionWidth;
	}

	public void setResolutionWidth(int resolutionWidth) {
		this.resolutionWidth = resolutionWidth;
	}

	public int getResolutionHeight() {
		return resolutionHeight;
	}

	public void setResolutionHeight(int resolutionHeight) {
		this.resolutionHeight = resolutionHeight;
	}

	public int getUiVolume() {
		return uiVolume != null ? uiVolume : DEFAULT_UI_VOLUME;
	}

	public void setUiVolume(int uiVolume) {
		this.uiVolume = Math.max(0, Math.min(100, uiVolume));
	}

	public boolean isCloseOnLaunch() {
		return closeOnLaunch;
	}

	public void setCloseOnLaunch(boolean closeOnLaunch) {
		this.closeOnLaunch = closeOnLaunch;
	}

	public boolean isFullscreen() {
		return fullscreen;
	}

	public void setFullscreen(boolean fullscreen) {
		this.fullscreen = fullscreen;
	}

	public boolean isOptimizeJvm() {
		return optimizeJvm == null || optimizeJvm;
	}

	public void setOptimizeJvm(boolean optimizeJvm) {
		this.optimizeJvm = optimizeJvm;
	}

	public String getDiscordInviteUrl() {
		return discordInviteUrl;
	}

	public void setDiscordInviteUrl(String discordInviteUrl) {
		this.discordInviteUrl = discordInviteUrl;
	}

	public String getServerAddress() {
		return serverAddress;
	}

	public void setServerAddress(String serverAddress) {
		this.serverAddress = serverAddress;
	}

	public String getInstalledModpackVersion() {
		return installedModpackVersion;
	}

	public void setInstalledModpackVersion(String installedModpackVersion) {
		this.installedModpackVersion = installedModpackVersion;
	}
}
