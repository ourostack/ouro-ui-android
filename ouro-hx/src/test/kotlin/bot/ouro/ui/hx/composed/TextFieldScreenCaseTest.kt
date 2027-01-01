package bot.ouro.ui.hx.composed

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class TextFieldScreenCaseTest {
    private val cases = ComposedJson.parse(File("../vendor/core/text-field.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>
    private val catalog = OuroScreenRules.screenCatalog()

    private fun expected(value: Any?): List<TreeProblem> = (value as List<*>).map {
        val p = it as Map<*, *>
        TreeProblem(p["path"] as String, p["message"] as String)
    }
    private fun holdsField(node: Any?): Boolean = (node as? Map<*, *>)?.let { it["component"] == "Screen.TextField" || (it["children"] as? List<*>).orEmpty().any(::holdsField) } == true

    @Test
    fun every_released_text_field_tree_and_event_case() {
        val trees = (cases["trees"] as List<*>).map { it as Map<*, *> }.filter { holdsField(it["tree"]) }
        assertEquals(5, trees.size)
        for (c in trees) assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenTreeProblems(catalog, c["tree"]))
        val screens = cases["screens"] as Map<*, *>
        val events = (cases["events"] as List<*>).map { it as Map<*, *> }.filter { holdsField(screens[it["screen"]]) }
        assertEquals(6, events.size)
        for (c in events) assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenEventProblems(catalog, screens[c["screen"]], c["event"], screens[c["drawn"] ?: c["screen"]]))
    }

    @Test
    fun the_last_edit_a_tree_can_hold_is_fifteen_digits() {
        fun field(edit: String) = mapOf("id" to "to", "component" to "Screen.TextField", "props" to mapOf("label" to "To", "edit" to edit), "children" to emptyList<Any?>())
        fun event(edit: Number) = mapOf("id" to "to", "event" to "change", "value" to mapOf("text" to "", "edit" to edit))
        fun paths(edit: Number) = OuroScreenRules.screenEventProblems(catalog, field("0"), event(edit), field("0")).map { it.path }
        for (good in listOf("0", "999999999999999")) assertEquals(emptyList<TreeProblem>(), OuroScreenRules.screenTreeProblems(catalog, field(good)))
        for (bad in listOf("", "04", "-1", "1000000000000000")) assertEquals(listOf("/props/edit"), OuroScreenRules.screenTreeProblems(catalog, field(bad)).map { it.path })
        for (good in listOf<Number>(0, 4L, 4.0, 999999999999999)) assertEquals(emptyList<String>(), paths(good))
        for (bad in listOf<Number>(-1, 1.5, 1000000000000000)) assertEquals(listOf("/value/edit"), paths(bad))
    }
}
