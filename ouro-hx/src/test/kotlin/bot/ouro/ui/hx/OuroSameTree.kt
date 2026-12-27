// Core's same-tree comparison (vendor/core/ouro-same-tree.mts) in Kotlin: a theme changes how a component looks, never
// what it is. OuroSameTreeTest runs every case core gives it, and ClaimsTest compares the kit's own trees with it.
package bot.ouro.ui.hx

import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.tokens.OuroThemeName

/** One node of the tree read for a case: its role, name, states (a set), actions (in order), place in the focus order, from 1, and children. */
internal data class SameTreeNode(
    val role: String,
    val name: String,
    val states: Set<String> = emptySet(),
    val actions: List<String> = emptyList(),
    val focus: Int? = null,
    val children: List<SameTreeNode> = emptyList(),
)

/** One way a setting's tree differs from Pearl in light: where, as each node's index among its siblings, and which field. */
internal data class SameTreeDifference(val setting: String, val path: List<Int>, val field: String)

internal object OuroSameTree {
    /** Every theme in light and in dark, then Pearl in light and in dark with increased contrast. */
    val SETTINGS: List<Setting> = OuroThemeName.entries.flatMap { t -> listOf(Setting("${t.id}-light", t), Setting("${t.id}-dark", t, dark = true)) } +
        listOf(Setting("pearl-light-contrast", increasedContrast = true), Setting("pearl-dark-contrast", dark = true, increasedContrast = true))
    private val required = SETTINGS.map { it.id }
    private val base = required.first()

    private fun settings(readings: Map<String, List<SameTreeNode>>) = required + (readings.keys - required.toSet()).sorted()

    private fun compare(setting: String, base: List<SameTreeNode>, here: List<SameTreeNode>, path: List<Int>, out: MutableList<SameTreeDifference>) {
        for (i in 0 until maxOf(base.size, here.size)) {
            val at = path + i
            val b = base.getOrNull(i)
            val h = here.getOrNull(i)
            if (b == null || h == null) { out += SameTreeDifference(setting, at, "node"); continue }
            if (b.role != h.role) out += SameTreeDifference(setting, at, "role")
            if (b.name != h.name) out += SameTreeDifference(setting, at, "name")
            if (b.states != h.states) out += SameTreeDifference(setting, at, "states")
            if (b.actions != h.actions) out += SameTreeDifference(setting, at, "actions")
            if (b.focus != h.focus) out += SameTreeDifference(setting, at, "focus")
            compare(setting, b.children, h.children, at, out)
        }
    }

    /** Core's `treeDifferences`. */
    fun differences(readings: Map<String, List<SameTreeNode>>): List<SameTreeDifference> = buildList {
        val b = readings[base]
        for (s in settings(readings)) {
            val here = readings[s]
            if (here == null) add(SameTreeDifference(s, emptyList(), "reading"))
            else if (b != null && s != base) compare(s, b, here, emptyList(), this)
        }
    }

    private fun at(nodes: List<SameTreeNode>?, path: List<Int>): SameTreeNode? {
        var level = nodes
        var node: SameTreeNode? = null
        for (i in path) { node = level?.getOrNull(i); level = node?.children }
        return node
    }

    private fun said(n: SameTreeNode) = "${n.role} ${ComposedJson.stringify(n.name)}"

    private fun sentence(d: SameTreeDifference, readings: Map<String, List<SameTreeNode>>): String {
        if (d.field == "reading") return "There is no reading under ${d.setting}. Fix: read the case's tree under every setting in SAME_TREE_SETTINGS."
        val b = at(readings[base], d.path)
        val h = at(readings[d.setting], d.path)
        val where = "at ${d.path.joinToString(".")}"
        if (b == null) return "Under ${d.setting}, there is an extra ${said(h!!)} $where, which $base doesn't have."
        if (h == null) return "Under ${d.setting}, the ${said(b)} $where is gone."
        val it = "Under ${d.setting}, the ${said(b)} $where"
        return when (d.field) {
            "role" -> "$it has the role ${h.role}."
            "name" -> "$it is named ${ComposedJson.stringify(h.name)}."
            "states" -> "$it reports ${h.states.sorted()}, where under $base it reports ${b.states.sorted()}."
            "actions" -> "$it offers ${h.actions}, where under $base it offers ${b.actions}."
            else -> when {
                h.focus == null -> "$it can't take focus, where under $base it is number ${b.focus} in the focus order."
                b.focus == null -> "$it is number ${h.focus} in the focus order, where under $base it can't take focus."
                else -> "$it is number ${h.focus} in the focus order, where under $base it is number ${b.focus}."
            }
        }
    }

    /** Core's `sameTreeProblems`: a sentence for each setting whose tree differs or is missing; empty when every reading is the same tree. */
    fun problems(readings: Map<String, List<SameTreeNode>>): List<String> {
        val all = differences(readings)
        return settings(readings).mapNotNull { s ->
            val mine = all.filter { it.setting == s }
            val first = mine.firstOrNull() ?: return@mapNotNull null
            if (first.field == "reading") return@mapNotNull sentence(first, readings)
            val more = mine.size - 1
            val also = if (more > 0) " It differs in $more more ${if (more == 1) "place" else "places"} after that." else ""
            "${sentence(first, readings)}$also Fix: find what reads the theme, the colour scheme or the contrast setting and changes this node, and make it change only how the node looks."
        }
    }
}
