plugins {
    alias(libs.plugins.vigil.cmp)
}

kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
            binaryOption("bundleId", "io.github.tiper.vigil.shared")
        }
    }

    sourceSets.commonMain.dependencies {
        // Exposed through AppGraph / App() to the platform apps.
        api(libs.compose.runtime)
        api(libs.metrox.viewmodel)

        implementation(projects.core.domain)
        implementation(projects.core.data)
        implementation(projects.core.ui)
        implementation(projects.feature.cameras)
        implementation(projects.feature.viewer)
        implementation(projects.feature.motion)
        implementation(projects.feature.recordings)
        implementation(projects.feature.settings)
        implementation(projects.feature.sync)
        implementation(projects.feature.lock)
        implementation(projects.feature.devicecamera)
        implementation(libs.metrox.viewmodel.compose)
        implementation(libs.jetbrains.navigation3.ui)
        implementation(libs.jetbrains.lifecycle.viewmodel.navigation3)
        implementation(libs.jetbrains.navigationevent.compose)
    }
    sourceSets.webMain.dependencies {
        implementation(libs.kotlinx.browser)
    }
}
