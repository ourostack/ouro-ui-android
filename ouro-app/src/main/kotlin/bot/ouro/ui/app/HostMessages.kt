// The checks on every message, job and reply that passes between a host and its brain: core's src/app-host.mts, ported.
// The shapes are in core's docs/decisions/2026-12-29-app-host.md. JSON values are the kit's: null, Boolean, Long or
// Double, String, List and Map (ComposedJson), so a whole number keeps all 64 bits. A field that holds bytes holds a
// ByteArray here, and travels to and from the brain in an OuroAppPacket.
package bot.ouro.ui.app

import bot.ouro.ui.actions.OuroPressOrigin
import bot.ouro.ui.hx.composed.ComposedJson

internal typealias Json = Map<String, Any?>

private const val MAX_SAFE = 9_007_199_254_740_991L
private const val MAX_LEVELS = 100

internal object HostMessages {
    const val VERSION = 2L
    val JOB_ERRORS = listOf("missing", "damaged", "locked", "offline", "refused", "timed-out", "cancelled", "unsupported")
    private val STORE_ERRORS = JOB_ERRORS - "offline"

    /** The failures each kind may answer with. An app's own kinds may answer with any. */
    val ERRORS_BY_KIND: Map<String, List<String>> = mapOf(
        "request" to listOf("damaged", "offline", "refused", "timed-out", "cancelled", "unsupported"),
        "file-read" to STORE_ERRORS,
        "file-write" to STORE_ERRORS,
        "file-delete" to STORE_ERRORS - "damaged",
        "setting-read" to STORE_ERRORS,
        "setting-write" to STORE_ERRORS,
        "key-read" to STORE_ERRORS,
        "key-write" to STORE_ERRORS,
        "random" to listOf("refused", "timed-out", "cancelled", "unsupported"),
        "action" to JOB_ERRORS,
    )

    /** The jobs that change the store. */
    val STORE_JOBS = setOf("file-write", "file-delete", "setting-write", "key-write")

    private val BYTE_FIELDS: Map<Any?, String> = mapOf("request" to "body", "file-write" to "bytes", "key-write" to "bytes")

    /** Packs a checked message. Its bytes are listed in the order their fields come. */
    fun pack(message: Json): OuroAppPacket {
        val bytes = mutableListOf<ByteArray>()
        fun placed(v: Any?): Any? = when (v) {
            is ByteArray -> bytes.size.toLong().also { bytes += v }
            is Map<*, *> -> v.mapValues { placed(it.value) }
            is List<*> -> v.map(::placed)
            else -> v
        }
        return OuroAppPacket(ComposedJson.stringify(placed(message)), bytes)
    }

    /**
     * Reads a reply. What comes back is untrusted: give it to [replyProblems]. Throws when the text isn't JSON.
     *
     * A place that isn't in the list, or that an earlier field took, stays a number, and the checks refuse it as they do
     * any wrong value. Each array is copied, so the brain may use its own again.
     */
    fun unpack(packet: OuroAppPacket): Any? {
        val parsed = ComposedJson.parse(packet.json)
        val reply = obj(parsed)
        val jobs = reply?.get("jobs") as? List<*> ?: return parsed
        val left = packet.bytes.toMutableList<ByteArray?>()
        fun filled(raw: Any?): Any? {
            val job = obj(raw) ?: return raw
            val field = BYTE_FIELDS[job["kind"]] ?: return raw
            val input = obj(job["input"]) ?: return raw
            val place = whole(input[field])?.takeIf { it >= 0 && it < left.size }?.toInt() ?: return raw
            val bytes = left[place] ?: return raw
            left[place] = null
            return job + ("input" to input + (field to bytes.copyOf()))
        }
        return reply + ("jobs" to jobs.map(::filled))
    }

