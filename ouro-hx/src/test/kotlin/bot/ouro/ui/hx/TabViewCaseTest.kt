package bot.ouro.ui.hx

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroScreenRules
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class TabViewCaseTest(private val setting: Setting) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun settings() = listOf(LIGHT, DARK, TEXT_200).map { arrayOf<Any>(it) }
    }

    @get:Rule val rule = createComposeRule()
    private val catalog = OuroScreenRules.screenCatalog()
    private fun spec(name: String) = ComposedJson.parse(File("../vendor/core/components/$name.spec.json").readText()) as Map<*, *>
    private fun node(id: String, component: String, props: Map<String, Any?>, vararg children: ComposedNode) = ComposedNode(id, component, props, children.toList())

    private fun gallery(wide: Boolean) {
        val c = (spec("tab-view")["cases"] as List<*>).single() as Map<*, *>
        val props = c["props"] as Map<*, *>
        val names = ((c["slots"] as Map<*, *>)["tabs"] as String).split("; ")
        val tree = node("main", "Screen.TabView", mapOf("label" to props["label"], "current" to props["current"]),
            node("drop", "Screen.Tab", mapOf("label" to names[0], "icon" to "target"), node("drop-page", "Screen.Page", mapOf("title" to "Drop"))),
            node("feed", "Screen.Tab", mapOf("label" to names[1], "icon" to "chat"),
                node("toilet", "Screen.Page", mapOf("title" to "The Toilet"), node("share", "Screen.Button", mapOf("label" to "Share")))),
            node("me", "Screen.Tab", mapOf("label" to names[2], "icon" to "person")),
        )
        rule.setContent {
            val density = LocalDensity.current
            OuroTheme(dark = setting.dark, increasedContrast = false) {
                CompositionLocalProvider(LocalDensity provides Density(density.density, setting.fontScale)) {
                    OuroScreen(catalog, tree, onEvent = {}, modifier = Modifier.testTag("tab-gallery"))
                }
            }
        }
        rule.onNodeWithText("The Toilet").assertExists()
        rule.onNodeWithText("Share").assertExists()
        rule.onNodeWithText("Drop").assertExists()
        rule.onNodeWithTag("screen.feed").assertIsSelected()
        rule.onNodeWithTag(if (wide) "screen.navigation.rail" else "screen.navigation.bar").assertExists()
        for (id in listOf("drop", "feed", "me")) {
            val tab = rule.onNodeWithTag("screen.$id").fetchSemanticsNode()
            assertEquals(Role.Tab, tab.config[SemanticsProperties.Role])
            assertTrue("48dp target", tab.boundsInRoot.height >= 48 * rule.density.density)
        }
        rule.onNodeWithTag("tab-gallery").captureRoboImage("src/test/snapshots/tab-view-${if (wide) "wide" else "narrow"}-${setting.id}.png")
    }

    @Test fun three_pages_narrow() = gallery(false)
    @Test @Config(qualifiers = "w840dp-h891dp-xhdpi") fun three_pages_wide() = gallery(true)

    @Test
    fun the_released_tab_cases_name_the_symbol_and_the_empty_tab() {
        val cases = (spec("tab")["cases"] as List<*>).map { it as Map<*, *> }
        val feed = cases.first()
        val pals = cases.last()
        val fp = feed["props"] as Map<*, *>
        val pp = pals["props"] as Map<*, *>
        val tree = node("main", "Screen.TabView", mapOf("label" to "Main", "current" to "feed"),
            node("feed", "Screen.Tab", mapOf("label" to fp["label"], "icon" to fp["icon"]),
                node("page", "Screen.Page", mapOf("title" to ((feed["slots"] as Map<*, *>)["page"])))),
            node("pals", "Screen.Tab", mapOf("label" to pp["label"], "icon" to pp["icon"])),
        )
        rule.setContent { OuroTheme { OuroScreen(catalog, tree, onEvent = {}) } }
        for ((id, case) in listOf("feed" to feed, "pals" to pals)) rule.onNodeWithText((case["agent"] as Map<*, *>)["name"] as String).assertExists()
        rule.onNodeWithTag("screen.feed").assertIsSelected()
        rule.onNodeWithTag("screen.pals-page").assertDoesNotExist()
    }
}
