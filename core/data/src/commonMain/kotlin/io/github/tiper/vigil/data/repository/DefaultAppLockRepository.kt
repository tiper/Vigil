package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.platform.Secret
import io.github.tiper.vigil.data.platform.SecretStore
import io.github.tiper.vigil.domain.repository.AppLockRepository
import io.github.tiper.vigil.sync.passcodeHash
import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The PIN's salted hash, as `salt:hash` in Base64, in the platform's secure store. */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
internal class DefaultAppLockRepository(
    private val secrets: SecretStore,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : AppLockRepository {
    /** `null` until read. One the device won't open counts as set until the device says. */
    private val stored = MutableStateFlow<Secret?>(null)

    override fun observeEnabled(): Flow<Boolean> = channelFlow {
        launch { settle() }
        stored.filterNotNull().collect { send(it != Secret.Missing) }
    }.distinctUntilChanged()

    /** Reads the PIN until the device says what it is, or that there's none. */
    private suspend fun settle() {
        var tries = 0
        while (!isSettled() && read() == Secret.Unreadable) {
            if (++tries >= TRIES) stored.compareAndSet(null, Secret.Unreadable)
            delay(if (tries < TRIES) RETRY else RETRY_LATER)
        }
    }

    private fun isSettled() = stored.value.let { it != null && it != Secret.Unreadable }

    /** What the device says now, kept unless there was something better. */
    private suspend fun read(): Secret {
        val pin = withContext(ioDispatcher) { secrets.lookUp(KEY) }
        if (pin != Secret.Unreadable) stored.update { if (it == null || it == Secret.Unreadable) pin else it }
        return pin
    }

    override suspend fun setPin(pin: String?) {
        val value = pin?.let {
            val salt = Random.nextBytes(16)
            Base64.encode(salt) + ":" + Base64.encode(hash(it, salt))
        }
        withContext(ioDispatcher) { if (value == null) secrets.delete(KEY) else secrets.write(KEY, value) }
        stored.value = value?.let(Secret::Found) ?: Secret.Missing
    }

    private suspend fun known(): Secret = stored.value?.takeIf { it != Secret.Unreadable } ?: read()

    override suspend fun canRead(): Boolean = known() != Secret.Unreadable

    override suspend fun matches(pin: String): Boolean {
        val value = (known() as? Secret.Found)?.value ?: return false
        val salt = Base64.decode(value.substringBefore(':', "").ifEmpty { return false })
        return hash(pin, salt).contentEquals(Base64.decode(value.substringAfter(':')))
    }

    override suspend fun failures(): Int? = withContext(ioDispatcher) {
        when (val failures = secrets.lookUp(FAILURES_KEY)) {
            is Secret.Found -> failures.value.toIntOrNull()
            Secret.Missing -> 0
            Secret.Unreadable -> null
        }
    }

    override suspend fun setFailures(count: Int) = withContext(ioDispatcher) {
        if (count == 0) secrets.delete(FAILURES_KEY) else secrets.write(FAILURES_KEY, count.toString())
    }

    /** Slow on purpose; kept off the main thread. */
    private suspend fun hash(pin: String, salt: ByteArray): ByteArray = withContext(Dispatchers.Default) { passcodeHash(pin, salt, ITERATIONS) }

    private companion object {
        const val KEY = "app-lock"
        val RETRY = 500.milliseconds
        val RETRY_LATER = 5.seconds

        /** Some seconds of nothing on the screen, and then the lock. */
        const val TRIES = 6
        const val FAILURES_KEY = "app-lock-failures"
        const val ITERATIONS = 20_000
    }
}
