package bot.ouro.ui.hx.composed

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class EmojiPickerScreenCaseTest {
    private val cases = ComposedJson.parse(File("../vendor/core/emoji-picker.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>

    @Suppress("UNCHECKED_CAST")
    private val catalog = OuroScreenRules.screenCatalog(cases["parts"] as Map<String, Any?>)

    private fun expected(value: Any?): List<TreeProblem> = (value as List<*>).map {
        val problem = it as Map<*, *>
        TreeProblem(problem["path"] as String, problem["message"] as String)
    }

    private fun component(value: Any?, name: String): Boolean = when (value) {
        is Map<*, *> -> value["component"] == name || (value["children"] as? List<*>)?.any { component(it, name) } == true
        is List<*> -> value.any { component(it, name) }
        else -> false
    }

    // Android's screen preview does not render Screen.Page or Screen.Sheet; retain their tree positions to test the picker rules.
    private fun androidHosts(value: Any?): Any? = when (value) {
        is Map<*, *> -> {
            val name = value["component"]
            val unsupportedHost = name == "Screen.Page" || name == "Screen.Sheet"
            mapOf(
                "id" to value["id"],
                "component" to if (unsupportedHost) "Stack" else name,
                "props" to if (unsupportedHost) emptyMap<String, Any?>() else value["props"],
                "children" to ((value["children"] as? List<*>)?.map(::androidHosts) ?: emptyList<Any?>()),
            )
        }
        is List<*> -> value.map(::androidHosts)
        else -> value
    }

    @Test
    fun every_released_emoji_picker_tree_and_event_case_matches() {
        val trees = (cases["trees"] as List<*>).map { it as Map<*, *> }.filter { component(it["tree"], "Screen.EmojiPicker") }
        assertEquals(7, trees.size)
        for (case in trees) {
            val tree = androidHosts(case["tree"])
            assertEquals(case["why"] as String, expected(case["problems"]), OuroScreenRules.screenTreeProblems(catalog, tree))
        }

        val screens = cases["screens"] as Map<*, *>
        val events = (cases["events"] as List<*>).map { it as Map<*, *> }.filter { component(screens[it["screen"]], "Screen.EmojiPicker") }
        assertEquals(12, events.size)
        for (case in events) {
            assertEquals(
                case["why"] as String,
                expected(case["problems"]),
                OuroScreenRules.screenEventProblems(
                    catalog,
                    androidHosts(screens[case["screen"]]),
                    case["event"],
                    androidHosts(screens[case["drawn"] ?: case["screen"]]),
                ),
            )
        }
    }
}
