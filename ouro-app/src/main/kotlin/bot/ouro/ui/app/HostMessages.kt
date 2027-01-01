// The checks on every message, job and reply that passes between a host and its brain: core's src/app-host.mts, ported.
// The shapes are in core's docs/decisions/2026-12-29-app-host.md. JSON values are the kit's: null, Boolean, Long or
// Double, String, List and Map (ComposedJson), so a whole number keeps all 64 bits.
// A field that holds bytes is a ByteArray here; in the JSON it is their place in the packet.
package bot.ouro.ui.app

import bot.ouro.ui.actions.OuroPressOrigin
import bot.ouro.ui.hx.composed.ComposedJson

internal typealias Json = Map<String, Any?>

private const val MAX_SAFE = 9_007_199_254_740_991L
private const val MAX_LEVELS = 100
private val HTTPS_LINK = Regex("""https://[^\s/?#]+\S*""")

internal object HostMessages {
    const val VERSION = 3L
    val JOB_ERRORS = listOf("missing", "damaged", "locked", "offline", "refused", "timed-out", "cancelled", "unsupported")
    private val STORE_ERRORS = JOB_ERRORS - "offline"
    private val SEND_ERRORS = listOf("refused", "timed-out", "cancelled", "unsupported")

    /** The failures each kind may answer with. An app's own kinds may answer with any. */
    val ERRORS_BY_KIND: Map<String, List<String>> = mapOf(
        "request" to listOf("damaged", "offline", "refused", "timed-out", "cancelled", "unsupported"),
        "file-read" to STORE_ERRORS,
        "file-write" to STORE_ERRORS,
        "file-delete" to STORE_ERRORS - "damaged",
        "file-list" to STORE_ERRORS - "missing",
        "setting-read" to STORE_ERRORS,
        "setting-write" to STORE_ERRORS,
        "setting-delete" to STORE_ERRORS - "damaged",
        "key-read" to STORE_ERRORS,
        "key-write" to STORE_ERRORS,
        "key-delete" to STORE_ERRORS - "damaged",
        "random" to listOf("refused", "timed-out", "cancelled", "unsupported"),
        "action" to JOB_ERRORS,
        "share" to SEND_ERRORS,
        "compose" to SEND_ERRORS,
    )

    /** The field of a job's input that holds bytes. Any other number a job holds is only a number. */
    private val BYTE_FIELDS = mapOf("request" to "body", "file-write" to "bytes", "key-write" to "bytes")

    /** A message ready for the brain. Its bytes are listed in the order their fields come. */
    fun pack(message: Json): OuroPacket {
        val bytes = mutableListOf<ByteArray>()
        fun placed(v: Any?): Any? = when (v) {
            is ByteArray -> { bytes += v; bytes.size - 1L }
            is Map<*, *> -> v.mapValues { placed(it.value) }
            is List<*> -> v.map(::placed)
            else -> v
        }
        return OuroPacket(ComposedJson.stringify(placed(message)), bytes)
    }

    /**
     * What a brain's packet says, for [replyProblems] to check. Throws when its text isn't JSON.
     *
     * A place that isn't in the list, or that an earlier job took, stays a number, which the check refuses as it does any
     * wrong value.
     */
    fun unpack(reply: OuroPacket): Any? {
        val parsed = ComposedJson.parse(reply.json)
        val said = obj(parsed) ?: return parsed
        val jobs = said["jobs"] as? List<*> ?: return parsed
        val left = reply.bytes.toMutableList<ByteArray?>()
        fun filled(job: Json): Json? {
            val field = BYTE_FIELDS[job["kind"]] ?: return null
            val input = obj(job["input"]) ?: return null
            val place = whole(input[field])?.takeIf { it >= 0 && it < left.size }?.toInt() ?: return null
            val bytes = left[place] ?: return null
            left[place] = null
            return job + ("input" to input + (field to bytes))
        }
        return said + ("jobs" to jobs.map { job -> obj(job)?.let(::filled) ?: job })
    }

    /** The jobs that change the store. */
    val STORE_JOBS = setOf("file-write", "file-delete", "setting-write", "setting-delete", "key-write", "key-delete")

