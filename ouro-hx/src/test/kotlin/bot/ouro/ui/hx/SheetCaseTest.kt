// One test per case in core's Sheet spec (vendor/core/components/sheet.spec.json), so CI's result names every case and its
// outcome, as FormCaseTest does for the form components. The case is opened from the keyboard, and must give the agent tree
// TalkBack and agents read, the words in its slots, its edge of the screen, its hold on the page and its Tab order.
package bot.ouro.ui.hx

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import bot.ouro.ui.hx.composed.ComposedJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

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
        val sheet = sheet()
        val inside = sheet.within().drop(1)
        val parts = inside.filter { it.role() == "heading" || it.role() == "button" && it.config.contains(SemanticsActions.OnClick) }
        return mapOf(
            "role" to sheet.role(), "name" to sheet.config.getOrNull(SemanticsProperties.PaneTitle), "focusable" to inside.any { it.focused() },
            "children" to parts.map { mapOf("role" to it.role(), "name" to it.name()) },
        )
    }

    private fun sheet() = roots().flatMap { it.within() }.single { report(it)?.get("kind") == "sheet" }

    /**
     * The edge of the screen the open sheet lies along: the side it is nearer than the one opposite, with nothing between but the
     * panel's own 24 dp padding, which its node starts inside. Otherwise its four margins, for the failure to show.
     */
    private fun edge(): String {
        val at = sheet().boundsInRoot
        val screen = roots().maxBy { it.size.width * it.size.height }.size
        val margins = mapOf("left" to at.left, "right" to screen.width - at.right, "top" to at.top, "bottom" to screen.height - at.bottom)
        val padding = with(rule.density) { 24.dp.toPx() } + 1f
        val opposite = mapOf("left" to "right", "right" to "left", "top" to "bottom", "bottom" to "top")
        return margins.keys.singleOrNull { margins.getValue(it) in -1f..padding && margins.getValue(opposite.getValue(it)) > padding } ?: margins.toString()
    }

    @Test
    fun case_is_the_sheet_its_spec_gives() {
        val caseId = id.substringAfter("/")
        val case = SpecCase.of("sheet").single { it.id == caseId }
        val keyboard = KeyboardChecks(rule)
        rule.setContent { keyboard.Stage() }
        keyboard.open(case)
        assertEquals("$id: what an agent reads", cases().single { it["id"] == caseId }["agent"], agentTree())
        val words = sheet().within().flatMap { it.texts() }
        for (slot in case.slots.keys()) assertTrue("$id: its $slot shows \"${case.slot(slot)}\", among $words", case.slot(slot) in words)
        assertEquals("$id: the edge it opens from", case.text("side"), edge())
        // A modal sheet opens in a window of its own, over the page; one beside the page is in the page's window.
        assertEquals("$id: it holds the page", !case.beside, roots().single { r -> r.within().any { it.tag() == "stage" } }.within().none { it.id == sheet().id })
        val wrong = keyboard.order("sheet", only = caseId).filter { !it.first }.map { it.second }
        assertEquals("$id: Tab and Shift+Tab", emptyList<String>(), wrong)
    }
}
