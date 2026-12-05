package io.github.tiper.vigil.data

/**
 * Where the app persists its data, supplied when the graph is created: a directory on Android,
 * iOS and desktop, a `localStorage` key prefix on the web.
 */
data class StorageLocation(val root: String)
