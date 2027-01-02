package bot.ouro.ui.app

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import bot.ouro.ui.hx.LocalOuroPictures
import bot.ouro.ui.hx.Ouro
import bot.ouro.ui.hx.OuroButton
import bot.ouro.ui.hx.OuroPageHeader
import bot.ouro.ui.hx.OuroScreenDrawing
import bot.ouro.ui.hx.OuroScreenState
import java.util.UUID
import kotlinx.coroutines.launch

/** Why an app can't show its screen. */
enum class OuroAppReason {
    /** Another process of this app is using the store. [OuroAppTrouble.carryOn] asks it to let go. */
    InUse,

    /** The shared code and this host don't speak the same version. */
    NeedsUpdate,

    /** The shared code stopped. A new start needs a new process, which begins once the person has left the app. */
    Stopped,
}

/** What to tell the person in place of the app's screen. */
class OuroAppTrouble internal constructor(val reason: OuroAppReason, /** Uses the app here after all; null when that can't be done. */ val carryOn: (() -> Unit)?)

/**
 * Shows [app] and lets the person use it: draws its screens, sends it what they do, and gives it the links that open this
 * activity, back presses, and whether it is on screen.
 *
 * @param errand what to give the brain for an intent that isn't a link, such as something shared to the app or the data of
 * a tapped notification; null for nothing. It is asked once for each intent.
 * @param waiting shows from the first frame until the first screen, once that takes longer than Android's launch screen.
 * @param trouble replaces the page for an app that can't show its screen.
 */
@Composable
fun OuroAppScreen(
    app: OuroApp,
    modifier: Modifier = Modifier,
    errand: (Intent) -> Any? = { null },
    waiting: @Composable () -> Unit = { WaitingPage() },
    trouble: @Composable (OuroAppTrouble) -> Unit = { TroublePage(it) },
) {
    val activity = activityOf(LocalContext.current)
    val host = app.host
    val runtime by host.runtime.collectAsState()
    val screen = runtime?.screen?.collectAsState()?.value ?: HostScreen.Nothing

    val state = remember(runtime) { OuroScreenState() }
    // First, so that the link the app was opened with is there before the brain starts.
    Opened(app, activity, errand, state)
    Watched(app, activity)
    LaunchedEffect(runtime == null) { if (runtime == null) host.startAgain(app.setup) }
    HoldLaunchScreen(screen)
    Back(runtime, activity, state)

    var said by remember(runtime) { mutableStateOf("") }
    LaunchedEffect(runtime) {
        runtime?.signals?.collect { signal ->
            when (signal) {
                is HostSignal.Focus -> state.focus(signal.id)
                // The same words twice are still said twice.
                is HostSignal.Say -> said = if (said == signal.words) signal.words + "\u200B" else signal.words
                is HostSignal.Refuse -> state.refuse(signal.id)
                is HostSignal.Answered -> launch {
                    // The tree that came with the answer is on the screen by the next frame.
                    withFrameNanos {}
                    state.answer(signal.id)
                }
            }
        }
    }

    Box(modifier.fillMaxSize().background(Ouro.surface)) {
        when (screen) {
            HostScreen.Nothing -> waiting()
            is HostScreen.Tree -> {
                // A whole page, the kit's or the app's own, runs under the bars and scrolls by itself; anything else keeps clear of them.
                val ownPage = (screen.tree["component"] as String).let { it == "Screen.Page" || it == "Screen.TabView" || it.startsWith("App.") }
                CompositionLocalProvider(LocalOuroPictures provides app.host.pictures) {
                    OuroScreenDrawing(
                        screen.tree, app.setup.renderers,
                        onEvent = { event ->
                            runtime?.event(event.id, event.name, HostMessages.obj(event.message["value"]), event.message["origin"] as? String, HostMessages.obj(event.drawn)!!)
                        },
                        if (ownPage) Modifier else Modifier.fillMaxSize().verticalScroll(rememberScrollState()).safeDrawingPadding().padding(16.dp),
                        state,
                        catalog = app.setup.rules.catalog,
                    )
                }
            }
            is HostScreen.Fallback -> trouble(
                OuroAppTrouble(
                    when (screen.reason) {
                        FallbackReason.StoreInUse -> OuroAppReason.InUse
                        FallbackReason.Version -> OuroAppReason.NeedsUpdate
                        FallbackReason.BrainStopped, FallbackReason.BadStarts -> OuroAppReason.Stopped
                    },
                    if (screen.canCarryOn) ({ runtime?.carryOn() }) else null,
                ),
            )
        }
        Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; text = AnnotatedString(said) })
        if (host.showsProblems) Problem(host, Modifier.align(Alignment.BottomCenter))
    }
}

/** Gives the app what this activity was opened with, once: a phone that is turned and a return from Recents bring the same intent again. */
@Composable
private fun Opened(app: OuroApp, activity: ComponentActivity, errand: (Intent) -> Any?, state: OuroScreenState) {
    var taken by rememberSaveable { mutableStateOf(false) }
    val currentErrand by rememberUpdatedState(errand)
    val currentState by rememberUpdatedState(state)
    DisposableEffect(app.host, activity) {
        fun take(intent: Intent) {
            currentState.sendTyped()
            val link = intent.dataString.takeIf { intent.action == Intent.ACTION_VIEW }
            val runtime = app.host.running(app.setup)
            if (link != null) return runtime.openLink(link)
            val given = currentErrand(intent)
            if (given != null) {
                app.host.scope.launch { runCatching { app.push(given) }.onFailure { runtime.tell("what the app was opened with couldn't be kept: $it", it) } }
            } else if (intent.action in SHARED) {
                runtime.tell("Something was shared to the app (${intent.action}), and nothing took it. Fix: return it from OuroAppScreen's errand.")
            }
        }
        if (!taken) {
            taken = true
            activity.intent?.let { if (it.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) take(it) }
        }
        val later = Consumer<Intent> { take(it) }
        activity.addOnNewIntentListener(later)
        onDispose { activity.removeOnNewIntentListener(later) }
    }
}

