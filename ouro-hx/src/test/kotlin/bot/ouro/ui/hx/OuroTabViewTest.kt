package bot.ouro.ui.hx

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroScreenRules
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class OuroTabViewTest {
    @get:Rule val rule = createComposeRule()
    private val catalog = OuroScreenRules.screenCatalog()

    private fun page(id: String) = ComposedNode("$id-page", "Screen.Page", mapOf("title" to id), (1..50).map {
        ComposedNode("$id-$it", "Screen.Button", mapOf("label" to "$id row $it"), emptyList())
    })
    private fun tree(current: String = "feed", feed: ComposedNode? = page("feed"), me: ComposedNode? = page("me")) = ComposedNode(
        "main", "Screen.TabView", mapOf("label" to "Main", "current" to current),
        listOf(ComposedNode("feed", "Screen.Tab", mapOf("label" to "Feed", "icon" to "chat"), listOfNotNull(feed)),
            ComposedNode("me", "Screen.Tab", mapOf("label" to "Me", "icon" to "person"), listOfNotNull(me))),
    )

    @Test
    fun a_deferred_answer_does_not_hold_up_selection_or_let_an_old_tree_move_somebody() {
        var latest by mutableStateOf(tree())
        val release = CompletableDeferred<Unit>()
        val calls = mutableListOf<OuroScreenEvent>()
        rule.setContent { OuroTheme { OuroScreen(catalog, latest, onEvent = { calls += it; if (calls.size == 1) release.await() }) } }
        rule.onNodeWithTag("screen.me").performTouchInput { click() }
        rule.onNodeWithTag("screen.me").assertIsSelected()
        rule.onNodeWithText("me row 1").assertExists()
        rule.onNodeWithText("feed row 1").assertDoesNotExist()
        rule.onNodeWithTag("screen.feed").performTouchInput { click() }
        rule.onNodeWithTag("screen.feed").assertIsSelected()
        latest = tree("me")
        rule.waitForIdle()
        rule.onNodeWithTag("screen.feed").assertIsSelected()
        release.complete(Unit)
        rule.waitUntil { calls.size == 2 }
        rule.waitForIdle()
        assertEquals(listOf("me", "feed"), calls.map { it.value["tab"] })
        rule.onNodeWithTag("screen.me").assertIsSelected()
    }

    @Test
    fun the_page_keeps_its_place_and_source_tree_and_current_tab_goes_to_top_without_an_event() {
        val original = tree()
        var latest by mutableStateOf(original)
        val state = OuroScreenState()
        val calls = mutableListOf<OuroScreenEvent>()
        rule.setContent { OuroTheme(reduceMotion = true) { OuroScreenDrawing(latest, emptyMap(), { calls += it }, state = state, catalog = catalog) } }
        rule.onNodeWithTag("screen.feed-30").performScrollTo()
        val before = rule.onNodeWithTag("screen.feed-30").fetchSemanticsNode().positionInRoot.y
        rule.onNodeWithTag("screen.me").performTouchInput { click() }
        latest = tree("me", feed = null)
        rule.onNodeWithTag("screen.feed").performTouchInput { click() }
        assertEquals(before, rule.onNodeWithTag("screen.feed-30").fetchSemanticsNode().positionInRoot.y, 1f)
        rule.onNodeWithTag("screen.feed-30").performTouchInput { click() }
        assertSame(original, calls.last().drawn)
        val page = page("feed")
        latest = tree("me", feed = page.copy(children = listOf(ComposedNode("new-row", "Text", mapOf("text" to "New today"), emptyList())) + page.children))
        assertEquals("the same row stays put when its page comes back in a later tree", before, rule.onNodeWithTag("screen.feed-30").fetchSemanticsNode().positionInRoot.y, 1f)
        rule.onNodeWithTag("screen.feed").performTouchInput { click() }
        rule.onNodeWithTag("screen.feed-1").assertIsDisplayed()
        assertEquals(listOf("select", "select", "press"), calls.map { it.name })
        rule.runOnIdle { state.answer("main") }
        rule.onNodeWithTag("screen.feed").assertIsSelected()
        rule.runOnIdle { state.refuse("main") }
        rule.onNodeWithTag("screen.me").assertIsSelected()
    }

    @Test
    fun pressing_the_newly_visible_tab_again_does_not_send_a_second_select() {
        val calls = mutableListOf<OuroScreenEvent>()
        rule.setContent { OuroTheme { OuroScreenDrawing(tree(), emptyMap(), { calls += it }, catalog = catalog) } }
        val click = rule.onNodeWithTag("screen.me").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnIdle { click(); click() }
        rule.onNodeWithTag("screen.me").assertIsSelected()
        assertEquals(listOf("me"), calls.map { it.value["tab"] })
    }

    @Test
    fun removing_the_pending_tab_uses_the_new_trees_current_tab() {
        var latest by mutableStateOf(tree())
        rule.setContent { OuroTheme { OuroScreenDrawing(latest, emptyMap(), {}, catalog = catalog) } }
        rule.onNodeWithTag("screen.me").performTouchInput { click() }
        val other = ComposedNode("pals", "Screen.Tab", mapOf("label" to "Pals", "icon" to "people"), emptyList())
        latest = tree().copy(children = listOf(tree().children.first(), other))
        rule.onNodeWithTag("screen.feed").assertIsSelected()
        rule.onNodeWithTag("screen.me").assertDoesNotExist()
    }

    @Test
    fun keyboard_focus_and_semantic_selection_use_the_native_items() {
        lateinit var mode: InputModeManager
        val calls = mutableListOf<OuroScreenEvent>()
        rule.setContent {
            mode = LocalInputModeManager.current
            OuroTheme { OuroScreenDrawing(tree(), emptyMap(), { calls += it }, catalog = catalog) }
        }
        rule.runOnIdle { mode.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithTag("screen.me").performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        rule.onNodeWithTag("screen.me").performKeyInput { pressKey(Key.Enter) }
        rule.onNodeWithTag("screen.me").assertIsSelected().assertIsFocused()
        rule.onNodeWithTag("screen.feed").performSemanticsAction(SemanticsActions.OnClick) { it() }
        rule.onNodeWithTag("screen.feed").assertIsSelected()
        assertEquals(listOf("keyboard", "assistive-technology"), calls.map { it.message["origin"] })
    }

    @Test
    fun an_empty_tab_waits_a_second_before_announcing_loading() {
        rule.setContent { OuroTheme(reduceMotion = true) { OuroScreenDrawing(tree(me = null), emptyMap(), {}, catalog = catalog) } }
        rule.onNodeWithTag("screen.me").performSemanticsAction(SemanticsActions.OnClick) { it() }
        rule.onNodeWithTag("screen.me").assertIsSelected()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithTag("screen.me").assertIsSelected()
        rule.onNodeWithContentDescription("Loading").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(700)
        rule.onNodeWithContentDescription("Loading").assertExists()
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("screen.feed").performSemanticsAction(SemanticsActions.OnClick) { it() }
        rule.onNodeWithTag("screen.feed").assertIsSelected()
    }

    @Test
    fun a_spoken_override_does_not_change_the_words_under_the_symbol() {
        val original = tree()
        val feed = original.children.first().copy(props = original.children.first().props + ("@label" to "Feed, latest posts"))
        rule.setContent { OuroTheme { OuroScreenDrawing(original.copy(children = listOf(feed, original.children.last())), emptyMap(), {}, catalog = catalog) } }
        rule.onNodeWithText("Feed").assertExists()
        rule.onNodeWithContentDescription("Feed, latest posts").assertIsSelected()
        rule.onNodeWithText("Feed, latest posts").assertDoesNotExist()
    }

    @Test
    fun a_touch_is_not_reported_as_a_key_after_keyboard_navigation() {
        val calls = mutableListOf<Map<String, Any?>>()
        lateinit var mode: InputModeManager
        rule.setContent {
            mode = LocalInputModeManager.current
            OuroTheme { OuroScreenDrawing(tree(), emptyMap(), { calls += it.message }, catalog = catalog) }
        }
        rule.runOnIdle { mode.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithTag("screen.me").performTouchInput { click() }
        rule.onNodeWithTag("screen.me").assertIsSelected()
        assertEquals(listOf("pointer"), calls.map { it["origin"] })
    }

    @Test
    fun a_retained_pages_dialog_does_not_open_over_another_tab() {
        val parts = mapOf("App.Question" to mapOf(
            "description" to "A question over its page.", "namedBy" to "title", "covers" to true,
            "props" to mapOf("title" to mapOf("description" to "Its name.", "required" to true, "type" to mapOf("kind" to "string"))),
        ))
        val c = OuroScreenRules.screenCatalog(parts)
        val question = ComposedNode("question", "App.Question", mapOf("title" to "Delete this page?"), emptyList())
        var latest by mutableStateOf(tree(me = page("me").copy(children = listOf(question))))
        rule.setContent {
            OuroTheme { OuroScreenDrawing(latest, mapOf("App.Question" to {
                OuroConfirmDialog(open = true, onConfirm = {}, onClose = {}, title = props["title"] as String, confirmLabel = "Delete")
            }), {}, catalog = c) }
        }
        rule.onNodeWithText("Delete this page?").assertDoesNotExist()
        rule.onNodeWithText("feed row 1").assertIsDisplayed()
        latest = latest.copy(props = latest.props + ("current" to "me"))
        rule.onNodeWithText("Delete this page?").assertExists()
        latest = latest.copy(props = latest.props + ("current" to "feed"))
        rule.onNodeWithText("Delete this page?").assertDoesNotExist()
        rule.onNodeWithText("feed row 1").assertIsDisplayed()
    }

    @Test
    fun back_selects_the_first_tab() {
        lateinit var activity: ComponentActivity
        val calls = mutableListOf<OuroScreenEvent>()
        rule.setContent {
            activity = LocalContext.current as ComponentActivity
            OuroTheme { OuroScreenDrawing(tree("me"), emptyMap(), { calls += it }, catalog = catalog) }
        }
        rule.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("screen.feed").assertIsSelected()
        assertEquals(listOf("feed"), calls.map { it.value["tab"] })
    }

    @Test
    @Config(qualifiers = "w840dp-h891dp-xhdpi")
    fun a_wide_window_uses_the_native_rail() {
        rule.setContent { OuroTheme { OuroScreenDrawing(tree(), emptyMap(), {}, catalog = catalog) } }
        rule.onNodeWithTag("screen.navigation.rail").assertExists()
        rule.onNodeWithTag("screen.navigation.bar").assertDoesNotExist()
        rule.onNodeWithTag("screen.me").performTouchInput { click() }
        rule.onNodeWithTag("screen.me").assertIsSelected()
    }

    @Test
    fun the_last_row_scrolls_clear_of_the_native_navigation_bar() {
        rule.setContent { OuroTheme { OuroScreenDrawing(tree(), emptyMap(), {}, catalog = catalog) } }
        rule.onNodeWithTag("screen.feed-50").performScrollTo().assertIsDisplayed()
        val last = rule.onNodeWithTag("screen.feed-50").fetchSemanticsNode().boundsInRoot
        val bar = rule.onNodeWithTag("screen.navigation.bar").fetchSemanticsNode().boundsInRoot
        assertTrue("the whole last control is above the navigation", last.bottom <= bar.top)
    }

    private fun keyboardTabsFollowThePage() {
        lateinit var mode: InputModeManager
        rule.setContent {
            mode = LocalInputModeManager.current
            OuroTheme { OuroScreenDrawing(tree(), emptyMap(), {}, catalog = catalog) }
        }
        rule.runOnIdle { mode.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithTag("screen.feed-50").performScrollTo()
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        rule.onNodeWithTag("screen.feed-50").performKeyInput { pressKey(Key.Tab) }
        rule.onNodeWithTag("screen.feed").assertIsFocused()
        rule.onNodeWithTag("screen.feed").performKeyInput { pressKey(Key.Tab) }
        rule.onNodeWithTag("screen.me").assertIsFocused()
    }

    @Test fun keyboard_tabs_follow_the_page_in_a_narrow_window() = keyboardTabsFollowThePage()
    @Test @Config(qualifiers = "w840dp-h891dp-xhdpi") fun keyboard_tabs_follow_the_page_in_a_wide_window() = keyboardTabsFollowThePage()
}
