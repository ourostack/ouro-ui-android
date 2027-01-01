// Android's checks for the claims a person at a hardware keyboard, and TalkBack, meet: keyboard.operable, focus.order,
// focus.returns, name.well-formed and theme.same-tree. Each presses real keys on the drawn components and reads where
// Compose says focus is; ClaimsTest runs them.
package bot.ouro.ui.hx

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** What a check found: each thing it looked at, and whether it held. */
internal typealias Findings = MutableList<Pair<Boolean, String>>

// What an agent and TalkBack read of a node, in the specs' words.

internal fun SemanticsNode.within(): List<SemanticsNode> = listOf(this) + children.flatMap { it.within() }
internal fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag)
internal fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
internal fun SemanticsNode.name() = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: texts().joinToString(" ")
internal fun SemanticsNode.focused() = config.getOrNull(SemanticsProperties.Focused) == true
internal fun SemanticsNode.role() = when (config.getOrNull(SemanticsProperties.Role)) {
    Role.Checkbox, Role.Switch -> "checkbox"
    Role.Button, Role.Tab, Role.DropdownList -> "button"
    else -> when {
        config.contains(SemanticsActions.SetText) -> "textbox"
        config.contains(SemanticsProperties.CollectionItemInfo) -> "listitem"
        config.contains(SemanticsProperties.Heading) -> "heading"
        texts().isNotEmpty() -> "text"
        else -> "group"
    }
}

@OptIn(ExperimentalTestApi::class)
internal class KeyboardChecks(private val rule: ComposeContentTestRule, private val sheetModifier: Modifier = Modifier) {
    private var setting by mutableStateOf(LIGHT)
    private var shown by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var round by mutableIntStateOf(0)

    /** Whether a check here is drawing now, so the gallery isn't. */
    val drawing get() = shown != null

    @Composable
    fun Stage() {
        val s = setting
        OuroTheme(s.theme, dark = s.dark, increasedContrast = s.increasedContrast, reduceMotion = true) {
            Box(Modifier.fillMaxSize().testTag("stage")) { key(round) { shown?.invoke() } }
        }
    }

    private fun show(content: @Composable () -> Unit) {
        rule.runOnUiThread { setting = LIGHT; shown = content; round++ }
        rule.waitForIdle()
    }

    /** A page with a stop before and after [content]. */
    private fun page(content: @Composable () -> Unit) = show { Column { PageStop("before"); content(); PageStop("after") } }

    fun done() {
        rule.runOnUiThread { shown = null }
        rule.waitForIdle()
    }

    // Reading the screen.

    private fun roots() = rule.onAllNodes(isRoot()).fetchSemanticsNodes()

    /** The window the keyboard is in: the dialog, sheet or menu that is open, or the page. */
    private fun window(): SemanticsNode = roots().let { all -> all.lastOrNull { r -> r.within().none { it.tag() == "stage" } } ?: all.first() }
    private fun onPage() = window().within().any { it.tag() == "stage" }
    private fun focused(): SemanticsNode? = window().within().firstOrNull { it.focused() }

    /** A stop as the specs write one; a pill is a button there, and an item is named by its title. */
    private fun stop(n: SemanticsNode, kind: String): String = n.tag()?.takeIf { it.startsWith("slot:") }?.let { "slot " + it.removePrefix("slot:") }
        ?: "${if (kind == "reaction-bar") "button" else n.role()} \"${if (kind == "item") n.texts().first() else n.name()}\""

    /** What has focus, by its name or its tag. */
    private fun at(): String = focused()?.let { n -> n.tag()?.takeIf { it == "before" || it == "after" } ?: n.name() } ?: "nothing"

    // Pressing keys.

    private fun press(key: Key, shift: Boolean = false, ctrl: Boolean = false) {
        val id = (focused() ?: window()).id
        rule.onNode(SemanticsMatcher("node $id") { it.id == id }).performKeyInput {
            when {
                shift -> withKeyDown(Key.ShiftLeft) { pressKey(key) }
                ctrl -> withKeyDown(Key.CtrlLeft) { pressKey(key) }
                else -> pressKey(key)
            }
        }
        rule.waitForIdle()
    }

    private fun focus(tag: String) {
        val n = roots().flatMap { it.within() }.first { it.tag() == tag }
        rule.runOnUiThread { n.config[SemanticsActions.RequestFocus].action!!.invoke() }
        rule.waitForIdle()
    }

    /** Tabs from the start of the page until [name] has focus. */
    private fun tabTo(name: String): Boolean {
        focus("before")
        repeat(20) { press(Key.Tab); if (at() == name) return true }
        return false
    }

