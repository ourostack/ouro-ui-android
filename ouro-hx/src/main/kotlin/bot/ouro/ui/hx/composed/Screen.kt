package bot.ouro.ui.hx.composed

import bot.ouro.ui.hx.OuroAccessibleName

const val SCREEN_VERSION = 0

/** A screen part retains its full declaration as well as the composed props used to validate its nodes. */
data class ScreenPart(val component: ComposedComponent, val raw: Map<String, Any?>)

/** Deliberately separate from an agent's catalog. */
data class ScreenCatalog(val components: Map<String, ScreenPart>, val screen: Int = SCREEN_VERSION)

/** The roots that are drawn, by id: core's `ScreenPages`. */
data class ScreenPages(
    /** From the back to the front. In a fade [current] goes to full and each one in front of it to clear, both from where they are, and each one behind it stays as it is. The one at the back is always full. */
    val pages: List<String>,
    /** The only one a person can use, and the only one a screen reader or the keyboard finds. */
    val current: String,
)

/** Core's screen rules. Trees and event messages are the original JSON values, without filling defaults. */
object OuroScreenRules {
    private val builtins = setOf("constructor", "toString", "valueOf", "hasOwnProperty", "isPrototypeOf", "propertyIsEnumerable", "toLocaleString", "__proto__", "__defineGetter__", "__defineSetter__", "__lookupGetter__", "__lookupSetter__")
    private val localKinds = listOf("string", "strings", "children", "enum", "boolean", "level", "terms")
    private val hex = Regex("#[0-9a-fA-F]{6}")
    private val origins = listOf("pointer", "keyboard", "assistive-technology")

    @Suppress("UNCHECKED_CAST")
    private fun obj(value: Any?): Map<String, Any?>? = value as? Map<String, Any?>
    private fun field(value: Any?, key: String): Any? = obj(value)?.get(key)
    private fun text(value: Any?) = value is String && value.isNotEmpty()
    private fun json(value: Any?) = ComposedJson.stringify(value)

    private fun localProblems(spec: Any?, at: String): List<String> {
        val out = mutableListOf<String>()
        val s = obj(spec)
        val props = obj(s?.get("props"))
        if (s == null || !text(s["description"]) || props == null) return listOf("$at: is { description, props }.")
        for ((key, prop) in props) {
            if (!key.matches(Regex("[a-z][A-Za-z0-9]*")) || key in builtins) {
                out += "$at: prop $key starts with a lower-case letter, holds letters and digits, and isn't a built-in such as constructor or toString."
                continue
            }
            val p = obj(prop)
            val t = obj(p?.get("type"))
            val kind = t?.get("kind") as? String
            when {
                p == null || p["description"] !is String || kind == null -> out += "$at: prop $key is { description, type: { kind } }."
                kind !in localKinds -> out += "$at: prop $key is $kind; a local component's props are ${localKinds.joinToString(", ")}."
                kind == "enum" && !((t["values"] as? List<*>)?.let { it.isNotEmpty() && it.all { v -> v is String } && it.contains(t["default"]) } == true) -> out += "$at: prop $key is an enum with values and a default among them."
                kind == "boolean" && t["default"] !is Boolean || kind == "level" && (t["default"] !is Number || (t["default"] as Number).toDouble() !in listOf(1.0, 2.0, 3.0)) -> out += "$at: prop $key needs its default."
            }
        }
        return out
    }

