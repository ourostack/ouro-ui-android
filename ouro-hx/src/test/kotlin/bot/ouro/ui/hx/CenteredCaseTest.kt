package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.composed.OuroScreenRules
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Core's centred trees, drawn at one pixel to a dp so that the numbers are core's. */
internal object CenteredScreens {
    val cases = ComposedJson.parse(File("../vendor/core/centered.screens.cases.json").readText(), maxDepth = 1000) as Map<*, *>

    private fun string(description: String) = mapOf("description" to description, "type" to mapOf("kind" to "string"))
    val catalog = OuroScreenRules.screenCatalog(
        mapOf(
            "App.Tile" to (cases["parts"] as Map<*, *>)["App.Tile"],
            "App.Picture" to mapOf(
                "description" to "A picture of the app's own.", "namedBy" to "label",
                "props" to mapOf("label" to string("What it shows.") + ("required" to true), "file" to string("Its file."), "emoji" to string("What to show without it.")),
            ),
        ),
    )
    val parts: Map<String, ScreenPartRenderer> = mapOf(
        "App.Tile" to { Box(Modifier.testTag("screen.$id").size(120.dp).background(Color(0xFF7C4DFF))) },
        "App.Picture" to { Box(Modifier.testTag("screen.$id").size(120.dp).background(Color(0xFF7C4DFF)).semantics { role = Role.Image; contentDescription = props["label"] as String }) },
    )

    /** The kit has no Screen.Picture yet (#274), so a part of the app's own stands in for it. */
    fun withPictures(node: Any?): Any? = if (node !is Map<*, *>) node else node +
        ("component" to if (node["component"] == "Screen.Picture") "App.Picture" else node["component"]) +
        ("children" to (node["children"] as List<*>).map(::withPictures))

    fun node(id: String, component: String, props: Map<String, Any?>, vararg children: Any?) =
        mapOf("id" to id, "component" to component, "props" to props, "children" to children.toList())

    fun show(rule: ComposeContentTestRule, tree: Any?, width: Int, largest: Boolean = false, rtl: Boolean = false) {
        rule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(
                LocalDensity provides Density(density, if (largest) 2f else 1f),
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
            ) {
                OuroTheme(dark = false, increasedContrast = false) {
                    Box(Modifier.width(width.dp).height(2000.dp)) { OuroScreen(catalog, tree, parts, onEvent = {}, onProblems = { assertEquals(emptyList<Any>(), it) }) }
                }
            }
        }
        rule.waitForIdle()
    }

    fun place(node: SemanticsNode) = Rect(node.positionInRoot, Offset(node.positionInRoot.x + node.size.width, node.positionInRoot.y + node.size.height))

    /** Where each line of its words starts and ends on the screen, from the left. */
    fun lines(node: SemanticsNode): List<Pair<Float, Float>> {
        val got = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(got)
        val layout = got.single()
        val at = place(node)
        // The layout is handed back at the width there was room for, which is not the node's when its one line is shorter.
        if (layout.lineCount == 1 && layout.multiParagraph.width > at.width + 1) return listOf(at.left to at.right)
        return (0 until layout.lineCount).map { at.left + layout.getLineLeft(it) to at.left + layout.getLineRight(it) }
    }
}

