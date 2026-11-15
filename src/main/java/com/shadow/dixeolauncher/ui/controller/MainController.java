package com.shadow.dixeolauncher.ui.controller;

import com.shadow.dixeolauncher.model.LauncherConfig;
import com.shadow.dixeolauncher.service.audio.SoundService;
import com.shadow.dixeolauncher.service.config.ConfigService;
import com.shadow.dixeolauncher.service.minecraft.MinecraftLaunchService;
import com.shadow.dixeolauncher.service.skin.SkinAvatarService;
import com.shadow.dixeolauncher.service.updater.ModpackSyncService;
import com.shadow.dixeolauncher.ui.util.AnimationHelper;
import com.shadow.dixeolauncher.ui.util.LaunchSplashOverlay;
import com.shadow.dixeolauncher.ui.util.SoundHelper;
import com.shadow.dixeolauncher.ui.util.WindowDragger;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.awt.Desktop;
import java.net.URI;

// Controlador principal de la vista despejada (barra superior, titulo inferior derecho y barra inferior)
public class MainController {

	private static final String ERROR_STYLE_CLASS = "username-input-error";
	private static final String STATUS_ERROR_CLASS = "status-label-error";

	@FXML
	private HBox topBar;

	@FXML
	private Button discordButton;

	@FXML
	private Button settingsTopButton;

	@FXML
	private Button minimizeButton;

	@FXML
	private Button closeButton;

	@FXML
	private VBox brandCornerBox;

	@FXML
	private StackPane avatarContainer;

	@FXML
	private ImageView avatarImageView;

	@FXML
	private TextField usernameField;

	@FXML
	private VBox statusContainer;

	@FXML
	private Label statusLabel;

	@FXML
	private ProgressBar launchProgressBar;

	@FXML
	private Button configureButton;

	@FXML
	private Button playButton;

	@FXML
	private StackPane settingsModal;

	@FXML
	private SettingsModalController settingsModalController;

	private final ConfigService configService = new ConfigService();
	private final ModpackSyncService modpackSyncService = new ModpackSyncService();
	private final MinecraftLaunchService launchService = new MinecraftLaunchService();
	private final SkinAvatarService skinAvatarService = new SkinAvatarService();

	private LauncherConfig config;
	private Stage stage;
	private boolean launching = false;
	private PauseTransition validationHideTimer;
	private PauseTransition skinDebounceTimer;

	@FXML
	public void initialize() {
		this.config = configService.loadConfig();
		SoundService.getInstance().setUiVolume(config.getUiVolume());

		// Campo vacio por defecto si no hay usuario valido guardado previamente
		String savedUser = config.getUsername();
		if (savedUser == null || savedUser.isBlank() || "Jugador".equals(savedUser)) {
			config.setUsername("");
			usernameField.setText("");
		} else {
			usernameField.setText(savedUser);
		}

		// Avatar pixel-art nitido con esquinas redondeadas y carga inicial si existe usuario guardado
		setupSkinAvatarView();
		updateSkinAvatar(usernameField.getText());

		skinDebounceTimer = new PauseTransition(Duration.millis(250));
		skinDebounceTimer.setOnFinished(event -> updateSkinAvatar(usernameField.getText()));

		// Limpia el resaltado Carmesi y actualiza la cara de la skin en tiempo real (debounce 250ms)
		usernameField.textProperty().addListener((obs, oldText, newText) -> {
			clearUsernameError();
			skinDebounceTimer.stop();
			if (newText == null || newText.trim().isEmpty()) {
				avatarImageView.setImage(skinAvatarService.getDefaultAvatar());
			} else {
				skinDebounceTimer.playFromStart();
			}
		});
		usernameField.focusedProperty().addListener((obs, wasFocused, isNowFocused) -> {
			if (!isNowFocused) {
				persistUsernameSilently();
			}
		});

		// Barra de progreso y estado ocultos en reposo
		statusContainer.setVisible(false);
		launchProgressBar.setVisible(false);
		launchProgressBar.setManaged(false);
		launchProgressBar.setProgress(0.0);

		// Conecta sonidos tacticos de UI en todos los botones y campo de texto
		SoundHelper.bindButtonSounds(discordButton);
		SoundHelper.bindButtonSounds(minimizeButton);
		SoundHelper.bindButtonSounds(closeButton);
		SoundHelper.bindButtonSounds(settingsTopButton);
		SoundHelper.bindButtonSounds(configureButton);
		SoundHelper.bindButtonSounds(playButton);
		SoundHelper.bindTextInputSounds(usernameField, this::onPlayClick);

		AnimationHelper.playEntranceAnimation(brandCornerBox, 60);
	}

