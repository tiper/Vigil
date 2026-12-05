package io.github.tiper.vigil.android.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Template
import io.github.tiper.vigil.android.R
import io.github.tiper.vigil.domain.model.Camera

internal const val CAR_SPEED = "com.google.android.gms.permission.CAR_SPEED"

/**
 * Asks for the car's speed before the first picture: a picture that can't close itself isn't shown.
 * Android groups this with location, which is what its prompt on the phone says.
 */
internal class SpeedPermissionScreen(carContext: CarContext, private val camera: Camera) : Screen(carContext) {
    override fun onGetTemplate(): Template = MessageTemplate.Builder(carContext.getString(R.string.car_speed_needed))
        .setHeader(Header.Builder().setTitle(camera.name).setStartHeaderAction(Action.BACK).build())
        .addAction(
            Action.Builder()
                .setTitle(carContext.getString(R.string.car_allow))
                .setOnClickListener(ParkedOnlyOnClickListener.create(::ask))
                .build(),
        )
        .build()

    private fun ask() = carContext.requestPermissions(listOf(CAR_SPEED)) { granted, _ ->
        if (CAR_SPEED in granted) {
            screenManager.pop()
            screenManager.push(CameraPictureScreen(carContext, camera))
        }
    }
}