    /** The stops Tab reaches from here until it is on [until], or back at a stop it has passed. */
    private fun walk(until: String?, shift: Boolean = false, first: SemanticsNode? = null): List<SemanticsNode> {
        val out = listOfNotNull(first).toMutableList()
        repeat(40) {
            press(Key.Tab, shift)
            val n = focused() ?: return out
            if ((until != null && n.tag() == until) || out.any { it.id == n.id }) return out
            out += n
        }
        return out
    }

    private fun clickAt(root: SemanticsNode, x: Float, y: Float) {
        rule.onNode(SemanticsMatcher("root ${root.id}") { it.id == root.id }).performMouseInput { click(Offset(x, y)) }
        rule.waitForIdle()
    }

    // focus.order

    private data class Stops(
        val forward: List<SemanticsNode>, val back: List<SemanticsNode>,
        val forwardEnd: String, val backEnd: String, val forwardComplete: Boolean, val backComplete: Boolean,
    )

    /** Reads both directions and checks that each walk actually reaches its boundary. */
    private fun stops(c: SpecCase): Stops = when {
        !c.overlay -> {
            focus("before")
            val forward = walk("after")
            val forwardEnd = at()
            focus("after")
            val back = walk("before", shift = true)
            Stops(forward, back, forwardEnd, at(), forwardEnd == "after", at() == "before")
        }
        c.beside -> {
            // Tab goes on from what opened the sheet, through the rest of the page, into the sheet.
            focus("after")
            val forward = walk("before")
            val forwardEnd = at()
            focus("before")
            val back = walk("after", shift = true)
            Stops(forward, back, forwardEnd, at(), forwardEnd == "before", at() == "after")
        }
        else -> {
            val first = focused()
            val ignorePicker = c.kind == "emoji-picker"
            val forward = walk(null, first = first).filterNot { ignorePicker && it.tag() == "emoji-picker.native" }
            val forwardEnd = at()
            val forwardComplete = first != null && focused()?.id == first.id
            val back = listOfNotNull(first).let { f -> walk(null, shift = true, first = first).drop(1) + f }
                .filterNot { ignorePicker && it.tag() == "emoji-picker.native" }
            Stops(forward, back, forwardEnd, at(), forwardComplete, first != null && focused()?.id == first.id)
        }
    }

    /** Shows a case and, for an overlay, opens it from the keyboard. */
    fun open(c: SpecCase) {
        show { CasePage(c, sheetModifier) }
        if (c.overlay) { focus("opener"); press(Key.Enter) }
    }

    fun order(kind: String, only: String? = null): Findings = mutableListOf<Pair<Boolean, String>>().also { out ->
        for (c in SpecCase.of(kind).filter { only == null || it.id == only }) {
            open(c)
            if (c.beside) out += (at() == "Open it") to "${c.id}: opening it left focus on ${at()}"
            val stops = stops(c)
            val there = stops.forward.map { stop(it, kind) }
            out += (there == c.focusOrder && (!c.overlay || stops.forwardComplete)) to "${c.id}: Tab reaches $there and ends on ${stops.forwardEnd}, core gives ${c.focusOrder}"
            val returning = stops.back.map { stop(it, kind) }.asReversed()
            out += (returning == c.focusOrder && (!c.overlay || stops.backComplete)) to "${c.id}: Shift+Tab goes back through $returning and ends on ${stops.backEnd}, core gives ${c.focusOrder}"
            if (c.overlay && !c.beside) out += (!onPage()) to "${c.id}: focus stays inside"
        }
    }

    // name.well-formed

    fun names(kind: String): Findings = mutableListOf<Pair<Boolean, String>>().also { out ->
        for (c in SpecCase.of(kind)) {
            open(c)
            // The words the component shows for its own name.
            val shows = when (kind) {
                "badge" -> c.text("text")
                "item", "card", "page-header", "confirm-dialog" -> c.text("title")
                "dialog", "sheet" -> if (c.props.optBoolean("hideTitle")) null else c.text("title")
                "emoji-picker" -> c.text("label")
                "button", "checkbox", "switch", "text-field", "field", "select" -> c.text("label")
                else -> null
            }
            val spoken = roots().flatMap { it.within() }.filter { n -> n.tag() !in setOf("before", "after", "opener", "emoji-picker.native") }.mapNotNull { n ->
                val control = n.config.contains(SemanticsActions.OnClick) || n.config.contains(SemanticsProperties.Focused) || n.config.contains(SemanticsProperties.ContentDescription)
                n.config.getOrNull(SemanticsProperties.PaneTitle) ?: if (control) n.name() else null
            }
            for (name in spoken) OuroAccessibleName.problems(name).let { p -> out += p.isEmpty() to "${c.id}: \"$name\" $p" }
            val all = spoken + roots().flatMap { it.within() }.map { it.texts().joinToString(" ") }
            if (shows != null) out += all.any { OuroAccessibleName.problems(it, shows).isEmpty() } to "${c.id}: a name holds the words it shows, \"$shows\""
            else if (spoken.isEmpty()) out += true to "${c.id}: nothing in it is a control or a picture"
        }
    }

