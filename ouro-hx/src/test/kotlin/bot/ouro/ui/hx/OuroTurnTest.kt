package bot.ouro.ui.hx

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class OuroTurnTest {
    private val coreSource = "a33982ff20001b87e6b33d332930ae0213e7aa69"
    private val cases = JSONObject(File("src/test/resources/turn.cases.json").readText())

    @Test
    fun every_provisional_core_case_matches_within_its_tolerance() {
        assertEquals(coreSource.length, 40)
        val tolerance = cases.getDouble("tolerance")
        val vectors = cases.getJSONArray("cases")
        assertEquals(20, vectors.length())
        for (i in 0 until vectors.length()) {
            val case = vectors.getJSONObject(i)
            val expected = case.getJSONObject("expect")
            val actual = runCase(case)
            assertEquals("${case.getString("why")}: output fields", expected.length(), actual.size)
            for (key in expected.keys()) {
                assertEquals(
                    "${case.getString("why")}: $key (core $coreSource)",
                    expected.getDouble(key),
                    actual.getValue(key),
                    tolerance,
                )
            }
        }

        private fun runCase(case: JSONObject): Map<String, Double> {
            val args = case.getJSONObject("with")
            fun number(name: String) = args.getDouble(name)
            return when (case.getString("do")) {
                "place" -> OuroTurn.place(number("index").toInt(), number("count").toInt()).let { mapOf("angle" to it.angle, "x" to it.x, "y" to it.y) }
                "angleOf" -> mapOf("angle" to OuroTurn.angleOf(number("x"), number("y")))
                "onTop" -> mapOf("index" to OuroTurn.onTop(number("rotation"), number("count").toInt()).toDouble())
                "under" -> mapOf("index" to OuroTurn.under(number("angle"), number("rotation"), number("count").toInt()).toDouble())
                "stopFor" -> mapOf("rotation" to OuroTurn.stopFor(number("index").toInt(), number("rotation"), number("count").toInt()))
                "drag" -> {
                    val finger = args.getJSONArray("finger")
                    val first = finger.getJSONArray(0)
                    var turning = OuroTurn.grab(number("rotation"), first.getDouble(1), first.getDouble(0))
                    for (index in 1 until finger.length()) {
                        val move = finger.getJSONArray(index)
                        turning = OuroTurn.follow(turning, move.getDouble(1), move.getDouble(0))
                    }
                    val release = OuroTurn.release(
                        turning,
                        number("lifts"),
                        number("count").toInt(),
                        args.optBoolean("reduced"),
                    )
                    mapOf(
                        "rotation" to turning.rotation,
                        "speed" to turning.speed,
                        "coastFor" to release.coastFor,
                        "stopsAt" to release.stopsAt,
                        "rest" to release.rest,
                        "index" to OuroTurn.onTop(release.rest, number("count").toInt()).toDouble(),
                    )
                }
                else -> error("Unknown Turn case: ${case.getString("do")}")
            }
        }
    }
}
