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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.*
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                // The week always reads left to right, even on a Hebrew phone.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Surface(Modifier.fillMaxSize()) { PermissionGate { CalendarScreen() } }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarScreen() {
    val context = LocalContext.current
    val repo = remember { CalendarRepo(context.applicationContext) }
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var mode by remember { mutableStateOf(OverlapMode.valueOf(prefs.getString("overlap", OverlapMode.SIDE_BY_SIDE.name)!!)) }
    var filter by remember { mutableStateOf<Category?>(null) }
    var version by remember { mutableIntStateOf(0) }
    var events by remember { mutableStateOf(emptyList<Event>()) }
    var day by remember { mutableStateOf<LocalDate?>(null) }
    var pressed by remember { mutableStateOf<List<Event>>(emptyList()) }
    var moving by remember { mutableStateOf<Event?>(null) }
    var preview by remember { mutableStateOf(0L to 0) }

    val first = month.atDay(1).let { it.minusDays((it.dayOfWeek.value % 7).toLong()) }
    val weeks = (month.atDay(1).dayOfWeek.value % 7 + month.lengthOfMonth() + 6) / 7

    DisposableEffect(Unit) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { version++ }
        }
        context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(month, version) {
        events = withContext(Dispatchers.IO) { repo.load(first, first.plusDays(weeks * 7L - 1)) }
    }
    BackHandler(moving != null) { moving = null }

    fun drop(days: Long, minutes: Int) {
        val e = moving ?: return
        moving = null
        if (days == 0L && minutes == 0) return
        scope.launch {
            val undo = withContext(Dispatchers.IO) { runCatching { repo.move(e, days, minutes) }.getOrNull() }
            version++
            if (undo == null) snackbar.showSnackbar("Couldn't move this event")
            else if (snackbar.showSnackbar("Moved", "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                withContext(Dispatchers.IO) { undo() }
                version++
            }
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { moving = null; month = month.minusMonths(1) }) { Text("‹") }
                Text(month.format(DateTimeFormatter.ofPattern("MMM yyyy")), Modifier.clickable { month = YearMonth.now() })
                TextButton(onClick = { moving = null; month = month.plusMonths(1) }) { Text("›") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    mode = if (mode == OverlapMode.NESTED) OverlapMode.SIDE_BY_SIDE else OverlapMode.NESTED
                    prefs.edit().putString("overlap", mode.name).apply()
                }) { Text(if (mode == OverlapMode.NESTED) "Overlap: nested" else "Overlap: side by side") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                categories.forEach { c ->
                    Column(Modifier.clickable { filter = if (filter == c) null else c }.padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Canvas(Modifier.size(28.dp, 14.dp)) { shapeBlock(Rect(Offset.Zero, size), c, if (filter == null || filter == c) 1f else 0.3f) }
                        Text(c.name, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            moving?.let { e ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    val date = LocalDate.ofEpochDay(e.startDay + preview.first).format(DateTimeFormatter.ofPattern("EEE d MMM"))
                    val time = if (e.isRibbon) "" else snapStart(e.startMin, preview.second).let { " %02d:%02d".format(it / 60, it % 60) }
                    Text("Drag to move: $date$time", Modifier.weight(1f))
                    TextButton(onClick = { moving = null }) { Text("Cancel") }
                }
            }
            Row(Modifier.padding(start = 22.dp)) {
                "SMTWTFS".forEach { Text(it.toString(), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall) }
            }
            MonthGrid(
                first, weeks, month.monthValue, events, mode, filter, moving,
                onDay = { day = it },
                onLongPress = { pressed = it },
                onDrop = ::drop,
                onPreview = { d, m -> preview = d to m },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }

    // Long press only opens this menu. Nothing moves until "Move" is chosen.
    if (pressed.isNotEmpty()) AlertDialog(
        onDismissRequest = { pressed = emptyList() },
        confirmButton = { TextButton(onClick = { pressed = emptyList() }) { Text("Close") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                pressed.forEach { e ->
                    Text(e.title + "  " + timeText(e))
                    if (e.writable) TextButton(onClick = {
                        // A multi-week or cross-month event may start off screen.
                        if (e.startDay < first.toEpochDay()) month = YearMonth.from(LocalDate.ofEpochDay(e.startDay))
                        preview = 0L to 0
                        moving = e
                        pressed = emptyList()
                    }) { Text(if (e.recurring) "Move this occurrence" else "Move") }
                    else Text("Read-only calendar", style = MaterialTheme.typography.labelSmall)
                }
            }
        },
    )

    day?.let { date ->
        ModalBottomSheet(onDismissRequest = { day = null }) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                Text(date.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), style = MaterialTheme.typography.titleMedium)
                val list = events.filter { date.toEpochDay() in it.startDay..it.endDay }.sortedWith(compareBy({ !it.isRibbon }, { it.begin }))
                if (list.isEmpty()) Text("Nothing planned")
                list.forEach { e ->
                    var confirm by remember(e) { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(e.title)
                            Text(timeText(e), style = MaterialTheme.typography.labelSmall)
                        }
                        if (e.writable) TextButton(onClick = {
                            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id)
                            open(context, Intent(Intent.ACTION_EDIT, uri)
                                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
                                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end))
                        }) { Text("Edit") }
                        // Series are deleted through Edit, so one tap can't remove them all.
                        if (e.writable && !e.recurring) TextButton(onClick = {
                            if (confirm) scope.launch { withContext(Dispatchers.IO) { repo.delete(e) }; version++ } else confirm = true
                        }) { Text(if (confirm) "Confirm" else "Delete") }
                    }
                }
                TextButton(onClick = {
                    val begin = date.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    open(context, Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin + 3_600_000))
                }) { Text("Add event") }
            }
        }
    }
}

private fun open(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
}

private fun timeText(e: Event): String {
    if (e.allDay) return "All day"
    fun t(m: Int) = "%02d:%02d".format(m / 60 % 24, m % 60)
    return t(e.startMin) + "–" + t(e.endMin)
}
