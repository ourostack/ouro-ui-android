package bot.ouro.ui.app

import com.google.gson.JsonParser
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostCasesTest {
    private val passing = setOf(
        "messages-one-at-a-time",
        "second-tab-errand-dealt-with",
        "opening-link-until-answered",
        "job-answered-once",
        "late-result-dropped",
        "unknown-jobs",
        "job-id-used-twice",
        "wake-replaced-and-cleared",
        "wake-overtaken",
        "wake-cleared-while-waiting",
        "brain-refuses-the-version",
        "host-refuses-the-version",
        "silent-brain-on-a-phone",
        "bad-starts-in-a-browser",
        "bad-starts-across-launches",
        "one-bad-start-before",
        "silent-brain-in-a-browser",
        "sleep-is-not-silence",
        "large-timestamps",
        "reloads-are-not-bad-starts",
        "carry-on-here",
        "second-bad-start-on-a-phone",
        "stopped-after-a-minute",
        "closing-without-the-lock",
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
            val problems = replay(case)
            if (problems.isEmpty()) passed += id else {
                failed += id
                if (id in passing) regressions += "$id: ${problems.joinToString("; ")}"
                else println("Pending $id: ${problems.first().take(500)}")
            }
        }
        println("Passing (${passed.size}): ${passed.joinToString(", ")}")
        println("Not passing (${failed.size}): ${failed.joinToString(", ")}")
        assertTrue("Passing cases disappeared: ${passing - found}", found.containsAll(passing))
        assertTrue("Passing cases regressed:\n${regressions.joinToString("\n")}", regressions.isEmpty())
        assertTrue("Add newly passing cases to the regression set: ${passed.toSet() - passing}", passing.containsAll(passed))
    }

    @Test
    fun largeNumbersAreComparedExactly() {
        assertFalse(sameJson(JsonParser.parseString("9007199254740992"), JsonParser.parseString("9007199254740993")))
    }

    @Test
    fun changedExpectedEffectIsDetected() {
        val cases = JsonParser.parseString(File("../vendor/core/app-host.cases.json").readText())
            .asJsonObject.getAsJsonArray("cases")
        val case = cases.first { it.asJsonObject.get("id").asString == "messages-one-at-a-time" }.asJsonObject.deepCopy()
        val effect = case.getAsJsonArray("steps")[0].asJsonObject.getAsJsonObject("expect")
            .getAsJsonArray("effects")[0].asJsonObject
        effect.addProperty("action", "wait")
        assertTrue(replay(case).isNotEmpty())
    }

    @Test
    fun changedExpectedLockIsDetected() {
        val cases = JsonParser.parseString(File("../vendor/core/app-host.cases.json").readText())
            .asJsonObject.getAsJsonArray("cases")
        val case = cases.first { it.asJsonObject.get("id").asString == "messages-one-at-a-time" }.asJsonObject.deepCopy()
        case.getAsJsonArray("steps")[0].asJsonObject.getAsJsonObject("expect")
            .getAsJsonObject("state").addProperty("lock", "released")
        assertTrue(replay(case).isNotEmpty())
    }
}

private fun replay(case: JsonObject): List<String> {
    val host = HostDecisions()
    val problems = mutableListOf<String>()
    for ((index, stepElement) in case.getAsJsonArray("steps").withIndex()) {
        val step = stepElement.asJsonObject
        try {
            val actual = host.accept(step.getAsJsonObject("input"))
            val expected = step.getAsJsonObject("expect").getAsJsonArray("effects").map { it.asJsonObject }
            if (actual.size != expected.size || actual.zip(expected).any { (a, b) -> !sameJson(a, b) }) {
                problems += "step ${index + 1}: expected $expected, got $actual"
            }
            val state = step.getAsJsonObject("expect").getAsJsonObject("state")
            val observed = host.observableState()
            state?.keySet()?.forEach { key ->
                when {
                    observed.has(key) && !sameJson(state.get(key), observed.get(key)) ->
                        problems += "step ${index + 1}: $key expected ${state.get(key)}, got ${observed.get(key)}"
                    !observed.has(key) && key !in setOf("phase", "revision", "generation") ->
                        problems += "step ${index + 1}: state $key is not implemented"
                }
            }
        } catch (error: Exception) {
            problems += "step ${index + 1}: ${error.message}"
        }
    }
    return problems
}

private fun sameJson(left: JsonElement, right: JsonElement): Boolean {
    if (left.isJsonObject && right.isJsonObject) {
        val a = left.asJsonObject
        val b = right.asJsonObject
        return a.keySet() == b.keySet() && a.keySet().all { sameJson(a.get(it), b.get(it)) }
    }
    if (left.isJsonArray && right.isJsonArray) {
        val a = left.asJsonArray
        val b = right.asJsonArray
        return a.size() == b.size() && a.zip(b).all { (x, y) -> sameJson(x, y) }
    }
    if (left.isJsonPrimitive && right.isJsonPrimitive &&
        left.asJsonPrimitive.isNumber && right.asJsonPrimitive.isNumber
    ) return left.asBigDecimal.compareTo(right.asBigDecimal) == 0
    return left == right
}
