// Where keyboard focus goes (core's focus.order and focus.returns claims): what the panels, the menus and the lists share.
// A surface that closes gives focus back to the control that had it, or to what took that control's place.
package bot.ouro.ui.hx

import android.view.View
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull

/**
 * The control that had keyboard focus in a window at one moment, the controls before it, and the layouts it was in, from
 * the inside out. [restore] gives focus back to it or, when it is gone, to what took its place: in the innermost of those
 * layouts that still holds a control, such as the list its row was in, the next control, or the one before when it was last.
 */
internal class OuroFocusPlace private constructor(private val view: View, private val held: Int, private val before: List<Int>, private val within: List<Int>) {
    /**
     * Focuses the control or what took its place, unless focus was moved somewhere else already. [lost] says that the
     * control with focus went away, by default when the held one did: Android then focuses the window's first control,
     * which nobody chose, so that doesn't count as moved. [prefer] says what to try first.
     */
    fun restore(prefer: ((SemanticsNode) -> Boolean)? = null, lost: Boolean? = null) {
        val stops = stops(view)
        val now = stops.indexOfFirst(::isFocused)
        if (now > 0 || now == 0 && !(lost ?: stops.none { it.id == held })) return
        if (stops.firstOrNull { it.id == held }?.let(::focus) == true) return
        val at = before.firstNotNullOfOrNull { id -> stops.indexOfFirst { it.id == id }.takeIf { it >= 0 } } ?: -1
        val around = stops.drop(at + 1) + stops.take(at + 1).asReversed()
        val layouts = around.associateWith { layouts(it).toSet() }
        val nearest = (within.flatMap { l -> around.filter { l in layouts.getValue(it) } } + around).distinct()
        val first = if (prefer == null) emptyList() else nearest.filter(prefer)
        (first + nearest).any(::focus)
    }

    companion object {
        /** The place that has focus in [view]'s window now, or null when nothing does, as when a person uses touch. */
        fun of(view: View): OuroFocusPlace? {
            val stops = stops(view)
            val at = stops.indexOfFirst(::isFocused)
            return if (at < 0) null else OuroFocusPlace(view, stops[at].id, stops.take(at).map { it.id }.asReversed(), layouts(stops[at]))
        }

        /** Focuses the first control in [view]'s window that takes focus. */
        fun first(view: View): Boolean = stops(view).any(::focus)

        /** Whether no control in [view]'s window was given focus: none has it, or only the first, where Android puts it when the one that had it goes. */
        fun adrift(view: View): Boolean = stops(view).indexOfFirst(::isFocused) <= 0

        /** Whether anything in [view]'s window has keyboard focus. */
        fun held(view: View): Boolean = stops(view).any(::isFocused)

        /** Whether a text box in [view]'s window has keyboard focus. */
        fun inTextBox(view: View): Boolean = stops(view).any { isFocused(it) && it.config.contains(SemanticsActions.SetText) }

        private fun isFocused(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Focused) == true

        private fun focus(node: SemanticsNode) = node.config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke() == true

        private fun layouts(node: SemanticsNode) = generateSequence(node.layoutInfo.parentInfo) { it.parentInfo }.map { it.semanticsId }.toList()

        // Compose keeps its focus targets to itself; its semantics tree lists every control that takes focus, the app's own included,
        // in the order Tab follows.
        private fun stops(view: View): List<SemanticsNode> {
            val found = mutableListOf<SemanticsNode>()
            fun walk(node: SemanticsNode) {
                if (node.config.contains(SemanticsProperties.Focused)) found += node
                node.children.forEach(::walk)
            }
            (view as? RootForTest)?.semanticsOwner?.unmergedRootSemanticsNode?.let(::walk)
            return found
        }
    }
}

/**
 * While it is in the composition, remembers what has focus in this window; when it leaves, gives focus back there or to what
 * took its place. [inside] is for a surface in the page's own window: whether focus was in it when it left.
 */
@Composable
internal fun OuroFocusReturn(prefer: ((SemanticsNode) -> Boolean)? = null, inside: OuroFocusInside? = null) {
    val view = LocalView.current
    val first by rememberUpdatedState(prefer)
    DisposableEffect(view) {
        val place = OuroFocusPlace.of(view)
        // After the frame that takes the surface away, and with it whatever its action removed.
        onDispose {
            inside?.left = true
            place?.let { p -> view.post { p.restore(first, inside?.held) } }
        }
    }
}

/** Follows whether focus is inside a surface, and still says so once the surface and what had focus in it are gone. */
internal class OuroFocusInside(private val view: View) {
    var held = false
        private set
    var left = false
    private var now = false

    // What leaves loses focus as it goes, so a loss counts only once the surface has outlived it.
    val modifier = Modifier.onFocusChanged {
        now = it.hasFocus
        if (now) held = true else view.post { if (!left) held = now }
    }.focusGroup()
}

/** Tab and Shift+Tab move focus on, where a text box of several lines would write a tab. */
internal fun Modifier.tabMovesFocus(focus: FocusManager): Modifier = onPreviewKeyEvent { e ->
    if (e.key != Key.Tab || e.isCtrlPressed || e.isAltPressed || e.isMetaPressed) return@onPreviewKeyEvent false
    if (e.type == KeyEventType.KeyDown) focus.moveFocus(if (e.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
    true
}

/**
 * Enter, Space or a D-pad's centre presses the control that has focus. It presses when the key comes up, as Compose's
 * clickable does, so a held key never reaches what the press opened.
 */
internal fun Modifier.pressKeys(keys: Set<Key> = PressKeys, onPress: () -> Unit): Modifier = this then PressKeysElement(keys, onPress)

private class PressKeysElement(val keys: Set<Key>, val onPress: () -> Unit) : ModifierNodeElement<PressKeysNode>() {
    override fun create() = PressKeysNode(keys, onPress)
    override fun update(node: PressKeysNode) { node.keys = keys; node.onPress = onPress }
    override fun equals(other: Any?) = other is PressKeysElement && other.keys == keys && other.onPress === onPress
    override fun hashCode() = onPress.hashCode()
    override fun InspectorInfo.inspectableProperties() { name = "pressKeys" }
}

private class PressKeysNode(var keys: Set<Key>, var onPress: () -> Unit) : Modifier.Node(), KeyInputModifierNode {
    private val down = mutableSetOf<Key>()

    override fun onPreKeyEvent(event: KeyEvent) = false

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.key !in keys) return false
        return when (event.type) {
            KeyEventType.KeyDown -> { down += event.key; true }
            KeyEventType.KeyUp -> down.remove(event.key).also { if (it) onPress() }
            else -> false
        }
    }

    override fun onDetach() = down.clear()
}

/** The keys that press a control. */
internal val PressKeys = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)
