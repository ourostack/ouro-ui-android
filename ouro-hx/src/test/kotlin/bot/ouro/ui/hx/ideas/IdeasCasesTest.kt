// Core's shared cases for "Got an idea?" (vendor/core/ideas.cases.json), replayed on this kit's copy of the rule. One test
// per case; each prints `piece ideas/<number> <why>: pass` or `FAIL`, which CI's build job shows.
package bot.ouro.ui.hx.ideas

import bot.ouro.ui.hx.composed.ComposedJson
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File

private val file = ComposedJson.parse(File("../vendor/core/ideas.cases.json").readText()) as Map<*, *>

@RunWith(Parameterized::class)
class IdeasCasesTest(private val name: String, private val case: Map<*, *>) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = (file["cases"] as List<*>).mapIndexed { i, it -> arrayOf("${i + 1} ${(it as Map<*, *>)["why"]}", it) }
    }

    @Test
    fun the_board_reads_and_says_what_the_case_does() {
        val got = runCatching { run(case["do"] as String, case["with"] as Map<*, *>) }
        val right = got.getOrNull() == case["expect"]
        val why = got.fold({ "${ComposedJson.stringify(it)} where the case says ${ComposedJson.stringify(case["expect"])}" }, { it.toString() })
        println("piece ideas/$name: " + if (right) "pass" else "FAIL: $why")
        if (!right) throw AssertionError(why, got.exceptionOrNull())
    }

    private fun run(what: String, given: Map<*, *>): Map<String, Any?> = when (what) {
        "read" -> runCatching { readPage(given["page"]) }.fold(::shown) { mapOf("refused" to true) }
        "before-send" -> says(beforeSend(given["whoSees"] as String?, given["board"] as Boolean, (given["readBy"] as List<*>).map { it as String }))
        "came-back" -> says(comeBack(readMine(given["idea"])!!, given["sent"] as String?))
        "status" -> says(statusFor(readOther(given["idea"])!!))
        "name" -> {
            val idea = given["idea"] as Map<*, *>
            val drawing = (idea["drawing"] as Map<*, *>?)?.let { OuroIdeaDrawing(it["screen"] as String, it["says"] as String) }
            says(nameFor(given["title"] as String, idea["words"] as String?, idea["line"] as String?, drawing))
        }
        "news" -> newsFor(readPage(given["page"]), given["drawings"] != false).let { mapOf("says" to it?.says, "asked" to it?.asked?.id, "arrived" to it?.arrived) }
        "sections" -> {
            val page = readPage(given["page"])
            val made = sectionsFor(page.yours, page.others, given["draft"] as String? ?: "")
            mapOf(
                "waiting" to made.waiting.map { it.id },
                "arrived" to made.arrived.map { it.id },
                "new" to made.isNew.map { it.id },
                "building" to made.building.map { it.id },
                "ideas" to made.ideas.map { it.id },
                "cut" to made.isCut,
            )
        }
        else -> error("This kit doesn't know \"$what\" yet.")
    }

    private fun says(words: String?) = mapOf("says" to words)

    private fun shown(page: OuroIdeasPage) = mapOf(
        "open" to page.open,
        "yours" to page.yours.map {
            mapOf(
                "id" to it.id, "words" to it.words, "state" to it.state.wire, "given" to it.given, "answer" to it.answer, "line" to it.line,
                "drawing" to shown(it.drawing), "spot" to it.spot, "unseen" to it.unseen, "update" to it.update, "canChange" to it.canChange,
            )
        },
        "others" to page.others.map {
            mapOf(
                "id" to it.id, "words" to it.words, "place" to it.place.wire, "answer" to it.answer, "line" to it.line, "drawing" to shown(it.drawing),
                "wanted" to it.wanted, "count" to it.count?.toLong(), "canReport" to it.canReport, "spot" to it.spot, "unseen" to it.unseen, "update" to it.update,
            )
        },
        "new" to page.new?.let { mapOf("id" to it.id, "spot" to it.spot, "name" to it.name) },
        "readBy" to page.readBy,
    )

    private fun shown(drawing: OuroIdeaDrawing?) = drawing?.let { mapOf("screen" to it.screen, "alone" to it.alone, "says" to it.says) }
}

class IdeasWordsTest {
    @Test
    fun every_sentence_is_cores() {
        val own = IdeasWords::class.java.declaredFields.filter { it.type == String::class.java }.associate { it.name to it.get(null) as String }
        assertEquals(file["words"], own)
    }
}
