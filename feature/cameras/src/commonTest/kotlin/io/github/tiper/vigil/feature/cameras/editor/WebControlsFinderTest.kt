package io.github.tiper.vigil.feature.cameras.editor

import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.model.WebPtzBrand
import io.github.tiper.vigil.domain.usecase.FindWebPtzUseCase
import io.github.tiper.vigil.testing.FakeWebPtz
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class WebControlsFinderTest {
    private val web = FakeWebPtz()
    private val state = MutableStateFlow(CameraEditorUiState())

    /** A finder for the camera at [address], searching at once as the editor's does. */
    private fun TestScope.finder(address: String = "192.168.1.20"): WebControlsFinder {
        state.update { it.copy(form = it.form.copy(address = address)) }
        val scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        return WebControlsFinder(scope, state, state::update, FindWebPtzUseCase(web))
    }

    @Test
    fun choosingWebControlsEndsTheSearchForThem() = runTest {
        web.found = WebPtz(WebPtzBrand.Hikvision, "http://192.168.1.20")
        web.takes = 2.seconds
        val finder = finder()
        finder.find()
        finder.choose(WebPtzBrand.Axis)
        // The search runs in the background, which advanceUntilIdle() doesn't wait for.
        advanceTimeBy(web.takes)
        runCurrent()
        assertEquals(WebPtzBrand.Axis, state.value.form.webPtz?.brand)
    }

    @Test
    fun webControlsThatCantBeAskedAreNotFound() = runTest {
        web.failing = true
        finder().find()
        advanceUntilIdle()
        assertEquals(WebPtzSearch.NotFound, state.value.webPtzSearch)
    }

    @Test
    fun webControlsFoundAreKept() = runTest {
        web.found = WebPtz(WebPtzBrand.Hikvision, "http://192.168.1.20")
        finder().find()
        advanceUntilIdle()
        assertNull(state.value.webPtzSearch)
        assertEquals(web.found, state.value.form.webPtz)
    }

    @Test
    fun aBrandsWebControlsLeaveOutTheUsualPort() = runTest {
        finder().choose(WebPtzBrand.Hikvision)
        assertEquals(WebPtz(WebPtzBrand.Hikvision, webAt(WebPtzBrand.Hikvision.port)), state.value.form.webPtz)
    }

    @Test
    fun aBrandsWebControlsStayOnHttpsWhenTheAddressIsOnIt() = runTest {
        finder("https://192.0.2.20").choose(WebPtzBrand.Foscam)
        assertEquals(WebPtz(WebPtzBrand.Foscam, "https://192.0.2.20"), state.value.form.webPtz)
    }

    private fun webAt(port: Int) = if (port == 80) "http://192.168.1.20" else "http://192.168.1.20:$port"
}
