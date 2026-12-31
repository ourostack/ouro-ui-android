package bot.ouro.ui.hx

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroScreenRules
import bot.ouro.ui.hx.ouroTextStyle as TextStyle
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class OuroReactionRingTest {
    @get:Rule val rule = createComposeRule()
    private val choices = listOf(OuroRingReaction("hands", "Raised hands", "\uD83D\uDE4C"), OuroRingReaction("fire", "Fire", "\uD83D\uDD25", mine = true))

    @Test
    fun placement_uses_the_roomiest_side_end_on_a_tie_then_vertical_then_panel() {
        assertEquals(IntOffset(288, 138), reactionRingPlace(IntSize(800, 500), Rect(240f, 226f, 280f, 274f), 224, 8, false))
        val centred = Rect(376f, 226f, 424f, 274f)
        assertEquals(IntOffset(432, 138), reactionRingPlace(IntSize(800, 500), centred, 224, 8, false))
        assertEquals(IntOffset(144, 138), reactionRingPlace(IntSize(800, 500), centred, 224, 8, true))
        assertEquals(IntOffset(38, 282), reactionRingPlace(IntSize(300, 800), Rect(126f, 226f, 174f, 274f), 224, 8, false))
        assertNull(reactionRingPlace(IntSize(200, 200), Rect(0f, 0f, 48f, 48f), 224, 8, false))
        assertNull(reactionRingPlace(IntSize(300, 300), Rect(126f, 126f, 174f, 174f), 224, 8, false))
    }

    @Test
    fun screen_open_and_close_are_local_and_one_reaction_sends_its_own_id() {
        fun tree(open: Boolean, label: String = "React") = ComposedNode("ring", "Screen.ReactionRing", mapOf("label" to label, "open" to open), listOf(
            ComposedNode("hands", "Screen.Reaction", mapOf("label" to "Raised hands", "emoji" to "+"), emptyList()),
        ))
        val shown = mutableStateOf(tree(false))
        val events = mutableListOf<OuroScreenEvent>()
        rule.setContent { OuroTheme { OuroScreen(OuroScreenRules.screenCatalog(), shown.value, onEvent = { events += it }) } }
        rule.onNodeWithTag("screen.ring").performTouchInput { click() }
        assertTrue(events.isEmpty())
        rule.runOnIdle { shown.value = tree(false, "React to this row") }
        rule.onNodeWithTag("reaction.hands").performTouchInput { click() }
        rule.waitUntil(5_000) { events.size == 1 }
        assertEquals("hands", events.single().id)
        assertEquals("press", events.single().name)
        assertEquals("pointer", events.single().message["origin"])
        rule.onNodeWithTag("reaction-ring.window").assertDoesNotExist()
        rule.runOnIdle { shown.value = tree(true) }
        rule.onNodeWithTag("reaction-ring.window").assertDoesNotExist()
        rule.onNodeWithTag("screen.ring").performClick()
        rule.onNodeWithTag("reaction-ring.close").performClick()
        assertEquals(1, events.size)
    }

    @Test
    fun focus_opens_on_mine_tabs_in_order_wraps_and_returns_after_escape() {
        lateinit var mode: InputModeManager
        rule.setContent {
            mode = LocalInputModeManager.current
            OuroTheme { OuroReactionRing("React", choices, {}, Modifier.testTag("trigger")) }
        }
        rule.runOnIdle { mode.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithTag("trigger").performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        rule.onNodeWithTag("trigger").performKeyInput { pressKey(Key.Enter) }
        rule.onNodeWithTag("reaction.fire").assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        rule.onNodeWithTag("reaction-ring.close").assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        rule.onNodeWithTag("reaction.hands").assertIsFocused().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        rule.onNodeWithTag("reaction-ring.close").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
        rule.onNodeWithTag("trigger").assertIsFocused()
    }

    @Test
    fun focused_reaction_removed_or_disabled_recovers_to_mine_first_or_close() {
        val reactions = mutableStateOf(choices)
        rule.setContent { OuroTheme { OuroReactionRing("React", reactions.value, {}, open = true) } }
        rule.onNodeWithTag("reaction.fire").assertIsFocused()
        rule.runOnIdle { reactions.value = listOf(choices.first(), choices.last().copy(disabled = true), OuroRingReaction("heart", "Heart", "\u2764\uFE0F", mine = true)) }
        rule.onNodeWithTag("reaction.heart").assertIsFocused()
        rule.runOnIdle { reactions.value = listOf(choices.first()) }
        rule.onNodeWithTag("reaction.hands").assertIsFocused()
        rule.runOnIdle { reactions.value = listOf(choices.first().copy(disabled = true)) }
        rule.onNodeWithTag("reaction-ring.close").assertIsFocused()
        rule.runOnIdle { reactions.value = emptyList() }
        rule.onNodeWithTag("reaction-ring.close").assertIsFocused().performClick()
    }

    @Test
    fun disabled_ring_shuts_and_does_not_reopen_when_enabled_or_when_the_tree_requests_open() {
        val disabled = mutableStateOf(false)
        lateinit var mode: InputModeManager
        rule.setContent {
            mode = LocalInputModeManager.current
            OuroTheme {
                androidx.compose.foundation.layout.Column {
                    OuroReactionRing("React", choices, {}, Modifier.testTag("trigger"), disabled = disabled.value)
                    OuroButton("Next", {}, Modifier.testTag("next"))
                }
            }
        }
        rule.runOnIdle { mode.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithTag("trigger").performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        rule.onNodeWithTag("trigger").performKeyInput { pressKey(Key.Spacebar) }
        rule.onNodeWithTag("reaction.fire").assertIsFocused()
        rule.runOnIdle { disabled.value = true }
        rule.onNodeWithTag("reaction-ring.window").assertDoesNotExist()
        rule.onNodeWithTag("next").assertIsFocused()
        rule.runOnIdle { disabled.value = false }
        rule.onNodeWithTag("reaction-ring.window").assertDoesNotExist()
    }

    @Test
    fun initially_disabled_ring_stays_shut_when_enabled() {
        val disabled = mutableStateOf(true)
        rule.setContent { OuroTheme { OuroReactionRing("React", choices, {}, open = true, disabled = disabled.value) } }
        rule.onNodeWithTag("reaction-ring.window").assertDoesNotExist()
        rule.runOnIdle { disabled.value = false }
        rule.onNodeWithTag("reaction-ring.window").assertDoesNotExist()
    }

    @Test
    fun outside_touch_closes_without_pressing_the_control_behind_it() {
        val calls = mutableListOf<String>()
        rule.setContent {
            OuroTheme {
                Box(Modifier.fillMaxSize()) {
                    OuroButton("Behind", { calls += "behind" }, Modifier.align(Alignment.BottomEnd))
                    OuroReactionRing("React", choices, { calls += it }, Modifier.testTag("trigger"))
                }
            }
        }
        rule.onNodeWithTag("trigger").performTouchInput { click() }
        rule.onNodeWithTag("reaction-ring.disc").performTouchInput { click() }
        rule.onNodeWithTag("reaction-ring.window").assertExists()
        assertTrue(calls.isEmpty())
        rule.onNodeWithTag("reaction-ring.outside").performTouchInput { click(Offset(width - 10f, height - 10f)) }
        rule.onNodeWithTag("reaction-ring.window").assertDoesNotExist()
        assertTrue(calls.isEmpty())
    }

    @Test
    fun too_many_reactions_wrap_and_scroll_to_the_last_choice_without_art() {
        val calls = mutableListOf<String>()
        val many = (0 until 80).map { OuroRingReaction("r$it", "Reaction $it", "+") }
        rule.setContent { OuroTheme { OuroReactionRing("React", many, { calls += it }, open = true, centre = { BasicText("Art") }) } }
        rule.onNodeWithTag("reaction-ring.panel").assertExists()
        rule.onNodeWithTag("reaction-ring.disc").assertDoesNotExist()
        rule.onNodeWithText("Art").assertDoesNotExist()
        rule.onNodeWithTag("reaction.r79").performScrollTo().performClick()
        assertEquals(listOf("r79"), calls)
    }

    @Test
    fun phone_disc_and_large_text_panel_are_drawn_in_each_theme() {
        val dark = mutableStateOf(false)
        val contrast = mutableStateOf(false)
        val scale = mutableStateOf(1f)
        val direction = mutableStateOf(LayoutDirection.Ltr)
        val four = choices + listOf(OuroRingReaction("smile", "Smile", "\uD83D\uDE03"), OuroRingReaction("heart", "Heart", "\u2764\uFE0F"))
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale.value), LocalLayoutDirection provides direction.value) {
                OuroTheme(dark = dark.value, increasedContrast = contrast.value) {
                    OuroReactionRing("React", four, {}, open = true, centre = { BasicText("Art", style = TextStyle(color = Ouro.look.colors.foreground)) })
                }
            }
        }
        val folder = File("build/ouro").also { it.mkdirs() }
        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) for ((name, d, c) in listOf(Triple("light", false, false), Triple("dark", true, false), Triple("contrast", false, true), Triple("contrast-dark", true, true))) {
            rule.runOnIdle { dark.value = d; contrast.value = c; scale.value = 1f; direction.value = dir }
            val disc = rule.onNodeWithTag("reaction-ring.disc").fetchSemanticsNode().boundsInRoot
            val window = rule.onNodeWithTag("reaction-ring.window").fetchSemanticsNode().boundsInRoot
            assertTrue(disc.left >= window.left && disc.top >= window.top && disc.right <= window.right && disc.bottom <= window.bottom)
            val first = rule.onNodeWithTag("reaction.hands").fetchSemanticsNode().boundsInRoot
            val last = rule.onNodeWithTag("reaction.smile").fetchSemanticsNode().boundsInRoot
            assertTrue(first.center.y < disc.center.y && last.center.y > disc.center.y)
            assertEquals(first.center.x, last.center.x, 1f)
            assertTrue(rule.onNodeWithTag("reaction.fire").fetchSemanticsNode().boundsInRoot.center.x > disc.center.x)
            assertTrue(rule.onNodeWithTag("reaction.heart").fetchSemanticsNode().boundsInRoot.center.x < disc.center.x)
            File(folder, "reaction-ring-$name-${dir.name.lowercase()}.png").outputStream().use { out ->
                assertTrue(rule.onNodeWithTag("reaction-ring.window").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, out))
            }
        }
        rule.runOnIdle { scale.value = 3f }
        rule.onNodeWithTag("reaction-ring.panel").assertExists()
        rule.onNodeWithTag("reaction-ring.disc").assertDoesNotExist()
        rule.onNodeWithTag("reaction.fire").assertIsFocused()
        val enlarged = rule.onNodeWithTag("reaction.hands").fetchSemanticsNode().boundsInRoot
        assertEquals(300f, enlarged.width, 1f)
        assertEquals(300f, enlarged.height, 1f)
        File(folder, "reaction-ring-large-text.png").outputStream().use { out ->
            assertTrue(rule.onNodeWithTag("reaction-ring.window").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, out))
        }
    }
}
