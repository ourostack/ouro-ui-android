// What the idea board's screens are made of: the paper, its handwriting, a drawing, and what the board as a whole does for
// its parts (say a thing aloud, hand focus on, and tell when news has been seen).
package bot.ouro.ui.hx.ideas

import android.graphics.Bitmap
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import bot.ouro.ui.hx.LocalOuroContentColor
import bot.ouro.ui.hx.LocalOuroLook
import bot.ouro.ui.hx.LocalOuroSurface
import bot.ouro.ui.hx.LocalPageColumn
import bot.ouro.ui.hx.Ouro
import bot.ouro.ui.hx.OuroColor
import bot.ouro.ui.hx.OuroFocusPlace
import bot.ouro.ui.hx.OuroPaint
import bot.ouro.ui.hx.ouroAction
import bot.ouro.ui.hx.ouroReport
import bot.ouro.ui.hx.ouroTextStyle
import bot.ouro.ui.hx.report
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** The board on the screen: what its parts share. */
internal class BoardPlace(val ideas: OuroIdeas, private val view: View, private val scope: CoroutineScope) {
    var said by mutableStateOf("")
        private set

    /** Keyboard focus is on the paper. */
    var isPaperFocused = false

    /** Says [words] aloud, also when they are the same as the last time. */
    fun say(words: String) {
        scope.launch {
            said = ""
            repeat(2) { withFrameNanos {} }
            said = words
        }
    }

    fun unsay(words: String) {
        if (said == words) said = ""
    }

    /**
     * Does what a button here says. When that takes the button away, focus goes to what took its place, unless the person has
     * moved on or another screen has come.
     */
    fun press(onPaper: Boolean = false, work: suspend OuroIdeas.() -> Unit) {
        val held = OuroFocusPlace.of(view)
        val screen = ideas.state.screen
        val done = ideas.launch(work)
        if (!onPaper) ideas.leavePaper()
        if (held == null) return
        scope.launch {
            done.join()
            repeat(2) { withFrameNanos {} }
            if (ideas.state.screen == screen) held.restore()
        }
    }
}

/** What the board says aloud. Words that are there from the start aren't read out, and ones that come are. */
@Composable
internal fun Said(place: BoardPlace) = Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; text = AnnotatedString(place.said) })

/** What went wrong, in words, said aloud once when it appears. */
@Composable
internal fun Problem(place: BoardPlace, says: String?) {
    DisposableEffect(place, says) {
        if (says != null) place.say(says)
        // Once it's over, nobody comes across it in the words said last.
        onDispose { if (says != null) place.unsay(says) }
    }
    if (says == null) return
    val look = Ouro.look
    Words(says, color = OuroPaint.readable(look.colors.destructive, Ouro.surface, look.colors.foreground, look.textContrast))
}

/** A button's agent action, and its whole name when several here share a title. An off button keeps focus, and its press does nothing. */
internal fun Modifier.ideaButton(action: String? = null, consent: String = "write", name: String? = null, isOff: Boolean = false): Modifier = this
    .then(if (action == null) Modifier else Modifier.ouroAction(action, consent))
    .semantics {
        if (name != null) contentDescription = name
        if (isOff) disabled()
    }

/** Words in the page's own type. */
@Composable
internal fun Words(says: String, modifier: Modifier = Modifier, size: Int = 14, weight: FontWeight? = null, color: Color = Ouro.look.colors.foreground) =
    BasicText(says, modifier, style = ouroTextStyle(color = OuroColor.readable(color, Ouro.surface, Ouro.look.textContrast), fontSize = size.sp, lineHeight = (size + if (size < 18) 6 else 8).sp, fontWeight = weight))

/** Quieter words, under the ones they go with. */
@Composable
internal fun Quiet(says: String, modifier: Modifier = Modifier) = Words(says, modifier, color = Ouro.look.colors.mutedForeground)

/** The person's own words, by hand. */
@Composable
internal fun Handwriting(says: String, modifier: Modifier = Modifier) = BasicText(says, modifier, style = handwriting())

@Composable
internal fun handwriting(): TextStyle = ouroTextStyle(color = Ouro.look.colors.foreground, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold).copy(fontFamily = FontFamily.Cursive)

// ---- Paper

private val Sheet = Color(0xFFFFFDF6)
private val Ink = Color(0xFF2C2C2C)
internal val PinRed = Color(0xFFC8001E)
private const val TILT = -0.4f

/** Sets the colours of what is on a paper, which is the same in light and dark. */
@Composable
internal fun OnPaper(content: @Composable () -> Unit) {
    val page = Ouro.look
    val look = remember(page) {
        val muted = Color(0xFFF1ECDF)
        val quiet = Color(0xFF706A60)
        val edge = Color(0xFF8A8375)
        page.copy(
            dark = false,
            colors = page.colors.copy(
                background = Sheet, foreground = Ink, primary = Ink, primaryForeground = Sheet, secondary = muted, secondaryForeground = Ink,
                muted = muted, mutedForeground = quiet, accent = muted, accentForeground = Ink, destructive = Color(0xFFA8201A),
                destructiveForeground = Sheet, border = edge, input = edge, ring = Ink,
            ),
        )
    }
    CompositionLocalProvider(LocalOuroLook provides look, LocalOuroSurface provides Sheet, LocalOuroContentColor provides Ink, LocalPageColumn provides null, content = content)
}

