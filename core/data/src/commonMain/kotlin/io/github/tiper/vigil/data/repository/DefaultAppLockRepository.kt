package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.platform.SecretStore
import io.github.tiper.vigil.domain.repository.AppLockRepository
import io.github.tiper.vigil.sync.passcodeHash
import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext

/** The PIN's salted hash, as `salt:hash` in Base64, in the platform's secure store. */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
internal class DefaultAppLockRepository(
    private val secrets: SecretStore,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : AppLockRepository {
    /** `""` for no PIN; `null` until read. */
    private val stored = MutableStateFlow<String?>(null)

    override fun observeEnabled(): Flow<Boolean> =
        stored.onStart { if (stored.value == null) stored.compareAndSet(null, read()) }.filterNotNull().map { it.isNotEmpty() }

    override suspend fun setPin(pin: String?) {
        val value = pin?.let {
            val salt = Random.nextBytes(16)
            Base64.encode(salt) + ":" + Base64.encode(hash(it, salt))
        }
        withContext(ioDispatcher) { if (value == null) secrets.delete(KEY) else secrets.write(KEY, value) }
        stored.value = value.orEmpty()
    }

    override suspend fun matches(pin: String): Boolean {
        val value = stored.value ?: read().also { stored.compareAndSet(null, it) }
        val salt = Base64.decode(value.substringBefore(':', "").ifEmpty { return false })
        return hash(pin, salt).contentEquals(Base64.decode(value.substringAfter(':')))
    }

    private suspend fun read(): String = withContext(ioDispatcher) { secrets.read(KEY).orEmpty() }

    /** Slow on purpose; kept off the main thread. */
    private suspend fun hash(pin: String, salt: ByteArray): ByteArray = withContext(Dispatchers.Default) { passcodeHash(pin, salt, ITERATIONS) }

    private companion object {
        const val KEY = "app-lock"
        const val ITERATIONS = 20_000
    }
}
