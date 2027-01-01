// "Got an idea?": the state behind the row, the board and the spot, and the door an agent uses. It calls nothing but the
// store the app gives it, and keeps what it knows in memory only. Ported from ouro-ui's ideas.ts.
package bot.ouro.ui.hx.ideas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID

/**
 * What the app gives the board: its own service's calls. The board calls nothing else.
 *
 * Make them safe to run twice, because a reply can be lost: sending the same id again gives back the idea already sent.
 * Throw an [OuroIdeasRefusal] to refuse with a reason to show. Each runs on the main thread, so move a blocking call off it.
 */
interface OuroIdeasStore {
    /** The page for this person: [OuroIdeasPage.read] reads one from JSON. */
    suspend fun load(): OuroIdeasPage

    /** Sends an idea. [id] is made here, and stays the same when a send is tried again. [photo] is a JPEG with its place, date and camera taken off. */
    suspend fun send(id: String, words: String, photo: ByteArray?): OuroIdeaMine

    /** "Yes, that!" to the question on one of theirs. */
    suspend fun yes(id: String): OuroIdeaMine

    /**
     * Replaces the words of one of theirs, which then goes round again. When [id] hasn't arrived yet, refuse, and refuse it
     * too if it comes later: the board sends the words as a new idea.
     */
    suspend fun changeWords(id: String, words: String): OuroIdeaMine

    /** Takes one of theirs down. When [id] hasn't arrived yet, answer as usual, and refuse it if it comes later. */
    suspend fun takeDown(id: String)

    /** Deletes what they sent and what they said they want. */
    suspend fun takeAllBack()

    /** They want somebody else's idea, or don't any more. */
    suspend fun want(id: String, wanted: Boolean): OuroIdeaOther

    /** Hides somebody else's idea from them and tells whoever runs the board. */
    suspend fun report(id: String)

    /** They have seen the news on these. */
    suspend fun saw(ideas: List<OuroIdeaSeen>)

    /** The bytes of a drawing's picture, by its name ([OuroIdeaDrawing.screen] or [OuroIdeaDrawing.alone]). Left null, a drawing's words show instead. */
    val picture: (suspend (name: String) -> ByteArray)? get() = null
}

/** An idea whose news the person has seen. [state] is the one that was on the screen, as [OuroIdeasStore.load] gave it. */
data class OuroIdeaSeen(val id: String, val state: String)

/** The parts of the board an app can leave out. */
data class OuroIdeasParts(
    /** Other people's ideas. Without it, the board is only the person's own. */
    val board: Boolean = true,
    /** Drawings of an idea. */
    val drawings: Boolean = true,
    /** The frame around a finished idea, where it is in the app. */
    val frame: Boolean = true,
)

/** How the app asks to send notifications, when it can. */
interface OuroIdeasNotify {
    /** Whether there is still something to ask. */
    suspend fun canAsk(): Boolean

    /** Asks. It runs only when the person presses "Tell me on my phone". */
    suspend fun ask()
}

/** One thing an agent can do on the board ([OuroIdeasAgent.run]). [action] is the id [OuroIdeasAgent.actions] gives it. */
sealed class OuroIdeasCall(val action: String) {
    /** A call about one idea. */
    sealed class About(action: String) : OuroIdeasCall(action) {
        abstract val id: String
    }

    data class Send(val words: String) : OuroIdeasCall("send")

    data class Want(override val id: String, val on: Boolean) : About("want")

    data class Report(override val id: String) : About("report")

    data class Yes(override val id: String) : About("yes")

    data class ChangeWords(override val id: String, val words: String) : About("change-words")

    data class TakeDown(override val id: String) : About("take-down")

    data class Show(override val id: String) : About("show")

    data object TakeAllBack : OuroIdeasCall("take-all-back")
}

/** One thing an agent can do now, and the ids of the ideas it works for (null when it isn't about one idea). */
data class OuroIdeasOffer(val action: String, val title: String, val ideas: List<String>? = null)

/** An idea as an agent reads it. One of the person's own has a [state], and somebody else's a [place]. */
data class OuroIdeasAgentIdea(
    val id: String,
    val words: String?,
    val state: OuroIdeaState? = null,
    val place: OuroIdeaPlace? = null,
    val wanted: Boolean = false,
    val answer: String? = null,
    val line: String? = null,
    /** What its drawing shows. */
    val drawing: String? = null,
    /** The line the board shows under it. */
    val says: String? = null,
)

/** What an agent reads: the same things the person sees. */
data class OuroIdeasAgentState(
    val open: Boolean,
    /** Who can see an idea and whose AI reads it, which the person is told before Send. */
    val beforeSend: String,
    val yours: List<OuroIdeasAgentIdea>,
    /** Null when the app leaves other people's ideas out. */
    val others: List<OuroIdeasAgentIdea>?,
    val news: String?,
    val problem: String?,
)

