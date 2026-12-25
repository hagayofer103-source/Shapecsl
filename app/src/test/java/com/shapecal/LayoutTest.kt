package com.shapecal

import org.junit.Assert.*
import org.junit.Test

private fun ev(id: Long, from: Int, to: Int) =
    Event(id, "e$id", from * 60_000L, to * 60_000L, false, 0, from, 0, to)

class LayoutTest {
    @Test fun sideBySideSplitsTheCell() {
        val b = layoutDay(listOf(ev(1, 540, 720), ev(2, 600, 660)), 0, OverlapMode.SIDE_BY_SIDE)
        assertEquals(listOf(0f, 0.5f), b.map { it.x0 }.sorted())
    }
    @Test fun nestedPutsShorterInsideLonger() {
        val b = layoutDay(listOf(ev(2, 600, 660), ev(1, 540, 720)), 0, OverlapMode.NESTED)
        assertEquals(1L, b[0].event.id)
        assertEquals(1f, b[0].x1 - b[0].x0, 0.001f)
        assertTrue(b[1].x0 > b[0].x0 && b[1].x1 < b[0].x1)
    }
    @Test fun equalLengthsStayVisibleWhenNested() {
        val b = layoutDay(listOf(ev(1, 540, 600), ev(2, 540, 600)), 0, OverlapMode.NESTED)
        assertTrue(b[0].x1 <= b[1].x0 || b[1].x1 <= b[0].x0)
    }
    @Test fun thirdLaneIsFlagged() {
        val b = layoutDay(listOf(ev(1, 540, 600), ev(2, 540, 600), ev(3, 540, 600)), 0, OverlapMode.SIDE_BY_SIDE)
        assertEquals(1, b.count { it.hidden })
    }
    @Test fun dragSnapsToQuarterHours() {
        assertEquals(555, snapStart(540, 15))
        assertEquals(540, snapStart(540, 0))
        assertEquals(0, snapStart(10, -60))
    }
}
