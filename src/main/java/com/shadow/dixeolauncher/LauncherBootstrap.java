package com.shadow.dixeolauncher;

// Punto de entrada sin herencia de Application para permitir ejecucion directa con java -jar
public final class LauncherBootstrap {

	private LauncherBootstrap() {
	}

	public static void main(String[] args) {
		LauncherApp.main(args);
	}
}