    fun screenPartProblems(parts: Any?): List<String> {
        val all = obj(parts) ?: return listOf("parts is an object of { name: spec }.")
        val out = mutableListOf<String>()
        fun unknown(o: Map<String, Any?>, known: List<String>, where: String) {
            for (key in o.keys) if (key !in known) out += "$where has no $key; it holds ${known.joinToString(", ")}."
        }
        for ((name, value) in all) {
            val at = "component $name"
            if (!name.matches(Regex("App\\.[A-Z][A-Za-z0-9]*"))) out += "$at: a screen part of your own is named App. and then a capital letter, letters and digits, such as App.Wheel."
            out += localProblems(value, at)
            val spec = obj(value) ?: continue
            val props = obj(spec["props"]) ?: continue
            unknown(spec, listOf("description", "props", "events", "namedBy", "covers", "exact", "slots", "showsOnly", "contentOnly", "colors", "alsoSpoken"), at)
            fun kindOf(key: Any?): Any? = if (key is String) field(field(props[key], "type"), "kind") else null
            for (key in listOf("disabled", "exact")) {
                val type = obj(field(props[key], "type"))
                if (props.containsKey(key) && !(type?.get("kind") == "boolean" && type["default"] == false)) out += "$at: prop $key is a boolean that is false when left out, because an event's check reads it."
            }
            for (flag in listOf("covers", "exact")) if (spec.containsKey(flag) && spec[flag] !is Boolean) out += "$at: $flag is true or false."
            if (spec.containsKey("namedBy") && kindOf(spec["namedBy"]) != "string") out += "$at: namedBy is one of its string props."
            if (!spec.containsKey("namedBy") && spec["covers"] == true) out += "$at: it covers the screen, so namedBy says which prop a screen reader speaks."
            val slots = spec["slots"] as? List<*>
            if (spec.containsKey("slots") && !(slots != null && slots.all { kindOf(it) in listOf("string", "strings") } && slots.distinct().size == slots.size && kindOf("children") == "children")) out += "$at: slots lists its string and strings props that name its children, each once, and it has a children prop."
            if (slots != null && spec.containsKey("namedBy") && spec["namedBy"] in slots) out += "$at: ${spec["namedBy"]} can't be both a slot and namedBy, or a screen reader would speak a child's id."
            if (spec.containsKey("showsOnly") && !((spec["showsOnly"] as? List<*>)?.all { slots?.contains(it) == true } == true)) out += "$at: showsOnly lists some of its slots."
            if (spec.containsKey("contentOnly")) {
                val only = spec["contentOnly"]
                val known = only is String && (screenParts.containsKey(only) || all.containsKey(only))
                if (!known || kindOf("children") != "children") out += "$at: contentOnly is the name of a screen part, one of core's or the app's own, such as Screen.Button, and it has a children prop."
            }
            for (kind in listOf("colors", "alsoSpoken")) {
                if (spec.containsKey(kind) && !((spec[kind] as? List<*>)?.all { kindOf(it) == "string" && it != spec["namedBy"] && slots?.contains(it) != true } == true)) out += "$at: $kind lists string props that are neither namedBy nor a slot."
            }
            if (!spec.containsKey("events")) continue
            val events = obj(spec["events"])
            if (events == null) {
                out += "$at: events is an object of { name: { description, value? } }."
                continue
            }
            if (!spec.containsKey("namedBy") && spec["covers"] != true && events.isNotEmpty()) out += "$at: a person can use it, so namedBy says which prop a screen reader speaks."
            for ((event, rawEvent) in events) {
                val there = "$at: event $event"
                val e = obj(rawEvent)
                if (e != null) unknown(e, listOf("description", "value"), there)
                if (!event.matches(Regex("[a-z][a-zA-Z]*")) || event in builtins) out += "$there starts with a lower-case letter, holds letters, and isn't a built-in such as constructor or toString."
                if (e == null || !text(e["description"])) {
                    out += "$there is { description, value? }."
                    continue
                }
                val fields = obj(e["value"])
                if (e.containsKey("value") && (fields == null || fields.isEmpty())) {
                    out += "$there's value is an object of { field: { description, type } }; leave it out when it sends nothing."
                    continue
                }
                for ((key, rawField) in fields.orEmpty()) {
                    val where = "$there's $key"
                    val f = obj(rawField)
                    if (f != null) unknown(f, listOf("description", "type", "names", "all"), where)
                    if (!key.matches(Regex("[a-z][a-zA-Z]*")) || key in builtins) out += "$where starts with a lower-case letter, holds letters, and isn't a built-in such as constructor or toString."
                    if (event == "change" && key == "edit" && f != null && f["type"] != "number") out += "$where is a number: a change with an edit is what a person typed."
                    if (f == null || !text(f["description"]) || f["type"] !in listOf("string", "strings", "boolean", "number")) {
                        out += "$where is { description, type }, and its type is string, strings, boolean or number."
                    } else {
                        if (f.containsKey("names") && !(f["type"] in listOf("string", "strings") && kindOf(f["names"]) == if (f["names"] == "children") "children" else "strings")) out += "$where names children or one of its strings props, and is text or a list of text."
                        if (f.containsKey("all") && (f["all"] !is Boolean || (f["all"] == true && (f["type"] != "strings" || !f.containsKey("names"))))) out += "$where can say all only for a list of text with names."
                    }
                }
            }
        }
        return out
    }

    private val button: Map<String, Any?> = mapOf(
        "description" to "A control a person presses to do one thing, such as Add to list or Send.",
        "namedBy" to "label",
        "props" to linkedMapOf(
            "label" to mapOf("description" to "The words on it, which are also its spoken name.", "required" to true, "type" to mapOf("kind" to "string")),
            "tone" to mapOf("description" to "The colour role, from the theme.", "type" to mapOf("kind" to "enum", "values" to listOf("primary", "secondary", "destructive", "success", "warning"), "default" to "primary")),
            "variant" to mapOf("description" to "Visual weight: solid fills with the tone, soft tints, outline draws the edge, plain draws text only.", "type" to mapOf("kind" to "enum", "values" to listOf("solid", "soft", "outline", "plain"), "default" to "solid")),
            "size" to mapOf("description" to "Height. Every size keeps a 44-point target on touch.", "type" to mapOf("kind" to "enum", "values" to listOf("sm", "md", "lg"), "default" to "md")),
            "disabled" to mapOf("description" to "Can't be pressed, and says so to assistive technology.", "type" to mapOf("kind" to "boolean", "default" to false)),
            "busy" to mapOf("description" to "What it started is still running: it keeps its width and can't be pressed again.", "type" to mapOf("kind" to "boolean", "default" to false)),
            "exact" to mapOf("description" to "A press counts only if the button hasn't changed since the person pressed it, such as Delete 3 photos.", "type" to mapOf("kind" to "boolean", "default" to false)),
        ),
        "events" to mapOf("press" to mapOf("description" to "A person pressed it.")),
    )

    private fun screenProp(kind: String, description: String, required: Boolean = false): Map<String, Any?> =
        mapOf("description" to description, "required" to required, "type" to if (kind == "boolean") mapOf("kind" to kind, "default" to false) else mapOf("kind" to kind))

    private val picture = mapOf(
        "description" to "A small picture from the app's own files, such as a sticker or a drawing somebody sent, with an emoji in its place until it is there. It fits the place that holds it, such as a row's media, and anywhere else it is as big as an emoji in the text. For a picture at a web address, use Image.",
        "namedBy" to "label",
        "colors" to listOf("paper"),
        "props" to linkedMapOf(
            "label" to screenProp("string", "What it shows, in words, such as A drawing from Sam. It is only spoken, so it needs no @label.", true),
            "file" to screenProp("string", "The path the app saved the picture under with its file-write job. It is a small PNG, JPEG or WebP, 1024 pixels a side at most. A new picture needs a new path, because a kit keeps the one it has read.", true),
            "emoji" to screenProp("string", "The one emoji that shows until the file is there, and whenever the picture can't be shown.", true),
            "paper" to screenProp("string", "A colour of the app's own behind the picture, such as #f4e6d0, the same in light and dark. Give it to a drawing, whose ink could be the same colour as what is behind. Left out, there is none."),
        ),
    )

