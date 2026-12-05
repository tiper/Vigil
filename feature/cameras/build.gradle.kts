plugins {
    alias(libs.plugins.vigil.feature)
}

kotlin {
    sourceSets.commonMain.dependencies {
        // Asking before leaving an edited form.
        implementation(libs.jetbrains.navigationevent.compose)
    }
}
