plugins {
    alias(libs.plugins.vigil.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

// Device sync in plain Kotlin: the protocol, its crypto and the merge, with no platform code, so
// the webOS service (Kotlin/JS on Node) can use it as well as the apps. Callers supply the
// network and random bytes.
kotlin {
    // The webOS service runs this on Node.js, so its tests run there too.
    js { nodejs() }

    sourceSets.commonMain.dependencies {
        api(libs.kotlinx.coroutines.core)
        implementation(libs.kotlinx.serialization.json)
    }
}
