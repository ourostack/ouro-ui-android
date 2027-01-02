package bot.ouro.ui.hx.composed

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TabViewScreenCaseTest {
    private val cases = ComposedJson.parse(File("../vendor/core/tab-view.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>
    @Suppress("UNCHECKED_CAST")
    private val catalog = OuroScreenRules.screenCatalog(cases["parts"] as Map<String, Any?>)
    private fun list(key: String) = (cases[key] as List<*>).map { it as Map<*, *> }
    private fun expected(value: Any?) = (value as List<*>).map {
        val p = it as Map<*, *>
        TreeProblem(p["path"] as String, p["message"] as String)
    }
    private fun hasTabs(value: Any?): Boolean = value is Map<*, *> && (value["component"] in listOf("Screen.Tab", "Screen.TabView") || (value["children"] as? List<*>).orEmpty().any(::hasTabs))

    @Test
    fun every_released_tab_tree_case_also_after_a_good_tree() {
        val trees = list("trees").filter { hasTabs(it["tree"]) }
        assertEquals(10, trees.size)
        val good = trees.filter { expected(it["problems"]).isEmpty() }.map { it["tree"] }
        for (c in trees) {
            assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenTreeProblems(catalog, c["tree"]))
            for (before in good) assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenTreeProblems(catalog, c["tree"], before))
        }
    }

    @Test
    fun every_released_tab_selection_and_page_press_case() {
        val screens = cases["screens"] as Map<*, *>
        // These cases check the tabs' interaction with covers and floating notifications, not their renderers.
        val cover = ScreenPart(ComposedComponent("A cover.", emptyMap()), mapOf("covers" to true))
        val toast = ScreenPart(ComposedComponent("A notification.", emptyMap()), mapOf(
            "floats" to true, "events" to mapOf("action" to mapOf("description" to "Undo.")),
        ))
        val c = catalog.copy(components = catalog.components + mapOf("Screen.Sheet" to cover, "Screen.ConfirmDialog" to cover, "Screen.Toast" to toast))
        val events = list("events").filter { hasTabs(screens[it["screen"]]) }
        assertEquals(14, events.size)
        for (event in events) assertEquals(
            event["why"] as String, expected(event["problems"]),
            OuroScreenRules.screenEventProblems(c, screens[event["screen"]], event["event"], screens[event["drawn"] ?: event["screen"]]),
        )
    }

    @Test
    fun retained_page_events_use_the_source_only_while_its_tab_still_exists_without_a_page() {
        fun node(id: String, component: String, props: Map<String, Any?>, vararg children: Any?) = mapOf("id" to id, "component" to component, "props" to props, "children" to children.toList())
        val button = node("share", "Screen.Button", mapOf("label" to "Share", "exact" to true))
        val page = node("feed-page", "Screen.Page", mapOf("title" to "Feed"), button)
        val feed = node("feed", "Screen.Tab", mapOf("label" to "Feed"), page)
        val me = node("me", "Screen.Tab", mapOf("label" to "Me"), node("me-page", "Screen.Page", mapOf("title" to "Me")))
        val source = node("main", "Screen.TabView", mapOf("label" to "Main", "current" to "feed"), feed, me)
        val without = node("main", "Screen.TabView", mapOf("label" to "Main", "current" to "me"), node("feed", "Screen.Tab", mapOf("label" to "Feed")), me)
        assertSame(source, OuroScreenRules.screenEventTree(without, source, "share"))
        assertSame(without, OuroScreenRules.screenEventTree(without, source, "main"))
        assertSame(source, OuroScreenRules.screenEventTree(source, source, "share"))
        val removed = node("main", "Screen.TabView", mapOf("label" to "Main", "current" to "me"), me)
        assertSame(removed, OuroScreenRules.screenEventTree(removed, source, "share"))
        val event = mapOf("id" to "share", "event" to "press")
        assertEquals(emptyList<TreeProblem>(), OuroScreenRules.screenEventProblems(catalog, OuroScreenRules.screenEventTree(without, source, "share"), event, source))
        assertEquals(listOf("/id"), OuroScreenRules.screenEventProblems(catalog, removed, event, source).map { it.path })
    }

    @Test
    fun retained_page_selection_does_not_walk_a_tree_that_exceeds_the_depth_limit() {
        val source = (cases["screens"] as Map<*, *>)["tabs"]
        var deep = ComposedNode("leaf", "Text", mapOf("text" to "Deep"), emptyList())
        repeat(2000) { deep = ComposedNode("n$it", "Stack", emptyMap(), listOf(deep)) }
        val event = mapOf("id" to "main", "event" to "select", "value" to mapOf("tab" to "me"))
        val refused = listOf(TreeProblem("", "The newest screen and the one the person acted on are both trees that passed their check."))
        assertEquals(refused, OuroScreenRules.screenEventProblems(catalog, OuroScreenRules.screenEventTree(deep, source, "main"), event, source))
        assertEquals(refused, OuroScreenRules.screenEventProblems(catalog, OuroScreenRules.screenEventTree(source, deep, "main"), event, deep))
    }
}
