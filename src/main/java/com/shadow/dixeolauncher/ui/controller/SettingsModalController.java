package com.shadow.dixeolauncher.ui.controller;

import com.shadow.dixeolauncher.model.LauncherConfig;
import com.shadow.dixeolauncher.service.audio.SoundService;
import com.shadow.dixeolauncher.service.diagnostic.DiagnosticService;
import com.shadow.dixeolauncher.ui.util.AnimationHelper;
import com.shadow.dixeolauncher.ui.util.SoundHelper;
import javafx.animation.FadeTransition;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.awt.Desktop;
import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

// Controlador modular del modal de configuracion con categorias (Rendimiento, Pantalla y General)
public class SettingsModalController {

	@FXML
	private StackPane modalBackdrop;

	@FXML
	private VBox modalCard;

	@FXML
	private Button closeModalTopBtn;

	@FXML
	private Button tabPerformanceBtn;

	@FXML
	private Button tabDisplayBtn;

	@FXML
	private Button tabGeneralBtn;

	@FXML
	private VBox performancePane;

	@FXML
	private VBox displayPane;

	@FXML
	private VBox generalPane;

	@FXML
	private Slider ramSlider;

	@FXML
	private Label ramQualityBadge;

	@FXML
	private Label ramValueLabel;

	@FXML
	private Label ramSystemHintLabel;

	@FXML
	private Button ramPreset2Btn;

	@FXML
	private Button ramPreset4Btn;

	@FXML
	private Button ramPreset6Btn;

	@FXML
	private Button ramPreset8Btn;

	@FXML
	private Button ramPreset12Btn;

	@FXML
	private CheckBox optimizeJvmCheck;

	@FXML
	private TextField resWidthField;

	@FXML
	private TextField resHeightField;

	@FXML
	private Label aspectRatioBadge;

	@FXML
	private Button detectMonitorBtn;

	@FXML
	private Button preset480Btn;

	@FXML
	private Button preset720Btn;

	@FXML
	private Button preset900Btn;

	@FXML
	private Button preset1080Btn;

	@FXML
	private Button preset1440Btn;

	@FXML
	private CheckBox fullscreenCheck;

	@FXML
	private TextField instanceDirField;

	@FXML
	private Button browseBtn;

	@FXML
	private Button openFolderBtn;

	@FXML
	private Slider volumeSlider;

	@FXML
	private Button muteToggleBtn;

	@FXML
	private Label volumeValueLabel;

	@FXML
	private CheckBox closeOnLaunchCheck;

	@FXML
	private Button verifyModpackBtn;

	@FXML
	private Label validationErrorLabel;

	@FXML
	private Button resetBtn;

	@FXML
	private Button cancelBtn;

	@FXML
	private Button saveBtn;

	private Stage ownerStage;
	private LauncherConfig workingConfig;
	private Consumer<LauncherConfig> onSaveCallback;
	private Runnable onVerifyRequestCallback;
	private int initialVolumeBeforeOpen = LauncherConfig.DEFAULT_UI_VOLUME;
	private int volumeBeforeMute = LauncherConfig.DEFAULT_UI_VOLUME;
	private long totalSystemRamMb = 8192L;
	private int safeMaxRamMb = LauncherConfig.DEFAULT_RAM_MB;
	private boolean modalOpen = false;

