package bot.ouro.ui.hx

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import bot.ouro.ui.actions.OuroPressOrigin
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroComposed
import bot.ouro.ui.hx.composed.OuroScreenRules
import bot.ouro.ui.hx.composed.ScreenCatalog
import bot.ouro.ui.hx.composed.ScreenPages
import bot.ouro.ui.hx.composed.TreeProblem
import bot.ouro.ui.hx.ouroTextStyle as TextStyle
import bot.ouro.ui.hx.tokens.OuroTokens
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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
    internal val answered = mutableStateMapOf<String, Int>()
    internal var focus by mutableStateOf<Focus?>(null)

    /** Tells the part with this id that something the person did there wasn't taken, so a field can put their words back. */
    fun refuse(id: String) {
        refused[id] = (refused[id] ?: 0) + 1
    }

    /**
     * Tells the part with this id that the app has answered something the person did there, so a page's spinner can stop.
     * [OuroScreen] does it by itself. A host that draws with [OuroScreenDrawing] calls this, or [refuse], for each event, once the
     * tree that answers it is on the screen.
     */
    fun answer(id: String) {
        answered[id] = (answered[id] ?: 0) + 1
    }

    /** Moves the focus to the button, or the part of your own that uses [OuroScreenPart.focus], with this id: once, as soon as it is on the screen. */
    fun focus(id: String) {
        focus = Focus(id)
    }

    internal val fields = mutableSetOf<CurrentFields>()

    /**
     * Sends the app what the person typed in a `Screen.TextField` and it doesn't have yet. The screen does this before its own
     * events and when the app goes to the back. Call it before you tell the app of anything else, such as the system's back or a link.
     */
    fun sendTyped() {
        fields.toList().forEach { it.now.sendAll() }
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
    /** Whether its page is visible. Guard a separate window of your own with this; the kit's modal controls do so themselves. */
    val inUse: Boolean,
    /** Draws the parts inside this one. */
    val children: @Composable () -> Unit,
    private val sending: (event: String, value: Map<String, Any?>?) -> Unit,
) {
    /** Tells the app what the person did, by an event in the part's declaration. */
    fun send(event: String, value: Map<String, Any?>? = null) = sending(event, value)
}

/**
 * Draws one of an app's own parts. It is drawn again when its props or a part inside it changed, and otherwise left as it
 * is, so read anything else that changes from Compose state.
 */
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
 * Events still waiting when the whole screen leaves are dropped, except what the person typed, which [onEvent] still gets.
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
            val lastWords = HashMap<String, Pair<String?, Any?>>()
        }
    }
    SideEffect {
        val before = held.lastGood
        if (incoming.problems.isEmpty() && before !== incoming) {
            held.lastGood = incoming
            // A field that comes back numbers its edits from the start again.
            held.lastWords.entries.removeAll { (id, last) -> OuroScreenRules.componentOf(incoming.raw, id) == last.first && OuroScreenRules.componentOf(before?.raw, id) != last.first }
        }
    }
    val tellProblems by rememberUpdatedState(onProblems)
    LaunchedEffect(incoming.problems) { tellProblems(incoming.problems) }

    val answer by rememberUpdatedState(onEvent)
    // Kept out of the channel: one that is stopped while it waits loses what it was just handed, and that could be what a person typed last.
    val waiting = remember { ConcurrentLinkedQueue<OuroScreenEvent>() }
    val more = remember { Channel<Unit>(Channel.CONFLATED) }
    val told by rememberUpdatedState(state)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        /** Gives the app [event] if it counts, and says whether it did. */
        suspend fun take(event: OuroScreenEvent): Boolean {
            val shown = held.lastGood ?: return false
            // What a person typed in a field that has gone still counts, once, checked against the tree that held it.
            val typed = OuroScreenRules.typed(shown.catalog, event.message, event.drawn)
            val field = OuroScreenRules.componentOf(event.drawn, event.id)
            val gone = typed && OuroScreenRules.componentOf(shown.raw, event.id) != field
            // It was sent again in case the app had lost it, and it hadn't.
            if (typed && !gone && OuroScreenRules.answered(shown.raw, event.message)) return false
            val again = gone && held.lastWords[event.id] == field to event.value
            if (again || OuroScreenRules.screenEventProblems(shown.catalog, if (gone) event.drawn else OuroScreenRules.screenEventTree(shown.raw, event.drawn, event.id), event.message, event.drawn).isNotEmpty()) {
                told.refuse(event.id)
                return false
            }
            if (typed) held.lastWords[event.id] = field to event.value
            // The screen may leave while the app saves the words.
            if (typed) withContext(NonCancellable) { answer(event) } else answer(event)
            return true
        }
        try {
            while (true) {
                val event = waiting.poll()
                if (event == null) {
                    more.receive()
                    continue
                }
                if (!take(event)) continue
                // The tree the app gave as its answer is on the screen by the next frame. In the back there are no frames, and the rest can't wait for one.
                do { val drawn = withTimeoutOrNull(FRAME_WAIT) { withFrameNanos {} } } while (drawn == null && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
                told.answer(event.id)
            }
        } catch (left: CancellationException) {
            withContext(NonCancellable) {
                while (true) {
                    val event = waiting.poll() ?: break
                    if (held.lastGood?.let { OuroScreenRules.typed(it.catalog, event.message, event.drawn) } == true) take(event)
                }
            }
            throw left
        }
    }

    val shown = if (incoming.problems.isEmpty()) incoming else held.lastGood ?: return
    OuroScreenDrawing(shown.raw!!, shown.parts, onEvent = { waiting += it; more.trySend(Unit) }, modifier, state, image, shown.catalog)
}

