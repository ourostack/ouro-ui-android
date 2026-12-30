package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import bot.ouro.ui.hx.ouroTextStyle as TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Where an [OuroUpdateSurface] sits. */
enum class OuroUpdatePresentation {
    /** A row in Settings or About. It always draws. */
    Inline,
    /** A banner on a screen people use. It draws only while there is an update to act on, follow or confirm, and takes no room otherwise. */
    Prominent,
}

private val Worthwhile = setOf(OuroUpdateState.UpdateAvailable, OuroUpdateState.Installing, OuroUpdateState.ReadyToRelaunch, OuroUpdateState.Installed, OuroUpdateState.Failed)

/**
 * The app's update: where it has got to, and the one button that moves it on. Put an Inline one in Settings and a
 * Prominent one at the top of the main screen, from the same [update].
 *
 * The button stays in place, and keeps its focus, from the check to the restart. TalkBack is told politely when the state
 * changes. What's new shows in the Inline one from the offer to the restart, and in both once the update is installed.
 * A banner that offered "Try again" stays to give the answer, and one with nothing left to do has a Done button.
 */
@Composable
fun OuroUpdateSurface(update: OuroUpdate, modifier: Modifier = Modifier, presentation: OuroUpdatePresentation = OuroUpdatePresentation.Inline) {
    OuroNamed("OuroUpdateSurface", update.appName, "appName")
    val state = update.state
    val banner = presentation == OuroUpdatePresentation.Prominent
    var wasUp by rememberSaveable(banner) { mutableStateOf(false) }
    var closed by rememberSaveable(update.status) { mutableStateOf(false) }
    val answers = state == OuroUpdateState.Checking || state == OuroUpdateState.Current
    val up = !banner || (!closed && (state in Worthwhile || (answers && wasUp)))
    val said = changeToSay(update.status)
    if (up) {
        val view = LocalView.current
        Box(modifier) {
            Surface(update, banner) {
                val place = OuroFocusPlace.of(view)
                closed = true
                view.post { place?.restore() }
            }
            Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; text = AnnotatedString(said) })
        }
    }
    SideEffect { wasUp = up }
}

/** [line] for a moment after it changes, and "" otherwise. What a screen opens with is read there, and a rotation changes nothing. */
@Composable
private fun changeToSay(line: String): String {
    var said by remember { mutableStateOf("") }
    var last by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(line) {
        val say = last != null && last != line
        last = line
        said = ""
        if (!say) return@LaunchedEffect
        // Android speaks a live region's changes, so one that has only just been drawn has to be known before its words come.
        delay(300)
        said = line
        // Once spoken it goes, so nobody swiping through the screen meets the sentence twice.
        delay(3000)
        said = ""
    }
    return said
}

@Composable
private fun Surface(update: OuroUpdate, banner: Boolean, onDone: () -> Unit) {
    val look = Ouro.look
    val c = look.colors
    val state = update.state
    val tone = when (state) {
        OuroUpdateState.Current, OuroUpdateState.Installed -> c.success
        OuroUpdateState.UpdateAvailable, OuroUpdateState.ReadyToRelaunch -> c.warning
        OuroUpdateState.Failed -> c.destructive
        else -> c.mutedForeground
    }
    val calls = state == OuroUpdateState.UpdateAvailable || state == OuroUpdateState.ReadyToRelaunch || state == OuroUpdateState.Failed
    val surface = if (!banner) Ouro.surface else if (calls) OuroColor.mix(c.card, tone, 0.08) else c.card
    val words = OuroColor.readable(c.foreground, surface, look.textContrast)
    val quiet = OuroColor.readable(c.mutedForeground, surface, look.textContrast)
    val dot = OuroColor.readable(tone, surface, 3.0)
    val small = TextStyle(color = quiet, fontSize = 14.sp, lineHeight = 20.sp)
    val firstLine = with(LocalDensity.current) { 22.sp.toDp() }
    val shape = RoundedCornerShape(look.radius)
    CompositionLocalProvider(LocalOuroSurface provides surface) {
        Column(
            Modifier.fillMaxWidth()
                .then(if (banner) Modifier.background(surface, shape).border(1.dp, c.border, shape).padding(16.dp) else Modifier)
                .semantics {
                    isTraversalGroup = true
                    ouroReport = report("kind" to "update-surface", "state" to state.wire, "words" to OuroColor.hex(words), "quiet" to OuroColor.hex(quiet), "dot" to OuroColor.hex(dot), "surface" to OuroColor.hex(surface))
                },
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TitleAndActions(
                besideWhenItFits = banner,
                wrapWordsBesideActions = update.why != null,
                firstLine = firstLine,
                words = {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.height(firstLine), contentAlignment = Alignment.Center) { Box(Modifier.size(8.dp).background(dot, CircleShape)) }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            BasicText(update.status, style = TextStyle(color = words, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium))
                            update.why?.let { BasicText(it, style = small.copy(color = if (state == OuroUpdateState.Failed) words else quiet)) }
                            update.fraction?.let { Progress(it, quiet, c.border) }
                            val facts = if (banner) emptyList() else listOfNotNull(update.current?.let { "Version $it" }, update.channel?.let { "$it channel" }, update.checked)
                            if (facts.isNotEmpty()) BasicText(facts.joinToString(" · "), style = small)
                        }
                    }
                },
                actions = button(update, onDone.takeIf { banner && (state == OuroUpdateState.Installed || state == OuroUpdateState.Current) }),
            )
            val news = state == OuroUpdateState.Installed || (!banner && (state == OuroUpdateState.UpdateAvailable || state == OuroUpdateState.ReadyToRelaunch))
            if (news && update.whatsNew != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicText(if (update.version == null) "What's new" else "What's new in ${update.version}", Modifier.semantics { heading() }, style = small.copy(color = words, fontWeight = FontWeight.Medium))
                    BasicText(update.whatsNew, style = small)
                }
            }
        }
    }
}

