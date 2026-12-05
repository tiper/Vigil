import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

dependencies {
    implementation(projects.shared)
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
}

// The window icon; the installers and the macOS Dock take theirs from icons/ directly.
tasks.processResources { from("icons/icon.png") }

// The decoders RTSP cameras need, which the installers carry. The first build takes a minute or two
// to compile FFmpeg; on Windows that has to happen beforehand, in an MSYS2 shell (see native/build.sh),
// and all that's left here is to refuse to package without it.
val appResources = layout.buildDirectory.dir("appResources")
val windows = System.getProperty("os.name").startsWith("Windows")
val buildCodec = tasks.register<Exec>("buildCodec") {
    val output = appResources.map { it.dir("common") }
    val ffmpegSource = providers.gradleProperty("vigil.ffmpegSource")
    inputs.dir("native")
    environment("JAVA_HOME", System.getProperty("java.home"))
    val path = output.get().asFile.path
    // On Windows the library is already there, and Gradle clears what it doesn't know of from a task's outputs.
    if (windows) commandLine("cmd", "/c", "if not exist \"$path\\vigilcodec.dll\" exit 1")
    else {
        outputs.dir(output)
        commandLine(listOf("sh", "native/build.sh", path) + listOfNotNull(ffmpegSource.orNull))
    }
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(buildCodec) }

// A release's version, from its tag (see androidApp). Other builds stay 1.0.0, and so does macOS
// for a version that starts with 0, which its packages can't have.
val appVersion = providers.environmentVariable("VIGIL_VERSION").getOrElse("1.0.0")

compose.desktop {
    application {
        mainClass = "io.github.tiper.vigil.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            appResourcesRootDir.set(appResources)
            packageName = "Vigil"
            packageVersion = appVersion
            // Drawn by tools/icons/DesktopIcons.java, from the Android launcher icon.
            macOS {
                if (appVersion.startsWith("0.")) packageVersion = "1.0.0"
                iconFile.set(project.file("icons/icon.icns"))
                infoPlist {
                    extraKeysRawXml = """
                        <key>NSMicrophoneUsageDescription</key>
                        <string>Vigil records what you say while you hold the talk button, and plays it on the camera's speaker.</string>
                    """
                }
            }
            windows { iconFile.set(project.file("icons/icon.ico")) }
            linux { iconFile.set(project.file("icons/icon.png")) }
        }
    }
}
