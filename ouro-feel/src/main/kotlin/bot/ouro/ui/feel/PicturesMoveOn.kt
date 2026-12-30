package bot.ouro.ui.feel

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.max
import kotlin.math.roundToInt

private const val FRAMES_AFTER = 45

enum class PicturesMoveOnResult {
    /** Something as big as a picture changed, and no picture hard cut. */
    Checked,

    /** Only something that isn't a picture changed, such as words, a flat colour or dark mode, so no picture was judged. */
    NoPictureChanged,

    /** Android's animations are off, so everything may change at once and nothing was judged. */
    AnimationsDisabled,
}

/**
 * Films the Compose root before [action] and for 0.7 s of the test clock after it, one frame at a time. A change that
 * comes later isn't seen.
 * Fails when a picture hard cuts to another, and when it could not check: nothing was drawn differently, the root
 * changed size, or [action] moved the clock past the change, as a long press or a slow swipe does.
 */
fun ComposeTestRule.assertPicturesMoveOn(action: () -> Unit): PicturesMoveOnResult {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    if (scale == 0f) {
        action()
        return PicturesMoveOnResult.AnimationsDisabled
    }
    check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        "Pictures move on needs Android 8 (API 26) or later to capture Compose. Run this test on a newer emulator."
    }

    val clock = mainClock
    val wasAutoAdvance = clock.autoAdvance
    val density = this.density.density
    val frames = mutableListOf<PictureFrame>()
    var width = 0
    var height = 0
    var widthDp = 0f
    var heightDp = 0f
    try {
        waitForIdle()
        val screenDp = screenArea(context) / (density * density)
        clock.autoAdvance = false
        fun capture() {
            val bitmap = onRoot().captureToImage().asAndroidBitmap()
            val w = max(1, (bitmap.width / density / 4f).roundToInt())
            val h = max(1, (bitmap.height / density / 4f).roundToInt())
            val screenWidth = bitmap.width / density
            val screenHeight = bitmap.height / density
            if (frames.isNotEmpty()) {
                check(w == width && h == height && screenWidth == widthDp && screenHeight == heightDp) {
                    "Pictures move on could not check: the Compose root changed size while recording."
                }
            }
            width = w
            height = h
            widthDp = screenWidth
            heightDp = screenHeight
            val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
            val pixels = IntArray(w * h)
            small.getPixels(pixels, 0, w, 0, 0, w, h)
            if (small !== bitmap) small.recycle()
            val things = onAllNodes(SemanticsMatcher("anything") { true }, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
                val config = node.config
                val bounds = node.boundsInRoot
                val name = config.getOrNull(SemanticsProperties.TestTag)
                    ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                    ?: config.getOrNull(SemanticsProperties.Text)?.joinToString()
                PictureThing(
                    key = name ?: "node:${node.id}",
                    left = bounds.left / density,
                    top = bounds.top / density,
                    right = bounds.right / density,
                    bottom = bounds.bottom / density,
                    choice = config.choice(),
                    tab = generateSequence(node) { it.parent }.any { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab },
                    id = node.id,
                    named = name != null,
                )
            }
            frames += PictureFrame(clock.currentTime, pixels, things)
        }
        repeat(8) {
            clock.advanceTimeByFrame()
            capture()
        }
        action()
        repeat(FRAMES_AFTER) {
            clock.advanceTimeByFrame()
            capture()
        }
        check(frames.drop(1).any { !it.pixels.contentEquals(frames.first().pixels) }) {
            "Pictures move on could not check: nothing was drawn differently. Check the action and captured Compose root."
        }
        val film = judgePictures(width, height, widthDp, heightDp, screenDp, frames)
        val cut = film.cuts.firstOrNull { it.sure }
        if (cut != null) {
            throw AssertionError(
                "A picture hard cut at frame ${cut.frame}: ${cut.place()} changed in one frame. " +
                    "Add a short fade or movement and run the test again.",
            )
        }
        film.cuts.firstOrNull()?.let {
            val gap = frames[it.frame].millis - frames[it.frame - 1].millis
            error(
                "Pictures move on could not check: ${it.place()} changed while the test clock went $gap ms without a picture. " +
                    "Do what moves the clock, such as a long press or a swipe, before the check, or start the change another way.",
            )
        }
        return if (film.pictureChanged) PicturesMoveOnResult.Checked else PicturesMoveOnResult.NoPictureChanged
    } finally {
        clock.autoAdvance = wasAutoAdvance
    }
}

private fun PictureCut.place() =
    "(${left.roundToInt()}, ${top.roundToInt()})–(${right.roundToInt()}, ${bottom.roundToInt()}) dp"

private fun SemanticsConfiguration.choice(): Choice = when {
    getOrNull(SemanticsProperties.Selected) == true -> Choice.On
    getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On -> Choice.On
    getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.Indeterminate -> Choice.Partly
    else -> Choice.Off
}

/** In pixels. The Compose root can be as small as the one picture a test shows, so it can't stand for the screen. */
private fun ComposeTestRule.screenArea(context: Context): Float {
    val window = (onRoot().fetchSemanticsNode().root as? ViewRootForTest)?.view?.rootView
    val metrics = context.resources.displayMetrics
    return max(window?.width ?: 0, metrics.widthPixels).toFloat() * max(window?.height ?: 0, metrics.heightPixels)
}
