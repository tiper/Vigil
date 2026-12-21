package io.github.tiper.vigil.android.shortcuts

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import io.github.tiper.vigil.android.MainActivity
import io.github.tiper.vigil.android.R
import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.notifications.EXTRA_CAMERA_ID
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** The launcher's menu on Vigil's icon opens the first cameras straight away. */
object CameraShortcuts {
    /** Keeps the shortcuts up to date. Call once, from `Application.onCreate`. */
    fun follow(graph: AppGraph, context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        val shortcuts = context.getSystemService(ShortcutManager::class.java)
        graph.appScope.launch {
            // Behind the app lock, even the cameras' names stay private.
            graph.observeVisibleCameras().map { it.orEmpty() }
                .distinctUntilChanged()
                .collect { cameras ->
                    // A nicety, not worth stopping the app for whatever the launcher makes of it.
                    runCatching {
                        shortcuts.dynamicShortcuts = cameras.take(shortcuts.maxShortcutCountPerActivity.coerceAtMost(MAX_SHORTCUTS))
                            .mapIndexed { rank, camera -> camera.toShortcut(context, rank) }
                        // Pinned ones stay on the home screen whatever the list says, so they lose their names instead.
                        val names = cameras.associate { it.id.value to it.name }
                        val hidden = context.getString(R.string.shortcut_hidden)
                        shortcuts.updateShortcuts(
                            shortcuts.pinnedShortcuts.map { ShortcutInfo.Builder(context, it.id).setShortLabel(names[it.id] ?: hidden).build() },
                        )
                    }
                }
        }
    }

    @RequiresApi(Build.VERSION_CODES.N_MR1)
    private fun Camera.toShortcut(context: Context, rank: Int): ShortcutInfo = ShortcutInfo.Builder(context, id.value)
        .setShortLabel(name)
        .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_camera))
        .setRank(rank)
        .setIntent(
            Intent(Intent.ACTION_VIEW, null, context, MainActivity::class.java)
                .putExtra(EXTRA_CAMERA_ID, id.value)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        .build()

    private const val MAX_SHORTCUTS = 4
}
