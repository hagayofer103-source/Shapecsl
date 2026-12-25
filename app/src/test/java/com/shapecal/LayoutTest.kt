package com.shapecal

import org.junit.Assert.*
import org.junit.Test

private fun ev(id: Long, from: Int, to: Int) =
    Event(id, "e$id", from * 60_000L, to * 60_000L, false, 0, from, 0, to)

class LayoutTest {
    @Test fun shorterCutsIntoLonger() {
        val b = layoutDay(listOf(ev(2, 600, 660), ev(1, 540, 720)), 0)
        assertEquals(1L, b[0].event.id)
        assertTrue(b[1].x0 > b[0].x0 && b[1].x1 <= b[0].x1)
    }
    @Test fun sameTimeStacksInsteadOfSplitting() {
        val b = layoutDay(listOf(ev(1, 540, 600), ev(2, 540, 600)), 0)
        assertEquals(listOf(0, 1), b.map { it.depth })
        assertTrue(b[1].x1 > 0.9f)
    }
    @Test fun deepStacksStayVisible() {
        val b = layoutDay((1L..6L).map { ev(it, 540, 600) }, 0)
        assertEquals(6, b.map { it.x0 }.distinct().size)
        assertTrue(b.all { it.x1 > it.x0 })
    }
}
