package io.github.tiper.vigil.crash

import io.github.tiper.vigil.data.PlatformContext

/**
 * Hands [keep] whatever brings Vigil down, as it goes: the stack trace, the app's version and
 * what it runs on.
 */
internal expect fun catchCrashes(context: PlatformContext, keep: (trace: String, version: String?, platform: String) -> Unit)
