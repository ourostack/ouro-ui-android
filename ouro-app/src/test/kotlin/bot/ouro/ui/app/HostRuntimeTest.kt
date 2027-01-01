package bot.ouro.ui.app

import bot.ouro.ui.hx.composed.ComposedJson
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A phone whose clock can be moved on. */
internal class TestDevice : HostDevice {
    @Volatile private var ahead = 0L
    @Volatile var language = "en"
    val ends = AtomicInteger()
    @Volatile var asWatchStarts: () -> Unit = {}

    fun pass(ms: Long) { ahead += ms }
    override fun now() = 1_800_000_000_000 + awake()
    override fun awake() = System.nanoTime() / 1_000_000 + ahead
    override fun describe(): Json = mapOf(
        "timeZone" to mapOf("name" to "UTC", "from" to 0L, "until" to 4_000_000_000_000L, "offsetSeconds" to 0L, "transitions" to emptyList<Any?>()),
        "firstDayOfWeek" to 1L, "language" to language, "network" to "online", "textSize" to 1.0, "reducedMotion" to false,
    )
    override fun watch(folder: File, changed: () -> Unit): Closeable {
        asWatchStarts()
        // What is there already makes no sound, as on a phone.
        val there = folder.list().orEmpty().toSet()
        val watcher = thread(isDaemon = true) {
            var before = there
            try {
                while (true) {
                    val now = folder.list().orEmpty().toSet()
                    if ((now - before).isNotEmpty()) changed()
                    before = now
                    Thread.sleep(10)
                }
            } catch (_: InterruptedException) {
            }
        }
        return Closeable { watcher.interrupt() }
    }
    override fun endProcess() { ends.incrementAndGet() }
}

internal fun text(id: String, words: String): Json = mapOf("id" to id, "component" to "Text", "props" to mapOf("text" to words), "children" to emptyList<Any?>())
internal fun reply(vararg fields: Pair<String, Any?>): Json = mapOf("v" to 3L) + fields

/** A message's fields with its bytes back in them. The host sends one array at most: a start's seed, or an answer's. */
internal fun opened(message: OuroPacket): Json {
    val m = HostMessages.obj(ComposedJson.parse(message.json))!!
    val bytes = message.bytes.singleOrNull() ?: return m
    if (m["type"] == "start") return m + ("seed" to bytes)
    val result = HostMessages.obj(m["result"])!!
    return m + ("result" to result + ("value" to (HostMessages.obj(result["value"])?.plus("body" to bytes) ?: bytes)))
}

class HostRuntimeTest {
    @get:Rule val folder = TemporaryFolder()
    private val device = TestDevice()
    private val problems = CopyOnWriteArrayList<String>()
    private val hosts = CopyOnWriteArrayList<HostRuntime>()

    /** Every message any brain here was given. */
    private val heard = CopyOnWriteArrayList<Json>()

    /** The JSON of every message and reply that passed between a host and a brain. */
    private val texts = CopyOnWriteArrayList<String>()

    @After fun closeAll() = runBlocking {
        for (host in hosts) host.close()
        withTimeout(20_000) { for (host in hosts) host.stopped.await() }
    }

    private fun host(phone: TestDevice = device, after: HostRuntime? = null, parts: Json = emptyMap(), syncFolder: (File) -> Unit = {}, action: (suspend (String, Any?, String?) -> Any?)? = null, brain: suspend (Json) -> Json): HostRuntime {
        val store = storeIn(folder.root, syncFolder = syncFolder)
        return HostRuntime(
            store, phone,
            { OuroBrain { message ->
                val given = opened(message)
                heard += given
                HostMessages.pack(brain(given)).also { texts += listOf(message.json, it.json) }
            } },
            AppScreenRules(parts), Dispatchers.IO, { what, _ -> problems += what }, after?.stopped,
        ) { host, scope ->
            HostJobs(scope, Dispatchers.IO, store, HttpRequests(), action, emptyMap(), emptyMap(), { what, cause -> host.tell(what, cause) }, host::jobResult, host::jobTimeout)
        }.also { hosts += it }
    }

    private fun soon(what: String, isSo: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000
        while (!isSo()) {
            check(System.nanoTime() < end) { "never: $what. It heard ${heard.map { it["type"] }}; problems $problems" }
            Thread.sleep(5)
        }
    }
    private fun HostRuntime.shows(words: String) = soon("shows $words") { screen.value == HostScreen.Tree(text("t", words)) }
    private fun HostRuntime.fallsBack(why: FallbackReason) = soon("shows $why") { (screen.value as? HostScreen.Fallback)?.reason == why }

    /** Waits until a host without the store has done all that was due. It answers back at once, and looks after each call. */
    private fun HostRuntime.hasLooked() = runBlocking {
        repeat(2) { CompletableDeferred<Unit>().let { looked -> back { looked.complete(Unit) }; withTimeout(15_000) { looked.await() } } }
    }
    private fun heard(type: String) = heard.filter { it["type"] == type }
    private fun save(id: String, words: String) = mapOf("id" to id, "kind" to "setting-write", "input" to mapOf("key" to "words", "value" to words))
    private fun setting(): Any? = storeIn(folder.root).readSetting("words")

    @Test fun `it starts, draws, saves and closes, and opens again as it was`() = runBlocking {
        val app: suspend (Json) -> Json = { m ->
            when {
                m["type"] == "start" -> reply("jobs" to listOf(mapOf("id" to "read", "kind" to "setting-read", "input" to mapOf("key" to "words"))))
                m["type"] == "answer" && m["id"] == "read" -> {
                    val found = HostMessages.obj(m["result"])!!
                    if (found["ok"] == true) reply("tree" to text("t", found["value"] as String))
                    else reply("tree" to text("t", "new"), "jobs" to listOf(save("save", "kept")))
                }
                else -> reply()
            }
        }
        val first = host(brain = app)
        first.openLink("app:one")
        first.foreground()
        first.shows("new")
        soon("saved") { heard("answer").any { it["id"] == "save" } }
        first.close()
        withTimeout(10_000) { first.stopped.await() }
        assertEquals("app:one", heard("start").single()["link"])
        assertEquals("closing", heard("life").last()["state"])

        val second = host(brain = app)
        second.foreground()
        second.shows("kept")
        assertEquals(emptyList<String>(), problems)
    }

