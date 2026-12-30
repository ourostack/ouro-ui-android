// The list's rules. Nothing here knows about Android: an app on several platforms compiles this one file for each.
package bot.ouro.list

import bot.ouro.ui.app.OuroBrain
import bot.ouro.ui.app.OuroPacket
import bot.ouro.ui.hx.composed.ComposedJson

private typealias Fields = Map<*, *>

class ListBrain : OuroBrain {
    private class Thing(val id: String, val name: String)

    /** Null until what was saved has been read. */
    private var things: List<Thing>? = null
    private var nextThing = 1L

    /** What is typed and not added yet, and the number of the edit that made it. */
    private var words = ""
    private var edit = 0L

    /** The thing the person is asked about. */
    private var deleting: Thing? = null
    private var unreadable = false
    private var opened: Thing? = null

    private var jobsAsked = 0
    private var changed = false
    private var saving = false
    private var saveAgainAt: Long? = null

    // One reply's own.
    private val jobs = mutableListOf<Map<String, Any?>>()
    private var say: String? = null

    override suspend fun reply(message: OuroPacket): OuroPacket {
        val m = ComposedJson.parse(message.json) as Fields
        jobs.clear()
        say = null
        when (m["type"]) {
            "start" -> read()
            "answer" -> answered(m["id"] as String, m["result"] as Fields, m["now"] as Long)
            "event" -> did(m["id"] as String, m["event"] as String, m["value"] as? Fields)
            "wake" -> saveAgainAt = null
            "device" -> if (m["change"] == "back") opened = null
        }
        if (changed && !saving && saveAgainAt == null) save()
        return OuroPacket(ComposedJson.stringify(
            buildMap {
                put("v", 2L)
                put("canBack", opened != null)
                tree()?.let { put("tree", it) }
                if (jobs.isNotEmpty()) put("jobs", jobs)
                saveAgainAt?.let { put("wakeAt", it) }
                say?.let { put("say", it) }
            },
        ))
    }

    private fun did(id: String, event: String, value: Fields?) {
        val now = things
        when (event) {
            "change" -> {
                words = value!!["text"] as String
                edit = value["edit"] as Long
                changed = true
            }
            "add" -> {
                val name = (value!!["text"] as String).trim()
                if (now == null || name.isEmpty()) return
                things = listOf(Thing("thing-${nextThing++}", name)) + now
                words = ""
                edit = value["edit"] as Long
                changed = true
                say = "Added $name"
                opened = things!!.first()
            }
            "delete" -> deleting = now?.find { it.id == id }
            "cancel" -> deleting = null
            "confirm" -> {
                val gone = deleting ?: return
                things = now?.filter { it !== gone }
                deleting = null
                changed = true
                say = "Deleted ${gone.name}"
            }
            "press" -> read()
        }
    }

    // ---- Keeping it

    private fun read() {
        unreadable = false
        ask("read", "setting-read", mapOf("key" to "list"))
    }

    /** One save at a time. What changes meanwhile goes in the next. */
    private fun save() {
        saving = true
        changed = false
        val value = mapOf("things" to things!!.map { mapOf("id" to it.id, "name" to it.name) }, "nextThing" to nextThing, "words" to words)
        ask("save", "setting-write", mapOf("key" to "list", "value" to value))
    }

    private fun ask(name: String, kind: String, input: Map<String, Any?>) {
        jobs += mapOf("id" to "$name-${++jobsAsked}", "kind" to kind, "input" to input)
    }

    private fun answered(id: String, result: Fields, now: Long) {
        val ok = result["ok"] == true
        if (id.startsWith("save-")) {
            saving = false
            if (!ok) {
                changed = true
                saveAgainAt = now + 5_000
            }
            return
        }
        when {
            ok -> {
                val saved = result["value"] as Fields
                things = (saved["things"] as List<*>).map { it as Fields; Thing(it["id"] as String, it["name"] as String) }
                nextThing = saved["nextThing"] as Long
                words = saved["words"] as String
            }
            result["error"] == "missing" -> things = emptyList()
            // Anything else may be there still, so it is never taken for an empty list and saved over.
            else -> unreadable = true
        }
    }

    // ---- Showing it

    private fun tree(): Map<String, Any?>? {
        if (unreadable) return node(
            "trouble", "App.Page", mapOf("title" to "List"),
            text("trouble-words", "Your list can't be opened right now."),
            node("try-again", "Screen.Button", mapOf("label" to "Try again")),
        )
        val things = things ?: return null
        opened?.let { return node("thing", "App.Page", mapOf("title" to it.name), text("thing-words", "A page of its own. Back goes to the list.")) }
        val rows = things.map { node(it.id, "App.Thing", mapOf("name" to it.name)) }
        return node(
            "list", "App.Page", mapOf("title" to "List"),
            node("add", "App.Add", mapOf("label" to "Add to the list", "text" to words, "edit" to "$edit")),
            text("not-saved", "Your last change isn't saved yet. This keeps trying.").takeIf { saveAgainAt != null },
            text("nothing", "Nothing on it yet.").takeIf { rows.isEmpty() },
            node("things", "App.Things", emptyMap(), *rows.toTypedArray()).takeIf { rows.isNotEmpty() },
            deleting?.let { node("confirm-${it.id}", "App.Confirm", mapOf("title" to "Delete ${it.name}?", "label" to "Delete")) },
        )
    }

    private fun text(id: String, words: String) = node(id, "Text", mapOf("text" to words))

    private fun node(id: String, component: String, props: Map<String, Any?>, vararg children: Map<String, Any?>?): Map<String, Any?> =
        mapOf("id" to id, "component" to component, "props" to props, "children" to children.filterNotNull())
}
