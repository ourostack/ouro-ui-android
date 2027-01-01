package bot.ouro.ui.app

import java.io.Closeable
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select

/** What a host needs of the phone. A test brings its own. */
internal interface HostDevice {
    /** Milliseconds since 1970. */
    fun now(): Long

    /** Milliseconds the phone has been awake. */
    fun awake(): Long

    /** What `start` says about the phone. */
    fun describe(): Json

    /** Asks the phone again for what it may have kept quiet about while the app was in the back. */
    fun lookAgain() {}

    /** Tells [changed] whenever [folder] gets a file, from any process, until closed. */
    fun watch(folder: java.io.File, changed: () -> Unit): Closeable

    /** Tells [changed] when anything [describe] gives may have changed, until closed. */
    fun watchChanges(changed: () -> Unit): Closeable = Closeable {}

    /**
     * Ends this process, unless it is doing something else for the person. A brain that stopped can't be ended any other
     * way, and the next launch is its new start.
     */
    fun endProcess()
}

/** What the person sees. */
internal sealed interface HostScreen {
    data object Nothing : HostScreen
    data class Tree(val tree: Json) : HostScreen
    data class Fallback(val reason: FallbackReason, val canCarryOn: Boolean) : HostScreen
}

/** What a screen hears once, rather than shows. */
internal sealed interface HostSignal {
    data class Focus(val id: String) : HostSignal
    data class Say(val words: String) : HostSignal
    data class Refuse(val id: String, val event: String) : HostSignal

    /** The brain has answered this event, and the screen it gave is up. */
    data class Answered(val id: String, val event: String) : HostSignal
}

