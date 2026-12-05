package io.github.tiper.vigil.ui

import androidx.lifecycle.ViewModel
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class LaunchCatchingTest {
    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun aFailedWriteIsHandedOverInsteadOfCrashing() = runTest {
        val failures = mutableListOf<String?>()
        object : ViewModel() {
            init {
                launchCatching(onFailure = { failures += it.message }) { error("Disk full") }
            }
        }
        assertEquals(listOf<String?>("Disk full"), failures)
    }

    @Test
    fun aFailureNobodyAskedAboutIsStillNoted() = runTest {
        object : ViewModel() {
            init {
                launchCatching { error("Not thought of") }
            }
        }
        assertTrue(Diagnostics.recent.any { "ui PROBLEM" in it && "Not thought of" in it })
    }
}
