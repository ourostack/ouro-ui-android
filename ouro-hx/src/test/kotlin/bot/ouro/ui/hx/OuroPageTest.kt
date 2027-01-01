package bot.ouro.ui.hx

import android.app.Activity
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.window.Dialog
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import bot.ouro.ui.hx.composed.OuroScreenRules
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class OuroPageTest {
    @get:Rule val rule = createComposeRule()

    private val catalog = OuroScreenRules.screenCatalog()
    private lateinit var view: View
    private lateinit var activity: Activity

    private fun node(id: String, component: String, props: Map<String, Any?>, children: List<Any?> = emptyList()) =
        mapOf("id" to id, "component" to component, "props" to props, "children" to children)
    private fun page(children: List<Any?>, vararg props: Pair<String, Any?>) = node("page", "Screen.Page", mapOf("title" to "Today", "refreshable" to true) + props, children)
    private fun texts(ids: Iterable<Any>) = ids.map { node("r$it", "Text", mapOf("text" to "Row $it")) }
    private fun rows(ids: Iterable<Any>) = ids.map { node("r$it", "Screen.Item", mapOf("title" to "Row $it", "pressable" to true)) }

    private fun show(tree: () -> Any?, state: OuroScreenState = OuroScreenState(), onEvent: suspend (OuroScreenEvent) -> Unit = {}) {
        rule.setContent {
            view = LocalView.current
            activity = LocalContext.current as Activity
            OuroTheme(dark = false, increasedContrast = false) { OuroScreen(catalog, tree(), onEvent = onEvent, state = state) }
        }
        rule.waitForIdle()
    }

    /** As a window hands out a key: to what has the focus, and then to whoever takes the ones nothing wanted. */
    private fun key(code: Int, meta: Int = 0): Boolean {
        var taken = false
        rule.runOnUiThread {
            val now = SystemClock.uptimeMillis()
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                val event = KeyEvent(now, now, action, code, 0, meta)
                val root = view.rootView
                val used = root.dispatchKeyEvent(event) ||
                    View::class.java.getDeclaredMethod("dispatchUnhandledKeyEvent", KeyEvent::class.java).apply { isAccessible = true }.invoke(root, event) != null
                if (action == KeyEvent.ACTION_DOWN) taken = used
            }
        }
        rule.waitForIdle()
        return taken
    }

    private fun pull() = rule.onNodeWithTag("page.scroll").performTouchInput { swipeDown(startY = 20f, endY = height * 0.8f) }
    private fun top(id: String) = rule.onNodeWithTag("screen.$id").fetchSemanticsNode().positionInRoot.y

    @Test
    fun pulling_an_action_and_the_keys_each_ask_once_and_say_how() {
        val asked = mutableListOf<Map<String, Any?>>()
        // Everything fits, and it can still be pulled.
        show({ page(texts(1..2), "refreshLabel" to "Look for new ones") }) { asked += it.message }
        pull()
        rule.waitUntil { asked.size == 1 }
        rule.waitForIdle()
        rule.onNode(isHeading()).performCustomAccessibilityActionWithLabel("Look for new ones")
        rule.waitUntil { asked.size == 2 }
        rule.waitForIdle()
        assertTrue(key(KeyEvent.KEYCODE_R, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
        rule.waitUntil { asked.size == 3 }
        rule.waitForIdle()
        assertTrue(key(KeyEvent.KEYCODE_F5))
        rule.waitUntil { asked.size == 4 }
        rule.waitForIdle()
        assertEquals(listOf("pointer", "assistive-technology", "keyboard", "keyboard").map { mapOf("id" to "page", "event" to "refresh", "origin" to it) }, asked)
    }

    @Test
    fun a_page_that_cannot_be_refreshed_has_no_pull_action_or_key() {
        val asked = mutableListOf<String>()
        show({ page(texts(1..2), "refreshable" to false) }) { asked += it.name }
        pull()
        assertFalse(key(KeyEvent.KEYCODE_F5))
        assertFalse(key(KeyEvent.KEYCODE_R))
        rule.waitForIdle()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun it_is_refreshing_until_the_app_has_answered_and_says_it_is_over() {
        val asked = mutableListOf<String>()
        val answered = CompletableDeferred<Unit>()
        var tree by mutableStateOf(page(texts(1..2), "refreshingLabel" to "Looking"))
        show({ tree }) { asked += it.name; answered.await() }
        rule.onNodeWithText("Looking").assertDoesNotExist()
        pull()
        rule.waitUntil { asked.size == 1 }
        rule.onNodeWithText("Looking").assertExists()
        pull()
        key(KeyEvent.KEYCODE_F5)
        tree = page(texts(1..2), "refreshingLabel" to "Looking", "refreshing" to true)
        answered.complete(Unit)
        rule.waitForIdle()
        rule.onNodeWithText("Looking").assertExists()
        key(KeyEvent.KEYCODE_F5)
        assertEquals("nothing is asked twice", 1, asked.size)
        tree = page(texts(1..2), "refreshingLabel" to "Looking")
        rule.waitForIdle()
        rule.onNodeWithText("Looking").assertDoesNotExist()
        pull()
        rule.waitUntil { asked.size == 2 }
    }

    @Test
    fun a_host_that_checks_for_itself_ends_the_wait_by_answering_or_refusing() {
        val state = OuroScreenState()
        val sent = mutableListOf<String>()
        rule.setContent { OuroTheme { OuroScreenDrawing(page(texts(1..2)), emptyMap(), onEvent = { sent += it.name }, state = state) } }
        pull()
        rule.onNodeWithText("Refreshing").assertExists()
        rule.runOnIdle { state.answer("page") }
        rule.onNodeWithText("Refreshing").assertDoesNotExist()
        pull()
        rule.onNodeWithText("Refreshing").assertExists()
        rule.runOnIdle { state.refuse("page") }
        rule.onNodeWithText("Refreshing").assertDoesNotExist()
        assertEquals(listOf("refresh", "refresh"), sent)
    }

    @Test
    fun new_rows_leave_the_one_being_read_where_it_is_from_the_first_frame() {
        var tree by mutableStateOf(page(rows(1..60), "layout" to "edge"))
        show({ tree })
        rule.onNodeWithTag("screen.r40").performScrollTo()
        rule.waitForIdle()
        val before = top("r40")
        rule.mainClock.autoAdvance = false
        tree = page(rows(listOf("x", "y", "z") + (1..60)), "layout" to "edge")
        rule.mainClock.advanceTimeUntil { rule.onAllNodes(hasTestTag("screen.rz")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(before, top("r40"), 1f)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(before, top("r40"), 1f)
        // The topmost one that shows has gone with some above it, and the rest stay.
        tree = page(rows((1..15) + (30..60)), "layout" to "edge")
        rule.waitForIdle()
        assertEquals(before, top("r40"), 1f)
    }

    @Test
    fun a_row_is_kept_in_a_stack_that_stays_as_tall_as_it_was() {
        fun made(ids: Iterable<Any>) = page(listOf(node("list", "Stack", emptyMap(), rows(ids))))
        var tree by mutableStateOf(made(1..60))
        show({ tree })
        rule.onNodeWithTag("screen.r40").performScrollTo()
        rule.waitForIdle()
        val before = top("r40")
        tree = made(listOf("x", "y") + (1..58))
        rule.waitForIdle()
        assertEquals(before, top("r40"), 1f)
    }

    @Test
    fun a_row_is_kept_when_what_is_left_ends_above_where_the_page_was() {
        var tree by mutableStateOf(page(rows(1..60)))
        show({ tree })
        rule.onNodeWithTag("screen.r60").performScrollTo()
        rule.waitForIdle()
        val before = top("r55")
        tree = page(rows(11..60))
        rule.waitForIdle()
        assertEquals(before, top("r55"), 1f)
    }

    @Test
    fun rows_in_a_dialog_over_the_page_are_no_rows_of_it() {
        val own = OuroScreenRules.screenCatalog(
            mapOf("App.Note" to mapOf("description" to "A note over the page.", "namedBy" to "label", "covers" to true, "props" to mapOf(
                "label" to mapOf("description" to "Its name.", "type" to mapOf("kind" to "string"), "required" to true),
                "children" to mapOf("description" to "What it says.", "type" to mapOf("kind" to "children")),
            ))),
        )
        val parts = mapOf<String, ScreenPartRenderer>("App.Note" to { Dialog(onDismissRequest = {}) { children() } })
        fun made(ids: Iterable<Any>, open: Boolean) = page(rows(ids) + if (open) listOf(node("note", "App.Note", mapOf("label" to "Note"), texts(listOf("said")))) else emptyList())
        var tree by mutableStateOf<Any?>(made(1..60, false))
        rule.setContent { OuroTheme { OuroScreen(own, tree, parts, onEvent = {}) } }
        rule.onNodeWithTag("screen.r40").performScrollTo()
        rule.waitForIdle()
        val before = top("r40")
        tree = made(1..60, true)
        rule.waitForIdle()
        rule.onNodeWithTag("screen.rsaid").assertExists()
        tree = made(listOf("x", "y") + (1..60), true)
        rule.waitForIdle()
        assertEquals(before, top("r40"), 1f)
    }

    @Test
    fun a_page_scrolls_on_after_new_rows_when_a_part_on_it_looks_up_its_own_place() {
        val own = OuroScreenRules.screenCatalog(
            mapOf("App.Banner" to mapOf("description" to "A banner that follows its place.", "namedBy" to "label", "props" to mapOf(
                "label" to mapOf("description" to "Its name.", "type" to mapOf("kind" to "string"), "required" to true),
            ))),
        )
        val parts = mapOf<String, ScreenPartRenderer>("App.Banner" to {
            Box(Modifier.layout { measurable, constraints ->
                val placed = measurable.measure(constraints)
                layout(placed.width, 40) {
                    coordinates?.positionInRoot()
                    placed.place(0, 0)
                }
            })
        })
        fun made(ids: Iterable<Any>) = page(rows(ids) + node("banner", "App.Banner", mapOf("label" to "Banner")))
        var tree by mutableStateOf<Any?>(made(1..60))
        rule.setContent {
            view = LocalView.current
            activity = LocalContext.current as Activity
            OuroTheme { OuroScreen(own, tree, parts, onEvent = {}) }
        }
        rule.onNodeWithTag("screen.r30").performScrollTo()
        rule.waitForIdle()
        val before = top("r30")
        tree = made(listOf("x", "y") + (1..60))
        rule.waitForIdle()
        assertEquals(before, top("r30"), 1f)
        assertTrue(key(KeyEvent.KEYCODE_PAGE_DOWN))
        assertTrue(top("r30") < before - 400)
    }

    @Test
    fun someone_at_the_very_top_stays_there_and_sees_the_new_rows() {
        var tree by mutableStateOf(page(rows(1..60)))
        show({ tree })
        val first = top("r1")
        tree = page(rows(listOf("x", "y") + (1..60)))
        rule.waitForIdle()
        assertEquals(first, top("rx"), 1f)
    }

    @Test
    fun the_keys_scroll_it_with_nothing_focused() {
        show({ page(texts(1..80)) })
        val start = top("r1")
        assertFalse("nowhere to go", key(KeyEvent.KEYCODE_PAGE_UP))
        assertTrue(key(KeyEvent.KEYCODE_DPAD_DOWN))
        val line = top("r1")
        assertTrue(line < start)
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        assertTrue(top("r1") < line - 400)
        assertTrue(key(KeyEvent.KEYCODE_SPACE, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON))
        assertEquals(line, top("r1"), 2f)
        assertTrue(key(KeyEvent.KEYCODE_MOVE_END))
        assertTrue(top("r80") < view.height)
        assertTrue(key(KeyEvent.KEYCODE_MOVE_HOME))
        assertEquals(start, top("r1"), 1f)
    }

    @Test
    fun the_bar_runs_behind_the_clock_and_the_words_clear_every_unsafe_area() {
        show({ page(listOf(node("row", "Screen.Item", mapOf("title" to "Maya")), node("said", "Text", mapOf("text" to "A quiet one."))), "fill" to "#6b3f1d", "layout" to "edge") })
        val bare = top("said")
        rule.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                view,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 60, 0, 0))
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(80, 0, 0, 0))
                    .build(),
            )
        }
        rule.waitForIdle()
        assertEquals(bare + 60, top("said"), 1f)
        assertTrue(rule.onNode(isHeading()).fetchSemanticsNode().boundsInRoot.top >= 60)
        assertEquals(80f, rule.onNodeWithTag("screen.said").fetchSemanticsNode().positionInRoot.x, 1f)
        assertEquals(80f, rule.onNodeWithTag("screen.row").fetchSemanticsNode().positionInRoot.x, 1f)
    }

    @Test
    fun a_coloured_bar_makes_the_clock_readable_and_gives_it_back() {
        var fill by mutableStateOf<String?>(null)
        show({ page(texts(1..2), *listOfNotNull(fill?.let { "fill" to it }).toTypedArray()) })
        fun dark() = WindowCompat.getInsetsController(activity.window, view).isAppearanceLightStatusBars
        val before = dark()
        for ((color, icons) in listOf("#6b3f1d" to false, "#f2d5a0" to true)) {
            fill = color
            rule.waitForIdle()
            assertEquals(color, icons, dark())
        }
        fill = null
        rule.waitForIdle()
        assertEquals(before, dark())
    }

    @Test
    fun a_refresh_that_returns_at_once_ends_too() {
        var times = 0
        rule.setContent { OuroTheme { OuroPage("Orders", onRefresh = { times++ }) { OuroItem("Lemons") } } }
        pull()
        rule.waitForIdle()
        rule.onNodeWithText("Refreshing").assertDoesNotExist()
        pull()
        rule.waitForIdle()
        assertEquals(2, times)
    }
}
