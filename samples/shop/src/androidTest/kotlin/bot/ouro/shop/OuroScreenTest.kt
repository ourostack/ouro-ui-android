package bot.ouro.shop

import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.semantics.SemanticsActions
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
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class OuroScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val catalog = OuroScreenRules.screenCatalog()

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

    @Test
    fun otp_field_exposes_sms_autofill_and_accepts_a_full_code_as_one_change() {
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        compose.setContent {
            OuroTheme {
                OuroScreen(catalog, screenTree(otp("12", "2")), onEvent = { calls += it.message })
            }
        }
        val field = compose.onNodeWithTag("screen.code")
        assertEquals(ContentType.SmsOtpCode, field.fetchSemanticsNode().config[SemanticsProperties.ContentType])

        field.performTextInputSelection(TextRange(2, 2))
        field.performTextInput("123456")
        await { calls.size == 1 }

        assertEquals("change", calls.single()["event"])
        assertEquals(mapOf("text" to "123456", "edit" to 3L), calls.single()["value"])
        field.performTextInput("7")
        compose.waitForIdle()
        assertEquals(1, calls.size)

        field.performTextInputSelection(TextRange(5, 6))
        field.performKeyInput { pressKey(Key.Backspace) }
        await { calls.size == 2 }
        assertEquals(mapOf("text" to "12345", "edit" to 4L), calls.last()["value"])
    }

    @Test
    fun otp_field_accepts_the_app_clearing_a_rejected_code() {
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        val tree = mutableStateOf(screenTree(otp()))
        compose.setContent {
            OuroTheme {
                OuroScreen(catalog, tree.value, onEvent = {
                    calls += it.message
                    val value = it.value
                    tree.value = screenTree(otp("", value["edit"].toString(), "That code is incorrect."))
                })
            }
        }

        compose.onNodeWithTag("screen.code").performTextInput("123456")
        await { calls.size == 1 }
        await { compose.onNodeWithTag("screen.code").fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty() }
        assertEquals("That code is incorrect.", compose.onNodeWithTag("screen.code").fetchSemanticsNode().config[SemanticsProperties.Error])
    }

    @Test
    fun otp_paste_replaces_a_full_code_even_when_the_digits_overlap() {
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        compose.setContent {
            OuroTheme {
                OuroScreen(catalog, screenTree(otp("123456", "2")), onEvent = { calls += it.message })
            }
        }

        val field = compose.onNodeWithTag("screen.code")
        field.performTextInputSelection(TextRange(0))
        field.performTextInput("123 457")
        await { calls.size == 1 }
        assertEquals(mapOf("text" to "123457", "edit" to 3L), calls.single()["value"])
    }

    @Test
    fun otp_partial_change_is_delivered_before_the_next_screen_event() {
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        compose.setContent {
            OuroTheme {
                OuroScreen(catalog, screenTree(otp(), button("next", "Next")), onEvent = { calls += it.message })
            }
        }

        compose.onNodeWithTag("screen.code").performTextInput("12")
        compose.onNodeWithTag("screen.next").performTouchInput { click() }
        await { calls.size == 2 }

        assertEquals(listOf("change", "press"), calls.map { it["event"] })
        assertEquals("12", (calls.first()["value"] as Map<*, *>)["text"])
        assertEquals("next", calls.last()["id"])
    }

    @Test
    fun otp_partial_change_is_delivered_when_the_field_leaves_the_screen() {
        val calls = CopyOnWriteArrayList<Map<String, Any?>>()
        val tree = mutableStateOf(screenTree(otp()))
        compose.setContent {
            OuroTheme {
                OuroScreen(catalog, tree.value, onEvent = { calls += it.message })
            }
        }

        compose.onNodeWithTag("screen.code").performTextInput("12")
        compose.runOnIdle { tree.value = screenTree(button("next", "Next")) }
        await { calls.size == 1 }

        assertEquals("change", calls.single()["event"])
        assertEquals(mapOf("text" to "12", "edit" to 1L), calls.single()["value"])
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

    private fun otp(text: String = "", edit: String = "0", error: String? = null) =
        ComposedNode(
            "code",
            "Screen.OtpField",
            buildMap {
                put("label", "One-time code")
                put("text", text)
                put("edit", edit)
                if (error != null) put("error", error)
            },
            emptyList(),
        )

    private fun screenTree(vararg children: ComposedNode) =
        ComposedNode("screen", "Stack", emptyMap(), children.toList())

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
