// One test per case in core's Sheet spec (vendor/core/components/sheet.spec.json), so CI's result names every case and its
// outcome, as FormCaseTest does for the form components. The case is opened from the keyboard, and the agent tree TalkBack
// and agents read must be the one the case gives.
package bot.ouro.ui.hx

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import androidx.test.platform.app.InstrumentationRegistry
import bot.ouro.ui.hx.composed.ComposedJson
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalTestApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h1000dp")
class SheetCaseTest(private val id: String) {
    companion object {
        private fun cases() = ((ComposedJson.parse(File("../vendor/core/components/sheet.spec.json").readText()) as Map<*, *>)["cases"] as List<*>).map { it as Map<*, *> }

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun ids(): List<Array<Any>> = cases().map { arrayOf<Any>("sheet/${it["id"]}") }
    }

    @get:Rule
    val rule = createComposeRule()

    @Before
    fun a_keyboard_is_in_use() = InstrumentationRegistry.getInstrumentation().setInTouchMode(false)

    private fun roots() = rule.onAllNodes(isRoot()).fetchSemanticsNodes()
    private fun report(n: SemanticsNode) = n.config.getOrNull(OuroReport)?.let { parseOuroReport(it) }

    /**
     * What an agent reads of the open sheet: the group its pane title names, then its headings and its buttons. The spec's
     * `focusable` is whether focus goes to the sheet when it opens; here that is a control inside it, as Android's panel takes none itself.
     */
    private fun agentTree(): Map<String, Any?> {
        val sheet = roots().flatMap { it.within() }.single { report(it)?.get("kind") == "sheet" }
        val inside = sheet.within().drop(1)
        val parts = inside.filter { it.role() == "heading" || it.role() == "button" && it.config.contains(SemanticsActions.OnClick) }
        return mapOf(
            "role" to sheet.role(), "name" to sheet.config.getOrNull(SemanticsProperties.PaneTitle), "focusable" to inside.any { it.focused() },
            "children" to parts.map { mapOf("role" to it.role(), "name" to it.name()) },
        )
    }

    @Test
    fun case_draws_the_agent_tree_its_spec_gives() {
        val caseId = id.substringAfter("/")
        val case = SpecCase.of("sheet").single { it.id == caseId }
        rule.setContent { OuroTheme(LIGHT.theme, dark = false, increasedContrast = false, reduceMotion = true) { CasePage(case) } }
        val opener = rule.onNodeWithTag("opener")
        opener.performSemanticsAction(SemanticsActions.RequestFocus)
        opener.performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals(id, cases().single { it["id"] == caseId }["agent"], agentTree())
    }
}