/** How long a tree has to reach the screen before the app is asked whether it is still in front, in milliseconds. */
private const val FRAME_WAIT = 250L

/**
 * [OuroScreen] without its checks, for a host that makes them itself: [tree] has passed `screenTreeProblems`, and [onEvent]
 * gets everything the person does, at once and in order. Check each with `screenEventProblems` when its turn comes, and tell
 * the [state] what became of it: [OuroScreenState.answer] or [OuroScreenState.refuse].
 *
 * With the [catalog] the tree was checked with, a new tree draws only the parts that say something new and those they sit
 * in; without it, all of the app's own. Either way, give it a new tree and never alter one it has.
 */
@Composable
fun OuroScreenDrawing(
    tree: Any,
    parts: Map<String, ScreenPartRenderer>,
    onEvent: (OuroScreenEvent) -> Unit,
    modifier: Modifier = Modifier,
    state: OuroScreenState = remember { OuroScreenState() },
    image: OuroComposedImage = { url, description, m -> OuroRemoteImage(url, description, m) },
    catalog: ScreenCatalog? = null,
) {
    val reduce = Ouro.look.reduceMotion
    val tell by rememberUpdatedState(onEvent)
    val fields = rememberSaveable(saver = CurrentFields.Saver) { CurrentFields(ScreenFields()) }
    val last = remember { object { var shown: ShownPages? = null } }
    /** The fade that is over. */
    var over by remember { mutableStateOf<ShownPages?>(null) }
    val shown = remember(tree, reduce, over) {
        // What was typed, and where the app asked for the focus, are read once and not followed.
        Snapshot.withoutReadObservation { last.shown.next(last.shown === over, tree, reduce, fields.now, state.focus) }
    }
    val fading = shown.pages.size > 1
    SideEffect {
        val before = last.shown?.current
        for (it in shown.pages) {
            it.page.inUse = it === shown.current
            it.page.fields.tell = { event -> tell(event) }
        }
        if (before != null && before.page !== shown.current.page) {
            before.page.inUse = false
            before.page.fields.standBack(shown.current.root)
        }
        fields.now = shown.current.page.fields
        fields.now.show(shown.current.root, shown.current.tree)
        last.shown = shown
    }
    DisposableEffect(state, fields) {
        state.fields += fields
        onDispose { state.fields -= fields }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(fields, lifecycle, state) {
        val stopping = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) state.sendTyped() }
        lifecycle.addObserver(stopping)
        onDispose { lifecycle.removeObserver(stopping) }
    }
    DisposableEffect(fields) { onDispose { fields.now.leaveAll() } }
    LaunchedEffect(shown.rules) {
        val at = shown.pages.indexOf(shown.current)
        if (!fading) {
            shown.current.page.alpha.snapTo(1f)
            return@LaunchedEffect
        }
        coroutineScope {
            for ((i, it) in shown.pages.withIndex()) if (i >= at) launch { it.page.alpha.animateTo(if (i == at) 1f else 0f, PageFade) }
        }
        over = last.shown
    }
    Box(if (fading) modifier.drawPages(shown.pages.map { it.page }) else modifier) {
        // By its id, which is the same once Android makes the screen again, so that what its parts saved is found.
        for (it in shown.pages) key(it.root.id) {
            val page = it.page
            val inUse = it === shown.current
            val context = remember(parts, state, image, catalog, page) { ScreenContext(it.tree, parts, state, image, catalog, page) { event -> tell(event) } }
            context.incoming = it.tree
            SideEffect {
                context.show(page.root, it.root, it.tree)
                page.root = it.root
            }
            page.layer = rememberGraphicsLayer()
            CompositionLocalProvider(LocalPageInUse provides (LocalPageInUse.current && inUse)) {
                Box(
                    Modifier
                        // The page in use gets what is pressed, also while another one is drawn over it.
                        .zIndex(if (fading && inUse) 1f else 0f)
                        .onPlaced { placed -> page.at = placed.positionInParent() }
                        .then(if (fading) Modifier.graphicsLayer {}.drawWithContent { page.layer?.record { this@drawWithContent.drawContent() } } else Modifier)
                        .then(if (inUse) Modifier else Modifier.standsBack(it.root.id))
                        .then(if (fading || it.root.component == "Screen.Page") Modifier.pressedOnlyInUse(page) else Modifier),
                ) {
                    ScreenNode(it.root, null, context, it.arrived)
                    ScreenQuestions(it.root, context)
                }
            }
        }
    }
}

/** One page for as long as it is drawn. Where pages don't fade, the next one takes its place in here. */
private class DrawnPage(val fields: ScreenFields, alpha: Float) {
    val alpha = Animatable(alpha)
    var layer: GraphicsLayer? = null
    var at = Offset.Zero
    var root: ComposedNode? = null

