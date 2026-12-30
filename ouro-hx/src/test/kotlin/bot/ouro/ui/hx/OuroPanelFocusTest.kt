// As a window gains focus, Android has a screen reader say whatever in it already holds focus. A panel's title comes first only
// when nothing in the panel has taken focus by then.
package bot.ouro.ui.hx

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h1000dp")
class OuroPanelFocusTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var modes: InputModeManager
    private var open by mutableStateOf(false)

    /** Whether the panel's window had focus, each time the field took it. */
    private val taken = mutableListOf<Boolean>()

    @Composable
    private fun Field() {
        val view = LocalView.current
        BasicTextField("Lemon orzo", {}, Modifier.testTag("field").onFocusChanged { if (it.isFocused) taken += view.hasWindowFocus() })
    }

    private fun opensWithFocusOnTheField(panel: @Composable () -> Unit) {
        rule.setContent {
            val now = LocalInputModeManager.current
            SideEffect { modes = now }
            OuroButton("Edit recipe", onPress = {})
            panel()
        }
        rule.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
        rule.runOnIdle { open = true }
        rule.onNodeWithTag("field").assertIsFocused()
        assertEquals("the window had focus each time the field took it", listOf(true), rule.runOnIdle { taken.toList() })
    }

    @Test
    fun a_dialog_takes_focus_only_once_its_window_has_it() = opensWithFocusOnTheField { OuroDialog(open, {}, "Edit recipe", description = "Change the title and the notes.", content = { Field() }) }

    @Test
    fun a_sheet_takes_focus_only_once_its_window_has_it() = opensWithFocusOnTheField { OuroSheet(open, {}, "Edit recipe", content = { Field() }) }
}
