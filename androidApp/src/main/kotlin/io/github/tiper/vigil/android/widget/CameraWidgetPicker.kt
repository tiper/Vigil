package io.github.tiper.vigil.android.widget

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.Toast
import io.github.tiper.vigil.android.R
import io.github.tiper.vigil.android.VigilApplication
import io.github.tiper.vigil.domain.model.Camera
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Asks which cameras a [CameraWidget] shows, when it's added and when an empty one is tapped. */
class CameraWidgetPicker : Activity() {
    private val scope = CoroutineScope(Dispatchers.Main)
    private val widget by lazy { intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Until cameras are chosen, leaving means the widget isn't wanted.
        setResult(RESULT_CANCELED)
        if (widget == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        val graph = (application as VigilApplication).graph
        scope.launch {
            // The same rule as the widget's: `null` behind the app lock.
            val cameras = graph.observeVisibleCameras().first()
            when {
                // Behind the app lock even the names stay private: the widget goes up showing the lock.
                cameras == null -> done()
                cameras.isEmpty() -> {
                    Toast.makeText(this@CameraWidgetPicker, R.string.widget_no_cameras, Toast.LENGTH_LONG).show()
                    finish()
                }
                else -> ask(cameras)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ask(cameras: List<Camera>) {
        val before = CameraWidgets.chosen(this, widget)
        val checked = BooleanArray(cameras.size) { cameras[it].id.value in before }
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val theme = if (night) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
        val dialog = AlertDialog.Builder(this, theme)
            .setTitle(R.string.widget_choose_title)
            .setMultiChoiceItems(cameras.map { it.name }.toTypedArray(), checked, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                CameraWidgets.choose(this, widget, cameras.filterIndexed { index, _ -> checked[index] }.map { it.id.value })
                done()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { finish() }
            .create()
        val allowOk = { dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = checked.count { it } in 1..CameraWidgets.MAX_CAMERAS }
        dialog.listView.setOnItemClickListener { _, _, index, _ ->
            checked[index] = dialog.listView.isItemChecked(index)
            allowOk()
        }
        dialog.show()
        allowOk()
    }

    private fun done() {
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget))
        CameraWidgets.refresh(applicationContext)
        finish()
    }
}
