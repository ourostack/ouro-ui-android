package bot.ouro.ui.hx

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OuroThemeStyleTest {
    @Test
    fun control_radius_is_capped_at_half_the_control_height() {
        val shape = controlShape(9999.dp)
        val outline = shape.createOutline(Size(300f, 100f), LayoutDirection.Ltr, Density(1f)) as Outline.Rounded
        assertEquals(50f, outline.roundRect.topLeftCornerRadius.x, 0f)
        assertEquals(50f, outline.roundRect.topRightCornerRadius.y, 0f)
    }

    @Test
    fun control_radius_keeps_its_value_when_it_fits() {
        val shape = controlShape(12.dp)
        val outline = shape.createOutline(Size(300f, 100f), LayoutDirection.Ltr, Density(1f)) as Outline.Rounded
        assertEquals(12f, outline.roundRect.topLeftCornerRadius.x, 0f)
    }

    @Test
    fun heading_uses_the_first_available_family_or_system_fallback() {
        val lookedUp = mutableListOf<String>()
        assertEquals(
            FontFamily.Serif,
            resolveHeadingFontFamily(listOf("Missing Font", "serif", "system-ui")) {
                lookedUp += it
                0
            },
        )
        assertEquals(listOf("missing_font"), lookedUp)
        assertEquals(FontFamily.SansSerif, resolveHeadingFontFamily(listOf("Missing Font")) { 0 })
        assertNull(resolveHeadingFontFamily(null) { error("No lookup for an absent heading list") })
    }

    @Test
    fun heading_uses_a_matching_app_font_resource() {
        var lookedUp: String? = null
        assertNotNull(resolveHeadingFontFamily(listOf("Fraunces")) {
            lookedUp = it
            1
        })
        assertEquals("fraunces", lookedUp)
    }
}