    /** The jobs that put a page of the system's over the app. One runs at a time, and only while the app's own screen is in front. */
    val FRONT_JOBS = setOf("share", "compose")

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

private val json: Check = { v, at, p -> jsonAt(v, at, 0, p, bytesToo = false) }

private val jsonObject: Check = { v, at, p -> if (HostMessages.obj(v) == null) p.add(at, "expected an object") else json(v, at, p) }

/** What a whole message may hold before anyone knows its shape. The check on each field then says where bytes belong. */
private val jsonOrBytes: Check = { v, at, p -> jsonAt(v, at, 0, p, bytesToo = true) }

private fun jsonAt(v: Any?, at: String, depth: Int, p: Problems, bytesToo: Boolean) {
    when (v) {
        null, is String, is Boolean, is Long, is Int, is Short, is Byte -> {}
        is Double -> if (!v.isFinite()) p.add(at, "expected a finite number")
            else if (v % 1.0 == 0.0 && HostMessages.whole(v) == null) p.add(at, "integer lost precision")
        else -> {
            val o = HostMessages.obj(v)
            if (v is ByteArray && bytesToo) return
            if ((o == null && v !is List<*>) || depth > MAX_LEVELS) p.add(at, "expected JSON with at most $MAX_LEVELS levels")
            else if (o != null) for ((key, x) in o) jsonAt(x, "$at.$key", depth + 1, p, bytesToo)
            else (v as List<*>).forEachIndexed { i, x -> jsonAt(x, "$at[$i]", depth + 1, p, bytesToo) }
        }
    }
}

/** Without its job, nobody knows what an answer should hold, but bytes can only be all of it or a request's body. */
private val answerValue: Check = { v, at, p ->
    val o = HostMessages.obj(v)
    if (o?.get("body") is ByteArray) json(o - "body", at, p) else if (v !is ByteArray) json(v, at, p)
}

private val network = oneOf(listOf("online", "offline"))
private val offset = check("expected whole offset seconds within a day") { v -> HostMessages.whole(v)?.let { it in -86_399L..86_399L } == true }
private val timeZoneFields = shape(
    mapOf("name" to text, "from" to time, "until" to time, "offsetSeconds" to offset, "transitions" to array(shape(mapOf("at" to time, "offsetSeconds" to offset)))),
)
private val timeZone: Check = { v, at, p ->
    timeZoneFields(v, at, p)
    val zone = HostMessages.obj(v)
    val from = HostMessages.whole(zone?.get("from"))
    val until = HostMessages.whole(zone?.get("until"))
    if (from != null && until != null) {
        if (from >= until) p.add(at, "from must be before until")
        var previous: Long = from
        (zone?.get("transitions") as? List<*>)?.forEachIndexed { i, x ->
            val moment = HostMessages.whole(HostMessages.obj(x)?.get("at")) ?: return@forEachIndexed
            if (moment <= previous || moment >= until) p.add("$at.transitions[$i].at", "must be ordered strictly inside the interval")
            previous = moment
        }
    }
}
private val firstDayOfWeek = check("expected a weekday from 1 to 7") { v -> HostMessages.whole(v)?.let { it in 1..7 } == true }
private val device = shape(
    mapOf("timeZone" to timeZone, "firstDayOfWeek" to firstDayOfWeek, "language" to text, "network" to network, "textSize" to positive, "reducedMotion" to bool),
    mapOf("foldedShut" to bool),
)
private val ENVELOPE: Map<String, Check> = mapOf("v" to version, "now" to time)
private val CHANGES: Map<Any?, Check> = mapOf(
    "link" to text, "push" to json, "timeZone" to timeZone, "firstDayOfWeek" to firstDayOfWeek, "language" to text,
    "network" to network, "textSize" to positive, "reducedMotion" to bool, "foldedShut" to bool,
)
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
private val httpsLink = check("expected a whole https address") { it is String && HTTPS_LINK.matches(it) }
private val shareFields = shape(emptyMap(), mapOf("text" to text, "url" to httpsLink, "subject" to text))
private val share: Check = { v, at, p ->
    shareFields(v, at, p)
    val o = HostMessages.obj(v)
    if (o != null && !o.containsKey("text") && !o.containsKey("url")) p.add(at, "expected text, url or both")
}
private val INPUTS: Map<Any?, Check> = mapOf(
    "request" to request,
    "file-read" to shape(mapOf("path" to text)),
    "file-write" to shape(mapOf("path" to text, "bytes" to bytes)),
    "file-delete" to shape(mapOf("path" to text)),
    "file-list" to shape(mapOf("folder" to string)),
    "setting-read" to shape(mapOf("key" to text)),
    "setting-write" to shape(mapOf("key" to text, "value" to json)),
    "setting-delete" to shape(mapOf("key" to text)),
    "key-read" to shape(mapOf("key" to text)),
    "key-write" to shape(mapOf("key" to text, "bytes" to bytes)),
    "key-delete" to shape(mapOf("key" to text)),
    "random" to shape(mapOf("count" to count)),
    "action" to shape(mapOf("name" to text, "input" to json)),
    "share" to share,
    "compose" to shape(mapOf("text" to text), mapOf("to" to text, "subject" to text)),
)
private val fileName = check("expected a file's name, without its folder") { it is String && it.isNotEmpty() && '/' !in it }
private val fileNames: Check = { v, at, p ->
    array(fileName)(v, at, p)
    if (v is List<*> && v.toSet().size != v.size) p.add(at, "duplicate name")
}
private val sendOutcome = oneOf(listOf("sent", "closed", "unknown"))
private val RESULTS: Map<String, Check> = mapOf(
    "request" to shape(mapOf("status" to status, "headers" to headers, "body" to bytes)),
    "file-read" to bytes,
    "file-write" to nothing,
    "file-delete" to nothing,
    "file-list" to fileNames,
    "setting-read" to json,
    "setting-write" to nothing,
    "setting-delete" to nothing,
    "key-read" to bytes,
    "key-write" to nothing,
    "key-delete" to nothing,
    "random" to bytes,
    "action" to json,
    "share" to sendOutcome,
    "compose" to sendOutcome,
)
private val jobShape: Check = { v, at, p ->
    val input = INPUTS[HostMessages.obj(v)?.get("kind")] ?: json
    shape(mapOf("id" to text, "kind" to text, "input" to input), mapOf("finish" to bool))(v, at, p)
}

/** Whether two values are the same, whatever order their keys are in and however a number is written. */
internal fun same(a: Any?, b: Any?): Boolean = when {
    a is Number && b is Number -> java.math.BigDecimal(a.toString()).compareTo(java.math.BigDecimal(b.toString())) == 0
    a is Map<*, *> && b is Map<*, *> -> a.keys == b.keys && a.all { (key, x) -> same(x, b[key]) }
    a is List<*> && b is List<*> -> a.size == b.size && a.zip(b).all { (x, y) -> same(x, y) }
    a is ByteArray && b is ByteArray -> a.contentEquals(b)
    else -> a == b
}
