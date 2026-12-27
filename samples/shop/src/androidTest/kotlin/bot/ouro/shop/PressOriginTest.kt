// The shop's own Add to list button pressed on a real Android by a touch, by a key and by an accessibility service's
// click: each adds the same thing, and the action's record says how each press arrived.
package bot.ouro.shop

import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import bot.ouro.shop.actions.AddShoppingListItem
import bot.ouro.ui.actions.OuroActionCall
import bot.ouro.ui.actions.OuroDoor
import bot.ouro.ui.actions.OuroPressOrigin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class PressOriginTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val record = CopyOnWriteArrayList<OuroActionCall>()
    private val label = AddShoppingListItem.label

    /** Earlier tests add to the same list, and one long enough pushes the line this waits for off the screen. */
    @Before
    fun start_with_a_short_list() = instrumentation.runOnMainSync {
        while (Shop.items.size > 3) Shop.items.removeAt(Shop.items.lastIndex)
        Shop.sharedWith.clear()
    }

    @After
    fun stop_listening() {
        AddShoppingListItem.called = null
    }

    private fun AccessibilityNodeInfo.find(match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (match(this)) return this
        for (i in 0 until childCount) getChild(i)?.find(match)?.let { return it }
        return null
    }

    private fun AccessibilityNodeInfo.says(words: String): Boolean = find { it.text?.toString() == words || it.contentDescription?.toString() == words } != null

    /** The button as an accessibility service finds it: the node that can be clicked and says the label. */
    private fun button(): AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow?.find { it.isClickable && it.says(label) }

    /** What has the keyboard focus, read afresh. */
    private fun focused(): AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.refresh() }

    private fun <T : Any> poll(what: () -> String, f: () -> T?): T {
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            Thread.sleep(100)
        }
        error(what())
    }

    /** Waits until the press is recorded and the screen says so: until then the button is busy and takes no press. */
    private fun done(count: Int) {
        poll({ "press $count was never recorded: $record, focus on ${focused()}, shared with ${Shop.sharedWith.toList()}" }) { record.takeIf { it.size >= count } }
        val said = "Added item ${Shop.items.last().id}"
        assertTrue("the screen never said $said", device.wait(Until.hasObject(By.text(said)), 15_000))
    }

    @Test
    fun a_touch_a_key_and_an_accessibility_click_make_one_call_each_with_its_origin() {
        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue("the button is on screen", device.wait(Until.hasObject(By.text(label)), 30_000))
            AddShoppingListItem.called = { call, _ -> record += call }
            val before = Shop.items.size

            device.findObject(By.text(label)).click()
            done(1)

            for (i in 1..30) {
                if (focused()?.says(label) == true) break
                device.pressKeyCode(KeyEvent.KEYCODE_TAB)
                // Compose tells accessibility services where focus is a moment after it moves.
                Thread.sleep(700)
            }
            assertTrue("Tab never reached the button: focus on ${focused()}", focused()?.says(label) == true)
            device.pressKeyCode(KeyEvent.KEYCODE_ENTER)
            done(2)

            val node = poll({ "no accessibility service could find the button" }) { button() }
            assertTrue("the accessibility click was taken", node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            done(3)

            assertEquals(OuroPressOrigin.entries.map { OuroActionCall(AddShoppingListItem.id, OuroDoor.Person(it)) }, record.toList())
            poll({ "three things on the list" }) { Shop.items.takeIf { it.size == before + 3 } }
            assertEquals(List(3) { "Basil" }, Shop.items.takeLast(3).map { it.name })
        }
    }
}
