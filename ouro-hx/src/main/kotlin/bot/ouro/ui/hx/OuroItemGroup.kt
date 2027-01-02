// Core's ItemGroup spec (vendor/core/components/item-group.spec.json), in Compose.
package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import bot.ouro.ui.hx.ouroTextStyle as TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp

/** How an [OuroItemGroup] sets its rows apart: Divided draws a line between rows, Plain none, Outline puts the whole list in one bordered box. */
enum class OuroGroupVariant { Divided, Plain, Outline }

/** The rows of an [OuroItemGroup], added with [item] or [items]. */
class OuroItemGroupScope internal constructor() {
    internal val rows = mutableListOf<@Composable () -> Unit>()

    /** Adds one row, usually an [OuroItem]. */
    fun item(content: @Composable () -> Unit) {
        rows += content
    }

    /** Adds [count] rows, each drawn by [content] with its index. */
    fun items(count: Int, content: @Composable (Int) -> Unit) {
        for (i in 0 until count) rows += { content(i) }
    }
}

/**
 * What a list and the [OuroItem]s in it tell each other, so everything in the list lines up. Items count themselves in
 * an effect and the insets are read during layout, so the first frame is already right.
 */
internal class OuroRowPlace(val outlined: Boolean, val pressable: MutableIntState, val items: MutableIntState = mutableIntStateOf(0)) {

    /** How many have a colour of the app's own, which needs no line beside it. */
    val filled = mutableIntStateOf(0)

    /** The same place for an item inside this row's own, whose colour isn't beside the list's lines. */
    fun inner() = OuroRowPlace(outlined, pressable, items)
}

internal val LocalOuroRowPlace = compositionLocalOf<OuroRowPlace?> { null }

/** Room between a pressable row's words and the edge of the fill a press draws. */
internal val OuroPressInset = 12.dp

/** Horizontal padding that reads [inset] during layout. */
internal fun Modifier.insetInLayout(inset: () -> Dp) = layout { measurable, constraints ->
    val x = inset().roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = -2 * x))
    layout(constraints.constrainWidth(placeable.width + 2 * x), placeable.height) { placeable.placeRelative(x, 0) }
}

/** Room under this that reads [room] during layout. */
private fun Modifier.roomUnder(room: () -> Dp) = layout { measurable, constraints ->
    val y = room().roundToPx()
    val placeable = measurable.measure(constraints.offset(vertical = -y))
    layout(placeable.width, constraints.constrainHeight(placeable.height + y)) { placeable.placeRelative(0, 0) }
}

/**
 * A labelled list of [OuroItem]s, with a line between the rows ([variant] Divided), none (Plain) or one border around
 * the whole list (Outline). A row with a `fill` has no line above or below it. [label] shows above the list and names it for TalkBack; the list is a collection that
 * knows how many rows it holds, and each row is a collection item. With [ordered] each row also says its place
 * ("2 of 5"). With no rows and an [empty] message, the message takes the list's place. Add rows in [content]:
 * `OuroItemGroup("Recipes") { item { OuroItem("Lemon orzo") } }`.
 */
@Composable
fun OuroItemGroup(
    label: String? = null,
    modifier: Modifier = Modifier,
    variant: OuroGroupVariant = OuroGroupVariant.Divided,
    ordered: Boolean = false,
    empty: String? = null,
    content: OuroItemGroupScope.() -> Unit,
) {
    if (label != null) OuroNamed("OuroItemGroup", label)
    val look = Ouro.look
    val c = look.colors
    val behind = Ouro.surface
    val labelColor = OuroColor.readable(c.foreground, behind, look.textContrast)
    val emptyColor = OuroColor.readable(c.mutedForeground, behind, look.textContrast)
    val rows = OuroItemGroupScope().apply(content).rows
    if (rows.isEmpty() && empty != null) {
        BasicText(
            empty,
            modifier.fillMaxWidth().padding(24.dp).semantics {
                ouroReport = report(
                    "kind" to "item-group",
                    "empty" to true,
                    "text" to OuroColor.hex(emptyColor),
                    "behind" to OuroColor.hex(behind),
                )
            },
            style = TextStyle(color = emptyColor, fontSize = 14.sp, lineHeight = 20.sp),
        )
        return
    }
    val outlined = variant == OuroGroupVariant.Outline
    val pressable = remember { mutableIntStateOf(0) }
    val shape = RoundedCornerShape(12.dp)
    val line = c.border
    Column(
        modifier.fillMaxWidth().semantics {
            if (label != null) contentDescription = label
            collectionInfo = CollectionInfo(rowCount = rows.size, columnCount = 1)
            ouroReport = report(
                "kind" to "item-group",
                "empty" to false,
                "ordered" to ordered,
                "labelled" to (label != null),
                "behind" to OuroColor.hex(behind),
            ) + (if (label != null) ";label=${OuroColor.hex(labelColor)}" else "")
        },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (label != null) {
            BasicText(
                label,
                Modifier.insetInLayout { if (!outlined && pressable.intValue > 0) OuroPressInset else 0.dp }.clearAndSetSemantics {},
                style = TextStyle(color = labelColor, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
            )
        }
        Column(
            Modifier.fillMaxWidth().then(if (outlined) Modifier.clip(shape).border(1.dp, line, shape) else Modifier),
        ) {
            val places = List(rows.size) { index -> key(index) { remember(outlined) { OuroRowPlace(outlined, pressable) } } }
            rows.forEachIndexed { index, row ->
                val place = places[index]
                Box(
                    Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {
                            collectionItemInfo = CollectionItemInfo(rowIndex = index, rowSpan = 1, columnIndex = 0, columnSpan = 1)
                            if (ordered) stateDescription = "${index + 1} of ${rows.size}"
                        }
                        .then(
                            if (variant == OuroGroupVariant.Divided && index < rows.lastIndex) {
                                // The line has its own room under the row, so no row's fill covers it.
                                val next = places[index + 1]
                                val lined = { place.filled.intValue == 0 && next.filled.intValue == 0 }
                                Modifier.drawBehind {
                                    val thick = 1.dp.toPx()
                                    if (lined()) drawRect(line, Offset(0f, size.height - thick), Size(size.width, thick))
                                }.roomUnder { if (lined()) 1.dp else 0.dp }
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    // An item insets itself, so its fill and its press area reach the border.
                    Box(Modifier.insetInLayout { if (outlined && place.items.intValue == 0) 16.dp else 0.dp }) {
                        CompositionLocalProvider(LocalOuroRowPlace provides place) { row() }
                    }
                }
            }
        }
    }
}
