// Every case core gives a kit's copy of the behaviour comparison (vendor/core/replay.cases.json), and its words.
package bot.ouro.ui.hx

import bot.ouro.ui.hx.composed.ComposedJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OuroReplayTest {
    private val cases = ((ComposedJson.parse(File("../vendor/core/replay.cases.json").readText()) as Map<*, *>)["cases"] as List<*>).map { it as Map<*, *> }

    @Test
    fun every_case_has_core_s_differences() {
        assertTrue("no cases", cases.isNotEmpty())
        for (c in cases) {
            val steps = OuroReplay.steps(c["steps"])
            val observed = OuroReplay.observations(c["observed"])
            val expected = (c["differences"] as List<*>).map { d ->
                d as Map<*, *>
                ReplayDifference((d["step"] as Number).toInt(), d["field"] as String, d["key"] as String?)
            }
            assertEquals(c["why"] as String, expected, OuroReplay.differences(steps, observed))
            assertEquals("${c["why"]} (sentences)", expected.size, OuroReplay.problems(steps, observed).size)
        }
    }

    // What core's own replayProblems says of the same cases, so the grid reads one wording from every kit.
    private fun says(why: String) = cases.first { (it["why"] as String).startsWith(why) }.let { OuroReplay.problems(OuroReplay.steps(it["steps"]), OuroReplay.observations(it["observed"])) }

    @Test
    fun its_sentences_are_core_s() {
        assertEquals(listOf("Step 2 was observed, but the case has 1 step. Fix: replay only the case's steps."), says("An observation of a step"))
        assertEquals("Step 1 (Enter on the keyboard) has no observation. Fix: replay every step of the case, in order, and observe after each.", says("A kit with no observations").first())
        assertEquals(
            listOf("After step 1 (a pointer press on the button \"Course\"), an agent reads no expanded, where the case wants expanded true. Fix: make the input change what the component reports to assistive technology as the spec says."),
            says("A state the kit can't read"),
        )
        assertEquals(
            listOf("After step 1 (Space on the keyboard), the app hears press with origin \"keyboard\", then change with value true, where the case wants change with value true. Fix: report exactly these events to the app, in order, with what each carries."),
            says("An event the case doesn't list"),
        )
        assertEquals(
            listOf("After step 1 (Enter on the keyboard), focus is on nothing, where the case wants the first stop in slot content. Fix: move focus as the spec's accessibility.keyboard says (claims focus.order and focus.returns)."),
            says("Nothing focused"),
        )
        assertEquals(
            listOf("After step 1 (Enter on the keyboard), it announced \"Edit recipe\", where the case wants \"Edit recipe\", then \"Change the name or steps.\". Fix: announce a panel's title and description as it opens, and otherwise only what the case says."),
            says("A panel that announces its title"),
        )
        assertEquals(
            listOf("Step 1 (a touch drag down in slot content) has no observation. Fix: replay every step of the case, in order, and observe after each."),
            says("An unreplayed touch drag"),
        )
    }

    private fun case(input: String = """{"origin":"keyboard","key":"Enter"}""", then: String = """{"fires":[],"announce":[]}""", more: String = "") =
        ComposedJson.parse("""{"id":"x","start":{"case":"a"},"steps":[{"input":$input,"then":$then}]$more}""") as Map<*, *>

    @Test
    fun it_names_every_word_it_doesn_t_know_so_no_case_is_half_replayed() {
        assertEquals(emptyList<String>(), OuroReplay.unknown(case()))
        for ((c, word) in listOf(
            case(more = ",\"needs\":\"touch\"") to "case.needs",
            case("""{"origin":"voice","press":"outside"}""") to "input.origin",
            case("""{"origin":"keyboard","key":"PageDown"}""") to "input.key",
            case("""{"origin":"pointer","hover":{"role":"button","name":"A"}}""") to "input.hover",
            case("""{"origin":"pointer","press":"inside"}""") to "input.press",
            case("""{"origin":"pointer","press":{"role":"button","name":"A","index":2}}""") to "input.press.index",
            case("""{"origin":"pointer","drag":{"target":{"slot":"content"},"direction":"up","scroll":"top","distance":0.8,"durationMs":200}}""") to "input.drag.direction",
            case("""{"origin":"pointer","drag":{"target":{"slot":"content"},"direction":"down","scroll":"top","distance":0.8,"durationMs":200,"fingers":2}}""") to "input.drag.fingers",
            case(then = """{"state":{"busy":true},"fires":[],"announce":[]}""") to "then.state.busy",
            case(then = """{"fires":[{"event":"close","by":"drag"}],"announce":[]}""") to "then.fires.by",
            case(then = """{"fires":[],"announce":[],"haptic":"light"}""") to "then.haptic",
        )) assertTrue("$c: ${OuroReplay.unknown(c)}", OuroReplay.unknown(c).any { it.startsWith(word) })
        assertEquals("behaviour sheet/x: not run, it waits", OuroReplay.waitingLine("sheet", "x", "it waits"))
    }

    @Test
    fun it_knows_an_action_only_from_the_origins_that_can_send_it() {
        val sends = mapOf(
            "\"key\":\"Escape\"" to listOf("keyboard"),
            "\"press\":{\"role\":\"button\",\"name\":\"A\"}" to listOf("pointer", "assistive-technology"),
            "\"press\":\"outside\"" to listOf("pointer"),
            "\"dismiss\":true" to listOf("assistive-technology"),
            "\"drag\":{\"target\":{\"slot\":\"content\"},\"direction\":\"down\",\"scroll\":\"top\",\"distance\":0.8,\"durationMs\":200}" to listOf("pointer"),
        )
        for ((action, from) in sends) for (origin in listOf("pointer", "keyboard", "assistive-technology")) {
            val unknown = OuroReplay.unknown(case("{\"origin\":\"$origin\",$action}"))
            assertEquals("$origin with $action: $unknown", origin !in from, unknown.any { it.startsWith("input.origin") })
            assertEquals("$origin with $action: $unknown", origin in from, unknown.isEmpty())
        }
    }

    @Test
    fun its_line_is_core_s() {
        assertEquals("behaviour switch/space: pass", OuroReplay.line("switch", "space", emptyList()))
        assertEquals("behaviour switch/space: FAIL: One.", OuroReplay.line("switch", "space", listOf("One.")))
        assertEquals("behaviour switch/space: FAIL: One. (2 more)", OuroReplay.line("switch", "space", listOf("One.", "Two.", "Three.")))
    }
}
