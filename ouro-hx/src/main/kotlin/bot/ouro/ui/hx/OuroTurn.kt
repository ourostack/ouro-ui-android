package bot.ouro.ui.hx

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.PI

/**
 * Core's Turn rule for things laid out round a centre and turned until one comes to rest at the top, ported from
 * ouro-ui-core's turn.mts (`vendor/core/ouro-turn.mts`), whose cases it passes. The rule's page is core's
 * standard/hx/turn.md. **A preview:** it may change in any release until an app has shipped with Turn on iPhone, Android and
 * the web.
 *
 * Angles are degrees clockwise from the top, times are seconds and speeds are degrees a second.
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

    fun onTop(rotation: Double, count: Int): Int = wrap(round(-rotation * count / 360.0), count).toInt()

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

    private val omega = 2 * PI / defaults.springResponse
    private val damped = omega * sqrt(1 - defaults.springDamping * defaults.springDamping)
    private val fades = defaults.springDamping * omega

    /**
     * How far along Turn's spring is after [time], from 0 where it began to 1 at its stop, which it swings past. [push] is the
     * speed it began with, in the same shares a second: 0 from rest.
     */
    internal fun spring(time: Double, push: Double = 0.0): Double =
        1 - exp(-fades * time) * (cos(damped * time) + (fades - push) / damped * sin(damped * time))

    /** The most Turn's spring can still be from its stop after [time], as a share of where it began. */
    internal fun swing(time: Double, push: Double = 0.0): Double =
        exp(-fades * time) * sqrt(1 + ((fades - push) / damped).pow(2))

    /** How far along the ease under reduced motion is after [time], from 0 to 1. */
    internal fun ease(time: Double): Double {
        val left = 1 - (time / defaults.reducedFor).coerceIn(0.0, 1.0)
        return 1 - left * left
    }
}

private val Double.sign: Double get() = when {
    this > 0.0 -> 1.0
    this < 0.0 -> -1.0
    else -> 0.0
}
