// How an OuroRing turns and what it asks its app to choose, with no finger and no screen in it, so a test can check it.
// The kits agree on it: ouro-ui-apple's OuroRing holds the same rules. A finger's times are its own events'; how far a move
// has come is counted from the first frame that draws it.
package bot.ouro.ui.hx

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Where a ring of [count] things is: at rest, under a finger, or on its way to a stop. */
internal class OuroRingTurn(at: Int, val count: Int) {
    /**
     * A ring on its way to a stop: a coast, when it was flicked, and then the spring, or an ease under reduced motion. Two moves
     * with the same numbers are still two moves.
     */
    class Move(val from: Double, val stopsAt: Double, val to: Double, val reduced: Boolean, val speed: Double = 0.0, val coastFor: Double = 0.0) {
        val lasts: Double = coastFor + if (reduced) OuroTurn.defaults.reducedFor else SPRING_FOR

        fun rotation(elapsed: Double): Double {
            if (elapsed < coastFor) return OuroTurn.coast(OuroTurn.Turning(from, speed, 0.0, 0.0), max(0.0, elapsed))
            if (elapsed >= lasts) return to
            val settled = elapsed - coastFor
            return stopsAt + (to - stopsAt) * if (reduced) OuroTurn.ease(settled) else OuroTurn.spring(settled)
        }
    }

    private var still by mutableDoubleStateOf(if (count > 0) OuroTurn.stopFor(at, 0.0, count) else 0.0)
    private var finger by mutableStateOf<OuroTurn.Turning?>(null)
    var move by mutableStateOf<Move?>(null)
        private set
    private var elapsed by mutableDoubleStateOf(0.0)

    /** The finger went further than a tap. */
    private var dragged by mutableStateOf(false)

    /** The finger landed on a turning ring, so lifting it chooses nothing new. */
    private var caught = false

    /** The thing whose mark the finger landed on. */
    private var landed: Int? = null

    /** The last move was a flick's. */
    var coasted = false
        private set

    val underFinger: Boolean get() = finger != null
    val isAtRest: Boolean get() = finger == null && move == null

    /** Whether what is at the top is being chosen as it passes: under a finger, and in the coast after a flick. */
    val leads: Boolean get() = (dragged && finger != null) || (move?.coastFor ?: 0.0) > 0

    val rotation: Double get() = finger?.rotation ?: move?.rotation(elapsed) ?: still

    /** The thing the ring is at, or is going to. */
    val destination: Int get() = if (count > 0) OuroTurn.onTop(move?.to ?: finger?.rotation ?: still, count) else 0

    /** The thing at the top. The spring swings past its stop and back; however far, that never puts another thing there. */
    val top: Int
        get() {
            if (count == 0) return 0
            val going = move
            var shown = rotation
            if (finger == null && going != null && elapsed >= going.coastFor) {
                shown = shown.coerceIn(min(going.stopsAt, going.to), max(going.stopsAt, going.to))
            }
            return OuroTurn.onTop(shown, count)
        }

    /** Whether the ring looks as if it is turning. The spring passes its stop at speed, so its swing is asked, not its place. */
    private fun looksTurning(): Boolean {
        val going = move ?: return false
        val settled = elapsed - going.coastFor
        if (settled < 0) return true
        val left = if (going.reduced) 1 - OuroTurn.ease(settled) else OuroTurn.swing(settled)
        return abs(going.to - going.stopsAt) * left > LOOKS_STILL
    }

    private fun start(next: Move?) {
        finger = null
        elapsed = 0.0
        move = next
    }

    /** The move has been drawn for this long. */
    fun advance(seconds: Double) {
        elapsed = seconds
    }

    fun grab(angle: Double, at: Double, on: Int? = null) {
        caught = looksTurning()
        landed = on
        coasted = false
        dragged = false
        still = rotation
        move = null
        finger = OuroTurn.grab(still, angle, at)
    }

    /** [moved] is how far the finger is from where it landed, in dp. */
    fun follow(angle: Double, at: Double, moved: Double) {
        val turning = finger ?: return
        if (moved >= OuroTurn.defaults.tapWithin) dragged = true
        finger = OuroTurn.follow(turning, angle, at)
    }

    /** The finger lifts. The thing it chose, or null when the ring coasts first. */
    fun lift(at: Double, reduced: Boolean): Int? {
        val turning = finger ?: return null
        still = turning.rotation
        if (!dragged) {
            if (caught) return lose(reduced)
            return (landed ?: OuroTurn.under(turning.angle, still, count)).also { go(it, reduced) }
        }
        val release = OuroTurn.release(turning, at, count, reduced)
        coasted = release.coastFor > 0
        start(Move(still, release.stopsAt, release.rest, reduced, turning.speed, release.coastFor))
        return if (coasted) null else destination
    }

    /** The finger was taken away: the ring settles on the nearest stop. */
    fun lose(reduced: Boolean): Int = OuroTurn.onTop(rotation, count).also { go(it, reduced) }

