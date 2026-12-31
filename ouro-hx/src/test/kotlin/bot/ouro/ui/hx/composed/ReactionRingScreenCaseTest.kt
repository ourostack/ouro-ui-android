package bot.ouro.ui.hx.composed

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReactionRingScreenCaseTest {
    private val cases = ComposedJson.parse(File("../vendor/core/reaction-ring.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>
    private val catalog = OuroScreenRules.screenCatalog()

    private fun expected(value: Any?): List<TreeProblem> = (value as List<*>).map {
        val p = it as Map<*, *>
        TreeProblem(p["path"] as String, p["message"] as String)
    }

    @Test
    fun every_released_ring_tree_and_event_case() {
        val trees = (cases["trees"] as List<*>).map { it as Map<*, *> }.filter { (it["tree"] as? Map<*, *>)?.get("component") == "Screen.ReactionRing" }
        assertEquals(7, trees.size)
        val good = trees.filter { expected(it["problems"]).isEmpty() }.map { it["tree"] }
        for (c in trees) {
            assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenTreeProblems(catalog, c["tree"]))
            for (before in good) assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenTreeProblems(catalog, c["tree"], before))
        }
        val screens = cases["screens"] as Map<*, *>
        val events = (cases["events"] as List<*>).map { it as Map<*, *> }.filter { (screens[it["screen"]] as? Map<*, *>)?.get("component") == "Screen.ReactionRing" }
        assertEquals(4, events.size)
        for (c in events) assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenEventProblems(catalog, screens[c["screen"]], c["event"], screens[c["drawn"] ?: c["screen"]]))
    }

    private fun prop(kind: String) = mapOf("description" to kind, "type" to mapOf("kind" to kind))
    private fun node(id: String, kind: String, props: Map<String, Any?> = emptyMap(), vararg children: Any?) = mapOf("id" to id, "component" to kind, "props" to props, "children" to children.toList())

    @Test
    fun content_only_checks_app_parts_and_display_only_slots_recursively() {
        val parts = mapOf(
            "App.Tray" to mapOf(
                "description" to "A tray of reactions and art.",
                "props" to mapOf("children" to prop("children"), "art" to prop("string")),
                "slots" to listOf("art"), "showsOnly" to listOf("art"), "contentOnly" to "Screen.Reaction",
            ),
        )
        val c = OuroScreenRules.screenCatalog(parts)
        val reaction = node("like", "Screen.Reaction", mapOf("label" to "Like", "emoji" to "+"))
        val art = node("art", "Text", mapOf("text" to "A drawing"))
        val good = node("tray", "App.Tray", mapOf("art" to "art"), reaction, art)
        assertTrue(OuroScreenRules.screenTreeProblems(c, good).isEmpty())
        val badContent = node("tray", "App.Tray", emptyMap(), reaction, art)
        assertEquals(listOf("/children/1"), OuroScreenRules.screenTreeProblems(c, badContent, good).map { it.path })
        val buttonInArt = node("art", "Stack", emptyMap(), node("button", "Screen.Button", mapOf("label" to "Press")))
        val badArt = node("tray", "App.Tray", mapOf("art" to "art"), reaction, buttonInArt)
        assertEquals(listOf("/props/art"), OuroScreenRules.screenTreeProblems(c, badArt).map { it.path })
        assertEquals(listOf("/props/art"), OuroScreenRules.screenTreeProblems(c, badArt, good).map { it.path })
        assertEquals(listOf("/props/art"), OuroScreenRules.screenTreeProblems(c, node("tray", "App.Tray", mapOf("art" to "art"), reaction), good).map { it.path })
        val replaced = node("tray", "App.Tray", mapOf("art" to "art"), node("like", "Text", mapOf("text" to "No reaction")), art)
        assertEquals(listOf("/children/0"), OuroScreenRules.screenTreeProblems(c, replaced, good).map { it.path })
        assertEquals(listOf("/props/art"), OuroScreenRules.screenTreeProblems(c, node("tray", "App.Tray", mapOf("art" to "missing"), reaction)).map { it.path })
    }

    @Test
    fun content_only_declarations_and_close_names_cannot_silently_fail() {
        fun declaration(only: Any?, children: Boolean) = mapOf(
            "App.Tray" to mapOf("description" to "A tray.", "contentOnly" to only, "props" to if (children) mapOf("children" to prop("children")) else emptyMap<String, Any?>()),
        )
        for ((only, children) in listOf("Typo" to true, "Screen.Reaction" to false, 1 to true, "Text" to true)) {
            assertEquals(1, OuroScreenRules.screenPartProblems(declaration(only, children)).size)
        }
        assertTrue(OuroScreenRules.screenPartProblems(declaration("Screen.Reaction", true)).isEmpty())
        val own = declaration("App.Tray", true)
        assertTrue(OuroScreenRules.screenPartProblems(own).isEmpty())
        assertEquals(listOf("/props/closeLabel"), OuroScreenRules.screenTreeProblems(catalog, node("ring", "Screen.ReactionRing", mapOf("label" to "React", "closeLabel" to ""))).map { it.path })
    }
}
