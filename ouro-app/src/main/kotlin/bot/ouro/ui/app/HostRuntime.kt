package bot.ouro.ui.app

import bot.ouro.ui.hx.composed.ComposedJson
import java.io.Closeable
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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

    /** Tells [changed] whenever [folder] gets a file, from any process, until closed. */
    fun watch(folder: java.io.File, changed: () -> Unit): Closeable

    /** Ends this process. A brain that stopped can't be ended any other way, and the next launch is its new start. */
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
    data object Leave : HostSignal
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
    private val problem: (String) -> Unit,
    makeJobs: (HostRuntime, CoroutineScope) -> HostJobs,
) {
    private val scope = CoroutineScope(SupervisorJob() + work.limitedParallelism(1))
    private val mail = Channel<() -> Unit>(Channel.UNLIMITED)
    private val decisions = HostDecisions(rules)
    private val jobs = makeJobs(this, scope)
    private var brain: BrainThread? = null

    val screen = MutableStateFlow<HostScreen>(HostScreen.Nothing)
    val signals = MutableSharedFlow<HostSignal>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Whether the host has the lock, or wants it. Work in the back is over once it doesn't. */
    val busy = MutableStateFlow(false)
    val stopped = CompletableDeferred<Unit>()

    // Only the loop touches these.
    private var opened = false
    private var link: String? = null
    private var watching: Closeable? = null
    private var told: Json = emptyMap()
    private val ownEntries = HashSet<String>()
    private var lockAskedAt: Long? = null
    private var busyTold = false
    private var lastClock = 0L
    private var lastClockNow = Long.MIN_VALUE
    private var asked: Json? = null
    private var startSentAt: Long? = null
    private var backSince: Long? = null
    private var workers = 0
    private var windowUp = false
    private var endAt: Long? = null
    private var closing = false
    private var finishing = false

    // ---- What the app tells it, from any thread

    fun foreground() = post {
        windowUp = true
        backSince = null
        if (!opened) return@post open(inBack = false)
        refreshDevice()
        if (!decisions.inForeground) life("foreground")
    }

    fun background() = post {
        windowUp = false
        if (!opened) return@post
        if (!decisions.inForeground) return@post
        backSince = device.awake()
        life("background")
    }

    fun close() = post {
        closing = true
        if (opened) return@post life("closing")
        link?.let { store.append(InboxEntry(UUID.randomUUID().toString(), mapOf("link" to it)), device.now()) }
        finish()
    }

    /** The link the app was opened with goes in `start`. A later one is a message of its own. */
    fun openLink(value: String) = post { if (opened) call("link", value) else link = value }

    fun push(value: Any?) = post {
        if (!opened) open(inBack = true)
        call("push", value)
    }

    /** The brain hears of it. One that leaves the screen as it was had no use for it, so the app goes to the back as Android would have done. */
    fun back() = post {
        if (screen.value is HostScreen.Tree) message("device", "change" to "back") else signals.tryEmit(HostSignal.Leave)
    }
    fun deviceChanged() = post { if (opened && decisions.inForeground) refreshDevice() }
    fun carryOn() = post { step(HostInput.CarryOn(device.now())) }
    fun event(id: String, event: String, value: Json?, origin: String?, drawn: Json) {
        val now = device.now()
        val message = envelope(now, "event", "id" to id, "event" to event) +
            listOfNotNull(value?.let { "value" to it }, origin?.let { "origin" to it })
        post { step(HostInput.Event(message, drawn)) }
    }

    /** Keeps the app working in the back until there is nothing left to do. Stopping it means the system's time is up. */
    suspend fun workInBack() {
        val ready = CompletableDeferred<Unit>()
        post {
            workers++
            if (!opened) open(inBack = true)
            busy.value = decisions.lock != HostDecisions.LockState.Released
            ready.complete(Unit)
        }
        var done = false
        try {
            ready.await()
            busy.first { !it }
            done = true
        } finally {
            post {
                workers--
                if (!done && workers == 0) step(HostInput.TimeUp(device.now()))
            }
        }
    }

    // ---- The loop

    init { scope.launch { loop() } }

    private fun post(what: () -> Unit) { mail.trySend(what) }

    private suspend fun loop() {
        while (!stopped.isCompleted) {
            val next = select<(() -> Unit)?> {
                mail.onReceive { it }
                onTimeout(untilNextLook()) { null }
            }
            try {
                next?.invoke()
                if (opened && !stopped.isCompleted) look()
            } catch (failure: Exception) {
                tell("the host: $failure")
            }
        }
    }

    private fun open(inBack: Boolean) {
        opened = true
        lastClock = device.awake()
        if (inBack) backSince = lastClock
        watching = device.watch(store.inbox) { post { lookInInbox() } }
        told = device.describe()
        val now = device.now()
        val id = UUID.randomUUID().toString()
        if (store.tryLock()) {
            step(HostInput.Open(HostPlatform.Phone, now, store.read(::tell), start(now, link), keepAs = link?.let { id }, inBack = inBack))
        } else {
            val errand = link?.let { InboxEntry(id, mapOf("link" to it)) }
            busyTold = true
            step(HostInput.Open(HostPlatform.Phone, now, null, start(now, null), errand = errand, inBack = inBack))
        }
        link = null
    }

    /** What is due now, whether or not anything arrived. */
    private fun look() {
        val awake = device.awake()
        val askedAt = lockAskedAt
        if (askedAt != null) {
            if (store.tryLock()) {
                lockAskedAt = null
                backSince = if (windowUp) null else awake
                if ((screen.value as? HostScreen.Fallback)?.reason == FallbackReason.StoreInUse) screen.value = HostScreen.Nothing
                val now = device.now()
                step(HostInput.LockAcquired(now, store.read(::tell), start(now, null)))
                lookInInbox()
            } else if (!busyTold && awake - askedAt >= LOCK_BUSY_MS) {
                busyTold = true
                step(HostInput.LockBusy(device.now()))
            }
        }
        if (untilClock() <= 0) {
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
        // On its fallback page there is no brain left to tell, only saves to wait for.
        if (closing && decisions.phase == HostDecisions.Phase.Fallback && !store.holdsLock) return finish()
        // Nothing can start again in this process, so it goes once nobody is looking and nothing is running.
        val page = (screen.value as? HostScreen.Fallback)?.reason
        val over = page != null && page != FallbackReason.StoreInUse && !windowUp && workers == 0 && !store.holdsLock
        endAt = if (over) endAt ?: (awake + END_PROCESS_MS) else null
        endAt?.let { if (awake >= it) device.endProcess() }
    }

    private fun untilNextLook(): Long {
        if (!opened) return Long.MAX_VALUE
        val lock = lockAskedAt?.let { if (device.awake() - it < LOCK_BUSY_MS) 50L else 250L } ?: Long.MAX_VALUE
        return maxOf(1, minOf(lock, untilClock(), minOf(untilTimeUp(), endAt?.let { it - device.awake() } ?: Long.MAX_VALUE)))
    }

    private fun untilClock(): Long {
        val now = device.now()
        val message = if (decisions.isAsking) CLOCK_MS - (device.awake() - lastClock) else Long.MAX_VALUE
        // The phone's clock can be set while this waits, so it looks again each minute.
        val wake = decisions.wakeAt?.takeIf { it > lastClockNow }?.let { if (it <= now) 0 else minOf(it - now, 60_000) } ?: Long.MAX_VALUE
        val good = startSentAt?.takeIf { decisions.unprovedStarts > 0 }?.let { it + HostDecisions.GOOD_START_MS }
            ?.takeIf { it > lastClockNow }?.let { maxOf(0, it - now) } ?: Long.MAX_VALUE
        return minOf(message, wake, good)
    }

    /**
     * Android doesn't say when it will stop an app that has gone to the back, but it freezes one about ten seconds after,
     * so the host lets go before that. Work the system gave its own time for ends when that does.
     */
    private fun untilTimeUp(): Long {
        val since = backSince ?: return Long.MAX_VALUE
        if (workers > 0 || decisions.inForeground || !store.holdsLock) return Long.MAX_VALUE
        return maxOf(0, since + BACK_MS - device.awake())
    }

    private fun lookInInbox() {
        if (!opened || stopped.isCompleted) return
        if (store.holdsLock && store.takeAsk()) step(HostInput.TakeoverAsked(device.now()))
        val found = store.entries(::tell)
        ownEntries.retainAll(found.map { it.id }.toSet())
        val known = decisions.inbox.map { it.id }.toSet()
        for (entry in found) if (entry.id !in known && entry.id !in ownEntries) step(HostInput.InboxArrived(entry, device.now()))
    }

    // ---- What happened, as a message

    private fun envelope(now: Long, type: String, vararg fields: Pair<String, Any?>): Json =
        mapOf("v" to HostMessages.VERSION, "now" to now, "type" to type) + fields

    private fun message(type: String, vararg fields: Pair<String, Any?>) =
        step(HostInput.Message(envelope(device.now(), type, *fields)))

    private fun life(state: String) = message("life", "state" to state)

    private fun call(change: String, value: Any?) =
        step(HostInput.Message(envelope(device.now(), "device", "change" to change, "value" to value), UUID.randomUUID().toString()))

    private fun refreshDevice() {
        val before = told
        told = device.describe()
        for ((change, value) in told) if (before[change] != value) message("device", "change" to change, "value" to value)
    }

    private fun start(now: Long, link: String?): Json = envelope(
        now, "start",
        "capabilities" to jobs.capabilities,
        "link" to link,
        "seed" to Base64.encode(ByteArray(32).also { SecureRandom().nextBytes(it) }),
        "device" to told,
    )

    // ---- What to do about it

    private fun step(input: HostInput) {
        for (effect in decisions.step(input)) {
            try {
                perform(effect)
            } catch (failure: Exception) {
                tell("$effect".substringBefore('(') + ": $failure")
            }
        }
        busy.value = decisions.lock != HostDecisions.LockState.Released
        if (decisions.phase == HostDecisions.Phase.Stopped) finish()
    }

    private fun replied(reply: Any?, generation: Int) {
        val wasBack = asked?.let { it["type"] == "device" && it["change"] == "back" } == true
        val before = screen.value
        asked = null
        step(HostInput.Reply(reply, generation, device.now()))
        // A new screen it couldn't draw is still an answer to the press.
        val tree = HostMessages.obj(reply)?.get("tree")
        val unmoved = tree == null || (before as? HostScreen.Tree)?.let { same(it.tree, tree) } == true
        if (wasBack && unmoved && decisions.inForeground) signals.tryEmit(HostSignal.Leave)
    }

    private fun perform(effect: HostEffect) {
        when (effect) {
            is HostEffect.Lock -> when (effect.action) {
                LockAction.Release -> {
                    lockAskedAt = null
                    store.unlock()
                }
                else -> if (!store.holdsLock) {
                    lockAskedAt = device.awake()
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
            is HostEffect.StartJob -> jobs.start(effect.job, effect.generation)
            is HostEffect.CancelJob -> jobs.cancel(effect.id, effect.generation)
            is HostEffect.Inbox -> when (effect.action) {
                InboxAction.Append -> {
                    ownEntries += effect.entry.id
                    store.append(effect.entry, device.now())
                }
                InboxAction.Count -> store.count(effect.entry)
                InboxAction.Delete -> store.delete(effect.entry)
            }
            is HostEffect.Draw -> screen.value = HostScreen.Tree(effect.tree)
            is HostEffect.Fallback -> screen.value = HostScreen.Fallback(effect.reason, canCarryOn = false)
            is HostEffect.OfferTakeover -> screen.value = HostScreen.Fallback(FallbackReason.StoreInUse, canCarryOn = true)
            is HostEffect.AskTakeover -> store.askToCarryOn()
            is HostEffect.Focus -> signals.tryEmit(HostSignal.Focus(effect.id))
            is HostEffect.Say -> signals.tryEmit(HostSignal.Say(effect.words))
            is HostEffect.RefuseEvent -> signals.tryEmit(HostSignal.Refuse(effect.id, effect.event))
            is HostEffect.Report -> tell(effect.reason)
        }
    }

    fun jobResult(id: String, generation: Int, answer: Json) = post {
        step(HostInput.JobResult(id, generation, answer, device.now()))
        jobs.ended(id, generation)
    }

    fun jobTimeout(id: String, generation: Int) = post { step(HostInput.JobTimeout(id, generation, device.now())) }

    /** Tells the app's error report. A fault in that is the app's own, and must not stop the host. */
    fun tell(what: String) { runCatching { problem(what) } }

    private fun finish() {
        if (finishing) return
        finishing = true
        // A link or a push that came as it closed still goes in the inbox.
        while (true) runCatching(mail.tryReceive().getOrNull() ?: break)
        jobs.stopAll()
        brain?.drop()
        brain = null
        watching?.close()
        watching = null
        store.unlock()
        busy.value = false
        stopped.complete(Unit)
        mail.close()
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
                    made.reply(ComposedJson.stringify(message))
                }
                val parsed = runCatching { ComposedJson.parse(reply) }.getOrElse { "text that isn't JSON" }
                if (!dropped) post { replied(parsed, generation) }
            } catch (failure: Throwable) {
                if (!dropped) post {
                    tell("the app's shared code stopped: $failure")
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

        /** How often the host counts a brain's time while it waits for a reply. */
        const val CLOCK_MS = 1_000L
        const val MOST_BETWEEN_CLOCKS_MS = 2_000L
        const val BACK_MS = 8_000L

        /** Long enough for Android to save where the person was, and for work in the back to report that it ended. */
        const val END_PROCESS_MS = 2_000L
    }
}
