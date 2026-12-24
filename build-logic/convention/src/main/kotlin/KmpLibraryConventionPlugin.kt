import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import com.android.build.api.dsl.Lint
import dev.zacsweers.metro.gradle.MetroPluginExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest

/**
 * Browser tests run in Karma + ChromeHeadless; skip them on machines without Chrome. Only as they're
 * about to run: disabling them would leave Karma out, and `kotlin-js-store` would differ by machine.
 */
private val hasHeadlessChrome: Boolean
    get() = System.getenv("CHROME_BIN") != null ||
        java.io.File("/Applications/Google Chrome.app").exists() ||
        listOf("google-chrome", "chromium", "chromium-browser").any { binary ->
            System.getenv("PATH").orEmpty().split(java.io.File.pathSeparator)
                .any { java.io.File(it, binary).canExecute() }
        }

/**
 * Base for every logic module: Android (KMP library), desktop JVM, iOS and Wasm targets, plus
 * Metro, and JS for the webOS service, which runs on the TV's Node.js. Android TV reuses the
 * Android target.
 */
class KmpLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = target.configureKmpLibrary(js = true)
}

/** [KmpLibraryConventionPlugin]'s setup; UI modules leave out [js], since only the service needs it. */
internal fun Project.configureKmpLibrary(js: Boolean) {
    pluginManager.apply("org.jetbrains.kotlin.multiplatform")
    pluginManager.apply("com.android.kotlin.multiplatform.library")
    // Without it the Android app's lint, which covers its modules too, sees none of their code.
    pluginManager.apply("com.android.lint")
    pluginManager.apply("dev.zacsweers.metro")

    // It's the app's lint that decides. On its own a module fails for nothing: its Android lint lacks the app's
    // manifest, permissions and all, and its desktop lint takes Compose's own functions for private ones.
    val reportOnly: Lint.() -> Unit = { abortOnError = false }
    extensions.configure(reportOnly)

    extensions.configure<MetroPluginExtension> {
        // Lets `internal` implementations contribute bindings across modules.
        generateContributionProviders.set(true)
    }

    extensions.configure<KotlinMultiplatformExtension> {
        extensions.configure<KotlinMultiplatformAndroidLibraryTarget> {
            namespace = defaultNamespace
            compileSdk {
                version = release(libs.version("android-compileSdk").toInt()) {
                    minorApiLevel = libs.version("android-compileSdkMinor").toInt()
                }
            }
            minSdk = libs.version("android-minSdk").toInt()
            withHostTest {}
            lint(reportOnly)
        }
        jvm("desktop")
        iosArm64()
        iosSimulatorArm64()
        if (js) js { browser { testTask { onlyIf { hasHeadlessChrome } } } }
        @OptIn(ExperimentalWasmDsl::class)
        wasmJs { browser { testTask { onlyIf { hasHeadlessChrome } } } }

        compilerOptions {
            freeCompilerArgs.add("-Xexpect-actual-classes")
        }

        sourceSets.commonTest.dependencies {
            implementation(libs.library("kotlin-test"))
            implementation(libs.library("kotlinx-coroutines-test"))
        }
    }

    // On Node.js, Mocha gives a test 2 seconds, which pairing's slow key derivation takes on a busy machine. As long as `runTest` gives.
    tasks.withType(KotlinJsTest::class.java).matching { it.name == "jsNodeTest" }.configureEach {
        useMocha { timeout = "60s" }
    }

    // A stuck test should fail, and CI's log should say which one.
    tasks.withType(Test::class.java).configureEach {
        timeout.set(java.time.Duration.ofMinutes(5))
        if (System.getenv("CI") != null) testLogging.events("started", "passed", "failed", "skipped")
    }
}
