package bot.ouro.shop

import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import bot.ouro.ui.hx.OuroScreen
import bot.ouro.ui.hx.OuroButton
import bot.ouro.ui.hx.OuroCard
import bot.ouro.ui.hx.OuroTheme
import bot.ouro.ui.hx.ScreenPartRenderer
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroScreenRules
import bot.ouro.ui.hx.composed.ScreenCatalog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class OuroScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val catalog = OuroScreenRules.screenCatalog()

    @Test
    fun native_tabs_switch_by_touch_keyboard_and_android_accessibility_without_waiting() {
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        val state = bot.ouro.ui.hx.OuroScreenState()
        lateinit var mode: InputModeManager
        val release = CompletableDeferred<Unit>()
        fun page(id: String, title: String) = ComposedNode("$id-page", "Screen.Page", mapOf("title" to title), emptyList())
        val tree = ComposedNode("main", "Screen.TabView", mapOf("label" to "Main", "current" to "feed"), listOf(
            ComposedNode("feed", "Screen.Tab", mapOf("label" to "Feed", "icon" to "chat"), listOf(page("feed", "The Toilet"))),
            ComposedNode("me", "Screen.Tab", mapOf("label" to "Me", "icon" to "person"), listOf(page("me", "Your page"))),
        ))
        compose.setContent {
            mode = LocalInputModeManager.current
            OuroTheme { OuroScreen(catalog, tree, state = state, onEvent = { calls += it.message; release.await() }) }
        }
        compose.onNodeWithTag("screen.me").performTouchInput { click() }
        compose.onNodeWithTag("screen.me").assertIsSelected()
        compose.onNodeWithText("Your page").assertExists()
        compose.onNodeWithText("The Toilet").assertDoesNotExist()
        await { calls.size == 1 }
        compose.runOnIdle { mode.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("screen.feed").performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        compose.onNodeWithTag("screen.feed").performKeyInput { pressKey(Key.Spacebar) }
        compose.onNodeWithTag("screen.feed").assertIsSelected().assertIsFocused()
        assertTrue(pollAccessibilityButton("Me").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        compose.onNodeWithTag("screen.me").assertIsSelected()
        release.complete(Unit)
        await { calls.size == 3 }
        assertEquals(listOf("pointer", "keyboard", "assistive-technology"), calls.map { it["origin"] })
        assertEquals(listOf("me", "feed", "me"), calls.map { (it["value"] as Map<*, *>)["tab"] })
    }

    @Test
    fun button_uses_the_same_native_control_for_touch_keyboard_and_accessibility() {
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            OuroTheme {
                OuroScreen(catalog, button("place-order", "Place order"), onEvent = { calls += it.message })
            }
        }
        val target = compose.onNodeWithTag("screen.place-order")

        target.performTouchInput { click() }
        await { calls.size == 1 }

        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        target.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        target.performKeyInput { pressKey(Key.Enter) }
        await { calls.size == 2 }

        val serviceNode = pollAccessibilityButton("Place order")
        assertTrue(serviceNode.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        await { calls.size == 3 }

        assertEquals(
            listOf("pointer", "keyboard", "assistive-technology"),
            calls.map { it["origin"] },
        )
        assertEquals(List(3) { "press" }, calls.map { it["event"] })
        assertEquals(List(3) { "place-order" }, calls.map { it["id"] })
    }

    @Test
    fun reaction_ring_uses_one_press_for_touch_keyboard_and_android_accessibility() {
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        lateinit var inputMode: InputModeManager
        val reaction = ComposedNode("hands", "Screen.Reaction", mapOf("label" to "Raised hands", "emoji" to "+", "mine" to true), emptyList())
        val ring = ComposedNode("react", "Screen.ReactionRing", mapOf("label" to "React", "closeLabel" to "Close reactions"), listOf(reaction))
        compose.setContent {
            inputMode = LocalInputModeManager.current
            OuroTheme { OuroScreen(catalog, ring, onEvent = { calls += it.message }) }
        }
        val trigger = compose.onNodeWithTag("screen.react")
        trigger.performTouchInput { click() }
        assertTrue(calls.isEmpty())
        compose.onNodeWithTag("reaction.hands").performTouchInput { click() }
        await { calls.size == 1 }
        compose.onNodeWithTag("reaction-ring.window").assertDoesNotExist()
        trigger.assertIsFocused()

        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        trigger.performKeyInput { pressKey(Key.Enter) }
        compose.onNodeWithTag("reaction.hands").assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
        await { calls.size == 2 }
        trigger.assertIsFocused()

        val opener = pollAccessibilityAction("React", AccessibilityNodeInfo.ACTION_EXPAND)
        assertTrue(opener.performAction(AccessibilityNodeInfo.ACTION_EXPAND))
        compose.onNodeWithTag("reaction.hands").assertIsFocused()
        val serviceNode = pollAccessibilityButton("Raised hands")
        assertTrue(serviceNode.isCheckable)
        assertTrue(serviceNode.isChecked)
        assertTrue(serviceNode.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        await { calls.size == 3 }
        compose.onNodeWithTag("reaction-ring.window").assertDoesNotExist()
        trigger.assertIsFocused()

        assertEquals(listOf("pointer", "keyboard", "assistive-technology"), calls.map { it["origin"] })
        assertEquals(List(3) { "hands" }, calls.map { it["id"] })
        assertEquals(List(3) { "press" }, calls.map { it["event"] })

        assertTrue(pollAccessibilityAction("React", AccessibilityNodeInfo.ACTION_EXPAND).performAction(AccessibilityNodeInfo.ACTION_EXPAND))
        compose.onNodeWithTag("reaction.hands").assertIsFocused()
        assertTrue(pollAccessibilityAction("React", AccessibilityNodeInfo.ACTION_DISMISS).performAction(AccessibilityNodeInfo.ACTION_DISMISS))
        compose.onNodeWithTag("reaction-ring.window").assertDoesNotExist()
        assertEquals(3, calls.size)
    }

    @Test
    fun a_question_is_answered_by_touch_keyboard_and_android_accessibility_and_once_while_busy() {
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        lateinit var inputMode: InputModeManager
        val opener = button("delete", "Delete this recipe")
        fun asking(busy: Boolean) = ComposedNode("recipes", "Screen.Page", mapOf("title" to "Recipes"), listOf(
            opener, ComposedNode("sure", "Screen.ConfirmDialog", mapOf("title" to "Delete recipe?", "confirmLabel" to "Delete", "tone" to "destructive", "busy" to busy), emptyList()),
        ))
        val plain = ComposedNode("recipes", "Screen.Page", mapOf("title" to "Recipes"), listOf(opener))
        val tree = mutableStateOf(plain)
        compose.setContent {
            inputMode = LocalInputModeManager.current
            OuroTheme {
                OuroScreen(catalog, tree.value, onEvent = {
                    calls += it.message
                    when (it.name) { "press" -> tree.value = asking(false); "close" -> tree.value = plain }
                })
            }
        }
        val trigger = compose.onNodeWithTag("screen.delete")
        fun answered(count: Int) { await { calls.size == count }; compose.waitForIdle() }

        trigger.performTouchInput { click() }
        answered(1)
        compose.onNodeWithTag("confirm-dialog.confirm").performTouchInput { click() }
        answered(2)
        compose.onNodeWithTag("confirm-dialog.cancel").performTouchInput { click() }
        answered(3)
        compose.onNodeWithTag("screen.sure").assertDoesNotExist()

        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        trigger.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        trigger.performKeyInput { pressKey(Key.Enter) }
        answered(4)
        compose.onNodeWithTag("confirm-dialog.cancel").assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithTag("confirm-dialog.confirm").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        answered(5)
        compose.runOnIdle { tree.value = asking(true) }
        compose.onNodeWithTag("confirm-dialog.confirm").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.onNodeWithTag("confirm-dialog.confirm").performTouchInput { click() }
        compose.waitForIdle()
        assertEquals("a second yes does nothing while it is busy", 5, calls.size)
        compose.onNodeWithTag("confirm-dialog.confirm").performKeyInput { pressKey(Key.Escape) }
        answered(6)
        trigger.assertIsFocused()

        assertTrue(pollAccessibilityButton("Delete this recipe").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        answered(7)
        assertTrue(pollAccessibilityButton("Delete").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        answered(8)
        assertTrue(pollAccessibilityButton("Cancel").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        answered(9)

        trigger.performSemanticsAction(SemanticsActions.OnClick)
        answered(10)
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        answered(11)
        compose.onNodeWithTag("screen.sure").assertDoesNotExist()

        assertEquals(
            listOf("press", "confirm", "close", "press", "confirm", "close", "press", "confirm", "close", "press", "close"),
            calls.map { it["event"] },
        )
        assertEquals(
            listOf("pointer", "pointer", "pointer", "keyboard", "keyboard", "keyboard") + List(4) { "assistive-technology" } + listOf(null),
            calls.map { it["origin"] },
        )
    }

    @Test
    fun a_page_is_refreshed_once_by_a_pull_a_key_and_an_accessibility_action() {
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        val page = ComposedNode("today", "Screen.Page", mapOf("title" to "Today", "refreshable" to true, "refreshLabel" to "Look for new ones"), listOf(ComposedNode("maya", "Screen.Item", mapOf("title" to "Maya"), emptyList())))
        compose.setContent { OuroTheme { OuroScreen(catalog, page, onEvent = { calls += it.message }) } }

        compose.onNodeWithTag("page.scroll").performTouchInput { swipeDown(startY = 20f, endY = height * 0.8f) }
        await { calls.size == 1 }
        compose.onNodeWithText("Refreshing").assertDoesNotExist()

        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_F5)
        await { calls.size == 2 }
        compose.onNodeWithText("Refreshing").assertDoesNotExist()

        val title = pollAccessibilityAction("Today", AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        val refresh = title.actionList.single { it.label?.toString() == "Look for new ones" }
        assertTrue(title.performAction(refresh.id))
        await { calls.size == 3 }

        assertEquals(listOf("pointer", "keyboard", "assistive-technology").map { mapOf("id" to "today", "event" to "refresh", "origin" to it) }, calls.toList())
    }

    @Test
    fun a_footer_sits_on_the_keyboard_and_the_field_stays_in_view_above_it() {
        val keyboard = "bot.ouro.shop/.typing.PlainKeyboard"
        val before = shell("settings get secure default_input_method")
        shell("ime enable $keyboard")
        shell("ime set $keyboard")
        try {
            lateinit var view: View
            val rows = (1..14).map { ComposedNode("r$it", "Screen.Item", mapOf("title" to "Flavour $it"), emptyList()) }
            val field = ComposedNode("note", "Screen.TextField", mapOf("label" to "Note", "text" to "", "edit" to "0"), emptyList())
            val page = ComposedNode("order", "Screen.Page", mapOf("title" to "Order", "footer" to listOf("send")), rows + field + button("send", "Send"))
            compose.setContent {
                view = LocalView.current
                OuroTheme { OuroScreen(catalog, page, onEvent = {}) }
            }
            fun keyboardHeight() = ViewCompat.getRootWindowInsets(view)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
            fun footer() = compose.onNodeWithTag("page.footer").fetchSemanticsNode().boundsInWindow
            val resting = footer()
            fun title() = compose.onNodeWithTag("page.title").fetchSemanticsNode().boundsInWindow
            val bar = title()
            assertEquals("the footer is at the bottom of the window", view.rootView.height.toFloat(), resting.bottom, 1f)

            val note = compose.onNode(hasSetTextAction())
            note.performScrollTo().performTouchInput { click() }
            await { keyboardHeight() > 0 }
            // The keyboard slides up, so wait for the footer to come to rest on it.
            await { abs(footer().bottom - (view.rootView.height - keyboardHeight())) <= 1f && footer().bottom < resting.bottom - 200 * view.resources.displayMetrics.density }
            compose.waitForIdle()
            assertEquals("the bar stays where it was", bar, title())
            note.assertIsFocused()
            val typed = note.fetchSemanticsNode()
            assertTrue("the whole field shows above the footer: ${typed.boundsInWindow} and ${footer()}", typed.boundsInWindow.bottom <= footer().top + 1f && typed.boundsInWindow.height >= typed.size.height - 1f)
        } finally {
            if (before.contains('/')) shell("ime set $before") else shell("ime reset")
            shell("ime disable $keyboard")
        }
    }

    @Test
    fun a_row_a_control_in_it_and_its_action_each_send_one_press() {
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        val row = ComposedNode(
            "maya", "Screen.Item",
            mapOf("title" to "Maya", "description" to "6 minutes ago", "pressable" to true, "actions" to listOf("react")),
            listOf(button("react", "React"), ComposedNode("said", "Text", mapOf("text" to "A quiet one."), emptyList()), button("like", "Like")),
        )
        compose.setContent { OuroTheme { OuroScreen(catalog, row, onEvent = { calls += it.message }) } }
        for ((index, words) in listOf("Maya", "A quiet one.", "Like", "React").withIndex()) {
            compose.onNodeWithText(words, useUnmergedTree = true).performTouchInput { click() }
            await { calls.size == index + 1 }
        }
        for ((index, words) in listOf("Maya", "Like", "React").withIndex()) {
            assertTrue(pollAccessibilityButton(words).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await { calls.size == index + 5 }
        }
        compose.waitForIdle()

        assertEquals(listOf("maya", "maya", "like", "react", "maya", "like", "react"), calls.map { it["id"] })
        assertEquals(List(7) { "press" }, calls.map { it["event"] })
        assertEquals(List(4) { "pointer" } + List(3) { "assistive-technology" }, calls.map { it["origin"] })
    }

    @Test
    fun a_second_tap_cannot_reach_a_button_after_the_app_disables_it() {
        val release = CompletableDeferred<Unit>()
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        val tree = mutableStateOf(screenTree(button("save", "Save"), button("next", "Next")))
        compose.setContent {
            OuroTheme {
                OuroScreen(catalog, tree.value, onEvent = {
                    calls += it.message
                    release.await()
                    tree.value = screenTree(button("save", "Save", disabled = true), button("next", "Next"))
                })
            }
        }
        val target = compose.onNodeWithTag("screen.save")
        target.performTouchInput { click() }
        await { calls.size == 1 }
        // The button still looks ready, so this one is sent and waits its turn.
        target.performTouchInput { click() }
        compose.onNodeWithTag("screen.next").performTouchInput { click() }
        release.complete(Unit)
        await { calls.any { it["id"] == "next" } }
        target.assertIsNotEnabled()

        target.performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(listOf("save", "next"), calls.map { it["id"] })
    }

    @Test
    fun queued_tap_on_an_exact_button_is_refused_after_its_words_change() {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val accepted = CopyOnWriteArrayList<String>()
        val tree = mutableStateOf(screenTree(button("hold", "Hold"), button("delete", "Delete 3 photos", exact = true)))
        compose.setContent {
            OuroTheme {
                OuroScreen(catalog, tree.value, onEvent = { event ->
                    val id = event.id
                    if (id == "hold") {
                        started.complete(Unit)
                        release.await()
                    }
                    accepted += id
                })
            }
        }

        compose.onNodeWithTag("screen.hold").performTouchInput { click() }
        await { started.isCompleted }
        compose.onNodeWithTag("screen.delete").performTouchInput { click() }

        compose.runOnIdle {
            tree.value = screenTree(
                button("hold", "Hold"),
                button("delete", "Delete 5 photos", exact = true),
                button("keep", "Keep"),
            )
        }
        compose.onNodeWithText("Delete 5 photos").assertExists()
        compose.onNodeWithTag("screen.keep").performTouchInput { click() }
        release.complete(Unit)
        await { accepted.contains("keep") }

        assertEquals(listOf("hold", "keep"), accepted.toList())
    }

    @Test
    fun keys_pressed_while_slow_trees_arrive_are_all_kept_and_reach_the_app_before_a_tap() {
        fun field(text: String, edit: String) = ComposedNode("to", "Screen.TextField", mapOf("label" to "To", "text" to text, "edit" to edit), emptyList())
        val calls = CopyOnWriteArrayList<String>()
        val tree = mutableStateOf(screenTree(field("", "4"), button("send", "Send")))
        compose.setContent {
            OuroTheme {
                OuroScreen(catalog, tree.value, onEvent = {
                    if (it.name == "change") {
                        delay(600)
                        tree.value = screenTree(field("${it.value["text"]}", "${it.value["edit"]}"), button("send", "Send"))
                    }
                    calls += "${it.name} ${it.value["text"]} ${it.value["edit"]}"
                })
            }
        }
        val box = compose.onNode(hasSetTextAction())
        box.performTouchInput { click() }
        box.assertIsFocused()
        val keys = InstrumentationRegistry.getInstrumentation()
        for (part in listOf("fresh", " lem", "on", " orzo", " tonight")) {
            keys.sendStringSync(part)
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()
        }
        keys.sendStringSync("!")
        compose.onNodeWithTag("screen.send").performTouchInput { click() }
        await { calls.any { it.startsWith("press") } }

        val words = "fresh lemon orzo tonight!"
        box.assertTextContains(words)
        assertEquals(listOf("change $words ${4 + words.length}", "press null null"), calls.takeLast(2))
        assertTrue(calls.size > 2)
    }

    @Test
    fun focus_stays_with_the_button_id_when_siblings_reorder() {
        val tree = mutableStateOf(screenTree(button("first", "First"), button("second", "Second")))
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            OuroTheme {
                OuroScreen(catalog, tree.value, onEvent = {})
            }
        }
        val first = compose.onNodeWithTag("screen.first")
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        first.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        first.assertIsFocused()

        compose.runOnIdle {
            tree.value = screenTree(button("second", "Second"), button("first", "First"))
        }

        compose.onNodeWithTag("screen.first").assertIsFocused()
    }

    @Test
    fun an_app_part_emits_its_declared_event_through_the_same_screen_door() {
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        val part: Map<String, Any?> = mapOf(
            "description" to "Choose one drink.",
            "namedBy" to "label",
            "props" to mapOf(
                "label" to mapOf("description" to "The choice's name.", "type" to mapOf("kind" to "string")),
            ),
            "events" to mapOf(
                "choose" to mapOf(
                    "description" to "A person chose the drink.",
                    "value" to mapOf("choice" to mapOf("description" to "The selected drink.", "type" to "string")),
                ),
            ),
        )
        val appCatalog = OuroScreenRules.screenCatalog(mapOf("App.Chooser" to part))
        val tree = ComposedNode("chooser", "App.Chooser", mapOf("label" to "Tea"), emptyList())
        compose.setContent {
            OuroTheme {
                OuroScreen(
                    appCatalog,
                    tree,
                    parts = mapOf("App.Chooser" to {
                        OuroButton(
                            "Pick ${props["label"]}",
                            onPress = { send("choose", mapOf("choice" to props["label"])) },
                            modifier = Modifier.testTag("app-pick"),
                        )
                        children()
                    }),
                    onEvent = { calls += it.message },
                )
            }
        }

        compose.onNodeWithTag("app-pick").performTouchInput { click() }
        await { calls.size == 1 }

        assertEquals("choose", calls.single()["event"])
        assertEquals(mapOf("choice" to "Tea"), calls.single()["value"])
        assertEquals("pointer", calls.single()["origin"])
    }

    @Test
    fun a_missing_app_renderer_refuses_the_tree_and_keeps_the_last_good_screen() {
        val part: Map<String, Any?> = mapOf(
            "description" to "A confirmation cover.",
            "namedBy" to "title",
            "covers" to true,
            "props" to mapOf(
                "title" to mapOf("description" to "The question.", "type" to mapOf("kind" to "string")),
            ),
        )
        val appCatalog = OuroScreenRules.screenCatalog(mapOf("App.Question" to part))
        val tree = mutableStateOf(button("before", "Current screen"))
        val reports = CopyOnWriteArrayList<List<bot.ouro.ui.hx.composed.TreeProblem>>()
        compose.setContent {
            OuroTheme {
                OuroScreen(
                    appCatalog,
                    tree.value,
                    onEvent = {},
                    onProblems = { reports += it },
                )
            }
        }
        compose.onNodeWithTag("screen.before").assertExists()

        compose.runOnIdle {
            tree.value = ComposedNode("question", "App.Question", mapOf("title" to "Delete everything?"), emptyList())
        }
        await { reports.lastOrNull()?.any { it.message.contains("no app part renderer") } == true }

        compose.onNodeWithTag("screen.before").assertExists()
        compose.onNodeWithText("Delete everything?").assertDoesNotExist()
    }

    @Test
    fun an_unimplemented_screen_part_in_a_custom_catalog_is_refused() {
        val standard = OuroScreenRules.screenCatalog()
        val catalog = ScreenCatalog(standard.components + ("Screen.Header" to standard.components.getValue("Heading")))
        val tree = mutableStateOf(screenTree(button("before", "Current screen")))
        val reports = CopyOnWriteArrayList<List<bot.ouro.ui.hx.composed.TreeProblem>>()
        compose.setContent {
            OuroTheme {
                OuroScreen(catalog, tree.value, onEvent = {}, onProblems = { reports += it })
            }
        }
        compose.onNodeWithTag("screen.before").assertExists()

        compose.runOnIdle {
            tree.value = screenTree(ComposedNode("header", "Screen.Header", mapOf("text" to "New header"), emptyList()))
        }
        await { reports.lastOrNull()?.any { it.path == "/children/0/component" && it.message.contains("no screen renderer") } == true }

        compose.onNodeWithTag("screen.before").assertExists()
        compose.onNodeWithText("New header").assertDoesNotExist()
    }

    @Test
    fun removing_a_renderer_reports_the_problem_and_keeps_the_last_good_renderer() {
        val part: Map<String, Any?> = mapOf(
            "description" to "A recipe card.",
            "namedBy" to "title",
            "props" to mapOf(
                "title" to mapOf("description" to "The recipe's name.", "type" to mapOf("kind" to "string")),
            ),
        )
        val appCatalog = OuroScreenRules.screenCatalog(mapOf("App.Recipe" to part))
        val tree = ComposedNode("recipe", "App.Recipe", mapOf("title" to "Lemon orzo"), emptyList())
        val renderers = mutableStateOf<Map<String, ScreenPartRenderer>>(
            mapOf("App.Recipe" to {
                OuroCard(
                    Modifier.testTag("last-good-app-part"),
                    title = props["title"] as String,
                    content = { children() },
                )
            }),
        )
        val reports = CopyOnWriteArrayList<List<bot.ouro.ui.hx.composed.TreeProblem>>()
        compose.setContent {
            OuroTheme {
                OuroScreen(
                    appCatalog,
                    tree,
                    parts = renderers.value,
                    onEvent = {},
                    onProblems = { reports += it },
                )
            }
        }
        compose.onNodeWithTag("last-good-app-part").assertExists()

        compose.runOnIdle { renderers.value = emptyMap() }
        await { reports.lastOrNull()?.any { it.message.contains("no app part renderer") } == true }

        compose.onNodeWithTag("last-good-app-part").assertExists()
    }

    private fun button(id: String, label: String, disabled: Boolean = false, exact: Boolean = false) =
        ComposedNode(
            id,
            "Screen.Button",
            buildMap {
                put("label", label)
                if (disabled) put("disabled", true)
                if (exact) put("exact", true)
            },
            emptyList(),
        )

    private fun screenTree(vararg children: ComposedNode) =
        ComposedNode("screen", "Stack", emptyMap(), children.toList())

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }

    private fun await(condition: () -> Boolean) = compose.waitUntil(10_000, condition)

    private fun pollAccessibilityButton(label: String): AccessibilityNodeInfo = pollAccessibilityAction(label, AccessibilityNodeInfo.ACTION_CLICK)

    private fun pollAccessibilityAction(label: String, action: Int): AccessibilityNodeInfo {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun containsLabel(node: AccessibilityNodeInfo): Boolean {
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return true
            for (index in 0 until node.childCount) {
                if (node.getChild(index)?.let(::containsLabel) == true) return true
            }
            return false
        }
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            // The innermost one, as a row holds its buttons' words too.
            for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
            return node.takeIf { it.actionList.any { a -> a.id == action } && containsLabel(it) }
        }
        val until = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < until) {
            find(instrumentation.uiAutomation.rootInActiveWindow)?.let { return it }
            Thread.sleep(100)
        }
        error("Accessibility could not find the $label button.")
    }
}
