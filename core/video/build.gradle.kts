plugins {
    alias(libs.plugins.vigil.kmp.library)
}

// What a video frame is, in plain Kotlin: shared by the code that receives frames, the code that
// decides what to do with them, and the code that decodes them, none of which need each other.
kotlin {
    // The webOS service runs this on Node.js, so its tests run there too.
    js { nodejs() }

    sourceSets.commonMain.dependencies {
        implementation(libs.kotlinx.io.core)
    }
}