private val SHARED = setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE, Intent.ACTION_PROCESS_TEXT)

/** Tells the host whether this window is on screen. */
@Composable
private fun Watched(app: OuroApp, activity: ComponentActivity) {
    val window = rememberSaveable { UUID.randomUUID().toString() }
    DisposableEffect(app.host, activity) {
        var started = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START && !started) {
                started = true
                app.host.windowStarted(app.setup, window, activity)
            } else if (event == Lifecycle.Event.ON_STOP && started) {
                started = false
                app.host.windowStopped()
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose {
            activity.lifecycle.removeObserver(observer)
            if (started) app.host.windowStopped()
            app.host.windowGone(window, comesBack = activity.lifecycle.currentState == Lifecycle.State.DESTROYED && !activity.isFinishing)
        }
    }
}

/** Back goes to the brain on a screen where it has a use for it. On any other it stays Android's, which can then show where it leads. */
@Composable
private fun Back(runtime: HostRuntime?, activity: ComponentActivity, state: OuroScreenState) {
    val takesBack = runtime?.brainHasBack?.collectAsState()?.value ?: false
    val callback = remember(runtime, activity, state) {
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                state.sendTyped()
                runtime?.back { activity.runOnUiThread(::leave) }
            }

            /** It was the brain's when the person pressed, and isn't any more. */
            private fun leave() {
                if (activity.isDestroyed) return
                isEnabled = false
                activity.onBackPressedDispatcher.onBackPressed()
                isEnabled = runtime?.brainHasBack?.value == true
            }
        }
    }
    SideEffect { callback.isEnabled = takesBack }
    DisposableEffect(callback) {
        activity.onBackPressedDispatcher.addCallback(activity, callback)
        onDispose { callback.remove() }
    }
}

/** Keeps Android's launch screen up until the app has something to show, for a second at most. */
@Composable
private fun HoldLaunchScreen(screen: HostScreen) {
    val view = LocalView.current
    val current by rememberUpdatedState(screen)
    DisposableEffect(view) {
        val until = SystemClock.uptimeMillis() + LAUNCH_SCREEN_MS
        val root = view.rootView
        val hold = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val over = current != HostScreen.Nothing || SystemClock.uptimeMillis() >= until
                if (over) root.viewTreeObserver.removeOnPreDrawListener(this)
                return over
            }
        }
        val drawAgain = Runnable { root.invalidate() }
        if (current == HostScreen.Nothing) {
            root.viewTreeObserver.addOnPreDrawListener(hold)
            // A held frame isn't drawn again by itself.
            view.postDelayed(drawAgain, LAUNCH_SCREEN_MS)
        }
        onDispose {
            root.viewTreeObserver.removeOnPreDrawListener(hold)
            view.removeCallbacks(drawAgain)
        }
    }
}

private const val LAUNCH_SCREEN_MS = 1_000L

@Composable
private fun WaitingPage() {
    val line = Ouro.look.colors.border
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).semantics { contentDescription = "Loading" },
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Box(Modifier.fillMaxWidth(0.5f).height(28.dp).clip(RoundedCornerShape(Ouro.look.radius)).background(line))
        repeat(5) { Box(Modifier.fillMaxWidth(if (it % 2 == 0) 0.95f else 0.8f).height(18.dp).clip(RoundedCornerShape(Ouro.look.radius)).background(line)) }
    }
}

@Composable
private fun TroublePage(trouble: OuroAppTrouble) {
    val (title, words) = when (trouble.reason) {
        OuroAppReason.InUse -> "In use somewhere else" to "Another part of this app is working with what you've saved. Carry on here to use it on this screen."
        OuroAppReason.NeedsUpdate -> "This app needs an update" to "Update it where you got it, then open it again. What you saved is still here."
        OuroAppReason.Stopped -> "This app stopped" to "What you saved is still here. Close the app, then open it again."
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    ) {
        OuroPageHeader(title, description = words)
        trouble.carryOn?.let { OuroButton("Carry on here", onPress = it) }
    }
}

/** What went wrong, in a debug build only. */
@Composable
private fun Problem(host: StoreHost, modifier: Modifier) {
    val problem by host.problem.collectAsState()
    problem?.let {
        val colors = Ouro.look.colors
        BasicText(
            "Debug build: ${it.message}",
            modifier.fillMaxWidth().safeDrawingPadding().padding(12.dp).clip(RoundedCornerShape(12.dp)).background(colors.foreground)
                .clickable(onClickLabel = "Hide") { host.problem.value = null }.padding(12.dp),
            style = TextStyle(color = colors.background, fontSize = 14.sp, lineHeight = 20.sp),
        )
    }
}

private tailrec fun activityOf(context: Context): ComponentActivity = when (context) {
    is ComponentActivity -> context
    is ContextWrapper -> activityOf(context.baseContext)
    else -> error("OuroAppScreen needs a ComponentActivity. Fix: show it from setContent in one.")
}
