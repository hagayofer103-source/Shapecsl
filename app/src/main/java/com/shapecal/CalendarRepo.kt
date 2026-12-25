package com.shapecal

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

private const val JULIAN_EPOCH = 2440588L

class CalendarRepo(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun load(first: LocalDate, last: LocalDate): List<Event> {
        val zone = ZoneId.systemDefault()
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, first.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
            ContentUris.appendId(it, last.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli())
        }.build()
        val cols = arrayOf(
            Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY,
            Instances.START_DAY, Instances.START_MINUTE, Instances.END_DAY, Instances.END_MINUTE,
            Instances.RRULE, Instances.RDATE, Instances.CALENDAR_ACCESS_LEVEL,
            Instances.DISPLAY_COLOR,
        )
        val out = ArrayList<Event>()
        resolver.query(uri, cols, "${Instances.VISIBLE}=1", null, Instances.BEGIN)?.use { c ->
            while (c.moveToNext()) {
                var endDay = c.getLong(7) - JULIAN_EPOCH
                var endMin = c.getInt(8)
                val startDay = c.getLong(5) - JULIAN_EPOCH
                if (endMin == 0 && endDay > startDay) { endDay--; endMin = 1440 }
                out += Event(
                    c.getLong(0), c.getString(1) ?: "(no title)", c.getLong(2), c.getLong(3), c.getInt(4) == 1,
                    startDay, c.getInt(6), endDay, endMin,
                    recurring = !c.getString(9).isNullOrEmpty() || !c.getString(10).isNullOrEmpty(),
                    writable = c.getInt(11) >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR,
                    color = c.getInt(12),
                )
            }
        }
        return out
    }

    /** Writable calendars, the primary one first. */
    fun calendars(): List<Pair<Long, String>> {
        val c = CalendarContract.Calendars.CONTENT_URI
        val cols = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
        val where = "${CalendarContract.Calendars.VISIBLE}=1 AND ${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL}>=${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}"
        val out = ArrayList<Pair<Long, String>>()
        resolver.query(c, cols, where, null, "${CalendarContract.Calendars.IS_PRIMARY} DESC")?.use {
            while (it.moveToNext()) out += it.getLong(0) to (it.getString(1) ?: "Calendar")
        }
        return out
    }

    private fun times(x: Draft): Pair<Long, Long> {
        val zone = if (x.allDay) ZoneOffset.UTC else ZoneId.systemDefault()
        fun at(d: LocalDate, m: Int) = d.atTime(m / 60, m % 60).atZone(zone).toInstant().toEpochMilli()
        if (x.allDay) return at(x.date, 0) to at(maxOf(x.endDate, x.date).plusDays(1), 0)
        val begin = at(x.date, x.start)
        var end = at(maxOf(x.endDate, x.date), x.end)
        if (end < begin) end = at(x.date.plusDays(1), x.end)
        return begin to end
    }

    private fun zoneName(allDay: Boolean) = if (allDay) "UTC" else ZoneId.systemDefault().id

    /** Returns the new event id, or null if the calendar refused. */
    fun add(x: Draft): Long? {
        val (begin, end) = times(x)
        val v = ContentValues().apply {
            put(Events.CALENDAR_ID, x.calendarId)
            put(Events.TITLE, x.title)
            put(Events.DTSTART, begin)
            put(Events.DTEND, end)
            put(Events.ALL_DAY, if (x.allDay) 1 else 0)
            put(Events.EVENT_TIMEZONE, zoneName(x.allDay))
        }
        return resolver.insert(Events.CONTENT_URI, v)?.let { ContentUris.parseId(it) }
    }

    /**
     * Saves title and time changes. For a repeating event only this occurrence changes.
     * Returns the id that now holds the occurrence, or null if the calendar refused.
     */
    fun update(e: Event, old: Draft, x: Draft): Long? {
        val moved = old.date != x.date || old.endDate != x.endDate || old.start != x.start || old.end != x.end || old.allDay != x.allDay
        if (!moved && old.title == x.title) return e.id
        val (begin, end) = if (moved) times(x) else e.begin to e.end
        val v = ContentValues().apply {
            put(Events.TITLE, x.title)
            if (moved) {
                put(Events.DTSTART, begin)
                put(Events.ALL_DAY, if (x.allDay) 1 else 0)
                put(Events.EVENT_TIMEZONE, zoneName(x.allDay))
            }
        }
        if (e.recurring) {
            v.put(Events.ORIGINAL_INSTANCE_TIME, e.begin)
            v.put(Events.DTSTART, begin)
            v.put(Events.DURATION, if (x.allDay) "P${(end - begin) / 86_400_000}D" else "P${(end - begin) / 1000}S")
            return resolver.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, e.id), v)?.let { ContentUris.parseId(it) }
        }
        if (moved) v.put(Events.DTEND, end)
        return if (resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, e.id), v, null, null) > 0) e.id else null
    }

    /** Deletes the event, or only this occurrence of a repeating one. */
    fun delete(e: Event): Boolean {
        if (e.recurring) {
            val v = ContentValues().apply {
                put(Events.ORIGINAL_INSTANCE_TIME, e.begin)
                put(Events.STATUS, Events.STATUS_CANCELED)
            }
            return resolver.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, e.id), v) != null
        }
        return resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, e.id), null, null) > 0
    }
}