	private void setupSkinAvatarView() {
		avatarImageView.setSmooth(false);
		avatarImageView.setPreserveRatio(true);
		Rectangle clip = new Rectangle(36, 36);
		clip.setArcWidth(8);
		clip.setArcHeight(8);
		avatarImageView.setClip(clip);
		avatarImageView.setImage(skinAvatarService.getDefaultAvatar());
	}

	private void updateSkinAvatar(String rawUsername) {
		String expected = rawUsername != null ? rawUsername.trim() : "";
		if (expected.isEmpty()) {
			avatarImageView.setImage(skinAvatarService.getDefaultAvatar());
			return;
		}
		skinAvatarService.fetchAvatarAsync(expected).thenAccept(image -> Platform.runLater(() -> {
			String current = usernameField.getText() != null ? usernameField.getText().trim() : "";
			if (current.equals(expected)) {
				avatarImageView.setImage(image);
			}
		}));
	}

	public void setStage(Stage stage) {
		this.stage = stage;
		WindowDragger.attach(topBar, stage);
	}

	private void persistUsernameSilently() {
		String candidate = usernameField.getText() != null ? usernameField.getText().trim() : "";
		if (candidate.matches("^[A-Za-z0-9_]{3,16}$") && !candidate.equals(config.getUsername())) {
			config.setUsername(candidate);
			configService.saveConfigAsync(config);
		}
	}

