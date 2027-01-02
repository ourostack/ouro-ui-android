// How the idea board looks: paper, somebody's ideas, the question with its drawing, and a finished idea where it is.
package bot.ouro.ui.hx.ideas

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import bot.ouro.ui.hx.CONTRAST
import bot.ouro.ui.hx.CONTRAST_DARK
import bot.ouro.ui.hx.DARK
import bot.ouro.ui.hx.LIGHT
import bot.ouro.ui.hx.Ouro
import bot.ouro.ui.hx.OuroButton
import bot.ouro.ui.hx.OuroReport
import bot.ouro.ui.hx.OuroTheme
import bot.ouro.ui.hx.Setting
import bot.ouro.ui.hx.TEXT_200
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/** A small screen with a timer on it, as an app's service draws one. */
private fun screen(width: Int, height: Int) = ByteArrayOutputStream().also {
    val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(picture)
    canvas.drawColor(0xFFF4EBDD.toInt())
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY; style = Paint.Style.STROKE; strokeWidth = 4f }
    canvas.drawCircle(width / 2f, height / 2f, minOf(width, height) / 3f, line)
    canvas.drawLine(width / 2f, height / 2f, width / 2f, height / 3f, line)
    picture.compress(Bitmap.CompressFormat.PNG, 100, it)
}.toByteArray()

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h1500dp-xhdpi")
class IdeasSnapshotTest(private val setting: Setting) {
    @get:Rule
    val rule = createComposeRule()

    private val drawing = OuroIdeaDrawing("screen.png", "A timer on the step", "timer.png")
    private val page = OuroIdeasPage(
        yours = listOf(
            OuroIdeaMine("m1", "a timer on each step", OuroIdeaState.Asked, line = "A timer for each step.", drawing = drawing, unseen = true),
            OuroIdeaMine("m2", "remember what I cooked last week", OuroIdeaState.Sent),
        ),
        others = listOf(
            OuroIdeaOther("o1", words = "metric units", place = OuroIdeaPlace.Building, wanted = true, count = 11),
            OuroIdeaOther("o2", words = "a shopping list", place = OuroIdeaPlace.Idea),
        ),
        new = OuroIdeaNew("n", spot = "scale", name = "Step timers"),
    )

    private fun ideas(page: OuroIdeasPage = this.page) = OuroIdeas(
        "Weeknights", listOf("what bugs you every single time?"), emptyList(),
        FakeIdeas(page).apply { pictures = mapOf("screen.png" to screen(220, 340), "timer.png" to screen(160, 120)) }, show = {},
    )

    private fun show(content: @Composable () -> Unit) {
        rule.setContent {
            OuroTheme(setting.theme, dark = setting.dark, increasedContrast = setting.increasedContrast, reduceMotion = true) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, setting.fontScale)) {
                    Box(Modifier.background(Ouro.look.colors.background)) { content() }
                }
            }
        }
        rule.waitForIdle()
    }

    /** A drawing is read off the main thread, which the test's clock doesn't wait for. */
    private fun awaitDrawing() {
        val drawn = SemanticsMatcher("a drawing") { it.config.getOrNull(OuroReport) == "kind=idea-drawing" }
        rule.waitUntil(20_000) { rule.onAllNodes(drawn, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    private fun capture(name: String) = rule.onNode(isRoot()).captureRoboImage("src/test/snapshots/ideas-$name-${setting.id}.png")

    @Test
    fun the_board() {
        val ideas = ideas()
        show { OuroIdeasBoard(ideas) }
        awaitDrawing()
        capture("board")
    }

    @Test
    fun the_question() {
        val ideas = ideas()
        show { OuroIdeasBoard(ideas) }
        rule.runOnIdle { ideas.ask("m1") }
        rule.waitForIdle()
        awaitDrawing()
        capture("question")
    }

    @Test
    @Config(qualifiers = "w411dp-h700dp-xhdpi")
    fun the_row_and_a_finished_idea() {
        val finished = ideas(page.copy(yours = listOf(OuroIdeaMine("m", "a timer on each step", OuroIdeaState.In, spot = "timer"))))
        show {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                OuroIdeasRow(finished, onOpen = {})
                OuroIdeasSpot(finished, "timer", Modifier.fillMaxWidth()) { OuroButton("Start the timer", {}) }
                OuroIdeasSpot(finished, "scale", Modifier.fillMaxWidth()) { OuroButton("Weigh it", {}) }
            }
        }
        rule.runOnIdle { finished.show("m") }
        rule.waitForIdle()
        capture("spot")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun settings() = listOf(LIGHT, DARK, CONTRAST, CONTRAST_DARK, TEXT_200)
    }
}
