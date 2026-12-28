package bot.ouro.ui.hx

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import java.io.File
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
class OuroLineHeightTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun card_text_takes_its_full_line_height() {
        rule.setContent {
            OuroTheme(LIGHT.theme, dark = false, increasedContrast = false) {
                OuroCard(title = "Title", description = "First line\nSecond line")
            }
        }
        val title = rule.onNodeWithText("Title", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val description = rule.onNodeWithText("First line\nSecond line", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(24f, (title.bottom - title.top).value, 0.5f)
        assertEquals(40f, (description.bottom - description.top).value, 0.5f)
    }

    @Test
    fun component_line_heights_use_the_shared_text_style() {
        val source = File("src/main/kotlin/bot/ouro/ui/hx")
        val files = source.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != "OuroTextStyle.kt" }.toList()
        assertTrue("No source files found", files.isNotEmpty())
        for (file in files) {
            val text = file.readText()
            assertTrue("${file.name} bypasses the shared text style", "androidx.compose.ui.text.TextStyle" !in text)
            if (Regex("""\blineHeight\s*=""").containsMatchIn(text)) {
                assertTrue("${file.name} must use the shared text style", "import bot.ouro.ui.hx.ouroTextStyle as TextStyle" in text)
            }
        }
    }
}
