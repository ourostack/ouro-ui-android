// One action pressed by a pointer, by a key and by the accessibility click: the same call each time, and the action's
// record says how each press arrived.
package bot.ouro.ui.hx

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoundEffect
import androidx.compose.ui.platform.SoundEffect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import bot.ouro.ui.actions.OuroAction
import bot.ouro.ui.actions.OuroActionCall
import bot.ouro.ui.actions.OuroConsent
import bot.ouro.ui.actions.OuroDoor
import bot.ouro.ui.actions.OuroPressOrigin
import bot.ouro.ui.actions.OuroPressOrigin.AssistiveTechnology
import bot.ouro.ui.actions.OuroPressOrigin.Keyboard
import bot.ouro.ui.actions.OuroPressOrigin.Pointer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class PressOriginTest {
    @get:Rule
    val rule = createComposeRule()

    private object Add : OuroAction<String, String>("add_item", "Add item", "Adds it to your list.", "Add an item for the person.", OuroConsent.Write, "addItem", null, null)

    private lateinit var modes: InputModeManager

    /** Presses the control each way, and once more by pointer, so an earlier key can't colour a later press. */
    private fun pressEachWay(control: SemanticsNodeInteraction) {
        control.performClick()
        rule.waitForIdle()
        rule.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
        for (key in listOf(Key.Enter, Key.Spacebar, Key.DirectionCenter)) {
            control.performSemanticsAction(SemanticsActions.RequestFocus)
            control.performKeyInput { pressKey(key) }
            rule.waitForIdle()
        }
        control.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        control.performClick()
        rule.waitForIdle()
    }

    private val eachWay = listOf(Pointer, Keyboard, Keyboard, Keyboard, AssistiveTechnology, Pointer)

    @Test
    fun every_origin_makes_the_same_call_and_the_record_says_which_it_was() {
        val inputs = mutableListOf<String>()
        val record = mutableListOf<OuroActionCall>()
        Add.perform = { inputs += it; "ok" }
        Add.called = { call, _ -> record += call }
        rule.setContent {
            modes = LocalInputModeManager.current
            OuroTheme { OuroButton(Add, input = { "Basil" }) }
        }
        pressEachWay(rule.onNode(hasClickAction() and hasText("Add item")))
        assertEquals(List(6) { "Basil" }, inputs)
        assertEquals(eachWay.map { OuroActionCall("add_item", OuroDoor.Person(it)) }, record)
        assertNull("no press is being handled now", OuroPress.origin)
    }

    @Test
    fun a_button_an_item_and_a_switch_say_how_they_were_pressed() {
        val heard = mutableListOf<OuroPressOrigin?>()
        var on by mutableStateOf(false)
        rule.setContent {
            modes = LocalInputModeManager.current
            OuroTheme {
                Column {
                    OuroButton("Save", onPress = { heard += OuroPress.origin })
                    OuroItem("Lunch", onPress = { heard += OuroPress.origin })
                    OuroSwitch("Alerts", checked = on, onCheckedChange = { on = it; heard += OuroPress.origin })
                }
            }
        }
        for ((name, control) in listOf(
            "button" to rule.onNode(hasClickAction() and hasText("Save")),
            "item" to rule.onNode(hasClickAction() and hasText("Lunch")),
            "switch" to rule.onNode(isToggleable() and hasContentDescription("Alerts")),
        )) {
            heard.clear()
            pressEachWay(control)
            assertEquals(name, eachWay, heard)
        }
        assertEquals("six presses leave the switch as it was", false, on)
    }

    @Test
    fun an_accessibility_click_still_makes_the_click_sound() {
        var sounds = 0
        val sound = object : SoundEffect { override fun playClickSound() { sounds++ } }
        rule.setContent {
            CompositionLocalProvider(LocalSoundEffect provides sound) { OuroTheme { OuroButton("Save", onPress = {}) } }
        }
        rule.onNode(hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(1, sounds)
    }

    @Test
    fun a_disabled_or_busy_button_takes_no_press() {
        var presses = 0
        var busy by mutableStateOf(false)
        rule.setContent {
            OuroTheme { OuroButton("Save", onPress = { presses++ }, enabled = busy, busy = busy) }
        }
        val button = rule.onNode(hasClickAction())
        for (b in listOf(false, true)) {
            busy = b
            rule.waitForIdle()
            button.performSemanticsAction(SemanticsActions.OnClick)
            button.performClick()
            rule.waitForIdle()
        }
        assertEquals(0, presses)
    }
}
