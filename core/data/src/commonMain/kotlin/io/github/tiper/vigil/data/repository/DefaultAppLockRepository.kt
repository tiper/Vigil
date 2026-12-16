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
    private sealed interface Pin {
        /** As `salt:hash`. */
        data class Set(val hash: String) : Pin
        data object None : Pin

        /** The device won't open it, as before it's first unlocked after starting up. It counts as set until the device says. */
        data object Unreadable : Pin
    }

    /** `null` until read. */
    private val stored = MutableStateFlow<Pin?>(null)

    override fun observeEnabled(): Flow<Boolean> = channelFlow {
        launch { settle() }
        stored.filterNotNull().collect { send(it != Pin.None) }
    }.distinctUntilChanged()

    /** Reads the PIN until the device says what it is, or that there's none. */
    private suspend fun settle() {
        var tries = 0
        while (!isSettled() && read() == Pin.Unreadable) {
            if (++tries >= TRIES) stored.compareAndSet(null, Pin.Unreadable)
            delay(if (tries < TRIES) RETRY else RETRY_LATER)
        }
    }

    private fun isSettled() = stored.value.let { it != null && it != Pin.Unreadable }

    /** What the device says now, kept unless there was something better. */
    private suspend fun read(): Pin {
        val pin = withContext(ioDispatcher) {
            secrets.read(KEY)?.let(Pin::Set) ?: if (secrets.isMissing(KEY)) Pin.None else Pin.Unreadable
        }
        if (pin != Pin.Unreadable) stored.update { if (it == null || it == Pin.Unreadable) pin else it }
        return pin
    }

    override suspend fun setPin(pin: String?) {
        val value = pin?.let {
            val salt = Random.nextBytes(16)
            Base64.encode(salt) + ":" + Base64.encode(hash(it, salt))
        }
        withContext(ioDispatcher) { if (value == null) secrets.delete(KEY) else secrets.write(KEY, value) }
        stored.value = value?.let(Pin::Set) ?: Pin.None
    }

    private suspend fun known(): Pin = stored.value?.takeIf { it != Pin.Unreadable } ?: read()

    override suspend fun canRead(): Boolean = known() != Pin.Unreadable

    override suspend fun matches(pin: String): Boolean {
        val value = (known() as? Pin.Set)?.hash ?: return false
        val salt = Base64.decode(value.substringBefore(':', "").ifEmpty { return false })
        return hash(pin, salt).contentEquals(Base64.decode(value.substringAfter(':')))
    }

    override suspend fun failures(): Int? = withContext(ioDispatcher) {
        secrets.read(FAILURES_KEY)?.toIntOrNull() ?: if (secrets.isMissing(FAILURES_KEY)) 0 else null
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
