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

    /** Whether the kit has every part in it, and every prop of its pages. */
    private fun kitHas(node: Any?): Boolean {
        if (node !is Map<*, *>) return true
        if (node["component"] in listOf("Screen.TabView", "Screen.Tab")) return false
        val part = catalog.components[node["component"]] ?: return false
        return (node["component"] != "Screen.Page" || part.component.props.keys.containsAll((node["props"] as Map<*, *>).keys)) && (node["children"] as List<*>).all(::kitHas)
    }

    @Test
    fun every_released_page_tree_and_event_case() {
        // Tabs have their own pinned cases; the rest need more and show (#280), two pages (#305), sheets and toasts.
        val trees = list("trees").filter { holdsPage(it["tree"]) && kitHas(it["tree"]) }
        assertEquals(14, trees.size)
        val good = list("trees").filter { expected(it["problems"]).isEmpty() }.map { it["tree"] }
        for (c in trees) {
            assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenTreeProblems(catalog, c["tree"]))
            for (before in good) assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenTreeProblems(catalog, c["tree"], before))
        }
        val screens = cases["screens"] as Map<*, *>
        val events = list("events").filter { holdsPage(screens[it["screen"]]) && kitHas(screens[it["screen"]]) && kitHas(screens[it["drawn"]]) }
        assertEquals(14, events.size)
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
    fun what_depends_on_the_page_around_it_is_checked_again_when_only_the_page_changed() {
        fun node(id: String, kind: String, props: Map<String, Any?>, vararg children: Any?) = mapOf("id" to id, "component" to kind, "props" to props, "children" to children.toList())
        fun problems(tree: Any?, before: Any?) = OuroScreenRules.screenTreeProblems(catalog, tree, before).map { it.path to it.message.substringBefore(" Fix:") }
        val heading = node("h", "Heading", mapOf("text" to "Hello", "level" to 1))
        val own = node("page", "Screen.Page", mapOf("title" to "Hello", "hideTitle" to true), heading)
        assertEquals(emptyList<Any>(), problems(own, null))
        assertEquals(listOf("/children/0/props/level" to "The page's title is its one level 1 heading."), problems(node("page", "Screen.Page", mapOf("title" to "Hello"), heading), own))
        val field = node("name", "Screen.TextField", mapOf("label" to "Name"))
        val without = node("page", "Screen.Page", mapOf("title" to "Hello"), field)
        assertEquals(emptyList<Any>(), problems(without, null))
        assertEquals(
            listOf("/props/footer" to "footer holds buttons and short lines, and \"name\" is a Screen.TextField."),
            problems(node("page", "Screen.Page", mapOf("title" to "Hello", "footer" to listOf("name")), field), without),
        )
    }

    @Test
    fun what_covers_a_page_without_a_bar_has_no_level_1_heading() {
        val own = OuroScreenRules.screenCatalog(mapOf("App.Note" to mapOf("description" to "A note over the page.", "namedBy" to "label", "covers" to true, "props" to mapOf(
            "label" to mapOf("description" to "Its name.", "type" to mapOf("kind" to "string"), "required" to true),
            "children" to mapOf("description" to "What it says.", "type" to mapOf("kind" to "children")),
        ))))
        fun node(id: String, kind: String, props: Map<String, Any?>, vararg children: Any?) = mapOf("id" to id, "component" to kind, "props" to props, "children" to children.toList())
        fun heading(id: String) = node(id, "Heading", mapOf("text" to "Hello", "level" to 1))
        val page = node("page", "Screen.Page", mapOf("title" to "Hello", "hideTitle" to true), node("note", "App.Note", mapOf("label" to "Note"), heading("inside")), heading("its-own"))
        assertEquals(
            listOf(TreeProblem("/children/0/children/0/props/level", "What covers the page has a title of its own. Fix: use level 2 or 3.")),
            OuroScreenRules.screenTreeProblems(own, page),
        )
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
