// The menu SwipeActions and Reorderable open: a list of words in a window of its own. Nothing here is public.
package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

/**
 * A menu of [labels] at the end of the control that opened it. Focus starts on the first, the arrow keys move, Enter or
 * Space calls [onChoose] with its place, and Escape, back or a press outside only closes it. Every way it closes gives
 * focus back to what had it, or to what took its place, trying the controls [prefer] picks first.
 */
@Composable
internal fun OuroMenu(labels: List<String>, minWidth: Dp, onClose: () -> Unit, onChoose: (Int) -> Unit, prefer: ((SemanticsNode) -> Boolean)? = null) {
    OuroFocusReturn(prefer)
    val look = Ouro.look
    val c = look.colors
    val shape = RoundedCornerShape(look.radius)
    val textColor = OuroColor.readable(c.popoverForeground, c.popover, look.textContrast)
    val ring = OuroColor.push(c.ring, c.popover, OuroColor.INCREASED_LINE_CONTRAST)
    Popup(alignment = Alignment.BottomEnd, onDismissRequest = onClose, properties = PopupProperties(focusable = true)) {
        val first = remember { FocusRequester() }
        // The window takes focus once it is on screen, a frame after it is composed.
        LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
        Column(
            Modifier
                .sizeIn(minWidth = minWidth)
                .background(c.popover, shape)
                .border(1.dp, c.border, shape)
                .padding(vertical = 4.dp)
                .onPreviewKeyEvent { e -> (e.key == Key.Escape && e.type == KeyEventType.KeyDown).also { if (it) onClose() } },
        ) {
            labels.forEachIndexed { i, label ->
                val interaction = remember { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                Box(
                    Modifier
                        .fillMaxWidth()
                        .sizeIn(minHeight = OuroMinTarget)
                        .then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                        .then(if (focused) Modifier.border(2.dp, ring, shape) else Modifier)
                        .clickable(interactionSource = interaction, indication = null, role = Role.Button) { onClose(); onChoose(i) }
                        .semantics(mergeDescendants = true) { contentDescription = label }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicText(label, Modifier.clearAndSetSemantics {}, style = TextStyle(color = textColor, fontSize = 16.sp, lineHeight = 22.sp))
                }
            }
        }
    }
}
