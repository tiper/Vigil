plugins {
    alias(libs.plugins.vigil.kmp.library)
}

// Fakes of the domain's repositories, for the feature modules' tests.
kotlin {
    sourceSets.commonMain.dependencies {
        api(projects.core.domain)
    }
}