/** The board's door for an agent. An app binds these to its own actions. */
interface OuroIdeasAgent {
    /** What the person sees. */
    fun read(): OuroIdeasAgentState

    /** What can be done now. */
    fun actions(): List<OuroIdeasOffer>

    /** Does one thing, as the person would. It throws [IllegalStateException] with the reason, in words, when it can't. */
    suspend fun run(call: OuroIdeasCall): OuroIdeasAgentState
}

/** A picture the person added, as the JPEG that is sent. Two are the same only when they are the same one. */
internal class IdeaPhoto(val jpeg: ByteArray)

internal sealed interface IdeasScreen {
    val id: String? get() = null

    data object Board : IdeasScreen

    /** "Is this what you meant?" */
    data class Question(override val id: String) : IdeasScreen

    /** The person is changing this idea's words. */
    data class Rewording(override val id: String) : IdeasScreen
}

/** A Send that had no answer, so it may have arrived. */
internal class Tried(val id: String, val words: String, val photo: IdeaPhoto?) {
    /** Its words were changed after it may have arrived, so the service may hold either. */
    var isChanged = false
}

/** One paper: what the person sees on it, which stays with it while they write on another, and its send that may have arrived. */
internal data class Paper(
    val draft: String = "",
    val photo: IdeaPhoto? = null,
    /** Its picture is still opening. */
    val isAddingPicture: Boolean = false,
    val pictureFailed: Boolean = false,
    /** Why its words didn't send. */
    val sendFailure: String? = null,
    /** Which paper it is, for a picture that is still opening. */
    val key: Any = Any(),
    val tried: Tried? = null,
    val draftId: String? = null,
) {
    val isBlank get() = draft.isEmpty() && photo == null && !isAddingPicture

    /** The reason words didn't send goes with the words. */
    fun withReason() = if (isBlank) copy(sendFailure = null) else this

    fun letGo() = copy(tried = null, draftId = null, sendFailure = sendFailure.takeIf { it != IdeasWords.didNotSend })
}

/** What went wrong with one idea, or with taking everything back when [id] is null. */
internal data class IdeasFailure(val id: String?, val says: String)

/** The finished idea the person is being shown, where it is in the app. */
internal data class IdeasLanding(val id: String, val spot: String, val words: String?, val isYours: Boolean, val drawing: OuroIdeaDrawing?)

/** What the screens read. A change replaces it whole. */
internal data class IdeasState(
    val page: OuroIdeasPage? = null,
    val paper: Paper = Paper(),
    val screen: IdeasScreen = IdeasScreen.Board,
    /** The idea the board opens at, because the row named its news. */
    val opensAt: String? = null,
    val landing: IdeasLanding? = null,
    val failure: IdeasFailure? = null,
    val didNotLoad: Boolean = false,
    val isLoading: Boolean = false,
    /** Ideas with a change on its way. */
    val busy: Set<String> = emptySet(),
    val isSending: Boolean = false,
    val isTakingBack: Boolean = false,
    /** The idea just sent, which swings onto the board. */
    val justSent: String? = null,
    /** The ideas sent since the app opened. */
    val sentHere: Set<String> = emptySet(),
    /** The page holds only what was sent here, because it hasn't loaded. */
    val isPartial: Boolean = false,
    val canNotify: Boolean = false,
    /** The person is on the paper. */
    val isOnPaper: Boolean = false,
    /** What the person was writing before they went to change another idea's words, the latest last. */
    val waiting: List<Paper> = emptyList(),
    /** Ideas a crowded board keeps for the rest of this visit: news the person has seen on it, and ones they pressed. */
    val kept: Set<String> = emptySet(),
    /** The new thing the person is at now. The service leaves it off the page once it has been seen. */
    val meeting: OuroIdeaNew? = null,
)

/**
 * "Got an idea?" for an app: its words, where ideas are kept, and what to do with a finished one. Make one, outside
 * composition (in the application or a view model), and give it to [OuroIdeasRow], [OuroIdeasBoard] and [OuroIdeasSpot]. It
 * calls nothing until one of them shows, and then only [store].
 *
 * ```kotlin
 * val ideas = OuroIdeas(
 *     app = "Weeknights",
 *     questions = listOf("what do you keep having to look up?", "what bugs you every single time?"),
 *     readBy = emptyList(),
 *     store = IdeaService(api),
 *     show = { spot -> places.trySend(spot) },
 * )
 * ```
 *
 * It outlives a turn of the phone, so `show` passes the place on (here to a channel) and never holds a `NavController`.
 */
