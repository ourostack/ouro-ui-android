// What the board does with sends, replies that got lost, refusals, papers that wait and news, against a small service.
package bot.ouro.ui.hx.ideas

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

private fun mine(id: String, words: String = "a hat", state: OuroIdeaState = OuroIdeaState.Sent, unseen: Boolean = false, spot: String? = null) =
    OuroIdeaMine(id, words, state, unseen = unseen, spot = spot)

private fun other(id: String, words: String = "a list", place: OuroIdeaPlace = OuroIdeaPlace.Idea, wanted: Boolean = false, unseen: Boolean = false, spot: String? = null) =
    OuroIdeaOther(id, words, place, wanted = wanted, unseen = unseen, spot = spot)

@OptIn(ExperimentalCoroutinesApi::class)
class OuroIdeasTest {
    private fun TestScope.ideas(store: OuroIdeasStore, show: ((String) -> Unit)? = {}, parts: OuroIdeasParts = OuroIdeasParts(), notify: OuroIdeasNotify? = null) = OuroIdeas(
        "Weeknights", listOf("what do you keep having to look up?"), emptyList(), store, show, parts = parts, notify = notify,
        scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
    )

    private suspend fun OuroIdeas.write(words: String) {
        setDraft(words)
        send()
    }

    // ---- The page

    @Test
    fun it_calls_nothing_until_it_is_asked_to_load() = runTest {
        val store = FakeIdeas()
        val ideas = ideas(store)
        ideas.agent.read()
        ideas.agent.actions()
        advanceTimeBy(60_000)
        assertEquals(emptyList<String>(), store.calls)
    }

    @Test
    fun it_says_when_it_did_not_load_and_keeps_the_page_it_has_when_reading_again_fails() = runTest {
        val store = FakeIdeas(OuroIdeasPage(others = listOf(other("o"))))
        val ideas = ideas(store)
        store.loseCall("load")
        ideas.refresh()
        assertEquals(IdeasWords.didNotLoad, ideas.agent.read().problem)
        ideas.refresh()
        assertNull(ideas.agent.read().problem)
        store.loseCall("load")
        ideas.refresh()
        assertFalse(ideas.state.didNotLoad)
        assertEquals(listOf("o"), ideas.others.map { it.id })
    }

    @Test
    fun a_page_asked_for_before_a_change_never_undoes_it() = runTest {
        val store = FakeIdeas(OuroIdeasPage(others = listOf(other("o"))))
        val ideas = ideas(store)
        ideas.refresh()
        val gate = store.hold("load")
        val reading = launch { ideas.refresh() }
        runCurrent()
        ideas.want("o", true)
        gate.complete(Unit)
        reading.join()
        assertTrue(ideas.others.single().wanted)
        assertEquals("the old page is read once more", 3, store.count("load"))
    }

    @Test
    fun a_store_that_runs_out_of_time_is_a_failure_and_not_a_cancelled_board() = runTest {
        val store = FakeIdeas()
        val slow = object : OuroIdeasStore by store {
            override suspend fun send(id: String, words: String, photo: ByteArray?): OuroIdeaMine {
                store.send(id, words, photo)
                return withTimeout(1_000) { awaitCancellation() }
            }
        }
        val ideas = ideas(slow)
        ideas.refresh()
        ideas.write("a hat")
        assertEquals(IdeasWords.didNotSend, ideas.state.paper.sendFailure)
        ideas.refresh()
        assertEquals("the page shows that it arrived", "", ideas.state.paper.draft)
        assertNull(ideas.state.paper.sendFailure)
    }

    @Test
    fun it_leaves_out_the_parts_an_app_does_not_want() = runTest {
        val drawing = OuroIdeaDrawing("a.png", "a hat on the cook")
        val store = FakeIdeas(OuroIdeasPage(yours = listOf(mine("m").copy(drawing = drawing)), others = listOf(other("o", wanted = true, unseen = true)), new = OuroIdeaNew("n", "here", "the brick")))
        val ideas = ideas(store, parts = OuroIdeasParts(board = false))
        ideas.refresh()
        assertEquals(emptyList<OuroIdeaOther>(), ideas.others)
        assertNull(ideas.agent.read().others)
        assertNull(ideas.news)
        assertNull(ideas.newAt("here"))
        assertEquals("Only we see your idea.", ideas.beforeSend)
        // With no picture from the store, its words stand in for the drawing.
        assertEquals("a hat on the cook", ideas.line(null, drawing))
        assertNull(ideas.shown(drawing))
    }

