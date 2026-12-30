// Which parts of a screen are drawn again when a new tree comes, which no agent tree shows.
package bot.ouro.ui.hx

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.composed.OuroScreenRules
import bot.ouro.ui.hx.composed.ScreenCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OuroScreenRedrawTest {
    @get:Rule
    val rule = createComposeRule()

    /** The parts drawn since [drawnBy] last looked, by id. */
    private val drawn = mutableListOf<String>()
    private val events = mutableListOf<OuroScreenEvent>()
    private val state = OuroScreenState()
    private val senders = mutableMapOf<String, OuroScreenPart>()
    private val parts: Map<String, ScreenPartRenderer> = mapOf(
        "App.Group" to {
            SideEffect { drawn += id }
            Column { children() }
        },
        // Its children are composed while it is measured, after the rest of the page.
        "App.Late" to { BoxWithConstraints { children() } },
        "App.Last" to {
            DisposableEffect(props["label"]) { onDispose { send("press") } }
            BasicText("${props["label"]}")
        },
        "App.Leaf" to {
            val part = this
            SideEffect {
                drawn += id
                senders[id] = part
            }
            OuroButton("${props["label"]}, refused $refused", onPress = { send("press") })
        },
    )
    private val picture: OuroComposedImage = { url, _, modifier ->
        SideEffect { drawn += url }
        Box(modifier)
    }

    private fun node(id: String, component: String, props: Map<String, Any?>, vararg children: Any?) =
        mapOf("id" to id, "component" to component, "props" to props, "children" to children.toList())
    private fun leaf(id: String, label: String = id) = node(id, "App.Leaf", mapOf("label" to label))
    private fun group(id: String, vararg children: Any?) = node(id, "App.Group", emptyMap(), *children)
    private fun image(id: String) = node(id, "Image", mapOf("url" to id, "description" to "A picture"))

    /** The tree as an app's rules send it: every time all new objects. */
    private fun sent(tree: Any?) = ComposedJson.parse(ComposedJson.stringify(tree))!!

    private var tree by mutableStateOf<Any>(Unit)

    private fun show(first: Any?, catalog: ScreenCatalog? = OuroScreenRules.screenCatalog(emptyMap())) {
        tree = sent(first)
        rule.setContent { OuroTheme { OuroScreenDrawing(tree, parts, onEvent = { events += it }, state = state, image = picture, catalog = catalog) } }
        rule.waitForIdle()
    }

    private fun drawnBy(change: () -> Unit): List<String> {
        drawn.clear()
        rule.runOnIdle(change)
        rule.waitForIdle()
        return drawn.sorted()
    }

    @Test
    fun a_new_tree_draws_only_the_part_that_changed_and_those_it_sits_in() {
        show(group("page", group("one", leaf("a"), leaf("b"), image("c")), group("two", leaf("d"), image("e"))))
        assertEquals(listOf("a", "b", "c", "d", "e", "one", "page", "two"), drawn.sorted())
        assertEquals(listOf("b", "one", "page"), drawnBy { tree = sent(group("page", group("one", leaf("a"), leaf("b", "B"), image("c")), group("two", leaf("d"), image("e")))) })
        rule.onNodeWithText("B, refused 0").assertExists()
        assertEquals("the same tree again", emptyList<String>(), drawnBy { tree = sent(group("page", group("one", leaf("a"), leaf("b", "B"), image("c")), group("two", leaf("d"), image("e")))) })
    }

    @Test
    fun a_part_that_comes_goes_or_moves_leaves_the_others_as_they_were() {
        show(group("page", group("one", leaf("a"), leaf("b")), leaf("z")))
        assertEquals(listOf("c", "one", "page"), drawnBy { tree = sent(group("page", group("one", leaf("a"), leaf("c"), leaf("b")), leaf("z"))) })
        assertEquals(listOf("one", "page"), drawnBy { tree = sent(group("page", group("one", leaf("c"), leaf("b")), leaf("z"))) })
        rule.onNodeWithText("a, refused 0").assertDoesNotExist()
        assertEquals(listOf("one", "page"), drawnBy { tree = sent(group("page", group("one", leaf("b"), leaf("c")), leaf("z"))) })
        fun top(words: String) = rule.onNodeWithText(words).getUnclippedBoundsInRoot().top
        assertTrue("the order didn't change", top("b, refused 0") < top("c, refused 0"))
    }

    @Test
    fun a_refusal_or_a_move_of_the_focus_draws_only_its_own_part_again() {
        show(group("page", leaf("a"), leaf("b"), node("c", "Screen.Button", mapOf("label" to "Save"))))
        assertEquals(listOf("a"), drawnBy { state.refuse("a") })
        rule.onNodeWithText("a, refused 1").assertExists()
        assertEquals(emptyList<String>(), drawnBy { state.focus("c") })
    }

    @Test
    fun a_part_that_was_not_drawn_again_sends_the_newest_tree() {
        show(group("page", leaf("a"), leaf("b")))
        rule.runOnIdle { tree = sent(group("page", leaf("a"), leaf("b", "B"))) }
        rule.waitForIdle()
        val newest = tree
        rule.onNodeWithText("a, refused 0").performClick()
        assertSame(newest, events.single().drawn)
    }

    @Test
    fun a_part_that_has_gone_or_changed_sends_the_last_tree_that_showed_it() {
        show(group("page", leaf("a"), leaf("b"), leaf("c")))
        rule.runOnIdle { tree = sent(group("page", leaf("a", "A"), leaf("b"), leaf("c", "C"))) }
        rule.waitForIdle()
        val held = tree
        val gone = senders.getValue("b")
        val changed = senders.getValue("c")
        rule.runOnIdle { tree = sent(group("page", leaf("a", "A"), leaf("c", "D"))) }
        rule.waitForIdle()
        rule.runOnIdle { tree = sent(group("page", leaf("a", "E"), leaf("c", "D"))) }
        rule.waitForIdle()
        rule.runOnIdle {
            gone.send("press")
            changed.send("press")
        }
        assertEquals(listOf("b", "c"), events.map { it.id })
        for (event in events) assertSame(event.id, held, event.drawn)
    }

    @Test
    fun what_a_part_sends_as_it_goes_is_about_the_tree_that_held_it_however_late_it_is_composed() {
        fun last(id: String, label: String = id) = node(id, "App.Last", mapOf("label" to label))
        show(group("page", node("late", "App.Late", emptyMap(), last("a"), last("b")), last("c")))
        val held = tree
        rule.runOnIdle { tree = sent(group("page", node("late", "App.Late", emptyMap(), last("b", "B")))) }
        rule.waitForIdle()
        assertEquals(listOf("a", "b", "c"), events.map { it.id }.sorted())
        for (event in events) assertSame(event.id, held, event.drawn)
    }

    @Test
    fun a_late_press_is_about_the_exact_part_the_person_saw_and_a_new_one_about_what_is_there_now() {
        fun page(label: String, exact: Boolean, within: String, id: String = "page") =
            node(id, "App.Group", emptyMap(), node("ask", within, mapOf("label" to label, "exact" to exact), leaf("yes")), leaf("other"))
        fun root(id: String, within: String) = node(id, within, mapOf("exact" to true), leaf("yes"), leaf("other"))
        for (within in listOf("App.Group", "App.Late")) for ((why, was, now) in listOf(
            Triple("changed", page("Delete 3", true, within), page("Delete 4", true, within)),
            Triple("became exact", page("Delete 3", false, within), page("Delete 3", true, within)),
            Triple("is no longer exact", page("Delete 3", true, within), page("Delete 3", false, within)),
            Triple("another root", root("ask1", within), root("ask2", within)),
        )) {
            if (tree == Unit) show(was) else rule.runOnIdle { tree = sent(was) }
            rule.waitForIdle()
            val seen = tree
            val early = senders.getValue("yes")
            rule.runOnIdle { tree = sent(now) }
            rule.waitForIdle()
            events.clear()
            rule.runOnIdle {
                early.send("press")
                senders.getValue("yes").send("press")
                senders.getValue("other").send("press")
            }
            assertSame("$within $why, from before", seen, events[0].drawn)
            assertSame("$within $why, now", tree, events[1].drawn)
            assertSame("$within $why, elsewhere", tree, events[2].drawn)
        }
    }

    @Test
    fun without_a_catalog_every_part_of_the_apps_own_is_drawn_again() {
        show(group("page", leaf("a"), leaf("b")), catalog = null)
        assertEquals(listOf("a", "b", "page"), drawnBy { tree = sent(group("page", leaf("a"), leaf("b", "B"))) })
    }
}
