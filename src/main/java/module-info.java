module com.shadow.dixeolauncher {
    requires javafx.controls;
    requires javafx.fxml;
    requires javafx.graphics;
    requires java.net.http;
    requires java.desktop;
    requires jdk.management;
    requires com.google.gson;

    opens com.shadow.dixeolauncher to javafx.fxml, javafx.graphics;
    opens com.shadow.dixeolauncher.ui.controller to javafx.fxml;
    opens com.shadow.dixeolauncher.model to com.google.gson;

    exports com.shadow.dixeolauncher;
    exports com.shadow.dixeolauncher.model;
    exports com.shadow.dixeolauncher.service.audio;
    exports com.shadow.dixeolauncher.service.config;
    exports com.shadow.dixeolauncher.service.diagnostic;
    exports com.shadow.dixeolauncher.service.updater;
    exports com.shadow.dixeolauncher.service.minecraft;
    exports com.shadow.dixeolauncher.ui.controller;
    exports com.shadow.dixeolauncher.ui.util;
}
