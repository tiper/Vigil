import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser { commonWebpackConfig { outputFileName = "vigil.js" } }
        binaries.executable()
    }

    sourceSets.webMain.dependencies {
        implementation(projects.shared)
        implementation(libs.compose.ui)
        implementation(libs.kotlinx.browser)
    }
}

/** The web app, ready to serve from any static host. */
tasks.register<Sync>("assembleWebDistribution") {
    group = "distribution"
    description = "Assembles the web app into build/dist/web."
    from(tasks.named("wasmJsBrowserDistribution"))
    into(layout.buildDirectory.dir("dist/web"))
}
