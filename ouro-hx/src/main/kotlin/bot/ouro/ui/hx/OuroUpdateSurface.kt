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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Where an [OuroUpdateSurface] sits. */
enum class OuroUpdatePresentation {
    /** A row in Settings or About. It always draws. */
    Inline,
    /** A banner on a screen people use. It draws only while there is an update to act on, follow or confirm. */
    Prominent,
}

private val Worthwhile = setOf(OuroUpdateState.UpdateAvailable, OuroUpdateState.Installing, OuroUpdateState.ReadyToRelaunch, OuroUpdateState.Installed, OuroUpdateState.Failed)

/**
 * The app's update: where it has got to, and the one button that moves it on. Put an Inline one in Settings and a
 * Prominent one at the top of the main screen, from the same [update].
 *
 * The button stays in place, and keeps its focus, from the check to the restart. TalkBack is told politely when the state
 * changes. What's new shows in the Inline one before the download and in both once the update is installed.
 */
@Composable
fun OuroUpdateSurface(update: OuroUpdate, modifier: Modifier = Modifier, presentation: OuroUpdatePresentation = OuroUpdatePresentation.Inline) {
    OuroNamed("OuroUpdateSurface", update.appName, "appName")
    val state = update.state
    val banner = presentation == OuroUpdatePresentation.Prominent
    // A banner that offered "Try again" stays up while the check it started runs, so its button isn't pulled from under a finger.
    var wasUp by remember { mutableStateOf(false) }
    val up = !banner || state in Worthwhile || (state == OuroUpdateState.Checking && wasUp)
    Column(modifier) {
        if (up) Surface(update, banner)
        Announcement(update.status, speak = up || wasUp, atFirst = state == OuroUpdateState.Installed)
    }
    SideEffect { wasUp = up }
}

/** Says [line] when it changes. What is on the screen when it opens is read there, except a finished update, which nobody asked about. */
@Composable
private fun Announcement(line: String, speak: Boolean, atFirst: Boolean) {
    var said by remember { mutableStateOf("") }
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(line) {
        val say = speak && (opened || atFirst)
        opened = true
        said = if (say) line else ""
        // Once spoken it goes, so nobody swiping through the screen meets the sentence twice.
        delay(3000)
        said = ""
    }
    Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; text = AnnotatedString(said) })
}

@Composable
private fun Surface(update: OuroUpdate, banner: Boolean) {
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
                words = {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.padding(top = 7.dp).size(8.dp).background(dot, CircleShape))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            BasicText(update.status, style = TextStyle(color = words, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium))
                            if (update.message != null) BasicText(update.message, style = small.copy(color = if (state == OuroUpdateState.Failed) words else quiet))
                            if (state == OuroUpdateState.Installing && update.progress != null) Progress(update.progress, quiet, c.border)
                            val facts = if (banner) emptyList() else listOfNotNull(update.current?.let { "Version $it" }, update.channel?.let { "$it channel" }, update.checked)
                            if (facts.isNotEmpty()) BasicText(facts.joinToString(" · "), style = small)
                        }
                    }
                },
                actions = button(update),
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
private fun button(update: OuroUpdate): (@Composable () -> Unit)? {
    val action = update.action
    val label = when {
        action == OuroUpdateAction.Check -> if (update.state == OuroUpdateState.Failed) "Try again" else "Check for updates"
        action == OuroUpdateAction.Download -> "Download update"
        action == OuroUpdateAction.Relaunch -> "Relaunch to update"
        update.state == OuroUpdateState.Checking && update.onCheck != null -> "Check for updates"
        update.state == OuroUpdateState.Installing && update.onDownload != null -> "Download update"
        else -> return null
    }
    val main = label != "Check for updates"
    return {
        OuroButton(
            label,
            onPress = { action?.let { update.run(it.wire) } },
            tone = if (main) OuroTone.Primary else OuroTone.Secondary,
            variant = if (main) OuroVariant.Solid else OuroVariant.Outline,
            busy = action == null,
            hint = if (action == OuroUpdateAction.Relaunch) "restart ${update.appName}" else null,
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
