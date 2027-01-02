// OuroApp on a real Android: what core's decision asks of every kit before an app builds on it, and what only Android can
// show, such as a turned phone, back, one of the system's own screens, a second process and the Keystore.
package bot.ouro.ui.app

import android.app.ActivityManager
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Process
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.core.net.MailTo
import androidx.core.view.drawToBitmap
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OuroAppTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val phone = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val problems = CopyOnWriteArrayList<OuroAppProblem>()
    private val apps = CopyOnWriteArrayList<OuroApp>()

    /** A store no other test has used. */
    private val store = "test-${UUID.randomUUID()}"

    private fun app(
        store: String = this.store,
        parts: Map<String, OuroAppPart> = emptyMap(),
        jobs: Map<String, suspend OuroAppJobScope.(Any?) -> Any?> = emptyMap(),
        answer: suspend (Json) -> Json,
    ) = OuroApp(context, store, parts, jobs, onProblem = { problems += it }) { brain(answer) }.also { apps += it; TestActivity.showing = it }

    @After fun closeAll() = runBlocking {
        TestActivity.showing = null
        withTimeout(30_000) { for (app in apps) app.close() }
    }

    private fun open(link: String? = null): ActivityScenario<TestActivity> = ActivityScenario.launch(
        TestActivity.intent(context).apply { if (link != null) setAction(Intent.ACTION_VIEW).setData(Uri.parse(link)) },
    )

    private fun see(words: String): UiObject2 = phone.wait(Until.findObject(By.text(words)), 20_000) ?: error("\"$words\" never came. $problems")

    private fun soon(what: String, isSo: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!isSo()) {
            check(System.nanoTime() < end) { "never: $what. $problems" }
            Thread.sleep(5)
        }
    }

    /**
     * Whether [old] is still in memory. A function of its own, because what `get()` returns stays in the caller's frame,
     * where it counts as held: a loop that reads it there keeps alive the very object it waits for.
     */
    private fun isHere(old: WeakReference<*>): Boolean = old.get() != null

    /** Waits until nothing holds any of [old], and says how many are left. */
    private fun left(old: List<WeakReference<*>>): Int {
        repeat(60) {
            Runtime.getRuntime().gc()
            System.runFinalization()
            if (old.none(::isHere)) return 0
            Thread.sleep(100)
        }
        old.mapNotNull { it.get() }.groupBy { it.javaClass.name }.forEach { (name, them) -> println("still here: ${them.size} $name") }
        return old.count(::isHere)
    }

    // ---- Pictures from the app's own files

    @Test fun a_picture_takes_its_emojis_place_once_its_file_is_saved_and_goes_with_it() {
        fun square(color: Int) = ByteArrayOutputStream().also { out ->
            Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 100, out)
        }.toByteArray()
        val path = "pictures/sam.png"
        val jobs = mapOf(
            "save" to job("save", "file-write", mapOf("path" to path, "bytes" to square(Color.RED))),
            "again" to job("again", "file-write", mapOf("path" to path, "bytes" to square(Color.BLUE))),
            "forget" to job("forget", "file-delete", mapOf("path" to path)),
            "anew" to job("anew", "file-write", mapOf("path" to path, "bytes" to square(Color.BLUE))),
        )
        var done = "nothing"
        val app = app { m ->
            val tree = { node("all", "Stack", emptyMap(), text("done", "done: $done"), node("sam", "Screen.Picture", mapOf("label" to "From Sam", "file" to path, "emoji" to "👀")), *jobs.keys.map { button(it, it) }.toTypedArray()) }
            when (m["type"]) {
                "event" -> reply("jobs" to listOf(jobs.getValue(m["id"] as String)))
                "answer" -> { done = m["id"] as String; reply("tree" to tree()) }
                "start" -> reply("tree" to tree())
                else -> reply()
            }
        }
        open().use { screen ->
            // The window is drawn by itself, because a screenshot of CI's emulator is empty.
            fun middle(): Int {
                val at = phone.findObject(By.desc("From Sam")).visibleBounds
                var color = 0
                screen.onActivity {
                    val window = it.window.decorView
                    val corner = IntArray(2).also(window::getLocationOnScreen)
                    color = window.drawToBitmap().getPixel(at.centerX() - corner[0], at.centerY() - corner[1])
                }
                assertEquals("the window was drawn", 255, Color.alpha(color))
                return color
            }
            see("done: nothing")
            assertTrue(middle() != Color.RED)
            see("save").click()
            soon("the picture is there") { middle() == Color.RED }
            see("done: save")
            see("again").click()
            see("done: again")
            assertEquals("a path keeps the picture it had", Color.RED, middle())
            see("forget").click()
            soon("the emoji is back") { middle().let { it != Color.RED && it != Color.BLUE } }
            see("done: forget")
            see("anew").click()
            soon("the picture saved after that is there") { middle() == Color.BLUE }
        }
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    // ---- Nothing left behind

    @Test fun fifty_apps_opened_and_closed_with_work_under_way_leave_nothing_in_memory() {
        val old = ArrayList<WeakReference<*>>()
        fun once(name: String) {
            val started = CompletableDeferred<Unit>()
            val app = OuroApp(context, store, jobs = mapOf("App.wait" to { started.complete(Unit); awaitCancellation() }), onProblem = { problems += it }) {
                brain { m ->
                    if (m["type"] == "start") reply(
                        "tree" to text("t", name),
                        "jobs" to listOf(job("wait", "App.wait", null), job("save", "setting-write", mapOf("key" to "k", "value" to name))),
                    ) else reply()
                }.also { old += WeakReference(it) }
            }
            TestActivity.showing = app
            open().use { screen ->
                see(name)
                runBlocking { withTimeout(10_000) { started.await() } }
                screen.onActivity { old += WeakReference(it) }
                old += WeakReference(app)
                old += WeakReference(app.host.runtime.value!!)
            }
            TestActivity.showing = null
            runBlocking { withTimeout(20_000) { app.close() } }
        }
        for (i in 1..50) once("opening $i")
        val fifty = old.toList()
        // Android itself keeps hold of the newest window for a while, so one more takes its place.
        once("one more")
        assertEquals(200, fifty.size)
        assertEquals("of 50 apps, their brains, hosts and activities", 0, left(fifty))
        assertEquals(emptyList<String>(), Thread.getAllStackTraces().keys.map { it.name }.filter { it == "ouro-brain" })
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    @Test fun a_screen_replaced_two_hundred_times_leaves_nothing_in_memory() {
        class Drawn
        val old = CopyOnWriteArrayList<WeakReference<*>>()
        val drawn = AtomicInteger()
        val part = OuroAppPart(mapOf("description" to "A page.", "props" to mapOf("name" to mapOf("description" to "Its name.", "type" to mapOf("kind" to "string")), "children" to mapOf("description" to "What is on it.", "type" to mapOf("kind" to "children"))))) {
            remember { Drawn().also { old += WeakReference(it); drawn.incrementAndGet() } }
            Column(Modifier.safeDrawingPadding()) { children() }
        }
        var page = 0
        fun tree() = node("page-$page", "App.Page", mapOf("name" to "page $page"), text("words-$page", "page $page"), button("next-$page", "Next"))
        val app = app(parts = mapOf("App.Page" to part)) { m ->
            if (m["type"] == "event") page++
            reply("tree" to tree())
        }
        open().use {
            see("page 0")
            val host = app.host.runtime.value!!
            for (i in 0 until 200) {
                val shown = (host.screen.value as HostScreen.Tree).tree
                old += WeakReference(shown)
                host.event("next-$i", "press", null, "pointer", shown)
                soon("page ${i + 1}") { (host.screen.value as HostScreen.Tree).tree["id"] == "page-${i + 1}" }
                // Until it is drawn too: a screen nobody saw would prove nothing.
                soon("page ${i + 1} is drawn") { drawn.get() >= i + 2 }
                phone.waitForIdle(50)
            }
            see("page 200")
            assertTrue("one page and its tree at most", left(old.dropLast(2)) <= 1)
        }
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    @Test fun a_tap_draws_only_the_changed_part_and_its_ancestors_again() {
        val drawn = CopyOnWriteArrayList<String>()
        val group = OuroAppPart(mapOf("description" to "A group.", "props" to mapOf("children" to mapOf("description" to "Its parts.", "type" to mapOf("kind" to "children"))))) {
            SideEffect { drawn += id }
            Column(Modifier.safeDrawingPadding()) { children() }
        }
        val leaf = OuroAppPart(mapOf("description" to "Words.", "props" to mapOf("label" to mapOf("description" to "The words.", "type" to mapOf("kind" to "string"))))) {
            SideEffect { drawn += id }
            BasicText(props["label"] as String)
        }
        fun leaf(id: String, label: String) = node(id, "App.Leaf", mapOf("label" to label))
        fun group(id: String, vararg children: Json) = node(id, "App.Group", emptyMap(), *children)
        var changed = false
        app(parts = mapOf("App.Group" to group, "App.Leaf" to leaf)) { message ->
            if (message["type"] == "event") changed = true
            reply("tree" to group("page", group("one", leaf("a", "Unchanged"), leaf("b", if (changed) "Changed" else "Before"), button("change", "Change")), group("two", leaf("c", "Elsewhere"))))
        }
        open().use {
            see("Before")
            phone.waitForIdle(500)
            assertEquals(listOf("a", "b", "c", "one", "page", "two"), drawn.sorted())
            drawn.clear()
            see("Change").click()
            see("Changed")
            phone.waitForIdle(500)
            assertEquals(listOf("b", "one", "page"), drawn.sorted())
        }
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    // ---- Ended in the middle of a save

    @Test fun an_app_ended_in_the_middle_of_a_save_leaves_the_file_whole() {
        var inTheMiddle = 0
        for (i in 1..12) {
            val name = "$store-$i"
            val making = File(context.noBackupFilesDir, "ouro-app/s-$name/making")
            val pid = OtherProcess.call(context, "save-forever", name).getInt("pid")
            assertFalse("a process of its own", pid == Process.myPid())
            val files = File(context.filesDir, "ouro-app/s-$name/files")
            soon("a first save") { files.list().orEmpty().isNotEmpty() }
            // A save writes its file here first.
            soon("a save has begun") { making.listFiles().orEmpty().any { it.length() in 1..OtherProcess.SAVED.toLong() && it.length() > 1_000 } }
            Process.killProcess(pid)
            soon("it has ended") { !File("/proc/$pid").exists() }
            if (making.listFiles().orEmpty().any { it.length() > 1_000 }) inTheMiddle++

            val after = StoreHost.openStore(context, name)
            assertTrue("the lock went with it", after.tryLock())
            after.read { error(it) }
            val saved = after.readFile("log")
            assertEquals(OtherProcess.SAVED, saved.size)
            assertTrue("all of one save", saved.all { it == saved[0] })
            assertEquals("nothing half made is left", 0, making.list().orEmpty().size)
            after.unlock()
        }
        println("$inTheMiddle of 12 ended with a save half made")
        assertTrue("$inTheMiddle of 12 ended in the middle", inTheMiddle > 0)
    }

    // ---- Two processes on one store

    @Test fun of_two_processes_only_one_writes_and_the_link_the_other_was_opened_with_arrives() {
        val pid = OtherProcess.call(context, "use", store).getInt("pid")
        try {
            soon("the other has the store") { StoreHost.openStore(context, store).let { mine -> !mine.tryLock().also { got -> if (got) mine.unlock() } } }
            val heard = CopyOnWriteArrayList<Json>()
            app { m ->
                heard += m
                reply("tree" to text("t", "here now"), "jobs" to if (m["type"] == "start") listOf(job("s", "setting-write", mapOf("key" to "who", "value" to "first"))) else emptyList<Any?>())
            }
            open("app:recipe").use {
                see("In use somewhere else")
                fun who() = runCatching { StoreHost.openStore(context, store).readSetting("who") }.getOrNull()
                soon("the other saves") { who() == "other" }
                soon("the other hears the link") { OtherProcess.call(context, "heard").getStringArrayList("heard").orEmpty().contains("""{"link":"app:recipe"}""") }
                assertEquals("no brain here while the other has the store", emptyList<Json>(), heard)

                see("Carry on here").click()
                see("here now")
                soon("saves") { heard.any { it["type"] == "answer" } }
                assertEquals("first", who())
                Thread.sleep(1_000)
                assertEquals("the other writes no more", "first", who())
                assertEquals("the link was the other's, and it has done it", null, heard.first()["link"])
            }
        } finally {
            Process.killProcess(pid)
        }
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    // ---- What only Android can show

    @Test fun a_turned_phone_keeps_the_brain_and_a_link_comes_once() {
        val heard = CopyOnWriteArrayList<Json>()
        app { m -> heard += m; reply("tree" to text("t", "still here")) }
        open("app:one").use {
            see("still here")
            it.recreate()
            see("still here")
            Thread.sleep(1_500)
            assertEquals("turning isn't leaving", emptyList<Json>(), heard.filter { m -> m["type"] == "life" })
        }
        assertEquals("app:one", heard.single { it["type"] == "start" }["link"])
        assertEquals(emptyList<Json>(), heard.filter { it["change"] == "link" })
    }

    @Test fun back_goes_to_the_brain_where_it_has_a_use_for_it_and_else_leaves() {
        val backs = AtomicInteger()
        app { m ->
            if (m["change"] == "back") backs.incrementAndGet()
            when {
                m["type"] == "start" -> reply("tree" to text("t", "a page"), "canBack" to true)
                m["change"] == "back" -> reply("tree" to text("t", "the list"), "canBack" to false)
                else -> reply()
            }
        }
        open().use {
            see("a page")
            phone.pressBack()
            see("the list")
            assertTrue(it.state.isAtLeast(Lifecycle.State.STARTED))
            // Android shows where back leads only while nothing in the app takes it.
            it.onActivity { a -> assertFalse("back is Android's here", a.onBackPressedDispatcher.hasEnabledCallbacks()) }
            phone.pressBack()
            assertTrue("it left", phone.wait(Until.gone(By.text("the list")), 10_000))
            assertEquals("the brain isn't asked about it", 1, backs.get())
        }
    }

    @Test fun a_job_asks_the_person_and_a_turned_phone_doesnt_lose_the_answer() {
        val asks = object : ActivityResultContract<Unit, String?>() {
            override fun createIntent(context: Context, input: Unit) = Intent(context, AnswerActivity::class.java)
            override fun parseResult(resultCode: Int, intent: Intent?) = intent?.getStringExtra("words")
        }
        app(jobs = mapOf("App.pick" to { ask(asks, Unit) })) { m ->
            when (m["type"]) {
                "start" -> reply("tree" to button("pick", "Pick"))
                "event" -> reply("jobs" to listOf(job("p", "App.pick", null)))
                "answer" -> reply("tree" to text("t", "picked ${HostMessages.obj(m["result"])!!["value"]}"))
                else -> reply()
            }
        }
        AnswerActivity.current = null
        open().use {
            see("Pick").click()
            soon("asked") { AnswerActivity.current != null }
            // Turned while the question covers it, which the scenario's own recreate can't do.
            it.onActivity { covered -> covered.recreate() }
            AnswerActivity.answer("a photo")
            see("picked a photo")
        }
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    @Test fun a_question_is_cancelled_when_the_window_that_asked_closes() {
        val asks = object : ActivityResultContract<Unit, String?>() {
            override fun createIntent(context: Context, input: Unit) = Intent(context, AnswerActivity::class.java)
            override fun parseResult(resultCode: Int, intent: Intent?) = intent?.getStringExtra("words")
        }
        val ended = CompletableDeferred<Throwable?>()
        app(jobs = mapOf("App.pick" to { runCatching { ask(asks, Unit) }.also { ended.complete(it.exceptionOrNull()) }.getOrThrow() })) { m ->
            when (m["type"]) {
                "start" -> reply("tree" to button("pick", "Pick"))
                "event" -> reply("jobs" to listOf(job("p", "App.pick", null)))
                else -> reply()
            }
        }
        AnswerActivity.current = null
        open().use {
            see("Pick").click()
            soon("asked") { AnswerActivity.current != null }
            it.onActivity { covered -> covered.finish() }
            val why = runBlocking { withTimeout(10_000) { ended.await() } }
            assertEquals(OuroJobFailure.Cancelled, (why as? OuroJobFailed)?.reason)
            AnswerActivity.answer("too late")
        }
    }

    // ---- Sending something

    private val answers = AtomicInteger()
    @Volatile private var outcome: Any? = null

    /** An app whose one button asks for [kind], and whose screen counts the answers. */
    private fun sends(kind: String, input: Json) {
        var asked = 0
        app { m ->
            when (m["type"]) {
                "start" -> reply("tree" to button("send", "Send"))
                "event" -> reply("jobs" to listOf(job("send-${++asked}", kind, input)))
                "answer" -> HostMessages.obj(m["result"])!!.let { outcome = it["value"] ?: it["error"]; answers.incrementAndGet(); reply("tree" to button("send", "$asked ${it["value"] ?: it["error"]}")) }
                else -> reply()
            }
        }
    }

    private fun withAnEmailApp(what: () -> Unit) {
        val name = ComponentName(context, MailActivity::class.java)
        fun turn(state: Int) = context.packageManager.setComponentEnabledSetting(name, state, PackageManager.DONT_KILL_APP)
        MailActivity.current = null
        turn(PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        try {
            what()
        } finally {
            turn(PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        }
    }

    @Test fun a_share_sheet_opens_and_once_it_is_closed_so_can_the_next() {
        sends("share", mapOf("text" to "Have a look", "url" to "https://example.com/a?b=c"))
        open().use { window ->
            lateinit var activity: TestActivity
            window.onActivity { activity = it }
            fun covered() = activity.lifecycle.currentState != Lifecycle.State.RESUMED
            var button = "Send"
            for (time in 1..2) {
                see(button).click()
                soon("sheet $time opens", ::covered)
                // The sheet itself, or back would be this app's.
                Thread.sleep(2_000)
                phone.pressBack()
                button = "$time unknown"
                see(button)
                assertFalse(covered())
            }
        }
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    private fun withTheSheetUp(what: (TestActivity) -> Unit) {
        sends("share", mapOf("text" to "Have a look"))
        open().use { window ->
            lateinit var activity: TestActivity
            window.onActivity { activity = it }
            see("Send").click()
            soon("the sheet covers the app") { activity.lifecycle.currentState != Lifecycle.State.RESUMED }
            Thread.sleep(1_000)
            what(activity)
            soon("the job ends") { answers.get() == 1 }
            assertEquals("unknown", outcome)
        }
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    @Test fun a_share_whose_window_is_closed_may_have_been_sent() {
        try {
            withTheSheetUp { it.runOnUiThread(it::finish) }
        } finally {
            // The sheet outlives it.
            phone.pressBack()
        }
    }

    @Test fun a_share_ends_when_the_person_is_in_another_window_of_the_app() {
        try {
            withTheSheetUp {
                context.startActivity(TestActivity.intent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
            }
        } finally {
            // The scenario closes only its own.
            context.getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
        }
    }

    @Test fun an_app_picked_from_the_share_sheet_gets_the_words_and_the_job_ends_when_the_person_comes_back() = withAnEmailApp {
        sends("share", mapOf("text" to "Have a look", "url" to "https://example.com/a?b=c", "subject" to "A list"))
        open().use {
            see("Send").click()
            see("Ouro mail").click()
            soon("the email opens") { MailActivity.current != null }
            val page = MailActivity.current!!
            assertEquals("Have a look\nhttps://example.com/a?b=c", page.intent.getStringExtra(Intent.EXTRA_TEXT))
            assertEquals("A list", page.intent.getStringExtra(Intent.EXTRA_SUBJECT))
            Thread.sleep(3_000)
            assertEquals("the brain has no answer yet", 0, answers.get())
            page.runOnUiThread(page::finish)
            see("1 unknown")
        }
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    @Test fun a_text_goes_written_to_the_phones_texting_app_and_ends_when_the_person_comes_back() {
        val opened = CompletableDeferred<Intent>()
        // It only looks: the phone's own texting app opens.
        val looks = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action == Intent.ACTION_SENDTO) opened.complete(intent)
                return null
            }
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.addMonitor(looks)
        try {
            sends("compose", mapOf("to" to "+44 20 7946 0000", "text" to "See you at 5 & bring?"))
            open().use {
                see("Send").click()
                val page = runBlocking { withTimeout(20_000) { opened.await() } }
                assertEquals("+44 20 7946 0000", page.data!!.schemeSpecificPart)
                assertEquals("See you at 5 & bring?", page.getStringExtra("sms_body"))
                // A test image's texting app can close itself.
                if (phone.wait(Until.hasObject(By.text("1 unknown")), 5_000) != true) phone.pressBack()
                see("1 unknown")
            }
        } finally {
            instrumentation.removeMonitor(looks)
        }
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    @Test fun an_email_in_a_task_of_its_own_ends_when_the_person_comes_back_and_not_before() = withAnEmailApp {
        sends("compose", mapOf("to" to "a@example.com", "subject" to "Hi & bye", "text" to "One\nTwo"))
        open().use {
            see("Send").click()
            soon("the email opens") { MailActivity.current != null }
            val page = MailActivity.current!!
            val email = MailTo.parse(page.intent.dataString!!)
            assertEquals(listOf("a@example.com", "Hi & bye", "One\r\nTwo"), listOf(email.to, email.subject, email.body))
            Thread.sleep(3_000)
            assertEquals("the brain has no answer yet", 0, answers.get())
            page.runOnUiThread(page::finish)
            see("1 unknown")
        }
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    @Test fun with_no_app_to_send_with_a_text_or_email_is_unsupported() {
        sends("compose", mapOf("to" to "a@example.com", "text" to "Hi"))
        open().use {
            see("Send").click()
            see("1 unsupported")
        }
    }

    @Test fun an_app_closed_while_it_is_on_screen_starts_again() {
        var starts = 0
        val app = app { m -> if (m["type"] == "start") starts++; reply("tree" to text("t", "start $starts")) }
        open().use {
            see("start 1")
            runBlocking { withTimeout(10_000) { app.close() } }
            see("start 2")
        }
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    @Test fun a_push_with_the_app_closed_is_done_with_no_screen_and_a_key_comes_back_from_the_keystore() {
        val secret = byteArrayOf(1, 2, 3)
        val read = CompletableDeferred<Any?>()
        val app = app { m ->
            when {
                m["change"] == "push" -> reply("jobs" to listOf(job("w", "key-write", mapOf("key" to "token", "bytes" to secret))))
                m["type"] == "answer" && m["id"] == "w" -> reply("jobs" to listOf(job("r", "key-read", mapOf("key" to "token"))))
                m["type"] == "answer" -> reply().also { read.complete(HostMessages.obj(m["result"])!!["value"]) }
                else -> reply()
            }
        }
        assertTrue(runBlocking { withTimeout(30_000) { app.push(mapOf("sync" to true)) } })
        assertTrue("the work is over when push ends", read.isCompleted)
        assertTrue("the key came back", secret.contentEquals(runBlocking { read.await() } as? ByteArray))
        val stored = File(context.noBackupFilesDir, "ouro-app/s-$store/keys").listFiles()!!.single().readBytes()
        assertFalse("sealed on disk", stored.toList().windowed(3).any { it == listOf<Byte>(1, 2, 3) })
        assertEquals(emptyList<OuroAppProblem>(), problems)
    }

    @Test fun shared_code_that_stops_shows_a_page_and_not_a_blank_screen() {
        app { error("broken") }
        open().use { see("This app stopped") }
        assertTrue(problems.single().cause is IllegalStateException)
    }
}