    /** Problems in a message to the brain. With [job], an answer is checked against the job it answers too. */
    fun messageProblems(value: Any?, job: Json? = null): List<String> {
        val p = Problems()
        jsonOrBytes(value, "$", p)
        if (p.any()) return p.list
        val m = obj(value) ?: return listOf("$: expected an object")
        fun check(vararg own: Pair<String, Check>, optional: Map<String, Check> = emptyMap()) =
            shape(ENVELOPE + ("type" to any) + own, optional)(m, "$", p)
        when (m["type"]) {
            "start" -> check("capabilities" to unique, "link" to orNull(text), "seed" to seed, "device" to device)
            "answer" -> {
                check("id" to text, "result" to result)
                if (job != null) answerProblems(m, job, p)
            }
            "event" -> check("id" to text, "event" to text, optional = mapOf("value" to jsonObject, "origin" to oneOf(OuroPressOrigin.entries.map { it.wire })))
            "wake" -> check()
            "errand" -> check("id" to text, "value" to json)
            "life" -> check("state" to oneOf(listOf("foreground", "background", "closing")))
            "device" -> {
                val changed = CHANGES[m["change"]]
                when {
                    m["change"] == "back" -> check("change" to any)
                    changed != null -> check("change" to any, "value" to changed)
                    else -> p.add("$.change", "unknown device change")
                }
            }
            else -> p.add("$.type", "unknown message type")
        }
        return p.list
    }

    private fun answerProblems(m: Json, job: Json, p: Problems) {
        if (m["id"] != job["id"]) p.add("$.id", "does not match the job")
        val r = obj(m["result"]) ?: return
        val kind = job["kind"]
        val errors = ERRORS_BY_KIND[kind]
        if (errors != null && r["ok"] == false && r["error"] !in errors) p.add("$.result.error", "not a failure for this job kind")
        if (r["ok"] != true || !r.containsKey("value")) return
        val value = r["value"]
        (RESULTS[kind] ?: json)(value, "$.result.value", p)
        val count = obj(job["input"])?.get("count")
        if (kind == "random" && value is ByteArray && count is Number && value.size.toLong() != count.toLong()) {
            p.add("$.result.value", "does not match the requested byte count")
        }
    }

    /** Problems in a reply, its tree apart: a screen that can't be drawn leaves the rest of its reply standing. */
    fun replyProblems(value: Any?): List<String> {
        val p = Problems()
        val whole = obj(value)
        val refusesVersion = whole?.containsKey("unsupportedVersion") == true
        val rest = if (whole != null && !refusesVersion) whole - "tree" else value
        jsonOrBytes(rest, "$", p)
        if (p.any()) return p.list
        if (refusesVersion) {
            shape(mapOf("v" to version, "unsupportedVersion" to count))(rest, "$", p)
            return p.list
        }
        shape(
            mapOf("v" to version),
            mapOf("jobs" to array(jobShape), "cancel" to unique, "wakeAt" to time, "errandsDone" to unique, "focus" to text, "say" to text, "canBack" to bool),
        )(rest, "$", p)
        val ids = (obj(rest)?.get("jobs") as? List<*>).orEmpty().mapNotNull { obj(it)?.get("id") as? String }
        if (ids.toSet().size != ids.size) p.add("$.jobs", "duplicate job id")
        return p.list
    }

    @Suppress("UNCHECKED_CAST")
    fun obj(v: Any?): Json? = if (v is Map<*, *> && v.keys.all { it is String }) v as Json else null

    /** A whole number, or null: 1 and 1.0 are the same number in JSON. */
    fun whole(v: Any?): Long? = when (v) {
        is Long -> v
        is Int, is Short, is Byte -> (v as Number).toLong()
        is Double -> if (v % 1.0 == 0.0 && v >= -MAX_SAFE && v <= MAX_SAFE) v.toLong() else null
        else -> null
    }

    /** Whether text has nothing but space in it, as JavaScript's trim sees it. */
    fun blank(s: String) = s.all { it in '\t'..'\r' || it == '\uFEFF' || it == '\u2028' || it == '\u2029' || it.category == CharCategory.SPACE_SEPARATOR }
}

