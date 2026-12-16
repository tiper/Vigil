package io.github.tiper.vigil.domain.model

import kotlin.math.pow

/** How this device streams its own camera to the local network, when it's used as one. */
data class DeviceCameraSettings(
    /** Whether the device is being a camera, with Vigil closed too. */
    val enabled: Boolean = false,
    val lens: DeviceCameraLens = DeviceCameraLens.Back,
    /** The picture asked for; it streams the nearest the lens and the encoder manage. */
    val mode: DeviceCameraMode = DeviceCameraMode.Default,
    val sound: Boolean = false,
    /** Whether pictures take longer in the dark, at fewer a second, to see more. */
    val night: Boolean = true,
    /** Whether the dark is in black and white, which hides the colour noise that dim pictures have. */
    val nightMono: Boolean = false,
    /**
     * Whether Vigil opens itself for a moment, where the platform allows it, to get the camera back
     * when it was restarted in the background and the platform keeps the camera from it until then.
     */
    val comeBack: Boolean = false,
    /**
     * Whether the user says they've let Vigil run in the phone maker's own list of apps that may run
     * in the background. It can't be read, so this is all Vigil knows of it.
     */
    val makerListChecked: Boolean = false,
    /** What last stopped the camera while it was on, until the user has seen to it. */
    val interruption: DeviceCameraInterruption? = null,
    /** What viewers sign in with. The password is made up when first needed; see [newDeviceCameraPassword]. */
    val credentials: Credentials = Credentials(DEFAULT_USERNAME, ""),
    /** The camera paired devices see this one as. */
    val cameraId: CameraId = CameraId(""),
) {
    companion object {
        const val DEFAULT_USERNAME = "vigil"
    }
}

enum class DeviceCameraLens { Back, Front }

/** A way a camera streams: pictures [width] by [height], [frameRate] a second. */
data class DeviceCameraMode(val width: Int, val height: Int, val frameRate: Int) {
    val pixels: Long get() = width.toLong() * height

    /** The size by its usual name: 4K, 1080p and so on. */
    val sizeName: String get() = if (height >= 2160) "4K" else "${height}p"

    /** As cameras and viewers write it: `1920x1080@30`. */
    override fun toString(): String = "${width}x$height@$frameRate"

    companion object {
        val Default = DeviceCameraMode(640, 480, 15)
        private val PATTERN = Regex("""(\d{2,5})x(\d{2,5})@(\d{1,3})""")

        /** The mode [value] names, as [toString] writes it. */
        fun parse(value: String): DeviceCameraMode? =
            PATTERN.matchEntire(value.trim())?.destructured?.let { (width, height, rate) ->
                DeviceCameraMode(width.toInt(), height.toInt(), rate.toInt())
            }
    }
}

/**
 * The modes to offer of a camera that streams [sizes]: the usual sizes it has, the widest of each
 * height, each at the usual rates it [can] keep up. Biggest and fastest first.
 */
fun deviceCameraModes(sizes: List<Pair<Int, Int>>, can: (width: Int, height: Int, frameRate: Int) -> Boolean): List<DeviceCameraMode> {
    val heights = sizes.map { it.second }.distinct()
    // A camera with none of the usual heights: its three biggest.
    val offered = heights.filter { it in USUAL_HEIGHTS }.ifEmpty { heights.sortedDescending().take(3) }
    return offered.mapNotNull { height -> sizes.filter { it.second == height }.maxByOrNull { it.first } }
        .flatMap { (width, height) -> USUAL_RATES.filter { can(width, height, it) }.map { DeviceCameraMode(width, height, it) } }
        .sortedWith(compareByDescending<DeviceCameraMode> { it.pixels }.thenByDescending { it.frameRate })
}

/**
 * The mode to stream, of the [modes] a lens has, when [wanted] is asked for: [wanted] itself, or
 * else the biggest pictures that are no bigger, as many a second as there are without going over;
 * or else the smallest pictures. `null` if the lens has none.
 */
