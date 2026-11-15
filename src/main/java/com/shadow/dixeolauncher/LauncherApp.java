package com.shadow.dixeolauncher;

import com.shadow.dixeolauncher.ui.controller.MainController;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;

// Punto de entrada JavaFX responsable unicamente de cargar la escena principal y el CSS
public class LauncherApp extends Application {

	private static final double WINDOW_WIDTH = 1060.0;
	private static final double WINDOW_HEIGHT = 640.0;

	@Override
	public void start(Stage primaryStage) throws IOException {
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
		launch(args);
	}
}
