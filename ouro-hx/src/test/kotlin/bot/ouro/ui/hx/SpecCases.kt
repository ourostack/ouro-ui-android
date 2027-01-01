// Core's spec cases (vendor/core/components/<kind>.spec.json) drawn by the real components, with real windows for the
// dialog and the sheets, for the claims read case by case: focus order, names and the same tree in every theme.
package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.io.File

/** One case: its props, its slots' words, and the stops core says Tab reaches in it, such as `button "Edit"` or `slot content`. */
internal class SpecCase(val kind: String, private val json: JSONObject) {
    val id: String = json.getString("id")
    val props: JSONObject = json.getJSONObject("props")
    val slots: JSONObject = json.optJSONObject("slots") ?: JSONObject()
    val focusOrder: List<String> = json.getJSONArray("focusOrder").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        .map { if (it.has("slot")) "slot ${it.getString("slot")}" else "${it.getString("role")} \"${it.getString("name")}\"" }

    /** The overlays, which open in a window or over the page. */
    val overlay = kind in setOf("dialog", "sheet", "confirm-dialog")

    /** A non-modal sheet leaves focus on the page, so its stops come after the page's. */
    val beside = kind == "sheet" && !props.optBoolean("modal", true)

    fun text(key: String): String? = props.optString(key).ifEmpty { null }
    fun slot(key: String): String? = slots.optString(key).ifEmpty { null }
    fun slotTakesFocus(key: String) = "slot $key" in focusOrder

    companion object {
        fun of(kind: String): List<SpecCase> = JSONObject(File("../vendor/core/components/$kind.spec.json").readText()).getJSONArray("cases")
            .let { a -> (0 until a.length()).map { SpecCase(kind, a.getJSONObject(it)) } }
    }
}

/** A focusable box with nothing in it, around what a test tabs through. */
@Composable
internal fun PageStop(tag: String) = Box(Modifier.testTag(tag).size(48.dp).focusable())

/** A slot's words, with one stop when the case's focus order counts the slot. */
@Composable
internal fun SlotWords(c: SpecCase, key: String) {
    val words = c.slot(key) ?: return
    BasicText(words, if (c.slotTakesFocus(key)) Modifier.testTag("slot:$key").semantics(mergeDescendants = true) {}.focusable() else Modifier)
}

@Composable
private fun Dot() = Box(Modifier.size(24.dp).background(LocalOuroContentColor.current, CircleShape))

/** A case on a page: a stop before it and one after it, and for an overlay the button that opens it. */
@Composable
internal fun CasePage(c: SpecCase, sheetModifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        Column {
            PageStop("before")
            if (c.overlay) OuroButton("Open it", onPress = { open = true }, Modifier.testTag("opener")) else DrawCase(c)
            PageStop("after")
        }
        if (c.overlay) DrawOverlay(c, open, sheetModifier) { open = false }
    }
}

@Composable
private fun DrawOverlay(c: SpecCase, open: Boolean, sheetModifier: Modifier, onClose: () -> Unit) {
    val content: (@Composable () -> Unit)? = if (c.slot("content") != null) ({ SlotWords(c, "content") }) else null
    val footer: (@Composable () -> Unit)? = if (c.slot("footer") != null) ({ SlotWords(c, "footer") }) else null
    val title = c.props.getString("title")
    when (c.kind) {
        "dialog" -> OuroDialog(open, { onClose() }, title, hideTitle = c.props.optBoolean("hideTitle"), description = c.text("description"), closeLabel = c.text("closeLabel") ?: "Close", footer = footer, content = content)
        "sheet" -> OuroSheet(open, { onClose() }, title, modifier = sheetModifier, side = if (c.text("side") == "right") OuroSide.Right else OuroSide.Bottom, modal = !c.beside, footer = footer, content = content)
        else -> OuroConfirmDialog(open, onConfirm = onClose, onClose = onClose, title = title, confirmLabel = c.props.getString("confirmLabel"), description = c.text("description"), tone = if (c.text("tone") == "destructive") OuroTone.Destructive else OuroTone.Primary)
    }
}

