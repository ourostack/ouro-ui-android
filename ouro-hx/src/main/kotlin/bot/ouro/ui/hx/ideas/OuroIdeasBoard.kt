// "Got an idea?": the row in an app's settings, the board it opens, and the place of a finished idea in the app. Each takes
// the app's OuroIdeas, and shows nothing and calls nothing without one. Mirrors ouro-ui's IdeasRow, IdeasBoard and IdeasSpot.
package bot.ouro.ui.hx.ideas

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import bot.ouro.ui.hx.LocalOuroContentColor
import bot.ouro.ui.hx.Ouro
import bot.ouro.ui.hx.OuroButton
import bot.ouro.ui.hx.OuroColor
import bot.ouro.ui.hx.OuroItem
import bot.ouro.ui.hx.OuroMediaSize
import bot.ouro.ui.hx.OuroPageDrawing
import bot.ouro.ui.hx.PageArrival
import bot.ouro.ui.hx.OuroPageLayout
import bot.ouro.ui.hx.OuroSpinner
import bot.ouro.ui.hx.OuroVariant
import kotlinx.coroutines.delay

/**
 * "Got an idea?", the row in an app's settings that opens its idea board. When there's news on something the person sent or
 * wanted, the row says it in a line, with a dot until they've seen it. [onOpen] goes to the page with the [OuroIdeasBoard].
 * It doesn't run when the person's idea is finished: they go to the idea instead. While [ideas] is null the row isn't there,
 * and nothing is called.
 */
@Composable
fun OuroIdeasRow(ideas: OuroIdeas?, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    if (ideas == null) return
    LaunchedEffect(ideas) { ideas.refresh() }
    val isNew = ideas.hasUnseen
    OuroItem(
        IdeasWords.title,
        modifier.semantics { if (isNew) stateDescription = IdeasWords.isNew },
        description = ideas.news,
        mediaSize = OuroMediaSize.Icon,
        media = { Lightbulb() },
        actions = {
            val colors = Ouro.look.colors
            val isLeftToRight = LocalLayoutDirection.current == LayoutDirection.Ltr
            Row(Modifier.unheard, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (isNew) Box(Modifier.size(10.dp).background(OuroColor.readable(colors.primary, Ouro.surface, 3.0), CircleShape))
                val color = OuroColor.readable(colors.mutedForeground, Ouro.surface, 3.0)
                if (isLeftToRight) Strokes(color, 9f to 6f, 15f to 12f, 9f to 18f) else Strokes(color, 15f to 6f, 9f to 12f, 15f to 18f)
            }
        },
        onPress = { if (ideas.open()) onOpen() },
    )
}

private val Bulb = PathParser().parsePathString("M9 18h6M10 21.5h4M8.5 14.5a6 6 0 1 1 7 0c-.6.5-1 1.2-1 2v1.5h-5v-1.5c0-.8-.4-1.5-1-2Z").toPath()

