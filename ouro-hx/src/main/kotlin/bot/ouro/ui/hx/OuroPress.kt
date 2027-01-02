// How a press arrived (core's press event): a pointer, the keyboard or assistive technology. Every origin does the same
// thing; only an action's record keeps it.
package bot.ouro.ui.hx

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoundEffect
import androidx.compose.ui.platform.SoundEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import bot.ouro.ui.actions.OuroPressOrigin

/**
 * How the press being handled now arrived. A button given an action passes it on for you. To run an action from another
 * callback, read [origin] first, before you launch a coroutine:
 *
 * ```
 * onConfirm = {
 *     val origin = OuroPress.origin ?: OuroPressOrigin.Pointer
 *     scope.launch { DeleteRecipe.press(input, origin) }
 * }
 * ```
 */
object OuroPress {
    /**
     * The origin of the press whose callback is running: an [OuroButton]'s, a pressable [OuroItem]'s, an [OuroSwitch]'s, an
     * [OuroSwipeAction]'s, or a dialog's button, Escape in a dialog or a screen reader's dismiss. Null at any other time and in other components' callbacks, where nothing
     * says how the press arrived.
     */
    var origin: OuroPressOrigin? = null
        private set

    // Presses are handled on the main thread.
    internal fun by(from: OuroPressOrigin, press: () -> Unit) {
        val outer = origin
        origin = from
        try {
            press()
        } finally {
            origin = outer
        }
    }
}

/** Whether the press a control is about to be told of came from a key: [tellsOrigin] watches, and the control's own handler calls [press]. */
internal class PressSource {
    var sound: SoundEffect? = null
    var focused = false
    var keyUp = false

    fun press(onPress: () -> Unit) {
        val from = if (keyUp) OuroPressOrigin.Keyboard else OuroPressOrigin.Pointer
        keyUp = false
        OuroPress.by(from, onPress)
    }
}

@Composable
internal fun rememberPressSource(): PressSource = remember { PressSource() }.also { it.sound = LocalSoundEffect.current }

/**
 * Goes before Compose's `clickable` or `toggleable`, which tell their handler nothing about what pressed them. The
 * accessibility click runs [onPress] from here, and a key coming up is seen on its way to the control, which presses in
 * that same event.
 */
internal fun Modifier.tellsOrigin(source: PressSource, enabled: Boolean = true, hint: String? = null, onPress: () -> Unit): Modifier = this
    // Outside the control, so this click action is the one its node keeps.
    .semantics {
        onClick(hint) {
            if (enabled) {
                // As the control's own click action does.
                source.sound?.playClickSound()
                OuroPress.by(OuroPressOrigin.AssistiveTechnology, onPress)
            }
            enabled
        }
    }
    // Only a key for this control: one for a control inside it is that one's press.
    .onFocusChanged { source.focused = it.isFocused }
    .onPreviewKeyEvent { e ->
        source.keyUp = source.focused && e.type == KeyEventType.KeyUp && e.key in PressKeys
        false
    }
    // Reached only when the control didn't press.
    .onKeyEvent {
        source.keyUp = false
        false
    }

/** Compose's `clickable` as a button, whose [onPress] can read [OuroPress.origin]. */
@Composable
internal fun Modifier.pressable(interaction: MutableInteractionSource, enabled: Boolean = true, hint: String? = null, onPress: () -> Unit): Modifier {
    val source = rememberPressSource()
    return this
        .tellsOrigin(source, enabled, hint, onPress)
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClickLabel = hint) { source.press(onPress) }
}
