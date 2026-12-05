plugins {
    alias(libs.plugins.vigil.cmp)
}

compose.resources {
    // The words every screen shares, for the feature modules.
    publicResClass = true
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.core.domain)
            implementation(libs.kotlinx.datetime)
            implementation(libs.jetbrains.lifecycle.runtime.compose)
            implementation(libs.jetbrains.lifecycle.viewmodel)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
        }
        webMain.dependencies {
            implementation(libs.kotlinx.browser)
        }
        // Skia's native library, which nothing else brings to the tests.
        desktopTest.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(projects.core.rtsp)
        }
    }
}
