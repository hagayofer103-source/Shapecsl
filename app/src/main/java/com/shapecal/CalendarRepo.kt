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
            Instances.EVENT_COLOR_KEY, Instances.CALENDAR_DISPLAY_NAME,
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
                    colorKey = c.getString(12), calendarName = c.getString(13) ?: "",
                )
            }
        }
        return out
    }

    /** Moves one occurrence and returns an undo action, or null if the calendar refused. */
    fun move(e: Event, days: Long, minutes: Int): (() -> Unit)? {
        val zone = if (e.allDay) ZoneOffset.UTC else ZoneId.systemDefault()
        var start = Instant.ofEpochMilli(e.begin).atZone(zone).plusDays(days)
        if (!e.isRibbon && minutes != 0) {
            val m = snapStart(e.startMin, minutes)
            start = start.withHour(m / 60).withMinute(m % 60)
        }
        val newBegin = start.toInstant().toEpochMilli()
        val length = e.end - e.begin

        if (e.recurring) {
            // An exception changes this occurrence only; the series stays as it is.
            val v = ContentValues().apply {
                put(Events.ORIGINAL_INSTANCE_TIME, e.begin)
                put(Events.DTSTART, newBegin)
                put(Events.DURATION, if (e.allDay) "P${length / 86_400_000}D" else "P${length / 1000}S")
            }
            val uri = ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, e.id)
            val created = resolver.insert(uri, v) ?: return null
            val id = ContentUris.parseId(created)
            return { setTimes(id, e.begin, e.end) }
        }
        if (!setTimes(e.id, newBegin, newBegin + length)) return null
        return { setTimes(e.id, e.begin, e.end) }
    }

    private fun setTimes(id: Long, begin: Long, end: Long): Boolean {
        val v = ContentValues().apply { put(Events.DTSTART, begin); put(Events.DTEND, end) }
        return resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, id), v, null, null) > 0
    }

    /** Deletes a non-recurring event. */
    fun delete(e: Event) {
        resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, e.id), null, null)
    }
}
