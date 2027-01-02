// Every component refuses a name nobody can hear or say as it is drawn (name.well-formed): each is drawn once with a good
// name, and once with an arrow in its place, which must throw with core's words and the fix.
package bot.ouro.ui.hx

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OuroNamesTest(private val part: String) {
    companion object {
        private val parts: Map<String, @Composable (String) -> Unit> = mapOf(
            "OuroButton name" to { OuroButton(it, {}) },
            "OuroBadge name" to { OuroBadge(it) },
            "OuroCard name" to { OuroCard(title = it) },
            "OuroPageHeader name" to { OuroPageHeader(it) },
            "OuroItem name" to { OuroItem(it) },
            "OuroUpdateSurface appName" to { OuroUpdateSurface(OuroUpdate(it, OuroUpdateState.Current)) },
            "OuroCheckbox name" to { OuroCheckbox(it, false, {}) },
            "OuroSwitch name" to { OuroSwitch(it, false, {}) },
            "OuroTextField name" to { OuroTextField(it, "", {}) },
            "OuroField name" to { n -> OuroField(n) { m, on -> FieldTextBox(m, on) } },
            "OuroSelect name" to { OuroSelect(it, null, {}, COURSES) },
            "OuroRing name" to { OuroRing(it, null, {}, listOf(OuroRingOption("s", "Small"), OuroRingOption("m", "Medium"))) },
            "OuroRing option" to { OuroRing("Size", null, {}, listOf(OuroRingOption("s", "Small"), OuroRingOption("m", it))) },
            "OuroSeparator name" to { OuroSeparator(label = it) },
            "OuroItemGroup name" to { n -> OuroItemGroup(n) { item { OuroItem("Miso soup") } } },
            "OuroDialog name" to { OuroDialogPanel(it, false, null, "Close", {}) },
            "OuroDialog closeLabel" to { OuroDialogPanel("Edit recipe", false, null, it, {}) },
            "OuroConfirmDialog name" to { OuroConfirmPanel(it, null, "Delete", "Cancel", OuroTone.Primary, false, {}, {}) },
            "OuroTabs name" to { OuroTabs(it, "a", {}, listOf(OuroTab("a", "Method"))) },
            "OuroTabs tab" to { OuroTabs("Recipe", "a", {}, listOf(OuroTab("a", it))) },
            "OuroTabBar name" to { OuroTabBar(it, null, {}, listOf(OuroBarItem("Home") {}, OuroBarItem("Recipes") {})) },
            "OuroTabBar tab" to { OuroTabBar("Main", null, {}, listOf(OuroBarItem("Home") {}, OuroBarItem(it) {})) },
            "OuroSidebar name" to { OuroSidebar(it, null, {}, listOf(OuroSidebarSection(null, listOf(OuroSidebarItem("Recipes", {}))))) },
            "OuroSidebar item" to { OuroSidebar("Main", null, {}, listOf(OuroSidebarSection(null, listOf(OuroSidebarItem(it, {}))))) },
            "OuroSwipeActions name" to { OuroSwipeActions(it) { BasicText("Lunch") } },
            "OuroSwipeActions actionsLabel" to { OuroSwipeActions("Lunch", actionsLabel = it) { BasicText("Lunch") } },
            "OuroSwipeActions action" to { OuroSwipeActions("Lunch", trailing = listOf(OuroSwipeAction(it) {})) { BasicText("Lunch") } },
            "OuroReorderable name" to { OuroReorderable(it, listOf(OuroReorderRow("a", "Intro") { BasicText("Intro") })) },
            "OuroConversationList name" to { OuroConversationList(it, emptyList()) },
            "OuroConversationList moreLabel" to { OuroConversationList("Conversations", emptyList(), moreLabel = it) },
            "OuroConversationList section" to { OuroConversationList("Conversations", emptyList(), sections = listOf(OuroConversationSection("a", it, emptyList()))) },
            "OuroPicture name" to { OuroPicture(it, "a.png", "👀") },
            "OuroReactionBar name" to { OuroReactionBar(emptyList(), {}, label = it) },
            "OuroReactionBar reaction" to { OuroReactionBar(listOf(OuroReaction("like", "👍", it, 1)), {}) },
            "OuroMessageList name" to { OuroMessageList(it, emptyList()) },
            "OuroMessageList olderLabel" to { OuroMessageList("Team chat", emptyList(), olderLabel = it) },
            "OuroComposer name" to { OuroComposer(it, "", {}, {}) },
            "OuroComposer sendLabel" to { OuroComposer("Message Mia", "", {}, {}, sendLabel = it) },
            "OuroTable name" to { OuroTable(it, listOf("Recipe"), emptyList()) },
        )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun parts(): List<Array<Any>> = parts.keys.map { arrayOf<Any>(it) }
    }

    @get:Rule
    val rule = createComposeRule()

    private fun draw(name: String) = rule.setContent { OuroTheme(LIGHT.theme, dark = false, increasedContrast = false, reduceMotion = false) { parts.getValue(part)(name) } }

    @Test
    fun words_are_drawn() {
        draw("Lunch plans")
        rule.waitForIdle()
    }

    @Test
    fun an_arrow_is_refused_with_the_fix() {
        val (control, field) = part.split(" ")
        val said = assertThrows(IllegalArgumentException::class.java) { draw("→"); rule.waitForIdle() }.message.orEmpty()
        assertEquals("The $field of this $control, \"→\", ${OuroAccessibleName.fault("→")}", said)
        assertTrue(said, said.contains("Fix: "))
    }
}
