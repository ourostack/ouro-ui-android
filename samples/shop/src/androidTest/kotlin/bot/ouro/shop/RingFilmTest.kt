// The gallery's ring turned on CI's emulator by real touches, a key and an accessibility service's action. It films what the
// app draws on each frame, because neither the host nor screenrecord can film the test image, and checks that the ring
// turns through the way there instead of standing still and jumping. tools/emulator.sh makes ring.mp4 of the frames.
package bot.ouro.shop

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.os.SystemClock
import android.view.Choreographer
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class RingFilmTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)

    private class Frame(val at: Long, val picture: ByteArray)

    /** Draws the window from its top to [height] at half size on every frame, with a dot where a finger is. */
    private class Film(private val activity: Activity, private val height: Int) : Choreographer.FrameCallback {
        val frames = mutableListOf<Frame>()
        private var finger: Pair<Float, Float>? = null
        private var rolling = true
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FF3B30 }

        init {
            val was = activity.window.callback
            activity.window.callback = object : Window.Callback by was {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    finger = if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) null else event.x to event.y
                    return was.dispatchTouchEvent(event)
                }
            }
            Choreographer.getInstance().postFrameCallback(this)
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (!rolling) return
            val view = activity.window.decorView
            val picture = Bitmap.createBitmap(view.width / 2, height / 2, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(picture).apply { scale(0.5f, 0.5f) }
            view.draw(canvas)
            finger?.let { (x, y) -> canvas.drawCircle(x, y, 60f, dot) }
            val bytes = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
            picture.recycle()
            frames += Frame(SystemClock.uptimeMillis(), bytes)
            Choreographer.getInstance().postFrameCallback(this)
        }

        fun stop() {
            rolling = false
        }
    }

    private fun AccessibilityNodeInfo.find(match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (match(this)) return this
        for (i in 0 until childCount) getChild(i)?.find(match)?.let { return it }
        return null
    }

    private fun ring() = instrumentation.uiAutomation.rootInActiveWindow?.find { it.contentDescription?.toString() == "Size" }

    private fun chosen() = ring()?.stateDescription?.toString()

    private fun wait(what: String, until: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 15_000
        while (!until()) {
            if (SystemClock.uptimeMillis() > end) error("$what never came: the ring says ${chosen()}")
            Thread.sleep(50)
        }
    }

    /** Long enough for any coast and spring to end. */
    private fun rest() = Thread.sleep(2_500)

    /** Saves the frames, and a list ffmpeg reads with how long each one was on the screen. */
    private fun save(film: Film) {
        instrumentation.runOnMainSync { film.stop() }
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: error("no additionalTestOutputDir: run this with Gradle's connectedDebugAndroidTest")
        File(folder).mkdirs()
        val list = StringBuilder()
        film.frames.forEachIndexed { i, frame ->
            val name = "ring-%04d.jpg".format(i)
            File(folder, name).writeBytes(frame.picture)
            val lasts = ((film.frames.getOrNull(i + 1)?.at ?: (frame.at + 500)) - frame.at) / 1000.0
            list.append("file '$name'\nduration $lasts\n")
        }
        File(folder, "ring-film.txt").writeText(list.toString())
    }

    @Test
    fun a_ring_turns_under_a_tap_a_drag_a_flick_a_key_and_a_screen_reader() {
        val gallery = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java).putExtra("screen", "gallery").putExtra("dark", false)
        ActivityScenario.launch<MainActivity>(gallery).use { scenario ->
            wait("the ring") { chosen() == "M, 3 of 7" }
            // Before any touch. The gallery may open with the keyboard already on the ring, and a Tab would then leave it.
            Thread.sleep(1_000)
            if (ring()?.isFocused != true) device.pressKeyCode(KeyEvent.KEYCODE_TAB)
            wait("the keyboard's focus on the ring") { ring()?.isFocused == true }
            device.pressKeyCode(KeyEvent.KEYCODE_DPAD_DOWN)
            wait("L from the down arrow") { chosen() == "L, 4 of 7" }
            device.pressKeyCode(KeyEvent.KEYCODE_DPAD_UP)
            wait("M from the up arrow") { chosen() == "M, 3 of 7" }

            val bounds = Rect().also { ring()!!.getBoundsInScreen(it) }
            val dp = instrumentation.targetContext.resources.displayMetrics.density
            val side = minOf(280 * dp, bounds.width().toFloat())
            val radius = side / 2 - 28 * dp
            fun on(degrees: Double) = Point(
                (bounds.exactCenterX() + radius * sin(degrees * PI / 180)).roundToInt(),
                (bounds.bottom - side / 2 - radius * cos(degrees * PI / 180)).roundToInt(),
            )
            fun arc(from: Double, to: Double, points: Int) = Array(points + 1) { on(from + (to - from) * it / points) }
            val share = 360.0 / 7

            lateinit var film: Film
            scenario.onActivity { film = Film(it, bounds.bottom + (16 * dp).roundToInt()) }
            fun seen(): Int {
                var size = 0
                instrumentation.runOnMainSync { size = film.frames.size }
                return size
            }
            /** How many different pictures the film holds from [start] on. */
            fun pictures(start: Int): Int {
                var count = 0
                instrumentation.runOnMainSync { count = film.frames.drop(start).map { it.picture.contentHashCode() }.distinct().size }
                return count
            }
            // A failed check still leaves its film to look at.
            try {
                Thread.sleep(500)

                var start = seen()
                on(2 * share).let { device.click(it.x, it.y) }
                wait("XL from a tap") { chosen() == "XL, 5 of 7" }
                rest()
                assertTrue("a tap turned the ring in ${pictures(start)} pictures, which is a jump", pictures(start) >= 8)

                // Clockwise by one share, slowly enough that letting go is no flick: the thing before comes to the top.
                device.swipe(arc(0.0, share, 12), 12)
                wait("L from a drag") { chosen() == "L, 4 of 7" }
                rest()
                assertEquals("L, 4 of 7", chosen())

                // A coast can go all the way round to where it began, so this looks at what it passes and not where it stops.
                device.swipe(arc(-45.0, 45.0, 12), 3)
                start = seen()
                wait("something else from a flick") { chosen() != "L, 4 of 7" }
                rest()
                assertTrue("a flicked ring stopped dead: ${pictures(start)} pictures after the finger left", pictures(start) >= 8)
            } finally {
                save(film)
            }

            val sizes = listOf("XS", "S", "M", "L", "XL", "2XL", "3XL")
            fun after(said: String?): String {
                val next = (sizes.indexOf(said!!.substringBefore(",")) + 1) % sizes.size
                return "${sizes[next]}, ${next + 1} of 7"
            }
            val expected = after(chosen())
            assertTrue(ring()!!.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
            wait("$expected from a screen reader") { chosen() == expected }
        }
    }
}
