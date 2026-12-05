package io.github.tiper.vigil.data

/**
 * The platform handle the data layer needs to reach shared storage: Android's `Context`.
 * Other platforms need nothing and pass `PlatformContext.None`.
 */
expect abstract class PlatformContext