    @Test fun `a screen hears that an event was answered once the answer is up`() = runBlocking {
        val go = CompletableDeferred<Unit>()
        val host = host { m ->
            when (m["type"]) {
                "start" -> reply("tree" to mapOf("id" to "page", "component" to "Screen.Page", "props" to mapOf("title" to "Today", "refreshable" to true), "children" to emptyList<Any?>()))
                "event" -> { go.await(); reply("tree" to text("t", "new")) }
                else -> reply()
            }
        }
        val answers = CopyOnWriteArrayList<Pair<HostSignal, HostScreen>>()
        val listening = launch(Dispatchers.IO) { host.signals.collect { answers += it to host.screen.value } }
        host.foreground()
        soon("a page") { host.screen.value is HostScreen.Tree }
        soon("a listener") { host.signals.subscriptionCount.value == 1 }
        host.event("page", "refresh", null, "pointer", (host.screen.value as HostScreen.Tree).tree)
        soon("the event") { heard("event").size == 1 }
        assertEquals(emptyList<Any>(), answers)
        go.complete(Unit)
        soon("an answer") { answers.isNotEmpty() }
        assertEquals(listOf(HostSignal.Answered("page", "refresh") to HostScreen.Tree(text("t", "new"))), answers)
        listening.cancel()
    }

    @Test fun `a photo goes to the brain and back beside the JSON, and never in it`() = runBlocking {
        val photo = ByteArray(600_000) { (it * 31).toByte() }
        val host = host { m ->
            when {
                m["type"] == "start" -> reply("jobs" to listOf(mapOf("id" to "save", "kind" to "file-write", "input" to mapOf("path" to "photo", "bytes" to photo))))
                m["id"] == "save" -> reply("jobs" to listOf(mapOf("id" to "read", "kind" to "file-read", "input" to mapOf("path" to "photo"))))
                m["id"] == "read" -> reply("tree" to text("t", if (photo.contentEquals(HostMessages.obj(m["result"])!!["value"] as? ByteArray)) "the same" else "changed"))
                else -> reply()
            }
        }
        host.foreground()
        host.shows("the same")
        assertEquals(32, (heard("start").single()["seed"] as ByteArray).size)
        assertTrue("some JSON is ${texts.maxOf { it.length }} characters long", texts.all { it.length < 1_000 })
        assertEquals(emptyList<String>(), problems)
    }

    @Test fun `an event with bytes in it is reported, and loses nothing else`() {
        val held = CountDownLatch(1)
        val word = mapOf("description" to "What it holds.", "type" to mapOf("kind" to "string"))
        fun sent(type: String) = mapOf("description" to "What it holds.", "type" to type)
        val note = mapOf(
            "description" to "Words a person writes.", "namedBy" to "label", "props" to mapOf("label" to word, "text" to word),
            "events" to mapOf("change" to mapOf("description" to "What it says now.", "value" to mapOf("text" to sent("string"), "edit" to sent("number")))),
        )
        fun drawn(words: String): Json = mapOf("id" to "n", "component" to "App.Note", "props" to mapOf("label" to "Note", "text" to words), "children" to emptyList<Any?>())
        val host = host(parts = mapOf("App.Note" to note)) { m ->
            when (m["type"]) {
                "start" -> reply("tree" to drawn("first"))
                "device" -> { held.await(); reply("tree" to drawn("second"), "jobs" to listOf(save("s", "kept"))) }
                else -> reply()
            }
        }
        host.foreground()
        soon("shows first") { host.screen.value == HostScreen.Tree(drawn("first")) }
        device.language = "fr"
        host.deviceChanged()
        soon("the brain is busy") { heard("device").isNotEmpty() }
        host.event("n", "change", mapOf("edit" to 1L, "text" to byteArrayOf(1)), null, drawn("first"))
        host.event("n", "change", mapOf("edit" to 2L, "text" to "good"), null, drawn("first"))
        soon("reported") { problems.isNotEmpty() }
        held.countDown()
        soon("shows second") { host.screen.value == HostScreen.Tree(drawn("second")) }
        soon("saved") { heard("answer").any { it["id"] == "s" } }
        assertEquals("kept", setting())
        soon("the good event arrives") { heard("event").isNotEmpty() }
        assertEquals(listOf("good"), heard("event").map { HostMessages.obj(it["value"])!!["text"] })
        assertEquals(1, problems.size)
    }

    @Test fun `a brain that throws gives the fallback page, and its process ends once nobody looks`() {
        val host = host { error("broken") }
        host.foreground()
        host.fallsBack(FallbackReason.BrainStopped)
        device.pass(60_000)
        host.deviceChanged()
        Thread.sleep(50)
        assertEquals(0, device.ends.get())
        host.background()
        soon("ends") { device.ends.get() > 0 }
        assertTrue(problems.any { "broken" in it })
    }

    @Test fun `a brain that hangs is stopped after ten seconds of running`() {
        val hung = CountDownLatch(1)
        val host = host { hung.await(); reply() }
        host.foreground()
        soon("asked") { heard.isNotEmpty() }
        // One long sleep of the process isn't the brain's time.
        device.pass(60_000)
        host.deviceChanged()
        Thread.sleep(50)
        assertEquals(HostScreen.Nothing, host.screen.value)
        repeat(6) { device.pass(2_000); host.deviceChanged(); Thread.sleep(30) }
        host.fallsBack(FallbackReason.BrainStopped)
        hung.countDown()
        Thread.sleep(50)
        assertEquals(FallbackReason.BrainStopped, (host.screen.value as HostScreen.Fallback).reason)
    }

    @Test fun `a reply that isn't one is reported, not drawn`() {
        val host = host { m -> if (m["type"] == "start") reply("tree" to text("t", "good")) else reply("tree" to mapOf("id" to "t")) }
        host.foreground()
        host.shows("good")
        device.language = "fr"
        host.deviceChanged()
        soon("reported") { problems.isNotEmpty() }
        assertEquals("fr", heard("device").single()["value"])
        assertEquals(HostScreen.Tree(text("t", "good")), host.screen.value)
    }

    @Test fun `an errand stays in the inbox until its save has landed`() {
        storeIn(folder.root).append(InboxEntry("e", "add milk"), 1)
        val host = host { m ->
            if (m["type"] == "errand") reply("jobs" to listOf(save("s", "milk")), "errandsDone" to listOf("e")) else reply()
        }
        host.foreground()
        soon("inbox is empty") { storeIn(folder.root).entries {}.isEmpty() }
        assertEquals("milk", setting())
        assertEquals("add milk", heard("errand").single()["value"])
    }

