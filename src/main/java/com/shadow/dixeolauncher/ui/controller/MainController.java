package com.shadow.dixeolauncher.ui.controller;

import com.shadow.dixeolauncher.model.LauncherConfig;
import com.shadow.dixeolauncher.service.audio.SoundService;
import com.shadow.dixeolauncher.service.config.ConfigService;
import com.shadow.dixeolauncher.service.diagnostic.ServerStatusService;
import com.shadow.dixeolauncher.service.minecraft.MinecraftLaunchService;
import com.shadow.dixeolauncher.service.skin.SkinAvatarService;
import com.shadow.dixeolauncher.service.updater.JavaRuntimeService;
import com.shadow.dixeolauncher.service.updater.ModpackSyncService;
import com.shadow.dixeolauncher.ui.util.AnimationHelper;
import com.shadow.dixeolauncher.ui.util.LaunchSplashOverlay;
import com.shadow.dixeolauncher.ui.util.SoundHelper;
import com.shadow.dixeolauncher.ui.util.WindowDragger;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.awt.Desktop;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

// Controlador principal profesional (sin herramientas de depuracion visibles)
public class MainController {

	private static final String ERROR_STYLE_CLASS = "username-input-error";
	private static final String STATUS_ERROR_CLASS = "status-label-error";

	@FXML
	private StackPane rootPane;

	@FXML
	private HBox topBar;

	@FXML
	private ImageView brandLogoView;

	@FXML
	private Label versionBadgeLabel;

	@FXML
	private Button serverStatusButton;

	@FXML
	private Button discordButton;

	@FXML
	private Button settingsTopButton;

	@FXML
	private Button minimizeButton;

	@FXML
	private Button closeButton;

	@FXML
	private VBox heroInfoBox;

	@FXML
	private Label ramQuickChip;

	@FXML
	private VBox brandCornerBox;

	@FXML
	private StackPane avatarContainer;

	@FXML
	private ImageView avatarImageView;

	@FXML
	private TextField usernameField;

	@FXML
	private Label accountHintLabel;

	@FXML
	private VBox statusContainer;

	@FXML
	private Label statusLabel;

	@FXML
	private Label progressDetailLabel;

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

	@FXML
	private StackPane javaInstallBackdrop;

	@FXML
	private VBox javaInstallCard;

	@FXML
	private Label javaInstallStatusLabel;

	@FXML
	private ProgressBar javaInstallProgressBar;

	@FXML
	private StackPane crashBackdrop;

	@FXML
	private VBox crashCard;

	@FXML
	private Label crashMessageLabel;

	@FXML
	private Button crashConfigBtn;

	@FXML
	private Button crashRetryBtn;

	private final ConfigService configService = new ConfigService();
	private final JavaRuntimeService javaRuntimeService = new JavaRuntimeService();
	private final ModpackSyncService modpackSyncService = new ModpackSyncService();
	private final MinecraftLaunchService launchService = new MinecraftLaunchService();
	private final SkinAvatarService skinAvatarService = new SkinAvatarService();
	private final ServerStatusService serverStatusService = new ServerStatusService();

	private LauncherConfig config;
	private Stage stage;
	private boolean launching = false;
	private Process activeGameProcess;
	private PauseTransition validationHideTimer;
	private PauseTransition skinDebounceTimer;
	private Timeline serverPingTimeline;

