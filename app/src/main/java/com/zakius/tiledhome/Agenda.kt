package com.zakius.tiledhome

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** An event as the phone's calendar stores it: whole days count from midnight in UTC, whatever the time zone. */
data class Event(val title: String, val begin: Long, val end: Long, val wholeDays: Boolean, val color: Int) {
    fun begins(zone: ZoneId): Instant = local(begin, zone)

    fun ends(zone: ZoneId): Instant = local(end, zone)

    private fun local(millis: Long, zone: ZoneId): Instant {
        val instant = Instant.ofEpochMilli(millis)
        if (!wholeDays) return instant
        return instant.atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant()
    }

    /** The first day it still takes place on, seen from [today]. */
    fun day(today: LocalDate, zone: ZoneId): LocalDate = maxOf(begins(zone).atZone(zone).toLocalDate(), today)
}

object Agenda {
    /**
     * The events that aren't over yet, soonest first. Those that take whole days follow the others of their day, because
     * a birthday mustn't push the next appointment off a small tile.
     */
    fun upcoming(events: List<Event>, now: Instant, zone: ZoneId): List<Event> {
        val today = now.atZone(zone).toLocalDate()
        return events.filter { it.ends(zone) > now || it.begins(zone) >= now }
            .sortedWith(compareBy({ it.day(today, zone) }, { it.wholeDays }, { it.begins(zone) }))
    }
}
