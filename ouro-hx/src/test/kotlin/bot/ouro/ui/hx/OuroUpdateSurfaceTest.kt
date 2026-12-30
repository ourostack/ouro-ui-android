package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h6000dp-xxhdpi")
class OuroUpdateSurfaceTest {
    // Before the activity opens: a window opened as if by a finger has no focus to move.
    @get:Rule(order = 0)
    val byKeyboard = object : ExternalResource() {
        override fun before() = InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val done = mutableListOf<String>()
    private var update by mutableStateOf(at(OuroUpdateState.NotChecked))

    private fun at(state: OuroUpdateState) = OuroUpdate(
        "Pantry", state, current = if (state == OuroUpdateState.Installed) "1.4" else "1.3", version = "1.4", channel = "Beta",
        checked = "Checked 9:41 AM".takeIf { state != OuroUpdateState.NotChecked },
        progress = 0.4f.takeIf { state == OuroUpdateState.Installing },
        message = "Your connection dropped.".takeIf { state == OuroUpdateState.Failed },
        whatsNew = "Shopping lists sort by aisle.\nScanning is faster.",
        onCheck = { done += "check" }, onDownload = { done += "download" }, onRelaunch = { done += "relaunch" },
        before = OuroUpdateState.Installing,
    )

    private fun drawAt(width: Dp, presentation: OuroUpdatePresentation, value: OuroUpdate) = rule.setContent {
        OuroTheme { Box(Modifier.width(width).padding(16.dp)) { OuroUpdateSurface(value, presentation = presentation) } }
    }

    private fun bounds(words: String) = rule.onNodeWithText(words).getUnclippedBoundsInRoot()

    private val pressable = hasClickAction()
    private val spoken = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
    private fun shown(words: String) = rule.onNode(hasText(words) and !spoken)
    private fun said() = rule.onNode(spoken).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }

    @Test
    fun in_every_state_the_button_and_an_agent_can_do_the_same_one_thing() {
        rule.setContent { OuroTheme { OuroUpdateSurface(update) } }
        for (state in OuroUpdateState.entries) {
            update = at(state)
            rule.waitForIdle()
            val offered = update.toJson().getJSONArray("actions").let { a -> (0 until a.length()).map { a.getString(it) } }
            done.clear()
            for (n in rule.onAllNodes(pressable).fetchSemanticsNodes()) rule.runOnIdle { n.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }
            assertEquals("$state: what the button did", offered, done)
            done.clear()
            for (a in OuroUpdateAction.entries) update.run(a.wire)
            assertEquals("$state: what an agent could do", offered, done)
            shown(update.status).assertExists()
        }
    }

    @Test
    fun an_action_without_a_handler_is_offered_to_neither() {
        update = at(OuroUpdateState.ReadyToRelaunch).copy(onRelaunch = null)
        rule.setContent { OuroTheme { OuroUpdateSurface(update) } }
        rule.onAllNodes(pressable).assertCountEquals(0)
        assertEquals(0, update.toJson().getJSONArray("actions").length())
        assertEquals("Can't relaunch now. Update 1.4 is ready to install. This app can't do that itself.", update.run("relaunch"))
    }

    @Test
    fun an_agent_reads_why_an_update_failed_and_what_to_do() {
        val json = at(OuroUpdateState.Failed).toJson()
        assertEquals("Your connection dropped.", json.getString("message"))
        assertEquals("1.4", json.getJSONObject("whatsNew").getString("version"))
        assertEquals("Can't download now. Update 1.4 failed. What can be done now: check.", at(OuroUpdateState.Failed).run("download"))
        assertTrue(at(OuroUpdateState.Checking).toJson().isNull("progress") && at(OuroUpdateState.Checking).toJson().has("progress"))
        assertNull(at(OuroUpdateState.Installing).action)
        assertTrue("an old failure's reason isn't told of the next check", !at(OuroUpdateState.Checking).copy(message = "Your connection dropped.").toJson().has("message"))
    }

    @Test
    fun a_failure_names_the_step_it_came_from_whether_or_not_there_is_a_version() {
        fun fails(from: OuroUpdateState, version: String?) = at(from).copy(version = version).copy(state = OuroUpdateState.Failed, message = "No network.")
        val lines = listOf(
            Triple(OuroUpdateState.Checking, null, "Couldn't check for updates."),
            Triple(OuroUpdateState.Checking, "1.4", "Couldn't check for updates."),
            Triple(OuroUpdateState.Installing, "1.4", "Update 1.4 failed."),
            Triple(OuroUpdateState.Installing, null, "The update failed."),
            Triple(OuroUpdateState.ReadyToRelaunch, "1.4", "Update 1.4 failed."),
            Triple(OuroUpdateState.Current, "1.4", "The update check or install failed."),
        )
        rule.setContent { OuroTheme { OuroUpdateSurface(update) } }
        assertEquals(lines, lines.map { (from, version) -> Triple(from, version, fails(from, version).status) })
        for ((from, version, line) in lines) {
            update = fails(from, version)
            shown(line).assertExists()
            assertEquals(line, update.toJson().getString("status"))
            assertEquals("Can't download now. $line What can be done now: check.", update.run("download"))
        }
    }

