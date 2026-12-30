package bot.ouro.ui.feel

import android.os.ParcelFileDescriptor
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PicturesMoveOnTest {
    @get:Rule val rule = createComposeRule()

    private enum class Change { Cut, Fade, Words, Selection, Toggle, Tab, Blank, Dark }

    @Composable
    private fun Sample(change: Change) {
        var changed by remember { mutableStateOf(false) }
        val amount by animateFloatAsState(
            if (changed) 1f else 0f,
            animationSpec = tween(250),
            label = "picture fade",
        )
        val pictureChanges = change != Change.Words && change != Change.Dark
        val fraction = if (!pictureChanges) 0f else if (change == Change.Fade) amount else if (changed) 1f else 0f
        val green = Color(136, 159, 42)
        val blue = Color(60, 122, 193)
        val background = if (change == Change.Dark && changed) Color(20, 20, 24) else Color(250, 250, 250)
        Box(Modifier.fillMaxSize().background(background)) {
            Canvas(
                Modifier.align(Alignment.Center).size(200.dp).testTag("picture")
                    .semantics {
                        if (change == Change.Selection || change == Change.Tab) selected = changed
                        if (change == Change.Toggle) toggleableState = ToggleableState(changed)
                        if (change == Change.Tab) role = Role.Tab
                    }
                    .clickable { changed = !changed },
            ) {
                drawRect(if (change == Change.Blank && !changed) Color.LightGray else lerp(green, blue, fraction))
                if (change != Change.Blank || changed) {
                    drawRect(Color(113, 66, 29), Offset(size.width * .3f, size.height * .25f), Size(size.width * .4f, size.height * .5f))
                }
            }
            BasicText(if (changed) "new" else "old", Modifier.align(Alignment.TopCenter))
        }
    }

    private fun open(change: Change) {
        rule.setContent { Sample(change) }
    }

    private fun tap(): PicturesMoveOnResult =
        rule.assertPicturesMoveOn { rule.onNodeWithTag("picture").performClick() }

    @Test fun canvas_swap_fails() {
        open(Change.Cut)
        try {
            tap()
            fail("The in-place Canvas swap must be reported")
        } catch (error: AssertionError) {
            assertTrue(error.message.orEmpty(), error.message.orEmpty().contains("hard cut"))
        }
    }

    @Test fun a_picture_shown_alone_still_hard_cuts() {
        rule.setContent {
            var changed by remember { mutableStateOf(false) }
            Canvas(Modifier.size(200.dp).testTag("picture").clickable { changed = !changed }) {
                drawRect(if (changed) Color(60, 122, 193) else Color(136, 159, 42))
                drawRect(Color(113, 66, 29), Offset(size.width * .3f, size.height * .25f), Size(size.width * .4f, size.height * .5f))
            }
        }
        assertHardCut()
    }

    private fun assertHardCut() {
        val error = runCatching { tap() }.exceptionOrNull()
        assertTrue("$error", error is AssertionError && error.message.orEmpty().contains("hard cut"))
    }

    @Composable
    private fun Photo(amount: Float, modifier: Modifier = Modifier) {
        Canvas(modifier.size(200.dp).semantics { contentDescription = "photo" }) {
            drawRect(lerp(Color(136, 159, 42), Color(60, 122, 193), amount))
            drawRect(Color(113, 66, 29), Offset(size.width * .3f, size.height * .25f), Size(size.width * .4f, size.height * .5f))
        }
    }

    private enum class Under { Cut, Fade, Nothing }

    private fun openRippled(under: Under) = rule.setContent {
        var changed by remember { mutableStateOf(false) }
        val fade by animateFloatAsState(if (changed) 1f else 0f, tween(250), label = "fade")
        val amount = when (under) {
            Under.Cut -> if (changed) 1f else 0f
            Under.Fade -> fade
            Under.Nothing -> 0f
        }
        MaterialTheme {
            Box(Modifier.fillMaxSize().background(Color.White)) {
                Photo(amount, Modifier.testTag("picture").clickable(remember { MutableInteractionSource() }, ripple()) { changed = !changed })
            }
        }
    }

    @Test fun a_ripple_does_not_hide_a_hard_cut() {
        openRippled(Under.Cut)
        assertHardCut()
    }

    @Test fun a_fade_under_a_ripple_passes() {
        openRippled(Under.Fade)
        assertEquals(PicturesMoveOnResult.Checked, tap())
    }

    @Test fun a_ripple_alone_is_no_hard_cut() {
        openRippled(Under.Nothing)
        // The ripple runs in real time, so a slow emulator can miss it altogether.
        val error = runCatching { tap() }.exceptionOrNull()
        assertTrue("$error", error == null || error.message.orEmpty().contains("nothing was drawn differently"))
    }

    @Test fun new_captions_do_not_hide_a_hard_cut() {
        rule.setContent {
            var changed by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxSize().background(Color.White)) {
                Photo(if (changed) 1f else 0f)
                for (words in if (changed) listOf("Bartholomew", "Old English Sheepdog", "Eleven years") else listOf("Rex", "Pug", "Two")) {
                    BasicText(words)
                }
                BasicText("Next", Modifier.testTag("picture").clickable { changed = !changed })
            }
        }
        assertHardCut()
    }

    @Test fun another_page_above_the_same_tabs_changes_at_once() {
        rule.setContent {
            var detail by remember { mutableStateOf(false) }
            MaterialTheme {
                Column(Modifier.fillMaxSize().background(Color.White)) {
                    Box(Modifier.weight(1f)) {
                        if (detail) {
                            Row { Photo(1f); BasicText("All about Rex", Modifier.padding(16.dp)) }
                        } else {
                            Column {
                                Photo(0f, Modifier.testTag("picture").clickable { detail = true })
                                for (words in listOf("Rex", "Bella", "Max")) BasicText(words, Modifier.padding(4.dp))
                            }
                        }
                    }
                    NavigationBar {
                        for (name in listOf("Home", "Search", "Saved", "Chat", "You")) {
                            NavigationBarItem(name == "Home", {}, icon = {}, label = { Text(name) })
                        }
                    }
                }
            }
        }
        assertEquals(PicturesMoveOnResult.Checked, tap())
    }

    @Test fun a_card_alone_turning_dark_changes_at_once() {
        rule.setContent {
            var dark by remember { mutableStateOf(false) }
            Box(Modifier.size(320.dp, 200.dp).background(if (dark) Color(20, 20, 24) else Color(250, 250, 250))
                .testTag("picture").clickable { dark = !dark }) {
                Photo(0f)
            }
        }
        assertEquals(PicturesMoveOnResult.NoPictureChanged, tap())
    }

    @Test fun a_swap_the_action_skipped_past_is_not_called_checked() {
        open(Change.Cut)
        val error = runCatching {
            rule.assertPicturesMoveOn { rule.onNodeWithTag("picture").performTouchInput { longClick() } }
        }.exceptionOrNull()
        assertTrue("$error", error?.message.orEmpty().contains("could not check"))
    }

    @Test fun canvas_fade_passes() {
        open(Change.Fade)
        assertEquals(PicturesMoveOnResult.Checked, tap())
    }

    @Test fun words_change_at_once() {
        open(Change.Words)
        assertEquals(PicturesMoveOnResult.NoPictureChanged, tap())
    }

    @Test fun selection_changes_at_once() {
        open(Change.Selection)
        assertEquals(PicturesMoveOnResult.Checked, tap())
    }

    @Test fun a_toggle_changes_at_once() {
        open(Change.Toggle)
        assertEquals(PicturesMoveOnResult.Checked, tap())
    }

    @Test fun another_tab_changes_at_once() {
        open(Change.Tab)
        assertEquals(PicturesMoveOnResult.Checked, tap())
    }

    @Test fun picture_arrives_over_blank_at_once() {
        open(Change.Blank)
        assertEquals(PicturesMoveOnResult.Checked, tap())
    }

    @Test fun dark_mode_changes_at_once() {
        open(Change.Dark)
        assertEquals(PicturesMoveOnResult.NoPictureChanged, tap())
    }

    @Test fun system_animations_off_are_reported_and_the_action_still_runs() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val resolver = instrumentation.targetContext.contentResolver
        val original = Settings.Global.getString(resolver, Settings.Global.ANIMATOR_DURATION_SCALE)
        val originalScale = original?.toFloatOrNull()
        require(original == null || originalScale?.isFinite() == true)
        fun setting(command: String) {
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
        }
        try {
            setting("settings put global animator_duration_scale 0")
            assertEquals(0f, Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f), 0f)
            open(Change.Cut)
            assertEquals(PicturesMoveOnResult.AnimationsDisabled, tap())
            rule.onNodeWithText("new").assertExists()
        } finally {
            if (original == null) setting("settings delete global animator_duration_scale")
            else setting("settings put global animator_duration_scale $originalScale")
        }
    }
}