    private val reaction = mapOf(
        "description" to "One reaction in a Screen.ReactionRing: an emoji or a small picture a person presses to send it, or presses again to take it back.",
        "namedBy" to "label",
        "colors" to listOf("paper"),
        "props" to linkedMapOf(
            "label" to screenProp("string", "What it is, in words, such as Raised hands. It is only spoken, so it needs no @label.", true),
            "emoji" to screenProp("string", "The one emoji on it. With a picture, it shows until the picture is there, and whenever it can't be shown.", true),
            "picture" to screenProp("string", "A picture to show instead of the emoji, by the path it was saved under, as in Screen.Picture's file."),
            "paper" to screenProp("string", "A colour of the app's own behind the picture, as Screen.Picture's paper is."),
            "mine" to screenProp("boolean", "The person has reacted this way, so a press takes it back."),
            "disabled" to screenProp("boolean", "Can't be pressed, and says so to assistive technology."),
        ),
        "events" to mapOf("press" to mapOf("description" to "A person pressed it. The ring shuts by itself.")),
    )

    private val reactionRing = mapOf(
        "description" to "A round button that opens a ring of reactions over the page.",
        "namedBy" to "label",
        "slots" to listOf("centre"),
        "showsOnly" to listOf("centre"),
        "contentOnly" to "Screen.Reaction",
        "alsoSpoken" to listOf("closeLabel"),
        "props" to linkedMapOf(
            "label" to screenProp("string", "What the button does, only spoken.", true),
            "closeLabel" to screenProp("string", "The close button's name."),
            "open" to screenProp("boolean", "Whether it is open when it first shows."),
            "disabled" to screenProp("boolean", "Can't be opened. An open ring shuts."),
            "centre" to screenProp("string", "The id of the child in the middle, which only shows things."),
            "children" to screenProp("children", "Its reactions, clockwise from the top, and its centre."),
        ),
    )

    private fun screenChoice(description: String, default: String, vararg values: String): Map<String, Any?> =
        mapOf("description" to description, "type" to mapOf("kind" to "enum", "values" to values.toList(), "default" to default))

    private val textField = mapOf(
        "description" to "A labelled field for a line of text a person types, such as an email address. The kit shows what they type at once and numbers each edit, so typing never waits for a tree and nothing typed is lost.",
        "namedBy" to "label",
        "props" to linkedMapOf(
            "label" to screenProp("string", "What the field is for, shown above it and its spoken name. A placeholder is never the name.", true),
            "text" to screenProp("string", "The text in the field. A field that has just appeared takes it. After that, it takes it only when edit is the number of the person's latest edit, and never while a word is half composed, so an answer to older typing never overwrites newer."),
            "edit" to screenProp("string", "The number of the edit that text answers, as text, such as 4: the one its last change sent. A field that has just appeared counts on from it, so its next edit is 5. Left out, it is 0, before anything was typed."),
            "placeholder" to screenProp("string", "An example of what to type, shown while the field is empty."),
            "description" to screenProp("string", "Supporting words under the label, read after the name."),
            "error" to screenProp("string", "What is wrong. The field is invalid while it has one, and its edge turns destructive."),
            "type" to screenChoice("What kind of text it holds; each sets the keyboard and autofill. It never refuses what a person types, so an email field can take a phone number: only error marks it wrong. password adds a show button.", "text", "text", "email", "password", "tel", "url", "search"),
            "variant" to screenChoice("outline draws the box; plain draws none, for a field in a frame the app draws.", "outline", "outline", "plain"),
            "size" to screenChoice("md is 44 points tall; lg is 56 with larger text, for a page's main search.", "md", "md", "lg"),
            "required" to screenProp("boolean", "The field must be filled; the label gets a marker and the name says required."),
            "hideLabel" to screenProp("boolean", "Hides the label's words; the field keeps it as its name."),
            "clearable" to screenProp("boolean", "Adds a Clear button while there is text."),
            "disabled" to screenProp("boolean", "The field and its buttons can't be used."),
        ),
        "events" to mapOf(
            "change" to mapOf(
                "description" to "What the field says now. It is sent after a pause in the typing, when the field leaves the screen, and before the kit tells the app anything else: another event, the system's back, a link, or going to the back. Before those it is sent whenever the newest tree's edit isn't the latest one, even if it was sent before, because an app that started again has lost it. A half-composed word is finished first.",
                "value" to linkedMapOf(
                    "text" to mapOf("description" to "All of the text in the field.", "type" to "string"),
                    "edit" to mapOf("description" to "The number of the person's latest edit, which goes up with each one.", "type" to "number"),
                ),
            ),
            "submit" to mapOf("description" to "Return or Enter in the field. It sends no words, because a change goes first."),
        ),
    )

    private val item = mapOf(
        "description" to "A row in a list: a title, a line under it, and what goes before, after and under the words.",
        "namedBy" to "title",
        "slots" to listOf("media", "actions"),
        "showsOnly" to listOf("media"),
        "colors" to listOf("fill"),
        "props" to linkedMapOf(
            "title" to screenProp("string", "What the row is, such as a recipe's name.", true),
            "description" to screenProp("string", "A short line under the title."),
            "variant" to screenChoice("plain has no frame, for rows in a group; outline is a bordered box for a row on its own.", "plain", "plain", "outline"),
            "size" to screenChoice("Space above and below the words.", "md", "md", "sm"),
            "mediaSize" to screenChoice("icon is a muted tile for a symbol or one emoji, hidden from assistive technology; sm, md and lg are pictures.", "sm", "icon", "sm", "md", "lg"),
            "fill" to screenProp("string", "A colour of the app's own behind the row, such as #4eac63, the same in light and dark. The kit draws the words black or white, whichever reads better on it."),
            "pressable" to screenProp("boolean", "Pressing the row opens something. Left out, it only shows things, and its actions can still be pressed."),
            "media" to screenProp("string", "The id of the child that goes before the words. It only shows something."),
            "actions" to screenProp("strings", "The ids of the children that go after the words, in order."),
            "children" to screenProp("children", "Its media, its actions and its content. The content goes under the words, in this order; where the others are in the list changes nothing."),
        ),
        "events" to mapOf("press" to mapOf("description" to "A person pressed the row, not a control in it.")),
    )

