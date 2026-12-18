plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Android Auto stays out of public releases: Play's review may refuse its pictures. To put it in a
// release for a test track: ./gradlew assembleRelease -Pvigil.androidAuto
val carBuildTypes = listOfNotNull("debug", "release".takeIf { providers.gradleProperty("vigil.androidAuto").isPresent })

// A release takes its version from its tag, which release.yml passes as VIGIL_VERSION; any other
// build is 0.1.0. The version code comes from the version alone, 1.2.3 being 1002003, so a newer
// release always installs over an older one.
val appVersion = providers.environmentVariable("VIGIL_VERSION").getOrElse("0.1.0")
val appVersionCode = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})""").matchEntire(appVersion)?.destructured
    ?.let { (major, minor, patch) -> major.toInt() * 1_000_000 + minor.toInt() * 1_000 + patch.toInt() }
    ?.takeIf { it > 0 }
    ?: error("VIGIL_VERSION must be three numbers under 1000, like 1.2.3, not \"$appVersion\"")

android {
    namespace = "io.github.tiper.vigil.android"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "io.github.tiper.vigil"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = appVersionCode
        versionName = appVersion
    }

    sourceSets {
        carBuildTypes.forEach {
            getByName(it) {
                kotlin.srcDir("src/car/kotlin")
                res.srcDir("src/car/res")
                manifest.srcFile("src/car/AndroidManifest.xml")
            }
        }
    }

    // Lint the shared modules too, so a call older Android lacks is caught wherever it is.
    lint { checkDependencies = true }

    // Android before 8 has no java.time, which is what dates and times are kept in. Without this,
    // every screen that shows a time dies on Android 7 and takes the whole app down with it.
    compileOptions { isCoreLibraryDesugaringEnabled = true }

    // From the environment, so that the key and its passwords never reach the repository.
    val releaseKey = providers.environmentVariable("VIGIL_KEYSTORE")
    if (releaseKey.isPresent) {
        signingConfigs.create("release") {
            storeFile = file(releaseKey.get())
            storePassword = providers.environmentVariable("VIGIL_KEYSTORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("VIGIL_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("VIGIL_KEY_PASSWORD").get()
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // To try a release build on a device: ./gradlew assembleRelease -Pvigil.debugSigned
            if (providers.gradleProperty("vigil.debugSigned").isPresent) {
                signingConfig = signingConfigs.getByName("debug")
            } else if (releaseKey.isPresent) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        // The release build as :benchmark measures it: an app of its own, beside any Vigil with real cameras.
        create("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".benchmark"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
        // The release build as :e2e drives it: an app of its own that starts with no cameras, so a
        // Vigil with real ones on the same device isn't touched.
        create("e2e") {
            initWith(getByName("release"))
            applicationIdSuffix = ".e2e"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
}

dependencies {
    implementation(projects.shared)
    implementation(projects.core.domain)
    // The camera's notification asks to keep it running as Vigil's screen does.
    implementation(projects.core.ui)
    // The server for using this device as a camera.
    implementation(projects.core.rtsp)
    implementation(libs.androidx.activity.compose)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    // kotlin-test on JUnit 4, which the Android plugin runs unit tests with.
    testImplementation(libs.kotlin.test) {
        capabilities { requireCapability("org.jetbrains.kotlin:kotlin-test-framework-junit") }
    }
    carBuildTypes.forEach {
        add("${it}Implementation", libs.androidx.car.app)
        add("${it}Implementation", libs.androidx.car.app.projected)
    }
}
