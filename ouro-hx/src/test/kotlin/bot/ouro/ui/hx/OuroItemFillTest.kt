// A row in a colour of the app's own (core's standard/hx/fills.md): at one pixel a dp, so a dp is a place in the picture.
package bot.ouro.ui.hx

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import bot.ouro.ui.hx.composed.ComposedNode
import bot.ouro.ui.hx.composed.OuroScreenRules
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val GREEN = "#4eac63"
private const val DARK_GREEN = "#51554d"

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h7000dp-mdpi")
class OuroItemFillTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var modes: InputModeManager

    private fun show(dark: Boolean = false, increasedContrast: Boolean = false, rows: @Composable () -> Unit) = rule.setContent {
        modes = LocalInputModeManager.current
        OuroTheme(LIGHT.theme, dark = dark, increasedContrast = increasedContrast, reduceMotion = true) {
            Box(Modifier.fillMaxSize().background(Ouro.look.colors.background)) { Column(Modifier.testTag("page").padding(20.dp).width(340.dp)) { rows() } }
        }
    }

    private fun picture(tag: String): PixelMap = rule.onNodeWithTag(tag, useUnmergedTree = true).captureToImage().toPixelMap()
    private fun fill(of: String, moreContrast: Boolean = false) = OuroFillColors.of(of, moreContrast)
    private fun color(hex: String) = OuroFillColors.color(hex)
    private fun near(a: Color, b: Color) = abs(a.red - b.red) < 0.02f && abs(a.green - b.green) < 0.02f && abs(a.blue - b.blue) < 0.02f
    private fun assertColor(what: String, expected: Color, actual: Color) = assertTrue("$what: expected ${OuroColor.hex(expected)}, got ${OuroColor.hex(actual)}", near(expected, actual))

    /** The colours here that aren't the two, nor an edge's blend of them. */
    private fun strays(map: PixelMap, fill: Color, words: Color): Set<String> {
        val out = mutableSetOf<String>()
        for (y in 0 until map.height) for (x in 0 until map.width) {
            val p = map[x, y]
            val t = listOf(fill.red to words.red, fill.green to words.green, fill.blue to words.blue).zip(listOf(p.red, p.green, p.blue))
                .maxBy { (ends, _) -> abs(ends.first - ends.second) }.let { (ends, at) -> (at - ends.first) / (ends.second - ends.first) }
            fun mix(a: Float, b: Float) = a + (b - a) * t
            if (!near(p, Color(mix(fill.red, words.red).coerceIn(0f, 1f), mix(fill.green, words.green).coerceIn(0f, 1f), mix(fill.blue, words.blue).coerceIn(0f, 1f)))) out += OuroColor.hex(p)
        }
        return out
    }

    @Composable
    private fun Everything(tag: String, fill: String) = OuroItem(
        "Maya", Modifier.testTag(tag), description = "6 minutes ago", mediaSize = OuroMediaSize.Icon, fill = fill,
        media = { Box(Modifier.size(20.dp).background(LocalOuroContentColor.current)) },
        actions = { OuroReactionRing("React", emptyList(), {}) },
        content = {
        for (tone in OuroTone.entries) {
            for (variant in OuroVariant.entries) {
                    if (variant != OuroVariant.Plain) OuroBadge("New", tone = tone, variant = variant)
                    OuroButton("Like", onPress = {}, tone = tone, variant = variant)
                }
                if (tone != OuroTone.Secondary) OuroSeparator(label = "or", tone = tone)
            }
            OuroButton("Off", onPress = {}, enabled = false)
            OuroButton("Busy", onPress = {}, busy = true)
            OuroSelect("Course", null, {}, listOf(OuroSelectOption("soup", "Soup")), placeholder = "Choose one", error = "Choose a course.")
            OuroTextField("Note", "", {}, placeholder = "Write one")
            OuroCheckbox("Vegan", true, {})
            OuroSwitch("Remind me", true, {})
            for (frame in OuroFrame.entries) OuroCard(title = "Soup night", description = "Bring a bowl", variant = frame, action = { OuroButton("Edit", onPress = {}) }) {
                OuroBadge("Vegan", tone = OuroTone.Success)
                OuroButton("Like", onPress = {}, variant = OuroVariant.Outline)
                OuroCard(title = "Inside") { OuroBadge("3", tone = OuroTone.Destructive) }
            }
            OuroItem("Inside", Modifier.testTag("$tag-inside"), mediaSize = OuroMediaSize.Icon, media = { Box(Modifier.testTag("$tag-tile").fillMaxSize()) }, onPress = {})
            },
    )

    private fun onlyTwoColours(dark: Boolean, increasedContrast: Boolean) {
        show(dark, increasedContrast) { Everything("light", GREEN); Everything("dark", DARK_GREEN) }
        for ((tag, hex) in listOf("light" to GREEN, "dark" to DARK_GREEN)) {
            val two = fill(hex, increasedContrast)
            assertEquals("$tag row", emptySet<String>(), strays(picture(tag), color(two.fill), color(two.words)))
        }
    }

    @Test
    fun everything_on_a_row_is_in_its_two_colours() = onlyTwoColours(dark = false, increasedContrast = false)

    @Test
    fun and_in_dark_with_more_contrast() = onlyTwoColours(dark = true, increasedContrast = true)

    @Test
    fun an_apps_screen_gives_its_row_and_its_own_part_the_two_colours() {
        fun node(id: String, kind: String, props: Map<String, Any?>, vararg children: ComposedNode) = ComposedNode(id, kind, props, children.toList())
        val catalog = OuroScreenRules.screenCatalog(mapOf("App.Note" to mapOf("description" to "A note.", "props" to emptyMap<String, Any>())))
        val row = node(
            "maya", "Screen.Item", mapOf("title" to "Maya", "fill" to GREEN),
            node("words", "Text", mapOf("text" to "A quiet one.", "tone" to "muted")), node("note", "App.Note", emptyMap()),
            node("list", "List", mapOf("items" to listOf("Rice", "Beans"))), node("line", "Separator", emptyMap()),
            node("alert", "Alert", mapOf("title" to "Nearly full", "text" to "Two places left.", "tone" to "warning")),
        )
        val parts: Map<String, ScreenPartRenderer> = mapOf("App.Note" to { Box(Modifier.size(40.dp).background(Ouro.look.colors.primary)) })
        show { Box(Modifier.testTag("row")) { OuroScreen(catalog, row, parts, onEvent = {}, onProblems = { assertEquals(emptyList<Any>(), it) }) } }
        assertEquals(emptySet<String>(), strays(picture("row"), color(GREEN), Color.Black))
        val alert = parseOuroReport(rule.onNodeWithText("Nearly full", useUnmergedTree = false).fetchSemanticsNode().config[OuroReport])
        assertEquals(listOf(OuroColor.hex(color(GREEN)), OuroColor.hex(color(GREEN)), OuroColor.hex(Color.Black)), listOf(alert["label"], alert["text"], alert["behind"]))
    }

    @Test
    fun a_surface_swaps_the_two_and_one_in_it_swaps_them_back() {
        show {
            OuroItem("Leo", Modifier.testTag("row"), fill = DARK_GREEN, mediaSize = OuroMediaSize.Icon, media = { Box(Modifier.testTag("tile").fillMaxSize()) }, content = {
                OuroBadge("New", Modifier.testTag("badge"), variant = OuroVariant.Soft)
                OuroCard(Modifier.testTag("card"), title = "Soup") {
                    OuroBadge("Vegan", Modifier.testTag("inner"))
                    OuroButton("Like", onPress = {}, Modifier.testTag("like"), variant = OuroVariant.Outline)
                }
            })
        }
        fun colours(tag: String, words: String = "label", behind: String = "behind") = parseOuroReport(rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[OuroReport]).let { it[words] to it[behind] }
        val fill = OuroColor.hex(color(DARK_GREEN))
        val words = OuroColor.hex(Color.White)
        assertEquals(words to fill, colours("row", "title", "surface"))
        assertEquals(words to fill, colours("row", "description", "surface"))
        assertEquals(fill to words, colours("badge"))
        assertEquals(fill to words, colours("card", "title", "surface"))
        assertEquals(words to fill, colours("inner"))
        assertEquals(fill to words, colours("like"))
        assertColor("tile", Color.White, picture("tile")[2, 20])
    }

    @Test
    fun a_plain_row_is_filled_into_its_corners_and_an_outline_one_has_no_border() {
        show(dark = true) {
            OuroItem("Maya", Modifier.testTag("plain"), fill = GREEN)
            OuroItem("Leo", Modifier.testTag("outline"), variant = OuroFrame.Outline, fill = GREEN)
        }
        val plain = picture("plain")
        assertColor("corner", color(GREEN), plain[0, 0])
        assertColor("other corner", color(GREEN), plain[plain.width - 1, plain.height - 1])
        val outline = picture("outline")
        assertTrue("its corner is round", !near(color(GREEN), outline[0, 0]))
        assertColor("its edge", color(GREEN), outline[0, outline.height / 2])
        for ((tag, name) in listOf("plain" to "Maya", "outline" to "Leo")) assertEquals(
            16f, (rule.onNodeWithText(name, useUnmergedTree = true).getUnclippedBoundsInRoot().left - rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().left).value, 0.5f,
        )
    }

    @Test
    fun under_a_pointer_the_row_takes_its_shade_and_a_control_an_edge() {
        show { OuroItem("Maya", Modifier.testTag("row"), fill = GREEN, onPress = {}, content = { OuroButton("Like", onPress = {}, Modifier.testTag("like")); OuroSelect("Course", null, {}, emptyList(), Modifier.testTag("select"), placeholder = "Choose one") }) }
        rule.onNodeWithTag("row").performMouseInput { moveTo(topLeft + Offset(3f, 3f)) }
        rule.waitForIdle()
        assertColor("row", color(fill(GREEN).hover), picture("row")[1, 1])
        val select = picture("select")
        assertColor("an outlined control on it", color(fill(GREEN).hover), select[select.width - 60, select.height - 10])
        rule.onNodeWithTag("like").performMouseInput { moveTo(center) }
        rule.waitForIdle()
        val like = picture("like")
        assertColor("edge", color(GREEN), like[1, like.height / 2])
        assertColor("inside the edge", Color.Black, like[4, like.height / 2])
    }

    @Test
    fun keyboard_focus_is_a_ring_outside_a_control_and_inside_the_row() {
        show { OuroItem("Maya", Modifier.testTag("row"), fill = GREEN, onPress = {}, content = { OuroButton("Like", onPress = {}, Modifier.testTag("like")); OuroSelect("Course", null, {}, emptyList(), Modifier.testTag("select"), placeholder = "Choose one") }) }
        rule.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithTag("like").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        val row = rule.onNodeWithTag("row").getUnclippedBoundsInRoot()
        val like = rule.onNodeWithTag("like", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val left = (like.left - row.left).value.toInt()
        val middle = ((like.top + like.bottom) / 2 - row.top).value.toInt()
        val around = picture("row")
        assertColor("ring", Color.Black, around[left - 3, middle])
        assertColor("gap", color(GREEN), around[left - 1, middle])
        assertColor("button", Color.Black, around[left + 1, middle])
        rule.onNodeWithTag("row").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        val own = picture("row")
        assertColor("the row's ring", Color.Black, own[1, middle])
        assertColor("inside it", color(GREEN), own[4, middle])
    }

    @Test
    fun a_field_under_a_pointer_has_an_edge() {
        show { OuroItem("Maya", fill = GREEN, content = {
            for (kind in OuroTextFieldVariant.entries) OuroTextField("Note", "", {}, Modifier.testTag(kind.name), hideLabel = true, variant = kind)
        }) }
        for (kind in OuroTextFieldVariant.entries) {
            rule.onNodeWithTag(kind.name, useUnmergedTree = true).performMouseInput { moveTo(center) }
            rule.waitForIdle()
            val field = picture(kind.name)
            assertColor(kind.name, Color.Black, field[1, field.height / 2])
            assertColor("inside it", color(GREEN), field[4, field.height / 2])
        }
    }

    @Test
    fun a_table_and_a_composer_have_no_third_colour_when_used() {
        show {
            OuroItem("Maya", Modifier.testTag("row"), fill = GREEN, onPress = {}, content = {
                OuroTable("Pantry", listOf("Food", "Amount"), listOf(listOf("Rice", "2"), listOf("Beans", "3")), Modifier.testTag("table"), striped = true)
                OuroComposer("Message", "Hello", {}, {}, Modifier.testTag("composer"))
            })
        }
        rule.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithContentDescription("Send").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals(emptySet<String>(), strays(picture("composer"), color(GREEN), Color.Black))
        rule.onNodeWithTag("row").performMouseInput { moveTo(topLeft + Offset(3f, 3f)) }
        rule.waitForIdle()
        assertEquals(emptySet<String>(), strays(picture("table"), color(fill(GREEN).hover), Color.Black))
    }

    @Test
    fun a_fill_that_comes_while_a_control_has_focus_shows_it() {
        var fill by mutableStateOf<String?>(null)
        show { OuroItem("Maya", Modifier.testTag("row"), fill = fill, content = { OuroButton("Like", onPress = {}, Modifier.testTag("like")) }) }
        rule.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithTag("like").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        fill = GREEN
        rule.waitForIdle()
        val like = rule.onNodeWithTag("like", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val row = rule.onNodeWithTag("row").getUnclippedBoundsInRoot()
        assertColor("ring", Color.Black, picture("row")[(like.left - row.left).value.toInt() - 3, ((like.top + like.bottom) / 2 - row.top).value.toInt()])
    }

    @Test
    fun an_item_in_a_filled_row_has_a_tile_and_shows_it_is_used() {
        show { Everything("row", GREEN) }
        assertColor("tile", Color.Black, picture("row-tile")[2, 20])
        rule.onNodeWithTag("row-inside").performMouseInput { moveTo(center) }
        rule.waitForIdle()
        val inside = picture("row-inside")
        assertColor("edge", Color.Black, inside[1, inside.height / 2])
        assertColor("no other shade", color(GREEN), inside[6, inside.height / 2])
    }

    @Test
    fun a_filled_item_inside_a_row_leaves_the_lists_lines() {
        show {
            OuroItemGroup {
                item { OuroItem("One", Modifier.testTag("one"), content = { OuroItem("Inside", fill = GREEN) }) }
                item { OuroItem("Two", Modifier.testTag("two")) }
            }
        }
        assertEquals(1f, (rule.onNodeWithTag("two").getUnclippedBoundsInRoot().top - rule.onNodeWithTag("one").getUnclippedBoundsInRoot().bottom).value)
    }

    @Test
    fun a_list_draws_no_line_beside_a_filled_row_and_draws_it_again_when_the_colour_goes() {
        var fill by mutableStateOf<String?>(GREEN)
        show {
            OuroItemGroup {
                item { OuroItem("One", Modifier.testTag("one")) }
                item { OuroItem("Two", Modifier.testTag("two"), fill = fill) }
                item { OuroItem("Three", Modifier.testTag("three")) }
                item { OuroItem("Four", Modifier.testTag("four")) }
            }
        }
        fun gaps() = listOf("one", "two", "three", "four").map { rule.onNodeWithTag(it).getUnclippedBoundsInRoot() }.zipWithNext { a, b -> (b.top - a.bottom).value }
        assertEquals(listOf(0f, 0f, 1f), gaps())
        fill = null
        rule.waitForIdle()
        assertEquals(listOf(1f, 1f, 1f), gaps())
    }

    @Test
    fun what_opens_over_the_page_keeps_the_themes_colours() {
        lateinit var theme: OuroLook
        val seen = mutableListOf<Triple<OuroLook, Color, Color>>()
        @Composable fun See() { val now = Triple(Ouro.look, Ouro.surface, LocalOuroContentColor.current); seen += now }
        show {
            theme = Ouro.look
            OuroItem("Maya", fill = GREEN, actions = { OuroReactionRing("React", listOf(OuroRingReaction("cheer", "Raised hands", "🙌")), {}, centre = { See() }) }, content = {
                OuroDialog(true, {}, "Soup night") { See() }
            })
        }
        rule.waitForIdle()
        assertEquals(1, seen.map { it.first }.distinct().size)
        assertEquals(theme, seen.first().first)
        assertEquals(theme.colors.popover, seen.first().second)
        seen.clear()
        rule.onNodeWithContentDescription("React").performSemanticsAction(SemanticsActions.Expand)
        rule.waitForIdle()
        assertEquals(Triple(theme, theme.colors.background, Color.Unspecified), seen.last())
    }

    @Test
    fun a_rows_menu_button_is_in_the_colour_of_its_words() {
        show { OuroSwipeActions("Lunch plans", Modifier.testTag("swipe"), trailing = listOf(OuroSwipeAction("Delete") {})) { OuroItem("Lunch plans", fill = DARK_GREEN) } }
        rule.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithContentDescription("Actions for Lunch plans").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        val row = picture("swipe")
        assertEquals(emptySet<String>(), strays(row, color(DARK_GREEN), Color.White))
        assertColor("its middle dot", Color.White, row[row.width - 24, row.height / 2])
    }
}
