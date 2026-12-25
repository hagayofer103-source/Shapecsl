package com.shapecal

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter

fun clock(m: Int) = "%02d:%02d".format(m / 60 % 24, m % 60)
fun timeText(e: Event) = if (e.allDay) "All day" else clock(e.startMin) + "–" + clock(e.endMin)

@Composable
fun Swatch(style: Style, modifier: Modifier) = Canvas(modifier) { shapeBlock(Rect(Offset.Zero, size), style) }

@Composable
fun StylePicker(style: Style, onChange: (Style) -> Unit) {
    val line = MaterialTheme.colorScheme.onSurface
    fun ring(on: Boolean) = Modifier.border(2.dp, if (on) line else Color.Transparent).padding(5.dp)
    Column {
        Swatch(style, Modifier.fillMaxWidth().height(44.dp))
        Text("Color", Modifier.padding(top = 12.dp))
        (listOf(style.color) + palette).distinct().chunked(7).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { c ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Box(Modifier.clickable { onChange(style.copy(color = c)) }.then(ring(c == style.color)).size(30.dp).background(Color(c), CircleShape))
                    }
                }
                repeat(7 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Text("Shape", Modifier.padding(top = 8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Shape.values().forEach { s ->
                Box(Modifier.clickable { onChange(style.copy(shape = s)) }.then(ring(s == style.shape))) {
                    Swatch(style.copy(shape = s), Modifier.size(42.dp, 26.dp))
                }
            }
        }
        Text("Texture", Modifier.padding(top = 8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Pattern.values().forEach { p ->
                Box(Modifier.clickable { onChange(style.copy(pattern = p)) }.then(ring(p == style.pattern))) {
                    Swatch(style.copy(pattern = p), Modifier.size(42.dp, 26.dp))
                }
            }
        }
    }
}

data class Draft(
    val calendarId: Long, val title: String, val date: LocalDate, val endDate: LocalDate,
    val allDay: Boolean, val start: Int, val end: Int, val style: Style,
)

fun newDraft(day: LocalDate, calendarId: Long) = Draft(calendarId, "", day, day, false, 540, 600, Style(palette[17]))

fun draftOf(e: Event, style: Style): Draft {
    val zone = if (e.allDay) ZoneOffset.UTC else ZoneId.systemDefault()
    val a = Instant.ofEpochMilli(e.begin).atZone(zone)
    var b = Instant.ofEpochMilli(e.end).atZone(zone)
    if (e.allDay) b = b.minusDays(1)
    return Draft(-1, e.title, a.toLocalDate(), b.toLocalDate(), e.allDay, a.hour * 60 + a.minute, b.hour * 60 + b.minute, style)
}

/** Adds an event (existing == null) or edits one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditSheet(
    existing: Event?, initial: Draft, calendars: List<Pair<Long, String>>, onDismiss: () -> Unit,
    onPress: () -> Unit, onSave: (Draft) -> Unit, onDelete: () -> Unit, onMore: () -> Unit,
) {
    val context = LocalContext.current
    var draft by remember { mutableStateOf(initial) }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val writable = existing?.writable ?: true
    fun pickTime(now: Int, set: (Int) -> Unit) {
        onPress()
        TimePickerDialog(context, { _, h, m -> set(h * 60 + m) }, now / 60, now % 60, true).show()
    }
    fun pickDate(now: LocalDate, set: (LocalDate) -> Unit) {
        onPress()
        DatePickerDialog(context, { _, y, m, d -> set(LocalDate.of(y, m + 1, d)) }, now.year, now.monthValue - 1, now.dayOfMonth).show()
    }
    val dateFormat = DateTimeFormatter.ofPattern("EEE d MMM")

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
            if (writable) {
                OutlinedTextField(draft.title, { draft = draft.copy(title = it) }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("All day  ")
                    Switch(draft.allDay, { onPress(); draft = draft.copy(allDay = it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Starts", Modifier.weight(1f))
                    TextButton(onClick = {
                        pickDate(draft.date) { new ->
                            val length = draft.endDate.toEpochDay() - draft.date.toEpochDay()
                            draft = draft.copy(date = new, endDate = new.plusDays(length))
                        }
                    }) { Text(draft.date.format(dateFormat)) }
                    if (!draft.allDay) TextButton(onClick = {
                        pickTime(draft.start) { draft = draft.copy(start = it, end = (draft.end + it - draft.start).coerceIn(0, 1439)) }
                    }) { Text(clock(draft.start)) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Ends", Modifier.weight(1f))
                    TextButton(onClick = { pickDate(draft.endDate) { draft = draft.copy(endDate = maxOf(it, draft.date)) } }) { Text(draft.endDate.format(dateFormat)) }
                    if (!draft.allDay) TextButton(onClick = { pickTime(draft.end) { draft = draft.copy(end = it) } }) { Text(clock(draft.end)) }
                }
            } else {
                Text(draft.title + " (read-only calendar)")
            }
            if (existing == null) Box {
                TextButton(onClick = { onPress(); menu = true }) { Text(calendars.firstOrNull { it.first == draft.calendarId }?.second ?: "No writable calendar") }
                DropdownMenu(menu, { menu = false }) {
                    calendars.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { onPress(); draft = draft.copy(calendarId = id); menu = false }) }
                }
            }
            if (existing?.recurring == true) Text("Repeating event: time, title and delete apply to this day only.", style = MaterialTheme.typography.labelSmall)
            StylePicker(draft.style) { onPress(); draft = draft.copy(style = it) }
            Button(onClick = { onSave(draft) }, Modifier.fillMaxWidth().padding(top = 16.dp), enabled = existing != null || draft.calendarId >= 0) { Text("Save") }
            if (existing != null && writable) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { onPress(); onMore() }) { Text("Repeat & reminders") }
                    TextButton(onClick = { onPress(); if (confirm) onDelete() else confirm = true }) { Text(if (confirm) "Tap again to delete" else "Delete") }
                }
            }
        }
    }
}

/** The whole day fits on screen; pinch to stretch it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DaySheet(
    date: LocalDate, events: List<Event>, styleOf: (Event) -> Style,
    onDismiss: () -> Unit, onAdd: () -> Unit, onEvent: (Event) -> Unit,
) {
    val day = date.toEpochDay()
    val ribbons = events.filter { it.isRibbon && day in it.startDay..it.endDay }
    val blocks = layoutDay(events, day, 0.4f)
    val surface = MaterialTheme.colorScheme.surface
    var scale by remember(date) { mutableFloatStateOf(1f) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        scrimColor = Color.Black.copy(alpha = 0.55f),
    ) {
        Column(Modifier.fillMaxHeight(0.95f).padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Light)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(date.format(DateTimeFormatter.ofPattern("EEEE")), style = MaterialTheme.typography.titleMedium)
                    Text(date.format(DateTimeFormatter.ofPattern("MMMM yyyy")), style = MaterialTheme.typography.labelMedium)
                }
                FilledTonalButton(onClick = onAdd) { Text("+ Add") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                ribbons.forEach { e ->
                    Row(Modifier.clickable { onEvent(e) }.padding(end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Swatch(styleOf(e), Modifier.size(28.dp, 12.dp))
                        Text("  " + e.title)
                    }
                }
            }
            BoxWithConstraints(
                Modifier.fillMaxWidth().weight(1f).pointerInput(date) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var last = 0f
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val down = event.changes.filter { it.pressed }
                            if (down.size >= 2) {
                                val span = (down[0].position - down[1].position).getDistance()
                                if (last > 0f && span > 0f) {
                                    val next = (scale * span / last).coerceIn(1f, 6f)
                                    val centre = (down[0].position.y + down[1].position.y) / 2
                                    val target = ((scroll.value + centre) * (next / scale) - centre).toInt()
                                    scale = next
                                    scope.launch { withFrameNanos { }; scroll.scrollTo(target) }
                                }
                                last = span
                                event.changes.forEach { it.consume() }
                            } else last = 0f
                        } while (event.changes.any { it.pressed })
                    }
                },
            ) {
                val hour = (maxHeight - 16.dp) / 24 * scale
                Box(Modifier.verticalScroll(scroll)) {
                    BoxWithConstraints(Modifier.fillMaxWidth().height(hour * 24 + 16.dp)) {
                        val width = maxWidth - 30.dp
                        val every = if (hour >= 36.dp) 1 else 2
                        for (h in 0..24) {
                            if (h % every == 0) Text("%02d".format(h), Modifier.offset(y = hour * h), style = MaterialTheme.typography.labelSmall)
                            HorizontalDivider(Modifier.padding(start = 24.dp).offset(y = hour * h + 8.dp), thickness = 0.5.dp)
                        }
                        blocks.forEach { b ->
                            val height = maxOf(hour * (b.to - b.from) / 60, 16.dp)
                            val full = width * (b.x1 - b.x0)
                            // Leave the label in the part that a later block doesn't cover.
                            val covering = blocks.filter { it.depth > b.depth && it.from < b.to && it.to > b.from }.minOfOrNull { it.x0 }
                            val room = if (covering == null) full else width * (covering - b.x0)
                            Box(
                                Modifier.offset(x = 28.dp + width * b.x0, y = hour * b.from / 60 + 8.dp)
                                    .size(full, height).clickable { onEvent(b.event) }
                                    .background(surface).padding(1.dp),
                            ) {
                                Swatch(styleOf(b.event), Modifier.fillMaxSize())
                                Text(
                                    if (height >= 30.dp) b.event.title + "\n" + timeText(b.event) else b.event.title,
                                    Modifier.widthIn(max = room).padding(start = 6.dp, end = 4.dp).background(surface.copy(alpha = 0.88f)).padding(horizontal = 4.dp),
                                    style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(s: Settings, onChange: (Settings) -> Unit, onBack: () -> Unit) {
    @Composable
    fun toggle(label: String, value: Boolean, set: (Boolean) -> Settings) =
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            Switch(value, { onChange(set(it)) })
        }

    @Composable
    fun stepper(label: String, value: Int, range: IntRange, set: (Int) -> Settings) =
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            TextButton(onClick = { onChange(set(value - 1)) }, enabled = value > range.first) { Text("−") }
            Text("%02d:00".format(value))
            TextButton(onClick = { onChange(set(value + 1)) }, enabled = value < range.last) { Text("+") }
        }

    Column(Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState())) {
        TextButton(onClick = onBack) { Text("‹ Back") }
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        toggle("Hours on the left", s.hourLabels) { s.copy(hourLabels = it) }
        toggle("Hour guide lines", s.guideLines) { s.copy(guideLines = it) }
        toggle("Days from other months", s.otherMonthDays) { s.copy(otherMonthDays = it) }
        toggle("Week starts on Monday", s.mondayFirst) { s.copy(mondayFirst = it) }
        toggle("Haptics", s.haptics) { s.copy(haptics = it) }
        stepper("Day starts", s.dayStart, 0..12) { s.copy(dayStart = it) }
        stepper("Day ends", s.dayEnd, 13..24) { s.copy(dayEnd = it) }
        Text("Theme", Modifier.padding(top = 8.dp))
        Row {
            listOf("System", "Light", "Dark").forEachIndexed { i, name ->
                FilterChip(s.theme == i, { onChange(s.copy(theme = i)) }, { Text(name) }, Modifier.padding(end = 8.dp))
            }
        }
    }
}
