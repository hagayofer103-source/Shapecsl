package com.shapecal

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import java.time.LocalDate
import kotlin.math.roundToInt

private const val DAY_FROM = 7 * 60
private const val DAY_TO = 23 * 60

fun DrawScope.shapeBlock(r: Rect, c: Category, alpha: Float = 1f) {
    val notch = minOf(r.width * 0.2f, r.height * 0.5f, 6 * density)
    val path = Path().apply {
        when (c.shape) {
            Shape.SHARP -> addRect(r)
            Shape.ROUNDED -> addRoundRect(RoundRect(r, CornerRadius(3 * density)))
            Shape.PILL -> addRoundRect(RoundRect(r, CornerRadius(minOf(r.width, r.height) / 2)))
            Shape.CONTOUR -> addRoundRect(RoundRect(r, CornerRadius(8 * density), CornerRadius(2 * density), CornerRadius(8 * density), CornerRadius(2 * density)))
            Shape.CHEVRON -> {
                moveTo(r.left, r.top); lineTo(r.right - notch, r.top); lineTo(r.right, r.center.y)
                lineTo(r.right - notch, r.bottom); lineTo(r.left, r.bottom); lineTo(r.left + notch, r.center.y); close()
            }
            Shape.CHAMFER -> {
                moveTo(r.left + notch, r.top); lineTo(r.right, r.top); lineTo(r.right - notch, r.bottom); lineTo(r.left, r.bottom); close()
            }
        }
    }
    drawPath(path, Color(c.color).copy(alpha = alpha))
    val ink = Color.White.copy(alpha = 0.6f * alpha)
    val gap = 4 * density
    val w = 0.8f * density
    clipPath(path) {
        when (c.pattern) {
            Pattern.SOLID -> {}
            Pattern.PINSTRIPE -> { var x = r.left + gap / 2; while (x < r.right) { drawLine(ink, Offset(x, r.top), Offset(x, r.bottom), w); x += gap } }
            Pattern.HATCH -> { var x = r.left - r.height; while (x < r.right) { drawLine(ink, Offset(x, r.bottom), Offset(x + r.height, r.top), w); x += gap } }
            Pattern.STIPPLE -> { var y = r.top + gap / 2; while (y < r.bottom) { var x = r.left + gap / 2; while (x < r.right) { drawCircle(ink, w, Offset(x, y)); x += gap }; y += gap } }
            Pattern.WAVES -> {
                var y = r.top + gap / 2
                while (y < r.bottom) {
                    val p = Path().apply {
                        moveTo(r.left, y); var x = r.left
                        while (x < r.right) { quadraticBezierTo(x + gap / 2, y - gap / 2, x + gap, y); quadraticBezierTo(x + gap * 1.5f, y + gap / 2, x + gap * 2, y); x += gap * 2 }
                    }
                    drawPath(p, ink, style = Stroke(w)); y += gap
                }
            }
            Pattern.DOUBLE_TRACK -> listOf(0.3f, 0.42f, 0.62f, 0.74f).forEach {
                val x = r.left + r.width * it; drawLine(ink, Offset(x, r.top), Offset(x, r.bottom), w)
            }
        }
    }
}

private class Geo(val w: Float, val h: Float, val d: Float, val weeks: Int, ribbonLanes: List<Int>) {
    val gutter = 22 * d
    val cellW = (w - gutter) / 7
    val cellH = h / weeks
    val lanes = ribbonLanes.map { minOf(it, 3) }
    fun top(week: Int) = week * cellH + 15 * d + lanes[week] * 5 * d
    fun bottom(week: Int) = (week + 1) * cellH - 3 * d
    fun y(week: Int, min: Int) = top(week) + (min.coerceIn(DAY_FROM, DAY_TO) - DAY_FROM) / (DAY_TO - DAY_FROM).toFloat() * (bottom(week) - top(week))
    fun left(col: Int) = gutter + col * cellW
}

private data class Hit(val rect: Rect, val event: Event)

