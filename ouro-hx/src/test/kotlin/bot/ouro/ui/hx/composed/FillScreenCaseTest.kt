package bot.ouro.ui.hx.composed

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Core's released trees with a row in a colour of the app's own, and the same check on a part of the app's. */
class FillScreenCaseTest {
    private val cases = ComposedJson.parse(File("../vendor/core/fill.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>
    private val catalog = OuroScreenRules.screenCatalog()

    private fun rows(node: Any?): List<Map<*, *>> = if (node !is Map<*, *>) emptyList() else
        listOf(node).filter { it["component"] == "Screen.Item" } + (node["children"] as? List<*>).orEmpty().flatMap(::rows)

    private fun kitHas(node: Any?): Boolean = node is Map<*, *> && node["component"] in catalog.components && (node["children"] as List<*>).all(::kitHas)

    @Test
    fun every_released_row_with_a_fill() {
        // The seventh is in a Screen.SwipeActions, which this kit's screens don't have yet.
        val trees = (cases["trees"] as List<*>).map { it as Map<*, *> }.filter { c -> rows(c["tree"]).any { "fill" in (it["props"] as Map<*, *>) } && kitHas(c["tree"]) }
        assertEquals(6, trees.size)
        for (c in trees) {
            val expected = (c["problems"] as List<*>).map { it as Map<*, *> }.map { TreeProblem(it["path"] as String, it["message"] as String) }
            assertEquals(c["why"] as String, expected, OuroScreenRules.screenTreeProblems(catalog, c["tree"]))
        }
    }

    @Test
    fun an_apps_own_part_names_its_colours_too() {
        val own = OuroScreenRules.screenCatalog(mapOf("App.Band" to mapOf(
            "description" to "A band of colour.", "colors" to listOf("shade"),
            "props" to mapOf("shade" to mapOf("description" to "Its colour.", "type" to mapOf("kind" to "string"))),
        )))
        fun problems(shade: String) = OuroScreenRules.screenTreeProblems(own, mapOf("id" to "band", "component" to "App.Band", "props" to mapOf("shade" to shade), "children" to emptyList<Any>()))
        assertEquals(emptyList<TreeProblem>(), problems("#4EAC63"))
        assertEquals(listOf(TreeProblem("/props/shade", "shade is \"green\", which isn't a colour. Fix: # and six hex digits, such as #4eac63.")), problems("green"))
    }
}
