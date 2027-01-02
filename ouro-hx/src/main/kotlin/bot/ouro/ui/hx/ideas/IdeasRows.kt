// The ideas on the board: the person's own with what came back on them, everybody else's, the question about one, and
// taking them all back.
package bot.ouro.ui.hx.ideas

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import bot.ouro.ui.hx.Ouro
import bot.ouro.ui.hx.OuroButton
import bot.ouro.ui.hx.OuroColor
import bot.ouro.ui.hx.OuroMinTarget
import bot.ouro.ui.hx.OuroSize
import bot.ouro.ui.hx.OuroTone
import bot.ouro.ui.hx.OuroVariant
import bot.ouro.ui.hx.pressable
import kotlinx.coroutines.CancellationException

/** Where the board opens, when the row named the news on this idea. */
@Composable
private fun Modifier.opensHere(ideas: OuroIdeas, id: String): Modifier {
    val here = remember { BringIntoViewRequester() }
    val isHere = ideas.state.opensAt == id
    LaunchedEffect(isHere) {
        if (!isHere) return@LaunchedEffect
        // The page has its height only once it has been laid out.
        repeat(2) { withFrameNanos {} }
        here.bringIntoView()
        ideas.opened()
    }
    return bringIntoViewRequester(here)
}

/** One of the person's own ideas, and what came back on it. */
@Composable
internal fun MineRow(place: BoardPlace, idea: OuroIdeaMine, modifier: Modifier = Modifier, offersNews: Boolean = false) {
    val ideas = place.ideas
    val state = ideas.state
    val drawing = ideas.shown(idea.drawing)
    val isOff = idea.id in state.busy || state.isTakingBack
    fun name(title: String) = nameFor(title, idea.words, idea.line, idea.drawing)
    // The question's drawing is fetched while its button is here, so it's there when the question opens.
    val ahead = drawing?.screen?.takeIf { idea.state == OuroIdeaState.Asked }
    LaunchedEffect(ahead) {
        if (ahead != null) try {
            ideas.picture(ahead)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The question asks for it again.
        }
    }
    Column(
        // A question's news is the question itself, which this row only leads to.
        modifier.opensHere(ideas, idea.id).sees(ideas, idea.id.takeIf { idea.unseen && idea.state != OuroIdeaState.Asked }),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Paper(Modifier.padding(bottom = 8.dp), isSent = state.justSent == idea.id, onSettled = { ideas.settled(idea.id) }) {
            Handwriting(idea.words)
            drawing?.alone?.let { Drawing(ideas, it, drawing.says, tallest = 140.dp, Modifier.padding(top = 12.dp)) }
        }
        ideas.line(idea.line, idea.drawing)?.let { Quiet(it) }
        ideas.answer(idea)?.let { Words(it, size = 16) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (idea.state == OuroIdeaState.Asked) {
                OuroButton(IdeasWords.meant, onPress = { if (!isOff) ideas.ask(idea.id) }, Modifier.ideaButton(name = name(IdeasWords.meant), isOff = isOff), size = OuroSize.Sm)
            }
            ShowMe(ideas, idea.id, name(IdeasWords.showMe), isTheirs = true)
            if (idea.state != OuroIdeaState.In) {
                if (idea.canChange) {
                    OuroButton(
                        IdeasWords.changeWords, onPress = { if (!isOff) ideas.changeWords(idea.id) },
                        Modifier.ideaButton("change-words", "consequential", name(IdeasWords.changeWords), isOff), variant = OuroVariant.Plain, size = OuroSize.Sm,
                    )
                }
                OuroButton(
                    IdeasWords.takeDown, onPress = { place.press { takeDown(idea.id) } },
                    Modifier.ideaButton("take-down", "consequential", name(IdeasWords.takeDown), isOff), variant = OuroVariant.Plain, size = OuroSize.Sm,
                )
                if (offersNews) {
                    val isTablet = LocalConfiguration.current.smallestScreenWidthDp >= 600
                    OuroButton(
                        if (isTablet) IdeasWords.tellMe.replace("{device}", "tablet") else IdeasWords.tellMePhone,
                        onPress = { place.press { askToNotify() } }, variant = OuroVariant.Plain, size = OuroSize.Sm,
                    )
                }
            }
        }
        Problem(place, ideas.problem(idea.id))
    }
}

