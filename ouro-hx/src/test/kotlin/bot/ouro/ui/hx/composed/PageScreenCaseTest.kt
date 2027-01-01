package bot.ouro.ui.hx.composed

import bot.ouro.ui.hx.OuroFillColors
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class PageScreenCaseTest {
    private val cases = ComposedJson.parse(File("../vendor/core/page.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>
    private val catalog = OuroScreenRules.screenCatalog()

    private fun list(name: String) = (cases[name] as List<*>).map { it as Map<*, *> }
    private fun expected(value: Any?): List<TreeProblem> = (value as List<*>).map {
        val p = it as Map<*, *>
        TreeProblem(p["path"] as String, p["message"] as String)
    }
    private fun holdsPage(node: Any?): Boolean = node is Map<*, *> && (node["component"] == "Screen.Page" || (node["children"] as? List<*>).orEmpty().any(::holdsPage))

    @Test
    fun every_released_page_tree_and_event_case() {
        val trees = list("trees").filter { holdsPage(it["tree"]) }
        assertEquals(4, trees.size)
        val good = list("trees").filter { expected(it["problems"]).isEmpty() }.map { it["tree"] }
        for (c in trees) {
            assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenTreeProblems(catalog, c["tree"]))
            for (before in good) assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenTreeProblems(catalog, c["tree"], before))
        }
        val screens = cases["screens"] as Map<*, *>
        val events = list("events").filter { holdsPage(screens[it["screen"]]) }
        assertEquals(3, events.size)
        for (c in events) assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenEventProblems(catalog, screens[c["screen"]], c["event"], screens[c["drawn"] ?: c["screen"]]))
    }

    @Test
    fun a_heading_that_stays_as_it_was_is_checked_again_once_a_page_holds_it() {
        fun node(id: String, kind: String, props: Map<String, Any?>, vararg children: Any?) = mapOf("id" to id, "component" to kind, "props" to props, "children" to children.toList())
        val heading = node("h", "Heading", mapOf("text" to "Today", "level" to 1))
        val before = node("root", "Stack", emptyMap(), heading)
        val page = node("root", "Screen.Page", mapOf("title" to "Today"), heading)
        assertEquals(emptyList<TreeProblem>(), OuroScreenRules.screenTreeProblems(catalog, before))
        assertEquals(listOf("/children/0/props/level"), OuroScreenRules.screenTreeProblems(catalog, page, before).map { it.path })
        val inside = node("root", "Stack", emptyMap(), node("inner", "Screen.Page", mapOf("title" to "Today")))
        assertEquals(listOf("/children/0/component"), OuroScreenRules.screenTreeProblems(catalog, inside, node("inner", "Screen.Page", mapOf("title" to "Today"))).map { it.path })
    }

    @Test
    fun every_released_fill() {
        val fills = list("fills")
        assertEquals(12, fills.size)
        for (c in fills) {
            val colors = c["colors"] as Map<*, *>
            assertEquals(
                c["why"] as String,
                OuroFillColors(colors["fill"] as String, colors["words"] as String, colors["hover"] as String, colors["pressed"] as String),
                OuroFillColors.of(c["fill"] as String, c["moreContrast"] == true),
            )
        }
    }
}
