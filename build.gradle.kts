plugins {
    java
    application
    id("org.javamodularity.moduleplugin") version "1.8.15"
    id("org.openjfx.javafxplugin") version "0.0.13"
    id("org.beryx.jlink") version "3.0.1"
}

group = "com.shadow.dixeolauncher"
version = "1.0.0"

repositories {
    mavenCentral()
}

val junitVersion = "5.12.1"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}

application {
    mainModule.set("com.shadow.dixeolauncher")
    mainClass.set("com.shadow.dixeolauncher.LauncherBootstrap")
}

javafx {
    version = "21.0.6"
    modules = listOf("javafx.controls", "javafx.fxml", "javafx.graphics")
}

dependencies {
    implementation("com.google.code.gson:gson:2.11.0")
    testImplementation("org.junit.jupiter:junit-jupiter-api:${junitVersion}")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:${junitVersion}")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

tasks.jar {
    manifest {
        attributes["Main-Class"] = "com.shadow.dixeolauncher.LauncherBootstrap"
    }
}

tasks.register<Jar>("fatJar") {
    archiveClassifier.set("all")
    manifest {
        attributes["Main-Class"] = "com.shadow.dixeolauncher.LauncherBootstrap"
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(sourceSets.main.get().output)
    from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) }) {
        exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "module-info.class")
    }
}

val appIconFile = file("src/main/resources/assets/app-icon.ico")

jlink {
    forceMerge("javafx")
    mergedModule {
        additive = true
    }
    addExtraDependencies("javafx")
    options.set(listOf("--strip-debug", "--compress", "2", "--no-header-files", "--no-man-pages", "--bind-services"))
    launcher {
        name = "DixeoLauncher"
    }
    jpackage {
        imageName = "DixeoLauncher"
        installerType = "app-image"
        appVersion = "1.0.0"
        vendor = "Shadow"
        if (appIconFile.exists()) {
            icon = appIconFile.absolutePath
            imageOptions = listOf("--icon", appIconFile.absolutePath)
        } else {
            logger.warn("AVISO: No se encontró el ícono en ${appIconFile.absolutePath}")
        }
    }
}