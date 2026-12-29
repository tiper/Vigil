plugins {
    alias(libs.plugins.vigil.feature)
}

kotlin {
    sourceSets.commonMain.dependencies {
        // The timeline in the device's time zone.
        implementation(libs.kotlinx.datetime)
    }
    // Skia's native library, which nothing else brings to the tests.
    sourceSets.desktopTest.dependencies {
        implementation(compose.desktop.currentOs)
        implementation(libs.compose.ui.test)
    }
}
