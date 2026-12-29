// The kit's ring of things turned until one is at the top: core's Turn rule (OuroTurn.kt) drawn, touched and spoken. What it
// does with a finger, a flick, a key and the app's own changes is OuroRingTurn.kt.
package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import bot.ouro.ui.hx.ouroTextStyle as TextStyle

/**
 * One thing on an [OuroRing]: the [value] the app keeps, and the [label] that names it above the ring and in TalkBack. [mark]
 * is what the ring shows for it, such as an emoji or a letter, where its label would be too long.
 */
data class OuroRingOption(val value: String, val label: String, val mark: String? = null)

/**
 * Things laid out round a centre and turned until one clicks into place at the top, such as a picker wheel. The one at the
 * top is the chosen one. It never lands anywhere by chance: it is a selector, not a spinner.
 *
 * **A preview,** as core's Turn rule is: it may change in any release until an app has shipped with Turn on iPhone, Android
 * and the web.
 *
 * A finger or a pointer turns it. Let go with speed and it coasts, then settles on Turn's spring; a tap on a thing turns it to
 * the top the short way, and a touch on a turning ring stops it. Each new thing at the top gives a light tick. The arrow keys
 * move to the next or previous thing, as TalkBack's swipe up and down do, Home and End to the first and last. TalkBack hears
 * one control with a value to adjust: the [label], the chosen thing and its place. With animations off it never coasts, and
 * eases to its stop.
 *
 * [onValueChange] is called for each thing that reaches the top under a finger or a flick, and once for a tap, a key or
 * TalkBack. Changing [value] turns the ring there, once a finger on it has lifted, and an app that turns a choice down gets the
 * ring back on what it kept. A value the app sets while a flicked ring turns ends the flick and stands, and a ring taken off the
 * screen while it turns leaves the app with the last thing that reached the top. A null [value], or one that is no option's,
 * shows nothing chosen.
 *
 * Give each option a value of its own. Keep what shows on the ring short, or give a `mark`: the marks stop growing at 130%
 * text size, and the chosen label above the ring grows all the way. Use [OuroSelect] for a long list.
 */
