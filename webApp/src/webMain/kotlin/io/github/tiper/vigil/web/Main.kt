package io.github.tiper.vigil.web

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import io.github.tiper.vigil.App
import io.github.tiper.vigil.di.createAppGraph
import io.github.tiper.vigil.notifications.startBackgroundWork
import kotlinx.browser.document

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val graph = createAppGraph(storageRoot = "vigil")
    graph.startBackgroundWork()
    ComposeViewport(document.body!!) { App(graph) }
}