@Composable
fun MonthGrid(
    first: LocalDate, weeks: Int, month: Int, events: List<Event>, mode: OverlapMode, filter: Category?,
    moving: Event?, onDay: (LocalDate) -> Unit, onLongPress: (List<Event>) -> Unit,
    onDrop: (Long, Int) -> Unit, onPreview: (Long, Int) -> Unit, modifier: Modifier,
) {
    val dark = isSystemInDarkTheme()
    val paper = if (dark) Color(0xFF151513) else Color(0xFFF7F4EE)
    val ink = if (dark) Color(0xFFE8E4DC) else Color(0xFF22211E)
    val d = LocalDensity.current.density
    val start = first.toEpochDay()
    val ribbons = remember(events, start, weeks) { (0 until weeks).map { layoutRibbons(events, start + it * 7) } }
    var size by remember { mutableStateOf(Size.Zero) }
    var drag by remember(moving) { mutableStateOf(Offset.Zero) }

    fun geo() = Geo(size.width, size.height, d, weeks, ribbons.map { r -> (r.maxOfOrNull { it.lane } ?: -1) + 1 })

    /** Everything on screen with its rectangle, in drawing order. */
    fun hits(g: Geo): List<Hit> = buildList {
        for (week in 0 until weeks) {
            ribbons[week].filter { it.lane < 3 }.forEach {
                val y = week * g.cellH + 15 * d + it.lane * 5 * d
                add(Hit(Rect(g.left(it.fromCol) + d, y, g.left(it.toCol + 1) - d, y + 4 * d), it.event))
            }
            for (col in 0..6) layoutDay(events, start + week * 7 + col, mode).filter { !it.hidden }.forEach {
                val x = g.left(col) + 2 * d
                val inner = g.cellW - 4 * d
                val y = g.y(week, it.from).coerceAtMost(g.bottom(week) - 3 * d)
                add(Hit(Rect(x + it.x0 * inner, y, x + it.x1 * inner - d / 2, maxOf(g.y(week, it.to), y + 3 * d)), it.event))
            }
        }
    }

    // Vertical drag is geared down (8 dp per 15 minutes) so snapping is controllable.
    fun delta(g: Geo): Pair<Long, Int> {
        val e = moving ?: return 0L to 0
        val day = e.startDay - start
        val col = Math.floorMod(day, 7L).toInt()
        val row = Math.floorDiv(day, 7L).toInt()
        val newCol = (col + (drag.x / g.cellW).roundToInt()).coerceIn(0, 6)
        // A long vertical drag (more than a full row) changes week; shorter drags change time.
        val rowShift = (drag.y / g.cellH).toInt()
        val newRow = (row + rowShift).coerceIn(0, weeks - 1)
        val rest = drag.y - rowShift * g.cellH
        val minutes = if (e.isRibbon) 0 else (rest / (8 * d)).roundToInt() * 15
        return ((newRow - row) * 7 + newCol - col).toLong() to minutes
    }

    val gestures = if (moving == null) {
        Modifier.pointerInput(events, mode, first) {
            detectTapGestures(
                onTap = { p ->
                    val g = geo()
                    if (p.x >= g.gutter) onDay(first.plusDays(((p.y / g.cellH).toInt().coerceIn(0, weeks - 1) * 7 + ((p.x - g.gutter) / g.cellW).toInt().coerceIn(0, 6)).toLong()))
                },
                onLongPress = { p ->
                    val near = hits(geo()).filter { it.rect.inflate(8 * d).contains(p) }.map { it.event }.distinct()
                    if (near.isNotEmpty()) onLongPress(near)
                },
            )
        }
    } else {
        Modifier.pointerInput(moving) {
            detectDragGestures(
                onDrag = { change, amount -> change.consume(); drag += amount; delta(geo()).let { onPreview(it.first, it.second) } },
                onDragEnd = { delta(geo()).let { onDrop(it.first, it.second) } },
                onDragCancel = { drag = Offset.Zero; onPreview(0, 0) },
            )
        }
    }

    Canvas(modifier.then(gestures)) {
        size = this.size
        val g = Geo(this.size.width, this.size.height, d, weeks, ribbons.map { r -> (r.maxOfOrNull { it.lane } ?: -1) + 1 })
        drawRect(paper)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10 * d; color = ink.toArgb() }
        for (week in 0 until weeks) {
            drawLine(ink.copy(alpha = 0.18f), Offset(0f, week * g.cellH), Offset(this.size.width, week * g.cellH), d / 2)
            listOf(8, 14, 20).forEach { hour ->
                val y = g.y(week, hour * 60)
                drawLine(ink.copy(alpha = 0.08f), Offset(g.gutter, y), Offset(this.size.width, y), d / 2)
                text.alpha = 110
                drawContext.canvas.nativeCanvas.drawText("%02d".format(hour), 4 * d, y + 3 * d, text)
            }
            for (col in 0..6) {
                val date = first.plusDays((week * 7 + col).toLong())
                text.alpha = if (date.monthValue == month) 255 else 80
                if (date == LocalDate.now()) drawCircle(ink.copy(alpha = 0.14f), 8 * d, Offset(g.left(col) + 9 * d, week * g.cellH + 8 * d))
                drawContext.canvas.nativeCanvas.drawText(date.dayOfMonth.toString(), g.left(col) + 4 * d, week * g.cellH + 12 * d, text)
                // Edge ticks: something lies outside 07:00-23:00, or is not shown.
                val blocks = layoutDay(events, date.toEpochDay(), mode)
                fun tick(y: Float) = drawLine(ink, Offset(g.left(col) + g.cellW * 0.4f, y), Offset(g.left(col) + g.cellW * 0.6f, y), 2 * d)
                if (blocks.any { it.from < DAY_FROM }) tick(g.top(week) - d)
                if (blocks.any { it.to > DAY_TO }) tick(g.bottom(week) + d)
                if (blocks.any { it.hidden } || ribbons[week].any { it.lane >= 3 && col in it.fromCol..it.toCol }) {
                    drawCircle(ink, 2 * d, Offset(g.left(col + 1) - 5 * d, week * g.cellH + 8 * d))
                }
            }
        }
        val all = hits(g)
        all.forEach { (r, e) ->
            val c = categoryOf(e)
            val alpha = if (moving == e) 0.3f else if (filter != null && filter != c) 0.15f else 1f
            if (!e.isRibbon && e.end - e.begin <= 15 * 60_000) {
                val m = Offset(r.center.x, r.top)
                val s = 4 * d
                val diamond = Path().apply { moveTo(m.x, m.y - s); lineTo(m.x + s, m.y); lineTo(m.x, m.y + s); lineTo(m.x - s, m.y); close() }
                drawPath(diamond, paper)
                drawPath(diamond, Color(c.color).copy(alpha = alpha), style = Stroke(1.5f * d))
            } else {
                // Paper halo: a nested shorter event visibly cuts into the longer one.
                if (!e.isRibbon && mode == OverlapMode.NESTED) drawRect(paper, r.inflate(1.5f * d).topLeft, r.inflate(1.5f * d).size)
                shapeBlock(r, c, alpha)
            }
        }
        if (moving != null) {
            val (days, minutes) = delta(g)
            all.filter { it.event == moving }.forEach { hit ->
                val day = moving.startDay - start + days
                val col = Math.floorMod(day, 7L).toInt()
                val week = Math.floorDiv(day, 7L).toInt()
                if (week in 0 until weeks) {
                    val x = g.left(col) + 2 * d
                    val y = if (moving.isRibbon) week * g.cellH + 15 * d else g.y(week, snapStart(moving.startMin, minutes))
                    val ghost = Rect(Offset(x, y), Size(g.cellW - 4 * d, maxOf(hit.rect.height, 4 * d)))
                    shapeBlock(ghost, categoryOf(moving), 0.9f)
                    drawRect(ink, ghost.topLeft, ghost.size, style = Stroke(1.5f * d))
                }
            }
        }
    }
}