/** The paper, on its pin. One just sent swings in from its pin, and [onSettled] runs once it hangs still. */
@Composable
internal fun Paper(modifier: Modifier = Modifier, isSent: Boolean = false, onSettled: () -> Unit = {}, content: @Composable () -> Unit) {
    val still = Ouro.look.reduceMotion
    val swing = remember { Animatable(if (isSent && !still) 1f else 0f) }
    LaunchedEffect(isSent) {
        if (!isSent) return@LaunchedEffect
        if (!still) {
            swing.snapTo(1f)
            swing.animateTo(0f, tween(400))
        }
        onSettled()
    }
    Box(
        modifier.fillMaxWidth().padding(horizontal = 6.dp).graphicsLayer {
            transformOrigin = TransformOrigin(0.5f, 0f)
            rotationZ = -7f * swing.value
            scaleX = 1f + 0.06f * swing.value
            scaleY = scaleX
        },
    ) {
        // Only the sheet is a little crooked, so what is on it stays sharp.
        Box(
            Modifier.matchParentSize()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    rotationZ = TILT
                    shape = RoundedCornerShape(3.dp)
                    shadowElevation = 6.dp.toPx()
                }
                .background(Sheet, RoundedCornerShape(3.dp))
                .border(1.dp, Color(0xFFE6DFCD), RoundedCornerShape(3.dp)),
        )
        OnPaper { Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 22.dp, end = 16.dp, bottom = 16.dp)) { content() } }
        Box(Modifier.align(Alignment.TopCenter).offset(y = (-4).dp).size(13.dp).shadow(2.dp, CircleShape).background(PinRed, CircleShape))
    }
}

/** The wooden frame around the words of a finished idea. */
@Composable
internal fun Frame(says: String) = Box(
    Modifier.shadow(6.dp).background(Color(0xFF8A5A34)).border(1.dp, Color(0xFF5F3B1F)).padding(9.dp).background(Sheet).padding(16.dp),
) { OnPaper { Handwriting(says) } }

// ---- Drawings

private sealed interface Shown {
    data object Loading : Shown
    data object Words : Shown
    class Picture(val bitmap: Bitmap) : Shown
}

/** The drawing named [name]. When its bytes aren't a picture it's asked for once more, and it throws when there is none. */
internal suspend fun OuroIdeas.drawn(name: String): Bitmap {
    suspend fun opened(bytes: ByteArray) = withContext(Dispatchers.Default) { ideaPicture(bytes) }
    val bytes = picture(name)
    return try {
        opened(bytes)
    } catch (_: IOException) {
        forgetPicture(name)
        opened(picture(name))
    }
}

/**
 * A drawing. While it loads, and if it can't, its words stand in for it. [isSaid] is for one whose words are already beside
 * it. [onShown] runs once the drawing, or its words, can be seen.
 */
@Composable
internal fun Drawing(ideas: OuroIdeas, name: String, says: String, tallest: Dp, modifier: Modifier = Modifier, isSaid: Boolean = false, onShown: () -> Unit = {}) {
    var shown by remember(ideas, name) { mutableStateOf<Shown>(Shown.Loading) }
    LaunchedEffect(ideas, name) {
        shown = try {
            Shown.Picture(ideas.drawn(name))
        } catch (e: Exception) {
            e.unlessCancelled()
            Shown.Words
        }
        onShown()
    }
    when (val now = shown) {
        Shown.Loading -> Box(modifier.fillMaxWidth().height(min(80.dp, tallest)).semantics { if (!isSaid) { contentDescription = says; role = Role.Image } })
        Shown.Words -> if (!isSaid) Quiet(says, modifier)
        is Shown.Picture -> Image(
            remember(now) { now.bitmap.asImageBitmap() },
            contentDescription = if (isSaid) null else says,
            // A pixel of the picture is a dp here, as it is a CSS pixel on the web.
            modifier = modifier.semantics { ouroReport = report("kind" to "idea-drawing") }.sizeIn(maxWidth = now.bitmap.width.dp, maxHeight = min(tallest, now.bitmap.height.dp)).aspectRatio(now.bitmap.width / now.bitmap.height.toFloat()),
        )
    }
}

// ---- Seen

private class SeenPlace {
    var at: LayoutCoordinates? = null
}

/** Tells the board the news on an idea has been seen, once half of what says it, or half a screen of it, can be seen. */
@Composable
internal fun Modifier.sees(ideas: OuroIdeas, news: String?): Modifier {
    val place = remember { SeenPlace() }
    val window = LocalWindowInfo.current.containerSize.height
    val look = {
        val at = place.at?.takeIf { it.isAttached }
        if (news != null && at != null) {
            val seen = at.boundsInWindow()
            if (seen.height > 0f && seen.width > 0f && (seen.height * 2 >= at.size.height || seen.height * 2 >= window)) ideas.saw(listOf(news))
        }
    }
    LaunchedEffect(news) { look() }
    return onGloballyPositioned {
        place.at = it
        look()
    }
}

/** A screen reader doesn't hear this. */
internal val Modifier.unheard get() = clearAndSetSemantics {}
