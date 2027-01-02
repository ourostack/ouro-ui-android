// Core's Page spec (vendor/core/components/page.spec.json), in Compose.
package bot.ouro.ui.hx

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.onConsumedWindowInsetsChanged
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Remeasurement
import androidx.compose.ui.layout.RemeasurementModifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import bot.ouro.ui.actions.OuroPressOrigin
import bot.ouro.ui.hx.ouroTextStyle as TextStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** How a page lays out what it holds: Inset puts margins around it and a gap between its children; Edge has neither, for rows that run from side to side. */
enum class OuroPageLayout { Inset, Edge }

/**
 * A whole screen: a bar with [title], and under it [content], which scrolls. It fills the window, runs up behind the
 * status bar and keeps its words clear of it, the keyboard and a cutout, so put it straight in `setContent` with
 * `enableEdgeToEdge()`, with no padding or scrolling around it. Its title is the page's one level 1 heading.
 *
 * [fill] is a colour of the app's own for the bar, as `#` and six hex digits, the same in light and dark. What is on it is
 * drawn black or white, whichever reads better.
 *
 * With [onRefresh] a person can ask for what's new: by pulling the page down, with the action named [refreshLabel] that a
 * screen reader finds on the title, or with Ctrl-R or F5. It is called once until it returns, and [OuroPress.origin], read
 * before it first waits, says how they asked. The spinner turns from then until it has returned and [refreshing] is false.
 * Set [refreshing] when what's new is on its way without them asking. A screen reader hears [refreshingLabel] as it starts.
 *
 * [footer] is for the page's main button and perhaps a short line. They stay at the bottom, above the keyboard when it is up,
 * while [content] scrolls. Each part is as wide as the page's margins allow, up to 560 dp, so centre the words of a line.
 * When they would leave less than half of the page for the rest, they come after it and scroll with it.
 *
 * With [hideTitle] there is no bar, and [title] only names the page for a screen reader. [content] may then have a level 1
 * heading of its own. A page with a [fill] or [onRefresh] has its bar all the same.
 */
@Composable
fun OuroPage(
    title: String,
    modifier: Modifier = Modifier,
    fill: String? = null,
    layout: OuroPageLayout = OuroPageLayout.Inset,
    onRefresh: (suspend () -> Unit)? = null,
    refreshing: Boolean = false,
    refreshLabel: String = "Refresh",
    refreshingLabel: String = "Refreshing",
    hideTitle: Boolean = false,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) = OuroPageDrawing(title, null, modifier, fill, layout, onRefresh, refreshing, refreshLabel, refreshingLabel, hideTitle, footer, null, null, content)

