// Where a list's label, rows and press areas sit, which no agent tree shows.
package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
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
class OuroItemGroupTest {
    @get:Rule
    val rule = createComposeRule()

    private fun show(variant: OuroGroupVariant, rows: OuroItemGroupScope.() -> Unit) = rule.setContent {
        OuroTheme(LIGHT.theme, dark = false, increasedContrast = false, reduceMotion = false) {
            Box(Modifier.width(320.dp).background(Color.White).testTag("list")) { OuroItemGroup("Meals", variant = variant, content = rows) }
        }
    }

    private fun left(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot().left.value

    @Test
    fun a_pressable_row_in_an_outlined_list_is_pressable_up_to_the_border() {
        show(OuroGroupVariant.Outline) {
            item { OuroItem("Miso soup", onPress = {}) }
            item { OuroItem("Mushroom pie") }
            item { BasicText("More") }
        }
        val row = rule.onNode(hasClickAction()).getUnclippedBoundsInRoot()
        assertEquals(0f, row.left.value, 0.5f)
        assertEquals(320f, row.right.value, 0.5f)
        for (words in listOf("Miso soup", "Mushroom pie", "More")) assertEquals(words, 16f, left(words), 0.5f)
    }

    @Test
    fun a_list_with_a_pressable_row_lines_up_its_label_and_every_row() {
        show(OuroGroupVariant.Divided) {
            item { OuroItem("Miso soup", onPress = {}) }
            item { OuroItem("Mushroom pie") }
        }
        for (words in listOf("Miso soup", "Mushroom pie")) assertEquals(words, 12f, left(words), 0.5f)
        // The label is the list's name, so it has no node of its own: find its first dark pixel.
        val pixels = rule.onNodeWithTag("list").captureToImage().toPixelMap()
        val labelBottom = with(rule.density) { 20.dp.roundToPx() }
        val first = (0 until pixels.width).first { x -> (0 until labelBottom).any { y -> pixels[x, y].luminance() < 0.5f } }
        val dp = with(rule.density) { first.toDp().value }
        assertTrue("the label starts at $dp dp", dp in 12f..14.5f)
    }
}
