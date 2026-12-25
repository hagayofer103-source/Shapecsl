package com.shapecal

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import java.time.LocalDate

fun paperColor(dark: Boolean) = if (dark) Color(0xFF151513) else Color(0xFFE9E4DA)
fun cardColor(dark: Boolean) = if (dark) Color(0xFF222220) else Color(0xFFFDFBF7)
fun inkColor(dark: Boolean) = if (dark) Color(0xFFE8E4DC) else Color(0xFF22211E)

fun DrawScope.shapeBlock(r: Rect, s: Style, alpha: Float = 1f) {
    val notch = minOf(r.width * 0.2f, r.height * 0.5f, 6 * density)
    fun radius(dp: Float) = CornerRadius(dp * density)
    val path = Path().apply {
        when (s.shape) {
            Shape.SHARP -> addRect(r)
            Shape.ROUNDED -> addRoundRect(RoundRect(r, radius(3f)))
            Shape.PILL -> addRoundRect(RoundRect(r, CornerRadius(minOf(r.width, r.height) / 2)))
            Shape.CONTOUR -> addRoundRect(RoundRect(r, radius(9f), radius(2f), radius(9f), radius(2f)))
            Shape.CHEVRON -> {
                moveTo(r.left, r.top); lineTo(r.right - notch, r.top); lineTo(r.right, r.center.y)
                lineTo(r.right - notch, r.bottom); lineTo(r.left, r.bottom); lineTo(r.left + notch, r.center.y); close()
            }
            Shape.CHAMFER -> {
                moveTo(r.left + notch, r.top); lineTo(r.right, r.top); lineTo(r.right - notch, r.bottom); lineTo(r.left, r.bottom); close()
            }
        }
    }
    drawPath(path, Color(s.color).copy(alpha = alpha))
    val ink = Color.White.copy(alpha = 0.55f * alpha)
    val gap = 4 * density
    val w = 0.8f * density
    clipPath(path) {
        when (s.pattern) {
            Pattern.SOLID -> {}
            Pattern.PINSTRIPE -> { var x = r.left + gap / 2; while (x < r.right) { drawLine(ink, Offset(x, r.top), Offset(x, r.bottom), w); x += gap } }
            Pattern.HATCH -> { var x = r.left - r.height; while (x < r.right) { drawLine(ink, Offset(x, r.bottom), Offset(x + r.height, r.top), w); x += gap } }
            Pattern.STIPPLE -> { var y = r.top + gap / 2; while (y < r.bottom) { var x = r.left + gap / 2; while (x < r.right) { drawCircle(ink, w, Offset(x, y)); x += gap }; y += gap } }
            Pattern.WAVES -> {
                var y = r.top + gap / 2
                while (y < r.bottom) {
                    var x = r.left
                    var up = true
                    while (x < r.right) {
                        drawLine(ink, Offset(x, y + if (up) gap / 4 else -gap / 4), Offset(x + gap, y + if (up) -gap / 4 else gap / 4), w)
                        x += gap; up = !up
                    }
                    y += gap
                }
            }
            Pattern.DOUBLE_TRACK -> listOf(0.28f, 0.4f, 0.6f, 0.72f).forEach {
                val x = r.left + r.width * it; drawLine(ink, Offset(x, r.top), Offset(x, r.bottom), w)
            }
        }
    }
}

/** Row geometry. zoom 0 is the month; zoom 1 is the focused week filling the screen. */
private class Geo(
    val w: Float, val h: Float, val d: Float, val weeks: Int, ribbonLanes: List<Int>,
    val s: Settings, focus: Int, zoom: Float,
) {
    val gutter = if (s.hourLabels) 22 * d else 4 * d
    val cellW = (w - gutter) / 7
    val heights = List(weeks) {
        val even = h / weeks
        if (weeks == 1) h else even + ((if (it == focus) h else 0f) - even) * zoom
    }
    val tops = heights.runningFold(0f) { a, b -> a + b }
    val lanes = ribbonLanes.map { minOf(it, 3) }
    fun top(week: Int) = tops[week] + 21 * d + lanes[week] * 6 * d
    fun bottom(week: Int) = maxOf(tops[week + 1] - 9 * d, top(week))
    fun y(week: Int, min: Int): Float {
        val from = s.dayStart * 60
        val to = s.dayEnd * 60
        return top(week) + (min.coerceIn(from, to) - from) / (to - from).toFloat() * (bottom(week) - top(week))
    }
    fun left(col: Int) = gutter + col * cellW
    fun row(y: Float) = (tops.indexOfFirst { it > y } - 1).let { if (it < 0) weeks - 1 else it }
}

