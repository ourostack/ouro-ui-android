// How core's typed parts of an app's own screen keep what a person types: shown at once, each edit numbered, and sent
// before the app hears of anything else.
package bot.ouro.ui.hx

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import bot.ouro.ui.hx.composed.ComposedNode

/** How long typing rests before the app hears of it, in milliseconds. */
internal const val TYPING_PAUSE = 400L

/** What a person typed in one field, kept for as long as the tree has that field, wherever the tree puts it. */
internal class ScreenTyping(val id: String, val component: String, text: String, edit: Long, sent: Long = edit) {
    var value by mutableStateOf(TextFieldValue(text))
        private set

    /** The number of the person's latest edit. */
    var edit by mutableLongStateOf(edit)
        private set

    /** The edit the app was last sent. */
    var sent by mutableLongStateOf(sent)

    /** The edit the newest tree answers. */
    var answered = edit

    /** Words its keyboard must not learn, which are never written down either. */
    var secret = false
    var focused = false
        private set
    private var entered = false

    /** A long text shows its start until the person goes into the field, which puts the cursor at the end unless they tap somewhere else. */
    fun focus(now: Boolean) {
        focused = now
        if (!now || entered) return
        entered = true
        value = value.copy(selection = TextRange(value.text.length))
    }

    fun type(new: TextFieldValue) {
        if (new.text != value.text) edit += 1
        value = new
    }

    /** What the field shows: the tree's text when it answers the latest edit and no word is half composed, and otherwise what the person typed. */
    fun shownWith(node: ComposedNode): TextFieldValue {
        val text = node.text
        if (value.composition != null || node.edit != edit || text == value.text) return value
        val kept = if (!entered) TextRange.Zero else if (value.selection.end == value.text.length) TextRange(text.length) else TextRange(value.selection.start.coerceAtMost(text.length), value.selection.end.coerceAtMost(text.length))
        return TextFieldValue(text, kept)
    }

    fun show(shown: TextFieldValue) {
        value = shown
    }

    /** Goes on from [other], the same field on the page before. */
    fun goOnFrom(other: ScreenTyping) {
        value = other.value.copy(composition = null)
        edit = other.edit
        sent = other.sent
        answered = other.answered
    }

    /** Ends a half-composed word as it stands. */
    fun finishWord() {
        if (value.composition != null) value = value.copy(composition = null)
    }

    /**
     * Whether the word at the cursor is one a keyboard is still turning into another, such as the kana of a Japanese word.
     * Android marks the last word of any language as composing, and that one is already what the person means.
     */
    fun isHalfComposed(context: Context): Boolean {
        val composing = value.composition ?: return false
        if (value.text.substring(composing.min, composing.max).any { Character.UnicodeScript.of(it.code) in CONVERTED }) return true
        val keyboard = context.getSystemService(InputMethodManager::class.java)?.currentInputMethodSubtype
        return keyboard?.languageTag?.substringBefore('-') in setOf("ja", "zh", "ko", "yue")
    }

    companion object {
        private val CONVERTED = setOf(Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HAN, Character.UnicodeScript.HANGUL, Character.UnicodeScript.BOPOMOFO)
        private val ComposedNode.text get() = props["text"] as? String ?: ""
        private val ComposedNode.edit get() = (props["edit"] as? String)?.toLong() ?: 0L

        fun of(node: ComposedNode) = ScreenTyping(node.id, node.component, node.text, node.edit)
        fun editIn(node: ComposedNode) = node.edit
    }
}

/** Every field of one screen that a person can type in. */
internal class ScreenFields {
    private val fields = LinkedHashMap<String, ScreenTyping>()
    private var drawn: Any? = null
    var tell: (OuroScreenEvent) -> Unit = {}

    private fun key(id: String, component: String) = "$component $id"

    fun of(node: ComposedNode): ScreenTyping = fields.getOrPut(key(node.id, node.component)) { ScreenTyping.of(node) }

    /** [tree], drawn from [root], is on the screen now. What was typed in a field it no longer has goes to the app. */
    fun show(root: ComposedNode, tree: Any) {
        if (fields.isNotEmpty()) {
            val here = keysIn(root)
            for ((key, field) in fields.toList()) {
                val node = here[key]
                if (node != null) field.answered = ScreenTyping.editIn(node) else leave(key, field)
            }
        }
        drawn = tree
    }

    /** Another page, drawn from [root], takes this one's place while this one fades. What was typed goes to the app as if the fields had gone, and they keep it in case this page comes back. */
    fun standBack(root: ComposedNode) {
        val next = keysIn(root)
        for ((key, field) in fields.toList()) {
            field.finishWord()
            // One that the new page has too goes on there, and only that one sends it.
            if (key in next) field.sent = field.edit else if (field.sent != field.edit) send(field)
        }
    }

    /** Goes on with what was typed on the page [before] in each field that [root] has too. */
    fun goOnFrom(before: ScreenFields, root: ComposedNode) {
        if (before === this || before.fields.isEmpty()) return
        val here = keysIn(root)
        for ((key, old) in before.fields) here[key]?.let { of(it).goOnFrom(old) }
    }

    private fun keysIn(root: ComposedNode): Map<String, ComposedNode> {
        val here = HashMap<String, ComposedNode>()
        fun look(node: ComposedNode) {
            here[key(node.id, node.component)] = node
            node.children.forEach(::look)
        }
        look(root)
        return here
    }

    /** Sends what a field says, whether or not the app was sent it before. The keyboard keeps the word it is on: ending that starts the keyboard again. */
    fun send(field: ScreenTyping) {
        val tree = drawn ?: return
        field.sent = field.edit
        tell(OuroScreenEvent(mapOf("id" to field.id, "event" to "change", "value" to mapOf("text" to field.value.text, "edit" to field.edit)), tree))
    }

    /** Sends what the fields say, before the app hears anything else. An app that started again has lost what it was sent, and its tree shows it. */
    fun sendAll() {
        for (field in fields.values.toList()) {
            field.finishWord()
            // Nobody has typed in a field at 0, here or before the screen was drawn.
            if (field.edit != 0L && (field.sent != field.edit || field.answered != field.edit)) send(field)
        }
    }

    private fun leave(key: String, field: ScreenTyping) {
        fields.remove(key)
        field.finishWord()
        if (field.sent != field.edit) send(field)
    }

    /** The whole screen has gone. */
    fun leaveAll() = fields.toList().forEach { (key, field) -> leave(key, field) }

    companion object {
        /** More than this is left to the tree: Android ends an app that writes down too much. */
        private const val LONGEST = 10_000

        /** Keeps what was typed when Android makes the screen again, such as when a phone is turned before the app has answered. */
        val Saver = Saver<ScreenFields, ArrayList<Any>>(
            save = { all ->
                ArrayList<Any>().apply {
                    for (f in all.fields.values) if (f.edit != 0L && !f.secret && f.value.text.length <= LONGEST) addAll(listOf(f.id, f.component, f.value.text, f.edit, f.sent))
                }
            },
            restore = { saved ->
                ScreenFields().apply {
                    for ((id, component, text, edit, sent) in saved.chunked(5)) fields[key(id as String, component as String)] = ScreenTyping(id, component, text as String, edit as Long, sent as Long)
                }
            },
        )
    }
}

/** The fields of the page a person can use, whichever that is. */
internal class CurrentFields(var now: ScreenFields) {
    companion object {
        val Saver = Saver<CurrentFields, ArrayList<Any>>(
            save = { with(ScreenFields.Saver) { save(it.now) } },
            restore = { saved -> ScreenFields.Saver.restore(saved)?.let(::CurrentFields) },
        )
    }
}
