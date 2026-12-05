package io.github.tiper.vigil.android.watch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import io.github.tiper.vigil.android.MainActivity
import io.github.tiper.vigil.android.R
import io.github.tiper.vigil.android.VigilApplication
import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Keeps the process, the CPU and the Wi-Fi awake while cameras are being watched or recorded and
 * the user asked for that to go on with Vigil closed. The watching itself is
 * [MotionMonitor][io.github.tiper.vigil.domain.motion.MotionMonitor]'s and the recording
 * [FootageRecorder][io.github.tiper.vigil.domain.footage.FootageRecorder]'s, which run with the process.
 */
class WatchService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Before anything else, however this ends, or Android stops the app.
        val notification = notification(intent?.getIntExtra(EXTRA_CAMERAS, 0) ?: 0, intent?.getIntExtra(EXTRA_RECORDING, 0) ?: 0)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: IllegalStateException) {
            // Brought back by Android while it doesn't allow this. It's tried again when Vigil opens.
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_TURN_OFF) {
            val graph = (application as VigilApplication).graph
            graph.appScope.launch {
                try {
                    graph.setWatchInBackground(false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A setting that can't be written isn't worth the app: the service stops either way.
                    Diagnostics.problem(e, "watch")
                }
            }
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vigil:watch")
                .apply { acquire() }
            @Suppress("DEPRECATION") // Its replacement is only for low-latency audio and games.
            wifiLock = applicationContext.getSystemService(WifiManager::class.java)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "vigil:watch")
                ?.apply { acquire() }
        }
        // Android brings it back if it has to stop it, without an intent.
        return START_STICKY
    }

    override fun onDestroy() {
        wakeLock?.release()
        wifiLock?.release()
        super.onDestroy()
    }

    /** Says what's going on: [cameras] watched for motion, [recording] recorded, or both. */
    private fun notification(cameras: Int, recording: Int): Notification {
        val doing = listOfNotNull(
            if (cameras > 0) resources.getQuantityString(R.plurals.watch_cameras, cameras, cameras) else null,
            if (recording > 0) resources.getQuantityString(R.plurals.watch_recording, recording, recording) else null,
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val turnOff = PendingIntent.getService(
            this,
            1,
            Intent(this, WatchService::class.java).setAction(ACTION_TURN_OFF),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return notificationBuilder()
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(if (cameras == 0 && recording > 0) R.string.watch_title_recording else R.string.watch_title))
            .apply { if (doing.isNotEmpty()) setContentText(doing.joinToString(" · ")) }
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.watch_turn_off), turnOff).build())
            .build()
    }

    @Suppress("DEPRECATION")
    private fun notificationBuilder(): Notification.Builder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.watch_channel), NotificationManager.IMPORTANCE_LOW),
            )
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
        }

    companion object {
        private const val CHANNEL_ID = "watching"
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_CAMERAS = "cameras"
        private const val EXTRA_RECORDING = "recording"
        private const val ACTION_TURN_OFF = "io.github.tiper.vigil.TURN_OFF_WATCHING"

        private val attempts = MutableStateFlow(0)

        /** With Vigil on screen, Android allows what it may have refused in the background. */
        fun tryAgain() {
            attempts.update { it + 1 }
        }

        /** Runs the service exactly while it's wanted. Call once, from `Application.onCreate`. */
        fun follow(graph: AppGraph, context: Context) {
            val intent = Intent(context, WatchService::class.java)
            graph.appScope.launch(Dispatchers.Main.immediate) {
                combine(
                    graph.observeViewSettings().map { it.watchInBackground },
                    graph.motionMonitor.watching,
                    graph.footageRecorder.recording,
                    attempts,
                ) { wanted, cameras, recording, attempt -> Wanted(wanted, cameras, recording, attempt) }
                    // Nothing's being watched yet just after starting, which mustn't stop a service Android brought back.
                    .dropWhile { it.wanted && it.cameras == 0 && it.recording == 0 }
                    .map { if (it.wanted) it else it.copy(cameras = 0, recording = 0) }
                    .distinctUntilChanged()
                    .collect { (_, cameras, recording) ->
                        if (cameras == 0 && recording == 0) {
                            context.stopService(intent)
                            return@collect
                        }
                        try {
                            intent.putExtra(EXTRA_CAMERAS, cameras).putExtra(EXTRA_RECORDING, recording)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
                        } catch (_: IllegalStateException) {
                            // In the background, Android can refuse. It's tried again the next time Vigil opens.
                        }
                    }
            }
        }
    }
}

/** What the service is for, and [attempt] to start it again when nothing else changed. */
private data class Wanted(val wanted: Boolean, val cameras: Int, val recording: Int, val attempt: Int)

/** Starting the process after a restart or an update is all this has to do. */
class StartupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}