@Composable
private fun ShowMe(ideas: OuroIdeas, id: String, name: String, isTheirs: Boolean) {
    if (ideas.spot(id) == null) return
    OuroButton(
        IdeasWords.showMe, onPress = { ideas.show(id) }, Modifier.ideaButton("show", "read", name),
        variant = if (isTheirs) OuroVariant.Solid else OuroVariant.Soft, size = OuroSize.Sm,
    )
}

/** Somebody else's idea, and the button that says you want it too. */
@Composable
internal fun OtherRow(place: BoardPlace, idea: OuroIdeaOther, modifier: Modifier = Modifier) {
    val ideas = place.ideas
    val state = ideas.state
    var isOpen by remember { mutableStateOf(false) }
    val drawing = ideas.shown(idea.drawing)
    val line = ideas.line(idea.line, idea.drawing)
    // A no's reason is always on the row, and so isn't also behind it.
    val note = idea.answer.takeIf { idea.place != OuroIdeaPlace.No }
    val isOff = idea.id in state.busy || state.isTakingBack
    val isBuilding = idea.place == OuroIdeaPlace.Building
    // Its sender took it back and there's no line, so the drawing's words are the idea, or there are none left.
    val isOnlyDrawing = idea.words.isNullOrEmpty() && line.isNullOrEmpty()
    fun name(title: String) = nameFor(title, idea.words, idea.line, idea.drawing)

    Column(
        modifier.opensHere(ideas, idea.id).sees(ideas, idea.id.takeIf { idea.unseen }),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val says: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                idea.words?.takeIf { it.isNotEmpty() }?.let { Words(it, size = 16) }
                line?.takeIf { it.isNotEmpty() }?.let { Quiet(it) }
                if (isOnlyDrawing) Words(idea.drawing?.says?.takeIf { it.isNotEmpty() } ?: IdeasWords.anIdea, size = 16)
            }
        }
        val words: @Composable (Modifier) -> Unit = { m ->
            if (note != null || idea.canReport) More(isOpen, { isOpen = !isOpen; ideas.leavePaper() }, m, says) else Box(m.padding(vertical = 12.dp)) { says() }
        }
        val want: @Composable () -> Unit = {
            if (idea.canWant) {
                val label = if (isBuilding) IdeasWords.wantBuilding else IdeasWords.want
                OuroButton(
                    label,
                    onPress = {
                        place.press {
                            want(idea.id, !idea.wanted)
                            if (problem(idea.id) == null) others.find { it.id == idea.id }?.let(::wantedCount)?.let(place::say)
                        }
                    },
                    Modifier.ideaButton("want", "write", name(label), isOff).semantics { toggleableState = if (idea.wanted) ToggleableState.On else ToggleableState.Off },
                    variant = if (idea.wanted) OuroVariant.Solid else OuroVariant.Soft,
                    size = OuroSize.Sm,
                    icon = if (idea.wanted) ({ Strokes(Ouro.look.colors.primaryForeground, 5f to 12.5f, 9.5f to 17f, 19f to 7.5f) }) else null,
                )
            }
        }
        // The building button is long, and with large text the words need the whole width too.
        if (isBuilding || LocalDensity.current.fontScale >= 1.5f) {
            words(Modifier)
            want()
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                words(Modifier.weight(1f))
                want()
            }
        }
        if (isOpen && note != null) Quiet(note)
        if (isOpen && idea.canReport) {
            OuroButton(
                IdeasWords.report, onPress = { place.press { report(idea.id) } },
                Modifier.ideaButton("report", "consequential", name(IdeasWords.report), isOff), variant = OuroVariant.Plain, size = OuroSize.Sm,
            )
        }
        drawing?.alone?.let {
            OnPaper { Box(Modifier.background(Ouro.surface).padding(10.dp)) { Drawing(ideas, it, drawing.says, tallest = 110.dp, isSaid = isOnlyDrawing) } }
        }
        statusFor(idea)?.let { Quiet(it) }
        ShowMe(ideas, idea.id, name(IdeasWords.showMe), isTheirs = false)
        Problem(place, ideas.problem(idea.id))
    }
}

