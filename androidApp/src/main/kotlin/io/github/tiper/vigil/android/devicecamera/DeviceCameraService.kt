package io.github.tiper.vigil.android.devicecamera

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import io.github.tiper.vigil.android.VigilApplication
import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.domain.model.DEVICE_CAMERA_ONVIF_PORT
import io.github.tiper.vigil.domain.model.DEVICE_CAMERA_PATH
import io.github.tiper.vigil.domain.model.DEVICE_CAMERA_PORT
import io.github.tiper.vigil.domain.model.DEVICE_CAMERA_PREVIEW_PORT
import io.github.tiper.vigil.domain.model.DeviceCameraFailure
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.DeviceCameraParameters
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.DeviceCameraStatus
import io.github.tiper.vigil.domain.model.deviceCameraAddress
import io.github.tiper.vigil.domain.model.deviceCameraBitRate
import io.github.tiper.vigil.domain.model.deviceCameraPreviewAddress
import io.github.tiper.vigil.rtsp.server.HttpDigest
import io.github.tiper.vigil.rtsp.server.OnvifPicture
import io.github.tiper.vigil.rtsp.server.OnvifResponder
import io.github.tiper.vigil.rtsp.server.RtspServer
import io.github.tiper.vigil.rtsp.server.onvifUuid
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.security.SecureRandom
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Makes this device a camera: streams its camera to the local network for as long as the user has
 * that turned on, with the screen off and Vigil closed too, under a notification that says so.
 */