    @Test
    fun it_asks_for_a_drawing_once_and_again_only_after_it_failed() = runTest {
        val store = FakeIdeas().apply { pictures = mapOf("a.png" to byteArrayOf(1)) }
        val ideas = ideas(store)
        ideas.picture("a.png")
        ideas.picture("a.png")
        assertEquals(1, store.count("picture"))
        repeat(2) { runCatching { ideas.picture("b.png") } }
        assertEquals(3, store.count("picture"))
    }

    // ---- The row

    @Test
    fun the_row_asks_the_question_first() = runTest {
        val store = FakeIdeas(OuroIdeasPage(yours = listOf(mine("i", state = OuroIdeaState.In, unseen = true), mine("q", state = OuroIdeaState.Asked, unseen = true))))
        val ideas = ideas(store)
        ideas.refresh()
        assertEquals("There's an answer", ideas.news)
        assertTrue(ideas.open())
        assertEquals(IdeasScreen.Question("q"), ideas.state.screen)
        // Once a new page says it's no longer a question, it can't be answered again.
        store.page = store.page.copy(yours = listOf(mine("q", state = OuroIdeaState.Yes)))
        ideas.refresh()
        assertEquals(IdeasScreen.Board, ideas.state.screen)
    }

    @Test
    fun the_row_goes_to_a_finished_idea_when_the_app_can_and_opens_the_board_there_when_it_cannot() = runTest {
        val page = OuroIdeasPage(yours = listOf(mine("i", state = OuroIdeaState.In, unseen = true, spot = "wheel.hat")))
        val went = mutableListOf<String>()
        val store = FakeIdeas(page)
        val ideas = ideas(store, show = { went += it })
        ideas.refresh()
        assertFalse(ideas.open())
        assertEquals(listOf("wheel.hat"), went)
        assertEquals("a hat", ideas.state.landing?.words)
        assertEquals(listOf(OuroIdeaSeen("i", "in")), store.seen)
        assertFalse(ideas.hasUnseen)
        ideas.left("wheel.hat")
        assertNull(ideas.state.landing)

        val unable = ideas(FakeIdeas(page), show = null)
        unable.refresh()
        assertTrue(unable.open())
        assertEquals("i", unable.state.opensAt)
    }

    @Test
    fun it_tells_the_service_what_was_seen_in_the_services_own_state() = runTest {
        val store = FakeIdeas(OuroIdeasPage(yours = listOf(mine("m", state = OuroIdeaState.No, unseen = true).copy(given = "kept")), others = listOf(other("o", unseen = true))))
        val ideas = ideas(store)
        ideas.refresh()
        store.loseReply("saw")
        ideas.saw(listOf("m", "o", "gone"))
        assertEquals(listOf(OuroIdeaSeen("m", "kept"), OuroIdeaSeen("o", "idea")), store.seen)
        ideas.saw(listOf("m", "o"))
        assertEquals(1, store.count("saw"))
        assertNull(ideas.agent.read().problem)
    }

    @Test
    fun a_new_things_line_stays_until_the_person_leaves_it() = runTest {
        val made = OuroIdeaNew("n", "wheel.brick", "the brick")
        val store = FakeIdeas(OuroIdeasPage(new = made))
        val ideas = ideas(store)
        ideas.refresh()
        ideas.met(made)
        store.page = OuroIdeasPage()
        ideas.refresh()
        assertEquals(made, ideas.newAt("wheel.brick"))
        ideas.leftNew(made)
        assertNull(ideas.newAt("wheel.brick"))
    }

    // ---- Sending

    @Test
    fun a_send_that_failed_keeps_the_words_and_goes_again_as_the_same_idea() = runTest {
        for (lose in listOf(FakeIdeas::loseCall, FakeIdeas::loseReply)) {
            val store = FakeIdeas()
            val ideas = ideas(store)
            ideas.refresh()
            lose(store, "send", 1)
            ideas.write(" a hat ")
            assertEquals(" a hat ", ideas.state.paper.draft)
            assertEquals(IdeasWords.didNotSend, ideas.state.paper.sendFailure)
            ideas.send()
            assertEquals(listOf("a hat"), store.page.yours.map { it.words })
            assertEquals("", ideas.state.paper.draft)
            assertEquals(1, store.sentIds.toSet().size)
            assertEquals(IdeasWords.sent, ideas.answer(ideas.yours.single()))
        }
    }