fun chooseMode(modes: List<DeviceCameraMode>, wanted: DeviceCameraMode): DeviceCameraMode? {
    if (wanted in modes) return wanted
    val size = modes.filter { it.pixels <= wanted.pixels }.maxOfOrNull { it.pixels } ?: modes.minOfOrNull { it.pixels } ?: return null
    val same = modes.filter { it.pixels == size }
    return same.filter { it.frameRate <= wanted.frameRate }.maxByOrNull { it.frameRate } ?: same.minByOrNull { it.frameRate }
}

/**
 * The [modes] to ask of a software encoder standing in for the chip's: small and slow, as an old
 * phone's processor has to keep up with it, twice over while a grid is watched too.
 */
fun modesForStandIn(modes: List<DeviceCameraMode>): List<DeviceCameraMode> =
    modes.filter { it.height <= STAND_IN_HEIGHT && it.frameRate <= STAND_IN_RATE }
        .ifEmpty { listOfNotNull(modes.minWithOrNull(compareBy({ it.pixels }, { it.frameRate }))) }

private const val STAND_IN_HEIGHT = 480
private const val STAND_IN_RATE = 15

private val USUAL_HEIGHTS = setOf(2160, 1440, 1080, 720, 480)
private val USUAL_RATES = listOf(60, 30, 15, 10)

/**
 * Bits a second for pictures of [width] by [height] at [frameRate]: enough for a room, little
 * enough for an old phone's Wi-Fi. Bigger pictures take more, though less per pixel, as there's
 * more of the same in each.
 */
fun deviceCameraBitRate(width: Int, height: Int, frameRate: Int): Int =
    (LOW_BIT_RATE * (width.toDouble() * height / LOW_PIXELS).pow(0.75) * (frameRate + 15) / 30).toInt()

private const val LOW_BIT_RATE = 800_000
private const val LOW_PIXELS = 640 * 480

/** Where this device stands as a camera. */
sealed interface DeviceCameraStatus {
    data object Off : DeviceCameraStatus

    data object Starting : DeviceCameraStatus

    /**
     * Streaming.
     *
     * @param address where viewers find the stream, like `rtsp://192.168.1.20:8554/camera`; `null`
     * while the device is on no Wi-Fi or cable network.
     * @param viewers how many are watching right now.
     * @param mode how it streams, which is the nearest the lens and the encoder manage to what was asked.
     * @param modes the ways the lens can stream.
     */
    data class Streaming(
        val address: String?,
        val viewers: Int,
        val mode: DeviceCameraMode,
        val modes: List<DeviceCameraMode> = emptyList(),
    ) : DeviceCameraStatus

    data class Failed(val reason: DeviceCameraFailure) : DeviceCameraStatus
}

enum class DeviceCameraFailure {
    /** Vigil isn't allowed to use the camera. */
    NoPermission,

    /** The device has no such camera, or something else is using it. It's tried again every little while. */
    CameraUnavailable,

    /**
     * Android keeps the camera from apps that started in the background, as after the device
     * restarts or Vigil updates, until Vigil has been opened once.
     */
    NeedsOpening,

    /** Something else on the device is listening where the stream would be. */
    PortInUse,
}

/** Where viewers find the stream of a device at [host]. */
fun deviceCameraAddress(host: String): String = "rtsp://${urlHost(host)}:$DEVICE_CAMERA_PORT$DEVICE_CAMERA_PATH"

/**
 * Where viewers find the smaller stream of a device at [host]: the same camera, small enough that
 * a grid of them can be decoded at once by a phone that could only manage one at full size. Where
 * the device can't make both at once, it's the whole one.
 */
fun deviceCameraPreviewAddress(host: String): String = "rtsp://${urlHost(host)}:$DEVICE_CAMERA_PREVIEW_PORT$DEVICE_CAMERA_PATH"

/**
 * How viewers reach the ONVIF side of a device at [host]: its events above all, which is how it
 * says it heard something, to whoever subscribed to its sound alerts. Its one profile is the responder's own.
 */
