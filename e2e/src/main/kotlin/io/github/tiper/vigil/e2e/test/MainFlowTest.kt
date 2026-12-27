package io.github.tiper.vigil.e2e.test

import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiAutomatorTestScope
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import androidx.test.uiautomator.descendants
import androidx.test.uiautomator.textAsString
import androidx.test.uiautomator.uiAutomator
import java.io.File
import kotlin.math.abs
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * Adds a camera, watches it and goes back to the grid, in the minified app with nothing on it,
 * against `tools/fake-camera` on the computer running the emulator. Then tries to export and
 * import the camera list with no file picker, and to import it from a file that can't be read.
 *
 * It finds things by the English words on screen, so changing those words means changing this.
 */
class MainFlowTest {
    /** What was on screen when it failed, kept with the test's results. */
    @get:Rule
    val screenOnFailure = object : TestWatcher() {
        override fun failed(e: Throwable, description: Description) {
            val results = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).takeScreenshot(File(results, "${description.methodName}.png"))
        }
    }

    /**
     * Keeps "isn't responding" dialogs about other apps off the screen while the test runs, then
     * puts the device's setting back. A slow emulator that has just started often finds its own
     * home screen too slow to answer, and the dialog saying so would cover Vigil.
     */
    @get:Rule
    val quietOtherApps = object : ExternalResource() {
        private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        private var before = "null"

        override fun before() {
            before = device.executeShellCommand("settings get global $HIDE_ERROR_DIALOGS").trim()
            device.executeShellCommand("settings put global $HIDE_ERROR_DIALOGS 1")
        }

        override fun after() {
            device.executeShellCommand(
                if (before == "null") "settings delete global $HIDE_ERROR_DIALOGS" else "settings put global $HIDE_ERROR_DIALOGS $before",
            )
        }
    }

    @Test
    fun addsACameraAndPlaysIt() = uiAutomator {
        startWithNothingOnIt()
        addCamera()

        val tile = tile()
        waitForLivePicture(tile.visibleBounds)

        tile.click()
        onElement(SLOW) { textAsString() == "Live" }
        waitForLivePicture(Rect(0, 0, device.displayWidth, device.displayHeight))

        pressBack()
        waitForLivePicture(tile().visibleBounds)
    }

    @Test
    fun saysSoWithoutAFilePicker() = uiAutomator {
        startWithNothingOnIt()
        addCamera()
        tile()
        withoutFilePicker {
            onElement { textAsString() == "Settings" }.click()
            tapRow("Export camera list")
            onElement { textAsString() == "Export" }.click()
            val notSaved = "The camera list wasn't saved"
            onElement { textAsString() == notSaved }
            // Until it goes, the message can cover the row to tap next.
            check(device.wait(Until.gone(By.text(notSaved)), SLOW)) { "\"$notSaved\" stayed on screen" }
            tapRow("Import camera list")
            onElement { textAsString() == "Import" }.click()
            onElement { textAsString() == "The cameras weren't imported" }
        }
    }

    @Test
    fun saysSoWhenTheFileCantBeRead() = uiAutomator {
        startWithNothingOnIt()
        withoutFilePicker(standIn = true) {
            onElement(SLOW) { textAsString() == "Settings" }.click()
            val notImported = "The cameras weren't imported"
            StandInFilePicker.picked = null
            StandInFilePicker.timesOpened = 0
            tapRow("Import camera list")
            check(onElementOrNull(5_000) { textAsString() == notImported } == null) { "Cancelling said \"$notImported\"" }
            check(StandInFilePicker.timesOpened == 1) { "The file picker didn't open" }
            // Nothing on the device answers for this address, as when a file has gone since it was listed.
            StandInFilePicker.picked = Uri.parse("content://$VIGIL.gone/cameras.json")
            tapRow("Import camera list")
            onElement { textAsString() == notImported }
        }
    }

    /**
     * Runs [block] on a device with no app to choose a file with, or only [StandInFilePicker] if
     * [standIn], then gives it back its own.
     */
    private fun UiAutomatorTestScope.withoutFilePicker(standIn: Boolean = false, block: () -> Unit) {
        // Those already off too: a run killed halfway leaves its own that way, and this one then puts it back.
        val pickers = device.executeShellCommand("pm list packages documentsui").lines()
            .filter { it.isNotBlank() }.map { it.removePrefix("package:").trim() }
        try {
            // Set even when it isn't wanted: a run killed halfway can leave it on.
            turnStandIn(on = standIn)
            pickers.forEach { device.executeShellCommand("pm disable-user --user 0 $it") }
            block()
        } finally {
            pickers.forEach { device.executeShellCommand("pm enable $it") }
            turnStandIn(on = false)
        }
    }

    private fun turnStandIn(on: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().context
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, StandInFilePicker::class.java),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            PackageManager.DONT_KILL_APP,
        )
    }

    /** Taps [row] in Settings, scrolled to if it's below the screen's edge. */
    private fun UiAutomatorTestScope.tapRow(row: String) {
        val text = By.text(row)
        val found = device.wait(Until.findObject(text), 5_000)
            ?: onElement { isScrollable }.scrollUntil(Direction.DOWN, Until.findObject(text))
        checkNotNull(found) { "No $row in Settings" }.click()
    }

    private fun UiAutomatorTestScope.startWithNothingOnIt() {
        device.executeShellCommand("pm clear $VIGIL")
        // With the dialogs off, one already up when the test began is waited out, unless it has gone.
        if (device.hasObject(By.textEndsWith("isn't responding"))) {
            try {
                onElementOrNull(5_000) { textAsString() == "Wait" }?.click()
            } catch (_: StaleObjectException) {
                // It closed between finding Wait and tapping it.
            }
        }
        startApp(VIGIL)
    }

    private fun UiAutomatorTestScope.addCamera() {
        onElement(SLOW) { textAsString() == "Add camera" }.click()
        // Adding starts with a search of the network, which can list real cameras, so the test taps
        // none of them and enters the fake camera's address. The search ending moves the button, so a
        // tap can miss it once.
        onElement(SLOW) { textAsString() == "Enter address" }.click()
        if (onElementOrNull(5_000) { textAsString() == FULL_ADDRESS } == null) onElement { textAsString() == "Enter address" }.click()
        onElement { textAsString() == FULL_ADDRESS }.click()
        onElement { textAsString() == "RTSP" }.click()
        field("Stream URL").text = FAKE_CAMERA
        field("Name").text = NAME
        // The button sits just above the navigation bar, which on this emulator is a window of the
        // home app. When a slow emulator's home app is restarted, the bar is gone until it's rebuilt
        // and the button lies lower meanwhile: a tap aimed then lands below it once the bar is back.
        // So it's tapped again if the camera hasn't reached the grid.
        onElement { isAddButton() }.click()
        if (onElementOrNull(5_000) { isTile() } == null) onElementOrNull(0) { isAddButton() }?.click()
    }

    /** The camera's place in the grid, which also says when it's reconnecting or failed. */
    private fun UiAutomatorTestScope.tile(): UiObject2 = onElement(SLOW) { isTile() }

    private fun AccessibilityNodeInfo.isTile() = contentDescription?.startsWith(NAME) == true

    /** The button that adds the camera, not the screen's title, which says the same. */
    private fun AccessibilityNodeInfo.isAddButton() = isClickable && descendants().any { it.textAsString() == "Add camera" }

    /** The text box labelled [label], scrolled to if it's below the screen's edge. */
    private fun UiAutomatorTestScope.field(label: String): UiObject2 {
        val field = By.clazz(EditText::class.java).hasDescendant(By.text(label))
        return device.findObject(field)
            ?: checkNotNull(onElement { isScrollable }.scrollUntil(Direction.DOWN, Until.findObject(field))) { "No $label field" }
    }

    /**
     * Waits until [area] of the screen shows the fake camera's colour bars, which nothing else in
     * Vigil has, moving: a still that Vigil remembered from before doesn't count.
     */
    private fun UiAutomatorTestScope.waitForLivePicture(area: Rect) {
        val until = System.currentTimeMillis() + SLOW
        var before = pixels(area)
        // Samples in a row that show the bars. The first can be caught while the black cover still
        // lifts off the picture, brightening it, so motion is measured only from the second on.
        var showing = 0
        while (true) {
            Thread.sleep(1_000)
            val now = pixels(area)
            // The bars are an eighth of the picture, and its scrolling rainbow alone changes a tenth of it every second.
            val magenta = now.count(::isMagenta)
            val changed = now.indices.count { differ(before[it], now[it]) }
            showing = if (magenta >= now.size / 100) showing + 1 else 0
            if (showing >= 3 && changed >= now.size / 100) return
            check(System.currentTimeMillis() < until) {
                // A screen of one colour means the screenshots themselves are blank, not the picture.
                "No live picture from the fake camera in $area: ${100 * magenta / now.size}% bars, " +
                    "${100 * changed / now.size}% changed, ${now.distinct().size} colours"
            }
            before = now
        }
    }

    private fun UiAutomatorTestScope.pixels(area: Rect): IntArray {
        val screen = uiAutomation.takeScreenshot()
        // A screenshot's pixels can't be read where it's kept, on the graphics card.
        val readable = screen.copy(Bitmap.Config.ARGB_8888, false)
        screen.recycle()
        return IntArray(area.width() * area.height()).also {
            readable.getPixels(it, 0, area.width(), area.left, area.top, area.width(), area.height())
            readable.recycle()
        }
    }

    private fun isMagenta(pixel: Int) = Color.red(pixel) > 180 && Color.green(pixel) < 80 && Color.blue(pixel) > 180

    private fun differ(a: Int, b: Int) =
        abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b)) > 60

    private companion object {
        const val VIGIL = "io.github.tiper.vigil.e2e"
        /** The fake camera, at the address the emulator gives the computer it runs on. */
        const val FAKE_CAMERA = "rtsp://10.0.2.2:8654/main"
        const val NAME = "Fake camera"
        const val FULL_ADDRESS = "Enter the full stream address instead"
        /** Long enough for a slow emulator, with no hardware acceleration, to connect and decode. */
        const val SLOW = 30_000L
        const val HIDE_ERROR_DIALOGS = "hide_error_dialogs"
    }
}
