// Core's screenTreeProblems and screenEventProblems (src/screen.mts, ouro-ui-core v1.17.25), ported. They stand in until
// the part that draws a screen brings its own (https://github.com/ourostack/ouro-ui-android/issues/176); this file goes then.
package bot.ouro.ui.app

import bot.ouro.ui.actions.OuroPressOrigin
import bot.ouro.ui.hx.OuroAccessibleName
import bot.ouro.ui.hx.composed.ComposedCatalog
import bot.ouro.ui.hx.composed.ComposedComponent
import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.composed.ComposedProp
import bot.ouro.ui.hx.composed.OuroComposed
import bot.ouro.ui.hx.composed.PropKind

internal class ScreenEventField(val type: String, val names: String? = null, val all: Boolean = false)

internal class ScreenPart(
    val component: ComposedComponent,
    val events: Map<String, Map<String, ScreenEventField>> = emptyMap(),
    val namedBy: String? = null,
    val covers: Boolean = false,
    val exact: Boolean = false,
) {
    companion object {
        /** A part as core writes one in JSON. */
        fun fromJson(json: Json): ScreenPart {
            val props = objects(json["props"]).mapValues { (_, p) ->
                val type = HostMessages.obj(p["type"]).orEmpty()
                val values = (type["values"] as? List<*>).orEmpty().map { it.toString() }
                ComposedProp(p["description"].toString(), PropKind(type["kind"].toString(), values, type["default"]), p["required"] == true)
            }
            val events = objects(json["events"]).mapValues { (_, event) ->
                objects(event["value"]).mapValues { (_, f) -> ScreenEventField(f["type"].toString(), f["names"] as? String, f["all"] == true) }
            }
            return ScreenPart(ComposedComponent(json["description"].toString(), props), events, json["namedBy"] as? String, json["covers"] == true, json["exact"] == true)
        }

        private fun objects(v: Any?): Map<String, Json> = HostMessages.obj(v).orEmpty().mapValues { HostMessages.obj(it.value).orEmpty() }
    }
}

internal class ScreenChecks(own: Map<String, ScreenPart> = emptyMap()) : ScreenRules {
    // These write to a card's data, which a screen doesn't have.
    private val shown = OuroComposed.COMPONENTS - setOf("TextField", "Checkbox", "Select")
    private val parts: Map<String, ScreenPart> = shown.mapValues { ScreenPart(it.value) } + ("Screen.Button" to BUTTON) + own
    private val catalog = ComposedCatalog("screen", parts.mapValues { it.value.component }, emptyMap())

    override fun treeProblems(tree: Any?): List<String> {
        val problems = OuroComposed.validateTree(catalog, tree).map { "${it.path}: ${it.message}" }.toMutableList()
        // The walks below would exhaust the stack on a tree that nests too deep, and mean nothing on one that isn't a node.
        if (problems.isNotEmpty()) return problems
        val seen = HashSet<String>()
        fun visit(node: Json, at: String) {
            val id = node["id"] as String
            if (!seen.add(id)) problems += "$at/id: ${quoted(id)} is another node's id. Fix: give each its own, and never one that meant something else."
            val props = props(node)
            largeAt(props, "$at/props")?.let { problems += "$it: A screen holds no whole number this large. Fix: send it as text." }
            val component = node["component"] as String
            val part = parts.getValue(component)
            part.namedBy?.let { key ->
                val words = props[key]
                val label = props["@label"]
                if (label is String) {
                    if (component.startsWith("Screen.") && words is String && OuroAccessibleName.fault(label) == null) {
                        OuroAccessibleName.fault(label, words)?.let { problems += "$at/props/@label: @label $it" }
                    }
                } else if (words is String) {
                    OuroAccessibleName.fault(words)?.let { problems += "$at/props/$key: $key $it" }
                } else if (!props.containsKey(key)) {
                    problems += "$at/props/$key: $component needs $key or an @label: a screen reader speaks it."
                }
            }
            // An event names one of these, so each is there once, as a child's id is.
            val lists = part.events.values.flatMap { it.values }.mapNotNull { it.names }.filter { it != "children" }.toSet()
            for (key in lists) {
                val list = props[key] as? List<*> ?: continue
                if (list.toSet().size != list.size) problems += "$at/props/$key: $key holds the same id twice. Fix: give each its own."
            }
            children(node).forEachIndexed { i, child -> visit(child, "$at/children/$i") }
        }
        visit(HostMessages.obj(tree)!!, "")
        return problems
    }