	@FXML
	private void onDiscordClick() {
		String url = config.getDiscordInviteUrl();
		try {
			if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
				Desktop.getDesktop().browse(URI.create(url));
			} else {
				showTransientNotice("Discord: " + url, false);
			}
		} catch (Exception ex) {
			showTransientNotice("No se pudo abrir Discord.", true);
		}
	}

	@FXML
	private void onSettingsClick() {
		if (launching) {
			return;
		}
		persistUsernameSilently();
		SoundService.getInstance().playModalOpen();
		settingsModalController.open(stage, config, updatedConfig -> {
			String currentUser = usernameField.getText() != null ? usernameField.getText().trim() : "";
			updatedConfig.setUsername(currentUser);
			this.config = updatedConfig;
			SoundService.getInstance().setUiVolume(this.config.getUiVolume());
			configService.saveConfigAsync(this.config);
			showTransientNotice("Configuracion guardada.", false);
		});
	}

	@FXML
	private void onMinimizeClick() {
		if (stage != null) {
			stage.setIconified(true);
		}
	}

	@FXML
	private void onCloseClick() {
		persistUsernameSilently();
		Platform.exit();
	}

	@FXML
	private void onPlayClick() {
		if (launching) {
			return;
		}

		String username = usernameField.getText() != null ? usernameField.getText().trim() : "";
		if (username.isEmpty() || !username.matches("^[A-Za-z0-9_]{3,16}$")) {
			SoundService.getInstance().playError();
			markUsernameError();
			String msg = username.isEmpty()
				? "Debes ingresar tu nombre antes de jugar."
				: "Nombre invalido: usa 3-16 letras, numeros o _";
			showTransientNotice(msg, true);
			usernameField.requestFocus();
			return;
		}

		clearUsernameError();
		SoundService.getInstance().playLaunch();

		config.setUsername(username);
		config.validate();
		configService.saveConfigAsync(config);

		setBusyState(true);
		launchProgressBar.setProgress(0.05);
		showStatusMessage("Verificando mods...", false);

		modpackSyncService.syncModpackAsync(config, (progress, message) -> {
			launchProgressBar.setProgress(progress);
			showStatusMessage(message, false);
		}).thenCompose(syncResult -> {
			Platform.runLater(() -> {
				config.setInstalledModpackVersion(syncResult.modpackVersion());
				configService.saveConfigAsync(config);
			});
			return launchService.launchGameAsync(
				config,
				syncResult.assetIndexId(),
				status -> showStatusMessage(status, false),
				this::showEarlyCrashAlert
			);
		}).whenComplete((outcome, error) -> Platform.runLater(() -> {
			if (error != null) {
				SoundService.getInstance().playError();
				setBusyState(false);
				showTransientNotice("Error al iniciar: " + error.getMessage(), true);
				return;
			}

			launchProgressBar.setProgress(1.0);
			showTransientNotice(outcome.statusMessage(), false);
			if (outcome.processStarted()) {
				if (stage != null) {
					stage.setIconified(true);
				}
				LaunchSplashOverlay.showAndAnimate(() -> {
					if (config.isCloseOnLaunch()) {
						Platform.exit();
					} else {
						setBusyState(false);
					}
				});
			} else {
				setBusyState(false);
			}
		}));
	}

	private void showEarlyCrashAlert(String logTail) {
		SoundService.getInstance().playError();
		if (stage != null) {
			stage.setIconified(false);
			stage.toFront();
		}
		setBusyState(false);
		showTransientNotice("Minecraft se cerro inesperadamente. Revisa el registro.", true);

		javafx.scene.control.Alert alert = new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.ERROR);
		if (stage != null) {
			alert.initOwner(stage);
		}
		alert.setTitle("Error al iniciar Minecraft");
		alert.setHeaderText("Minecraft se cerro con un error al arrancar");

		javafx.scene.control.TextArea logArea = new javafx.scene.control.TextArea(logTail);
		logArea.setEditable(false);
		logArea.setWrapText(true);
		logArea.setPrefWidth(560);
		logArea.setPrefHeight(240);
		alert.getDialogPane().setContent(logArea);
		alert.showAndWait();
	}

	private void setBusyState(boolean busy) {
		this.launching = busy;
		playButton.setDisable(busy);
		configureButton.setDisable(busy);
		usernameField.setDisable(busy);
		if (validationHideTimer != null) {
			validationHideTimer.stop();
		}
		statusContainer.setVisible(busy);
		launchProgressBar.setVisible(busy);
		launchProgressBar.setManaged(busy);
		if (!busy) {
			launchProgressBar.setProgress(0.0);
		}
	}

	private void showStatusMessage(String message, boolean isError) {
		statusLabel.getStyleClass().remove(STATUS_ERROR_CLASS);
		if (isError) {
			statusLabel.getStyleClass().add(STATUS_ERROR_CLASS);
		}
		statusLabel.setText(message);
		statusContainer.setVisible(true);
	}

	private void showTransientNotice(String message, boolean isError) {
		if (validationHideTimer != null) {
			validationHideTimer.stop();
		}
		launchProgressBar.setVisible(false);
		launchProgressBar.setManaged(false);
		showStatusMessage(message, isError);

		validationHideTimer = new PauseTransition(Duration.seconds(3.5));
		validationHideTimer.setOnFinished(e -> {
			if (!launching) {
				statusContainer.setVisible(false);
			}
		});
		validationHideTimer.play();
	}

	private void markUsernameError() {
		if (!usernameField.getStyleClass().contains(ERROR_STYLE_CLASS)) {
			usernameField.getStyleClass().add(ERROR_STYLE_CLASS);
		}
	}

	private void clearUsernameError() {
		usernameField.getStyleClass().remove(ERROR_STYLE_CLASS);
	}
}
