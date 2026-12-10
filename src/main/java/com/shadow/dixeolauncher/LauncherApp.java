package com.shadow.dixeolauncher;

import com.shadow.dixeolauncher.ui.controller.MainController;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.image.Image;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;

// Punto de entrada JavaFX responsable unicamente de cargar la escena principal y el CSS
public class LauncherApp extends Application {

	private static final double WINDOW_WIDTH = 1060.0;
	private static final double WINDOW_HEIGHT = 640.0;

	@Override
	public void start(Stage primaryStage) throws IOException {
		installGlobalExceptionHandler();
		URL fxmlUrl = getClass().getResource("/fxml/main_view.fxml");
		if (fxmlUrl == null) {
			throw new IllegalStateException("No se encontro /fxml/main_view.fxml en los recursos.");
		}

		FXMLLoader loader = new FXMLLoader(fxmlUrl);
		Parent root = loader.load();

		MainController controller = loader.getController();
		controller.setStage(primaryStage);

		Scene scene = new Scene(root, WINDOW_WIDTH, WINDOW_HEIGHT);
		scene.setFill(Color.TRANSPARENT);

		URL cssUrl = getClass().getResource("/css/launcher.css");
		if (cssUrl != null) {
			scene.getStylesheets().add(cssUrl.toExternalForm());
		}

		primaryStage.initStyle(StageStyle.TRANSPARENT);
		primaryStage.setTitle("DixeoLauncher");
		try (InputStream iconStream = getClass().getResourceAsStream("/assets/logo.png")) {
			if (iconStream != null) {
				primaryStage.getIcons().add(new Image(iconStream));
			}
		}
		primaryStage.setMinWidth(980.0);
		primaryStage.setMinHeight(600.0);
		primaryStage.setScene(scene);
		primaryStage.centerOnScreen();
		primaryStage.show();
	}

	public static void main(String[] args) {
		installGlobalExceptionHandler();
		launch(args);
	}

	private static void installGlobalExceptionHandler() {
		Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
			logFatalError(thread, throwable);
			try {
				if (Platform.isFxApplicationThread()) {
					showFatalErrorDialog(throwable);
				} else {
					Platform.runLater(() -> showFatalErrorDialog(throwable));
				}
			} catch (IllegalStateException ignored) {
				// Toolkit JavaFX aun no inicializado
			}
		});
	}

	private static void logFatalError(Thread thread, Throwable throwable) {
		try {
			String appData = System.getenv("APPDATA");
			Path baseDir = (appData != null && !appData.isBlank())
				? Paths.get(appData, ".dixeolauncher")
				: Paths.get(System.getProperty("user.home"), ".dixeolauncher");
			Files.createDirectories(baseDir);
			Path errFile = baseDir.resolve("launcher_error.log");

			StringWriter sw = new StringWriter();
			throwable.printStackTrace(new PrintWriter(sw));
			String entry = "[" + LocalDateTime.now() + "] Thread=" + thread.getName()
				+ System.lineSeparator() + sw + System.lineSeparator();
			Files.writeString(
				errFile,
				entry,
				StandardCharsets.UTF_8,
				StandardOpenOption.CREATE,
				StandardOpenOption.APPEND
			);
		} catch (Exception ignored) {
		}
	}

	private static void showFatalErrorDialog(Throwable throwable) {
		Alert alert = new Alert(Alert.AlertType.ERROR);
		alert.setTitle("Error inesperado en DixeoLauncher");
		alert.setHeaderText("Ocurrió un error inesperado al ejecutar el lanzador");
		String msg = throwable.getMessage() != null && !throwable.getMessage().isBlank()
			? throwable.getMessage()
			: throwable.getClass().getSimpleName();
		alert.setContentText("Detalle: " + msg + "\nIntenta reiniciar el lanzador.");
		alert.show();
	}
}