    // theme.same-tree

    private fun state(key: String, v: Any?): String? = when (key) {
        "Focused", "TestTag", "Role", "ContentDescription", OuroReport.name, "Shape" -> null
        "Text" -> "Text=" + (v as List<*>).joinToString("|")
        "CollectionInfo" -> (v as androidx.compose.ui.semantics.CollectionInfo).let { "CollectionInfo=${it.rowCount}x${it.columnCount}" }
        "CollectionItemInfo" -> (v as androidx.compose.ui.semantics.CollectionItemInfo).let { "CollectionItemInfo=${it.rowIndex},${it.columnIndex}" }
        "Selected", "ToggleableState", "StateDescription", "Error", "PaneTitle", "LiveRegion", "EditableText", "InputText", "IsTraversalGroup", "TraversalIndex", "MaxTextLength", "IsEditable" -> "$key=$v"
        else -> key
    }

    private fun tree(n: SemanticsNode, focus: Map<Int, Int>): SameTreeNode {
        val states = mutableSetOf<String>()
        val actions = mutableListOf<String>()
        for ((k, v) in n.config) {
            if (v is AccessibilityAction<*>) actions += k.name + (v.label?.let { " \"$it\"" } ?: "") else state(k.name, v)?.let { states += it }
        }
        // Compose keeps a node's own actions unordered; the custom ones TalkBack lists keep theirs.
        val custom = n.config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }
        return SameTreeNode(n.role(), n.name(), states, actions.sorted() + custom, focus[n.id], n.children.map { tree(it, focus) })
    }

    fun sameTree(kind: String): Findings = mutableListOf<Pair<Boolean, String>>().also { out ->
        for (c in SpecCase.of(kind)) {
            open(c)
            val readings = OuroSameTree.SETTINGS.associate { s ->
                rule.runOnUiThread { setting = s }
                rule.waitForIdle()
                val places = stops(c).forward.withIndex().associate { (i, n) -> n.id to i + 1 }
                s.id to roots().map { tree(it, places) }
            }
            val problems = OuroSameTree.problems(readings)
            out += problems.isEmpty() to "${c.id}: ${if (problems.isEmpty()) "the same tree under ${readings.size} settings" else problems.joinToString(" ")}"
        }
    }

    // keyboard.operable

    private fun Findings.expect(what: String, ok: Boolean) { this += ok to "$what (focus on \"${at()}\")" }

    fun operable(kind: String): Findings = mutableListOf<Pair<Boolean, String>>().also { out ->
        val did = mutableListOf<String>()
        fun Findings.did(what: String, vararg expected: String) { expect("$what: $did", did == expected.toList()); did.clear() }
        when (kind) {
            "button" -> {
                var busy by mutableStateOf(false)
                page { OuroButton("Save", { did += "press" }, busy = busy); OuroButton("Off", { did += "off" }, enabled = false) }
                out.expect("Tab focuses it", tabTo("Save"))
                press(Key.Enter); out.did("Enter presses it", "press")
                press(Key.Spacebar); out.did("Space presses it", "press")
                rule.runOnUiThread { busy = true }; rule.waitForIdle()
                out.expect("it keeps focus while busy", at() == "Save")
                press(Key.Enter); out.did("a busy one isn't pressed again")
                press(Key.Tab); out.expect("a disabled one is no stop", at() == "after")
            }
            "item" -> {
                page { OuroItem("Lemon orzo", onPress = { did += "row" }, actions = { OuroButton("Share", { did += "share" }) }, content = { OuroButton("Like", { did += "like" }) }) }
                focus("before"); press(Key.Tab); out.expect("Tab focuses the row", focused()?.texts()?.firstOrNull() == "Lemon orzo")
                press(Key.Enter); out.did("Enter presses it", "row")
                press(Key.Spacebar); out.did("Space presses it", "row")
                press(Key.Tab); out.expect("a control in its content is the next stop", at() == "Like")
                press(Key.Enter); out.did("Enter presses that control", "like")
                press(Key.Tab); out.expect("its action is its own stop", at() == "Share")
                press(Key.Enter); out.did("Enter presses the action", "share")
            }
            "checkbox", "switch" -> {
                var on by mutableStateOf(false)
                page { if (kind == "checkbox") OuroCheckbox("Wi-Fi", on, { on = it }) else OuroSwitch("Wi-Fi", on, { on = it }) }
                out.expect("Tab focuses it", tabTo("Wi-Fi"))
                press(Key.Spacebar); out.expect("Space turns it on", on && at() == "Wi-Fi")
                press(Key.Spacebar); out.expect("Space turns it off", !on)
                press(Key.Tab); out.expect("it is one stop", at() == "after")
            }
            "text-field" -> {
                var text by mutableStateOf("miso")
                page { OuroTextField("Search", text, { text = it }, clearable = true) }
                out.expect("Tab focuses the input", tabTo("Search"))
                press(Key.Tab); out.expect("Clear is its own stop", at() == "Clear")
                press(Key.Enter); out.expect("Enter on Clear empties it and goes back to the input", text.isEmpty() && at() == "Search")
                page { OuroTextField("Password", "lemon-orzo", {}, type = OuroTextFieldType.Password) }
                out.expect("Show password is its own stop", tabTo("Show password"))
                press(Key.Spacebar); out.expect("Space shows the password and focus stays", at() == "Show password" && focused()?.config?.getOrNull(SemanticsProperties.StateDescription) == "Shown")
                text = "one"
                page { OuroTextField("Notes", text, { text = it }, minLines = 3) }
                tabTo("Notes"); press(Key.Tab); out.expect("Tab moves on from several lines and writes nothing", at() == "after" && text == "one")
                press(Key.Tab, shift = true); out.expect("Shift+Tab comes back", at() == "Notes" && text == "one")
            }
            "select" -> {
                var value by mutableStateOf<String?>(null)
                page { OuroSelect("Course", value, { value = it }, COURSES) }
                out.expect("Tab focuses the button", tabTo("Course"))
                press(Key.Spacebar); out.expect("Space opens the list on the first option", !onPage() && at() == "Starter")
                press(Key.DirectionDown); out.expect("Down moves to the next", at() == "Main")
                press(Key.Enter); out.expect("Enter chooses it and closes", value == "main" && onPage())
                press(Key.Enter); out.expect("Enter opens the list on the chosen option", !onPage() && at() == "Main")
                press(Key.DirectionUp); out.expect("Up moves to the one before", at() == "Starter")
                press(Key.Escape); out.expect("Escape closes without choosing", value == "main" && onPage())
                press(Key.DirectionDown); out.expect("Down opens the list", !onPage())
            }
            "tabs" -> for (vertical in listOf(false, true)) {
                var value by mutableStateOf("ingredients")
                page {
                    OuroTabs(
                        "Recipe", value, { value = it }, listOf(OuroTab("ingredients", "Ingredients"), OuroTab("method", "Method", disabled = true), OuroTab("notes", "Notes")),
                        orientation = if (vertical) OuroOrientation.Vertical else OuroOrientation.Horizontal,
                    )
                }
                val way = if (vertical) "vertical" else "horizontal"
                val (next, back) = if (vertical) Key.DirectionDown to Key.DirectionUp else Key.DirectionRight to Key.DirectionLeft
                out.expect("$way: Tab lands on the selected tab", tabTo("Ingredients"))
                press(next); out.expect("$way: the next arrow skips a disabled tab and selects", value == "notes" && at() == "Notes")
                press(back); out.expect("$way: the arrow back selects the one before", value == "ingredients" && at() == "Ingredients")
                press(Key.MoveEnd); out.expect("$way: End goes to the last", value == "notes" && at() == "Notes")
                press(Key.MoveHome); out.expect("$way: Home goes to the first", value == "ingredients" && at() == "Ingredients")
                press(Key.Tab); out.expect("$way: the list is one stop", at() == "after")
                press(Key.Tab, shift = true); out.expect("$way: Shift+Tab comes back to the selected tab", at() == "Ingredients")
            }
            "tab-bar" -> {
                page { OuroTabBar("Main", "Home", { did += it }, listOf(OuroBarItem("Home") {}, OuroBarItem("Recipes") {}), accessory = OuroBarItem("Search") {}) }
                for (n in listOf("Home", "Recipes", "Search")) {
                    out.expect("Tab reaches $n", tabTo(n))
                    press(Key.Enter); out.did("Enter presses $n", n)
                    press(Key.Spacebar); out.did("Space presses $n", n)
                }
            }
            "sidebar" -> {
                page { OuroSidebar("Main", "Recipes", { did += it }, listOf(OuroSidebarSection(null, listOf(OuroSidebarItem("Recipes", {}), OuroSidebarItem("Cookbooks", {}))))) }
                for (n in listOf("Recipes", "Cookbooks")) {
                    out.expect("Tab reaches $n", tabTo(n))
                    press(Key.Enter); out.did("Enter presses $n", n)
                    press(Key.Spacebar); out.did("Space presses $n", n)
                }
            }
            "swipe-actions" -> {
                page { OuroSwipeActions("Lunch", trailing = listOf(OuroSwipeAction("Delete") { did += "delete" }, OuroSwipeAction("Archive") { did += "archive" })) { BasicText("Lunch") } }
                out.expect("the menu button is a stop", tabTo("Actions for Lunch"))
                press(Key.Enter); out.expect("Enter opens the menu on its first action", !onPage() && at() == "Delete")
                press(Key.DirectionDown); out.expect("Down moves to the next", at() == "Archive")
                press(Key.DirectionUp); out.expect("Up moves back", at() == "Delete")
                press(Key.DirectionDown); press(Key.Enter); out.did("Enter chooses", "archive"); out.expect("and closes", onPage())
                press(Key.Spacebar); out.expect("Space opens the menu", !onPage())
                press(Key.Escape); out.did("Escape chooses nothing"); out.expect("and closes", onPage())
            }
            "reorderable" -> {
                var rows by mutableStateOf(listOf("Intro", "Verse", "Chorus"))
                page { OuroReorderable("Playlist", rows.map { n -> OuroReorderRow(n, n) { BasicText(n) } }, onReorder = { ids, _ -> rows = ids }) }
                out.expect("Tab reaches a handle", tabTo("Reorder Intro"))
                press(Key.Spacebar); press(Key.DirectionDown); out.expect("Space picks it up and Down moves it: $rows", rows == listOf("Verse", "Intro", "Chorus") && at() == "Reorder Intro")
                press(Key.Escape); out.expect("Escape puts it back: $rows", rows == listOf("Intro", "Verse", "Chorus") && at() == "Reorder Intro")
                press(Key.Spacebar); press(Key.DirectionDown); press(Key.Spacebar); press(Key.Escape)
                out.expect("Space drops it: $rows", rows == listOf("Verse", "Intro", "Chorus"))
                press(Key.Enter); out.expect("Enter opens the menu", !onPage() && at() == "Move up")
                press(Key.DirectionDown); press(Key.Enter); out.expect("a choice moves it: $rows", rows == listOf("Verse", "Chorus", "Intro") && onPage())
            }
            "conversation-list" -> {
                val chats = listOf("Mia", "Sam", "Ana").map { OuroConversation(it, it, "") }
                page { OuroConversationList("Conversations", chats, selectedId = "Sam", onSelect = { did += "open $it" }, onMore = { did += "more $it" }) }
                out.expect("Tab lands on the open row", tabTo("Sam, current"))
                press(Key.DirectionDown); out.expect("Down moves to the next row", at() == "Ana")
                press(Key.DirectionUp); press(Key.DirectionUp); out.expect("Up moves to the row before", at() == "Mia")
                press(Key.MoveEnd); out.expect("End goes to the last", at() == "Ana")
                press(Key.MoveHome); out.expect("Home goes to the first", at() == "Mia")
                press(Key.Enter); out.did("Enter opens it", "open Mia")
                press(Key.Spacebar); out.did("Space opens it", "open Mia")
                press(Key.DirectionRight); out.expect("Right goes to its more button", at() == "More options for Mia")
                press(Key.Enter); out.did("Enter presses it", "more Mia")
                press(Key.DirectionLeft); out.expect("Left goes back to the row", at() == "Mia")
                press(Key.DirectionRight); press(Key.Escape); out.expect("Escape goes back to the row", at() == "Mia")
                press(Key.F10, shift = true); out.did("Shift+F10 opens its menu", "more Mia")
                press(Key.Menu); out.did("the Menu key opens its menu", "more Mia")
                press(Key.Tab); out.expect("the list is one stop", at() == "after")
                press(Key.Tab, shift = true); out.expect("and Shift+Tab comes back to the open row", at() == "Sam, current")
                page { Box(Modifier.height(400.dp)) { OuroConversationList("Conversations", (1..60).map { OuroConversation("$it", "Chat $it", "") }, selectedId = "50") } }
                out.expect("in a long list Tab still lands on the open row", tabTo("Chat 50, current"))
                press(Key.MoveHome); out.expect("Home reaches the first, out of view", at() == "Chat 1")
                press(Key.MoveEnd); out.expect("End reaches the last, out of view", at() == "Chat 60")
            }
            "reaction-bar" -> {
                page { OuroReactionBar(listOf(OuroReaction("like", "👍", "Like", 3)), { did += it }, showMore = true, onMore = { did += "more" }) }
                out.expect("Tab reaches a pill", tabTo("Like, 3"))
                press(Key.Spacebar); out.did("Space toggles it", "like")
                press(Key.Enter); out.did("Enter toggles it", "like")
                press(Key.Tab); out.expect("the add button is the next stop", at() == "Add reaction")
                press(Key.Enter); out.did("Enter presses it", "more")
            }
            "message-list" -> {
                val messages = (1..60).map { OuroChatMessage("$it", "Ana", "", "Message $it") }
                page { Box(Modifier.height(400.dp)) { OuroMessageList("Team chat", messages.take(1), hasOlder = true, onLoadOlder = { did += "older" }) } }
                out.expect("Tab reaches Load older messages", tabTo("Load older messages"))
                press(Key.Enter); out.did("Enter presses it", "older")
                press(Key.Spacebar); out.did("Space presses it", "older")
                fun jump() = window().within().any { it.name() == "Jump to latest" }
                fun scroll(by: Float) {
                    val list = window().within().first { it.config.contains(SemanticsActions.ScrollBy) }
                    rule.runOnUiThread { list.config[SemanticsActions.ScrollBy].action!!.invoke(0f, by) }
                    rule.waitForIdle()
                }
                // A long list builds only the messages in view, a short one all of them, and a last message can be taller than the list.
                val tall = OuroChatMessage("tall", "Ana", "", "A long message. ".repeat(200).trim())
                for ((which, sent) in listOf("a long list" to messages, "a short list" to messages.take(15), "a tall last message" to messages.take(15) + tall, "a tall last message in a long list" to messages + tall)) {
                    val newest = "Ana, ${sent.last().text}"
                    page { Box(Modifier.height(400.dp)) { OuroMessageList("Team chat", sent) } }
                    // A long list opens at the last message's top.
                    if (sent.size > MessageListVirtualAbove && sent.last() == tall) scroll(100_000f)
                    out.expect("$which: no jump button at the newest message", !jump())
                    for (key in listOf(Key.Enter, Key.Spacebar)) {
                        scroll(-600f)
                        out.expect("$which: Tab reaches Jump to latest", tabTo("Jump to latest"))
                        press(key)
                        out.expect("$which: $key goes to the newest message", !jump())
                        out.expect("$which: $key puts focus on the newest message", at() == newest)
                    }
                    press(Key.Tab); out.expect("$which: Tab goes on from there", at() == "after")
                    press(Key.Tab, shift = true); out.expect("$which: a message is no stop of its own", at() == "before")
                    scroll(-600f); tabTo("Jump to latest"); scroll(100_000f)
                    out.expect("$which: scrolling to the end with focus on the button puts it on the newest message too", !jump() && at() == newest)
                    scroll(-600f); focus("before")
                    val button = window().within().first { it.name() == "Jump to latest" }.boundsInRoot
                    rule.onNode(SemanticsMatcher("page") { it.id == window().id }).performTouchInput { click(button.center) }
                    rule.waitForIdle()
                    out.expect("$which: a tap goes to the newest message and leaves focus where it was", !jump() && at() == "before")
                }
            }
            "composer" -> {
                var text by mutableStateOf("Hi")
                var sending by mutableStateOf(false)
                var mode by mutableStateOf(OuroComposerSendOn.Enter)
                page { OuroComposer("Message Mia", text, { text = it }, { did += "send $it" }, sendOn = mode, sending = sending) }
                out.expect("Tab reaches the box", tabTo("Message Mia"))
                press(Key.Enter); out.did("Enter sends", "send Hi")
                rule.runOnUiThread { mode = OuroComposerSendOn.ModEnter }; rule.waitForIdle()
                press(Key.Enter, ctrl = true); out.did("Ctrl+Enter sends when it is the key", "send Hi")
                text = "Hi"; rule.waitForIdle()
                press(Key.Tab); out.expect("Tab goes to Send and writes nothing", at() == "Send" && text == "Hi")
                press(Key.Enter); out.did("Enter presses Send", "send Hi")
                rule.runOnUiThread { sending = true }; rule.waitForIdle()
                out.expect("Send keeps focus while sending", at() == "Send")
                press(Key.Enter); out.did("and sends nothing more")
                press(Key.Tab, shift = true); out.expect("Shift+Tab goes back to the box", at() == "Message Mia")
                // Not here: an input method composing a word, which no key a test presses can start, and rich text, which the composer doesn't have.
            }
            "table" -> {
                page { OuroTable("Recipes", listOf("Recipe", "Serves"), listOf(listOf("Orzo", "4")), sortable = listOf("Serves"), onSort = { did += it }) }
                out.expect("Tab reaches a sortable header", tabTo("Serves"))
                press(Key.Enter); out.did("Enter sorts by it", "Serves")
                press(Key.Spacebar); out.did("Space sorts by it", "Serves")
                page { OuroTable("Recipes", listOf("Recipe", "Serves"), listOf(listOf("Orzo", "4"), listOf("Soup", "2")), onRowPress = { did += "row $it" }) }
                focus("before"); press(Key.Tab); press(Key.Tab)
                press(Key.Enter); out.did("Enter follows the second row's link", "row 1")
            }
            "dialog", "sheet", "confirm-dialog" -> {
                var rtl by mutableStateOf(false)
                var open by mutableStateOf(false)
                show {
                    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                        Column { PageStop("before"); OuroButton("Open it", { open = true }); PageStop("after") }
                        when (kind) {
                            "dialog" -> OuroDialog(open, { did += it.name; open = false }, "Edit recipe", footer = { OuroButton("Save", { did += "save" }) })
                            "sheet" -> OuroSheet(open, { did += it.name; open = false }, "Edit recipe", footer = { OuroButton("Save", { did += "save" }) })
                            else -> OuroConfirmDialog(open, { did += "confirm"; open = false }, { did += "cancel"; open = false }, "Delete recipe?", "Delete")
                        }
                    }
                }
                val confirm = kind == "confirm-dialog"
                val first = if (confirm) "Cancel" else "Save"
                fun openIt() { tabTo("Open it"); press(Key.Enter) }
                for (dir in listOf("left to right", "right to left")) {
                    rule.runOnUiThread { rtl = dir == "right to left" }
                    openIt(); out.expect("$dir: focus starts on $first", !onPage() && at() == first)
                    press(Key.Escape); out.did("$dir: Escape closes it", if (confirm) "cancel" else "Escape"); out.expect("$dir: and it is gone", onPage())
                }
                openIt(); press(Key.Enter); out.did("Enter presses $first", if (confirm) "cancel" else "save")
                if (onPage()) openIt()
                press(Key.Tab); press(Key.Enter); out.did("Enter on the next stop presses it", if (confirm) "confirm" else "CloseButton")
                if (kind == "sheet") {
                    show {
                        Box(Modifier.fillMaxSize()) {
                            Column { PageStop("before"); OuroButton("Open it", { open = true }); PageStop("after") }
                            OuroSheet(open, { did += it.name; open = false }, "Preview", side = OuroSide.Right, modal = false)
                        }
                    }
                    openIt(); out.expect("beside the page: focus stays where it was", at() == "Open it")
                    press(Key.Tab); press(Key.Tab); out.expect("beside the page: Tab goes on into it", at() == "Close")
                    press(Key.Escape); out.did("beside the page: Escape inside closes it", "Escape")
                    openIt(); press(Key.Tab); press(Key.Tab); press(Key.Enter); out.did("beside the page: Close closes it", "CloseButton")
                }
            }
            "emoji-picker" -> {
                var open by mutableStateOf(false)
                page {
                    OuroButton("Open it", { open = true })
                    if (open) OuroEmojiPicker("Choose emoji", "Close", 0, onPick = { did += "pick"; open = false }, onClose = { did += "close"; open = false })
                }
                out.expect("Tab focuses its opener", tabTo("Open it"))
                press(Key.Enter)
                out.expect("the picker takes focus", !onPage() && focused()?.tag() == "emoji-picker.native")
                press(Key.Tab)
                out.expect("Tab reaches Close after the picker", at() == "Close")
                press(Key.Enter)
                out.expect("Enter on Close closes it", onPage() && did == listOf("close"))
                tabTo("Open it"); press(Key.Enter); press(Key.Escape)
                out.expect("Escape closes without choosing", onPage() && did == listOf("close", "close"))
            }
            else -> error("no keyboard scenario for $kind. Fix: add one to KeyboardChecks.operable from its spec's accessibility.keyboard.")
        }
    }

    // focus.returns

    fun returns(kind: String): Findings = mutableListOf<Pair<Boolean, String>>().also { out ->
        fun Findings.lands(what: String, name: String) = expect("$what: focus goes to \"$name\"", onPage() && at() == name)
        when (kind) {
            "dialog", "sheet", "confirm-dialog" -> for (beside in if (kind == "sheet") listOf(false, true) else listOf(false)) {
                var openers by mutableStateOf(listOf("One", "Two", "Three"))
                var from by mutableStateOf<String?>(null)
                show {
                    val close = { from = null }
                    val remove = { openers = openers - from!!; from = null }
                    Box(Modifier.fillMaxSize()) {
                        Column { PageStop("before"); Column { for (o in openers) key(o) { OuroButton(o, { from = o }) } }; PageStop("after") }
                        when (kind) {
                            "dialog" -> OuroDialog(from != null, { close() }, "Edit", footer = { OuroButton("Delete", remove) })
                            "sheet" -> OuroSheet(from != null, { close() }, "Edit", closeOnOutsidePress = true, side = OuroSide.Right, modal = !beside, footer = { OuroButton("Delete", remove) })
                            else -> OuroConfirmDialog(from != null, remove, close, "Delete it?", "Delete")
                        }
                    }
                }
                val where = if (beside) "beside the page, " else ""
                fun start(o: String) {
                    rule.runOnUiThread { openers = listOf("One", "Two", "Three") }
                    tabTo(o); press(Key.Enter)
                    // Beside the page, focus is still on the opener: go into the panel.
                    if (beside) repeat(10) { if (at() != "Delete") press(Key.Tab) }
                }
                start("Two"); press(Key.Escape); out.lands("${where}Escape", "Two")
                if (kind != "confirm-dialog") {
                    start("Two"); press(Key.Tab); press(Key.Enter); out.lands("${where}Close", "Two")
                    start("Two"); clickAt(window(), 4f, 1200f); out.lands("${where}a press outside", "Two")
                } else {
                    start("Two"); press(Key.Enter); out.lands("Cancel", "Two")
                }
                fun delete() { if (kind == "confirm-dialog") press(Key.Tab); press(Key.Enter) }
                start("Two"); delete(); out.lands("${where}its opener gone", "Three")
                start("Three"); delete(); out.lands("${where}its opener gone, the last", "Two")
                if (beside) {
                    start("Two"); focus("after")
                    rule.runOnUiThread { from = null }; rule.waitForIdle()
                    out.lands("focus had moved out of it", "after")
                }
            }
            "emoji-picker" -> {
                var openers by mutableStateOf(listOf("One", "Two", "Three"))
                var from by mutableStateOf<String?>(null)
                show {
                    Box(Modifier.fillMaxSize()) {
                        Column {
                            PageStop("before")
                            Column { for (o in openers) key(o) { OuroButton(o, { from = o }) } }
                            PageStop("after")
                        }
                        from?.let {
                            OuroEmojiPicker(it, "Close", 0, onPick = { from = null }, onClose = { from = null })
                        }
                    }
                }
                fun start(o: String) {
                    rule.runOnUiThread { openers = listOf("One", "Two", "Three") }
                    tabTo(o); press(Key.Enter)
                }
                start("Two"); press(Key.Escape); out.lands("Escape", "Two")
                start("Two"); press(Key.Tab); press(Key.Enter); out.lands("Close", "Two")
                start("Two"); clickAt(window(), 4f, 100f); out.lands("a press outside", "Two")
            }
            "select" -> {
                var value by mutableStateOf<String?>(null)
                page { OuroSelect("Course", value, { value = it }, COURSES) }
                tabTo("Course"); press(Key.Enter); press(Key.Enter); out.lands("a choice", "Course")
                press(Key.Enter); press(Key.Escape); out.lands("Escape", "Course")
            }
            "swipe-actions" -> {
                var rows by mutableStateOf(listOf("One", "Two", "Three"))
                page { for (r in rows) key(r) { OuroSwipeActions(r, trailing = listOf(OuroSwipeAction("Delete") { rows = rows - r }, OuroSwipeAction("Keep") {})) { OuroItem(r, onPress = {}) } } }
                tabTo("Actions for Two"); press(Key.Enter); press(Key.Escape); out.lands("Escape", "Actions for Two")
                press(Key.Enter); press(Key.DirectionDown); press(Key.Enter); out.lands("an action that keeps the row", "Actions for Two")
                press(Key.Enter); press(Key.Enter); out.lands("an action that removes the row", "Actions for Three")
                press(Key.Enter); press(Key.Enter); out.lands("the last row removed", "Actions for One")
            }
            "reorderable" -> {
                var rows by mutableStateOf(listOf("Intro", "Verse", "Chorus"))
                page { OuroReorderable("Playlist", rows.map { n -> OuroReorderRow(n, n) { BasicText(n) } }, onReorder = { ids, _ -> rows = ids }) }
                tabTo("Reorder Intro"); press(Key.Enter); press(Key.Escape); out.lands("Escape", "Reorder Intro")
                press(Key.Enter); press(Key.DirectionDown); press(Key.Enter)
                out.expect("the choice moved it: $rows", rows.last() == "Intro"); out.lands("a move", "Reorder Intro")
            }
            "conversation-list" -> for (long in listOf(false, true)) {
                val names = if (long) (1..60).map { "Chat $it" } else listOf("Chat 1", "Chat 2", "Chat 3")
                var rows by mutableStateOf(names)
                var menu by mutableStateOf<String?>(null)
                page {
                    Box(Modifier.height(400.dp)) {
                        OuroConversationList("Conversations", rows.map { OuroConversation(it, it, "") }, selectedId = "Chat 2", onMore = { menu = it })
                        // The app's own menu, as an app that takes onMore opens one.
                        menu?.let { m -> OuroMenu(listOf("Archive"), minWidth = 160.dp, onClose = { menu = null }, onChoose = { rows = rows - m }) }
                    }
                }
                val where = if (long) "a long list, " else ""
                tabTo("Chat 2, current"); press(Key.F10, shift = true); out.expect("${where}its menu opens", !onPage())
                press(Key.Escape); out.lands("${where}Escape", "Chat 2, current")
                press(Key.Menu); press(Key.Enter); out.lands("${where}an entry that takes the row away", "Chat 3")
                press(Key.MoveEnd); press(Key.F10, shift = true); press(Key.Enter); out.lands("${where}the last row taken away", if (long) "Chat 59" else "Chat 1")
            }
            else -> error("no focus-return scenario for $kind. Fix: add one to KeyboardChecks.returns.")
        }
    }
}