    @Test
    fun new_words_after_a_lost_reply_change_that_idea() = runTest {
        val store = FakeIdeas()
        val ideas = ideas(store)
        ideas.refresh()
        store.loseReply("send")
        ideas.write("a hat")
        ideas.write("a red hat")
        assertEquals(listOf("a red hat"), store.page.yours.map { it.words })
        assertEquals(listOf("a red hat"), ideas.yours.map { it.words })
    }

    @Test
    fun new_words_for_a_send_that_never_arrived_are_an_idea_of_their_own() = runTest {
        val store = FakeIdeas()
        val ideas = ideas(store)
        ideas.refresh()
        store.loseCall("send")
        ideas.write("a hat")
        ideas.write("a red hat")
        assertEquals(listOf("a red hat"), store.page.yours.map { it.words })
        assertNull(ideas.state.paper.sendFailure)
    }

    @Test
    fun a_first_send_that_comes_after_its_words_were_changed_makes_no_second_idea() = runTest {
        val store = FakeIdeas()
        val asked = mutableListOf<String>()
        val ideas = ideas(object : OuroIdeasStore by store {
            override suspend fun send(id: String, words: String, photo: ByteArray?): OuroIdeaMine {
                asked += id
                return store.send(id, words, photo)
            }
        })
        ideas.refresh()
        store.loseCall("send")
        ideas.write("a hat")
        ideas.write("a red hat")
        assertTrue("the late one is refused", runCatching { store.send(asked.first(), "a hat", null) }.exceptionOrNull() is OuroIdeasRefusal)
        ideas.refresh()
        assertEquals(listOf("a red hat"), ideas.yours.map { it.words })
    }

    @Test
    fun a_picture_taken_off_after_a_lost_reply_is_never_sent_again() = runTest {
        val store = FakeIdeas()
        val ideas = ideas(store)
        ideas.refresh()
        ideas.setDraft("a hat")
        ideas.addPhoto { IdeaPhoto(byteArrayOf(7)) }
        store.loseReply("send")
        ideas.send()
        ideas.removePhoto()
        ideas.send()
        assertEquals(listOf(true, false), store.photos.map { it != null })
        assertEquals("the one with the picture is down", 1, store.page.yours.size)
        assertEquals(store.sentIds.last(), store.page.yours.single().id)
        assertNotEquals(store.sentIds.first(), store.sentIds.last())
    }

    @Test
    fun a_page_that_shows_the_send_arrived_lets_go_of_the_paper_and_never_replaces_it() = runTest {
        val store = FakeIdeas()
        val ideas = ideas(store)
        ideas.refresh()
        store.loseReply("send")
        ideas.write("a hat")
        ideas.setDraft("a scarf")
        ideas.refresh()
        assertEquals("a scarf", ideas.state.paper.draft)
        assertNull(ideas.state.paper.sendFailure)
        ideas.send()
        assertEquals(listOf("a scarf", "a hat"), store.page.yours.map { it.words })
    }

    @Test
    fun a_refusal_keeps_the_words_with_its_reason() = runTest {
        val store = FakeIdeas()
        val ideas = ideas(store)
        ideas.refresh()
        store.refuse("send", "That's one we have.")
        ideas.write("a hat")
        assertEquals("That's one we have.", ideas.state.paper.sendFailure)
        assertEquals("a hat", ideas.state.paper.draft)
        ideas.setDraft("")
        assertNull("the reason goes with the words", ideas.state.paper.sendFailure)
    }