fun deviceCameraOnvif(host: String): OnvifBinding =
    OnvifBinding("http://${urlHost(host)}:$DEVICE_CAMERA_ONVIF_PORT/onvif/device_service", DEVICE_CAMERA_ONVIF_PROFILE, supportsPtz = false)

/**
 * Whether [url] is a phone running Vigil as a camera: it streams upright, and is turned and lit
 * from the viewer, so it has nothing to set up for rotation or web controls.
 */
fun isDeviceCameraAddress(url: String): Boolean {
    val trimmed = url.trim()
    if (!trimmed.startsWith("rtsp://", ignoreCase = true)) return false
    val port = hostAndPort(trimmed).second
    return (port == DEVICE_CAMERA_PORT || port == DEVICE_CAMERA_PREVIEW_PORT) && rtspPath(trimmed) == DEVICE_CAMERA_PATH
}

/** The token of the one ONVIF profile a device camera has, as its responder names it. */
const val DEVICE_CAMERA_ONVIF_PROFILE = "Profile_1"

/** The usual port for RTSP that needs no special rights to listen on. */
const val DEVICE_CAMERA_PORT = 8554

/** The smaller stream's, beside it: a second port rather than a second path, so one listener serves one stream. */
const val DEVICE_CAMERA_PREVIEW_PORT = 8555
const val DEVICE_CAMERA_PATH = "/camera"

/**
 * Where the device answers ONVIF, for recorders that find cameras that way rather than over mDNS.
 * Past the two streams, since each listener here holds a port of its own.
 */
const val DEVICE_CAMERA_ONVIF_PORT = 8556

/**
 * The pictures a grid is served: small and slow, so that several cameras cost a weak phone less
 * than one does at full size. The nearest the lens has is used, as with any other asked-for mode.
 */
val DEVICE_CAMERA_PREVIEW_MODE = DeviceCameraMode(640, 360, 15)

/**
 * A password for the stream, from [random] bytes: sixteen letters and digits, none of them easy to
 * mistake for another when typed into a viewer by hand. 80 bits, which nobody guesses.
 */
fun newDeviceCameraPassword(random: (Int) -> ByteArray): String =
    random(PASSWORD_LENGTH).joinToString("") { PASSWORD_ALPHABET[it.toInt() and 31].toString() }

/** Whether viewers can sign in with [credentials]: a name without what an address or a sign-in can't carry, and a password worth the name. */
fun isValidDeviceCameraSignIn(credentials: Credentials): Boolean =
    credentials.username.isNotEmpty() &&
        credentials.username.all { it.isLetterOrDigit() || it in "._-" } &&
        credentials.password.length >= MIN_PASSWORD_LENGTH &&
        credentials.password.none { it.isWhitespace() || it == '"' }

/**
 * The frame rate range to ask a camera for, of the [supported] ones (lowest to highest rate):
 * one that tops out at [wanted], as wide as there is so that dark rooms get longer exposures;
 * or else the one that goes the least over it; or else the fastest.
 */
fun chooseFrameRateRange(supported: List<Pair<Int, Int>>, wanted: Int): Pair<Int, Int>? =
    supported.filter { it.second == wanted }.minByOrNull { it.first }
        ?: supported.filter { it.second > wanted }.minWithOrNull(compareBy({ it.second }, { it.first }))
        ?: supported.maxWithOrNull(compareBy({ it.second }, { -it.first }))

const val MIN_PASSWORD_LENGTH = 8
private const val PASSWORD_LENGTH = 16
private const val PASSWORD_ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"

/**
 * The frame rate range for the dark, of the [supported] ones: the one that goes slowest, so each
 * picture can gather light for longest, topping out nearest [wanted] for when the light comes back.
 * `null` if none goes slower than [day], which is then as good as it gets.
 */
fun chooseNightFrameRateRange(supported: List<Pair<Int, Int>>, wanted: Int, day: Pair<Int, Int>): Pair<Int, Int>? {
    val slowest = supported.minOfOrNull { it.first } ?: return null
    if (slowest >= day.first) return null
    return supported.filter { it.first == slowest }.minWithOrNull(compareBy({ if (it.second >= wanted) 0 else 1 }, { kotlin.math.abs(it.second - wanted) }))
}