private class Problems {
    val list = mutableListOf<String>()
    fun add(path: String, expected: String) { list += "$path: $expected" }
    fun any() = list.isNotEmpty()
}

private typealias Check = (value: Any?, path: String, problems: Problems) -> Unit

private fun check(expected: String, sound: (Any?) -> Boolean): Check = { v, at, p -> if (!sound(v)) p.add(at, expected) }

private val any: Check = { _, _, _ -> }
private val text = check("expected a non-empty string") { it is String && !HostMessages.blank(it) }
private val string = check("expected a string") { it is String }
private val bool = check("expected a boolean") { it is Boolean }
private val time = check("expected a whole number of milliseconds") { HostMessages.whole(it) != null }
private val positive = check("expected a positive finite number") { it is Number && it.toDouble() > 0 && it.toDouble().isFinite() }
private val count = check("expected a positive safe integer") { v -> HostMessages.whole(v)?.let { it in 1..MAX_SAFE } == true }
private val version = check("expected ${HostMessages.VERSION}") { HostMessages.whole(it) == HostMessages.VERSION }
private val nothing = check("expected null") { it == null }
private val status = check("expected an HTTP status") { v -> HostMessages.whole(v)?.let { it in 100..599 } == true }
private val bytes = check("expected bytes") { it is ByteArray }
private val seed = check("expected 32 bytes") { it is ByteArray && it.size == 32 }

private fun oneOf(values: List<String>) = check("expected ${values.joinToString(" or ")}") { it in values }
private fun orNull(inner: Check): Check = { v, at, p -> if (v != null) inner(v, at, p) }
private fun array(inner: Check): Check = { v, at, p ->
    if (v is List<*>) v.forEachIndexed { i, x -> inner(x, "$at[$i]", p) } else p.add(at, "expected an array")
}
private val unique: Check = { v, at, p ->
    array(text)(v, at, p)
    if (v is List<*> && v.toSet().size != v.size) p.add(at, "duplicate id")
}

private fun shape(required: Map<String, Check>, optional: Map<String, Check> = emptyMap()): Check = { v, at, p ->
    val o = HostMessages.obj(v)
    if (o == null) p.add(at, "expected an object")
    else {
        for (key in o.keys) if (key !in required && key !in optional) p.add("$at.$key", "unexpected field")
        for ((key, inner) in required) if (o.containsKey(key)) inner(o[key], "$at.$key", p) else p.add("$at.$key", "required")
        for ((key, inner) in optional) if (o.containsKey(key)) inner(o[key], "$at.$key", p)
    }
}

private fun jsonWith(allowsBytes: Boolean): Check = { v, at, p -> jsonAt(v, at, 0, p, allowsBytes) }

private val json = jsonWith(false)

/** What a whole message may hold before anyone knows its shape. The check on each field then says where bytes belong. */
private val jsonOrBytes = jsonWith(true)

private fun jsonAt(v: Any?, at: String, depth: Int, p: Problems, allowsBytes: Boolean) {
    when (v) {
        is ByteArray -> if (!allowsBytes) p.add(at, "expected JSON with at most $MAX_LEVELS levels")
        null, is String, is Boolean, is Long, is Int, is Short, is Byte -> {}
        is Double -> if (!v.isFinite()) p.add(at, "expected a finite number")
            else if (v % 1.0 == 0.0 && HostMessages.whole(v) == null) p.add(at, "integer lost precision")
        else -> {
            val o = HostMessages.obj(v)
            if ((o == null && v !is List<*>) || depth > MAX_LEVELS) p.add(at, "expected JSON with at most $MAX_LEVELS levels")
            else if (o != null) for ((key, x) in o) jsonAt(x, "$at.$key", depth + 1, p, allowsBytes)
            else (v as List<*>).forEachIndexed { i, x -> jsonAt(x, "$at[$i]", depth + 1, p, allowsBytes) }
        }
    }
}

