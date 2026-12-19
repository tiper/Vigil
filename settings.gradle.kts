pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Vigil"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include(
    ":core:domain",
    ":core:data",
    ":core:ui",
    ":core:rtsp",
    ":core:video",
    ":core:sync",
    ":core:testing",
    ":feature:cameras",
    ":feature:viewer",
    ":feature:motion",
    ":feature:recordings",
    ":feature:settings",
    ":feature:sync",
    ":feature:lock",
    ":feature:devicecamera",
    ":shared",
    ":androidApp",
    ":benchmark",
    ":e2e",
    ":desktopApp",
    ":webApp",
    ":webApp:webos-service",
)
