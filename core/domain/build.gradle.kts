plugins {
    alias(libs.plugins.vigil.kmp.library)
}

kotlin {
    // The webOS service runs this on Node.js, so its tests run there too.
    js { nodejs() }

    sourceSets.commonMain.dependencies {
        api(libs.kotlinx.coroutines.core)
        api(projects.core.video)
    }
}