    /** Whether a person can use it: not once another page takes its place. */
    var inUse = true
}

/** What a page shows. Its title takes the focus once for each new [arrived]. */
private class ShownPage(val page: DrawnPage, val root: ComposedNode, val tree: Any, val arrived: PageArrival?)

/** The [pages] that are drawn, from the back to the front, as core's [rules] say. */
private class ShownPages(val rules: ScreenPages, val pages: List<ShownPage>, val current: ShownPage)

/** What is drawn once [tree] is the newest, after this, whose fade is [over] or not. [typed] is what was typed before Android made the screen again, and [focus] is where the app asked for the focus. */
private fun ShownPages?.next(over: Boolean, tree: Any, reduce: Boolean, typed: ScreenFields, focus: OuroScreenState.Focus?): ShownPages {
    val new = tree as? ComposedNode ?: ComposedNode.fromJson(tree)
    if (this == null) {
        val first = ShownPage(DrawnPage(typed, 1f), new, tree, null)
        return ShownPages(OuroScreenRules.screenPages(null, new, reduce), listOf(first), first)
    }
    val rules = OuroScreenRules.screenPages(if (over) ScreenPages(listOf(this.rules.current), this.rules.current) else this.rules, new, reduce)
    val same = new.id == current.root.id
    val there = if (same) current else pages.firstOrNull { it.root.id == new.id }
    val page = there?.page ?: if (rules.pages.size == 1) current.page else DrawnPage(ScreenFields(), 0f)
    val root = keeping(there?.root ?: page.root, new)
    if (page !== current.page) page.fields.goOnFrom(current.page.fields, root)
    val arrived = if (same) current.arrived else if (root.props["fadesIn"] == true && (focus == null || !root.holds(focus.id))) PageArrival() else null
    val now = ShownPage(page, root, tree, arrived)
    return ShownPages(rules, rules.pages.map { id -> if (id == new.id) now else pages.first { it.root.id == id } }, now)
}

private fun ComposedNode.holds(id: String): Boolean = this.id == id || children.any { it.holds(id) }

/** One time and one curve for every app. */
private val PageFade = tween<Float>(OuroTokens.Duration.slow, easing = OuroTokens.Ease.out)

/**
 * Draws [pages] over one another in their own order, whichever of them gets the presses. The one at the back is always full, so
 * that what is behind the pages never shows through.
 */
private fun Modifier.drawPages(pages: List<DrawnPage>) = drawWithContent {
    // Each page draws into its layer here, and nothing on the screen.
    drawContent()
    for ((i, page) in pages.withIndex()) page.layer?.let {
        it.alpha = if (i == 0) 1f else page.alpha.value
        translate(page.at.x, page.at.y) { drawLayer(it) }
    }
}

/** A page that is only still drawn: a screen reader and the keyboard act as if it had gone. Its tag is for tests. */
private fun Modifier.standsBack(id: String) = clearAndSetSemantics { testTag = "screen.fading.$id" }
    .focusProperties {
        canFocus = false
        onEnter = { cancelFocusChange() }
    }
    .focusGroup()

/** Takes every press from a [page] that isn't in use, also one under way, and keeps those on one that is from the pages behind it. */
private fun Modifier.pressedOnlyInUse(page: DrawnPage) = pointerInput(page) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (!page.inUse) event.changes.forEach { it.consume() }
        }
    }
}

/** [new], in which each node that says what it said in [old] is that very node, so Compose skips it. */
private fun keeping(old: ComposedNode?, new: ComposedNode): ComposedNode {
    if (old == null) return new
    val byId by lazy(LazyThreadSafetyMode.NONE) { old.children.associateBy { it.id } }
    val children = new.children.mapIndexed { i, child -> keeping(old.children.getOrNull(i)?.takeIf { it.id == child.id } ?: byId[child.id], child) }
    val same = children.size == old.children.size && children.indices.all { children[it] === old.children[it] }
    return if (same && old.id == new.id && old.component == new.component && old.props == new.props) old else new.copy(children = children)
}

