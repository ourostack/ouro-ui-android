package bot.ouro.ui.hx

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import bot.ouro.ui.actions.OuroPressOrigin
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroComposed
import bot.ouro.ui.hx.composed.OuroScreenRules
import bot.ouro.ui.hx.composed.ScreenCatalog
import bot.ouro.ui.hx.composed.TreeProblem
import kotlinx.coroutines.channels.Channel

/** One thing a person did on a screen. */
class OuroScreenEvent(
    /** The event as core writes it: `{ id, event, value?, origin? }`. */
    val message: Map<String, Any?>,
    /** The tree that was on the screen when they did it, just as the app sent it, which core's check asks for. */
    val drawn: Any,
) {
    /** The id of the part they used. */
    val id: String get() = message["id"] as String

    /** The event's name in the part's declaration, such as `press`. */
    val name: String get() = message["event"] as String

    /** What the part sent with it, by field. */
    @Suppress("UNCHECKED_CAST")
    val value: Map<String, Any?> get() = (message["value"] as? Map<String, Any?>).orEmpty()
}

/** What an app tells its screen beside the tree. */
@Stable
class OuroScreenState {
    internal class Focus(val id: String)

    internal val refused = mutableStateMapOf<String, Int>()
    internal var focus by mutableStateOf<Focus?>(null)

    /** Tells the part with this id that something the person did there wasn't taken, so a field can put their words back. */
    fun refuse(id: String) {
        refused[id] = (refused[id] ?: 0) + 1
    }

    /** Moves the focus to the button, or the part of your own that uses [OuroScreenPart.focus], with this id: once, as soon as it is on the screen. */
    fun focus(id: String) {
        focus = Focus(id)
    }
}

/** What one of an app's own parts draws with. */
class OuroScreenPart internal constructor(
    /** The part's id, which stays the same for as long as it means the same thing. */
    val id: String,
    /** What the app put in it, by the names in the part's declaration. `@label`, if there, is what a screen reader says instead of its name. */
    val props: Map<String, Any?>,
    /** Goes up each time something the person did here wasn't taken, so a field can put their words back. */
    val refused: Int,
    /** Give it to what should have the focus when the app moves it here: `Modifier.focusRequester(focus)`. */
    val focus: FocusRequester,
    /** Draws the parts inside this one. */
    val children: @Composable () -> Unit,
    private val sending: (event: String, value: Map<String, Any?>?) -> Unit,
) {
    /** Tells the app what the person did, by an event in the part's declaration. */
    fun send(event: String, value: Map<String, Any?>? = null) = sending(event, value)
}

/** Draws one of an app's own parts. */
typealias ScreenPartRenderer = @Composable OuroScreenPart.() -> Unit

/** A tree as it came, and what is wrong with it. */
private class IncomingScreen(val catalog: ScreenCatalog, val raw: Any?, val problems: List<TreeProblem>, val parts: Map<String, ScreenPartRenderer>)

/**
 * A preview: draws an app's own screen (core's screen components) with Ouro HX. It has its own [catalog] and [parts], so
 * nothing here gives an agent's card a way to draw them.
 *
 * A tree with problems isn't drawn. The last good one stays and still works, and [onProblems] gets the problems, or none once a good tree
 * is back.
 *
 * [onEvent] gets each event that counts, one at a time: the next is checked only once this one has returned, so give the
 * new tree before returning. An event that no longer counts does nothing, except that its part is told ([OuroScreenPart.refused]).
 * Events still waiting when the whole screen leaves are dropped.
 */
@Composable
fun OuroScreen(
    catalog: ScreenCatalog,
    tree: Any?,
    parts: Map<String, ScreenPartRenderer> = emptyMap(),
    onEvent: suspend (OuroScreenEvent) -> Unit,
    modifier: Modifier = Modifier,
    state: OuroScreenState = remember { OuroScreenState() },
    image: OuroComposedImage = { url, description, m -> OuroRemoteImage(url, description, m) },
    onProblems: (List<TreeProblem>) -> Unit = {},
) {
    val incoming = remember(catalog, tree, parts) {
        IncomingScreen(catalog, tree, OuroScreenRules.screenTreeProblems(catalog, tree).ifEmpty { undrawable(tree, parts) }, parts)
    }
    val held = remember {
        object {
            var lastGood: IncomingScreen? = null

            /** The words last taken from each field. */
            val lastWords = HashMap<String, Any?>()
        }
    }
    SideEffect {
        val before = held.lastGood
        if (incoming.problems.isEmpty() && before !== incoming) {
            held.lastGood = incoming
            // A field that comes back numbers its edits from the start again.
            held.lastWords.keys.removeAll { OuroScreenRules.holds(incoming.raw, it) && !OuroScreenRules.holds(before?.raw, it) }
        }
    }
    val tellProblems by rememberUpdatedState(onProblems)
    LaunchedEffect(incoming.problems) { tellProblems(incoming.problems) }

    val answer by rememberUpdatedState(onEvent)
    val waiting = remember { Channel<OuroScreenEvent>(Channel.UNLIMITED) }
    LaunchedEffect(state) {
        for (event in waiting) {
            val shown = held.lastGood ?: continue
            // What a person typed in a field that has gone still counts, once, checked against the tree that held it.
            val typed = OuroScreenRules.typed(shown.catalog, event.message, event.drawn)
            val gone = typed && !OuroScreenRules.holds(shown.raw, event.id)
            val again = gone && held.lastWords[event.id] == event.value
            if (!again && OuroScreenRules.screenEventProblems(shown.catalog, if (gone) event.drawn else shown.raw, event.message, event.drawn).isEmpty()) {
                if (typed) held.lastWords[event.id] = event.value
                answer(event)
                // The tree the app gave as its answer is on the screen by the next frame.
                withFrameNanos {}
            } else {
                state.refuse(event.id)
            }
        }
    }

    val shown = if (incoming.problems.isEmpty()) incoming else held.lastGood ?: return
    OuroScreenDrawing(shown.raw!!, shown.parts, onEvent = { waiting.trySend(it) }, modifier, state, image)
}

