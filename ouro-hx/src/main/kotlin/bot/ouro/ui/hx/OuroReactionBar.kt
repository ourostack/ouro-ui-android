// Core's ReactionBar spec (vendor/core/components/reaction-bar.spec.json), in Compose.
package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import bot.ouro.ui.hx.ouroTextStyle as TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One reaction on a message: its [key] (what [OuroReactionBar]'s `onReact` carries), [emoji], [name], [count] and whether it is [mine]. */
data class OuroReaction(val key: String, val emoji: String, val name: String, val count: Int, val mine: Boolean = false)

/**
 * The reactions on a message: one pill per reaction with its emoji and count, that a person presses to add theirs or
 * take it back. [onReact] carries the pressed reaction's key and the host adds or removes the person's own; the
 * person's own pill is tinted with the accent. TalkBack reads each pill as "Like, 3" with its on or off state, inside
 * a group named [label]. Each pill is drawn 28 dp tall and has a 48 dp hit area. [disabled] keeps the counts but turns
 * off reacting. [showMore] adds a button named [moreLabel] after the pills, which calls [onMore]. The pills wrap onto
 * more lines when the width runs out. Use [OuroBadge] instead for a count that nobody presses.
 *
 * ```
 * OuroReactionBar(listOf(OuroReaction("like", "👍", "Like", 3, mine = true)), onReact = { toggle(it) })
 * ```
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OuroReactionBar(
    reactions: List<OuroReaction>,
    onReact: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Reactions",
    disabled: Boolean = false,
    moreLabel: String = "Add reaction",
    showMore: Boolean = false,
    onMore: () -> Unit = {},
) {
    OuroNamed("OuroReactionBar", label)
    for (r in reactions) OuroNamed("OuroReactionBar", r.name, "reaction")
    OuroNamed("OuroReactionBar", moreLabel, "moreLabel")
    val look = Ouro.look
    val c = look.colors
    val behind = Ouro.surface
    // In a filled row the person's own pill is a surface, which swaps the row's two colours.
    val on = LocalOuroOnFill.current
    val mineFill = on?.words ?: c.accent
    val line = OuroColor.INCREASED_LINE_CONTRAST
    val edge = OuroColor.push(c.input, behind, line)
    val countColor = OuroColor.readable(c.mutedForeground, behind, look.textContrast)
    val mineText = on?.around ?: OuroColor.readable(c.foreground, c.accent, look.textContrast)
    val shape = RoundedCornerShape(look.radius + 8.dp)
    FlowRow(
        modifier.semantics {
            contentDescription = label
            ouroReport = report(
                "kind" to "reaction-bar",
                "count" to OuroColor.hex(countColor),
                "mineText" to OuroColor.hex(mineText),
                "mineFill" to OuroColor.hex(mineFill),
                "edge" to OuroColor.hex(edge),
                "behind" to OuroColor.hex(behind),
                "spoken" to label,
                "disabled" to disabled,
            )
        },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (r in reactions) {
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val focused by interaction.collectIsFocusedAsState()
            val fill = when {
                on != null -> if (r.mine) mineFill else Color.Transparent
                pressed && r.mine -> lerp(c.accent, c.foreground, 0.12f)
                r.mine -> c.accent
                pressed -> c.muted
                else -> behind
            }
            Box(
                Modifier
                    .sizeIn(minWidth = OuroMinTarget, minHeight = OuroMinTarget)
                    .toggleable(value = r.mine, interactionSource = interaction, indication = null, enabled = !disabled, role = Role.Checkbox) { onReact(r.key) }
                    .semantics(mergeDescendants = true) { contentDescription = "${r.name}, ${r.count}" },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier
                        .heightIn(min = 28.dp)
                        .usedOnFill(interaction, if (r.mine) mineText else countColor, look.radius + 8.dp)
                        .background(fill, shape)
                        .border(if (focused && on == null) 2.dp else 1.dp, if (focused && on == null) OuroColor.push(c.ring, behind, line) else edge, shape)
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(r.emoji, style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp))
                    BasicText(r.count.toString(), style = TextStyle(color = if (r.mine) mineText else countColor, fontSize = 14.sp, lineHeight = 20.sp))
                }
            }
        }
        if (showMore) {
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            Box(
                Modifier
                    .sizeIn(minWidth = OuroMinTarget, minHeight = OuroMinTarget)
                    .clickable(interactionSource = interaction, indication = null, enabled = !disabled, role = Role.Button, onClick = onMore)
                    .semantics(mergeDescendants = true) { contentDescription = moreLabel },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .heightIn(min = 28.dp)
                        .usedOnFill(interaction, countColor, look.radius + 8.dp)
                        .background(if (on == null) behind else Color.Transparent, shape)
                        .border(if (focused && on == null) 2.dp else 1.dp, if (focused && on == null) OuroColor.push(c.ring, behind, line) else edge, shape)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText("+", style = TextStyle(color = countColor, fontSize = 16.sp, lineHeight = 20.sp))
                }
            }
        }
    }
}
