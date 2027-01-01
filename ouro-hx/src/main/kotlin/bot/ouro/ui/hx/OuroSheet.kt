// Core's Sheet spec (vendor/core/components/sheet.spec.json), in Compose.
package bot.ouro.ui.hx

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp

/**
 * A panel from an edge of the screen, named by its [title] like [OuroDialog]: a pane title, a heading unless
 * [hideTitle], and a Close button. A [modal] sheet sits on a scrim, keeps focus inside and closes on back, Escape, a press
 * outside ([closeOnOutsidePress], default true) or a drag toward its [side]; a sheet that isn't modal has no scrim, leaves
 * focus where it was, comes after the page for the keyboard, closes on Escape inside it, and doesn't close on an outside
 * press unless asked. Put a non-modal sheet last in the Box that fills the screen. When a sheet closes, focus goes back to
 * what opened it, or to what took its place, unless focus had already moved out of the sheet.
 * As a modal sheet opens, TalkBack says its title and then its [description]; TalkBack's dismiss action closes any sheet as
 * Escape does.
 * Under Remove animations it arrives with no slide.
 */
@Composable
fun OuroSheet(
    open: Boolean,
    onClose: (OuroCloseReason) -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    hideTitle: Boolean = false,
    description: String? = null,
    closeLabel: String = "Close",
    closeOnOutsidePress: Boolean? = null,
    side: OuroSide = OuroSide.Bottom,
    modal: Boolean = true,
    footer: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null,
) {
    OuroSheetWindow(
        "sheet", open, onClose, title, modifier, hideTitle, description, closeLabel, closeOnOutsidePress, side, modal, footer, content,
    )
}

@Composable
internal fun OuroEmojiPickerSheet(
    open: Boolean,
    onClose: (OuroCloseReason) -> Unit,
    title: String,
    closeLabel: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    OuroSheetWindow(
        panelKind = "emoji-picker",
        open = open,
        onClose = onClose,
        title = title,
        modifier = modifier,
        hideTitle = true,
        description = null,
        closeLabel = closeLabel,
        closeOnOutsidePress = null,
        side = OuroSide.Bottom,
        modal = true,
        footer = null,
        content = content,
    )
}

@Composable
private fun OuroSheetWindow(
    panelKind: String,
    open: Boolean,
    onClose: (OuroCloseReason) -> Unit,
    title: String,
    modifier: Modifier,
    hideTitle: Boolean,
    description: String?,
    closeLabel: String,
    closeOnOutsidePress: Boolean?,
    side: OuroSide,
    modal: Boolean,
    footer: (@Composable () -> Unit)?,
    content: (@Composable () -> Unit)?,
) {
    if (!open) return
    val outside = closeOnOutsidePress ?: modal
    val alignment = when (side) {
        OuroSide.Top -> Alignment.TopCenter
        OuroSide.Bottom -> Alignment.BottomCenter
        OuroSide.Left -> Alignment.CenterStart
        OuroSide.Right -> Alignment.CenterEnd
    }
    val vertical = side == OuroSide.Top || side == OuroSide.Bottom
    val shaped = if (vertical) Modifier.fillMaxWidth() else Modifier.fillMaxHeight().widthIn(max = 360.dp)
    if (modal) {
        OuroModalWindow(
            onEscape = { onClose(OuroCloseReason.Escape) },
            onOutside = if (outside) ({ onClose(OuroCloseReason.OutsidePress) }) else null,
            alignment = alignment,
        ) { enter ->
            val scroll = rememberScrollState()
            OuroSheetPanel(
                title, hideTitle, description, closeLabel, { onClose(OuroCloseReason.CloseButton) }, side,
                modifier.then(shaped)
                    .graphicsLayer {
                        val away = (1f - enter) * (if (vertical) size.height else size.width)
                        val sign = if (side == OuroSide.Bottom || side == OuroSide.Right) 1f else -1f
                        if (vertical) translationY = sign * away else translationX = sign * away
                    }
                    .dragToDismiss(side) { onClose(OuroCloseReason.Drag) }
                    .consumePresses(),
                footer, content, scroll, onDismiss = { onClose(OuroCloseReason.Escape) }, panelKind = panelKind,
            )
        }
    } else {
        OuroBeside(
            onEscape = { onClose(OuroCloseReason.Escape) },
            onOutside = if (outside) ({ onClose(OuroCloseReason.OutsidePress) }) else null,
            alignment = alignment,
        ) {
            val enter = rememberEnter()
            OuroSheetPanel(
                title, hideTitle, description, closeLabel, { onClose(OuroCloseReason.CloseButton) }, side,
                modifier.then(shaped).graphicsLayer {
                    val away = (1f - enter) * (if (vertical) size.height else size.width)
                    val sign = if (side == OuroSide.Bottom || side == OuroSide.Right) 1f else -1f
                    if (vertical) translationY = sign * away else translationX = sign * away
                }.dragToDismiss(side) { onClose(OuroCloseReason.Drag) },
                footer, content, rememberScrollState(), onDismiss = { onClose(OuroCloseReason.Escape) }, panelKind = panelKind,
            )
        }
    }
}

/** The Sheet's panel, drawn in place: what [OuroSheet] puts in its window. */
@Composable
internal fun OuroSheetPanel(
    title: String,
    hideTitle: Boolean,
    description: String?,
    closeLabel: String,
    onClose: () -> Unit,
    side: OuroSide,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null,
    scroll: ScrollState? = null,
    onDismiss: () -> Unit = onClose,
    panelKind: String = "sheet",
) {
    val look = Ouro.look
    val c = look.colors
    val surface = c.popover
    val r = look.radius
    val shape = when (side) {
        OuroSide.Bottom -> RoundedCornerShape(topStart = r, topEnd = r)
        OuroSide.Top -> RoundedCornerShape(bottomStart = r, bottomEnd = r)
        OuroSide.Left -> RoundedCornerShape(topEnd = r, bottomEnd = r)
        OuroSide.Right -> RoundedCornerShape(topStart = r, bottomStart = r)
    }
    val handle = side == OuroSide.Bottom
    val handleColor = c.mutedForeground.copy(alpha = 0.5f)
    OuroPanel(
        panelKind,
        modifier.background(surface, shape).border(1.dp, c.border, shape)
            // The drag handle: a 36 dp bar, only a picture; the Close button is how a screen reader closes the sheet.
            .drawBehind {
                if (handle) drawRoundRect(handleColor, Offset((size.width - 36.dp.toPx()) / 2f, 10.dp.toPx()), Size(36.dp.toPx(), 4.dp.toPx()), CornerRadius(2.dp.toPx()))
            }
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp, top = if (handle) 28.dp else 24.dp),
        title, hideTitle, description, closeLabel, onClose, onDismiss, surface, scroll, footer, content,
    )
}