/**
 * Tells day from night by how hard the camera works for each picture: how long it exposes it,
 * times how much it amplifies it (ISO). Cameras split the two their own way, some keeping pictures
 * short and amplifying them a lot, others the other way round, but in the same light the product
 * comes out the same. It's dark when a whole frame at [dayFrameRate] takes amplifying past
 * [cleanIso], the most the sensor amplifies itself, past which pictures turn grainy; it's day again
 * once it takes half as much. Between the two it stays as it is.
 *
 * It changes its mind only after [settle] milliseconds of the same, so a passing shadow or a light
 * switched on for a moment doesn't flip it back and forth.
 */
class NightWatch(dayFrameRate: Int, cleanIso: Int, private val settle: Long = 2_000, night: Boolean = false) {
    /** In nanoseconds times ISO. */
    private val dark = 1_000_000_000.0 / dayFrameRate * cleanIso

    /** Whether it's night; to begin with, as it was last, so a camera that restarts doesn't learn it all over again. */
    var night = night
        private set
    private var since: Long? = null

    /** Takes a picture's [exposure], in nanoseconds, and [iso], seen at [time] in milliseconds; says whether it's night. */
    fun see(exposure: Long, iso: Int, time: Long): Boolean {
        val effort = exposure.toDouble() * iso
        val other = if (night) effort < dark * LIGHT else effort >= dark * DARK
        if (!other) {
            since = null
        } else {
            val start = since ?: time.also { since = it }
            if (time - start >= settle) {
                night = !night
                since = null
            }
        }
        return night
    }

    private companion object {
        /** At least this much of [dark], and it's dark. */
        const val DARK = 0.9

        /** Less than this much of it, and there's light again. */
        const val LIGHT = 0.5
    }
}

/** How a picture is taken: for [time] nanoseconds, amplified to [iso]. */
data class Exposure(val time: Long, val iso: Int) {
    /** How much light the picture is made to show: the two together. */
    val light: Double get() = time.toDouble() * iso
}

/**
 * The exposure for pictures in the dark, which Vigil chooses rather than the camera. Left to
 * themselves, cameras keep pictures short and amplify them past what the sensor does itself, which
 * only multiplies grain. Pictures are held open just long enough not to need that, up to [longest]
 * nanoseconds; within one [frame] that costs nothing, past it the stream slows, so no longer than
 * the light calls for. Things that move blur a little, but a still room looks much cleaner.
 *
 * [times] and [isos] are what the sensor can do, [isos] up to what it amplifies itself.
 */
class LongExposure(private val times: LongRange, private val isos: IntRange, longest: Long, private val frame: Long = DAY_FRAME) {
    private val longest = longest.coerceIn(times)

    /** The same light as [camera] chose, gathered for longer. */
    fun start(camera: Exposure): Exposure = split(camera.light)

    /**
     * The next exposure, after [current] gave pictures of [brightness], from 0 for black to 255 for
     * white. A step at a time, so the picture doesn't pulse; close enough is left alone.
     */
    fun adjust(current: Exposure, brightness: Double): Exposure {
        val off = TARGET / brightness.coerceAtLeast(1.0)
        if (off in 1 / CLOSE_ENOUGH..CLOSE_ENOUGH) return current
        return split(current.light * off.coerceIn(1 / MOST_A_STEP, MOST_A_STEP))
    }

    private fun split(light: Double): Exposure {
        val most = longest.toDouble() * isos.last
        val least = times.first.toDouble() * isos.first
        val wanted = light.coerceIn(least, most)
        // Within a frame, as long as it takes at the least amplifying; past it, only as long as the sensor's own gain needs.
        val free = minOf(wanted / isos.first, frame.toDouble())
        val time = maxOf(free, wanted / isos.last).toLong().coerceIn(times.first, longest)
        val iso = (wanted / time).toInt().coerceIn(isos)
        return Exposure(time, iso)
    }

