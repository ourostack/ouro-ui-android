// Core's Item spec (vendor/core/components/item.spec.json), in Compose.
package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.MultiContentMeasurePolicy
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import bot.ouro.ui.hx.ouroTextStyle as TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The media before an Item's words: Icon is a 40 dp muted tile for a symbol or one emoji, hidden from TalkBack, whose words don't grow with the text size; Sm, Md and Lg are 40, 64 and 112 dp pictures. */
enum class OuroMediaSize { Icon, Sm, Md, Lg }

/**
 * A row: [media], a title and a line under it, [content] under those, and [actions] after them, centred on the title and
 * description. At the largest text sizes the content gets the whole row and the actions go under it. With [onPress] the
 * row is one button named by its title and description, at least 48 dp tall. A control in its content or actions is
 * pressed alone, and a tap on anything else presses the row. TalkBack reads plain words in the content together, after the
 * row; words that need a stop of their own take `Modifier.semantics(mergeDescendants = true) {}`.
 *
 * [fill] is a colour of the app's own behind the row, such as `#4eac63`, the same in light and dark. Everything on the row is
 * then drawn in that colour and in black or white, whichever reads better on it, whatever its tone; pictures and emoji keep
 * their colours. A Plain row is filled from side to side, and an Outline one has no border.
 */
