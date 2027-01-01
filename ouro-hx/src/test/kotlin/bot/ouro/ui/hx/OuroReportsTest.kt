package bot.ouro.ui.hx

import android.os.OperationCanceledException
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.io.IOException
import java.time.Duration

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class OuroReportsTest {
    private enum class Did { RecipeSave, RECIPE_SAVE, add_recipe, Code123 }

    private class Broke(cause: Throwable? = null) : Exception(cause)

    private val heard = mutableListOf<OuroActionReport>()
    private val unplug = OuroReports.onActionReport { heard += it }
    private val outcomes get() = heard.map { it.outcome.wire }

    @After
    fun unplugged() = unplug()

    @Test
    fun nothing_leaves_an_app_that_plugged_nothing_in() = runTest {
        val underway = OuroReports.startActionReport(Did.RecipeSave)
        unplug()
        underway(OuroActionOutcome.Worked)
        assertEquals(1, OuroReports.reportAction(Did.RecipeSave) { 1 }.answer)
        assertTrue(heard.isEmpty())
    }

    @Test
    fun a_report_is_the_shared_shape_and_nothing_else() = runTest {
        OuroReports.reportAction(Did.RecipeSave, OuroActionTry("save-words", "short")) { SystemClock.sleep(412) }
        OuroReports.reportAction(Did.RecipeSave) {}
        assertEquals(
            mapOf("action" to "recipe-save", "outcome" to "worked", "ms" to 412L, "experiment" to "save-words", "version" to "short"),
            fields(heard[0]),
        )
        assertEquals(mapOf("action" to "recipe-save", "outcome" to "worked", "ms" to 0L), fields(heard[1]))
    }

    /** A clock that only counts whole milliseconds drops what is over at both ends, and reports 12 for the first. */
    @Test
    fun the_time_is_rounded_to_the_nearest_millisecond() {
        for (micros in listOf(12_600L, 12_400L)) {
            val finish = OuroReports.startActionReport(Did.RecipeSave)
            ShadowSystemClock.advanceBy(Duration.ofNanos(micros * 1_000))
            finish(OuroActionOutcome.Worked)
        }
        assertEquals(listOf(13L, 12L), heard.map { it.ms })
    }

    private fun fields(report: OuroActionReport) = report.toJson().let { json -> json.keys().asSequence().associateWith { json.get(it) } }

    @Test
    fun it_hands_back_the_answer_and_says_how_it_ended() = runTest {
        assertEquals(7, OuroReports.reportAction(Did.RecipeSave) { yield(); 7 }.answer)
        assertEquals(false, OuroReports.reportAction(Did.RecipeSave) { false }.answer)
        assertNull(OuroReports.reportAction(Did.RecipeSave) { null }.answer)
        val status = OuroReports.reportAction(Did.RecipeSave, worked = { it == 200 }) { 404 }.answer
        assertEquals(404, status)
        assertEquals(7, OuroReports.reportAction(Did.RecipeSave, worked = { throw Broke() }) { 7 }.answer)
        assertNull(OuroReports.reportAction(Did.RecipeSave, worked = { true }) { null }.answer)
        assertTrue(OuroReports.reportAction(Did.RecipeSave) { runCatching { 7 } }.answer.isSuccess)
        assertTrue(OuroReports.reportAction(Did.RecipeSave) { runCatching { throw Broke() } }.answer.isFailure)
        assertEquals(listOf("worked", "failed", "failed", "failed", "failed", "worked", "worked", "failed"), outcomes)
    }

    /** Kotlin drops a bare answer on the last line of `launch { }`, and then every one of these counts as worked. */
    @Test
    fun an_answer_nobody_uses_still_counts() = runTest {
        suspend fun save(): Boolean { yield(); return false }
        launch { OuroReports.reportAction(Did.RecipeSave) { save() } }.join()
        launch { OuroReports.reportAction(Did.RecipeSave, worked = { it == 200 }) { 404 } }.join()
        launch { OuroReports.reportAction(Did.RecipeSave) { runCatching { throw Broke() } } }.join()
        assertEquals(listOf("failed", "failed", "failed"), outcomes)
    }

    @Test
    fun a_coroutine_launched_inside_is_reported_when_it_ends() = runTest {
        launch { OuroReports.reportAction(Did.RecipeSave) { backgroundScope.launch { delay(50); SystemClock.sleep(50) } } }.join()
        assertTrue(heard.isEmpty())
        delay(60)
        assertEquals(50L, heard.single().ms)
        val stopped = OuroReports.reportAction(Did.RecipeSave) { launch { awaitCancellation() } }.answer
        runCurrent()
        stopped.cancel()
        stopped.join()
        OuroReports.reportAction(Did.RecipeSave) { async { false } }.answer.join()
        val apart = CoroutineScope(coroutineContext + SupervisorJob() + CoroutineExceptionHandler { _, _ -> })
        OuroReports.reportAction(Did.RecipeSave) { apart.launch { throw Broke() } }.answer.join()
        assertEquals(listOf("worked", "cancelled", "failed", "failed"), outcomes)
    }

    @Test
    fun a_no_inside_a_result_or_another_report_is_still_a_no() = runTest {
        OuroReports.reportAction(Did.RecipeSave) { runCatching { false } }
        OuroReports.reportAction(Did.RecipeSave) { Result.success(null) }
        OuroReports.reportAction(Did.RecipeSave) { Result.success("saved") }
        assertEquals(listOf("failed", "failed", "worked"), outcomes)
        heard.clear()
        OuroReports.reportAction(Did.RecipeSave) { OuroReports.reportAction(Did.RecipeSave) { false } }
        assertEquals(listOf("failed", "failed"), outcomes)
    }

    @Test
    fun it_throws_the_very_error_and_says_it_failed() = runTest {
        val broke = Broke()
        assertSame(broke, runCatching { OuroReports.reportAction(Did.RecipeSave) { throw broke } }.exceptionOrNull())
        assertEquals(listOf("failed"), outcomes)
    }

    @Test
    fun a_cancelled_coroutine_is_cancelled_and_stays_cancelled() = runTest {
        var wentOn = false
        val plain = launch {
            OuroReports.reportAction(Did.RecipeSave) { awaitCancellation() }
            wentOn = true
        }
        val wrapped = launch {
            runCatching { OuroReports.reportAction(Did.RecipeSave) { stoppedAs { throw IOException("Canceled") } } }
        }
        val answered = launch { OuroReports.reportAction(Did.RecipeSave) { stoppedAs { false } } }
        runCurrent()
        for (job in listOf(plain, wrapped, answered)) {
            job.cancel()
            job.join()
            assertTrue(job.isCancelled)
        }
        assertEquals(listOf("cancelled", "cancelled", "cancelled"), outcomes)
        assertEquals(false, wentOn)
    }

    /** What an app's own code can make of being cancelled. */
    private suspend fun <T> stoppedAs(answer: () -> T): T = try {
        awaitCancellation()
    } catch (_: CancellationException) {
        answer()
    }

    @Test
    fun what_worked_before_it_was_cancelled_worked() = runTest {
        launch {
            OuroReports.reportAction(Did.RecipeSave) { currentCoroutineContext().cancel() }
        }.join()
        assertEquals(listOf("worked"), outcomes)
    }

    @Test
    fun androids_own_cancellation_is_cancelled() = runTest {
        runCatching { OuroReports.reportAction(Did.RecipeSave) { throw Broke(OperationCanceledException()) } }
        assertEquals(listOf("cancelled"), outcomes)
    }

    @Test
    fun running_out_of_time_is_failed() = runTest {
        runCatching { OuroReports.reportAction(Did.RecipeSave) { withTimeout(50) { awaitCancellation() } } }
        OuroReports.reportAction(Did.RecipeSave) { withTimeoutOrNull(50) { awaitCancellation() } }
        withTimeoutOrNull(50) { OuroReports.reportAction(Did.RecipeSave) { awaitCancellation() } }
        withTimeoutOrNull(50) { OuroReports.reportAction(Did.RecipeSave) { stoppedAs { false } } }
        assertEquals(listOf("failed", "failed", "failed", "failed"), outcomes)
    }

    @Test
    fun only_the_first_finish_counts() {
        val finish = OuroReports.startActionReport(Did.RecipeSave)
        finish(OuroActionOutcome.Failed)
        finish(OuroActionOutcome.Worked)
        assertEquals(listOf("failed"), outcomes)
    }

    @Test
    fun a_plugged_in_function_that_fails_breaks_nothing_and_the_others_still_hear() = runTest {
        val unplugBroken = OuroReports.onActionReport { throw Broke() }
        val later = mutableListOf<OuroActionReport>()
        val unplugLater = OuroReports.onActionReport { later += it }
        try {
            assertEquals(7, OuroReports.reportAction(Did.RecipeSave) { 7 }.answer)
        } finally {
            unplugBroken()
            unplugLater()
        }
        assertEquals(heard, later)
        assertEquals(1, later.size)
    }

    @Test
    fun a_constant_reads_as_the_name_the_other_platforms_use() {
        for (did in Did.entries) OuroReports.startActionReport(did)(OuroActionOutcome.Worked)
        assertEquals(listOf("recipe-save", "recipe-save", "add_recipe", "other"), heard.map { it.action })
    }

    @Test
    fun a_name_that_is_not_from_code_is_reported_as_other() {
        val pass = listOf("recipe-save", "a", "step_2-of-10", "a".repeat(40))
        val other = listOf("a".repeat(41), "", "Recipe", "2-eggs", "-save", "save-", "save--now", "my recipe", "code-123", "caf\u00e9", "save\n")
        for (name in pass + other) OuroReports.startActionReport(Did.RecipeSave, OuroActionTry(name, name))(OuroActionOutcome.Worked)
        assertEquals(pass + other.map { "other" }, heard.map { it.version })
        assertEquals(pass + other.map { "other" }, heard.map { it.experiment })
    }
}
