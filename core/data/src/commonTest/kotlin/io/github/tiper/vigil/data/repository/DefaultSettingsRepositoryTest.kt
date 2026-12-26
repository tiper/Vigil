package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.local.SettingsLocalDataSource
import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageRetention
import io.github.tiper.vigil.domain.model.GridLayout
import io.github.tiper.vigil.domain.model.QuietHours
import io.github.tiper.vigil.domain.model.RecordingMode
import io.github.tiper.vigil.domain.model.ViewSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class DefaultSettingsRepositoryTest {
    private class Files : KeyValueStore {
        val files = HashMap<String, String>()
        var writes = 0
        var failing = false

        override suspend fun read(key: String) = files[key]

        override suspend fun write(key: String, value: String) {
            if (failing) error("Disk full")
            writes++
            files[key] = value
        }

        override suspend fun delete(key: String) {
            files -= key
        }
    }

    private val files = Files()

    private fun repository() = DefaultSettingsRepository(SettingsLocalDataSource(files, Json, Dispatchers.Unconfined))

    @Test
    fun startsFromTheDefaults() = runTest {
        assertEquals(ViewSettings(), repository().observeViewSettings().first())
    }

    @Test
    fun everySettingOutlivesTheApp() = runTest {
        val settings = ViewSettings(
            layout = GridLayout.TwoByTwo,
            group = "Outside",
            groupOrder = listOf("Outside", "Garage"),
            showStreamStats = true,
            watchInBackground = true,
            quietHours = QuietHours(22 * 60, 7 * 60),
            aimTipSeen = true,
            recording = mapOf(CameraId("front") to RecordingMode.Motion),
            retention = FootageRetention(maxGigabytes = 25, maxDays = 30),
        )

        repository().updateViewSettings { settings }

        assertEquals(settings, repository().observeViewSettings().first())
    }

    @Test
    fun anUnchangedSettingIsNeitherWrittenNorTold() = runTest {
        val repository = repository()
        repository.updateViewSettings { it.copy(showStreamStats = true) }
        val seen = mutableListOf<ViewSettings>()
        backgroundScope.launch { repository.observeViewSettings().toList(seen) }
        runCurrent()

        repository.updateViewSettings { it.copy(showStreamStats = true) }
        runCurrent()

        assertEquals(1, files.writes)
        assertEquals(1, seen.size)
    }

    @Test
    fun aSettingThatCannotBeWrittenIsNotShownAsChosen() = runTest {
        val repository = repository()
        files.failing = true

        assertFails { repository.updateViewSettings { it.copy(showStreamStats = true) } }

        assertEquals(ViewSettings(), repository.observeViewSettings().first())
    }

    @Test
    fun anUnreadableFileGivesTheDefaults() = runTest {
        files.files["settings.json"] = "{\"layout\":"

        assertEquals(ViewSettings(), repository().observeViewSettings().first())
    }
}