    @Test fun `an errand another process leaves arrives while the app is open`() {
        val host = host { m -> if (m["type"] == "errand") reply("errandsDone" to listOf(m["id"])) else reply("tree" to text("t", "open")) }
        host.foreground()
        host.shows("open")
        storeIn(folder.root).append(InboxEntry("later", "hello"), device.now())
        soon("arrives") { heard("errand").isNotEmpty() }
        soon("inbox is empty") { storeIn(folder.root).entries {}.isEmpty() }
    }

    @Test fun `two hosts on one store, and only one works until the other asks`() {
        val first = host { m -> reply("tree" to text("t", "first")).takeIf { m["type"] == "start" } ?: reply() }
        first.foreground()
        first.shows("first")
        val secondPhone = TestDevice()
        val second = host(secondPhone) { m -> reply("tree" to text("t", "second")).takeIf { m["type"] == "start" } ?: reply() }
        second.openLink("app:there")
        second.foreground()
        second.fallsBack(FallbackReason.StoreInUse)
        assertTrue((second.screen.value as HostScreen.Fallback).canCarryOn)
        assertEquals(1, heard("start").size)
        // What it was opened with isn't lost: the one that has the store is told.
        soon("the first hears the link") { heard("errand").any { it["value"] == mapOf("link" to "app:there") } }
        second.carryOn()
        second.shows("second")
        first.fallsBack(FallbackReason.StoreInUse)
        assertEquals(2, heard("start").size)
    }

    private fun named(name: String, phone: TestDevice = TestDevice()) =
        host(phone) { m -> if (m["type"] == "start") reply("tree" to text("t", name)) else reply() }

    @Test fun `with three hosts on one store, the one somebody taps gets it, and then the next one`() {
        val first = named("first")
        first.foreground()
        first.shows("first")
        val third = named("third")
        third.foreground()
        third.fallsBack(FallbackReason.StoreInUse)
        val second = named("second")
        second.foreground()
        second.fallsBack(FallbackReason.StoreInUse)
        second.carryOn()
        second.shows("second")
        first.fallsBack(FallbackReason.StoreInUse)
        assertEquals(2, heard("start").size)
        // It was told to leave the lock alone a moment ago, and a tap on it comes after that.
        third.carryOn()
        third.shows("third")
        second.fallsBack(FallbackReason.StoreInUse)
        assertEquals(3, heard("start").size)
    }

    /** Whether nobody has the store. */
    private fun isFree() = storeIn(folder.root).run { tryLock().also { unlock() } }

    /** A host that somebody else's tap has just made leave the store alone, with nobody in it. */
    private fun waitingAfterATap(phone: TestDevice): HostRuntime {
        val first = named("first")
        first.foreground()
        first.shows("first")
        val waiting = named("waiting", phone)
        waiting.foreground()
        waiting.fallsBack(FallbackReason.StoreInUse)
        storeIn(folder.root).askToCarryOn(phone.now())
        first.fallsBack(FallbackReason.StoreInUse)
        return waiting
    }

    @Test fun `a host that waits leaves the store for the one somebody tapped, for four seconds`() {
        val phone = TestDevice()
        val waiting = waitingAfterATap(phone)
        waiting.hasLooked()
        assertTrue("another took it first", isFree())
        phone.pass(2_500)
        waiting.hasLooked()
        assertTrue("another took it before four seconds were over", isFree())
        phone.pass(1_500)
        val over = phone.now()
        waiting.shows("waiting")
        assertTrue("it waited on after its four seconds", phone.now() - over < 2_000)
    }

    @Test fun `a tap on a host that leaves the store for another gets it at once`() {
        val phone = TestDevice()
        val waiting = waitingAfterATap(phone)
        waiting.hasLooked()
        val tapped = phone.now()
        waiting.carryOn()
        waiting.shows("waiting")
        assertTrue("it sat out its wait", phone.now() - tapped < 2_000)
    }

    @Test fun `a host that opens just as another is about to get the store leaves it alone too`() {
        val tapped = storeIn(folder.root)
        // The second was asked before the phone's clock was set back an hour.
        for ((name, ahead) in listOf("opening" to 0L, "opening later" to 3_600_000L)) {
            val phone = TestDevice()
            tapped.askToCarryOn(phone.now() + ahead)
            val opening = named(name, phone)
            opening.foreground()
            opening.fallsBack(FallbackReason.StoreInUse)
            assertTrue("another took it first", isFree())
            phone.pass(4_000)
            opening.shows(name)
            assertEquals("a settled question is still there", emptyMap<String, Long>(), tapped.asks())
            opening.close()
            runBlocking { withTimeout(15_000) { opening.stopped.await() } }
        }
    }

    @Test fun `a tap that comes while a host opens is heard`() {
        device.asWatchStarts = { storeIn(folder.root).askToCarryOn(device.now()) }
        val opening = named("opening", device)
        opening.foreground()
        opening.fallsBack(FallbackReason.StoreInUse)
        assertTrue("it kept the store", isFree())
    }

    @Test fun `a question whose host is gone takes the store from nobody and holds nobody up`() {
        val gone = storeIn(folder.root)
        val app = named("app", device)
        app.foreground()
        app.shows("app")
        gone.askToCarryOn(device.now() - 3_600_000)
        gone.append(InboxEntry("later", mapOf("link" to "app:there")), device.now())
        soon("the errand is heard") { heard("errand").isNotEmpty() }
        Thread.sleep(300)
        assertEquals(HostScreen.Tree(text("t", "app")), app.screen.value)
        assertFalse("it gave the store to nobody", isFree())
        app.background()
        soon("it lets the store go") { isFree() }
        gone.askToCarryOn(device.now() - 3_600_000)
        val back = device.now()
        app.foreground()
        soon("it has the store again") { !isFree() }
        assertTrue("it waited for nobody", device.now() - back < 2_000)
    }

    @Test fun `a host that closes before it got the store takes its questions with it, and no other's`() {
        val holder = storeIn(folder.root)
        assertTrue(holder.tryLock())
        val waiting = named("waiting", device)
        waiting.foreground()
        waiting.fallsBack(FallbackReason.StoreInUse)
        waiting.carryOn()
        soon("it asks") { holder.asks().size == 1 }
        waiting.carryOn()
        soon("it asks again") { holder.asks().size == 2 }
        val another = holder.askToCarryOn(device.now())
        waiting.close()
        runBlocking { withTimeout(15_000) { waiting.stopped.await() } }
        assertEquals(setOf(another), holder.asks().keys)
        holder.unlock()
    }

