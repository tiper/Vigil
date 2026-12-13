package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.StreamPaths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class LearnedStreamPathsRepositoryTest {
    private val files = HashMap<String, String>()
    private val store = object : KeyValueStore {
        override suspend fun read(key: String) = files[key]

        override suspend fun write(key: String, value: String) {
            files[key] = value
        }

        override suspend fun delete(key: String) {
            files -= key
        }
    }
    private val repository = DefaultLearnedStreamPathsRepository(store, Json)
    private val camera = CameraModel("Acme", "Dome X1", "1.2.3")

    @Test
    fun pathsLearnedForAModelComeBackForAnotherCameraOfIt() = runTest {
        repository.learn(camera, StreamPaths("/live/main", "/live/sub", 8554))

        // Firmware writes the same name differently, and the firmware itself doesn't matter.
        assertEquals(listOf(StreamPaths("/live/main", "/live/sub", 8554)), repository.learned(CameraModel("ACME", "dome-x1")))
        assertEquals(emptyList(), repository.learned(CameraModel("Acme", "Dome X2")))
    }

    @Test
    fun theLatestComesFirstAndOnlyAFewAreKept() = runTest {
        listOf("/a", "/b", "/c", "/d", "/b").forEach { repository.learn(camera, StreamPaths(it)) }

        assertEquals(listOf("/b", "/d", "/c"), repository.learned(camera).map { it.main })
    }

    @Test
    fun aCameraThatDoesntSayItsModelTeachesNothing() = runTest {
        repository.learn(CameraModel("Acme", null), StreamPaths("/live"))

        assertTrue(files.isEmpty())
        assertEquals(emptyList(), repository.learned(CameraModel("Acme", null)))
    }

    @Test
    fun aDamagedFileIsStartedAfresh() = runTest {
        files["stream-paths.json"] = "{not json"

        assertEquals(emptyList(), repository.learned(camera))
        repository.learn(camera, StreamPaths("/live"))
        assertEquals(listOf(StreamPaths("/live")), repository.learned(camera))
    }
}
