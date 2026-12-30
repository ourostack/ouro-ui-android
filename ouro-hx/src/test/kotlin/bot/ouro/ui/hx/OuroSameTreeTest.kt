// Every case core gives a kit's copy of the same-tree comparison (vendor/core/same-tree.cases.json).
package bot.ouro.ui.hx

import bot.ouro.ui.hx.composed.ComposedJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OuroSameTreeTest {
    private val file = ComposedJson.parse(File("../vendor/core/same-tree.cases.json").readText()) as Map<*, *>

    private fun nodes(v: Any?): List<SameTreeNode> = (v as? List<*>).orEmpty().map { n ->
        n as Map<*, *>
        SameTreeNode(
            n["role"] as String, n["name"] as String,
            (n["states"] as? List<*>).orEmpty().map { it as String }.toSet(), (n["actions"] as? List<*>).orEmpty().map { it as String },
            (n["focus"] as? Number)?.toInt(), nodes(n["children"]),
        )
    }

    @Test
    fun the_settings_are_core_s() {
        // The settings here come from the themes in OuroTokens.kt, which moves with core.
        CoreRelease.assumeSame(CoreRelease.THEMES, CoreRelease.TOKENS)
        assertEquals(file["settings"], OuroSameTree.SETTINGS.map { it.id })
    }

    @Test
    fun every_case_has_core_s_differences() {
        val cases = (file["cases"] as List<*>).map { it as Map<*, *> }
        assertTrue("no cases", cases.isNotEmpty())
        for (c in cases) {
            val changes = (c["changes"] as? Map<*, *>).orEmpty().map { (k, v) -> k as String to nodes(v) }.toMap()
            val missing = (c["missing"] as? List<*>).orEmpty()
            val readings = OuroSameTree.SETTINGS.map { it.id }.filter { it !in missing }.associateWith { changes[it] ?: nodes(c["tree"]) } + changes
            val expected = (c["differences"] as List<*>).map { d ->
                d as Map<*, *>
                SameTreeDifference(d["setting"] as String, (d["path"] as List<*>).map { (it as Number).toInt() }, d["field"] as String)
            }
            assertEquals(c["why"] as String, expected, OuroSameTree.differences(readings))
            assertEquals("${c["why"]} (sentences)", expected.map { it.setting }.distinct().size, OuroSameTree.problems(readings).size)
        }
    }
}
