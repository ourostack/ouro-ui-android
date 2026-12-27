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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How large an [OuroPageHeader]'s title is: Md for an app page, Lg for a landing or profile page. */
enum class OuroPageHeaderSize { Md, Lg }

/** Android's medium window width: below it a page header's actions go under its title, as on web's phones. */
private val BesideFrom = 600.dp

/**
 * The top of a page or a section: its [title], a heading; [eyebrow], a short line above that says where it sits;
 * [description], a sentence under it; and [content] for more, such as badges. The [actions] go beside the title when
 * the header is at least 600 dp wide and no word of it would break, and under it otherwise. [media] is a picture above
 * the title, at the full width. [level] is 1 for a page's title and 2 for a section's, and sets its size: Android's
 * headings have no level for TalkBack to say.
 */
@OptIn(ExperimentalLayoutApi::class)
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
        TitleAndActions(
            words = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (eyebrow != null) BasicText(eyebrow, style = TextStyle(color = eyebrowColor, fontSize = 14.sp, lineHeight = 20.sp, lineHeightStyle = OuroFullLines, fontWeight = FontWeight.Medium))
                    BasicText(title, Modifier.fillMaxWidth().semantics { heading() }, style = TextStyle(color = titleColor, fontSize = fontSize, lineHeight = lineHeight, lineHeightStyle = OuroFullLines, fontWeight = FontWeight.SemiBold))
                    if (description != null) BasicText(description, style = TextStyle(color = descriptionColor, fontSize = 16.sp, lineHeight = 24.sp, lineHeightStyle = OuroFullLines))
                    content?.invoke()
                }
            },
            actions = actions?.let { a ->
                { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { a() } }
            },
        )
        if (divider) Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(1.dp).background(c.border))
    }
}

/** [actions] at the end of [words], along their bottom edge, or under them when the width is a phone's or a word would break. */
@Composable
internal fun TitleAndActions(words: @Composable () -> Unit, actions: (@Composable () -> Unit)?) {
    if (actions == null) return words()
    Layout(contents = listOf(words, actions)) { (wordsIn, actionsIn), constraints ->
        val gap = 16.dp.roundToPx()
        val acts = actionsIn.single().measure(Constraints(maxWidth = constraints.maxWidth))
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else wordsIn.single().maxIntrinsicWidth(Constraints.Infinity) + gap + acts.width
        val left = width - acts.width - gap
        val beside = width >= BesideFrom.roundToPx() && left >= wordsIn.single().minIntrinsicWidth(Constraints.Infinity)
        val text = wordsIn.single().measure(Constraints(maxWidth = if (beside) left else width))
        val height = if (beside) maxOf(text.height, acts.height) else text.height + gap + acts.height
        layout(width, height) {
            text.placeRelative(0, if (beside) height - text.height else 0)
            acts.placeRelative(if (beside) width - acts.width else 0, height - acts.height)
        }
    }
}