    private val centered = mapOf(
        "description" to "Part of a page with everything in the middle, such as the picture, the title and the words that open a welcome page. It fills the width. What isn't in it, such as the cards under it, stays as it is.",
        "props" to linkedMapOf(
            "gap" to screenChoice("Space between its children, as in a Stack.", "medium", "none", "small", "medium", "large"),
            "children" to screenProp("children", "What it holds, from the top down, as in a vertical Stack, except that each child that keeps its own width is in the middle, and so is every line of a Heading or a Text. Only its own children: what is inside one of them, such as the words in a Card or a vertical Stack, stays as it was.", true),
        ),
    )

    private val confirmDialog = mapOf(
        "description" to "A question over the screen before something happens, with Cancel and one button that does it. It takes no space where it is in the tree, nor a gap or a line, and stays until a tree leaves it out.",
        "namedBy" to "title",
        "covers" to true,
        "exact" to true,
        "alsoSpoken" to listOf("confirmLabel", "cancelLabel"),
        "props" to linkedMapOf(
            "title" to screenProp("string", "The question, such as Delete recipe?", true),
            "description" to screenProp("string", "A line under it. It is read out when the question opens and again when it changes, so it is also where to say that the action failed."),
            "confirmLabel" to screenProp("string", "What the button does, such as Delete, and never OK.", true),
            "cancelLabel" to screenProp("string", "The other button's words, when Cancel isn't right."),
            "tone" to screenChoice("The colour role of the button that does it; destructive for what can't be undone.", "primary", "primary", "destructive"),
            "busy" to screenProp("boolean", "What it started is still running: it keeps its width and can't be pressed again. Cancel still works."),
        ),
        "events" to linkedMapOf(
            "confirm" to mapOf("description" to "A person said yes. Leave the question out of the next tree, or set busy until it is done."),
            "close" to mapOf("description" to "A person said no, with Cancel, Escape or the system's back. It counts even when the question has changed since they saw it."),
        ),
    )

    private val page = mapOf(
        "description" to "A whole screen: a bar with its title, under it what it holds, which scrolls and can be refreshed, and a footer that stays at the bottom. It is the root of its tree.",
        "namedBy" to "title",
        "slots" to listOf("footer"),
        "colors" to listOf("fill"),
        "alsoSpoken" to listOf("refreshLabel", "refreshingLabel"),
        "props" to linkedMapOf(
            "title" to screenProp("string", "The page's name, in the bar.", true),
            "hideTitle" to screenProp("boolean", "The page has no bar, such as a step of an app's first run; the title still names it for assistive technology. What it holds may have one level 1 Heading. A page that is refreshable, or has a fill, has its bar."),
            "fill" to screenProp("string", "A colour of the app's own for the bar, such as #6b3f1d, the same in light and dark. The kit draws what is on it black or white, whichever reads better."),
            "layout" to screenChoice("inset puts margins around the children and a gap between them; edge has neither, for rows that run from side to side.", "inset", "inset", "edge"),
            "refreshable" to screenProp("boolean", "A person can ask for what's new, by pulling the page down or with the platform's other ways."),
            "refreshing" to screenProp("boolean", "What's new is on its way, whoever asked. The page can still be used, and can't be refreshed again."),
            "refreshLabel" to screenProp("string", "The name of the button or action that refreshes, when Refresh isn't right."),
            "refreshingLabel" to screenProp("string", "What assistive technology says while it refreshes, when Refreshing isn't right."),
            "footer" to screenProp("strings", "The ids of the children that stay at the bottom while the rest scrolls, from the top down, such as the page's main button and a short line. Each is a Screen.Button or a Text. They sit at the bottom when everything fits too, so nothing above moves them. When they would leave too little room for the rest, as very large text or the keyboard can, they come after it and scroll with it."),
            "fadesIn" to screenProp("boolean", "It fades in over the page before when it becomes the root in place of one with another id, such as an app's tabs after its first run. Left out, the change is as the platform does it. Only for the root."),
            "children" to screenProp("children", "Its footer, and what it holds, from the top down, laid out as in a vertical Stack. A Heading in it is level 2 or 3, because the title is level 1, unless hideTitle is on."),
        ),
        "events" to mapOf("refresh" to mapOf("description" to "A person asked for what's new.")),
    )

    private fun part(raw: Map<String, Any?>): ScreenPart {
        val props = obj(raw["props"]).orEmpty().mapValues { (_, v) ->
            val p = obj(v)!!
            val t = obj(p["type"])!!
            ComposedProp(p["description"] as String, PropKind(t["kind"] as String, (t["values"] as? List<*>)?.filterIsInstance<String>().orEmpty(), t["default"]), p["required"] == true)
        }
        return ScreenPart(ComposedComponent(raw["description"] as String, props), raw)
    }

