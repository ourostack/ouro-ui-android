// The list app as a person uses it. Its pictures and the film's frames go to CI's evidence: the test image can't take a
// screenshot, so the app draws its own windows.
package bot.ouro.list

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ListTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val phone = UiDevice.getInstance(instrumentation)
    private val app = instrumentation.targetContext.applicationContext as ListApp
    private val drawn = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let(::File)

    @Before fun startEmpty() {
        runBlocking { app.list.close() }
        File(app.filesDir, "ouro-app").deleteRecursively()
        File(app.noBackupFilesDir, "ouro-app").deleteRecursively()
    }

    @After fun light() {
        phone.executeShellCommand("cmd uimode night no")
    }

    private fun open() = ActivityScenario.launch(MainActivity::class.java)
    private fun find(what: BySelector): UiObject2 = phone.wait(Until.findObject(what), 20_000) ?: error("$what never came")
    private fun see(words: String) = find(By.text(words))
    private fun gone(what: BySelector) = assertTrue("$what is still there", phone.wait(Until.gone(what), 10_000))
    private val field get() = find(By.clazz("android.widget.EditText"))

    /** The question's own button; the one in each row is named after its thing. */
    private fun goAhead(): UiObject2 {
        see("Cancel")
        return phone.findObjects(By.text("Delete")).first { it.contentDescription == null }
    }

    private fun type(words: String) {
        for (n in 1..words.length) {
            field.text = words.take(n)
            Thread.sleep(60)
        }
    }

    private fun add(words: String) {
        type(words)
        find(By.text("Add").enabled(true)).click()
        find(By.desc("Delete $words"))
    }

    @Test fun a_list_is_there_with_what_was_half_typed_when_the_app_starts_again() {
        val film = Film(drawn?.resolve("film"))
        open().use {
            see("Nothing on it yet.")
            film.start()
            Thread.sleep(800)
            add("Bread")
            add("Milk")
            find(By.desc("Delete Bread")).click()
            see("Delete Bread?")
            Thread.sleep(900)
            goAhead().click()
            gone(By.desc("Delete Bread"))
            type("Egg")
            Thread.sleep(700)
        }
        runBlocking { app.list.close() }
        Thread.sleep(1_200)
        open().use {
            find(By.desc("Delete Milk"))
            see("Egg")
            assertEquals(0, phone.findObjects(By.desc("Delete Bread")).size)
            Thread.sleep(1_500)
            film.stop()
        }
    }

    @Test fun back_closes_the_question_and_then_leaves() {
        open().use {
            add("Milk")
            find(By.desc("Delete Milk")).click()
            see("Delete Milk?")
            phone.pressBack()
            gone(By.text("Delete Milk?"))
            find(By.desc("Delete Milk"))
            phone.pressBack()
            gone(By.desc("Delete Milk"))
        }
    }

    @Test fun a_turned_phone_keeps_what_is_typed() {
        open().use {
            type("Egg")
            it.recreate()
            see("Egg")
            assertEquals("Egg", field.text)
        }
    }

    @Test fun pictures_in_light_and_dark() {
        for (night in listOf("no", "yes")) {
            startEmpty()
            phone.executeShellCommand("cmd uimode night $night")
            val look = if (night == "yes") "dark" else "light"
            open().use {
                see("Nothing on it yet.")
                Thread.sleep(500)
                picture("empty-$look")
                for (thing in listOf("Bread", "Milk", "Lemons")) add(thing)
                Thread.sleep(500)
                picture("list-$look")
                find(By.desc("Delete Milk")).click()
                see("Delete Milk?")
                Thread.sleep(700)
                picture("question-$look")
                phone.pressBack()
                gone(By.text("Delete Milk?"))
            }
        }
    }

    private fun picture(name: String) {
        val folder = drawn ?: return
        folder.mkdirs()
        val picture = draw(1f) ?: error("nothing to draw")
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Every window the app has on the screen, back to front, or null between two. */
    private fun draw(scale: Float): Bitmap? {
        var picture: Bitmap? = null
        instrumentation.runOnMainSync {
            val windows = WindowInspector.getGlobalWindowViews().filter { it.isShown && it.width > 0 }
            if (windows.isEmpty()) return@runOnMainSync
            val made = Bitmap.createBitmap((phone.displayWidth * scale).toInt(), (phone.displayHeight * scale).toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(made).apply { scale(scale, scale) }
            for (window: View in windows) {
                val how = window.layoutParams as? WindowManager.LayoutParams
                if (how != null && how.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) {
                    canvas.drawColor(Color.argb((how.dimAmount * 255).toInt(), 0, 0, 0))
                }
                val at = IntArray(2).also(window::getLocationOnScreen)
                canvas.save()
                canvas.translate(at[0].toFloat(), at[1].toFloat())
                window.draw(canvas)
                canvas.restore()
            }
            picture = made
        }
        return picture
    }

    /** Frames named by the millisecond they were drawn at. One is black while the app has no window. */
    private inner class Film(private val folder: File?) {
        @Volatile private var rolling = false
        private var camera: Thread? = null

        fun start() {
            folder?.mkdirs() ?: return
            rolling = true
            val from = System.nanoTime()
            camera = thread(name = "film") {
                while (rolling) {
                    val at = (System.nanoTime() - from) / 1_000_000
                    val frame = draw(0.5f) ?: Bitmap.createBitmap(phone.displayWidth / 2, phone.displayHeight / 2, Bitmap.Config.ARGB_8888)
                    File(folder, "%06d.jpg".format(at)).outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                    Thread.sleep(40)
                }
            }
        }

        fun stop() {
            rolling = false
            camera?.join()
        }
    }
}
