package bot.ouro.ui.app

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HostJobsTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val answers = LinkedBlockingQueue<Pair<String, Json>>()
    private val late = LinkedBlockingQueue<String>()
    private lateinit var store: HostStore

    @Before fun open() {
        store = storeIn(folder.root)
        assertTrue(store.tryLock())
        store.read {}
    }

    @After fun close() {
        scope.cancel()
        store.unlock()
    }

    private fun jobs(
        requests: Requests = HttpRequests(),
        limits: Map<String, Long> = emptyMap(),
        action: (suspend (String, Any?, String?) -> Any?)? = null,
        own: Map<String, AppJob> = emptyMap(),
        changed: (String, Boolean) -> Unit = { _, _ -> },
    ) = HostJobs(scope, Dispatchers.IO, store, requests, action, own, limits, { _, _ -> }, { id, _, answer -> answers += id to answer }, { id, _ -> late += id }, changed)

    private fun HostJobs.ask(kind: String, input: Any?, id: String = kind) = start(mapOf("id" to id, "kind" to kind, "input" to input), 1)
    private fun next() = answers.poll(10, TimeUnit.SECONDS) ?: error("no answer came")
    private fun ok(value: Any?): Json = mapOf("ok" to true, "value" to value)
    private fun failed(why: String) = mapOf("ok" to false, "error" to why)
    private fun request(url: String, vararg more: Pair<String, Any?>) =
        mapOf("url" to url, "method" to "GET", "headers" to emptyMap<String, Any?>(), "retryable" to false) + more

    @Test fun `a job's time stands still while it asks the person`() {
        val slow = AppJob { _, asking ->
            asking.value++
            delay(1_500)
            asking.value--
            "chosen"
        }
        val hangs = AppJob { _, _ -> awaitCancellation() }
        val jobs = jobs(limits = mapOf("App.pick" to 500, "App.hang" to 500), own = mapOf("App.pick" to slow, "App.hang" to hangs))
        jobs.ask("App.pick", null)
        assertEquals("App.pick" to ok("chosen"), next())
        assertTrue(late.isEmpty())
        jobs.ask("App.hang", null)
        assertEquals("App.hang", late.poll(10, TimeUnit.SECONDS))
    }

    @Test fun `what an app's own job throws is refused, whatever its name and the kind of fault`() {
        val jobs = jobs(own = mapOf("App.photo-read" to AppJob { _, _ -> throw IOException("gone") }))
        jobs.ask("App.photo-read", null)
        assertEquals("App.photo-read" to failed("refused"), next())
    }

    @Test fun `each job answers in the shape core gives it`() {
        val jobs = jobs(action = { name, input, _ -> listOf(name, input) }, own = mapOf("Mine" to AppJob { input, _ -> input }))
        val asked = listOf(
            Triple("file-write", mapOf("path" to "/a", "bytes" to HI), ok(null)),
            Triple("file-read", mapOf("path" to "/a"), ok(HI)),
            Triple("file-list", mapOf("folder" to "/"), ok(listOf("a"))),
            Triple("file-delete", mapOf("path" to "/a"), ok(null)),
            Triple("setting-write", mapOf("key" to "k", "value" to listOf(1L)), ok(null)),
            Triple("setting-read", mapOf("key" to "k"), ok(listOf(1L))),
            Triple("setting-delete", mapOf("key" to "k"), ok(null)),
            Triple("key-write", mapOf("key" to "k", "bytes" to HI), ok(null)),
            Triple("key-read", mapOf("key" to "k"), ok(HI)),
            Triple("key-delete", mapOf("key" to "k"), ok(null)),
            Triple("action", mapOf("name" to "add", "input" to 1L), ok(listOf("add", 1L))),
            Triple("Mine", "x", ok("x")),
            Triple("random", mapOf("count" to 2_000_000L), failed("refused")),
        )
        for ((kind, input, expected) in asked) {
            jobs.ask(kind, input)
            val (_, answer) = next()
            assertTrue("$kind: $answer", same(expected, answer))
            val job = mapOf("id" to kind, "kind" to kind, "input" to input)
            assertEquals(kind, emptyList<String>(), HostMessages.messageProblems(mapOf("v" to 3L, "now" to 1L, "type" to "answer", "id" to kind, "result" to answer), job))
        }
        jobs.ask("random", mapOf("count" to 7L))
        assertEquals(7, (next().second["value"] as ByteArray).size)
        assertTrue("action" !in jobs().capabilities && "action" in jobs.capabilities && "Mine" in jobs.capabilities)
    }

    @Test fun `jobs on one file keep their order, and so do their answers`() {
        val jobs = jobs()
        for (i in 1..40) jobs.ask("file-write", mapOf("path" to "a", "bytes" to "$i".repeat(i * 500).toByteArray()), "w$i")
        jobs.ask("file-read", mapOf("path" to "a"), "read")
        assertEquals((1..40).map { "w$it" }, List(40) { next().first })
        val (last, answer) = next()
        assertEquals("read", last)
        assertTrue(same(ok("40".repeat(20_000).toByteArray()), answer))
    }

    @Test fun `each file that is saved or gone is told of before its job is answered, and one that wasn't saved isn't`() {
        val heard = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val jobs = jobs(changed = { path, saved -> heard += path to saved })
        fun told(kind: String, path: String): List<Pair<String, Boolean>> {
            heard.clear()
            jobs.ask(kind, mapOf("path" to path) + if (kind == "file-write") mapOf("bytes" to HI) else emptyMap())
            next()
            return heard.toList()
        }
        assertEquals(listOf("a.png" to true), told("file-write", "a.png"))
        assertEquals(listOf("a.png" to true), told("file-write", "a.png"))
        assertEquals(emptyList<Any>(), told("file-read", "a.png"))
        assertEquals(listOf("a.png" to false), told("file-delete", "a.png"))
        assertEquals("it is gone all the same", listOf("a.png" to false), told("file-delete", "a.png"))
        folder.root.walkTopDown().filter { it.isDirectory }.forEach { it.setWritable(false) }
        try {
            assertEquals(emptyList<Any>(), told("file-write", "b.png"))
        } finally {
            folder.root.walkTopDown().filter { it.isDirectory }.forEach { it.setWritable(true) }
        }
    }

    @Test fun `a list of files has its turn among the saves and deletes before and after it`() {
        val jobs = jobs()
        val large = ByteArray(2_000_000)
        for (name in listOf("a", "b", "c")) jobs.ask("file-write", mapOf("path" to "notes/$name", "bytes" to large), "save-$name")
        jobs.ask("file-list", mapOf("folder" to "notes"), "first")
        jobs.ask("file-delete", mapOf("path" to "notes/b"))
        jobs.ask("file-write", mapOf("path" to "notes/d", "bytes" to HI), "save-d")
        jobs.ask("file-list", mapOf("folder" to "notes"), "second")
        val said = List(7) { next() }.toMap()
        assertEquals(setOf("a", "b", "c"), (said["first"]!!["value"] as List<*>).toSet())
        assertEquals(setOf("a", "c", "d"), (said["second"]!!["value"] as List<*>).toSet())
    }

    @Test fun `a job that runs over is told once, and holds nothing else up`() {
        val stuck = CountDownLatch(1)
        val jobs = jobs(limits = mapOf("Mine" to 50), own = mapOf("Mine" to AppJob { _, _ -> stuck.await(); null }))
        jobs.ask("Mine", null)
        assertEquals("Mine", late.poll(10, TimeUnit.SECONDS))
        jobs.cancel("Mine", 1)
        jobs.ask("random", mapOf("count" to 1L))
        assertEquals("random", next().first)
        stuck.countDown()
        assertNull(answers.poll(200, TimeUnit.MILLISECONDS))
        assertNull(late.poll())
    }

    @Test fun `a stopped job never answers, and the next on its file goes on`() {
        val jobs = jobs()
        val bytes = ByteArray(4_000_000)
        jobs.ask("file-write", mapOf("path" to "a", "bytes" to bytes), "stopped")
        jobs.cancel("stopped", 1)
        jobs.ask("file-write", mapOf("path" to "a", "bytes" to HI), "after")
        assertEquals("after" to ok(null), next())
        assertEquals("hi", String(store.readFile("a")))
        assertNull(answers.poll(200, TimeUnit.MILLISECONDS))
        assertEquals("hi", String(store.readFile("a")))
    }

    @Test fun `a request gives back what the server said`() {
        val seen = LinkedBlockingQueue<Pair<String?, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            seen += exchange.requestHeaders.getFirst("Idempotency-Key") to String(exchange.requestBody.readBytes())
            exchange.responseHeaders.add("X-Two", "a")
            exchange.responseHeaders.add("X-Two", "b")
            val body = "no such list".toByteArray()
            exchange.sendResponseHeaders(404, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            jobs().ask("request", request("http://127.0.0.1:${server.address.port}/list", "method" to "POST", "body" to HI, "retryable" to true, "idempotencyKey" to "once"))
            val value = HostMessages.obj(next().second["value"])!!
            assertEquals(404L, value["status"])
            assertEquals("no such list", String(value["body"] as ByteArray))
            assertEquals("a, b", HostMessages.obj(value["headers"])!!["x-two"]?.toString()?.split(", ")?.sorted()?.joinToString(", "))
            assertEquals("once" to "hi", seen.poll())
        } finally {
            server.stop(0)
        }
    }

    @Test fun `a request that can't be made says why`() {
        val closed = ServerSocket(0).use { it.localPort }
        val jobs = jobs()
        for ((url, why) in listOf("http://127.0.0.1:$closed/" to "offline", "file:///etc/hosts" to "refused", "not a url" to "refused")) {
            jobs.ask("request", request(url))
            assertEquals(url, failed(why), next().second)
        }
    }

    @Test fun `stopping a request lets its connection go`() {
        ServerSocket(0).use { silent ->
            val jobs = jobs()
            jobs.ask("request", request("http://127.0.0.1:${silent.localPort}/"))
            val connection = silent.accept()
            connection.soTimeout = 10_000
            val input = connection.getInputStream()
            val buffer = ByteArray(4096)
            assertTrue(input.read(buffer) > 0)
            jobs.cancel("request", 1)
            while (input.read(buffer) >= 0) Unit
            assertNull(answers.poll(100, TimeUnit.MILLISECONDS))
        }
    }

    @Test fun `an app's own job may wait without holding a thread`() {
        val started = CompletableDeferred<Unit>()
        val jobs = jobs(own = mapOf("Mine" to AppJob { _, _ -> started.complete(Unit); awaitCancellation() }))
        for (i in 1..200) jobs.ask("Mine", null, "m$i")
        jobs.ask("random", mapOf("count" to 1L))
        assertEquals("random", next().first)
        jobs.stopAll()
        assertNull(answers.poll(100, TimeUnit.MILLISECONDS))
    }

    private companion object { val HI = "hi".toByteArray() }
}