    private val tabView = mapOf(
        "description" to "An app's main pages, one at a time, with the platform's own tabs to go between them. It is the root of its tree.",
        "namedBy" to "label",
        "contentOnly" to "Screen.Tab",
        "alsoSpoken" to listOf("loadingLabel"),
        "props" to linkedMapOf(
            "label" to screenProp("string", "What the tabs are for, such as Main. It is only spoken.", true),
            "current" to screenProp("string", "The id of the tab that is showing.", true),
            "loadingLabel" to screenProp("string", "What assistive technology says while an empty page waits."),
            "children" to screenProp("children", "Two to five tabs, in order."),
        ),
        "events" to mapOf("select" to mapOf(
            "description" to "A person chose another tab. The kit has shown it already.",
            "value" to mapOf("tab" to mapOf("description" to "The id of the tab they chose.", "type" to "string", "names" to "children")),
        )),
    )

    private val tab = mapOf(
        "description" to "One of an app's main pages in a Screen.TabView: a symbol over a short word, and the page it shows.",
        "namedBy" to "label",
        "contentOnly" to "Screen.Page",
        "props" to linkedMapOf(
            "label" to screenProp("string", "The word under the symbol, which is also its spoken name.", true),
            "icon" to screenChoice("What the symbol means.", "list", "home", "search", "chat", "people", "person", "settings", "list", "calendar", "heart", "bell", "target", "add", "book", "photo", "map", "cart"),
            "children" to screenProp("children", "Its one page. Only the current tab needs one."),
        ),
    )

    /** Core's own screen parts, in core's order. */
    private val screenParts = linkedMapOf<String, Map<String, Any?>>(
        "Screen.Button" to button,
        "Screen.TextField" to textField,
        "Screen.Item" to item,
        "Screen.Centered" to centered,
        "Screen.Picture" to picture,
        "Screen.ConfirmDialog" to confirmDialog,
        "Screen.Reaction" to reaction,
        "Screen.ReactionRing" to reactionRing,
        "Screen.Page" to page,
        "Screen.TabView" to tabView,
        "Screen.Tab" to tab,
    )

    fun screenCatalog(parts: Map<String, Any?> = emptyMap()): ScreenCatalog {
        val problems = screenPartProblems(parts)
        require(problems.isEmpty()) { problems.joinToString(" ") }
        val components = linkedMapOf<String, ScreenPart>()
        for ((name, component) in OuroComposed.COMPONENTS) if (name !in OuroComposed.INPUT_COMPONENTS) components[name] = ScreenPart(component, emptyMap())
        for ((name, value) in screenParts) components[name] = part(value)
        for ((name, value) in parts) components[name] = part(obj(value)!!)
        return ScreenCatalog(components)
    }

    /**
     * Core's `screenPages`: the pages to draw once [root] is the newest tree. [showing] is what was drawn until now, null for an
     * app's first tree. Once every page has got to where it was going, the fade is over and only the current one is drawn.
     */
    fun screenPages(showing: ScreenPages?, root: ComposedNode, reducedMotion: Boolean = false): ScreenPages {
        val current = root.id
        val alone = ScreenPages(listOf(current), current)
        if (showing == null || reducedMotion) return alone
        if (current == showing.current) return showing
        if (root.props["fadesIn"] != true) return alone
        return ScreenPages(if (current in showing.pages) showing.pages else showing.pages + current, current)
    }

    private fun tree(value: Any?): Any? = if (value is ComposedNode) value.toJson() else value
    private fun node(value: Any?): Map<String, Any?>? {
        val n = obj(value) ?: return null
        return if (n["id"] is String && n["component"] is String && obj(n["props"]) != null && n["children"] is List<*>) n else null
    }
    private fun children(n: Map<String, Any?>): List<Map<String, Any?>> = (n["children"] as List<*>).mapNotNull(::node)
    private fun events(p: ScreenPart?) = obj(p?.raw?.get("events")).orEmpty()
    private fun fields(event: Any?) = obj(field(event, "value")).orEmpty()

    private fun firstUsable(catalog: ScreenCatalog, value: Any?): String? {
        val n = node(value) ?: return null
        val part = catalog.components[n["component"]]
        if (events(part).isNotEmpty() || part?.raw?.get("covers") == true) return n["id"] as String
        return children(n).firstNotNullOfOrNull { firstUsable(catalog, it) }
    }

    fun screenTreeProblems(catalog: ScreenCatalog, tree: Any?): List<TreeProblem> = screenTreeProblems(catalog, tree, null)

