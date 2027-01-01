// What to draw on a colour of the app's own: core's fillColors (vendor/core/ouro-screen.mts), number for number.
package bot.ouro.ui.hx

import androidx.compose.ui.graphics.Color
import kotlin.math.pow

/** Each as `#rrggbb` in lower case: the colour, or with more contrast a shade of it; its words, black or white; and its shades under a pointer and held down. */
internal data class OuroFillColors(val fill: String, val words: String, val hover: String, val pressed: String) {
    companion object {
        private val HEX = Regex("#[0-9a-fA-F]{6}")

        fun of(fill: String, moreContrast: Boolean = false): OuroFillColors {
            require(HEX.matches(fill)) { "\"$fill\" isn't # and six hex digits, such as #4eac63." }
            val given = listOf(1, 3, 5).map { fill.substring(it, it + 2).toInt(16) }
            // In 64-bit floats, as core does: with 32-bit ones some shades go the other way.
            fun light(rgb: List<Int>): Double {
                val (r, g, b) = rgb.map { val c = it / 255.0; if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4) }
                return 0.2126 * r + 0.7152 * g + 0.0722 * b
            }
            val white = 1.05 / (light(given) + 0.05) >= (light(given) + 0.05) / 0.05
            fun contrast(rgb: List<Int>) = if (white) 1.05 / (light(rgb) + 0.05) else (light(rgb) + 0.05) / 0.05
            fun toward(rgb: List<Int>, end: Int, percent: Int) = rgb.map { (it * (100 - percent) + end * percent + 50) / 100 }
            fun hex(rgb: List<Int>) = "#" + rgb.joinToString("") { it.toString(16).padStart(2, '0') }
            val words = if (white) 255 else 0
            val far = 255 - words
            val least = if (moreContrast) 7.0 else 4.5
            var base = given
            var percent = 1
            while (contrast(base) < least) base = toward(given, far, percent++)
            val end = if (contrast(toward(base, words, 16)) >= least) words else far
            return OuroFillColors(hex(base), if (white) "#ffffff" else "#000000", hex(toward(base, end, 8)), hex(toward(base, end, 16)))
        }

        /** One of these colours, to draw with. */
        fun color(hex: String): Color = Color(0xFF000000 or hex.substring(1).toLong(16))
    }
}
