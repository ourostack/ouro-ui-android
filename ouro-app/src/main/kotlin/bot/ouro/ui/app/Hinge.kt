package bot.ouro.ui.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A foldable's hinge. WindowManager can't say that one is shut: it reports no fold then, as it does for a phone that
 * doesn't fold.
 */
internal class Hinge private constructor(private val sensors: SensorManager, private val sensor: Sensor) {
    private class Listening(@Volatile var shut: Boolean, private val changed: () -> Unit) : SensorEventListener {
        val first = CountDownLatch(1)

        override fun onSensorChanged(event: SensorEvent) {
            val now = event.values[0] < SHUT_BELOW
            val isNews = now != shut
            shut = now
            first.countDown()
            if (isNews) changed()
        }
        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    private val thread = HandlerThread("ouro-hinge")
    private var changed: () -> Unit = {}
    private var listening: Listening? = null

    fun listen(changed: () -> Unit) {
        this.changed = changed
        thread.start()
        start(shut = false)
    }

    /** Starts to listen again. Android tells an app in the back nothing, and a new listener hears the angle at once. */
    fun listenAgain() {
        val last = listening ?: return
        sensors.unregisterListener(last)
        start(last.shut)
    }

    private fun start(shut: Boolean) {
        listening = Listening(shut, changed).also {
            if (!sensors.registerListener(it, sensor, SensorManager.SENSOR_DELAY_NORMAL, Handler(thread.looper))) it.first.countDown()
        }
    }

    /** As the hinge is now. It waits a moment for the sensor's first word, so that an app opened on a shut phone starts out knowing, and waits once only. */
    fun isShut(): Boolean {
        val now = listening ?: return false
        if (!now.first.await(FIRST_WORD_MS, TimeUnit.MILLISECONDS)) now.first.countDown()
        return now.shut
    }

    fun close() {
        listening?.let(sensors::unregisterListener)
        listening = null
        thread.quit()
    }

    companion object {
        /** In degrees. Shut is 0, but a phone's sensor can be a few degrees out, and at this angle nobody sees the inner screen. */
        private const val SHUT_BELOW = 10f
        private const val FIRST_WORD_MS = 500L

        /** Null on a phone that doesn't fold, or doesn't say. */
        fun of(app: Context): Hinge? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
            val sensors = app.getSystemService(SensorManager::class.java) ?: return null
            return sensors.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE)?.let { Hinge(sensors, it) }
        }
    }
}
