package bot.ouro.ui.hx

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.BasicText
import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.tokens.OuroTokens
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Core's Page cases, but those with more and show, which the kit doesn't have yet (#280). Android has no refresh button: its name is the title's own action (the spec's deviation). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class PageCaseTest(private val id: String) {
    companion object {
        private val cases = ((ComposedJson.parse(File("../vendor/core/components/page.spec.json").readText()) as Map<*, *>)["cases"] as List<*>).map { it as Map<*, *> }.filter { c -> (c["props"] as Map<*, *>).keys.none { it == "more" || it == "show" } }

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun ids(): List<Array<Any>> = cases.map { arrayOf<Any>(it["id"] as String) }
    }

    @get:Rule val rule = createComposeRule()

    @Test
    fun released_case_draws_its_bar_names_action_status_and_content() {
        val c = cases.single { it["id"] == id }
        val p = c["props"] as Map<*, *>
        val title = p["title"] as String
        val words = (c["slots"] as Map<*, *>)["content"] as String
        val below = ((c["slots"] as Map<*, *>)["footer"] as? String)?.split(", ").orEmpty()
        val bare = p["hideTitle"] == true
        val agent = ((c["agent"] as Map<*, *>)["children"] as List<*>).map { it as Map<*, *> }
        fun role(name: String) = agent.first { it["name"] == name }["role"]
        val edge = p["layout"] == "edge"
        rule.setContent {
            OuroTheme(dark = false, increasedContrast = false) {
                OuroPage(
                    title, Modifier.testTag("page"),
                    fill = p["fill"] as? String,
                    layout = if (edge) OuroPageLayout.Edge else OuroPageLayout.Inset,
                    onRefresh = if (p["refreshable"] == true) ({}) else null,
                    refreshing = p["refreshing"] == true,
                    refreshLabel = p["refreshLabel"] as? String ?: "Refresh",
                    hideTitle = bare,
                    footer = if (below.isEmpty()) null else ({ for (name in below) if (role(name) == "button") OuroButton(name, onPress = {}) else BasicText(name) }),
                ) {
                    when {
                        id == "button-keeps-its-width" -> OuroButton(words, onPress = {})
                        edge -> for (name in words.split(", ")) OuroItem(name, Modifier.testTag("row"))
                        below.isNotEmpty() -> for (name in words.split(", ")) when (role(name)) {
                            "button" -> OuroButton(name, onPress = {})
                            "heading" -> BasicText(name, Modifier.semantics { heading() })
                            else -> BasicText(name)
                        }
                        else -> BasicText(words)
                    }
                }
            }
        }
        rule.waitForIdle()
        val page = rule.onNodeWithTag("page").fetchSemanticsNode()
        assertEquals((c["agent"] as Map<*, *>)["name"], page.config[SemanticsProperties.PaneTitle])
        // The only heading: with hideTitle that is the page's own.
        val heading = rule.onNode(isHeading()).fetchSemanticsNode()
        assertEquals(agent.single { it["role"] == "heading" }["name"], heading.config[SemanticsProperties.Text].single().text)
        if (!bare) assertEquals("the title is in the middle", page.boundsInRoot.center.x, heading.boundsInRoot.center.x, 1f)
        if (below.isNotEmpty()) {
            assertEquals(agent.filter { it["role"] == "button" }.map { it["name"] }, rule.onAllNodes(isFocusable()).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text })
            for (child in agent) rule.onNodeWithText(child["name"] as String).assertExists()
            var bottom = page.boundsInRoot.bottom
            for (name in below.asReversed()) {
                val part = rule.onNodeWithText(name).fetchSemanticsNode().boundsInRoot
                assertEquals("$name is at the bottom", bottom - 8 * 2f, part.bottom, 1f)
                assertEquals("$name is as wide as the margins allow", page.boundsInRoot.width - 32 * 2f, part.width, 1f)
                bottom = part.top
            }
            return
        }
        val refresh = agent.filter { it["role"] == "button" && it["name"] != words }.map { it["name"] }
        assertEquals(refresh, heading.config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label })
        for (status in agent.filter { it["role"] == "status" }) {
            assertEquals(LiveRegionMode.Polite, rule.onNodeWithText(status["name"] as String).fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        }
        for (text in agent.filter { it["role"] == "text" }) rule.onNodeWithText(text["name"] as String).assertExists()

        val report = page.config[OuroReport]
        val fill = p["fill"] as? String
        assertTrue(report, "bar=${if (fill != null) "#FF" + fill.substring(1).uppercase() else OuroColor.hex(OuroLook.of(OuroTokens.defaultTheme, dark = false).colors.background)}" in report)
        if (fill != null) assertTrue(report, "title=#FFFFFFFF" in report)
        val content = (if (edge) rule.onAllNodesWithTag("row").onFirst() else rule.onNodeWithText(words)).fetchSemanticsNode().boundsInRoot
        val dp = 2f
        if (edge) assertEquals("rows run from side to side", page.boundsInRoot.width, content.width, 1f) else assertEquals("the margin", 16 * dp, content.left, 1f)
        // What can take the focus is the content's own.
        val focusable = rule.onAllNodes(isFocusable()).fetchSemanticsNodes()
        if (id == "button-keeps-its-width") {
            assertTrue("its words' width", content.width < page.boundsInRoot.width / 2)
            assertEquals(1, focusable.size)
            rule.onNode(isFocusable().and(hasText(words))).assertExists()
        } else assertEquals(0, focusable.size)
    }
}
