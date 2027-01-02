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

// LanSyncTest multicasts on loopback. On a Mac a dual-stack socket ignores the interface it's given for IPv4 multicast,
// so the packets would leave by the default route and never reach loopback, or anywhere with no network. So it runs
// on its own, IPv4 only, and the rest, Bonjour's interop test among them, keep the stack the desktop app runs on.
val desktopTest = tasks.named<Test>("desktopTest") {
    filter.excludeTestsMatching("*.LanSyncTest")
}
val desktopLoopbackTest = tasks.register<Test>("desktopLoopbackTest") {
    description = "Runs LanSyncTest on an IPv4-only stack."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    testClassesDirs = files(desktopTest.map { it.testClassesDirs })
    classpath = files(desktopTest.map { it.classpath })
    filter.includeTestsMatching("*.LanSyncTest")
    systemProperty("java.net.preferIPv4Stack", "true")
}
tasks.named("check") { dependsOn(desktopLoopbackTest) }
tasks.named("allTests") { dependsOn(desktopLoopbackTest) }
