package bot.ouro.ui.hx.composed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AgentCatalogTest {
    private val good = ComposedCatalog("test", OuroComposed.COMPONENTS, emptyMap())
    private val bad = good.copy(components = good.components + mapOf(
        "Screen.Header" to good.components.getValue("Card"),
        "Screen.Body" to good.components.getValue("Card"),
    ))
    private val expected = listOf("Screen.Header", "Screen.Body").map { name ->
        TreeProblem("/components/$name", "$name is a screen part, not for an agent's catalog. Fix: remove it from the agent's catalog.")
    }
    private val tree = mapOf("id" to "root", "component" to "Card", "props" to emptyMap<String, Any?>(), "children" to emptyList<Any?>())
    private val result = mapOf("version" to COMPOSED_VERSION, "catalogId" to "test", "tree" to tree)

    @Test
    fun agent_catalogs_match_the_shared_screen_cases() {
        val cases = (ComposedJson.parse(File("../vendor/core/screens.cases.json").readText()) as Map<*, *>)["catalogs"] as List<*>
        assertEquals(4, cases.size)
        for (raw in cases) {
            val case = raw as Map<*, *>
            val names = case["components"] as List<*>
            val catalog = good.copy(components = names.associate { it as String to good.components.getValue("Card") })
            val actual = OuroComposed.agentCatalogProblems(catalog).map { mapOf("path" to it.path, "message" to it.message) }
            assertEquals(case["why"] as String, case["problems"], actual)
        }
    }

    @Test
    fun catalog_problems_name_all_screen_parts_without_rejecting_ordinary_components() {
        assertEquals(emptyList<TreeProblem>(), OuroComposed.agentCatalogProblems(good))
        assertEquals(expected, OuroComposed.agentCatalogProblems(bad))
        assertThrows(IllegalArgumentException::class.java) {
            ComposedCatalog.fromJson(mapOf("catalogId" to "test", "components" to mapOf("Screen.Header" to emptyMap<String, Any?>())))
        }
    }

    @Test
    fun updates_and_tool_results_refuse_even_when_they_do_not_use_a_screen_part() {
        val update = mapOf("data" to listOf(mapOf("path" to "/x", "value" to 1)))
        assertEquals(emptyList<TreeProblem>(), OuroComposed.treeUpdateProblems(good, update))
        assertEquals(expected, OuroComposed.treeUpdateProblems(bad, update))
        assertEquals(expected, OuroComposed.treeUpdateProblems(bad, null))
        assertEquals(expected, (OuroComposed.applyTreeUpdate(bad, tree, emptyMap(), update) as OuroComposed.Applied.Problems).problems)
        assertTrue(OuroComposed.read(good, result) is OuroComposed.Read.Ready)
        assertEquals(expected, (OuroComposed.read(bad, result) as OuroComposed.Read.Refused).problems)
        val updateResult = mapOf("version" to COMPOSED_VERSION, "catalogId" to "test", "update" to update)
        assertEquals(expected, (OuroComposed.read(bad, updateResult) as OuroComposed.Read.Refused).problems)
    }

    @Test
    fun a2ui_validation_resolution_and_tool_result_refuse_even_an_empty_stream() {
        assertTrue(OuroA2UI.validateMessages(good, emptyList<Any?>()).isEmpty())
        val problems = OuroA2UI.validateMessages(bad, emptyList<Any?>())
        assertEquals(expected, problems.map { it.toTreeProblem() })
        assertEquals(problems, OuroA2UI.resolveMessages(bad, emptyList<Any?>()).problems)
        val error = assertThrows(IllegalArgumentException::class.java) { OuroA2UI.mcpAppToolResult("test", bad, emptyList()) }
        assertTrue(error.message!!.contains(expected.first().message))
    }
}