/** One button whose words follow the state. While work runs it stays, busy, so whoever is on it keeps their place. */
private fun button(update: OuroUpdate, onDone: (() -> Unit)?): (@Composable () -> Unit)? {
    val action = update.action
    val label = when {
        onDone != null -> "Done"
        action == OuroUpdateAction.Check -> if (update.state == OuroUpdateState.Failed) "Try again" else "Check for updates"
        action == OuroUpdateAction.Download -> "Download update"
        action == OuroUpdateAction.Relaunch -> "Relaunch to update"
        update.state == OuroUpdateState.Checking && update.onCheck != null -> "Check for updates"
        update.state == OuroUpdateState.Installing && update.onDownload != null -> "Download update"
        else -> return null
    }
    val main = label != "Check for updates" && onDone == null
    return {
        OuroButton(
            label,
            onPress = { if (onDone != null) onDone() else action?.let { update.run(it.wire) } },
            tone = if (main) OuroTone.Primary else OuroTone.Secondary,
            variant = if (main) OuroVariant.Solid else OuroVariant.Outline,
            busy = action == null && onDone == null,
            hint = if (onDone == null && action == OuroUpdateAction.Relaunch) "restart ${update.appName}" else null,
        )
    }
}

@Composable
private fun Progress(value: Float, fill: Color, track: Color) {
    Box(
        Modifier.padding(vertical = 6.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(track).semantics {
            contentDescription = "Update progress"
            progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
        },
    ) { Box(Modifier.fillMaxWidth(value).height(4.dp).background(fill, CircleShape)) }
}

/** [actions] at the end of [words] when they fit, or under them otherwise. */
@Composable
private fun TitleAndActions(
    besideWhenItFits: Boolean,
    wrapWordsBesideActions: Boolean,
    firstLine: Dp,
    words: @Composable () -> Unit,
    actions: (@Composable () -> Unit)?,
) {
    if (actions == null) return words()
    Layout(contents = listOf(words, actions)) { (wordsIn, actionsIn), constraints ->
        val gap = 16.dp.roundToPx()
        val acts = actionsIn.single().measure(Constraints(maxWidth = constraints.maxWidth))
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else wordsIn.single().maxIntrinsicWidth(Constraints.Infinity) + gap + acts.width
        val left = width - acts.width - gap
        // Web keeps a status on its whole line before wrapping the action; a detail can wrap beside it.
        val fits = if (wrapWordsBesideActions) {
            titleFitsBesideActions(width, left, wordsIn.single().minIntrinsicWidth(Constraints.Infinity))
        } else {
            left >= wordsIn.single().maxIntrinsicWidth(Constraints.Infinity)
        }
        val beside = besideWhenItFits && (!constraints.hasBoundedWidth || fits)
        val text = wordsIn.single().measure(Constraints(maxWidth = if (beside) left else width))
        val line = firstLine.roundToPx()
        val textTop = if (beside) maxOf(0, (acts.height - line) / 2) else 0
        val actsTop = if (beside) maxOf(0, (line - acts.height) / 2) else text.height + gap
        val height = maxOf(textTop + text.height, actsTop + acts.height)
        layout(width, height) {
            text.placeRelative(0, textTop)
            acts.placeRelative(if (beside) width - acts.width else 0, actsTop)
        }
    }
}
