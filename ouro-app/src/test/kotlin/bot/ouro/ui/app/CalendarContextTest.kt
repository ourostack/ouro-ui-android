package bot.ouro.ui.app

import java.time.Instant
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarContextTest {
    private val now = at("2027-01-01T12:00:00Z")
    private val year = 366 * 86_400_000L
    private fun at(time: String) = Instant.parse(time).toEpochMilli()
    private fun zone(name: String, last: Json? = null, now: Long = this.now) = CalendarContext.timeZone(TimeZone.getTimeZone(name), now, last)

    private fun changes(zone: Json, year: String) =
        (zone["transitions"] as List<*>).map { HostMessages.obj(it)!! }
            .map { Instant.ofEpochMilli(it["at"] as Long).toString() to it["offsetSeconds"] }.filter { it.first.startsWith(year) }

    @Test fun `the clocks change at the minute they do in London and Los Angeles`() {
        assertEquals(listOf("2027-03-28T01:00:00Z" to 3600L, "2027-10-31T01:00:00Z" to 0L), changes(zone("Europe/London"), "2027"))
        assertEquals(listOf("2022-03-13T10:00:00Z" to -25_200L, "2022-11-06T09:00:00Z" to -28_800L), changes(zone("America/Los_Angeles"), "2022"))
        assertEquals(19_800L, zone("Asia/Kolkata")["offsetSeconds"])
        assertEquals(emptyList<Any?>(), zone("Asia/Kolkata")["transitions"])
    }

    @Test fun `a zone is in the shape core gives it, and covers five years back and one ahead`() {
        for (name in listOf("Europe/London", "America/Los_Angeles", "Africa/Casablanca", "Australia/Lord_Howe", "UTC")) {
            val zone = zone(name)
            val message = mapOf("v" to 3L, "now" to now, "type" to "device", "change" to "timeZone", "value" to zone)
            assertEquals(name, emptyList<String>(), HostMessages.messageProblems(message))
            assertTrue((zone["from"] as Long) <= now - 5 * year && (zone["until"] as Long) >= now + year)
        }
    }

    @Test fun `it stays the same until the zone changes or it runs out`() {
        val london = zone("Europe/London")
        assertSame(london, zone("Europe/London", london, now + 300 * 86_400_000L))
        assertNotSame(london, zone("Europe/London", london, now + 2 * year))
        assertNotSame(london, zone("Europe/London", london, now - 2 * year))
        assertEquals("America/Los_Angeles", zone("America/Los_Angeles", london)["name"])
    }

    @Test fun `a week starts where the region starts it, or where the person chose`() {
        assertEquals(7, CalendarContext.firstDayOfWeek(Locale.US))
        assertEquals(1, CalendarContext.firstDayOfWeek(Locale.UK))
        assertEquals(6, CalendarContext.firstDayOfWeek(Locale.forLanguageTag("ar-EG")))
        assertEquals(3, CalendarContext.firstDayOfWeek(Locale.forLanguageTag("en-US-u-fw-wed")))
    }
}
