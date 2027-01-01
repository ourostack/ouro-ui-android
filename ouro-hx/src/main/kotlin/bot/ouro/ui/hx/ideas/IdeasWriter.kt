// The paper the person writes an idea on, with its picture and Send.
package bot.ouro.ui.hx.ideas

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import bot.ouro.ui.hx.Ouro
import bot.ouro.ui.hx.OuroButton
import bot.ouro.ui.hx.OuroColor
import bot.ouro.ui.hx.OuroMinTarget
import bot.ouro.ui.hx.OuroVariant
import bot.ouro.ui.hx.tabMovesFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException

/** The app's questions for the empty paper, one after another, until the person starts. */
@Composable
private fun question(questions: List<String>, isStill: Boolean): String? {
    var at by remember { mutableIntStateOf(0) }
    LaunchedEffect(isStill, questions.size) {
        while (!isStill && questions.size > 1) {
            delay(4_500)
            at++
        }
    }
    return if (questions.isEmpty()) null else questions[at % questions.size]
}

/** The paper the person writes on, with Send. */
@Composable
internal fun Writer(place: BoardPlace) {
    val ideas = place.ideas
    val state = ideas.state
    val paper = state.paper
    val isRewording = state.screen is IdeasScreen.Rewording
    val hasWords = paper.draft.isNotBlank()
    var isWriting by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val asks = question(ideas.questions, paper.draft.isNotEmpty() || isWriting || Ouro.look.reduceMotion)

    DisposableEffect(place) { onDispose { place.isPaperFocused = false } }
    LaunchedEffect(Unit) { if (isRewording) field.requestFocus() else if (!place.isPaperFocused) ideas.leavePaper() }
    // Away from the paper, whichever one waits takes the place of an empty one.
    LaunchedEffect(state) { if (!state.isOnPaper) ideas.leavePaper() }

    val files = LocalContext.current.applicationContext.contentResolver
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked != null) ideas.launch {
            addPhoto { withContext(Dispatchers.IO) { ideaPhoto((files.openInputStream(picked) ?: throw IOException("The picture is gone.")).use { it.readBytes() }) } }
        }
    }
    fun pick() = try {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    } catch (e: ActivityNotFoundException) {
        ideas.launch { addPhoto { throw e } }
        Unit
    }
    fun send() {
        ideas.takePaper()
        place.press(onPaper = true) { this.send() }
    }

    Column(
        Modifier
            .onFocusChanged {
                place.isPaperFocused = it.hasFocus
                if (it.hasFocus) ideas.takePaper()
            }
            .pointerInput(ideas) {
                // Heard on the way down, before a button here does what it does.
                awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) ideas.takePaper() }
            },
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Paper {
            Box {
                // Room for the longest question, so the paper stays as tall while they change and once the person writes.
                ideas.questions.forEach { Handwriting(it, Modifier.alpha(0f).unheard) }
                Field(
                    paper.draft, asks, ideas.questions.firstOrNull(), isReadOnly = state.isSending,
                    modifier = Modifier.focusRequester(field).onFocusChanged { isWriting = it.isFocused },
                    onChange = {
                        ideas.takePaper()
                        ideas.setDraft(it)
                    },
                    onSend = ::send,
                )
            }
            if (paper.photo != null && !isRewording) Quiet(IdeasWords.pictureAdded, Modifier.padding(top = 12.dp))
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = if (isRewording) Arrangement.End else Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isRewording) {
                    OuroButton(
                        if (paper.photo != null) IdeasWords.removePicture else IdeasWords.addPicture,
                        onPress = {
                            ideas.takePaper()
                            if (!state.isSending) if (paper.photo != null) ideas.removePhoto() else pick()
                        },
                        Modifier.ideaButton(isOff = state.isSending),
                        variant = OuroVariant.Plain,
                        busy = paper.isAddingPicture,
                    )
                }
                OuroButton(
                    IdeasWords.send,
                    onPress = ::send,
                    Modifier.alpha(if (ideas.canSend || state.isSending) 1f else 0.5f).ideaButton("send", "consequential", isOff = !ideas.canSend).semantics {
                        if (state.isSending) stateDescription = IdeasWords.sending
                        else if (isRewording) stateDescription = IdeasWords.replaces
                        else if (hasWords) stateDescription = ideas.beforeSend
                    },
                    busy = state.isSending,
                    icon = { ArrowUp() },
                )
            }
        }
        if (paper.pictureFailed) Problem(place, IdeasWords.pictureFailed)
        Problem(place, paper.sendFailure)
        if (isRewording) {
            Quiet(IdeasWords.replaces)
            OuroButton(IdeasWords.leaveIt, onPress = ideas::backToBoard, Modifier.ideaButton(isOff = state.isSending), variant = OuroVariant.Plain)
        } else if (hasWords) {
            Quiet(ideas.beforeSend)
        }
    }
}

/** The words. A screen reader hears one question, [spoken], and not each [question] that comes by. */
@Composable
private fun Field(words: String, question: String?, spoken: String?, isReadOnly: Boolean, modifier: Modifier, onChange: (String) -> Unit, onSend: () -> Unit) {
    val colors = Ouro.look.colors
    val hand = handwriting()
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        words, onChange,
        modifier
            .fillMaxWidth()
            .heightIn(min = OuroMinTarget)
            .onFocusChanged { focused = it.isFocused }
            .tabMovesFocus(LocalFocusManager.current)
            .onPreviewKeyEvent {
                val sends = (it.key == Key.Enter || it.key == Key.NumPadEnter) && (it.isCtrlPressed || it.isMetaPressed)
                if (sends && it.type == KeyEventType.KeyDown) onSend()
                sends
            }
            .semantics {
                contentDescription = IdeasWords.yourIdea
                if (words.isEmpty() && spoken != null) stateDescription = spoken
            }
            .drawBehind {
                val line = (if (focused) 2.dp else 1.dp).toPx()
                drawLine(if (focused) colors.ring else colors.input, Offset(0f, size.height - line / 2), Offset(size.width, size.height - line / 2), line)
            },
        readOnly = isReadOnly,
        textStyle = hand,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        minLines = 2,
        maxLines = 8,
        cursorBrush = SolidColor(PinRed),
        decorationBox = { inner ->
            Box(Modifier.padding(bottom = 6.dp)) {
                if (words.isEmpty() && question != null) {
                    BasicText(question, Modifier.unheard, style = hand.copy(color = OuroColor.readable(colors.mutedForeground, Ouro.surface, Ouro.look.textContrast), fontWeight = FontWeight.Normal))
                }
                inner()
            }
        },
    )
}

@Composable
private fun ArrowUp() {
    val paper = Ouro.look.colors.primaryForeground
    Canvas(Modifier.size(18.dp)) {
        val unit = size.width / 24
        fun line(x1: Int, y1: Int, x2: Int, y2: Int) = drawLine(paper, Offset(x1 * unit, y1 * unit), Offset(x2 * unit, y2 * unit), 2 * unit, StrokeCap.Round)
        line(12, 19, 12, 5)
        line(5, 12, 12, 5)
        line(12, 5, 19, 12)
    }
}
