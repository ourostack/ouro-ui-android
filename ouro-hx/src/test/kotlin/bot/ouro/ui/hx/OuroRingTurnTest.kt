// How an OuroRing turns and what it asks its app, without a screen: the rules ouro-ui-apple's OuroRing keeps too.
package bot.ouro.ui.hx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuroRingTurnTest {
    private val sizes = listOf("XS", "S", "M", "L", "XL", "2XL", "3XL", "4XL")

    /** An app and the ring it shows. A slow app answers when [answer] is called. */
    private inner class App(var has: String? = "M", val slow: Boolean = false, val refuses: Boolean = false, val reduced: Boolean = false) {
        val ring = OuroRingChoices(sizes, has)
        val turn = ring.turn
        val asked = mutableListOf<String>()
        private val waiting = mutableListOf<String>()

        fun hear(value: String?) {
            if (value == null) return
            asked += value
            if (refuses) return
            if (slow) waiting += value else set(value)
        }

        fun answer() {
            waiting.toList().forEach(::set)
            waiting.clear()
        }

        fun set(value: String?) {
            if (has == value) return
            has = value
            ring.appChose(value, reduced)
        }

        fun press(by: Int) = hear(ring.step(by, has, reduced))

        fun tap(index: Int) {
            ring.land(0.0, 0.0, index)
            hear(ring.lift(has, 0.05, reduced))
        }

        /** A finger from this angle to that one in this many seconds. */
        fun drag(from: Double, to: Double, seconds: Double) {
            ring.land(from, 0.0)
            for (i in 1..10) hear(ring.drag(from + (to - from) * i / 10, seconds * i / 10, 100.0, has))
        }

        fun flick() {
            drag(0.0, -40.0, 0.08)
            hear(ring.lift(has, 0.08, reduced))
        }

        /** Draws a frame every 1/60 second, for this long or until the ring rests. */
        fun play(seconds: Double = 100.0, eachFrame: () -> Unit = {}) {
            var frames = (seconds * 60).toInt()
            while (turn.move != null && frames-- > 0) {
                turn.draw(1 / 60.0)
                hear(ring.drawn(has, reduced))
                eachFrame()
            }
        }
    }

    @Test
    fun it_opens_on_the_chosen_thing() {
        for (value in sizes) assertEquals(value, sizes[App(value).turn.top])
    }

    @Test
    fun a_tap_asks_once_and_the_spring_never_puts_a_thing_past_the_stop_at_the_top() {
        for (count in 2..40) for (to in 0 until count) {
            val turn = OuroRingTurn(0, count)
            turn.go(to, reduced = false)
            val move = turn.move ?: continue
            val tops = mutableListOf(turn.top)
            var past = false
            for (i in 0..60) {
                turn.draw(1 / 60.0)
                if (turn.top != tops.last()) tops += turn.top
                if ((turn.rotation - move.to) * (move.from - move.to) < 0) past = true
            }
            assertTrue("$count things to $to: the spring swings past", past)
            assertEquals("$count things to $to", to, tops.last())
            assertEquals("$count things to $to came back: $tops", tops.distinct(), tops)
        }
        val app = App()
        app.tap(6)
        app.play()
        assertEquals(listOf("3XL"), app.asked)
        assertTrue(app.turn.isAtRest)
    }

    @Test
    fun a_flick_moves_on_every_frame_and_asks_for_each_thing_once_as_it_passes() {
        val app = App()
        app.flick()
        val from = app.turn.move!!.from
        var last = from
        var still = 0
        app.play {
            val move = app.turn.move
            if (move != null && move.coastFor > 0 && app.turn.rotation == last) still++
            last = app.turn.rotation
        }
        assertEquals("frames it stood still for", 0, still)
        assertTrue("it coasted", from - app.turn.rotation > 90)
        assertEquals("one after another: ${app.asked}", app.asked.indices.map { sizes[(3 + it) % 8] }, app.asked)
        assertEquals(app.has, sizes[app.turn.top])
    }

    @Test
    fun reduced_motion_never_coasts_and_eases_with_no_overshoot() {
        val app = App(reduced = true)
        app.flick()
        assertFalse(app.turn.coasted)
        val move = app.turn.move!!
        assertEquals(0.15, move.lasts, 0.0)
        app.play { assertTrue((app.turn.rotation - move.to) * (move.from - move.to) >= 0) }
        assertEquals(listOf("L"), app.asked)
    }

    @Test
    fun a_touch_on_a_turning_ring_stops_it_and_lifting_picks_the_nearest() {
        val app = App()
        app.flick()
        app.play(0.2)
        val at = app.turn.top
        app.ring.land(90.0, 0.0, 0)
        assertTrue(app.turn.move == null)
        app.hear(app.ring.lift(app.has, 0.05, false))
        app.play()
        assertEquals(sizes[at], app.has)
    }

    @Test
    fun a_tap_on_a_ring_that_already_looks_still_picks() {
        val app = App()
        app.tap(3)
        app.play(0.7)
        app.tap(5)
        app.play()
        assertEquals("2XL", app.has)
    }

    @Test
    fun a_refused_choice_goes_back_and_can_be_asked_for_again() {
        val app = App(refuses = true)
        app.tap(3)
        app.play()
        assertEquals("M", sizes[app.turn.top])
        app.flick()
        app.play()
        assertEquals("M", sizes[app.turn.top])
        app.tap(3)
        assertEquals("L", app.asked.last())
    }

    @Test
    fun a_late_answer_is_shown_when_it_comes() {
        val app = App(slow = true)
        app.tap(3)
        app.play()
        assertEquals("the app still has M", "M", sizes[app.turn.top])
        app.answer()
        app.play()
        assertEquals("L", sizes[app.turn.top])
    }

    @Test
    fun quick_steps_each_count_from_the_one_before() {
        val app = App(slow = true)
        repeat(3) { app.press(1) }
        app.answer()
        app.play()
        assertEquals(listOf("L", "XL", "2XL"), app.asked)
        assertEquals("2XL", sizes[app.turn.top])
    }

    @Test
    fun what_the_app_sets_during_a_flick_ends_it_and_stands() {
        for (value in listOf("XS", null)) {
            val app = App()
            app.flick()
            app.play(0.1)
            val asked = app.asked.size
            app.set(value)
            app.play()
            assertEquals(value, app.has)
            assertEquals("it asks for nothing more", asked, app.asked.size)
            if (value != null) assertEquals(value, sizes[app.turn.top])
        }
    }

    @Test
    fun what_the_app_sets_under_a_finger_waits_for_it_to_lift() {
        val app = App()
        app.drag(0.0, -45.0, 1.0)
        assertEquals("L", app.has)
        val at = app.turn.rotation
        app.set("XS")
        assertEquals("the ring stays with the finger", at, app.turn.rotation, 0.0)
        app.hear(app.ring.lift(app.has, 2.0, false))
        app.play()
        assertEquals("XS", app.has)
        assertEquals("XS", sizes[app.turn.top])
    }

    @Test
    fun a_flick_that_no_frame_drew_still_picks_where_it_rests() {
        val app = App()
        app.flick()
        val rests = sizes[app.turn.destination]
        app.turn.draw(100.0)
        app.play()
        assertEquals(rests, app.has)
        assertEquals(rests, sizes[app.turn.top])
    }

    @Test
    fun a_drag_the_system_takes_picks_the_nearest_and_a_touch_picks_nothing() {
        val app = App()
        app.drag(0.0, -45.0, 1.0)
        app.hear(app.ring.lose(app.has, false))
        app.play()
        assertEquals("L", app.has)
        app.ring.land(90.0, 0.0, 0)
        app.hear(app.ring.lose(app.has, false))
        app.play()
        assertEquals(listOf("L"), app.asked)
        assertEquals("L", sizes[app.turn.top])
    }

    @Test
    fun one_turned_off_mid_flick_rests_on_what_the_app_has() {
        val off = App()
        off.flick()
        off.play(0.1)
        val had = off.has
        off.ring.disable(had, false)
        off.play()
        assertEquals(had, off.has)
        assertEquals(had, sizes[off.turn.top])
    }

    @Test
    fun a_slow_first_frame_never_makes_it_jump() {
        val app = App()
        app.flick()
        val from = app.turn.rotation
        app.turn.draw(null)
        assertEquals("one frame's way", app.turn.move!!.speed / 60, app.turn.rotation - from, 3.0)
    }

    @Test
    fun quick_steps_turn_it_on_through_every_thing_and_never_back() {
        for (reduced in listOf(false, true)) for (by in listOf(1, -1)) {
            val app = App(reduced = reduced)
            val tops = mutableListOf(app.turn.top)
            var last = app.turn.rotation
            fun look() {
                assertTrue("reduced=$reduced by=$by: it turned back", (app.turn.rotation - last) * -by >= 0)
                last = app.turn.rotation
                if (app.turn.top != tops.last()) tops += app.turn.top
            }
            repeat(10) {
                app.press(by)
                look()
                app.play(0.05) { look() }
            }
            assertTrue("reduced=$reduced by=$by: it fell behind the key: $tops", tops.size >= 9)
            assertEquals("one after another", tops.indices.map { Math.floorMod(2 + by * it, 8) }, tops)
            app.play()
            assertEquals(10, app.asked.size)
            assertEquals(app.has, sizes[app.turn.top])
        }
    }

    @Test
    fun steps_no_frame_came_between_go_on_the_way_they_were_pressed() {
        val app = App()
        val from = app.turn.rotation
        repeat(6) { app.press(1) }
        app.play()
        assertEquals("L, XL, 2XL, 3XL, 4XL, XS", 6, app.asked.size)
        assertEquals(from - 6 * 45, app.turn.rotation, 1e-6)
        assertEquals("XS", sizes[app.turn.top])
    }

    @Test
    fun a_ring_of_one_thing_never_turns() {
        val ring = OuroRingChoices(listOf("only"), "only")
        assertNull(ring.step(1, "only", false))
        assertNull(ring.turn.move)
    }
}
