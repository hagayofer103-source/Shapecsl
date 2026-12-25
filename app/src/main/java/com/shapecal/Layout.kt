package com.shapecal

/** One occurrence. Days are epoch days; minutes are local minutes of day. */
data class Event(
    val id: Long, val title: String, val begin: Long, val end: Long, val allDay: Boolean,
    val startDay: Long, val startMin: Int, val endDay: Long, val endMin: Int,
    val recurring: Boolean = false, val writable: Boolean = true,
    val colorKey: String? = null, val calendarName: String = "",
) {
    val isRibbon get() = allDay || end - begin >= 86_400_000L
}

enum class OverlapMode { SIDE_BY_SIDE, NESTED }

/** x0 and x1 are fractions of the cell width. */
data class Block(val event: Event, val from: Int, val to: Int, val x0: Float, val x1: Float, val depth: Int, val hidden: Boolean = false)

private const val MIN_LEN = 15

fun timedOn(events: List<Event>, day: Long): List<Triple<Event, Int, Int>> =
    events.filter { !it.isRibbon && day in it.startDay..it.endDay }.mapNotNull {
        val from = if (day == it.startDay) it.startMin else 0
        val to = if (day == it.endDay) it.endMin else 1440
        if (day != it.startDay && to == 0) null else Triple(it, from, maxOf(to, from))
    }

private fun overlaps(a: Triple<Event, Int, Int>, b: Triple<Event, Int, Int>) =
    a.second < maxOf(b.third, b.second + MIN_LEN) && b.second < maxOf(a.third, a.second + MIN_LEN)

/** Greedy columns: returns the lane of each item and the lane count of its overlap cluster. */
private fun lanes(items: List<Triple<Event, Int, Int>>): Map<Triple<Event, Int, Int>, Pair<Int, Int>> {
    val out = HashMap<Triple<Event, Int, Int>, Pair<Int, Int>>()
    val cluster = ArrayList<Pair<Triple<Event, Int, Int>, Int>>()
    val ends = ArrayList<Int>()
    var clusterEnd = -1
    fun flush() { cluster.forEach { out[it.first] = it.second to ends.size }; cluster.clear(); ends.clear() }
    for (t in items.sortedWith(compareBy({ it.second }, { -it.third }))) {
        if (t.second >= clusterEnd) flush()
        val end = maxOf(t.third, t.second + MIN_LEN)
        var lane = ends.indexOfFirst { it <= t.second }
        if (lane < 0) { lane = ends.size; ends.add(end) } else ends[lane] = end
        cluster.add(t to lane)
        clusterEnd = maxOf(clusterEnd, end)
    }
    flush()
    return out
}

/** Blocks in drawing order. */
fun layoutDay(events: List<Event>, day: Long, mode: OverlapMode): List<Block> {
    val items = timedOn(events, day)
    if (mode == OverlapMode.SIDE_BY_SIDE) {
        val l = lanes(items)
        return items.map {
            val (lane, n) = l.getValue(it)
            val shown = minOf(n, 2)
            Block(it.first, it.second, it.third, minOf(lane, 1) / shown.toFloat(), (minOf(lane, 1) + 1) / shown.toFloat(), 0, lane >= 2)
        }
    }
    // Nested: a shorter event sits inside every longer event it overlaps.
    val depth = HashMap<Triple<Event, Int, Int>, Int>()
    val longestFirst = items.sortedByDescending { it.third - it.second }
    for (t in longestFirst) {
        depth[t] = depth.entries
            .filter { overlaps(it.key, t) && it.key.third - it.key.second > t.third - t.second }
            .maxOfOrNull { it.value + 1 } ?: 0
    }
    return depth.values.distinct().sorted().flatMap { d ->
        val level = longestFirst.filter { depth[it] == d }
        val l = lanes(level)
        val step = minOf(d, 3)
        val left = step * 0.2f
        val width = 1f - left - step * 0.08f
        level.map {
            val (lane, n) = l.getValue(it)
            Block(it.first, it.second, it.third, left + width * lane / n, left + width * (lane + 1) / n, d)
        }
    }
}

data class Ribbon(val event: Event, val fromCol: Int, val toCol: Int, val lane: Int)

fun layoutRibbons(events: List<Event>, weekStart: Long): List<Ribbon> {
    val taken = ArrayList<Int>()
    return events.filter { it.isRibbon && it.startDay <= weekStart + 6 && it.endDay >= weekStart }
        .sortedWith(compareBy({ it.startDay }, { -it.endDay }))
        .map {
            val a = (maxOf(it.startDay, weekStart) - weekStart).toInt()
            val b = (minOf(it.endDay, weekStart + 6) - weekStart).toInt()
            var lane = taken.indexOfFirst { last -> last < a }
            if (lane < 0) { lane = taken.size; taken.add(b) } else taken[lane] = b
            Ribbon(it, a, b, lane)
        }
}

/** New start minute after a drag, snapped to 15 minutes and kept inside the day. */
fun snapStart(startMin: Int, delta: Int): Int =
    if (delta == 0) startMin else (Math.floorDiv(startMin + delta + 7, 15) * 15).coerceIn(0, 1425)
