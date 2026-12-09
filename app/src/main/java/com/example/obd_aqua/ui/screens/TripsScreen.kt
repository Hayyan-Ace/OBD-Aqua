package com.example.obd_aqua.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.obd_aqua.data.db.SampleDao
import com.example.obd_aqua.data.db.TripDao
import com.example.obd_aqua.data.db.TripEntity
import com.example.obd_aqua.data.db.TripSource
import com.example.obd_aqua.data.db.TripSummaryDao
import com.example.obd_aqua.data.db.TripSummaryEntity
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.trips.TripExport
import com.example.obd_aqua.trips.TripRecorder
import com.example.obd_aqua.ui.components.ChartSeries
import com.example.obd_aqua.ui.components.SourceBadge
import com.example.obd_aqua.ui.components.TimeChart
import com.example.obd_aqua.ui.nav.TripRoute
import com.example.obd_aqua.ui.theme.AlertColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class TripsViewModel @Inject constructor(
    private val tripDao: TripDao,
    recorder: TripRecorder,
    private val export: TripExport,
) : ViewModel() {
    val trips: StateFlow<List<TripEntity>?> =
        tripDao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val currentTripId = recorder.currentTripId

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun exportSummaries() {
        viewModelScope.launch { runCatching { export.shareSummaries() }.onFailure { _message.value = "Export failed: ${it.message}" } }
    }

    /** Removes finished demo and replay trips; car trips stay. */
    fun deleteNonCarTrips() {
        viewModelScope.launch {
            val n = tripDao.deleteFinished(TripSource.DEMO) + tripDao.deleteFinished(TripSource.REPLAY)
            _message.value = "Deleted $n demo and replay trips"
        }
    }
}

