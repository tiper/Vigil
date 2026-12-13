package io.github.tiper.vigil.android.devicecamera

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.domain.model.ReturnBudget
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.first

/**
 * Brings the camera back by itself after Android restarted Vigil in the background, where the user
 * turned that on and lets Vigil display over other apps: that lets it open [CameraReturnActivity]
 * from the background.
 */
internal object CameraReturn {
    /**
     * Whether it opened since the camera last streamed: if being on screen didn't bring the camera
     * back, more of it won't either, until it has streamed and is lost again.
     */
    private val tried = AtomicBoolean(false)
    private val budget = ReturnBudget()
    private val saidTooOften = AtomicBoolean(false)

    /**
     * Opens Vigil for a moment, if the user allows it and it hasn't already for this loss of the
     * camera, or too often. A failure to open is thrown, for the caller to let go.
     */
    suspend fun bringBack(context: Context, graph: AppGraph) {
        // Android 10 and older let a camera service restarted in the background use the camera.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || tried.get()) return
        val settings = graph.observeDeviceCamera().first()
        if (!settings.enabled || !settings.comeBack || !Settings.canDrawOverlays(context)) return
        val kept = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val past = kept.getString(TIMES, null).orEmpty().split(',').mapNotNull(String::toLongOrNull)
        // Too often doesn't use up this loss's one try: a refusal after the oldest is long enough ago may still open it.
        val times = budget.spend(past, System.currentTimeMillis())
        if (times == null) {
            if (!saidTooOften.getAndSet(true)) Log.w(TAG, "Not opening Vigil to get the camera back: it did so ${past.size} times in ${budget.within}")
            return
        }
        if (!tried.compareAndSet(false, true)) return
        kept.edit().putString(TIMES, times.joinToString(",")).apply()
        Log.i(TAG, "Opening Vigil for a moment to get the camera back")
        context.startActivity(
            Intent(context, CameraReturnActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
            ),
        )
    }

    /** The camera streams: the next time it's lost, Vigil may open itself again. */
    fun cameraBack() {
        tried.set(false)
        saidTooOften.set(false)
    }

    private const val TAG = "VigilCamera"
    private const val PREFERENCES = "device-camera-return"
    private const val TIMES = "times"
}
