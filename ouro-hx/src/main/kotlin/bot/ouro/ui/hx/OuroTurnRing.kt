package bot.ouro.ui.hx

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.ouro.ui.hx.ouroTextStyle as TextStyle
import bot.ouro.ui.hx.tokens.OuroTokens
import kotlinx.coroutines.launch
import kotlinx.coroutines.withFrameNanos
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.cos

/** A distinct [value] and the [label] drawn and spoken for it. */
data class OuroTurnChoice(val value: String, val label: String)

/**
 * A ring of choices that turns under a finger and settles on the one at the top. [value] is controlled by the caller;
 * [onValueChange] reports each new choice that reaches the top. Tap the ring to choose a place, or drag it to turn it.
 * Up and Down, TalkBack's adjustable actions and its Previous/Next actions make the same choice without dragging.
 *
 * [label] must be nonblank. At least two choices with unique nonblank values and labels are required, and [value] must be one of their values.
 * With reduced motion, release skips coasting and eases to its stop in Turn's reduced-motion duration. This component
 * is a preview and may change.
 */
@Composable
fun OuroTurnRing(
    label: String,
    value: String,
    choices: List<OuroTurnChoice>,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    require(label.isNotBlank()) {
        "OuroTurnRing: label is blank. Fix: give the ring a name such as \"Size\"."
    }
    require(choices.size >= 2) {
        "OuroTurnRing: choices must have at least two items. Fix: pass two or more OuroTurnChoice values."
    }
    require(choices.all { it.value.isNotBlank() && it.label.isNotBlank() }) {
        "OuroTurnRing: every choice needs a nonblank value and label. Fix: give each choice readable words and a value."
    }
    require(choices.map { it.value }.distinct().size == choices.size) {
        "OuroTurnRing: choice values must be unique. Fix: give each choice a different value."
    }
    require(choices.map { it.label }.distinct().size == choices.size) {
        "OuroTurnRing: choice labels must be unique. Fix: give each choice a different spoken label."
    }
    require(choices.any { it.value == value }) {
        "OuroTurnRing: selected value \"$value\" is not in choices. Fix: pass a choice value or update choices."
    }
    OuroNamed("OuroTurnRing", label)
    for (choice in choices) OuroNamed("OuroTurnRing", choice.label, "choice")

    val look = Ouro.look
    val count = choices.size
    val values = choices.map { it.value }
    val selected = values.indexOf(value)
    val currentChoices by rememberUpdatedState(choices)
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentHaptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scope = rememberCoroutineScope()
    var selectedIndex by remember(values) { mutableIntStateOf(selected) }
    var targetIndex by remember(values) { mutableIntStateOf(selected) }
    val rotation = remember(values) {
        Animatable((-selected * 360f / count))
    }
    val springStiffness = ((2.0 * PI / OuroTurn.defaults.springResponse).let { it * it }).toFloat()
    val springSpec = spring<Float>(
        dampingRatio = OuroTurn.defaults.springDamping.toFloat(),
        stiffness = springStiffness,
    )
    val settleSpec = if (look.reduceMotion) {
        tween<Float>(durationMillis = (OuroTurn.defaults.reducedFor * 1000).roundToInt(), easing = OuroTokens.Ease.inOut)
    } else {
        springSpec
    }

    fun requestChoice(index: Int) {
        val target = index.coerceIn(0, count - 1)
        targetIndex = target
        scope.launch {
            rotation.animateTo(
                OuroTurn.stopFor(target, rotation.value.toDouble(), count).toFloat(),
                animationSpec = settleSpec,
            )
            if (currentValue != currentChoices[target].value) {
                val authoritative = currentChoices.indexOfFirst { it.value == currentValue }
                if (authoritative >= 0) {
                    rotation.animateTo(
                        OuroTurn.stopFor(authoritative, rotation.value.toDouble(), count).toFloat(),
                        animationSpec = settleSpec,
                    )
                }
            }
        }
    }

    LaunchedEffect(rotation, count) {
        var lastPosition = OuroTurn.topPosition(rotation.value.toDouble(), count)
        snapshotFlow { rotation.value.toDouble() }
            .collect { currentRotation ->
                val position = OuroTurn.topPosition(currentRotation, count)
                val crossed = (position - lastPosition).toInt()
                val direction = if (crossed > 0) 1 else -1
                for (step in 1..abs(crossed)) {
                    val index = OuroTurn.wrapIndex(lastPosition + direction * step, count)
                    if (index != selectedIndex) {
                        selectedIndex = index
                        targetIndex = index
                        currentHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        currentOnValueChange(currentChoices[index].value)
                    }
                }
                lastPosition = position
            }
    }

    val reduced = look.reduceMotion
    LaunchedEffect(value, values, reduced) {
        val index = values.indexOf(value)
        if (index >= 0 && index != selectedIndex) {
            targetIndex = index
            rotation.animateTo(
                OuroTurn.stopFor(index, rotation.value.toDouble(), count).toFloat(),
                animationSpec = settleSpec,
            )
        }
    }

    val c = look.colors
    val selectedFill = c.primary
    val selectedText = OuroColor.readable(c.primaryForeground, selectedFill, look.textContrast)
    val optionText = OuroColor.readable(c.foreground, Ouro.surface, look.textContrast)
    val radiusPx = with(density) { (280.dp / 2 - 24.dp).toPx() }
    val touchRadiusPx = with(density) { OuroTurn.defaults.tapWithin.toFloat().dp.toPx() }
    Box(
        modifier
            .size(280.dp)
            .semantics {
                contentDescription = label
                stateDescription = "${choices[selectedIndex].label}, ${selectedIndex + 1} of $count"
                role = Role.ValuePicker
                progressBarRangeInfo = ProgressBarRangeInfo(selectedIndex.toFloat(), 0f..count.minus(1).toFloat(), count - 2)
                verticalScrollAxisRange = ScrollAxisRange(
                    value = { selectedIndex.toFloat() },
                    maxValue = { (count - 1).toFloat() },
                )
                setProgress { progress ->
                    val index = progress.roundToInt().coerceIn(0, count - 1)
                    requestChoice(index)
                    true
                }
                scrollBy { _, y ->
                    if (y == 0f) {
                        false
                    } else {
                        val steps = abs(y).roundToInt().coerceAtLeast(1)
                        val direction = if (y > 0f) steps else -steps
                        requestChoice((targetIndex + direction % count + count) % count)
                        true
                    }
                }
                customActions = listOf(
                    CustomAccessibilityAction("Previous") {
                        requestChoice((targetIndex - 1 + count) % count)
                        true
                    },
                    CustomAccessibilityAction("Next") {
                        requestChoice((targetIndex + 1) % count)
                        true
                    },
                )
                ouroReport = report(
                    "kind" to "turn-ring",
                    "choices" to count,
                    "selected" to selectedIndex,
                    "reduceMotion" to reduced,
                )
            }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionUp -> {
                        requestChoice((targetIndex - 1 + count) % count)
                        true
                    }
                    Key.DirectionDown -> {
                        requestChoice((targetIndex + 1) % count)
                        true
                    }
                    else -> false
                }
            }
            .focusable(interactionSource = interaction)
            .pointerInput(count, reduced, touchRadiusPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val origin = down.position
                    var position = origin
                    var lastPosition = origin
                    val startAngle = OuroTurn.angleOf((origin.x - center.x).toDouble(), (origin.y - center.y).toDouble())
                    var turning = OuroTurn.grab(rotation.value.toDouble(), startAngle, down.uptimeMillis / 1000.0)
                    var dragged = false
                    var releasedAt = down.uptimeMillis / 1000.0
                    down.consume()

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        releasedAt = change.uptimeMillis / 1000.0
                        position = change.position
                        val distance = (position - origin).getDistance()
                        if (!dragged && distance >= touchRadiusPx) dragged = true
                        if (dragged && position != lastPosition) {
                            val angle = OuroTurn.angleOf(
                                (position.x - center.x).toDouble(),
                                (position.y - center.y).toDouble(),
                            )
                            turning = OuroTurn.follow(turning, angle, releasedAt)
                            rotation.snapTo(turning.rotation.toFloat())
                        }
                        lastPosition = position
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        change.consume()
                    }

                    if (dragged) {
                        val end = OuroTurn.release(turning, releasedAt, count, reduced)
                        if (end.coastFor > 0.0) {
                            val began = withFrameNanos { it }
                            while (true) {
                                val now = withFrameNanos { it }
                                val elapsed = ((now - began) / 1_000_000_000.0).coerceAtMost(end.coastFor)
                                rotation.snapTo(OuroTurn.coast(turning, elapsed).toFloat())
                                if (elapsed >= end.coastFor) break
                            }
                        }
                        rotation.animateTo(end.rest.toFloat(), animationSpec = settleSpec)
                        val authoritative = currentChoices.indexOfFirst { it.value == currentValue }
                        if (authoritative >= 0 && authoritative != OuroTurn.onTop(rotation.value.toDouble(), count)) {
                            rotation.animateTo(
                                OuroTurn.stopFor(authoritative, rotation.value.toDouble(), count).toFloat(),
                                animationSpec = settleSpec,
                            )
                        }
                    } else {
                        val dx = position.x - center.x
                        val dy = position.y - center.y
                        val distance = Offset(dx, dy).getDistance()
                        if (abs(distance - radiusPx) <= 24.dp.toPx()) {
                            val angle = OuroTurn.angleOf(dx.toDouble(), dy.toDouble())
                            val index = OuroTurn.under(angle, rotation.value.toDouble(), count)
                            val target = OuroTurn.stopFor(index, rotation.value.toDouble(), count).toFloat()
                            rotation.animateTo(target, animationSpec = settleSpec)
                            val authoritative = currentChoices.indexOfFirst { it.value == currentValue }
                            if (authoritative >= 0 && authoritative != OuroTurn.onTop(rotation.value.toDouble(), count)) {
                                rotation.animateTo(
                                    OuroTurn.stopFor(authoritative, rotation.value.toDouble(), count).toFloat(),
                                    animationSpec = settleSpec,
                                )
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            val radius = min(size.width, size.height) / 2f - 24.dp.toPx()
            if (focused) drawCircle(c.ring, radius + 18.dp.toPx(), style = Stroke(2.dp.toPx()))
            drawCircle(c.border, radius, style = Stroke(1.dp.toPx()))
        }
        choices.forEachIndexed { index, choice ->
            val place = OuroTurn.place(index, count)
            val angle = (place.angle + rotation.value.toDouble()) * PI / 180.0
            val x = (sin(angle) * radiusPx).roundToInt()
            val y = (-cos(angle) * radiusPx).roundToInt()
            val selected = index == selectedIndex
            Box(
                Modifier
                    .align(Alignment.Center)
                    .offset { IntOffset(x, y) }
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(CircleShape)
                    .background(if (selected) selectedFill else Ouro.surface)
                    .then(if (selected) Modifier.border(2.dp, c.ring, CircleShape) else Modifier)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    choice.label,
                    style = TextStyle(
                        color = if (selected) selectedText else optionText,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                    ),
                )
            }
        }
        Column(Modifier.clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
            BasicText(label, style = TextStyle(color = optionText, fontSize = 14.sp, lineHeight = 18.sp))
            BasicText(choices[selectedIndex].label, style = TextStyle(color = c.foreground, fontSize = 18.sp, lineHeight = 24.sp))
        }
    }
}
