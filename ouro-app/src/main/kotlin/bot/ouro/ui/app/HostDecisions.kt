// What an app's host does next, and nothing else: no clock, file, lock, process or screen. A port of core's reference
// host (scripts/app-host-reference.mts), which vendor/core/app-host.cases.json comes from; its names are kept so the two
// can be read side by side. Every input changes the state, and then `settle` alone decides what is sent next, when a new
// brain starts and when the lock goes.
package bot.ouro.ui.app

import bot.ouro.ui.hx.composed.ComposedJson
import java.math.BigInteger

internal class HostDecisions(private val screen: ScreenRules) {
    enum class Phase { New, Running, Background, Waiting, Closing, Stopped, Fallback }
    enum class LockState { Held, Released, Waiting }
    private enum class JobState {
        Running,

        /** A save whose brain has gone: it runs to its end and nobody is told. */
        Finishing,
        AnswerWaiting,
        AnswerDelivered,
        Ended,
    }

    private class OpenJob(val job: Json, val generation: Int, var state: JobState, val holdsLock: Boolean) {
        val id get() = job["id"] as String
        val isSave get() = job["kind"] in HostMessages.STORE_JOBS
        val opensPage get() = job["kind"] in HostMessages.FRONT_JOBS
        val finishes get() = job["finish"] == true
        val runs get() = state == JobState.Running || state == JobState.Finishing
    }

    private sealed interface Queued { val message: Json }
    private class Plain(override val message: Json) : Queued
    private class QueuedEvent(override val message: Json, val drawn: Json) : Queued
    private class QueuedCall(override val message: Json, val keepAs: String) : Queued

    private class OpenedWith(val link: String, val keepAs: String, var tries: Int)

    /** An entry the brain is done with, and the saves it still waits for. [answered]: it answered the link or push. */
    private class Leaving(val entry: String, val saves: MutableSet<String>, val generation: Int, val answered: Boolean)

    private enum class Takeover { Asked, Given }

    var platform = HostPlatform.Phone; private set
    var phase = Phase.New; private set
    var inForeground = true; private set
    var lock = LockState.Released; private set
    var revision = 0L; private set

    /** The revision the brain knows, or null when there is no brain. */
    var loadedRevision: Long? = null; private set
    var generation = 0; private set
    var unprovedStarts = 0; private set
    var wakeAt: Long? = null; private set
    var tree: Json? = null; private set
    private val entries = mutableListOf<InboxEntry>()
    val inbox: List<InboxEntry> get() = entries.toList()

    /** Whether a message is with the brain, so its ten seconds are running. */
    val isAsking get() = active != null

    /** Whether a link or a push kept under this id still waits here for a brain's answer. */
    fun waitsHere(id: String) = activeCall?.keepAs == id || queue.any { it is QueuedCall && it.keepAs == id }

    /** Whether the brain has answered what is kept under this id, and nothing it saved then has failed. Its entry may wait for those saves. */
    fun isDoneWith(id: String) = leaving.any { it.entry == id }

    private var backWork = false
    private var nextStart: Json? = null
    private var openedWith: OpenedWith? = null
    private var capabilities: List<*> = emptyList<Any?>()
    private var startedAt: Long? = null
    private val queue = ArrayDeque<Queued>()
    private var active: Json? = null
    private var activeCall: QueuedCall? = null
    private var activeMilliseconds = 0L
    private val jobs = mutableListOf<OpenJob>()

    /** Every job id this brain has used. The jobs themselves are let go of once they end. */
    private val usedJobIds = HashSet<String>()
    private val given = HashSet<String>()
    private val counted = HashSet<String>()
    private var takeover: Takeover? = null

    /** When another process asked for the store. The lock goes [TAKEOVER_TIMEOUT_MS] later at the latest. */
    var takeoverAskedAt: Long? = null; private set

    /** What the brain last said: whether back does something on its screen. */
    private var canBack = false
    private var brainToldBack = false
    private var lockBusy = false
    private var inUsePage = false
    private var keptInFlight: String? = null
    private val leaving = mutableListOf<Leaving>()
    private val lastWords = HashMap<String, Pair<Any?, String>>()

    private val effects = mutableListOf<HostEffect>()

    private val ended get() = phase == Phase.Closing || phase == Phase.Stopped || phase == Phase.Fallback
    private val isClosing get() = isClosingMessage(active) || queue.any { isClosingMessage(it.message) }

    /** Takes one thing that happened and gives what to do about it, in order. */
    fun step(input: HostInput): List<HostEffect> {
        effects.clear()
        val problems = inputProblems(input)
        if (problems.isNotEmpty()) {
            report(problems.joinToString("; "))
        } else {
            take(input)
            settle(input.now)
            settleBack()
            jobs.removeAll { it.state == JobState.Ended }
        }
        return effects.toList()
    }

