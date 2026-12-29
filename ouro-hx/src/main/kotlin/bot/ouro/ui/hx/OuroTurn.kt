package bot.ouro.ui.hx

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.PI

/**
 * Core HX Turn, ported from https://github.com/ourostack/ouro-ui-core/blob/a33982ff20001b87e6b33d332930ae0213e7aa69/src/turn.mts.
 * Replace its provisional test vectors with the first released Turn cases and pin that release before merging.
 */
object OuroTurn {
    data class Settings(
        val friction: Double = 0.18,
        val fastest: Double = 2400.0,
        val slowest: Double = 40.0,
        val heldFor: Double = 0.08,
        val tapWithin: Double = 8.0,
        val springResponse: Double = 0.38,
        val springDamping: Double = 0.55,
        val reducedFor: Double = 0.15,
    )

    data class Place(val angle: Double, val x: Double, val y: Double)
    data class Turning(val rotation: Double, val speed: Double, val angle: Double, val at: Double)
    data class Release(val rest: Double, val stopsAt: Double, val coastFor: Double)

    val defaults = Settings()

    private fun round(value: Double): Double =
        (value.sign * floor(abs(value) + 0.5)).let { if (it == 0.0) 0.0 else it }

    private fun wrap(index: Double, count: Int): Double =
        ((index % count.toDouble()) + count.toDouble()) % count.toDouble()

    private fun short(angle: Double): Double = angle - 360.0 * round(angle / 360.0)

    fun place(index: Int, count: Int): Place {
        val angle = index * 360.0 / count
        val radians = angle * PI / 180.0
        return Place(angle, sin(radians), -cos(radians))
    }

    fun angleOf(x: Double, y: Double): Double = atan2(x, -y) * 180.0 / PI

    fun onTop(rotation: Double, count: Int): Int = wrap(topPosition(rotation, count), count).toInt()

    internal fun topPosition(rotation: Double, count: Int): Double = round(-rotation * count / 360.0)

    internal fun wrapIndex(index: Double, count: Int): Int = wrap(index, count).toInt()

    fun under(angle: Double, rotation: Double, count: Int): Int =
        wrap(round((angle - rotation) * count / 360.0), count).toInt()

    fun nearestStop(rotation: Double, count: Int): Double =
        (round(rotation * count / 360.0) * 360.0 / count).let { if (it == 0.0) 0.0 else it }

    fun stopFor(index: Int, rotation: Double, count: Int): Double =
        nearestStop(rotation + short(-index * 360.0 / count - rotation), count)

    fun grab(rotation: Double, angle: Double, at: Double) = Turning(rotation, 0.0, angle, at)

    fun follow(turning: Turning, angle: Double, at: Double): Turning {
        val moved = short(angle - turning.angle)
        val time = max(at - turning.at, 1.0 / 240.0)
        val kept = 0.6.pow(time * 60.0)
        return Turning(
            turning.rotation + moved,
            turning.speed * kept + moved / time * (1.0 - kept),
            angle,
            at,
        )
    }

    fun release(
        turning: Turning,
        at: Double,
        count: Int,
        reduced: Boolean = false,
        settings: Settings = defaults,
    ): Release {
        val speed = min(abs(turning.speed), settings.fastest)
        val flicked = !reduced && at - turning.at <= settings.heldFor && speed > settings.slowest
        val coastFor = if (flicked) ln(settings.slowest / speed) / ln(settings.friction) else 0.0
        val stopsAt = coast(turning, coastFor, settings)
        return Release(nearestStop(stopsAt, count), stopsAt, coastFor)
    }

    fun coast(turning: Turning, time: Double, settings: Settings = defaults): Double {
        val start = max(-settings.fastest, min(settings.fastest, turning.speed))
        return turning.rotation + (start * (settings.friction.pow(time) - 1.0)) / ln(settings.friction)
    }

}

private val Double.sign: Double get() = when {
    this > 0.0 -> 1.0
    this < 0.0 -> -1.0
    else -> 0.0
}
