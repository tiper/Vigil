package io.github.tiper.vigil.ui.devicecamera

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class MakerAppListsManifestTest {
    /** Android 11 and newer hide another app's screens from Vigil unless the manifest names the app. */
    @Test
    fun theManifestQueriesEveryMakersApp() {
        val manifest = File("../../androidApp/src/main/AndroidManifest.xml").readText()
        val queries = manifest.substringAfter("<queries>").substringBefore("</queries>")
        val queried = Regex("""<package android:name="([^"]+)"""").findAll(queries).map { it.groupValues[1] }.toSet()

        assertEquals(MakerAppLists.packages, queried)
    }
}