    @Test fun `an app closed after a tap and opened again waits for nobody`() {
        val holder = storeIn(folder.root)
        assertTrue(holder.tryLock())
        val closed = named("closed", device)
        closed.foreground()
        closed.fallsBack(FallbackReason.StoreInUse)
        closed.carryOn()
        soon("it asks") { holder.asks().size == 1 }
        closed.close()
        runBlocking { withTimeout(15_000) { closed.stopped.await() } }
        holder.unlock()
        val back = device.now()
        val again = host(after = closed) { m -> if (m["type"] == "start") reply("tree" to text("t", "again")) else reply() }
        again.foreground()
        again.shows("again")
        assertTrue("it waited for its own old question", device.now() - back < 2_000)
    }

    @Test fun `an app that never stops saving still hands the store over`() {
        var saves = 0
        val first = host { m ->
            if (m["type"] == "start" || (m["type"] == "answer" && HostMessages.obj(m["result"])!!["ok"] == true)) reply("jobs" to listOf(save("save-${++saves}", "first"))) else reply()
        }
        first.foreground()
        soon("saves") { saves > 3 }
        val second = host(TestDevice()) { m -> reply("tree" to text("t", "second")).takeIf { m["type"] == "start" } ?: reply() }
        second.foreground()
        second.fallsBack(FallbackReason.StoreInUse)
        second.carryOn()
        soon("told to stop") { heard("life").any { it["state"] == "background" } }
        device.pass(2_000)
        second.shows("second")
        first.fallsBack(FallbackReason.StoreInUse)
        val then = saves
        Thread.sleep(100)
        assertEquals(then, saves)
    }

    @Test fun `a link that comes to the page of an app in use elsewhere is kept when the person leaves it`() {
        val first = host { reply() }
        first.foreground()
        soon("it runs") { heard("start").size == 1 }
        val other = storeIn(folder.root)
        other.askToCarryOn(device.now())
        first.fallsBack(FallbackReason.StoreInUse)
        soon("the other has it") { other.tryLock() }
        first.openLink("app:late")
        first.background()
        first.hasLooked()
        device.pass(8_000)
        first.hasLooked()
        assertEquals(mapOf("link" to "app:late"), other.entries {}.single().value)
        other.unlock()
        first.hasLooked()
        assertTrue("it still asks for the store", other.tryLock())
        assertTrue("it took the store again", heard("device").none { it["change"] == "link" })
        other.unlock()
    }

    @Test fun `it lets the store go soon after it goes to the back, and takes it again in front`() {
        val host = host { m -> if (m["type"] == "start") reply("tree" to text("t", "open")) else reply() }
        host.foreground()
        host.shows("open")
        host.background()
        soon("told it is in the back") { heard("life").any { it["state"] == "background" } }
        device.pass(8_000)
        host.deviceChanged()
        val other = storeIn(folder.root)
        soon("lets go") { other.tryLock() }
        other.unlock()
        host.foreground()
        soon("in front again") { heard("life").any { it["state"] == "foreground" } }
        assertFalse(storeIn(folder.root).tryLock())
        assertEquals(1, heard("start").size)
    }

    @Test fun `back is the brain's only on a screen where it says so`() {
        val left = AtomicInteger()
        val host = host { m ->
            if (m["type"] == "start") reply("tree" to text("t", "page"), "canBack" to true)
            else reply("tree" to text("t", "list"), "canBack" to false)
        }
        assertFalse(host.brainHasBack.value)
        host.foreground()
        host.shows("page")
        soon("back is the brain's") { host.brainHasBack.value }
        host.back { left.incrementAndGet() }
        host.shows("list")
        soon("back is Android's") { !host.brainHasBack.value }
        assertEquals(0, left.get())
        // A press that was on its way as the screen changed.
        host.back { left.incrementAndGet() }
        soon("leaves") { left.get() == 1 }
        assertEquals("the brain isn't asked about a back that is Android's", 1, heard("device").count { it["change"] == "back" })
    }

    @Test fun `a store another process asked for goes to it even when the person comes straight back`() {
        val first = host { m -> if (m["type"] == "start") reply("tree" to text("t", "first"), "jobs" to listOf(save("s", "first"))) else reply("jobs" to listOf(save("s-${UUID.randomUUID()}", "first"))) }
        first.foreground()
        first.shows("first")
        val other = storeIn(folder.root)
        other.askToCarryOn(device.now())
        soon("told to stop") { heard("life").any { it["state"] == "background" } }
        first.foreground()
        device.pass(2_000)
        first.deviceChanged()
        soon("the other has it") { other.tryLock() }
        first.fallsBack(FallbackReason.StoreInUse)
        other.unlock()
        first.shows("first")
    }

    @Test fun `work in the back does an errand with no screen, then ends`() = runBlocking {
        storeIn(folder.root).append(InboxEntry("e", "sync"), 1)
        val host = host { m -> if (m["type"] == "errand") reply("jobs" to listOf(save("s", "synced")), "errandsDone" to listOf("e")) else reply() }
        assertTrue(withTimeout(15_000) { host.push("wake") })
        assertEquals("synced", setting())
        assertTrue(storeIn(folder.root).entries {}.isEmpty())
        val other = storeIn(folder.root)
        assertTrue(other.tryLock())
        other.unlock()
    }

    @Test fun `ending work in the back early lets the store go and keeps the errand`() = runBlocking {
        storeIn(folder.root).append(InboxEntry("e", "sync"), 1)
        val host = host { m -> if (m["type"] == "errand") awaitCancellation() else reply() }
        val work = launch(Dispatchers.Default) { host.push("wake") }
        soon("busy with it") { heard("errand").isNotEmpty() }
        work.cancel()
        val other = storeIn(folder.root)
        soon("lets go") { other.tryLock() }
        assertEquals("sync", other.entries {}.single().value)
        other.unlock()
    }

    @Test fun `a push reaches a brain that has let go in the back, with what changed on the phone first`() = runBlocking {
        val host = host { m ->
            when {
                m["type"] == "start" -> reply("tree" to text("t", "open"))
                m["change"] == "push" -> reply("jobs" to listOf(mapOf("id" to "r", "kind" to "random", "input" to mapOf("count" to 4L))))
                m["type"] == "answer" && m["id"] == "r" -> reply("jobs" to listOf(save("s", "synced")))
                else -> reply()
            }
        }
        host.foreground()
        host.shows("open")
        host.background()
        soon("told it is in the back") { heard("life").any { it["state"] == "background" } }
        device.pass(8_000)
        host.deviceChanged()
        val other = storeIn(folder.root)
        soon("lets go") { other.tryLock() }
        other.unlock()
        device.language = "fr"
        assertTrue(withTimeout(15_000) { host.push("sync") })
        // The work it began has ended too: the save came two replies later.
        assertEquals("synced", setting())
        assertEquals(listOf("language", "push"), heard("device").map { it["change"] })
        assertEquals(1, heard("start").size)
    }

