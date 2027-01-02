package bot.ouro.ui.app

import bot.ouro.ui.hx.composed.ComposedJson
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashReportsTest {
    @get:Rule val folder = TemporaryFolder()
    private var off = false
    private val box by lazy { CrashBox(folder.root, { off }) { mapOf("appVersion" to "1.2 (3)", "deviceModel" to "Pixel 9/Pro", "osVersion" to null) } }

    private fun crash(name: String = "a.B.c") = Crash(listOf(CrashFrame(name)), "java.lang.Error")

    private fun sent(status: Int? = 202): List<Json> = buildList { box.send { add(HostMessages.obj(ComposedJson.parse(it.decodeToString()))!!); status } }

    private fun functions(reports: List<Json>) = reports.map { HostMessages.obj((it["frames"] as List<*>).single())!!["function"] }

    /** What a protocol buffer of these fields is. */
    private fun message(vararg fields: Pair<Int, Any>): ByteArray = ByteArrayOutputStream().apply {
        fun number(value: Long) {
            var left = value
            while (left ushr 7 != 0L) { write((left.toInt() and 0x7f) or 0x80); left = left ushr 7 }
            write(left.toInt())
        }
        for ((field, value) in fields) when (value) {
            is Int -> { number(field * 8L); number(value.toLong()) }
            is Long -> { number(field * 8L); number(value) }
            else -> (value as? ByteArray ?: "$value".toByteArray()).let { number(field * 8L + 2); number(it.size.toLong()); write(it) }
        }
    }.toByteArray()

    @Test fun `a report says where the code stopped and nothing of what the error says`() {
        val error = IllegalStateException("for Mum", NumberFormatException("Mum says hi").apply {
            stackTrace = arrayOf(StackTraceElement("com.app.Log\$add$1", "invoke", "Log.kt", 42), StackTraceElement("java.lang.reflect.Method", "invoke", null, -2))
        })
        box.keep(CrashReading.of(error), 1_798_880_400_000, "the-same-one")
        assertEquals(
            mapOf(
                "kind" to "crash", "diagnosticId" to "the-same-one", "platform" to "android", "appVersion" to "1.2__3_", "deviceModel" to "Pixel 9_Pro",
                "timestampEnd" to "2027-01-02T09:00:00Z", "exceptionType" to "java.lang.NumberFormatException",
                "frames" to listOf(mapOf("function" to "com.app.Log\$add$1.invoke", "file" to "Log.kt", "line" to 42L), mapOf("function" to "java.lang.reflect.Method.invoke")),
            ),
            sent().single(),
        )
        assertEquals(emptyList<Json>(), sent())
    }

    @Test fun `an error that is its own cause is still read`() {
        val one = Exception("one")
        one.initCause(Exception("two", one))
        assertEquals("java.lang.Exception", CrashReading.of(one).type)
    }

    @Test fun `a native crash is the crashed thread's steps, without its log or its memory`() {
        val offset = 0x1_0000_0001L
        val tombstone = message(
            2 to "build/of/the/phone", 5 to 4000, 6 to 4007, 10 to message(1 to 5, 2 to "SIGTRAP", 3 to 1), 14 to "Mum says hi",
            16 to message(1 to 4000, 2 to message(1 to 4000, 4 to message(4 to "elsewhere"))),
            16 to message(1 to 4007, 2 to message(1 to 4007, 2 to "ouro-brain",
                4 to message(1 to offset, 2 to -1L, 4 to "\$s12PoopalzPages5BrainV5replyyF", 5 to 12, 6 to "/data/app/~~x==/com.app-y==/base.apk!libDoor.so", 8 to "9f2c41d0"),
                4 to message(1 to 16, 6 to "[anon:dalvik-jit-code-cache]"),
                4 to message(1 to 0x4141_4141_4141_4141L, 6 to "<unknown>"),
                4 to message(1 to -1L, 6 to "<unknown>"))),
            18 to message(1 to "main", 2 to message(6 to "Mum says hi")),
        )
        box.keep(CrashReading.ofTombstone(tombstone), 0)
        val report = sent().single()
        assertEquals("SIGTRAP" to 5L, report["exceptionType"] to report["signal"])
        assertEquals(
            listOf(
                mapOf("function" to "\$s12PoopalzPages5BrainV5replyyF", "file" to "libDoor.so", "offset" to offset, "buildId" to "9f2c41d0"),
                mapOf("file" to "_anon_dalvik-jit-code-cache_", "offset" to 16L),
                mapOf("file" to "_unknown_"),
                mapOf("file" to "_unknown_"),
            ),
            report["frames"],
        )
        assertFalse("Mum" in "$report")
    }

    @Test fun `a freeze is the main thread's steps`() {
        val trace = """
            ----- pid 4000 at 2027-01-02 09:00:00 -----
            Cmd line: com.app

            "Signal Catcher" daemon prio=10 tid=2 Runnable
              at com.app.Elsewhere.run(Elsewhere.kt:1)

            "main" prio=5 tid=1 Blocked
              | group="main" sCount=1 ucsCount=0 flags=1 obj=0x71 self=0x72
              native: #00 pc 000000000004f0c8  /apex/com.android.runtime/lib64/bionic/libc.so (syscall+28) (BuildId: 4e07915368c859b1910c68c84a8de75f)
              native: #01 pc 00000000000a1b2c  /data/app/x/lib/arm64/libDoor.so (???)
              native: #02 pc 0000000000000010  /data/app/x/base.apk (offset 1c000) (door_open+12) (BuildId: 9f2c)
              at com.app.Log.save(Log.kt:42)
              - waiting to lock <0x0d> (a java.lang.Object) held by thread 12
              at java.lang.Object.wait(Native method)

            "after" prio=5 tid=3 Waiting
              at com.app.Elsewhere.run(Elsewhere.kt:2)
        """.trimIndent()
        box.keep(CrashReading.ofFreeze(trace.byteInputStream()), 0)
        val report = sent().single()
        assertEquals("hang", report["kind"])
        assertEquals(
            listOf(
                mapOf("function" to "syscall", "file" to "libc.so", "offset" to 0x4f0c8L, "buildId" to "4e07915368c859b1910c68c84a8de75f"),
                mapOf("function" to "???", "file" to "libDoor.so", "offset" to 0xa1b2cL),
                mapOf("function" to "door_open", "file" to "base.apk", "offset" to 16L, "buildId" to "9f2c"),
                mapOf("function" to "com.app.Log.save", "file" to "Log.kt", "line" to 42L),
                mapOf("function" to "java.lang.Object.wait"),
            ),
            report["frames"],
        )
    }

    @Test fun `with reports off nothing is kept or sent, and what waited is gone for good`() {
        box.keep(crash("before"), 0)
        off = true
        box.keep(crash("while off"), 1)
        assertEquals(emptyList<Json>(), sent())
        off = false
        assertEquals(emptyList<Json>(), sent())
        assertEquals(emptyList<String>(), folder.root.list()!!.toList())
    }

    @Test fun `reports turned off while one is being sent keep the next one here`() {
        repeat(2) { box.keep(crash("number $it"), it.toLong()) }
        var posts = 0
        box.send { posts++; off = true; null }
        assertEquals(1, posts)
        assertEquals(0, box.waiting().size)
    }

    @Test fun `turning reports off deletes what waits, even when they're on again before the app next opens`() {
        box.keep(crash(), 0)
        off = true
        box.emptyIfOff()
        off = false
        assertEquals(emptyList<Json>(), sent())
    }

    @Test fun `a report another process has sent is passed over`() {
        repeat(3) { box.keep(crash("number $it"), it.toLong()) }
        val posts = ArrayList<String>()
        box.send { posts += it.decodeToString(); if (posts.size == 1) box.waiting()[1].delete(); 202 }
        assertEquals(2, posts.size)
        assertEquals(0, box.waiting().size)
    }

    @Test fun `a report waits for a server that can't take it now, and no longer for one that won't`() {
        repeat(2) { box.keep(crash("number $it"), it.toLong()) }
        for (later in listOf(null, 408, 429, 503)) assertEquals("$later", listOf("number 0"), functions(sent(later)))
        assertEquals(listOf("number 0", "number 1"), functions(sent(400)))
        assertEquals(emptyList<Json>(), sent())
    }

    @Test fun `the newest fifty wait, each once`() {
        repeat(55) { box.keep(crash("number $it"), it.toLong(), "report-$it") }
        box.keep(crash("number 54"), 54, "report-54")
        assertEquals((5..54).map { "number $it" }, functions(sent()))
    }

    @Test fun `a report of long names is cut to what a server takes`() {
        box.keep(Crash(List(200) { CrashFrame("a# b: c://d\n".repeat(60), "/x/" + "y".repeat(300)) }.take(64), "x y".repeat(200)), 0)
        box.send { bytes ->
            val text = bytes.decodeToString()
            val frames = HostMessages.obj(ComposedJson.parse(text))!!["frames"] as List<*>
            assertTrue(text.length in 15_000..16_384)
            assertTrue(frames.all { f -> (HostMessages.obj(f)!!["function"] as String).let { it.length == 300 && Regex("[/#\n]|: ") !in it } })
            202
        }
    }
}
