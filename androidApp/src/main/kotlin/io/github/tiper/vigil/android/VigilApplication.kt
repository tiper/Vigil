package io.github.tiper.vigil.android

import android.app.Application
import io.github.tiper.vigil.android.devicecamera.DeviceCameraService
import io.github.tiper.vigil.android.diagnostics.NetworkKinds
import io.github.tiper.vigil.android.shortcuts.CameraShortcuts
import io.github.tiper.vigil.android.watch.WatchService
import io.github.tiper.vigil.android.widget.CameraWidgets
import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.di.createAppGraph
import io.github.tiper.vigil.notifications.startMotionNotifications

class VigilApplication : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = createAppGraph(this)
        graph.startMotionNotifications(this, MainActivity::class.java, R.drawable.ic_notification)
        WatchService.follow(graph, this)
        DeviceCameraService.follow(graph, this)
        CameraShortcuts.follow(graph, this)
        CameraWidgets.follow(graph, this)
        NetworkKinds.follow(this)
    }
}