    @Test
    fun nothing_sends_without_words_on_a_shut_board_or_while_a_picture_opens() = runTest {
        val store = FakeIdeas()
        val ideas = ideas(store)
        ideas.refresh()
        ideas.write("  ")
        ideas.setDraft("a hat")
        val opening = CompletableDeferred<IdeaPhoto>()
        val adding = launch { ideas.addPhoto { opening.await() } }
        runCurrent()
        ideas.send()
        opening.completeExceptionally(IOException("not a picture"))
        adding.join()
        assertTrue(ideas.state.paper.pictureFailed)
        store.page = OuroIdeasPage(open = false)
        ideas.refresh()
        ideas.send()
        assertEquals(0, store.count("send"))
        assertTrue("its words keep the paper there", ideas.hasPaper)
        ideas.takePaper()
        ideas.setDraft("")
        assertTrue("so does being on it", ideas.hasPaper)
        ideas.leavePaper()
        assertFalse(ideas.hasPaper)
    }

    @Test
    fun it_reads_the_page_again_a_little_after_a_send() = runTest {
        val store = FakeIdeas()
        val ideas = ideas(store)
        ideas.refresh()
        ideas.write("a hat")
        assertEquals(1, store.count("load"))
        advanceTimeBy(11_999)
        assertEquals(1, store.count("load"))
        advanceTimeBy(2)
        assertEquals(2, store.count("load"))
    }

    // ---- Changing words

    @Test
    fun changing_words_gives_back_what_was_being_written() = runTest {
        val store = FakeIdeas(OuroIdeasPage(yours = listOf(mine("m"))))
        val ideas = ideas(store)
        ideas.refresh()
        ideas.setDraft("a scarf")
        ideas.changeWords("m")
        assertEquals("a hat", ideas.state.paper.draft)
        ideas.write("a red hat")
        assertEquals("a red hat", store.mine("m").words)
        assertEquals(IdeasScreen.Board, ideas.state.screen)
        assertEquals("a scarf", ideas.state.paper.draft)
    }

    @Test
    fun refused_words_stay_ready_to_send_as_a_new_idea_and_the_other_paper_comes_back_after() = runTest {
        val store = FakeIdeas(OuroIdeasPage(yours = listOf(mine("m"))))
        val ideas = ideas(store)
        ideas.refresh()
        ideas.setDraft("a scarf")
        ideas.changeWords("m")
        store.refuse("changeWords", "It's too late.")
        ideas.takePaper()
        ideas.write("a red hat")
        assertEquals("a red hat", ideas.state.paper.draft)
        assertEquals("It's too late.", ideas.state.paper.sendFailure)
        assertEquals(IdeasScreen.Board, ideas.state.screen)
        ideas.setDraft("")
        assertEquals("never under what they type next", "", ideas.state.paper.draft)
        ideas.leavePaper()
        assertEquals("a scarf", ideas.state.paper.draft)
    }

    @Test
    fun refused_words_and_their_reason_stay_when_the_board_shuts() = runTest {
        val store = FakeIdeas(OuroIdeasPage(yours = listOf(mine("m"))))
        val ideas = ideas(store)
        ideas.refresh()
        ideas.changeWords("m")
        store.refuse("changeWords", "It's too late.")
        store.page = store.page.copy(open = false)
        ideas.write("a red hat")
        assertFalse(ideas.isOpen)
        assertTrue(ideas.hasPaper)
        assertEquals("a red hat", ideas.state.paper.draft)
        assertEquals("It's too late.", ideas.state.paper.sendFailure)
        assertFalse(ideas.canSend)
    }

    @Test
    fun a_picture_still_opening_goes_on_the_paper_it_was_picked_for() = runTest {
        val store = FakeIdeas(OuroIdeasPage(yours = listOf(mine("m"))))
        val ideas = ideas(store)
        ideas.refresh()
        val opening = CompletableDeferred<IdeaPhoto>()
        val photo = IdeaPhoto(byteArrayOf(1))
        val adding = launch { ideas.addPhoto { opening.await() } }
        runCurrent()
        ideas.changeWords("m")
        opening.complete(photo)
        adding.join()
        assertNull(ideas.state.paper.photo)
        ideas.backToBoard()
        assertSame(photo, ideas.state.paper.photo)
    }

    // ---- Wanting, reporting, taking back

    @Test
    fun a_want_shows_at_once_and_is_undone_when_it_does_not_go_through() = runTest {
        val store = FakeIdeas(OuroIdeasPage(others = listOf(other("o"), other("in", place = OuroIdeaPlace.In))))
        val ideas = ideas(store)
        ideas.refresh()
        val gate = store.hold("want")
        store.loseCall("want")
        val wanting = launch { ideas.want("o", true) }
        runCurrent()
        assertTrue(ideas.others.first().wanted)
        ideas.want("o", false)
        gate.complete(Unit)
        wanting.join()
        assertFalse(ideas.others.first().wanted)
        assertEquals(IdeasWords.didNotGoThrough, ideas.problem("o"))
        ideas.want("in", true)
        assertEquals("one at a time, and only what isn't in yet", 1, store.count("want"))
    }

