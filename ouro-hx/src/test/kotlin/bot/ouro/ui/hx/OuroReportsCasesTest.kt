// Core's shared cases for action reports (vendor/core/action-reports.cases.json), replayed on OuroReports with the clock
// held. One test per case; each prints `piece action-reports/<case id>: pass`, `FAIL` or `missing`, which CI's build job shows.
package bot.ouro.ui.hx

import android.app.Application
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import bot.ouro.ui.hx.composed.ComposedJson
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.math.roundToLong

private fun cases() = ((ComposedJson.parse(File("../vendor/core/action-reports.cases.json").readText()) as Map<*, *>)["cases"] as List<*>).map { it as Map<*, *> }

private fun Map<*, *>.map(key: String) = this[key] as Map<*, *>

private fun steps(case: Map<*, *>) = (case.map("with")["steps"] as List<*>).map { it as Map<*, *> }

@RunWith(ParameterizedRobolectricTestRunner::class)
class OuroReportsCasesTest(private val id: String) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun ids(): List<Array<Any>> = cases().map { arrayOf(it["id"] as String) }
    }

    @Test
    fun the_report_is_what_the_case_says() {
        val case = cases().single { it["id"] == id }
        if (statesNeeded(case).any { it !in ReportReplay.OUTCOMES }) {
            println("piece action-reports/$id: missing")
            assumeTrue("this kit has no outcome type with that state", false)
        }
        val got = runCatching { observed(case) }
        val right = got.getOrNull() == case["expect"] && got.isSuccess
        val why = got.fold({ "${ComposedJson.stringify(it)} where the case says ${ComposedJson.stringify(case["expect"])}" }, { it.toString() })
        println("piece action-reports/$id: " + if (right) "pass" else "FAIL: $why")
        if (!right) throw AssertionError("${case["why"]}: $why", got.exceptionOrNull())
    }

    private fun statesNeeded(case: Map<*, *>): List<Any?> = when (case["do"]) {
        "state" -> listOf(case.map("with")["state"])
        "replay" -> steps(case).mapNotNull { (it["ends"] as? Map<*, *>)?.get("state") }
        else -> emptyList()
    }

    private fun observed(case: Map<*, *>): Any? = when (val what = case["do"]) {
        "name" -> name(case.map("with")["name"] as String)
        "state" -> heardBy(mapOf("do" to "run", "name" to "recipe-save", "takes" to 0L, "ends" to case["with"])).singleOrNull()?.get("outcome")
        "replay" -> ReportReplay().of(steps(case))
        else -> error("a case that does \"$what\" isn't replayed here yet")
    }

    /** An action's name is an enum constant here, so any other text can only be an experiment or a version. */
    private fun name(name: String): Any? {
        val tried = mapOf("experiment" to name, "version" to name)
        val report = heardBy(mapOf("do" to "start", "as" to "save", "name" to "recipe-save", "tried" to tried), mapOf("do" to "finish", "as" to "save", "outcome" to "worked")).single()
        assertEquals("the experiment and the version follow one rule", report["experiment"], report["version"])
        return report["version"]
    }

    private fun heardBy(vararg steps: Map<*, *>): List<Map<*, *>> {
        val observed = ReportReplay().of(listOf(mapOf("do" to "plug", "as" to "a")) + steps)
        return (observed.map("heard")["a"] as List<*>).map { it as Map<*, *> }
    }
}

/** Nothing leaves an app that plugged nothing in: the shared case, while watching what Android can send and store. */
@RunWith(RobolectricTestRunner::class)
class OuroReportsLeaveNothingTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun nothing_is_sent_or_stored_when_nothing_is_plugged_in() {
        val case = cases().single { it["id"] == "nothing-plugged-in" }
        assertEquals(emptySet<String>(), leaving { assertEquals(case["expect"], ReportReplay().of(steps(case))) })
    }

    /** Without this, a watch that sees nothing would pass the test above. */
    @Test
    fun the_watch_sees_each_way_out() {
        assertEquals(setOf("network"), leaving { thread { runCatching { URI("http://127.0.0.1:1/").toURL().openStream() } } })
        assertEquals(setOf("network"), leaving { thread { runCatching { Socket("127.0.0.1", 1).close() } } })
        assertEquals(setOf("broadcast"), leaving { app.sendBroadcast(Intent("report")) })
        assertEquals(setOf("service"), leaving { app.startService(Intent().setClassName(app, "Reports")) })
        assertEquals(setOf("file"), leaving { app.getSharedPreferences("reports", Context.MODE_PRIVATE).edit().putInt("saved", 1).apply() })
        assertEquals(setOf("file"), leaving { File(app.cacheDir, "reports").writeText("saved") })
        assertEquals(setOf("log"), leaving { Log.i("Reports", "saved") })
    }

    /** The ways something left the app while [act] ran: connections, messages to other parts of the phone, files and the log. */
    private fun leaving(act: () -> Unit): Set<String> {
        val asked = CopyOnWriteArrayList<URI>()
        val before = ProxySelector.getDefault()
        // Java asks this before it opens a connection, whether for a web address or a plain socket.
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> = listOf(Proxy.NO_PROXY).also { asked += uri }
            override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) = Unit
        })
        try {
            val messages = shadowOf(app)
            val broadcasts = messages.broadcastIntents.size
            val services = messages.allStartedServices.size
            val files = files()
            val logs = ShadowLog.getLogs().size
            val threads = Thread.getAllStackTraces().keys
            act()
            // Android lets nobody use the network on the main thread, so a sender would start another.
            for (started in Thread.getAllStackTraces().keys - threads) started.join(500)
            // Preferences reach their file later, unless something waits for them.
            ReflectionHelpers.callStaticMethod<Any?>(Class.forName("android.app.QueuedWork"), "waitToFinish")
            return buildSet {
                if (asked.isNotEmpty()) add("network")
                if (messages.broadcastIntents.size > broadcasts) add("broadcast")
                if (messages.allStartedServices.size > services) add("service")
                if (files() != files) add("file")
                if (ShadowLog.getLogs().size > logs) add("log")
            }
        } finally {
            ProxySelector.setDefault(before)
        }
    }

    private fun files() = app.dataDir.walk().filter { it.isFile }.associate { it.path to it.readText() }
}

