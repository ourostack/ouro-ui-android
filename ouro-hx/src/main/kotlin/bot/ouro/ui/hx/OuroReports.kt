package bot.ouro.ui.hx

import android.os.OperationCanceledException
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** How an action ended. [Cancelled] is one that started and was then stopped, by the person or the app. */
enum class OuroActionOutcome(val wire: String) { Worked("worked"), Failed("failed"), Cancelled("cancelled") }

/**
 * One finished action: what it was, whether it worked and how long the person waited.
 *
 * @param action the name your code gave it, such as `recipe-save`.
 * @param ms whole milliseconds from the call to the result, including any time the device slept.
 * @param experiment what the app is trying, when it has more than one version. It comes with [version] or not at all.
 * @param version which version the person saw.
 */
data class OuroActionReport(
    val action: String,
    val outcome: OuroActionOutcome,
    val ms: Long,
    val experiment: String? = null,
    val version: String? = null,
) {
    /** The report in the shape web and Apple send. */
    fun toJson(): JSONObject = JSONObject().put("action", action).put("outcome", outcome.wire).put("ms", ms).apply {
        experiment?.let { put("experiment", it) }
        version?.let { put("version", it) }
    }
}

/** The version a person saw, when the app is trying more than one. Write both as short code names, such as `save-words`. */
data class OuroActionTry(val experiment: String, val version: String)

/**
 * What an action you reported returned, in [answer].
 *
 * It isn't the bare answer because of Kotlin: where nobody uses a value, as on the last line of `launch { }`, Kotlin
 * drops what a function like this returned before it gets here, and a save that answered `false` would count as worked.
 */
@JvmInline
value class OuroReported<out Answer>(val answer: Answer)

/**
 * Reports what somebody did, whether it worked and how long it took, to the one place your app plugs in. Web's
 * `onActionReport`, `reportAction` and `startActionReport`.
 *
 * An action's name is a constant of an enum in your app, so text a person typed can't be one. `RecipeSave` and
 * `RECIPE_SAVE` are both reported as `recipe-save`, and `add_recipe` as it is.
 */
object OuroReports {
    private class Sink(val hear: (OuroActionReport) -> Unit)

    private val sinks = CopyOnWriteArrayList<Sink>()

    /**
     * Plugs in the one place your app sends its reports, and returns a function that unplugs it. Until you call it, no
     * report goes anywhere: Ouro UI has no collector and names no service.
     *
     * Call it once where the app starts, after any consent you need. [hear] runs on the thread the action ended on, so
     * hand slow work to another. What it throws is logged and goes no further.
     */
    fun onActionReport(hear: (OuroActionReport) -> Unit): () -> Unit {
        val sink = Sink(hear)
        sinks += sink
        return { sinks -= sink }
    }

    /**
     * Runs an action and reports it. Your function's result is in `answer`, and its error is thrown on.
     *
     * - **Worked:** [run] returned.
     * - **Failed:** it threw, ran out of time, or returned `false`, `null` or a failed [Result]. Any `return` out of the
     *   function around it is failed too, because [run] never answered: write `return@reportAction` to answer early.
     * - **Cancelled:** its coroutine was cancelled before it worked.
     *
     * When your answer says no in another way, as a refused web response does, pass [worked].
     * When your answer is a [Job], the report waits for it to end. `launch` drops its block's `false`, so only an error
     * says it failed: call this inside the `launch`, or answer with `async`.
     * An error you catch inside [run] is hidden from the report: catch it around this call, or end the `catch` with `false`.
     *
     * Call it once the action really starts, after any check that turns a second press away. Use [startActionReport]
     * instead when the result arrives somewhere else in your code.
     */
    suspend inline fun <Answer> reportAction(
        name: Enum<*>,
        saw: OuroActionTry? = null,
        noinline worked: ((Answer) -> Boolean)? = null,
        run: () -> Answer,
    ): OuroReported<Answer> {
        val finish = startActionReport(name, saw)
        var ended = false
        val answer = try {
            run().also { ended = true }
        } catch (error: Throwable) {
            ended = true
            finish(outcomeOf(error, currentCoroutineContext()))
            throw error
        } finally {
            if (!ended) finish(OuroActionOutcome.Failed)
        }
        settle(answer, worked, currentCoroutineContext(), finish)
        return OuroReported(answer)
    }