    /**
     * The same problems, found sooner when little changed since [lastGood], a tree that had none with this catalog and
     * hasn't been altered since: a part that says what it said there isn't checked again, except that its id is its own.
     */
    fun screenTreeProblems(catalog: ScreenCatalog, tree: Any?, lastGood: Any?): List<TreeProblem> {
        // Before anything that calls itself, so a tree of any depth gets an answer.
        OuroComposed.tooNested(tree)?.let { return listOf(it) }
        val root = tree(tree)
        val before = if (lastGood is ComposedNode && OuroComposed.tooNested(lastGood) != null) null else tree(lastGood)
        val problems = OuroComposed.validateScreenTree(ComposedCatalog("screen", catalog.components.mapValues { it.value.component }, emptyMap()), root, lastGood = before).toMutableList()
        val seen = mutableSetOf<String>()
        val inPage = node(root)?.get("component") in listOf("Screen.Page", "Screen.TabView")
        // The level 1 heading of each page that hides its title, by the page's place.
        val headed = mutableSetOf<String>()
        // [bare] is the place of the page this is in, if that hides its title, and [covered] says it is in something over such a page.
        fun visit(value: Any?, at: String, was: Any?, bare: String?, covered: Boolean, parent: String? = null) {
            val n = node(value) ?: return
            val earlier = OuroComposed.EarlierChildren(was)
            val id = n["id"] as String
            val component = n["component"] as String
            val props = obj(n["props"])!!
            val part = catalog.components[component]
            val isPage = component == "Screen.Page"
            val bareHere = if (isPage) at.takeIf { props["hideTitle"] == true } else bare
            val coveredHere = !isPage && covered || bareHere != null && part?.raw?.get("covers") == true
            fun visitChildren() = (n["children"] as List<*>).forEachIndexed { i, child -> visit(child, "$at/children/$i", earlier.of(i, child), bareHere, coveredHere, component) }
            if (!seen.add(id)) problems += TreeProblem("$at/id", "${json(id)} is another node's id. Fix: give each its own, and never one that meant something else.")
            // These depend on where the part is or on what is around it, so they are checked in one that says what it said too.
            if (isPage && at.isNotEmpty() && parent != "Screen.Tab") problems += TreeProblem("$at/component", "Screen.Page is a whole screen, so it holds the others. Fix: make it the root, a tab's page, or one of a Screen.TwoPages.")
            if (component == "Screen.TabView" && at.isNotEmpty()) problems += TreeProblem("$at/component", "Screen.TabView is an app's whole window, so it holds the others. Fix: make it the root.")
            if (component == "Screen.Tab" && parent != "Screen.TabView") problems += TreeProblem("$at/component", "Screen.Tab is one tab of a Screen.TabView. Fix: put it in one.")
            if (component == "Screen.TabView") problems += tabProblems(n, props, at)
            if (component == "Screen.Tab" && (n["children"] as List<*>).size > 1) problems += TreeProblem("$at/children", "Screen.Tab shows one page, and this has ${(n["children"] as List<*>).size}. Fix: give it one.")
            if (inPage && component == "Heading" && (props["level"] as? Number)?.toDouble() == 1.0) {
                val why = when {
                    coveredHere -> "What covers the page has a title of its own."
                    bareHere == null -> "The page's title is its one level 1 heading."
                    headed.add(bareHere) -> null
                    else -> "The page has a level 1 heading already."
                }
                if (why != null) problems += TreeProblem("$at/props/level", "$why Fix: use level 2 or 3.")
            }
            if (isPage) problems += pageProblems(n, props, at)
            val checksChildren = part?.raw?.let { it.containsKey("slots") || it.containsKey("contentOnly") } == true
            if (OuroComposed.saysTheSame(was, n) && !checksChildren) return visitChildren()
            val namedBy = part?.raw?.get("namedBy") as? String
            if (namedBy != null) {
                val words = props[namedBy]
                val label = props["@label"]
                if (label is String) {
                    if (component.startsWith("Screen.") && words is String && OuroAccessibleName.fault(label) == null) OuroAccessibleName.fault(label, words)?.let { problems += TreeProblem("$at/props/@label", "@label $it") }
                } else if (words is String) {
                    OuroAccessibleName.fault(words)?.let { problems += TreeProblem("$at/props/$namedBy", "$namedBy $it") }
                } else if (!props.containsKey(namedBy) && part.component.props[namedBy]?.required == false) {
                    problems += TreeProblem("$at/props/$namedBy", "$component needs $namedBy or an @label: a screen reader speaks it.")
                }
            }
            for (key in (part?.raw?.get("alsoSpoken") as? List<*>).orEmpty().filterIsInstance<String>()) {
                (props[key] as? String)?.let { words -> OuroAccessibleName.fault(words)?.let { problems += TreeProblem("$at/props/$key", "$key $it") } }
            }
            for (key in (part?.raw?.get("colors") as? List<*>).orEmpty().filterIsInstance<String>()) {
                (props[key] as? String)?.let { color -> if (!hex.matches(color)) problems += TreeProblem("$at/props/$key", "$key is ${json(color)}, which isn't a colour. Fix: # and six hex digits, such as #4eac63.") }
            }
            val edit = props["edit"]
            if (edit is String && typing(part, "change") && !edit.matches(EDIT)) problems += TreeProblem("$at/props/edit", "edit is ${json(edit)}, which isn't the number of an edit. Fix: send back the one its last change had, in digits such as 4, or leave it out.")
            val placed = mutableSetOf<String>()
            val ids = children(n).map { it["id"] }
            val slots = (part?.raw?.get("slots") as? List<*>).orEmpty().filterIsInstance<String>()
            for (slot in slots) {
                val given = props[slot]
                for (childId in if (given is List<*>) given else listOf(given)) {
                    if (childId !is String) continue
                    if (childId !in ids) problems += TreeProblem("$at/props/$slot", "$slot names ${json(childId)}, which isn't one of its children. Fix: put it in children, or leave it out here.")
                    else if (childId in placed) problems += TreeProblem("$at/props/$slot", "$slot names ${json(childId)}, which already has a place. Fix: name each child once.")
                    placed += childId
                    val child = children(n).firstOrNull { it["id"] == childId }
                    if ((part?.raw?.get("showsOnly") as? List<*>)?.contains(slot) == true) {
                        firstUsable(catalog, child)?.let { used -> problems += TreeProblem("$at/props/$slot", "$slot only shows things, and ${json(used)} is something a person uses. Fix: put it in another place.") }
                    }
                }
            }
            val only = part?.raw?.get("contentOnly") as? String
            if (only != null) for ((i, child) in (n["children"] as List<*>).withIndex()) {
                val c = obj(child) ?: continue
                if (c["id"] is String && c["id"] !in placed && c["component"] != only) problems += TreeProblem("$at/children/$i", "$component is made of $only, and ${json(c["id"])} isn't one. Fix: make it one${if (slots.isNotEmpty()) ", or name it in ${slots.joinToString(" or ")}" else ""}.")
            }
            for (e in events(part).values) for (f in fields(e).values) {
                val names = field(f, "names") as? String
                val list = if (names != null && names != "children") props[names] as? List<*> else null
                if (list != null && list.toSet().size != list.size && problems.none { it.path == "$at/props/$names" }) problems += TreeProblem("$at/props/$names", "$names holds the same id twice. Fix: give each its own.")
            }
            visitChildren()
        }
        visit(root, "", before, null, false)
        return problems
    }

