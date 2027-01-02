package bot.ouro.ui.hx

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import bot.ouro.ui.hx.composed.OuroScreenRules
import bot.ouro.ui.hx.composed.TreeProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1024dp-h2000dp-mdpi")
class CenteredTest {
    @get:Rule val rule = createComposeRule()

    private fun at(id: String): SemanticsNode = rule.onNodeWithTag("screen.$id", useUnmergedTree = true).fetchSemanticsNode()
    private fun text(id: String, words: String = id) = CenteredScreens.node(id, "Text", mapOf("text" to words))
    private fun group(id: String, vararg children: Any?) = CenteredScreens.node(id, "Screen.Centered", emptyMap(), *children)

    @Test
    fun every_released_tree_with_a_centred_group() {
        fun holds(node: Any?): Boolean = node is Map<*, *> && (node["component"] == "Screen.Centered" || (node["children"] as? List<*>).orEmpty().any(::holds))
        val trees = (CenteredScreens.cases["trees"] as List<*>).map { it as Map<*, *> }.filter { holds(it["tree"]) }.map { c ->
            val problems = (c["problems"] as List<*>).map { p -> (p as Map<*, *>).let { TreeProblem(it["path"] as String, it["message"] as String) } }
            Triple(c["why"] as String, CenteredScreens.withPictures(c["tree"]), problems)
        }
        assertEquals(5, trees.size)
        val good = trees.filter { it.third.isEmpty() }.map { it.second }
        assertEquals(3, good.size)
        for ((why, tree, problems) in trees) for (before in listOf(null) + good) {
            assertEquals(why, problems, OuroScreenRules.screenTreeProblems(CenteredScreens.catalog, tree, before))
        }
    }

    @Test
    fun a_group_with_nothing_in_it_takes_no_gap() {
        CenteredScreens.show(rule, CenteredScreens.node("root", "Stack", emptyMap(), text("above"), group("empty", group("inner")), text("below")), width = 320)
        assertEquals(16f, CenteredScreens.place(at("below")).top - CenteredScreens.place(at("above")).bottom, 0f)
    }

    @Test
    fun a_group_with_nothing_in_it_leaves_a_row_as_it_was() {
        fun row(id: String, vararg children: Any?) = CenteredScreens.node(id, "Screen.Item", mapOf("title" to "Maya"), *children)
        CenteredScreens.show(rule, CenteredScreens.node("root", "Stack", emptyMap(), row("without"), row("with", group("empty"))), width = 320)
        assertEquals(at("without").size, at("with").size)
    }

    @Test
    fun an_app_part_can_hold_only_centred_groups_or_any_other_part_of_cores() {
        for (name in listOf("Screen.Centered", "Screen.Page")) {
            val part = mapOf("description" to "A welcome.", "contentOnly" to name, "props" to mapOf("children" to mapOf("description" to "What it holds.", "type" to mapOf("kind" to "children"))))
            assertEquals(emptyList<String>(), OuroScreenRules.screenPartProblems(mapOf("App.Welcome" to part)))
        }
    }

    @Test
    fun words_use_the_whole_width_at_the_largest_text_size() {
        CenteredScreens.show(rule, group("intro", text("words", "Your first week has a dinner for every evening, and each one starts from what is in your kitchen already.")), width = 1024, largest = true)
        assertTrue("${at("words").size.width} wide", at("words").size.width > 560)
    }
}
