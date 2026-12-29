package bot.ouro.ui.app

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.ArrayDeque

/**
 * Preview: the implemented host decisions only. Unsupported inputs fail explicitly rather than
 * pretending the host has handled them. No effects are performed by this class.
 */
class HostDecisions {
    private val queue = ArrayDeque<JsonObject>()
    private val jobs = mutableSetOf<String>()
    private var active = false
    private var lockHeld = false
    private var generation = 0

    fun accept(input: JsonObject): List<JsonObject> {
        val effects = mutableListOf<JsonObject>()
        when (input.string("type")) {
            "open" -> {
                require(input.string("platform") == "web") { "phone starts are not implemented" }
                require(!input.has("inBack") || !input.get("inBack").asBoolean) { "background starts are not implemented" }
                if (input.string("lock") == "busy") {
                    effects += effect("lock", "action", "wait")
                    input.getAsJsonObject("errand")?.let { effects += effect("inbox", "action", "append", "entry", it) }
                    effects += effect("fallback", "reason", "store-in-use")
                    effects += effect("offer-takeover")
                } else {
                    effects += effect("lock", "action", "acquire")
                    start(input, effects)
                }
            }
            "lock-acquired" -> start(input, effects)
            "message" -> {
                queue.add(input.getAsJsonObject("message").deepCopy())
                sendNext(effects)
            }
            "reply" -> {
                if (input.get("generation").asInt != generation) return effects
                check(active) { "reply without an active message is not implemented" }
                val reply = input.getAsJsonObject("reply")
                require(reply.keySet().all { it == "v" || it == "jobs" }) { "reply part is not implemented" }
                require(reply.get("v").asInt == 1) { "version fallback is not implemented" }
                active = false
                for (element in reply.getAsJsonArray("jobs") ?: JsonArray()) {
                    val job = element.asJsonObject
                    require(job.string("kind") == "file-read") { "job kind is not implemented" }
                    check(jobs.add(job.string("id"))) { "reused job ids are not implemented" }
                    effects += effect("start-job", "job", job)
                }
                sendNext(effects)
            }
            "job-result" -> {
                if (input.get("generation").asInt != generation) return effects
                check(jobs.remove(input.string("id"))) { "late job results are not implemented" }
                val message = JsonObject().apply {
                    addProperty("v", 1)
                    add("now", input.get("now"))
                    addProperty("type", "answer")
                    add("id", input.get("id"))
                    add("result", input.get("answer").deepCopy())
                }
                queue.add(message)
                sendNext(effects)
            }
            else -> throw UnsupportedOperationException("${input.string("type")} is not implemented")
        }
        return effects
    }

    private fun start(input: JsonObject, effects: MutableList<JsonObject>) {
        val store = input.getAsJsonObject("store")
        require(store.getAsJsonArray("inbox").isEmpty) { "inbox delivery is not implemented" }
        require(store.get("unprovedStarts").asInt == 0) { "bad starts are not implemented" }
        lockHeld = true
        generation++
        active = true
        effects += effect("send", "message", input.getAsJsonObject("start"))
    }

    private fun sendNext(effects: MutableList<JsonObject>) {
        if (lockHeld && !active && queue.isNotEmpty()) {
            active = true
            effects += effect("send", "message", queue.remove())
        }
    }
}

private fun JsonObject.string(name: String): String = get(name).asString

private fun effect(type: String, vararg fields: Any): JsonObject = JsonObject().apply {
    addProperty("type", type)
    for (index in fields.indices step 2) {
        val name = fields[index] as String
        when (val value = fields[index + 1]) {
            is String -> addProperty(name, value)
            is JsonObject -> add(name, value.deepCopy())
            else -> error("unsupported effect field")
        }
    }
}
