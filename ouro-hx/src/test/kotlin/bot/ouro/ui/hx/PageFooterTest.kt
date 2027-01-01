package bot.ouro.ui.hx

import android.app.Activity
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.composed.OuroScreenRules
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** At one pixel to a dp, so that the numbers are those of core's cases. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-mdpi")
class PageFooterTest {
    @get:Rule val rule = createComposeRule()

    private lateinit var view: View
    private lateinit var modes: InputModeManager

    /** Buttons and rows take the focus from a keyboard, and not while the screen is being touched. */
    private fun withKeyboard() = rule.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }

    private fun insets(clock: Int = 0, home: Int = 0, keyboard: Int = 0) {
        rule.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                view,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, clock, 0, 0))
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, home))
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
                    .setVisible(WindowInsetsCompat.Type.ime(), keyboard > 0)
                    .build(),
            )
        }
        rule.waitForIdle()
    }

    private fun at(tag: String): SemanticsNode = rule.onNodeWithTag(tag).fetchSemanticsNode()
    /** Where it is, also where it doesn't show. */
    private fun place(tag: String) = at(tag).let { Rect(it.positionInRoot, Offset(it.positionInRoot.x + it.size.width, it.positionInRoot.y + it.size.height)) }
    private fun scrolled() = at("page.scroll").config[SemanticsProperties.VerticalScrollAxisRange]
    private fun scroll(by: Float) {
        rule.onNodeWithTag("page.scroll").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, by) }
        rule.waitForIdle()
    }

    private fun node(id: String, component: String, vararg props: Pair<String, Any?>) = mapOf("id" to id, "component" to component, "props" to mapOf(*props), "children" to emptyList<Any?>())
    private fun rows(n: Int) = (1..n).map { node("r$it", "Screen.Item", "title" to "Row $it", "pressable" to true) }
    private val go = node("go", "Screen.Button", "label" to "Go")
    private fun page(children: List<Any?>, vararg props: Pair<String, Any?>) =
        mapOf("id" to "page", "component" to "Screen.Page", "props" to mapOf("title" to "Today", "footer" to listOf("go")) + props, "children" to children + go)

    private fun show(height: Int, tree: () -> Any?) {
        rule.setContent {
            view = LocalView.current
            modes = LocalInputModeManager.current
            OuroTheme(dark = false, increasedContrast = false) { Box(Modifier.fillMaxWidth().height(height.dp)) { OuroScreen(OuroScreenRules.screenCatalog(), tree(), onEvent = {}) } }
        }
        rule.waitForIdle()
    }

    @Test
    fun it_is_where_every_released_case_puts_it() {
        val cases = ((ComposedJson.parse(File("../vendor/core/page.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>)["footers"] as List<*>).map { it as Map<*, *> }
        assertEquals(16, cases.size)
        fun number(of: Any?, key: String) = ((of as Map<*, *>)[key] as Number).toInt()
        var case by mutableStateOf(cases[0])
        val home = 20
        // Sixteen above and below what the page holds, and eight above and below what the footer does.
        rule.setContent {
            view = LocalView.current
            key(case) {
                val room = case["room"]
                val bar = number(room, "top") in BARS
                OuroTheme {
                    Box(Modifier.fillMaxWidth().height(number(room, "height").dp)) {
                        OuroPage(
                            "Today", hideTitle = !bar,
                            footer = { Box(Modifier.height((number(room, "footer") - 16 - if (number(room, "keyboard") == 0) home else 0).dp)) },
                        ) { Box(Modifier.testTag("held").fillMaxWidth().height((number(room, "content") - 32).dp)) }
                    }
                }
            }
        }
        for (c in cases) {
            val why = c["why"] as String
            val room = c["room"]
            val place = c["place"]
            val top = number(room, "top")
            case = c
            insets(clock = if (top in BARS) top - 44 else top, home = home, keyboard = number(room, "keyboard"))
            assertEquals(why, top.toFloat(), place("page.scroll").top, 0f)
            assertEquals(why, number(room, "footer"), at("page.footer").size.height)
            assertEquals(why, number(place, "from").toFloat(), place("page.footer").top, 0f)
            val scrolls = number(place, "scrolls").toFloat()
            assertEquals(why, scrolls, scrolled().maxValue(), 0f)
            scroll(5000f)
            val end = place("page.footer")
            assertEquals(why, (number(room, "height") - number(room, "keyboard")).toFloat(), end.bottom, 0f)
            assertTrue("$why: the last thing is clear of the footer", place("held").bottom + 16 <= end.top)
            if (scrolls > 0 && (place as Map<*, *>)["stays"] == true) {
                scroll(-5000f)
                assertEquals("$why: it stays while the page scrolls", end.top, place("page.footer").top, 0f)
            }
        }
    }

    @Test
    fun it_stays_put_when_what_is_above_it_grows() {
        var tree by mutableStateOf(page(rows(1)))
        show(800) { tree }
        val before = place("screen.go")
        tree = page(rows(5))
        rule.waitForIdle()
        assertEquals(before, place("screen.go"))
        tree = page(rows(50))
        rule.waitForIdle()
        assertEquals(before, place("screen.go"))
    }

    @Test
    fun what_takes_the_focus_scrolls_clear_of_it() {
        show(800) { page(rows(40)) }
        withKeyboard()
        rule.onNodeWithTag("screen.r30").requestFocus()
        rule.onNodeWithTag("screen.r30").assertIsFocused()
        assertTrue(place("screen.r30").bottom <= place("page.footer").top)
        rule.onNodeWithTag("screen.go").requestFocus()
        rule.waitForIdle()
        assertTrue("the footer was in view already", place("screen.r30").bottom <= place("page.footer").top)
    }

    @Test
    fun the_field_being_typed_in_stays_above_it_and_the_keyboard() = typeIn(800, 300, stays = true)

    @Test
    fun the_field_being_typed_in_stays_in_view_on_a_phone_on_its_side() = typeIn(393, 200, stays = false)

    private fun typeIn(height: Int, keyboard: Int, stays: Boolean) {
        show(height) { page(rows(20) + node("name", "Screen.TextField", "label" to "Name")) }
        insets(home = 20)
        scroll(5000f)
        val field = hasSetTextAction()
        rule.onNode(field).requestFocus()
        insets(home = 20, keyboard = keyboard)
        rule.onNode(field).assertIsFocused()
        val typed = rule.onNode(field).fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }
        val footer = place("page.footer")
        if (stays) assertEquals((height - keyboard).toFloat(), footer.bottom, 0f)
        assertTrue("$typed", typed <= if (stays) footer.top else (height - keyboard).toFloat())
        assertTrue(typed > place("page.scroll").top)
        insets(home = 20)
        assertEquals(height.toFloat(), place("page.footer").bottom, 0f)
        rule.onNode(field).assertIsFocused()
    }

    @Test
    fun it_keeps_its_button_and_the_focus_in_view_when_it_starts_to_scroll() {
        show(393) { page(rows(20)) }
        withKeyboard()
        insets(home = 20)
        scroll(120f)
        val button = at("screen.go").id
        rule.onNodeWithTag("screen.go").requestFocus()
        insets(home = 20, keyboard = 200)
        rule.onNodeWithTag("screen.go").assertIsFocused()
        assertEquals(button, at("screen.go").id)
        val place = place("screen.go")
        assertTrue("$place", place.top >= 44 && place.bottom <= 193)
        insets(home = 20)
        rule.onNodeWithTag("screen.go").assertIsFocused()
        assertEquals(393f, place("page.footer").bottom, 0f)
    }

    @Test
    fun without_the_focus_the_page_keeps_its_place_when_it_starts_to_scroll() {
        show(393) { page(rows(20)) }
        scroll(120f)
        insets(keyboard = 200)
        assertEquals(120f, scrolled().value(), 0f)
        insets()
        assertEquals(120f, scrolled().value(), 0f)
    }

    @Test
    fun once_it_scrolls_the_page_is_scrolled_from_it_by_touch_focus_and_a_screen_reader() {
        show(393) { page(rows(4)) }
        withKeyboard()
        insets(keyboard = 200)
        rule.onNodeWithTag("screen.go").requestFocus()
        rule.waitForIdle()
        val bottom = scrolled().value()
        assertTrue("the focus came into view", place("screen.go").bottom <= 193)
        rule.onNodeWithTag("page.footer").performTouchInput { swipe(center, center + Offset(0f, 90f), 400) }
        rule.waitForIdle()
        assertTrue("dragged", scrolled().value() < bottom)
        var holder = at("screen.go").parent
        while (holder != null && holder.config.getOrNull(SemanticsActions.ScrollBy) == null) holder = holder.parent
        rule.runOnUiThread { holder!!.config[SemanticsActions.ScrollBy].action!!(0f, 5000f) }
        rule.waitForIdle()
        assertEquals(193f, place("page.footer").bottom, 0f)
    }

    @Test
    fun the_keyboard_only_makes_a_page_shorter_when_the_app_chose_nothing() {
        rule.setContent {
            view = LocalView.current
            OuroTheme { OuroPage("Today") {} }
        }
        rule.runOnIdle {
            val mode = (view.context as Activity).window.attributes.softInputMode
            assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE, mode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST)
        }
    }

    @Test
    fun an_app_that_chose_what_its_keyboard_does_keeps_its_choice() {
        rule.setContent {
            view = LocalView.current
            (view.context as Activity).window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
            OuroTheme { OuroPage("Today") {} }
        }
        rule.runOnIdle { assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING, (view.context as Activity).window.attributes.softInputMode) }
    }

    @Test
    fun a_line_parts_it_from_the_page_until_the_end() {
        show(600) { page(rows(40)) }
        fun edge(): Int = rule.onNodeWithTag("page.footer").captureToImage().asAndroidBitmap().getPixel(200, 0)
        val background = rule.onNodeWithTag("page.footer").captureToImage().asAndroidBitmap().getPixel(200, 3)
        assertNotEquals(background, edge())
        scroll(5000f)
        assertEquals(background, edge())
    }

    @Test
    @Config(qualifiers = "w900dp-h700dp-mdpi")
    fun it_is_a_column_in_the_middle_of_a_wide_window() {
        show(700) { page(rows(1), "layout" to "edge") }
        assertEquals(560f, place("screen.go").width, 0f)
        assertEquals(170f, place("screen.go").left, 0f)
    }

    @Test
    fun without_its_bar_a_page_starts_under_the_clock_and_keeps_its_name() {
        show(800) { page(listOf(node("hello", "Heading", "text" to "Hello", "level" to 1)) + rows(30), "hideTitle" to true) }
        insets(clock = 59)
        assertEquals("Today", at("screen.page").config[SemanticsProperties.PaneTitle])
        rule.onNodeWithText("Today").assertDoesNotExist()
        assertEquals("Hello", rule.onNode(isHeading()).fetchSemanticsNode().config[SemanticsProperties.Text].single().text)
        assertEquals(59f + 16, place("screen.hello").top, 0f)
        scroll(300f)
        // What scrolls is cut off there, so nothing shows behind the clock.
        assertEquals(59f, place("page.scroll").top, 0f)
        val picture = rule.onNodeWithTag("screen.page").captureToImage().asAndroidBitmap()
        assertEquals(1, (0 until 59).flatMap { y -> (0 until 411 step 3).map { x -> picture.getPixel(x, y) } }.toSet().size)
    }

    private companion object {
        /** The heights of a clock and a bar together in the cases. The others have no bar. */
        val BARS = setOf(44, 100, 103)
    }
}
