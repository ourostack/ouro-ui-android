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
    private enum class JobState { RUNNING, WAITING, DELIVERED }
    private data class Job(val kind: String, var state: JobState)
    private val jobs = mutableMapOf<String, Job>()
    private var capabilities = emptySet<String>()
    private var active = false
    private var activeType: String? = null
    private var runningMillis = 0L
    private var lockHeld = false
    private var lockWaiting = false
    private var foreground = true
    private var generation = 0
    private var wakeAt: Long? = null
    private var phone = false
    private var unprovedStarts = 0
    private var startedAt = 0L
    private var startAnswered = false
    private var stopped = false
    private var openingLink: com.google.gson.JsonElement? = null

    internal fun observableState(): JsonObject = JsonObject().apply {
        addProperty("lock", if (lockHeld) "held" else if (lockWaiting) "waiting" else "released")
        if (wakeAt == null) add("wakeAt", com.google.gson.JsonNull.INSTANCE) else addProperty("wakeAt", wakeAt)
    }

    fun accept(input: JsonObject): List<JsonObject> {
        val effects = mutableListOf<JsonObject>()
        when (input.string("type")) {
            "open" -> {
                phone = input.string("platform") == "phone"
                require(!input.has("inBack") || !input.get("inBack").asBoolean) { "background starts are not implemented" }
                if (input.string("lock") == "busy") {
                    lockWaiting = true
                    effects += effect("lock", "action", "wait")
                    input.getAsJsonObject("errand")?.let { effects += effect("inbox", "action", "append", "entry", it) }
                    effects += effect("fallback", "reason", "store-in-use")
                    effects += effect("offer-takeover")
                } else {
                    effects += effect("lock", "action", "acquire")
                    start(input, effects)
                }
            }
            "lock-acquired" -> {
                check(lockWaiting && generation == 0) { "lock reacquisition is not implemented" }
                lockWaiting = false
                start(input, effects)
            }
            "message" -> {
                check(!stopped) { "messages after fallback or closing are not implemented" }
                val message = input.getAsJsonObject("message")
                if (message.string("type") == "life") {
                    when (message.string("state")) {
                        "background" -> foreground = false
                        "foreground" -> foreground = true
                        "closing" -> {
                            check(lockWaiting && generation == 0 && queue.isEmpty()) { "closing is not implemented" }
                            effects += effect("lock", "action", "release")
                            lockWaiting = false
                            stopped = true
                            return effects
                        }
                    }
                }
                queue.add(message.deepCopy())
                sendNext(effects)
            }
            "carry-on" -> {
                check(lockWaiting && generation == 0) { "takeover is not implemented" }
                foreground = true
                effects += effect("ask-takeover")
            }
            "reply" -> {
                if (input.get("generation").asInt != generation) return effects
                if (stopped) return effects
                if (!active || input.get("reply")?.isJsonObject != true) {
                    effects += effect("report")
                    return effects
                }
                val reply = input.getAsJsonObject("reply")
                if (activeType != "start" && (!reply.has("v") || reply.get("v").asInt != 1)) {
                    effects += effect("report")
                    return effects
                }
                if (activeType == "start" && (reply.has("unsupportedVersion") || (reply.has("v") && reply.get("v").asInt != 1))) {
                    check(queue.isEmpty() && jobs.isEmpty() && openingLink == null) { "version fallback with waiting work is not implemented" }
                    active = false
                    activeType = null
                    lockHeld = false
                    effects += effect("drop-brain")
                    effects += effect("fallback", "reason", "version")
                    if (phone) effects += numberEffect("persist-starts", "count", 0)
                    effects += effect("lock", "action", "release")
                    stopped = true
                    return effects
                }
                require(reply.keySet().all { it in setOf("v", "jobs", "cancel", "wakeAt") }) { "reply part is not implemented" }
                require(reply.get("v").asInt == 1) { "version fallback is not implemented" }
                if (activeType == "start") {
                    startAnswered = true
                    openingLink = null
                }
                active = false
                activeType = null
                queue.removeIf { it.string("type") == "wake" }
                wakeAt = reply.get("wakeAt")?.asBigDecimal?.longValueExact()
                val newJobs = mutableListOf<JsonObject>()
                for (element in reply.getAsJsonArray("jobs") ?: JsonArray()) {
                    val job = element.asJsonObject
                    val id = job.string("id")
                    val kind = job.string("kind")
                    require(job.get("input")?.isJsonObject == true) { "invalid jobs are not implemented" }
                    require(kind !in setOf("file-write", "file-delete", "setting-read", "setting-write", "key-read", "key-write", "random", "action")) {
                        "job kind is not implemented"
                    }
                    if (jobs.containsKey(id)) {
                        effects += effect("report")
                    } else {
                        jobs[id] = Job(kind, JobState.RUNNING)
                        newJobs += job
                    }
                }
                for (job in newJobs) {
                    val kind = job.string("kind")
                    if (kind == "file-read" || kind == "request" || (kind.startsWith("App.") && kind in capabilities)) {
                        effects += effect("start-job", "job", job)
                    } else {
                        answer(job.string("id"), input.get("now"), error("unsupported"))
                    }
                }
                for (element in reply.getAsJsonArray("cancel") ?: JsonArray()) {
                    val id = element.asString
                    val job = jobs[id] ?: continue
                    if (job.state == JobState.DELIVERED) continue
                    if (job.state == JobState.RUNNING) effects += effect("cancel-job", "id", id)
                    queue.removeIf { it.string("type") == "answer" && it.string("id") == id }
                    answer(id, input.get("now"), error("cancelled"))
                }
                sendNext(effects)
            }
            "job-result" -> {
                if (input.get("generation").asInt != generation) return effects
                val id = input.string("id")
                val job = jobs[id] ?: return effects
                if (job.state != JobState.RUNNING) return effects
                val result = input.getAsJsonObject("answer")
                if (result.get("ok").asBoolean && job.kind == "file-read") {
                    require(result.get("value")?.isJsonPrimitive == true && result.get("value").asJsonPrimitive.isString) {
                        "invalid job results are not implemented"
                    }
                }
                answer(id, input.get("now"), result)
                sendNext(effects)
            }
            "job-timeout" -> {
                if (input.get("generation").asInt != generation) return effects
                val id = input.string("id")
                val job = jobs[id] ?: return effects
                if (job.state != JobState.RUNNING) return effects
                effects += effect("cancel-job", "id", id)
                answer(id, input.get("now"), error("timed-out"))
                sendNext(effects)
            }
            "clock" -> {
                if (active) {
                    val ran = input.get("ran").asBigDecimal.longValueExact()
                    require(ran >= 0) { "running time must not be negative" }
                    if (ran >= 10_000 - runningMillis) {
                        proveStart(input.get("now").asBigDecimal.longValueExact(), effects)
                        stopBrain(input, effects)
                        return effects
                    }
                    runningMillis += ran
                }
                val now = input.get("now").asBigDecimal.longValueExact()
                proveStart(now, effects)
                if (wakeAt?.let { now >= it } == true) {
                    wakeAt = null
                    queue.add(JsonObject().apply {
                        addProperty("v", 1)
                        add("now", input.get("now").deepCopy())
                        addProperty("type", "wake")
                    })
                    check(lockHeld) { "waking without the lock is not implemented" }
                    sendNext(effects)
                }
            }
            "brain-fault" -> {
                if (input.get("generation").asInt != generation || stopped) return effects
                proveStart(input.get("now").asBigDecimal.longValueExact(), effects)
                stopBrain(input, effects)
            }
            else -> throw UnsupportedOperationException("${input.string("type")} is not implemented")
        }
        return effects
    }

    private fun start(input: JsonObject, effects: MutableList<JsonObject>) {
        val store = input.getAsJsonObject("store")
        require(store.getAsJsonArray("inbox").isEmpty) { "inbox delivery is not implemented" }
        unprovedStarts = if (phone) store.get("unprovedStarts").asInt else 0
        if (unprovedStarts >= 2) {
            effects += effect("fallback", "reason", "bad-starts")
            effects += numberEffect("persist-starts", "count", 0)
            effects += effect("lock", "action", "release")
            stopped = true
            return
        }
        unprovedStarts++
        if (phone) effects += numberEffect("persist-starts", "count", unprovedStarts)
        capabilities = input.getAsJsonObject("start").getAsJsonArray("capabilities").map { it.asString }.toSet()
        openingLink = input.getAsJsonObject("start").get("link").takeUnless { it.isJsonNull }?.deepCopy()
        startedAt = input.get("now").asBigDecimal.longValueExact()
        startAnswered = false
        lockHeld = true
        generation++
        active = true
        activeType = "start"
        runningMillis = 0
        effects += effect("send", "message", input.getAsJsonObject("start"))
    }

    private fun sendNext(effects: MutableList<JsonObject>) {
        if (lockHeld && !active && queue.isNotEmpty()) {
            check(foreground || queue.first().string("type") != "life" || queue.first().string("state") != "background") {
                "background lock release is not implemented"
            }
            active = true
            runningMillis = 0
            val message = queue.remove()
            activeType = message.string("type")
            if (message.string("type") == "answer") jobs[message.string("id")]?.state = JobState.DELIVERED
            effects += effect("send", "message", message)
        }
    }

    private fun answer(id: String, now: com.google.gson.JsonElement, result: JsonObject) {
        jobs.getValue(id).state = JobState.WAITING
        queue.add(JsonObject().apply {
            addProperty("v", 1)
            add("now", now.deepCopy())
            addProperty("type", "answer")
            addProperty("id", id)
            add("result", result.deepCopy())
        })
    }

    private fun proveStart(now: Long, effects: MutableList<JsonObject>) {
        if (startAnswered && unprovedStarts > 0 &&
            now.toBigInteger().subtract(startedAt.toBigInteger()) >= 60_000.toBigInteger()
        ) {
            unprovedStarts = 0
            if (phone) effects += numberEffect("persist-starts", "count", 0)
        }
    }

    private fun stopBrain(input: JsonObject, effects: MutableList<JsonObject>) {
        check(queue.isEmpty() && jobs.values.none { it.state != JobState.DELIVERED } && (!phone || openingLink == null)) {
            "stopped brain with waiting work is not implemented"
        }
        effects += effect("drop-brain")
        if (!phone && unprovedStarts < 2) {
            val start = input.getAsJsonObject("start").deepCopy().apply {
                add("now", input.get("now").deepCopy())
                openingLink?.let { add("link", it.deepCopy()) }
            }
            jobs.clear()
            wakeAt = null
            generation++
            unprovedStarts++
            startedAt = input.get("now").asBigDecimal.longValueExact()
            startAnswered = false
            active = true
            activeType = "start"
            runningMillis = 0
            effects += effect("send", "message", start)
            return
        }
        effects += effect("fallback", "reason", if (unprovedStarts >= 2) "bad-starts" else "brain-stopped")
        if (phone && unprovedStarts >= 2) effects += numberEffect("persist-starts", "count", 0)
        effects += effect("lock", "action", "release")
        active = false
        activeType = null
        lockHeld = false
        wakeAt = null
        stopped = true
    }
}

private fun JsonObject.string(name: String): String = get(name).asString

private fun error(reason: String): JsonObject = JsonObject().apply {
    addProperty("ok", false)
    addProperty("error", reason)
}

private fun numberEffect(type: String, name: String, value: Int): JsonObject = JsonObject().apply {
    addProperty("type", type)
    addProperty(name, value)
}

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
