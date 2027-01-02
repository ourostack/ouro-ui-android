package bot.ouro.ui.hx

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import bot.ouro.ui.hx.ouroTextStyle as TextStyle

/** One choice in [OuroReactionRing]. [key] identifies what [OuroReactionRing]'s onReact receives. [picture] and [paper] are [OuroReaction]'s. */
data class OuroRingReaction(val key: String, val label: String, val emoji: String, val mine: Boolean = false, val disabled: Boolean = false, val picture: String? = null, val paper: String? = null)

/**
 * An emoji button with a spoken name and an on/off state. A press asks the app to change [mine]. [picture] is the path of a picture to
 * show instead of the emoji once it is there, over the colour [paper], both as [OuroPicture] has them.
 */
@Composable
fun OuroReaction(
    label: String,
    emoji: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    mine: Boolean = false,
    disabled: Boolean = false,
    picture: String? = null,
    paper: String? = null,
) {
    OuroNamed("OuroReaction", label)
    val look = Ouro.look
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val source = rememberPressSource()
    val scale = LocalDensity.current.fontScale.coerceAtLeast(OuroMinTarget.value / 50f)
    val target = 50.dp * scale
    val image = savedPicture(picture)
    val on = LocalOuroOnFill.current
    val fill = when {
        on != null -> if (mine) on.words else Color.Transparent
        pressed -> look.colors.muted
        mine -> look.colors.accent
        else -> Color.Transparent
    }
    Box(
        modifier.size(target).alpha(if (disabled) 0.5f else 1f)
            .usedOnFill(interaction, if (on != null && mine) on.around else look.colors.foreground, CircleCorner)
            .background(fill, CircleShape)
            .then(if (focused && on == null) Modifier.border(2.dp, look.colors.ring, CircleShape) else Modifier)
            .focusProperties { canFocus = !disabled }
            .tellsOrigin(source, !disabled, onPress = onPress)
            .toggleable(mine, interactionSource = interaction, indication = null, enabled = !disabled, role = Role.Checkbox) { source.press(onPress) }
            .semantics(mergeDescendants = true) { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) Box(Modifier.size(36.dp * scale).drawBehind { drawPicture(image, paper) })
        else BasicText(emoji, Modifier.clearAndSetSemantics {}, style = TextStyle(fontSize = 30.sp, lineHeight = 36.sp))
    }
}

/**
 * React in two presses: open the button, then choose an emoji. [open] is read only when this control first appears.
 * The ring opens and shuts locally; [onReact] receives just the chosen key. [onOpen] and [onClose] are notifications,
 * not requests for app state. [centre] only shows art and is hidden from assistive technology.
 */