/**
 * [OuroPage], which a screen reader calls [spoken] when that isn't null. Its title takes the focus each time [arrived] is
 * another object than before, and not when it is null. Without a bar the page itself does, named by its title, unless
 * [headed] says that a level 1 heading in [content] with those words takes it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun OuroPageDrawing(
    title: String,
    spoken: String?,
    modifier: Modifier,
    fill: String?,
    layout: OuroPageLayout,
    onRefresh: (suspend () -> Unit)?,
    refreshing: Boolean,
    refreshLabel: String,
    refreshingLabel: String,
    hideTitle: Boolean,
    footer: (@Composable () -> Unit)?,
    arrived: PageArrival?,
    headed: String?,
    content: @Composable () -> Unit,
) {
    OuroNamed("OuroPage", title)
    OuroNamed("OuroPage", refreshLabel, "refreshLabel")
    OuroNamed("OuroPage", refreshingLabel, "refreshingLabel")
    val look = Ouro.look
    val c = look.colors
    val own = remember(fill, look.increasedContrast) { fill?.let { OuroFillColors.of(it, look.increasedContrast) } }
    val bar = own?.let { OuroFillColors.color(it.fill) } ?: c.background
    val words = own?.let { OuroFillColors.color(it.words) } ?: OuroColor.readable(c.foreground, c.background, look.textContrast)
    val spinner = OuroColor.readable(c.primary, c.background, 3.0)
    val inUse = LocalPageInUse.current
    if (own != null && inUse) StatusIcons(dark = own.words == "#000000")

    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val tabTop = LocalTabPageTop.current
    val topAsked = tabTop?.asked ?: 0
    LaunchedEffect(topAsked) {
        if (topAsked > 0 && inUse) {
            if (look.reduceMotion) scroll.scrollTo(0) else scroll.animateScrollTo(0)
        }
    }
    var waiting by remember { mutableStateOf(false) }
    val coming by rememberUpdatedState(refreshing)
    val refresh by rememberUpdatedState(onRefresh)
    val usable by rememberUpdatedState(inUse)
    val busy = waiting || refreshing
    val ask: (OuroPressOrigin) -> Boolean = remember {
        { from ->
            val go = refresh
            if (go == null || waiting || coming || !usable) false
            else {
                waiting = true
                OuroPress.by(from) {
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            go()
                            // The first frame's callbacks come before it draws. The pull's spinner has to be drawn as busy once to know that it is over.
                            repeat(2) { withFrameNanos {} }
                        } finally {
                            waiting = false
                        }
                    }
                }
                true
            }
        }
    }
    val still by rememberUpdatedState(look.reduceMotion)
    val density = LocalDensity.current
    val move: suspend (Float, Boolean) -> Unit = remember(scroll) { { by, now -> if (now || still) scroll.scrollBy(by) else scroll.animateScrollBy(by) } }
    val keys = remember(scroll, density) { PageKeys(scroll, density, { refresh != null }, ask) { by, now -> scope.launch { move(by, now) } } }
    if (inUse) PageKeyboard(keys)
    KeyboardShortensPage()
    LaunchedEffect(inUse) { if (!inUse) scroll.stopScroll(MutatePriority.PreventUserInput) }

    val name = spoken ?: title
    val naming = remember(arrived) { PageNaming(name, arrived == null) }
    if (name != naming.first || headed != null && headed != name) naming.asPane = true
    // Read here, since Compose keeps the semantics it has when nothing that they capture changes.
    val asPane = naming.asPane

    val bare = hideTitle && own == null && onRefresh == null
    var top by remember { mutableIntStateOf(0) }
    Column(
        modifier.fillMaxSize().background(c.background).semantics {
            if (asPane) paneTitle = name
            isTraversalGroup = true
            ouroReport = report(
                "kind" to "page", "title" to OuroColor.hex(words), "bar" to OuroColor.hex(bar), "page" to OuroColor.hex(c.background), "spinner" to OuroColor.hex(spinner),
            )
        },
    ) {
        // Without a title this is only the space behind the clock, which the page doesn't scroll into.
        Box(
            Modifier
                .onSizeChanged { top = it.height }
                .fillMaxWidth()
                .background(bar)
                .then(if (own == null && !bare) Modifier.drawBehind { drawRect(c.border, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) } else Modifier)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .then(if (bare) Modifier else Modifier.heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (!bare) BasicText(
                title,
                Modifier.testTag("page.title").focusOnArrival(arrived).semantics {
                    heading()
                    if (spoken != null) contentDescription = spoken
                    if (onRefresh != null) customActions = listOf(CustomAccessibilityAction(refreshLabel) { ask(OuroPressOrigin.AssistiveTechnology) })
                },
                style = TextStyle(color = words, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
            )
        }
        val pull = rememberPullToRefreshState()
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                // The keyboard makes the page shorter, so that the field being typed in scrolls into what is left.
                .imePadding()
                .pullToRefresh(isRefreshing = busy, state = pull, enabled = onRefresh != null, onRefresh = { ask(OuroPressOrigin.Pointer) }),
        ) {
            // The page's name, where a title would be for a screen reader. It is over what the page holds, or it would count as covered.
            if (bare && headed == null && arrived != null) Box(
                Modifier.align(Alignment.TopEnd).zIndex(1f).size(1.dp).focusOnArrival(arrived).semantics {
                    contentDescription = name
                    traversalIndex = -1f
                },
            )
            val rows = remember { PageRows() }
            val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
            var taken by remember { mutableStateOf(WindowInsets(0, 0, 0, 0)) }
            val sides = if (layout == OuroPageLayout.Edge) safe.exclude(taken) else null
            val column = remember(sides) { PageColumn(sides) }
            WithPageFooter(scroll, top = { top }, move, footer) { reserve ->
                Column(
                    Modifier
                        .testTag("page.scroll")
                        .fillMaxSize()
                        .onConsumedWindowInsetsChanged { taken = it }
                        .then(rows)
                        .onGloballyPositioned { rows.settle(scroll) }
                        .verticalScroll(scroll)
                        .then(reserve)
                        .watchesRows(rows, scroll, content)
                        // Under a footer, the footer is what keeps clear of the home bar.
                        .windowInsetsPadding(if (footer == null) safe else safe.only(WindowInsetsSides.Horizontal))
                        .then(if (layout == OuroPageLayout.Inset) Modifier.padding(16.dp) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(if (layout == OuroPageLayout.Inset) 16.dp else 0.dp),
                ) {
                    CompositionLocalProvider(LocalPageRows provides rows, LocalPageColumn provides column, content = content)
                }
            }
            Box(Modifier.align(Alignment.TopCenter).clearAndSetSemantics {}) {
                if (busy && look.reduceMotion) {
                    Box(Modifier.padding(top = 24.dp).size(40.dp).background(c.background, CircleShape), contentAlignment = Alignment.Center) { OuroSpinner(spinner) }
                } else {
                    PullToRefreshDefaults.Indicator(state = pull, isRefreshing = busy, containerColor = c.background, color = spinner)
                }
            }
            var said by remember { mutableStateOf("") }
            // Words that are there from the start aren't read out; ones that come are.
            LaunchedEffect(busy, refreshingLabel) { said = if (busy) refreshingLabel else "" }
            Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; text = AnnotatedString(said) })
        }
    }
}

/**
 * Has the keyboard make the page shorter and nothing else. Unless an app says what it wants, Android may also push the whole
 * window up, which takes the bar off the top and leaves a gap above the keyboard. An app's own choice stands. It stays set
 * afterwards, because the page that comes next may be up before this one goes.
 */