private val network = oneOf(listOf("online", "offline"))
private val device = shape(mapOf("timeZone" to text, "language" to text, "network" to network, "textSize" to positive, "reducedMotion" to bool))
private val ENVELOPE: Map<String, Check> = mapOf("v" to version, "now" to time)
private val CHANGES: Map<Any?, Check> = mapOf(
    "link" to text, "push" to json, "timeZone" to text, "language" to text, "network" to network, "textSize" to positive, "reducedMotion" to bool,
)
private val jsonObject: Check = { v, at, p -> if (HostMessages.obj(v) == null) p.add(at, "expected an object") else json(v, at, p) }

/** Without its job, nobody knows what an answer should hold, but bytes can only be all of it or a request's body. */
private val answerValue: Check = { v, at, p ->
    if (v !is ByteArray) {
        val o = HostMessages.obj(v)
        json(if (o?.get("body") is ByteArray) o - "body" else v, at, p)
    }
}
private val result: Check = { v, at, p ->
    when (HostMessages.obj(v)?.get("ok")) {
        true -> shape(mapOf("ok" to bool, "value" to answerValue))(v, at, p)
        false -> shape(mapOf("ok" to bool, "error" to oneOf(HostMessages.JOB_ERRORS)))(v, at, p)
        else -> p.add("$at.ok", "expected a boolean")
    }
}
private val headers: Check = { v, at, p ->
    val o = HostMessages.obj(v)
    if (o == null) p.add(at, "expected an object")
    else for ((key, x) in o) { text(key, "$at key", p); string(x, "$at.$key", p) }
}
private val requestFields = shape(
    mapOf("url" to text, "method" to text, "headers" to headers, "retryable" to bool),
    mapOf("body" to bytes, "idempotencyKey" to text),
)
private val request: Check = { v, at, p ->
    requestFields(v, at, p)
    val o = HostMessages.obj(v)
    if (o?.get("retryable") == true && !o.containsKey("idempotencyKey")) p.add("$at.idempotencyKey", "required for a retryable request")
}
private val INPUTS: Map<Any?, Check> = mapOf(
    "request" to request,
    "file-read" to shape(mapOf("path" to text)),
    "file-write" to shape(mapOf("path" to text, "bytes" to bytes)),
    "file-delete" to shape(mapOf("path" to text)),
    "setting-read" to shape(mapOf("key" to text)),
    "setting-write" to shape(mapOf("key" to text, "value" to json)),
    "key-read" to shape(mapOf("key" to text)),
    "key-write" to shape(mapOf("key" to text, "bytes" to bytes)),
    "random" to shape(mapOf("count" to count)),
    "action" to shape(mapOf("name" to text, "input" to json)),
)
private val RESULTS: Map<String, Check> = mapOf(
    "request" to shape(mapOf("status" to status, "headers" to headers, "body" to bytes)),
    "file-read" to bytes,
    "file-write" to nothing,
    "file-delete" to nothing,
    "setting-read" to json,
    "setting-write" to nothing,
    "key-read" to bytes,
    "key-write" to nothing,
    "random" to bytes,
    "action" to json,
)
private val jobShape: Check = { v, at, p ->
    val input = INPUTS[HostMessages.obj(v)?.get("kind")] ?: json
    shape(mapOf("id" to text, "kind" to text, "input" to input), mapOf("finish" to bool))(v, at, p)
}

/** Whether two JSON values are the same, whatever order their keys are in and however a number is written. */
internal fun same(a: Any?, b: Any?): Boolean = when {
    a is Number && b is Number -> java.math.BigDecimal(a.toString()).compareTo(java.math.BigDecimal(b.toString())) == 0
    a is Map<*, *> && b is Map<*, *> -> a.keys == b.keys && a.all { (key, x) -> same(x, b[key]) }
    a is ByteArray && b is ByteArray -> a.contentEquals(b)
    a is List<*> && b is List<*> -> a.size == b.size && a.zip(b).all { (x, y) -> same(x, y) }
    else -> a == b
}