/** Core's Centered cases: where everything is on a page, from centered.screens.cases.json, and what is read, from centered.spec.json. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1024dp-h2000dp-mdpi")
class CenteredCaseTest(private val id: String) {
    companion object {
        private fun list(of: Any?) = (of as List<*>).map { it as Map<*, *> }
        private val pages = list(CenteredScreens.cases["centered"]).associateBy { it["why"] as String }
        private val spec = list((ComposedJson.parse(File("../vendor/core/components/centered.spec.json").readText()) as Map<*, *>)["cases"]).associateBy { it["id"] as String }

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun ids(): List<Array<Any>> = (pages.keys + spec.keys).map { arrayOf<Any>(it) }
    }

    @get:Rule val rule = createComposeRule()

    private fun at(id: String): SemanticsNode = rule.onNodeWithTag("screen.$id", useUnmergedTree = true).fetchSemanticsNode()
    private fun hasWords(node: SemanticsNode) = SemanticsActions.GetTextLayoutResult in node.config

    private fun inTheMiddle(what: String, node: SemanticsNode, middle: Float) {
        assertEquals("$what is in the middle", middle, CenteredScreens.place(node).center.x, 1f)
        if (hasWords(node)) CenteredScreens.lines(node).forEachIndexed { i, (left, right) -> assertEquals("line ${i + 1} of $what is in the middle", middle, (left + right) / 2, 1f) }
    }

    private fun allWhole() {
        for (node in rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()) {
            val words = node.config[SemanticsProperties.Text].single().text
            val at = CenteredScreens.place(node)
            for ((left, right) in CenteredScreens.lines(node)) assertTrue("$words is whole", left >= at.left - 1 && right <= at.right + 1)
            val got = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!(got)
            assertTrue("$words is whole", got.single().let { it.getLineBottom(it.lineCount - 1) } <= at.height + 1)
        }
    }

    @Test
    fun it_is_in_the_middle_and_read_as_it_would_be_without_the_group() {
        pages[id]?.let(::page) ?: read(spec.getValue(id))
    }

    private fun page(c: Map<*, *>) {
        fun ids(key: String) = (c[key] as List<*>).map { it as String }
        val tree = CenteredScreens.withPictures((CenteredScreens.cases["screens"] as Map<*, *>)[c["screen"]]) as Map<*, *>
        val rtl = c["direction"] == "rtl"
        val largest = c["text"] == "largest"
        val width = (c["width"] as Number).toInt()
        CenteredScreens.show(rule, tree, width, largest, rtl)
        val page = CenteredScreens.place(at("welcome"))
        assertEquals(width.toFloat(), page.width, 0f)
        for (id in ids("centered")) {
            inTheMiddle(id, at(id), page.center.x)
            if (!largest && hasWords(at(id))) assertTrue("$id is at most 560 wide", at(id).size.width <= 560)
        }
        for (id in ids("fills")) CenteredScreens.place(at(id)).let {
            assertEquals("$id starts at the margin", page.left + 16, it.left, 1f)
            assertEquals("$id ends at the margin", page.right - 16, it.right, 1f)
        }
        for (id in ids("wraps")) assertTrue("$id takes two lines or more", CenteredScreens.lines(at(id)).size > 1)
        val order = mutableListOf<String>()
        fun look(node: Map<*, *>) {
            val id = node["id"] as String
            order += id
            for (child in list(node["children"])) {
                if (child["id"] in ids("starts")) {
                    val inset = mapOf("Screen.Page" to 16, "Card" to 24, "Stack" to 0).getValue(node["component"] as String)
                    val around = CenteredScreens.place(at(id))
                    for ((left, right) in CenteredScreens.lines(at(child["id"] as String))) {
                        if (rtl) assertEquals("${child["id"]} starts at the right", around.right - inset, right, 1f)
                        else assertEquals("${child["id"]} starts at the left", around.left + inset, left, 1f)
                    }
                }
                look(child)
            }
        }
        look(tree)
        assertTrue("each has a place", order.containsAll(ids("centered") + ids("fills") + ids("starts")))
        val tops = order.map { CenteredScreens.place(at(it)).top }
        assertEquals("from the top down, as in the tree", tops.sorted(), tops)
        allWhole()
    }

    private fun read(c: Map<*, *>) {
        val agent = list((c["agent"] as Map<*, *>)["children"])
        val props = (c["props"] as Map<*, *>).entries.associate { it.key as String to it.value }
        val made = agent.mapIndexed { i, child ->
            val name = child["name"]
            when (child["role"]) {
                "image" -> CenteredScreens.node("n$i", "App.Picture", mapOf("label" to name))
                "heading" -> CenteredScreens.node("n$i", "Heading", mapOf("text" to name, "level" to 1))
                "text" -> CenteredScreens.node("n$i", "Text", mapOf("text" to name))
                else -> CenteredScreens.node("n$i", "Screen.Button", mapOf("label" to name, "variant" to "plain"))
            }
        }
        CenteredScreens.show(rule, CenteredScreens.node("group", "Screen.Centered", props, *made.toTypedArray()), width = 320, largest = id == "largest-text", rtl = id == "read-from-the-right")
        assertEquals("the group says nothing", listOf("TestTag"), at("group").config.map { it.key.name })

        fun said(node: SemanticsNode): Pair<String, String> = node.config.let { had ->
            val name = had.getOrNull(SemanticsProperties.ContentDescription)?.single() ?: had[SemanticsProperties.Text].single().text
            val role = when {
                had.getOrNull(SemanticsProperties.Role) == Role.Image -> "image"
                had.getOrNull(SemanticsProperties.Role) == Role.Button -> "button"
                SemanticsProperties.Heading in had -> "heading"
                else -> "text"
            }
            role to name
        }
        val stops = rule.onAllNodes(SemanticsMatcher("has a name") { SemanticsProperties.Text in it.config || SemanticsProperties.ContentDescription in it.config }).fetchSemanticsNodes()
        assertEquals(agent.map { it["role"] to it["name"] }, stops.map(::said))
        assertEquals(list(c["focusOrder"]).map { it["role"] to it["name"] }, rule.onAllNodes(isFocusable()).fetchSemanticsNodes().map(::said))

        val middle = CenteredScreens.place(at("group")).center.x
        assertEquals(160f, middle, 0f)
        agent.forEachIndexed { i, child -> inTheMiddle(child["name"] as String, at("n$i"), middle) }
        val places = agent.indices.map { CenteredScreens.place(at("n$it")) }
        val gap = if (props["gap"] == "small") 8f else 16f
        for ((above, below) in places.zipWithNext()) assertEquals("the gap", gap, below.top - above.bottom, 1f)
        if (id == "title-on-two-lines" || id == "largest-text") assertTrue("the title takes two lines or more", CenteredScreens.lines(at("n0")).size > 1)
        allWhole()
    }
}
