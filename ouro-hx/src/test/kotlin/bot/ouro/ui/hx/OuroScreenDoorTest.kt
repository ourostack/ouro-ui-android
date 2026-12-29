package bot.ouro.ui.hx

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import bot.ouro.ui.hx.composed.OuroScreenRules
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** What passes between an app and its screen beside the tree: events with the tree they were drawn from, refusals and the focus. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OuroScreenDoorTest {
    @get:Rule
    val rule = createComposeRule()

    private val shape = mapOf(
        "description" to "A box to write in.",
        "namedBy" to "label",
        "props" to mapOf(
            "label" to mapOf("description" to "Its name.", "required" to true, "type" to mapOf("kind" to "string")),
            "disabled" to mapOf("description" to "It takes nothing.", "type" to mapOf("kind" to "boolean", "default" to false)),
        ),
        "events" to mapOf(
            "submit" to mapOf("description" to "A person sent it."),
            "change" to mapOf(
                "description" to "A person typed.",
                "value" to mapOf(
                    "text" to mapOf("description" to "The words.", "type" to "string"),
                    "edit" to mapOf("description" to "Which edit it is.", "type" to "number"),
                ),
            ),
        ),
    )
    private val catalog = OuroScreenRules.screenCatalog(mapOf("App.Box" to shape))
    private val parts: Map<String, ScreenPartRenderer> = mapOf(
        "App.Box" to {
            Box(Modifier.testTag("box-$id").size(48.dp).focusRequester(focus).focusable())
            OuroButton("Send $id, refused $refused", onPress = { send("submit") })
            OuroButton("Type in $id", onPress = { send("change", mapOf("text" to "milk", "edit" to 1)) })
        },
    )

    private fun node(id: String, component: String, props: Map<String, Any?>, vararg children: Any?) =
        mapOf("id" to id, "component" to component, "props" to props, "children" to children.toList())
    private fun box(id: String, disabled: Boolean = false) = node(id, "App.Box", if (disabled) mapOf("label" to id, "disabled" to true) else mapOf("label" to id))
    private fun page(vararg children: Any?) = node("page", "Stack", emptyMap(), *children)

    @Test
    fun a_part_is_told_when_what_it_sent_is_refused_after_a_wait_or_by_the_app_later() {
        val state = OuroScreenState()
        val taken = mutableListOf<String>()
        val answered = CompletableDeferred<Unit>()
        var tree by mutableStateOf(page(box("a"), box("b")))
        rule.setContent {
            OuroTheme { OuroScreen(catalog, tree, parts, onEvent = { taken += it.id; if (it.id == "a") answered.await() }, state = state) }
        }
        rule.onNodeWithText("Send a, refused 0").performClick()
        rule.waitUntil(5_000) { taken == listOf("a") }
        rule.onNodeWithText("Send b, refused 0").performClick()
        tree = page(box("a"), box("b", disabled = true))
        rule.waitForIdle()
        answered.complete(Unit)
        rule.waitUntil(5_000) { state.refused["b"] == 1 }
        rule.onNodeWithText("Send b, refused 1").assertExists()
        assertEquals(listOf("a"), taken)

        rule.runOnIdle { state.refuse("a") }
        rule.onNodeWithText("Send a, refused 1").assertExists()
    }

    @Test
    fun the_last_good_screen_still_works_after_a_tree_that_was_refused() {
        val taken = mutableListOf<String>()
        var problems = emptyList<Any>()
        var tree by mutableStateOf(page(box("a")))
        rule.setContent { OuroTheme { OuroScreen(catalog, tree, parts, onEvent = { taken += it.id }, onProblems = { problems = it }) } }
        rule.runOnIdle { tree = page(node("a", "App.Nothing", emptyMap())) }
        rule.waitForIdle()
        assertEquals(1, problems.size)
        rule.onNodeWithText("Send a, refused 0").performClick()
        rule.waitUntil(5_000) { taken == listOf("a") }
    }

    @Test
    fun what_a_person_typed_in_a_field_that_has_gone_counts_once_and_a_press_there_does_not() {
        val state = OuroScreenState()
        val taken = mutableListOf<String>()
        val answered = CompletableDeferred<Unit>()
        var tree by mutableStateOf(page(box("a"), box("b")))
        rule.setContent {
            OuroTheme {
                OuroScreen(catalog, tree, parts, onEvent = { taken += "${it.name} ${it.id}"; if (it.id == "a") answered.await() }, state = state)
            }
        }
        rule.onNodeWithText("Send a, refused 0").performClick()
        rule.waitUntil(5_000) { taken.size == 1 }
        rule.onNodeWithText("Type in b").performClick()
        rule.onNodeWithText("Type in b").performClick()
        rule.onNodeWithText("Send b, refused 0").performClick()
        tree = page(box("a"))
        rule.waitForIdle()
        answered.complete(Unit)
        rule.waitUntil(5_000) { state.refused["b"] == 2 }
        assertEquals(listOf("submit a", "change b"), taken)
    }

    @Test
    fun the_focus_goes_to_a_part_the_new_tree_brings_and_is_not_taken_back_there_later() {
        val state = OuroScreenState()
        var tree by mutableStateOf(page(box("a")))
        rule.setContent { OuroTheme { OuroScreen(catalog, tree, parts, onEvent = {}, state = state) } }
        rule.runOnIdle {
            state.focus("b")
            tree = page(box("a"), box("b"))
        }
        rule.waitForIdle()
        rule.onNodeWithTag("box-b").assertIsFocused()
        rule.runOnIdle { state.focus("a") }
        rule.waitForIdle()
        rule.onNodeWithTag("box-a").assertIsFocused()
        rule.runOnIdle { tree = page(box("a")) }
        rule.waitForIdle()
        rule.runOnIdle { tree = page(box("a"), box("b")) }
        rule.waitForIdle()
        rule.onNodeWithTag("box-a").assertIsFocused()
    }

    @Test
    fun the_drawing_alone_hands_over_every_event_at_once_with_the_tree_the_person_saw() {
        val events = mutableListOf<OuroScreenEvent>()
        val first = page(box("a"))
        val second = page(box("a", disabled = true))
        var tree by mutableStateOf<Any>(first)
        rule.setContent { OuroTheme { OuroScreenDrawing(tree, parts, onEvent = { events += it }) } }
        rule.onNodeWithText("Send a, refused 0").performClick()
        rule.runOnIdle { tree = second }
        rule.waitForIdle()
        rule.onNodeWithText("Send a, refused 0").performClick()
        assertEquals(listOf("submit", "submit"), events.map { it.name })
        assertSame(first, events[0].drawn)
        assertSame(second, events[1].drawn)
    }
}
