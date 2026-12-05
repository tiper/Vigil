import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun VersionCatalog.library(alias: String): Provider<MinimalExternalModuleDependency> =
    findLibrary(alias).get()

internal fun VersionCatalog.version(alias: String): String =
    findVersion(alias).get().requiredVersion

/** `:feature:cameras` -> `io.github.tiper.vigil.feature.cameras` */
internal val Project.defaultNamespace: String
    get() = "io.github.tiper.vigil" + path.replace(':', '.').replace('-', '_')
