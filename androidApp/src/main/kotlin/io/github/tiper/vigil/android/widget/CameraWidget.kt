package io.github.tiper.vigil.android.widget

import android.app.ActivityManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import io.github.tiper.vigil.android.MainActivity
import io.github.tiper.vigil.android.R
import io.github.tiper.vigil.android.VigilApplication
import io.github.tiper.vigil.android.decodeSmall
import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.notifications.EXTRA_CAMERA_ID
import io.github.tiper.vigil.notifications.oriented
import java.io.File
import java.util.Date
import kotlin.math.max
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The home-screen widget: the latest picture of up to [CameraWidgets.MAX_CAMERAS] cameras. Android
 * asks for new pictures every half hour, and the button on the widget asks for them now.
 */
class CameraWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REFRESH) refresh(context) else super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, widgets: IntArray) = refresh(context)

    override fun onDeleted(context: Context, widgets: IntArray) = widgets.forEach { CameraWidgets.choose(context, it, emptyList()) }

    /** Keeps the process for as long as the cameras take to answer, which is less than Android allows. */
    private fun refresh(context: Context) {
        val pending = goAsync()
        CameraWidgets.refresh(context.applicationContext, then = pending::finish)
    }

    internal companion object {
        const val ACTION_REFRESH = "io.github.tiper.vigil.widget.REFRESH"
    }
}

/** Draws every [CameraWidget], and takes the pictures they show. */
internal object CameraWidgets {
    const val MAX_CAMERAS = 4

    private val refreshing = Mutex()
    private val drawing = Mutex()