@Composable
fun MonthGrid(
    first: LocalDate, weeks: Int, month: Int?, events: List<Event>, settings: Settings, dark: Boolean,
    styleOf: (Event) -> Style, focus: Int, zoom: Float, onDay: (LocalDate) -> Unit, modifier: Modifier,
) {
    val paper = paperColor(dark)
    val card = cardColor(dark)
    val ink = inkColor(dark)
    val d = LocalDensity.current.density
    val start = first.toEpochDay()
    val ribbons = remember(events, start, weeks) { (0 until weeks).map { layoutRibbons(events, start + it * 7) } }

    fun geo(w: Float, h: Float) =
        Geo(w, h, d, weeks, ribbons.map { r -> (r.maxOfOrNull { it.lane } ?: -1) + 1 }, settings, focus, zoom)

    fun hits(g: Geo, week: Int): List<Pair<Rect, Event>> = buildList {
        ribbons[week].filter { it.lane < 3 }.forEach {
            val y = g.tops[week] + 21 * d + it.lane * 6 * d
            add(Rect(g.left(it.fromCol) + d, y, g.left(it.toCol + 1) - d, y + 5 * d) to it.event)
        }
        for (col in 0..6) layoutDay(events, start + week * 7 + col).forEach {
            val x = g.left(col) + 2 * d
            val inner = g.cellW - 4 * d
            val y = g.y(week, it.from).coerceAtMost(g.bottom(week) - 3 * d)
            add(Rect(x + it.x0 * inner, y, x + it.x1 * inner - d / 2, maxOf(g.y(week, it.to), y + 3 * d)) to it.event)
        }
    }

    val taps = Modifier.pointerInput(first, weeks, settings, focus, zoom) {
        detectTapGestures { p ->
            val g = geo(size.width.toFloat(), size.height.toFloat())
            val col = ((p.x - g.gutter) / g.cellW).toInt().coerceIn(0, 6)
            onDay(first.plusDays((g.row(p.y) * 7 + col).toLong()))
        }
    }

    Canvas(modifier.then(taps)) {
        val g = geo(size.width, size.height)
        drawRect(paper)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * d }
        fun write(t: String, x: Float, y: Float, alpha: Int) {
            text.color = ink.toArgb(); text.alpha = alpha
            drawContext.canvas.nativeCanvas.drawText(t, x, y, text)
        }
        for (week in 0 until weeks) {
            if (g.heights[week] < 2 * d) continue
            clipRect(0f, g.tops[week], size.width, g.tops[week + 1]) {
                val corner = CornerRadius(10 * d)
                val top = Offset(d, g.tops[week] + 3 * d)
                val box = Size(size.width - 2 * d, maxOf(g.heights[week] - 8 * d, 0f))
                drawRoundRect(card, top, box, corner)
                drawRoundRect(ink.copy(alpha = 0.22f), top, box, corner, style = Stroke(d))
                listOf(8, 14, 20).filter { it in settings.dayStart..settings.dayEnd }.forEach { hour ->
                    val y = g.y(week, hour * 60)
                    if (settings.guideLines) drawLine(ink.copy(alpha = 0.08f), Offset(g.gutter, y), Offset(size.width, y), d / 2)
                    if (settings.hourLabels) write("%02d".format(hour), 5 * d, y + 3 * d, 110)
                }
                for (col in 0..6) {
                    val date = first.plusDays((week * 7 + col).toLong())
                    val inMonth = month == null || date.monthValue == month
                    if (date == LocalDate.now()) drawCircle(ink.copy(alpha = 0.14f), 9 * d, Offset(g.left(col) + 10 * d, g.tops[week] + 12 * d))
                    if (inMonth || settings.otherMonthDays) {
                        write(date.dayOfMonth.toString(), g.left(col) + 4 * d, g.tops[week] + 16 * d, if (inMonth) 255 else 80)
                    }
                    val blocks = layoutDay(events, date.toEpochDay())
                    fun tick(y: Float) = drawLine(ink, Offset(g.left(col) + g.cellW * 0.4f, y), Offset(g.left(col) + g.cellW * 0.6f, y), 2 * d)
                    if (blocks.any { it.from < settings.dayStart * 60 }) tick(g.top(week) - d)
                    if (blocks.any { it.to > settings.dayEnd * 60 }) tick(g.bottom(week) + 2 * d)
                    if (ribbons[week].any { it.lane >= 3 && col in it.fromCol..it.toCol }) {
                        drawCircle(ink, 2 * d, Offset(g.left(col + 1) - 5 * d, g.tops[week] + 12 * d))
                    }
                }
                hits(g, week).forEach { (r, e) ->
                    val s = styleOf(e)
                    val alpha = 1f
                    if (!e.isRibbon && e.end - e.begin <= 15 * 60_000) {
                        val m = Offset(r.center.x, r.top)
                        val k = 4 * d
                        val diamond = Path().apply { moveTo(m.x, m.y - k); lineTo(m.x + k, m.y); lineTo(m.x, m.y + k); lineTo(m.x - k, m.y); close() }
                        drawPath(diamond, card)
                        drawPath(diamond, Color(s.color).copy(alpha = alpha), style = Stroke(1.5f * d))
                    } else {
                        if (!e.isRibbon) r.inflate(1.5f * d).let { drawRect(card, it.topLeft, it.size) }
                        shapeBlock(r, s, alpha)
                    }
                }
            }
        }
    }
}
