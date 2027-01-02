import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

plugins {
    alias(libs.plugins.vigil.cmp)
}

compose.resources {
    // The words every screen shares, for the feature modules.
    publicResClass = true
}

kotlin {
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            // Where Skia draws Compose: everything but Android.
            group("skia") {
                withCompilations { it.platformType != KotlinPlatformType.androidJvm }
                // So iosMain and webMain see what skiaMain declares.
                group("native") { withNative() }
                group("web") { withCompilations { it.platformType in setOf(KotlinPlatformType.js, KotlinPlatformType.wasm) } }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(projects.core.domain)
            // Its public time formatting takes a TimeZone.
            api(libs.kotlinx.datetime)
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
            implementation(libs.compose.ui.test)
        }
    }
}
