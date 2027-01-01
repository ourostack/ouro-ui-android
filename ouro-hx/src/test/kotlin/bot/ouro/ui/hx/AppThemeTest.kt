package bot.ouro.ui.hx

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import bot.ouro.ui.hx.tokens.OuroThemeName
import bot.ouro.ui.hx.tokens.OuroTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A theme of the app's own, as core's `ouro-look.mts` writes it. */
@RunWith(RobolectricTestRunner::class)
class AppThemeTest {
    @get:Rule
    val rule = createComposeRule()

    private val brown = Color(0xFF71421D)
    private val sand = Color(0xFFD9A272)
    private val theme = OuroTokens.theme(OuroThemeName.Coral).let {
        it.copy(light = it.light.copy(primary = brown), dark = it.dark.copy(primary = sand), radius = 9.dp)
    }

    @Test
    fun components_read_the_apps_own_theme() {
        val seen = mutableListOf<OuroLook>()
        rule.setContent {
            OuroTheme(theme, dark = false, increasedContrast = false, reduceMotion = false) {
                seen += Ouro.look
                OuroTheme(theme, dark = true, increasedContrast = false, reduceMotion = false) { seen += Ouro.look }
            }
        }
        rule.waitForIdle()
        assertEquals(listOf(brown, sand), seen.map { it.colors.primary }.distinct())
        assertEquals(listOf(9.dp), seen.map { it.radius }.distinct())
        assertEquals("what the app didn't change is its theme's", OuroTokens.coral.light.card, seen.first().colors.card)
    }

    @Test
    fun heading_and_control_radius_follow_the_existing_theme_entry_points() {
        val heading = listOf("Fraunces", "system-ui")
        val seen = mutableListOf<OuroLook>()
        rule.setContent {
            OuroTheme(theme, dark = false, increasedContrast = false, reduceMotion = false, controlRadius = 9999.dp, heading = heading) {
                seen += Ouro.look
            }
            OuroTheme(OuroThemeName.Coral, dark = true, increasedContrast = true, reduceMotion = true, controlRadius = 8.dp, heading = heading) {
                seen += Ouro.look
            }
        }
        rule.waitForIdle()
        assertEquals(listOf(9999.dp, 8.dp), seen.map { it.controlRadius })
        assertEquals(listOf(heading), seen.map { it.heading }.distinct())
        assertEquals(listOf(false, true), seen.map { it.dark })
        assertEquals(listOf(false, true), seen.map { it.increasedContrast })
        assertEquals(listOf(false, true), seen.map { it.reduceMotion })
    }

    @Test
    fun content_can_still_be_passed_positionally() {
        val seen = mutableListOf<OuroThemeName>()
        rule.setContent {
            OuroTheme(OuroThemeName.Coral, false, false, false, { seen += Ouro.look.name })
            OuroTheme(theme, false, false, false, { seen += Ouro.look.name })
        }
        rule.waitForIdle()
        assertEquals(listOf(OuroThemeName.Coral, OuroThemeName.Coral), seen)
    }

    @Test
    fun missing_overrides_leave_existing_theme_defaults_unchanged() {
        val look = OuroLook.of(theme, dark = false)
        assertEquals(9.dp, look.radius)
        assertNull(look.controlRadius)
        assertNull(look.heading)
    }

    @Test
    fun increased_contrast_raises_the_apps_own_colours_too() {
        val raised = OuroLook.of(theme, dark = false, increasedContrast = true)
        assertEquals(OuroColor.increasedContrast(theme.light), raised.colors)
    }

    @Test
    fun a_theme_by_name_is_the_same_theme() {
        for (name in OuroThemeName.entries) assertEquals(OuroLook.of(name, dark = true), OuroLook.of(OuroTokens.theme(name), dark = true))
    }
}
