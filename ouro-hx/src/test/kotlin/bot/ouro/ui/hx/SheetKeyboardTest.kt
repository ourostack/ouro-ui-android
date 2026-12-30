package bot.ouro.ui.hx

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h1000dp")
class SheetKeyboardTest {
    @get:Rule
    val rule = createComposeRule()
    @get:Rule
    val result = object : TestWatcher() {
        override fun succeeded(description: Description) {
            if (description.methodName == "beside_page_fails_when_close_swallows_shift_tab") {
                println("sheet/beside-page (Shift+Tab swallowed): FAIL")
            }
        }
    }

    @Before
    fun a_keyboard_is_in_use() = InstrumentationRegistry.getInstrumentation().setInTouchMode(false)

    @Test
    fun beside_page_passes_both_ways() {
        val keyboard = KeyboardChecks(rule)
        rule.setContent { keyboard.Stage() }

        assertEquals(emptyList<String>(), keyboard.order("sheet", only = "beside-page").filter { !it.first }.map { it.second })
    }

    @Test
    fun beside_page_fails_when_close_swallows_shift_tab() {
        var swallowed = false
        val keyboard = KeyboardChecks(rule, Modifier.onPreviewKeyEvent {
            (it.type == KeyEventType.KeyDown && it.key == Key.Tab && it.isShiftPressed).also { eaten -> if (eaten) swallowed = true }
        })
        rule.setContent { keyboard.Stage() }

        val wrong = keyboard.order("sheet", only = "beside-page").filter { !it.first }.map { it.second }
        assertTrue("Shift+Tab reached Close", swallowed)
        assertEquals(1, wrong.size)
        assertTrue(wrong.single(), wrong.single().contains("Shift+Tab") && wrong.single().contains("ends on Close"))
    }

    @Test
    fun page_behind_beside_sheet_can_be_pressed() {
        var pressed = false
        var open by mutableStateOf(true)
        rule.setContent {
            OuroTheme(reduceMotion = true) {
                Box(Modifier.fillMaxSize()) {
                    OuroButton("Page action", { pressed = true }, Modifier.testTag("page-action"))
                    OuroSheet(open, { open = false }, "Preview", side = OuroSide.Right, modal = false)
                }
            }
        }

        rule.onNodeWithTag("page-action").performTouchInput { click() }
        rule.runOnIdle { assertTrue("the page receives the press", pressed) }
        rule.onNodeWithTag("sheet.close").assertExists()
    }
}
