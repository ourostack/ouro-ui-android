// Sheet's scroll-to-drag handoff, with a local behaviour line for the cross-kit grid (not a vendored core case).
package bot.ouro.ui.hx

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h1000dp")
class SheetBodyDragTest(private val side: OuroSide, private val modal: Boolean) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}, modal={1}")
        fun cases(): List<Array<Any>> = OuroSide.entries.flatMap { side -> listOf(true, false).map { arrayOf<Any>(side, it) } }
    }

    @get:Rule
    val rule = createComposeRule()
    private val closed = mutableListOf<OuroCloseReason>()
    private val sheet get() = rule.onNodeWithTag("sheet")
    private val vertical get() = side == OuroSide.Top || side == OuroSide.Bottom

    private fun draw(scrollable: Boolean = true) {
        rule.setContent {
            var open by mutableStateOf(true)
            OuroTheme(reduceMotion = true) {
                Box(Modifier.fillMaxSize()) {
                    OuroSheet(
                        open, { closed += it; open = false }, "Cookbooks", side = side, modal = modal,
                        modifier = Modifier.width(320.dp).height(400.dp).testTag("sheet"),
                        content = {
                            Column(Modifier.height(if (scrollable) 1200.dp else 80.dp)) {
                                BasicText("Choose a cookbook")
                                OuroButton("Keep reading", {})
                            }
                        },
                    )
                }
            }
        }
        rule.waitForIdle()
        assertTrue("the body really overflows", !scrollable || scrollMax() > 0f)
    }

    private fun scrollValue() = sheet.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
    private fun scrollMax() = sheet.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
    private fun scrollTo(value: Float) {
        sheet.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, value - scrollValue()) }
        rule.waitForIdle()
    }

    private fun atDismissEdge() {
        if (side == OuroSide.Top) scrollTo(scrollMax())
    }

    private fun drag(fraction: Float, toward: Boolean = true, padding: Boolean = false) {
        sheet.performTouchInput {
            val sign = (if (side == OuroSide.Bottom || side == OuroSide.Right) 1f else -1f) * if (toward) 1f else -1f
            val start = if (vertical) Offset(if (padding) 4f else width / 2f, height * if (sign > 0) 0.3f else 0.75f)
                else Offset(width * if (sign > 0) 0.25f else 0.75f, if (padding) 4f else height / 2f)
            val delta = if (vertical) Offset(0f, sign * height * fraction) else Offset(sign * width * fraction, 0f)
            swipe(start, start + delta, durationMillis = 600)
        }
        rule.waitForIdle()
    }

    @Test
    fun body_drag_at_scroll_edge_dismisses_once() {
        try {
            draw()
            atDismissEdge()
            drag(0.5f)
            sheet.assertDoesNotExist()
            assertEquals(listOf(OuroCloseReason.Drag), closed)
            println("behaviour sheet/drag-scrollable-body: pass")
        } catch (failure: Throwable) {
            println("behaviour sheet/drag-scrollable-body: FAIL")
            throw failure
        }
    }

    @Test
    fun short_body_drag_settles_and_does_not_accumulate() {
        draw()
        atDismissEdge()
        val before = sheet.fetchSemanticsNode().boundsInRoot
        repeat(3) {
            drag(0.15f)
            sheet.assertExists()
            assertEquals(before, sheet.fetchSemanticsNode().boundsInRoot)
            assertTrue(closed.isEmpty())
        }
    }

    @Test
    fun body_scrolls_before_a_dismiss_drag_when_not_at_edge() {
        if (!vertical) return
        draw()
        scrollTo(scrollMax() / 2f)
        val before = scrollValue()
        drag(0.2f)
        sheet.assertExists()
        assertTrue(closed.isEmpty())
        assertTrue(if (side == OuroSide.Bottom) scrollValue() < before else scrollValue() > before)
    }

    @Test
    fun body_drag_away_from_edge_scrolls_without_dismissing() {
        draw()
        atDismissEdge()
        val before = scrollValue()
        drag(0.3f, toward = false)
        sheet.assertExists()
        assertTrue(closed.isEmpty())
        if (vertical) assertTrue(if (side == OuroSide.Bottom) scrollValue() > before else scrollValue() < before)
    }

    @Test
    fun padding_still_dismisses_a_scrolled_sheet() {
        draw()
        scrollTo(scrollMax() / 2f)
        drag(0.5f, padding = true)
        sheet.assertDoesNotExist()
        assertEquals(listOf(OuroCloseReason.Drag), closed)
    }

    @Test
    fun a_body_that_fits_still_dismisses() {
        draw(scrollable = false)
        drag(0.5f)
        sheet.assertDoesNotExist()
        assertEquals(listOf(OuroCloseReason.Drag), closed)
    }
}
