// The README's example. ReadmeTest runs it, and checks that the README shows it as it is here.
package readme

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import bot.ouro.ui.app.OuroApp
import bot.ouro.ui.app.OuroAppPart
import bot.ouro.ui.app.OuroAppScreen
import bot.ouro.ui.app.OuroAppPacket
import bot.ouro.ui.app.OuroBrain
import bot.ouro.ui.hx.OuroPageHeader
import bot.ouro.ui.hx.OuroTheme
import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.tokens.OuroThemeName

class WalksApp : Application() {
    val walks by lazy { OuroApp(this, parts = walksParts) { WalksBrain() } }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { OuroTheme(OuroThemeName.Pearl, dark = isSystemInDarkTheme()) { OuroAppScreen((application as WalksApp).walks) } }
    }
}

// A part of the app's own: what the brain may put in it, and how Android draws it.
val walksParts = mapOf(
    "App.Page" to OuroAppPart(
        mapOf(
            "description" to "The page.",
            "props" to mapOf(
                "title" to mapOf("description" to "What it is called.", "required" to true, "type" to mapOf("kind" to "string")),
                "children" to mapOf("description" to "What is on it.", "type" to mapOf("kind" to "children")),
            ),
        ),
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).safeDrawingPadding().padding(16.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            OuroPageHeader(props["title"] as String)
            children()
        }
    },
)

// The rules. Nothing below knows about Android.
class WalksBrain : OuroBrain {
    private var walks: Long? = null
    private var words = ""

    override suspend fun reply(message: OuroAppPacket): OuroAppPacket {
        val m = ComposedJson.parse(message.json) as Map<*, *>
        val jobs = mutableListOf<Any?>()
        when (m["type"]) {
            "start" -> jobs += job("read", "setting-read", mapOf("key" to "walks"))
            "answer" -> if (m["id"] == "read") {
                val result = m["result"] as Map<*, *>
                if (result["ok"] == true) walks = result["value"] as Long
                // Only "missing" means nothing was saved. After any other error, starting from none would save over it.
                else if (result["error"] == "missing") walks = 0
                else words = "Your walks can't be opened right now."
            }
            "event" -> if (m["id"] == "add") walks?.let {
                walks = it + 1
                // Each job needs an id of its own.
                jobs += job("save-${it + 1}", "setting-write", mapOf("key" to "walks", "value" to it + 1))
            }
        }
        walks?.let { words = "Walks so far: $it" }
        val tree = node(
            "page", "App.Page", mapOf("title" to "Walks"),
            node("count", "Text", mapOf("text" to words)),
            node("add", "Screen.Button", mapOf("label" to "Add a walk", "disabled" to (walks == null))),
        )
        // Until the walks are read there is nothing to show, so Android keeps its launch screen up.
        return OuroAppPacket(ComposedJson.stringify(mapOf("v" to 2L, "jobs" to jobs) + if (words.isEmpty()) emptyMap() else mapOf("tree" to tree)))
    }

    private fun job(id: String, kind: String, input: Any?) = mapOf("id" to id, "kind" to kind, "input" to input)

    private fun node(id: String, component: String, props: Map<String, Any?>, vararg children: Any?) =
        mapOf("id" to id, "component" to component, "props" to props, "children" to children.toList())
}