    private companion object {
        /** A frame at 30 a second, in nanoseconds: what a picture can be held open for without slowing the stream. */
        const val DAY_FRAME = 33_333_333L

        /** How bright, on average, a picture of a dark room is made: dim enough to look like night. */
        const val TARGET = 100.0

        /** Brighter or dimmer than [TARGET] by less than this, and the picture's fine. */
        const val CLOSE_ENOUGH = 1.2

        /** At most this much brighter or dimmer from one step to the next. */
        const val MOST_A_STEP = 2.0
    }
}

/**
 * What a viewer can change on a camera: its light, its lens. `null` for what it doesn't let Vigil
 * change, which is everything on most cameras.
 */
data class CameraControls(
    /** Whether the light by the lens is on. */
    val light: Boolean? = null,
    /** How bright that light is, or `null` for a camera whose light is only on or off. */
    val lightLevel: LightLevel? = null,
    val lens: DeviceCameraLens? = null,
    /** How it streams right now. */
    val mode: DeviceCameraMode? = null,
    /** The ways it can stream, any of which a viewer can choose. */
    val modes: List<DeviceCameraMode> = emptyList(),
) {
    companion object {
        val None = CameraControls()
    }
}

/**
 * How bright the light by the lens shines, as a share of the brightest the hardware will go.
 *
 * A phone's torch at full blast lights the whole room and gives the camera away, which is the
 * opposite of what a camera watching a dark room wants, so [Faint] is where it starts.
 */
enum class LightLevel(val share: Float) {
    Faint(0.08f),
    Low(0.25f),
    Half(0.5f),
    Full(1f),
    ;

    /** The next one up, or `null` past the brightest: what cycling through them follows. */
    val brighter: LightLevel? get() = entries.getOrNull(ordinal + 1)
}

/** How a phone being a Vigil camera names what viewers can change, as RTSP parameters. */
object DeviceCameraParameters {
    const val LIGHT = "light"

    /** How bright the light is, named by [LightLevel]; offered only by a camera that can dim it. */
    const val BRIGHTNESS = "brightness"
    const val LENS = "lens"
    const val MODE = "mode"

    /** The modes on offer, one after another, for viewers to read; changing it changes nothing. */
    const val MODES = "modes"
    private const val ON = "on"
    private const val OFF = "off"

    val lightValues: Set<String> = setOf(ON, OFF)
    val brightnessValues: Set<String> = LightLevel.entries.map(::brightness).toSet()
    val lensValues: Set<String> = DeviceCameraLens.entries.map(::lens).toSet()

    fun mode(mode: DeviceCameraMode): String = mode.toString()

    fun modes(modes: List<DeviceCameraMode>): String = modes.joinToString(",")

    fun light(on: Boolean): String = if (on) ON else OFF

    fun brightness(level: LightLevel): String = level.name.lowercase()

    fun lens(lens: DeviceCameraLens): String = lens.name.lowercase()

    /** What [parameters], as a camera gave them, let a viewer change. */
    fun controls(parameters: Map<String, String>): CameraControls = CameraControls(
        light = when (parameters[LIGHT]) {
            ON -> true
            OFF -> false
            else -> null
        },
        lightLevel = parameters[BRIGHTNESS]?.let(::brightnessNamed),
        lens = DeviceCameraLens.entries.firstOrNull { lens(it) == parameters[LENS] },
        mode = parameters[MODE]?.let(DeviceCameraMode::parse),
        modes = parameters[MODES]?.split(',')?.mapNotNull(DeviceCameraMode::parse).orEmpty(),
    )

    /** The lens [value] names, if any. */
    fun lensNamed(value: String): DeviceCameraLens? = DeviceCameraLens.entries.firstOrNull { lens(it) == value }

    /** The brightness [value] names, if any. */
    fun brightnessNamed(value: String): LightLevel? = LightLevel.entries.firstOrNull { brightness(it) == value }
}
