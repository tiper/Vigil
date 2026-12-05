import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.ExtensionAware
import org.gradle.kotlin.dsl.configure
import org.jetbrains.compose.ComposeExtension
import org.jetbrains.compose.resources.ResourcesExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/**
 * A UI module: [KmpLibraryConventionPlugin]'s targets without JS, plus Compose Multiplatform. In
 * browsers Compose draws with Skia compiled to WebAssembly, so the UI ships as Wasm only.
 */
class CmpConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        configureKmpLibrary(js = false)
        pluginManager.apply("org.jetbrains.compose")
        pluginManager.apply("org.jetbrains.kotlin.plugin.compose")

        (extensions.getByType(ComposeExtension::class.java) as ExtensionAware)
            .extensions.configure<ResourcesExtension> {
                // Each module gets its own Res class, e.g. io.github.tiper.vigil.feature.cameras.resources.Res
                packageOfResClass = "$defaultNamespace.resources"
            }

        extensions.configure<KotlinMultiplatformExtension> {
            extensions.configure<KotlinMultiplatformAndroidLibraryTarget> {
                androidResources { enable = true }
            }
            sourceSets.commonMain.dependencies {
                implementation(libs.library("compose-components-resources"))
                implementation(libs.library("compose-runtime"))
                implementation(libs.library("compose-foundation"))
                implementation(libs.library("compose-ui"))
                implementation(libs.library("compose-material3"))
                implementation(libs.library("compose-material-icons-core"))
            }
        }

        // Library modules don't have Compose UI tests yet; this check fails JS test runs without them.
        // Revisit (CMP-4906) when the first UI test is added.
        tasks.matching { it.name.startsWith("checkComposeUiTestConfigurationFor") }.configureEach {
            enabled = false
        }
    }
}
