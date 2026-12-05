package io.github.tiper.vigil.android.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.text.format.DateFormat
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.Speed
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import io.github.tiper.vigil.android.R
import io.github.tiper.vigil.android.VigilApplication
import io.github.tiper.vigil.android.decodeSmall
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.notifications.oriented
import kotlin.math.abs
import kotlin.math.max
import java.util.Date
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One still picture, never updated on its own: Android Auto doesn't allow video here, and a picture
 * replaced on a timer would be video. It closes when the car moves, and after [TIME_LIMIT] for
 * cars that don't report their speed.
 */
internal class CameraPictureScreen(carContext: CarContext, private val camera: Camera) : Screen(carContext) {
    private val graph = (carContext.applicationContext as VigilApplication).graph
    private var state: State = State.Loading
    private var loading: Job? = null

    private val onSpeed = OnCarDataAvailableListener<Speed> { speed ->
        val value = speed.rawSpeedMetersPerSecond
        if (value.status == CarValue.STATUS_SUCCESS && abs(value.value ?: 0f) > MOVING_SPEED) close()
    }

    init {
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                private val carInfo get() = carContext.getCarService(CarHardwareManager::class.java).carInfo

                override fun onStart(owner: LifecycleOwner) =
                    carInfo.addSpeedListener(ContextCompat.getMainExecutor(carContext), onSpeed)

                override fun onStop(owner: LifecycleOwner) = carInfo.removeSpeedListener(onSpeed)
            },
        )
        load()
    }

    override fun onGetTemplate(): Template {
        val header = Header.Builder().setTitle(camera.name).setStartHeaderAction(Action.BACK).build()
        return when (val state = state) {
            State.Loading -> PaneTemplate.Builder(Pane.Builder().setLoading(true).build()).setHeader(header).build()
            State.NoPicture -> MessageTemplate.Builder(carContext.getString(R.string.car_no_picture))
                .setHeader(header)
                .addAction(loadAction(R.string.car_retry))
                .build()
            is State.Picture -> PaneTemplate.Builder(
                Pane.Builder()
                    .setImage(state.icon)
                    .addRow(Row.Builder().setTitle(state.takenAt).build())
                    .addAction(loadAction(R.string.car_refresh))
                    .build(),
            ).setHeader(header).build()
        }
    }

    private fun loadAction(title: Int) = Action.Builder()
        .setTitle(carContext.getString(title))
        .setOnClickListener(ParkedOnlyOnClickListener.create(::load))
        .build()

    private fun load() {
        loading?.cancel()
        state = State.Loading
        invalidate()
        loading = lifecycleScope.launch {
            val picture = graph.takeCameraPicture(camera)?.let { withContext(Dispatchers.Default) { decode(it) } }
            state = picture?.let {
                val takenAt = DateFormat.getTimeFormat(carContext).format(Date())
                State.Picture(CarIcon.Builder(IconCompat.createWithBitmap(it)).build(), carContext.getString(R.string.car_taken_at, takenAt))
            } ?: State.NoPicture
            invalidate()
            delay(TIME_LIMIT)
            close()
        }
    }

    /** Fitted into a square, since Android Auto crops pane images to one and would cut the sides off. */
    private fun decode(jpeg: ByteArray): Bitmap? =
        decodeSmall(jpeg, SIDE)?.oriented(camera.orientation)?.let { picture ->
            val square = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
            val scale = SIDE.toFloat() / max(picture.width, picture.height)
            Canvas(square).apply {
                drawColor(Color.BLACK)
                translate((SIDE - picture.width * scale) / 2, (SIDE - picture.height * scale) / 2)
                scale(scale, scale)
                drawBitmap(picture, 0f, 0f, null)
            }
            square
        }

    private fun close() {
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.CREATED)) screenManager.remove(this)
    }

    private sealed interface State {
        data object Loading : State
        data object NoPicture : State
        class Picture(val icon: CarIcon, val takenAt: String) : State
    }

    private companion object {
        /** Walking pace, so sensor noise in a parked car doesn't close the picture. */
        const val MOVING_SPEED = 0.5f

        val TIME_LIMIT = 30.seconds

        /** Sent to the car in one go, which limits its size; cars rarely show more anyway. */
        const val SIDE = 640
    }
}
