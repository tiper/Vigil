package io.github.tiper.vigil.ui.feed

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.tiper.vigil.domain.model.MAX_SPEAKER_CLIP_BYTES
import io.github.tiper.vigil.domain.model.SPEAKER_CLIP
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread

@Composable
actual fun rememberMicrophone(): Microphone? {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var refused by remember { mutableStateOf({}) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        // Refused for good, the system answers without asking: only its settings can undo that.
        if (!allowed && activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false) refused()
    }
    return remember {
        AndroidMicrophone(context) { onRefused ->
            refused = onRefused
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

private class AndroidMicrophone(private val context: Context, private val ask: (onRefused: () -> Unit) -> Unit) : Microphone {
    private var record: AudioRecord? = null
    private var reading: Thread? = null
    private var clip = ByteArrayOutputStream()

    @Volatile
    private var stopped = false

    override val isAllowed: Boolean
        get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun request(onRefused: () -> Unit) = ask(onRefused)

    override fun openSettings() =
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))

    @SuppressLint("MissingPermission") // Callers check isAllowed.
    override fun start(): Boolean {
        val size = AudioRecord.getMinBufferSize(SPEAKER_CLIP.sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (size <= 0) return false
        val record = try {
            // The voice source cleans up what the phone's own speaker adds.
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, SPEAKER_CLIP.sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size * 2)
        } catch (_: RuntimeException) {
            return false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }
        record.startRecording()
        val clip = ByteArrayOutputStream().also { clip = it }
        stopped = false
        this.record = record
        reading = thread(name = "microphone") {
            val buffer = ByteArray(size)
            while (!stopped) {
                val read = record.read(buffer, 0, buffer.size)
                if (read < 0) break
                clip.write(buffer, 0, minOf(read, MAX_SPEAKER_CLIP_BYTES - clip.size()))
            }
        }
        return true
    }

    override fun stop(): ByteArray? {
        val record = record ?: return ByteArray(0)
        stopped = true
        reading?.join(STOP_TIMEOUT_MS)
        record.stop()
        record.release()
        this.record = null
        return clip.toByteArray()
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 500L
    }
}
