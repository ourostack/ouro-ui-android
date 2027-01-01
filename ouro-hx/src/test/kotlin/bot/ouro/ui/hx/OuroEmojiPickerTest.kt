package bot.ouro.ui.hx

import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.performClick
import androidx.emoji2.emojipicker.EmojiPickerView
import bot.ouro.ui.hx.composed.OuroScreenRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class OuroEmojiPickerTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun tree(pictures: Boolean = false) = mapOf(
        "id" to "page",
        "component" to "Stack",
        "props" to emptyMap<String, Any?>(),
        "children" to listOf(
            mapOf(
                "id" to "picker",
                "component" to "Screen.EmojiPicker",
                "props" to mapOf("label" to "Add a reaction", "pictures" to pictures),
                "children" to emptyList<Any?>(),
            ),
        ),
    )

    private fun pickerInActivity(): EmojiPickerView? {
        var picker: EmojiPickerView? = null
        rule.runOnIdle {
            picker = rule.activity.window.decorView.descendants().filterIsInstance<EmojiPickerView>().firstOrNull()
        }
        return picker
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until this@descendants.childCount) yieldAll(this@descendants.getChildAt(index).descendants())
        }
    }

    private fun show(pictures: Boolean = false, onEvent: (OuroScreenEvent) -> Unit) {
        rule.setContent { OuroTheme { OuroScreen(OuroScreenRules.screenCatalog(), tree(pictures), onEvent = onEvent) } }
    }

    @Test
    fun android_picker_uses_a_dynamic_grid_and_48dp_category_and_emoji_targets() {
        show(onEvent = {})
        rule.waitUntil(10_000) {
            pickerInActivity()?.let { picker ->
                val views = emojiPickerRecyclerViews(picker)
                views.size == 2 && views[0].childCount > 0 && views[1].childCount > 0 &&
                    views[0].height > 0 && views[1].height > 0
            } == true
        }
        val picker = checkNotNull(pickerInActivity())
        val density = picker.resources.displayMetrics.density
        val grid = emojiPickerRecyclerViews(picker)
        assertEquals(2, grid.size)
        assertEquals((picker.width / density / 50f).toInt().coerceAtLeast(1), picker.emojiGridColumns)
        assertTrue(grid[0].height / density >= 48f)
        val categories = (0 until grid[0].childCount).map { grid[0].getChildAt(it) }
        assertTrue(categories.all { it.width / density >= 48f && it.height / density >= 48f })
        val emojiButtons = (0 until grid[1].childCount).map { grid[1].getChildAt(it) }.filter { it.isClickable }
        assertTrue(emojiButtons.isNotEmpty())
        assertTrue(emojiButtons.all { it.width / density >= 48f && it.height / density >= 48f })
        rule.runOnIdle { assertTrue(emojiButtons.first().requestFocus()) }
        assertTrue(emojiButtons.first().foreground is GradientDrawable)
    }

    @Test
    fun choosing_an_emoji_sends_one_pick_and_closes_even_when_pictures_are_enabled() {
        val events = mutableListOf<OuroScreenEvent>()
        show(pictures = true) { events += it }
        rule.waitUntil(10_000) {
            pickerInActivity()?.let { picker ->
                emojiPickerRecyclerViews(picker).getOrNull(1)?.let { body ->
                    (0 until body.childCount).any { body.getChildAt(it).isClickable && !body.getChildAt(it).contentDescription.isNullOrBlank() }
                } == true
            } == true
        }
        val body = emojiPickerRecyclerViews(checkNotNull(pickerInActivity()))[1]
        val emoji = (0 until body.childCount).map { body.getChildAt(it) }.first { it.isClickable && !it.contentDescription.isNullOrBlank() }
        rule.runOnIdle { assertTrue(emoji.performClick()) }
        rule.waitUntil(5_000) { events.size == 1 }
        assertEquals("pick", events.single().name)
        assertTrue(events.single().value["emoji"] is String)
        rule.onNodeWithTag("emoji-picker.close").assertDoesNotExist()
    }

    @Test
    fun a_refused_pick_reopens_the_picker_but_close_sends_only_close() {
        val state = OuroScreenState()
        val events = mutableListOf<OuroScreenEvent>()
        rule.setContent {
            OuroTheme {
                OuroScreen(OuroScreenRules.screenCatalog(), tree(), onEvent = {
                    events += it
                    if (it.name == "pick") state.refuse(it.id)
                }, state = state)
            }
        }
        rule.waitUntil(10_000) {
            pickerInActivity()?.let { picker ->
                emojiPickerRecyclerViews(picker).getOrNull(1)?.let { body -> (0 until body.childCount).any { body.getChildAt(it).isClickable } } == true
            } == true
        }
        val body = emojiPickerRecyclerViews(checkNotNull(pickerInActivity()))[1]
        val emoji = (0 until body.childCount).map { body.getChildAt(it) }.first { it.isClickable }
        rule.runOnIdle { assertTrue(emoji.performClick()) }
        rule.waitUntil(5_000) { state.refused["picker"] == 1 }
        rule.onNodeWithTag("emoji-picker.close").assertExists()
        assertEquals("pick", events.single().name)

        rule.onNodeWithTag("emoji-picker.close").performClick()
        rule.waitUntil(5_000) { events.size == 2 }
        assertEquals(listOf("pick", "close"), events.map { it.name })
        rule.onNodeWithTag("emoji-picker.close").assertDoesNotExist()
    }

    @Test
    fun picker_pane_uses_its_label_and_the_localized_close_name() {
        rule.setContent { OuroTheme { OuroEmojiPicker("Ajouter une réaction", "Fermer", 0, onPick = {}, onClose = {}) } }
        val pane = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes().single()
        assertEquals("Ajouter une réaction", pane.config.getOrNull(SemanticsProperties.PaneTitle))
        rule.onNodeWithText("Fermer").assertExists()
        rule.onNodeWithTag("emoji-picker.close").assertExists()
    }
}
