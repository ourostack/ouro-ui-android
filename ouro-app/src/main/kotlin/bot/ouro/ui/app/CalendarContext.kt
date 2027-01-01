package bot.ouro.ui.app

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** What shared code needs to tell local days and weeks, which a time zone's name alone doesn't say. */
internal object CalendarContext {
    private const val DAY = 86_400_000L

    /** Core asks for five years back and one ahead. The rest lets one interval last, so a brain isn't sent a new one each day. */
    private const val MUST_REACH_BACK = 5 * 366 * DAY
    private const val MUST_REACH_AHEAD = 366 * DAY
    private const val TO_SPARE = 366 * DAY

    /** [zone]'s offsets around [now], or [last] while that still covers all it must. */
    fun timeZone(zone: TimeZone, now: Long, last: Json? = null): Json {
        if (last != null && last["name"] == zone.id && last["from"] as Long <= now - MUST_REACH_BACK && last["until"] as Long >= now + MUST_REACH_AHEAD) return last
        val from = now - MUST_REACH_BACK - TO_SPARE
        val until = now + MUST_REACH_AHEAD + TO_SPARE
        val transitions = mutableListOf<Json>()
        var at = from
        // No zone changes its offset twice in a day.
        while (at < until) {
            val next = minOf(at + DAY, until)
            if (zone.getOffset(next) != zone.getOffset(at)) {
                var before = at
                var after = next
                while (after - before > 1) {
                    val middle = before + (after - before) / 2
                    if (zone.getOffset(middle) == zone.getOffset(at)) before = middle else after = middle
                }
                if (after < until) transitions += mapOf("at" to after, "offsetSeconds" to zone.getOffset(after) / 1000L)
            }
            at = next
        }
        return mapOf("name" to zone.id, "from" to from, "until" to until, "offsetSeconds" to zone.getOffset(from) / 1000L, "transitions" to transitions)
    }

    /** Monday is 1 and Sunday is 7. Android 14 and later keep a person's own choice of first day in the locale. */
    fun firstDayOfWeek(region: Locale): Long {
        val chosen = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun").indexOf(region.getUnicodeLocaleType("fw"))
        return if (chosen >= 0) chosen + 1L else (Calendar.getInstance(region).firstDayOfWeek + 5) % 7 + 1L
    }
}
