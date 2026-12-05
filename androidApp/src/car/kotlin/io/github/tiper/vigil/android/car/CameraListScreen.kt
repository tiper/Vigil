package io.github.tiper.vigil.android.car

import android.content.pm.PackageManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.lifecycleScope
import io.github.tiper.vigil.android.R
import io.github.tiper.vigil.android.VigilApplication
import io.github.tiper.vigil.domain.model.Camera
import kotlinx.coroutines.launch

/**
 * The saved cameras. Opening one only works while parked; Android Auto refuses the tap otherwise.
 * With the app lock on nothing is listed: the car has no way to unlock, as the phone does.
 */
internal class CameraListScreen(carContext: CarContext) : Screen(carContext) {
    private val graph = (carContext.applicationContext as VigilApplication).graph
    private var cameras: List<Camera>? = null
    private var locked = false

    init {
        lifecycleScope.launch {
            graph.observeVisibleCameras().collect { visible ->
                cameras = visible
                locked = visible == null
                if (locked) screenManager.popToRoot()
                invalidate()
            }
        }
    }

    override fun onGetTemplate(): Template {
        val header = Header.Builder()
            .setTitle(carContext.getString(R.string.car_cameras))
            .setStartHeaderAction(Action.APP_ICON)
            .build()
        if (locked) {
            return MessageTemplate.Builder(carContext.getString(R.string.car_locked)).setHeader(header).build()
        }
        val cameras = cameras ?: return ListTemplate.Builder().setHeader(header).setLoading(true).build()
        val limit = carContext.getCarService(ConstraintManager::class.java)
            .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        val list = ItemList.Builder().setNoItemsMessage(carContext.getString(R.string.car_no_cameras))
        cameras.take(limit).forEach { camera ->
            list.addItem(
                Row.Builder()
                    .setTitle(camera.name)
                    .setBrowsable(true)
                    .setOnClickListener(ParkedOnlyOnClickListener.create { open(camera) })
                    .build(),
            )
        }
        return ListTemplate.Builder().setHeader(header).setSingleList(list.build()).build()
    }

    private fun open(camera: Camera) {
        val canTellSpeed = carContext.checkSelfPermission(CAR_SPEED) == PackageManager.PERMISSION_GRANTED
        screenManager.push(
            if (canTellSpeed) CameraPictureScreen(carContext, camera) else SpeedPermissionScreen(carContext, camera),
        )
    }
}
