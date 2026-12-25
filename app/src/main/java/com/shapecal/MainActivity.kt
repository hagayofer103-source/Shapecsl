package com.shapecal

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import android.view.HapticFeedbackConstants
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.*
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val prefs = remember { Prefs(applicationContext) }
            var settings by remember { mutableStateOf(prefs.load()) }
            val dark = when (settings.theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
            LaunchedEffect(dark) {
                val bar = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(bar, bar)
            }
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                // The week always reads left to right, even on a Hebrew phone.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Surface(Modifier.fillMaxSize(), color = paperColor(dark)) {
                        PermissionGate { CalendarScreen(prefs, settings, dark) { settings = it; prefs.save(it) } }
                    }
                }
            }
        }
    }
}

private val permissions = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

@Composable
private fun PermissionGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> granted = r.values.all { it } }
    if (granted) content() else Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text("ShapeCal needs access to your calendar.", textAlign = TextAlign.Center)
        Button(onClick = { ask.launch(permissions) }) { Text("Allow") }
    }
}

private val monthBase = YearMonth.of(2000, 1)

private fun gridStart(date: LocalDate, mondayFirst: Boolean): LocalDate =
    date.minusDays((if (mondayFirst) date.dayOfWeek.value - 1 else date.dayOfWeek.value % 7).toLong())

private fun weekCount(m: YearMonth, mondayFirst: Boolean) =
    (ChronoUnit.DAYS.between(gridStart(m.atDay(1), mondayFirst), m.atDay(1)).toInt() + m.lengthOfMonth() + 6) / 7