    @Test
    fun a_reported_idea_goes_at_once_and_comes_back_in_its_place_when_that_fails() = runTest {
        val store = FakeIdeas(OuroIdeasPage(others = listOf(other("a"), other("b"), other("c"))))
        val ideas = ideas(store)
        ideas.refresh()
        val gate = store.hold("report")
        store.loseCall("report")
        val reporting = launch { ideas.report("b") }
        runCurrent()
        assertEquals(listOf("a", "c"), ideas.others.map { it.id })
        gate.complete(Unit)
        reporting.join()
        assertEquals(listOf("a", "b", "c"), ideas.others.map { it.id })
        assertEquals(IdeasWords.didNotGoThrough, ideas.problem("b"))
    }

    @Test
    fun taking_everything_back_waits_for_what_is_on_its_way_and_lets_nothing_new_join() = runTest {
        val store = FakeIdeas(OuroIdeasPage(others = listOf(other("o", wanted = true))))
        val ideas = ideas(store)
        ideas.refresh()
        val gate = store.hold("send")
        ideas.setDraft("a hat")
        val sending = launch { ideas.send() }
        runCurrent()
        val back = async { ideas.takeAllBack() }
        runCurrent()
        assertEquals(0, store.count("takeAllBack"))
        gate.complete(Unit)
        sending.join()
        assertTrue(back.await())
        assertEquals(emptyList<OuroIdeaMine>(), ideas.yours)
        assertFalse(ideas.others.single().wanted)
        store.loseCall("takeAllBack")
        assertFalse(ideas.takeAllBack())
        assertEquals(IdeasWords.didNotGoThrough, ideas.problem(null))
    }

    @Test
    fun nothing_is_sent_while_everything_is_being_taken_back_and_an_agent_hears_why() = runTest {
        val store = FakeIdeas(OuroIdeasPage(yours = listOf(mine("m")), others = listOf(other("o"))))
        val ideas = ideas(store)
        ideas.refresh()
        val gate = store.hold("want")
        val wanting = launch { ideas.want("o", true) }
        runCurrent()
        val back = async { ideas.takeAllBack() }
        runCurrent()
        ideas.write("a scarf")
        for (call in listOf(OuroIdeasCall.TakeAllBack, OuroIdeasCall.Send("a hat"))) {
            assertEquals("Their ideas are being taken back. Try again when that's done.", runCatching { ideas.agent.run(call) }.exceptionOrNull()?.message)
        }
        assertEquals(0, store.count("send"))
        gate.complete(Unit)
        wanting.join()
        assertTrue(back.await())
        assertEquals(1, store.count("takeAllBack"))
        assertEquals("a scarf", ideas.state.paper.draft)
        ideas.send()
        assertEquals(listOf("a scarf"), store.page.yours.map { it.words })
    }

    @Test
    fun a_crowded_board_keeps_what_they_read_or_stopped_wanting_until_the_row_is_pressed_again() = runTest {
        val first = List(12) { other("i$it") }
        val store = FakeIdeas(OuroIdeasPage(others = first + other("wanted", wanted = true) + other("news", unseen = true)))
        val ideas = ideas(store)
        fun shown() = ideas.sections.ideas.map { it.id }
        val all = store.page.others.map { it.id }
        ideas.refresh()
        assertEquals(all, shown())
        ideas.saw(listOf("news"))
        ideas.want("wanted", false)
        assertEquals(all, shown())
        ideas.refresh()
        assertEquals(all, shown())
        ideas.open()
        assertEquals(first.map { it.id }, shown())
    }

    @Test
    fun it_offers_notifications_only_while_the_app_can_still_ask() = runTest {
        var asked = 0
        val ideas = ideas(FakeIdeas(), notify = object : OuroIdeasNotify {
            override suspend fun canAsk() = asked == 0
            override suspend fun ask() { asked++ }
        })
        ideas.refresh()
        assertTrue(ideas.state.canNotify)
        ideas.askToNotify()
        assertEquals(1, asked)
        assertFalse(ideas.state.canNotify)
    }

