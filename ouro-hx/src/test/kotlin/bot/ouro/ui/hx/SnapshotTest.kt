// Pictures of each component in light, dark, increased contrast and at 200% text, kept in src/test/snapshots. CI
// verifies them on every pull request (verifyRoborazziDebug); after a deliberate change, record them again
// (recordRoborazziDebug) and commit the new pictures with the change.
package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroScreenRules
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h6000dp-xxhdpi")
class SnapshotTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun components_in_light_dark_increased_contrast_and_large_text() {
        var setting by mutableStateOf(LIGHT)
        var kind by mutableStateOf("button")
        val wrong = mutableListOf<Throwable>()
        rule.setContent { Gallery(setting, only = kind) }
        // One component at a time: all of them at 200% run past the window, and what is past it can't be pictured.
        for (k in listOf("button", "badge", "card", "page-header", "item", "item-fill", "checkbox", "text-field", "select", "switch", "field", "separator", "description-list", "tabs", "tab-bar", "sidebar", "item-group", "swipe-actions", "reorderable", "conversation-list", "ring", "picture")) for (s in listOf(LIGHT, DARK, CONTRAST, CONTRAST_DARK, TEXT_200)) {
            kind = k
            setting = s
            rule.waitForIdle()
            // Every picture is taken before any fails, so one run shows all that changed.
            runCatching { rule.onNodeWithTag("gallery-$k").captureRoboImage("src/test/snapshots/$k-${s.id}.png") }.onFailure { wrong += it }
        }
        failWith(wrong)
    }

    private fun failWith(wrong: List<Throwable>) {
        wrong.firstOrNull()?.let { first -> throw first.apply { wrong.drop(1).forEach(::addSuppressed) } }
    }

    @Test
    @Config(qualifiers = "w840dp-h400dp-xxhdpi")
    fun a_page_headers_actions_beside_its_title_on_a_tablet() {
        rule.setContent {
            OuroTheme(LIGHT.theme, dark = false, increasedContrast = false) {
                Box(Modifier.testTag("wide").background(Ouro.look.colors.background).padding(16.dp)) {
                    OuroPageHeader("Cookbooks", description = "Every recipe you have saved.", size = OuroPageHeaderSize.Lg, divider = true, actions = { OuroButton("New cookbook", onPress = {}) })
                }
            }
        }
        rule.onNodeWithTag("wide").captureRoboImage("src/test/snapshots/page-header-wide.png")
    }

    @Test
    fun chat_components_in_light_dark_increased_contrast_and_large_text() {
        var setting by mutableStateOf(LIGHT)
        var kind by mutableStateOf("message")
        rule.setContent { Gallery(setting, only = kind) }
        for (k in listOf("message", "reaction-bar", "message-list", "composer", "table")) for (s in listOf(LIGHT, DARK, CONTRAST, CONTRAST_DARK, TEXT_200)) {
            kind = k
            setting = s
            rule.waitForIdle()
            rule.onNodeWithTag("gallery-$k").captureRoboImage("src/test/snapshots/$k-${s.id}.png")
        }
    }

    @Test
    fun overlays_in_light_dark_increased_contrast_and_large_text() {
        var setting by mutableStateOf(LIGHT)
        var kind by mutableStateOf("dialog")
        rule.setContent { Gallery(setting, only = kind) }
        for (k in listOf("dialog", "sheet", "confirm-dialog")) for (s in listOf(LIGHT, DARK, CONTRAST, CONTRAST_DARK, TEXT_200)) {
            kind = k
            setting = s
            rule.waitForIdle()
            rule.onNodeWithTag("gallery-$k").captureRoboImage("src/test/snapshots/$k-${s.id}.png")
        }
    }

    @Test
    fun a_composed_surface_in_light_dark_increased_contrast_and_large_text() {
        var setting by mutableStateOf(LIGHT)
        rule.setContent { ComposedGallery(setting) }
        for (s in listOf(LIGHT, DARK, CONTRAST, CONTRAST_DARK, TEXT_200)) {
            setting = s
            rule.waitForIdle()
            rule.onNodeWithTag("composed-gallery").captureRoboImage("src/test/snapshots/composed-${s.id}.png")
        }
    }

    @Test
    fun app_screen_in_light_dark_contrast_and_large_text() {
        var setting by mutableStateOf(LIGHT)
        val wrong = mutableListOf<Throwable>()
        rule.setContent { Gallery(setting, only = "screen", long = setting.fontScale >= 2f) }
        for (s in listOf(LIGHT, DARK, CONTRAST, CONTRAST_DARK, TEXT_200)) {
            setting = s
            rule.waitForIdle()
            runCatching { rule.onNodeWithTag("gallery-screen").captureRoboImage("src/test/snapshots/screen-${s.id}.png") }.onFailure { wrong += it }
        }
        failWith(wrong)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun a_question_over_a_page_at_rest_and_busy() = questionOverAPage(LIGHT, DARK)

    /** A window of its own takes its text size from the device, not from the page under it, so the device is set here. */
    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi", fontScale = 2f)
    fun a_question_over_a_page_in_the_largest_text() = questionOverAPage(TEXT_200)

    private fun questionOverAPage(vararg settings: Setting) {
        var setting by mutableStateOf(settings.first())
        var busy by mutableStateOf(false)
        val catalog = OuroScreenRules.screenCatalog()
        val rows = listOf("Lemon orzo", "Tomato soup", "Plum cake").map { ComposedNode(it, "Screen.Item", mapOf("title" to it, "description" to "Saved last week"), emptyList()) }
        val wrong = mutableListOf<Throwable>()
        rule.setContent {
            OuroTheme(setting.theme, dark = setting.dark, increasedContrast = setting.increasedContrast, reduceMotion = true) {
                val question = ComposedNode("sure", "Screen.ConfirmDialog", mapOf("title" to "Delete recipe?", "description" to "This can't be undone.", "confirmLabel" to "Delete", "tone" to "destructive", "busy" to busy), emptyList())
                OuroScreen(catalog, ComposedNode("recipes", "Screen.Page", mapOf("title" to "Recipes"), rows + question), onEvent = {})
            }
        }
        for ((name, now) in listOf("screen-confirm-dialog" to false, "screen-confirm-dialog-busy" to true)) for (s in settings) {
            busy = now
            setting = s
            rule.waitForIdle()
            runCatching { captureScreenRoboImage("src/test/snapshots/$name-${s.id}.png") }.onFailure { wrong += it }
        }
        failWith(wrong)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun a_page_with_and_without_a_colour_of_its_own() {
        var setting by mutableStateOf(LIGHT)
        var fill by mutableStateOf<String?>(null)
        val wrong = mutableListOf<Throwable>()
        rule.setContent { Box(Modifier.testTag("page-gallery")) { PageGallery(setting, fill) } }
        for ((name, color) in listOf("page" to null, "page-fill" to "#6b3f1d")) for (s in listOf(LIGHT, DARK, CONTRAST, CONTRAST_DARK, TEXT_200, NO_ANIMATIONS)) {
            fill = color
            setting = s
            rule.waitForIdle()
            runCatching { rule.onNodeWithTag("page-gallery").captureRoboImage("src/test/snapshots/$name-${s.id}.png") }.onFailure { wrong += it }
        }
        failWith(wrong)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun a_page_with_a_footer_and_one_without_a_bar() {
        var setting by mutableStateOf(LIGHT)
        var bare by mutableStateOf(false)
        val wrong = mutableListOf<Throwable>()
        rule.setContent { Box(Modifier.testTag("page-gallery")) { PageFooterGallery(setting, bare) } }
        for ((name, without) in listOf("page-footer" to false, "page-no-bar" to true)) for (s in listOf(LIGHT, DARK, CONTRAST, CONTRAST_DARK, TEXT_200)) {
            bare = without
            setting = s
            rule.waitForIdle()
            runCatching { rule.onNodeWithTag("page-gallery").captureRoboImage("src/test/snapshots/$name-${s.id}.png") }.onFailure { wrong += it }
        }
        failWith(wrong)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun a_page_that_opens_with_everything_in_the_middle() {
        var setting by mutableStateOf(LIGHT)
        var rtl by mutableStateOf(false)
        val wrong = mutableListOf<Throwable>()
        rule.setContent { Box(Modifier.testTag("page-gallery")) { PageCenteredGallery(setting, rtl) } }
        for ((name, s) in listOf(LIGHT, DARK, CONTRAST, CONTRAST_DARK, TEXT_200).map { it.id to it } + ("rtl" to LIGHT)) {
            rtl = name == "rtl"
            setting = s
            rule.waitForIdle()
            runCatching { rule.onNodeWithTag("page-gallery").captureRoboImage("src/test/snapshots/page-centered-$name.png") }.onFailure { wrong += it }
        }
        failWith(wrong)
    }

    @Test
    fun an_app_screens_fields_in_light_dark_contrast_and_large_text() {
        var setting by mutableStateOf(LIGHT)
        val wrong = mutableListOf<Throwable>()
        rule.setContent { Gallery(setting, only = "screen-text-field", long = setting.fontScale >= 2f) }
        for (s in listOf(LIGHT, DARK, CONTRAST, CONTRAST_DARK, TEXT_200)) {
            setting = s
            rule.waitForIdle()
            runCatching { rule.onNodeWithTag("gallery-screen-text-field").captureRoboImage("src/test/snapshots/screen-text-field-${s.id}.png") }.onFailure { wrong += it }
        }
        failWith(wrong)
    }

    @Test
    fun every_theme() {
        var setting by mutableStateOf(LIGHT)
        val wrong = mutableListOf<Throwable>()
        rule.setContent { Gallery(setting, overlays = false) }
        for (theme in bot.ouro.ui.hx.tokens.OuroThemeName.entries) for (dark in listOf(false, true)) {
            setting = Setting("${theme.id}-${if (dark) "dark" else "light"}", theme = theme, dark = dark)
            rule.waitForIdle()
            runCatching { rule.onNodeWithTag("gallery").captureRoboImage("src/test/snapshots/theme-${setting.id}.png") }.onFailure { wrong += it }
        }
        failWith(wrong)
    }
}
