package bot.ouro.ui.app

import java.security.SecureRandom
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Sends one request. [stopWith] is given what ends it early, from another thread. */
internal fun interface Requests {
    fun send(input: Json, stopWith: (() -> Unit) -> Unit): Json
}

/** One of an app's own jobs. It counts [asking] up while it waits for the person, and down again after. */
internal fun interface AppJob {
    suspend fun run(input: Any?, asking: MutableStateFlow<Int>): Any?
}

/**
 * Does the jobs a brain asks for, each inside its own time limit. Only the host's loop calls [start], [cancel] and [ended].
 *
 * Jobs on the same file, setting or key run one after another in the order they were asked for, so the last save wins and
 * a read sees the save before it. A job's time runs from its own turn.
 */
internal class HostJobs(
    private val scope: CoroutineScope,
    private val work: CoroutineDispatcher,
    private val store: HostStore,
    private val requests: Requests,
    private val action: (suspend (name: String, input: Any?, origin: String?) -> Any?)?,
    private val appJobs: Map<String, AppJob>,
    limits: Map<String, Long>,
    private val problem: (what: String, cause: Throwable?) -> Unit,
    private val result: (id: String, generation: Int, answer: Json) -> Unit,
    private val timeout: (id: String, generation: Int) -> Unit,
) {
    private class Running(val save: Save, val origin: String?) {
        var work: Job? = null

        /** How many questions to the person are open. The job's time stands still for those. */
        val asking = MutableStateFlow(0)

        /** The store is done with this job: it ended, or it was stopped and so can't change anything. */
        val over = CompletableDeferred<Unit>()

        @Volatile var stopWith: (() -> Unit)? = null
    }

    private val limits = LIMITS + limits
    private val running = HashMap<Pair<Int, String>, Running>()

    /** What the next job on each file, setting or key waits for. */
    private val turns = HashMap<Any, List<CompletableDeferred<Unit>>>()

    /** What a brain may ask of this app. */
    val capabilities: List<String> = (LIMITS.keys - (if (action == null) setOf("action") else emptySet())).toList() + appJobs.keys

    /** [origin] is how the person's press that asked for this arrived, or null when it was no press. */
    fun start(job: Json, generation: Int, origin: String? = null) {
        val id = job["id"] as String
        val kind = job["kind"] as String
        val turn = turnOf(kind, job["input"])
        val item = Running(Save(), origin)
        val before = turn?.let { turns[it] }.orEmpty().filter { !it.isCompleted }
        running[generation to id] = item
        val work = scope.launch(work) {
            before.forEach { it.await() }
            val timer = launch {
                workFor(limits[kind] ?: APP_JOB_LIMIT, item)
                timeout(id, generation)
            }
            val answer = answerTo(kind, job["input"], item)
            timer.cancel()
            // Answered before the next one on this file starts, so the brain hears them in order too.
            if (isActive) result(id, generation, answer)
            item.over.complete(Unit)
        }
        item.work = work
        if (turn != null) turns[turn] = before + item.over
    }

    /** Stops a job. When this returns, a save has either landed or never will. */
    fun cancel(id: String, generation: Int) {
        val item = running[generation to id] ?: return
        store.stop(item.save)
        item.work?.cancel()
        item.over.complete(Unit)
        // Closing a connection can take a while, and the host's loop has other things to do.
        item.stopWith?.let { stop -> work.dispatch(EmptyCoroutineContext) { runCatching(stop) } }
        ended(id, generation)
    }

    /** Lets go of a job that is over. */
    fun ended(id: String, generation: Int) {
        running.remove(generation to id)
        turns.values.removeAll { jobs -> jobs.all { it.isCompleted } }
    }

    fun stopAll() { for ((generation, id) in running.keys.toList()) cancel(id, generation) }

    /** Ends once [item] has worked this long, not counting while it asks the person something. */
    private suspend fun workFor(milliseconds: Long, item: Running) {
        var left = milliseconds
        while (left > 0) {
            item.asking.first { it == 0 }
            val from = System.nanoTime()
            withTimeoutOrNull(left) { item.asking.first { it > 0 } } ?: return
            left -= (System.nanoTime() - from) / 1_000_000
        }
    }

    private suspend fun answerTo(kind: String, input: Any?, item: Running): Json = try {
        mapOf("ok" to true, "value" to run(kind, input, item))
    } catch (failure: CancellationException) {
        mapOf("ok" to false, "error" to "cancelled")
    } catch (failure: Throwable) {
        // Running out of memory over one large file is that job's failure too: what it held is let go of here.
        if (failure is VirtualMachineError && failure !is OutOfMemoryError) throw failure
        if (failure !is JobFailed) problem("$kind: $failure", failure)
        val reason = when {
            failure is JobFailed -> failure.reason
            kind in appJobs -> "refused"
            else -> HostStore.reasonFor(failure, reading = kind.endsWith("-read"))
        }
        mapOf("ok" to false, "error" to reason)
    }

    private suspend fun run(kind: String, input: Any?, item: Running): Any? {
        appJobs[kind]?.let { return it.run(input, item.asking) }
        val fields = HostMessages.obj(input).orEmpty()
        fun text(name: String) = fields[name] as String
        fun bytes() = Base64.decode(text("bytes"))
        return when (kind) {
            "request" -> requests.send(fields) { stop ->
                item.stopWith = stop
                if (item.over.isCompleted) stop()
            }
            "file-read" -> Base64.encode(store.readFile(text("path")))
            "file-write" -> nothing { store.writeFile(text("path"), bytes(), item.save) }
            "file-delete" -> nothing { store.deleteFile(text("path"), item.save) }
            "setting-read" -> store.readSetting(text("key"))
            "setting-write" -> nothing { store.writeSetting(text("key"), fields["value"], item.save) }
            "key-read" -> Base64.encode(store.readKey(text("key")))
            "key-write" -> nothing { store.writeKey(text("key"), bytes(), item.save) }
            "random" -> {
                val count = HostMessages.whole(fields["count"])!!
                if (count > MOST_RANDOM_BYTES) throw JobFailed("refused")
                Base64.encode(ByteArray(count.toInt()).also { SecureRandom().nextBytes(it) })
            }
            "action" -> (action ?: throw JobFailed("unsupported"))(text("name"), fields["input"], item.origin)
            else -> throw JobFailed("unsupported")
        }
    }

    private inline fun nothing(save: () -> Unit): Any? { save(); return null }

    private fun turnOf(kind: String, input: Any?): Any? {
        val fields = HostMessages.obj(input) ?: return null
        return when {
            kind.startsWith("file-") -> "file" to fields["path"]
            kind.startsWith("setting-") -> "setting" to fields["key"]
            kind.startsWith("key-") -> "key" to fields["key"]
            else -> null
        }
    }

    companion object {
        /** In milliseconds. The web kit's numbers, so an app sees the same limits on both. */
        val LIMITS = linkedMapOf(
            "request" to 30_000L,
            "file-read" to 10_000L,
            "file-write" to 30_000L,
            "file-delete" to 10_000L,
            "setting-read" to 10_000L,
            "setting-write" to 10_000L,
            "key-read" to 10_000L,
            "key-write" to 10_000L,
            "random" to 10_000L,
            "action" to 30_000L,
        )
        private const val APP_JOB_LIMIT = 30_000L
        private const val MOST_RANDOM_BYTES = 1_048_576L
    }
}