    /**
     * Starts timing an action whose result arrives somewhere else in your code, and returns the function that finishes
     * it. Only the first finish counts, and an action that never finishes isn't reported.
     *
     * Call it in the press's own callback, before you launch a coroutine, so the time runs from the press.
     */
    fun startActionReport(name: Enum<*>, saw: OuroActionTry? = null): (OuroActionOutcome) -> Unit {
        val action = checked(wordsOf(name.name), "action")
        val experiment = saw?.let { checked(it.experiment, "experiment") }
        val version = saw?.let { checked(it.version, "version") }
        val from = SystemClock.elapsedRealtime()
        val finished = AtomicBoolean()
        return { outcome ->
            if (finished.compareAndSet(false, true)) {
                send(OuroActionReport(action, outcome, SystemClock.elapsedRealtime() - from, experiment, version))
            }
        }
    }

    @PublishedApi
    internal fun <Answer> settle(
        answer: Answer,
        worked: ((Answer) -> Boolean)?,
        context: CoroutineContext,
        finish: (OuroActionOutcome) -> Unit,
    ) = settleOn(answer, context, finish, worked?.let { { it(answer) } })

    /** Judges what [said] holds, after waiting for it when it is a [Job]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun settleOn(said: Any?, context: CoroutineContext, finish: (OuroActionOutcome) -> Unit, worked: (() -> Boolean)?) {
        when {
            said is OuroReported<*> -> settleOn(said.answer, context, finish, worked)
            said is Result<*> && said.isSuccess -> settleOn(said.getOrNull(), context, finish, worked)
            said is Job -> said.invokeOnCompletion { error ->
                // An ended job's own context would read as cancelled, however it ended.
                when {
                    error != null -> finish(outcomeOf(error, EmptyCoroutineContext))
                    said is Deferred<*> -> settleOn(said.getCompleted(), EmptyCoroutineContext, finish, worked)
                    else -> finish(outcomeIn(said, EmptyCoroutineContext, worked))
                }
            }
            else -> finish(outcomeIn(said, context, worked))
        }
    }

    private fun outcomeIn(said: Any?, context: CoroutineContext, worked: (() -> Boolean)?): OuroActionOutcome {
        val error = (said as? Result<*>)?.exceptionOrNull()
        val yes = try {
            if (worked != null) worked() else error == null && said != null && said != false
        } catch (thrown: Throwable) {
            Log.w(TAG, "Your worked function failed, so the action isn't reported as worked.", thrown)
            false
        }
        return if (yes) OuroActionOutcome.Worked else outcomeOf(error, context)
    }

    /**
     * How an action that didn't work ended. An app often wraps the error it got, or answers `false` for it, so the
     * errors underneath and what stopped the coroutine count too.
     */
    @PublishedApi
    internal fun outcomeOf(error: Throwable?, context: CoroutineContext): OuroActionOutcome {
        val stop = runCatching { context.ensureActive() }.exceptionOrNull()
        val errors = listOfNotNull(error, stop).flatMap { first -> generateSequence(first) { it.cause }.take(MAX_CAUSES) }
        return when {
            errors.any { it is TimeoutCancellationException } -> OuroActionOutcome.Failed
            errors.any { it is CancellationException || it is OperationCanceledException } -> OuroActionOutcome.Cancelled
            else -> OuroActionOutcome.Failed
        }
    }

    private fun send(report: OuroActionReport) {
        for (sink in sinks) {
            try {
                sink.hear(report)
            } catch (error: Throwable) {
                Log.w(TAG, "The function you gave onActionReport failed, so this report is lost. The action is unaffected.", error)
            }
        }
    }

    /** `RecipeSave` and `RECIPE_SAVE` as `recipe-save`. A constant already in lower case stays as it is. */
    private fun wordsOf(constant: String): String =
        if (constant.none { it in 'a'..'z' }) constant.replace('_', '-').lowercase()
        else constant.replace(HUMP, "-").lowercase()

    /** [value] if it is a short name from code, or else `other`, so nothing a person typed gets into a report. */
    private fun checked(value: String, what: String): String {
        if (NAME.matches(value)) return value
        Log.w(
            TAG,
            "The $what isn't a short code name (lower-case words joined by - or _, starting with a letter, up to 40 " +
                "characters, no three digits together), so it is reported as \"other\".",
        )
        return "other"
    }

    private const val TAG = "OuroReports"
    private const val MAX_CAUSES = 20
    private val HUMP = Regex("(?<=[a-z0-9])(?=[A-Z])")

    // Three digits together are more likely an id or a number a person typed.
    private val NAME = Regex("(?=.{1,40}$)(?!.*[0-9]{3})[a-z][a-z0-9]*(?:[-_][a-z0-9]+)*")
}