@Composable
fun TripsScreen(onOpenTrip: (Long) -> Unit, viewModel: TripsViewModel = hiltViewModel()) {
    val trips by viewModel.trips.collectAsStateWithLifecycle()
    val current by viewModel.currentTripId.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val list = trips ?: return
    if (list.isEmpty()) {
        Placeholder(
            "No trips yet",
            "A trip is recorded automatically from the first live data until 2 minutes without data. " +
                "Demo and replay sessions record trips too, marked as such.",
        )
        return
    }
    var confirmDelete by remember { mutableStateOf(false) }
    val nonCar = list.count { it.source != TripSource.CAR && !it.isOpen }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${list.size} trip${if (list.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (nonCar > 0) TextButton(onClick = { confirmDelete = true }) { Text("Delete demo/replay") }
                TextButton(onClick = viewModel::exportSummaries) { Text("Export CSV") }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(list, key = { it.id }) { trip -> TripCard(trip, recording = trip.id == current, onClick = { onOpenTrip(trip.id) }) }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete demo and replay trips?") },
            text = { Text("Removes $nonCar finished trips recorded from the demo adapter or a replayed log, with their samples. Car trips are kept.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.deleteNonCarTrips()
                }) { Text("Delete", color = AlertColors.critical) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun TripCard(trip: TripEntity, recording: Boolean, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(dateTime(trip.startMs), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                SourceBadge(trip.source)
                if (recording) Text("RECORDING", style = MaterialTheme.typography.labelMedium, color = AlertColors.ok)
            }
            Text(
                if (trip.isOpen) {
                    if (recording) "In progress" else "Not closed yet"
                } else {
                    listOfNotNull(
                        trip.distanceKm?.let { "%.1f km".format(Locale.US, it) },
                        trip.endMs?.let { duration(it - trip.startMs) },
                        trip.evShare?.let { "EV %.0f%%".format(Locale.US, it * 100) },
                        trip.avgConsumptionLPer100Km?.let { "≈%.1f L/100 km".format(Locale.US, it) },
                        "${trip.alertCount} alert${if (trip.alertCount == 1) "" else "s"}",
                    ).joinToString(" · ")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// One trip

@HiltViewModel
class TripDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val tripDao: TripDao,
    private val sampleDao: SampleDao,
    private val summaryDao: TripSummaryDao,
    private val catalog: SignalCatalog,
    private val export: TripExport,
    recorder: TripRecorder,
) : ViewModel() {

    data class Chart(val signalId: String, val label: String, val unit: String, val series: ChartSeries)

    data class Charts(val t0: Long, val t1: Long, val charts: List<Chart>, val engineOff: List<LongRange>, val samples: Int)

    val id: Long = savedState.toRoute<TripRoute>().id
    val trip: StateFlow<TripEntity?> = tripDao.observe(id).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val currentTripId = recorder.currentTripId

    private val _summary = MutableStateFlow<TripSummaryEntity?>(null)
    val summary: StateFlow<TripSummaryEntity?> = _summary.asStateFlow()

    private val _charts = MutableStateFlow<Charts?>(null)
    val charts: StateFlow<Charts?> = _charts.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        viewModelScope.launch {
            while (true) {
                load()
                // A trip being recorded keeps growing.
                if (trip.value?.isOpen == false) break
                delay(10_000)
            }
        }
    }

    private suspend fun load() = withContext(Dispatchers.Default) {
        _summary.value = summaryDao.get(id)
        val samples = sampleDao.forTrip(id)
        if (samples.isEmpty()) {
            _charts.value = Charts(0, 1, emptyList(), emptyList(), 0)
            return@withContext
        }
        val t0 = samples.first().timestampMs
        val t1 = samples.last().timestampMs
        val bySignal = samples.groupBy { it.signalId }
        val order = CHART_ORDER + catalog.signals.map { it.id }.filterNot { it in CHART_ORDER }
        val charts = order.mapNotNull { sid ->
            val list = bySignal[sid] ?: return@mapNotNull null
            val def = catalog[sid]
            Chart(
                sid, def?.name ?: sid, def?.unit.orEmpty(),
                ChartSeries.of(list.map { it.timestampMs }.toLongArray(), list.map { it.value }.toDoubleArray(), t0, t1),
            )
        }
        _charts.value = Charts(t0, t1, charts, engineOffSpans(bySignal["rpm"].orEmpty().map { it.timestampMs to it.value }), samples.size)
    }

    fun exportCsv() {
        viewModelScope.launch { runCatching { export.shareTrip(id) }.onFailure { _message.value = "Export failed: ${it.message}" } }
    }

    fun delete(onDone: () -> Unit) {
        viewModelScope.launch {
            tripDao.delete(id)
            onDone()
        }
    }

    companion object {
        val CHART_ORDER = listOf("speed", "rpm", "engine_load", "hv_soc", "coolant_temp", "module_voltage", "ltft_b1", "stft_b1", "maf")

        /** Stretches where RPM read 0, for shading; a reading gap over 5 s ends a stretch. */
        fun engineOffSpans(rpm: List<Pair<Long, Double>>): List<LongRange> {
            val out = mutableListOf<LongRange>()
            var start: Long? = null
            var last = 0L
            for ((t, v) in rpm) {
                if (start != null && (v > 0 || t - last > ChartSeries.GAP_MS)) {
                    out += start..(if (v > 0) t else last)
                    start = null
                }
                if (v <= 0 && start == null) start = t
                last = t
            }
            start?.let { out += it..last }
            return out
        }
    }
}

@Composable
fun TripDetailScreen(onDeleted: () -> Unit, viewModel: TripDetailViewModel = hiltViewModel()) {
    val trip by viewModel.trip.collectAsStateWithLifecycle()
    val charts by viewModel.charts.collectAsStateWithLifecycle()
    val summary by viewModel.summary.collectAsStateWithLifecycle()
    val current by viewModel.currentTripId.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var cursor by remember { mutableStateOf<Long?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var everLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(trip) { if (trip != null) everLoaded = true else if (everLoaded) onDeleted() }
    val t = trip ?: return
    val recording = current == t.id

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { TripFacts(t, summary, recording) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = viewModel::exportCsv, enabled = (charts?.samples ?: 0) > 0) { Text("Export CSV") }
                TextButton(onClick = { confirmDelete = true }, enabled = !recording) { Text("Delete trip", color = if (recording) Color.Unspecified else AlertColors.critical) }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AlertColors.critical) }
        }
        val c = charts
        when {
            c == null -> item { Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() } }
            c.charts.isEmpty() -> item { Text("No samples stored for this trip.", style = MaterialTheme.typography.bodyMedium) }
            else -> {
                item {
                    Column {
                        Text(
                            cursor?.let { "At ${clock(it)} · ${duration(it - c.t0)} in" } ?: "Tap or drag on a chart to read values",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "${clock(c.t0)} – ${clock(c.t1)} · ${c.samples} samples · shaded: engine stopped",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(c.charts, key = { it.signalId }) { chart ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(chart.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                            val at = cursor?.let { chart.series.valueAt(it) }
                            Text(
                                if (cursor != null) at?.let { "${fmt(it.toDouble())} ${chart.unit}" } ?: "–"
                                else "${fmt(chart.series.min.toDouble())} – ${fmt(chart.series.max.toDouble())} ${chart.unit}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (cursor != null) FontWeight.Bold else FontWeight.Normal,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        TimeChart(chart.series, c.t0, c.t1, c.engineOff, cursor, onCursor = { cursor = it })
                    }
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this trip?") },
            text = { Text("Removes the trip, its samples and its summary. The session log stays (Debug → Logs).") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.delete(onDeleted)
                }) { Text("Delete", color = AlertColors.critical) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun TripFacts(t: TripEntity, s: TripSummaryEntity?, recording: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(dateTime(t.startMs), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                SourceBadge(t.source)
            }
            if (t.source == TripSource.DEMO) Fact("Data", "invented by the demo adapter")
            if (t.source == TripSource.REPLAY) Fact("Data", "replayed from a saved log; never used for learning")
            if (t.isOpen) {
                Fact("State", if (recording) "recording" else "not closed yet")
            } else {
                val end = t.endMs ?: t.startMs
                Fact("Duration", duration(end - t.startMs) + " (${clock(t.startMs)} – ${clock(end)})")
                t.distanceKm?.let { Fact("Distance", "%.2f km".format(Locale.US, it)) }
                t.engineOnS?.let { Fact("Engine running", duration((it * 1000).toLong())) }
                t.evShare?.let { Fact("EV share", "%.0f%% of the distance with the engine stopped".format(Locale.US, it * 100)) }
                t.fuelL?.let { Fact("Fuel (estimate)", "%.2f L from mass air flow".format(Locale.US, it)) }
                t.avgConsumptionLPer100Km?.let { Fact("Consumption (estimate)", "%.1f L/100 km".format(Locale.US, it)) }
                t.maxSpeedKmh?.let { Fact("Top speed", "%.0f km/h".format(Locale.US, it)) }
                Fact("Alerts", t.alertCount.toString())
                s?.ltftWarmAvg?.let { Fact("Long-term fuel trim, warm", "%+.1f %%".format(Locale.US, it)) }
                s?.idleRpmStdDev?.let { Fact("Idle RPM spread", "±%.0f rpm (1 SD)".format(Locale.US, it)) }
                val misfire = listOf(s?.misfireEwmaCyl1, s?.misfireEwmaCyl2, s?.misfireEwmaCyl3, s?.misfireEwmaCyl4)
                if (misfire.any { it != null }) {
                    Fact("Misfires, 10-cycle avg", misfire.mapIndexed { i, v -> "cyl ${i + 1}: ${v?.toInt() ?: "–"}" }.joinToString("  "))
                }
            }
            t.sessionId?.let { Fact("Session log", it) }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.45f))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.55f))
    }
}

private fun dateTime(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

private fun clock(ms: Long): String = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(ms))

private fun duration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "$s s"
        s < 3600 -> "${s / 60} min ${s % 60} s"
        else -> "${s / 3600} h ${(s % 3600) / 60} min"
    }
}

private fun fmt(v: Double): String = when {
    kotlin.math.abs(v) >= 100 -> "%.0f".format(Locale.US, v)
    kotlin.math.abs(v) >= 10 -> "%.1f".format(Locale.US, v)
    else -> "%.2f".format(Locale.US, v)
}
