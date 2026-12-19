package io.github.tiper.vigil

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.shared.resources.Res
import io.github.tiper.vigil.shared.resources.events_new
import io.github.tiper.vigil.shared.resources.tab_cameras
import io.github.tiper.vigil.shared.resources.tab_events
import io.github.tiper.vigil.shared.resources.tab_settings
import io.github.tiper.vigil.ui.components.FaintDivider
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.theme.isApplePhone
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The places Vigil is made of, each a tap away from the others. */
internal enum class HomeTab(val label: StringResource) {
    Cameras(Res.string.tab_cameras),
    Events(Res.string.tab_events),
    Settings(Res.string.tab_settings),
}

private val HomeTab.icon: ImageVector
    get() = when (this) {
        HomeTab.Cameras -> VigilIcons.Videocam
        HomeTab.Events -> Icons.Default.Notifications
        HomeTab.Settings -> Icons.Default.Settings
    }

/**
 * The tabs, with the one that's on: along the bottom, under the thumb, or down the side of a wide
 * screen, where the height is worth more. Each keeps its place while another is on.
 *
 * @param content a tab; told to call back while something in it has the whole screen, without the tabs.
 */
@Composable
internal fun HomeScreen(
    tab: HomeTab,
    /** Whether nothing is over the tabs, or on its way there: Back is for what's on top. */
    onTop: Boolean,
    onTab: (HomeTab) -> Unit,
    viewModel: HomeViewModel = metroViewModel(),
    content: @Composable (tab: HomeTab, onWholeScreen: (Boolean) -> Unit) -> Unit,
) {
    val unseenEvents by viewModel.unseenEvents.collectAsStateWithLifecycle()
    var wholeScreen by remember { mutableStateOf(false) }
    val tabs = rememberSaveableStateHolder()
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = onTop && tab != HomeTab.Cameras,
        onBackCompleted = { onTab(HomeTab.Cameras) },
    )
    val wide = windowIsWide()
    val shown by rememberUpdatedState(tab)
    val draw by rememberUpdatedState(content)
    // Turning the phone moves the tab from one layout to the other as it is: an event that's open stays
    // open, and no camera starts over.
    val page = remember {
        movableContentOf { modifier: Modifier ->
            Box(modifier) { tabs.SaveableStateProvider(shown) { draw(shown) { wholeScreen = it } } }
        }
    }
    if (wide) {
        Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            if (!wholeScreen) Rail(tab, onTab, unseenEvents)
            page(Modifier.weight(1f).then(if (wholeScreen) Modifier else Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))))
        }
    } else {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            page(Modifier.weight(1f).then(if (wholeScreen) Modifier else Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))))
            if (!wholeScreen) Bar(tab, onTab, unseenEvents)
        }
    }
}

@Composable
private fun Bar(current: HomeTab, onTab: (HomeTab) -> Unit, unseenEvents: Int) {
    FaintDivider()
    NavigationBar(containerColor = MaterialTheme.colorScheme.background) {
        HomeTab.entries.forEach { tab ->
            NavigationBarItem(
                modifier = Modifier.focusHighlight(),
                selected = tab == current,
                onClick = { onTab(tab) },
                icon = { TabIcon(tab, unseenEvents) },
                label = { TabLabel(tab, unseenEvents) },
                // An iPhone's tab bar tells the one that's on by its colour alone.
                colors = if (!isApplePhone) NavigationBarItemDefaults.colors() else NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.tertiary,
                    selectedTextColor = MaterialTheme.colorScheme.tertiary,
                    indicatorColor = Color.Transparent,
                ),
            )
        }
    }
}

@Composable
private fun Rail(current: HomeTab, onTab: (HomeTab) -> Unit, unseenEvents: Int) {
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.background,
        // Level with the title beside it.
        header = { Spacer(Modifier.height(4.dp)) },
    ) {
        HomeTab.entries.forEach { tab ->
            NavigationRailItem(
                modifier = Modifier.focusHighlight(),
                selected = tab == current,
                onClick = { onTab(tab) },
                icon = { TabIcon(tab, unseenEvents) },
                label = { TabLabel(tab, unseenEvents) },
            )
        }
    }
}

@Composable
private fun TabLabel(tab: HomeTab, unseenEvents: Int) {
    val name = stringResource(tab.label)
    // Said here, since a tab hides its icon from screen readers, the count on it included.
    val spoken = if (tab == HomeTab.Events && unseenEvents > 0) "$name, ${pluralStringResource(Res.plurals.events_new, unseenEvents, unseenEvents)}" else name
    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { contentDescription = spoken })
}

@Composable
private fun TabIcon(tab: HomeTab, unseenEvents: Int) {
    val unseen = if (tab == HomeTab.Events) unseenEvents else 0
    BadgedBox(
        badge = {
            if (unseen > 0) {
                Badge(
                    containerColor = VigilColors.Amber,
                    contentColor = VigilColors.OnAmber,
                ) {
                    // Bigger text would cover the bell it counts for. The tab's name grows.
                    val size = with(LocalDensity.current) { 11.dp.toSp() }
                    Text(if (unseen > 99) "99+" else "$unseen", fontSize = size, lineHeight = size)
                }
            }
        },
    ) { Icon(tab.icon, contentDescription = null) }
}

/** Whether the tabs are down the side. */
@Composable
internal fun windowIsWide(): Boolean = LocalWindowInfo.current.containerDpSize.width >= WIDE

/** Material's, without the system's own bar under it. */
internal val TAB_BAR_HEIGHT = 80.dp

/** Where a bar along the bottom stops being under the thumb. */
private val WIDE = 600.dp
