// The idea board on the screen: with nothing given, by keyboard, by screen reader, with an agent, and when a call fails.
package bot.ouro.ui.hx.ideas

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import bot.ouro.ui.hx.OuroActionKey
import bot.ouro.ui.hx.OuroTheme
import bot.ouro.ui.hx.within
import bot.ouro.ui.hx.name
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

internal fun png(width: Int, height: Int, color: Int = Color.DKGRAY): ByteArray = ByteArrayOutputStream().also {
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 100, it)
}.toByteArray()

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h2400dp-xhdpi")
class IdeasBoardTest {
    @get:Rule
    val rule = createComposeRule()

    private val drawing = OuroIdeaDrawing(screen = "timer-screen", says = "A timer on the step", alone = "timer")
    private val shopping = OuroIdeaOther("o1", place = OuroIdeaPlace.Idea, words = "a shopping list", canReport = true)
    private val units = OuroIdeaOther("o2", place = OuroIdeaPlace.Building, words = "metric units", answer = "Next month.")

    private fun ideas(store: FakeIdeas, show: ((String) -> Unit)? = null, notify: OuroIdeasNotify? = null) =
        OuroIdeas("Weeknights", listOf("what bugs you every single time?", "what's missing?"), emptyList(), store, show, notify = notify)

    private fun show(content: @Composable () -> Unit) {
        lateinit var modes: InputModeManager
        rule.setContent {
            modes = LocalInputModeManager.current
            OuroTheme(dark = false, increasedContrast = false, reduceMotion = true, content = content)
        }
        rule.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
        rule.waitForIdle()
    }

    private fun nodes(): List<SemanticsNode> = rule.onNode(isRoot()).fetchSemanticsNode().within()
    private fun said() = nodes().filter { it.config.getOrNull(SemanticsProperties.LiveRegion) == LiveRegionMode.Polite }.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.joinToString("") { it.text }
    private fun press(key: Key, times: Int = 1) = repeat(times) { rule.onNode(isRoot()).performKeyInput { pressKey(key) }; rule.waitForIdle() }
    private fun paper() = rule.onNode(hasSetTextAction())
    private fun named(name: String) = rule.onNodeWithContentDescription(name)
    private fun focused() = nodes().filter { it.config.getOrNull(SemanticsProperties.Focused) == true }.map { it.name() }.lastOrNull()

    /** Tabs until the control called [name] has focus, as a person at a keyboard gets to it. */
    private fun tabTo(name: String) {
        repeat(40) {
            if (focused() == name) return
            press(Key.Tab)
        }
        throw AssertionError("Tab never reached \"$name\"")
    }

    // ---- Nothing given

