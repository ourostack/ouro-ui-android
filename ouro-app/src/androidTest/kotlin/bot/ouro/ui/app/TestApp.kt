package bot.ouro.ui.app

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.DeadObjectException
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import bot.ouro.ui.hx.OuroTheme
import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.tokens.OuroThemeName
import java.util.concurrent.CopyOnWriteArrayList

internal fun reply(vararg fields: Pair<String, Any?>): Json = mapOf("v" to 3L) + fields
internal fun node(id: String, component: String, props: Json, vararg children: Json): Json =
    mapOf("id" to id, "component" to component, "props" to props, "children" to children.toList())
internal fun text(id: String, words: String) = node(id, "Text", mapOf("text" to words))
internal fun button(id: String, label: String) = node(id, "Screen.Button", mapOf("label" to label))
internal fun job(id: String, kind: String, input: Any?): Json = mapOf("id" to id, "kind" to kind, "input" to input)

/** A brain from a function of the message's fields. An answer that is bytes holds them. */
internal fun brain(answer: suspend (Json) -> Json) = OuroBrain { message ->
    val m = HostMessages.obj(ComposedJson.parse(message.json))!!
    val bytes = message.bytes.singleOrNull().takeIf { m["type"] == "answer" }
    HostMessages.pack(answer(if (bytes == null) m else m + ("result" to HostMessages.obj(m["result"])!! + ("value" to bytes))))
}

class TestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = showing ?: return
        setContent { OuroTheme(OuroThemeName.Pearl, dark = isSystemInDarkTheme()) { OuroAppScreen(app) } }
    }

    companion object {
        @Volatile var showing: OuroApp? = null
        fun intent(context: Context) = Intent(context, TestActivity::class.java)
    }
}

/** One of the system's own screens, as far as a job can tell: it answers when the test says. */
class AnswerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
    }

    companion object {
        @Volatile var current: AnswerActivity? = null
        fun answer(words: String) = current!!.let {
            it.runOnUiThread {
                it.setResult(Activity.RESULT_OK, Intent().putExtra("words", words))
                it.finish()
            }
        }
    }
}

/** An app a person sends with, which the test closes. */
abstract class SendingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
    }

    companion object {
        @Volatile var current: SendingActivity? = null
    }
}

class TextsActivity : SendingActivity()
class MailActivity : SendingActivity()

/** A second process of this app, with an [OuroApp] of its own on the same store. The test asks it things from the first. */
class OtherProcess : ContentProvider() {
    private val heard = CopyOnWriteArrayList<String>()

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val answer = Bundle().apply { putInt("pid", Process.myPid()) }
        when (method) {
            // In use, as if a window of it were in front. It saves for as long as it can.
            "use" -> OuroApp(context!!, arg!!, brain = {
                var saves = 0
                brain { m ->
                    if (m["type"] == "errand") {
                        heard += ComposedJson.stringify(m["value"])
                        reply("errandsDone" to listOf(m["id"]))
                    } else if (m["type"] == "start" || (m["type"] == "answer" && HostMessages.obj(m["result"])!!["ok"] == true)) {
                        reply("jobs" to listOf(job("save-${++saves}", "setting-write", mapOf("key" to "who", "value" to "other"))))
                    } else reply()
                }
            }).let { it.host.running(it.setup).foreground() }
            "heard" -> answer.putStringArrayList("heard", ArrayList(heard))
            // Saves one whole file after another until something ends it.
            "save-forever" -> OuroApp(context!!, arg!!, brain = {
                var saves = 0
                brain { m ->
                    if (m["type"] != "start" && m["type"] != "answer") reply()
                    else reply("jobs" to listOf(job("save-${++saves}", "file-write", mapOf("path" to "log", "bytes" to ByteArray(SAVED) { ('a' + saves % 26).code.toByte() }))))
                }
            }).let { it.host.running(it.setup).foreground() }
        }
        return answer
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0

    companion object {
        const val SAVED = 2_000_000

        fun call(context: Context, method: String, store: String? = null): Bundle = try {
            callOnce(context, method, store)
        } catch (_: DeadObjectException) {
            // The process a test has just ended is still the one Android hands out until it notices. It has now, and starts another.
            callOnce(context, method, store)
        }

        private fun callOnce(context: Context, method: String, store: String?): Bundle {
            // Unstable, or Android would end this process along with the one the test ends.
            val client = context.contentResolver.acquireUnstableContentProviderClient("bot.ouro.ui.app.test.other")!!
            try {
                return client.call(method, store, null)!!
            } finally {
                client.close()
            }
        }
    }
}
