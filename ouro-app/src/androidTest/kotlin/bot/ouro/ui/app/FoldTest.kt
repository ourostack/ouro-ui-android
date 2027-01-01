package bot.ouro.ui.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** On a foldable emulator, which tools/fold.sh shuts and opens over and over while this runs. */
@RunWith(AndroidJUnit4::class)
class FoldTest {
    @Test fun one_brain_hears_the_phone_fold_shut_and_open_again() {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_HINGE_ANGLE) != null)
        val starts = CopyOnWriteArrayList<Any?>()
        val heard = CopyOnWriteArrayList<Any?>()
        val app = OuroApp(context, "test-${UUID.randomUUID()}") {
            brain { m ->
                if (m["type"] == "start") starts += HostMessages.obj(m["device"])!!["foldedShut"]
                if (m["change"] == "foldedShut") heard += m["value"]
                if (m["type"] == "start") reply("tree" to text("t", "here")) else reply()
            }
        }
        TestActivity.showing = app
        try {
            ActivityScenario.launch<TestActivity>(TestActivity.intent(context)).use {
                val end = System.nanoTime() + 90_000_000_000
                while (heard.size < 3) {
                    check(System.nanoTime() < end) { "it started as $starts and heard only $heard" }
                    Thread.sleep(50)
                }
            }
            assertEquals("one brain all along", 1, starts.size)
            val first = starts.single() as Boolean
            assertEquals(listOf(!first, first, !first), heard.take(3))
        } finally {
            TestActivity.showing = null
            runBlocking { app.close() }
        }
    }
}
