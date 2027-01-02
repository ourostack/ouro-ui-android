// What Dialog, Sheet and ConfirmDialog share: the panel (pane title, heading, description, Close, content, footer), the
// modal window that holds it, and the entrance. Nothing here is public; the three components are.
package bot.ouro.ui.hx

import android.app.Dialog as AndroidDialog
import android.view.KeyEvent as AndroidKeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import bot.ouro.ui.hx.ouroTextStyle as TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import bot.ouro.ui.actions.OuroPressOrigin
import bot.ouro.ui.hx.tokens.OuroTokens
import kotlinx.coroutines.delay

/** Why a Dialog or a Sheet closed: core's `close` event, with its reason. */
enum class OuroCloseReason { CloseButton, OutsidePress, Escape, Drag }

/** An edge a Sheet comes from. */
enum class OuroSide { Top, Bottom, Left, Right }

/**
 * The panel every overlay draws: its words, a Close button when [closeLabel] is set, its [content] and its [footer]. Close
 * is drawn beside the words (under them in large text) and comes last for the keyboard and TalkBack, as in core's specs.
 * As it opens in its own window, TalkBack says the title and then the description. [onDismiss] is TalkBack's own dismiss,
 * which means what Escape does: "never mind", not a press on Close. [spoken] is what a screen reader says for the title.
 */
@Composable
internal fun OuroPanel(
    kind: String,
    modifier: Modifier,
    title: String,
    hideTitle: Boolean,
    description: String?,
    closeLabel: String?,
    onClose: () -> Unit,
    onDismiss: () -> Unit,
    surface: Color,
    scroll: ScrollState? = null,
    footer: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null,
    spoken: String? = null,
) {
    val look = Ouro.look
    val c = look.colors
    val titleColor = OuroColor.readable(c.popoverForeground, surface, look.textContrast)
    val descriptionColor = OuroColor.readable(c.mutedForeground, surface, look.textContrast)
    val large = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
    val pressScale = if (look.reduceMotion) 1f else OuroTokens.Press.scale
    val control = when (kind) { "dialog" -> "OuroDialog"; "sheet" -> "OuroSheet"; else -> "OuroConfirmDialog" }
    OuroNamed(control, title)
    if (closeLabel != null) OuroNamed(control, closeLabel, "closeLabel")
    if (description != null) SaysOnOpen(description)
    CompositionLocalProvider(LocalOuroSurface provides surface, LocalOuroContentColor provides titleColor, LocalPageColumn provides null) {
        val words: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!hideTitle) BasicText(title, Modifier.semantics { heading(); if (spoken != null) contentDescription = spoken }, style = TextStyle(color = titleColor, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold))
                if (description != null) BasicText(description, style = TextStyle(color = descriptionColor, fontSize = 14.sp, lineHeight = 20.sp))
            }
        }
        val body: @Composable () -> Unit = {
            if (content != null || footer != null) Column(verticalArrangement = Arrangement.spacedBy(PanelGap)) {
                content?.invoke()
                if (footer != null) {
                    if (large) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { footer() }
                    else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) { footer() }
                }
            }
        }
        val close: @Composable () -> Unit = {
            if (closeLabel != null) OuroButton(closeLabel, onPress = onClose, modifier = Modifier.semantics { traversalIndex = 1f }.testTag("$kind.close"), tone = OuroTone.Secondary, variant = OuroVariant.Plain, size = OuroSize.Sm)
        }
        Layout(
            contents = listOf(words, body, close),
            modifier = modifier
                .semantics {
                    isTraversalGroup = true
                    paneTitle = spoken ?: title
                    dismiss(closeLabel) { OuroPress.by(OuroPressOrigin.AssistiveTechnology, onDismiss); true }
                    ouroReport = report(
                        "kind" to kind,
                        "title" to OuroColor.hex(titleColor),
                        "description" to OuroColor.hex(descriptionColor),
                        "surface" to OuroColor.hex(surface),
                        "hideTitle" to hideTitle,
                        "pressScale" to pressScale,
                    )
                }
                .then(if (scroll != null) Modifier.verticalScroll(scroll) else Modifier),
        ) { (words, body, close), constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val gap = PanelGap.roundToPx()
            val shut = close.firstOrNull()?.measure(loose)
            // Placed in the order the keyboard follows: the words, the body, then Close, wherever it is drawn.
            val beside = shut != null && !large
            val said = words.first().measure(if (beside) loose.offset(horizontal = -(shut!!.width + PanelBeside.roundToPx())) else loose)
            val under = if (shut != null && !beside) said.height + gap + shut.height else maxOf(said.height, shut?.height ?: 0)
            val rest = body.firstOrNull()?.measure(loose.offset(vertical = -(under + gap)))
            val width = if (beside && constraints.hasBoundedWidth) constraints.maxWidth else constraints.constrainWidth(maxOf(said.width + if (beside) shut!!.width + PanelBeside.roundToPx() else 0, rest?.width ?: 0, shut?.width ?: 0))
            val height = constraints.constrainHeight(under + if (rest != null) gap + rest.height else 0)
            layout(width, height) {
                said.placeRelative(0, 0)
                rest?.placeRelative(0, under + gap)
                shut?.placeRelative(if (beside) width - shut.width else 0, if (beside) 0 else said.height + gap)
            }
        }
    }
}

