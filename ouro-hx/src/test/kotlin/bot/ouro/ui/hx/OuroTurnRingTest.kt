package bot.ouro.ui.hx

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import bot.ouro.ui.hx.tokens.OuroThemeName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h900dp-xxhdpi")
class OuroTurnRingTest {
    @get:Rule
    val rule = createComposeRule()

    private val choices = listOf("XS", "S", "M", "L", "XL", "2XL", "3XL").map { OuroTurnChoice(it.lowercase(), it) }

    private class RecordingHaptics : HapticFeedback {
        val events = mutableListOf<HapticFeedbackType>()
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            events += hapticFeedbackType
        }
    }

    private fun draw(
        selected: (String) -> Unit,
        haptics: RecordingHaptics = RecordingHaptics(),
        reduceMotion: Boolean = true,
    ) {
        var value by mutableStateOf("m")
        rule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                OuroTheme(OuroThemeName.Pearl, reduceMotion = reduceMotion) {
                    OuroTurnRing("Size", value, choices, onValueChange = { selected(it); value = it }, Modifier.testTag("turn"))
                }
            }
        }
        rule.runOnIdle { assertEquals("m", value) }
    }

    @Test
    fun tap_selects_the_place_and_ticks_for_each_item_that_reaches_the_top() {
        val haptics = RecordingHaptics()
        val selected = mutableListOf<String>()
        draw(selected::add, haptics)

        rule.onNodeWithTag("turn").performTouchInput {
            val angle = (4 - 2) * 2.0 * PI / choices.size
            val radius = minOf(width, height) / 2f - 24.dp.toPx()
            click(
                Offset(
                    width / 2f + sin(angle).toFloat() * radius,
                    height / 2f - cos(angle).toFloat() * radius,
                ),
            )
        }
        rule.waitForIdle()

        assertEquals(listOf("l", "xl"), selected)
        assertEquals(List(2) { HapticFeedbackType.TextHandleMove }, haptics.events)
        assertEquals("XL, 5 of 7", rule.onNodeWithTag("turn").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test
    fun a_slow_drag_follows_the_finger_and_settles_on_the_nearest_stop() {
        val selected = mutableListOf<String>()
        draw(selected::add)

        rule.onNodeWithTag("turn").performTouchInput {
            val radius = minOf(width, height) / 2f - 24.dp.toPx()
            val start = Offset(width / 2f, height / 2f - radius)
            val angle = -PI / 6.0
            val end = Offset(
                width / 2f + sin(angle).toFloat() * radius,
                height / 2f - cos(angle).toFloat() * radius,
            )
            swipe(start, end, durationMillis = 900)
        }
        rule.waitForIdle()

        assertEquals("l", selected.last())
        assertEquals("L, 4 of 7", rule.onNodeWithTag("turn").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test
    fun reduced_motion_skips_flick_coast_and_returns_to_the_controlled_value_if_ignored() {
        val requested = mutableListOf<String>()
        rule.setContent {
            OuroTheme(OuroThemeName.Pearl, reduceMotion = true) {
                OuroTurnRing("Size", "m", choices, onValueChange = requested::add, Modifier.testTag("turn"))
            }
        }
        rule.onNodeWithTag("turn").performTouchInput {
            val radius = minOf(width, height) / 2f - 24.dp.toPx()
            val start = Offset(width / 2f, height / 2f - radius)
            val angle = -PI / 6.0
            val end = Offset(
                width / 2f + sin(angle).toFloat() * radius,
                height / 2f - cos(angle).toFloat() * radius,
            )
            swipe(start, end, durationMillis = 60)
        }
        rule.waitForIdle()

        assertEquals(listOf("l", "m"), requested)
        assertEquals("M, 3 of 7", rule.onNodeWithTag("turn").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test
    fun arrows_progress_and_value_picker_scroll_actions_share_the_selection() {
        val selected = mutableListOf<String>()
        draw(selected::add)
        val ring = rule.onNodeWithTag("turn")

        ring.performSemanticsAction(SemanticsActions.RequestFocus)
        ring.performKeyInput { pressKey(Key.DirectionDown) }
        rule.waitForIdle()
        assertEquals("l", selected.last())

        ring.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(4f)) }
        rule.waitForIdle()
        assertEquals("xl", selected.last())

        ring.performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, 1f)) }
        rule.waitForIdle()
        assertEquals("2xl", selected.last())

        val node = ring.fetchSemanticsNode()
        assertEquals(Role.ValuePicker, node.config.getOrNull(SemanticsProperties.Role))
        assertEquals(ProgressBarRangeInfo(5f, 0f..6f, 5), node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo))
        assertEquals("2XL, 6 of 7", node.config[SemanticsProperties.StateDescription])
    }

    @Test
    fun a_slow_flick_coasts_through_more_than_the_finger_moved() {
        val haptics = RecordingHaptics()
        val selected = mutableListOf<String>()
        draw(selected::add, haptics, reduceMotion = false)

        rule.onNodeWithTag("turn").performTouchInput {
            val radius = minOf(width, height) / 2f - 24.dp.toPx()
            val start = Offset(width / 2f, height / 2f - radius)
            val angle = -PI / 6.0
            val end = Offset(
                width / 2f + sin(angle).toFloat() * radius,
                height / 2f - cos(angle).toFloat() * radius,
            )
            swipe(start, end, durationMillis = 80)
        }
        rule.waitForIdle()

        assertTrue("coasting must tick each newly reached choice", haptics.events.size > 1)
        assertEquals(selected.size, haptics.events.size)
    }

    @Test
    fun a_frame_that_skips_stops_still_ticks_each_choice_that_passes_the_top() {
        val haptics = RecordingHaptics()
        val manyChoices = (0 until 100).map { OuroTurnChoice("v$it", "Choice $it") }
        val selected = mutableListOf<String>()
        var value by mutableStateOf("v50")
        rule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                OuroTheme(OuroThemeName.Pearl, reduceMotion = true) {
                    OuroTurnRing(
                        "Choice",
                        value,
                        manyChoices,
                        onValueChange = { selected += it; value = it },
                        Modifier.testTag("turn"),
                    )
                }
            }
        }

        rule.onNodeWithTag("turn").performTouchInput {
            val center = Offset(width / 2f, height / 2f)
            val radius = minOf(width, height) / 2f - 24.dp.toPx()
            down(Offset(center.x, center.y - radius))
            moveTo(Offset(center.x, center.y + radius), delayMillis = 16)
            up()
        }
        rule.waitForIdle()

        assertTrue("every crossed stop must emit a tick", haptics.events.size >= 45)
        assertEquals(selected.size, haptics.events.size)
    }

    @Test
    fun the_selected_choice_is_painted_at_a_minimum_touch_target_on_a_phone() {
        val primary = OuroLook.of(OuroThemeName.Pearl, dark = false).colors.primary
        rule.setContent {
            OuroTheme(OuroThemeName.Pearl, reduceMotion = true) {
                OuroTurnRing("Size", "m", choices, onValueChange = {}, Modifier.testTag("turn"))
            }
        }
        rule.waitForIdle()

        val image = rule.onNodeWithTag("turn").captureToImage().toPixelMap()
        var left = image.width
        var right = -1
        var top = image.height
        var bottom = -1
        for (y in 0 until image.height) for (x in 0 until image.width) {
            if (image[x, y] == primary) {
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = maxOf(bottom, y)
            }
        }

        assertTrue("the selected choice must be painted", right >= left && bottom >= top)
        assertTrue("the painted choice is at least a 48dp touch target", right - left + 1 >= 140)
        assertTrue("the painted choice is at least a 48dp touch target", bottom - top + 1 >= 140)
        assertTrue("the selected choice is painted at the top", bottom < image.height / 2)
    }
}
