package bot.ouro.ui.hx

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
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

private val released = ComposedJson.parse(File("../vendor/core/fades.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>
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

    private fun show(first: Any?) {
        tree = first
        rule.mainClock.autoAdvance = false
        rule.setContent {
            OuroTheme(dark = false, increasedContrast = false, reduceMotion = false) {
                Box(Modifier.testTag("behind").background(Color.Magenta)) {
                    OuroScreen(catalog, tree, onEvent = { heard += it.value["text"]?.let { text -> "${it.id}: $text" } ?: it.id })
                }
            }
        }
        frames(400)
    }
    private fun frames(ms: Long) {
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }
    private fun go(next: Any?) {
        tree = next
        frames(64)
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
    fun the_keyboard_never_reaches_the_old_page() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        show(join)
        go(ask)
        repeat(4) {
            rule.onRoot().performKeyInput { pressKey(Key.Tab) }
            frames(16)
            rule.onRoot().performKeyInput { pressKey(Key.Enter) }
            frames(16)
        }
        assertTrue("still fading", rule.onAllNodes(hasTestTag("screen.fading.join")).fetchSemanticsNodes().isNotEmpty())
        assertEquals(setOf("yes"), heard.toSet())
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
        tree = ask
        frames(48)
        val during = shot()
        assertTrue("partway from the page before", differ(before, during))
        assertEquals(background, during.toPixelMap().let { it[it.width / 2, it.height - 40] })
        frames(600)
        assertFalse(rule.onAllNodes(hasTestTag("screen.fading.join")).fetchSemanticsNodes().isNotEmpty())
        val after = shot()
        assertTrue("and not there yet", differ(during, after))
        assertEquals(background, after.toPixelMap().let { it[it.width / 2, it.height - 40] })
    }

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
        frames(32)
        go(node("two", "Screen.Page", mapOf("title" to "Two", "fadesIn" to true), field))
        assertEquals("Kip", rule.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        frames(1500)
        assertEquals("only the new page sends it", listOf("nick: Kip"), heard)
    }

    @Test
    fun a_screen_reader_hears_the_new_title_once_and_nothing_at_the_end() {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).apply {
            setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
            setEnabled(true)
            setTouchExplorationEnabled(true)
        }
        show(join)
        fun told() = rule.runOnIdle { shadowOf(manager).sentAccessibilityEvents.count { it.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED && it.className != null } }
        val before = told()
        go(ask)
        frames(150)
        assertEquals("the title, once", before + 1, told())
        frames(1500)
        assertEquals("the end of the fade says nothing", before + 1, told())
    }
}