@Composable
fun OuroReactionRing(
    label: String,
    reactions: List<OuroRingReaction>,
    onReact: (String) -> Unit,
    modifier: Modifier = Modifier,
    closeLabel: String = "Close",
    open: Boolean = false,
    disabled: Boolean = false,
    onOpen: () -> Unit = {},
    onClose: () -> Unit = {},
    centre: (@Composable () -> Unit)? = null,
) {
    OuroNamed("OuroReactionRing", label)
    OuroNamed("OuroReactionRing", closeLabel, "closeLabel")
    require(reactions.map { it.key }.distinct().size == reactions.size) { "A reaction ring needs a different key for each reaction." }
    var expanded by remember { mutableStateOf(open && !disabled) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val trigger = remember { FocusRequester() }
    val pageInputMode = LocalInputModeManager.current
    val enabled by rememberUpdatedState(!disabled)
    // Its reactions are in a window of their own, which would stay over the page that takes this one's place.
    val inUse by rememberUpdatedState(LocalPageInUse.current)
    val lifetime = remember { object { var mounted = true } }
    DisposableEffect(Unit) { onDispose { lifetime.mounted = false } }
    fun close() {
        if (expanded) {
            expanded = false
            onClose()
        }
    }
    LaunchedEffect(disabled, inUse) { if (disabled || !inUse) close() }
    RingButton(
        label, false, !disabled,
        modifier.focusRequester(trigger).onGloballyPositioned { anchor = it.boundsInWindow() }
            .then(if (expanded && !disabled) Modifier.clearAndSetSemantics {} else Modifier.semantics {
                expand { if (!disabled && !expanded) { expanded = true; onOpen() }; !disabled }
            }),
    ) { if (!disabled && !expanded) { expanded = true; onOpen() } }
    if (expanded && !disabled && inUse && anchor.width > 0 && anchor.height > 0) {
        val view = LocalView.current
        DisposableEffect(Unit) {
            val place = OuroFocusPlace.of(view)
            onDispose {
                view.post {
                    // The new page has the focus.
                    if (lifetime.mounted && !inUse) return@post
                    if (enabled && lifetime.mounted) {
                        pageInputMode.requestInputMode(InputMode.Keyboard)
                        trigger.requestFocus()
                    }
                    else place?.restore(lost = true)
                }
            }
        }
        ReactionPopup(label, closeLabel, anchor, reactions, ::close, centre) { choice ->
            if (expanded && !disabled && reactions.any { it.key == choice && !it.disabled }) {
                close()
                onReact(choice)
            }
        }
    }
}

/** Null means the disc cannot fit beside the trigger on any side. Coordinates are window pixels. */
internal fun reactionRingPlace(window: IntSize, anchor: Rect, disc: Int, gap: Int, rtl: Boolean): IntOffset? {
    if (disc > window.width || disc > window.height) return null
    val left = anchor.left.toInt() - gap
    val right = window.width - anchor.right.toInt() - gap
    val above = anchor.top.toInt() - gap
    val below = window.height - anchor.bottom.toInt() - gap
    val y = (anchor.center.y - disc / 2f).toInt().coerceIn(0, window.height - disc)
    if (maxOf(left, right) >= disc) {
        val end = if (left == right) !rtl else right > left
        return IntOffset(if (end) anchor.right.toInt() + gap else anchor.left.toInt() - gap - disc, y)
    }
    val x = (anchor.center.x - disc / 2f).toInt().coerceIn(0, window.width - disc)
    if (maxOf(above, below) >= disc) return IntOffset(x, if (below >= above) anchor.bottom.toInt() + gap else anchor.top.toInt() - gap - disc)
    return null
}

private val WindowOrigin = object : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) = IntOffset.Zero
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReactionPopup(
    label: String,
    closeLabel: String,
    anchor: Rect,
    reactions: List<OuroRingReaction>,
    close: () -> Unit,
    centre: (@Composable () -> Unit)?,
    choose: (String) -> Unit,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val rtl = direction == LayoutDirection.Rtl
    val scale = density.fontScale.coerceAtLeast(OuroMinTarget.value / 50f)
    val disc = 224.dp * scale
    val gap = 8.dp * scale
    val enabledKeys = reactions.filterNot { it.disabled }.map { it.key }
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    val closeFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf<String?>(null) }
    var landed by remember { mutableStateOf(false) }
    val refocus = !landed || focused != null && focused !in enabledKeys
    val look = ouroPageLook()
    val shape = RoundedCornerShape(look.radius)
    Popup(
        popupPositionProvider = WindowOrigin,
        onDismissRequest = close,
        properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = false),
    ) {
        val inputMode = LocalInputModeManager.current
        val stops = enabledKeys + listOf(null)
        val group = Modifier.semantics {
            isTraversalGroup = true
            paneTitle = label
            contentDescription = label
            dismiss(closeLabel) { close(); true }
        }.closesOnEscape(close).onPreviewKeyEvent { e ->
            if (e.key != Key.Tab) false
            else {
                if (e.type == KeyEventType.KeyDown) {
                    val next = stops[Math.floorMod(stops.indexOf(focused) + if (e.isShiftPressed) -1 else 1, stops.size)]
                    focused = next
                    if (next == null) closeFocus.requestFocus() else requesters.getValue(next).requestFocus()
                }
                true
            }
        }
        val choice: @Composable (OuroRingReaction, Int, Modifier) -> Unit = { r, index, m ->
            key(r.key) {
                val requester = requesters.getOrPut(r.key) { FocusRequester() }
                OuroReaction(
                    r.label, r.emoji, { choose(r.key) },
                    m.testTag("reaction.${r.key}").focusRequester(requester)
                        .onFocusChanged { if (it.isFocused) focused = r.key }
                        .semantics { traversalIndex = index.toFloat() },
                    r.mine, r.disabled, r.picture, r.paper,
                )
            }
        }
        val shut: @Composable (Modifier) -> Unit = { m ->
            RingButton(closeLabel, true, true, m.testTag("reaction-ring.close").focusRequester(closeFocus)
                .onFocusChanged { if (it.isFocused) focused = null }
                .semantics { traversalIndex = reactions.size.toFloat(); collapse { close(); true } }, close)
        }
        CompositionLocalProvider(LocalDensity provides density, LocalLayoutDirection provides direction) { OuroOverPage {
            BoxWithConstraints(Modifier.fillMaxSize().testTag("reaction-ring.window")) {
                val window = with(density) { IntSize(maxWidth.roundToPx(), maxHeight.roundToPx()) }
                val place = if (reactions.size <= 10) with(density) { reactionRingPlace(window, anchor, disc.roundToPx(), gap.roundToPx(), rtl) } else null
                LaunchedEffect(enabledKeys, place != null) {
                    val target = if (refocus) reactions.firstOrNull { it.mine && !it.disabled }?.key ?: enabledKeys.firstOrNull() else focused
                    inputMode.requestInputMode(InputMode.Keyboard)
                    withFrameNanos {}
                    landed = true
                    focused = target
                    if (target == null) closeFocus.requestFocus() else requesters.getValue(target).requestFocus()
                }
                Box(Modifier.fillMaxSize().testTag("reaction-ring.outside").consumeOutsidePress(close))
                if (place != null) {
                    Box(group.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
                        Box(
                            Modifier.absoluteOffset { place }.size(disc).testTag("reaction-ring.disc")
                                .background(look.colors.popover, CircleShape).border(1.dp, look.colors.border, CircleShape).consumePresses(),
                            contentAlignment = AbsoluteAlignment.TopLeft,
                        ) {
                            if (centre != null) Box(Modifier.align(Alignment.Center).size(44.dp * scale).clearAndSetSemantics {}, contentAlignment = Alignment.Center) { centre() }
                            reactions.forEachIndexed { index, r ->
                                val at = OuroTurn.place(index, reactions.size)
                                val offset = with(density) { Offset((112.dp * scale).toPx() + (82.dp * scale).toPx() * at.x.toFloat() - (25.dp * scale).toPx(), (112.dp * scale).toPx() + (82.dp * scale).toPx() * at.y.toFloat() - (25.dp * scale).toPx()).round() }
                                choice(r, index, Modifier.absoluteOffset { offset })
                            }
                        }
                        shut(Modifier.absoluteOffset { IntOffset(anchor.left.toInt(), anchor.top.toInt()) })
                    }
                } else {
                    FlowRow(
                        group.align(Alignment.Center).padding(8.dp).sizeIn(maxWidth = 480.dp)
                            .testTag("reaction-ring.panel").background(look.colors.popover, shape)
                            .border(1.dp, look.colors.border, shape).consumePresses()
                            .verticalScroll(rememberScrollState()).padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        reactions.forEachIndexed { index, r -> choice(r, index, Modifier) }
                        shut(Modifier)
                    }
                }
            }
        } }
    }
}

