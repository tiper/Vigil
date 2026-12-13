package io.github.tiper.vigil.ui.devicecamera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MakerAppListsTest {
    @Test
    fun aMakerWithoutAListGetsNoAsk() {
        assertTrue(MakerAppLists.screens("Google").isEmpty())
        assertNull(MakerAppLists.find("Google") { true })
        assertNull(MakerAppLists.find("") { true })
    }

    @Test
    fun makersAreMatchedHoweverAndroidSpellsThem() {
        assertEquals(MakerAppLists.screens("huawei"), MakerAppLists.screens("HUAWEI"))
        assertEquals(MakerAppLists.screens("xiaomi"), MakerAppLists.screens(" Xiaomi "))
        listOf("HUAWEI", "HONOR", "Xiaomi", "Redmi", "POCO", "OPPO", "realme", "vivo", "iQOO", "samsung").forEach {
            assertTrue(MakerAppLists.screens(it).isNotEmpty(), it)
        }
    }

    @Test
    fun huaweiOpensAppLaunchFirst() {
        val first = MakerAppLists.find("HUAWEI") { true }
        assertEquals(
            MakerList.Screen(SystemScreen("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            first,
        )
    }

    @Test
    fun xiaomiOpensAutostart() {
        val found = MakerAppLists.find("Xiaomi") { true } as MakerList.Screen
        assertEquals("com.miui.permcenter.autostart.AutoStartManagementActivity", found.screen.className)
    }

    @Test
    fun theFirstScreenThePhoneHasIsTheOneOpened() {
        val huawei = MakerAppLists.screens("HUAWEI")
        val tried = mutableListOf<SystemScreen>()
        val found = MakerAppLists.find("HUAWEI") { screen -> tried += screen; screen == huawei[1] }

        assertEquals(MakerList.Screen(huawei[1]), found)
        assertEquals(huawei.take(2), tried)
    }

    @Test
    fun honorTriesItsOwnThenHuaweis() {
        val honor = MakerAppLists.screens("HONOR")
        assertEquals("com.hihonor.systemmanager", honor.first().packageName)
        assertEquals(MakerAppLists.screens("HUAWEI"), honor.drop(1))
    }

    @Test
    fun aMakerWhoseScreensAreMissingGetsVigilsOwnPage() {
        assertEquals(MakerList.AppDetails, MakerAppLists.find("samsung") { false })
    }
}