@Composable
fun OuroItem(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    variant: OuroFrame = OuroFrame.Plain,
    size: OuroDensity = OuroDensity.Md,
    mediaSize: OuroMediaSize = OuroMediaSize.Sm,
    fill: String? = null,
    media: (@Composable () -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null,
    onPress: (() -> Unit)? = null,
) {
    OuroNamed("OuroItem", title)
    val look = Ouro.look
    val c = look.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val fills = remember(fill, look.increasedContrast) { fill?.let { OuroFillColors.of(it, look.increasedContrast) } }
    val on = fills?.let { OuroOnFill.of(it) }
    // An item with no colour of its own, in a row that has one, is used as a control there is.
    val around = if (on == null) LocalOuroOnFill.current else null
    val pair = on ?: around
    val used = onPress != null && (hovered || pressed)
    val surface = when {
        fills != null -> OuroFillColors.color(if (!used) fills.fill else if (pressed) fills.pressed else fills.hover)
        used -> c.accent
        else -> c.background
    }
    val titleColor = on?.words ?: OuroColor.readable(c.foreground, surface, look.textContrast)
    val descriptionColor = on?.words ?: OuroColor.readable(c.mutedForeground, surface, look.textContrast)
    val place = LocalOuroRowPlace.current
    val pressable = onPress != null
    DisposableEffect(place, pressable) {
        place?.apply { items.intValue++ }
        if (pressable) place?.apply { this.pressable.intValue++ }
        onDispose {
            place?.apply { items.intValue-- }
            if (pressable) place?.apply { this.pressable.intValue-- }
        }
    }
    val filled = on != null
    DisposableEffect(place, filled) {
        if (filled) place?.apply { this.filled.intValue++ }
        onDispose { if (filled) place?.apply { this.filled.intValue-- } }
    }
    val swipe = LocalOuroSwipeRow.current
    DisposableEffect(swipe, on) {
        swipe?.on = on
        onDispose { swipe?.on = null }
    }
    val inOutline = place?.outlined == true
    // On a page whose rows run from side to side, a plain row's colour reaches the window's edges, and its words don't.
    val sides = if (variant == OuroFrame.Plain && !inOutline) LocalPageColumn.current?.sides else null
    val corner = if (inOutline || (filled && variant == OuroFrame.Plain)) 0.dp else look.radius / 2
    val shape = if (corner == 0.dp) RectangleShape else RoundedCornerShape(corner)
    val y = if (size == OuroDensity.Sm) 8.dp else 12.dp
    val x = {
        when {
            filled || variant == OuroFrame.Outline || inOutline || sides != null -> 16.dp
            pressable || (place != null && place.pressable.intValue > 0) -> OuroPressInset
            else -> 0.dp
        }
    }
    val large = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
    val reported = report(
        "kind" to "item",
        "pressable" to (onPress != null),
        "title" to OuroColor.hex(titleColor),
        "description" to OuroColor.hex(descriptionColor),
        "surface" to OuroColor.hex(surface),
    )
    val frame = if (sides != null) Modifier.drawBehind {
        val left = sides.getLeft(this, layoutDirection).toFloat()
        drawRect(surface, Offset(-left, 0f), Size(this.size.width + left + sides.getRight(this, layoutDirection), this.size.height))
    } else Modifier
        .clip(shape)
        .background(if (around == null) surface else Color.Transparent, shape)
        .then(if (variant == OuroFrame.Outline && !inOutline && !filled) Modifier.border(1.dp, c.border, shape) else Modifier)
    val usedAround = Modifier.usedOnFill(interaction, pair?.words ?: titleColor, corner, inside = true)
    val focusRing = if (on != null && focused) Modifier.drawBehind {
        ring(on.words, corner, 0.dp, sides?.getLeft(this, layoutDirection)?.toFloat() ?: 0f, sides?.getRight(this, layoutDirection)?.toFloat() ?: 0f)
    } else if (around != null) usedAround else Modifier
    val press = if (onPress != null) {
        Modifier.heightIn(min = OuroMinTarget).pressable(interaction, onPress = onPress).semantics { isTraversalGroup = true; ouroReport = reported }
    } else {
        Modifier.semantics(mergeDescendants = true) { isTraversalGroup = true; ouroReport = reported }
    }
    val inner = remember(place) { place?.inner() }
    CompositionLocalProvider(LocalOuroRowPlace provides inner) {
        OuroItemLayout(
            modifier.then(frame).then(focusRing).then(press).insetInLayout(x).padding(vertical = y),
            stacked = large,
            // Beside more than a title, the media starts where the words do.
            mediaDrop = if (description == null && content == null) null else if (mediaSize == OuroMediaSize.Icon || mediaSize == OuroMediaSize.Sm) 3.dp else 0.dp,
            media = {
                if (media != null) OuroDrawnOn(if (mediaSize == OuroMediaSize.Icon) pair?.swap() else on) {
                    if (mediaSize == OuroMediaSize.Icon) {
                        Box(Modifier.size(40.dp).background(pair?.words ?: c.muted, RoundedCornerShape(8.dp)).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                            val density = LocalDensity.current
                            CompositionLocalProvider(
                                LocalOuroContentColor provides (pair?.around ?: OuroColor.readable(c.mutedForeground, c.muted, 3.0)),
                                LocalDensity provides Density(density.density, 1f),
                                LocalOuroTextDensity provides density,
                            ) { media() }
                        }
                    } else {
                        val side = when (mediaSize) {
                            OuroMediaSize.Md -> 64.dp
                            OuroMediaSize.Lg -> 112.dp
                            else -> 40.dp
                        }
                        val place = remember { OuroMediaPlace() }
                        Box(Modifier.size(side).graphicsLayer { clip = !place.whole; this.shape = RoundedCornerShape(8.dp) }) {
                            CompositionLocalProvider(LocalOuroMediaPlace provides place) { media() }
                        }
                    }
                }
            },
            words = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BasicText(title, style = TextStyle(color = titleColor, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium))
                    if (description != null) BasicText(description, style = TextStyle(color = descriptionColor, fontSize = 14.sp, lineHeight = 20.sp))
                }
            },
            content = {
                if (content != null) OuroDrawnOn(on) {
                    CompositionLocalProvider(LocalOuroContentColor provides titleColor, LocalPageColumn provides null, LocalOuroSwipeRow provides null) {
                        Column(Modifier.ownNode(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
                    }
                }
            },
            actions = {
                if (actions != null) OuroDrawnOn(on) {
                    if (large) Column(Modifier.ownNode(2f), verticalArrangement = Arrangement.spacedBy(12.dp)) { actions() }
                    else Row(Modifier.ownNode(2f), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { actions() }
                }
            },
        )
    }
}

/** Keeps words here out of the row's own node, and says where TalkBack reads them, which would otherwise go by height. */
private fun Modifier.ownNode(index: Float) = semantics(mergeDescendants = true) { isTraversalGroup = true; traversalIndex = index }

/**
 * A row's four places. The actions keep their width and the words get the rest. The words and the actions are centred on
 * one line, and the content starts under both. A null [mediaDrop] centres the media on that line; otherwise the media is that
 * far under the top of the words. When [stacked], the content and then the actions go under everything, at the row's edge.
 */
@Composable
private fun OuroItemLayout(
    modifier: Modifier,
    stacked: Boolean,
    mediaDrop: Dp?,
    media: @Composable () -> Unit,
    words: @Composable () -> Unit,
    content: @Composable () -> Unit,
    actions: @Composable () -> Unit,
) = Layout(listOf(media, words, content, actions), modifier, remember(stacked, mediaDrop) { OuroItemPlaces(stacked, mediaDrop) })

private class OuroItemPlaces(private val stacked: Boolean, private val mediaDrop: Dp?) : MultiContentMeasurePolicy {
    override fun MeasureScope.measure(measurables: List<List<Measurable>>, constraints: Constraints): MeasureResult {
        fun part(place: Int, width: Int, filling: Boolean = false) =
            measurables[place].firstOrNull()?.measure(Constraints(minWidth = if (filling && width != Constraints.Infinity) width else 0, maxWidth = width))
        val whole = constraints.maxWidth
        val picture = part(MEDIA, whole)
        val controls = part(ACTIONS, if (stacked) whole else beside(whole, picture?.width))
        val column = column(whole, picture?.width, controls?.width)
        val text = part(WORDS, column, filling = true)!!
        val more = part(CONTENT, if (stacked) whole else column)

        val start = start(picture?.width)
        val tops = tops(picture?.height, text.height, more?.height, controls?.height)
        val height = tops.needed.coerceIn(constraints.minHeight, constraints.maxHeight)
        val width = if (whole != Constraints.Infinity) whole else maxOf(start + text.width + if (stacked || controls == null) 0 else gap + controls.width, start + (more?.width ?: 0), controls?.width ?: 0)
        return layout(width, height) {
            val top = (height - tops.needed) / 2
            picture?.placeRelative(0, top + tops.picture)
            text.placeRelative(start, top + tops.text)
            more?.placeRelative(if (stacked) 0 else start, top + tops.more)
            controls?.placeRelative(if (stacked) 0 else width - controls.width, top + tops.controls)
        }
    }

    // Compose's own answer gives every part the whole width here, which leaves the words none.
    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<List<IntrinsicMeasurable>>, width: Int) = height(measurables, width) { minIntrinsicHeight(it) }
    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<List<IntrinsicMeasurable>>, width: Int) = height(measurables, width) { maxIntrinsicHeight(it) }

    private fun Density.height(measurables: List<List<IntrinsicMeasurable>>, whole: Int, tall: IntrinsicMeasurable.(Int) -> Int): Int {
        val parts = measurables.map { it.firstOrNull() }
        fun wide(place: Int, most: Int) = parts[place]?.maxIntrinsicWidth(Constraints.Infinity)?.coerceAtMost(most)
        val picture = wide(MEDIA, whole)
        val controls = wide(ACTIONS, if (stacked) whole else beside(whole, picture))
        val column = column(whole, picture, controls)
        return tops(
            picture?.let { parts[MEDIA]!!.tall(it) },
            parts[WORDS]!!.tall(column),
            parts[CONTENT]?.tall(if (stacked) whole else column),
            controls?.let { parts[ACTIONS]!!.tall(it) },
        ).needed
    }

    private val Density.gap get() = 16.dp.roundToPx()
    private fun less(width: Int, taken: Int) = if (width == Constraints.Infinity) width else (width - taken).coerceAtLeast(0)
    private fun Density.start(picture: Int?) = if (picture == null) 0 else picture + gap
    private fun Density.beside(whole: Int, picture: Int?) = less(whole, start(picture))
    private fun Density.column(whole: Int, picture: Int?, controls: Int?) = less(beside(whole, picture), if (stacked || controls == null) 0 else controls + gap)

    private class Tops(val picture: Int, val text: Int, val more: Int, val controls: Int, val needed: Int)

    /** Where each part starts and how tall the row is, from the parts' heights. */
    private fun Density.tops(picture: Int?, text: Int, more: Int?, controls: Int?): Tops {
        val line = maxOf(text, if (stacked) 0 else controls ?: 0)
        val textTop = (line - text) / 2
        val pictureTop = if (picture == null) 0 else if (mediaDrop != null) textTop + mediaDrop.roundToPx() else (line - picture) / 2
        // A centred picture taller than the line pushes the line down.
        val down = maxOf(0, -pictureTop)
        val pictureEnd = down + pictureTop + (picture ?: 0)
        val lineEnd = down + line
        val moreTop = (if (stacked) maxOf(lineEnd, pictureEnd) else lineEnd) + 8.dp.roundToPx()
        val used = maxOf(if (more == null) lineEnd else moreTop + more, pictureEnd)
        val controlsTop = if (stacked) used + 12.dp.roundToPx() else down + (line - (controls ?: 0)) / 2
        return Tops(down + pictureTop, down + textTop, moreTop, controlsTop, if (stacked && controls != null) controlsTop + controls else used)
    }

    private companion object {
        const val MEDIA = 0
        const val WORDS = 1
        const val CONTENT = 2
        const val ACTIONS = 3
    }
}