    @Test
    fun with_nothing_given_nothing_shows_and_the_thing_itself_does() {
        show {
            Column {
                OuroIdeasRow(null, onOpen = {})
                OuroIdeasBoard(null)
                OuroIdeasSpot(null, "recipe.timer") { BasicText("Timer") }
            }
        }
        assertEquals(listOf("Timer"), nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.single()?.text })
    }

    @Test
    fun no_request_is_made_until_something_shows_and_then_only_the_apps_own() {
        val store = FakeIdeas()
        val ideas = ideas(store)
        var given by mutableStateOf<OuroIdeas?>(null)
        show { OuroIdeasBoard(given) }
        assertEquals(emptyList<String>(), store.calls)
        given = ideas
        rule.waitForIdle()
        assertEquals(listOf("load"), store.calls)
    }

    // ---- The row

    @Test
    fun the_row_says_the_news_and_that_it_is_new_and_opens_the_board() {
        var opened = 0
        val store = FakeIdeas(OuroIdeasPage(yours = listOf(OuroIdeaMine("m", "a timer", OuroIdeaState.Asked, drawing = drawing, unseen = true)))).apply { pictures = emptyMap() }
        val ideas = ideas(store)
        show { OuroIdeasRow(ideas, onOpen = { opened++ }) }
        val row = rule.onNodeWithText("Got an idea?").fetchSemanticsNode()
        assertTrue(row.config[SemanticsProperties.Text].any { it.text == "There's a drawing of your idea" })
        assertEquals("New", row.config[SemanticsProperties.StateDescription])
        tabTo("Got an idea? There's a drawing of your idea")
        press(Key.Enter)
        assertEquals(1, opened)
        assertEquals(IdeasScreen.Question("m"), ideas.state.screen)
    }

    // ---- The board

    @Test
    fun a_person_at_a_keyboard_writes_and_sends_and_hears_that_it_went() {
        val store = FakeIdeas()
        val ideas = ideas(store)
        show { OuroIdeasBoard(ideas) }
        tabTo("Your idea")
        paper().performTextInput("a timer")
        press(Key.Tab, times = 2)
        assertEquals("Send", focused())
        press(Key.Enter)
        assertEquals("a timer", store.page.yours.single().words)
        assertEquals(IdeasWords.sent, said())
        assertEquals("focus stays on Send", "Send", focused())
        // Ctrl and Enter send from the words themselves.
        paper().performTextInput("a scale")
        tabBackTo("Your idea")
        rule.onNode(isRoot()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        rule.waitForIdle()
        assertEquals(listOf("a scale", "a timer"), store.page.yours.map { it.words })
    }

    private fun tabBackTo(name: String) = repeat(40) {
        if (focused() == name) return
        rule.onNode(isRoot()).performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        rule.waitForIdle()
    }

    @Test
    fun before_send_the_person_sees_and_hears_who_can_see_it() {
        val ideas = ideas(FakeIdeas())
        show { OuroIdeasBoard(ideas) }
        rule.onAllNodesWithText(IdeasWords.everyoneSees).assertCount(0)
        paper().performTextInput("a timer")
        rule.onAllNodesWithText(IdeasWords.everyoneSees).assertCount(1)
        assertEquals(IdeasWords.everyoneSees, rule.onNodeWithText("Send").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.assertCount(count: Int) = assertEquals(count, fetchSemanticsNodes().size)

    @Test
    fun a_screen_reader_hears_which_idea_each_button_is_about_and_whether_it_is_on() {
        val store = FakeIdeas(OuroIdeasPage(others = listOf(shopping, units)))
        val ideas = ideas(store)
        show { OuroIdeasBoard(ideas) }
        val headings = nodes().filter { it.config.contains(SemanticsProperties.Heading) }.map { it.name() }
        assertEquals(listOf("Got an idea?", "Being built", "Ideas"), headings)
        val want = named("I want this: a shopping list")
        assertEquals(ToggleableState.Off, want.fetchSemanticsNode().config[SemanticsProperties.ToggleableState])
        named("Tell me when it's in: metric units").assertExists()
        want.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(ToggleableState.On, want.fetchSemanticsNode().config[SemanticsProperties.ToggleableState])
        assertEquals("You and 2 others want this. We'll tell you when it's in the app.", said())
        val more = rule.onNodeWithText("metric units")
        assertEquals("Collapsed", more.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        more.performClick()
        assertEquals("Expanded", more.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        rule.onNodeWithText("Next month.").assertExists()
    }

    @Test
    fun an_idea_taken_down_by_keyboard_leaves_focus_on_the_next_one() {
        val store = FakeIdeas(OuroIdeasPage(yours = listOf("one", "two", "three").map { OuroIdeaMine(it, it, OuroIdeaState.Sent) }))
        val ideas = ideas(store)
        show { OuroIdeasBoard(ideas) }
        tabTo("Take it down: two")
        press(Key.Spacebar)
        assertEquals(listOf("one", "three"), store.page.yours.map { it.id })
        assertEquals("the next idea, and not the button that takes it down too", "Change my words: three", focused())
    }

    @Test
    fun new_words_replace_what_was_sent_and_focus_follows_the_screens() {
        val store = FakeIdeas(OuroIdeasPage(yours = listOf(OuroIdeaMine("m", "a timer", OuroIdeaState.Sent, canChange = true))))
        val ideas = ideas(store)
        show { OuroIdeasBoard(ideas) }
        tabTo("Change my words: a timer")
        press(Key.Enter)
        paper().assertIsFocused()
        rule.onNodeWithText(IdeasWords.replaces).assertExists()
        paper().performTextInput("two timers, not ")
        rule.onNode(isRoot()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        rule.waitForIdle()
        assertEquals("Got an idea?", focused())
        assertTrue(store.page.yours.single().words.contains("two timers"))
    }

    @Test
    fun taking_back_says_what_it_does_first_and_focus_lands_on_the_button_that_changes_nothing() {
        val store = FakeIdeas(OuroIdeasPage(yours = listOf(OuroIdeaMine("m", "a timer", OuroIdeaState.Sent))))
        val ideas = ideas(store)
        show { OuroIdeasBoard(ideas) }
        tabTo("Take back my ideas")
        press(Key.Enter)
        assertEquals("Keep them", focused())
        assertEquals(IdeasWords.takeBackSays, said())
        press(Key.Enter)
        assertEquals("Take back my ideas", focused())
        assertEquals(0, store.count("takeAllBack"))
        press(Key.Enter)
        rule.onNodeWithText("Take them back").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<OuroIdeaMine>(), store.page.yours)
    }

    @Test
    fun a_page_that_does_not_load_says_so_and_can_be_tried_again() {
        val store = FakeIdeas(OuroIdeasPage(others = listOf(shopping))).apply { loseCall("load") }
        val ideas = ideas(store)
        show { OuroIdeasBoard(ideas) }
        assertEquals(IdeasWords.didNotLoad, said())
        rule.onNodeWithText("Try again").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("a shopping list").assertExists()
        rule.onAllNodesWithText(IdeasWords.didNotLoad).assertCount(0)
    }

    @Test
    fun a_send_that_fails_keeps_the_words_and_says_why() {
        val store = FakeIdeas().apply { refuse("send", "We can't take that one.") }
        val ideas = ideas(store)
        show { OuroIdeasBoard(ideas) }
        paper().performTextInput("a timer")
        rule.onNodeWithText("Send").performClick()
        rule.waitForIdle()
        assertEquals("We can't take that one.", said())
        assertEquals("a timer", paper().fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun while_sending_is_shut_the_paper_goes_and_the_ideas_stay() {
        val ideas = ideas(FakeIdeas(OuroIdeasPage(open = false, others = listOf(shopping))))
        show { OuroIdeasBoard(ideas) }
        rule.onNodeWithText(IdeasWords.shut).assertExists()
        rule.onAllNodes(hasSetTextAction()).assertCount(0)
        rule.onNodeWithText("a shopping list").assertExists()
    }

    @Test
    fun a_board_that_shuts_keeps_the_words_on_the_paper_with_send_off() {
        val store = FakeIdeas(OuroIdeasPage(others = listOf(shopping)))
        val ideas = ideas(store)
        show { OuroIdeasBoard(ideas) }
        paper().performTextInput("a timer")
        store.page = store.page.copy(open = false)
        rule.runOnIdle { ideas.launch { refresh() } }
        rule.waitForIdle()
        rule.onNodeWithText(IdeasWords.shut).assertExists()
        rule.onNodeWithText("a timer").assertExists()
        rule.onNodeWithText("Send").assertIsNotEnabled().performClick()
        rule.waitForIdle()
        assertEquals(0, store.count("send"))
    }

    @Test
    fun news_that_the_words_on_the_paper_hide_is_seen_only_once_it_shows() {
        val store = FakeIdeas(OuroIdeasPage(others = listOf(units.copy(id = "news", place = OuroIdeaPlace.Idea, unseen = true), shopping) + List(12) { OuroIdeaOther("i$it", place = OuroIdeaPlace.Idea, words = "number $it") }))
        val ideas = ideas(store)
        ideas.setDraft("shopping")
        show { OuroIdeasBoard(ideas) }
        rule.onNodeWithText("a shopping list").assertExists()
        rule.onAllNodesWithText("metric units").assertCount(0)
        assertEquals(emptyList<OuroIdeaSeen>(), store.seen)
        rule.runOnIdle { ideas.setDraft("") }
        rule.waitForIdle()
        rule.onNodeWithText("metric units").assertExists()
        assertEquals(listOf(OuroIdeaSeen("news", "idea")), store.seen)
    }

    @Test
    fun the_offer_to_tell_them_is_made_once_and_goes_when_it_is_taken() {
        var can = true
        val notify = object : OuroIdeasNotify {
            override suspend fun canAsk() = can
            override suspend fun ask() { can = false }
        }
        val store = FakeIdeas(OuroIdeasPage(yours = listOf("one", "two").map { OuroIdeaMine(it, it, OuroIdeaState.Sent) }))
        val ideas = ideas(store, notify = notify)
        show { OuroIdeasBoard(ideas) }
        rule.onAllNodesWithText("Tell me on my phone").assertCount(1)
        rule.onNodeWithText("Tell me on my phone").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Tell me on my phone").assertCount(0)
    }

    // ---- The question

    private fun asked(pictures: Map<String, ByteArray>?) = FakeIdeas(
        OuroIdeasPage(yours = listOf(OuroIdeaMine("m", "a timer", OuroIdeaState.Asked, line = "A timer for each step.", drawing = drawing, unseen = true, canChange = true))),
    ).apply { this.pictures = pictures }

    @Test
    fun a_question_is_opened_and_answered_by_keyboard_with_its_drawing_described() {
        val store = asked(mapOf("timer-screen" to png(200, 300), "timer" to png(80, 60)))
        val ideas = ideas(store)
        show { OuroIdeasBoard(ideas) }
        assertEquals("the row only leads to the question", emptyList<OuroIdeaSeen>(), store.seen)
        tabTo("Is this what you meant?: a timer")
        press(Key.Enter)
        assertEquals("Your idea", focused())
        rule.waitUntil(20_000) { store.seen.isNotEmpty() }
        named("A timer on the step").assertExists()
        rule.onNodeWithText("A timer for each step.").assertExists()
        tabTo("Yes, that!")
        press(Key.Enter)
        assertEquals(OuroIdeaState.Yes, store.page.yours.single().state)
        assertEquals("Got an idea?", focused())
    }

    @Test
    fun a_drawing_that_is_not_a_picture_is_asked_for_once_more_and_then_said_in_words() {
        val store = asked(mapOf("timer-screen" to byteArrayOf(1, 2, 3)))
        val ideas = ideas(store)
        show { OuroIdeasBoard(ideas) }
        rule.runOnIdle { ideas.ask("m") }
        rule.waitUntil(20_000) { rule.onAllNodesWithText("A timer on the step").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(2, store.calls.count { it == "picture timer-screen" })
    }

    // ---- With an agent

    @Test
    fun every_action_an_agent_is_offered_is_marked_on_the_control_that_does_it() {
        val finished = OuroIdeaMine("done", "a scale", OuroIdeaState.In, spot = "recipe.scale")
        val store = asked(null)
        store.page = store.page.copy(yours = store.page.yours + finished, others = listOf(shopping))
        val ideas = ideas(store, show = {})
        show { OuroIdeasBoard(ideas) }
        fun marked() = nodes().mapNotNull { it.config.getOrNull(OuroActionKey)?.substringBefore(';') }.toSet()
        rule.onNodeWithText("a shopping list").performClick()
        rule.onNodeWithText("Take back my ideas").performClick()
        rule.waitForIdle()
        val onBoard = marked()
        rule.runOnIdle { ideas.ask("m") }
        rule.waitForIdle()
        assertEquals(ideas.agent.actions().map { it.action }.toSet(), onBoard + marked())
    }

    @Test
    fun what_an_agent_does_shows_on_the_board_and_leaves_the_persons_words_alone() {
        val store = FakeIdeas(OuroIdeasPage(others = listOf(shopping)))
        val ideas = ideas(store)
        show { OuroIdeasBoard(ideas) }
        paper().performTextInput("half an id")
        ideas.launch {
            agent.run(OuroIdeasCall.Send("a timer"))
            agent.run(OuroIdeasCall.Want("o1", true))
        }
        rule.waitForIdle()
        rule.onNodeWithText("a timer").assertExists()
        assertEquals(ToggleableState.On, named("I want this: a shopping list").fetchSemanticsNode().config[SemanticsProperties.ToggleableState])
        assertEquals("half an id", paper().fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    // ---- A finished idea, where it is

    @Test
    fun the_person_who_asked_sees_their_words_under_the_thing_once() {
        val store = FakeIdeas(OuroIdeasPage(yours = listOf(OuroIdeaMine("m", "a timer", OuroIdeaState.In, spot = "recipe.timer", unseen = true))))
        var at by mutableStateOf("board")
        val ideas = ideas(store, show = { at = it })
        show { if (at == "board") OuroIdeasBoard(ideas) else if (at == "recipe.timer") OuroIdeasSpot(ideas, "recipe.timer") { BasicText("Timer") } }
        named("Show me: a timer").performClick()
        rule.waitForIdle()
        for (words in listOf("Timer", "a timer", "Your idea")) rule.onNodeWithText(words).assertExists()
        at = "elsewhere"
        rule.waitForIdle()
        at = "recipe.timer"
        rule.waitForIdle()
        rule.onNodeWithText("Timer").assertExists()
        rule.onAllNodesWithText("a timer").assertCount(0)
    }

    @Test
    fun everybody_else_gets_one_line_under_the_newest_thing_until_they_have_met_it() {
        val store = FakeIdeas(OuroIdeasPage(new = OuroIdeaNew("n", spot = "recipe.timer", name = "Step timers")))
        val ideas = ideas(store)
        var isThere by mutableStateOf(true)
        show { if (isThere) OuroIdeasSpot(ideas, "recipe.timer") { BasicText("Timer") } }
        rule.onNodeWithText("New: Step timers").assertExists()
        assertEquals(listOf(OuroIdeaSeen("n", "in")), store.seen)
        isThere = false
        rule.waitForIdle()
        isThere = true
        rule.waitForIdle()
        rule.onAllNodesWithText("New: Step timers").assertCount(0)
    }

    // ---- The picture

    @Test
    fun a_photo_is_drawn_again_as_a_jpeg_at_most_1600_pixels_long_on_white() {
        val jpeg = ideaPhoto(png(3200, 800, Color.TRANSPARENT)).jpeg
        val picture = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(1600 to 400, picture.width to picture.height)
        assertEquals(listOf(0xFF.toByte(), 0xD8.toByte()), jpeg.take(2))
        assertEquals(Color.WHITE, picture.getPixel(10, 10))
        assertFalse(runCatching { ideaPhoto(byteArrayOf(1, 2, 3)) }.isSuccess)
    }

    @Test
    @Config(sdk = [26])
    fun an_older_phone_draws_a_photo_again_the_same_way() {
        val jpeg = ideaPhoto(png(800, 3200)).jpeg
        val picture = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(400 to 1600, picture.width to picture.height)
    }
}
