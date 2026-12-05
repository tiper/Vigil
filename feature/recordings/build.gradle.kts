plugins {
    alias(libs.plugins.vigil.feature)
}

kotlin {
    sourceSets.commonMain.dependencies {
        // The timeline in the device's time zone.
        implementation(libs.kotlinx.datetime)
    }
}