/**
 * [OuroScreen] without its checks, for a host that makes them itself: [tree] has passed `screenTreeProblems`, and [onEvent]
 * gets everything the person does, at once and in order. Check each with `screenEventProblems` when its turn comes.
 */
@Composable
fun OuroScreenDrawing(
    tree: Any,
    parts: Map<String, ScreenPartRenderer>,
    onEvent: (OuroScreenEvent) -> Unit,
    modifier: Modifier = Modifier,
    state: OuroScreenState = remember { OuroScreenState() },
    image: OuroComposedImage = { url, description, m -> OuroRemoteImage(url, description, m) },
) {
    val root = remember(tree) { tree as? ComposedNode ?: ComposedNode.fromJson(tree) }
    val tell by rememberUpdatedState(onEvent)
    val context = ScreenContext(tree, parts, state, image) { tell(it) }
    Box(modifier) { key(root.id) { ScreenNode(root, context) } }
}

private class ScreenContext(
    val drawn: Any,
    val parts: Map<String, ScreenPartRenderer>,
    val state: OuroScreenState,
    val image: OuroComposedImage,
    val tell: (OuroScreenEvent) -> Unit,
) {
    fun send(id: String, event: String, value: Map<String, Any?>?, origin: OuroPressOrigin?) = tell(
        OuroScreenEvent(
            buildMap {
                put("id", id)
                put("event", event)
                if (!value.isNullOrEmpty()) put("value", value)
                if (origin != null) put("origin", origin.wire)
            },
            drawn,
        ),
    )
}

@Composable
private fun ScreenNode(node: ComposedNode, ctx: ScreenContext) {
    val props = node.props
    val children: @Composable () -> Unit = { for (child in node.children) key(child.id) { ScreenNode(child, ctx) } }
    val own = ctx.parts[node.component]
    when {
        own != null -> OuroScreenPart(node.id, props, ctx.state.refused[node.id] ?: 0, focusFor(node.id, ctx.state), children) { event, value ->
            ctx.send(node.id, event, value, OuroPress.origin)
        }.own()
        node.component == "Screen.Button" -> OuroButton(
            props["label"] as String,
            onPress = { ctx.send(node.id, "press", null, OuroPress.origin ?: OuroPressOrigin.Pointer) },
            Modifier
                .testTag("screen.${node.id}")
                .focusRequester(focusFor(node.id, ctx.state))
                .then((props["@label"] as? String)?.let { label -> Modifier.semantics { contentDescription = label } } ?: Modifier),
            tone = named(props["tone"], OuroTone.Primary),
            variant = named(props["variant"], OuroVariant.Solid),
            size = named(props["size"], OuroSize.Md),
            enabled = props["disabled"] != true,
            busy = props["busy"] == true,
        )
        else -> ComposedPart(node, Modifier.testTag("screen.${node.id}"), ctx.image, children)
    }
}

/** What takes the focus in the part with this id, once the app has asked for it to go there. */
@Composable
private fun focusFor(id: String, state: OuroScreenState): FocusRequester {
    val requester = remember { FocusRequester() }
    val asked = state.focus?.takeIf { it.id == id }
    val mode = LocalInputModeManager.current
    val context = LocalContext.current
    LaunchedEffect(asked) {
        if (asked == null) return@LaunchedEffect
        withFrameNanos {}
        // A button takes no focus while the screen is being touched, and a screen reader's own focus follows this one.
        if (context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true) mode.requestInputMode(InputMode.Keyboard)
        runCatching { requester.requestFocus() }
        if (state.focus === asked) state.focus = null
    }
    return requester
}

/** The parts in a checked tree that nothing here draws. */
private fun undrawable(tree: Any?, parts: Map<String, ScreenPartRenderer>): List<TreeProblem> {
    val problems = mutableListOf<TreeProblem>()
    fun look(node: ComposedNode, at: String) {
        val name = node.component
        val drawn = name in parts || name == "Screen.Button" || (name in OuroComposed.COMPONENTS && name !in OuroComposed.INPUT_COMPONENTS)
        if (!drawn) problems += TreeProblem("$at/component", if (name.startsWith("App.")) "$name has no app part renderer." else "$name has no screen renderer.")
        node.children.forEachIndexed { i, child -> look(child, "$at/children/$i") }
    }
    look(tree as? ComposedNode ?: ComposedNode.fromJson(tree), "")
    return problems
}

private inline fun <reified T : Enum<T>> named(value: Any?, default: T): T =
    enumValues<T>().firstOrNull { it.name.equals(value as? String, ignoreCase = true) } ?: default