/**
 * Has TalkBack say the description of a panel in its own window once, after its title, when the panel opens. TalkBack says
 * the title and then goes to the first thing under it, the description, by itself. But when a text box in the panel takes
 * focus it goes there instead, and a person would type without hearing what the panel asks, so only then the description
 * is announced. That waits until TalkBack has gone there, which it does after it says the title: how long it holds a
 * title back varies, so after a fixed wait the description could come first.
 */
@Suppress("DEPRECATION") // Android 16 asks for a pane title or a live region instead; neither says a new panel's description.
@Composable
private fun SaysOnOpen(words: String) {
    val view = LocalView.current
    if (view.parent !is DialogWindowProvider) return
    LaunchedEffect(Unit) {
        if (view.context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true) return@LaunchedEffect
        val landed = { view.accessibilityNodeProvider?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) }
        while (landed() == null) delay(50)
        // The class Compose gives every text box, a read-only one too.
        if (landed()?.className == "android.widget.EditText") view.announceForAccessibility(words)
    }
}

private val PanelGap = 16.dp
private val PanelBeside = 12.dp

/** 0 to 1 as an overlay arrives; already 1 when motion is reduced, so nothing slides, scales or fades. */
@Composable
internal fun rememberEnter(): Float {
    val reduce = Ouro.look.reduceMotion
    val t = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(reduce) { if (reduce) t.snapTo(1f) else t.animateTo(1f, tween(OuroTokens.Duration.slow)) }
    return t.value
}

/**
 * A modal window over the app: a scrim that an outside press reaches ([onOutside], null to ignore it), back and Escape
 * calling [onEscape], and [content] placed at [alignment]. The panel consumes its own presses so only the scrim is outside.
 * From the keyboard, focus moves to the first control inside, stays inside, and goes back when the window closes.
 */
@Composable
internal fun OuroModalWindow(onEscape: () -> Unit, onOutside: (() -> Unit)?, alignment: Alignment, content: @Composable (enter: Float) -> Unit) {
    if (!LocalPageInUse.current) return
    OuroFocusReturn()
    val keyboard = !LocalView.current.isInTouchMode
    Dialog(
        onDismissRequest = onEscape,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.setDimAmount(0f) }
        EscapeWithNoFocus(onEscape)
        TitleSaidFirst()
        val enter = rememberEnter()
        val inside = LocalView.current
        // Touch has no focus to move, and a text box that took it would bring up the keyboard unasked.
        LaunchedEffect(Unit) {
            if (!keyboard) return@LaunchedEffect
            OuroFocusPlace.first(inside)
            withFrameNanos {}
            if (!OuroFocusPlace.held(inside)) OuroFocusPlace.first(inside)
        }
        Box(Modifier.fillMaxSize().closesOnEscape(onEscape)) {
            Box(Modifier.fillMaxSize().alpha(enter).background(Color.Black.copy(alpha = 0.5f)).pointerInput(onOutside) { detectTapGestures { onOutside?.invoke() } })
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = alignment) { OuroOverPage { content(enter) } }
        }
    }
}

