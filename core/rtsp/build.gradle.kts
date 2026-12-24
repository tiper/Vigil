plugins {
    alias(libs.plugins.vigil.kmp.library)
}

// RTSP and H.264 in plain Kotlin: no platform code, no DI, so the webOS relay (Kotlin/JS on Node)
// can use it as well as the apps.
kotlin {
    // The webOS service runs this on Node.js, so its tests run there too.
    js { nodejs() }

    sourceSets.commonMain.dependencies {
        api(libs.kotlinx.coroutines.core)
        api(projects.core.video)
        implementation(libs.kotlinx.io.core)
    }
}