/** One replay of a case's steps on [OuroReports], from nothing plugged in. */
private class ReportReplay {
    companion object {
        /**
         * An Ouro Action's outcome in each state this kit has a type for, by the state's name. There is no such type here
         * yet, so a case that needs a state prints `missing`. Whoever adds the type fills this in, and those cases run.
         */
        val OUTCOMES: Map<String, Any> = emptyMap()
    }

    private enum class Did(val wire: String) { RecipeSave("recipe-save"), RecipeShare("recipe-share") }

    private val heard = mutableMapOf<String, MutableList<Any?>>()
    private val gaveBack = mutableListOf<String>()
    private val plugged = mutableMapOf<String, () -> Unit>()
    private val started = mutableMapOf<String, (OuroActionOutcome) -> Unit>()

    fun of(steps: List<Map<*, *>>): Map<String, Any?> {
        try {
            runTest { for (step in steps) take(step) }
        } finally {
            plugged.values.forEach { it() }
        }
        return mapOf("heard" to heard, "gaveBack" to gaveBack)
    }

    private suspend fun take(step: Map<*, *>) {
        val name = step["as"] as? String ?: ""
        when (val what = step["do"]) {
            "plug" -> plugged[name] = if (step["fails"] == true) OuroReports.onActionReport { throw IOException("broken") } else {
                val reports = heard.getOrPut(name) { mutableListOf() }
                OuroReports.onActionReport { reports += ComposedJson.parse(it.toJson().toString()) }
            }
            "unplug" -> plugged.remove(name)!!()
            "wait" -> pass(step["ms"])
            "start" -> started[name] = OuroReports.startActionReport(did(step), tried(step))
            "finish" -> started.getValue(name)(OuroActionOutcome.entries.single { it.wire == step["outcome"] })
            "run" -> gaveBack += run(step)
            else -> error("a step that does \"$what\" isn't replayed here yet")
        }
    }

    private fun did(step: Map<*, *>) = Did.entries.single { it.wire == step["name"] }

    private fun tried(step: Map<*, *>) = (step["tried"] as? Map<*, *>)?.let { OuroActionTry(it["experiment"] as String, it["version"] as String) }

    private fun pass(ms: Any?) = ShadowSystemClock.advanceBy(Duration.ofNanos(((ms as Number).toDouble() * 1_000_000).roundToLong()))

    /** Runs the step in a coroutine of its own, so stopping it stops nothing else, and says what the app got back. */
    private suspend fun run(step: Map<*, *>): String {
        val ends = step["ends"]
        val result: Any = if (ends is Map<*, *>) OUTCOMES.getValue(ends["state"] as String) else if (ends == "says-no") false else Any()
        var error: Throwable? = null
        var gave = "changed"
        coroutineScope {
            launch {
                gave = try {
                    val answer = OuroReports.reportAction(did(step), tried(step)) {
                        pass(step["takes"])
                        try {
                            end(ends)
                        } catch (thrown: Throwable) {
                            error = thrown
                            throw thrown
                        }
                        result
                    }.answer
                    if (answer === result) "result" else "changed"
                } catch (thrown: Throwable) {
                    if (thrown === error) "error" else "changed"
                }
            }
        }
        return gave
    }

    private suspend fun end(ends: Any?) {
        when (ends) {
            "returns", "says-no", is Map<*, *> -> Unit
            "throws" -> throw IOException("no")
            "times-out" -> withTimeout(1) { awaitCancellation() }
            "stopped" -> currentCoroutineContext().run { cancel(); ensureActive() }
            else -> error("a function that ends in \"$ends\" isn't replayed here yet")
        }
    }
}