class OuroIdeas(
    /** The app's name, as people know it. */
    internal val app: String,
    /** Questions the empty paper asks, one after another, in the app's own voice. */
    internal val questions: List<String>,
    /** The companies whose AI reads an idea first. The paper names them before Send. Leave it empty when only people read ideas. */
    private val readBy: List<String>,
    private val store: OuroIdeasStore,
    /** Goes to a place in the app: the `spot` of a finished idea. Without it, "Show me" isn't offered. */
    private val show: ((spot: String) -> Unit)? = null,
    /** Who can see an idea, when that isn't everybody on the board. */
    private val whoSees: String? = null,
    /** What to say right after Send, when answers take longer than a few minutes. */
    private val sent: String = IdeasWords.sent,
    private val parts: OuroIdeasParts = OuroIdeasParts(),
    private val notify: OuroIdeasNotify? = null,
    /** How long after a Send the board reads the page again, because answers often come within seconds. */
    private val readAfterMillis: Long = 12_000,
    /** Where the board's calls run, so a Send outlives the screen it was pressed on. Its dispatcher is the main thread's. */
    scope: CoroutineScope = CoroutineScope(Dispatchers.Main.immediate),
) {
    private val scope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))

    /** The door for an agent. */
    val agent: OuroIdeasAgent = object : OuroIdeasAgent {
        override fun read() = this@OuroIdeas.agentRead()

        override fun actions() = offers()

        override suspend fun run(call: OuroIdeasCall) = this@OuroIdeas.scope.async { agentRun(call) }.await()
    }

    internal var state by mutableStateOf(IdeasState())
        private set

    // The same, for what waits on it.
    private val changed = MutableStateFlow(state)

    // A new one for each change the service has made, so a page read before one never undoes it.
    private var changes = Any()

    // What an agent sent with no answer yet, by its words: the id they went under, and the words a page showed for it.
    private class Apart(val id: String, var shown: String? = null)

    private val triedApart = mutableMapOf<String, Apart>()

    // An agent's sends still going through, by their words, with the id each went under last.
    private class SendingApart(var id: String? = null) {
        lateinit var over: Deferred<String?>
    }

    private val sendingApart = mutableMapOf<String, SendingApart>()

    // The read in progress, which everybody who asks meanwhile waits for.
    private var reading: Job? = null
    private var later: Job? = null
    private val pictures = mutableMapOf<String, Deferred<ByteArray>>()

    private fun set(change: IdeasState.() -> IdeasState) {
        state = state.change()
        changed.value = state
    }

    /** Runs [work] so that it outlives the screen it was pressed on. */
    internal fun launch(work: suspend OuroIdeas.() -> Unit): Job = scope.launch { work() }

    // ---- What the screens show

    internal val hasBoard get() = parts.board
    internal val hasFrame get() = parts.frame

    // Only the app says where a picture comes from, so nothing on the page of ideas can point somewhere else.
    internal val hasDrawings get() = parts.drawings && store.picture != null

    /** Other people's ideas, when the board has them. */
    internal val others: List<OuroIdeaOther> get() = if (hasBoard) state.page?.others.orEmpty() else emptyList()
    internal val yours: List<OuroIdeaMine> get() = state.page?.yours.orEmpty()

    /** False while sending is shut. */
    internal val isOpen get() = state.page?.open ?: true

    /** The page hasn't loaded in full. */
    internal val needsLoad get() = state.page == null || state.isPartial

    // A take-back deletes everything, so nothing new joins it on the way.
    internal val canSend
        get() = state.run {
            paper.draft.isNotBlank() && !isSending && !isTakingBack && !paper.isAddingPicture && (screen is IdeasScreen.Rewording || isOpen)
        }

    internal val beforeSend get() = beforeSend(whoSees, hasBoard, state.page?.readBy ?: readBy)

    /** What the row says under "Got an idea?", or null without news. */
    val news: String? get() = findNews()?.says

    /** Something they sent or wanted has news they haven't seen, which the row's dot shows. */
    val hasUnseen: Boolean get() = yours.any { it.unseen } || others.any { it.wanted && it.unseen }

    internal val sections get() = sectionsFor(yours, others, if (state.screen is IdeasScreen.Rewording) "" else state.paper.draft, state.kept)

    internal fun mine(id: String?) = yours.find { it.id == id }

    /** The idea the open screen is about. */
    internal val subject get() = mine(state.screen.id)

    internal fun shown(drawing: OuroIdeaDrawing?) = drawing.takeIf { hasDrawings }

    /** An idea's one line, or what its drawing shows when the app leaves drawings out. */
    internal fun line(line: String?, drawing: OuroIdeaDrawing?) = line ?: if (hasDrawings) null else drawing?.says

    /** What came back on one of theirs. */
    internal fun answer(idea: OuroIdeaMine) = comeBack(idea, sent.takeIf { idea.id in state.sentHere && isOpen })

    /** What went wrong with one idea, or with taking everything back when [id] is null. */
    internal fun problem(id: String?) = state.failure?.takeIf { it.id == id }?.says

    /** Where a finished idea is in the app, when the app can go there. */
    internal fun spot(id: String): String? {
        if (show == null) return null
        mine(id)?.let { return it.spot.takeIf { _ -> it.state == OuroIdeaState.In && !it.update } }
        return others.find { it.id == id }?.let { it.spot.takeIf { _ -> it.place == OuroIdeaPlace.In && !it.update } }
    }

    /** The new thing somebody else asked for, when it is at this spot. */
    internal fun newAt(spot: String) = if (hasBoard) listOf(state.meeting, state.page?.new).find { it?.spot == spot } else null

    /** The bytes of a drawing's picture, asked for once. One that failed can be tried again. */
    internal suspend fun picture(name: String): ByteArray {
        val found = pictures[name] ?: scope.async { asked { requireNotNull(store.picture) { "The store has no picture." }(name) } }.also { pictures[name] = it }
        return try {
            found.await()
        } catch (e: Exception) {
            if (found.isCompleted && pictures[name] === found) pictures.remove(name)
            throw e
        }
    }

    /** The bytes weren't a picture, so the store is asked again the next time. */
    internal fun forgetPicture(name: String) {
        pictures.remove(name)
    }

    // ---- Reading the page

    /** Reads the page again. A page read while something was changing is read once more, so it never undoes it. */
    suspend fun refresh() = scope.launch { reload() }.join()

    private suspend fun reload() {
        val read = reading ?: scope.launch(start = CoroutineStart.LAZY) {
            try {
                readPage()
            } finally {
                reading = null
            }
        }.also { reading = it }
        read.join()
    }

    private suspend fun readPage() {
        set { copy(isLoading = true) }
        var failed = false
        for (tries in 0 until 3) {
            until { isQuiet }
            val before = changes
            val page = try {
                asked { store.load() }
            } catch (e: Exception) {
                e.unlessCancelled()
                failed = true
                break
            }
            if (before === changes && state.isQuiet) {
                set { copy(page = page, isPartial = false) }
                foundTried()
                break
            }
        }
        leaveMissing()
        set { copy(isLoading = false, didNotLoad = failed && needsLoad) }
        seeWhetherToNotify()
    }

    // A Send with no answer is on the page, so it did arrive. What the person writes next is an idea of its own, and never
    // replaces one they can see.
    private fun foundTried() {
        fun arrived(paper: Paper) = paper.tried?.let { mine(it.id) }
        // Only what was sent comes off a paper. Whatever else is on it stays, and so does a refusal's reason, which is about
        // the words on the paper now.
        fun isDone(paper: Paper, tried: Tried, idea: OuroIdeaMine) =
            paper.draft.trim() == (if (tried.isChanged) idea.words else tried.words) && paper.photo === tried.photo && !paper.isAddingPicture
        val waiting = state.waiting.mapNotNull { paper ->
            val idea = arrived(paper) ?: return@mapNotNull paper
            sentFromHere(idea.id)
            paper.letGo().takeUnless { isDone(paper, paper.tried!!, idea) || paper.isBlank }
        }
        set { copy(waiting = waiting) }
        // What an agent sent is a new idea again once a page shows that the words of the first one changed.
        triedApart.values.removeAll { sent ->
            val idea = mine(sent.id) ?: return@removeAll false
            val shown = sent.shown ?: idea.words.also { sent.shown = it }
            shown != idea.words
        }
        val inUse = state.paper
        val idea = arrived(inUse) ?: return
        sentFromHere(idea.id)
        // The person may be on the paper, so another one doesn't take its place until they leave it.
        if (isDone(inUse, inUse.tried!!, idea)) set { copy(justSent = idea.id, paper = Paper()) } else set { copy(paper = inUse.letGo()) }
    }

    private fun sentFromHere(id: String) = set { copy(sentHere = sentHere + id) }

    private val IdeasState.isQuiet get() = busy.isEmpty() && !isSending && !isTakingBack

    private suspend fun until(isSo: IdeasState.() -> Boolean) {
        while (!state.isSo()) changed.first { it.isSo() }
    }

    // A question about an idea that has moved on, or gone, has nothing left to ask.
    private fun leaveMissing() {
        if (state.screen is IdeasScreen.Question && subject?.state != OuroIdeaState.Asked) set { copy(screen = IdeasScreen.Board) }
    }

    private suspend fun seeWhetherToNotify() {
        val can = try {
            asked { notify?.canAsk() ?: false }
        } catch (e: Exception) {
            // It can't be asked, so it isn't offered.
            e.unlessCancelled()
            false
        }
        set { copy(canNotify = can) }
    }

    private fun readLater() {
        later?.cancel()
        later = scope.launch {
            delay(readAfterMillis)
            // On its own, so that the next Send cancels the wait and never the read.
            scope.launch { reload() }
        }
    }

    // ---- Getting around

    /**
     * What pressing the row does. It gives true when the board should open: a finished idea is shown where it is instead, a
     * question is asked first, and other news is where the board opens.
     */
    internal fun open(): Boolean {
        if (state.screen is IdeasScreen.Rewording) return true
        val news = findNews()
        val elsewhere = news?.arrived?.takeIf { spot(it) != null }
        set {
            copy(
                kept = emptySet(),
                screen = news?.asked?.let { IdeasScreen.Question(it.id) } ?: IdeasScreen.Board,
                opensAt = if (elsewhere != null) null else news?.arrived ?: news?.told,
            )
        }
        elsewhere?.let(::show)
        return elsewhere == null
    }

    /** The board has opened at the news the row named. */
    internal fun opened() = set { copy(opensAt = null) }

    /** Goes to a finished idea, where it is in the app. */
    internal fun show(id: String) {
        val spot = spot(id) ?: return
        val own = mine(id)
        val landing = if (own != null) {
            IdeasLanding(id, spot, own.words, isYours = true, shown(own.drawing))
        } else {
            others.find { it.id == id && it.wanted }?.let { IdeasLanding(id, spot, null, isYours = false, shown(it.drawing)) }
        }
        set { copy(landing = landing) }
        show!!(spot)
        saw(listOf(id))
    }

    /** The person left the place a finished idea is. */
    internal fun left(spot: String) {
        if (state.landing?.spot == spot) set { copy(landing = null) }
    }

    /** The person met the new thing somebody else asked for. */
    internal fun met(made: OuroIdeaNew) {
        set { copy(meeting = made) }
        quietly { store.saw(listOf(OuroIdeaSeen(made.id, OuroIdeaPlace.In.wire))) }
    }

    /** The person left the new thing, so its caption doesn't come back. */
    internal fun leftNew(made: OuroIdeaNew) {
        if (state.meeting?.id == made.id) set { copy(meeting = null) }
        if (state.page?.new?.id != made.id) return
        changes = Any()
        set { copy(page = page?.copy(new = null)) }
    }

    /** The person has seen the news on these ideas. */
    internal fun saw(ids: Collection<String>) {
        val fresh = yours.filter { it.unseen && it.id in ids }.map { OuroIdeaSeen(it.id, it.given) } +
            others.filter { it.unseen && it.id in ids }.map { OuroIdeaSeen(it.id, it.place.wire) }
        if (fresh.isEmpty()) return
        changes = Any()
        set {
            copy(
                kept = kept + fresh.map { it.id },
                page = page?.copy(
                    yours = page.yours.map { if (it.id in ids) it.copy(unseen = false) else it },
                    others = page.others.map { if (it.id in ids) it.copy(unseen = false) else it },
                ),
            )
        }
        quietly { store.saw(fresh) }
    }

    private fun findNews() = state.page?.let { newsFor(it.copy(others = others), hasDrawings) }

    // The service hears of it again next time, so nobody is told it failed.
    private fun quietly(work: suspend () -> Unit) {
        scope.launch {
            try {
                asked(work)
            } catch (e: Exception) {
                e.unlessCancelled()
            }
        }
    }

    // ---- Writing

    internal fun setDraft(draft: String) = set { copy(paper = paper.copy(draft = draft).withReason()) }

    internal fun removePhoto() = set { copy(paper = paper.copy(photo = null).withReason()) }

    /** Adds a picture once it has opened, to the paper it was picked for, wherever that is by then. */
    internal suspend fun addPhoto(open: suspend () -> IdeaPhoto) {
        val key = state.paper.key
        set { copy(paper = paper.copy(isAddingPicture = true, pictureFailed = false)) }
        val photo = try {
            asked { open() }
        } catch (e: Exception) {
            e.unlessCancelled()
            null
        }
        fun settled(paper: Paper) = if (paper.key !== key) paper else paper.copy(photo = photo ?: paper.photo, pictureFailed = photo == null, isAddingPicture = false).withReason()
        set { copy(paper = settled(paper), waiting = waiting.map(::settled)) }
    }

    /** There is a paper to show: while sending is open, while there is something on one, or while the person is on it. */
    internal val hasPaper get() = isOpen || !state.paper.isBlank || state.waiting.any { !it.isBlank } || state.isOnPaper

    /** The person came to the paper. */
    internal fun takePaper() = set { copy(isOnPaper = true) }

    /**
     * The person went on to something else. When they had cleared the paper, the one that waits takes its place. That never
     * happens while they are still on the paper, where it would put other words under what they type next.
     */
    internal fun leavePaper() {
        set { copy(isOnPaper = false) }
        if (state.screen is IdeasScreen.Rewording || !state.paper.isBlank || state.waiting.all { it.isBlank }) return
        // What the cleared one sent may have arrived, so it comes last instead of going.
        set { copy(waiting = listOf(paper) + waiting) }
        nextPaper()
    }

    private fun nextPaper() = set { copy(paper = waiting.lastOrNull() ?: Paper(), waiting = waiting.dropLast(1)) }

    /** The paper that swung onto the board has settled. */
    internal fun settled(id: String) {
        if (state.justSent == id) set { copy(justSent = null) }
    }

    /** Sends what the person wrote, or the new words for the idea they're changing. */
    internal suspend fun send() {
        if (!canSend) return
        val screen = state.screen
        val words = state.paper.draft.trim()
        val photo = state.paper.photo
        val isAgain = state.paper.tried != null
        set { copy(isSending = true, failure = null, paper = paper.copy(sendFailure = null)) }
        try {
            if (screen is IdeasScreen.Rewording) {
                val reworded = asked { store.changeWords(screen.id, words) }
                forgetApart(screen.id)
                keep(reworded)
                set { copy(screen = IdeasScreen.Board, justSent = screen.id) }
            } else {
                val idea = deliver(words, photo)
                keepNew(idea)
                set { copy(justSent = idea.id) }
            }
            set { copy(isOnPaper = false) }
            nextPaper()
        } catch (e: Exception) {
            e.unlessCancelled()
            set { copy(isSending = false, paper = paper.copy(sendFailure = problemWords(e, IdeasWords.didNotSend))) }
            if (e !is OuroIdeasRefusal) return
            // The old idea can't take these words, so they stay on the paper, ready to send as a new idea. What was being
            // written before comes back after that.
            if (screen is IdeasScreen.Rewording) set { copy(screen = IdeasScreen.Board) }
            reload()
            return
        }
        set { copy(isSending = false) }
        readLater()
        if (state.isPartial || isAgain) reload()
    }

    private fun trying(tried: Tried?) = set { copy(paper = paper.copy(tried = tried)) }

    /**
     * Sends an idea, once. When an earlier Send had no answer it may have arrived, so the same words go again under the same
     * id, and new words change that idea instead of making a second one.
     */
    private suspend fun deliver(words: String, photo: IdeaPhoto?): OuroIdeaMine {
        val earlier = state.paper.tried
        if (earlier != null) {
            try {
                if (earlier.photo !== photo) {
                    asked { store.takeDown(earlier.id) }
                } else if (earlier.words == words && !earlier.isChanged) {
                    return post(earlier)
                } else {
                    earlier.isChanged = true
                    return asked { store.changeWords(earlier.id, words) }
                }
            } catch (_: OuroIdeasRefusal) {
                // The service doesn't have it, or won't change it, so these words are an idea of their own.
            }
            set { copy(paper = paper.copy(draftId = null)) }
        }
        val id = state.paper.draftId ?: newId()
        val idea = Tried(id, words, photo)
        set { copy(paper = paper.copy(draftId = id, tried = idea)) }
        return try {
            post(idea)
        } catch (e: OuroIdeasRefusal) {
            // It was refused, so it never arrived. An earlier one still may have.
            trying(earlier)
            throw e
        }
    }

    private suspend fun post(idea: Tried) = asked { store.send(idea.id, idea.words, idea.photo?.jpeg) }

    private fun newId() = UUID.randomUUID().toString()

    // ---- Their own ideas

    /** "Is this what you meant?" for one of theirs. */
    internal fun ask(id: String) {
        if (state.screen !is IdeasScreen.Rewording && mine(id)?.state == OuroIdeaState.Asked) set { copy(screen = IdeasScreen.Question(id), failure = null) }
    }

    /** "Yes, that!" */
    internal suspend fun yes(id: String) = change(id) { keep(asked { store.yes(id) }) }

    /** Puts one of theirs back on the paper, to change its words. */
    internal fun changeWords(id: String) {
        val idea = mine(id)
        if (idea?.canChange != true || state.screen is IdeasScreen.Rewording || state.isSending || id in state.busy) return
        leavePaper()
        set { copy(waiting = waiting + paper, paper = Paper(draft = idea.words), screen = IdeasScreen.Rewording(id), failure = null) }
    }

    /** Back to the board, with whatever they were writing before. */
    internal fun backToBoard() {
        if (state.screen is IdeasScreen.Rewording) {
            if (state.isSending) return
            set { copy(isOnPaper = false) }
            nextPaper()
        }
        set { copy(screen = IdeasScreen.Board, failure = null) }
    }

    internal suspend fun takeDown(id: String) = change(id) {
        asked { store.takeDown(id) }
        forgetApart(id)
        setYours { yours -> yours.filter { it.id != id } }
    }

    // The person moved on from what an agent sent, so the same words from now on are a new idea. This comes before the page
    // changes, because whoever watches the page may send them as soon as it does.
    private fun forgetApart(id: String) {
        triedApart.values.removeAll { it.id == id }
        sendingApart.values.removeAll { it.id == id }
    }

    /** Takes down what they sent and what they said they want. It gives true once that's done. */
    internal suspend fun takeAllBack(): Boolean {
        if (state.isTakingBack) return false
        set { copy(isTakingBack = true, failure = null) }
        var done = false
        try {
            until { busy.isEmpty() && !isSending }
            asked { store.takeAllBack() }
            setYours { emptyList() }
            triedApart.clear()
            sendingApart.clear()
            setOthers { others -> others.map { if (it.wanted) it.copy(wanted = false, count = null) else it } }
            done = true
        } catch (e: Exception) {
            e.unlessCancelled()
            set { copy(failure = IdeasFailure(null, problemWords(e, IdeasWords.didNotGoThrough))) }
        }
        set { copy(isTakingBack = false) }
        reload()
        return done
    }

    // ---- Other people's ideas

    internal suspend fun want(id: String, wanted: Boolean) {
        val before = others.find { it.id == id }
        if (before == null || before.wanted == wanted || !before.canWant) return
        set { copy(kept = kept + id) }
        change(id) {
            replace(before.copy(wanted = wanted, count = null))
            try {
                replace(asked { store.want(id, wanted) })
            } catch (e: Exception) {
                replace(before)
                throw e
            }
        }
    }

    /** Hides somebody else's idea at once, and says so to whoever runs the board. */
    internal suspend fun report(id: String) {
        val at = others.indexOfFirst { it.id == id }
        val reported = others.getOrNull(at)?.takeIf { it.canReport } ?: return
        change(id) {
            setOthers { others -> others.filter { it.id != id } }
            try {
                asked { store.report(id) }
            } catch (e: Exception) {
                setOthers { others -> others.take(at) + reported + others.drop(at) }
                throw e
            }
        }
    }

    /** Asks to send notifications, because the person pressed the button that offers it. */
    internal suspend fun askToNotify() {
        try {
            asked { notify?.ask() }
        } catch (e: Exception) {
            // What it can do now is read below either way.
            e.unlessCancelled()
        }
        seeWhetherToNotify()
    }

    // ---- Changing the page

    /** One change to one idea: never two at once, and what went wrong is said on that idea. */
    private suspend fun change(id: String, work: suspend () -> Unit) {
        if (state.isTakingBack || id in state.busy) return
        set { copy(busy = busy + id, failure = failure.takeIf { it?.id != id }) }
        try {
            work()
            set { copy(busy = busy - id) }
        } catch (e: Exception) {
            e.unlessCancelled()
            set { copy(busy = busy - id, failure = IdeasFailure(id, problemWords(e, IdeasWords.didNotGoThrough))) }
            if (e is OuroIdeasRefusal) reload()
        }
    }

    private fun setYours(change: (List<OuroIdeaMine>) -> List<OuroIdeaMine>) {
        changes = Any()
        set { copy(page = page?.copy(yours = change(page.yours))) }
        leaveMissing()
    }

    private fun setOthers(change: (List<OuroIdeaOther>) -> List<OuroIdeaOther>) {
        changes = Any()
        set { copy(page = page?.copy(others = change(page.others))) }
    }

    private fun replace(idea: OuroIdeaOther) = setOthers { others -> others.map { if (it.id == idea.id) idea else it } }

    private fun keep(idea: OuroIdeaMine) = setYours { yours -> if (yours.any { it.id == idea.id }) yours.map { if (it.id == idea.id) idea else it } else listOf(idea) + yours }

    private fun keepNew(idea: OuroIdeaMine) {
        sentFromHere(idea.id)
        if (state.page == null) set { copy(page = OuroIdeasPage(), isPartial = true) }
        keep(idea)
    }

    // ---- For an agent

    private fun agentRead() = OuroIdeasAgentState(
        open = isOpen,
        beforeSend = beforeSend,
        yours = yours.map {
            OuroIdeasAgentIdea(it.id, it.words, state = it.state, answer = answer(it), line = line(it.line, it.drawing), drawing = shown(it.drawing)?.says)
        },
        others = if (!hasBoard) null else others.map {
            OuroIdeasAgentIdea(
                it.id, it.words, place = it.place, wanted = it.wanted, answer = it.answer, line = line(it.line, it.drawing), drawing = shown(it.drawing)?.says,
                says = if (it.place == OuroIdeaPlace.No) null else statusFor(it),
            )
        },
        news = news,
        problem = state.failure?.says ?: state.paper.sendFailure ?: IdeasWords.didNotLoad.takeIf { state.didNotLoad },
    )

    private fun offers(): List<OuroIdeasOffer> {
        val each = listOf(
            OuroIdeasOffer("want", "I want this, or not any more", others.filter { it.canWant }.map { it.id }),
            OuroIdeasOffer("report", IdeasWords.report, others.filter { it.canReport }.map { it.id }),
            OuroIdeasOffer("yes", IdeasWords.yes, yours.filter { it.state == OuroIdeaState.Asked }.map { it.id }),
            OuroIdeasOffer("change-words", "Change my words, which replaces what was sent", yours.filter { it.canChange }.map { it.id }),
            OuroIdeasOffer("take-down", IdeasWords.takeDown, yours.filter { it.state != OuroIdeaState.In }.map { it.id }),
            OuroIdeasOffer("show", "Show me where it is in the app", (yours.map { it.id } + others.map { it.id }).filter { spot(it) != null }),
        ).filter { !it.ideas.isNullOrEmpty() }
        return listOfNotNull(OuroIdeasOffer("send", "Send an idea, in the person's own words").takeIf { isOpen }) + each +
            listOfNotNull(OuroIdeasOffer("take-all-back", "Take back my ideas: deletes everything they sent and wanted").takeIf { yours.isNotEmpty() })
    }

    private suspend fun agentRun(call: OuroIdeasCall): OuroIdeasAgentState {
        val offered = offers().find { it.action == call.action }
        check(!state.isTakingBack) { "Their ideas are being taken back. Try again when that's done." }
        if (call is OuroIdeasCall.About) {
            check(offered?.ideas?.contains(call.id) == true) { "\"${call.action}\" doesn't work for ${call.id}. Read the board again for the ideas it works for." }
            check(call.id !in state.busy) { "Something is still going through for ${call.id}. Try again when it's done." }
            check(state.screen != IdeasScreen.Rewording(call.id)) { "The person is changing those words themselves." }
        } else {
            check(offered != null) { "\"${call.action}\" isn't offered now. Read the board again for what is." }
        }
        val words = (call as? OuroIdeasCall.Send)?.words ?: (call as? OuroIdeasCall.ChangeWords)?.words
        check(words == null || words.isNotBlank()) { "There are no words to send." }
        act(call)?.let { throw IllegalStateException(it) }
        return agentRead()
    }

    /** Does what an agent asked, and gives what went wrong. */
    private suspend fun act(call: OuroIdeasCall): String? {
        when (call) {
            // It goes beside whatever the person is writing, and leaves that alone.
            is OuroIdeasCall.Send -> return sendOnce(call.words.trim())
            is OuroIdeasCall.ChangeWords -> return apart(call.id) {
                val reworded = asked { store.changeWords(call.id, call.words.trim()) }
                forgetApart(call.id)
                keep(reworded)
            }
            is OuroIdeasCall.TakeAllBack -> {
                takeAllBack()
                return problem(null)
            }
            is OuroIdeasCall.Show -> {
                show(call.id)
                return null
            }
            is OuroIdeasCall.Want -> want(call.id, call.on)
            is OuroIdeasCall.Report -> report(call.id)
            is OuroIdeasCall.Yes -> yes(call.id)
            is OuroIdeasCall.TakeDown -> takeDown(call.id)
        }
        return problem(call.id)
    }

    // The same words sent again meanwhile are the same send. It's noted before it starts, because starting tells everybody
    // who watches the board, and one of them may send the same.
    private suspend fun sendOnce(words: String): String? {
        sendingApart[words]?.let { return it.over.await() }
        val own = SendingApart()
        own.over = scope.async(start = CoroutineStart.LAZY) {
            try {
                sendApart(words, own)
            } finally {
                // Once its idea was taken down or changed, a later send of the same words may be in its place.
                if (sendingApart[words] === own) sendingApart.remove(words)
            }
        }
        sendingApart[words] = own
        return own.over.await()
    }

    // One that had no answer may have arrived, so the same words go again as the same idea, unless the page shows it.
    private suspend fun sendApart(words: String, own: SendingApart): String? {
        val tried = triedApart[words]
        if (tried != null && mine(tried.id) != null) {
            sentFromHere(tried.id)
            return null
        }
        suspend fun post(id: String) {
            own.id = id
            keepNew(asked { store.send(id, words, null) })
        }
        val id = tried?.id ?: newId()
        triedApart[words] = Apart(id, tried?.shown)
        return apart(id) {
            try {
                post(id)
            } catch (e: OuroIdeasRefusal) {
                triedApart.remove(words)
                if (tried?.shown == null) throw e
                // The page showed that idea once and the service won't have it back: it was taken down somewhere else.
                val next = newId()
                triedApart[words] = Apart(next)
                try {
                    post(next)
                } catch (again: OuroIdeasRefusal) {
                    triedApart.remove(words)
                    throw again
                }
            }
            triedApart.remove(words)
        }
    }

    private suspend fun apart(id: String, work: suspend () -> Unit): String? {
        set { copy(busy = busy + id) }
        var failed: String? = null
        try {
            work()
            readLater()
        } catch (e: Exception) {
            e.unlessCancelled()
            failed = problemWords(e, IdeasWords.didNotSend)
        }
        set { copy(busy = busy - id) }
        if (failed == null && state.isPartial) reload()
        return failed
    }
}

// A store's own time limit is a cancellation too. To the board that is a call with no answer, which may have arrived.
private suspend fun <T> asked(call: suspend () -> T): T = try {
    call()
} catch (e: CancellationException) {
    currentCoroutineContext().ensureActive()
    throw IOException("The call was cut off.", e)
}

internal fun Exception.unlessCancelled() {
    if (this is CancellationException) throw this
}
