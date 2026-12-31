package bot.ouro.ui.hx

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class OuroTurnTest {
    private val cases = JSONObject(File("../vendor/core/turn.cases.json").readText())

    @Test
    fun every_released_core_case_matches_within_its_tolerance() {
        val tolerance = cases.getDouble("tolerance")
        val vectors = cases.getJSONArray("cases")
        assertTrue(vectors.length() >= 20)
        for (i in 0 until vectors.length()) {
            val case = vectors.getJSONObject(i)
            val expected = case.getJSONObject("expect")
            val actual = runCase(case)
            assertEquals("${case.getString("why")}: output fields", expected.length(), actual.size)
            for (key in expected.keys()) {
                assertEquals(
                    "${case.getString("why")}: $key",
                    expected.getDouble(key),
                    actual.getValue(key),
                    tolerance,
                )
            }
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