@Composable
fun OuroRing(
    label: String,
    value: String?,
    onValueChange: (String) -> Unit,
    options: List<OuroRingOption>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    OuroNamed("OuroRing", label)
    for (option in options) OuroNamed("OuroRing", option.label, "option")
    val values = options.map { it.value }
    require(values.distinct().size == values.size) { "OuroRing: two options have the same value. Fix: give each option a value of its own." }

    val look = Ouro.look
    val reduced by rememberUpdatedState(look.reduceMotion)
    val haptics = LocalHapticFeedback.current
    val app by rememberUpdatedState(value)
    val tell by rememberUpdatedState(onValueChange)
    val usable = enabled && options.isNotEmpty()
    val takes by rememberUpdatedState(usable)
    val send = { chosen: String? -> if (chosen != null && takes) tell(chosen) }
    val chosen = values.indexOf(value)

    // New options are a new ring: nothing on it turned, so nothing is chosen and nothing ticks.
    val choices = remember(values) { OuroRingChoices(values, value) }
    val turn = choices.turn
    val frame = 1.0 / (LocalView.current.display?.refreshRate?.toDouble() ?: 60.0).coerceIn(30.0, 240.0)
    SideEffect { turn.frame = frame }
    LaunchedEffect(choices, value) { choices.appChose(value, reduced) }
    LaunchedEffect(choices, enabled) { if (!enabled) choices.disable(app, reduced) }

    val top by remember(turn) { derivedStateOf { turn.top } }
    val ticked = remember(turn) { intArrayOf(turn.top) }
    LaunchedEffect(top, turn) {
        if (ticked[0] != top) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        ticked[0] = top
    }

    // One loop for as long as anything turns it, so a move that follows another misses no frame.
    val moving = turn.move != null
    LaunchedEffect(choices, moving) {
        var before: Long? = null
        while (moving) {
            // Moved before the frame is drawn, and asked after, when `app` is what the app has on this frame.
            withFrameNanos { now ->
                turn.draw(before?.let { (now - it) / 1_000_000_000.0 })
                before = now
            }
            send(choices.drawn(app, reduced))
        }
    }

    /** A key or TalkBack never turns a ring that is under a finger. */
    fun step(by: Int) {
        if (usable && !turn.underFinger) send(choices.step(by, app, reduced))
    }

    fun go(index: Int) {
        if (usable && !turn.underFinger) send(choices.go(index, app, reduced))
    }

    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val paint = OuroRingPaint.of(look, Ouro.surface)
    Column(
        modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
            .onKeyEvent { event ->
                if (!usable || event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionDown, Key.DirectionRight -> step(1)
                    Key.DirectionUp, Key.DirectionLeft -> step(-1)
                    Key.MoveHome -> go(0)
                    Key.MoveEnd -> go(options.lastIndex)
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusable(usable, interaction)
            .clearAndSetSemantics {
                contentDescription = label
                stateDescription = if (chosen >= 0) "${options[chosen].label}, ${chosen + 1} of ${options.size}" else "Nothing chosen"
                if (!usable) disabled()
                // The range runs one past each end, so TalkBack offers both ways from every thing: a ring goes round.
                progressBarRangeInfo = ProgressBarRangeInfo(chosen.toFloat(), -1f..options.size.toFloat(), options.size)
                if (usable) setProgress { to ->
                    if (to.isNaN()) return@setProgress false
                    go(Math.floorMod(to.roundToInt(), options.size))
                    true
                }
                ouroReport = report(
                    "kind" to "ring",
                    "label" to OuroColor.hex(paint.label),
                    "mark" to OuroColor.hex(paint.mark),
                    "behind" to OuroColor.hex(paint.surface),
                    "topMark" to OuroColor.hex(paint.topMark),
                    "topFill" to OuroColor.hex(paint.topFill),
                    "edge" to OuroColor.hex(paint.edge),
                    "ring" to OuroColor.hex(paint.ring),
                )
            },
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(label, style = TextStyle(color = paint.label, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center))
            BasicText(if (chosen >= 0) options[chosen].label else " ", style = TextStyle(color = paint.label, fontSize = 16.sp, lineHeight = 22.sp, textAlign = TextAlign.Center))
        }
        val density = LocalDensity.current
        val marks = remember(turn) { OuroRingMarks(options.size) }
        val showsTop = chosen >= 0 || !turn.isAtRest
        CompositionLocalProvider(LocalDensity provides Density(density.density, min(density.fontScale, OuroRingMarks.LARGEST_TEXT))) {
            Layout(
                content = {
                    options.forEachIndexed { index, option ->
                        val atTop = index == top && showsTop
                        Box(
                            Modifier
                                .drawBehind {
                                    if (index == top && focused) {
                                        val out = 4.dp.toPx()
                                        val whole = Size(size.width + 2 * out, size.height + 2 * out)
                                        drawRoundRect(paint.ring, Offset(-out, -out), whole, CornerRadius(whole.minDimension / 2), Stroke(2.dp.toPx()))
                                    }
                                }
                                .background(if (atTop) paint.topFill else paint.surface, CircleShape)
                                .then(if (atTop) Modifier else Modifier.border(1.dp, paint.edge, CircleShape))
                                .sizeIn(minWidth = OuroMinTarget, minHeight = OuroMinTarget)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            BasicText(
                                option.mark ?: option.label,
                                style = TextStyle(color = if (atTop) paint.topMark else paint.mark, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center),
                            )
                        }
                    }
                },
                modifier = Modifier
                    .pointerInput(choices, usable) {
                        if (!usable) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val centre = Offset(size.width / 2f, size.height / 2f)
                            fun angle(at: Offset) = OuroTurn.angleOf((at.x - centre.x).toDouble(), (at.y - centre.y).toDouble())
                            val on = marks.at(down.position - centre, turn.rotation)
                            // The middle turns nothing, so a page scrolls from there: so near the centre, a small movement is a large turn.
                            if (on == null && (down.position - centre).getDistance() / centre.x !in OuroRingMarks.MIDDLE..1f) return@awaitEachGesture
                            down.consume()
                            choices.land(angle(down.position), down.uptimeMillis / 1000.0, on)
                            var was = down.position
                            var over = false
                            try {
                                while (!over) {
                                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                    if (change == null || change.isConsumed) {
                                        // Something else took the touch, which isn't a person letting go.
                                        over = true
                                        send(choices.lose(app, reduced))
                                        continue
                                    }
                                    val at = change.uptimeMillis / 1000.0
                                    change.consume()
                                    if (!change.pressed) {
                                        over = true
                                        send(choices.lift(app, at, reduced))
                                    } else if (change.position != was) {
                                        // Another finger's report says nothing of this one, and would make a held finger look like a flick.
                                        was = change.position
                                        send(choices.drag(angle(was), at, ((was - down.position).getDistance() / density.density).toDouble(), app))
                                    }
                                }
                            } finally {
                                if (!over && turn.underFinger) turn.lose(reduced)
                            }
                        }
                    }
                    .drawBehind { drawCircle(paint.edge, marks.radius, style = Stroke(1.dp.toPx())) },
            ) { things, constraints ->
                val side = min(min(constraints.maxWidth, constraints.maxHeight), OuroRingMarks.ACROSS.roundToPx())
                val placed = things.map { it.measure(Constraints(maxWidth = (side * OuroRingMarks.WIDEST).roundToInt())) }
                placed.forEachIndexed { index, mark -> marks.sizes[index] = IntSize(mark.width, mark.height) }
                val largest = placed.maxOfOrNull { max(it.width, it.height) } ?: 0
                marks.radius = max(0f, (side - max(OuroMinTarget.roundToPx(), largest)) / 2f)
                layout(side, side) {
                    // Read here, a turning ring moves its marks each frame and draws nothing again.
                    val rotation = turn.rotation
                    val first = turn.top
                    placed.forEachIndexed { index, mark ->
                        val centre = marks.centre(index, rotation)
                        // Never mirrored: clockwise is clockwise in every language.
                        mark.place((side / 2f + centre.x - mark.width / 2f).roundToInt(), (side / 2f + centre.y - mark.height / 2f).roundToInt(), if (index == first) 1f else 0f)
                    }
                }
            }
        }
    }
}

