package com.shadow.dixeolauncher.ui.util;

import javafx.scene.Node;
import javafx.stage.Stage;

// Utilidad para arrastrar la ventana sin bordes desde la barra superior personalizada
public final class WindowDragger {

	private double xOffset = 0.0;
	private double yOffset = 0.0;
	private boolean dragging = false;

	private WindowDragger() {
	}

	public static void attach(Node dragHandle, Stage stage) {
		if (dragHandle == null || stage == null) {
			return;
		}

		WindowDragger dragger = new WindowDragger();
		dragHandle.setOnMousePressed(event -> {
			if (event.isPrimaryButtonDown()) {
				dragger.xOffset = event.getSceneX();
				dragger.yOffset = event.getSceneY();
				dragger.dragging = true;
			}
		});

		dragHandle.setOnMouseDragged(event -> {
			if (dragger.dragging && !stage.isMaximized()) {
				stage.setX(event.getScreenX() - dragger.xOffset);
				stage.setY(event.getScreenY() - dragger.yOffset);
			}
		});

		dragHandle.setOnMouseReleased(event -> dragger.dragging = false);
	}
}
