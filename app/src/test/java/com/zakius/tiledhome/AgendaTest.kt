package com.zakius.tiledhome

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class AgendaTest {
    private val warsaw = ZoneId.of("Europe/Warsaw")
    private val losAngeles = ZoneId.of("America/Los_Angeles")

    private fun at(text: String, zone: ZoneId): Instant = LocalDateTime.parse(text).atZone(zone).toInstant()

    private fun timed(title: String, from: String, to: String, zone: ZoneId = warsaw) =
        Event(title, at(from, zone).toEpochMilli(), at(to, zone).toEpochMilli(), false, 0)

    private fun wholeDays(title: String, from: String, to: String): Event {
        val (begin, end) = listOf(from, to).map { LocalDate.parse(it).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
        return Event(title, begin, end, true, 0)
    }

    private fun titles(events: List<Event>, now: String, zone: ZoneId = warsaw) =
        Agenda.upcoming(events, at(now, zone), zone).map { it.title }

    @Test
    fun leavesOutWhatIsOver() {
        val events = listOf(
            timed("over", "2026-12-23T08:00", "2026-12-23T09:00"),
            timed("running", "2026-12-23T08:30", "2026-12-23T10:00"),
            timed("reminder", "2026-12-23T09:00", "2026-12-23T09:00"),
        )
        assertEquals(listOf("running", "reminder"), titles(events, "2026-12-23T09:00"))
    }

    @Test
    fun putsWholeDaysAfterTheOtherEventsOfTheirDay() {
        val events = listOf(
            wholeDays("birthday", "2026-12-23", "2026-12-24"),
            timed("tomorrow", "2026-12-24T09:00", "2026-12-24T10:00"),
            timed("tonight", "2026-12-23T20:00", "2026-12-23T21:00"),
        )
        assertEquals(listOf("tonight", "birthday", "tomorrow"), titles(events, "2026-12-23T12:00"))
    }

    @Test
    fun countsATripThatHasBegunAsToday() {
        val events = listOf(
            wholeDays("trip", "2026-12-20", "2026-12-28"),
            timed("tomorrow", "2026-12-24T09:00", "2026-12-24T10:00"),
        )
        assertEquals(listOf("trip", "tomorrow"), titles(events, "2026-12-23T12:00"))
    }

    @Test
    fun wholeDaysEndAtLocalMidnight() {
        val birthday = listOf(wholeDays("birthday", "2026-12-23", "2026-12-24"))
        assertEquals(listOf("birthday"), titles(birthday, "2026-12-23T23:59", losAngeles))
        assertEquals(emptyList<String>(), titles(birthday, "2026-12-24T00:00", losAngeles))
        assertEquals(listOf("birthday"), titles(birthday, "2026-12-23T23:59", warsaw))
        assertEquals(emptyList<String>(), titles(birthday, "2026-12-24T00:00", warsaw))
    }
}