@Composable
private fun KeyboardShortensPage() {
    val window = activityOf(LocalContext.current)?.window ?: return
    SideEffect {
        val mode = window.attributes.softInputMode
        if (mode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST == WindowManager.LayoutParams.SOFT_INPUT_ADJUST_UNSPECIFIED) {
            @Suppress("DEPRECATION")
            window.setSoftInputMode(mode or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }
}

/** Whether a person can use the page this is in: false on one that is only still drawn because another fades in over it. */
internal val LocalPageInUse = compositionLocalOf { true }

/** One time that a page comes in by fading. Something on it takes the focus for that once, whatever a later tree does to it. */
internal class PageArrival {
    var asked = false
    var had = false
    var over by mutableStateOf(false)
}

/** Takes the focus for [arrived], unless something has. It can have the focus only from then until it loses it, so it is never a stop for Tab. */
@Composable
internal fun Modifier.focusOnArrival(arrived: PageArrival?): Modifier {
    val requester = remember { FocusRequester() }
    LaunchedEffect(arrived) {
        if (arrived != null && !arrived.asked) {
            arrived.asked = true
            requester.requestFocus()
        }
    }
    DisposableEffect(arrived) { onDispose { if (arrived?.asked == true) arrived.over = true } }
    if (arrived == null || arrived.over) return this
    return focusRequester(requester).onFocusChanged { if (it.isFocused) arrived.had = true else if (arrived.had) arrived.over = true }.focusable()
}

/** The clock and the other status symbols in black when [dark] and white otherwise, for as long as this is on the screen. */
@Composable
private fun StatusIcons(dark: Boolean) {
    val view = LocalView.current
    val window = activityOf(LocalContext.current)?.window ?: return
    DisposableEffect(window, view, dark) {
        val bars = WindowCompat.getInsetsController(window, view)
        val before = bars.isAppearanceLightStatusBars
        bars.isAppearanceLightStatusBars = dark
        onDispose { bars.isAppearanceLightStatusBars = before }
    }
}

private tailrec fun activityOf(context: Context): Activity? = when (context) {
    is Activity -> context
    is ContextWrapper -> activityOf(context.baseContext)
    else -> null
}

// ---- The keyboard

/** The page's own keys, which it gets once nothing on it wanted them: a field or a button comes first, and nothing needs the focus. */
private class PageKeys(
    private val scroll: ScrollState,
    private val density: Density,
    private val refreshable: () -> Boolean,
    private val ask: (OuroPressOrigin) -> Boolean,
    private val move: (by: Float, now: Boolean) -> Unit,
) {
    fun take(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val plain = event.hasNoModifiers()
        if ((plain && event.keyCode == KeyEvent.KEYCODE_F5) || (event.keyCode == KeyEvent.KEYCODE_R && event.hasModifiers(KeyEvent.META_CTRL_ON))) {
            if (!refreshable()) return false
            if (event.repeatCount == 0) ask(OuroPressOrigin.Keyboard)
            return true
        }
        val line = with(density) { 48.dp.toPx() }
        // A line of the page before stays, to read on from.
        val page = (scroll.viewportSize - line).coerceAtLeast(line)
        val by = when {
            event.keyCode == KeyEvent.KEYCODE_SPACE && event.hasModifiers(KeyEvent.META_SHIFT_ON) -> -page
            !plain -> return false
            else -> when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> line
                KeyEvent.KEYCODE_DPAD_UP -> -line
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_PAGE_DOWN -> page
                KeyEvent.KEYCODE_PAGE_UP -> -page
                KeyEvent.KEYCODE_MOVE_HOME -> -scroll.value.toFloat()
                KeyEvent.KEYCODE_MOVE_END -> (scroll.maxValue - scroll.value).toFloat()
                else -> return false
            }
        }
        // With nowhere to go, the key is left for whatever else wants it, such as moving the focus out of the page.
        if (if (by > 0) !scroll.canScrollForward else !scroll.canScrollBackward) return false
        move(by, event.repeatCount > 0)
        return true
    }
}

@Composable
private fun PageKeyboard(keys: PageKeys) {
    val view = LocalView.current
    DisposableEffect(view, keys) {
        val listener = ViewCompat.OnUnhandledKeyEventListenerCompat { _: View, event: KeyEvent -> keys.take(event) }
        ViewCompat.addOnUnhandledKeyEventListener(view, listener)
        onDispose { ViewCompat.removeOnUnhandledKeyEventListener(view, listener) }
    }
}

// ---- Keeping the row someone is reading where it is

/** Where a row is in the page. */
internal class PageRow {
    var at: LayoutCoordinates? = null
}

/** The [row] being read: where its top was, and how far the page was scrolled. */
internal class Reading(val row: PageRow, val top: Int, val scrolled: Int)

/** The rows of a page by their ids, and the one being read, which stays where it is when what is above it changes. */
internal class PageRows : RemeasurementModifier {
    private val rows = HashMap<String, PageRow>()
    private var page: Remeasurement? = null
    var content: LayoutCoordinates? = null
    var measuredFor: Any? = null
    var before: Reading? = null

    override fun onRemeasurementAvailable(remeasurement: Remeasurement) { page = remeasurement }

    fun add(id: String, row: PageRow) { rows[id] = row }
    fun remove(id: String, row: PageRow) { if (rows[id] === row) rows.remove(id) }

    /** The topmost row that shows under the bar and is still on the page, and where it was. */
    fun reading(scrolled: Int): Reading? = rows.values.mapNotNull { row ->
        val (top, height) = placeOf(row) ?: return@mapNotNull null
        if (top + height > scrolled) Reading(row, top, scrolled) else null
    }.minByOrNull { it.top }

    /** Once everything is placed and before it is drawn: scrolls as far as the row being read moved, and lays the page out again. */
    fun settle(scroll: ScrollState) {
        val was = before ?: return
        before = null
        val (top) = placeOf(was.row) ?: return
        // A page that got shorter may have been scrolled up to its new end already.
        val off = was.scrolled + top - was.top - scroll.value
        if (off == 0 || scroll.dispatchRawDelta(off.toFloat()) == 0f) return
        page?.forceRemeasure()
        // That noted the row again, and a note left here would undo the next scroll.
        before = null
    }

    private fun placeOf(row: PageRow): Pair<Int, Int>? {
        val page = content?.takeIf { it.isAttached } ?: return null
        // What a part draws in a dialog is in another window, and has no place on the page.
        val at = row.at?.takeIf { it.isAttached && it.findRootCoordinates() === page.findRootCoordinates() } ?: return null
        return page.localPositionOf(at, Offset.Zero).y.roundToInt() to at.size.height
    }
}

/** The rows of the page this is in, or null outside one. */
internal val LocalPageRows = staticCompositionLocalOf<PageRows?> { null }

/** The page's own column, or a vertical stack in it: what fills the width there. [sides] is how much of each side a row's colour runs out into, with the edge layout. */
internal class PageColumn(val sides: WindowInsets?)

internal val LocalPageColumn = staticCompositionLocalOf<PageColumn?> { null }

/** Something a person reads on a page, by its [id]. */
@Composable
internal fun Modifier.pageRow(id: String): Modifier {
    val rows = LocalPageRows.current ?: return this
    val row = remember(rows, id) { PageRow() }
    DisposableEffect(rows, id) {
        rows.add(id, row)
        onDispose { rows.remove(id, row) }
    }
    return onPlaced { row.at = it }
}

/** Notes what is being read before new content moves it. It holds [content], so that new content is always measured, also when its rows only changed places. */
private fun Modifier.watchesRows(rows: PageRows, scroll: ScrollState, content: Any): Modifier = layout { measurable, constraints ->
    rows.measuredFor = content
    val scrolled = Snapshot.withoutReadObservation { scroll.value }
    // Someone at the very top stays there, and sees what's new.
    if (rows.before == null && scrolled > 0) rows.before = rows.reading(scrolled)
    val placed = measurable.measure(constraints)
    layout(placed.width, placed.height) { placed.place(0, 0) }
}.onPlaced { rows.content = it }

/**
 * Whether a screen reader is told a page's name as its pane's. When what takes the focus says the [first] name itself,
 * it would be heard twice; any later name is told.
 */
private class PageNaming(val first: String, var asPane: Boolean)
