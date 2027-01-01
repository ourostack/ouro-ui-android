package bot.ouro.ui.hx

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import bot.ouro.ui.hx.composed.OuroScreenRules
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** `Screen.TextField` on the real control: nothing typed is lost, and the app hears it before anything else. */
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenTextFieldTest {
    @get:Rule
    val rule = createComposeRule()

    private val catalog = OuroScreenRules.screenCatalog()
    private val heard = mutableListOf<String>()
    private val state = OuroScreenState()
    private var input: InputConnection? = null

    private fun node(id: String, component: String, props: Map<String, Any?>, vararg children: Any?) =
        mapOf("id" to id, "component" to component, "props" to props, "children" to children.toList())
    private fun field(text: String? = null, edit: Int? = null, id: String = "to", more: Map<String, Any?> = emptyMap()) =
        node(id, "Screen.TextField", mapOf("label" to "To") + listOfNotNull(text?.let { "text" to it }, edit?.let { "edit" to "$it" }) + more)
    private fun page(vararg children: Any?) = node("page", "Stack", emptyMap(), *children, node("go", "Screen.Button", mapOf("label" to "Go")))
    private var tree by mutableStateOf<Any>(page(field()))

    private val box: SemanticsNodeInteraction get() = rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("screen.to")))
    private fun says(words: String) = assertEquals(words, box.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    private fun rest() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(TYPING_PAUSE + 100)
        rule.waitForIdle()
    }
    private fun note(event: OuroScreenEvent) {
        heard += if (event.name == "change") "${event.id}: ${event.value["text"]} ${event.value["edit"]}" else "${event.name} ${event.id}"
    }

    private fun draw(onEvent: suspend (OuroScreenEvent) -> Unit = ::note) = rule.setContent {
        OuroTheme {
            InterceptPlatformTextInput({ request, next ->
                input = request.createInputConnection(EditorInfo())
                next.startInputMethod(request)
            }) { OuroScreen(catalog, tree, onEvent = onEvent, state = state) }
        }
    }

    @Test
    fun typing_goes_on_over_answers_that_come_late() {
        val answers = mutableListOf<Any>()
        draw { note(it); answers += page(field("${it.value["text"]}", (it.value["edit"] as Long).toInt())) }
        box.performTextInput("m")
        box.performTextInput("i")
        rest()
        box.performTextInput("l")
        rest()
        box.performTextInput("k")
        for (late in answers.toList()) {
            rule.runOnIdle { tree = late }
            rule.waitForIdle()
            says("milk")
        }
        rest()
        assertEquals(listOf("to: mi 2", "to: mil 3", "to: milk 4"), heard)
        rule.runOnIdle { tree = page(field("Milk", 4)) }
        says("Milk")
        box.performTextInput("!")
        says("Milk!")
    }

    @Test
    fun a_press_straight_after_typing_sends_the_words_first_and_only_once() {
        draw { note(it); if (it.name == "change") tree = page(field("${it.value["text"]}", (it.value["edit"] as Long).toInt())) }
        box.performTextInput("milk")
        rule.onNodeWithTag("screen.go").performClick()
        rest()
        rule.onNodeWithTag("screen.go").performClick()
        rest()
        assertEquals(listOf("to: milk 1", "press go", "press go"), heard)
    }

    @Test
    fun an_app_that_started_again_hears_the_words_again_before_the_next_press() {
        draw()
        box.performTextInput("milk")
        rest()
        rule.onNodeWithTag("screen.go").performClick()
        rest()
        assertEquals(listOf("to: milk 1", "to: milk 1", "press go"), heard)
        says("milk")
    }

    @Test
    fun a_field_counts_on_from_its_tree_and_one_nobody_typed_in_says_nothing() {
        tree = page(field("milk", 4), field("old", id = "note"))
        draw()
        rule.runOnIdle { tree = page(field("milk", 4), field("new", id = "note", edit = 2)) }
        rule.onNodeWithTag("screen.go").performClick()
        rest()
        box.performTextInput("s")
        rest()
        assertEquals(listOf("press go", "to: milks 5"), heard)
    }

    @Test
    fun a_long_text_shows_its_start_until_the_person_goes_into_the_field() {
        fun cursor() = box.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
        draw()
        rule.runOnIdle { tree = page(field("a long address")) }
        says("a long address")
        assertEquals(TextRange.Zero, cursor())
        box.requestFocus()
        assertEquals(TextRange(14), cursor())
    }

    @Test
    fun return_sends_the_words_and_then_itself_and_the_app_can_empty_the_field() {
        draw { note(it); if (it.name == "submit") tree = page(field("", 1)) }
        box.performTextInput("milk")
        box.performImeAction()
        rest()
        assertEquals(listOf("to: milk 1", "submit to"), heard)
        says("")
    }

    @Test
    fun a_tree_waits_for_a_half_composed_word_which_is_sent_once_it_is_finished() {
        draw()
        box.performClick()
        rule.runOnIdle { input!!.setComposingText("に", 1); input!!.setComposingText("にほん", 1) }
        rest()
        assertEquals(emptyList<String>(), heard)
        rule.runOnIdle { tree = page(field("other", 2)) }
        says("にほん")
        rule.runOnIdle { input!!.commitText("日本", 1) }
        rest()
        says("日本")
        assertEquals(listOf("to: 日本 3"), heard)
    }

    @Test
    fun the_text_of_a_tree_that_came_while_composing_shows_once_the_word_is_finished() {
        draw()
        box.performClick()
        rule.runOnIdle { input!!.setComposingText("にほん", 1) }
        rule.runOnIdle { tree = page(field("日本", 1)) }
        says("にほん")
        rule.runOnIdle { input!!.finishComposingText() }
        rule.waitForIdle()
        says("日本")
    }

    @Test
    fun a_press_finishes_a_half_composed_word_first() {
        draw()
        box.performClick()
        rule.runOnIdle { input!!.setComposingText("にほん", 1) }
        rule.onNodeWithTag("screen.go").performClick()
        rest()
        assertEquals(listOf("to: にほん 1", "press go"), heard)
        rule.runOnIdle { tree = page(field("", 1)) }
        says("")
    }

    @Test
    fun a_word_the_keyboard_only_marks_goes_after_the_pause() {
        draw()
        box.performClick()
        rule.runOnIdle { input!!.setComposingText("lemon", 1) }
        rest()
        assertEquals(listOf("to: lemon 1"), heard)
        // The keyboard is still on that word.
        rule.runOnIdle { input!!.setComposingText("lemons", 1) }
        rest()
        assertEquals(listOf("to: lemon 1", "to: lemons 2"), heard)
    }

    @Test
    fun a_half_composed_word_ends_when_the_tree_moves_its_field() {
        draw()
        box.performClick()
        rule.runOnIdle { input!!.setComposingText("にほん", 1) }
        rule.runOnIdle { tree = page(node("more", "Stack", emptyMap(), field())) }
        rest()
        says("にほん")
        assertEquals(listOf("to: にほん 1"), heard)
        rule.runOnIdle { tree = page(node("more", "Stack", emptyMap(), field("日本", 1))) }
        says("日本")
    }

    @Test
    fun a_field_that_leaves_sends_what_was_typed_once() {
        draw()
        box.performTextInput("milk")
        rule.runOnIdle { tree = page() }
        rest()
        assertEquals(listOf("to: milk 1"), heard)
        rule.runOnIdle { tree = page(field("tea", 7)) }
        says("tea")
    }

    @Test
    fun words_count_when_their_id_goes_to_another_part() {
        draw()
        box.performTextInput("milk")
        rule.runOnIdle { tree = page(node("to", "Screen.Button", mapOf("label" to "To"))) }
        rest()
        assertEquals(listOf("to: milk 1"), heard)
    }

    @Test
    fun words_sent_twice_to_a_slow_app_count_once_when_their_id_goes_to_another_part() {
        val saved = CompletableDeferred<Unit>()
        draw {
            saved.await()
            note(it)
            tree = page(node("to", "Screen.Button", mapOf("label" to "To")))
        }
        box.performTextInput("milk")
        rest()
        rule.onNodeWithTag("screen.go").performClick()
        saved.complete(Unit)
        rest()
        assertEquals(listOf("to: milk 1", "press go"), heard)
    }

    @Test
    fun the_last_words_are_heard_when_a_quiet_screen_leaves() {
        var up by mutableStateOf(true)
        tree = page(field(), field(id = "note"))
        rule.setContent { OuroTheme { if (up) OuroScreen(catalog, tree, onEvent = ::note) } }
        box.performTextInput("milk")
        rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("screen.note"))).performTextInput("2")
        rule.runOnIdle { up = false }
        rule.waitForIdle()
        assertEquals(listOf("to: milk 1", "note: 2 1"), heard)
    }

    @Test
    fun words_are_kept_when_the_whole_screen_leaves_even_while_the_app_is_saving() {
        val saved = CompletableDeferred<Unit>()
        var up by mutableStateOf(true)
        rule.setContent { OuroTheme { if (up) OuroScreen(catalog, tree, onEvent = { saved.await(); note(it) }) } }
        box.performTextInput("m")
        rest()
        box.performTextInput("i")
        rule.runOnIdle { up = false }
        rule.waitForIdle()
        saved.complete(Unit)
        rule.waitForIdle()
        assertEquals(listOf("to: m 1", "to: mi 2"), heard)
    }

    @Test
    fun going_to_the_back_and_a_host_that_asks_send_every_field_at_once() {
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        tree = page(field(), field(id = "note"))
        rule.setContent { OuroTheme { CompositionLocalProvider(LocalLifecycleOwner provides owner) { OuroScreen(catalog, tree, onEvent = ::note, state = state) } } }
        val note = rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("screen.note")))
        box.performTextInput("milk")
        note.performTextInput("2")
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        rule.waitForIdle()
        assertEquals(listOf("to: milk 1", "note: 2 1"), heard)
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED; tree = page(field("milk", 1), field("2", 1, "note")) }
        note.performTextInput("0")
        rule.runOnIdle { state.sendTyped() }
        rule.waitForIdle()
        assertEquals("note: 20 2", heard.last())
        assertEquals(3, heard.size)
    }

    @Test
    fun a_field_the_tree_moves_keeps_its_words_and_its_focus() {
        draw()
        box.performTextInput("milk")
        rule.runOnIdle { tree = page(node("more", "Stack", emptyMap(), field())) }
        rule.waitForIdle()
        says("milk")
        box.assertIsFocused()
        box.performTextInput("s")
        rest()
        assertEquals(listOf("to: milks 2"), heard)
    }

    @Test
    fun words_outlive_the_activity_but_a_password_is_not_written_down() {
        val restoring = StateRestorationTester(rule)
        tree = page(field(), field(id = "secret", more = mapOf("type" to "password")))
        restoring.setContent { OuroTheme { OuroScreen(catalog, tree, onEvent = ::note) } }
        val secret = rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("screen.secret")))
        box.performTextInput("milk")
        secret.performTextInput("hush")
        restoring.emulateSavedInstanceStateRestore()
        says("milk")
        assertEquals("", secret.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        box.performTextInput("s")
        rest()
        assertEquals("to: milks 2", heard.last())
    }

    @Test
    fun it_says_its_name_its_error_and_what_it_holds() {
        tree = page(field("555", more = mapOf("@label" to "To, by email", "required" to true, "type" to "email", "error" to "That's a phone number.", "description" to "We write here.")))
        draw()
        rule.onNodeWithContentDescription("To, by email, required").assertIsEnabled()
        val config = box.fetchSemanticsNode().config
        assertEquals("That's a phone number.", config[SemanticsProperties.Error])
        assertEquals("That's a phone number. We write here.", config[SemanticsProperties.StateDescription])
        assertEquals(ContentType.EmailAddress, config[SemanticsProperties.ContentType])
        says("555")
        rule.runOnIdle { tree = page(field("555", more = mapOf("disabled" to true))) }
        rule.onNodeWithContentDescription("To").assertIsNotEnabled()
    }
}
