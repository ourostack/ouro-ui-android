// Ouro HX's accessible-name rule, ported from ouro-ui-core's accessible-name.mts (vendor/core/ouro-accessible-name.mts):
// what a name must be before TalkBack speaks it or Voice Access listens for it. A name is one line, holds at least one
// letter or number, includes the words a person sees on the control, and never holds a machine id. The rule's page is
// core's standard/hx/accessible-names.md, its claim is name.well-formed, and vendor/core/accessible-names.cases.json
// holds the cases every kit's copy passes. The composed tree's validator holds every name in a tree to it, and each
// component its own name (OuroNames.kt).
package bot.ouro.ui.hx

import bot.ouro.ui.hx.composed.ComposedJson
import java.text.Normalizer
import java.util.Locale

/** What can be wrong with an accessible name, in the order the rule checks it (core's `NameProblem`). */
enum class OuroNameProblem(val wire: String) {
    /** It has no words at all. An empty name has only this problem. */
    Empty("empty"),

    /** It breaks the line or holds a tab or another control character. */
    NotOneLine("not-one-line"),

    /** It holds no letter or number, so there is nothing to say. */
    NoLetterOrNumber("no-letter-or-number"),

    /** It holds a GUID, a hex id or a random token. */
    MachineId("machine-id"),

    /** It leaves out the words the control shows. */
    VisibleWordsMissing("visible-words-missing"),
}

/** A machine id found in text: its [kind] ("a GUID", "a hex id" or "a token") and the [id] (core's `MachineId`). */
data class OuroMachineId(val kind: String, val id: String)

/** Ouro HX's accessible-name rule: whether a screen reader can speak a name and a person using voice control can say it. */
object OuroAccessibleName {
    // Web's machine-id detectors (Ouro check's machine-id rule), as core writes them. Every class is written out, with no
    // flags, so the JVM's and Android's regex engines read them alike.
    private val GUID = Regex("(?<![A-Za-z0-9_\\-])[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}(?![A-Za-z0-9_\\-])")
    private val HEX = Regex("(?<![A-Za-z0-9_#])(?=[0-9a-fA-F]*[0-9])(?=[0-9a-fA-F]*[a-fA-F])[0-9a-fA-F]{7,}(?![A-Za-z0-9_])")
    private val TOKEN = Regex("(?<![A-Za-z0-9_+/=\\-])[A-Za-z0-9+/_\\-]{20,}={0,2}(?![A-Za-z0-9_+/=\\-])")

    private fun digit(c: Char) = c in '0'..'9'
    private fun lower(c: Char) = c in 'a'..'z'
    private fun upper(c: Char) = c in 'A'..'Z'
    private fun kind(c: Char) = if (digit(c)) 0 else if (lower(c)) 1 else if (upper(c)) 2 else 3

    /**
     * The first machine id in some text, or null (core's `machineIdIn`): a GUID; a hex run of 7 or more characters with a
     * letter and a digit, such as a commit hash; or a token of 20 or more letters and digits that switches between
     * lowercase, uppercase and digits as a random string does. A colour (`#3b82f6`), a version, a path and a slug with a
     * word in it pass.
     */
    fun machineIdIn(text: String): OuroMachineId? {
        GUID.find(text)?.let { return OuroMachineId("a GUID", it.value) }
        HEX.find(text)?.let { return OuroMachineId("a hex id", it.value) }
        for (match in TOKEN.findAll(text)) {
            val t = match.value
            if (t.none(::digit) || t.none(::lower) || t.none(::upper)) continue
            if ('/' in t && '+' !in t && '=' !in t) continue
            if (('-' in t || '_' in t) && t.split('-', '_').any { part -> part.length >= 4 && part.all { lower(it) || upper(it) } }) continue
            val switches = (1 until t.length).count { kind(t[it]) != kind(t[it - 1]) }
            if (switches >= 6 && switches.toDouble() / t.length >= 0.3) return OuroMachineId("a token", t)
        }
        return null
    }

