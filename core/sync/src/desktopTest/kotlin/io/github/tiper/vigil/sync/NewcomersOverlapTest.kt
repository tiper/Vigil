package io.github.tiper.vigil.sync

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** On real threads, as what's tested here only happens when two run at once. */
class NewcomersOverlapTest {
    @Test
    fun aConnectionThatWasAnsweredIsNeverPushedOut() = runBlocking(Dispatchers.Default) {
        val group = SyncGroup.create(random)
        val network = Network()
        launch { engine(network, group).run() }
        var answered = 0
        var pushedOut = 0

        repeat(ROUNDS) { round ->
            val hello = byteArrayOf(SyncMessage.SYNC) + group.seal(SyncMessage.encode(SyncMessage.Hello("phone-$round", "phone")), random)
            // The phone is the oldest of as many as there's room for, so the next to come pushes it out.
            val phone = network.open()
            val idle = List(MAX_NEWCOMERS - 1) { network.open() }

            // It says hello just as that one comes.
            val greeting = launch { phone.toEngine.send(hello) }
            val until = System.nanoTime() + Random.nextLong(MAX_LEAD_NANOS)
            while (System.nanoTime() < until) Thread.onSpinWait()
            val last = network.open()
            greeting.join()

            if (withTimeout(10.seconds) { phone.fromEngine.receiveCatching() }.isSuccess) {
                answered++
                if (phone.job.isCancelled) pushedOut++
            }
            for (connection in idle + last + phone) {
                connection.toEngine.close()
                connection.job.join()
            }
        }

        assertTrue(answered > 0, "No hello was opened before the last connection came")
        assertEquals(0, pushedOut, "of $answered answered")
        coroutineContext.cancelChildren()
    }

    private fun engine(network: SyncNetwork, group: SyncGroup) = SyncEngine(
        me = SyncDevice("z-desktop", "z-desktop"),
        network = network,
        discovery = object : SyncDiscovery {
            override suspend fun advertise(adverts: Flow<SyncAdvert>) = awaitCancellation()

            override fun browse(): Flow<List<SyncService>> = flowOf(emptyList())
        },
        store = object : SyncStore {
            override val records = MutableStateFlow<Map<String, SyncRecord>>(emptyMap())

            override suspend fun apply(records: List<SyncRecord>) = Unit
        },
        settings = object : SyncSettings {
            override suspend fun group() = group

            override suspend fun setGroup(group: SyncGroup?) = Unit
        },
        random = random,
    )

    /** One end of a connection to the engine, and the [job] that serves the other. */
    private class Connection(val toEngine: Channel<ByteArray>, val fromEngine: Channel<ByteArray>, val job: Job)

    private class Network : SyncNetwork {
        private val listener = CompletableDeferred<Pair<CoroutineScope, suspend (SyncChannel) -> Unit>>()

        /** Connects, and returns once the engine waits for the first frame. */
        suspend fun open(): Connection {
            val (scope, onConnection) = listener.await()
            val toEngine = Channel<ByteArray>(Channel.UNLIMITED)
            val fromEngine = Channel<ByteArray>(Channel.UNLIMITED)
            val waiting = CompletableDeferred<Unit>()
            val channel = object : SyncChannel {
                override suspend fun read(): ByteArray? {
                    waiting.complete(Unit)
                    return toEngine.receiveCatching().getOrNull()
                }

                override suspend fun write(frame: ByteArray) = fromEngine.send(frame)

                override fun close() {
                    fromEngine.close()
                }
            }
            val job = scope.launch { onConnection(channel) }
            waiting.await()
            return Connection(toEngine, fromEngine, job)
        }

        override suspend fun listen(scope: CoroutineScope, onConnection: suspend (SyncChannel) -> Unit): Int {
            listener.complete(scope to onConnection)
            return 1
        }

        override suspend fun connect(host: String, port: Int): SyncChannel = error("Nothing to connect to")
    }

    private companion object {
        const val ROUNDS = 500

        /** Enough that sometimes the hello is opened first and sometimes the other comes first. */
        const val MAX_LEAD_NANOS = 300_000L

        val random = SecureRandom { Random.nextBytes(it) }
    }
}
