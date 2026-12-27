package io.github.tiper.vigil.ui.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

@OptIn(ExperimentalCoroutinesApi::class)
class OneWriteAtATimeTest {
    @Test
    fun overlappingWritesLeaveTheLaterOneWhole() = runTest {
        val disk = StandardTestDispatcher(testScheduler, name = "disk")
        val file = StringBuilder()
        // Empties the file, then writes a character at a time, as a slow drive takes it.
        suspend fun write(text: String) = oneWriteAtATime {
            file.clear()
            text.forEach { file.append(it); yield() }
            true
        }

        launchOn(disk, { write("a longer list") }) {}
        launchOn(disk, { write("short") }) {}
        advanceUntilIdle()

        assertEquals("short", file.toString())
    }
}
