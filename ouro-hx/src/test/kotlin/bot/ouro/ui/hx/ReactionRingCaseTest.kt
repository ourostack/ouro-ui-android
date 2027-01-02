package bot.ouro.ui.hx

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import bot.ouro.ui.hx.composed.ComposedJson
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ReactionRingCaseTest(private val id: String) {
    companion object {
        private fun cases(kind: String) = (ComposedJson.parse(File("../vendor/core/components/$kind.spec.json").readText()) as Map<*, *>)["cases"] as List<*>

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun ids(): List<Array<Any>> = listOf("reaction", "reaction-ring").flatMap { kind -> cases(kind).map { arrayOf<Any>("$kind/${(it as Map<*, *>)["id"]}") } }
    }

    @get:Rule val rule = createComposeRule()

    @Test
    fun released_case_draws_its_name_state_target_and_focusable_controls() {
        val (kind, caseId) = id.split("/")
        val c = cases(kind).map { it as Map<*, *> }.single { it["id"] == caseId }
        val p = c["props"] as Map<*, *>
        val agent = c["agent"] as Map<*, *>
        val label = p["label"] as String
        val calls = mutableListOf<String>()
        rule.setContent {
            OuroTheme {
                Box(Modifier.fillMaxSize()) {
                    if (kind == "reaction") OuroReaction(label, p["emoji"] as String, { calls += "press" }, mine = p["mine"] == true, disabled = p["disabled"] == true, picture = p["picture"] as? String, paper = p["paper"] as? String)
                    else OuroReactionRing(
                        label, listOf(OuroRingReaction("hands", "Raised hands", "+"), OuroRingReaction("fire", "Fire", "*")), { calls += it },
                        closeLabel = p["closeLabel"] as? String ?: "Close", open = p["open"] == true, disabled = p["disabled"] == true,
                        centre = { BasicText("Two pals") },
                    )
                }
            }
        }
        if (kind == "reaction-ring" && p["open"] == true) {
            rule.onNodeWithTag("reaction-ring.disc").assertExists()
            val close = ((agent["children"] as List<*>).single() as Map<*, *>)["name"] as String
            rule.onNodeWithContentDescription(close).assertIsEnabled()
            rule.onNodeWithContentDescription("Raised hands").assertIsEnabled()
            rule.onNodeWithContentDescription("Fire").assertIsEnabled()
            rule.onNodeWithText("Two pals").assertDoesNotExist()
            rule.onNodeWithContentDescription(close).performClick()
            rule.onNodeWithContentDescription(label).assertIsEnabled()
        } else {
            val target = rule.onNodeWithContentDescription(agent["name"] as String)
            if (p["disabled"] == true) {
                target.assertIsNotEnabled()
                assertTrue(target.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) != true)
                target.performClick()
                assertTrue(calls.isEmpty())
            } else {
                target.assertIsEnabled()
                val node = target.fetchSemanticsNode()
                assertEquals(if (kind == "reaction") Role.Checkbox else Role.Button, node.config[SemanticsProperties.Role])
                assertTrue(node.boundsInRoot.width >= if (kind == "reaction") 100f else 96f)
                if (kind == "reaction") {
                    assertEquals(if (p["mine"] == true) ToggleableState.On else ToggleableState.Off, node.config[SemanticsProperties.ToggleableState])
                    target.performClick()
                    assertEquals(listOf("press"), calls)
                } else {
                    target.performClick()
                    rule.onNodeWithTag("reaction-ring.disc").assertExists()
                }
            }
        }
    }
}