    private fun each(text: String, use: (codePoint: Int, type: Int) -> Unit) {
        var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i)
            i += Character.charCount(c)
            use(c, Character.getType(c))
        }
    }

    private val SYMBOLS = setOf(Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL, Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL).map { it.toInt() }.toSet()
    private val MARKS = setOf(Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK).map { it.toInt() }.toSet()
    private val NUMBERS = setOf(Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER).map { it.toInt() }.toSet()
    private val CASED = setOf(Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER).map { it.toInt() }.toSet()
    private val UNCASED = setOf(Character.MODIFIER_LETTER, Character.OTHER_LETTER).map { it.toInt() }.toSet()
    private val BREAKS = setOf(Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR).map { it.toInt() }.toSet()

    private fun any(text: String, types: Set<Int>): Boolean {
        var found = false
        each(text) { _, type -> if (type in types) found = true }
        return found
    }

    /**
     * The words voice control listens for in some text, in order (core's `nameWords`): W3C's label-in-name algorithm (ACT
     * rule 2ee8b8). A symbol becomes a space; the text is put in Unicode's NFKD form and lowercased, with ß read as ss,
     * final ς as σ and dotless ı as i; words in round brackets are left out; and combining marks are dropped. A run of
     * letters that have case, and digits, is a word; a letter of a script without case (Chinese, Thai, Hebrew) is a word
     * by itself; anything else ends a word.
     */
    fun words(text: String): List<String> {
        val plain = StringBuilder(text.length)
        each(text) { c, type -> if (type in SYMBOLS) plain.append(' ') else plain.appendCodePoint(c) }
        val folded = Normalizer.normalize(plain, Normalizer.Form.NFKD).lowercase(Locale.ROOT).replace("ß", "ss").replace('ς', 'σ').replace('ı', 'i')
        val words = mutableListOf<String>()
        val word = StringBuilder()
        fun end() {
            if (word.isNotEmpty()) words += word.toString()
            word.clear()
        }
        each(withoutBrackets(folded)) { c, type ->
            when (type) {
                in MARKS -> Unit
                in CASED, in NUMBERS -> word.appendCodePoint(c)
                in UNCASED -> {
                    end()
                    words += String(Character.toChars(c))
                }
                else -> end()
            }
        }
        end()
        return words
    }

    // Each matched pair of round brackets and what it holds, however nested, becomes one space; a bracket without its pair
    // stays. Core replaces the innermost pairs until none is left; this gives the same text in one pass.
    private fun withoutBrackets(text: String): String {
        val kept = StringBuilder(text.length)
        val open = ArrayDeque<Int>()
        for (c in text) {
            if (c == ')' && open.isNotEmpty()) {
                kept.setLength(open.removeLast())
                kept.append(' ')
                continue
            }
            if (c == '(') open.addLast(kept.length)
            kept.append(c)
        }
        return kept.toString()
    }

    // Whether `want` appears in `have` as a run of whole words, in its order; nothing to want is always there.
    private fun includes(have: List<String>, want: List<String>) = (0..have.size - want.size).any { i -> want.indices.all { have[i + it] == want[it] } }

    // What JavaScript's trim takes off.
    private fun space(c: Char) = c in '\t'..'\r' || c == '\uFEFF' || c.category == CharCategory.SPACE_SEPARATOR || c == '\u2028' || c == '\u2029'

    /**
     * Every way a name breaks the rule, in order; empty when it is well formed (core's `nameProblems`). [visible] is the
     * words the control shows, when it shows any: the name includes them, in their order, so a person using voice control
     * can say what they see. An empty name has only that problem.
     */
    fun problems(name: String?, visible: String? = null): List<OuroNameProblem> {
        if (name == null || name.all(::space)) return listOf(OuroNameProblem.Empty)
        return buildList {
            if (any(name, BREAKS)) add(OuroNameProblem.NotOneLine)
            if (!any(name, CASED + UNCASED + NUMBERS)) add(OuroNameProblem.NoLetterOrNumber)
            if (machineIdIn(name) != null) add(OuroNameProblem.MachineId)
            if (visible != null && !includes(words(name), words(visible))) add(OuroNameProblem.VisibleWordsMissing)
        }
    }

    /**
     * What is wrong with a name, as sentences a developer reads, each with its fix; null when it is well formed (core's
     * `nameFault`, word for word). It reads after the name's own field: `label is empty, so a screen reader says only what
     * kind of thing it is. Fix: …`.
     */
    fun fault(name: String?, visible: String? = null): String? = problems(name, visible).takeIf { it.isNotEmpty() }?.joinToString(" It also ") { p ->
        when (p) {
            OuroNameProblem.Empty -> "is empty, so a screen reader says only what kind of thing it is. Fix: the words a person sees on it, or a few words saying what it does."
            OuroNameProblem.NotOneLine -> "breaks the line or holds a tab or another control character. Fix: one line of plain words."
            OuroNameProblem.NoLetterOrNumber -> "holds no letter or number, so a screen reader reads out symbols and a person using voice control has nothing to say. Fix: words, such as \"Close\" for ×."
            OuroNameProblem.MachineId -> machineIdIn(name!!)!!.let { "holds ${it.kind}, ${ComposedJson.stringify(it.id)}, which no person can read or say (standard/hx/machine-ids.md). Fix: the thing's name, a title or plain words; keep the id in code." }
            OuroNameProblem.VisibleWordsMissing -> "leaves out ${ComposedJson.stringify(visible)}, the words it shows, so voice control can't find it by what a person sees. Fix: include those words in their order, best at the start."
        }
    }
}
