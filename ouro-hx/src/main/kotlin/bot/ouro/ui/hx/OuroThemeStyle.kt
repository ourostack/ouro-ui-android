package bot.ouro.ui.hx

import android.graphics.Typeface
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import kotlin.math.min
import java.util.Locale

private data class CappedCornerSize(private val radius: Dp) : CornerSize {
    override fun toPx(shapeSize: Size, density: Density): Float {
        val requested = with(density) { radius.toPx() }.let { if (it.isNaN()) 0f else it }
        return min(requested, shapeSize.height / 2f).coerceAtLeast(0f)
    }
}

internal fun controlShape(radius: Dp) = RoundedCornerShape(CappedCornerSize(radius))

internal fun resolveHeadingFontFamily(
    families: List<String>?,
    fontResourceId: (String) -> Int,
): FontFamily? {
    for (family in families.orEmpty()) {
        when (family.lowercase(Locale.ROOT)) {
            "serif", "ui-serif" -> return FontFamily.Serif
            "sans-serif", "ui-sans-serif", "system-ui", "-apple-system", "blinkmacsystemfont" -> return FontFamily.SansSerif
            "monospace", "ui-monospace" -> return FontFamily.Monospace
            "cursive" -> return FontFamily.Cursive
            "ui-rounded" -> return FontFamily(Typeface.create("sans-serif-rounded", Typeface.NORMAL))
            else -> {
                val resourceName = family.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_')
                val id = fontResourceId(resourceName)
                if (id != 0) return FontFamily(Font(id))
            }
        }
    }
    return if (families == null) null else FontFamily.SansSerif
}

@Composable
internal fun currentHeadingFontFamily(): FontFamily? {
    val heading = Ouro.look.heading ?: return null
    val context = LocalContext.current
    return remember(heading, context) {
        resolveHeadingFontFamily(heading) { name ->
            context.resources.getIdentifier(name, "font", context.packageName)
        }
    }
}
