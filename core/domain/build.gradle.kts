plugins {
    alias(libs.plugins.vigil.kmp.library)
}

kotlin {
    sourceSets.commonMain.dependencies {
        api(libs.kotlinx.coroutines.core)
        api(projects.core.video)
    }
}
