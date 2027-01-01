// Core's PageHeader spec (vendor/core/components/page-header.spec.json), in Compose.
package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import bot.ouro.ui.hx.ouroTextStyle as TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How large an [OuroPageHeader]'s title is: Md for an app page, Lg for a landing or profile page. */
enum class OuroPageHeaderSize { Md, Lg }

/** The least width a title keeps beside its actions, or half the header where that is less, as on web. */
private val TitleRoom = 176.dp

internal fun Density.titleFitsBesideActions(width: Int, left: Int, minWordsWidth: Int): Boolean =
    left >= minOf(width / 2, TitleRoom.roundToPx()) && left >= minWordsWidth

/**
 * The top of a page or a section: its [title], a heading; [eyebrow], a short line above that says where it sits;
 * [description], a sentence under it; and [content] for more, such as badges. The [actions] are level with the title's
 * first line where they fit, and on a row of their own under it all when they would squeeze the title or break a word of
 * it. [media] is a picture above the title, at the full width. [level] is 1 for a page's title and 2 for a section's, and
 * sets its size: Android's headings have no level for TalkBack to say.
 */
@Composable
fun OuroPageHeader(
    title: String,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    description: String? = null,
    level: Int = 1,
    size: OuroPageHeaderSize = OuroPageHeaderSize.Md,
    divider: Boolean = false,
    media: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
) {
    OuroNamed("OuroPageHeader", title)
    require(level == 1 || level == 2) { "OuroPageHeader's level is $level. Fix: use 1 for a page's title or 2 for a section's." }
    val look = Ouro.look
    val c = look.colors
    val surface = Ouro.surface
    val titleColor = OuroColor.readable(c.foreground, surface, look.textContrast)
    val eyebrowColor = OuroColor.readable(c.primary, surface, look.textContrast)
    val descriptionColor = OuroColor.readable(c.mutedForeground, surface, look.textContrast)
    val (fontSize, lineHeight) = when {
        size == OuroPageHeaderSize.Lg -> 40.sp to 48.sp
        level == 1 -> 30.sp to 36.sp
        else -> 24.sp to 32.sp
    }
    Column(
        modifier.fillMaxWidth().semantics {
            isTraversalGroup = true
            ouroReport = report("kind" to "page-header", "title" to OuroColor.hex(titleColor), "surface" to OuroColor.hex(surface)) +
                (if (eyebrow != null) ";eyebrow=${OuroColor.hex(eyebrowColor)}" else "") +
                (if (description != null) ";description=${OuroColor.hex(descriptionColor)}" else "")
        },
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (media != null) Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(look.radius))) { media() }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (eyebrow != null) BasicText(eyebrow, style = TextStyle(color = eyebrowColor, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium))
            LevelWithTitle(
                firstLine = lineHeight,
                words = {
                    BasicText(title, Modifier.fillMaxWidth().semantics { heading() }, style = TextStyle(color = titleColor, fontSize = fontSize, lineHeight = lineHeight, fontWeight = FontWeight.SemiBold, fontFamily = currentHeadingFontFamily()))
                    if (description != null) BasicText(description, style = TextStyle(color = descriptionColor, fontSize = 16.sp, lineHeight = 24.sp))
                },
                content = content,
                actions = actions,
            )
        }
        if (divider) Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(1.dp).background(c.border))
    }
}

/** [words], the title first, and [content] under them; [actions] level with the title's first line, or under it all. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LevelWithTitle(firstLine: TextUnit, words: @Composable () -> Unit, content: (@Composable () -> Unit)?, actions: (@Composable () -> Unit)?) {
    Layout(
        contents = listOf(
            words,
            { if (content != null) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() } },
            { if (actions != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { actions() } },
        ),
    ) { (wordsIn, contentIn, actionsIn), constraints ->
        val gap = 16.dp.roundToPx()
        val between = 8.dp.roundToPx()
        val acts = actionsIn.singleOrNull()?.measure(Constraints(maxWidth = constraints.maxWidth))
        val taken = if (acts == null) 0 else acts.width + gap
        // In a page that scrolls sideways everything fits, so the content is as wide as it likes.
        val free = if (constraints.hasBoundedWidth) null else contentIn.map { it.measure(Constraints()) }
        val width = if (free == null) constraints.maxWidth else maxOf(wordsIn.maxOf { it.maxIntrinsicWidth(Constraints.Infinity) }, free.maxOfOrNull { it.width } ?: 0) + taken
        val left = width - taken
        // Only the words are asked for their longest word: an app's content may not be able to say its width before it is laid out.
        val beside = acts != null && (free != null || titleFitsBesideActions(width, left, wordsIn.maxOf { it.minIntrinsicWidth(Constraints.Infinity) }))
        val room = Constraints(maxWidth = if (beside) left else width)
        val column = wordsIn.map { it.measure(room) } + (free ?: contentIn.map { it.measure(room) })
        val columnHeight = column.sumOf { it.height } + between * (column.size - 1)
        val line = firstLine.roundToPx()
        val wordsTop = if (beside) maxOf(0, (acts!!.height - line) / 2) else 0
        val actsTop = if (beside) maxOf(0, (line - acts!!.height) / 2) else columnHeight + gap
        layout(width, maxOf(wordsTop + columnHeight, if (acts == null) 0 else actsTop + acts.height)) {
            var y = wordsTop
            for (part in column) {
                part.placeRelative(0, y)
                y += part.height + between
            }
            acts?.placeRelative(if (beside) width - acts.width else 0, actsTop)
        }
    }
}