    @Test
    fun a_second_failure_names_its_own_step_and_a_new_reason_keeps_it() {
        val check = at(OuroUpdateState.Checking).copy(state = OuroUpdateState.Failed)
        assertEquals("Couldn't check for updates.", check.copy(message = "No network.").status)
        val install = check.copy(state = OuroUpdateState.Checking).copy(state = OuroUpdateState.UpdateAvailable).copy(state = OuroUpdateState.Installing)
        assertEquals("Update 1.4 failed.", install.copy(state = OuroUpdateState.Failed).status)
    }

    @Test
    fun a_failure_built_from_nothing_names_both_steps_unless_told_which() {
        assertEquals("The update check or install failed.", OuroUpdate("Pantry", OuroUpdateState.Failed, version = "1.4").status)
        assertEquals("Couldn't check for updates.", OuroUpdate("Pantry", OuroUpdateState.Failed, version = "1.4", before = OuroUpdateState.Checking).status)
    }

    @Test
    fun progress_an_app_worked_out_wrong_is_clamped_or_unknown() {
        fun told(p: Float) = at(OuroUpdateState.Installing).copy(progress = p).toJson().get("progress")
        assertEquals(1.0, told(1.0001f))
        assertEquals(JSONObject.NULL, told(-300f))
        assertEquals(JSONObject.NULL, told(Float.NaN))
    }

    @Test
    fun focus_stays_on_the_button_from_the_check_to_the_restart() {
        rule.setContent { OuroTheme { OuroUpdateSurface(update) } }
        rule.onNode(pressable).performSemanticsAction(SemanticsActions.RequestFocus)
        for (state in listOf(OuroUpdateState.Checking, OuroUpdateState.UpdateAvailable, OuroUpdateState.Installing, OuroUpdateState.ReadyToRelaunch)) {
            update = at(state)
            rule.waitForIdle()
            rule.onNode(pressable).assertIsFocused()
        }
    }

    // With the clock held, nothing else tells the composition that the state changed.
    private fun becomes(state: OuroUpdateState) {
        update = at(state)
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(1000)
    }

    @Test
    fun a_change_is_spoken_once_and_the_opening_state_is_not() {
        update = at(OuroUpdateState.Current)
        rule.mainClock.autoAdvance = false
        rule.setContent { OuroTheme { OuroUpdateSurface(update) } }
        rule.mainClock.advanceTimeBy(1000)
        assertEquals("", said())
        becomes(OuroUpdateState.UpdateAvailable)
        assertEquals("Update 1.4 is available.", said())
        rule.mainClock.advanceTimeBy(4000)
        assertEquals("", said())
    }

    @Test
    fun a_banner_that_appears_is_spoken() {
        update = at(OuroUpdateState.Current)
        rule.mainClock.autoAdvance = false
        rule.setContent { OuroTheme { OuroUpdateSurface(update, presentation = OuroUpdatePresentation.Prominent) } }
        rule.mainClock.advanceTimeBy(1000)
        rule.onAllNodes(spoken).assertCountEquals(0)
        becomes(OuroUpdateState.UpdateAvailable)
        assertEquals("Update 1.4 is available.", said())
    }

    @Test
    fun a_banner_shows_only_what_is_worth_a_banner_and_stays_through_a_retry() {
        rule.setContent { OuroTheme { OuroUpdateSurface(update, presentation = OuroUpdatePresentation.Prominent) } }
        for (state in listOf(OuroUpdateState.NotChecked, OuroUpdateState.Checking, OuroUpdateState.Current, OuroUpdateState.Unavailable)) {
            update = at(state)
            rule.waitForIdle()
            shown(update.status).assertDoesNotExist()
        }
        update = at(OuroUpdateState.Failed)
        rule.onNodeWithText("Try again").performClick()
        assertEquals(listOf("check"), done)
        update = at(OuroUpdateState.Checking)
        shown("Checking for updates…").assertExists()
        update = at(OuroUpdateState.Current)
        shown("Pantry is up to date.").assertExists()
        rule.onNodeWithText("Done").performClick()
        shown("Pantry is up to date.").assertDoesNotExist()
        assertEquals("Done asks the app for nothing", listOf("check"), done)
    }