private fun Modifier.consumeOutsidePress(close: () -> Unit): Modifier = pointerInput(close) { detectTapGestures { close() } }

@Composable
private fun RingButton(label: String, cross: Boolean, enabled: Boolean, modifier: Modifier, press: () -> Unit) {
    val look = Ouro.look
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    // In a filled row it is a surface, which swaps the row's two colours.
    val on = LocalOuroOnFill.current
    val ink = on?.around ?: OuroColor.readable(look.colors.foreground, look.colors.popover, look.textContrast)
    Box(
        modifier.size(OuroMinTarget).alpha(if (enabled) 1f else 0.5f)
            .usedOnFill(interaction, ink, CircleCorner)
            .background(if (on != null) on.words else if (pressed) look.colors.muted else look.colors.popover, CircleShape)
            .then(if (on == null) Modifier.border(if (focused) 2.dp else 1.dp, if (focused) look.colors.ring else look.colors.border, CircleShape) else Modifier)
            .focusProperties { canFocus = enabled }
            .pressable(interaction, enabled, onPress = press)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp)) {
            val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
            if (cross) {
                drawLine(ink, Offset(size.width * .25f, size.height * .25f), Offset(size.width * .75f, size.height * .75f), stroke.width, StrokeCap.Round)
                drawLine(ink, Offset(size.width * .75f, size.height * .25f), Offset(size.width * .25f, size.height * .75f), stroke.width, StrokeCap.Round)
            } else {
                drawCircle(ink, size.minDimension / 2 - stroke.width, style = stroke)
                drawCircle(ink, stroke.width / 2, Offset(size.width * .35f, size.height * .38f))
                drawCircle(ink, stroke.width / 2, Offset(size.width * .65f, size.height * .38f))
                drawArc(ink, 0f, 180f, false, Offset(size.width * .28f, size.height * .4f), Size(size.width * .44f, size.height * .3f), style = stroke)
            }
        }
    }
}
