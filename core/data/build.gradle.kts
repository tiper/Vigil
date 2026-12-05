import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

plugins {
    alias(libs.plugins.vigil.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            // Targets with raw sockets (everything but the browser), for WS-Discovery over UDP.
            group("socket") {
                withCompilations { it.platformType !in setOf(KotlinPlatformType.js, KotlinPlatformType.wasm) }
                // So iosMain sees what socketMain declares.
                group("native") { withNative() }
                group("jvmSocket") {
                    withCompilations { it.platformType in setOf(KotlinPlatformType.jvm, KotlinPlatformType.androidJvm) }
                }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(projects.core.domain)
            implementation(projects.core.rtsp)
            implementation(projects.core.sync)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.io.core)
            implementation(libs.kotlinx.datetime)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.auth)
            implementation(libs.xmlutil.core)
        }
        named("socketMain").dependencies {
            implementation(libs.ktor.network)
        }
        named("jvmSocketMain").dependencies {
            implementation(libs.ktor.network.tls)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        named("desktopMain").dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.java.keyring)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        webMain.dependencies {
            implementation(libs.ktor.client.js)
            implementation(libs.kotlinx.browser)
        }
        commonTest.dependencies {
            implementation(libs.ktor.client.mock)
        }
    }
}