    @Test
    fun a_banner_with_nothing_to_show_takes_no_room_and_gives_its_focus_to_what_follows() {
        update = at(OuroUpdateState.Current)
        rule.setContent {
            OuroTheme {
                Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    OuroUpdateSurface(update, Modifier.padding(16.dp), OuroUpdatePresentation.Prominent)
                    OuroButton("New recipe", {})
                }
            }
        }
        assertEquals(0f, rule.onNodeWithText("New recipe").fetchSemanticsNode().positionInRoot.y)
        update = at(OuroUpdateState.Installed)
        rule.onNodeWithText("Done").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.onNodeWithText("Done").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithText("New recipe").assertIsFocused()
        assertEquals(0f, rule.onNodeWithText("New recipe").fetchSemanticsNode().positionInRoot.y)
    }

    @Test
    fun a_prominent_update_puts_its_button_beside_the_words_when_they_fit_at_a_phone_width() {
        val value = at(OuroUpdateState.Installed).copy(version = null)
        drawAt(390.dp, OuroUpdatePresentation.Prominent, value)
        val words = bounds(value.status)
        val button = bounds("Done")
        assertTrue("the words and button do not overlap", words.right <= button.left)
        assertTrue("the button shares the words' row", button.top < words.bottom && words.top < button.bottom)
    }

    @Test
    fun a_prominent_update_keeps_its_complete_status_before_wrapping_the_button_at_a_phone_width() {
        drawAt(390.dp, OuroUpdatePresentation.Prominent, at(OuroUpdateState.UpdateAvailable))
        val words = bounds("Update 1.4 is available.")
        assertEquals("the status keeps its whole line, as on web", 22f, (words.bottom - words.top).value, 1f)
        assertTrue(bounds("Download update").top >= words.bottom)
    }

    @Test
    fun a_prominent_update_stacks_its_button_when_the_words_leave_too_little_room() {
        drawAt(280.dp, OuroUpdatePresentation.Prominent, at(OuroUpdateState.UpdateAvailable))
        assertTrue(bounds("Download update").top >= bounds("Update 1.4 is available.").bottom)
    }

    @Test
    fun a_prominent_action_is_centred_on_a_single_line_status() {
        rule.setContent {
            OuroTheme {
                Box(Modifier.width(390.dp)) {
                    OuroUpdateSurface(update, presentation = OuroUpdatePresentation.Prominent)
                }
            }
        }
        for (state in listOf(OuroUpdateState.Installed, OuroUpdateState.Failed)) {
            update = at(state)
            rule.waitForIdle()
            val words = bounds(update.status)
            assertEquals("$state status is one line", 22f, words.bottom.value - words.top.value, 1f)
            val action = rule.onNode(pressable).getUnclippedBoundsInRoot()
            val wordsCenter = (words.top.value + words.bottom.value) / 2
            val actionCenter = (action.top.value + action.bottom.value) / 2
            assertEquals("$state action is centred on the first line", wordsCenter, actionCenter, 1f)
        }
    }

    @Test
    fun an_inline_update_keeps_its_button_under_the_words_even_when_they_fit() {
        rule.setContent {
            OuroTheme {
                Box(Modifier.horizontalScroll(rememberScrollState())) {
                    Box(Modifier.width(800.dp)) { OuroUpdateSurface(at(OuroUpdateState.UpdateAvailable)) }
                }
            }
        }
        val words = bounds("Update 1.4 is available.")
        val button = bounds("Download update")
        assertTrue(words.right.value + 16f + (button.right - button.left).value < 800f)
        assertTrue(button.top >= words.bottom)
    }

    @Test
    fun words_and_dots_can_be_seen_and_the_pictures_match() {
        var setting by mutableStateOf(LIGHT)
        var how by mutableStateOf(OuroUpdatePresentation.Inline)
        rule.setContent {
            OuroTheme(setting.theme, dark = setting.dark, increasedContrast = setting.increasedContrast) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, setting.fontScale)) {
                    Column(Modifier.testTag("updates").background(Ouro.look.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        for (s in OuroUpdateState.entries) OuroUpdateSurface(at(s), presentation = how)
                    }
                }
            }
        }
        for (h in OuroUpdatePresentation.entries) for (s in listOf(LIGHT, DARK, CONTRAST, CONTRAST_DARK, TEXT_200)) {
            how = h
            setting = s
            rule.waitForIdle()
            val reports = rule.onAllNodes(SemanticsMatcher.keyIsDefined(OuroReport)).fetchSemanticsNodes().map { parseOuroReport(it.config[OuroReport]) }.filter { it["kind"] == "update-surface" }
            assertEquals(if (h == OuroUpdatePresentation.Inline) 9 else 5, reports.size)
            for (r in reports) for ((part, least) in listOf("words" to 4.5, "quiet" to 4.5, "dot" to 3.0)) {
                val ratio = OuroColor.contrast(hexColor(r.getValue(part)), hexColor(r.getValue("surface")))
                assertTrue("${s.id} ${r["state"]}: $part is $ratio:1 on its surface", ratio >= least)
            }
            rule.onNodeWithTag("updates").captureRoboImage("src/test/snapshots/update-surface-${h.name.lowercase()}-${s.id}.png")
        }
    }

    private fun hexColor(hex: String) = androidx.compose.ui.graphics.Color(hex.removePrefix("#").toLong(16).toInt())
}