	@FXML
	public void initialize() {
		modalBackdrop.setVisible(false);
		modalBackdrop.setManaged(false);
		validationErrorLabel.setVisible(false);
		validationErrorLabel.setManaged(false);

		totalSystemRamMb = DiagnosticService.detectTotalSystemRamMb();
		safeMaxRamMb = DiagnosticService.computeSafeMaxRamMb();
		double maxSliderGb = Math.max(4.0, Math.min(16.0, Math.ceil(totalSystemRamMb / 1024.0)));

		ramSlider.setMin(2.0);
		ramSlider.setMax(maxSliderGb);
		ramSlider.setMajorTickUnit(2.0);
		ramSlider.setMinorTickCount(3);
		ramSlider.setBlockIncrement(0.5);
		ramSlider.setSnapToTicks(true);
		ramSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
			updateRamLabel(newVal.doubleValue());
			updateSliderFill(ramSlider);
		});

		volumeSlider.setMin(0.0);
		volumeSlider.setMax(100.0);
		volumeSlider.setMajorTickUnit(25.0);
		volumeSlider.setMinorTickCount(4);
		volumeSlider.setBlockIncrement(5.0);
		volumeSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
			int vol = (int) Math.round(newVal.doubleValue());
			if (vol > 0) {
				volumeBeforeMute = vol;
			}
			updateVolumeLabel(vol);
			updateSliderFill(volumeSlider);
			SoundService.getInstance().setUiVolume(vol);
		});
		volumeSlider.setOnMouseReleased(event -> SoundService.getInstance().playClick());

		fullscreenCheck.selectedProperty().addListener((obs, oldVal, selected) -> updateResolutionInputsDisabled(selected));

		SoundHelper.bindButtonSounds(tabPerformanceBtn);
		SoundHelper.bindButtonSounds(tabDisplayBtn);
		SoundHelper.bindButtonSounds(tabGeneralBtn);
		SoundHelper.bindButtonSounds(ramPreset2Btn);
		SoundHelper.bindButtonSounds(ramPreset4Btn);
		SoundHelper.bindButtonSounds(ramPreset6Btn);
		SoundHelper.bindButtonSounds(ramPreset8Btn);
		SoundHelper.bindButtonSounds(ramPreset12Btn);
		SoundHelper.bindButtonSounds(detectMonitorBtn);
		SoundHelper.bindButtonSounds(browseBtn);
		SoundHelper.bindButtonSounds(openFolderBtn);
		SoundHelper.bindButtonSounds(muteToggleBtn);
		SoundHelper.bindButtonSounds(verifyModpackBtn);
		SoundHelper.bindButtonSounds(preset480Btn);
		SoundHelper.bindButtonSounds(preset720Btn);
		SoundHelper.bindButtonSounds(preset900Btn);
		SoundHelper.bindButtonSounds(preset1080Btn);
		SoundHelper.bindButtonSounds(preset1440Btn);
		SoundHelper.bindButtonSounds(resetBtn);
		SoundHelper.bindButtonSounds(closeModalTopBtn);
		SoundHelper.bindButtonSounds(cancelBtn);
		SoundHelper.bindButtonSounds(saveBtn);

		resWidthField.textProperty().addListener((obs, oldVal, newVal) -> updateDisplayMetadata());
		resHeightField.textProperty().addListener((obs, oldVal, newVal) -> updateDisplayMetadata());

		selectTab(0, false);
	}

	public void open(
		Stage stage,
		LauncherConfig currentConfig,
		Consumer<LauncherConfig> onSave,
		Runnable onVerifyRequest
	) {
		this.ownerStage = stage;
		this.workingConfig = currentConfig != null ? currentConfig.copy() : LauncherConfig.createDefault();
		this.onSaveCallback = onSave;
		this.onVerifyRequestCallback = onVerifyRequest;
		this.initialVolumeBeforeOpen = this.workingConfig.getUiVolume();
		this.volumeBeforeMute = this.initialVolumeBeforeOpen > 0 ? this.initialVolumeBeforeOpen : LauncherConfig.DEFAULT_UI_VOLUME;
		this.modalOpen = true;

		selectTab(0, false);
		loadFieldsFromConfig(this.workingConfig);
		clearError();
		AnimationHelper.showModal(modalBackdrop, modalCard);
		Platform.runLater(() -> {
			updateSliderFill(ramSlider);
			updateSliderFill(volumeSlider);
		});
	}

	public boolean isOpen() {
		return modalOpen && modalBackdrop.isVisible();
	}

	public void closeFromEscape() {
		if (isOpen()) {
			onCancel();
		}
	}

	@FXML
	private void onSelectPerformanceTab() {
		selectTab(0, true);
		Platform.runLater(() -> updateSliderFill(ramSlider));
	}

	@FXML
	private void onSelectDisplayTab() {
		selectTab(1, true);
	}

	@FXML
	private void onSelectGeneralTab() {
		selectTab(2, true);
		Platform.runLater(() -> updateSliderFill(volumeSlider));
	}

	private void selectTab(int index, boolean animate) {
		setTabActive(tabPerformanceBtn, index == 0);
		setTabActive(tabDisplayBtn, index == 1);
		setTabActive(tabGeneralBtn, index == 2);

		showPane(performancePane, index == 0, animate);
		showPane(displayPane, index == 1, animate);
		showPane(generalPane, index == 2, animate);
	}

	private static void setTabActive(Button btn, boolean active) {
		if (btn == null) return;
		List<String> classes = btn.getStyleClass();
		if (active) {
			if (!classes.contains("settings-tab-btn-active")) {
				classes.add("settings-tab-btn-active");
			}
		} else {
			classes.remove("settings-tab-btn-active");
		}
	}

	private static void showPane(VBox pane, boolean show, boolean animate) {
		if (pane == null) return;
		pane.setVisible(show);
		pane.setManaged(show);
		if (show && animate) {
			pane.setOpacity(0.0);
			FadeTransition fade = new FadeTransition(Duration.millis(160), pane);
			fade.setFromValue(0.0);
			fade.setToValue(1.0);
			fade.play();
		} else if (show) {
			pane.setOpacity(1.0);
		}
	}

	private void loadFieldsFromConfig(LauncherConfig cfg) {
		double gb = cfg.getRamMb() / 1024.0;
		double snappedGb = Math.round(gb * 2.0) / 2.0;
		ramSlider.setValue(Math.max(ramSlider.getMin(), Math.min(ramSlider.getMax(), snappedGb)));
		updateRamLabel(ramSlider.getValue());
		optimizeJvmCheck.setSelected(cfg.isOptimizeJvm());

		instanceDirField.setText(cfg.getInstanceDirectory());
		resWidthField.setText(String.valueOf(cfg.getResolutionWidth()));
		resHeightField.setText(String.valueOf(cfg.getResolutionHeight()));
		fullscreenCheck.setSelected(cfg.isFullscreen());
		updateResolutionInputsDisabled(cfg.isFullscreen());
		updateDisplayMetadata();

		int vol = cfg.getUiVolume();
		volumeSlider.setValue(vol);
		updateVolumeLabel(vol);
		SoundService.getInstance().setUiVolume(vol);

		closeOnLaunchCheck.setSelected(cfg.isCloseOnLaunch());
		updateSliderFill(ramSlider);
		updateSliderFill(volumeSlider);
	}

	private void updateRamLabel(double gbValue) {
		double snappedGb = Math.round(gbValue * 2.0) / 2.0;
		int mb = (int) Math.round(snappedGb * 1024.0);
		ramValueLabel.setText(String.format(Locale.US, "%.1f GB · %d MB", snappedGb, mb));

		setPresetActive(ramPreset2Btn, mb == 2048);
		setPresetActive(ramPreset4Btn, mb == 4096);
		setPresetActive(ramPreset6Btn, mb == 6144);
		setPresetActive(ramPreset8Btn, mb == 8192);
		setPresetActive(ramPreset12Btn, mb == 12288);

		long absoluteCeilingMb = Math.max(LauncherConfig.MIN_RAM_MB, totalSystemRamMb - 1024L);
		if (ramPreset6Btn != null) ramPreset6Btn.setDisable(6144 > absoluteCeilingMb);
		if (ramPreset8Btn != null) ramPreset8Btn.setDisable(8192 > absoluteCeilingMb);
		if (ramPreset12Btn != null) ramPreset12Btn.setDisable(12288 > absoluteCeilingMb);

		if (ramQualityBadge != null) {
			ramQualityBadge.getStyleClass().removeAll("status-chip-good", "status-chip-warn");
			if (mb > safeMaxRamMb) {
				ramQualityBadge.setText("ALTO");
				ramQualityBadge.getStyleClass().add("status-chip-warn");
			} else if (mb >= 4096) {
				ramQualityBadge.setText("ÓPTIMO");
				ramQualityBadge.getStyleClass().add("status-chip-good");
			} else {
				ramQualityBadge.setText("LIGERO");
				ramQualityBadge.getStyleClass().add("status-chip-good");
			}
		}

		if (ramSystemHintLabel != null) {
			double sysGb = totalSystemRamMb / 1024.0;
			double safeGb = safeMaxRamMb / 1024.0;
			ramSystemHintLabel.getStyleClass().remove("ram-hint-warning");
			if (mb > safeMaxRamMb) {
				ramSystemHintLabel.getStyleClass().add("ram-hint-warning");
				ramSystemHintLabel.setText(String.format(
					Locale.US,
					"⚠ Excede lo recomendado (RAM total: %.1f GB · máximo seguro: %.1f GB)",
					sysGb,
					safeGb
				));
			} else {
				ramSystemHintLabel.setText(String.format(
					Locale.US,
					"RAM detectada: %.1f GB · Máximo seguro recomendado: %.1f GB",
					sysGb,
					safeGb
				));
			}
		}
	}

	private void updateVolumeLabel(int volumePercent) {
		boolean muted = volumePercent <= 0;
		volumeValueLabel.setText(muted ? "0% (Silencio)" : volumePercent + "%");
		if (muteToggleBtn != null) {
			muteToggleBtn.setText(muted ? "Activar audio" : "Silenciar");
		}
	}

	private static void updateSliderFill(Slider slider) {
		if (slider == null) return;
		Node track = slider.lookup(".track");
		if (track == null) return;
		double min = slider.getMin();
		double max = slider.getMax();
		double span = Math.max(0.0001, max - min);
		double pct = Math.max(0.0, Math.min(100.0, ((slider.getValue() - min) / span) * 100.0));
		track.setStyle(String.format(
			Locale.US,
			"-fx-background-color: linear-gradient(to right, #38BDF8 0%%, #38BDF8 %.1f%%, #1E293B %.1f%%, #1E293B 100%%);",
			pct,
			pct
		));
	}

	@FXML
	private void onRamPreset2() {
		ramSlider.setValue(2.0);
	}

	@FXML
	private void onRamPreset4() {
		ramSlider.setValue(4.0);
	}

	@FXML
	private void onRamPreset6() {
		ramSlider.setValue(Math.min(ramSlider.getMax(), 6.0));
	}

	@FXML
	private void onRamPreset8() {
		ramSlider.setValue(Math.min(ramSlider.getMax(), 8.0));
	}

	@FXML
	private void onRamPreset12() {
		ramSlider.setValue(Math.min(ramSlider.getMax(), 12.0));
	}

	@FXML
	private void onToggleMute() {
		int current = (int) Math.round(volumeSlider.getValue());
		if (current > 0) {
			volumeBeforeMute = current;
			volumeSlider.setValue(0);
		} else {
			volumeSlider.setValue(Math.max(20, volumeBeforeMute));
		}
	}

	@FXML
	private void onDetectMonitor() {
		Rectangle2D bounds = Screen.getPrimary().getBounds();
		int w = (int) Math.round(bounds.getWidth());
		int h = (int) Math.round(bounds.getHeight());
		applyResolutionPreset(Math.max(854, w), Math.max(480, h));
	}

	@FXML
	private void onBrowseInstanceDir() {
		DirectoryChooser chooser = new DirectoryChooser();
		chooser.setTitle("Seleccionar carpeta de instancia Minecraft");

		String currentPath = instanceDirField.getText();
		if (currentPath != null && !currentPath.isBlank()) {
			File existing = new File(currentPath.trim());
			if (existing.isDirectory()) {
				chooser.setInitialDirectory(existing);
			}
		}

		File selected = chooser.showDialog(ownerStage);
		if (selected != null) {
			instanceDirField.setText(selected.getAbsolutePath());
		}
	}

	@FXML
	private void onOpenInstanceDir() {
		String rawPath = instanceDirField.getText() != null ? instanceDirField.getText().trim() : "";
		if (rawPath.isEmpty() && workingConfig != null) {
			rawPath = workingConfig.getInstanceDirectory();
		}
		if (rawPath == null || rawPath.isBlank()) {
			SoundService.getInstance().playError();
			showError("No hay una carpeta de instalación configurada.");
			return;
		}

		File targetDir = new File(rawPath);
		if (!targetDir.exists() && !targetDir.mkdirs()) {
			File parent = targetDir.getParentFile();
			if (parent != null && parent.isDirectory()) {
				targetDir = parent;
			} else {
				SoundService.getInstance().playError();
				showError("No se pudo acceder o crear la carpeta de instalación.");
				return;
			}
		}

		clearError();
		File dirToOpen = targetDir;
		Thread opener = new Thread(() -> {
			try {
				if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
					Desktop.getDesktop().open(dirToOpen);
					return;
				}
			} catch (Exception ignored) {
			}
			try {
				String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
				if (os.contains("win")) {
					new ProcessBuilder("explorer.exe", dirToOpen.getAbsolutePath()).start();
				} else if (os.contains("mac")) {
					new ProcessBuilder("open", dirToOpen.getAbsolutePath()).start();
				} else {
					new ProcessBuilder("xdg-open", dirToOpen.getAbsolutePath()).start();
				}
			} catch (Exception ignored) {
			}
		}, "DixeoLauncher-OpenFolder");
		opener.setDaemon(true);
		opener.start();
	}

	@FXML
	private void onVerifyModpackClick() {
		this.modalOpen = false;
		AnimationHelper.hideModal(modalBackdrop, modalCard, () -> {
			if (onVerifyRequestCallback != null) {
				onVerifyRequestCallback.run();
			}
		});
	}

	@FXML
	private void onPreset480() {
		applyResolutionPreset(854, 480);
	}

	@FXML
	private void onPreset720() {
		applyResolutionPreset(1280, 720);
	}

	@FXML
	private void onPreset900() {
		applyResolutionPreset(1600, 900);
	}

	@FXML
	private void onPreset1080() {
		applyResolutionPreset(1920, 1080);
	}

	@FXML
	private void onPreset1440() {
		applyResolutionPreset(2560, 1440);
	}

	private void applyResolutionPreset(int width, int height) {
		resWidthField.setText(String.valueOf(width));
		resHeightField.setText(String.valueOf(height));
		clearError();
		updateDisplayMetadata();
	}

	private void updateResolutionInputsDisabled(boolean fullscreen) {
		resWidthField.setDisable(fullscreen);
		resHeightField.setDisable(fullscreen);
		if (detectMonitorBtn != null) detectMonitorBtn.setDisable(fullscreen);
		if (preset480Btn != null) preset480Btn.setDisable(fullscreen);
		if (preset720Btn != null) preset720Btn.setDisable(fullscreen);
		if (preset900Btn != null) preset900Btn.setDisable(fullscreen);
		if (preset1080Btn != null) preset1080Btn.setDisable(fullscreen);
		if (preset1440Btn != null) preset1440Btn.setDisable(fullscreen);
	}

	private void updateDisplayMetadata() {
		String wStr = resWidthField.getText() != null ? resWidthField.getText().trim() : "";
		String hStr = resHeightField.getText() != null ? resHeightField.getText().trim() : "";

		setPresetActive(preset480Btn, "854".equals(wStr) && "480".equals(hStr));
		setPresetActive(preset720Btn, "1280".equals(wStr) && "720".equals(hStr));
		setPresetActive(preset900Btn, "1600".equals(wStr) && "900".equals(hStr));
		setPresetActive(preset1080Btn, "1920".equals(wStr) && "1080".equals(hStr));
		setPresetActive(preset1440Btn, "2560".equals(wStr) && "1440".equals(hStr));

		if (aspectRatioBadge == null) return;
		try {
			int w = Integer.parseInt(wStr);
			int h = Integer.parseInt(hStr);
			if (w > 0 && h > 0) {
				int gcd = gcd(w, h);
				int rw = w / gcd;
				int rh = h / gcd;
				String tier = w >= 2560 ? " · QHD" : (w >= 1920 ? " · FHD" : (w >= 1280 ? " · HD" : ""));
				aspectRatioBadge.setText(rw + ":" + rh + tier);
				return;
			}
		} catch (NumberFormatException ignored) {
		}
		aspectRatioBadge.setText("Personalizada");
	}

	private static int gcd(int a, int b) {
		return b == 0 ? a : gcd(b, a % b);
	}

	private static void setPresetActive(Button btn, boolean active) {
		if (btn == null) return;
		List<String> styles = btn.getStyleClass();
		if (active) {
			if (!styles.contains("btn-preset-chip-active")) {
				styles.add("btn-preset-chip-active");
			}
		} else {
			styles.remove("btn-preset-chip-active");
		}
	}

	@FXML
	private void onResetDefaults() {
		LauncherConfig defaults = LauncherConfig.createDefault();
		loadFieldsFromConfig(defaults);
		clearError();
	}

	@FXML
	private void onCancel() {
		this.modalOpen = false;
		SoundService.getInstance().setUiVolume(initialVolumeBeforeOpen);
		SoundService.getInstance().playModalClose();
		AnimationHelper.hideModal(modalBackdrop, modalCard, null);
	}

	@FXML
	private void onBackdropClick() {
		onCancel();
	}

	@FXML
	private void onConsumeClick(MouseEvent event) {
		event.consume();
	}

	@FXML
	private void onSave() {
		int width;
		int height;
		try {
			width = Integer.parseInt(resWidthField.getText().trim());
			height = Integer.parseInt(resHeightField.getText().trim());
		} catch (NumberFormatException ex) {
			SoundService.getInstance().playError();
			selectTab(1, true);
			showError("La resolución debe ser numérica (ej. 1280 × 720).");
			return;
		}

		if (width < 640 || height < 480) {
			SoundService.getInstance().playError();
			selectTab(1, true);
			showError("La resolución mínima permitida es 640 × 480.");
			return;
		}

		String dirText = instanceDirField.getText() != null ? instanceDirField.getText().trim() : "";
		if (dirText.isEmpty()) {
			SoundService.getInstance().playError();
			selectTab(2, true);
			showError("Debes indicar una carpeta de instancia válida.");
			return;
		}

		double snappedGb = Math.round(ramSlider.getValue() * 2.0) / 2.0;
		int ramMb = (int) Math.round(snappedGb * 1024.0);
		long absoluteCeilingMb = Math.max(LauncherConfig.MIN_RAM_MB, totalSystemRamMb - 1024L);
		if (ramMb > absoluteCeilingMb) {
			SoundService.getInstance().playError();
			selectTab(0, true);
			showError(String.format(
				Locale.US,
				"La RAM asignada (%d MB) supera el límite seguro para tu PC. Reduce a %.1f GB o menos.",
				ramMb,
				safeMaxRamMb / 1024.0
			));
			return;
		}
		int volume = (int) Math.round(volumeSlider.getValue());

		workingConfig.setRamMb(ramMb);
		workingConfig.setOptimizeJvm(optimizeJvmCheck.isSelected());
		workingConfig.setInstanceDirectory(dirText);
		workingConfig.setResolutionWidth(width);
		workingConfig.setResolutionHeight(height);
		workingConfig.setFullscreen(fullscreenCheck.isSelected());
		workingConfig.setUiVolume(volume);
		workingConfig.setCloseOnLaunch(closeOnLaunchCheck.isSelected());
		workingConfig.validate();

		SoundService.getInstance().setUiVolume(workingConfig.getUiVolume());

		this.modalOpen = false;
		LauncherConfig savedSnapshot = workingConfig.copy();
		AnimationHelper.hideModal(modalBackdrop, modalCard, () -> {
			if (onSaveCallback != null) {
				onSaveCallback.accept(savedSnapshot);
			}
		});
	}

	private void showError(String message) {
		validationErrorLabel.setText(message);
		validationErrorLabel.setVisible(true);
		validationErrorLabel.setManaged(true);
	}

	private void clearError() {
		validationErrorLabel.setVisible(false);
		validationErrorLabel.setManaged(false);
	}
}