    // ---- An agent

    @Test
    fun an_agent_does_what_the_person_can_and_leaves_their_paper_alone() = runTest {
        val went = mutableListOf<String>()
        val store = FakeIdeas(
            OuroIdeasPage(
                yours = listOf(mine("q", state = OuroIdeaState.Asked), mine("i", state = OuroIdeaState.In, spot = "wheel.hat")),
                others = listOf(other("o"), other("r")),
            ),
        )
        val ideas = ideas(store, show = { went += it })
        ideas.refresh()
        ideas.setDraft("the person's own")
        assertEquals(
            mapOf("send" to null, "want" to listOf("o", "r"), "report" to listOf("o", "r"), "yes" to listOf("q"), "change-words" to listOf("q"), "take-down" to listOf("q"), "show" to listOf("i"), "take-all-back" to null),
            ideas.agent.actions().associate { it.action to it.ideas },
        )
        val agent = ideas.agent
        assertEquals("a scarf", agent.run(OuroIdeasCall.Send(" a scarf ")).yours.first().words)
        assertEquals("You and 2 others want this. We'll tell you when it's in the app.", agent.run(OuroIdeasCall.Want("o", true)).others!!.first().says)
        assertEquals(listOf("o"), agent.run(OuroIdeasCall.Report("r")).others!!.map { it.id })
        assertEquals("a red hat", agent.run(OuroIdeasCall.ChangeWords("q", "a red hat")).yours.single { it.id == "q" }.words)
        agent.run(OuroIdeasCall.Show("i"))
        assertEquals(listOf("wheel.hat"), went)
        agent.run(OuroIdeasCall.TakeDown("q"))
        assertEquals(emptyList<OuroIdeasAgentIdea>(), agent.run(OuroIdeasCall.TakeAllBack).yours)
        assertEquals("the person's own", ideas.state.paper.draft)
    }

    @Test
    fun an_agent_hears_why_a_call_cannot_be_done() = runTest {
        val store = FakeIdeas(OuroIdeasPage(open = false, yours = listOf(mine("m")), others = listOf(other("o"))))
        val ideas = ideas(store)
        ideas.refresh()
        suspend fun why(call: OuroIdeasCall): String? = try {
            ideas.agent.run(call)
            fail("$call went through")
            null
        } catch (e: IllegalStateException) {
            e.message
        }
        assertEquals("\"send\" isn't offered now. Read the board again for what is.", why(OuroIdeasCall.Send("a hat")))
        assertEquals("\"want\" doesn't work for m. Read the board again for the ideas it works for.", why(OuroIdeasCall.Want("m", true)))
        assertEquals("There are no words to send.", why(OuroIdeasCall.ChangeWords("m", " ")))
        store.refuse("want", "That idea isn't here any more.")
        assertEquals("That idea isn't here any more.", why(OuroIdeasCall.Want("o", true)))
        ideas.changeWords("m")
        assertEquals("The person is changing those words themselves.", why(OuroIdeasCall.TakeDown("m")))
    }

    @Test
    fun an_agents_send_that_had_no_answer_is_one_idea_when_it_tries_again() = runTest {
        val store = FakeIdeas()
        val ideas = ideas(store)
        ideas.refresh()
        store.loseReply("send")
        assertTrue(runCatching { ideas.agent.run(OuroIdeasCall.Send("a hat")) }.isFailure)
        ideas.agent.run(OuroIdeasCall.Send("a hat"))
        assertEquals(1, store.page.yours.size)
        // The same words once more, after an answer, are an idea of their own.
        ideas.agent.run(OuroIdeasCall.Send("a hat"))
        assertEquals(2, store.page.yours.size)
    }

    @Test
    fun the_same_words_sent_twice_at_once_are_one_send() = runTest {
        val store = FakeIdeas()
        val ideas = ideas(store)
        ideas.refresh()
        val gate = store.hold("send")
        val both = List(2) { async { ideas.agent.run(OuroIdeasCall.Send("a hat")) } }
        runCurrent()
        gate.complete(Unit)
        both.forEach { it.await() }
        assertEquals(1, store.count("send"))
    }
}