    @Test fun `a push is kept while another process has the store`() = runBlocking {
        val other = storeIn(folder.root)
        assertTrue(other.tryLock())
        assertFalse(withTimeout(15_000) { host { reply() }.push("later") })
        assertEquals(mapOf("push" to "later"), other.entries {}.single().value)
        other.unlock()
    }

    @Test fun `a push that can't be kept either says so`() {
        val other = storeIn(folder.root)
        assertTrue(other.tryLock())
        val host = host { reply() }
        // As good as a full phone: an entry is written here first.
        assertTrue(File(folder.root, "control/arriving").deleteRecursively())
        assertThrows(IOException::class.java) { runBlocking { withTimeout(15_000) { host.push("later") } } }
        other.unlock()
    }

    @Test fun `a push whose sender leaves while another process has the store is kept, with the app in front too`() = runBlocking {
        val other = storeIn(folder.root)
        assertTrue(other.tryLock())
        val host = host { reply() }
        host.foreground()
        host.fallsBack(FallbackReason.StoreInUse)
        val sender = launch(start = CoroutineStart.UNDISPATCHED) { host.push("later") }
        sender.cancelAndJoin()
        soon("kept") { other.entries {}.singleOrNull()?.value == mapOf("push" to "later") }
        assertTrue(heard.isEmpty())
        other.unlock()
        soon("the brain hears it") { heard("device").isNotEmpty() }
        soon("it is gone") { other.entries {}.isEmpty() }
        Thread.sleep(100)
        assertEquals(1, heard("errand").size + heard("device").size)
    }

    @Test fun `a link and a push are written down with their try before the brain gets them, and gone once it has answered`() = runBlocking {
        val written = CopyOnWriteArrayList<Pair<Any?, Int?>>()
        val host = host { m ->
            val mine = if (m["type"] == "start") mapOf("link" to m["link"]) else mapOf(m["change"] to m["value"])
            if (m["type"] == "start" || m["type"] == "device") written += storeIn(folder.root).entries {}.filter { it.value == mine }.map { it.value to it.tries }
            reply()
        }
        host.openLink("app:one")
        assertTrue(withTimeout(15_000) { host.push("sync") })
        host.openLink("app:two")
        soon("all are gone") { written.size == 3 && storeIn(folder.root).entries {}.isEmpty() }
        assertEquals(listOf(mapOf("link" to "app:one") to 1, mapOf("push" to "sync") to 1, mapOf("link" to "app:two") to 1), written.toList())
        assertEquals(emptyList<String>(), problems)
    }

    @Test fun `a push whose save fails is left for the next brain, and says so`() = runBlocking {
        val host = host { m -> if (m["change"] == "push") reply("jobs" to listOf(mapOf("id" to "s", "kind" to "file-delete", "input" to mapOf("path" to "/none")))) else reply() }
        assertFalse(withTimeout(15_000) { host.push("sync") })
        assertEquals(mapOf("push" to "sync"), storeIn(folder.root).entries {}.single().value)
    }

    @Test fun `a push that can't be written down still reaches the brain`() = runBlocking {
        val host = host { reply() }
        host.foreground()
        soon("it runs") { heard("start").size == 1 }
        assertTrue(File(folder.root, "control/arriving").deleteRecursively())
        assertTrue(withTimeout(15_000) { host.push("sync") })
        assertEquals("sync", heard("device").single()["value"])
    }

    @Test fun `what can't be written down reaches a brain that has let go of the store too`() = runBlocking {
        val host = host { reply() }
        host.foreground()
        soon("it runs") { heard("start").size == 1 }
        host.background()
        soon("told it is in the back") { heard("life").any { it["state"] == "background" } }
        device.pass(8_000)
        host.deviceChanged()
        val other = storeIn(folder.root)
        soon("lets go") { other.tryLock() }
        other.unlock()
        assertTrue(File(folder.root, "control/arriving").deleteRecursively())
        assertTrue(withTimeout(15_000) { host.push("sync") })
        soon("lets go again") { other.tryLock() }
        host.openLink("app:late")
        host.foreground()
        other.unlock()
        soon("hears the link") { heard("device").any { it["change"] == "link" } }
        assertEquals(listOf("sync", "app:late"), heard("device").map { it["value"] })
    }

