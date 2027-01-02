package bot.ouro.ui.hx

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.ouro.ui.actions.OuroPressOrigin

internal class TabPageTop {
    var asked by mutableIntStateOf(0)
}

internal val LocalTabPageTop = compositionLocalOf<TabPageTop?> { null }

internal data class NativeTab(val id: String, val label: String, val icon: String, val spoken: String? = null)

/** Android's own navigation controls; the content's call site stays the same when the window changes width. */
@Composable
internal fun OuroTabView(
    tabs: List<NativeTab>,
    current: String,
    label: String,
    onSelect: (String, OuroPressOrigin) -> Unit,
    content: @Composable () -> Unit,
) {
    val c = Ouro.look.colors
    val mode = LocalInputModeManager.current
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val first = tabs.first().id
    BackHandler(enabled = LocalPageInUse.current && current != first) { onSelect(first, OuroPressOrigin.Pointer) }
    MaterialTheme(colorScheme = lightColorScheme(
        background = c.background, surface = c.background, onSurface = c.foreground,
        secondaryContainer = c.accent, onSecondaryContainer = c.accentForeground,
    )) {
        BoxWithConstraints(Modifier.fillMaxSize().semantics { isTraversalGroup = true }) {
            val wide = maxWidth >= 768.dp
            val group = Modifier.testTag(if (wide) "screen.navigation.rail" else "screen.navigation.bar")
                .selectableGroup().semantics { contentDescription = label; isTraversalGroup = true; traversalIndex = 1f }
            val native: @Composable (Boolean, RowScope?) -> Unit = { rail, row ->
                for (tab in tabs) androidx.compose.runtime.key(tab.id) {
                    val selected = tab.id == current
                    var focused by remember { mutableStateOf(false) }
                    val item = Modifier.testTag("screen.${tab.id}").onFocusChanged { focused = it.isFocused }
                        .then(if (focused) Modifier.border(2.dp, c.ring, RoundedCornerShape(8.dp)) else Modifier)
                        .semantics {
                            if (tab.spoken != null) contentDescription = tab.spoken
                            onClick { onSelect(tab.id, OuroPressOrigin.AssistiveTechnology); true }
                        }
                    val press = { onSelect(tab.id, if (mode.inputMode == InputMode.Keyboard) OuroPressOrigin.Keyboard else OuroPressOrigin.Pointer) }
                    val icon: @Composable () -> Unit = { Icon(tabIcon(tab.icon, selected), contentDescription = null) }
                    val words = OuroColor.readable(if (selected) c.foreground else c.mutedForeground, c.background, Ouro.look.textContrast)
                    val symbol = if (selected) OuroColor.readable(c.accentForeground, c.accent, 3.0) else words
                    val text: @Composable () -> Unit = { BasicText(tab.label, style = ouroTextStyle(color = words, fontSize = 12.sp, lineHeight = 16.sp)) }
                    if (rail) NavigationRailItem(
                        selected, press, icon, item, label = text,
                        colors = NavigationRailItemDefaults.colors(selectedIconColor = symbol, selectedTextColor = words, indicatorColor = c.accent, unselectedIconColor = symbol, unselectedTextColor = words),
                    ) else with(requireNotNull(row)) {
                        NavigationBarItem(
                            selected, press, icon, item, label = text,
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = symbol, selectedTextColor = words, indicatorColor = c.accent, unselectedIconColor = symbol, unselectedTextColor = words),
                        )
                    }
                }
            }
            Scaffold(
                containerColor = c.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = { if (!wide && !keyboard) NavigationBar(group, containerColor = c.background, tonalElevation = 0.dp) { native(false, this) } },
            ) { padding ->
                Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                    if (wide && !keyboard) NavigationRail(group, containerColor = c.background) { native(true, null) }
                    Box(Modifier.weight(1f).fillMaxSize().semantics { traversalIndex = 0f }, propagateMinConstraints = true) { content() }
                }
            }
        }
    }
}

private fun tabIcon(name: String, filled: Boolean): ImageVector = when (name) {
    "home" -> if (filled) Icons.Filled.Home else Icons.Outlined.Home
    "search" -> if (filled) Icons.Filled.Search else Icons.Outlined.Search
    "chat" -> if (filled) Icons.Filled.Forum else Icons.Outlined.Forum
    "people" -> if (filled) Icons.Filled.Group else Icons.Outlined.Group
    "person" -> if (filled) Icons.Filled.AccountCircle else Icons.Outlined.AccountCircle
    "settings" -> if (filled) Icons.Filled.Settings else Icons.Outlined.Settings
    "list" -> if (filled) Icons.Filled.List else Icons.Outlined.List
    "calendar" -> if (filled) Icons.Filled.CalendarToday else Icons.Outlined.CalendarToday
    "heart" -> if (filled) Icons.Filled.Favorite else Icons.Outlined.Favorite
    "bell" -> if (filled) Icons.Filled.Notifications else Icons.Outlined.Notifications
    "target" -> if (filled) Icons.Filled.Adjust else Icons.Outlined.Adjust
    "add" -> if (filled) Icons.Filled.AddCircle else Icons.Outlined.AddCircle
    "book" -> if (filled) Icons.Filled.MenuBook else Icons.Outlined.MenuBook
    "photo" -> if (filled) Icons.Filled.Image else Icons.Outlined.Image
    "map" -> if (filled) Icons.Filled.Map else Icons.Outlined.Map
    "cart" -> if (filled) Icons.Filled.ShoppingCart else Icons.Outlined.ShoppingCart
    else -> error("Unknown tab icon: $name")
}
