package bot.ouro.ui.hx.composed

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class PictureScreenCaseTest {
    private val cases = ComposedJson.parse(File("../vendor/core/picture.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>
    @Suppress("UNCHECKED_CAST")
    private val catalog = OuroScreenRules.screenCatalog(cases["parts"] as Map<String, Any?>)

    /** What the kit doesn't have yet (#277, #287). */
    private val missing = setOf("Screen.ReactedBy", "Screen.EmojiPicker", "Screen.DrawingPad")

    private fun any(node: Any?, found: (Map<*, *>) -> Boolean): Boolean = node is Map<*, *> && (found(node) || (node["children"] as? List<*>).orEmpty().any { any(it, found) })

    @Test
    fun every_released_tree_with_a_picture_also_after_a_good_one() {
        val trees = (cases["trees"] as List<*>).map { it as Map<*, *> }
            .filter { c -> any(c["tree"]) { it["component"] == "Screen.Picture" || "picture" in (it["props"] as Map<*, *>) } && !any(c["tree"]) { it["component"] in missing } }
            .map { c -> Triple(c["why"] as String, c["tree"], (c["problems"] as List<*>).map { p -> (p as Map<*, *>).let { TreeProblem(it["path"] as String, it["message"] as String) } }) }
        assertEquals(11, trees.size)
        val good = trees.filter { it.third.isEmpty() }.map { it.second }
        for ((why, tree, problems) in trees) for (before in listOf(null) + good) assertEquals(why, problems, OuroScreenRules.screenTreeProblems(catalog, tree, before))
    }
}