/** One for as long as the screen is up: a new one would draw every part again. */
private class ScreenContext(
    /** The tree on the screen. */
    var drawn: Any,
    val parts: Map<String, ScreenPartRenderer>,
    val state: OuroScreenState,
    val image: OuroComposedImage,
    val catalog: ScreenCatalog?,
    private val page: DrawnPage,
    private val tell: (OuroScreenEvent) -> Unit,
) {
    val fields: ScreenFields get() = page.fields
    val inUse: Boolean get() = page.inUse
    var incoming: Any = drawn
    fun relay(event: OuroScreenEvent) = tell(event)

    /** The app's own parts on the screen. */
    val showing = mutableSetOf<Showing>()

    /** Puts [tree] on the screen. A part it no longer holds, or whose exact part it changes, keeps the tree that was there. */
    fun show(old: ComposedNode?, new: ComposedNode, tree: Any) {
        if (old !== new) {
            val exactOf = IdentityHashMap<ComposedNode, ComposedNode?>()
            fun note(node: ComposedNode, within: ComposedNode?) {
                val exact = exactFor(node, within)
                exactOf[node] = exact
                for (child in node.children) note(child, exact)
            }
            note(new, null)
            // The parts this tree drew are here already, and match it.
            for (part in showing) if (!exactOf.containsKey(part.node) || exactOf[part.node] !== part.exact) part.end(drawn)
        }
        drawn = tree
    }

    /**
     * The outermost exact part [node] is in, or is, given the one it is [within]: what a person does counts only while that
     * one says what they saw. Without a catalog, any part may be exact.
     */
    fun exactFor(node: ComposedNode, within: ComposedNode?): ComposedNode? =
        within ?: node.takeIf { catalog == null || it.props["exact"] == true || catalog.components[it.component]?.raw?.get("exact") == true }

    /** Tells the app what the person did, after what they typed. From a page that another has taken the place of, only what they typed counts. */
    fun send(id: String, event: String, value: Map<String, Any?>?, origin: OuroPressOrigin?, drawn: Any = this.drawn) {
        val message = buildMap<String, Any?> {
            put("id", id)
            put("event", event)
            if (!value.isNullOrEmpty()) put("value", value)
            if (origin != null) put("origin", origin.wire)
        }
        if (!page.inUse && !(if (catalog == null) event == "change" && value?.get("edit") is Number else OuroScreenRules.typed(catalog, message, drawn))) return
        fields.sendAll()
        tell(OuroScreenEvent(message, drawn))
    }
}

/**
 * The newest tree that showed a part, and the exact part it sits in, as they are. What a part sends later, such as when it
 * goes or after a wait, is about the tree the person saw.
 */
private class Showing(val node: ComposedNode, val exact: ComposedNode?, private val ctx: ScreenContext) : RememberObserver {
    private var last: Any? = null
    val tree: Any get() = last ?: ctx.drawn

    fun end(tree: Any) {
        if (last == null) last = tree
    }

    override fun onRemembered() {
        ctx.showing += this
    }

    override fun onAbandoned() = Unit

    override fun onForgotten() {
        end(ctx.drawn)
        ctx.showing -= this
    }
}

@Composable
private fun ScreenNode(node: ComposedNode, within: ComposedNode?, ctx: ScreenContext, arrived: PageArrival? = null, centered: Boolean = false) {
    // It takes no gap either, so nothing may be there. A question opens from ScreenQuestions.
    if (node.holdsNothing()) return
    val props = node.props
    // When it changes, everything in it is drawn again, so that a press from before keeps the tree it was made on.
    val exact = ctx.exactFor(node, within)
    val drawn: @Composable () -> Unit = { for (child in node.children) key(child.id) { ScreenNode(child, exact, ctx, centered = node.component == "Screen.Centered") } }
    val column = LocalPageColumn.current
    // A page's column goes on through the vertical stacks and the centred groups in it, and nothing else in it reaches the page's sides.
    val children: @Composable () -> Unit = if (column == null || node.component == "Screen.Centered" || node.component == "Stack" && props["direction"] != "horizontal") drawn else ({ CompositionLocalProvider(LocalPageColumn provides null, content = drawn) })
    val own = ctx.parts[node.component]
    when {
        own != null -> {
            val showing = remember(node, exact, ctx) { Showing(node, exact, ctx) }
            // Derived, so that a refusal elsewhere doesn't draw this part again.
            val refused by remember(node.id, ctx) { derivedStateOf { ctx.state.refused[node.id] ?: 0 } }
            val part = OuroScreenPart(node.id, props, refused, focusFor(node.id, ctx.state), LocalPageInUse.current, children) { event, value ->
                ctx.send(node.id, event, value, OuroPress.origin, showing.tree)
            }
            // A button of the app's own is named by the words in it, so the part decides how they are read.
            CompositionLocalProvider(LocalInRow provides false, LocalPageColumn provides null) {
                // A part with others in it is kept in place by those.
                if (LocalPageRows.current != null) Box(if (node.children.isEmpty()) Modifier.pageRow(node.id) else Modifier, propagateMinConstraints = true) { part.own() } else part.own()
            }
        }
        node.component == "Screen.Page" -> ScreenPage(node, exact, ctx, arrived)
        node.component == "Screen.TabView" -> ScreenTabView(node, ctx)
        node.component == "Screen.TextField" -> ScreenTextField(node, ctx)
        node.component == "Screen.Centered" -> OuroCentered(Modifier.testTag("screen.${node.id}"), gap = GAPS[props["gap"]] ?: 16.dp, content = children)
        node.component == "Screen.Item" -> ScreenItem(node, exact, ctx)
        node.component == "Screen.ReactionRing" -> {
            val middle = node.children.firstOrNull { it.id == props["centre"] }
            val reactions = node.children.filter { it !== middle }
            OuroReactionRing(
                label = props["@label"] as? String ?: props["label"] as String,
                reactions = reactions.map { r ->
                    OuroRingReaction(r.id, r.props["@label"] as? String ?: r.props["label"] as String, r.props["emoji"] as String, r.props["mine"] == true, r.props["disabled"] == true, r.props["picture"] as? String, r.props["paper"] as? String)
                },
                onReact = { id -> ctx.send(id, "press", null, OuroPress.origin ?: OuroPressOrigin.Pointer) },
                modifier = Modifier.pageRow(node.id).testTag("screen.${node.id}").focusRequester(focusFor(node.id, ctx.state)),
                closeLabel = props["closeLabel"] as? String ?: "Close",
                open = props["open"] == true,
                disabled = props["disabled"] == true,
                // It opens over the page, so it isn't a row of it.
                centre = middle?.let { { CompositionLocalProvider(LocalPageRows provides null, LocalPageColumn provides null) { ScreenNode(it, exact, ctx) } } },
            )
        }
        node.component == "Screen.Picture" -> ScreenPicture(node, Modifier.pageRow(node.id))
        node.component == "Screen.Reaction" -> OuroReaction(
            props["@label"] as? String ?: props["label"] as String, props["emoji"] as String,
            { ctx.send(node.id, "press", null, OuroPress.origin ?: OuroPressOrigin.Pointer) },
            Modifier.testTag("screen.${node.id}").focusRequester(focusFor(node.id, ctx.state)),
            mine = props["mine"] == true, disabled = props["disabled"] == true, picture = props["picture"] as? String, paper = props["paper"] as? String,
        )
        node.component == "Screen.Button" -> OuroButton(
            props["label"] as String,
            onPress = { ctx.send(node.id, "press", null, OuroPress.origin ?: OuroPressOrigin.Pointer) },
            Modifier
                .pageRow(node.id)
                .testTag("screen.${node.id}")
                .focusRequester(focusFor(node.id, ctx.state))
                .then((props["@label"] as? String)?.let { label -> Modifier.semantics { contentDescription = label } } ?: Modifier),
            tone = named(props["tone"], OuroTone.Primary),
            variant = named(props["variant"], OuroVariant.Solid),
            size = named(props["size"], OuroSize.Md),
            enabled = props["disabled"] != true,
            busy = props["busy"] == true,
        )
        else -> ComposedPart(
            node,
            (if (node.children.isEmpty()) Modifier.pageRow(node.id) else Modifier)
                .testTag("screen.${node.id}")
                .then(if (node.component == "Heading") Modifier.focusOnArrival(LocalArrival.current?.takeIf { it.id == node.id }?.arrived) else Modifier)
                .then(if (column != null && node.component == "Card" || centered && node.component !in OWN_WIDTH) Modifier.fillMaxWidth() else Modifier)
                .then(if (LocalInRow.current && node.component in SAYS) OwnStop else Modifier),
            ctx.image, centered, children,
        )
    }
}