    /** Problems in what the kit itself hands over. A reply is checked part by part, and a job's result where it is used. */
    private fun inputProblems(input: HostInput): List<String> = when (input) {
        is HostInput.Open -> {
            val kept = if (input.store != null) input.keepAs else input.errand
            HostMessages.messageProblems(input.start) + listOfNotNull("open: a link needs an id for the inbox".takeIf { input.start["link"] != null && kept == null })
        }
        is HostInput.LockAcquired -> HostMessages.messageProblems(input.start)
        is HostInput.BrainFault -> HostMessages.messageProblems(input.start)
        is HostInput.Clock -> HostMessages.messageProblems(input.start)
        is HostInput.Message ->
            HostMessages.messageProblems(input.message) +
                listOfNotNull("message: back is an input of its own".takeIf { isBack(input.message) }) +
                listOfNotNull("keepAs: a link or a push needs an id for the inbox".takeIf { isCall(input.message) && input.keepAs.isNullOrEmpty() })
        is HostInput.Event -> HostMessages.messageProblems(input.message)
        else -> emptyList()
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Small steps
    // -----------------------------------------------------------------------------------------------------------------

    private fun report(reason: String) { effects += HostEffect.Report(reason) }

    private fun message(now: Long, type: String, vararg fields: Pair<String, Any?>): Json =
        linkedMapOf<String, Any?>("v" to HostMessages.VERSION, "now" to now, "type" to type).apply { putAll(fields) }

    private fun failure(error: String): Json = linkedMapOf("ok" to false, "error" to error)

    private fun findJob(id: Any?, generation: Int) = jobs.find { it.id == id && it.generation == generation }

    private fun answer(item: OpenJob, result: Json, now: Long) {
        item.state = JobState.AnswerWaiting
        queue += Plain(message(now, "answer", "id" to item.id, "result" to result))
    }

    /** Stops a job, and takes its answer back out of the queue if it's waiting there. */
    private fun cancel(item: OpenJob, answerAt: Long?) {
        if (item.state == JobState.Ended || item.state == JobState.AnswerDelivered) return
        if (item.runs) effects += HostEffect.CancelJob(item.id, item.generation)
        if (item.generation == generation) queue.removeAll { it.message["type"] == "answer" && it.message["id"] == item.id }
        val told = item.state != JobState.Finishing
        item.state = JobState.Ended
        saveEnded(item, landed = false)
        if (told && answerAt != null) answer(item, failure("cancelled"), answerAt)
    }

    /** An errand goes once every save it waits for has landed. When one didn't, the entry stays. */
    private fun saveEnded(item: OpenJob, landed: Boolean) {
        val waiting = leaving.filter { it.generation == item.generation && item.id in it.saves }
        if (!landed) {
            leaving.removeAll(waiting)
            return
        }
        waiting.forEach { it.saves.remove(item.id) }
        clearInbox()
    }

    private fun clearInbox() {
        if (lock != LockState.Held) return
        for (done in leaving.filter { it.saves.isEmpty() }) {
            entries.find { it.id == done.entry }?.let { effects += HostEffect.Inbox(InboxAction.Delete, it) }
            entries.removeAll { it.id == done.entry }
        }
        leaving.removeAll { it.saves.isEmpty() }
    }

    private fun clearStarts() {
        if (lock != LockState.Held) return
        startedAt = null
        if (unprovedStarts == 0) return
        unprovedStarts = 0
        if (platform == HostPlatform.Phone) effects += HostEffect.PersistStarts(0)
    }

    /** Only a brain that is still there, and has answered its start, has started well. */
    private fun startedWell() {
        if (loadedRevision != null && active?.get("type") != "start") clearStarts()
    }

    private fun lastedAMinute(now: Long) = startedAt?.let { atLeast(now, it, GOOD_START_MS) } == true

    private fun askForLock() {
        if (lock != LockState.Released) return
        lock = LockState.Waiting
        effects += HostEffect.Lock(LockAction.Acquire)
    }

    /** An app that has let go in the back takes the lock again for this. */
    private fun wakeForWork() {
        if (lock != LockState.Released) return
        if (!inForeground) backWork = true
        askForLock()
    }

    private fun count(id: String, more: Int) {
        val at = entries.indexOfFirst { it.id == id }
        val entry = entries[at]
        entries[at] = entry.copy(tries = (entry.tries ?: 0) + more)
        effects += HostEffect.Inbox(InboxAction.Count, entries[at])
    }

    /** A waiting back goes with its screen: done later, it could take a person somewhere they never asked to go. */
    private fun forgetBacks() { queue.removeAll { isBack(it.message) } }

    private val backIsTheBrains get() = canBack && !ended && !inUsePage && !isClosing

    /** Android hears who has back as soon as that changes, because it needs to know before a finger starts to drag. */
    private fun settleBack() {
        val brain = backIsTheBrains
        if (brain != brainToldBack) effects += HostEffect.BackGoesTo(brain)
        brainToldBack = brain
    }

    private fun showInUse() {
        forgetBacks()
        inUsePage = true
        effects += HostEffect.Fallback(FallbackReason.StoreInUse)
        effects += HostEffect.OfferTakeover
    }

    private fun busyWith(id: String) = (active?.get("type") == "errand" && active?.get("id") == id) || keptInFlight == id

    /** A brain that hasn't stopped did no harm with what it isn't still busy with. */
    private fun takeBackTries() {
        if (lock == LockState.Held) for (entry in inbox) if (entry.id in counted && !busyWith(entry.id)) count(entry.id, -1)
    }

    private fun letGo() {
        forgetBacks()
        takeoverAskedAt = null
        backWork = false
        lockBusy = false
        // It ended in good order, so what it was given did no harm, except perhaps what it's still busy with.
        takeBackTries()
        // What it's still busy with keeps its count until the brain answers, so one brain never counts twice.
        counted.retainAll { busyWith(it) }
        // Letting go also takes back a request that hasn't been met.
        if (lock != LockState.Released) effects += HostEffect.Lock(LockAction.Release)
        lock = LockState.Released
        if (takeover != null && !ended) {
            takeover = Takeover.Given
            showInUse()
            // A person who came back here gets it when the other one closes.
            if (inForeground) askForLock()
        }
    }

    private fun gotLock(store: StoreState) {
        lock = LockState.Held
        lockBusy = false
        revision = store.revision
        entries.clear()
        entries.addAll(store.inbox)
        // A phone's waiting links and pushes are in the inbox, where another process may have dealt with them meanwhile.
        if (platform == HostPlatform.Phone) queue.removeAll { item -> item is QueuedCall && entries.none { it.id == item.keepAs && mayGive(it) } }
        // A phone's count outlives a crash, which takes the app with it. In a browser the host outlives its brain and counts for itself.
        if (platform == HostPlatform.Phone) unprovedStarts = store.unprovedStarts
        // Another process has changed what this brain read, so it's out of date.
        if (loadedRevision != null && loadedRevision != store.revision) {
            val closing = isClosing
            forgetBrain()
            if (closing) leave()
        }
        clearInbox()
        if (!ended && loadedRevision == null && unprovedStarts >= BAD_STARTS) showFallback(FallbackReason.BadStarts)
    }

    private fun refuse(message: Json) { effects += HostEffect.RefuseEvent(message["id"] as String, message["event"] as String) }

    private fun refuseWaitingEvents() {
        for (item in queue) if (item is QueuedEvent) refuse(item.message)
        queue.removeAll { it is QueuedEvent }
    }

    private fun keep(change: String, value: Any?, id: String, tries: Int = 0): InboxEntry {
        val entry = InboxEntry(id, linkedMapOf(change to value), tries.takeIf { it > 0 })
        effects += HostEffect.Inbox(InboxAction.Append, entry)
        return entry
    }

    private fun keepCall(call: Json, id: String, tries: Int = 0) = keep(call["change"] as String, call["value"], id, tries)

    /** A phone writes a link or a push down the moment it comes, so a crash can't lose it. */
    private fun keepOnArrival(change: String, value: Any?, id: String) { entries += keep(change, value, id) }

    /** No brain here can take these, so they go in the inbox for the next one. That needs no lock. A phone's are there already. */
    private fun keepWaitingCalls() {
        if (platform == HostPlatform.Web) {
            openedWith?.let { keep("link", it.link, it.keepAs, it.tries) }
            for (item in queue) if (item is QueuedCall) keepCall(item.message, item.keepAs)
        }
        openedWith = null
        queue.removeAll { it is QueuedCall }
    }

    /** The app may be ended in its sleep, so what the brain hasn't answered goes in the inbox, and out again if it does answer. */
    private fun keepCallInFlight() {
        if (platform == HostPlatform.Phone) {
            activeCall = null
            return
        }
        val id = activeCall?.keepAs ?: openedWith?.keepAs
        if (active == null || id == null) return
        activeCall?.let { keepCall(it.message, id) }
        activeCall = null
        keptInFlight = id
        given += id
    }

    private fun eventCounts(item: QueuedEvent): Boolean {
        val now = tree ?: return false
        val event = item.message - ENVELOPE_KEYS
        val id = event["id"] as String
        val value = HostMessages.obj(event["value"])
        val words = if (event["event"] == "change" && value?.get("edit") is Number) componentOf(item.drawn, id) to ComposedJson.stringify(value) else null
        // Another part that took the id over isn't the field.
        val here = if (words == null) holds(now, id) else componentOf(now, id) == words.first
        // What a person typed in a field that has gone still counts, but once, checked against the tree that held it.
        if (!here && (words == null || words == lastWords[id])) return false
        if (screen.eventProblems(if (here) now else item.drawn, event, item.drawn).isNotEmpty()) return false
        if (words != null) lastWords[id] = words
        return true
    }

    /** Forgets everything that belonged to the old brain. Its saves run on; what a person or the system did waits for the new one. */
    private fun forgetBrain(stopped: Boolean = false) {
        if (loadedRevision == null) return
        forgetBacks()
        effects += HostEffect.DropBrain(generation)
        val asked = active
        if (asked?.get("type") == "event") refuse(asked)
        for (item in jobs) when {
            item.state == JobState.Running && item.isSave -> item.state = JobState.Finishing
            item.state == JobState.Running -> cancel(item, null)
            item.state != JobState.Finishing -> item.state = JobState.Ended
        }
        queue.removeAll { it is Plain && it.message["type"] != "device" && it.message["type"] != "life" }
        val call = activeCall
        if (!stopped) takeBackTries()
        if (stopped) {
            // It may be what stopped it, so it waits its turn among the errands. A phone's is in the inbox already, its try counted.
            if (call != null && platform == HostPlatform.Web) entries += keepCall(call.message, call.keepAs, 1)
            if (asked?.get("type") == "start") openedWith?.let { it.tries += 1 }
            if (lock == LockState.Held) for (entry in inbox) if (entry.id in given && entry.id !in counted) count(entry.id, 1)
            backWork = false
        } else if (call != null) {
            queue.addFirst(call)
        }
        active = null
        activeCall = null
        keptInFlight = null
        loadedRevision = null
        canBack = false
        startedAt = null
        wakeAt = null
        given.clear()
        counted.clear()
        // It answered these, but what it learned from them went with it.
        leaving.removeAll { it.answered }
        lastWords.clear()
    }

    private fun emptyQueue() {
        refuseWaitingEvents()
        keepWaitingCalls()
        queue.clear()
    }

    private fun showFallback(reason: FallbackReason) {
        // A brain that says it can't run has answered, so it isn't busy with the link that opened the app.
        if (reason == FallbackReason.Version) keptInFlight = null
        forgetBrain()
        emptyQueue()
        phase = Phase.Fallback
        effects += HostEffect.Fallback(reason)
        // The next launch tries again: an app that never got past its fallback could never be mended by an update to its data.
        if (reason != FallbackReason.BrainStopped) clearStarts()
    }

    /** Closes with no brain: none starts just to be told. */
    private fun leave() {
        forgetBrain()
        emptyQueue()
        phase = Phase.Closing
    }

    private fun brainStopped(now: Long) {
        // Its last reply has come, or it never had one: either way it's no longer needed.
        if (ended || loadedRevision == null) return
        if (lastedAMinute(now)) startedWell()
        val closing = isClosing
        forgetBrain(stopped = true)
        when {
            closing -> leave()
            unprovedStarts >= BAD_STARTS -> showFallback(FallbackReason.BadStarts)
            platform == HostPlatform.Phone -> showFallback(FallbackReason.BrainStopped)
            else -> refuseWaitingEvents()
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // What happens next
    // -----------------------------------------------------------------------------------------------------------------

    /** After a bad start errands wait until this one has proved good, so an errand that stops the brain can't keep the app shut. */
    private fun nextErrand(): InboxEntry? =
        if (loadedRevision == null || unprovedStarts > 1) null else entries.find { it.id !in given && mayGive(it) }

    private fun phaseOfLock() = when (lock) {
        LockState.Held -> Phase.Running
        LockState.Waiting -> Phase.Waiting
        LockState.Released -> Phase.Background
    }

    /** Sends the next message, starts a new brain, lets the lock go or stops, whichever is due. Nothing else decides those. */
    private fun settle(now: Long) {
        if (!ended) phase = phaseOfLock()
        val running = jobs.filter { it.runs }
        if (phase == Phase.Fallback) {
            if (running.isEmpty()) letGo()
            return
        }
        if (phase == Phase.Stopped) return
        if (phase == Phase.Closing) {
            if (running.isNotEmpty()) return
            if (loadedRevision != null) effects += HostEffect.DropBrain(generation)
            startedWell()
            loadedRevision = null
            phase = Phase.Stopped
            letGo()
            return
        }
        if (lock == LockState.Held && takeover == Takeover.Given && inForeground) takeover = null
        if (lock == LockState.Held && inUsePage) {
            // The app is back here, so its screen is too.
            inUsePage = false
            tree?.let { effects += HostEffect.Draw(it) }
        }
        if (lock != LockState.Held || active != null) return
        if (loadedRevision == null && (inForeground || backWork || queue.isNotEmpty() || entries.any { mayGive(it) })) {
            // A new brain reads what was saved, so the old one's saves end first.
            val start = nextStart ?: return
            if (running.any { it.state == JobState.Finishing }) return
            startBrain(start, now)
        }
        sendNext(running, now)
    }

    private fun startBrain(next: Json, now: Long) {
        val start = next + mapOf("now" to now, "link" to openedWith?.link)
        generation++
        usedJobIds.clear()
        loadedRevision = revision
        capabilities = start["capabilities"] as List<*>
        nextStart = null
        startedAt = now
        unprovedStarts++
        if (platform == HostPlatform.Phone) effects += HostEffect.PersistStarts(unprovedStarts)
        if (!inForeground) {
            backWork = true
            // A start doesn't say where the app is, so a brain born in the back hears it next.
            if (queue.none { it.message["type"] == "life" }) queue.addFirst(Plain(message(now, "life", "state" to "background")))
        }
        queue.addFirst(Plain(start))
    }

    private fun sendNext(running: List<OpenJob>, now: Long) {
        while (true) {
            if (queue.isEmpty()) {
                val errand = nextErrand()
                if (errand == null) {
                    // Nothing to say and nothing to wait for: an app in the back lets go.
                    if ((inForeground && takeover != Takeover.Asked) || running.any { it.holdsLock || it.state == JobState.Finishing }) return
                    startedWell()
                    // Errands that waited for this start to prove good can go now.
                    if (nextErrand() != null) continue
                    letGo()
                    phase = phaseOfLock()
                    return
                }
                given += errand.id
                if (platform == HostPlatform.Phone) {
                    counted += errand.id
                    count(errand.id, 1)
                }
                queue += Plain(message(now, "errand", "id" to errand.id, "value" to errand.value))
            }
            val next = queue.removeFirst()
            // Its turn has come, and every reply before it has changed the screen by now.
            if (next is QueuedEvent && !eventCounts(next)) {
                refuse(next.message)
                continue
            }
            val type = next.message["type"]
            active = next.message
            activeCall = next as? QueuedCall
            val call = activeCall?.keepAs ?: openedWith?.keepAs?.takeIf { type == "start" }
            if (platform == HostPlatform.Phone && call != null) {
                // Its try is counted before it's given, as an errand's is.
                keptInFlight = call
                given += call
                counted += call
                count(call, 1)
            }
            if (type == "answer") findJob(next.message["id"], generation)?.let { it.state = JobState.AnswerDelivered }
            if (!inForeground && (type == "wake" || type == "errand" || next is QueuedCall)) backWork = true
            activeMilliseconds = 0
            effects += HostEffect.Send(next.message, generation)
            return
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // A reply
    // -----------------------------------------------------------------------------------------------------------------

    private class SoundReply(val parts: Json, val jobs: List<Json>, val jobLeftOut: Boolean)

    private fun passes(key: String, value: Any?): Boolean {
        val problems = HostMessages.replyProblems(mapOf("v" to HostMessages.VERSION, key to value))
        if (problems.isNotEmpty()) report(problems.joinToString("; "))
        return problems.isEmpty()
    }

    /** Each part stands on its own: one that fails its check is reported and left out, and the rest counts. */
    private fun soundParts(reply: Json, now: Long): SoundReply {
        val parts = LinkedHashMap<String, Any?>()
        val sound = mutableListOf<Json>()
        var jobLeftOut = false
        for ((key, value) in reply) {
            if (key == "v") continue
            if (key != "jobs" || value !is List<*>) {
                if (passes(key, value)) parts[key] = value else if (key == "jobs") jobLeftOut = true
                continue
            }
            for (raw in value) {
                val job = HostMessages.obj(raw)
                val id = (job?.get("id") as? String)?.takeUnless { HostMessages.blank(it) }
                if (id != null && !usedJobIds.add(id)) {
                    report("job $id has had its answer promised already")
                    jobLeftOut = true
                } else if (passes("jobs", listOf(raw))) {
                    sound += job!!
                } else {
                    jobLeftOut = true
                    if (id != null) {
                        // The brain may be waiting for it, so it hears that it won't happen.
                        val item = OpenJob(mapOf("id" to id, "kind" to ""), generation, JobState.Ended, holdsLock = false)
                        jobs += item
                        answer(item, failure("refused"), now)
                    }
                }
            }
        }
        return SoundReply(parts, sound, jobLeftOut)
    }

    private fun takeReply(raw: Any?, now: Long) {
        val asked = active ?: return report("a reply with no message in flight")
        val whole = HostMessages.obj(raw)
        if (whole == null || HostMessages.whole(whole["v"]) != HostMessages.VERSION || whole.containsKey("unsupportedVersion")) {
            // Anything else isn't a reply, and a brain that sends none is stopped after ten seconds.
            if (asked["type"] == "start" && whole?.containsKey("v") == true) showFallback(FallbackReason.Version) else report("not a reply")
            return
        }
        active = null
        activeCall = null
        if (asked["type"] == "start") openedWith = null
        // Answering a link or a push is being done with it, wherever it's kept.
        val kept = keptInFlight
        keptInFlight = null
        if (asked["type"] == "answer") findJob(asked["id"], generation)?.let { it.state = JobState.Ended }
        val closing = isClosingMessage(asked)
        if (closing) phase = Phase.Closing
        val reply = soundParts(whole, now)

        // It answers with the newest state, so a wake still waiting from before is out of date.
        wakeAt = if (closing) null else HostMessages.whole(reply.parts["wakeAt"])
        queue.removeAll { it.message["type"] == "wake" }

        takeScreen(reply.parts)
        for (job in reply.jobs) takeJob(job, closing, now)
        for (id in texts(reply.parts["cancel"])) findJob(id, generation)?.let { cancel(it, now) }
        takeErrandsDone(kept, texts(reply.parts["errandsDone"]), reply.jobLeftOut)
        clearInbox()

        if (closing) {
            // Nobody is left to hear an answer.
            for (item in jobs) if (item.state == JobState.Running && (!item.finishes || item.opensPage) && !item.isSave) cancel(item, null)
            emptyQueue()
        }
    }

    private fun takeScreen(parts: Json) {
        if (parts.containsKey("tree")) {
            val problems = screen.treeProblems(parts["tree"], tree)
            // The last good screen stays, and so do its focus, its words and who has back: these were about a screen nobody sees.
            if (problems.isNotEmpty()) return report(problems.joinToString("; "))
            val new = HostMessages.obj(parts["tree"])!!
            val before = tree
            // A field that comes back numbers its edits from the start again.
            lastWords.entries.removeAll { (id, last) -> componentOf(new, id) == last.first && (before == null || componentOf(before, id) != last.first) }
            tree = new
            // While the page for `store-in-use` is up, the screen waits for the lock.
            if (!inUsePage) effects += HostEffect.Draw(new)
        }
        (parts["canBack"] as? Boolean)?.let { canBack = it }
        val focus = parts["focus"] as? String
        if (focus != null) {
            if (tree?.let { holds(it, focus) } == true) effects += HostEffect.Focus(focus) else report("focus $focus is not on the screen")
        }
        (parts["say"] as? String)?.let { effects += HostEffect.Say(it) }
    }

    private fun takeJob(job: Json, closing: Boolean, now: Long) {
        val kind = job["kind"] as String
        val isSave = kind in HostMessages.STORE_JOBS
        val item = OpenJob(job, generation, JobState.Ended, holdsLock = isSave || backWork)
        jobs += item
        val refusal = when {
            kind !in HostMessages.ERRORS_BY_KIND && !(kind.startsWith("App.") && kind in capabilities) -> "unsupported"
            item.opensPage && (!inForeground || inUsePage || jobs.any { it.state == JobState.Running && it.opensPage }) -> "refused"
            isSave && lock != LockState.Held -> "locked"
            closing && !item.finishes && !isSave -> "cancelled"
            else -> null
        }
        if (refusal != null) return answer(item, failure(refusal), now)
        item.state = JobState.Running
        effects += HostEffect.StartJob(job, generation)
    }

    /** The brain may say it's done while a save still runs, or before it has heard that one failed. */
    private fun takeErrandsDone(kept: String?, done: List<String>, jobLeftOut: Boolean) {
        val saves = jobs.filter { it.generation == generation && it.isSave }
        val running = saves.filter { it.state == JobState.Running }.map { it.id }
        val failed = jobLeftOut || queue.any { m ->
            m.message["type"] == "answer" && HostMessages.obj(m.message["result"])?.get("ok") == false && saves.any { it.id == m.message["id"] }
        }
        for (id in listOfNotNull(kept) + done) {
            if ((id != kept && entries.none { it.id == id }) || id !in given) {
                report("no errand $id was given")
            } else if (!failed) {
                leaving.removeAll { it.entry == id }
                leaving += Leaving(id, running.toMutableSet(), generation, answered = id == kept)
            }
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // One input
    // -----------------------------------------------------------------------------------------------------------------

    private fun take(input: HostInput) {
        val now = input.now
        when (input) {
            is HostInput.Open -> open(input)
            is HostInput.LockBusy -> {
                if (ended || lock != LockState.Waiting) return
                lockBusy = true
                if (inForeground && !inUsePage) showInUse()
            }
            is HostInput.LockAcquired -> {
                nextStart = input.start
                when (lock) {
                    LockState.Held -> report("it has the lock already")
                    // It came as the host was taking its request back.
                    LockState.Released -> { effects += HostEffect.Lock(LockAction.Release) }
                    LockState.Waiting -> gotLock(input.store)
                }
            }
            is HostInput.Message -> takeMessage(input.message, input.keepAs)
            is HostInput.Back ->
                if (backIsTheBrains) queue += Plain(message(now, "device", "change" to "back")) else effects += HostEffect.PlatformBack
            is HostInput.Event -> { if (ended) refuse(input.message) else queue.add(QueuedEvent(input.message, input.drawn)) }
            is HostInput.Reply -> { if (input.generation == generation && loadedRevision != null) takeReply(input.reply, now) }
            is HostInput.JobResult -> jobEnded(input.id, input.generation, input.answer, now)
            is HostInput.JobTimeout -> jobEnded(input.id, input.generation, null, now)
            is HostInput.InboxArrived -> {
                if (ended) return
                if (entries.none { it.id == input.entry.id }) entries += input.entry
                wakeForWork()
            }
            is HostInput.BrainFault -> {
                nextStart = input.start
                if (input.generation == generation) brainStopped(now)
            }
            is HostInput.TakeoverAsked -> {
                // Locks can be given in order, so one that was already waiting goes behind whoever tapped.
                if (lock == LockState.Waiting) {
                    effects += HostEffect.Lock(LockAction.Release)
                    effects += HostEffect.Lock(LockAction.Acquire)
                }
                if (lock != LockState.Held || takeoverAskedAt != null) return
                takeoverAskedAt = now
                // One that is closing or shows its fallback lets go by itself, and has no brain to tell.
                if (ended) return
                takeover = Takeover.Asked
                inForeground = false
                queue += Plain(message(now, "life", "state" to "background"))
            }
            is HostInput.CarryOn -> {
                if (ended || lock == LockState.Held) return
                if (!inForeground) queue += Plain(message(now, "life", "state" to "foreground"))
                inForeground = true
                backWork = false
                askForLock()
                effects += HostEffect.AskTakeover
            }
            is HostInput.TimeUp -> if (!inForeground && lock != LockState.Released) stopAndLetGo(now)
            is HostInput.Clock -> {
                nextStart = input.start
                clock(input.ran, now)
            }
        }
    }

    private fun open(input: HostInput.Open) {
        nextStart = input.start
        platform = input.platform
        inForeground = !input.inBack
        backWork = input.inBack
        if (input.store == null) {
            lock = LockState.Waiting
            effects += HostEffect.Lock(LockAction.Wait)
            // What it was opened for is in the inbox now, so it reaches the brain from there and only from there.
            input.errand?.let { effects += HostEffect.Inbox(InboxAction.Append, it) }
            lockBusy = true
            showInUse()
            return
        }
        effects += HostEffect.Lock(LockAction.Acquire)
        val link = input.start["link"] as? String
        if (link != null) {
            openedWith = OpenedWith(link, input.keepAs!!, 0)
            if (platform == HostPlatform.Phone) keepOnArrival("link", link, input.keepAs)
        }
        gotLock(input.store.copy(inbox = input.store.inbox + entries))
    }

    private fun takeMessage(message: Json, keepAs: String?) {
        val life = if (message["type"] == "life") message["state"] else null
        if (life != null) inForeground = life == "foreground"
        if (isCall(message)) {
            if (platform == HostPlatform.Phone) keepOnArrival(message["change"] as String, message["value"], keepAs!!)
            if (ended || (isClosing && lock != LockState.Held)) {
                if (platform == HostPlatform.Web) keepCall(message, keepAs!!)
            } else {
                queue += QueuedCall(message, keepAs!!)
                wakeForWork()
            }
            return
        }
        if (ended) return
        queue += Plain(message)
        if (life == null) return
        if (inForeground) backWork = false
        if (life == "closing" && lock != LockState.Held) keepWaitingCalls()
        if (life == "closing" && loadedRevision == null) leave() else if (life != "background") askForLock()
        if (inForeground && lockBusy && !inUsePage) showInUse()
    }

    /** [answer] is null when the job's time ran out. */
    private fun jobEnded(id: String, from: Int, answer: Json?, now: Long) {
        val item = findJob(id, from)?.takeIf { it.runs } ?: return
        val result: Json
        if (answer == null) {
            effects += HostEffect.CancelJob(id, from)
            result = failure("timed-out")
        } else {
            val wrong = HostMessages.messageProblems(message(now, "answer", "id" to id, "result" to answer), item.job)
            // The brain is waiting and the save is over, whatever the kit made of it.
            if (wrong.isNotEmpty()) report(wrong.joinToString("; "))
            result = if (wrong.isEmpty()) answer else failure("refused")
        }
        val told = item.state != JobState.Finishing
        item.state = JobState.Ended
        if (item.isSave) {
            val landed = result["ok"] == true
            if (landed) {
                revision++
                if (loadedRevision != null) loadedRevision = revision
            }
            saveEnded(item, landed)
        }
        if (told) answer(item, result, now)
    }

    /** Stops what holds the lock and lets go at once. */
    private fun stopAndLetGo(now: Long) {
        for (item in jobs) {
            if ((item.state == JobState.Running && (item.holdsLock || ended)) || item.state == JobState.Finishing) cancel(item, now)
        }
        if (isClosing) leave()
        if (ended) return
        keepCallInFlight()
        keepWaitingCalls()
        startedWell()
        letGo()
    }

    private fun clock(ran: Long, now: Long) {
        if (active != null) activeMilliseconds += ran
        // Somebody is waiting in the other process, so this one lets go even if it has come to the front again.
        if (takeoverAskedAt?.let { takeoverIsDue(now, it) } == true) return stopAndLetGo(now)
        if (active != null && activeMilliseconds >= BRAIN_REPLY_TIMEOUT_MS) return brainStopped(now)
        if (lastedAMinute(now)) startedWell()
        val due = wakeAt ?: return
        if (now < due) return
        wakeAt = null
        queue += Plain(message(now, "wake"))
        wakeForWork()
    }

    companion object {
        const val BRAIN_REPLY_TIMEOUT_MS = 10_000L
        const val TAKEOVER_TIMEOUT_MS = 2_000L

        /** A brain that has answered its start and lasts this long, or goes to the back or closes in good order, has started well. */
        const val GOOD_START_MS = 60_000L

        /** After this many bad starts in a row the host shows the app's own fallback. */
        const val BAD_STARTS = 2
        private const val MOST_TRIES = 2
        private val ENVELOPE_KEYS = setOf("v", "now", "type")

        /** An errand that two brains stopped with waits for an update of the app. */
        private fun mayGive(entry: InboxEntry) = (entry.tries ?: 0) < MOST_TRIES

        private fun isClosingMessage(m: Json?) = m?.get("type") == "life" && m["state"] == "closing"

        /** What a person or a server sent the app for, which is worth waking for. A changed text size isn't. */
        private fun isCall(m: Json) = m["type"] == "device" && (m["change"] == "link" || m["change"] == "push")

        private fun isBack(m: Json) = m["type"] == "device" && m["change"] == "back"

        /** A time before it was asked means the phone's clock was set back, and then nobody knows how long it has been. */
        fun takeoverIsDue(now: Long, askedAt: Long) = now < askedAt || atLeast(now, askedAt, TAKEOVER_TIMEOUT_MS)

        private fun texts(v: Any?): List<String> = (v as? List<*>).orEmpty().filterIsInstance<String>()

        private fun componentOf(node: Json, id: String): Any? =
            if (node["id"] == id) node["component"] else (node["children"] as? List<*>).orEmpty().firstNotNullOfOrNull { child -> HostMessages.obj(child)?.let { componentOf(it, id) } }

        private fun holds(node: Json, id: String): Boolean =
            node["id"] == id || (node["children"] as? List<*>).orEmpty().any { child -> HostMessages.obj(child)?.let { holds(it, id) } == true }

        // The clock may be any signed 64-bit time, so the difference can be wider than a Long.
        private fun atLeast(now: Long, then: Long, ms: Long) =
            BigInteger.valueOf(now).subtract(BigInteger.valueOf(then)) >= BigInteger.valueOf(ms)
    }
}
