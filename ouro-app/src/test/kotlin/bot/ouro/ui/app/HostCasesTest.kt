package bot.ouro.ui.app

import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class HostCasesTest {
    private val passing = setOf(
        "messages-one-at-a-time",
        "second-tab-errand-dealt-with",
        "job-answered-once",
        "late-result-dropped",
        "unknown-jobs",
        "job-id-used-twice",
    )

    @Test
    fun replayEveryCase() {
        val cases = JsonParser.parseString(File("../vendor/core/app-host.cases.json").readText())
            .asJsonObject.getAsJsonArray("cases")
        val found = mutableSetOf<String>()
        val failed = mutableListOf<String>()
        val passed = mutableListOf<String>()
        val regressions = mutableListOf<String>()
        for (element in cases) {
            val case = element.asJsonObject
            val id = case.get("id").asString
            check(found.add(id)) { "duplicate case id: $id" }
            val host = HostDecisions()
            val problems = mutableListOf<String>()
            for ((index, stepElement) in case.getAsJsonArray("steps").withIndex()) {
                val step = stepElement.asJsonObject
                try {
                    val actual = host.accept(step.getAsJsonObject("input"))
                    val expected = step.getAsJsonObject("expect").getAsJsonArray("effects").map { it.asJsonObject }
                    if (actual != expected) problems += "step ${index + 1}: expected $expected, got $actual"
                } catch (error: Exception) {
                    problems += "step ${index + 1}: ${error.message}"
                }
            }
            if (problems.isEmpty()) passed += id else {
                failed += id
                if (id in passing) regressions += "$id: ${problems.joinToString("; ")}"
            }
        }
        println("Passing (${passed.size}): ${passed.joinToString(", ")}")
        println("Not passing (${failed.size}): ${failed.joinToString(", ")}")
        assertTrue("Passing cases disappeared: ${passing - found}", found.containsAll(passing))
        assertTrue("Passing cases regressed:\n${regressions.joinToString("\n")}", regressions.isEmpty())
        assertTrue("Add newly passing cases to the regression set: ${passed.toSet() - passing}", passing.containsAll(passed))
    }
}