@OptIn(ExperimentalCoroutinesApi::class) // transformLatest
class DeviceCameraService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var streaming: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    /** What the notification last said, and whether the microphone is part of the service. */
    @Volatile
    private var shown = 0 to false
    private val graph: AppGraph get() = (application as VigilApplication).graph

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createDeviceCameraChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Before anything else, however this ends, or Android stops the app.
        try {
            // Opening Vigil starts the service again: it stays as it was.
            foreground(shown.first, shown.second)
        } catch (_: IllegalStateException) {
            // Brought back by Android while it doesn't allow this. It's tried again when Vigil opens.
            stopSelf()
            return START_NOT_STICKY
        } catch (_: SecurityException) {
            // The camera permission was taken back.
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_TURN_OFF) {
            val graph = graph
            // A write that fails leaves the setting on: the service stops all the same, until Vigil next starts.
            graph.appScope.launch { catching { graph.updateDeviceCamera { it.copy(enabled = false) } } }
            stopSelf()
            return START_NOT_STICKY
        }
        if (streaming == null) {
            // A camera nobody is looking at still has to stay awake, and on the network.
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vigil:camera")
                .apply { acquire() }
            @Suppress("DEPRECATION") // Its replacement is only for low-latency audio and games.
            wifiLock = applicationContext.getSystemService(WifiManager::class.java)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "vigil:camera")
                ?.apply { acquire() }
            streaming = scope.launch {
                // Only what viewers sign in with restarts the stream; the picture's settings only
                // restart the camera, and the microphone comes and goes on its own.
                graph.observeDeviceCamera()
                    .distinctUntilChanged { a, b -> a.enabled == b.enabled && a.credentials == b.credentials }
                    .collectLatest { if (it.enabled) stream(it) }
            }
        }
        // Android brings it back if it has to stop it, without an intent.
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        graph.reportDeviceCamera(DeviceCameraStatus.Off)
        wakeLock?.release()
        wifiLock?.release()
        super.onDestroy()
    }

    /** Streams as [settings] say until cancelled, through cameras and networks that come and go. */
    private suspend fun stream(settings: DeviceCameraSettings): Unit = coroutineScope {
        val graph = graph
        graph.reportDeviceCamera(DeviceCameraStatus.Starting)
        // The microphone is part of what this service says it does from the start, wherever it may
        // be used: Android refuses to add it later, from the background, when a viewer asks for sounds.
        val mayHear = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val socket = listenWhenFree()
        val random = SecureRandom()
        var camera: CameraStream? = null
        // What each lens can do, asked once for viewers to choose from.
        val capabilities = CameraCapabilities(this@DeviceCameraService)
        val controls = DeviceCameraControls(
            lens = settings.lens,
            wanted = settings.mode,
            everyLens = DeviceCameraLens.entries.all(capabilities::hasLens),
            hasLight = capabilities::hasLight,
            dimmableLight = capabilities::dimmableLight,
            lensModes = capabilities::modes,
        )
        val speaker = Speaker()
        val server = RtspServer(
            username = settings.credentials.username,
            password = settings.credentials.password,
            path = DEVICE_CAMERA_PATH,
            nonce = { ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) } },
            onKeyframeWanted = { camera?.requestKeyframe() },
            parameters = controls.parameters,
            speaker = speaker::play,
        )
        // The same camera, small, for grids: its own listener and sign-in on its own port, so that
        // a viewer wanting little doesn't wake the whole stream, and neither waits on the other.
        val previewServer = RtspServer(
            username = settings.credentials.username,
            password = settings.credentials.password,
            path = DEVICE_CAMERA_PATH,
            nonce = { ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) } },
            onKeyframeWanted = { camera?.requestKeyframe() },
        )
        val local = MutableStateFlow<List<InetAddress>>(emptyList())
        val streaming = MutableStateFlow<DeviceCameraMode?>(null)
        // Raised while a still is being fetched: that keeps the camera running, as a viewer does.
        val stillWanted = MutableStateFlow(0)

        val isLocal: (InetAddress) -> Boolean = { it.isLoopbackAddress || it in local.value }
        launch { localAddresses().collect { local.value = it } }
        launch { socket.accept(isLocal = isLocal, serve = server::serve) }
        launch {
            val previewSocket = listenWhenFree(DEVICE_CAMERA_PREVIEW_PORT)
            launch { previewSocket.accept(isLocal = isLocal, serve = previewServer::serve) }
            // Watching the small stream starts and stops its encoder, without disturbing the big one.
            previewServer.wanted.map { it > 0 }.distinctUntilChanged().collect { camera?.previewChanged() }
        }
        // Recorders that aren't Vigil — Hikvision's panels and NVRs above all — look for cameras
        // over ONVIF and never over mDNS. Neither of these is worth failing the stream over.
        val stills = DeviceCameraStills(
            cameraUp = { camera != null },
            fromCamera = { camera?.still() },
            keyframes = graph.keyframeDecoder(),
            latest = server.latestKeyframe,
            keepKeyframes = server::keepStills,
            wanted = stillWanted,
            askForOne = { camera?.requestKeyframe() },
        )
        val stillAddress: (String) -> String = { host -> "http://$host:$DEVICE_CAMERA_ONVIF_PORT$STILL_PATH" }
        val onvif = OnvifResponder(
            username = settings.credentials.username,
            password = settings.credentials.password,
            uuid = onvifUuid(settings.cameraId.value.ifEmpty { deviceName() }),
            name = deviceName(),
            streamUrl = ::deviceCameraAddress,
            servicePort = DEVICE_CAMERA_ONVIF_PORT,
            picture = {
                val mode = streaming.value ?: settings.mode
                OnvifPicture(
                    mode.width,
                    mode.height,
                    mode.frameRate,
                    bitRate = deviceCameraBitRate(mode.width, mode.height, mode.frameRate),
                    keyframeInterval = mode.frameRate * KEYFRAME_SECONDS,
                    h264Profile = server.h264Profile ?: "Baseline",
                )
            },
            stillUrl = stillAddress.takeIf { stills.isAvailable },
            hears = mayHear,
            prefixLength = ::prefixLengthOf,
            now = ::onvifNow,
        )
        // The ONVIF side is a convenience and must never take the stream down with it: the port
        // could be taken, or the platform could refuse multicast. It says so in the log, since
        // nothing else in the app would show that a recorder can't find this camera.
        // Stills are signed in for as the stream is, with Digest, which recorders and Vigil both speak.
        val stillSignIn = HttpDigest(
            username = settings.credentials.username,
            password = settings.credentials.password,
            nonce = { ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) } },
        )
        launch { catching("answer ONVIF") { serveOnvif(onvif, isLocal, stillSignIn, stills::jpeg) } }
        launch { catching("answer discovery probes") { answerDiscoveryProbes(onvif, local) } }
        // The camera, and the microphone with it, only run while something wants them, and a little
        // after, so one that comes back doesn't wait. Old phones stay cool that way.
        //
        // Everything that wants the camera counts the same: someone watching the whole stream, or
        // only the small one, which still needs the camera filming; and a recorder fetching a
        // still, so that polling the snapshot address keeps the camera warm instead of starting it
        // over for every picture.
        val wanted = combine(server.wanted, previewServer.wanted, stillWanted) { whole, small, stills ->
            whole + small + stills > 0
        }
            .distinctUntilChanged()
            .transformLatest { wanted ->
                if (!wanted) delay(RESTING_AFTER)
                emit(wanted)
            }
        // The camera runs at first too, until the picture's size and the encoder's settings are
        // known, so viewers can be told them at once. Once they are, it sleeps straight away where
        // nobody is watching, rather than resting the while a viewer that left is given: a phone
        // that films while nothing watches warms up for nothing, and on a small one the encoder
        // leaves no room for the decoders its own screen needs.
        val awake = flow {
            emit(true)
            streaming.filterNotNull().first()
            emitAll(wanted.onStart { emit(server.wanted.value + previewServer.wanted.value > 0) })
        }.distinctUntilChanged()
        if (mayHear) {
            catching("say the microphone may be used") { foreground(shown.first, true) }
            // Whoever subscribed to its sound alerts is waiting to be told, so the microphone listens
            // for them, and stops once none are left. Subscriptions lapse unless renewed: asked again.
            val subscribed = flow {
                while (true) {
                    emit(onvif.isSubscribed)
                    delay(SUBSCRIBERS_CHECKED)
                }
            }.distinctUntilChanged()
            val offered = graph.observeDeviceCamera().map { it.sound }.distinctUntilChanged()
            val ear = SoundEar { loudness -> onvif.heard(loudness != null, loudness) }
            launch {
                combine(offered, wanted, subscribed) { offered, watched, subscribed -> Microphone(offered, offered && watched, subscribed) }
                    .distinctUntilChanged()
                    .collectLatest { microphone ->
                        // Nobody hears the end of a sound once the microphone stops for it.
                        if (!microphone.alerts) ear.stop()
                        // Offered from the start: a viewer can ask what there is before the microphone is on.
                        server.sound(if (microphone.offered) SoundStream.FORMAT else null)
                        if (!microphone.inUse) return@collectLatest
                        // A microphone that gave out, to another app say, is tried again while someone listens.
                        while (true) {
                            val heard: (ByteArray, Int) -> Unit = if (microphone.alerts) ear::heard else { _, _ -> }
                            SoundStream(server.takeIf { microphone.streamed }, heard).run()
                            if (microphone.offered) server.sound(SoundStream.FORMAT)
                            delay(RETRY)
                        }
                    }
            }
        }
        launch { controls.light.value.collect { camera?.light(controls.lightOn) } }
        launch { controls.brightness.value.collect { camera?.lightLevel(controls.lightLevel) } }
        // A viewer's choice of lens is the device's, as if made on it.
        launch {
            controls.lens.value.collect { value ->
                val chosen = DeviceCameraParameters.lensNamed(value) ?: return@collect
                graph.updateDeviceCamera { if (it.lens == chosen) it else it.copy(lens = chosen) }
            }
        }
        launch {
            controls.mode.value.collect { value ->
                val chosen = controls.viewersMode(value) ?: return@collect
                Log.i("VigilCamera", "A viewer asked for ${chosen.width}x${chosen.height} at ${chosen.frameRate} a second")
                graph.updateDeviceCamera { if (it.mode == chosen) it else it.copy(mode = chosen) }
            }
        }
        launch { announceOnNetwork(deviceName()) }
        launch { speaker.releaseWhenQuiet() }
        val host = local.map { it.firstOrNull()?.hostAddress }.distinctUntilChanged()
        launch {
            combine(streaming, controls.modesOnOffer, host, server.viewers) { streaming, offered, host, viewers ->
                streaming?.let { DeviceCameraStatus.Streaming(host?.let(::deviceCameraAddress), viewers, it, offered) }
            }
                .distinctUntilChanged()
                .collect { status ->
                    if (status == null) return@collect
                    graph.reportDeviceCamera(status)
                    try {
                        foreground(status.viewers, mayHear)
                    } catch (_: RuntimeException) {
                        // In the background, Android may refuse the microphone: the notification keeps its last count.
                    }
                }
        }
        // Paired devices find the camera here without anyone typing this: once it streams, and
        // again when the address changes or sync brings back an older copy, not with every viewer.
        launch {
            graph.announceDeviceCamera.keep(
                combine(streaming.map { it != null }.distinctUntilChanged(), host) { streams, host -> host?.takeIf { streams } }.distinctUntilChanged(),
                deviceName(),
            )
        }
        awake
            .combine(
                graph.observeDeviceCamera().distinctUntilChanged { a, b ->
                    a.lens == b.lens && a.mode == b.mode && a.night == b.night && a.nightMono == b.nightMono
                },
            ) { wanted, picture -> wanted to picture }
            .collectLatest { (wanted, picture) ->
                controls.lensChosen(picture.lens)
                if (!wanted) return@collectLatest
                val stream = CameraStream(
                    context = this@DeviceCameraService,
                    settings = picture,
                    server = server,
                    lens = { capabilities.lens(picture.lens) },
                    onStreaming = { streams ->
                        controls.streaming(streams)
                        streaming.value = streams
                    },
                    preview = previewServer,
                    previewWanted = { previewServer.wanted.value > 0 },
                )
                stream.light(controls.lightOn)
                camera = stream
                try {
                    runCamera(stream, streaming)
                } finally {
                    camera = null
                }
            }
    }

    /** Runs [stream] until cancelled, through another app taking the camera and giving it back. */
    private suspend fun runCamera(stream: CameraStream, streaming: MutableStateFlow<DeviceCameraMode?>): Nothing {
        var logged: String? = null
        while (true) {
            try {
                stream.run()
            } catch (e: CameraUnavailableException) {
                // A camera that streamed in between has failed afresh, so that's worth logging again.
                if (streaming.value != null) logged = null
                streaming.value = null
                val allowed = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                val reason = when {
                    !allowed -> DeviceCameraFailure.NoPermission
                    e.needsOpening -> DeviceCameraFailure.NeedsOpening
                    else -> DeviceCameraFailure.CameraUnavailable
                }
                // The app shows only which of a few it was; the log keeps what Android said, once
                // rather than at every retry.
                val failure = "$reason $e ${e.cause}"
                if (failure != logged) Log.w("VigilCamera", "The camera can't be used ($reason)", e)
                logged = failure
                graph.reportDeviceCamera(DeviceCameraStatus.Failed(reason))
                // Nobody sees the app say so with the screen off: the notification asks to open it.
                if (reason == DeviceCameraFailure.NeedsOpening) {
                    getSystemService(NotificationManager::class.java).notify(DEVICE_CAMERA_NOTIFICATION_ID, notification(shown.first, needsOpening = true))
                }
            }
            // Another app may be done with the camera by then.
            delay(RETRY)
        }
    }

    /** Listens for viewers, as soon as nothing else on the device has the port. */
    private suspend fun listenWhenFree(port: Int = DEVICE_CAMERA_PORT): ServerSocket {
        var logged = false
        while (true) {
            try {
                return listenForViewers(port)
            } catch (e: IOException) {
                // Once, rather than at every retry.
                if (!logged) Log.w("VigilCamera", "Port $port is taken", e)
                logged = true
                graph.reportDeviceCamera(DeviceCameraStatus.Failed(DeviceCameraFailure.PortInUse))
                delay(RETRY)
            }
        }
    }

    private fun deviceName(): String =
        Settings.Global.getString(contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private fun foreground(viewers: Int, sound: Boolean) {
        shown = viewers to sound
        val notification = notification(viewers)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val microphone = if (sound) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            startForeground(DEVICE_CAMERA_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or microphone)
        } else {
            startForeground(DEVICE_CAMERA_NOTIFICATION_ID, notification)
        }
    }

    private fun notification(viewers: Int, needsOpening: Boolean = false): Notification =
        deviceCameraNotification(viewers, Intent(this, DeviceCameraService::class.java).setAction(ACTION_TURN_OFF), needsOpening)

    companion object {
        private const val ACTION_TURN_OFF = "io.github.tiper.vigil.TURN_OFF_DEVICE_CAMERA"
        private val RETRY = 5.seconds

        /** How often the microphone checks whether anyone still wants the device's sound alerts. */
        private val SUBSCRIBERS_CHECKED = 5.seconds

        /** How long the camera keeps running once nobody wants it. */
        private val RESTING_AFTER = 20.seconds

        private val attempts = MutableStateFlow(0)

        /** With Vigil on screen, Android allows what it refuses in the background, such as after a restart. */
        fun tryAgain() {
            attempts.update { it + 1 }
        }

        /** Runs the service exactly while the user wants the device to be a camera. Call once, from `Application.onCreate`. */
        fun follow(graph: AppGraph, context: Context) {
            val intent = Intent(context, DeviceCameraService::class.java)
            graph.appScope.launch(Dispatchers.Main.immediate) {
                combine(graph.observeDeviceCamera().map { it.enabled }.distinctUntilChanged(), attempts) { enabled, _ -> enabled }.collect { enabled ->
                    if (!enabled) {
                        context.stopService(intent)
                        // No longer a camera, on the paired devices either. One that couldn't be told still stops.
                        catching { graph.announceDeviceCamera.withdraw() }
                        return@collect
                    }
                    // Without it Android refuses the service, in a way that takes the app down.
                    if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                        graph.reportDeviceCamera(DeviceCameraStatus.Failed(DeviceCameraFailure.NoPermission))
                        return@collect
                    }
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
                    } catch (_: IllegalStateException) {
                        // In the background, Android can refuse. It's tried again the next time Vigil opens.
                    }
                }
            }
        }
    }
}

/**
 * Runs [block], letting a failure go: the app scope takes the app down over one left uncaught.
 * Cancellation goes through.
 *
 * @param what what was being attempted, for the log; left out where a failure needs no telling.
 */
private inline fun catching(what: String? = null, block: () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (what != null) Log.w("VigilCamera", "Couldn't $what", e)
    }
}

/**
 * What the microphone is for: sound [offered] to viewers, [streamed] to one watching now, and
 * [alerts] for whoever subscribed to them. It records for either of the last two.
 */
private data class Microphone(val offered: Boolean, val streamed: Boolean, val alerts: Boolean) {
    val inUse: Boolean get() = streamed || alerts
}
