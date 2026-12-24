package io.github.tiper.vigil.di

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.ui.feed.SharedVideoSound

/**
 * Creates the graph; call once per process.
 *
 * @param storageRoot directory for app data; a `localStorage` key prefix on the web.
 */
fun createAppGraph(storageRoot: String): AppGraph = buildAppGraph(storageRoot, PlatformContext.None, SharedVideoSound)
