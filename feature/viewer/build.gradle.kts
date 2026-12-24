plugins {
    alias(libs.plugins.vigil.feature)
}

kotlin {
    sourceSets.commonMain.dependencies {
        implementation(libs.jetbrains.navigationevent.compose)
        // What happened today, in the device's time zone.
        implementation(libs.kotlinx.datetime)
    }
    // Skia's native library, which nothing else brings to the tests.
    sourceSets.desktopTest.dependencies {
        implementation(compose.desktop.currentOs)
        implementation(libs.compose.ui.test)
        // The app's own way from screen to screen, which decides what goes first as one closes.
        implementation(libs.jetbrains.navigation3.ui)
    }
}
