package bot.ouro.ui.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** On a foldable emulator tools/fold.sh shuts the phone, half opens it and opens it, over and over, while this runs. */
@RunWith(AndroidJUnit4::class)
class FoldTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val phone = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val hinge = sensors.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE)
    private val starts = CopyOnWriteArrayList<Any?>()
    private val heard = CopyOnWriteArrayList<Any?>()
    private val app = OuroApp(context, "test-${UUID.randomUUID()}") {
        brain { m ->
            if (m["type"] == "start") starts += HostMessages.obj(m["device"])!!["foldedShut"]
            if (m["change"] == "foldedShut") heard += m["value"]
            if (m["type"] == "start") reply("tree" to text("t", "here")) else reply()
        }
    }

    @Volatile private var angle = -1f
    private val watches = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) { angle = event.values[0] }
        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    @After fun close() {
        sensors.unregisterListener(watches)
        TestActivity.showing = null
        runBlocking { app.close() }
    }

    private fun soon(what: String, isSo: () -> Boolean) {
        val end = System.nanoTime() + 60_000_000_000
        while (!isSo()) {
            check(System.nanoTime() < end) { "never: $what. The hinge is at $angle; it started as $starts and heard $heard" }
            Thread.sleep(20)
        }
    }

    private fun open(): ActivityScenario<TestActivity> {
        TestActivity.showing = app
        return ActivityScenario.launch(TestActivity.intent(context))
    }

    @Test fun a_phone_with_no_hinge_is_never_shut() {
        assumeTrue(hinge == null)
        open().use { soon("it starts") { starts.isNotEmpty() } }
        assertEquals(listOf<Any?>(false), starts.toList())
    }

    @Test fun an_app_opened_on_a_shut_phone_knows_and_the_same_brain_hears_it_open_and_shut() {
        assumeTrue(hinge != null)
        sensors.registerListener(watches, hinge, SensorManager.SENSOR_DELAY_NORMAL)
        // From open to shut, so that the whole time it is shut is still to come.
        soon("it is open") { angle > 170 }
        soon("it is shut") { angle in 0f..1f }
        open().use {
            soon("it starts") { starts.isNotEmpty() }
            assertEquals(listOf<Any?>(true), starts.toList())
            soon("it opens") { heard.isNotEmpty() }
            assertTrue("heard once half open, at $angle", angle in 80f..100f)
            soon("it is wide open") { angle > 170 }
            assertEquals(listOf<Any?>(false), heard.toList())
            phone.executeShellCommand("wm size 700x1800")
            try {
                // The window the narrow screen makes may be a new one, so its size is asked of the app.
                soon("its window is narrow") { context.resources.configuration.screenWidthDp < 500 }
                Thread.sleep(1_000)
                assertEquals(listOf<Any?>(false), heard.toList())
            } finally {
                phone.executeShellCommand("wm size reset")
            }
            soon("it shuts") { heard.size == 2 }
            assertEquals(listOf<Any?>(false, true), heard.toList())
        }
        assertEquals("one brain all along", 1, starts.size)
    }
}
