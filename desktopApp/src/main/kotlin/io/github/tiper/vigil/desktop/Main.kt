package io.github.tiper.vigil.desktop

import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.tiper.vigil.App
import io.github.tiper.vigil.di.createAppGraph
import io.github.tiper.vigil.notifications.startMotionNotifications
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow

fun main() {
    // The macOS Dock takes its icon from -Xdock:icon or the app bundle instead.
    val icon = Thread.currentThread().contextClassLoader.getResource("icon.png")?.let(ImageIO::read)
    val graph = createAppGraph(appDataDirectory().path)
    // Cameras to open, from clicked motion notifications.
    val cameraRequests = Channel<String>(Channel.CONFLATED)
    graph.startMotionNotifications(onOpenCamera = { cameraRequests.trySend(it) })
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "Vigil",
            icon = icon?.let { BitmapPainter(it.toComposeImageBitmap()) },
            state = rememberWindowState(width = 1280.dp, height = 800.dp),
        ) {
            val requests = remember { cameraRequests.receiveAsFlow().onEach { window.toFront() } }
            App(graph, requests)
        }
    }
}

private fun appDataDirectory(): File {
    val home = System.getProperty("user.home")
    val os = System.getProperty("os.name").lowercase()
    return when {
        "mac" in os -> File(home, "Library/Application Support/Vigil")
        "win" in os -> File(System.getenv("APPDATA") ?: "$home/AppData/Roaming", "Vigil")
        else -> File(System.getenv("XDG_DATA_HOME") ?: "$home/.local/share", "vigil")
    }
}
