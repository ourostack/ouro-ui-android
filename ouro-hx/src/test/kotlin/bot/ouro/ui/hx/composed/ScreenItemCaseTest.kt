package bot.ouro.ui.hx.composed

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenItemCaseTest {
    private val cases = ComposedJson.parse(File("../vendor/core/reaction-ring.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>
    private val panel = "App.Panel" to (cases["parts"] as Map<*, *>)["App.Panel"]
    private val catalog = OuroScreenRules.screenCatalog(mapOf(panel))

    private fun expected(c: Map<*, *>) = (c["problems"] as List<*>).map {
        val p = it as Map<*, *>
        TreeProblem(p["path"] as String, p["message"] as String)
    }

    private fun check(component: String, count: Int) {
        val trees = (cases["trees"] as List<*>).map { it as Map<*, *> }.filter { (it["tree"] as? Map<*, *>)?.get("component") == component }
        assertEquals(count, trees.size)
        for (c in trees) assertEquals(c["why"] as String, expected(c), OuroScreenRules.screenTreeProblems(catalog, c["tree"]))
    }

    @Test
    fun every_released_row_tree() = check("Screen.Item", 6)

    @Test
    fun an_apps_own_part_has_places_too() = check("App.Panel", 2)

    @Test
    fun every_released_row_event() {
        val screen = (cases["screens"] as Map<*, *>)["rows"]
        val events = (cases["events"] as List<*>).map { it as Map<*, *> }.filter { it["screen"] == "rows" }
        assertEquals(3, events.size)
        for (c in events) assertEquals(c["why"] as String, expected(c), OuroScreenRules.screenEventProblems(catalog, screen, c["event"], screen))
    }
}
