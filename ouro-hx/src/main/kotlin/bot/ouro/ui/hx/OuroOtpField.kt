package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import bot.ouro.ui.hx.ouroTextStyle as TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private const val OTP_CHANGE_DELAY_MILLIS = 500L
private const val OTP_MAX_EDIT = 999_999_999_999_999L

private fun otpDigits(value: String) = buildString {
    for (char in value) char.digitToIntOrNull()?.let { append(('0'.code + it).toChar()) }
}

private fun insertedOtpText(before: TextFieldValue, after: String): String {
    val start = before.selection.min
    val end = before.selection.max
    val prefixText = before.text.substring(0, start)
    val suffixText = before.text.substring(end)
    if (after.length >= prefixText.length + suffixText.length && after.startsWith(prefixText) && after.endsWith(suffixText)) {
        return after.substring(prefixText.length, after.length - suffixText.length)
    }
    val previous = before.text
    var prefix = 0
    while (prefix < previous.length && prefix < after.length && previous[prefix] == after[prefix]) prefix++
    var suffix = 0
    while (suffix < previous.length - prefix && suffix < after.length - prefix && previous[previous.lastIndex - suffix] == after[after.lastIndex - suffix]) suffix++
    return after.substring(prefix, after.length - suffix)
}

private fun otpCursor(value: String, index: Int) =
    value.take(index.coerceIn(0, value.length)).count { it.digitToIntOrNull() != null }.coerceAtMost(6)

@Composable
internal fun ScreenOtpField(
    id: String,
    props: Map<String, Any?>,
    focus: FocusRequester,
    onChange: (text: String, edit: Long, immediate: Boolean) -> Unit,
    flushChanges: () -> Unit,
) {
    val incomingText = props["text"] as? String ?: ""
    val incomingEdit = (props["edit"] as? String)?.toLongOrNull() ?: 0L
    var text by remember(id) { mutableStateOf(incomingText) }
    var edit by remember(id) { mutableLongStateOf(incomingEdit) }
    var dirty by remember(id) { mutableStateOf(false) }
    val send by rememberUpdatedState(onChange)
    val flush by rememberUpdatedState(flushChanges)

    SideEffect {
        if (incomingEdit == edit) {
            text = incomingText
            dirty = false
        }
    }
    LaunchedEffect(edit, dirty) {
        if (dirty) {
            delay(OTP_CHANGE_DELAY_MILLIS)
            flush()
            dirty = false
        }
    }
    DisposableEffect(id) {
        onDispose { flush() }
    }

    OuroOtpField(
        label = props["label"] as String,
        value = text,
        onValueChange = { typed ->
            if (typed.length > 6 || typed == text || edit >= OTP_MAX_EDIT) return@OuroOtpField
            text = typed
            edit += 1
            dirty = typed.length < 6
            send(typed, edit, typed.length == 6)
        },
        modifier = Modifier,
        description = props["description"] as? String,
        error = props["error"] as? String,
        required = props["required"] == true,
        hideLabel = props["hideLabel"] == true,
        enabled = props["disabled"] != true,
        focus = focus,
        testTag = "screen.$id",
    )
}

@Composable
internal fun OuroOtpField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    error: String? = null,
    required: Boolean = false,
    hideLabel: Boolean = false,
    enabled: Boolean = true,
    focus: FocusRequester? = null,
    testTag: String? = null,
) {
    val look = Ouro.look
    val colors = look.colors
    val surface = Ouro.surface
    val name = if (required) "$label, required" else label
    val spokenError = error?.takeIf { it.isNotEmpty() }
    val spokenDescription = description?.takeIf { it.isNotEmpty() }
    val spoken = listOfNotNull(spokenError, spokenDescription).joinToString(" ").ifEmpty { null }
    val labelColor = OuroColor.readable(colors.foreground, surface, look.textContrast)
    val textColor = labelColor
    val descriptionColor = OuroColor.readable(colors.mutedForeground, surface, look.textContrast)
    val errorColor = OuroPaint.readable(colors.destructive, surface, colors.foreground, look.textContrast)
    val edge = if (spokenError != null) {
        OuroPaint.readable(colors.destructive, surface, colors.foreground, OuroColor.INCREASED_LINE_CONTRAST)
    } else {
        OuroColor.push(colors.input, surface, OuroColor.INCREASED_LINE_CONTRAST)
    }
    val ring = OuroColor.push(colors.ring, surface, OuroColor.INCREASED_LINE_CONTRAST)
    val shape = RoundedCornerShape(look.radius)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val input = focus ?: remember { FocusRequester() }
    var fieldValue by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    SideEffect {
        if (fieldValue.text != value) fieldValue = TextFieldValue(value, TextRange(value.length))
    }
    OuroNamed("OuroOtpField", label)

    Column(
        modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
            .semantics {
                ouroReport = report(
                    "kind" to "otp-field",
                    "label" to OuroColor.hex(labelColor),
                    "text" to OuroColor.hex(textColor),
                    "description" to OuroColor.hex(descriptionColor),
                    "error" to OuroColor.hex(errorColor),
                    "behind" to OuroColor.hex(surface),
                    "edge" to OuroColor.hex(if (focused) ring else edge),
                    "required" to required,
                    "hasError" to (spokenError != null),
                    "hasNotes" to (spoken != null),
                )
            },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!hideLabel) {
            BasicText(
                buildAnnotatedString {
                    append(label)
                    if (required) withStyle(SpanStyle(color = errorColor)) { append(" *") }
                },
                Modifier.semantics { hideFromAccessibility() }
                    .pointerInput(enabled, input) {
                        if (enabled) detectTapGestures { runCatching { input.requestFocus() } }
                    },
                style = TextStyle(color = labelColor, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
            )
        }
        if (spokenDescription != null) {
            BasicText(spokenDescription, Modifier.semantics { hideFromAccessibility() }, style = TextStyle(color = descriptionColor, fontSize = 14.sp, lineHeight = 20.sp))
        }
        BasicTextField(
            value = fieldValue,
            onValueChange = { updated ->
                val inserted = otpDigits(insertedOtpText(fieldValue, updated.text))
                val fullPaste = updated.text != fieldValue.text && inserted.length == 6
                val digits = if (fullPaste) inserted else otpDigits(updated.text)
                if (digits.length <= 6) {
                    val selection = if (fullPaste) TextRange(digits.length) else TextRange(
                        otpCursor(updated.text, updated.selection.start),
                        otpCursor(updated.text, updated.selection.end),
                    )
                    fieldValue = TextFieldValue(digits, selection)
                    if (digits != value) onValueChange(digits)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .background(surface, shape)
                .border(if (focused) 2.dp else 1.dp, if (focused) ring else edge, shape)
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .focusRequester(input)
                .then(testTag?.let { Modifier.testTag(it) } ?: Modifier)
                .semantics {
                    contentDescription = name
                    contentType = ContentType.SmsOtpCode
                    if (spokenError != null) error(spokenError)
                    if (spoken != null) stateDescription = spoken
                },
            enabled = enabled,
            textStyle = TextStyle(color = textColor, fontSize = 18.sp, lineHeight = 24.sp).copy(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            singleLine = true,
            interactionSource = interaction,
            cursorBrush = SolidColor(textColor),
        )
        if (spokenError != null) {
            BasicText(spokenError, Modifier.semantics { hideFromAccessibility() }, style = TextStyle(color = errorColor, fontSize = 14.sp, lineHeight = 20.sp))
        }
    }
}
