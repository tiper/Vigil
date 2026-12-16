package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.tiper.vigil.domain.model.MAX_SPEAKER_CLIP_BYTES
import io.github.tiper.vigil.domain.model.SPEAKER_CLIP
import java.io.ByteArrayOutputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread

@Composable
actual fun rememberMicrophone(): Microphone? = remember { DesktopMicrophone() }

private class DesktopMicrophone : Microphone {
    private var line: TargetDataLine? = null
    private var reading: Thread? = null
    private var clip = ByteArrayOutputStream()

    // Desktop systems ask, if at all, when the line opens.
    override val isAllowed: Boolean = true

    override fun request(onRefused: () -> Unit) = Unit

    override fun openSettings() = Unit

    override fun start(): Boolean {
        val format = AudioFormat(SPEAKER_CLIP.sampleRate.toFloat(), 16, SPEAKER_CLIP.channels, true, false)
        val line = try {
            AudioSystem.getTargetDataLine(format).apply {
                open(format)
                start()
            }
        } catch (_: LineUnavailableException) {
            return false
        } catch (_: IllegalArgumentException) {
            return false // No microphone.
        }
        val clip = ByteArrayOutputStream().also { clip = it }
        this.line = line
        reading = thread(name = "microphone") {
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = line.read(buffer, 0, buffer.size)
                if (read <= 0) break
                clip.write(buffer, 0, minOf(read, MAX_SPEAKER_CLIP_BYTES - clip.size()))
            }
        }
        return true
    }

    override fun stop(): ByteArray? {
        val line = line ?: return ByteArray(0)
        line.close()
        reading?.join(STOP_TIMEOUT_MS)
        this.line = null
        return clip.toByteArray()
    }

    private companion object {
        const val BUFFER_SIZE = 1024
        const val STOP_TIMEOUT_MS = 500L
    }
}
