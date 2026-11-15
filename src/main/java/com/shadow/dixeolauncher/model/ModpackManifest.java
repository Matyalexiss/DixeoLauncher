package com.shadow.dixeolauncher.model;

import java.util.ArrayList;
import java.util.List;

// Manifiesto del modpack con version de Fabric 1.21.4 y lista de mods verificados por SHA-256
public class ModpackManifest {

	private String modpackVersion;
	private String minecraftVersion;
	private String fabricLoaderVersion;
	private String serverAddress;
	private String newsNotice;
	private List<ModEntry> mods;

	public ModpackManifest() {
		this.modpackVersion = "1.0.0-EVENTO";
		this.minecraftVersion = "1.21.4";
		this.fabricLoaderVersion = "0.18.4";
		this.serverAddress = "kanosquidgames.ddns.net";
		this.newsNotice = "Prepara tu camuflaje: La Bestia sera liberada tras 30s de cinematica.";
		this.mods = new ArrayList<>();
	}

	public static ModpackManifest createDefaultLocalManifest() {
		ModpackManifest manifest = new ModpackManifest();
		manifest.mods.add(new ModEntry(
				"Las Escondidas Simbólicas Core",
				"mods/escondidasmola-1.0.0.jar",
				"",
				"",
				0L));
		return manifest;
	}

	public String getModpackVersion() {
		return modpackVersion;
	}

	public void setModpackVersion(String modpackVersion) {
		this.modpackVersion = modpackVersion;
	}

	public String getMinecraftVersion() {
		return minecraftVersion;
	}

	public void setMinecraftVersion(String minecraftVersion) {
		this.minecraftVersion = minecraftVersion;
	}

	public String getFabricLoaderVersion() {
		return fabricLoaderVersion;
	}

	public void setFabricLoaderVersion(String fabricLoaderVersion) {
		this.fabricLoaderVersion = fabricLoaderVersion;
	}

	public String getServerAddress() {
		return serverAddress;
	}

	public void setServerAddress(String serverAddress) {
		this.serverAddress = serverAddress;
	}

	public String getNewsNotice() {
		return newsNotice;
	}

	public void setNewsNotice(String newsNotice) {
		this.newsNotice = newsNotice;
	}

	public List<ModEntry> getMods() {
		if (mods == null) {
			mods = new ArrayList<>();
		}
		return mods;
	}

	public void setMods(List<ModEntry> mods) {
		this.mods = mods != null ? mods : new ArrayList<>();
	}

	// Descriptor individual de mod o archivo de configuracion sincronizable
	public static class ModEntry {

		private String name;
		private String relativePath;
		private String url;
		private String sha256;
		private long sizeBytes;

		public ModEntry() {
		}

		public ModEntry(String name, String relativePath, String url, String sha256, long sizeBytes) {
			this.name = name;
			this.relativePath = relativePath;
			this.url = url;
			this.sha256 = sha256;
			this.sizeBytes = sizeBytes;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public String getRelativePath() {
			return relativePath;
		}

		public void setRelativePath(String relativePath) {
			this.relativePath = relativePath;
		}

		public String getUrl() {
			return url;
		}

		public void setUrl(String url) {
			this.url = url;
		}

		public String getSha256() {
			return sha256;
		}

		public void setSha256(String sha256) {
			this.sha256 = sha256;
		}

		public long getSizeBytes() {
			return sizeBytes;
		}

		public void setSizeBytes(long sizeBytes) {
			this.sizeBytes = sizeBytes;
		}
	}
}
