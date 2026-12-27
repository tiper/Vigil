package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.domain.diagnostics.CrashRepository
import io.github.tiper.vigil.domain.diagnostics.Redactor
import io.github.tiper.vigil.domain.diagnostics.withoutHomes
import io.github.tiper.vigil.domain.repository.CameraRepository
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlinx.coroutines.flow.first

/**
 * Keeps the report as it was written, camera details and all, in the app's own storage, and
 * cleans it on the way out, with the camera names known by then, and of home folders.
 */
@Inject
@ContributesBinding(AppScope::class)
internal class DefaultCrashRepository(
    private val store: KeyValueStore,
    private val cameras: CameraRepository,
) : CrashRepository {

    override fun keep(report: String) {
        // Every store writes without suspending, so this has finished when startCoroutine returns:
        // there's no time to wait for anything as the app goes down.
        val write: suspend () -> Unit = { store.write(KEY, report) }
        write.startCoroutine(Continuation(EmptyCoroutineContext) {})
    }

    override suspend fun waiting(): String? {
        val report = store.read(KEY) ?: return null
        // Home folders first, as a camera named like one, "home", would break the path up.
        return Redactor(cameras.observeCameras().first().map { it.name })(withoutHomes(report))
    }

    override suspend fun forget() = store.delete(KEY)

    private companion object {
        const val KEY = "crash.txt"
    }
}