/** `Screen.TextField`: shows typing at once, and tells the app of it after a pause. */
@Composable
private fun ScreenTextField(node: ComposedNode, ctx: ScreenContext) {
    val props = node.props
    val field = remember(ctx.fields) { ctx.fields.of(node) }
    val typed = field.value
    val shown = field.shownWith(node)
    val type = named(props["type"], OuroTextFieldType.Text)
    SideEffect {
        // Not over what the keyboard has done since.
        if (shown != typed && field.value == typed) field.show(shown)
        field.secret = type == OuroTextFieldType.Password
    }
    val context = LocalContext.current
    LaunchedEffect(field, field.edit, shown.composition == null) {
        if (field.sent == field.edit) return@LaunchedEffect
        delay(TYPING_PAUSE)
        if (field.sent != field.edit && !field.isHalfComposed(context)) ctx.fields.send(field)
    }
    val focus = focusFor(node.id, ctx.state)
    // The tree put it somewhere else, which draws it anew, while the person was typing in it.
    val moved = remember { field.focused }
    LaunchedEffect(Unit) { if (moved) runCatching { focus.requestFocus() } }
    TextFieldControl(
        label = props["label"] as String,
        value = shown.text,
        onValueChange = { if (ctx.inUse) field.type(TextFieldValue(it, TextRange(it.length))) },
        modifier = Modifier.pageRow(node.id).testTag("screen.${node.id}").focusRequester(focus).onFocusChanged { field.focus(it.hasFocus) },
        description = (props["description"] as? String)?.ifEmpty { null },
        error = (props["error"] as? String)?.ifEmpty { null },
        placeholder = props["placeholder"] as? String,
        type = type,
        required = props["required"] == true,
        hideLabel = props["hideLabel"] == true,
        enabled = props["disabled"] != true,
        onSubmit = { ctx.send(node.id, "submit", null, null) },
        variant = named(props["variant"], OuroTextFieldVariant.Outline),
        size = named(props["size"], OuroTextFieldSize.Md),
        clearable = props["clearable"] == true,
        spoken = props["@label"] as? String ?: props["label"] as String,
        typed = shown,
        onTyped = { if (ctx.inUse) field.type(it) },
    )
}

/** Whether this is drawn inside a row, where words with no node of their own would be read as one. */
private val LocalInRow = staticCompositionLocalOf { false }
private val SAYS = setOf("Text", "Heading", "Badge", "Image")
/** What is as wide as its words in a centred group. The rest fills it, so that what it holds starts where it would anywhere else. */
private val OWN_WIDTH = setOf("Text", "Heading", "Badge")
private val OwnStop = Modifier.semantics(mergeDescendants = true) {}

