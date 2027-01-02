package bot.ouro.ui.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContract
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import bot.ouro.ui.actions.OuroPressOrigin
import bot.ouro.ui.hx.OuroPictures
import bot.ouro.ui.hx.ScreenPartRenderer
import bot.ouro.ui.hx.composed.ComposedJson
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A preview: an app whose rules are shared code. It runs the [brain], gives it what happens, does its jobs and keeps its
 * store safe. [OuroAppScreen] shows it. Make one for each [store] in your `Application`.
 *
 * One store has one brain, however many screens, windows or [OuroApp]s name it; the first one's settings count until [close].
 *
 * @param store names the files, settings and keys this app keeps. An app with accounts gives each its own.
 * @param parts the parts only this app has, by name, such as `App.Wheel`.
 * @param jobs what the brain can ask for beyond core's jobs, by kind, such as `App.pick-photo`. One that can't be done
 * throws [OuroJobFailed]. Each has 30 seconds, not counting [OuroAppJobScope.ask].
 * @param actions runs a declared action the brain asks for, given its id, its input and how the person's press arrived;
 * that is null when no press asked for it.
 * @param onProblem is told each fault, from any thread.
 * @param crashReports tells your server when the app crashes or freezes, or its shared code stops. For a crash while the app
 * starts, make this [OuroApp] in your `Application`'s `onCreate`. Give it to one [OuroApp] of your app.
 */
class OuroApp(
    context: Context,
    store: String = "main",
    parts: Map<String, OuroAppPart> = emptyMap(),
    jobs: Map<String, suspend OuroAppJobScope.(input: Any?) -> Any?> = emptyMap(),
    actions: (suspend (id: String, input: Any?, origin: OuroPressOrigin?) -> Any?)? = null,
    onProblem: (OuroAppProblem) -> Unit = {},
    crashReports: OuroCrashReports? = null,
    brain: () -> OuroBrain,
) {
    internal class Setup(
        val parts: Map<String, OuroAppPart>,
        val jobs: Map<String, suspend OuroAppJobScope.(Any?) -> Any?>,
        val actions: (suspend (String, Any?, OuroPressOrigin?) -> Any?)?,
        val onProblem: (OuroAppProblem) -> Unit,
        val brain: () -> OuroBrain,
    ) {
        val rules = AppScreenRules(parts.mapValues { it.value.shape })
        val renderers = parts.mapValues { it.value.content }
    }

    init {
        val wrong = (parts.keys + jobs.keys).filterNot { it.startsWith("App.") && it.length > 4 }
        require(wrong.isEmpty()) { "${wrong.joinToString()}: an app's own parts and jobs are named App.… Fix: put App. in front." }
    }

    internal val setup = Setup(parts, jobs, actions, onProblem, brain)
    internal val host = StoreHost.of(context, store)

    init { crashReports?.let(host::report) }

    /**
     * Gives the brain something from outside the app's screen, such as a push notification's data, a press on a widget or
     * a sync that is due, whether or not the app is open. [value] is what JSON can hold.
     *
     * Ends with true once the brain has answered and, with the app in the back, the work that began is done as well.
     * Ends with false when it isn't known to be finished, and what is unfinished is kept for the next brain: when another
     * process of this app has the store, the store can't be opened, the brain stops, [close] is called first, or something
     * the brain asked for in its answer is left out or, with the app in the back, can't be saved. Throws when it can't be
     * kept, because the phone has no room, say. Cancelling it, as a `CoroutineWorker` does when Android stops it, loses
     * nothing that could be kept: what the brain hadn't answered is there for the next one.
     */
    suspend fun push(value: Any?): Boolean = host.running(setup).push(plain(value))

    /**
     * Ends the brain and lets go of the store, once its last saves have landed: when a person signs out, say. The next use
     * starts it again, and an [OuroAppScreen] still on screen is one, so take that away first.
     */
    suspend fun close() = host.close()

    companion object {
        /**
         * Leaves [value] for the brain from a process of this app that can't run one. Nothing starts: an open app gets it
         * at once, and any other when it next runs. In the app's own process, use [push].
         */
        suspend fun leaveErrand(context: Context, value: Any?, store: String = "main") = withContext(Dispatchers.IO) {
            StoreHost.openStore(context.applicationContext, store).append(InboxEntry(UUID.randomUUID().toString(), plain(value)), System.currentTimeMillis())
        }
    }
}

