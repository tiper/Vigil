package io.github.tiper.vigil.e2e.test

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/** Takes the place of the system's file picker, and answers at once with [picked]. */
class StandInFilePicker : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        picked?.let { setResult(RESULT_OK, Intent().setData(it)) }
        timesOpened++
        finish()
    }

    companion object {
        /** The file the user picks; `null` when they cancel. */
        @Volatile
        var picked: Uri? = null

        @Volatile
        var timesOpened = 0
    }
}
