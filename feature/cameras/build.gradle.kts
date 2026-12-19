plugins {
    alias(libs.plugins.vigil.feature)
}

kotlin {
    sourceSets.commonMain.dependencies {
        // Asking before leaving an edited form.
        implementation(libs.jetbrains.navigationevent.compose)
    }
    // Skia's native library, which nothing else brings to the tests.
    sourceSets.desktopTest.dependencies {
        implementation(compose.desktop.currentOs)
        implementation(libs.compose.ui.test)
    }
}