@Composable
private fun rememberEvents(repo: CalendarRepo, first: LocalDate, days: Long, version: Int): List<Event> {
    val events by produceState(emptyList<Event>(), first, days, version) {
        value = withContext(Dispatchers.IO) { repo.load(first, first.plusDays(days - 1)) }
    }
    return events
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarScreen(prefs: Prefs, settings: Settings, dark: Boolean, onSettings: (Settings) -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val repo = remember { CalendarRepo(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val monday = settings.mondayFirst
    val weekBase = if (monday) LocalDate.of(2000, 1, 3) else LocalDate.of(2000, 1, 2)
    fun monthPage(m: YearMonth) = ChronoUnit.MONTHS.between(monthBase, m).toInt()
    fun weekPage(d: LocalDate) = ChronoUnit.WEEKS.between(weekBase, gridStart(d, monday)).toInt()

    val months = rememberPagerState(monthPage(YearMonth.now())) { 2400 }
    val weeks = rememberPagerState(weekPage(LocalDate.now())) { 10400 }
    val zoom = remember { Animatable(0f) }
    var pinching by remember { mutableStateOf(false) }
    var focus by remember { mutableIntStateOf(0) }
    var version by remember { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var day by remember { mutableStateOf<LocalDate?>(null) }
    var held by remember { mutableStateOf<LocalDate?>(null) }
    var adding by remember { mutableStateOf<LocalDate?>(null) }
    var selected by remember { mutableStateOf<Event?>(null) }
    var styling by remember { mutableStateOf<Event?>(null) }
    var moving by remember { mutableStateOf<Event?>(null) }
    var preview by remember { mutableStateOf(0L to 0) }

    val month = monthBase.plusMonths(months.currentPage.toLong())
    val weekStart = weekBase.plusWeeks(weeks.currentPage.toLong())
    val inWeek = zoom.value == 1f && !pinching

    fun buzz(kind: Int = HapticFeedbackConstants.KEYBOARD_TAP) {
        if (settings.haptics) view.performHapticFeedback(kind)
    }
    // A light tick when a swipe lands on another month or week.
    var lastPage by remember { mutableStateOf(months.settledPage to weeks.settledPage) }
    LaunchedEffect(months.settledPage, weeks.settledPage) {
        val now = months.settledPage to weeks.settledPage
        if (now != lastPage) { lastPage = now; buzz(HapticFeedbackConstants.CLOCK_TICK) }
    }
    LaunchedEffect(monday) { weeks.requestScrollToPage(weekPage(month.atDay(1))); zoom.snapTo(0f) }

    /** Point the month and week pagers at the same week before zooming between them. */
    suspend fun align(y: Float) {
        if (zoom.value == 0f) {
            val count = weekCount(month, monday)
            focus = (y * count).toInt().coerceIn(0, count - 1)
            weeks.requestScrollToPage(weekPage(gridStart(month.atDay(1), monday).plusWeeks(focus.toLong())))
        } else if (zoom.value == 1f) {
            val m = YearMonth.from(weekStart.plusDays(3))
            focus = ChronoUnit.WEEKS.between(gridStart(m.atDay(1), monday), weekStart).toInt()
            months.requestScrollToPage(monthPage(m))
        }
    }
    fun settle(target: Float) {
        buzz()
        scope.launch { zoom.animateTo(target); pinching = false }
    }
    fun toggleZoom() = scope.launch {
        val toWeek = zoom.value < 0.5f
        val today = LocalDate.now()
        val count = weekCount(month, monday)
        val row = if (YearMonth.from(today) == month) ChronoUnit.WEEKS.between(gridStart(month.atDay(1), monday), gridStart(today, monday)).toInt() else 0
        pinching = true
        align((row + 0.5f) / count)
        zoom.snapTo(if (toWeek) 0f else 0.999f)
        settle(if (toWeek) 1f else 0f)
    }

    DisposableEffect(Unit) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { version++ }
        }
        context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    BackHandler(menuOpen || moving != null || zoom.value > 0f) {
        if (menuOpen) menuOpen = false else if (moving != null) moving = null else toggleZoom()
    }

    if (menuOpen) {
        Box(Modifier.safeDrawingPadding()) { SettingsScreen(settings, { buzz(); onSettings(it) }, { menuOpen = false }) }
        return
    }

    fun drop(days: Long, minutes: Int) {
        val e = moving ?: return
        moving = null
        if (days == 0L && minutes == 0) return
        buzz(HapticFeedbackConstants.LONG_PRESS)
        scope.launch {
            val style = prefs.style(e)
            val undo = withContext(Dispatchers.IO) {
                runCatching { repo.move(e, days, minutes) { prefs.setStyle(it, style) } }.getOrNull()
            }
            version++
            if (undo == null) snackbar.showSnackbar("Couldn't move this event")
            else if (snackbar.showSnackbar("Moved", "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                withContext(Dispatchers.IO) { undo() }
                version++
            }
        }
    }

    // Reading version here redraws the grids after a style change.
    val styleOf: (Event) -> Style = remember(version) { { e -> prefs.style(e) } }

    Scaffold(containerColor = paperColor(dark), snackbarHost = { SnackbarHost(snackbar) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                val shown = if (inWeek) YearMonth.from(weekStart.plusDays(3)) else month
                Text(
                    shown.format(DateTimeFormatter.ofPattern("MMMM yyyy")),
                    Modifier.weight(1f).clickable {
                        buzz()
                        if (!inWeek) scope.launch { months.animateScrollToPage(monthPage(YearMonth.now())) }
                        else scope.launch { weeks.animateScrollToPage(weekPage(LocalDate.now())) }
                    },
                    style = MaterialTheme.typography.titleLarge,
                )
                TextButton(onClick = { moving = null; toggleZoom() }) { Text(if (inWeek) "Month" else "Week") }
                TextButton(onClick = { buzz(); moving = null; menuOpen = true }) { Text("☰") }
            }
            moving?.let { e ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    val date = LocalDate.ofEpochDay(e.startDay + preview.first).format(DateTimeFormatter.ofPattern("EEE d MMM"))
                    val time = if (e.isRibbon) "" else " " + clock(snapStart(e.startMin, preview.second))
                    Text("Drag to move: $date$time", Modifier.weight(1f))
                    TextButton(onClick = { moving = null }) { Text("Cancel") }
                }
            }
            Row(Modifier.padding(start = if (settings.hourLabels) 22.dp else 4.dp)) {
                (if (monday) "MTWTFSS" else "SMTWTFS").forEach {
                    Text(it.toString(), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
                }
            }
            Box(
                Modifier.fillMaxWidth().weight(1f).pointerInput(settings) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var span = 0f
                        var base = 0f
                        var active = false
                        var value = 0f
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val down = event.changes.filter { it.pressed }
                            if (down.size >= 2 && moving == null) {
                                val now = (down[0].position - down[1].position).getDistance()
                                if (!active) {
                                    active = true; span = now; base = zoom.value; value = base; pinching = true
                                    val y = (down[0].position.y + down[1].position.y) / 2 / size.height
                                    scope.launch { align(y) }
                                } else {
                                    value = (base + (now - span) / 150.dp.toPx()).coerceIn(0f, 1f)
                                    val v = value
                                    scope.launch { zoom.snapTo(v) }
                                }
                            }
                            if (active) event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                        if (active) settle(if (value > 0.5f) 1f else 0f)
                    }
                },
            ) {
                if (inWeek) HorizontalPager(weeks, userScrollEnabled = moving == null) { page ->
                    val first = weekBase.plusWeeks(page.toLong())
                    MonthGrid(
                        first, 1, null, rememberEvents(repo, first, 7, version), settings, dark, styleOf, 0, 0f,
                        moving.takeIf { page == weeks.currentPage },
                        { buzz(); day = it }, { buzz(HapticFeedbackConstants.LONG_PRESS); held = it },
                        ::drop, { d, m -> preview = d to m }, Modifier.fillMaxSize(),
                    )
                } else HorizontalPager(months, userScrollEnabled = moving == null && zoom.value == 0f) { page ->
                    val m = monthBase.plusMonths(page.toLong())
                    val first = gridStart(m.atDay(1), monday)
                    val count = weekCount(m, monday)
                    val current = page == months.currentPage
                    MonthGrid(
                        first, count, m.monthValue, rememberEvents(repo, first, count * 7L, version), settings, dark, styleOf,
                        focus.coerceIn(0, count - 1), if (current) zoom.value else 0f, moving.takeIf { current },
                        { buzz(); day = it }, { buzz(HapticFeedbackConstants.LONG_PRESS); held = it },
                        ::drop, { d, mins -> preview = d to mins }, Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    // Long press on a day: this is where Move lives.
    held?.let { date ->
        val list = rememberEvents(repo, date, 1, version).filter { date.toEpochDay() in it.startDay..it.endDay }
        AlertDialog(
            onDismissRequest = { held = null },
            title = { Text(date.format(DateTimeFormatter.ofPattern("EEE d MMMM"))) },
            confirmButton = { TextButton(onClick = { held = null; adding = date }) { Text("+ Add") } },
            dismissButton = { TextButton(onClick = { held = null }) { Text("Close") } },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (list.isEmpty()) Text("Nothing to move")
                    list.forEach { e ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Swatch(styleOf(e), Modifier.size(24.dp, 14.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                Text(e.title)
                                Text(timeText(e), style = MaterialTheme.typography.labelSmall)
                            }
                            if (e.writable) TextButton(onClick = {
                                buzz(); preview = 0L to 0; moving = e; held = null
                            }) { Text("Move") }
                        }
                    }
                }
            },
        )
    }

    day?.let { date ->
        DaySheet(
            date, rememberEvents(repo, date, 1, version), settings, styleOf,
            onDismiss = { day = null }, onAdd = { buzz(); adding = date }, onEvent = { buzz(); selected = it },
        )
    }

    selected?.let { e ->
        var confirm by remember(e) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(e.title) },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } },
            text = {
                Column {
                    Text(timeText(e))
                    TextButton(onClick = { styling = e; selected = null }) { Text("Change look") }
                    if (e.writable) TextButton(onClick = {
                        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id)
                        open(context, Intent(Intent.ACTION_EDIT, uri)
                            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
                            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end))
                        selected = null
                    }) { Text("Edit details") }
                    if (e.writable && !e.recurring) TextButton(onClick = {
                        if (confirm) {
                            selected = null
                            scope.launch { withContext(Dispatchers.IO) { repo.delete(e) }; version++ }
                        } else confirm = true
                        buzz()
                    }) { Text(if (confirm) "Tap again to delete" else "Delete") }
                }
            },
        )
    }

    styling?.let { e ->
        var style by remember(e) { mutableStateOf(prefs.style(e)) }
        AlertDialog(
            onDismissRequest = { styling = null },
            confirmButton = { TextButton(onClick = { prefs.setStyle(e.id, style); version++; buzz(); styling = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { styling = null }) { Text("Cancel") } },
            text = { StylePicker(style) { buzz(); style = it } },
        )
    }

    adding?.let { date ->
        val calendars = remember { repo.calendars() }
        AddSheet(date, calendars, onDismiss = { adding = null }) { draft ->
            adding = null
            scope.launch {
                val id = withContext(Dispatchers.IO) {
                    runCatching { repo.add(draft.calendarId, draft.title, draft.date, draft.allDay, draft.start, draft.end) }.getOrNull()
                }
                if (id == null) snackbar.showSnackbar("Couldn't save the event")
                else { prefs.setStyle(id, draft.style); version++; buzz(HapticFeedbackConstants.LONG_PRESS) }
            }
        }
    }
}

private fun open(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
}