    private fun tabProblems(view: Map<String, Any?>, props: Map<String, Any?>, at: String): List<TreeProblem> = buildList {
        val tabs = view["children"] as List<*>
        if (tabs.size !in 2..5) add(TreeProblem("$at/children", "Screen.TabView holds two to five tabs, and this has ${tabs.size}. Fix: ${if (tabs.size < 2) "add one, or make the page the root" else "put the others in a page"}."))
        val current = props["current"] as? String ?: return@buildList
        val i = tabs.indexOfFirst { field(it, "id") == current }
        val tab = tabs.getOrNull(i)
        if (obj(tab) == null) add(TreeProblem("$at/props/current", "current names ${json(current)}, which isn't one of its tabs. Fix: name one of them."))
        else if (field(tab, "component") == "Screen.Tab" && (field(tab, "children") as? List<*>)?.isEmpty() == true) add(TreeProblem("$at/children/$i/children", "${json(current)} is the tab that is showing, and it has no page. Fix: give it one."))
    }

    private fun pageProblems(page: Map<String, Any?>, props: Map<String, Any?>, at: String): List<TreeProblem> = buildList {
        if (props["hideTitle"] == true) for ((key, why) in listOf("refreshable" to "the refresh button is in the bar", "fill" to "fill colours the bar")) {
            if (props.containsKey(key) && props[key] != false) add(TreeProblem("$at/props/$key", "hideTitle leaves out the bar, and $why. Fix: leave out one of them."))
        }
        val footer = props["footer"] as? List<*> ?: return@buildList
        for (child in page["children"] as List<*>) {
            val c = obj(child) ?: continue
            if (c["id"] in footer && c["component"] != "Screen.Button" && c["component"] != "Text") {
                add(TreeProblem("$at/props/footer", "footer holds buttons and short lines, and ${json(c["id"])} is a ${c["component"]}. Fix: make it a Screen.Button or a Text, or leave it out here."))
            }
        }
    }

    private fun pathTo(n: Map<String, Any?>, id: String): List<Map<String, Any?>> {
        if (n["id"] == id) return listOf(n)
        for (c in children(n)) {
            val rest = pathTo(c, id)
            if (rest.isNotEmpty()) return listOf(n) + rest
        }
        return emptyList()
    }
    private fun topCover(catalog: ScreenCatalog, n: Map<String, Any?>): Map<String, Any?>? {
        for (c in children(n).asReversed()) {
            if (n["component"] == "Screen.TabView" && c["id"] != field(n["props"], "current")) continue
            topCover(catalog, c)?.let { return it }
        }
        return if (catalog.components[n["component"]]?.raw?.get("covers") == true) n else null
    }
    private fun typing(part: ScreenPart?, event: String): Boolean = event == "change" && fields(events(part)[event]).containsKey("edit")

    /** The number of an edit, as a tree holds it: fifteen digits, which every platform's numbers hold exactly. */
    private val EDIT = Regex("0|[1-9][0-9]{0,14}")
    private fun wholeEdit(value: Any?) = value is Number && value.toDouble().let { it >= 0 && it < 1e15 && it == kotlin.math.floor(it) }

    private fun nodeOf(tree: Any?, id: String): Map<String, Any?>? = node(tree(tree))?.let { pathTo(it, id).lastOrNull() }
    internal fun holds(tree: Any?, id: String): Boolean = nodeOf(tree, id) != null
    internal fun componentOf(tree: Any?, id: String): String? = nodeOf(tree, id)?.get("component") as? String

    /** A retained tab page is acted on in the last tree that held it, while the tab itself must still exist. */
    fun screenEventTree(latest: Any?, drawn: Any?, id: String?): Any? {
        if (id == null || OuroComposed.tooNested(latest) != null || OuroComposed.tooNested(drawn) != null) return latest
        val now = node(tree(latest)) ?: return latest
        val before = node(tree(drawn)) ?: return latest
        if (now["component"] != "Screen.TabView" || before["component"] != "Screen.TabView" || now["id"] != before["id"]) return latest
        val path = pathTo(before, id)
        val tab = path.getOrNull(1)?.takeIf { it["component"] == "Screen.Tab" } ?: return latest
        if (path.size < 3) return latest
        val current = children(now).firstOrNull { it["id"] == tab["id"] && it["component"] == "Screen.Tab" } ?: return latest
        return if (children(current).isEmpty()) drawn else latest
    }

    /** Whether [tree] already answers this change, made in one of core's own fields. */
    internal fun answered(tree: Any?, event: Map<String, Any?>): Boolean {
        val field = nodeOf(tree, event["id"] as String) ?: return false
        return (field["component"] as String).startsWith("Screen.") && ((field(field["props"], "edit") as? String)?.toLong() ?: 0L) == (fields(event)["edit"] as? Number)?.toLong()
    }

    /** Whether an event is what a person typed in a field of the tree they saw. */
    internal fun typed(catalog: ScreenCatalog, event: Map<String, Any?>, drawn: Any?): Boolean {
        val field = node(tree(drawn))?.let { pathTo(it, event["id"] as String).lastOrNull() } ?: return false
        return typing(catalog.components[field["component"]], event["event"] as String)
    }

