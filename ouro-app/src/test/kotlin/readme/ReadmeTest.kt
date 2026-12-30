package readme

import bot.ouro.ui.app.OuroAppPacket
import bot.ouro.ui.hx.composed.ComposedJson
import bot.ouro.ui.hx.composed.OuroScreenRules
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The README's example, as an app would copy it. */
class ReadmeTest {
    private val catalog = OuroScreenRules.screenCatalog(walksParts.mapValues { it.value.shape })

    private suspend fun WalksBrain.hear(vararg message: Pair<String, Any?>): Map<*, *> {
        val reply = ComposedJson.parse(reply(OuroAppPacket(ComposedJson.stringify(mapOf("v" to 2L, "now" to 1L, *message)))).json) as Map<*, *>
        reply["tree"]?.let { assertEquals(emptyList<Any>(), OuroScreenRules.screenTreeProblems(catalog, it)) }
        return reply
    }

    private fun words(reply: Map<*, *>) = (((reply["tree"] as Map<*, *>)["children"] as List<*>)[0] as Map<*, *>)["props"]
    private fun saves(reply: Map<*, *>) = (reply["jobs"] as List<*>).map { ((it as Map<*, *>)["input"] as Map<*, *>)["value"] }

    @Test fun `the README shows this example, and it counts and saves`() = runTest {
        val code = File("src/test/kotlin/readme/Walks.kt").readText().substringAfter("package readme\n\n").trimEnd()
        assertTrue("The README's example isn't Walks.kt. Fix: copy it into README.md from its first import on.", code in File("../README.md").readText())

        val new = WalksBrain()
        assertEquals(null, new.hear("type" to "start")["tree"])
        assertEquals(mapOf("text" to "Walks so far: 0"), words(new.hear("type" to "answer", "id" to "read", "result" to mapOf("ok" to false, "error" to "missing"))))
        val added = new.hear("type" to "event", "id" to "add", "event" to "press")
        assertEquals(mapOf("text" to "Walks so far: 1"), words(added))
        assertEquals(listOf(1L), saves(added))

        val again = WalksBrain()
        assertEquals(mapOf("text" to "Walks so far: 7"), words(again.hear("type" to "answer", "id" to "read", "result" to mapOf("ok" to true, "value" to 7L))))

        val locked = WalksBrain()
        locked.hear("type" to "answer", "id" to "read", "result" to mapOf("ok" to false, "error" to "locked"))
        assertEquals("nothing is saved over", emptyList<Any?>(), saves(locked.hear("type" to "event", "id" to "add", "event" to "press")))
    }
}
