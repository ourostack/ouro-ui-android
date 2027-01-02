package bot.ouro.ui.hx

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.composed.OuroScreenRules
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val released = ComposedJson.parse(File("../vendor/core/page.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>
private val screens = released["screens"] as Map<*, *>
private val fades = (released["fades"] as List<*>).map { it as Map<*, *> }
private val catalog = OuroScreenRules.screenCatalog()

private fun stepsOf(case: Map<*, *>) = (case["steps"] as List<*>).map { it as Map<*, *> }
private fun canBeDrawn(case: Map<*, *>) = stepsOf(case).all { step ->
    val screen = (step["do"] as Map<*, *>)["screen"] ?: return@all true
    OuroScreenRules.screenTreeProblems(catalog, screens[screen]).isEmpty()
}

/** Core's fades, on the real controls. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ScreenFadesCaseTest(private val why: String) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = fades.filter(::canBeDrawn).map { arrayOf<Any>(it["why"] as String) }
    }

    @get:Rule val rule = createComposeRule()

    private var tree by mutableStateOf<Any?>(null)
    private var reduce by mutableStateOf(false)

    private fun there(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** The id of the page whose title has the focus, or of the part that has it. */
    private fun focused(): String? {
        var at: SemanticsNode? = rule.onAllNodes(isFocused()).fetchSemanticsNodes().singleOrNull()
        while (at != null) {
            at.config.getOrNull(SemanticsProperties.TestTag)?.takeIf { it.startsWith("screen.") }?.let { return it.removePrefix("screen.") }
            at = at.parent
        }
        return null
    }

    @Test
    fun released_case() {
        val case = fades.single { it["why"] == why }
        val ids = stepsOf(case).flatMap { (it["pages"] as List<*>) + (it["uses"] as List<*>) }.toSet()
        rule.mainClock.autoAdvance = false
        for ((i, step) in stepsOf(case).withIndex()) {
            val at = "$why, step $i"
            val before = if (i == 0) null else focused()
            val action = step["do"] as Map<*, *>
            action["screen"]?.let { tree = screens[it] }
            if (action["reducedMotion"] == true) reduce = true
            (action["type"] as? Map<*, *>)?.let { rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("screen.${it["id"]}"))).performTextInput(it["text"] as String) }
            if (i == 0) rule.setContent { OuroTheme(dark = false, increasedContrast = false, reduceMotion = reduce) { OuroScreen(catalog, tree, onEvent = {}) } }
            // With the clock held, the new tree is only taken up here.
            rule.waitForIdle()
            // A few frames in, or well past the end.
            rule.mainClock.advanceTimeBy(if (action["ends"] == true) 600 else 64)
            rule.waitForIdle()

            val pages = step["pages"] as List<*>
            val current = step["current"] as String
            val usable = (step["uses"] as List<*>) + current
            for (id in ids) {
                assertEquals("$at: $id can be used", id in usable, there("screen.$id"))
                assertEquals("$at: $id is only still drawn", id in pages && id != current, there("screen.fading.$id"))
            }
            if ("focus" in step) assertEquals("$at: the focus", step["focus"] ?: before, focused())
            for ((id, text) in (step["typed"] as? Map<*, *>).orEmpty()) {
                val field = rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("screen.$id"))).fetchSemanticsNode()
                assertEquals("$at: $id says", text, field.config[SemanticsProperties.EditableText].text)
            }
        }
    }
}

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ScreenFadesTest {
    @get:Rule val rule = createComposeRule()

    private val join = screens["first run"]
    private val joinAgain = screens["first run, fading in"]
    private val ask = screens["last question, fading in"]
    private var tree by mutableStateOf<Any?>(join)
    private val heard = mutableListOf<String>()

    /** What [probe] noticed by itself, whether or not the app heard of it. */
    private val noticed = mutableListOf<String>()
    private val appCatalog = OuroScreenRules.screenCatalog(
        mapOf(
            "App.Probe" to mapOf("description" to "Notices presses and focus.", "props" to emptyMap<String, Any?>()),
            "App.Paint" to mapOf("description" to "A square of one colour.", "props" to mapOf("colour" to mapOf("description" to "Which.", "required" to true, "type" to mapOf("kind" to "string")))),
            "App.Count" to mapOf("description" to "Counts its presses.", "props" to emptyMap<String, Any?>()),
        ),
    )
    private val parts: Map<String, ScreenPartRenderer> = mapOf(
        "App.Probe" to {
            Box(Modifier.testTag("probe").size(200.dp).onFocusChanged { if (it.isFocused) noticed += "focus" }.clickable { noticed += "press" })
        },
        "App.Paint" to {
            Box(Modifier.testTag("paint").size(200.dp).background(mapOf("red" to Color.Red, "green" to Color.Green, "blue" to Color.Blue).getValue(props["colour"] as String)))
        },
        "App.Count" to {
            var count by rememberSaveable { mutableStateOf(0) }
            Box(Modifier.testTag("count").size(100.dp).clickable { count += 1 }) { BasicText("count $count") }
        },
    )
    private fun page(id: String, vararg children: Any?) = node(id, "Screen.Page", mapOf("title" to id, "fadesIn" to true), *children)
    private fun painted(id: String, colour: String) = page(id, node("$id-paint", "App.Paint", mapOf("colour" to colour)))

    private lateinit var inputMode: InputModeManager

    private fun show(first: Any?, direction: LayoutDirection = LayoutDirection.Ltr) {
        tree = first
        rule.mainClock.autoAdvance = false
        rule.setContent {
            inputMode = LocalInputModeManager.current
            OuroTheme(dark = false, increasedContrast = false, reduceMotion = false) {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Box(Modifier.testTag("behind").background(Color.Magenta)) {
                        OuroScreen(appCatalog, tree, parts, modifier = Modifier.fillMaxSize(), onEvent = { heard += it.value["text"]?.let { text -> "${it.id}: $text" } ?: it.id })
                    }
                }
            }
        }
        frames(400)
    }
    private fun frames(ms: Long) {
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }
    private fun go(next: Any?, ms: Long = 64) {
        tree = next
        // With the clock held, the new tree is only taken up here.
        rule.waitForIdle()
        frames(ms)
    }
    /** A real key ends touch mode, in which no button takes the focus; one sent by a test doesn't. */
    private fun tab() {
        rule.runOnIdle { assertTrue("a keyboard is in use", inputMode.requestInputMode(InputMode.Keyboard)) }
        rule.onRoot().performKeyInput { pressKey(Key.Tab, pressDurationMillis = 0) }
    }
    private fun centre(tag: String): Offset = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.center
    private fun tap(at: Offset) {
        rule.onRoot().performTouchInput { down(at) }
        frames(32)
        rule.onRoot().performTouchInput { up() }
        frames(32)
    }
    private fun node(id: String, component: String, props: Map<String, Any?>, vararg children: Any?) =
        mapOf("id" to id, "component" to component, "props" to props, "children" to children.toList())
    private fun type(id: String, text: String) = rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("screen.$id"))).performTextInput(text)

    @Test
    fun the_cases_left_out_need_a_part_that_android_does_not_draw_yet() {
        assertEquals(
            listOf(
                "A page that shows something in it: focus goes there and skips the title",
                "From the last question to the tabs",
                "A second page during a fade fades in over both",
                "A third page after going back: the one fading out stays as it is, and doesn't come up again",
            ),
            fades.filterNot(::canBeDrawn).map { it["why"] },
        )
    }

    @Test
    fun only_the_new_page_gets_a_press_whichever_is_in_front() {
        show(join)
        val button = centre("screen.go")
        rule.onRoot().performTouchInput { down(button) }
        frames(32)
        go(ask)
        rule.onRoot().performTouchInput { up() }
        frames(32)
        assertEquals("a press that began on the old page", emptyList<String>(), heard)
        assertTrue("both buttons are in the same place", (centre("screen.yes") - button).getDistance() < 60f)
        tap(button)
        assertEquals(listOf("yes"), heard)
        // Now the old page is the one in front.
        go(joinAgain)
        tap(button)
        assertEquals(listOf("yes", "go"), heard)
    }

    @Test
    fun a_part_of_the_old_page_notices_neither_a_press_nor_the_keyboard() {
        show(page("one", node("probe", "App.Probe", emptyMap())))
        val probe = centre("probe")
        rule.onRoot().performTouchInput { down(probe) }
        frames(32)
        noticed.clear()
        go(ask, 32)
        rule.onRoot().performTouchInput { up() }
        frames(16)
        assertEquals("a press that began before the fade", emptyList<String>(), noticed)
        repeat(4) {
            tab()
            frames(16)
            rule.onNodeWithTag("screen.yes").assertIsFocused()
        }
        assertTrue("still fading", rule.onAllNodes(hasTestTag("screen.fading.one")).fetchSemanticsNodes().isNotEmpty())
        assertEquals("Tab", emptyList<String>(), noticed)
    }

    private fun shot(): ImageBitmap = rule.onNodeWithTag("behind").captureToImage()
    private fun differ(a: ImageBitmap, b: ImageBitmap): Boolean {
        val one = a.toPixelMap()
        val two = b.toPixelMap()
        return (0 until one.height step 2).any { y -> (0 until one.width step 2).any { x -> one[x, y] != two[x, y] } }
    }

    @Test
    fun it_fades_and_what_is_behind_the_pages_never_shows() {
        show(join)
        val before = shot()
        val background = before.toPixelMap().let { it[it.width / 2, it.height - 40] }
        assertNotEquals(Color.Magenta, background)
        go(ask, 48)
        val during = shot()
        assertTrue("partway from the page before", differ(before, during))
        assertEquals(background, during.toPixelMap().let { it[it.width / 2, it.height - 40] })
        frames(600)
        assertFalse(rule.onAllNodes(hasTestTag("screen.fading.join")).fetchSemanticsNodes().isNotEmpty())
        val after = shot()
        assertTrue("and not there yet", differ(during, after))
        assertEquals(background, after.toPixelMap().let { it[it.width / 2, it.height - 40] })
    }

    private fun colour(at: Offset) = shot().toPixelMap()[at.x.toInt(), at.y.toInt()]

    /** Full pages over one another always add up to one whole colour: more means that what is behind them shows. */
    private fun whole(colour: Color) = assertEquals("$colour", 1f, colour.red + colour.green + colour.blue, 0.03f)

    @Test
    fun going_back_and_a_third_page_go_on_from_what_was_drawn() {
        show(painted("one", "red"))
        val at = centre("paint")
        go(painted("two", "green"))
        val first = colour(at)
        whole(first)
        assertTrue("$first is partway", first.green in 0.05f..0.95f)
        go(painted("one", "red"), 48)
        val back = colour(at)
        whole(back)
        assertTrue("$back goes back from $first", back.green > 0f && back.green <= first.green + 0.1f)
        go(painted("three", "blue"), 48)
        val third = colour(at)
        whole(third)
        assertTrue("$third has all three", third.red > 0f && third.green > 0f && third.blue > 0f)
        for (id in listOf("one", "two")) rule.onNodeWithTag("screen.fading.$id").assertExists()
        frames(600)
        assertEquals(Color.Blue, colour(at))
        for (id in listOf("one", "two")) rule.onNodeWithTag("screen.fading.$id").assertDoesNotExist()
    }

    @Test
    fun a_narrow_root_stays_where_it_is_while_a_page_fades_in_over_it() {
        show(node("one", "Stack", emptyMap(), node("paint", "App.Paint", mapOf("colour" to "red"))), LayoutDirection.Rtl)
        val at = centre("paint")
        val middle = rule.onRoot().fetchSemanticsNode().size.width / 2f
        assertTrue("it is at the right", at.x > middle)
        go(ask, 32)
        val during = colour(at)
        assertTrue("$during still has red in it", during.red > during.blue + 0.1f)
    }

    /** Where Android makes the screen again, such as when a phone is turned. */
    private fun comesBack(fadeFirst: Boolean) {
        val rows = (1..40).map { node("r$it", "Text", mapOf("text" to "Row $it")) }
        val long = page("long", node("count", "App.Count", emptyMap()), *rows.toTypedArray())
        tree = if (fadeFirst) join else long
        val restoring = StateRestorationTester(rule)
        restoring.setContent { OuroTheme(dark = false, increasedContrast = false, reduceMotion = false) { OuroScreen(appCatalog, tree, parts, onEvent = {}) } }
        tree = long
        rule.waitForIdle()
        rule.onNodeWithTag("count").performClick()
        rule.onNodeWithText("count 1").assertExists()
        rule.onNodeWithTag("screen.r40").performScrollTo()
        rule.waitForIdle()
        val before = rule.onNodeWithTag("screen.r40").fetchSemanticsNode().positionInRoot.y
        restoring.emulateSavedInstanceStateRestore()
        assertEquals(before, rule.onNodeWithTag("screen.r40").fetchSemanticsNode().positionInRoot.y, 1f)
        rule.onNodeWithText("count 1").assertExists()
    }

    @Test
    fun the_scroll_place_and_what_a_part_saved_come_back_with_the_screen() = comesBack(fadeFirst = false)

    @Test
    fun they_come_back_on_a_page_that_faded_in_too() = comesBack(fadeFirst = true)

    @Test
    fun what_was_typed_on_the_old_page_is_sent_once_as_it_goes() {
        show(screens["name, fading in"])
        type("nick", "Kip")
        frames(32)
        assertEquals(emptyList<String>(), heard)
        go(ask)
        assertEquals(listOf("nick: Kip"), heard)
        frames(1500)
        assertEquals(listOf("nick: Kip"), heard)
    }

    @Test
    fun a_field_that_both_pages_have_goes_on_with_what_was_typed() {
        val field = node("nick", "Screen.TextField", mapOf("label" to "Name"))
        show(node("one", "Screen.Page", mapOf("title" to "One"), field))
        type("nick", "Kip")
        // The pause after typing ends while the old page is still drawn.
        frames(250)
        go(node("two", "Screen.Page", mapOf("title" to "Two", "fadesIn" to true), field))
        assertEquals("Kip", rule.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        frames(1500)
        assertEquals("only the new page sends it", listOf("nick: Kip"), heard)
    }

    private val naming = AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED or AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE

    /** Turns a screen reader on, and gives back how often it has been told of the focus or of a page's name. */
    private fun screenReader(): () -> Int {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).apply {
            setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
            setEnabled(true)
            setTouchExplorationEnabled(true)
        }
        return {
            rule.runOnIdle {
                shadowOf(manager).sentAccessibilityEvents.count {
                    it.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED && it.className != null ||
                        it.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && it.contentChangeTypes and naming != 0
                }
            }
        }
    }

    @Test
    fun a_screen_reader_hears_the_new_title_once_and_nothing_at_the_end() {
        val told = screenReader()
        show(join)
        val before = told()
        go(ask)
        frames(150)
        assertEquals("the title, once", before + 1, told())
        frames(1500)
        assertEquals("the end of the fade says nothing", before + 1, told())
        go(page("two", node("text", "Text", mapOf("text" to "Later"))), 1500)
        val arrived = told()
        go(node("two", "Screen.Page", mapOf("title" to "All done", "fadesIn" to true), node("text", "Text", mapOf("text" to "Later"))), 1500)
        assertEquals("a title that changes later is told", arrived + 1, told())
    }

    @Test
    fun a_page_with_no_bar_is_named_once_and_keeps_its_name_without_being_a_stop_for_tab() {
        val told = screenReader()
        show(join)
        val before = told()
        go(screens["last question with no bar, fading in"], 1500)
        assertEquals("the page's name, once", before + 1, told())
        rule.onNode(isFocused()).assert(hasContentDescription("One more thing"))
        tab()
        frames(64)
        rule.onNodeWithTag("screen.yes").assertIsFocused()
        rule.onNode(hasContentDescription("One more thing")).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
    }

    @Test
    fun a_later_tree_never_takes_the_focus_from_who_is_typing() {
        val heading = node("h", "Heading", mapOf("text" to "Who are you?", "level" to 1))
        val field = node("nick", "Screen.TextField", mapOf("label" to "Name"))
        fun page(bar: Boolean, vararg children: Any?) = node("two", "Screen.Page", mapOf("title" to "Name", "fadesIn" to true, "hideTitle" to !bar), *children)
        show(join)
        go(page(false, heading, field), 1500)
        rule.onNodeWithTag("screen.h").assertIsFocused()
        type("nick", "Kip")
        frames(64)
        for (next in listOf(page(false, field), page(false, heading, field), page(true, field), page(false, field))) {
            go(next, 200)
            rule.onNode(hasSetTextAction()).assertIsFocused()
        }
    }

    @Test
    fun a_heading_that_takes_the_focus_says_its_own_words_and_the_page_still_has_its_name() {
        show(join)
        go(screens["last question with a heading and no bar, fading in"], 1500)
        rule.onNodeWithTag("screen.one-more").assertIsFocused()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "One more thing")).assertExists()
    }

    @Test
    fun a_page_keeps_its_name_when_the_heading_that_said_it_changes_its_words() {
        fun page(words: String) = node("two", "Screen.Page", mapOf("title" to "Hello", "fadesIn" to true, "hideTitle" to true), node("h", "Heading", mapOf("text" to words, "level" to 1)))
        val named = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Hello")
        show(join)
        go(page("Hello"), 1500)
        rule.onNode(named).assertDoesNotExist()
        go(page("Hello Kip"), 200)
        rule.onNode(named).assertExists()
    }
}
