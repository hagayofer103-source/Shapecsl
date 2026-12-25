package com.shapecal

/** One occurrence. Days are epoch days; minutes are local minutes of day. */
data class Event(
    val id: Long, val title: String, val begin: Long, val end: Long, val allDay: Boolean,
    val startDay: Long, val startMin: Int, val endDay: Long, val endMin: Int,
    val recurring: Boolean = false, val writable: Boolean = true,
    val color: Int = 0,
) {
    val isRibbon get() = allDay || end - begin >= 86_400_000L
}

/** x0 and x1 are fractions of the cell width; a higher depth is drawn on top. */
data class Block(val event: Event, val from: Int, val to: Int, val x0: Float, val x1: Float, val depth: Int)

private const val MIN_LEN = 15

fun timedOn(events: List<Event>, day: Long): List<Triple<Event, Int, Int>> =
    events.filter { !it.isRibbon && day in it.startDay..it.endDay }.mapNotNull {
        val from = if (day == it.startDay) it.startMin else 0
        val to = if (day == it.endDay) it.endMin else 1440
        if (day != it.startDay && to == 0) null else Triple(it, from, maxOf(to, from))
    }

private fun overlaps(a: Triple<Event, Int, Int>, b: Triple<Event, Int, Int>) =
    a.second < maxOf(b.third, b.second + MIN_LEN) && b.second < maxOf(a.third, a.second + MIN_LEN)

/** Blocks in drawing order. An overlapping event cuts into the longer (or earlier) one beneath it. */
fun layoutDay(events: List<Event>, day: Long, step: Float = 0.22f): List<Block> {
    val order = timedOn(events, day).sortedWith(compareBy({ it.second - it.third }, { it.second }, { it.first.id }))
    val depths = ArrayList<Int>()
    order.forEachIndexed { i, t ->
        depths.add((0 until i).filter { overlaps(order[it], t) }.maxOfOrNull { depths[it] + 1 } ?: 0)
    }
    // Narrow the step when the stack is deep, so every event keeps a visible edge.
    val inset = minOf(step, 0.7f / maxOf(depths.maxOrNull() ?: 1, 1))
    return order.indices.sortedBy { depths[it] }.map {
        val (e, from, to) = order[it]
        val d = depths[it]
        Block(e, from, to, d * inset, 1f - minOf(d, 3) * 0.04f, d)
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