@Composable
private fun Lightbulb() {
    val color = LocalOuroContentColor.current
    Canvas(Modifier.size(20.dp)) {
        scale(size.width / 24, Offset.Zero) { drawPath(Bulb, color, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    }
}

/**
 * An app's idea board: paper to write an idea on, what came back on the ones the person sent, and everybody else's ideas,
 * without names. The app says where ideas are kept with [OuroIdeas]; the board itself keeps nothing and calls only that.
 * It is a whole screen, as [bot.ouro.ui.hx.OuroPage] is, so put it on one of its own. While [ideas] is null nothing shows, and
 * nothing is called.
 */
@Composable
fun OuroIdeasBoard(ideas: OuroIdeas?, modifier: Modifier = Modifier) {
    if (ideas == null) return
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val place = remember(ideas, view) { BoardPlace(ideas, view, scope) }
    LaunchedEffect(ideas) { ideas.refresh() }
    val state = ideas.state
    val still = Ouro.look.reduceMotion
    LaunchedEffect(state.justSent) {
        val sent = ideas.mine(state.justSent) ?: return@LaunchedEffect
        place.say(ideas.answer(sent) ?: IdeasWords.sent)
        // Nothing swings, so nothing says when it has settled.
        if (still) ideas.settled(sent.id)
    }
    val screen = state.screen
    val first = remember { booleanArrayOf(true) }
    // Another screen takes the place of the one that held focus, so its title does, or the paper when that's what it is for.
    val arrived = remember(screen) { if (first[0]) null else PageArrival().takeIf { screen !is IdeasScreen.Rewording } }.also { first[0] = false }
    Box(
        modifier.onPreviewKeyEvent {
            // The key that took focus off the paper has come up, so the person is somewhere else now.
            if (it.type == KeyEventType.KeyUp && !place.isPaperFocused) ideas.leavePaper()
            false
        },
    ) {
        key(screen) {
            OuroPageDrawing(
                title = if (screen is IdeasScreen.Board) IdeasWords.title else IdeasWords.yourIdea,
                spoken = null, modifier = Modifier, fill = null, layout = OuroPageLayout.Inset,
                onRefresh = null, refreshing = false, refreshLabel = "Refresh", refreshingLabel = "Refreshing",
                hideTitle = false, footer = null, arrived = arrived, headed = null,
            ) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(28.dp)) {
                    when (screen) {
                        is IdeasScreen.Question -> ideas.subject?.let { Question(place, it) }
                        is IdeasScreen.Rewording -> Writer(place)
                        is IdeasScreen.Board -> Everything(place)
                    }
                }
            }
        }
        Said(place)
    }
}

@Composable
private fun Everything(place: BoardPlace) {
    val ideas = place.ideas
    val state = ideas.state
    // Shutting never takes away what they've written.
    val hasPaper = ideas.hasPaper
    val parts = ideas.sections
    // One offer to tell them, on the first idea there's still something to hear about.
    val offered = if (state.canNotify) parts.waiting.find { it.state != OuroIdeaState.No }?.id else null
    if (!ideas.isOpen) Words(IdeasWords.shut, size = 16)
    if (hasPaper) Writer(place)
    // A Send that didn't go says so by itself, and sending again loads the page too.
    if (!state.isSending && state.paper.sendFailure == null) {
        if (state.didNotLoad) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Problem(place, IdeasWords.didNotLoad)
                OuroButton(IdeasWords.tryAgain, onPress = { place.press { refresh() } }, variant = OuroVariant.Soft, busy = state.isLoading)
            }
        } else if (ideas.needsLoad) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.semantics { contentDescription = IdeasWords.loading; progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) { OuroSpinner(Ouro.look.colors.primary) }
            }
        }
    }
    Section(IdeasWords.yours, parts.waiting, { it.id }) { idea, row -> MineRow(place, idea, row, offersNews = idea.id == offered) }
    Section(IdeasWords.newInApp.replace("{app}", ideas.app), parts.arrived + parts.isNew, { (it as? OuroIdeaMine)?.id ?: (it as OuroIdeaOther).id }) { idea, row ->
        if (idea is OuroIdeaMine) MineRow(place, idea, row) else OtherRow(place, idea as OuroIdeaOther, row)
    }
    Section(IdeasWords.building, parts.building, { it.id }) { idea, row -> OtherRow(place, idea, row) }
    Section(IdeasWords.ideas, parts.ideas, { it.id }) { idea, row -> OtherRow(place, idea, row) }
    if (parts.isCut && hasPaper) Quiet(IdeasWords.findRest)
    if (ideas.yours.isNotEmpty()) TakeBack(place)
}

@Composable
private fun <T> Section(title: String, list: List<T>, id: (T) -> String, row: @Composable (T, Modifier) -> Unit) {
    if (list.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Words(title, Modifier.semantics { heading() }, size = 18, weight = FontWeight.SemiBold)
        Column(Modifier.fillMaxWidth().semantics { collectionInfo = CollectionInfo(list.size, 1) }, verticalArrangement = Arrangement.spacedBy(20.dp)) {
            list.forEachIndexed { at, idea ->
                key(id(idea)) { row(idea, Modifier.fillMaxWidth().semantics { collectionItemInfo = CollectionItemInfo(at, 1, 0, 1) }) }
            }
        }
    }
}

