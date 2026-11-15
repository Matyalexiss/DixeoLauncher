package com.shadow.dixeolauncher.ui.util;

import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.TranslateTransition;
import javafx.scene.Node;
import javafx.util.Duration;

// Helpers de animaciones suaves (entrada de tarjetas, modales y hover tactico)
public final class AnimationHelper {

	private AnimationHelper() {
	}

	public static void playEntranceAnimation(Node node, int delayMs) {
		if (node == null) {
			return;
		}
		node.setOpacity(0.0);
		node.setTranslateY(12.0);

		FadeTransition fade = new FadeTransition(Duration.millis(280), node);
		fade.setFromValue(0.0);
		fade.setToValue(1.0);
		fade.setInterpolator(Interpolator.EASE_OUT);

		TranslateTransition slide = new TranslateTransition(Duration.millis(300), node);
		slide.setFromY(12.0);
		slide.setToY(0.0);
		slide.setInterpolator(Interpolator.EASE_OUT);

		ParallelTransition combo = new ParallelTransition(fade, slide);
		combo.setDelay(Duration.millis(Math.max(0, delayMs)));
		combo.play();
	}

	public static void showModal(Node backdrop, Node dialogCard) {
		if (backdrop == null || dialogCard == null) {
			return;
		}
		backdrop.setVisible(true);
		backdrop.setManaged(true);
		backdrop.setOpacity(0.0);

		dialogCard.setScaleX(0.94);
		dialogCard.setScaleY(0.94);

		FadeTransition fade = new FadeTransition(Duration.millis(200), backdrop);
		fade.setFromValue(0.0);
		fade.setToValue(1.0);
		fade.setInterpolator(Interpolator.EASE_OUT);

		ScaleTransition scale = new ScaleTransition(Duration.millis(220), dialogCard);
		scale.setFromX(0.94);
		scale.setFromY(0.94);
		scale.setToX(1.0);
		scale.setToY(1.0);
		scale.setInterpolator(Interpolator.EASE_OUT);

		new ParallelTransition(fade, scale).play();
	}

	public static void hideModal(Node backdrop, Node dialogCard, Runnable onFinished) {
		if (backdrop == null || dialogCard == null) {
			if (onFinished != null) {
				onFinished.run();
			}
			return;
		}

		FadeTransition fade = new FadeTransition(Duration.millis(170), backdrop);
		fade.setFromValue(backdrop.getOpacity());
		fade.setToValue(0.0);
		fade.setInterpolator(Interpolator.EASE_IN);

		ScaleTransition scale = new ScaleTransition(Duration.millis(170), dialogCard);
		scale.setFromX(dialogCard.getScaleX());
		scale.setFromY(dialogCard.getScaleY());
		scale.setToX(0.95);
		scale.setToY(0.95);
		scale.setInterpolator(Interpolator.EASE_IN);

		ParallelTransition combo = new ParallelTransition(fade, scale);
		combo.setOnFinished(e -> {
			backdrop.setVisible(false);
			backdrop.setManaged(false);
			if (onFinished != null) {
				onFinished.run();
			}
		});
		combo.play();
	}

	public static void attachCardHoverEffect(Node card) {
		if (card == null) {
			return;
		}
		card.setOnMouseEntered(e -> animateTranslateY(card, -3.0));
		card.setOnMouseExited(e -> animateTranslateY(card, 0.0));
	}

	private static void animateTranslateY(Node node, double targetY) {
		TranslateTransition transition = new TranslateTransition(Duration.millis(160), node);
		transition.setToY(targetY);
		transition.setInterpolator(Interpolator.EASE_OUT);
		transition.play();
	}
}
