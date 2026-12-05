plugins {
    `kotlin-dsl`
}

dependencies {
    compileOnly(libs.kotlin.gradlePlugin)
    compileOnly(libs.kotlin.composeCompilerGradlePlugin)
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.compose.gradlePlugin)
    compileOnly(libs.metro.gradlePlugin)
}

gradlePlugin {
    plugins {
        register("kmpLibrary") {
            id = libs.plugins.vigil.kmp.library.get().pluginId
            implementationClass = "KmpLibraryConventionPlugin"
        }
        register("cmp") {
            id = libs.plugins.vigil.cmp.get().pluginId
            implementationClass = "CmpConventionPlugin"
        }
        register("feature") {
            id = libs.plugins.vigil.feature.get().pluginId
            implementationClass = "FeatureConventionPlugin"
        }
    }
}