    @Test fun `a push the other process answers ends as answered`() = runBlocking {
        val other = storeIn(folder.root)
        assertTrue(other.tryLock())
        for (inFront in listOf(false, true)) {
            val host = host { reply() }
            if (inFront) {
                host.foreground()
                host.fallsBack(FallbackReason.StoreInUse)
            }
            val pushed = async(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { host.push("sync") }
            // In the back it waits a second for the store. This gives the other process all the time it needs.
            device.pass(-60_000)
            soon("kept") { other.entries {}.size == 1 }
            other.delete(other.entries {}.single())
            assertTrue(withTimeout(15_000) { pushed.await() })
            assertTrue(heard.isEmpty())
        }
        other.unlock()
    }

    @Test fun `a push to a store that can't be opened says so`() {
        val host = host { reply() }
        assertTrue(File(folder.root, "control").deleteRecursively())
        repeat(2) {
            assertThrows(IOException::class.java) { runBlocking { withTimeout(15_000) { host.push("sync") } } }
        }
        assertTrue(heard.isEmpty())
    }

    @Test fun `a push to a store that can't be opened is kept for the next brain where it can be`() = runBlocking {
        val lock = File(folder.root, "control/lock")
        val host = host { m -> if (m["type"] == "errand") reply("errandsDone" to listOf(m["id"])) else reply() }
        assertTrue(lock.mkdirs())
        assertFalse(withTimeout(15_000) { host.push("sync") })
        assertEquals(mapOf("push" to "sync"), storeIn(folder.root).entries {}.single().value)
        assertEquals(problems.toString(), 1, problems.size)
        assertTrue(lock.delete())
        assertTrue(withTimeout(15_000) { host.push("again") })
        soon("both are gone") { storeIn(folder.root).entries {}.isEmpty() }
        for (value in listOf("sync", "again")) assertTrue(value, heard.any { value in it.toString() })
    }

    @Test fun `each time the store can't be opened is told once, whatever opened it between`() = runBlocking {
        val host = host { m -> if (m["type"] == "start") reply("tree" to text("t", "open")) else reply() }
        val lock = File(folder.root, "control/lock")
        fun faults() = problems.count { "can't be opened" in it }
        assertTrue(lock.mkdirs())
        host.foreground()
        soon("it says so") { faults() == 1 }
        assertTrue(lock.delete())
        assertTrue(withTimeout(15_000) { host.push("sync") })
        host.shows("open")
        host.background()
        soon("told it is in the back") { heard("life").any { it["state"] == "background" } }
        device.pass(8_000)
        host.deviceChanged()
        val other = storeIn(folder.root)
        soon("lets go") { other.tryLock() }
        other.unlock()
        assertTrue(lock.delete())
        assertTrue(lock.mkdirs())
        host.foreground()
        soon("it says so again") { faults() == 2 }
        assertTrue(lock.delete())
    }

    @Test fun `links that come before the app opens reach the brain in the order they came`() = runBlocking {
        val host = host { reply() }
        for (link in listOf("app:one", "app:two", "app:three")) host.openLink(link)
        host.foreground()
        soon("it hears the last") { heard.any { "app:three" in it.toString() } }
        soon("all are gone") { storeIn(folder.root).entries {}.isEmpty() }
        assertEquals(listOf("app:one", "app:two", "app:three"), heard.mapNotNull { Regex("app:[a-z]+").find(it.toString())?.value })
    }

    @Test fun `a link is kept when the person leaves before the store could be opened`() = runBlocking {
        val host = host { reply() }
        val lock = File(folder.root, "control/lock")
        assertTrue(lock.mkdirs())
        host.openLink("app:one")
        host.foreground()
        soon("it says so") { problems.isNotEmpty() }
        host.background()
        val here = storeIn(folder.root)
        soon("kept") { here.entries {}.singleOrNull()?.value == mapOf("link" to "app:one") }
        host.openLink("app:two")
        assertTrue(lock.delete())
        host.foreground()
        soon("it hears the second") { heard.any { "app:two" in it.toString() } }
        soon("both are gone") { here.entries {}.isEmpty() }
        assertEquals(listOf("app:one", "app:two"), heard.mapNotNull { Regex("app:[a-z]+").find(it.toString())?.value })
    }

    @Test fun `after a bad start the links the person opened the app with don't wait for this one to prove good`() = runBlocking {
        for (leaves in listOf(false, true)) {
            heard.clear()
            problems.clear()
            val before = storeIn(folder.root)
            assertTrue(before.tryLock())
            before.saveStarts(1)
            before.unlock()
            val host = host { reply() }
            val lock = File(folder.root, "control/lock")
            if (leaves) {
                assertTrue(lock.delete())
                assertTrue(lock.mkdirs())
            }
            host.openLink("app:one")
            if (leaves) {
                host.foreground()
                soon("it says so") { problems.isNotEmpty() }
                host.background()
                soon("kept") { before.entries {}.size == 1 }
                assertTrue(lock.delete())
            }
            host.openLink("app:two")
            host.foreground()
            soon("it hears both, leaves: $leaves") { heard.any { "app:two" in it.toString() } }
            soon("both are gone") { before.entries {}.isEmpty() }
            assertEquals(listOf("app:one", "app:two"), heard.mapNotNull { Regex("app:[a-z]+").find(it.toString())?.value })
            host.close()
            withTimeout(15_000) { host.stopped.await() }
        }
    }

    @Test fun `a link kept before the store could be opened isn't given again once another process has answered it`() = runBlocking {
        val host = host { reply() }
        val lock = File(folder.root, "control/lock")
        assertTrue(lock.mkdirs())
        host.openLink("app:one")
        host.foreground()
        soon("it says so") { problems.isNotEmpty() }
        host.background()
        val other = storeIn(folder.root)
        soon("kept") { other.entries {}.size == 1 }
        assertTrue(lock.delete())
        other.delete(other.entries {}.single())
        host.background()
        host.openLink("app:two")
        host.foreground()
        soon("it hears the second") { heard.any { "app:two" in it.toString() } }
        soon("it is gone") { other.entries {}.isEmpty() }
        assertTrue(heard.none { "app:one" in it.toString() })
    }

    @Test fun `every link from before the app opens is written down before the brain hears anything`() = runBlocking {
        val inbox = File(folder.root, "control/inbox")
        val early = AtomicInteger()
        val host = host(syncFolder = {
            if (it == inbox && early.get() == 0 && inbox.list()!!.size == 2 && heard.size < 2) {
                Thread.sleep(300)
                early.set(if (heard.isEmpty()) 1 else 2)
            }
        }) { reply() }
        host.openLink("app:one")
        host.openLink("app:two")
        host.foreground()
        soon("it hears both") { heard.any { "app:two" in it.toString() } }
        assertEquals("the brain had started", 1, early.get())
    }

    @Test fun `after another process's bad start the first link that waited for the store waits on, and a later one goes at once`() = runBlocking {
        val other = storeIn(folder.root)
        assertTrue(other.tryLock())
        other.saveStarts(1)
        val host = host { reply() }
        host.openLink("app:one")
        host.openLink("app:two")
        host.foreground()
        host.fallsBack(FallbackReason.StoreInUse)
        other.unlock()
        soon("it hears the second") { heard.any { "app:two" in it.toString() } }
        assertTrue(heard.none { "app:one" in it.toString() })
    }

    @Test fun `a link another process answers while this one opens isn't given again`() = runBlocking {
        val inbox = File(folder.root, "control/inbox")
        val other = storeIn(folder.root)
        assertTrue(other.tryLock())
        val answered = AtomicInteger()
        val host = host(syncFolder = {
            if (it == inbox && answered.get() == 0 && inbox.list()!!.size == 2) {
                other.delete(other.entries {}.single { entry -> "app:two" in entry.value.toString() })
                answered.set(1)
            }
        }) { reply() }
        host.openLink("app:one")
        host.openLink("app:two")
        host.foreground()
        host.fallsBack(FallbackReason.StoreInUse)
        host.hasLooked()
        assertEquals(1, answered.get())
        assertEquals(listOf(mapOf("link" to "app:one")), other.entries {}.map { it.value })
        other.unlock()
        soon("it hears the first") { heard.any { "app:one" in it.toString() } }
        assertTrue(heard.none { "app:two" in it.toString() })
    }

    @Test fun `a link whose try was taken back still comes before a newer one`() = runBlocking {
        val host = host { reply() }
        val lock = File(folder.root, "control/lock")
        assertTrue(lock.mkdirs())
        host.openLink("app:one")
        host.foreground()
        soon("it says so") { problems.isNotEmpty() }
        host.background()
        val other = storeIn(folder.root)
        soon("kept") { other.entries {}.size == 1 }
        other.count(other.entries {}.single().copy(tries = 0))
        assertTrue(lock.delete())
        host.openLink("app:two")
        host.foreground()
        soon("it hears the second") { heard.any { "app:two" in it.toString() } }
        assertEquals(listOf("app:one", "app:two"), heard.mapNotNull { Regex("app:[a-z]+").find(it.toString())?.value })
    }

    @Test fun `what the host itself writes as it gives up its wait doesn't make it wait again`() = runBlocking {
        val host = host { reply() }
        val control = File(folder.root, "control")
        val away = File(folder.root, "away")
        val other = storeIn(folder.root)
        assertTrue(other.tryLock())
        assertTrue(control.renameTo(away))
        host.openLink("app:one")
        host.openLink("app:two")
        host.hasLooked()
        assertTrue(away.renameTo(control))
        val arriving = File(control, "arriving")
        assertTrue(arriving.deleteRecursively())
        host.foreground()
        host.fallsBack(FallbackReason.StoreInUse)
        assertTrue(arriving.mkdirs())
        host.background()
        host.hasLooked()
        device.pass(8_000)
        soon("both are kept") { other.entries {}.size == 2 }
        assertEquals(listOf("app:one", "app:two"), other.entries {}.map { (it.value as Map<*, *>)["link"] })
        Thread.sleep(500)
        host.hasLooked()
        other.unlock()
        host.hasLooked()
        assertTrue("it still asks for the store", other.tryLock())
        assertTrue("it took the store", heard.isEmpty())
        other.unlock()
    }

    @Test fun `links that come before the store can be opened all reach the brain`() = runBlocking {
        val host = host { reply() }
        val control = File(folder.root, "control")
        val away = File(folder.root, "away")
        assertTrue(control.renameTo(away))
        host.openLink("app:one")
        host.openLink("app:two")
        host.foreground()
        soon("it says so") { problems.any { "can't be opened" in it } }
        assertTrue(away.renameTo(control))
        soon("it hears both") { heard.any { "app:one" in it.toString() } && heard.any { "app:two" in it.toString() } }
        soon("both are gone") { storeIn(folder.root).entries {}.isEmpty() }
    }

    @Test fun `a person looking at an app whose store couldn't be opened gets it once it can be`() = runBlocking {
        for (pushFirst in listOf(false, true)) {
            heard.clear()
            problems.clear()
            val host = host { m -> if (m["type"] == "start") reply("tree" to text("t", "open"), "canBack" to true) else reply() }
            val control = File(folder.root, "control")
            val away = File(folder.root, "away")
            assertTrue(control.renameTo(away))
            host.foreground()
            soon("it says so") { problems.isNotEmpty() }
            assertTrue(away.renameTo(control))
            if (pushFirst) assertTrue(withTimeout(15_000) { host.push("sync") })
            host.shows("open")
            soon("back is the brain's") { host.brainHasBack.value }
            host.back { error("back is the brain's") }
            soon("it hears the person") { heard("device").any { it["change"] == "back" } }
            assertTrue(heard("life").none { it["state"] == "background" })
            assertFalse("it let the store go", storeIn(folder.root).tryLock())
            assertEquals(problems.toString(), 1, problems.count { "can't be opened" in it })
            host.close()
            withTimeout(15_000) { host.stopped.await() }
        }
    }

    @Test fun `a push isn't taken for answered when the inbox can't be listed`() = runBlocking {
        val other = storeIn(folder.root)
        assertTrue(other.tryLock())
        val host = host { reply() }
        val pushed = async(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { host.push("sync") }
        // In the back it waits a second for the store. This holds that off until the inbox is gone.
        device.pass(-60_000)
        soon("kept") { other.entries {}.size == 1 }
        val inbox = File(folder.root, "control/inbox")
        val away = File(folder.root, "away")
        assertTrue(inbox.renameTo(away))
        host.hasLooked()
        assertFalse("it ended", pushed.isCompleted)
        host.close()
        device.pass(120_000)
        assertFalse(withTimeout(15_000) { pushed.await() })
        assertTrue(away.renameTo(inbox))
        assertEquals(mapOf("push" to "sync"), other.entries {}.single().value)
        other.unlock()
    }

    @Test fun `a link the phone had no room for is kept in its turn once it has, when the person leaves or the host closes`() = runBlocking {
        val other = storeIn(folder.root)
        assertTrue(other.tryLock())
        for (closes in listOf(true, false)) {
            val host = host { reply() }
            host.foreground()
            host.fallsBack(FallbackReason.StoreInUse)
            val arriving = File(folder.root, "control/arriving")
            assertTrue(arriving.deleteRecursively())
            host.openLink("app:late")
            host.hasLooked()
            assertTrue(other.entries {}.isEmpty())
            assertTrue(arriving.mkdirs())
            host.openLink("app:newer")
            if (closes) {
                host.close()
                withTimeout(15_000) { host.stopped.await() }
            } else {
                host.background()
                host.hasLooked()
                device.pass(8_000)
                host.hasLooked()
            }
            assertEquals(listOf("app:late", "app:newer"), other.entries {}.map { (it.value as Map<*, *>)["link"] })
            other.entries {}.forEach(other::delete)
        }
        other.unlock()
    }

    @Test fun `what comes around the closing of a host that never opened is kept once`() = runBlocking {
        val first = host { reply() }
        val second = host(after = first) { reply() }
        second.openLink("app:one")
        second.openLink("app:two")
        second.close()
        second.openLink("app:three")
        val pushed = async(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { second.push("sync") }
        first.close()
        withTimeout(10_000) { second.stopped.await() }
        assertFalse(pushed.await())
        val kept = storeIn(folder.root).entries {}.map { it.value }
        assertEquals(listOf(mapOf("link" to "app:one"), mapOf("link" to "app:two"), mapOf("link" to "app:three"), mapOf("push" to "sync")), kept)
        assertTrue(heard.isEmpty())
    }

    @Test fun `a link that waits while another process has the store is kept when the person leaves`() {
        val other = storeIn(folder.root)
        assertTrue(other.tryLock())
        val host = host { reply() }
        host.foreground()
        host.fallsBack(FallbackReason.StoreInUse)
        host.openLink("app:second")
        host.background()
        host.hasLooked()
        device.pass(8_000)
        host.hasLooked()
        assertEquals(mapOf("link" to "app:second"), other.entries {}.single().value)
        other.unlock()
        host.hasLooked()
        assertTrue("it still asks for the store", other.tryLock())
        assertTrue("it took the store", heard.isEmpty())
        other.unlock()
    }

    @Test fun `closing ends while another process has the store`() = runBlocking {
        val host = host { m -> if (m["type"] == "start") reply("tree" to text("t", "open")) else reply() }
        host.foreground()
        host.shows("open")
        host.background()
        soon("told it is in the back") { heard("life").any { it["state"] == "background" } }
        device.pass(8_000)
        host.deviceChanged()
        val other = storeIn(folder.root)
        soon("lets go") { other.tryLock() }
        host.close()
        withTimeout(10_000) { host.stopped.await() }
        other.unlock()
    }

    @Test fun `a wake that is due already comes, however often it is asked for`() {
        val host = host { m ->
            if (m["type"] == "wake" && heard("wake").size == 3) reply("tree" to text("t", "three")) else reply("wakeAt" to m["now"])
        }
        host.foreground()
        host.shows("three")
        Thread.sleep(100)
        assertEquals(3, heard("wake").size)
    }

    @Test fun `a brain woken in the back hears first what changed meanwhile`() {
        val due = device.now() + 60_000
        val host = host { m -> if (heard("wake").isEmpty()) reply("tree" to text("t", "open"), "wakeAt" to due) else reply("tree" to text("t", "open")) }
        host.foreground()
        host.shows("open")
        host.background()
        soon("told it is in the back") { heard("life").any { it["state"] == "background" } }
        device.pass(8_000)
        host.deviceChanged()
        val other = storeIn(folder.root)
        soon("lets go") { other.tryLock() }
        other.unlock()
        device.language = "fr"
        device.pass(60_000)
        // Nothing but the time has changed, which a host in the back looks at each minute. This has it look now.
        host.deviceChanged()
        soon("wakes") { heard("wake").isNotEmpty() }
        assertEquals(listOf("device", "wake"), heard.map { it["type"] }.takeLast(2))
    }

    @Test fun `what comes once a host has closed is kept for the next`() = runBlocking {
        val host = host { reply() }
        host.close()
        withTimeout(10_000) { host.stopped.await() }
        assertFalse(host.push("late"))
        host.openLink("app:late")
        assertEquals(setOf(mapOf("push" to "late"), mapOf("link" to "app:late")), storeIn(folder.root).entries {}.map { it.value }.toSet())
    }

    @Test fun `a push that stops the brain is kept`() = runBlocking {
        val host = host { m -> if (m["change"] == "push") error("broken") else reply() }
        assertFalse(withTimeout(15_000) { host.push("bad") })
        val left = storeIn(folder.root).entries {}.single()
        assertEquals(mapOf("push" to "bad"), left.value)
        assertEquals(1, left.tries)
    }

    @Test fun `an action hears how the press that asked for it arrived`() {
        val origins = CopyOnWriteArrayList<String?>()
        val button = mapOf("id" to "b", "component" to "Screen.Button", "props" to mapOf("label" to "Add"), "children" to emptyList<Any?>())
        fun act(id: String) = mapOf("id" to id, "kind" to "action", "input" to mapOf("name" to "add", "input" to null))
        val host = host(action = { _, _, origin -> origins += origin.toString(); null }) { m ->
            when (m["type"]) {
                "start" -> reply("tree" to button, "jobs" to listOf(act("own")))
                "event" -> reply("jobs" to listOf(act("pressed")))
                else -> reply()
            }
        }
        host.foreground()
        soon("shows the button") { host.screen.value is HostScreen.Tree }
        soon("does its own") { origins.size == 1 }
        host.event("b", "press", null, "assistive-technology", button)
        soon("does the press") { origins.size == 2 }
        assertEquals(listOf("null", "assistive-technology"), origins.toList())
    }

    @Test fun `a new host waits for the one before it`() {
        val first = host { m -> if (m["type"] == "start") reply("tree" to text("t", "first")) else { Thread.sleep(300); reply() } }
        first.foreground()
        first.shows("first")
        first.close()
        val second = host(after = first) { reply("tree" to text("t", "second")) }
        val seen = CopyOnWriteArrayList<HostScreen>()
        val watching = CoroutineScope(Dispatchers.Default).launch { second.screen.collect { seen += it } }
        second.foreground()
        second.shows("second")
        assertTrue("$seen", seen.none { it is HostScreen.Fallback })
        watching.cancel()
    }

    @Test fun `fifty hosts opened and closed with work under way leave nothing behind`() {
        val left = (1..50).map { round ->
            val host = host { m ->
                when (m["type"]) {
                    "start" -> reply("tree" to text("t", "$round"), "jobs" to (1..5).map { save("s$it", "$round.$it") } +
                        mapOf("id" to "r", "kind" to "random", "input" to mapOf("count" to 1_000_000L)))
                    else -> reply()
                }
            }
            host.foreground()
            host.shows("$round")
            host.close()
            runBlocking { withTimeout(20_000) { host.stopped.await() } }
            hosts -= host
            WeakReference(host)
        }
        assertEquals("50.5", setting())
        soon("the hosts are gone from memory") { System.gc(); left.count { it.get() != null } <= 1 }
        soon("the brains' threads are gone") { Thread.getAllStackTraces().keys.none { it.name == "ouro-brain" } }
        assertNull(problems.firstOrNull())
    }

    @Test fun `a screen replaced two hundred times leaves only the last in memory`() {
        val turn = AtomicInteger()
        val host = host { m -> reply("tree" to text("t", if (m["type"] == "start") "0" else "${turn.incrementAndGet()}")) }
        host.foreground()
        host.shows("0")
        val seen = mutableListOf<WeakReference<HostScreen>>()
        repeat(200) { i ->
            device.language = "l$i"
            host.deviceChanged()
            host.shows("${i + 1}")
            seen += WeakReference(host.screen.value)
        }
        soon("old screens are gone") { System.gc(); seen.count { it.get() != null } <= 2 }
    }
}
