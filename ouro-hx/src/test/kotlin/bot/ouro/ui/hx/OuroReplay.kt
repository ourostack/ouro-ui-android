// Core's behaviour-case comparison (vendor/core/ouro-replay.mts), in Kotlin: what a kit observed after each input against
// what the case says must follow. OuroReplayTest runs core's test vector on it; BehaviourCaseTest replays the cases.
package bot.ouro.ui.hx

import bot.ouro.ui.hx.composed.ComposedJson

/** What a case renders that an input presses or focus lands on: a [Node] by role and name, or something in a [Slot]. */
internal sealed interface ReplayTarget {
    data class Node(val role: String, val name: String) : ReplayTarget

    /** The item [name] names, or with no name the first stop the app put in the slot. */
    data class Slot(val slot: String, val name: String? = null) : ReplayTarget
}

/** A finger dragged down from inside [slot]'s scroll viewport, scrolled to its top: [distance] of the viewport's height in [durationMs]. */
internal data class ReplayDrag(val slot: String, val distance: Float, val durationMs: Long)

/** One input: a [key] where focus is, a [press] on a target or [outside] the component, a [drag], or a screen reader's [dismiss]. */
internal data class ReplayInput(val origin: String, val key: String? = null, val press: ReplayTarget? = null, val outside: Boolean = false, val dismiss: Boolean = false, val drag: ReplayDrag? = null)

/** An event the app heard, with what it carries: a change's value, a close's reason or a press's origin. */
internal data class FiredEvent(val event: String, val value: Any? = null, val reason: String? = null, val origin: String? = null) {
    val carries get() = listOf("value" to value, "reason" to reason, "origin" to origin)
}

/** What must follow a step. A state key or a focus left out (null) isn't compared. */
internal data class ReplayThen(val state: Map<String, Any?>, val fires: List<FiredEvent>, val focus: ReplayTarget?, val announce: List<String>)

internal data class BehaviourStep(val input: ReplayInput, val then: ReplayThen)

/** What Android's kit observed after one step. [focus] is null when nothing has it. */
internal data class StepObservation(val state: Map<String, Any?>, val fires: List<FiredEvent>, val focus: ReplayTarget?, val announce: List<String>)

/** One way an observation differs: the [step], counted from 1, the [field], and for `state` its [key]. */
internal data class ReplayDifference(val step: Int, val field: String, val key: String? = null)

internal object OuroReplay {
    /** What an input can change that an agent reads, in the order it is compared. */
    private val STATE_KEYS = listOf("checked", "expanded", "open", "value")
    private val ORIGINS = listOf("pointer", "keyboard", "assistive-technology")
    private val KEYS = listOf("Tab", "Enter", "Space", "Escape", "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight").flatMap { listOf(it, "Shift+$it") }

    private fun sameFired(want: FiredEvent, got: FiredEvent) =
        want.event == got.event && want.carries.zip(got.carries).all { (w, g) -> w.second == null || w.second == g.second }

    private fun sameFires(want: List<FiredEvent>, got: List<FiredEvent>) = want.size == got.size && want.zip(got).all { (w, g) -> sameFired(w, g) }

    /** Every difference, step by step, each step's in the order state, fires, focus, announce. */
    fun differences(steps: List<BehaviourStep>, observed: List<StepObservation>): List<ReplayDifference> = buildList {
        for (i in 0 until maxOf(steps.size, observed.size)) {
            val step = i + 1
            val want = steps.getOrNull(i)?.then
            val got = observed.getOrNull(i)
            if (want == null || got == null) {
                add(ReplayDifference(step, "step"))
                continue
            }
            for (key in STATE_KEYS) if (want.state[key] != null && got.state[key] != want.state[key]) add(ReplayDifference(step, "state", key))
            if (!sameFires(want.fires, got.fires)) add(ReplayDifference(step, "fires"))
            if (want.focus != null && want.focus != got.focus) add(ReplayDifference(step, "focus"))
            if (want.announce != got.announce) add(ReplayDifference(step, "announce"))
        }
    }

    private fun quoted(v: Any?) = ComposedJson.stringify(v)

    private fun said(t: ReplayTarget?): String = when (t) {
        null -> "nothing"
        is ReplayTarget.Slot -> if (t.name == null) "the first stop in slot ${t.slot}" else "${quoted(t.name)} in slot ${t.slot}"
        is ReplayTarget.Node -> "the ${t.role} ${quoted(t.name)}"
    }