    private fun same(a: Any?, b: Any?): Boolean = when {
        a is Number && b is Number -> a.toDouble() == b.toDouble()
        a is List<*> && b is List<*> -> a.size == b.size && a.indices.all { same(a[it], b[it]) }
        a is Map<*, *> && b is Map<*, *> -> a.keys == b.keys && a.keys.all { same(a[it], b[it]) }
        else -> a == b
    }
    private fun sameToThem(catalog: ScreenCatalog, a: Map<String, Any?>, b: Map<String, Any?>): Boolean {
        if (a["id"] != b["id"] || a["component"] != b["component"] || (a["children"] as List<*>).size != (b["children"] as List<*>).size) return false
        val ap = obj(a["props"])!!
        val bp = obj(b["props"])!!
        val typed = typing(catalog.components[a["component"]], "change") && !same(ap["edit"], bp["edit"])
        val left = if (typed) ap + mapOf("text" to null, "edit" to null) else ap
        val right = if (typed) bp + mapOf("text" to null, "edit" to null) else bp
        val others = children(b)
        return same(left, right) && children(a).withIndex().all { (i, c) -> i < others.size && sameToThem(catalog, c, others[i]) }
    }

    private fun fieldFault(field: Map<String, Any?>, node: Map<String, Any?>, value: Any?): String? {
        val type = field["type"]
        if (type == "boolean") return if (value is Boolean) null else "is true or false."
        if (type == "number") return if (value is Number && value.toDouble().isFinite()) null else "is a finite number."
        val texts = if (type == "string") listOf(value) else value as? List<*>
        if (texts == null || texts.any { it !is String }) return if (type == "string") "is text." else "is a list of text."
        val names = field["names"] as? String ?: return null
        val now = if (names == "children") children(node).map { it["id"] } else obj(node["props"])?.get(names) as? List<*> ?: emptyList<Any?>()
        val gone = texts.firstOrNull { it !in now }
        if (gone != null) return "names ${json(gone)}, which isn't there now."
        if (field["all"] == true && (texts.size != now.size || texts.toSet().size != texts.size)) return "holds each one that is there now, once."
        return null
    }

    fun screenEventProblems(catalog: ScreenCatalog, tree: Any?, event: Any?, drawn: Any?): List<TreeProblem> {
        fun no(path: String, message: String) = listOf(TreeProblem(path, message))
        if (OuroComposed.tooNested(tree) != null || OuroComposed.tooNested(drawn) != null) return no("", "The newest screen and the one the person acted on are both trees that passed their check.")
        val latest = tree(tree)
        val beforeTree = tree(drawn)
        val root = node(latest)
        val drawnRoot = node(beforeTree)
        if (root == null || drawnRoot == null) return no("", "The newest screen and the one the person acted on are both trees that passed their check.")
        val e = obj(event)
        if (e == null || e["id"] !is String || e["event"] !is String) return no("", "An event is { id, event, value?, origin? }.")
        val extra = e.keys.firstOrNull { it !in listOf("id", "event", "value", "origin") }
        if (extra != null) return no("/$extra", "An event has no $extra.")
        if (e.containsKey("origin") && e["origin"] !in origins) return no("/origin", "origin is one of ${origins.joinToString(", ")}.")
        val id = e["id"] as String
        val eventName = e["event"] as String
        val path = pathTo(root, id)
        val n = path.lastOrNull() ?: return no("/id", "${json(id)} is no longer on the screen.")
        val component = n["component"] as String
        val part = catalog.components[component]
        val declared = events(part)[eventName] ?: return no("/event", "$component has no event ${json(eventName)}.")
        if (!typing(part, eventName)) {
            val props = obj(n["props"])!!
            if (props["disabled"] == true) return no("/id", "${json(id)} is disabled.")
            if (component == "Screen.Button" && props["busy"] == true) return no("/id", "${json(id)} is busy.")
            if (component == "Screen.ConfirmDialog" && eventName == "confirm" && props["busy"] == true) return no("/id", "${json(id)} is busy.")
            if (component == "Screen.Item" && props["pressable"] != true) return no("/id", "${json(id)} isn't pressable.")
            if (component == "Screen.Page" && props["refreshable"] != true) return no("/id", "${json(id)} isn't refreshable.")
            if (component == "Screen.Page" && props["refreshing"] == true) return no("/id", "${json(id)} is refreshing.")
            val cover = topCover(catalog, root)
            val wasFree = component == "Screen.TabView" && topCover(catalog, drawnRoot) == null
            if (cover != null && path.none { it === cover } && !wasFree && part?.raw?.get("floats") != true) return no("/id", "${json(id)} is behind ${json(cover["id"])}.")
            fun exact(x: Map<String, Any?>) = catalog.components[x["component"]]?.raw?.get("exact") == true || field(x["props"], "exact") == true
            val before = pathTo(drawnRoot, id)
            if (before.lastOrNull()?.get("component") != component) return no("/id", "${json(id)} wasn't on the screen the person acted on.")
            val now = path.firstOrNull(::exact)
            val then = before.firstOrNull(::exact)
            // Saying no is safe whatever the question has become, and a no that did nothing would leave the person stuck in it.
            val saidNo = component == "Screen.ConfirmDialog" && eventName == "close"
            if (!saidNo && (now != null || then != null) && !(now != null && then != null && sameToThem(catalog, now, then))) return no("/id", "${json((now ?: then)!!["id"])} changed after the person acted.")
        }
        val value = if (e.containsKey("value")) obj(e["value"]) ?: return no("/value", "value is an object of the event's fields.") else emptyMap()
        val fields = fields(declared)
        val stray = value.keys.firstOrNull { !fields.containsKey(it) }
        if (stray != null) return no("/value/$stray", "$eventName has no $stray.")
        for ((key, f) in fields) {
            val fault = fieldFault(obj(f)!!, n, value[key])
            if (fault != null) return no("/value/$key", "$key $fault")
        }
        if (typing(part, eventName) && !wholeEdit(value["edit"])) return no("/value/edit", "edit is a whole number from 0, of up to 15 digits.")
        return emptyList()
    }
}
