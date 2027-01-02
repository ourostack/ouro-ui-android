// Crashes made on purpose, each in a process of its own, and what the next start sends about them.
package bot.ouro.ui.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.DeadObjectException
import android.os.Process
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import bot.ouro.ui.hx.composed.ComposedJson
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val STORE = "crash-reports"
private const val OFF = "reportsOff"

/** An app that reports its crashes, and then crashes. */
abstract class Crashes : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        OuroApp(context!!, STORE, crashReports = OuroCrashReports("https://127.0.0.1:9/", OFF)) { brain { reply() } }
        // Android's log of ended apps counts in milliseconds, and the app writes down when it last looked there.
        Thread.sleep(1_000)
        crash()
        Thread.sleep(20_000)
        error("nothing crashed")
    }

    abstract fun crash()

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
}

class CrashesInKotlin : Crashes() {
    override fun crash() { Thread { error("Mum says hi") }.start() }
}

class CrashesInNative : Crashes() {
    override fun crash() = Os.kill(Process.myPid(), OsConstants.SIGSEGV)
}

@RunWith(AndroidJUnit4::class)
class CrashReportsTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = StoreHost.openStore(context, STORE)
    private val watch = CrashWatch(context, OuroCrashReports("https://127.0.0.1:9/", OFF)) { store }

    @Before fun startClean() {
        File(context.noBackupFilesDir, "ouro-app/crashes").deleteRecursively()
        save(false)
    }

    private fun save(off: Boolean) {
        assertTrue(store.tryLock())
        store.writeSetting(OFF, off, Save())
        store.unlock()
    }

    private fun crash(where: String) {
        try {
            context.contentResolver.call(Uri.parse("content://bot.ouro.ui.app.test.$where"), "crash", null, null)
            error("nothing crashed")
        } catch (_: DeadObjectException) {
        } catch (gone: RuntimeException) {
            // What a provider that ends without an answer looks like depends on the version of Android.
            if (gone is IllegalStateException) throw gone
        }
    }

    private fun waiting() = watch.box.waiting().map { HostMessages.obj(ComposedJson.parse(it.readText()))!! }

    @Test fun a_crash_in_kotlin_waits_for_the_next_start_and_says_nothing_of_the_message() {
        crash("kotlin")
        val report = waiting().single()
        assertEquals(listOf("crash", "android", "java.lang.IllegalStateException"), listOf("kind", "platform", "exceptionType").map(report::get))
        assertTrue("$report", "CrashesInKotlin.crash" in "${report["frames"]}")
        assertFalse("$report", "Mum" in "$report")
        watch.sendWaiting()
        assertEquals("one that can't be sent waits", listOf(report), waiting())
    }

    @Test fun a_crash_in_native_code_is_found_by_the_next_start_and_never_with_reports_off() {
        assumeTrue("Android tells an app this from version 11", Build.VERSION.SDK_INT >= 30)
        crash("native")
        var tries = 0
        // Android can write its log a moment after the app is gone. Each look is from where the last one began.
        val looked = File(context.noBackupFilesDir, "ouro-app/crashes/looked")
        val before = looked.readText()
        while (waiting().isEmpty() && tries++ < 40) {
            looked.writeText(before)
            watch.sendWaiting()
            Thread.sleep(250)
        }
        val report = waiting().single()
        assertEquals("$report", listOf("crash", 11L), listOf(report["kind"], report["signal"]))
        if (Build.VERSION.SDK_INT >= 31) assertTrue("$report", ".so" in "${report["frames"]}")

        save(true)
        looked.writeText(before)
        watch.sendWaiting()
        assertEquals(emptyList<Json>(), waiting())
    }
}
