package io.github.tiper.vigil.android

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri

/**
 * Gives the benchmark build its one made-up camera, which `tools/fake-camera` plays. A provider,
 * since those are created before the Application reads the cameras.
 */
class BenchmarkCamera : ContentProvider() {
    override fun onCreate(): Boolean {
        val cameras = context!!.filesDir.resolve("data/cameras.json")
        if (!cameras.exists()) {
            cameras.parentFile!!.mkdirs()
            cameras.writeText(CAMERAS)
        }
        return true
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0

    private companion object {
        /**
         * The device's own port 8654, which `adb reverse` takes to the computer. The grid has a stream
         * of its own, as most cameras do, so that opening the camera connects anew.
         */
        const val CAMERAS = """{"cameras":[{"id":"benchmark","name":"Benchmark","protocol":"rtsp",
            "url":"rtsp://127.0.0.1:8654/main","previewUrl":"rtsp://127.0.0.1:8654/sub"}]}"""
    }
}
