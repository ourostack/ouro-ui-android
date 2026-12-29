package bot.ouro.ui.hx.composed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ScreenCaseTest {
    private val cases = ComposedJson.parse(File("../vendor/core/screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>
    @Suppress("UNCHECKED_CAST")
    private val parts = cases["parts"] as Map<String, Any?>
    private val catalog = OuroScreenRules.screenCatalog(parts)

    private fun expected(value: Any?): List<TreeProblem> = (value as List<*>).map {
        val p = it as Map<*, *>
        TreeProblem(p["path"] as String, p["message"] as String)
    }

    @Test
    fun all_core_tree_cases() {
        assertEquals(emptyList<String>(), OuroScreenRules.screenPartProblems(parts))
        val trees = cases["trees"] as List<*>
        assertTrue(trees.isNotEmpty())
        for (raw in trees) {
            val c = raw as Map<*, *>
            assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenTreeProblems(catalog, c["tree"]))
        }
    }

    @Test
    fun all_core_event_cases() {
        val screens = cases["screens"] as Map<*, *>
        val events = cases["events"] as List<*>
        assertTrue(events.isNotEmpty())
        for (raw in events) {
            val c = raw as Map<*, *>
            val screen = screens[c["screen"]]
            val drawn = screens[c["drawn"] ?: c["screen"]]
            assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenEventProblems(catalog, screen, c["event"], drawn))
        }
    }

    @Test
    fun invalid_parts_report_all_problems_and_cannot_enter_the_catalog() {
        val parts = mapOf("Wheel" to mapOf("description" to "Wheel", "props" to mapOf("disabled" to mapOf("description" to "Disabled", "type" to mapOf("kind" to "boolean", "default" to true))), "covers" to true, "typo" to true))
        val problems = OuroScreenRules.screenPartProblems(parts)
        assertEquals(
            listOf(
                "component Wheel: a screen part of your own is named App. and then a capital letter, letters and digits, such as App.Wheel.",
                "component Wheel has no typo; it holds description, props, events, namedBy, covers, exact.",
                "component Wheel: prop disabled is a boolean that is false when left out, because an event's check reads it.",
                "component Wheel: it covers the screen, so namedBy says which prop a screen reader speaks.",
            ),
            problems,
        )
        try {
            OuroScreenRules.screenCatalog(parts)
            throw AssertionError("invalid catalog was accepted")
        } catch (e: IllegalArgumentException) {
            assertEquals(problems.joinToString(" "), e.message)
        }
    }

    @Test
    fun event_declarations_cannot_turn_off_or_misdescribe_safeguards() {
        val parts = mapOf(
            "App.Editor" to mapOf(
                "description" to "Editor",
                "props" to mapOf("label" to mapOf("description" to "Label", "type" to mapOf("kind" to "string"))),
                "namedBy" to "label",
                "events" to mapOf(
                    "change" to mapOf(
                        "description" to "Change",
                        "value" to mapOf("edit" to mapOf("description" to "Edit", "type" to "string", "names" to "missing", "all" to true)),
                    ),
                ),
            ),
        )
        assertEquals(
            listOf(
                "component App.Editor: event change's edit is a number: a change with an edit is what a person typed.",
                "component App.Editor: event change's edit names children or one of its strings props, and is text or a list of text.",
                "component App.Editor: event change's edit can say all only for a list of text with names.",
            ),
            OuroScreenRules.screenPartProblems(parts),
        )
        assertEquals(listOf("parts is an object of { name: spec }."), OuroScreenRules.screenPartProblems(null))
    }

    @Test
    fun events_require_two_well_formed_screen_roots() {
        val root = (cases["screens"] as Map<*, *>)["home"]
        val event = mapOf("id" to "send", "event" to "press")
        val problem = listOf(TreeProblem("", "The newest screen and the one the person acted on are both trees that passed their check."))
        assertEquals(problem, OuroScreenRules.screenEventProblems(catalog, null, event, root))
        assertEquals(problem, OuroScreenRules.screenEventProblems(catalog, root, event, emptyMap<String, Any?>()))
    }
}