/** That the heading [id] takes the focus for [arrived], on a page with no bar. */
private class HeadingArrival(val id: String, val arrived: PageArrival)
private val LocalArrival = compositionLocalOf<HeadingArrival?> { null }

private fun ComposedNode.levelOne(): ComposedNode? =
    if (component == "Heading" && (props["level"] as? Number)?.toDouble() == 1.0) this else children.firstNotNullOfOrNull { it.levelOne() }

/** What takes no space where it is: a question, which opens over the screen, and a centred group with nothing else in it. */
private fun ComposedNode.holdsNothing(): Boolean = component == QUESTION || component == "Screen.Centered" && children.all { it.holdsNothing() }

private const val QUESTION = "Screen.ConfirmDialog"

/** A question, the outermost exact part it is in, and the ids of what else covers the screen and comes before it. */
private class Question(val node: ComposedNode, val exact: ComposedNode?, val over: Set<String>)

/** The questions to open. The last cover in a tree is the top one, so a question waits while one of the app's own comes after it. */
private fun questionsIn(root: ComposedNode, ctx: ScreenContext): List<Question> {
    val found = mutableListOf<Question>()
    val covers = mutableSetOf<String>()
    fun look(node: ComposedNode, within: ComposedNode?) {
        // Each tab's page opens its own.
        if (node.component == "Screen.TabView") return
        val exact = ctx.exactFor(node, within)
        if (node.component == QUESTION) {
            found += Question(node, exact, covers.toSet())
            covers += node.id
        } else if (ctx.catalog?.components?.get(node.component)?.raw?.get("covers") == true) {
            // One that waits hasn't a window yet, so those after it must open again once it does.
            covers -= found.map { it.node.id }.toSet()
            found.clear()
            covers += node.id
        }
        for (child in node.children) look(child, exact)
    }
    look(root, null)
    return found
}

/** The questions anywhere in [root], each in a window over the screen. They open from here, so that none takes space where it is in the tree. */
@Composable
private fun ScreenQuestions(root: ComposedNode, ctx: ScreenContext) {
    val questions = remember(root, ctx) { questionsIn(root, ctx) }
    for (question in questions) key(question.node.id) { ScreenQuestion(question, ctx) }
}

@Composable
private fun ScreenQuestion(question: Question, ctx: ScreenContext) {
    val node = question.node
    val props = node.props
    // What is in a window is drawn after the screen behind it, so a press can still be about the tree before.
    val showing = remember(node, question.exact, ctx) { Showing(node, question.exact, ctx) }
    val window = remember { object { var over = question.over; var number = 0 } }
    // Android puts a new window on top, so this one opens again when something has come before it in the tree.
    if (!window.over.containsAll(question.over)) window.number++
    window.over = question.over
    key(window.number) {
        OuroConfirmWindow(
            onConfirm = { ctx.send(node.id, "confirm", null, OuroPress.origin ?: OuroPressOrigin.Pointer, showing.tree) },
            // Nothing says how somebody went back.
            onClose = { ctx.send(node.id, "close", null, OuroPress.origin, showing.tree) },
            title = props["title"] as String,
            confirmLabel = props["confirmLabel"] as String,
            modifier = Modifier.testTag("screen.${node.id}"),
            description = (props["description"] as? String)?.ifEmpty { null },
            cancelLabel = props["cancelLabel"] as? String ?: "Cancel",
            tone = named(props["tone"], OuroTone.Primary),
            busy = props["busy"] == true,
            spoken = props["@label"] as? String,
        )
    }
}

private fun ComposedNode.find(id: String): ComposedNode? = if (this.id == id) this else children.firstNotNullOfOrNull { it.find(id) }

/** `Screen.Page`. Its spinner turns until the app has answered, whatever the answer was. */
@Composable
private fun ScreenPage(node: ComposedNode, exact: ComposedNode?, ctx: ScreenContext, arrived: PageArrival?) {
    val props = node.props
    val below = (props["footer"] as? List<*>).orEmpty()
    val footer = below.mapNotNull { id -> node.children.firstOrNull { it.id == id } }
    val kids: @Composable (List<ComposedNode>) -> Unit = { nodes -> for (child in nodes) key(child.id) { ScreenNode(child, exact, ctx) } }
    // Only as the page comes: a heading that a later tree brings doesn't take the focus.
    val heading = remember(arrived) { if (arrived != null && props["hideTitle"] == true) node.levelOne() else null }
    val arrival = remember(arrived) { if (arrived != null && heading != null) HeadingArrival(heading.id, arrived) else null }
    OuroPageDrawing(
        props["title"] as String,
        spoken = props["@label"] as? String,
        Modifier.testTag("screen.${node.id}"),
        fill = props["fill"] as? String,
        layout = named(props["layout"], OuroPageLayout.Inset),
        onRefresh = if (props["refreshable"] != true) null else ({
            val answers = { (ctx.state.answered[node.id] ?: 0) + (ctx.state.refused[node.id] ?: 0) }
            val before = answers()
            ctx.send(node.id, "refresh", null, OuroPress.origin ?: OuroPressOrigin.Pointer)
            snapshotFlow(answers).first { it != before }
        }),
        refreshing = props["refreshing"] == true,
        refreshLabel = props["refreshLabel"] as? String ?: "Refresh",
        refreshingLabel = props["refreshingLabel"] as? String ?: "Refreshing",
        hideTitle = props["hideTitle"] == true,
        footer = if (footer.isEmpty()) null else ({ kids(footer) }),
        arrived = arrived,
        headed = heading?.let { node.find(it.id) }?.props?.get("text") as? String,
        content = { CompositionLocalProvider(LocalArrival provides arrival) { kids(node.children.filter { it.id !in below }) } },
    )
}