/**
 * Has a screen reader say a window's title before anything inside it: the panel's own as it opens, and the app's when somebody comes back
 * to it. As the window gains focus, Android has a screen reader say whatever in it already holds focus, which can come before the title.
 * This drops that one event. The screen reader still goes to the control by itself, after the title. For the content of a [Dialog].
 */
@Composable
internal fun TitleSaidFirst() {
    val view = LocalView.current
    DisposableEffect(view) {
        val gained = NoEventForWindowFocus(view)
        view.viewTreeObserver.addOnWindowFocusChangeListener(gained)
        onDispose { view.viewTreeObserver.removeOnWindowFocusChangeListener(gained) }
    }
}

private class NoEventForWindowFocus(private val view: View) : ViewTreeObserver.OnWindowFocusChangeListener {
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        val panel = view.parent as? ViewGroup
        if (!hasFocus || panel == null) return
        // Android sends the event right after this call, in the same turn of the main thread, so the posted line runs once it has.
        panel.setAccessibilityDelegate(NoFocusEvent)
        panel.post { panel.setAccessibilityDelegate(null) }
    }

    private object NoFocusEvent : View.AccessibilityDelegate() {
        override fun onRequestSendAccessibilityEvent(host: ViewGroup, child: View, event: AccessibilityEvent) =
            event.eventType != AccessibilityEvent.TYPE_VIEW_FOCUSED && super.onRequestSendAccessibilityEvent(host, child, event)
    }
}

/** Escape in this window calls [onEscape] when nothing in it has focus, as after it opened by touch: no key reaches its content then. */
@Composable
private fun EscapeWithNoFocus(onEscape: () -> Unit) {
    val escape by rememberUpdatedState(onEscape)
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    DisposableEffect(window) {
        val dialog = window?.callback as? AndroidDialog
        dialog?.setOnKeyListener { _, code, event ->
            val pressed = code == AndroidKeyEvent.KEYCODE_ESCAPE && event.action == AndroidKeyEvent.ACTION_DOWN
            if (pressed && event.repeatCount == 0) OuroPress.by(OuroPressOrigin.Keyboard) { escape() }
            pressed
        }
        onDispose { dialog?.setOnKeyListener(null) }
    }
}

/** Escape in what this holds calls [onEscape]. */
internal fun Modifier.closesOnEscape(onEscape: () -> Unit): Modifier = onPreviewKeyEvent { e ->
    (e.type == KeyEventType.KeyDown && e.key == Key.Escape).also { if (it) OuroPress.by(OuroPressOrigin.Keyboard, onEscape) }
}

/**
 * A panel beside the page, over it but not modal: no scrim, no window of its own, so the page keeps focus and the keyboard
 * reaches the panel after it. It takes no space, and places [content] at [alignment] in the space it is offered. Escape
 * inside it calls [onEscape], and a press anywhere outside it calls [onOutside] and still reaches the page.
 */
