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
import androidx.compose.ui.platform.LocalView
import java.time.temporal.ChronoUnit
import android.widget.Toast
import androidx.compose.animation.core.tween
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
    var lastDay by remember { mutableStateOf(LocalDate.now()) }
    var adding by remember { mutableStateOf<LocalDate?>(null) }
    var selected by remember { mutableStateOf<Event?>(null) }

    val month = monthBase.plusMonths(months.currentPage.toLong())
    val weekStart = weekBase.plusWeeks(weeks.currentPage.toLong())
    val inWeek = zoom.value == 1f && !pinching

    fun buzz(kind: Int = HapticFeedbackConstants.KEYBOARD_TAP) {
        if (settings.haptics) view.performHapticFeedback(kind)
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
    fun showWeek(toWeek: Boolean) {
        buzz()
        if (zoom.isRunning || (zoom.value == 1f) == toWeek) return
        scope.launch {
            pinching = true
            val count = weekCount(month, monday)
            // Open the week of the last day you tapped, if it is in this month.
            val pick = if (YearMonth.from(lastDay) == month) lastDay else LocalDate.now()
            val row = if (YearMonth.from(pick) == month) ChronoUnit.WEEKS.between(gridStart(month.atDay(1), monday), gridStart(pick, monday)).toInt() else 0
            align((row + 0.5f) / count)
            zoom.snapTo(if (toWeek) 0f else 0.999f)
            zoom.animateTo(if (toWeek) 1f else 0f, tween(350))
            pinching = false
        }
    }

    DisposableEffect(Unit) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { version++ }
        }
        context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    BackHandler(menuOpen || zoom.value > 0f) {
        if (menuOpen) menuOpen = false else showWeek(false)
    }

    if (menuOpen) {
        Box(Modifier.safeDrawingPadding()) { SettingsScreen(settings, { buzz(); onSettings(it) }, { menuOpen = false }) }
        return
    }

    // Reading version here redraws the grids after a style change.
    val styleOf: (Event) -> Style = remember(version) { { e -> prefs.style(e) } }

    Scaffold(containerColor = paperColor(dark)) { pad ->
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
                FilterChip(!inWeek, { showWeek(false) }, { Text("Month") }, Modifier.padding(end = 6.dp))
                FilterChip(inWeek, { showWeek(true) }, { Text("Week") })
                TextButton(onClick = { buzz(); menuOpen = true }) { Text("☰") }
            }
            Row(Modifier.padding(start = if (settings.hourLabels) 22.dp else 4.dp)) {
                (if (monday) "MTWTFSS" else "SMTWTFS").forEach {
                    Text(it.toString(), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 4.dp)) {
                val tapped: (LocalDate) -> Unit = { buzz(); day = it; lastDay = it }
                if (inWeek) HorizontalPager(weeks) { page ->
                    val first = weekBase.plusWeeks(page.toLong())
                    MonthGrid(first, 1, null, rememberEvents(repo, first, 7, version), settings, dark, styleOf, 0, 0f, tapped, Modifier.fillMaxSize())
                } else HorizontalPager(months, userScrollEnabled = zoom.value == 0f) { page ->
                    val m = monthBase.plusMonths(page.toLong())
                    val first = gridStart(m.atDay(1), monday)
                    val count = weekCount(m, monday)
                    MonthGrid(
                        first, count, m.monthValue, rememberEvents(repo, first, count * 7L, version), settings, dark, styleOf,
                        focus.coerceIn(0, count - 1), if (page == months.currentPage) zoom.value else 0f, tapped, Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    day?.let { date ->
        DaySheet(
            date, rememberEvents(repo, date, 1, version), styleOf,
            onDismiss = { day = null }, onAdd = { buzz(); adding = date }, onEvent = { buzz(); selected = it },
        )
    }

    adding?.let { date ->
        val calendars = remember { repo.calendars() }
        EditSheet(
            null, newDraft(date, calendars.firstOrNull()?.first ?: -1), calendars,
            onDismiss = { adding = null }, onPress = { buzz() }, onDelete = {}, onMore = {},
            onSave = { draft ->
                adding = null
                buzz()
                scope.launch {
                    val id = withContext(Dispatchers.IO) { runCatching { repo.add(draft) }.getOrNull() }
                    if (id == null) toast(context, "Couldn't save the event") else prefs.setStyle(id, draft.style)
                    version++
                }
            },
        )
    }

    selected?.let { e ->
        val old = remember(e) { draftOf(e, prefs.style(e)) }
        EditSheet(
            e, old, emptyList(),
            onDismiss = { selected = null }, onPress = { buzz() },
            onSave = { draft ->
                selected = null
                scope.launch {
                    val id = withContext(Dispatchers.IO) { runCatching { if (e.writable) repo.update(e, old, draft) else e.id }.getOrNull() }
                    if (id == null) toast(context, "Couldn't save the change")
                    else if (draft.style != old.style || id != e.id) prefs.setStyle(id, draft.style)
                    version++
                }
            },
            onDelete = {
                selected = null
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { runCatching { repo.delete(e) }.getOrDefault(false) }
                    if (!ok) toast(context, "Couldn't delete the event")
                    version++
                }
            },
            onMore = {
                selected = null
                val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id)
                open(context, Intent(Intent.ACTION_EDIT, uri)
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end))
            },
        )
    }
}

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

private fun open(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
}
