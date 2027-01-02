// How everything on a colour of the app's own is drawn: core's standard/hx/fills.md, in Compose.
package bot.ouro.ui.hx

import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The only two colours on a filled row: what is [around] a part and the [words] on it. [page] is the theme's look, for what opens over the page. */
internal data class OuroOnFill(val around: Color, val words: Color, val page: OuroLook) {
    /** The same two on a surface, such as a badge, which is the words' colour with the fill's drawn on it. */
    fun swap() = OuroOnFill(words, around, page)

    /** The theme's look with these two colours in place of its own, so an app's own part has no other to draw with. */
    val look: OuroLook = page.copy(
        colors = page.colors.copy(
            background = around, foreground = words,
            card = around, cardForeground = words,
            popover = around, popoverForeground = words,
            primary = words, primaryForeground = around,
            secondary = words, secondaryForeground = around,
            muted = around, mutedForeground = words,
            accent = around, accentForeground = words,
            destructive = words, destructiveForeground = around,
            success = words, successForeground = around,
            warning = words, warningForeground = around,
            border = words, input = words, ring = words,
            chart1 = words, chart2 = words, chart3 = words, chart4 = words, chart5 = words,
        ),
    )

    /** A solid or soft part is a surface; an outline or plain one only has words and maybe an edge. Neither changes colour when it is used. */
    fun paint(variant: OuroVariant) = when (variant) {
        OuroVariant.Solid, OuroVariant.Soft -> OuroPaintResult(words, around, words, words, words)
        OuroVariant.Outline -> OuroPaintResult(Color.Unspecified, words, words, Color.Unspecified, Color.Unspecified)
        OuroVariant.Plain -> OuroPaintResult(Color.Unspecified, words, Color.Unspecified, Color.Unspecified, Color.Unspecified)
    }

    companion object {
        /** For a row filled with [colors]. A row in a filled row keeps the theme from outside both. */
        @Composable
        fun of(colors: OuroFillColors): OuroOnFill {
            val page = ouroPageLook()
            return remember(colors, page) { OuroOnFill(OuroFillColors.color(colors.fill), OuroFillColors.color(colors.words), page) }
        }
    }
}

/** The two colours to draw with in a filled row, or null anywhere else. */
internal val LocalOuroOnFill = compositionLocalOf<OuroOnFill?> { null }

/** Has [content] drawn in [on]'s two colours; null changes nothing. One path for both, so a row keeps its state when its fill comes or goes. */
@Composable
internal fun OuroDrawnOn(on: OuroOnFill?, content: @Composable () -> Unit) = CompositionLocalProvider(
    LocalOuroOnFill provides (on ?: LocalOuroOnFill.current),
    LocalOuroLook provides (on?.look ?: LocalOuroLook.current),
    LocalOuroSurface provides (on?.around ?: LocalOuroSurface.current),
    LocalOuroContentColor provides (on?.words ?: LocalOuroContentColor.current),
    content = content,
)

/** The theme's look, in a filled row too. */
@Composable
internal fun ouroPageLook(): OuroLook = LocalOuroOnFill.current?.page ?: Ouro.look

/** Gives what opens over the page from a filled row, such as a menu, the theme's colours again. */
@Composable
internal fun OuroOverPage(content: @Composable () -> Unit) {
    val filled = LocalOuroOnFill.current != null
    CompositionLocalProvider(
        LocalOuroOnFill provides null,
        LocalOuroLook provides ouroPageLook(),
        LocalOuroSurface provides if (filled) null else LocalOuroSurface.current,
        LocalOuroContentColor provides if (filled) Color.Unspecified else LocalOuroContentColor.current,
        content = content,
    )
}

/** What a part of this [tone] and [variant] draws where it is: the theme's colours, or a filled row's two. */
@Composable
internal fun rememberOuroPaint(tone: OuroTone, variant: OuroVariant): OuroPaintResult {
    val look = Ouro.look
    val under = Ouro.surface
    val on = LocalOuroOnFill.current
    return remember(look, tone, variant, under, on) { on?.paint(variant) ?: OuroPaint.resolve(look.colors, tone, variant, look.textContrast, under) }
}

/** What a [OuroSwipeActions] draws its menu button in: the two colours of the filled row in it, which the row sets. */
internal class OuroSwipeRow { var on by mutableStateOf<OuroOnFill?>(null) }

internal val LocalOuroSwipeRow = compositionLocalOf<OuroSwipeRow?> { null }

/**
 * How a control in a filled row shows it is used: under a pointer an edge inside it, in the colour of its words ([ink]);
 * with the keyboard's focus a ring outside it, with a gap, or [inside] it for a row. [corner] is its own, and
 * [CircleCorner] a circle's. It goes before any clip. Outside a filled row it does nothing.
 */
@Composable
internal fun Modifier.usedOnFill(interaction: MutableInteractionSource, ink: Color, corner: Dp, inside: Boolean = false): Modifier {
    // Heard without a fill too: one that comes while the control is in use has to show it.
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val on = LocalOuroOnFill.current ?: return this
    return drawWithContent {
        drawContent()
        if (hovered) ring(ink, corner, 0.dp)
        if (focused) ring(on.words, corner, if (inside) 0.dp else RingGap + RingWidth)
    }
}

/** What a press shows on a control that leaves it to the app's theme. In a filled row it would be a third colour, so there is none. */
@Composable
internal fun ouroIndication(): Indication? = if (LocalOuroOnFill.current == null) LocalIndication.current else null

internal val CircleCorner = Dp.Infinity
internal val RingWidth = 2.dp
private val RingGap = 2.dp

/** A line [RingWidth] thick whose outer side is [out] outside these bounds. */
internal fun DrawScope.ring(color: Color, corner: Dp, out: Dp, left: Float = 0f, right: Float = 0f) {
    val width = RingWidth.toPx()
    val grow = out.toPx() - width / 2
    val round = (minOf(corner.toPx(), size.minDimension / 2) + grow).coerceAtLeast(0f)
    drawRoundRect(
        color, Offset(-left - grow, -grow), Size(size.width + left + right + 2 * grow, size.height + 2 * grow),
        CornerRadius(if (corner == 0.dp) 0f else round), style = Stroke(width),
    )
}
