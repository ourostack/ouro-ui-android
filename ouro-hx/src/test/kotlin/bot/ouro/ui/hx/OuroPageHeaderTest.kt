// Where a page header's actions sit at a phone's width, which no agent tree shows.
package bot.ouro.ui.hx

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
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
class OuroPageHeaderTest {
    @get:Rule
    val rule = createComposeRule()

    /** As wide as a page 390 dp wide leaves it inside its margins. */
    private fun show(header: @Composable () -> Unit) = rule.setContent {
        OuroTheme(LIGHT.theme, dark = false, increasedContrast = false, reduceMotion = false) { Box(Modifier.width(358.dp)) { header() } }
    }

    private fun at(words: String) = rule.onNodeWithText(words).getUnclippedBoundsInRoot()

    /** That [button] is at the header's end, its middle on the middle of the first line of [title], whose lines are 36 dp tall. */
    private fun assertLevel(button: String, title: String) {
        assertEquals(358f, at(button).right.value, 0.5f)
        assertEquals(at(title).top.value + 18f, (at(button).top.value + at(button).bottom.value) / 2, 1f)
        assertTrue("the title runs under the button", at(title).right <= at(button).left)
    }

    @Test
    fun a_lone_button_that_fits_is_level_with_the_title() {
        show { OuroPageHeader("Recipes", actions = { OuroButton("New recipe", onPress = {}) }) }
        assertLevel("New recipe", "Recipes")
    }

    @Test
    fun a_lone_button_is_level_with_the_title_under_an_eyebrow_and_over_a_description() {
        show { OuroPageHeader("Recipes", eyebrow = "Weeknight", description = "Bright, quick and made in one pot.", actions = { OuroButton("Cook", onPress = {}) }) }
        assertLevel("Cook", "Recipes")
        assertTrue(at("Weeknight").bottom <= at("Recipes").top)
        assertTrue(at("Recipes").bottom <= at("Bright, quick and made in one pot.").top)
    }

    @Test
    fun a_lone_button_stays_level_with_the_first_line_of_a_title_that_wraps() {
        val title = "Lemon orzo with peas and a little mint"
        show { OuroPageHeader(title, actions = { OuroButton("Cook", onPress = {}) }) }
        assertTrue("the title doesn't wrap", (at(title).bottom - at(title).top).value > 40f)
        assertLevel("Cook", title)
    }

    @Test
    fun actions_that_would_squeeze_the_title_go_under_it() {
        show { OuroPageHeader("Recipes", actions = { for (words in listOf("Import", "Share", "New")) OuroButton(words, onPress = {}) }) }
        for (words in listOf("Import", "Share", "New")) assertTrue(words, at(words).top >= at("Recipes").bottom)
        assertEquals(0f, at("Import").left.value, 0.5f)
    }

    @Test
    fun a_button_goes_under_a_title_whose_word_it_would_break() {
        show { OuroPageHeader("Internationalisation", actions = { OuroButton("New recipe", onPress = {}) }) }
        assertTrue(at("New recipe").top >= at("Internationalisation").bottom)
        assertEquals(36f, (at("Internationalisation").bottom - at("Internationalisation").top).value, 1f)
    }

    @Test
    fun content_that_cannot_say_its_width_beforehand_is_drawn() {
        show { OuroPageHeader("Recipes", content = { BoxWithConstraints { OuroBadge(if (maxWidth > 0.dp) "3 things" else "") } }, actions = { OuroButton("Cook", onPress = {}) }) }
        assertLevel("Cook", "Recipes")
        assertTrue(at("3 things").top >= at("Recipes").bottom)
    }

    @Test
    fun two_things_an_app_adds_are_stacked() {
        show { OuroPageHeader("Recipes", content = { OuroBadge("3 things"); OuroBadge("Shared") }, actions = { OuroButton("Cook", onPress = {}) }) }
        assertTrue(at("Shared").top >= at("3 things").bottom)
    }

    @Test
    fun a_page_that_scrolls_sideways_squeezes_nothing() {
        show {
            Box(Modifier.horizontalScroll(rememberScrollState())) {
                OuroPageHeader("Hi", content = { BoxWithConstraints { Box(Modifier.width(300.dp)) { BasicText("As wide as it asks", Modifier.fillMaxWidth()) } } }, actions = { OuroButton("New recipe", onPress = {}) })
            }
        }
        assertEquals(300f, (at("As wide as it asks").right - at("As wide as it asks").left).value, 0.5f)
        assertTrue("the button is beside the title", at("New recipe").left.value >= 300f && at("New recipe").top < at("Hi").bottom)
    }
}
