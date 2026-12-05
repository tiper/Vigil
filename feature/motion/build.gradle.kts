plugins {
    alias(libs.plugins.vigil.feature)
}

kotlin {
    sourceSets.commonMain.dependencies {
        // Event times in the device's time zone.
        implementation(libs.kotlinx.datetime)
        implementation(libs.jetbrains.navigationevent.compose)
    }
}