private class RetainedTab(val root: ComposedNode, val tree: Any)

/** A tab keeps its page and the tree that last supplied it, even while that page is left out of later trees. */
@Composable
private fun ScreenTabView(node: ComposedNode, ctx: ScreenContext) {
    val tabs = node.children
    val answered = (ctx.state.answered[node.id] ?: 0) + (ctx.state.refused[node.id] ?: 0)
    var issued by remember(node.id) { mutableIntStateOf(answered) }
    var chosen by rememberSaveable(node.id) { mutableStateOf(node.props["current"] as String) }
    val current = if (issued > answered && tabs.any { it.id == chosen }) chosen else node.props["current"] as String
    val cache = remember(node.id) { object { var pages = emptyMap<String, RetainedTab>() } }
    val retained = remember(node, ctx.incoming) {
        tabs.mapNotNull { tab ->
            val page = tab.children.firstOrNull()
            val kept = if (page == null) cache.pages[tab.id] else RetainedTab(keeping(cache.pages[tab.id]?.root, page), ctx.incoming)
            kept?.let { tab.id to it }
        }.toMap()
    }
    SideEffect { cache.pages = retained }
    val tops = remember(node.id) { mutableMapOf<String, TabPageTop>() }
    val select: (String, OuroPressOrigin) -> Unit = { id, origin ->
        val visible = if (issued > answered && tabs.any { it.id == chosen }) chosen else current
        if (id == visible) tops.getOrPut(id) { TabPageTop() }.asked++
        else {
            ctx.state.sendTyped()
            chosen = id
            issued++
            ctx.send(node.id, "select", mapOf("tab" to id), origin)
        }
    }
    OuroTabView(
        tabs.map { NativeTab(it.id, it.props["label"] as String, it.props["icon"] as? String ?: "list", it.props["@label"] as? String) },
        current, (node.props["@label"] ?: node.props["label"]) as String, select,
    ) {
        for (tab in tabs) key(tab.id) {
            val kept = retained[tab.id]
            if (kept != null) {
                val fields = rememberSaveable(saver = CurrentFields.Saver) { CurrentFields(ScreenFields()) }
                val page = remember { DrawnPage(fields.now, 1f) }
                val context = remember(ctx, page) { ScreenContext(kept.tree, ctx.parts, ctx.state, ctx.image, ctx.catalog, page, ctx::relay) }
                context.incoming = kept.tree
                val inUse = current == tab.id && LocalPageInUse.current
                val top = remember { tops.getOrPut(tab.id) { TabPageTop() } }
                SideEffect {
                    if (page.inUse && !inUse) page.fields.standBack(retained[current]?.root ?: node.copy(children = emptyList()))
                    page.inUse = inUse
                    context.show(page.root, kept.root, kept.tree)
                    page.root = kept.root
                    page.fields.tell = ctx::relay
                    page.fields.show(kept.root, kept.tree)
                }
                DisposableEffect(ctx.state, fields) {
                    ctx.state.fields += fields
                    onDispose { page.fields.leaveAll(); ctx.state.fields -= fields }
                }
                CompositionLocalProvider(LocalPageInUse provides inUse, LocalTabPageTop provides top) {
                    Box(
                        Modifier.fillMaxSize()
                            .then(if (inUse) Modifier else Modifier.standsBack(kept.root.id))
                            .pressedOnlyInUse(page)
                            .layout { measurable, constraints ->
                                val placeable = measurable.measure(constraints)
                                layout(placeable.width, placeable.height) { if (inUse) placeable.placeRelative(0, 0) }
                            },
                        propagateMinConstraints = true,
                    ) {
                        ScreenNode(kept.root, null, context)
                        ScreenQuestions(kept.root, context)
                    }
                }
            }
        }
        if (retained[current] == null) EmptyTab(current, node.props["loadingLabel"] as? String ?: "Loading")
    }
}

@Composable
private fun EmptyTab(id: String, label: String) {
    var loading by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) { delay(1000); loading = true }
    val c = Ouro.look.colors
    Box(Modifier.fillMaxSize().background(c.background), contentAlignment = Alignment.Center) {
        if (loading) Box(Modifier.size(40.dp).semantics { contentDescription = label; liveRegion = LiveRegionMode.Polite }) {
            OuroSpinner(OuroColor.readable(c.primary, c.background, 3.0))
        }
    }
}

