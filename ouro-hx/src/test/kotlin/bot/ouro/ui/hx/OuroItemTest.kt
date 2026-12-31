// Where a row puts its four places, and which of them a press reaches.
package bot.ouro.ui.hx

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroScreenRules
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
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class OuroItemTest {
    @get:Rule
    val rule = createComposeRule()

    private fun show(fontScale: Float = 1f, row: @Composable () -> Unit) = rule.setContent {
        OuroTheme(LIGHT.theme, dark = false, increasedContrast = false, reduceMotion = false) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { Box(Modifier.width(358.dp)) { row() } }
        }
    }

    private fun words(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
    private fun part(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
    private val DpRect.middle get() = (top.value + bottom.value) / 2

    @Composable
    private fun Maya(size: OuroMediaSize = OuroMediaSize.Icon, tag: String = "row") = OuroItem(
        "Maya", Modifier.testTag(tag), description = "6 minutes ago", mediaSize = size, onPress = {},
        media = { Box(Modifier.testTag("media").fillMaxSize()) },
        actions = { OuroButton("React", onPress = {}, Modifier.testTag("react")) },
        content = { OuroBadge("Vegan", Modifier.testTag("vegan")); OuroButton("Like", onPress = {}, Modifier.testTag("like")) },
    )

    @Test
    fun actions_are_level_with_the_words_and_content_is_under_both() {
        show { Maya() }
        assertEquals((words("Maya").top.value + words("6 minutes ago").bottom.value) / 2, part("react").middle, 1f)
        assertEquals(words("Maya").left.value, part("vegan").left.value, 0.5f)
        val line = maxOf(words("6 minutes ago").bottom, part("react").bottom)
        assertEquals(line.value + 8f, part("vegan").top.value, 1f)
        assertEquals(part("vegan").bottom.value + 8f, part("like").top.value, 1f)
        assertEquals(words("Maya").top.value + 3f, part("media").top.value, 1f)
    }

    @Test
    fun a_big_picture_starts_where_the_words_do() {
        show { Maya(OuroMediaSize.Lg) }
        assertEquals(words("Maya").top.value, part("media").top.value, 1f)
    }

    @Test
    fun beside_only_a_title_the_media_is_centred() {
        show { OuroItem("Maya", media = { Box(Modifier.testTag("media").fillMaxSize()) }, mediaSize = OuroMediaSize.Md) }
        assertEquals(words("Maya").middle, part("media").middle, 1f)
    }

    @Test
    fun at_large_text_the_content_gets_the_whole_row_and_the_actions_go_last() {
        show(fontScale = 2f) { Maya() }
        assertTrue(part("vegan").top >= words("6 minutes ago").bottom)
        assertEquals(part("media").left.value, part("vegan").left.value, 0.5f)
        assertTrue(part("react").top >= part("like").bottom)
        assertEquals(part("media").left.value, part("react").left.value, 0.5f)
    }

    @Test
    fun the_row_says_its_title_and_description_and_its_content_says_its_own_words() {
        show { Maya() }
        fun said(node: androidx.compose.ui.test.SemanticsNodeInteraction) = node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertEquals(listOf("Maya", "6 minutes ago"), said(rule.onNodeWithTag("row")))
        assertEquals(listOf("Vegan"), said(rule.onNodeWithText("Vegan")))
    }

    @Test
    fun a_picture_that_says_nothing_is_no_stop_of_its_own() {
        show { OuroItem("Maya", Modifier.testTag("row"), media = { Box(Modifier.fillMaxSize()) }) }
        rule.onNodeWithTag("row").onChildren().assertCountEquals(0)
    }

    @Test
    fun a_row_asked_how_tall_it_would_be_says_how_tall_it_is() {
        show {
            Column {
                Maya(tag = "drawn")
                Box(Modifier.height(IntrinsicSize.Min)) { Maya(tag = "asked") }
            }
        }
        fun tall(tag: String) = part(tag).run { bottom.value - top.value }
        assertEquals(tall("drawn"), tall("asked"), 1f)
    }

    @Test
    fun each_of_a_screens_words_in_a_row_is_read_alone() {
        fun text(id: String, words: String) = ComposedNode(id, "Text", mapOf("text" to words), emptyList())
        val row = ComposedNode("maya", "Screen.Item", mapOf("title" to "Maya"), listOf(text("one", "A quiet one."), text("two", "Before the train.")))
        show { OuroScreen(OuroScreenRules.screenCatalog(), row, onEvent = {}) }
        for (words in listOf("A quiet one.", "Before the train.")) {
            assertEquals(listOf(words), rule.onNodeWithText(words).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text })
        }
    }

    @Test
    fun a_button_of_the_apps_own_in_a_row_is_named_by_the_words_in_it() {
        val chip = ComposedNode("chip", "App.Chip", emptyMap(), listOf(ComposedNode("words", "Text", mapOf("text" to "Vegan"), emptyList())))
        val row = ComposedNode("maya", "Screen.Item", mapOf("title" to "Maya"), listOf(chip))
        val parts: Map<String, ScreenPartRenderer> = mapOf("App.Chip" to { Box(Modifier.testTag("chip").clickable {}) { children() } })
        val shape = mapOf(
            "description" to "A button made of what is in it.",
            "props" to mapOf("children" to mapOf("description" to "What it shows.", "type" to mapOf("kind" to "children"))),
        )
        show { OuroScreen(OuroScreenRules.screenCatalog(mapOf("App.Chip" to shape)), row, parts, onEvent = {}) }
        assertEquals(listOf("Vegan"), rule.onNodeWithTag("chip").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.map { it.text })
    }

    @Test
    fun a_screens_row_a_control_in_it_and_an_action_each_send_one_press_of_their_own() {
        fun button(id: String, label: String) = ComposedNode(id, "Screen.Button", mapOf("label" to label), emptyList())
        val row = ComposedNode(
            "maya", "Screen.Item",
            mapOf("title" to "Maya", "description" to "6 minutes ago", "pressable" to true, "media" to "face", "mediaSize" to "icon", "actions" to listOf("react")),
            listOf(button("react", "React"), ComposedNode("vegan", "Badge", mapOf("text" to "Vegan"), emptyList()), button("like", "Like"), ComposedNode("face", "Text", mapOf("text" to "\uD83D\uDC38"), emptyList())),
        )
        val heard = mutableListOf<String>()
        show { OuroScreen(OuroScreenRules.screenCatalog(), row, onEvent = { heard += "${it.id} ${it.message["event"]}" }) }
        for (words in listOf("Maya", "Like", "React", "Vegan")) {
            rule.onNodeWithText(words, useUnmergedTree = true).performTouchInput { click() }
            rule.waitForIdle()
        }
        assertEquals(listOf("maya press", "like press", "react press", "maya press"), heard)
    }
}
