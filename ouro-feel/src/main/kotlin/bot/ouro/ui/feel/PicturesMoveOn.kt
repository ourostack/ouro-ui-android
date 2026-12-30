package bot.ouro.ui.feel

import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.max
import kotlin.math.roundToInt

enum class PicturesMoveOnResult { Checked, AnimationsDisabled }

/**
 * Films the Compose root before and after [action], advancing the test clock one frame at a time.
 * The action must not advance the clock itself. Returns when animations are disabled by Android,
 * since an intentional instant change cannot be distinguished from a hard cut in that setting.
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
            val things = onAllNodes(SemanticsMatcher("named or selected") {
                it.config.getOrNull(SemanticsProperties.TestTag) != null ||
                    it.config.getOrNull(SemanticsProperties.ContentDescription) != null ||
                    it.config.getOrNull(SemanticsProperties.Text) != null ||
                    it.config.getOrNull(SemanticsProperties.Selected) != null
            }, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
                val config = node.config
                val bounds = node.boundsInRoot
                PictureThing(
                    key = config.getOrNull(SemanticsProperties.TestTag)
                        ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                        ?: config.getOrNull(SemanticsProperties.Text)?.joinToString()
                        ?: "node:${node.id}",
                    left = bounds.left / density,
                    top = bounds.top / density,
                    right = bounds.right / density,
                    bottom = bounds.bottom / density,
                    selected = config.getOrNull(SemanticsProperties.Selected),
                    tab = config.getOrNull(SemanticsProperties.Role) == Role.Tab,
                )
            }
            frames += PictureFrame(clock.currentTime, pixels, things)
        }
        repeat(8) {
            clock.advanceTimeByFrame()
            capture()
        }
        action()
        repeat(45) {
            clock.advanceTimeByFrame()
            capture()
        }
        check(frames.drop(1).any { !it.pixels.contentEquals(frames.first().pixels) }) {
            "Pictures move on could not check: nothing was drawn differently. Check the action and captured Compose root."
        }
        val cut = findPictureCuts(width, height, widthDp, heightDp, frames).firstOrNull()
        if (cut != null) {
            throw AssertionError(
                "A picture hard cut at frame ${cut.frame}: " +
                    "(${cut.left.roundToInt()}, ${cut.top.roundToInt()})–" +
                    "(${cut.right.roundToInt()}, ${cut.bottom.roundToInt()}) dp changed in one frame. " +
                    "Add a short fade or movement and run the test again.",
            )
        }
        return PicturesMoveOnResult.Checked
    } finally {
        clock.autoAdvance = wasAutoAdvance
    }
}
