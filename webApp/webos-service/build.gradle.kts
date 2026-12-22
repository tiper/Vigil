plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// Vigil's service: Kotlin/JS for Node.js, sharing its RTSP and sync code with the apps. On a TV it
// runs sync for the native TV app; elsewhere it's the RTSP relay for browsers.
kotlin {
    js {
        outputModuleName = "service"
        nodejs()
        binaries.executable()
    }

    sourceSets.jsMain.dependencies {
        implementation(projects.core.domain)
        implementation(projects.core.rtsp)
        implementation(projects.core.sync)
        implementation(libs.kotlinx.serialization.json)
    }
    sourceSets.jsTest.dependencies {
        implementation(libs.kotlin.test)
    }
}

/** The service directory: the compiled modules plus webOS's manifests, for the TV app's package or for Node. */
val assembleService = tasks.register<Sync>("assembleService") {
    group = "distribution"
    description = "Assembles the service into the web app's build/dist/webos-service."
    from(tasks.named("jsProductionExecutableCompileSync"))
    from(layout.projectDirectory.dir("webos"))
    into(project(":webApp").layout.buildDirectory.dir("dist/webos-service"))
}