/** An idea's words as the button that opens what is behind them. */
@Composable
private fun More(isOpen: Boolean, onPress: () -> Unit, modifier: Modifier, says: @Composable () -> Unit) {
    val look = Ouro.look
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier
            .heightIn(min = OuroMinTarget)
            .then(if (focused) Modifier.border(2.dp, look.colors.ring, RoundedCornerShape(look.radius / 2)) else Modifier)
            .pressable(interaction, onPress = onPress)
            .semantics { stateDescription = if (isOpen) IdeasWords.expanded else IdeasWords.collapsed }
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.weight(1f, fill = false)) { says() }
        // As tall as the words' first line, whatever the text size.
        Box(Modifier.height(with(LocalDensity.current) { 22.sp.toDp() }).rotate(if (isOpen) 180f else 0f), contentAlignment = Alignment.Center) {
            Strokes(OuroColor.readable(look.colors.mutedForeground, Ouro.surface, 3.0), 6f to 9f, 12f to 15f, 18f to 9f)
        }
    }
}

/** A small icon of one line, through [points] on a 24 by 24 grid. */
@Composable
internal fun Strokes(color: Color, vararg points: Pair<Float, Float>) = Canvas(Modifier.size(16.dp).unheard) {
    val unit = size.width / 24
    val path = Path().apply { points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * unit, y * unit) else lineTo(x * unit, y * unit) } }
    drawPath(path, color, style = Stroke(2 * unit, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** "Is this what you meant?" for one idea, on its own. */
@Composable
internal fun Question(place: BoardPlace, idea: OuroIdeaMine) {
    val ideas = place.ideas
    val drawing = ideas.shown(idea.drawing)
    val isOff = idea.id in ideas.state.busy
    // The question is asked with its drawing, so it hasn't been seen until that has.
    var isShown by remember { mutableStateOf(drawing == null) }
    val seen = Modifier.sees(ideas, idea.id.takeIf { isShown && idea.unseen })
    BackHandler(onBack = ideas::backToBoard)
    Column(if (drawing == null) seen else Modifier, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Words(IdeasWords.question, Modifier.semantics { heading() }, size = 18, weight = FontWeight.SemiBold)
        Paper { Handwriting(idea.words) }
        if (drawing != null) {
            // As tall before the drawing is here as after, so the answers under it never move.
            val tall = min(460.dp, with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * 0.7f)
            val look = Ouro.look
            Box(
                seen.fillMaxWidth().background(look.colors.muted, RoundedCornerShape(look.radius)).heightIn(min = tall).padding(12.dp),
                contentAlignment = Alignment.Center,
            ) { Drawing(ideas, drawing.screen, drawing.says, tallest = tall - 24.dp) { isShown = true } }
        }
        ideas.line(idea.line, idea.drawing)?.let { Words(it, size = 16) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OuroButton(IdeasWords.yes, onPress = { ideas.launch { yes(idea.id) } }, Modifier.fillMaxWidth().ideaButton("yes", "consequential", isOff = isOff), size = OuroSize.Lg)
            if (idea.canChange) {
                OuroButton(
                    IdeasWords.changeWords, onPress = { ideas.changeWords(idea.id) },
                    Modifier.fillMaxWidth().ideaButton("change-words", "consequential", isOff = isOff), variant = OuroVariant.Soft, size = OuroSize.Lg,
                )
            }
            OuroButton(if (ideas.others.isNotEmpty()) IdeasWords.seeOthers else IdeasWords.notNow, onPress = ideas::backToBoard, Modifier.fillMaxWidth(), variant = OuroVariant.Plain, size = OuroSize.Lg)
        }
        Problem(place, ideas.problem(idea.id))
    }
}

/** "Take back my ideas", which says what it does before it does it. */
@Composable
internal fun TakeBack(place: BoardPlace) {
    val ideas = place.ideas
    var isAsking by remember { mutableStateOf(false) }
    val isOff = ideas.state.isTakingBack
    if (!isAsking) {
        OuroButton(IdeasWords.takeBack, onPress = { isAsking = true; ideas.leavePaper() }, variant = OuroVariant.Plain, size = OuroSize.Sm)
        return
    }
    val keep = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // Focus lands on the button that changes nothing, so a second press never deletes.
        keep.requestFocus()
        place.say(IdeasWords.takeBackSays)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Words(IdeasWords.takeBackSays, size = 16)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OuroButton(
                IdeasWords.takeBackYes, onPress = { place.press { takeAllBack() } },
                Modifier.ideaButton("take-all-back", "consequential", isOff = isOff), tone = OuroTone.Destructive, size = OuroSize.Sm,
            )
            OuroButton(
                IdeasWords.takeBackNo, onPress = { if (!isOff) place.press { isAsking = false } },
                Modifier.focusRequester(keep).ideaButton(isOff = isOff), variant = OuroVariant.Plain, size = OuroSize.Sm,
            )
        }
        Problem(place, ideas.problem(null))
    }
}