/**
 * Runs one host: hands what happens to [HostDecisions] and does what it says.
 *
 * One loop does all of it, off the main thread, so what happens is taken in order and each effect ends before the next.
 * The brain has a thread of its own, and jobs run beside both.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class HostRuntime(
    private val store: HostStore,
    private val device: HostDevice,
    private val newBrain: () -> OuroBrain,
    rules: ScreenRules,
    work: CoroutineDispatcher,
    private val problem: (what: String, cause: Throwable?) -> Unit,
    /** The host this store had before. It has the store until it has stopped. */
    private val after: Deferred<Unit>? = null,
    makeJobs: (HostRuntime, CoroutineScope) -> HostJobs,
) {
    private val scope = CoroutineScope(SupervisorJob() + work.limitedParallelism(1))
    private val mail = Channel<() -> Unit>(Channel.UNLIMITED)
    private val decisions = HostDecisions(rules)
    private val jobs = makeJobs(this, scope)
    private var brain: BrainThread? = null

    val screen = MutableStateFlow<HostScreen>(HostScreen.Nothing)

    /** Whether back goes to the brain. When it doesn't, Android shows where back leads while a finger still drags. */
    val brainHasBack = MutableStateFlow(false)
    val signals = MutableSharedFlow<HostSignal>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val stopped = CompletableDeferred<Unit>()

    // Only the loop touches these.
    private var opened = false

    /** The links that came before the host opened, until it opens. */
    private val early = ArrayList<Link>()
    private var watching: Closeable? = null
    private var watchingDevice: Closeable? = null
    private var told: Json = emptyMap()
    private val ownEntries = HashSet<String>()
    /** Those of them that got there. One that is gone since was answered, so it isn't written again. */
    private val inInbox = mutableSetOf<String>()

    /** Where in the inbox each thing that isn't written yet goes, so that writing it late doesn't put it behind newer ones. */
    private val places = HashMap<String, String>()

    /** Links and pushes the inbox had no room for. They are only here, and go when a brain has answered them. */
    private val unwritten = LinkedHashMap<String, Unwritten>()
    private var lockAskedAt: Long? = null
    private var lockFault: Exception? = null
    private var busyTold = false
    private var lastClock = 0L
    private var lastClockNow = Long.MIN_VALUE
    private var asked: Json? = null
    private var startSentAt: Long? = null
    private var backSince: Long? = null

    /** While somebody has just asked to carry on in another host, the lock is left for that one. */
    private var lockNotBefore = 0L

    /** The questions to carry on somewhere that this host has heard, its own among them. */
    private val heardAsks = HashSet<String>()

    /** The questions this host asked itself, until it has the lock. */
    private val ownAsks = HashSet<String>()
    private var platformBack: (() -> Unit)? = null
    private val pushes = ArrayList<Push>()
    private var pressOrigin: String? = null
    private var windowUp = false
    private var endAt: Long? = null
    private var closing = false
    private var finishing = false

    // ---- What the app tells it, from any thread

    fun foreground() = post {
        windowUp = true
        if (closing) return@post
        backSince = null
        if (!opened) return@post openIfItCan()
        device.lookAgain()
        refreshDevice()
        if (!decisions.inForeground) life("foreground")
    }

    fun background() = post {
        windowUp = false
        if (!opened) return@post keepLinks()
        // With its window still up, an app that has handed its store over can be waiting for it again.
        backSince = device.awake()
        if (decisions.inForeground) life("background")
    }

    fun close() = post {
        closing = true
        if (opened) return@post life("closing")
        keepLinks()
        finish()
    }

    /** The link the app was opened with goes in `start`. A later one is a message of its own. */
    fun openLink(value: String) {
        val taken = post {
            if (opened) return@post call("link", value)
            val came = Link(value)
            places[came.id] = HostStore.placeFor(device.now())
            if (closing) writeLink(came) else early += came
        }
        if (!taken) runCatching { keep(mapOf("link" to value)) }.onFailure(::tellOfLink)
    }

    /** The person went back. [platform] does what Android does for it, when that is who has back by the time its turn comes. */
    fun back(platform: () -> Unit) {
        val taken = post {
            platformBack = platform
            step(HostInput.Back(device.now()))
            platformBack = null
        }
        if (!taken) platform()
    }

    fun deviceChanged() = post { if (opened && (decisions.inForeground || store.holdsLock)) refreshDevice() }

    fun carryOn() = post { if (!closing) step(HostInput.CarryOn(device.now())) }
    fun event(id: String, event: String, value: Json?, origin: String?, drawn: Json) {
        val now = device.now()
        val message = envelope(now, "event", "id" to id, "event" to event) +
            listOfNotNull(value?.let { "value" to it }, origin?.let { "origin" to it })
        post { step(HostInput.Event(message, drawn)) }
    }

    /**
     * Gives the brain [value]. Ends with true once the brain has answered it and, in the back, once the work that began is
     * done too; or with false once it is left in the inbox for the next brain. Throws when it couldn't be put there.
     * Stopping the wait means the system's time is up: the store is let go at once, and what isn't answered stays there.
     */
    suspend fun push(value: Any?): Boolean {
        val mine = Push(UUID.randomUUID().toString(), device.awake())
        val taken = post {
            pushes += mine
            try {
                if (opened) refreshDevice() else if (!closing) openIfItCan()
                if (opened) return@post call("push", value, mine.id)
                ownEntries += mine.id
                keep(mapOf("push" to value), mine.id)
                // A host that is closing ends it once it has closed.
                if (!closing) mine.done.complete(false)
            } catch (failure: Exception) {
                mine.done.completeExceptionally(failure)
                throw failure
            }
        }
        if (!taken) {
            keep(mapOf("push" to value))
            return false
        }
        try {
            return mine.done.await()
        } finally {
            post {
                pushes -= mine
                if (!mine.done.isCompleted && pushes.isEmpty()) step(HostInput.TimeUp(device.now()))
            }
        }
    }

    private class Push(val id: String, val since: Long) {
        val done = CompletableDeferred<Boolean>()
    }

    private class Link(val value: String) {
        val id = UUID.randomUUID().toString()
        val entry get() = InboxEntry(id, mapOf("link" to value))
    }

    private class Unwritten(var entry: InboxEntry, val why: Throwable)

    private fun end(push: Push) {
        if (push.done.isCompleted) return
        if (decisions.isDoneWith(push.id)) {
            push.done.complete(true)
            return
        }
        unwritten[push.id]?.let { write(it.entry) }
        // Its sender is told it is nowhere, so no brain here may be given it after that.
        val lost = forget(push.id)
        // One that is gone was answered, here or by the process that had the store.
        if (lost != null) push.done.completeExceptionally(lost.why) else push.done.complete(isGone(push.id))
    }

    /** Puts [entry] in the inbox, or remembers why it couldn't. */
    private fun write(entry: InboxEntry): Result<Unit> {
        val place = places.getOrPut(entry.id) { HostStore.placeFor(device.now()) }
        // Seen in the inbox, it isn't another process's.
        ownEntries += entry.id
        // Even an append that fails can have left its file.
        return runCatching { if (entry.id !in inInbox && !store.has(entry.id)) store.append(entry, place) }
            .onSuccess {
                inInbox += entry.id
                forget(entry.id)
            }
            .onFailure { unwritten[entry.id] = Unwritten(entry, it) }
    }

    private fun forget(id: String): Unwritten? {
        places.remove(id)
        return unwritten.remove(id)
    }

    private fun writeUnwritten() = unwritten.values.toList().forEach { write(it.entry) }

    /** Not being able to look doesn't mean it is gone. */
    private fun isGone(id: String) = runCatching { !store.has(id) }.getOrDefault(false)

    private fun readStore(): StoreState {
        writeUnwritten()
        return store.read(unwritten.values.associate { places.getValue(it.entry.id) to it.entry }) { tell(it) }
    }

    /** What comes once this host has closed is for the next one. */
    private fun keep(value: Json, id: String = UUID.randomUUID().toString()) = store.append(InboxEntry(id, value), device.now())

    /** For a link that came before the host opened. One there is no room for is tried again. */
    private fun writeLink(link: Link) {
        write(link.entry).onFailure(::tellOfLink)
    }

    /** The system can end this process without the host ever having opened. */
    private fun keepLinks() {
        // One that was written and is gone was answered by another process.
        early.filter { it.id !in ownEntries }.forEach(::writeLink)
        writeUnwritten()
    }

    /**
     * The person opened this app with these. The brain gets them at once, except the first while another process has the
     * store: that one is an errand, which waits after a bad start. One that another process has answered is left out. One whose try still
     * counts stays an errand, for a brain may have stopped with it.
     */
    private fun stillToGive(inbox: List<InboxEntry>): List<Link> {
        val tries = inbox.associate { it.id to (it.tries ?: 0) }
        return early.filter { it.id !in ownEntries || it.id in unwritten || tries[it.id] == 0 }
    }

    private fun tellOfLink(why: Throwable) = tell("a link couldn't be kept: $why", why)

    private fun lookAtPushes() {
        // Another process has the store. That one hears of these, or the next brain here does.
        if (pushes.isNotEmpty() && !decisions.inForeground && !store.holdsLock && decisions.lock == HostDecisions.LockState.Waiting &&
            pushes.all { device.awake() - it.since >= LOCK_BUSY_MS }
        ) step(HostInput.TimeUp(device.now()))
        for (push in pushes) {
            // The process that has the store can answer it while this one waits.
            val answeredElsewhere = !store.holdsLock && push.id !in unwritten && isGone(push.id)
            if (decisions.waitsHere(push.id) && !answeredElsewhere) continue
            val nobodyWorks = decisions.lock == HostDecisions.LockState.Released || decisions.phase == HostDecisions.Phase.Fallback
            if (answeredElsewhere || nobodyWorks || decisions.inForeground) end(push)
        }
    }

    // ---- The loop

    init {
        scope.launch {
            after?.await()
            loop()
        }
    }

    private fun post(what: () -> Unit): Boolean = mail.trySend(what).isSuccess

    private suspend fun loop() {
        while (!stopped.isCompleted) {
            val next = select<(() -> Unit)?> {
                mail.onReceive { it }
                onTimeout(untilNextLook()) { null }
            }
            try {
                next?.invoke()
                if (stopped.isCompleted) continue
                if (opened) look() else if (next == null) openIfItCan()
            } catch (failure: Exception) {
                tell("the host: $failure", failure)
            }
        }
    }

    /** When the store can't be opened the host hasn't either: the next call tries again, and so does [loop] while the person looks. */
    private fun openIfItCan() {
        // It may open just as another host is about to get the lock somebody asked for.
        hearAsks()
        val locked = tryLock()
        if (lockFault != null) return
        open(locked)
        // What came before the inbox was watched makes no sound.
        lookInInbox()
    }

    private fun open(locked: Boolean) {
        opened = true
        val inBack = !windowUp
        lastClock = device.awake()
        if (inBack) backSince = lastClock
        watching = device.watch(store.inbox) { post { lookInInbox() } }
        watchingDevice = device.watchChanges(::deviceChanged)
        told = device.describe()
        val now = device.now()
        val state = if (locked) readStore() else null
        val links = stillToGive(state?.inbox ?: store.entries { tell(it) })
        early.clear()
        val first = links.firstOrNull()
        // All of them are in the inbox before the brain hears anything, for it can bring this process down.
        for (link in links.drop(1)) write(link.entry)
        if (state != null) {
            val ids = links.map { it.id }.toSet()
            val others = state.copy(inbox = state.inbox.filter { it.id !in ids })
            step(HostInput.Open(HostPlatform.Phone, now, others, start(now, first?.value), keepAs = first?.id, inBack = inBack))
        } else {
            busyTold = true
            step(HostInput.Open(HostPlatform.Phone, now, null, start(now, null), errand = first?.entry, inBack = inBack))
        }
        for (link in links.drop(1)) call("link", link.value, link.id)
    }

    /** What is due now, whether or not anything arrived. */
    private fun look() {
        val awake = device.awake()
        val askedAt = lockAskedAt
        if (askedAt != null) {
            hearAsks()
            if (tryLock()) {
                lockAskedAt = null
                backSince = if (windowUp) null else awake
                if ((screen.value as? HostScreen.Fallback)?.reason == FallbackReason.StoreInUse) screen.value = HostScreen.Nothing
                // A new brain's start says how the phone is at that moment, and a brain that waits hears what changed first.
                refreshDevice()
                val now = device.now()
                step(HostInput.LockAcquired(now, readStore(), start(now, null)))
                lookInInbox()
            } else if (!busyTold && lockFault == null && awake - askedAt >= LOCK_BUSY_MS) {
                busyTold = true
                step(HostInput.LockBusy(device.now()))
            }
        }
        if (untilClock() <= 0) {
            // In the back nothing says that the phone changed, and what a brain does when it wakes can depend on that.
            if (decisions.wakeAt?.let { it <= device.now() } == true) refreshDevice()
            val now = device.now()
            // A process the system had frozen wasn't running, though the phone was awake.
            val ran = (awake - lastClock).coerceIn(0, MOST_BETWEEN_CLOCKS_MS)
            lastClock = awake
            lastClockNow = now
            step(HostInput.Clock(now, ran, start(now, null)))
        }
        if (untilTimeUp() <= 0) {
            backSince = null
            step(HostInput.TimeUp(device.now()))
        }
        lookAtPushes()
        // On its fallback page there is no brain left to tell, only saves to wait for.
        if (closing && decisions.phase == HostDecisions.Phase.Fallback && !store.holdsLock) return finish()
        // Nothing can start again in this process, so it goes once nobody is looking and nothing is running.
        val page = (screen.value as? HostScreen.Fallback)?.reason
        val over = page != null && page != FallbackReason.StoreInUse && !windowUp && pushes.isEmpty() && !store.holdsLock
        endAt = if (over) endAt ?: (awake + END_PROCESS_MS) else null
        if (endAt?.let { awake >= it } == true) {
            writeUnwritten()
            device.endProcess()
            // It is still here, because something else in it works for the person.
            endAt = awake + 10 * END_PROCESS_MS
        }
    }

    /** A lock that can't even be tried is no other process's, but the wait for it goes on and ends the same way. */
    private fun tryLock(): Boolean = try {
        val got = (store.holdsLock || device.awake() >= lockNotBefore) && store.tryLock()
        lockFault = null
        if (got) {
            // Whoever they were for has had its turn. One that comes from here on is for this host to answer.
            store.forgetAsks(heardAsks)
            heardAsks.clear()
            ownAsks.clear()
        }
        got
    } catch (failure: Exception) {
        if (lockFault == null) tell("the store can't be opened: $failure", failure)
        lockFault = failure
        false
    }

    private fun untilNextLook(): Long {
        if (!opened) return if (windowUp && !closing) OPEN_AGAIN_MS else Long.MAX_VALUE
        val lock = lockAskedAt?.let { if (device.awake() - it < LOCK_BUSY_MS) 50L else 250L } ?: Long.MAX_VALUE
        return maxOf(1, minOf(lock, untilClock(), minOf(untilTimeUp(), endAt?.let { it - device.awake() } ?: Long.MAX_VALUE)))
    }

    private fun untilClock(): Long {
        val now = device.now()
        val message = if (decisions.isAsking) CLOCK_MS - (device.awake() - lastClock) else Long.MAX_VALUE
        // The phone's clock can be set while this waits, so it looks again each minute.
        val wake = decisions.wakeAt?.let { if (it <= now) 0 else minOf(it - now, 60_000) } ?: Long.MAX_VALUE
        val good = startSentAt?.takeIf { decisions.unprovedStarts > 0 }?.let { it + HostDecisions.GOOD_START_MS }
            ?.takeIf { it > lastClockNow }?.let { maxOf(0, it - now) } ?: Long.MAX_VALUE
        val handOver = decisions.takeoverAskedAt
            ?.let { if (HostDecisions.takeoverIsDue(now, it)) 0 else it + HostDecisions.TAKEOVER_TIMEOUT_MS - now } ?: Long.MAX_VALUE
        return minOf(minOf(message, wake), minOf(good, handOver))
    }

    /**
     * Android doesn't say when it will stop an app that has gone to the back, but it freezes one about ten seconds after,
     * so the host lets go before that, of the store or of its wait for it. Work the system gave its own time for ends when
     * that does. An app that is closing waits only a moment for a store that another process has.
     */
    private fun untilTimeUp(): Long {
        if (decisions.lock == HostDecisions.LockState.Released) return Long.MAX_VALUE
        val asked = lockAskedAt
        if (closing && asked != null) return maxOf(0, asked + LOCK_BUSY_MS - device.awake())
        if (decisions.inForeground) return Long.MAX_VALUE
        val since = backSince?.takeIf { pushes.isEmpty() } ?: return Long.MAX_VALUE
        return maxOf(0, since + BACK_MS - device.awake())
    }

    /**
     * The lock has no queue: a host that waits only tries for it again and again. So whoever hears that somebody asked to carry
     * on in another host leaves it alone for a while, or the one that lets go could lose it to a third. A question counts only
     * while it is new, whenever it is heard: whoever asked an older one has the store by now, asks again, or is gone. One from
     * later than now was asked before the phone's clock was set back.
     */
    private fun hearAsks(): Boolean {
        val news = store.asks() - heardAsks
        heardAsks += news.keys
        val now = device.now()
        val left = news.values.maxOfOrNull { LEAVE_LOCK_MS - maxOf(0L, now - it) } ?: 0L
        if (left <= 0) return false
        lockNotBefore = device.awake() + left
        return true
    }

    private fun lookInInbox() {
        if (!opened || stopped.isCompleted) return
        if (hearAsks() && store.holdsLock) step(HostInput.TakeoverAsked(device.now()))
        val found = store.entries { tell(it) }
        ownEntries.retainAll(found.map { it.id }.toSet() + unwritten.keys)
        val known = decisions.inbox.map { it.id }.toSet()
        for (entry in found) if (entry.id !in known && entry.id !in ownEntries) step(HostInput.InboxArrived(entry, device.now()))
    }

    // ---- What happened, as a message

    private fun envelope(now: Long, type: String, vararg fields: Pair<String, Any?>): Json =
        mapOf("v" to HostMessages.VERSION, "now" to now, "type" to type) + fields

    private fun message(type: String, vararg fields: Pair<String, Any?>) =
        step(HostInput.Message(envelope(device.now(), type, *fields)))

    private fun life(state: String) = message("life", "state" to state)

    private fun call(change: String, value: Any?, id: String = UUID.randomUUID().toString()) =
        step(HostInput.Message(envelope(device.now(), "device", "change" to change, "value" to value), id))

    private fun refreshDevice() {
        val before = told
        told = device.describe()
        for ((change, value) in told) if (before[change] != value) message("device", "change" to change, "value" to value)
    }

    private fun start(now: Long, link: String?): Json = envelope(
        now, "start",
        "capabilities" to jobs.capabilities,
        "link" to link,
        "seed" to ByteArray(32).also { SecureRandom().nextBytes(it) },
        "device" to told,
    )

    // ---- What to do about it

    private fun step(input: HostInput) {
        for (effect in decisions.step(input)) {
            try {
                perform(effect)
            } catch (failure: Exception) {
                tell("$effect".substringBefore('(') + ": $failure", failure)
            }
        }
        if (decisions.phase == HostDecisions.Phase.Stopped) finish()
    }

    private fun replied(reply: Any?, generation: Int) {
        val event = asked?.takeIf { it["type"] == "event" }
        pressOrigin = event?.get("origin") as? String
        asked = null
        step(HostInput.Reply(reply, generation, device.now()))
        pressOrigin = null
        if (event != null) signals.tryEmit(HostSignal.Answered(event["id"] as String, event["event"] as String))
    }

    private fun perform(effect: HostEffect) {
        when (effect) {
            is HostEffect.Lock -> when (effect.action) {
                LockAction.Release -> {
                    lockAskedAt = null
                    // The system can end this process from here on without a word.
                    writeUnwritten()
                    store.unlock()
                }
                else -> if (!store.holdsLock) {
                    lockAskedAt = device.awake()
                    if (!windowUp) backSince = lockAskedAt
                    busyTold = effect.action == LockAction.Wait
                }
            }
            is HostEffect.PersistStarts -> store.saveStarts(effect.count)
            is HostEffect.Send -> {
                lastClock = device.awake()
                if (effect.message["type"] == "start") {
                    startSentAt = effect.message["now"] as Long
                    brain = BrainThread(effect.generation)
                }
                asked = effect.message
                brain?.ask(effect.message)
            }
            is HostEffect.DropBrain -> {
                startSentAt = null
                brain?.drop()
                brain = null
            }
            is HostEffect.StartJob -> jobs.start(effect.job, effect.generation, pressOrigin)
            is HostEffect.CancelJob -> jobs.cancel(effect.id, effect.generation)
            is HostEffect.Inbox -> when (effect.action) {
                InboxAction.Append -> {
                    ownEntries += effect.entry.id
                    write(effect.entry).getOrThrow()
                }
                InboxAction.Count -> {
                    unwritten[effect.entry.id]?.entry = effect.entry
                    store.count(effect.entry)
                }
                InboxAction.Delete -> {
                    forget(effect.entry.id)
                    store.delete(effect.entry)
                }
            }
            is HostEffect.Draw -> screen.value = HostScreen.Tree(effect.tree)
            is HostEffect.Fallback -> screen.value = HostScreen.Fallback(effect.reason, canCarryOn = false)
            is HostEffect.OfferTakeover -> screen.value = HostScreen.Fallback(FallbackReason.StoreInUse, canCarryOn = true)
            is HostEffect.AskTakeover -> {
                // The last to tap gets it, whoever asked before.
                lockNotBefore = 0
                heardAsks += store.asks().keys
                val mine = store.askToCarryOn(device.now())
                ownAsks += mine
                heardAsks += mine
            }
            is HostEffect.Focus -> signals.tryEmit(HostSignal.Focus(effect.id))
            is HostEffect.Say -> signals.tryEmit(HostSignal.Say(effect.words))
            is HostEffect.RefuseEvent -> signals.tryEmit(HostSignal.Refuse(effect.id, effect.event))
            is HostEffect.BackGoesTo -> brainHasBack.value = effect.brain
            is HostEffect.PlatformBack -> platformBack?.invoke()
            is HostEffect.Report -> tell(effect.reason)
        }
    }

    fun jobResult(id: String, generation: Int, answer: Json) = post {
        step(HostInput.JobResult(id, generation, answer, device.now()))
        jobs.ended(id, generation)
    }

    fun jobTimeout(id: String, generation: Int) = post { step(HostInput.JobTimeout(id, generation, device.now())) }

    /** Tells the app's error report. A fault in that is the app's own, and must not stop the host. */
    fun tell(what: String, cause: Throwable? = null) { runCatching { problem(what, cause) } }

    private fun finish() {
        if (finishing) return
        finishing = true
        mail.close()
        // A link or a push that came as it closed still goes in the inbox.
        while (true) runCatching(mail.tryReceive().getOrNull() ?: break)
        jobs.stopAll()
        brain?.drop()
        brain = null
        watching?.close()
        watching = null
        watchingDevice?.close()
        watchingDevice = null
        // Nobody waits for a host that is gone.
        runCatching { store.forgetAsks(ownAsks) }
        store.unlock()
        writeUnwritten()
        pushes.forEach(::end)
        stopped.complete(Unit)
        scope.cancel()
    }

    /** One brain on a thread of its own, so one that hangs holds up nothing else. */
    private inner class BrainThread(private val generation: Int) {
        private val thread = Executors.newSingleThreadExecutor { Thread(it, "ouro-brain").apply { isDaemon = true } }
        private var brain: OuroBrain? = null
        private val asking = AtomicReference<Job?>()
        @Volatile private var dropped = false

        fun ask(message: Json) = thread.execute {
            try {
                val made = brain ?: newBrain().also { brain = it }
                val reply = runBlocking {
                    asking.set(coroutineContext.job)
                    if (dropped) throw CancellationException("dropped")
                    made.reply(HostMessages.pack(message))
                }
                val parsed = runCatching { HostMessages.unpack(reply) }.getOrElse { "text that isn't JSON" }
                if (!dropped) post { replied(parsed, generation) }
            } catch (failure: Throwable) {
                if (!dropped) post {
                    tell("the app's shared code stopped: $failure", failure)
                    val now = device.now()
                    step(HostInput.BrainFault(generation, now, start(now, null)))
                }
            }
        }

        fun drop() {
            dropped = true
            asking.get()?.cancel()
            thread.execute {
                runCatching { (brain as? Closeable)?.close() }
                brain = null
            }
            thread.shutdown()
        }
    }

    private companion object {
        /** An app that asked for the lock says so if it hasn't come by now. */
        const val LOCK_BUSY_MS = 1_000L

        /** Core's: the host that has the lock lets go in the first two seconds, and the one somebody tapped has the rest to get it. */
        const val LEAVE_LOCK_MS = 4_000L

        /** Soon enough that a person still looking gets the app. */
        const val OPEN_AGAIN_MS = 1_000L

        /** How often the host counts a brain's time while it waits for a reply. */
        const val CLOCK_MS = 1_000L
        const val MOST_BETWEEN_CLOCKS_MS = 2_000L
        const val BACK_MS = 8_000L

        /** Long enough for Android to save where the person was, and for work in the back to report that it ended. */
        const val END_PROCESS_MS = 1_000L
    }
}
