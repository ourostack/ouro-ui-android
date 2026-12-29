package bot.ouro.ui.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.ouro.ui.actions.OuroPressOrigin
import bot.ouro.ui.hx.Ouro
import bot.ouro.ui.hx.OuroButton
import bot.ouro.ui.hx.OuroPress

/** What an app's own part draws with. */
class OuroPartScope internal constructor(
    /** The part's id, which stays the same for as long as it means the same thing. */
    val id: String,
    /** What the brain put in it, by the names in the part's shape. */
    val props: Map<String, Any?>,
    /** Goes up each time something the person did here couldn't be taken, so a field can put their words back. */
    val refused: Int,
    /** Give it to what should have the focus when the brain moves it here: `Modifier.focusRequester(focus)`. */
    val focus: FocusRequester,
    /** Draws the parts inside this one. */
    val children: @Composable () -> Unit,
    private val sending: (event: String, value: Map<String, Any?>?, origin: String?) -> Unit,
) {
    /**
     * Tells the brain what the person did, by an event in the part's shape. Send each change to typed words as it is made:
     * the host keeps them in order with everything else, so nothing typed is lost to a back press or a link.
     */
    fun send(event: String, value: Map<String, Any?>? = null) = sending(event, value, OuroPress.origin?.wire)
}

internal class FocusAsk(val id: String, val turn: Int)

/** One screen to draw, and where what the person does on it goes. */
internal class DrawnScreen(
    val tree: Json,
    val parts: Map<String, OuroAppPart>,
    val refused: Map<String, Int>,
    val focus: FocusAsk?,
    val send: (id: String, event: String, value: Json?, origin: String?) -> Unit,
)

/**
 * Where the kit's own drawing of a screen goes. Until it is there (https://github.com/ourostack/ouro-ui-android/issues/176)
 * this draws an app's own parts, words, buttons, and anything else as what is in it.
 */
internal fun interface ScreenDrawing {
    @Composable
    fun Draw(screen: DrawnScreen)

    companion object {
        val current = ScreenDrawing { screen ->
            // An app that draws its own page lets it run under the bars; any other page keeps clear of them.
            if ((screen.tree["component"] as String).startsWith("App.")) Node(screen, screen.tree)
            else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).safeDrawingPadding().padding(16.dp)) { Node(screen, screen.tree) }
        }
    }
}

@Composable
private fun Node(screen: DrawnScreen, node: Json) {
    val id = node["id"] as String
    val component = node["component"] as String
    val props = HostMessages.obj(node["props"]).orEmpty()
    val children: @Composable () -> Unit = {
        for (child in (node["children"] as? List<*>).orEmpty().mapNotNull { HostMessages.obj(it) }) key(child["id"]) { Node(screen, child) }
    }
    val own = screen.parts[component]
    when {
        own != null -> {
            val focus = remember { FocusRequester() }
            val asked = screen.focus?.takeIf { it.id == id }
            LaunchedEffect(asked) { if (asked != null) runCatching { focus.requestFocus() } }
            val content = own.content
            OuroPartScope(id, props, screen.refused[id] ?: 0, focus, children) { event, value, origin -> screen.send(id, event, value, origin) }.content()
        }
        component == "Screen.Button" -> OuroButton(
            props["label"] as String,
            onPress = { screen.send(id, "press", null, (OuroPress.origin ?: OuroPressOrigin.Pointer).wire) },
            enabled = props["disabled"] != true,
            busy = props["busy"] == true,
        )
        else -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            (props["text"] as? String)?.let {
                BasicText(it, style = TextStyle(color = Ouro.look.colors.foreground, fontSize = 16.sp, lineHeight = 24.sp))
            }
            children()
        }
    }
}