/** `Screen.Item`: `media` and `actions` name the children that go there, and the rest are its content. */
@Composable
private fun ScreenItem(node: ComposedNode, exact: ComposedNode?, ctx: ScreenContext) {
    val props = node.props
    val title = props["title"] as String
    val description = props["description"] as? String
    val media = node.children.firstOrNull { it.id == props["media"] && !it.holdsNothing() }
    val after = (props["actions"] as? List<*>).orEmpty()
    val actions = after.mapNotNull { id -> node.children.firstOrNull { it.id == id && !it.holdsNothing() } }
    val content = node.children.filter { it !== media && it.id !in after && !it.holdsNothing() }
    val mediaSize = named(props["mediaSize"], OuroMediaSize.Sm)
    val kids: @Composable (List<ComposedNode>) -> Unit = { nodes ->
        CompositionLocalProvider(LocalInRow provides true, LocalPageColumn provides null) { for (child in nodes) key(child.id) { ScreenNode(child, exact, ctx) } }
    }
    OuroItem(
        title,
        Modifier
            .pageRow(node.id)
            .testTag("screen.${node.id}")
            .focusRequester(focusFor(node.id, ctx.state))
            .then((props["@label"] as? String)?.let { label -> Modifier.semantics { contentDescription = listOfNotNull(label, description).joinToString(", ") } } ?: Modifier),
        description = description,
        variant = named(props["variant"], OuroFrame.Plain),
        size = named(props["size"], OuroDensity.Md),
        mediaSize = mediaSize,
        fill = props["fill"] as? String,
        media = media?.let { { ScreenItemMedia(it, mediaSize, ctx.image) { kids(listOf(it)) } } },
        actions = actions.takeIf { it.isNotEmpty() }?.let {
            { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) { kids(it) } }
        },
        onPress = if (props["pressable"] == true) ({ ctx.send(node.id, "press", null, OuroPress.origin ?: OuroPressOrigin.Pointer) }) else null,
        content = content.takeIf { it.isNotEmpty() }?.let { { kids(it) } },
    )
}

/** What goes before a row's words: an emoji takes the tile's size and a picture fills its place, where in a stack each has its own. */
@Composable
private fun ScreenItemMedia(node: ComposedNode, size: OuroMediaSize, image: OuroComposedImage, drawn: @Composable () -> Unit) = when {
    node.component == "Text" && size == OuroMediaSize.Icon -> BasicText(node.props["text"] as String, Modifier.testTag("screen.${node.id}"), style = TextStyle(color = LocalOuroContentColor.current, fontSize = 20.sp, lineHeight = 24.sp))
    node.component == "Image" -> image(node.props["url"] as String, (node.props["@label"] ?: node.props["description"]) as String, Modifier.testTag("screen.${node.id}").then(OwnStop).fillMaxSize())
    node.component == "Screen.Picture" && size != OuroMediaSize.Icon -> ScreenPicture(node, Modifier.fillMaxSize(), inRow = true)
    else -> drawn()
}

@Composable
private fun ScreenPicture(node: ComposedNode, modifier: Modifier, inRow: Boolean = LocalInRow.current) {
    val props = node.props
    OuroPicture(
        props["@label"] as? String ?: props["label"] as String, props["file"] as String, props["emoji"] as String,
        modifier.testTag("screen.${node.id}").then(if (inRow) OwnStop else Modifier), props["paper"] as? String,
    )
}

/** What takes the focus in the part with this id, once the app has asked for it to go there. */
@Composable
private fun focusFor(id: String, state: OuroScreenState): FocusRequester {
    val requester = remember { FocusRequester() }
    val inUse = LocalPageInUse.current
    val asked by remember(id, state, inUse) { derivedStateOf { state.focus?.takeIf { inUse && it.id == id } } }
    val mode = LocalInputModeManager.current
    val context = LocalContext.current
    LaunchedEffect(asked) {
        val now = asked ?: return@LaunchedEffect
        withFrameNanos {}
        // A button takes no focus while the screen is being touched, and a screen reader's own focus follows this one.
        if (context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true) mode.requestInputMode(InputMode.Keyboard)
        runCatching { requester.requestFocus() }
        if (state.focus === now) state.focus = null
    }
    return requester
}

/** The parts in a checked tree that nothing here draws. */
private fun undrawable(tree: Any?, parts: Map<String, ScreenPartRenderer>): List<TreeProblem> {
    val problems = mutableListOf<TreeProblem>()
    fun look(node: ComposedNode, at: String) {
        val name = node.component
        val drawn = name in parts || name in setOf("Screen.Button", "Screen.TextField", "Screen.Item", "Screen.Centered", QUESTION, "Screen.Picture", "Screen.Reaction", "Screen.ReactionRing", "Screen.Page", "Screen.TabView", "Screen.Tab") || (name in OuroComposed.COMPONENTS && name !in OuroComposed.INPUT_COMPONENTS)
        if (!drawn) problems += TreeProblem("$at/component", if (name.startsWith("App.")) "$name has no app part renderer." else "$name has no screen renderer.")
        node.children.forEachIndexed { i, child -> look(child, "$at/children/$i") }
    }
    look(tree as? ComposedNode ?: ComposedNode.fromJson(tree), "")
    return problems
}

private inline fun <reified T : Enum<T>> named(value: Any?, default: T): T =
    enumValues<T>().firstOrNull { it.name.equals(value as? String, ignoreCase = true) } ?: default
