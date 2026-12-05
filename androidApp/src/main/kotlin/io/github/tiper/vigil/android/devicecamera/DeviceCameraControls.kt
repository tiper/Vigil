package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.DeviceCameraParameters
import io.github.tiper.vigil.domain.model.LightLevel
import io.github.tiper.vigil.domain.model.chooseMode
import io.github.tiper.vigil.rtsp.server.RtspParameter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What viewers read and change of this device as a camera: the light by the lens, the lens, how it
 * streams, and the ways the lens can. Viewers change them from their connections and the device
 * from its settings, at once: what a lens brings with it is offered under a lock.
 *
 * @param lens the lens streaming at first.
 * @param wanted how the device was asked to stream.
 * @param everyLens whether the device has a camera on each side: a viewer can choose only then.
 * @param hasLight whether a lens has a light by it.
 * @param lensModes the ways a lens can stream.
 */
internal class DeviceCameraControls(
    lens: DeviceCameraLens,
    wanted: DeviceCameraMode,
    everyLens: Boolean,
    private val hasLight: (DeviceCameraLens) -> Boolean,
    private val dimmableLight: (DeviceCameraLens) -> Boolean,
    private val lensModes: (DeviceCameraLens) -> List<DeviceCameraMode>,
) {
    private val lock = Any()

    /** The lens whose light and modes viewers are offered. */
    private var offeredLens: DeviceCameraLens? = null
    private val offeredModes = MutableStateFlow(lensModes(lens))

    /** The ways the lens streaming now can. */
    val modesOnOffer: StateFlow<List<DeviceCameraMode>> get() = offeredModes

    val light = RtspParameter(
        DeviceCameraParameters.LIGHT,
        DeviceCameraParameters.lightValues,
        DeviceCameraParameters.light(false),
        whenAlone = DeviceCameraParameters.light(false),
    )

    /**
     * How bright that light is. Offered only by a lens whose light can be dimmed, and it starts
     * faint: a torch at full blast lights the room and shows where the camera is.
     */
    val brightness = RtspParameter(
        DeviceCameraParameters.BRIGHTNESS,
        DeviceCameraParameters.brightnessValues,
        DeviceCameraParameters.brightness(LightLevel.Faint),
    )

    val lens = RtspParameter(
        DeviceCameraParameters.LENS,
        DeviceCameraParameters.lensValues,
        DeviceCameraParameters.lens(lens),
        // Before the viewer hears back, which then asks what this lens has: its light, say.
        onSet = { value -> DeviceCameraParameters.lensNamed(value)?.let(::offer) },
    ).apply { offered.value = everyLens }

    /** How it streams; a viewer's choice of another is the device's, as if made on it. */
    val mode: RtspParameter

    val modes: RtspParameter

    init {
        val first = chooseMode(offeredModes.value, wanted) ?: wanted
        mode = RtspParameter(
            DeviceCameraParameters.MODE,
            offeredModes.value.map(DeviceCameraParameters::mode).toSet() + DeviceCameraParameters.mode(first),
            DeviceCameraParameters.mode(first),
        )
        modes = DeviceCameraParameters.modes(offeredModes.value).let { RtspParameter(DeviceCameraParameters.MODES, setOf(it), it) }
    }

    /** The mode the device itself said it streams in, which isn't a viewer's choice. */
    @Volatile
    private var streamingMode = mode.value.value

    /** All of them, for the server to offer. */
    val parameters: List<RtspParameter> = listOf(light, brightness, this.lens, mode, modes)

    /** Whether a viewer wants the light on. */
    val lightOn: Boolean get() = light.value.value == DeviceCameraParameters.light(true)

    /** How bright a viewer wants it, where the lens can be dimmed. */
    val lightLevel: LightLevel
        get() = DeviceCameraParameters.brightnessNamed(brightness.value.value) ?: LightLevel.Faint

    init {
        offer(lens)
    }

    /** Offers viewers what [chosen] has: its light, which is off for another lens, and its modes. */
    fun offer(chosen: DeviceCameraLens): Unit = synchronized(lock) {
        // The light was the other lens's: it doesn't follow to this one.
        if (offeredLens != null && offeredLens != chosen) light.value.value = DeviceCameraParameters.light(false)
        offeredLens = chosen
        light.offered.value = hasLight(chosen)
        // A light that only switches on isn't worth offering a brightness for.
        brightness.offered.value = hasLight(chosen) && dimmableLight(chosen)
        val lensOffers = lensModes(chosen)
        offeredModes.value = lensOffers
        modes.values.value = setOf(DeviceCameraParameters.modes(lensOffers))
        modes.value.value = DeviceCameraParameters.modes(lensOffers)
        mode.values.value = lensOffers.map(DeviceCameraParameters::mode).toSet()
    }

    /** The device streams from [chosen] now: viewers see it as the lens, with what it has. */
    fun lensChosen(chosen: DeviceCameraLens): Unit = synchronized(lock) {
        lens.value.value = DeviceCameraParameters.lens(chosen)
        offer(chosen)
    }

    /** What viewers see as chosen is what [streams], which a lens without the one asked for changes. */
    fun streaming(streams: DeviceCameraMode): Unit = synchronized(lock) {
        streamingMode = DeviceCameraParameters.mode(streams)
        mode.values.value += streamingMode
        mode.value.value = streamingMode
    }

    /** The mode a viewer chose, when [value] is one and not just what the device streams in. */
    fun viewersMode(value: String): DeviceCameraMode? = if (value == streamingMode) null else DeviceCameraMode.parse(value)
}
