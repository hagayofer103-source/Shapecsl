package com.shapecal

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.*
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
import androidx.compose.ui.platform.LocalDensity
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
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            (listOf(style.color) + palette).distinct().forEach { c ->
                Box(Modifier.clickable { onChange(style.copy(color = c)) }.then(ring(c == style.color)).size(30.dp).background(Color(c), CircleShape))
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

data class Draft(val calendarId: Long, val title: String, val date: LocalDate, val allDay: Boolean, val start: Int, val end: Int, val style: Style)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(day: LocalDate, calendars: List<Pair<Long, String>>, onDismiss: () -> Unit, onSave: (Draft) -> Unit) {
    val context = LocalContext.current
    var draft by remember { mutableStateOf(Draft(calendars.firstOrNull()?.first ?: -1, "", day, false, 540, 600, Style(palette[5]))) }
    var menu by remember { mutableStateOf(false) }
    fun pickTime(now: Int, set: (Int) -> Unit) = TimePickerDialog(context, { _, h, m -> set(h * 60 + m) }, now / 60, now % 60, true).show()

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
            OutlinedTextField(draft.title, { draft = draft.copy(title = it) }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val d = draft.date
                    DatePickerDialog(context, { _, y, m, dd -> draft = draft.copy(date = LocalDate.of(y, m + 1, dd)) }, d.year, d.monthValue - 1, d.dayOfMonth).show()
                }) { Text(draft.date.format(DateTimeFormatter.ofPattern("EEE d MMM"))) }
                Spacer(Modifier.weight(1f))
                Text("All day  ")
                Switch(draft.allDay, { draft = draft.copy(allDay = it) })
            }
            if (!draft.allDay) Row {
                TextButton(onClick = { pickTime(draft.start) { draft = draft.copy(start = it, end = minOf(it + 60, 1439)) } }) { Text("From " + clock(draft.start)) }
                TextButton(onClick = { pickTime(draft.end) { draft = draft.copy(end = it) } }) { Text("To " + clock(draft.end)) }
            }
            Box {
                TextButton(onClick = { menu = true }) { Text(calendars.firstOrNull { it.first == draft.calendarId }?.second ?: "No writable calendar") }
                DropdownMenu(menu, { menu = false }) {
                    calendars.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { draft = draft.copy(calendarId = id); menu = false }) }
                }
            }
            StylePicker(draft.style) { draft = draft.copy(style = it) }
            Button(onClick = { onSave(draft) }, Modifier.fillMaxWidth().padding(top = 16.dp), enabled = draft.calendarId >= 0) { Text("Save") }
        }
    }
}

/** The day slides up over a dimmed calendar as a full timeline. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DaySheet(
    date: LocalDate, events: List<Event>, settings: Settings, styleOf: (Event) -> Style,
    onDismiss: () -> Unit, onAdd: () -> Unit, onEvent: (Event) -> Unit,
) {
    val day = date.toEpochDay()
    val ribbons = events.filter { it.isRibbon && day in it.startDay..it.endDay }
    val blocks = layoutDay(events, day, settings.mode)
    val from = minOf(settings.dayStart, (blocks.minOfOrNull { it.from } ?: 1440) / 60)
    val to = maxOf(settings.dayEnd, ((blocks.maxOfOrNull { it.to } ?: 0) + 59) / 60)
    val hour = 58.dp
    val surface = MaterialTheme.colorScheme.surface

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        scrimColor = Color.Black.copy(alpha = 0.55f),
    ) {
        Column(Modifier.fillMaxHeight(0.88f).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Light)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(date.format(DateTimeFormatter.ofPattern("EEEE")), style = MaterialTheme.typography.titleMedium)
                    Text(date.format(DateTimeFormatter.ofPattern("MMMM yyyy")), style = MaterialTheme.typography.labelMedium)
                }
                FilledTonalButton(onClick = onAdd) { Text("+ Add") }
            }
            ribbons.forEach { e ->
                Row(Modifier.fillMaxWidth().clickable { onEvent(e) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Swatch(styleOf(e), Modifier.size(32.dp, 14.dp))
                    Text("  " + e.title)
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            val scroll = rememberScrollState()
            val startPx = with(LocalDensity.current) { (hour * (settings.dayStart - from)).roundToPx() }
            LaunchedEffect(date) { scroll.scrollTo(startPx) }
            Box(Modifier.verticalScroll(scroll)) {
                BoxWithConstraints(Modifier.fillMaxWidth().height(hour * (to - from) + 24.dp)) {
                    val width = maxWidth - 48.dp
                    for (h in from..to) {
                        Text("%02d".format(h), Modifier.offset(y = hour * (h - from)), style = MaterialTheme.typography.labelSmall)
                        HorizontalDivider(Modifier.padding(start = 40.dp).offset(y = hour * (h - from) + 7.dp), thickness = 0.5.dp)
                    }
                    blocks.filter { !it.hidden }.forEach { b ->
                        val height = maxOf(hour * (b.to - b.from) / 60, 30.dp)
                        Box(
                            Modifier.offset(x = 46.dp + width * b.x0, y = hour * (b.from - from * 60) / 60 + 7.dp)
                                .size(width * (b.x1 - b.x0) - 2.dp, height).clickable { onEvent(b.event) },
                        ) {
                            Swatch(styleOf(b.event), Modifier.fillMaxSize())
                            Text(
                                b.event.title + "  " + timeText(b.event),
                                Modifier.padding(start = 8.dp, top = 4.dp, end = 8.dp).background(surface.copy(alpha = 0.88f)).padding(horizontal = 4.dp),
                                style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            // More than two side by side: the rest are listed by name.
            blocks.filter { it.hidden }.forEach { b -> TextButton(onClick = { onEvent(b.event) }) { Text("+ " + b.event.title + "  " + timeText(b.event)) } }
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
        toggle("Shorter event sits inside longer", s.nested) { s.copy(nested = it) }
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
