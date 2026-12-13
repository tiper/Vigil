package io.github.tiper.vigil.ui.devicecamera

/** Another app's screen, by its package and class. */
internal data class SystemScreen(val packageName: String, val className: String)

/** Where to send the user for the maker's own list of apps that may run in the background. */
internal sealed interface MakerList {
    data class Screen(val screen: SystemScreen) : MakerList

    /** The maker keeps such a list, but none of its known screens is on this phone: Vigil's own page is the nearest. */
    data object AppDetails : MakerList
}

/**
 * The screens where phone makers keep their own list of apps that may start and run in the
 * background, besides Android's battery optimisation. What they say can't be read. Versions move
 * them, so each maker's are tried in order, newest first. The manifest's `<queries>` names each
 * package, or Android 11 and newer hide them.
 */
internal object MakerAppLists {
    private val huawei = listOf(
        // EMUI 8 and 9: App launch.
        SystemScreen("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        // EMUI 10 and newer.
        SystemScreen("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"),
        // EMUI 5 and older: Protected apps.
        SystemScreen("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
    )
    private val honor = listOf(
        SystemScreen("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
    ) + huawei
    private val xiaomi = listOf(
        SystemScreen("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
    )
    private val oppo = listOf(
        SystemScreen("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        SystemScreen("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
        SystemScreen("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
    )
    private val vivo = listOf(
        SystemScreen("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        SystemScreen("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
        SystemScreen("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
    )
    private val samsung = listOf(
        // Battery, where Background usage limits keeps the sleeping apps.
        SystemScreen("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
        SystemScreen("com.samsung.android.sm", "com.samsung.android.sm.ui.battery.BatteryActivity"),
    )

    private val byMaker = mapOf(
        "huawei" to huawei,
        "honor" to honor,
        "xiaomi" to xiaomi,
        "redmi" to xiaomi,
        "poco" to xiaomi,
        "oppo" to oppo,
        "realme" to oppo,
        "vivo" to vivo,
        "iqoo" to vivo,
        "samsung" to samsung,
    )

    /** Every package named, for the manifest's `<queries>`. */
    val packages: Set<String> get() = byMaker.values.flatten().mapTo(mutableSetOf()) { it.packageName }

    /** The screens for [manufacturer], as `Build.MANUFACTURER` names it; none for a maker without such a list. */
    fun screens(manufacturer: String): List<SystemScreen> = byMaker[manufacturer.trim().lowercase()].orEmpty()

    /**
     * Where [manufacturer]'s list is on this phone: the first of its screens that [opens], else
     * Vigil's own page; `null` for a maker without one.
     */
    fun find(manufacturer: String, opens: (SystemScreen) -> Boolean): MakerList? {
        val screens = screens(manufacturer).ifEmpty { return null }
        return screens.firstOrNull(opens)?.let(MakerList::Screen) ?: MakerList.AppDetails
    }
}