    /** Turns to a thing the short way from where the ring is. */
    fun go(index: Int, reduced: Boolean) {
        if (count == 0) return
        still = rotation
        coasted = false
        val to = OuroTurn.stopFor(index, still, count)
        start(if (to == still) null else Move(still, still, to, reduced))
    }

    /** Stays where it is for as long as a move takes. */
    fun hold(reduced: Boolean) = start(Move(still, still, still, reduced))

    fun rest() {
        still = OuroTurn.nearestStop(move?.to ?: finger?.rotation ?: still, max(count, 1))
        coasted = false
        start(null)
    }

    companion object {
        /** After this long the spring is within a tenth of a degree of its stop, even from half a turn away. */
        const val SPRING_FOR = 0.9

        /** A ring this near its stop looks still, in degrees, so a touch on it is a tap and not a catch. */
        const val LOOKS_STILL = 1.5
    }
}

/**
 * What a ring asks its app to choose. Each function that can choose returns the value to set, or null. The app may take a
 * choice at once, late or never, so `app` is always what it has now. At rest the ring is on that.
 */
internal class OuroRingChoices(val values: List<String>, app: String?) {
    val turn = OuroRingTurn(max(0, values.indexOf(app)), values.size)

    /** The last thing this tap, drag, flick or key press chose. */
    private var last: String? = null

    /** The last choice the ring and the app told each other of. A person can go back to what a slow app still has. */
    private var told: String? = app

    /** Choices the app hasn't answered since the ring began to turn, which tells its answers from its own changes. */
    private val pending = mutableListOf<String>()

    fun land(angle: Double, at: Double, on: Int? = null) {
        last = null
        turn.grab(angle, at, on)
    }

    fun drag(angle: Double, at: Double, moved: Double, app: String?): String? {
        turn.follow(angle, at, moved)
        return passed(app)
    }

    /** A thing may have reached the top. It is chosen when a finger or a flick brought it there. */
    fun passed(app: String?): String? = if (turn.leads) ask(turn.top, app) else null

    fun lift(app: String?, at: Double, reduced: Boolean): String? = turn.lift(at, reduced)?.let { ask(it, app) }

    /** The system took the touch away. A drag chooses the nearest thing, and a touch that wasn't one yet chooses nothing. */
    fun lose(app: String?, reduced: Boolean): String? {
        if (!turn.underFinger) return null
        val dragged = turn.leads
        val index = turn.lose(reduced)
        if (dragged) return ask(index, app)
        last = null
        follow(app, reduced)
        return null
    }

    /** Steps count from the choice before, even one the app hasn't taken yet, and go round. */
    fun step(by: Int, app: String?, reduced: Boolean): String? {
        if (values.isEmpty()) return null
        val from = values.indexOf(last ?: app)
        return go(if (from < 0) turn.destination else Math.floorMod(from + by, values.size), app, reduced)
    }

    fun go(index: Int, app: String?, reduced: Boolean): String? {
        last = null
        turn.go(index, reduced)
        return ask(index, app)
    }

    /**
     * The app's value changed. Its answer to a choice leaves the turn alone; a change of its own turns the ring there, once a
     * finger on it has lifted.
     */
    fun appChose(value: String?, reduced: Boolean) {
        val answered = pending.indexOf(value)
        if (answered >= 0) {
            pending.subList(0, answered + 1).clear()
            if (pending.isEmpty()) told = value
            if (!turn.isAtRest) return
        }
        pending.clear()
        told = value
        if (turn.underFinger) return
        last = null
        follow(value, reduced)
    }

    /** A move ran its course. */
    fun ended(app: String?, reduced: Boolean): String? {
        val flicked = turn.coasted
        turn.rest()
        // A flick that ended with nothing drawn never showed its last thing at the top. The app gets a moment to answer.
        if (flicked) ask(turn.destination, app)?.let {
            turn.hold(reduced)
            return it
        }
        last = null
        pending.clear()
        follow(app, reduced)
        return null
    }

    fun disable(app: String?, reduced: Boolean) {
        last = null
        pending.clear()
        turn.go(values.indexOf(app).takeIf { it >= 0 } ?: turn.destination, reduced)
    }

    /** The ring left the screen, so whatever it was doing is over. */
    fun leave(app: String?): String? {
        val leads = turn.leads
        turn.rest()
        val value = if (leads) ask(turn.destination, app) else null
        last = null
        pending.clear()
        return value
    }

    /** Turns to what the app has, when the ring is or is going somewhere else, and ends a flick that would choose over it. */
    private fun follow(app: String?, reduced: Boolean) {
        val index = values.indexOf(app)
        if (index >= 0) {
            if (turn.leads || index != turn.destination) turn.go(index, reduced)
        } else if (turn.leads) {
            turn.go(turn.top, reduced)
        }
    }

    /** The value to ask the app for, once for each thing in turn. */
    private fun ask(index: Int, app: String?): String? {
        val value = values.getOrNull(index) ?: return null
        val isNew = last?.let { it != value } ?: (value != app || value != told)
        last = value
        if (!isNew) return null
        told = value
        pending += value
        return value
    }
}
