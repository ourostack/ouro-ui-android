// As a window gains focus, Android has a screen reader say whatever in it already holds focus, which can come before a panel's title.
// A panel sends no such event as it opens or when somebody comes back to it, and still puts focus where it did.
package bot.ouro.ui.hx

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import bot.ouro.ui.hx.composed.OuroComposed
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowViewRootImpl

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h1000dp")
class OuroPanelFocusTest {
    @get:Rule
    val rule = createComposeRule()

    private val manager = shadowOf(ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java))
    private var open by mutableStateOf(false)

    @Before
    fun a_screen_reader_is_on() {
        manager.setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
        manager.setEnabled(true)
        manager.setTouchExplorationEnabled(true)
        touch(false)
    }

    private fun touch(on: Boolean) = InstrumentationRegistry.getInstrumentation().setInTouchMode(on)

    /** How often Android told a screen reader what holds focus because the window gained it. Compose's own focus events name a class; these don't. */
    private fun fromTheWindow() = rule.runOnIdle {
        manager.sentAccessibilityEvents.count { it.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED && it.className == null }
    }

    /**
     * Opens [panel] and checks that its window's focus tells a screen reader nothing, then and on coming back. Robolectric
     * gives a dialog's window no focus by itself, so this does, once a screen reader has read the focused control: until then Compose tells Android of none.
     */
    private fun opensQuietly(panel: @Composable () -> Unit) {
        rule.setContent { panel() }
        rule.runOnIdle { open = true }
        val focused = rule.onNode(isFocused()).fetchSemanticsNode()
        rule.runOnIdle { (focused.root as ViewRootForTest).view.accessibilityNodeProvider.createAccessibilityNodeInfo(focused.id) }
        val window = Shadow.extract<ShadowViewRootImpl>(ShadowDialog.getLatestDialog().window!!.decorView.parent)
        rule.runOnIdle { window.callWindowFocusChanged(true) }
        assertEquals("told as the panel opened", 0, fromTheWindow())
        rule.runOnIdle { window.callWindowFocusChanged(false) }
        rule.runOnIdle { window.callWindowFocusChanged(true) }
        assertEquals("told on coming back", 0, fromTheWindow())
    }

    @Composable
    private fun Field(tag: String, asks: Boolean = false) {
        val requester = remember { FocusRequester() }
        BasicTextField(tag, {}, Modifier.testTag(tag).focusRequester(requester))
        if (asks) LaunchedEffect(Unit) { requester.requestFocus() }
    }

    @Test
    fun a_dialog_opened_by_keyboard() {
        opensQuietly { OuroDialog(open, {}, "Edit recipe", description = "Change the title and the notes.", content = { Field("Lemon orzo") }) }
        rule.onNodeWithTag("Lemon orzo").assertIsFocused()
    }

    @Test
    fun a_sheet_opened_by_keyboard() {
        opensQuietly { OuroSheet(open, {}, "Edit recipe", content = { Field("Lemon orzo") }) }
        rule.onNodeWithTag("Lemon orzo").assertIsFocused()
    }

    @Test
    fun a_confirm_dialog_opened_by_keyboard() {
        opensQuietly { OuroConfirmDialog(open, {}, {}, "Delete recipe?", "Delete") }
        rule.onNode(isFocused()).assert(hasText("Cancel"))
    }

    @Test
    fun a_composed_confirm_opened_by_keyboard() {
        opensQuietly { if (open) ConfirmSheet(OuroComposed.ConfirmSheet("Share recipe", "Send it to a friend.", emptyList()), {}, {}) }
        rule.onNode(isFocused()).assert(hasText("Cancel"))
    }

    @Test
    fun a_dialog_opened_by_touch_whose_field_asks_for_focus() {
        touch(true)
        opensQuietly { OuroDialog(open, {}, "Edit recipe", content = { Column { Field("Title"); Field("Notes", asks = true) } }) }
        rule.onNodeWithTag("Notes").assertIsFocused()
    }
}