    /** An input as words, such as `Escape on the keyboard` or `a pointer press on the checkbox "Wi-Fi"`. */
    fun inputWords(input: ReplayInput): String = when {
        input.key != null -> "${input.key} on the keyboard"
        input.dismiss -> "an assistive-technology dismiss"
        input.drag != null -> "a touch drag down in slot ${input.drag.slot}"
        input.outside -> "a pointer press outside the component"
        else -> "${if (input.origin == "pointer") "a pointer" else "an assistive-technology"} press on ${said(input.press)}"
    }

    private fun saidFired(f: FiredEvent): String {
        val carries = f.carries.filter { it.second != null }.map { (k, v) -> "$k ${quoted(v)}" }
        return if (carries.isEmpty()) f.event else "${f.event} with ${carries.joinToString(" and ")}"
    }

    private fun saidFires(fires: List<FiredEvent>) = if (fires.isEmpty()) "nothing" else fires.joinToString(", then ", transform = ::saidFired)
    private fun saidWords(words: List<String>) = if (words.isEmpty()) "nothing" else words.joinToString(", then ", transform = ::quoted)
    private fun saidState(key: String, value: Any?) = if (value == null) "no $key" else "$key ${quoted(value)}"

    private fun sentence(d: ReplayDifference, steps: List<BehaviourStep>, observed: List<StepObservation>): String {
        val want = steps.getOrNull(d.step - 1)
            ?: return "Step ${d.step} was observed, but the case has ${steps.size} ${if (steps.size == 1) "step" else "steps"}. Fix: replay only the case's steps."
        val got = observed.getOrNull(d.step - 1)
            ?: return "Step ${d.step} (${inputWords(want.input)}) has no observation. Fix: replay every step of the case, in order, and observe after each."
        val after = "After step ${d.step} (${inputWords(want.input)})"
        val then = want.then
        return when (d.field) {
            "state" -> "$after, an agent reads ${saidState(d.key!!, got.state[d.key])}, where the case wants ${saidState(d.key, then.state[d.key])}. Fix: make the input change what the component reports to assistive technology as the spec says."
            "fires" -> "$after, the app hears ${saidFires(got.fires)}, where the case wants ${saidFires(then.fires)}. Fix: report exactly these events to the app, in order, with what each carries."
            "focus" -> "$after, focus is on ${said(got.focus)}, where the case wants ${said(then.focus)}. Fix: move focus as the spec's accessibility.keyboard says (claims focus.order and focus.returns)."
            else -> "$after, it announced ${saidWords(got.announce)}, where the case wants ${saidWords(then.announce)}. Fix: announce a panel's title and description as it opens, and otherwise only what the case says."
        }
    }

    /** What differs, as sentences, each with its fix. Empty when the kit observed what the case says. */
    fun problems(steps: List<BehaviourStep>, observed: List<StepObservation>): List<String> =
        differences(steps, observed).map { sentence(it, steps, observed) }

    /** The line a kit prints for each case, which the cross-kit grid reads from its CI log. */
    fun line(spec: String, id: String, problems: List<String>): String = when (problems.size) {
        0 -> "behaviour $spec/$id: pass"
        1 -> "behaviour $spec/$id: FAIL: ${problems[0]}"
        else -> "behaviour $spec/$id: FAIL: ${problems[0]} (${problems.size - 1} more)"
    }

    /** The line for a case that waits. The grid reads only `pass` and `FAIL`, so it never counts this one. */
    fun waitingLine(spec: String, id: String, why: String) = "behaviour $spec/$id: not run, $why"

