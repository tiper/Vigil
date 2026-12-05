plugins {
    alias(libs.plugins.vigil.feature)
}

kotlin {
    sourceSets.commonMain.dependencies {
        // The lock screen keeps Back from reaching the screens behind it.
        implementation(libs.jetbrains.navigationevent.compose)
    }
}
