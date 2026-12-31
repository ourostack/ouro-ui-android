package bot.ouro.ui.hx.composed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ScreenCaseTest {
    private val cases = ComposedJson.parse(File("../vendor/core/screens.v1.18.9.cases.json").readText(), maxDepth = 1000) as Map<*, *>
    private val otpCases = ComposedJson.parse(File("../vendor/core/screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>
    @Suppress("UNCHECKED_CAST")
    private val parts = cases["parts"] as Map<String, Any?>
    // These older cases name the catalog as it was at their pinned release.
    private val catalog = OuroScreenRules.screenCatalog(parts).let { c -> c.copy(components = c.components.filterKeys { it !in setOf("Screen.Item", "Screen.Reaction", "Screen.ReactionRing", "Screen.OtpField") }) }
    private val otpCatalog = OuroScreenRules.screenCatalog()

    private fun expected(value: Any?): List<TreeProblem> = (value as List<*>).map {
        val p = it as Map<*, *>
        TreeProblem(p["path"] as String, p["message"] as String)
    }

    private fun hasOtpField(value: Any?): Boolean {
        val node = value as? Map<*, *> ?: return false
        return node["component"] == "Screen.OtpField" || (node["children"] as? List<*>)?.any(::hasOtpField) == true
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
    fun a_tree_has_the_same_problems_after_any_good_one() {
        val trees = (cases["trees"] as List<*>).map { (it as Map<*, *>)["tree"] } + (cases["screens"] as Map<*, *>).values
        val good = trees.filter { OuroScreenRules.screenTreeProblems(catalog, it).isEmpty() }
        assertTrue(good.size > 1)
        for (tree in trees) for (before in good) assertEquals(OuroScreenRules.screenTreeProblems(catalog, tree), OuroScreenRules.screenTreeProblems(catalog, tree, before))
    }

    @Test
    fun a_mistake_is_found_in_a_page_that_is_otherwise_the_last_good_one() {
        fun node(id: String, component: String, props: Map<String, Any?>, vararg children: Any?) = mapOf("id" to id, "component" to component, "props" to props, "children" to children.toList())
        fun text(id: String, words: Any? = id) = node(id, "Text", mapOf("text" to words))
        fun page(vararg children: Any?) = node("page", "Stack", emptyMap(), node("list", "Stack", emptyMap(), *children), text("end"))
        val good = page(text("a"), text("b"))
        fun paths(tree: Any?) = OuroScreenRules.screenTreeProblems(catalog, tree, good).also { assertEquals(OuroScreenRules.screenTreeProblems(catalog, tree), it) }.map { it.path }
        assertEquals("the same", emptyList<String>(), paths(page(text("a"), text("b"))))
        assertEquals("moved", emptyList<String>(), paths(page(text("b"), text("a"))))
        assertEquals("added", emptyList<String>(), paths(page(text("a"), text("c"), text("b"))))
        assertEquals("removed", emptyList<String>(), paths(page(text("b"))))
        assertEquals("changed", listOf("/children/0/children/1/props/text"), paths(page(text("a"), text("b", 1L))))
        assertEquals("added wrong", listOf("/children/0/children/1/props/text"), paths(page(text("a"), text("c", 1L), text("b"))))
        assertEquals("an id twice", listOf("/children/0/children/2/id"), paths(page(text("a"), text("b"), text("a"))))
        assertEquals("an id from elsewhere", listOf("/children/1/id"), paths(page(text("a"), text("b"), text("end"))))
        assertEquals("a child where none was", listOf("/children/0/children/0/children"), paths(page(node("a", "Text", mapOf("text" to "a"), text("c")), text("b"))))
    }

    @Test
    fun a_part_that_says_what_it_said_is_not_checked_again() {
        fun page(id: String) = mapOf("id" to "page", "component" to "Stack", "props" to emptyMap<String, Any?>(), "children" to listOf(mapOf("id" to id, "component" to "Text", "props" to mapOf("text" to 1L), "children" to emptyList<Any?>())))
        // No good tree holds a mistake. One in both shows which parts are looked at.
        assertEquals(emptyList<TreeProblem>(), OuroScreenRules.screenTreeProblems(catalog, page("a"), page("a")))
        assertEquals(1, OuroScreenRules.screenTreeProblems(catalog, page("b"), page("a")).size)
    }

    @Test
    fun a_tree_too_deep_to_walk_is_refused_after_a_good_one_and_as_what_a_person_saw() {
        val good = (cases["screens"] as Map<*, *>)["home"]
        var deep: Any? = mapOf("id" to "n", "component" to "Stack", "props" to emptyMap<String, Any?>(), "children" to emptyList<Any?>())
        repeat(200_000) { deep = mapOf("id" to "n$it", "component" to "Stack", "props" to emptyMap<String, Any?>(), "children" to listOf(deep)) }
        val problems = OuroScreenRules.screenTreeProblems(catalog, deep, good)
        assertEquals(listOf("This value is more than 256 lists and objects deep; nest less."), problems.map { it.message })
        assertEquals(problems, OuroScreenRules.screenTreeProblems(catalog, deep))
        assertEquals(1, OuroScreenRules.screenEventProblems(catalog, good, mapOf("id" to "send", "event" to "press"), deep).size)
        val itself = mutableMapOf<String, Any?>("id" to "n", "component" to "Stack", "props" to emptyMap<String, Any?>())
        itself["children"] = listOf(itself)
        assertEquals(problems.map { it.message }, OuroScreenRules.screenTreeProblems(catalog, itself, good).map { it.message })
    }

    @Test
    fun a_composed_node_is_checked_for_nesting_before_conversion() {
        var deep = ComposedNode("leaf", "Stack", emptyMap(), emptyList())
        var json: Any? = deep.toJson()
        repeat(150) {
            deep = ComposedNode("n$it", "Stack", emptyMap(), listOf(deep))
            json = mapOf("id" to "n$it", "component" to "Stack", "props" to emptyMap<String, Any?>(), "children" to listOf(json))
        }
        assertEquals(OuroScreenRules.screenTreeProblems(catalog, json), OuroScreenRules.screenTreeProblems(catalog, deep))
        repeat(10_000) { deep = ComposedNode("n$it", "Stack", emptyMap(), listOf(deep)) }
        val good = (cases["screens"] as Map<*, *>)["home"]
        val problem = OuroScreenRules.screenTreeProblems(catalog, deep)
        assertEquals(listOf("This value is more than 256 lists and objects deep; nest less."), problem.map { it.message })
        assertEquals(problem, OuroScreenRules.screenTreeProblems(catalog, deep, good))
        assertEquals(OuroScreenRules.screenTreeProblems(catalog, good), OuroScreenRules.screenTreeProblems(catalog, good, deep))
        val event = mapOf("id" to "send", "event" to "press")
        val refused = listOf(TreeProblem("", "The newest screen and the one the person acted on are both trees that passed their check."))
        assertEquals(refused, OuroScreenRules.screenEventProblems(catalog, deep, event, good))
        assertEquals(refused, OuroScreenRules.screenEventProblems(catalog, good, event, deep))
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
    fun all_core_otp_tree_cases() {
        val trees = (otpCases["trees"] as List<*>).filter { hasOtpField((it as Map<*, *>)["tree"]) }
        assertEquals("the v1.18.26 OTP tree cases", 4, trees.size)
        for (raw in trees) {
            val c = raw as Map<*, *>
            assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenTreeProblems(otpCatalog, c["tree"]))
        }
    }

    @Test
    fun all_core_otp_event_cases() {
        val screens = otpCases["screens"] as Map<*, *>
        val events = (otpCases["events"] as List<*>).filter { case ->
            val screen = screens[(case as Map<*, *>)["screen"]]
            hasOtpField(screen)
        }
        assertEquals("the v1.18.26 OTP event cases", 4, events.size)
        for (raw in events) {
            val c = raw as Map<*, *>
            val screen = screens[c["screen"]]
            val drawn = screens[c["drawn"] ?: c["screen"]]
            assertEquals(c["why"] as String, expected(c["problems"]), OuroScreenRules.screenEventProblems(otpCatalog, screen, c["event"], drawn))
        }
    }

    @Test
    fun invalid_parts_report_all_problems_and_cannot_enter_the_catalog() {
        val parts = mapOf("Wheel" to mapOf("description" to "Wheel", "props" to mapOf("disabled" to mapOf("description" to "Disabled", "type" to mapOf("kind" to "boolean", "default" to true))), "covers" to true, "typo" to true))
        val problems = OuroScreenRules.screenPartProblems(parts)
        assertEquals(
            listOf(
                "component Wheel: a screen part of your own is named App. and then a capital letter, letters and digits, such as App.Wheel.",
                "component Wheel has no typo; it holds description, props, events, namedBy, covers, exact, slots, showsOnly, contentOnly, alsoSpoken.",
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
