package com.shadow.dixeolauncher.ui.util;

import com.shadow.dixeolauncher.service.audio.SoundService;
import javafx.event.ActionEvent;
import javafx.scene.Node;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;

// Utilidad limpia para vincular sonidos tacticos de hover, click y teclado a controles JavaFX
public final class SoundHelper {

	private SoundHelper() {
	}

	public static void bindButtonSounds(ButtonBase button) {
		if (button == null) {
			return;
		}
		button.addEventHandler(MouseEvent.MOUSE_ENTERED, event -> SoundService.getInstance().playHover());
		button.addEventHandler(MouseEvent.MOUSE_PRESSED, event -> SoundService.getInstance().playClick());
	}

	public static void bindHoverOnly(Node node) {
		if (node == null) {
			return;
		}
		node.addEventHandler(MouseEvent.MOUSE_ENTERED, event -> SoundService.getInstance().playHover());
	}

	public static void bindTextInputSounds(TextInputControl field, Runnable onEnter) {
		if (field == null) {
			return;
		}

		field.addEventHandler(KeyEvent.KEY_PRESSED, event -> {
			KeyCode code = event.getCode();
			if (code == KeyCode.BACK_SPACE || code == KeyCode.DELETE) {
				SoundService.getInstance().playKeyBackspace();
			} else if (code == KeyCode.ENTER) {
				SoundService.getInstance().playKeyEnter();
				if (onEnter != null) {
					onEnter.run();
				}
			}
		});

		field.addEventHandler(KeyEvent.KEY_TYPED, event -> {
			String ch = event.getCharacter();
			if (ch == null || ch.isEmpty()) {
				return;
			}
			char c = ch.charAt(0);
			// Ignora caracteres de control (Enter, Backspace, Tab, Del) para no duplicar sonido
			if (c < 32 || c == 127) {
				return;
			}
			SoundService.getInstance().playKeyType();
		});
	}
}
