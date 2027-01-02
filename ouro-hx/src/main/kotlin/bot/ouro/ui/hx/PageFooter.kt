// The footer of core's Page (vendor/core/components/page.spec.json): where pageFooterPlace in src/screen.mts puts it.
package bot.ouro.ui.hx

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Whether a part sits in a page's footer, where the words of a line are in the middle. */
internal val LocalInFooter = staticCompositionLocalOf { false }

/** In pixels: whether the footer stays at the bottom, its height, and the height of what shows between the bar and the keyboard. */
private data class PageFooterSpace(val stays: Boolean = true, val footer: Int = 0, val view: Int = 0)

/**
 * [page], which scrolls with [scroll], and [footer] at the bottom under it, or after all of it when it would leave less than
 * half of the height free. [top] is the height of the bar above both. [page] puts the modifier it is given inside its scrolling.
 *
 * The footer is the same part of the composition in both places, so that a press or the focus in it outlasts the change. While
 * it stays, [page] ends above it, so that what comes into view there is clear of it.
 */
@Composable
internal fun WithPageFooter(
    scroll: ScrollState,
    top: () -> Int,
    move: suspend (by: Float, now: Boolean) -> Unit,
    footer: (@Composable () -> Unit)?,
    page: @Composable (reserve: Modifier) -> Unit,
) {
    var space by remember { mutableStateOf(PageFooterSpace()) }
    val scrolls by remember { derivedStateOf { !space.stays } }
    val scope = rememberCoroutineScope()
    // What the page holds fills what shows at least, and the footer's place is within that.
    val reserve = Modifier.layout { measurable, constraints ->
        val kept = if (space.stays) 0 else space.footer
        val placed = measurable.measure(constraints.copy(minHeight = (constraints.minHeight - kept).coerceAtLeast(0)))
        layout(placed.width, placed.height + kept) { placed.place(0, 0) }
    }
    Layout(
        content = {
            page(reserve)
            if (footer != null) PageFooter(scroll, { space }, scrolls, move, footer)
        },
        // While the footer scrolls it isn't inside what scrolls, so this is where a screen reader finds how to scroll to it.
        modifier = Modifier.clipToBounds().then(
            if (!scrolls) Modifier else Modifier.semantics {
                verticalScrollAxisRange = ScrollAxisRange({ scroll.value.toFloat() }, { scroll.maxValue.toFloat() })
                scrollBy { _, y -> scope.launch { move(y, false) }; true }
            },
        ),
    ) { parts, constraints ->
        val view = constraints.maxHeight
        val below = parts.getOrNull(1)?.measure(Constraints.fixedWidth(constraints.maxWidth))
        val height = below?.height ?: 0
        val now = PageFooterSpace(below == null || 2 * (view - height) >= view + top(), height, view)
        space = now
        val above = parts[0].measure(Constraints.fixed(constraints.maxWidth, if (now.stays) view - height else view))
        layout(constraints.maxWidth, view) {
            above.place(0, 0)
            below?.place(0, footerTop(now, scroll))
        }
    }
}

/** Where the footer is under the bar. At the end of the page it is at the bottom, wherever it belongs. */
private fun footerTop(space: PageFooterSpace, scroll: ScrollState): Int =
    space.view - space.footer + if (space.stays) 0 else scroll.maxValue - scroll.value

@Composable
private fun PageFooter(scroll: ScrollState, space: () -> PageFooterSpace, scrolls: Boolean, move: suspend (by: Float, now: Boolean) -> Unit, footer: @Composable () -> Unit) {
    val line = Ouro.look.colors.border
    val view = remember(scroll) { FooterInView(scroll, space, move) }
    // The footer may go from staying to scrolling while something in it has the focus.
    LaunchedEffect(view) { snapshotFlow(space).collectLatest { view.showFocus() } }
    Box(
        Modifier
            .testTag("page.footer")
            .semantics {
                isTraversalGroup = true
                traversalIndex = 1f
            }
            .drawBehind { if (space().stays && scroll.canScrollForward) drawRect(line, Offset.Zero, Size(size.width, 1.dp.toPx())) }
            .bringIntoViewResponder(view)
            .onPlaced { view.footer = it }
            .onFocusedBoundsChanged { view.focused = it }
            .scrollable(scroll, Orientation.Vertical, enabled = scrolls, reverseDirection = true)
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Layout(
            content = { CompositionLocalProvider(LocalInFooter provides true, LocalPageRows provides null, LocalPageColumn provides null, content = footer) },
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
        ) { parts, constraints ->
            val gap = 8.dp.roundToPx()
            val placed = parts.map { it.measure(Constraints.fixedWidth(constraints.maxWidth)) }
            layout(constraints.maxWidth, constraints.constrainHeight(placed.sumOf { it.height } + gap * (placed.size - 1).coerceAtLeast(0))) {
                var y = 0
                for (part in placed) {
                    part.place(0, y)
                    y += part.height + gap
                }
            }
        }
    }
}

/** Scrolls the page to what comes into view in its footer, which the page's own scrolling doesn't hold. */
private class FooterInView(private val scroll: ScrollState, private val space: () -> PageFooterSpace, private val move: suspend (by: Float, now: Boolean) -> Unit) : BringIntoViewResponder {
    var footer: LayoutCoordinates? = null
    var focused: LayoutCoordinates? = null

    override fun calculateRectForParent(localRect: Rect): Rect = localRect
    override suspend fun bringChildIntoView(localRect: () -> Rect?) = show(localRect())

    suspend fun showFocus() {
        val footer = footer?.takeIf { it.isAttached } ?: return
        show(focused?.takeIf { it.isAttached }?.let { footer.localBoundingBoxOf(it, clipBounds = false) })
    }

    private suspend fun show(rect: Rect?) {
        if (rect == null) return
        val from = footerTop(space(), scroll)
        val above = from + rect.top
        val below = from + rect.bottom - space().view
        // Its top comes first when it is taller than what shows.
        if (above < 0) move(above, false) else if (below > 0) move(minOf(below, above), false)
    }
}
