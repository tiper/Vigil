import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/**
 * Presentation-layer feature module. Features depend on the domain and shared UI only — never on
 * `:core:data` or on each other. Navigation between features is wired up in `:shared`. Their
 * tests share the fakes in `:core:testing`.
 */
class FeatureConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("vigil.cmp")

        extensions.configure<KotlinMultiplatformExtension> {
            sourceSets.commonMain.dependencies {
                implementation(project(":core:domain"))
                implementation(project(":core:ui"))
                implementation(libs.library("jetbrains-lifecycle-viewmodel-compose"))
                implementation(libs.library("jetbrains-lifecycle-runtime-compose"))
                implementation(libs.library("metrox-viewmodel-compose"))
            }
            sourceSets.commonTest.dependencies {
                implementation(project(":core:testing"))
            }
        }
    }
}