// ---- A finished idea, where it is in the app

/**
 * Goes around a finished idea, where it is in the app. When the person who asked for it is taken there, a pencil drawing of
 * it colours in and their own words hang under it in a frame, once. Everybody else gets one line under the newest thing in
 * the app, until they've met it. [spot] is the place's name, the one a finished idea's `spot` has. [content] is the finished
 * thing: it stays the same whoever is looking, and can always be pressed. While [ideas] is null only it shows.
 */
@Composable
fun OuroIdeasSpot(ideas: OuroIdeas?, spot: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    LaunchedEffect(ideas) {
        // The row and the board read the page too, and a place in the app needs it only to know what's new.
        if (ideas != null && ideas.needsLoad && !ideas.state.didNotLoad) ideas.refresh()
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ColouringIn(ideas, spot, content)
        if (ideas != null) Caption(ideas, spot)
    }
}

/** What goes under a finished thing: the person's words in a frame, or one line about something new in the app. */
@Composable
private fun Caption(ideas: OuroIdeas, spot: String) {
    val here = ideas.state.landing?.takeIf { it.spot == spot }
    val made = if (here != null) null else ideas.newAt(spot)
    Presence(here?.id, arrive = {}) { ideas.left(spot) }
    Presence(made?.id, arrive = { made?.let(ideas::met) }) { made?.let(ideas::leftNew) }
    if (here != null) {
        if (!here.words.isNullOrEmpty() && ideas.hasFrame) Frame(here.words)
        Words(if (here.isYours) IdeasWords.yourIdea else IdeasWords.wantedIn, size = 16, weight = FontWeight.SemiBold)
    } else if (made != null) {
        Quiet(IdeasWords.newThing.replace("{name}", made.name))
    }
}

/** Runs [arrive] once [id] is here and [leave] once it goes. Turning the phone, which draws everything again, isn't leaving. */
@Composable
private fun Presence(id: String?, arrive: () -> Unit, leave: () -> Unit) {
    val activity = activityOf(LocalContext.current)
    val latest by rememberUpdatedState(leave)
    DisposableEffect(id) {
        // What is left is what was here when it arrived.
        val leaving = latest
        if (id != null) arrive()
        onDispose { if (id != null && activity?.isChangingConfigurations != true) leaving() }
    }
}

private tailrec fun activityOf(context: Context): Activity? = when (context) {
    is Activity -> context
    is ContextWrapper -> activityOf(context.baseContext)
    else -> null
}

/** The finished thing, which the pencil drawing of it colours in when its person arrives. */
@Composable
private fun ColouringIn(ideas: OuroIdeas?, spot: String, content: @Composable () -> Unit) {
    val alone = ideas?.state?.landing?.takeIf { it.spot == spot }?.drawing?.alone
    val still = Ouro.look.reduceMotion
    var pencil by remember { mutableStateOf<Bitmap?>(null) }
    val colour = remember { Animatable(1f) }
    LaunchedEffect(ideas, alone, still) {
        if (ideas == null || alone == null || still) return@LaunchedEffect
        try {
            // Only once there's a drawing to look at, so a slow or missing one never hides the thing.
            val drawn = ideas.drawn(alone)
            colour.snapTo(0f)
            pencil = drawn
            delay(900)
            colour.animateTo(1f, tween(900))
        } catch (e: Exception) {
            e.unlessCancelled()
        } finally {
            pencil = null
        }
    }
    Box {
        Box(Modifier.graphicsLayer { alpha = if (pencil == null) 1f else colour.value }) { content() }
        pencil?.let { Image(remember(it) { it.asImageBitmap() }, contentDescription = null, Modifier.matchParentSize().graphicsLayer { alpha = 1f - colour.value }, contentScale = ContentScale.Fit) }
    }
}