	@FXML
	public void initialize() {
		this.config = configService.loadConfig();
		SoundService.getInstance().setUiVolume(config.getUiVolume());

		loadBrandLogo();
		refreshConfigIndicators();

		// Campo vacio por defecto si no hay usuario valido guardado previamente
		String savedUser = config.getUsername();
		if (savedUser == null || savedUser.isBlank() || "Jugador".equals(savedUser)) {
			config.setUsername("");
			usernameField.setText("");
		} else {
			usernameField.setText(savedUser);
		}
		updateAccountHint(usernameField.getText());

		setupSkinAvatarView();
		updateSkinAvatar(usernameField.getText());

		skinDebounceTimer = new PauseTransition(Duration.millis(250));
		skinDebounceTimer.setOnFinished(event -> updateSkinAvatar(usernameField.getText()));

		usernameField.textProperty().addListener((obs, oldText, newText) -> {
			clearUsernameError();
			updateAccountHint(newText);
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

		statusContainer.setVisible(false);
		progressDetailLabel.setText("");
		launchProgressBar.setVisible(false);
		launchProgressBar.setManaged(false);
		launchProgressBar.setProgress(0.0);

		SoundHelper.bindButtonSounds(serverStatusButton);
		SoundHelper.bindButtonSounds(discordButton);
		SoundHelper.bindButtonSounds(minimizeButton);
		SoundHelper.bindButtonSounds(closeButton);
		SoundHelper.bindButtonSounds(settingsTopButton);
		SoundHelper.bindButtonSounds(configureButton);
		SoundHelper.bindButtonSounds(playButton);
		SoundHelper.bindButtonSounds(crashConfigBtn);
		SoundHelper.bindButtonSounds(crashRetryBtn);
		SoundHelper.bindTextInputSounds(usernameField, this::onPlayClick);

		// Atajo ESC para cerrar modales suavemente
		rootPane.setOnKeyPressed(event -> {
			if (event.getCode() == KeyCode.ESCAPE) {
				if (crashBackdrop != null && crashBackdrop.isVisible()) {
					onCloseCrashModal();
					event.consume();
				} else if (settingsModalController != null && settingsModalController.isOpen()) {
					settingsModalController.closeFromEscape();
					event.consume();
				}
			}
		});

		AnimationHelper.playEntranceAnimation(heroInfoBox, 40);
		AnimationHelper.playEntranceAnimation(brandCornerBox, 90);

		refreshServerStatusAsync();
		serverPingTimeline = new Timeline(new KeyFrame(Duration.seconds(45), event -> refreshServerStatusAsync()));
		serverPingTimeline.setCycleCount(Animation.INDEFINITE);
		serverPingTimeline.play();
	}

	private void loadBrandLogo() {
		if (brandLogoView == null) return;
		try (InputStream in = getClass().getResourceAsStream("/assets/logo.png")) {
			if (in != null) {
				brandLogoView.setImage(new Image(in));
			}
		} catch (Exception ignored) {
		}
	}

	private void refreshConfigIndicators() {
		if (config == null) return;
		if (versionBadgeLabel != null) {
			String ver = config.getInstalledModpackVersion();
			String cleanVer = (ver != null && !ver.isBlank()) ? ver.replace("-EVENTO", "") : "1.0.3";
			versionBadgeLabel.setText("v" + cleanVer + " · 1.21.4");
		}
		if (ramQuickChip != null) {
			double gb = config.getRamMb() / 1024.0;
			ramQuickChip.setText(String.format(Locale.US, "%.1f GB RAM", gb));
		}
	}

	private void updateAccountHint(String rawUser) {
		if (accountHintLabel == null) return;
		String trimmed = rawUser != null ? rawUser.trim() : "";
		if (trimmed.isEmpty()) {
			accountHintLabel.setText("Perfil del evento · Acceso rápido");
		} else if (trimmed.matches("^[A-Za-z0-9_]{3,16}$")) {
			accountHintLabel.setText("Listo para jugar como " + trimmed);
		} else {
			accountHintLabel.setText("Usa 3–16 letras, números o guion bajo");
		}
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
	private void onRefreshServerStatus() {
		serverStatusButton.setText("● SERVIDOR · Ping...");
		refreshServerStatusAsync();
	}

	private void refreshServerStatusAsync() {
		String addr = config != null ? config.getServerAddress() : LauncherConfig.DEFAULT_SERVER_ADDRESS;
		serverStatusService.pingAsync(addr).thenAccept(status -> Platform.runLater(() -> {
			serverStatusButton.getStyleClass().removeAll("server-status-online", "server-status-offline");
			if (status.online()) {
				serverStatusButton.setText("● " + status.label());
				serverStatusButton.getStyleClass().add("server-status-online");
			} else {
				serverStatusButton.setText("● " + status.label());
				serverStatusButton.getStyleClass().add("server-status-offline");
			}
		}));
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
		settingsModalController.open(
			stage,
			config,
			updatedConfig -> {
				String currentUser = usernameField.getText() != null ? usernameField.getText().trim() : "";
				updatedConfig.setUsername(currentUser);
				this.config = updatedConfig;
				SoundService.getInstance().setUiVolume(this.config.getUiVolume());
				refreshConfigIndicators();
				configService.saveConfigAsync(this.config);
				showTransientNotice("Configuración guardada correctamente.", false);
			},
			this::verifyModpackIntegrityOnly
		);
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
		if (launching || isGameRunning()) {
			return;
		}

		String username = usernameField.getText() != null ? usernameField.getText().trim() : "";
		if (username.isEmpty() || !username.matches("^[A-Za-z0-9_]{3,16}$")) {
			SoundService.getInstance().playError();
			markUsernameError();
			String msg = username.isEmpty()
					? "Debes ingresar tu nombre antes de jugar."
					: "Nombre inválido: usa 3–16 letras, números o _";
			showTransientNotice(msg, true);
			usernameField.requestFocus();
			return;
		}

		clearUsernameError();
		SoundService.getInstance().playLaunch();

		config.setUsername(username);
		config.validate();
		configService.saveConfigAsync(config);

		setBusyState(true, "PREPARANDO...");
		launchProgressBar.setProgress(0.02);
		progressDetailLabel.setText("2%");
		showStatusMessage("Verificando entorno Java 21...", false);

		Path instanceDir = Paths.get(config.getInstanceDirectory()).toAbsolutePath().normalize();
		javaRuntimeService.isRuntimeInstalledAsync(instanceDir)
				.whenComplete((installed, checkError) -> Platform.runLater(() -> {
					if (Boolean.TRUE.equals(installed) && checkError == null) {
						startModpackSyncAndLaunch(true);
						return;
					}

					javaInstallStatusLabel.setText("Descargando Java 21 Portable... 0%");
					javaInstallProgressBar.setProgress(0.0);
					AnimationHelper.showModal(javaInstallBackdrop, javaInstallCard);

					javaRuntimeService.ensureJavaRuntimeAsync(instanceDir, (progress, message) -> {
						javaInstallStatusLabel.setText(message);
						javaInstallProgressBar
								.setProgress(progress < 0.0 ? ProgressBar.INDETERMINATE_PROGRESS : progress);
					}).whenComplete((javawPath, installError) -> Platform.runLater(() -> {
						if (installError != null) {
							AnimationHelper.hideModal(javaInstallBackdrop, javaInstallCard, null);
							Path systemJava21 = javaRuntimeService.findSystemJava21();
							if (systemJava21 != null) {
								showStatusMessage("Usando Java 21 del sistema...", false);
								startModpackSyncAndLaunch(true);
								return;
							}
							SoundService.getInstance().playError();
							setBusyState(false, "JUGAR");
							String msg = installError.getCause() != null ? installError.getCause().getMessage()
									: installError.getMessage();
							showTransientNotice("Error al preparar Java 21: " + msg, true);
							return;
						}

						AnimationHelper.hideModal(javaInstallBackdrop, javaInstallCard,
								() -> startModpackSyncAndLaunch(true));
					}));
				}));
	}

	private void verifyModpackIntegrityOnly() {
		if (launching || isGameRunning()) {
			return;
		}
		setBusyState(true, "VERIFICANDO...");
		launchProgressBar.setProgress(0.05);
		progressDetailLabel.setText("5%");
		showStatusMessage("Comprobando integridad de archivos...", false);

		modpackSyncService.syncModpackAsync(config, false, (progress, message) -> {
			launchProgressBar.setProgress(progress);
			progressDetailLabel.setText(Math.round(progress * 100) + "%");
			showStatusMessage(message, false);
		}).whenComplete((result, error) -> Platform.runLater(() -> {
			setBusyState(false, "JUGAR");
			if (error != null) {
				SoundService.getInstance().playError();
				String causeMsg = error.getCause() != null ? error.getCause().getMessage() : error.getMessage();
				showTransientNotice("Error al verificar: " + causeMsg, true);
				return;
			}
			config.setInstalledModpackVersion(result.modpackVersion());
			refreshConfigIndicators();
			configService.saveConfigAsync(config);
			showTransientNotice("Archivos verificados correctamente (" + result.verifiedFiles() + " intactos).", false);
		}));
	}

	private void startModpackSyncAndLaunch(boolean javaAlreadyVerified) {
		launchProgressBar.setProgress(0.08);
		progressDetailLabel.setText("8%");
		showStatusMessage("Sincronizando modpack...", false);

		modpackSyncService.syncModpackAsync(config, javaAlreadyVerified, (progress, message) -> {
			launchProgressBar.setProgress(progress);
			progressDetailLabel.setText(Math.round(progress * 100) + "%");
			showStatusMessage(message, false);
		}).thenCompose(syncResult -> {
			Platform.runLater(() -> {
				config.setInstalledModpackVersion(syncResult.modpackVersion());
				refreshConfigIndicators();
				configService.saveConfigAsync(config);
			});
			return launchService.launchGameAsync(
					config,
					syncResult.assetIndexId(),
					status -> showStatusMessage(status, false),
					this::showInAppCrashModal);
		}).whenComplete((outcome, error) -> Platform.runLater(() -> {
			if (error != null) {
				SoundService.getInstance().playError();
				setBusyState(false, "JUGAR");
				String causeMsg = error.getCause() != null ? error.getCause().getMessage() : error.getMessage();
				showTransientNotice("Error al iniciar: " + causeMsg, true);
				return;
			}

			launchProgressBar.setProgress(1.0);
			progressDetailLabel.setText("100%");
			showTransientNotice(outcome.statusMessage(), !outcome.processStarted());
			if (outcome.processStarted()) {
				this.activeGameProcess = outcome.process();
				watchActiveGameProcess(outcome.process());

				if (stage != null) {
					stage.setIconified(true);
				}
				LaunchSplashOverlay.showAndAnimate(() -> {
					if (config.isCloseOnLaunch()) {
						Platform.exit();
					} else {
						setBusyState(false, isGameRunning() ? "EN EJECUCIÓN" : "JUGAR");
						playButton.setDisable(isGameRunning());
					}
				});
			} else {
				SoundService.getInstance().playError();
				setBusyState(false, "JUGAR");
			}
		}));
	}

	private void watchActiveGameProcess(Process process) {
		if (process == null) return;
		process.onExit().thenRun(() -> Platform.runLater(() -> {
			if (this.activeGameProcess == process) {
				this.activeGameProcess = null;
			}
			if (!launching) {
				playButton.setText("JUGAR");
				playButton.setDisable(false);
				configureButton.setDisable(false);
			}
			if (stage != null && !config.isCloseOnLaunch() && stage.isIconified()) {
				stage.setIconified(false);
				stage.toFront();
			}
			showTransientNotice("Sesión de Minecraft finalizada.", false);
		}));
	}

	private boolean isGameRunning() {
		return activeGameProcess != null && activeGameProcess.isAlive();
	}

	private void showInAppCrashModal(String cleanReason) {
		SoundService.getInstance().playError();
		this.activeGameProcess = null;
		if (stage != null) {
			stage.setIconified(false);
			stage.toFront();
		}
		setBusyState(false, "JUGAR");

		crashMessageLabel.setText(cleanReason != null && !cleanReason.isBlank()
				? cleanReason
				: "Minecraft se cerró inesperadamente al iniciar. Intenta verificar los archivos desde Configuración.");
		AnimationHelper.showModal(crashBackdrop, crashCard);
	}

	@FXML
	private void onCloseCrashModal() {
		SoundService.getInstance().playModalClose();
		AnimationHelper.hideModal(crashBackdrop, crashCard, null);
	}

	@FXML
	private void onOpenConfigFromCrash() {
		AnimationHelper.hideModal(crashBackdrop, crashCard, this::onSettingsClick);
	}

	@FXML
	private void onRetryFromCrash() {
		AnimationHelper.hideModal(crashBackdrop, crashCard, this::onPlayClick);
	}

	@FXML
	private void onConsumeCrashEvent(MouseEvent event) {
		event.consume();
	}

	private void setBusyState(boolean busy, String playLabel) {
		this.launching = busy;
		boolean lockPlay = busy || isGameRunning();
		playButton.setDisable(lockPlay);
		if (playLabel != null) {
			playButton.setText(playLabel);
		}
		configureButton.setDisable(busy);
		usernameField.setDisable(busy);
		if (validationHideTimer != null) {
			validationHideTimer.stop();
		}
		statusContainer.setVisible(busy);
		launchProgressBar.setVisible(busy);
		launchProgressBar.setManaged(busy);
		progressDetailLabel.setVisible(busy);
		progressDetailLabel.setManaged(busy);
		if (!busy) {
			launchProgressBar.setProgress(0.0);
			progressDetailLabel.setText("");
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
		progressDetailLabel.setVisible(false);
		progressDetailLabel.setManaged(false);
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
