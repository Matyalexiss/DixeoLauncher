package com.shadow.dixeolauncher.ui.util;

import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.animation.SequentialTransition;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.effect.DropShadow;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import java.io.InputStream;

// Splash transparente sin bordes con fade-in (350ms), pausa (1.5s) y fade-out (350ms) al lanzar Minecraft
public final class LaunchSplashOverlay {

	private static final double LOGO_WIDTH = 560.0;
	private static final double LOGO_HEIGHT = 350.0;
	private static final double PADDING = 40.0;
	private static final double STAGE_WIDTH = LOGO_WIDTH + PADDING * 2;
	private static final double STAGE_HEIGHT = LOGO_HEIGHT + PADDING * 2;

	private LaunchSplashOverlay() {
	}

	public static void showAndAnimate(Runnable onFinished) {
		Image logoImage = loadLogoImage();
		if (logoImage == null) {
			if (onFinished != null) {
				onFinished.run();
			}
			return;
		}

		ImageView logoView = new ImageView(logoImage);
		logoView.setPreserveRatio(true);
		logoView.setFitWidth(LOGO_WIDTH);
		logoView.setFitHeight(LOGO_HEIGHT);
		logoView.setSmooth(true);
		logoView.setEffect(new DropShadow(32, 0, 8, Color.rgb(0, 0, 0, 0.85)));

		StackPane root = new StackPane(logoView);
		root.setStyle("-fx-background-color: transparent; -fx-padding: " + (int) PADDING + ";");
		root.setPrefSize(STAGE_WIDTH, STAGE_HEIGHT);
		root.setOpacity(0.0);

		Scene scene = new Scene(root, STAGE_WIDTH, STAGE_HEIGHT);
		scene.setFill(Color.TRANSPARENT);

		Stage splashStage = new Stage(StageStyle.TRANSPARENT);
		splashStage.setAlwaysOnTop(true);
		splashStage.setScene(scene);

		Rectangle2D bounds = Screen.getPrimary().getVisualBounds();
		splashStage.setX(bounds.getMinX() + (bounds.getWidth() - STAGE_WIDTH) / 2.0);
		splashStage.setY(bounds.getMinY() + (bounds.getHeight() - STAGE_HEIGHT) / 2.0);
		splashStage.show();

		FadeTransition fadeIn = new FadeTransition(Duration.millis(350), root);
		fadeIn.setFromValue(0.0);
		fadeIn.setToValue(1.0);

		PauseTransition hold = new PauseTransition(Duration.seconds(1.5));

		FadeTransition fadeOut = new FadeTransition(Duration.millis(350), root);
		fadeOut.setFromValue(1.0);
		fadeOut.setToValue(0.0);

		SequentialTransition sequence = new SequentialTransition(fadeIn, hold, fadeOut);
		sequence.setOnFinished(event -> {
			splashStage.close();
			if (onFinished != null) {
				onFinished.run();
			}
		});
		sequence.play();
	}

	private static Image loadLogoImage() {
		String[] candidates = { "/assets/launcher-logo.png", "/launcher-logo.png" };
		for (String path : candidates) {
			try (InputStream in = LaunchSplashOverlay.class.getResourceAsStream(path)) {
				if (in != null) {
					return new Image(in);
				}
			} catch (Exception ignored) {
			}
		}
		return null;
	}
}
