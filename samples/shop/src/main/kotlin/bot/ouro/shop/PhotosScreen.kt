package bot.ouro.shop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import bot.ouro.ui.hx.OuroScreen
import bot.ouro.ui.hx.OuroScreenState
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroScreenRules

private val photosCatalog = OuroScreenRules.screenCatalog()

/** A screen of the app's own as a tree. Deleting takes the button away, so the app moves the focus to what is there instead. */
@Composable
internal fun PhotosScreen() {
    var photos by remember { mutableIntStateOf(3) }
    val state = remember { OuroScreenState() }
    val tree = remember(photos) {
        ComposedNode(
            "photos", "Stack", emptyMap(),
            if (photos > 0) listOf(
                ComposedNode("words", "Text", mapOf("text" to "$photos photos picked."), emptyList()),
                ComposedNode("delete", "Screen.Button", mapOf("label" to "Delete $photos photos", "tone" to "destructive", "exact" to true), emptyList()),
            ) else listOf(
                ComposedNode("words", "Text", mapOf("text" to "Deleted."), emptyList()),
                ComposedNode("undo", "Screen.Button", mapOf("label" to "Undo"), emptyList()),
            ),
        )
    }
    OuroScreen(photosCatalog, tree, state = state, onEvent = { event ->
        photos = if (event.id == "delete") 0 else 3
        state.focus(if (event.id == "delete") "undo" else "delete")
    })
}