    override fun eventProblems(tree: Json, event: Json, drawn: Json): List<String> = listOfNotNull(eventProblem(tree, event, drawn))

    private fun eventProblem(tree: Json, event: Json, drawn: Json): String? {
        val id = event["id"] as? String
        val name = event["event"] as? String
        if (id == null || name == null) return "An event is { id, event, value?, origin? }."
        (event.keys - setOf("id", "event", "value", "origin")).firstOrNull()?.let { return "/$it: An event has no $it." }
        if (event.containsKey("origin") && OuroPressOrigin.entries.none { it.wire == event["origin"] }) return "/origin: not a way to press."
        val path = pathTo(tree, id)
        val node = path.lastOrNull() ?: return "/id: ${quoted(id)} is no longer on the screen."
        val fields = parts[node["component"]]?.events?.get(name) ?: return "/event: ${node["component"]} has no event ${quoted(name)}."
        if (!isTyping(node, name)) pressProblem(tree, path, drawn, id)?.let { return it }
        val value = if (event.containsKey("value")) HostMessages.obj(event["value"]) ?: return "/value: value is an object of the event's fields." else emptyMap()
        (value.keys - fields.keys).firstOrNull()?.let { return "/value/$it: $name has no $it." }
        for ((key, field) in fields) fieldFault(field, node, value[key])?.let { return "/value/$key: $key $it" }
        return null
    }

    private fun pressProblem(tree: Json, path: List<Json>, drawn: Json, id: String): String? {
        val node = path.last()
        if (props(node)["disabled"] == true) return "/id: ${quoted(id)} is disabled."
        if (node["component"] == "Screen.Button" && props(node)["busy"] == true) return "/id: ${quoted(id)} is busy."
        val cover = topCover(tree)
        if (cover != null && path.none { it === cover }) return "/id: ${quoted(id)} is behind ${quoted(cover["id"] as String)}."
        val before = pathTo(drawn, id)
        if (before.lastOrNull()?.get("component") != node["component"]) return "/id: ${quoted(id)} wasn't on the screen the person acted on."
        // The outermost one, in either tree: it holds any other.
        val now = path.find(::isExact)
        val then = before.find(::isExact)
        if ((now != null || then != null) && !(now != null && then != null && sameToThem(now, then))) {
            return "/id: ${quoted((now ?: then)!!["id"] as String)} changed after the person acted."
        }
        return null
    }

    private fun isExact(node: Json) = parts[node["component"]]?.exact == true || props(node)["exact"] == true

    /** Whether an event is what a person typed: a `change` that sends the number of its edit. */
    private fun isTyping(node: Json, event: String) = event == "change" && parts[node["component"]]?.events?.get(event)?.containsKey("edit") == true

    /** The covering part on top: the last one in the tree, as the last drawn is above the rest. */
    private fun topCover(node: Json): Json? {
        for (child in children(node).asReversed()) topCover(child)?.let { return it }
        return node.takeIf { parts[it["component"]]?.covers == true }
    }

