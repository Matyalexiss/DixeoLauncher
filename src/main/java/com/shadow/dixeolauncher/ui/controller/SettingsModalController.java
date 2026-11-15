package com.shadow.dixeolauncher.ui.controller;

import com.shadow.dixeolauncher.model.LauncherConfig;
import com.shadow.dixeolauncher.service.audio.SoundService;
import com.shadow.dixeolauncher.ui.util.AnimationHelper;
import com.shadow.dixeolauncher.ui.util.SoundHelper;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;

import java.io.File;
import java.util.Locale;
import java.util.function.Consumer;

// Controlador simplificado del modal de configuracion (RAM, directorio, resolucion y volumen de interfaz)
public class SettingsModalController {

	@FXML
	private StackPane modalBackdrop;

	@FXML
	private VBox modalCard;

	@FXML
	private Button closeModalTopBtn;

	@FXML
	private Slider ramSlider;

	@FXML
	private Label ramValueLabel;

	@FXML
	private TextField instanceDirField;

	@FXML
	private Button browseBtn;

	@FXML
	private TextField resWidthField;

	@FXML
	private TextField resHeightField;

	@FXML
	private Slider volumeSlider;

	@FXML
	private Label volumeValueLabel;

	@FXML
	private CheckBox closeOnLaunchCheck;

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
	private int initialVolumeBeforeOpen = LauncherConfig.DEFAULT_UI_VOLUME;

	@FXML
	public void initialize() {
		modalBackdrop.setVisible(false);
		modalBackdrop.setManaged(false);
		validationErrorLabel.setVisible(false);
		validationErrorLabel.setManaged(false);

		ramSlider.setMin(2.0);
		ramSlider.setMax(16.0);
		ramSlider.setMajorTickUnit(2.0);
		ramSlider.setMinorTickCount(3);
		ramSlider.setBlockIncrement(0.5);
		ramSlider.setSnapToTicks(true);
		ramSlider.valueProperty().addListener((obs, oldVal, newVal) -> updateRamLabel(newVal.doubleValue()));

		volumeSlider.setMin(0.0);
		volumeSlider.setMax(100.0);
		volumeSlider.setMajorTickUnit(25.0);
		volumeSlider.setMinorTickCount(4);
		volumeSlider.setBlockIncrement(5.0);
		volumeSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
			int vol = (int) Math.round(newVal.doubleValue());
			updateVolumeLabel(vol);
			SoundService.getInstance().setUiVolume(vol);
		});
		volumeSlider.setOnMouseReleased(event -> SoundService.getInstance().playClick());

		SoundHelper.bindButtonSounds(browseBtn);
		SoundHelper.bindButtonSounds(resetBtn);
		SoundHelper.bindButtonSounds(closeModalTopBtn);
		SoundHelper.bindButtonSounds(cancelBtn);
		SoundHelper.bindButtonSounds(saveBtn);
	}

	public void open(Stage stage, LauncherConfig currentConfig, Consumer<LauncherConfig> onSave) {
		this.ownerStage = stage;
		this.workingConfig = currentConfig != null ? currentConfig.copy() : LauncherConfig.createDefault();
		this.onSaveCallback = onSave;
		this.initialVolumeBeforeOpen = this.workingConfig.getUiVolume();

		loadFieldsFromConfig(this.workingConfig);
		clearError();
		AnimationHelper.showModal(modalBackdrop, modalCard);
	}

	private void loadFieldsFromConfig(LauncherConfig cfg) {
		double gb = cfg.getRamMb() / 1024.0;
		double snappedGb = Math.round(gb * 2.0) / 2.0;
		ramSlider.setValue(snappedGb);
		updateRamLabel(snappedGb);

		instanceDirField.setText(cfg.getInstanceDirectory());
		resWidthField.setText(String.valueOf(cfg.getResolutionWidth()));
		resHeightField.setText(String.valueOf(cfg.getResolutionHeight()));

		int vol = cfg.getUiVolume();
		volumeSlider.setValue(vol);
		updateVolumeLabel(vol);
		SoundService.getInstance().setUiVolume(vol);

		closeOnLaunchCheck.setSelected(cfg.isCloseOnLaunch());
	}

	private void updateRamLabel(double gbValue) {
		double snappedGb = Math.round(gbValue * 2.0) / 2.0;
		int mb = (int) Math.round(snappedGb * 1024.0);
		ramValueLabel.setText(String.format(Locale.US, "%.1f GB (%d MB)", snappedGb, mb));
	}

	private void updateVolumeLabel(int volumePercent) {
		String suffix = volumePercent <= 0 ? " (Silencio)" : "";
		volumeValueLabel.setText(volumePercent + "%" + suffix);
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
	private void onResetDefaults() {
		LauncherConfig defaults = LauncherConfig.createDefault();
		loadFieldsFromConfig(defaults);
		clearError();
	}

	@FXML
	private void onCancel() {
		SoundService.getInstance().setUiVolume(initialVolumeBeforeOpen);
		SoundService.getInstance().playModalClose();
		AnimationHelper.hideModal(modalBackdrop, modalCard, null);
	}

	@FXML
	private void onBackdropClick() {
		// Mantiene abierto el modal salvo al usar los controles explicitos de cierre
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
			showError("La resolucion debe ser numerica (ej. 1280 x 720).");
			return;
		}

		if (width < 640 || height < 480) {
			SoundService.getInstance().playError();
			showError("La resolucion minima permitida es 640 x 480.");
			return;
		}

		String dirText = instanceDirField.getText() != null ? instanceDirField.getText().trim() : "";
		if (dirText.isEmpty()) {
			SoundService.getInstance().playError();
			showError("Debes indicar una ruta de instancia valida.");
			return;
		}

		double snappedGb = Math.round(ramSlider.getValue() * 2.0) / 2.0;
		int ramMb = (int) Math.round(snappedGb * 1024.0);
		int volume = (int) Math.round(volumeSlider.getValue());

		workingConfig.setRamMb(ramMb);
		workingConfig.setInstanceDirectory(dirText);
		workingConfig.setResolutionWidth(width);
		workingConfig.setResolutionHeight(height);
		workingConfig.setUiVolume(volume);
		workingConfig.setCloseOnLaunch(closeOnLaunchCheck.isSelected());
		workingConfig.validate();

		SoundService.getInstance().setUiVolume(workingConfig.getUiVolume());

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
