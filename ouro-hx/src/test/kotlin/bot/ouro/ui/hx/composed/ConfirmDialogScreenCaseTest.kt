package bot.ouro.ui.hx.composed

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class ConfirmDialogScreenCaseTest {
    private val cases = ComposedJson.parse(File("../vendor/core/confirm-dialog.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>
    private val events = list("events").filter { asks(screen(it["screen"])) || asks(screen(it["drawn"])) }

    // The kit has no sheets or toasts yet, so these stand in for how a question behaves with them.
    private val catalog = OuroScreenRules.screenCatalog(mapOf("App.Panel" to (cases["parts"] as Map<*, *>)["App.Panel"])).let { c ->
        fun part(rules: Map<String, Any?>, event: String) = ScreenPart(ComposedComponent("A stand-in.", emptyMap()), rules + ("events" to mapOf(event to mapOf("description" to "What a person did."))))
        c.copy(components = c.components + mapOf("Screen.Sheet" to part(mapOf("covers" to true), "close"), "Screen.Toast" to part(mapOf("floats" to true), "action")))
    }

    private fun list(name: String) = (cases[name] as List<*>).map { it as Map<*, *> }
    private fun screen(name: Any?) = (cases["screens"] as Map<*, *>)[name]
    private fun asks(node: Any?): Boolean = node is Map<*, *> && (node["component"] == "Screen.ConfirmDialog" || (node["children"] as? List<*>).orEmpty().any(::asks))
    private fun expected(value: Any?) = (value as List<*>).map {
        val p = it as Map<*, *>
        TreeProblem(p["path"] as String, p["message"] as String)
    }

    @Test
    fun every_released_tree_with_a_question_also_after_a_good_one() {
        val trees = list("trees").filter { asks(it["tree"]) }
        assertEquals(3, trees.size)
        val good = trees.filter { expected(it["problems"]).isEmpty() }.map { it["tree"] }
        for (c in trees) for (before in listOf(null) + good) {
            assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenTreeProblems(catalog, c["tree"], before))
        }
    }

    @Test
    fun every_released_event_with_a_question() {
        assertEquals(19, events.size)
        for (c in events) assertEquals(
            c["why"] as String, expected(c["problems"]),
            OuroScreenRules.screenEventProblems(catalog, screen(c["screen"]), c["event"], screen(c["drawn"] ?: c["screen"])),
        )
    }
}
