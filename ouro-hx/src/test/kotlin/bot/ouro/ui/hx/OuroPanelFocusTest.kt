// As a window gains focus, Android has a screen reader say whatever in it already holds focus. A panel's title comes first only
// when nothing in the panel has taken focus by then.
package bot.ouro.ui.hx

import android.view.ViewTreeObserver
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Before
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

    private var open by mutableStateOf(false)

    /** Whether something in the panel already held focus, each time its window gained it. */
    private val held = mutableListOf<Boolean>()

    @Before
    fun a_keyboard_is_in_use() = InstrumentationRegistry.getInstrumentation().setInTouchMode(false)

    @Composable
    private fun Field() {
        val view = LocalView.current
        DisposableEffect(view) {
            val gained = ViewTreeObserver.OnWindowFocusChangeListener { if (it) held += view.hasFocus() }
            view.viewTreeObserver.addOnWindowFocusChangeListener(gained)
            onDispose { view.viewTreeObserver.removeOnWindowFocusChangeListener(gained) }
        }
        BasicTextField("Lemon orzo", {}, Modifier.testTag("field"))
    }

    private fun opensWithFocusOnTheField(panel: @Composable () -> Unit) {
        rule.setContent { panel() }
        rule.runOnIdle { open = true }
        rule.onNodeWithTag("field").assertIsFocused()
        assertEquals("the panel held focus as its window gained it", listOf(false), rule.runOnIdle { held.toList() })
    }

    @Test
    fun a_dialog_holds_no_focus_until_its_window_has_it() = opensWithFocusOnTheField { OuroDialog(open, {}, "Edit recipe", description = "Change the title and the notes.", content = { Field() }) }

    @Test
    fun a_sheet_holds_no_focus_until_its_window_has_it() = opensWithFocusOnTheField { OuroSheet(open, {}, "Edit recipe", content = { Field() }) }
}
