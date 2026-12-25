plugins {
    alias(libs.plugins.vigil.feature)
}

kotlin {
    // Skia's native library, which nothing else brings to the tests.
    sourceSets.desktopTest.dependencies {
        implementation(compose.desktop.currentOs)
        implementation(libs.compose.ui.test)
    }
}