@Composable
private fun DrawCase(c: SpecCase) {
    val p = c.props
    val label = p.optString("label")
    val required = p.optBoolean("required")
    fun parts(key: String, by: String = "; ") = c.slot(key)?.split(by).orEmpty()
    val tone = when (p.optString("tone")) {
        "destructive" -> OuroTone.Destructive
        "success" -> OuroTone.Success
        "primary" -> OuroTone.Primary
        else -> OuroTone.Secondary
    }
    val variant = when (p.optString("variant")) {
        "soft" -> OuroVariant.Soft
        "outline" -> OuroVariant.Outline
        else -> OuroVariant.Solid
    }
    when (c.kind) {
        "badge" -> OuroBadge(p.getString("text"), tone = tone, variant = variant)
        // A button that runs an action says the action's label, which the case gives as its one stop.
        "button" -> OuroButton(label.ifEmpty { c.focusOrder.single().substringAfter('"').removeSuffix("\"") }, onPress = {}, tone = tone, variant = variant)
        "card" -> OuroCard(title = c.text("title"), description = c.text("description"), action = c.slot("action")?.let { a -> { OuroButton(a, onPress = {}) } }) { SlotWords(c, "content") }
        "page-header" -> OuroPageHeader(
            p.getString("title"), eyebrow = c.text("eyebrow"), description = c.text("description"), level = if (c.text("level") == "h2") 2 else 1,
            actions = c.slot("actions")?.let { a -> { OuroButton(a, onPress = {}) } },
        )
        "item" -> OuroItem(p.getString("title"), description = c.text("description"), media = if (p.has("mediaSize")) ({ Dot() }) else null, actions = c.slot("actions")?.let { a -> { if (c.slotTakesFocus("actions")) SlotWords(c, "actions") else OuroBadge(a) } }, onPress = if (c.focusOrder.none { it.startsWith("button ") }) null else ({}), content = c.slot("content")?.let { { SlotWords(c, "content") } })
        "checkbox" -> OuroCheckbox(label, checked = p.optBoolean("checked"), onCheckedChange = {}, required = required, indeterminate = p.optBoolean("indeterminate"))
        "switch" -> OuroSwitch(label, checked = p.optBoolean("checked"), onCheckedChange = {}, description = c.text("description"), required = required)
        "text-field" -> OuroTextField(
            label, value = c.text("value") ?: "", onValueChange = {}, description = c.text("description"), error = c.text("error"), required = required,
            type = when (c.text("type")) { "email" -> OuroTextFieldType.Email; "password" -> OuroTextFieldType.Password; else -> OuroTextFieldType.Text },
        )
        "otp-field" -> OuroOtpField(
            label, value = c.text("value") ?: "", onValueChange = {}, description = c.text("description"), error = c.text("error"),
            required = required, hideLabel = p.optBoolean("hideLabel"), enabled = !p.optBoolean("disabled"),
        )
        "field" -> OuroField(label, description = c.text("description"), error = c.text("error"), required = required) { m, on -> FieldTextBox(m, on) }
        "select" -> OuroSelect(label, value = c.text("value"), onValueChange = {}, options = COURSES, placeholder = c.text("placeholder"), error = c.text("error"), required = required)
        "separator" -> OuroSeparator(label = c.text("label"))
        "description-list" -> OuroDescriptionList(parts("items").map { it.split(": ", limit = 2).let { (t, d) -> OuroDescriptionItem(t, d) } })
        "tabs" -> OuroTabs(
            label, p.getString("value"), {}, parts("items").map { OuroTab(it.removeSuffix(" (disabled)").lowercase(), it.removeSuffix(" (disabled)"), it.endsWith(" (disabled)")) },
            orientation = if (p.optString("orientation") == "vertical") OuroOrientation.Vertical else OuroOrientation.Horizontal,
            panel = if (c.slot("panel") != null) ({ SlotWords(c, "panel") }) else null,
        )
        "tab-bar" -> OuroTabBar(label, c.text("current"), {}, parts("items").map { OuroBarItem(it) { Dot() } }, accessory = c.slot("accessory")?.let { a -> OuroBarItem(a) { Dot() } })
        "sidebar" -> {
            val sections = mutableListOf<OuroSidebarSection>()
            for (entry in parts("sections")) {
                val heading = if (": " in entry) entry.substringBefore(": ") else null
                val text = entry.substringAfter(": ")
                val item = OuroSidebarItem(text.substringBefore(" (badge "), { Dot() }, badge = if (" (badge " in text) text.substringAfter(" (badge ").removeSuffix(")") else null)
                if (heading != null || sections.isEmpty()) sections += OuroSidebarSection(heading, listOf(item)) else sections[sections.lastIndex] = sections.last().let { it.copy(items = it.items + item) }
            }
            OuroSidebar(label, c.text("current"), {}, sections, collapsed = p.optBoolean("collapsed"), header = if (c.slot("header") != null) ({ SlotWords(c, "header") }) else null)
        }
        "item-group" -> OuroItemGroup(label, empty = c.text("empty")) { for (r in parts("items", ", ")) item { OuroItem(r) } }
        "swipe-actions" -> {
            fun acts(k: String) = c.text(k)?.split(", ").orEmpty().map { OuroSwipeAction(it) {} }
            OuroSwipeActions(label, leading = acts("leading"), trailing = acts("trailing"), actionsLabel = c.text("actionsLabel") ?: "Actions for $label", tone = tone) { SlotWords(c, "content") }
        }
        "reorderable" -> OuroReorderable(label, parts("rows", ", ").map { n -> OuroReorderRow(n, n) { BasicText(n) } }, disabled = p.optBoolean("disabled"), disabledReason = c.text("disabledReason"))
        "conversation-list" -> {
            val chats = parts("rows").map { line ->
                val (id, rest) = line.split(": ", limit = 2)
                val f = rest.split(" | ")
                OuroConversation(id, f[0], f.getOrElse(1) { "" }, f.getOrNull(2)?.takeIf { it != "unread" }, f.last() == "unread")
            }
            OuroConversationList(label, chats, selectedId = c.text("selectedId"), empty = c.text("empty") ?: "Nothing here yet")
        }
        "message" -> OuroMessage(
            p.getString("name"), c.slot("text").orEmpty(), time = c.text("time"), failed = p.optBoolean("failed"),
            role = when (p.optString("role")) { "user" -> OuroMessageRole.User; "system" -> OuroMessageRole.System; else -> OuroMessageRole.Assistant },
        )
        "reaction-bar" -> OuroReactionBar(
            parts("reactions").map { line ->
                val (key, rest) = line.split(": ", limit = 2)
                val f = rest.split(" | ")
                OuroReaction(key, f[0], f[1], f[2].toInt(), mine = f.getOrNull(3) == "mine")
            },
            onReact = {}, label = label, disabled = p.optBoolean("disabled"), showMore = p.optBoolean("showMore"),
        )
        "message-list" -> OuroMessageList(
            label,
            parts("messages").map { line ->
                val (id, rest) = line.split(": ", limit = 2)
                val f = rest.split(" | ")
                OuroChatMessage(id, f[0], f[1], f[2], mine = f.getOrNull(3) == "mine")
            },
            hasOlder = p.optBoolean("hasOlder"),
        )
        "composer" -> OuroComposer(label, value = "", onValueChange = {}, onSend = {}, placeholder = c.text("placeholder"), sending = p.optBoolean("sending"), sendDisabledReason = c.text("sendDisabledReason"))
        "table" -> OuroTable(
            p.getString("caption"), p.getString("columns").split(", "), parts("rows").map { it.split(" | ") },
            hideCaption = p.optBoolean("hideCaption"), sortable = c.text("sortable")?.split(", ").orEmpty(), sortedBy = c.text("sortedBy"),
            sortDirection = if (p.optString("sortDirection") == "descending") OuroSortDirection.Descending else OuroSortDirection.Ascending,
            empty = c.text("empty") ?: "Nothing here yet.", onRowPress = if (p.optBoolean("rowHref")) ({ _ -> }) else null,
        )
        else -> error("no renderer for ${c.kind}. Fix: add one to SpecCases.")
    }
}
