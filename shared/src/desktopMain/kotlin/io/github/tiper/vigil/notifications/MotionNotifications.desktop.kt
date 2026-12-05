package io.github.tiper.vigil.notifications

import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.feature.motion.title
import io.github.tiper.vigil.shared.resources.Res
import java.awt.Color
import java.awt.KeyboardFocusManager
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage
import javax.swing.SwingUtilities
import org.jetbrains.compose.resources.getString

/**
 * Starts motion detection, notifying through the system tray while no Vigil window has focus.
 * Clicking the notification calls [onOpenCamera] on the UI thread.
 */
fun AppGraph.startMotionNotifications(onOpenCamera: (cameraId: String) -> Unit) {
    if (!SystemTray.isSupported()) {
        startBackgroundWork()
        return
    }
    var tray: TrayIcon? = null
    var lastCamera: String? = null
    forEachMotionEvent { event ->
        val title = event.title()
        SwingUtilities.invokeLater {
            if (KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow != null) return@invokeLater
            val icon = tray ?: TrayIcon(trayImage(), "Vigil").also { created ->
                created.isImageAutoSize = true
                created.addActionListener { lastCamera?.let(onOpenCamera) }
                SystemTray.getSystemTray().add(created)
                tray = created
            }
            lastCamera = event.cameraId.value
            icon.displayMessage(title, null, TrayIcon.MessageType.INFO)
        }
    }
}

/** A plain red dot: the tray only exists to carry notifications. */
private fun trayImage(): BufferedImage = BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB).apply {
    createGraphics().run {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        color = Color(0xD3, 0x2F, 0x2F)
        fillOval(4, 4, 24, 24)
        dispose()
    }
}