@Composable
internal fun OuroBeside(onEscape: () -> Unit, onOutside: (() -> Unit)?, alignment: Alignment, content: @Composable () -> Unit) {
    val view = LocalView.current
    val inside = remember(view) { OuroFocusInside(view) }
    OuroFocusReturn(inside = inside)
    val window = LocalWindowInfo.current.containerSize
    Layout(
        content = {
            Box(if (onOutside != null) Modifier.seesPresses(onOutside) else Modifier)
            Box(Modifier.then(inside.modifier).closesOnEscape(onEscape).consumePresses()) { OuroOverPage(content) }
        },
        modifier = Modifier.zIndex(1f),
    ) { (outside, panel), constraints ->
        val space = IntSize(if (constraints.hasBoundedWidth) constraints.maxWidth else window.width, if (constraints.hasBoundedHeight) constraints.maxHeight else window.height)
        val around = outside.measure(Constraints.fixed(space.width, space.height))
        val drawn = panel.measure(Constraints(maxWidth = space.width, maxHeight = space.height))
        layout(0, 0) {
            around.place(0, 0)
            drawn.place(alignment.align(IntSize(drawn.width, drawn.height), space, layoutDirection))
        }
    }
}

/** Calls [onPress] when a press starts here, and lets it through to whatever is under it. */
private fun Modifier.seesPresses(onPress: () -> Unit): Modifier = this then SeesPressesElement(onPress)

private class SeesPressesElement(val onPress: () -> Unit) : ModifierNodeElement<SeesPressesNode>() {
    override fun create() = SeesPressesNode(onPress)
    override fun update(node: SeesPressesNode) { node.onPress = onPress }
    override fun equals(other: Any?) = other is SeesPressesElement && other.onPress === onPress
    override fun hashCode() = onPress.hashCode()
    override fun InspectorInfo.inspectableProperties() { name = "seesPresses" }
}

private class SeesPressesNode(var onPress: () -> Unit) : Modifier.Node(), PointerInputModifierNode {
    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass == PointerEventPass.Initial && pointerEvent.changes.any { it.changedToDownIgnoreConsumed() }) onPress()
    }

    override fun onCancelPointerInput() = Unit

    override fun sharePointerInputWithSiblings() = true
}

/** Takes the presses on a panel, so they never reach the scrim behind it. */
internal fun Modifier.consumePresses(): Modifier = pointerInput(Unit) { detectTapGestures { } }

/** Drags a Sheet toward [side] to close it: past a third of its size on release closes it, less settles back. */
@Composable
internal fun Modifier.dragToDismiss(side: OuroSide, onDismiss: () -> Unit): Modifier {
    var offset by remember { mutableFloatStateOf(0f) }
    var extent by remember { mutableFloatStateOf(1f) }
    var released by remember { mutableStateOf(false) }
    val vertical = side == OuroSide.Top || side == OuroSide.Bottom
    val sign = if (side == OuroSide.Bottom || side == OuroSide.Right) 1f else -1f
    val dismiss by rememberUpdatedState(onDismiss)
    fun settle() {
        val close = released && offset > extent / 3f
        offset = 0f
        if (close) dismiss()
    }
    // Let the body scroll first; only its unused drag moves the sheet. Once moving, it owns the return to rest.
    val connection = remember(side) {
        object : NestedScrollConnection {
            fun move(available: Offset): Offset {
                if (!vertical) return Offset.Zero
                val before = offset
                offset = (offset + sign * available.y).coerceAtLeast(0f)
                return Offset(0f, sign * (offset - before))
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (source == NestedScrollSource.UserInput && offset > 0f) move(available) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (source == NestedScrollSource.UserInput) move(available) else Offset.Zero

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (offset == 0f) return Velocity.Zero
                settle()
                return Velocity(0f, available.y)
            }
        }
    }
    val state = rememberDraggableState { delta -> offset = (offset + sign * delta).coerceAtLeast(0f) }
    return this
        .onSizeChanged { extent = (if (vertical) it.height else it.width).toFloat().coerceAtLeast(1f) }
        .pointerInput(side) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                released = false
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    released = event.changes.all { !it.pressed }
                } while (!released)
            }
        }
        .nestedScroll(connection)
        .graphicsLayer {
            if (vertical) translationY = sign * offset else translationX = sign * offset
        }
        .draggable(state, if (vertical) Orientation.Vertical else Orientation.Horizontal, onDragStopped = {
            settle()
        })
}
