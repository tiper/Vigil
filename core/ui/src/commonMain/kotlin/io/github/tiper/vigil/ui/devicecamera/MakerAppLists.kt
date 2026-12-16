package io.github.tiper.vigil.ui.devicecamera

/** Another app's screen, by its package and class. */
internal data class SystemScreen(
    val packageName: String,
    val className: String,
    /** Whether it's App launch, on Huawei and Honor, rather than another maker's list or their older Protected apps. */
    val isAppLaunch: Boolean = false,
)

/**
 * The screens where phone makers keep their own list of apps that may start and run in the
 * background, besides Android's battery optimisation. What they say can't be read. Versions move
 * them, so each maker's are tried in order, the likeliest first. The manifest's `<queries>` names each
 * package, or Android 11 and newer hide them.
 */
internal object MakerAppLists {
    private val huawei = listOf(
        // EMUI 8 and 9: App launch, which EMUI 8 calls Launch.
        SystemScreen("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity", isAppLaunch = true),
        // EMUI 10 and newer.
        SystemScreen("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity", isAppLaunch = true),
        // EMUI 5 and older: Protected apps.
        SystemScreen("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
    )
    private val honor = listOf(
        SystemScreen("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity", isAppLaunch = true),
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
     * [manufacturer]'s screens that this phone [has], in the order to try them; none where it has
     * none of them, so the user isn't sent somewhere else under the list's name.
     */
    fun onThisPhone(manufacturer: String, has: (SystemScreen) -> Boolean): List<SystemScreen> = screens(manufacturer).filter(has)
}