    /**
     * What [case] says that this replay can't do or compare, each by where it is, so a case is never replayed with a part of
     * it left out. Read from core's JSON, because [steps] drops a key it doesn't know.
     */
    fun unknown(case: Map<*, *>): List<String> = buildList {
        fun keys(at: String, json: Any?, vararg known: String) {
            if (json is Map<*, *>) json.keys.filter { it !in known }.forEach { add("$at.$it") } else add("$at ${quoted(json)}")
        }
        fun word(at: String, value: Any?, known: List<Any?>) { if (value !in known) add("$at ${quoted(value)}") }
        fun target(at: String, json: Any?) {
            keys(at, json, "role", "name", "slot")
            if (json is Map<*, *> && json["slot"] !is String && (json["role"] !is String || json["name"] !is String)) add("$at ${quoted(json)}")
        }
        keys("case", case, "id", "start", "steps")
        val start = case["start"] as? Map<*, *>
        keys("start", start, "case", "opener", "state", "focus")
        start?.get("state")?.let { keys("start.state", it, "open") }
        for (key in listOf("opener", "focus")) start?.get(key)?.let { target("start.$key", it) }
        for (step in case["steps"] as List<*>) {
            keys("step", step, "input", "then")
            val input = (step as? Map<*, *>)?.get("input") as? Map<*, *>
            keys("input", input, "origin", "key", "press", "dismiss", "drag")
            if (input != null) {
                word("input.origin", input["origin"], ORIGINS)
                if ((input.keys - "origin").size != 1) add("input ${quoted(input)}")
                // Sent from any other origin, it would be replayed as an input the case doesn't state.
                val from = when {
                    "key" in input -> listOf("keyboard")
                    "drag" in input || input["press"] == "outside" -> listOf("pointer")
                    "dismiss" in input -> listOf("assistive-technology")
                    "press" in input -> listOf("pointer", "assistive-technology")
                    else -> ORIGINS
                }
                if (input["origin"] in ORIGINS && input["origin"] !in from) add("input.origin ${quoted(input["origin"])} with ${(input.keys - "origin").joinToString()}")
                if ("key" in input) word("input.key", input["key"], KEYS)
                if ("press" in input && input["press"] != "outside") target("input.press", input["press"])
                if ("dismiss" in input) word("input.dismiss", input["dismiss"], listOf(true))
                if ("drag" in input) {
                    val drag = input["drag"] as? Map<*, *>
                    keys("input.drag", drag, "target", "direction", "scroll", "distance", "durationMs")
                    word("input.drag.direction", drag?.get("direction"), listOf("down"))
                    word("input.drag.scroll", drag?.get("scroll"), listOf("top"))
                    keys("input.drag.target", drag?.get("target"), "slot")
                    for (key in listOf("distance", "durationMs")) if (drag?.get(key) !is Number) add("input.drag.$key ${quoted(drag?.get(key))}")
                }
            }
            val then = (step as? Map<*, *>)?.get("then") as? Map<*, *>
            keys("then", then, "state", "fires", "focus", "announce")
            then?.get("state")?.let { keys("then.state", it, *STATE_KEYS.toTypedArray()) }
            then?.get("focus")?.let { target("then.focus", it) }
            (then?.get("fires") as? List<*>)?.forEach { keys("then.fires", it, "event", "value", "reason", "origin") } ?: add("then.fires ${quoted(then?.get("fires"))}")
            (then?.get("announce") as? List<*>)?.forEach { if (it !is String) add("then.announce ${quoted(it)}") } ?: add("then.announce ${quoted(then?.get("announce"))}")
        }
    }

    // Reading core's JSON.

    fun target(json: Any?): ReplayTarget? = (json as? Map<*, *>)?.let { t ->
        (t["slot"] as String?)?.let { ReplayTarget.Slot(it, t["name"] as String?) } ?: ReplayTarget.Node(t["role"] as String, t["name"] as String)
    }

    private fun state(json: Any?) = (json as? Map<*, *>).orEmpty().map { (k, v) -> k as String to v }.toMap()
    private fun words(json: Any?) = (json as List<*>).map { it as String }
    private fun fires(json: Any?) = (json as List<*>).map { f ->
        f as Map<*, *>
        FiredEvent(f["event"] as String, f["value"], f["reason"] as String?, f["origin"] as String?)
    }

    private fun drag(json: Any?): ReplayDrag? = (json as? Map<*, *>)?.let { d ->
        require(d["direction"] == "down" && d["scroll"] == "top") { "can't replay the drag $d. Fix: teach OuroReplay and BehaviourCaseTest its direction and scroll." }
        ReplayDrag((d["target"] as Map<*, *>)["slot"] as String, (d["distance"] as Number).toFloat(), (d["durationMs"] as Number).toLong())
    }

    fun steps(json: Any?): List<BehaviourStep> = (json as List<*>).map { s ->
        s as Map<*, *>
        val input = s["input"] as Map<*, *>
        val then = s["then"] as Map<*, *>
        BehaviourStep(
            ReplayInput(input["origin"] as String, input["key"] as String?, target(input["press"]), input["press"] == "outside", input["dismiss"] == true, drag(input["drag"])),
            ReplayThen(state(then["state"]), fires(then["fires"]), target(then["focus"]), words(then["announce"])),
        )
    }

    fun observations(json: Any?): List<StepObservation> = (json as List<*>).map { o ->
        o as Map<*, *>
        StepObservation(state(o["state"]), fires(o["fires"]), target(o["focus"]), words(o["announce"]))
    }
}