    /**
     * Keeps the widgets up to date with the cameras and the app lock, and with new pictures while
     * Vigil is in use. Call once, from `Application.onCreate`.
     */
    fun follow(graph: AppGraph, context: Context) {
        graph.appScope.launch {
            graph.observeVisibleCameras().collect {
                try {
                    drawNow(context, graph, refreshing = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A nicety, not worth stopping the app for whatever the launcher makes of it.
                }
            }
        }
        graph.appScope.launch {
            while (true) {
                delay(WHILE_IN_USE)
                if (isInUse()) refreshNow(context)
            }
        }
    }

    /** Takes a new picture of every camera on a widget, and calls [then] when they're drawn. */
    fun refresh(context: Context, then: () -> Unit = {}) {
        (context.applicationContext as VigilApplication).graph.appScope.launch {
            try {
                refreshNow(context)
            } finally {
                then()
            }
        }
    }

    /** The ids of the cameras a widget shows, in order. */
    fun chosen(context: Context, widget: Int): List<String> =
        preferences(context).getString(widget.toString(), null)?.split(SEPARATOR).orEmpty()

    fun choose(context: Context, widget: Int, cameras: List<String>) = preferences(context).edit().apply {
        if (cameras.isEmpty()) remove(widget.toString()) else putString(widget.toString(), cameras.joinToString(SEPARATOR))
    }.apply()

    private suspend fun refreshNow(context: Context) {
        // Whoever is already taking the pictures draws them too.
        if (!refreshing.tryLock()) return
        try {
            val widgets = widgets(context)
            if (widgets.isEmpty()) return
            val graph = (context.applicationContext as VigilApplication).graph
            val cameras = drawNow(context, graph, refreshing = true) ?: return
            val shown = widgets.flatMap { chosen(context, it) }.toSet()
            coroutineScope {
                cameras.filter { it.id.value in shown }.forEach { camera ->
                    launch {
                        val jpeg = graph.takeCameraPicture(camera) ?: return@launch
                        // The lock can go on while a camera answers: its picture isn't kept then.
                        if (!graph.appLock.isEnabled.first()) save(context, camera, jpeg)
                    }
                }
            }
            // Looked at again, not remembered from before the pictures were taken.
            drawNow(context, graph, refreshing = false)
        } catch (_: Exception) {
            // The widgets keep what they had until the next time.
        } finally {
            refreshing.unlock()
        }
    }

    /**
     * Draws the widgets as the cameras and the app lock are right now, one drawing at a time, so
     * that one decided before the lock went on never lands over the one decided after.
     *
     * @return the cameras drawn; `null` behind the app lock.
     */
    private suspend fun drawNow(context: Context, graph: AppGraph, refreshing: Boolean): List<Camera>? = drawing.withLock {
        graph.observeVisibleCameras().first().also { cameras ->
            draw(context, cameras.orEmpty(), locked = cameras == null, refreshing = refreshing && cameras != null)
        }
    }

    private fun draw(context: Context, cameras: List<Camera>, locked: Boolean, refreshing: Boolean) {
        // Behind the app lock nothing of the cameras shows, and nothing of them is kept either.
        if (locked) pictures(context).deleteRecursively()
        val manager = AppWidgetManager.getInstance(context)
        widgets(context).forEach { widget ->
            val shown = chosen(context, widget).mapNotNull { id -> cameras.find { it.id.value == id } }
            val views = when {
                locked -> message(context, R.drawable.ic_widget_lock, R.string.widget_open, openVigil(context))
                shown.isEmpty() -> message(context, R.drawable.ic_notification, R.string.widget_choose, openPicker(context, widget))
                else -> pictures(context, shown, refreshing)
            }
            manager.updateAppWidget(widget, views)
        }
    }

    private fun message(context: Context, icon: Int, text: Int, onTap: PendingIntent) =
        RemoteViews(context.packageName, R.layout.widget_message).apply {
            setImageViewResource(R.id.widget_icon, icon)
            setTextViewText(R.id.widget_message, context.getString(text))
            setOnClickPendingIntent(android.R.id.background, onTap)
        }

    private fun pictures(context: Context, cameras: List<Camera>, refreshing: Boolean) =
        RemoteViews(context.packageName, R.layout.widget_cameras).apply {
            removeAllViews(R.id.widget_row_1)
            removeAllViews(R.id.widget_row_2)
            // One camera fills the widget, two share a row, more make a grid.
            val firstRow = if (cameras.size > 2) 2 else cameras.size
            cameras.forEachIndexed { index, camera ->
                addView(if (index < firstRow) R.id.widget_row_1 else R.id.widget_row_2, cell(context, camera, small = cameras.size > 1))
            }
            setViewVisibility(R.id.widget_row_2, if (cameras.size > firstRow) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_refresh, if (refreshing) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_refreshing, if (refreshing) View.VISIBLE else View.GONE)
            setOnClickPendingIntent(
                R.id.widget_refresh,
                PendingIntent.getBroadcast(
                    context,
                    0,
                    Intent(context, CameraWidget::class.java).setAction(CameraWidget.ACTION_REFRESH).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }

    private fun cell(context: Context, camera: Camera, small: Boolean) = RemoteViews(context.packageName, R.layout.widget_camera).apply {
        val file = picture(context, camera)
        // Android limits how much picture all the widgets together may hold, so a grid gets smaller ones.
        val picture = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = if (small) 2 else 1 })
        if (picture == null) {
            setTextViewText(R.id.widget_label, camera.name)
        } else {
            setImageViewBitmap(R.id.widget_picture, picture)
            val takenAt = DateFormat.getTimeFormat(context).format(Date(file.lastModified()))
            setTextViewText(R.id.widget_label, context.getString(R.string.widget_label, camera.name, takenAt))
        }
        val open = Intent(Intent.ACTION_VIEW, Uri.fromParts("camera", camera.id.value, null), context, MainActivity::class.java)
            .putExtra(EXTRA_CAMERA_ID, camera.id.value)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        setOnClickPendingIntent(R.id.widget_camera, PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    }

    /** Keeps [jpeg] the way the widget shows it: turned like its camera, and no larger than a widget gets. */
    private fun save(context: Context, camera: Camera, jpeg: ByteArray) {
        val picture = decodeSmall(jpeg, PICTURE_SIDE)?.oriented(camera.orientation) ?: return
        val scale = PICTURE_SIDE.toFloat() / max(picture.width, picture.height)
        val fitted = if (scale < 1) Bitmap.createScaledBitmap(picture, (picture.width * scale).toInt(), (picture.height * scale).toInt(), true) else picture
        val file = picture(context, camera)
        file.parentFile?.mkdirs()
        // Written aside first, so a widget drawn meanwhile never reads half a picture.
        val writing = File(file.path + ".tmp")
        writing.outputStream().use { fitted.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        writing.renameTo(file)
    }

    private fun openVigil(context: Context) = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openPicker(context: Context, widget: Int) = PendingIntent.getActivity(
        context,
        widget,
        Intent(context, CameraWidgetPicker::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun widgets(context: Context): IntArray =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, CameraWidget::class.java))

    private fun preferences(context: Context) = context.getSharedPreferences("camera_widgets", Context.MODE_PRIVATE)

    /** In the cache, which Android may empty: the next refresh takes the pictures again. */
    private fun pictures(context: Context) = File(context.cacheDir, "widgets")

    private fun picture(context: Context, camera: Camera) = File(pictures(context), Uri.encode(camera.id.value) + ".jpg")

    /** On screen, or watching for motion with Vigil closed: Android freezes the process otherwise. */
    private fun isInUse(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
    }

    private val WHILE_IN_USE = 5.minutes
    private const val SEPARATOR = "\n"

    /** The longer side of a kept picture, in pixels: enough for a widget across the screen. */
    private const val PICTURE_SIDE = 800
}
