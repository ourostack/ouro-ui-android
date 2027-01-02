// Core's ConfirmDialog spec (vendor/core/components/confirm-dialog.spec.json), in Compose.
package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import bot.ouro.ui.actions.OuroAction
import bot.ouro.ui.actions.OuroConfirm

/**
 * A question that needs a yes before something happens. [confirmLabel] is the action ("Delete"), never "OK". Focus starts
 * on Cancel, the first control in the panel; Cancel, back and Escape call [onClose], and an outside press never does. When
 * it closes, focus goes back to what opened it, or to what took its place when the confirmed action took that away. While [busy] the confirm button keeps
 * its width and can't be pressed again, and Cancel still closes. A screen reader hears the [description] as the question
 * opens and again when it changes, such as when the action failed. Use [OuroDialog] for anything that isn't a yes or no.
 */
@Composable
fun OuroConfirmDialog(
    open: Boolean,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    title: String,
    confirmLabel: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    cancelLabel: String = "Cancel",
    tone: OuroTone = OuroTone.Primary,
    busy: Boolean = false,
) {
    if (open) OuroConfirmWindow(onConfirm, onClose, title, confirmLabel, modifier, description, cancelLabel, tone, busy)
}

/** [OuroConfirmDialog] while it is open. [spoken] is what a screen reader says for the title. */
@Composable
internal fun OuroConfirmWindow(
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    title: String,
    confirmLabel: String,
    modifier: Modifier,
    description: String?,
    cancelLabel: String,
    tone: OuroTone,
    busy: Boolean,
    spoken: String? = null,
) {
    OuroModalWindow(onEscape = onClose, onOutside = null, alignment = Alignment.Center) { enter ->
        OuroConfirmPanel(
            title, description, confirmLabel, cancelLabel, tone, busy, onConfirm, onClose,
            modifier.padding(16.dp).widthIn(max = 512.dp).fillMaxWidth().graphicsLayer {
                alpha = enter
                scaleX = 0.95f + 0.05f * enter
                scaleY = 0.95f + 0.05f * enter
            }.consumePresses(),
            scrolls = true,
            spoken = spoken,
        )
        val said = changeToSay(description.orEmpty())
        Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; text = AnnotatedString(said) })
    }
}

/**
 * A ConfirmDialog for a declared action: the question is the action's confirm text, worded as the built-in confirmation
 * words it ([OuroConfirm.confirmText]: the `confirm` in [confirmTexts], else the action's description), and the confirm
 * button is the action's label. Run the action in [onConfirm] (for example `action.press(input, origin)`, with [OuroPress.origin] read first), setting [busy] while it runs.
 */
@Composable
fun OuroConfirmDialog(
    action: OuroAction<*, *>,
    open: Boolean,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    confirmTexts: Map<String, String> = emptyMap(),
    title: String = action.label,
    cancelLabel: String = "Cancel",
    tone: OuroTone = OuroTone.Primary,
    busy: Boolean = false,
) = OuroConfirmDialog(open, onConfirm, onClose, title, action.label, modifier, OuroConfirm.confirmText(action, confirmTexts), cancelLabel, tone, busy)

/** The ConfirmDialog's panel, drawn in place: what [OuroConfirmDialog] puts in its window. */
@Composable
internal fun OuroConfirmPanel(
    title: String,
    description: String?,
    confirmLabel: String,
    cancelLabel: String,
    tone: OuroTone,
    busy: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    scrolls: Boolean = false,
    spoken: String? = null,
) {
    val look = Ouro.look
    val surface = look.colors.popover
    val shape = RoundedCornerShape(look.radius)
    OuroPanel(
        "confirm-dialog",
        modifier.background(surface, shape).border(1.dp, look.colors.border, shape).padding(24.dp),
        title, false, description, null, onCancel, onCancel, surface,
        if (scrolls) rememberScrollState() else null,
        spoken = spoken,
        footer = {
            OuroButton(cancelLabel, onPress = onCancel, modifier = Modifier.testTag("confirm-dialog.cancel"), tone = OuroTone.Secondary, variant = OuroVariant.Outline)
            OuroButton(confirmLabel, onPress = onConfirm, modifier = Modifier.testTag("confirm-dialog.confirm"), tone = tone, busy = busy)
        },
    )
}
