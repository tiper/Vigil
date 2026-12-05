package io.github.tiper.vigil.di

import android.content.Context

/** Creates the graph; call once per process, from the `Application`. */
fun createAppGraph(context: Context): AppGraph =
    buildAppGraph(context.filesDir.resolve("data").path, context.applicationContext)