/** Something that went wrong, for an error report. [cause] is the shared code's or a job's own exception, when there is one. */
class OuroAppProblem(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Why a job wasn't done, by core's names. The brain hears [wire]. */
enum class OuroJobFailure(val wire: String) {
    Missing("missing"),
    Damaged("damaged"),

    /** It is there, and can't be read right now. */
    Locked("locked"),
    Offline("offline"),
    Refused("refused"),
    TimedOut("timed-out"),
    Cancelled("cancelled"),
    Unsupported("unsupported"),
}

/** Thrown by an app's own job, or its action, that can't be done. */
class OuroJobFailed(val reason: OuroJobFailure, cause: Throwable? = null) : Exception(reason.wire, cause)

/** What an app's own job can do besides its work. */
class OuroAppJobScope internal constructor(private val host: StoreHost, private val asking: MutableStateFlow<Int>) {
    /**
     * Asks the person with one of Android's own screens, such as `PickVisualMedia` or `RequestPermission`, and gives their
     * answer. The job's time stands still meanwhile, and a turned phone doesn't lose the answer. It is refused when the app
     * isn't on screen, and cancelled when the window it asked from closes.
     */
    suspend fun <I, O> ask(contract: ActivityResultContract<I, O>, input: I): O {
        asking.update { it + 1 }
        try {
            return withContext(Dispatchers.Main) { host.ask(contract, input) }
        } finally {
            asking.update { it - 1 }
        }
    }
}

/** A part only this app has: [shape] says what the brain may put in it, and [content] draws it. */
class OuroAppPart(
    /** The part as core writes one: `description`, `props`, and `events` if it has any. */
    val shape: Map<String, Any?>,
    val content: ScreenPartRenderer,
)

/** The one host of a store in this process. */
internal class StoreHost private constructor(private val context: Context, private val store: String) {
    private val current = MutableStateFlow<HostRuntime?>(null)
    val runtime: StateFlow<HostRuntime?> = current

    /** The newest fault, which debug builds show. */
    val problem = MutableStateFlow<OuroAppProblem?>(null)
    val showsProblems = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0

    /** Starts what a screen begins and doesn't wait for. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The windows a job can ask the person from, by an id that a turned phone keeps. One that will be back has no activity meanwhile. */
    private val open = MutableStateFlow<Map<String, ComponentActivity?>>(emptyMap())
    private var ending: Deferred<Unit>? = null

    // Only the main thread changes these.
    @Volatile private var windows = 0
    private var newest: String? = null

    /** The pictures in this store's files, kept while the process lives, so that a screen drawn again has them at once. */
    val pictures = lazy { openStore(context, store) }.let { files -> OuroPictures { files.value.pictureAt(it) } }
    private val watch = FileWatch { path, saved ->
        when {
            path == null -> pictures.forget()
            saved -> pictures.saved(path)
            else -> pictures.deleted(path)
        }
    }
    private val main = Handler(Looper.getMainLooper())
    private val left = Runnable { if (windows == 0) current.value?.background() }

    @Synchronized
    fun running(setup: OuroApp.Setup): HostRuntime = current.value ?: make(setup).also {
        current.value = it
        if (windows > 0) it.foreground()
    }

    /** For a screen that is still up after [close]. */
    fun startAgain(setup: OuroApp.Setup) { if (windows > 0) running(setup) }

    suspend fun close() {
        val stopped = synchronized(this) {
            current.value?.let {
                it.close()
                ending = it.stopped
                current.value = null
                problem.value = null
            }
            ending
        }
        stopped?.await()
    }

    fun windowStarted(setup: OuroApp.Setup, id: String, from: ComponentActivity) {
        main.removeCallbacks(left)
        windows++
        newest = id
        open.update { it + (id to from) }
        running(setup).foreground()
    }

    /** A phone being turned stops one window just before it starts the next, which isn't leaving. */
    fun windowStopped() {
        windows--
        main.removeCallbacks(left)
        if (windows == 0) main.postDelayed(left, TURNING_MS)
    }

    fun windowGone(id: String, comesBack: Boolean) = open.update { if (comesBack) it + (id to null) else it - id }

    /** The window to ask the person from. */
    private fun front(): String {
        val inFront = open.value.filterValues { it?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true }.keys
        return newest?.takeIf { it in inFront } ?: inFront.lastOrNull() ?: throw OuroJobFailed(OuroJobFailure.Refused)
    }

    /** Called on the main thread. */
    suspend fun <I, O> ask(contract: ActivityResultContract<I, O>, input: I, from: String = front()): O {
        val key = "bot.ouro.ui.app.${UUID.randomUUID()}"
        val answer = CompletableDeferred<O>()
        var asked = false
        // Android keeps an open question by its key, so the screen a turned phone makes can take the answer.
        return coroutineScope {
            val listening = launch {
                open.map { if (from in it) Window(it[from]) else null }.distinctUntilChanged().collectLatest { window ->
                    if (window == null) answer.completeExceptionally(OuroJobFailed(OuroJobFailure.Cancelled))
                    val on = window?.activity ?: return@collectLatest
                    val launcher = on.activityResultRegistry.register(key, contract) { answer.complete(it) }
                    try {
                        if (!asked) {
                            asked = true
                            launcher.launch(input)
                        }
                        awaitCancellation()
                    } finally {
                        launcher.unregister()
                    }
                }
            }
            answer.await().also { listening.cancel() }
        }
    }

    /**
     * Opens one of the system's pages over the app, and ends once it has gone. Android says nothing of what the person did
     * there: it gives the same empty answer for a page they closed and for one they sent from. Called on the main thread.
     */
    private suspend fun show(page: Intent) {
        val from = front()
        val wasGone = try {
            coroutineScope {
                val answer = async { ask(SystemPage(main), page, from) }
                // Android keeps the answer until the window that asked is back. The person can be in another of this app's by then.
                val elsewhere = launch {
                    while (!isInFrontWithout(from)) delay(250)
                    answer.cancel()
                }
                try {
                    answer.await()
                } catch (_: CancellationException) {
                    ensureActive()
                    true
                } finally {
                    elsewhere.cancel()
                }
            }
        } catch (_: ActivityNotFoundException) {
            throw JobFailed("unsupported")
        } catch (failure: OuroJobFailed) {
            // The window that asked was closed. The person may have sent it before that.
            if (failure.reason != OuroJobFailure.Cancelled) throw failure
            true
        }
        if (wasGone) return
        // An app that opens in a task of its own is answered for at once, while its page is still to come.
        withTimeoutOrNull(OPENING_MS) { while (isInFront()) delay(50) }
        while (open.value.isNotEmpty() && !isInFront()) delay(250)
    }

    /** Whether the person is in a window of this app while [asker] is out of sight. Beside it, its page could still be up. */
    private fun isInFrontWithout(asker: String) =
        open.value[asker]?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != true && isInFront()

    private fun isInFront() = open.value.values.any { it?.lifecycle?.currentState == Lifecycle.State.RESUMED }

    /** Gives back whether the window that asked had left the front before its answer came. */
    private class SystemPage(private val main: Handler) : ActivityResultContract<Intent, Boolean>() {
        private var wasGone = false

        override fun createIntent(context: Context, input: Intent): Intent {
            (context as LifecycleOwner).lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onPause(owner: LifecycleOwner) {
                    owner.lifecycle.removeObserver(this)
                    // Android also pauses a window for as long as it hands it an early answer. That one is over before this runs.
                    main.post { wasGone = true }
                }
            })
            return input
        }

        override fun parseResult(resultCode: Int, intent: Intent?) = wasGone
    }

    private fun sends(page: (Json) -> Intent) = AppJob { input, asking ->
        asking.update { it + 1 }
        try {
            named { withContext(Dispatchers.Main) { show(page(HostMessages.obj(input)!!)) } }
        } finally {
            asking.update { it - 1 }
        }
        "unknown"
    }

    private data class Window(val activity: ComponentActivity?)

    private fun make(setup: OuroApp.Setup): HostRuntime {
        val files = openStore(context, store, watch)
        val jobs = setup.jobs.mapValues { (_, run) ->
            AppJob { input, asking -> named { plain(OuroAppJobScope(this, asking).run(input)) } }
        } + mapOf("share" to sends(SendPages::share), "compose" to sends(SendPages::compose))
        val action = setup.actions?.let { run ->
            val act: suspend (String, Any?, String?) -> Any? = { id, input, origin -> named { plain(run(id, input, OuroPressOrigin.of(origin))) } }
            act
        }
        return HostRuntime(
            files, AndroidDevice(context), setup.brain, setup.rules, Dispatchers.IO,
            problem = { what, cause -> tell(setup, what, cause) },
            after = ending,
        ) { host, scope ->
            HostJobs(scope, Dispatchers.IO, files, HttpRequests(), action, jobs, emptyMap(), host::tell, host::jobResult, host::jobTimeout)
        }
    }

    /** Sends what earlier crashes left, and listens for the next one. */
    fun report(crashes: OuroCrashReports) {
        val watch = CrashWatch.start(context, crashes) { openStore(context, store) } ?: return
        scope.launch(Dispatchers.IO) { watch.sendWaiting() }
    }

    private fun tell(setup: OuroApp.Setup, what: String, cause: Throwable?) {
        val found = OuroAppProblem(what, cause)
        Log.w("OuroApp", what, cause)
        if (showsProblems) problem.value = found
        if (cause != null) CrashWatch.current?.handled(cause)
        setup.onProblem(found)
    }

    private inline fun named(run: () -> Any?): Any? = try {
        run()
    } catch (failure: OuroJobFailed) {
        throw JobFailed(failure.reason.wire, failure)
    }

    companion object {
        private const val TURNING_MS = 700L

        /** Longer than another app takes to come over this one. */
        private const val OPENING_MS = 2_000L
        private val hosts = HashMap<String, StoreHost>()

        fun of(context: Context, store: String): StoreHost = synchronized(hosts) {
            hosts.getOrPut(store) { StoreHost(context.applicationContext, store) }
        }

        fun openStore(app: Context, store: String, watch: FileWatch? = null): HostStore {
            require(store.isNotBlank()) { "A store needs a name. Fix: leave it out, or give the account's id." }
            val name = URLEncoder.encode(store, "UTF-8")
            val folder = "ouro-app/s-$name"
            val installed = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            return HostStore(File(app.filesDir, folder), File(app.noBackupFilesDir, folder), KeystoreVault(name), "$installed", ::syncFolder, watch)
        }
    }
}

/** [value] as JSON holds it, so a brain hears the same whichever way it comes. */
internal fun plain(value: Any?): Any? = ComposedJson.parse(ComposedJson.stringify(value))
