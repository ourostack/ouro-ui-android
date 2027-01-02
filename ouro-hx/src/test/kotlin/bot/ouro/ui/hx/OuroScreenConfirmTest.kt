// A question in a tree: how it is answered, what it does to the screen behind it, and what a screen reader hears.
package bot.ouro.ui.hx

import android.view.KeyEvent
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.window.Dialog
import androidx.test.platform.app.InstrumentationRegistry
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroScreenRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class OuroScreenConfirmTest {
    @get:Rule val rule = createComposeRule()
    private val catalog = OuroScreenRules.screenCatalog()
    private val calls = mutableListOf<OuroScreenEvent>()
    private lateinit var modes: InputModeManager

    private fun node(id: String, component: String, props: Map<String, Any?> = emptyMap(), vararg children: ComposedNode) = ComposedNode(id, component, props, children.toList())
    private fun button(id: String) = node(id, "Screen.Button", mapOf("label" to id))
    private fun text(id: String) = node(id, "Text", mapOf("text" to id))
    private fun question(id: String = "sure", vararg props: Pair<String, Any?>) =
        node(id, "Screen.ConfirmDialog", mapOf("title" to "Delete recipe?", "confirmLabel" to "Delete", "tone" to "destructive") + props)
    private fun page(vararg children: ComposedNode) = node("recipes", "Screen.Page", mapOf("title" to "Recipes"), *children)

    private var tree by mutableStateOf(page(button("like")))
    private fun show(first: ComposedNode, answer: (OuroScreenEvent) -> Unit = {}) {
        tree = first
        rule.setContent {
            modes = LocalInputModeManager.current
            OuroTheme { OuroScreen(catalog, tree, onEvent = { calls += it; answer(it) }, onProblems = { assertEquals(emptyList<Any>(), it) }) }
        }
        rule.waitForIdle()
    }
    private fun next(now: ComposedNode) { rule.runOnIdle { tree = now }; rule.waitForIdle() }
    private fun useKeys() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        rule.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
    }
    private fun control(tag: String, question: String = "sure") = rule.onNode(hasTestTag("confirm-dialog.$tag") and hasAnyAncestor(hasTestTag("screen.$question")))
    private fun pressKey(tag: String, key: Key) {
        control(tag).performSemanticsAction(SemanticsActions.RequestFocus)
        control(tag).performKeyInput { pressKey(key) }
        rule.waitForIdle()
    }
    private fun said() = calls.map { Triple(it.id, it.name, it.message["origin"]) }.also { calls.clear() }

    @Test
    fun yes_and_no_by_touch_keyboard_and_screen_reader_and_it_stays_until_a_tree_leaves_it_out() {
        show(page(button("like"), question()))
        control("confirm").performTouchInput { click() }
        control("cancel").performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(listOf(Triple("sure", "confirm", "pointer"), Triple("sure", "close", "pointer")), said())
        control("confirm").performSemanticsAction(SemanticsActions.OnClick)
        control("cancel").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithTag("screen.sure").performSemanticsAction(SemanticsActions.Dismiss)
        rule.waitForIdle()
        assertEquals(listOf("confirm", "close", "close").map { Triple("sure", it, "assistive-technology") }, said())
        @Suppress("DEPRECATION")
        rule.runOnIdle { ShadowDialog.getLatestDialog().onBackPressed() }
        rule.waitForIdle()
        assertEquals("nothing says how somebody went back", listOf(Triple("sure", "close", null)), said())
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) rule.runOnIdle { ShadowDialog.getLatestDialog().dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_ESCAPE)) }
        rule.waitForIdle()
        assertEquals("Escape once it was opened by touch", listOf(Triple("sure", "close", "keyboard")), said())
        rule.onNodeWithTag("screen.sure").assertExists()
        next(page(button("like")))
        rule.onNodeWithTag("screen.sure").assertDoesNotExist()
        useKeys()
        next(page(button("like"), question()))
        pressKey("confirm", Key.Enter)
        pressKey("cancel", Key.Spacebar)
        pressKey("confirm", Key.Escape)
        assertEquals(listOf("confirm", "close", "close").map { Triple("sure", it, "keyboard") }, said())
        rule.onNodeWithTag("screen.sure").assertExists()
    }

    @Test
    fun a_second_yes_does_nothing_while_busy_and_no_still_works() {
        show(page(button("like"))) { if (it.name == "confirm") tree = page(button("like"), question("sure", "busy" to true)) }
        useKeys()
        next(page(button("like"), question()))
        val width = control("confirm").fetchSemanticsNode().size
        pressKey("confirm", Key.Enter)
        assertEquals(listOf(Triple("sure", "confirm", "keyboard")), said())
        control("confirm").assertIsFocused()
        assertEquals(width, control("confirm").fetchSemanticsNode().size)
        control("confirm").performKeyInput { pressKey(Key.Enter) }
        control("confirm").performTouchInput { click() }
        control("confirm").fetchSemanticsNode().config.getOrElseNullable(SemanticsActions.OnClick) { null }?.action?.let { rule.runOnIdle { it() } }
        rule.waitForIdle()
        assertEquals(emptyList<Any>(), said())
        pressKey("confirm", Key.Escape)
        control("cancel").performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(listOf("close", "close"), said().map { it.second })
    }

    @Test
    fun an_answer_carries_the_tree_the_person_saw() {
        val first = page(button("like"), question())
        show(first)
        control("confirm").performTouchInput { click() }
        val second = page(button("like"), question("sure", "title" to "Delete 5 recipes?"))
        next(second)
        control("confirm").performTouchInput { click() }
        rule.waitForIdle()
        assertSame(first, calls[0].drawn)
        assertSame(second, calls[1].drawn)
    }

    @Test
    fun it_takes_no_space_no_gap_and_no_line() {
        fun item(id: String, vararg children: ComposedNode) = node(id, "Screen.Item", mapOf("title" to "Maya"), *children)
        show(node("root", "Stack", emptyMap(),
            text("above"), question("a"), text("below"),
            item("plain"), item("asks", question("b")),
            node("group", "Screen.Centered", emptyMap(), question("c")), text("end"),
            node("full", "Screen.Centered", emptyMap(), text("one"), question("d"), text("two")),
        ))
        fun top(id: String) = rule.onNodeWithTag("screen.$id", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        fun height(id: String) = rule.onNodeWithTag("screen.$id", useUnmergedTree = true).fetchSemanticsNode().size.height
        fun gap(from: String, to: String) = top(to) - top(from) - height(from)
        val usual = gap("below", "plain")
        assertEquals(usual, gap("above", "below"), 0f)
        assertEquals(height("plain"), height("asks"))
        assertEquals("a centred group with only a question in it", usual, gap("asks", "end"), 0f)
        assertEquals(usual, gap("one", "two"), 0f)
        for (id in listOf("a", "b", "c", "d")) rule.onNodeWithTag("screen.$id").assertExists()
    }

    private fun onTop(id: String) = rule.runOnIdle {
        val root = rule.onNodeWithTag("screen.$id").fetchSemanticsNode().root as ViewRootForTest
        assertSame("$id is on top", ShadowDialog.getLatestDialog().window!!.decorView, root.view.rootView)
    }

    @Test
    fun the_last_question_in_the_tree_is_on_top_whichever_came_first() {
        show(page(question("sure"), question("leave", "title" to "Leave?")))
        onTop("leave")
        next(page(question("leave", "title" to "Leave?")))
        next(page(question("sure"), question("leave", "title" to "Leave?")))
        onTop("leave")
        next(page(question("sure"), question("leave", "title" to "Leave?"), question("third", "title" to "Quit?")))
        onTop("third")
    }

    @Test
    fun a_question_waits_under_an_apps_own_cover_that_comes_after_it() {
        val own = OuroScreenRules.screenCatalog(mapOf("App.Note" to mapOf("description" to "A note over the page.", "namedBy" to "label", "covers" to true,
            "props" to mapOf("label" to mapOf("description" to "Its name.", "type" to mapOf("kind" to "string"), "required" to true)))))
        val parts = mapOf<String, ScreenPartRenderer>("App.Note" to { Dialog(onDismissRequest = {}) { BasicText(props["label"] as String) } })
        val note = node("note", "App.Note", mapOf("label" to "Note"))
        tree = page(question(), note)
        rule.setContent { OuroTheme { OuroScreen(own, tree, parts, onEvent = { calls += it }) } }
        rule.onNodeWithText("Note").assertExists()
        rule.onNodeWithTag("screen.sure").assertDoesNotExist()
        next(page(note, question()))
        control("cancel").performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(listOf(Triple("sure", "close", "pointer")), said())
        next(page(question()))
        rule.onNodeWithTag("screen.sure").assertExists()
        // One that waited opens under the one after it, which was open already.
        val leave = question("leave", "title" to "Leave?")
        next(page(question(), note, leave))
        rule.onNodeWithTag("screen.sure").assertDoesNotExist()
        next(page(question(), leave))
        rule.onNodeWithTag("screen.sure").assertExists()
        onTop("leave")
    }

    @Test
    fun focus_starts_on_cancel_and_goes_back_to_the_opener_or_what_took_its_place() {
        show(page(button("one"), button("two"), button("three")))
        useKeys()
        fun open() {
            rule.onNodeWithTag("screen.two").performSemanticsAction(SemanticsActions.RequestFocus)
            next(page(button("one"), button("two"), button("three"), question()))
            control("cancel").assertIsFocused()
        }
        open()
        next(page(button("one"), button("two"), button("three")))
        rule.onNodeWithTag("screen.two").assertIsFocused()
        open()
        next(page(button("one"), button("three")))
        rule.onNodeWithTag("screen.three").assertIsFocused()
    }

    @Test
    fun a_changed_description_is_said_again_once() {
        show(page(question("sure", "description" to "This can't be undone.")))
        fun spoken() = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasAnyAncestor(isDialog())).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("")
        assertEquals("the opening is read by itself", "", spoken())
        rule.mainClock.autoAdvance = false
        tree = page(question("sure", "description" to "It didn't delete. Try again."))
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(1000)
        assertEquals("It didn't delete. Try again.", spoken())
        rule.mainClock.advanceTimeBy(3000)
        assertEquals("", spoken())
    }

    @Test
    fun a_spoken_override_names_it_and_leaves_its_words() {
        show(page(question("sure", "@label" to "Delete recipe? Lemon orzo")))
        rule.onNodeWithText("Delete recipe?", useUnmergedTree = true).assertExists()
        rule.onNodeWithContentDescription("Delete recipe? Lemon orzo", useUnmergedTree = true).assertExists()
        assertEquals("Delete recipe? Lemon orzo", rule.onNodeWithTag("screen.sure").fetchSemanticsNode().config[SemanticsProperties.PaneTitle])
    }

    @Test
    fun a_question_on_another_tab_waits_until_that_tab_is_shown() {
        fun tabs(current: String) = node("main", "Screen.TabView", mapOf("label" to "Main", "current" to current),
            node("feed", "Screen.Tab", mapOf("label" to "Feed", "icon" to "chat"), node("feed-page", "Screen.Page", mapOf("title" to "Feed"), text("row"))),
            node("me", "Screen.Tab", mapOf("label" to "Me", "icon" to "person"), node("me-page", "Screen.Page", mapOf("title" to "Me"), question())))
        show(tabs("feed"))
        rule.onNodeWithTag("screen.sure").assertDoesNotExist()
        next(tabs("me"))
        rule.onNodeWithTag("screen.sure").assertExists()
        control("cancel").performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(listOf(Triple("sure", "close", "pointer")), said())
    }
}