/** Where a ring's marks are, as it last measured them, in pixels from its centre. */
internal class OuroRingMarks(private val count: Int) {
    val sizes = Array(count) { IntSize.Zero }

    /** The circle the marks' centres sit on. */
    var radius by mutableFloatStateOf(0f)

    fun centre(index: Int, rotation: Double): Offset {
        val angle = (OuroTurn.place(index, count).angle + rotation) * PI / 180
        return Offset((radius * sin(angle)).toFloat(), (-radius * cos(angle)).toFloat())
    }

    /**
     * The thing whose mark is under a point. A wide mark near the middle reaches past its own share of the turn, so its own
     * shape is asked before its angle. The one at the top is drawn over the rest.
     */
    fun at(point: Offset, rotation: Double): Int? {
        if (count == 0) return null
        fun holds(index: Int): Boolean {
            val from = point - centre(index, rotation)
            return abs(from.x) <= sizes[index].width / 2f && abs(from.y) <= sizes[index].height / 2f
        }
        val top = OuroTurn.onTop(rotation, count)
        return if (holds(top)) top else (count - 1 downTo 0).firstOrNull(::holds)
    }

    companion object {
        /** How far across the ring is, where there is room. */
        val ACROSS = 280.dp

        /** The widest a mark may be, as a share of the ring, so facing marks never meet. */
        const val WIDEST = 0.4f

        /** The middle, as a share of the ring, where a finger turns nothing. */
        const val MIDDLE = 0.5f

        /** The largest text size the marks grow to. */
        const val LARGEST_TEXT = 1.3f
    }
}

/** A ring's colours: its words read at the theme's text contrast, and its edges and focus ring at the contrast of a line. */
internal data class OuroRingPaint(
    val surface: Color,
    val label: Color,
    val mark: Color,
    val topMark: Color,
    val topFill: Color,
    val edge: Color,
    val ring: Color,
) {
    companion object {
        fun of(look: OuroLook, surface: Color): OuroRingPaint {
            val c = look.colors
            val words = OuroColor.readable(c.foreground, surface, look.textContrast)
            val top = OuroPaint.resolve(c, OuroTone.Primary, OuroVariant.Solid, look.textContrast)
            return OuroRingPaint(
                surface = surface,
                label = words,
                mark = words,
                topMark = top.label,
                topFill = top.behind(surface),
                edge = OuroColor.push(c.input, surface, OuroColor.INCREASED_LINE_CONTRAST),
                ring = OuroColor.push(c.ring, surface, OuroColor.INCREASED_LINE_CONTRAST),
            )
        }
    }
}