    /** In a field they type in, `text` may differ when `edit` does too: the app answered what they typed just before they pressed. */
    private fun sameToThem(a: Json, b: Json): Boolean {
        if (a["id"] != b["id"] || a["component"] != b["component"] || children(a).size != children(b).size) return false
        val typed = isTyping(a, "change") && !same(props(a)["edit"], props(b)["edit"])
        val typing = if (typed) setOf("text", "edit") else emptySet()
        return same(props(a) - typing, props(b) - typing) && children(a).zip(children(b)).all { (x, y) -> sameToThem(x, y) }
    }

    private fun fieldFault(field: ScreenEventField, node: Json, v: Any?): String? {
        when (field.type) {
            "boolean" -> return if (v is Boolean) null else "is true or false."
            "number" -> return if (v is Number && v.toDouble().isFinite()) null else "is a finite number."
        }
        val texts = if (field.type == "string") listOf(v) else v as? List<*>
        if (texts == null || !texts.all { it is String }) return if (field.type == "string") "is text." else "is a list of text."
        val names = field.names ?: return null
        val now = if (names == "children") children(node).map { it["id"] } else (props(node)[names] as? List<*>).orEmpty()
        texts.find { it !in now }?.let { return "names ${quoted(it as String)}, which isn't there now." }
        if (field.all && (texts.size != now.size || texts.toSet().size != texts.size)) return "holds each one that is there now, once."
        return null
    }

    private companion object {
        fun flag(description: String) = ComposedProp(description, PropKind.flag(false))
        val BUTTON = ScreenPart(
            ComposedComponent(
                "A control a person presses to do one thing, such as Add to list or Send.",
                linkedMapOf(
                    "label" to ComposedProp("The words on it, which are also its spoken name.", PropKind.Text, required = true),
                    "tone" to ComposedProp("The colour role, from the theme.", PropKind.choice(listOf("primary", "secondary", "destructive", "success", "warning"), "primary")),
                    "variant" to ComposedProp("Visual weight.", PropKind.choice(listOf("solid", "soft", "outline", "plain"), "solid")),
                    "size" to ComposedProp("Height.", PropKind.choice(listOf("sm", "md", "lg"), "md")),
                    "disabled" to flag("Can't be pressed, and says so to assistive technology."),
                    "busy" to flag("What it started is still running."),
                    "exact" to flag("A press counts only if the button hasn't changed since the person pressed it."),
                ),
            ),
            events = mapOf("press" to emptyMap()),
            namedBy = "label",
        )

        fun quoted(text: String) = ComposedJson.stringify(text)
        fun props(node: Json): Json = HostMessages.obj(node["props"]).orEmpty()
        fun children(node: Json): List<Json> = (node["children"] as? List<*>).orEmpty().mapNotNull { HostMessages.obj(it) }

        /** The nodes from the root to the one with this id, itself last; empty when it isn't there. */
        fun pathTo(node: Json, id: String): List<Json> {
            if (node["id"] == id) return listOf(node)
            for (child in children(node)) pathTo(child, id).let { if (it.isNotEmpty()) return listOf(node) + it }
            return emptyList()
        }

        fun largeAt(v: Any?, at: String): String? = when (v) {
            is Long -> at.takeIf { v !in -9_007_199_254_740_991L..9_007_199_254_740_991L }
            is Map<*, *> -> v.entries.firstNotNullOfOrNull { (key, x) -> largeAt(x, "$at/$key") }
            is List<*> -> v.withIndex().firstNotNullOfOrNull { (i, x) -> largeAt(x, "$at/$i") }
            else -> null
        }
    }
}

/** Whether two JSON values are the same, whatever order their keys are in and however a number is written. */
internal fun same(a: Any?, b: Any?): Boolean = when {
    a is Number && b is Number -> java.math.BigDecimal(a.toString()).compareTo(java.math.BigDecimal(b.toString())) == 0
    a is Map<*, *> && b is Map<*, *> -> a.keys == b.keys && a.all { (key, x) -> same(x, b[key]) }
    a is List<*> && b is List<*> -> a.size == b.size && a.zip(b).all { (x, y) -> same(x, y) }
    else -> a == b
}
