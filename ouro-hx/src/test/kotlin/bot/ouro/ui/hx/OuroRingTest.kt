// OuroRing on a drawn screen: a drag, a tap, the arrow keys and a screen reader each pick a thing, and a flick coasts.
package bot.ouro.ui.hx

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import bot.ouro.ui.hx.tokens.OuroThemeName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h900dp-xxhdpi")
class OuroRingTest {
    @get:Rule
    val rule = createComposeRule()

    private val sizes = listOf("XS", "S", "M", "L", "XL", "2XL", "3XL").map { OuroRingOption(it.lowercase(), it) }
    private val chosen = mutableListOf<String>()
    private var value by mutableStateOf<String?>("m")
    private var takes = true
    private var enabled by mutableStateOf(true)
    private var ticks = 0
    private val scroll = ScrollState(0)
    private var shown by mutableStateOf(true)
    private var options by mutableStateOf(sizes)
    private lateinit var view: View
    private val ring get() = rule.onNodeWithTag("ring")
    private val spoken get() = ring.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun draw(reduceMotion: Boolean = false, direction: LayoutDirection = LayoutDirection.Ltr) {
        val haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                ticks++
            }
        }
        rule.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalHapticFeedback provides haptics, LocalLayoutDirection provides direction) {
                OuroTheme(OuroThemeName.Pearl, reduceMotion = reduceMotion) {
                    Column(Modifier.verticalScroll(scroll)) {
                        if (shown) OuroRing("Size", value, { chosen += it; if (takes) value = it }, options, Modifier.testTag("ring"), enabled = enabled)
                        Spacer(Modifier.height(2000.dp))
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    /** A point on the ring, this many degrees clockwise from its top. The ring is the square at the bottom of its control. */
    private fun TouchInjectionScope.on(angle: Double, share: Float = 1f): Offset {
        val radius = 116.dp.toPx() * share
        val turn = angle * PI / 180
        return Offset(width / 2f + (sin(turn) * radius).toFloat(), height - 140.dp.toPx() - (cos(turn) * radius).toFloat())
    }

    /** A finger that goes round from one angle to another, a report every 8 ms, and holds still before it lifts. */
    private fun TouchInjectionScope.turn(from: Double, to: Double, millis: Long, hold: Long = 0) {
        val steps = (millis / 8).toInt()
        down(on(from))
        for (i in 1..steps) moveTo(on(from + (to - from) * i / steps), delayMillis = 8)
        if (hold > 0) advanceEventTime(hold)
        up()
    }

    private val step = 360.0 / 7

    @Test
    fun a_tap_picks_the_thing_under_it_and_ticks_as_each_reaches_the_top() {
        draw()
        ring.performTouchInput { click(on(2 * step)) }
        rule.waitForIdle()
        assertEquals(listOf("xl"), chosen)
        assertEquals("XL, 5 of 7", spoken)
        assertEquals("L and then XL reached the top", 2, ticks)
    }

    @Test
    fun a_drag_turns_it_and_picks_what_it_brings_to_the_top() {
        draw()
        ring.performTouchInput { turn(0.0, -1.3 * step, millis = 600, hold = 200) }
        rule.waitForIdle()
        assertEquals("held before it lifted, so it doesn't coast", listOf("l"), chosen)
        assertEquals("L, 4 of 7", spoken)
        assertEquals("the page stays where it was", 0, scroll.value)
    }

    @Test
    fun a_flick_coasts_past_where_the_finger_left_it_and_picks_where_it_rests() {
        draw()
        ring.performTouchInput { turn(0.0, -step, millis = 80) }
        rule.waitForIdle()
        assertTrue("it went no further than the finger: $chosen", chosen.size > 2)
        assertEquals("each thing at the top ticked once", chosen.size, ticks)
        assertEquals(chosen.last(), value)
    }

    @Test
    fun with_animations_off_a_flick_never_coasts() {
        draw(reduceMotion = true)
        ring.performTouchInput { turn(0.0, -step, millis = 80) }
        rule.waitForIdle()
        assertEquals(listOf("l"), chosen)
    }

    /** Changes what the app has, as a button's press between two frames does. */
    private fun change(what: () -> Unit) = rule.runOnUiThread {
        what()
        Snapshot.sendApplyNotifications()
    }

    /** What the screen shows now, as a number that differs when a mark has moved. */
    private fun picture(): Int = rule.runOnUiThread {
        val bitmap = Bitmap.createBitmap(view.width / 3, view.height / 3, Bitmap.Config.ARGB_8888)
        // The first draw off the screen only brings Compose's layers up to date, and still shows them as they were.
        repeat(2) { view.draw(Canvas(bitmap).apply { drawColor(Color.WHITE); scale(1 / 3f, 1 / 3f) }) }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        pixels.contentHashCode()
    }

    @Test
    fun a_flicked_ring_moves_on_the_frame_its_finger_lifts_and_every_one_after() {
        draw()
        rule.mainClock.autoAdvance = false
        ring.performTouchInput {
            down(on(0.0))
            for (i in 1..10) moveTo(on(-step * i / 10), delayMillis = 8)
        }
        rule.mainClock.advanceTimeByFrame()
        var last = picture()
        assertEquals("a picture of the same thing is the same", last, picture())
        ring.performTouchInput { up() }
        for (frame in 1..12) {
            rule.mainClock.advanceTimeByFrame()
            val now = picture()
            assertNotEquals("it stood still on frame $frame after the finger lifted", last, now)
            last = now
        }
    }

    @Test
    fun what_the_app_sets_on_any_frame_of_a_flick_stands() {
        draw()
        for (set in listOf("xs", null)) for (gone in listOf(false, true)) for (frames in 0..if (set == null) 100 else 40) {
            rule.mainClock.autoAdvance = true
            change { shown = true; value = "m" }
            rule.waitForIdle()
            rule.mainClock.autoAdvance = false
            ring.performTouchInput { turn(0.0, -step, millis = 80) }
            repeat(frames) { rule.mainClock.advanceTimeByFrame() }
            // Set to what a flick just chose, it would be an answer and not a change.
            if (value == set) continue
            val asked = chosen.size
            change { value = set; if (gone) shown = false }
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
            val case = "$set set ${if (gone) "as the ring went" else "on the ring"}, $frames frames in"
            assertEquals(case, set, value)
            assertEquals("$case: it asked for more", asked, chosen.size)
        }
    }

    @Test
    fun one_turned_off_on_any_frame_of_a_flick_asks_for_nothing_more() {
        draw()
        for (frames in 0..100) {
            rule.mainClock.autoAdvance = true
            change { enabled = true; value = "m" }
            rule.waitForIdle()
            rule.mainClock.autoAdvance = false
            ring.performTouchInput { turn(0.0, -step, millis = 80) }
            repeat(frames) { rule.mainClock.advanceTimeByFrame() }
            val had = value
            val asked = chosen.size
            change { enabled = false }
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
            assertEquals("turned off $frames frames in", had to asked, value to chosen.size)
        }
    }

    @Test
    fun one_given_new_options_mid_flick_asks_for_nothing_more_and_works_again() {
        draw()
        rule.mainClock.autoAdvance = false
        ring.performTouchInput { turn(0.0, -step, millis = 80) }
        repeat(5) { rule.mainClock.advanceTimeByFrame() }
        val had = value
        val asked = chosen.size
        val ticked = ticks
        change { options = sizes.reversed() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals("new options", had to asked, value to chosen.size)
        assertEquals("new options tick nothing", ticked, ticks)

        change { value = "m" }
        rule.waitForIdle()
        ring.performTouchInput { click(on(step)) }
        rule.waitForIdle()
        assertEquals("the one after M is S now", "s", value)
    }

    @Test
    fun what_the_app_sets_at_rest_turns_it_there_and_asks_for_nothing() {
        draw()
        change { value = "xl" }
        rule.waitForIdle()
        assertEquals(emptyList<String>(), chosen)
        ring.performTouchInput { click(on(step)) }
        rule.waitForIdle()
        assertEquals("the one after XL is under the finger", listOf("2xl"), chosen)
    }

    @Test
    fun the_ring_keeps_up_with_a_key_pressed_fast() {
        draw()
        ring.performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        repeat(10) {
            // One press at a time: the frames between are drawn only once its input is sent.
            ring.performKeyInput {
                keyDown(Key.DirectionDown)
                keyUp(Key.DirectionDown)
            }
            rule.mainClock.advanceTimeBy(48)
        }
        assertEquals("each press is one thing on", 10, chosen.size)
        assertTrue("only $ticks things reached the top while the key went", ticks >= 7)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals("every thing reached the top once", 10, ticks)
        assertEquals("2XL, 6 of 7", spoken)
    }

    @Test
    fun a_choice_the_app_turns_down_takes_the_ring_back() {
        takes = false
        draw()
        ring.performTouchInput { click(on(step)) }
        rule.waitForIdle()
        assertEquals(listOf("l"), chosen)
        assertEquals("M, 3 of 7", spoken)
        // A tap where L was still finds L, so the ring is back on M.
        ring.performTouchInput { click(on(step)) }
        rule.waitForIdle()
        assertEquals(listOf("l", "l"), chosen)
    }

    @Test
    fun the_keyboard_moves_to_the_next_and_previous_thing_and_round() {
        draw()
        ring.performSemanticsAction(SemanticsActions.RequestFocus)
        ring.performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionUp)
            pressKey(Key.MoveEnd)
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionLeft)
            pressKey(Key.MoveHome)
        }
        rule.waitForIdle()
        assertEquals(listOf("l", "xl", "l", "3xl", "xs", "3xl", "xs"), chosen)
        assertEquals("XS, 1 of 7", spoken)
    }

    @Test
    fun a_screen_reader_hears_one_control_and_adjusts_it_past_either_end() {
        draw()
        val node = ring.fetchSemanticsNode()
        assertEquals(listOf("Size"), node.config[SemanticsProperties.ContentDescription])
        assertTrue("nothing inside it is read by itself", node.children.isEmpty())

        // What Compose sends for a screen reader's next and previous: the value it said, and one more or one less.
        fun adjust(by: Int) {
            val range = ring.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
            val one = (range.range.endInclusive - range.range.start) / (range.steps + 1)
            assertTrue("it offers this way", range.current + by * one in range.range)
            ring.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(range.current + by * one)) }
            rule.waitForIdle()
        }
        adjust(1)
        assertEquals("L, 4 of 7", spoken)
        repeat(4) { adjust(-1) }
        assertEquals("round past the first", "3XL, 7 of 7", spoken)
        adjust(1)
        assertEquals("XS, 1 of 7", spoken)
        assertEquals(listOf("l", "m", "s", "xs", "3xl", "xs"), chosen)
    }

    @Test
    fun the_page_scrolls_from_the_middle_which_turns_nothing() {
        draw()
        ring.performTouchInput {
            down(on(180.0, 0.2f))
            repeat(20) { moveBy(Offset(0f, -10.dp.toPx()), delayMillis = 8) }
            up()
        }
        rule.waitForIdle()
        assertTrue("the page scrolled", scroll.value > 0)
        assertEquals(emptyList<String>(), chosen)
    }

    @Test
    fun clockwise_is_next_right_to_left_too() {
        draw(direction = LayoutDirection.Rtl)
        ring.performTouchInput { click(on(step)) }
        rule.waitForIdle()
        assertEquals(listOf("l"), chosen)
    }

    @Test
    fun one_that_is_off_takes_nothing() {
        enabled = false
        draw()
        ring.performTouchInput { click(on(step)) }
        rule.waitForIdle()
        assertEquals(emptyList<String>(), chosen)
        val config = ring.fetchSemanticsNode().config
        assertTrue(config.contains(SemanticsProperties.Disabled))
        assertNull(config.getOrNull(SemanticsActions.SetProgress))
    }

    @Test
    fun a_touch_the_system_takes_away_picks_nothing_and_the_next_one_still_works() {
        draw()
        ring.performTouchInput {
            down(on(step))
            cancel()
        }
        rule.waitForIdle()
        assertEquals(emptyList<String>(), chosen)
        ring.performTouchInput { click(on(step)) }
        rule.waitForIdle()
        assertEquals(listOf("l"), chosen)
    }

    @Test
    fun every_theme_and_mode_reads() {
        val bad = mutableListOf<String>()
        for (name in OuroThemeName.entries) for (dark in listOf(false, true)) for (increased in listOf(false, true)) {
            val look = OuroLook.of(name, dark, increased)
            for (surface in listOf(look.colors.background, look.colors.card)) {
                val p = OuroRingPaint.of(look, surface)
                val where = "${name.id} dark=$dark increased=$increased"
                if (OuroColor.contrast(p.mark, p.surface) < look.textContrast - 0.01) bad += "$where mark"
                if (OuroColor.contrast(p.topMark, p.topFill) < look.textContrast - 0.01) bad += "$where top mark"
                if (OuroColor.contrast(p.edge, p.surface) < 2.99) bad += "$where edge"
                if (OuroColor.contrast(p.ring, p.surface) < 2.99) bad += "$where focus ring"
            }
        }
        assertEquals(emptyList<String>(), bad)
    }
}
