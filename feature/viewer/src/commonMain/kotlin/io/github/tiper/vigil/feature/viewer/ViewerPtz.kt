package io.github.tiper.vigil.feature.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.usecase.PictureShift
import io.github.tiper.vigil.domain.usecase.PtzDrag
import io.github.tiper.vigil.domain.usecase.PtzUseCase
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Moving the camera on screen, by buttons, keys, saved positions or the picture itself. Commands
 * go out one at a time, in order, since cameras answer slowly and some drop what overlaps.
 *
 * @param cameras the camera on screen, as it changes.
 * @param hasPicture whether the camera has sent a picture, before which it's busy enough to be left alone.
 *  For RTSP in a browser it only says that the player has been given the camera to open.
 * @param shown the camera on screen now.
 */
class ViewerPtz internal constructor(
    private val scope: CoroutineScope,
    private val useCase: PtzUseCase,
    cameras: Flow<Camera>,
    hasPicture: Flow<Boolean>,
    private val shown: () -> Camera?,
) {
    /** Width over height of the camera's picture, which pictures being dragged are measured against. */
    var pictureAspect = DEFAULT_ASPECT

    private val _ptzFailed = MutableStateFlow(false)
    val ptzFailed: StateFlow<Boolean> = _ptzFailed.asStateFlow()

    private var ptzJob: Job? = null

    /** A move waiting for the camera to answer the one before; newer moves replace it. */
    private var waitingMove: PtzVelocity? = null

    fun supportsPtz(camera: Camera): Boolean = useCase.supports(camera)

    fun canSavePresets(camera: Camera): Boolean = useCase.canSavePresets(camera)

    /** Whether the camera's lens zooms, so that nobody's given buttons that do nothing: `false` until it says so. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val canZoom: StateFlow<Boolean> = cameras
        .distinctUntilChangedBy { it.ptzTarget }
        .transformLatest { camera ->
            emit(false)
            if (useCase.asksAboutZoom(camera)) hasPicture.first { it }
            // One that's slow to wake is asked again.
            repeat(ZOOM_TRIES) {
                catching { useCase.canZoom(camera) }.onSuccess { answer ->
                    emit(answer)
                    return@transformLatest
                }
                delay(ZOOM_RETRY)
            }
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), false)

    private val presetsSaved = MutableStateFlow(0)

    /** The positions listed last, and where they're saved. */
    private var listed: Pair<PtzTarget, List<PtzPreset>>? = null

    /**
     * The positions saved on the camera; none without PTZ, or when the camera can't list them. They
     * stay while the same camera is asked again, and go at once when it may be another.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val presets: StateFlow<List<PtzPreset>> = cameras
        .distinctUntilChangedBy { it.ptzTarget }
        .combine(presetsSaved) { camera, _ -> camera }
        .transformLatest { camera ->
            emit(listed?.takeIf { (of, _) -> of == camera.ptzTarget }?.second.orEmpty())
            val presets = catching { useCase.presets(camera) }.getOrDefault(emptyList())
            listed = camera.ptzTarget to presets
            emit(presets)
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Turns the camera to [preset], after any move or stop still on its way. */
    fun goToPreset(preset: PtzPreset) = afterMoves { useCase.goTo(it, preset) }

    fun goHome() = afterMoves { useCase.goHome(it) }

    fun setHome() = afterMoves { useCase.setHome(it) }

    /** Saves where the camera is pointing as a position called [name]. */
    fun savePreset(name: String) = afterMoves {
        useCase.save(it, name)
        presetsSaved.update { saved -> saved + 1 }
    }

    fun deletePreset(preset: PtzPreset) = afterMoves {
        useCase.delete(it, preset)
        presetsSaved.update { saved -> saved + 1 }
    }

    private fun afterMoves(command: suspend (Camera) -> Unit) {
        val camera = shown() ?: return
        waitingMove = null
        val previous = ptzJob
        ptzJob = scope.launch {
            previous?.join()
            ptzCommand { command(camera) }
        }
    }

    /** The camera a move was begun on, until [stopMoving]: if it's changed meanwhile, it's still the one to stop. */
    private var moving: Camera? = null

    /**
     * Starts a continuous move; the camera keeps going until [stopMoving]. Moves sent faster than
     * the camera answers don't pile up: only the latest is sent once it has answered.
     */
    fun move(velocity: PtzVelocity) {
        val camera = moving ?: shown() ?: return
        moving = camera
        val alreadyWaiting = waitingMove != null
        waitingMove = velocity
        if (alreadyWaiting) return
        val previous = ptzJob
        ptzJob = scope.launch {
            previous?.join()
            // Gone if a stop or preset came after it.
            val latest = waitingMove ?: return@launch
            waitingMove = null
            ptzCommand { useCase.move(camera, latest) }
        }
    }

    private var turnJob: Job? = null

    /** The drags still to be turned, each with how the picture was shown. */
    private val dragged = ArrayDeque<Pair<PictureOrientation, PictureShift>>()
    private var pictureTurning: PictureTurning? = null

    private val _aiming = MutableStateFlow(false)

    /** Whether the camera is turning to centre a point picked in its picture. */
    val aiming: StateFlow<Boolean> = _aiming.asStateFlow()

    /** Moves the picture by [by] of a box of [size], as if it were being dragged. */
    fun dragPicture(by: Offset, size: IntSize) {
        val camera = shown() ?: return
        val (width, height) = shownPicture(size, camera.orientation)
        val shift = PictureShift(by.x / width, by.y / height)
        // One turn takes in all that was dragged while the camera was busy, as long as the picture was shown the same way.
        val waiting = dragged.lastOrNull()
        if (waiting?.first == camera.orientation) {
            dragged[dragged.lastIndex] = waiting.copy(second = waiting.second + shift)
        } else {
            dragged += camera.orientation to shift
        }
        if (turnJob?.isActive == true) return
        turnJob = scope.launch { turnAsDragged(camera) }
    }

    private suspend fun turnAsDragged(camera: Camera) {
        while (true) {
            val (shownAs, shift) = dragged.removeFirstOrNull() ?: return
            picturePtz(asItIsNow(camera, shownAs)).turn(shift)
        }
    }

    /** Brings the point [at], in a box of [size], to the middle of the picture. */
    fun centre(at: Offset, size: IntSize) {
        val camera = shown() ?: return
        val (width, height) = shownPicture(size, camera.orientation)
        val point = PictureShift((at.x - size.width / 2f) / width, (at.y - size.height / 2f) / height)
        if (abs(point.x) > 0.5f || abs(point.y) > 0.5f) return
        val previous = turnJob
        turnJob = scope.launch {
            previous?.join()
            _aiming.value = true
            try {
                picturePtz(asItIsNow(camera, camera.orientation)).turn(-point)
            } finally {
                _aiming.value = false
            }
            turnAsDragged(camera)
        }
    }

    /** The [camera] at its current address, as a turn can wait for the one before, but with the picture as it was when touched. */
    private fun asItIsNow(camera: Camera, touchedIn: PictureOrientation) = (shown() ?: camera).copy(orientation = touchedIn)

    /** Turns [camera], which only changes between turns, so that each is stopped where it began. */
    private inner class PictureTurning(var camera: Camera) {
        val drag = PtzDrag(
            step = { amount ->
                var taken = true
                ptzCommand { taken = useCase.step(camera, amount) }
                taken
            },
            move = { ptzCommand { useCase.move(camera, it) } },
            stop = { ptzCommand { useCase.stop(camera) } },
        )
    }

    /** Keeps what's been learnt about how [camera] turns for as long as it's the same one, however its picture is shown. */
    private fun picturePtz(camera: Camera): PtzDrag {
        val turning = pictureTurning?.takeIf { it.camera.ptzTarget == camera.ptzTarget } ?: PictureTurning(camera).also { pictureTurning = it }
        turning.camera = camera
        return turning.drag
    }

    /** The size of the picture fitted inside [size]. */
    private fun shownPicture(size: IntSize, orientation: PictureOrientation): Pair<Float, Float> {
        val aspect = if (orientation.isSideways) 1 / pictureAspect else pictureAspect
        val width = minOf(size.width.toFloat(), size.height * aspect)
        return width to width / aspect
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun stopMoving() {
        val camera = moving ?: shown() ?: return
        moving = null
        waitingMove = null
        val previous = ptzJob
        // Runs even while the screen is closing: a camera left moving would keep turning.
        ptzJob = scope.launch(start = CoroutineStart.ATOMIC) {
            withContext(NonCancellable) {
                previous?.join()
                ptzCommand { useCase.stop(camera) }
            }
        }
    }

    private suspend fun ptzCommand(command: suspend () -> Unit) {
        _ptzFailed.value = catching { command() }.isFailure
    }
}

/** Where a camera is turned, and with what sign-in. While that's the same, so is the camera, whatever it's called. */
internal data class PtzTarget(val onvif: OnvifBinding?, val webPtz: WebPtz?, val credentials: Credentials?) {
    /** Leaves out the password, as what's printed can end up in a log. */
    override fun toString() = "PtzTarget"
}

internal val Camera.ptzTarget: PtzTarget get() = PtzTarget(onvif, webPtz, credentials)

private const val DEFAULT_ASPECT = 16f / 9f
private const val ZOOM_TRIES = 3
private val ZOOM_RETRY = 5.seconds
