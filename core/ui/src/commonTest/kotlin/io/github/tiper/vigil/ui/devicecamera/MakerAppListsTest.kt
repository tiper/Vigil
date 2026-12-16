package io.github.tiper.vigil.ui.devicecamera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MakerAppListsTest {
    @Test
    fun aMakerWithoutAListGetsNoAsk() {
        assertTrue(MakerAppLists.screens("Google").isEmpty())
        assertTrue(MakerAppLists.onThisPhone("Google") { true }.isEmpty())
        assertTrue(MakerAppLists.onThisPhone("") { true }.isEmpty())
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
        assertEquals(
            "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            MakerAppLists.onThisPhone("HUAWEI") { true }.first().className,
        )
    }

    @Test
    fun onlyHuaweisAndHonorsNewerListIsAppLaunch() {
        assertEquals(listOf(true, true, false), MakerAppLists.screens("HUAWEI").map { it.isAppLaunch })
        assertTrue(MakerAppLists.screens("HONOR").first().isAppLaunch)
        listOf("Xiaomi", "OPPO", "vivo", "samsung").forEach { maker ->
            assertTrue(MakerAppLists.screens(maker).none { it.isAppLaunch }, maker)
        }
    }

    @Test
    fun xiaomiOpensAutostart() {
        val found = MakerAppLists.onThisPhone("Xiaomi") { true }.single()
        assertEquals("com.miui.permcenter.autostart.AutoStartManagementActivity", found.className)
    }

    @Test
    fun onlyTheScreensThePhoneHasAreTriedInTheirOrder() {
        val huawei = MakerAppLists.screens("HUAWEI")
        val found = MakerAppLists.onThisPhone("HUAWEI") { it != huawei[0] }

        assertEquals(huawei.drop(1), found)
    }

    @Test
    fun honorTriesItsOwnThenHuaweis() {
        val honor = MakerAppLists.screens("HONOR")
        assertEquals("com.hihonor.systemmanager", honor.first().packageName)
        assertEquals(MakerAppLists.screens("HUAWEI"), honor.drop(1))
    }

    @Test
    fun aPhoneWithNoneOfItsMakersScreensGetsNoAsk() {
        assertTrue(MakerAppLists.onThisPhone("samsung") { false }.isEmpty())
    }
}
