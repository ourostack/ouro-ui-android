// Core's Centered (vendor/core/components/centered.spec.json): part of a page with everything in the middle.
package bot.ouro.ui.hx

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The picture, the title and the words that open a welcome page, in the middle. It fills the width, and each thing in
 * [content] that keeps its own width has its middle in the middle. A screen reader finds only what is in it.
 *
 * It moves whole blocks, so give words of yours that can wrap `textAlign = TextAlign.Center`, and
 * `Modifier.widthIn(max = 560.dp)` to keep their lines short enough to read on a wide window. `Screen.Centered` in a tree
 * does both for its own headings and texts.
 */
@Composable
fun OuroCentered(modifier: Modifier = Modifier, gap: Dp = 16.dp, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(gap), Alignment.CenterHorizontally) { content() }
}

/** Keeps the lines of a centred group's own words short enough to read. Large text needs the whole width. */
@Composable
internal fun centeredWords(): Modifier = if (LocalDensity.current.fontScale >= LARGE_TEXT_SCALE) Modifier else Modifier.widthIn(max = 560.dp)
