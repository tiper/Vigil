plugins {
    alias(libs.plugins.vigil.feature)
}

kotlin {
    sourceSets.commonMain.dependencies {
        implementation(libs.jetbrains.navigationevent.compose)
        // What happened today, in the device's time zone.
        implementation(libs.kotlinx.datetime)
    }
}
