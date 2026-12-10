package com.example.obd_aqua.ui.screens

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.obd_aqua.data.db.AlertDao
import com.example.obd_aqua.data.db.AlertFeedback
import com.example.obd_aqua.data.db.AlertWithSource
import com.example.obd_aqua.data.db.SampleDao
import com.example.obd_aqua.data.db.TripSource
import com.example.obd_aqua.data.db.TripSummaryDao
import com.example.obd_aqua.data.db.TripSummaryWithTime
import com.example.obd_aqua.health.HealthMonitor
import com.example.obd_aqua.health.HealthMonitor.Companion.figures
import com.example.obd_aqua.health.alerts.AlertLevel
import com.example.obd_aqua.health.alerts.Rules
import com.example.obd_aqua.health.baseline.BaselineModel
import com.example.obd_aqua.health.baseline.BaselineSignals
import com.example.obd_aqua.health.baseline.OperatingBin
import com.example.obd_aqua.health.reference.ReferenceRanges
import com.example.obd_aqua.health.trend.Trends
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.ui.components.ChartSeries
import com.example.obd_aqua.ui.components.SourceBadge
import com.example.obd_aqua.ui.components.TimeChart
import com.example.obd_aqua.ui.nav.AlertRoute
import com.example.obd_aqua.ui.theme.AlertColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class HealthInsightsViewModel @Inject constructor(
    private val monitor: HealthMonitor,
    alertDao: AlertDao,
    summaryDao: TripSummaryDao,
    val reference: ReferenceRanges,
) : ViewModel() {
    val alerts: StateFlow<List<AlertWithSource>> = alertDao.observeWithSource().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val learning = monitor.learning
    val history: StateFlow<List<TripSummaryWithTime>> = summaryDao.observeCarHistory().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _progress = MutableStateFlow<List<BaselineModel.Progress>>(emptyList())
    val progress: StateFlow<List<BaselineModel.Progress>> = _progress.asStateFlow()

    init {
        viewModelScope.launch {
            while (true) {
                _progress.value = monitor.progress()
                delay(5_000)
            }
        }
    }
}

fun levelColor(level: AlertLevel): Color = when (level) {
    AlertLevel.INFO -> AlertColors.info
    AlertLevel.WATCH -> AlertColors.watch
    AlertLevel.WARNING -> AlertColors.warning
    AlertLevel.CRITICAL -> AlertColors.critical
}

private fun levelLabel(level: AlertLevel) = level.name.lowercase().replaceFirstChar { it.uppercase() }

private fun ago(ms: Long): String = DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

@Composable
private fun InsightCard(title: String, accent: Color? = null, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = accent ?: MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.size(4.dp))
            content()
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The latest alerts; tap one for its evidence. */
@Composable
fun AlertsCard(alerts: List<AlertWithSource>, onOpen: (Long) -> Unit) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    val top = alerts.maxOfOrNull { it.alert.level }
    InsightCard("Alerts", accent = top?.let(::levelColor)) {
        if (alerts.isEmpty()) {
            Note("No alerts yet. Fixed rules (overheating, 12 V, fuel trims, codes, misfires) watch from the first drive; learned baselines join after the learning period.")
            return@InsightCard
        }
        val shown = if (showAll) alerts else alerts.take(SHOWN)
        shown.forEach { a ->
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(a.alert.id) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(Modifier.padding(top = 6.dp).size(10.dp).clip(CircleShape).background(levelColor(a.alert.level)))
                Spacer(Modifier.size(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.alert.message, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Note("${levelLabel(a.alert.level)} · ${ago(a.alert.timeMs)}" + if (a.alert.feedback == AlertFeedback.MARKED_NORMAL) " · marked normal" else "")
                        a.source?.let { SourceBadge(it, Modifier.padding(start = 6.dp)) }
                    }
                }
            }
        }
        if (alerts.size > SHOWN) {
            TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Show fewer" else "Show all ${alerts.size}") }
        }
    }
}

private const val SHOWN = 5

/** Learning period and per-signal learning progress, with the published reference values. */
@Composable
fun LearningCard(learning: HealthMonitor.Learning, progress: List<BaselineModel.Progress>, reference: ReferenceRanges) {
    InsightCard("Baselines", accent = if (learning.complete) AlertColors.ok else null) {
        if (learning.complete) {
            Note("Learning period done: values far from what's normal for this car raise alerts.")
        } else {
            Note(
                "Learning what's normal for this car: ${learning.drives} of ${learning.drivesNeeded} drives or " +
                    String.format(Locale.US, "%.1f of %.0f", learning.engineHours, learning.hoursNeeded) +
                    " engine hours. No baseline alerts until then; the fixed rules already apply.",
            )
            Spacer(Modifier.size(6.dp))
            LinearProgressIndicator(
                progress = { learning.fraction.toFloat() },
                modifier = Modifier.fillMaxWidth(),
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
        }
        if (learning.startMs > 0) Note("Learning from car trips since ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(learning.startMs))}.")
        Spacer(Modifier.size(8.dp))
        for (sig in BaselineSignals.ALL) {
            val p = progress.firstOrNull { it.signalId == sig.id }
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(sig.name, style = MaterialTheme.typography.bodyMedium)
                    reference.forSignal(sig.id).firstOrNull()?.let { r ->
                        Note("${r.confidence.label}: ${fmtRange(r)} (${r.condition.substringBefore('.')})")
                    }
                }
                Text(
                    if (p == null || p.samples == 0L) "not yet" else "${p.learnedBins}/${p.bins} states learned",
                    style = MaterialTheme.typography.bodySmall,
                    color = if ((p?.learnedBins ?: 0) > 0) AlertColors.ok else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.size(6.dp))
        Note("A state is one combination of engine state, coolant, RPM, load and speed. Only car trips and signals confirmed from a car log teach the baselines.")
    }
}

/** Reference values from Toyota manuals and owner reports, with their sources. */
@Composable
fun ReferenceCard(reference: ReferenceRanges) {
    var open by rememberSaveable { mutableStateOf(false) }
    InsightCard("Reference values") {
        Note("Published or commonly reported values for the 1NZ-FXE and the hybrid system. The learned baselines come from this car, not from here.")
        TextButton(onClick = { open = !open }) { Text(if (open) "Hide" else "Show ${reference.ranges.size} values") }
        if (open) reference.ranges.forEach { r ->
            Column(Modifier.padding(vertical = 4.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Text(r.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(fmtRange(r), style = MaterialTheme.typography.bodyMedium)
                }
                Note("${r.condition}. ${r.confidence.label}: ${r.source}.")
            }
        }
    }
}

private fun fmtRange(r: ReferenceRanges.Range): String {
    fun f(x: Double) = if (x == Math.floor(x)) String.format(Locale.US, "%.0f", x) else String.format(Locale.US, "%.1f", x)
    return if (r.low == 0.0) "≤ ${f(r.high)} ${r.unit}" else "${f(r.low)}–${f(r.high)} ${r.unit}"
}

/** Layer 4: per-trip figures over time. */
@Composable
fun TrendsCard(history: List<TripSummaryWithTime>) {
    InsightCard("Trends across trips") {
        val rows = history.map { it.startMs to it.summary.figures() }
        val fields = Trends.FIELDS.filter { f -> rows.count { f.id in it.second } >= 2 }
        if (fields.isEmpty()) {
            Note("Each finished car trip adds a point: warm fuel trim, idle RPM unevenness, misfire averages and more. Charts appear after two trips with data.")
            return@InsightCard
        }
        Note("One point per car trip. A Watch alert fires when a trip is more than 2 σ from its own history (after 5 trips).")
        for (f in fields) {
            val pts = rows.mapNotNull { (t, m) -> m[f.id]?.let { t to it } }
            val t0 = pts.first().first
            val t1 = pts.last().first
            val values = pts.map { it.second }
            val series = ChartSeries(
                pts.map { it.first }.toLongArray(), values.map { it.toFloat() }.toFloatArray(),
                values.min().toFloat(), values.max().toFloat(), values.average(), gapMs = Long.MAX_VALUE / 4,
            )
            Spacer(Modifier.size(8.dp))
            Text("${f.name}: latest ${String.format(Locale.US, "%.${f.decimals}f", values.last())} ${f.unit}", style = MaterialTheme.typography.bodyMedium)
            TimeChart(series, t0, t1, shaded = emptyList(), cursor = null, onCursor = {}, height = 64.dp)
        }
    }
}

// ---------------------------------------------------------------- one alert

@HiltViewModel
class AlertDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    alertDao: AlertDao,
    private val sampleDao: SampleDao,
    private val monitor: HealthMonitor,
    val catalog: SignalCatalog,
) : ViewModel() {
    val id: Long = savedState.toRoute<AlertRoute>().id
    val alert: StateFlow<AlertWithSource?> = alertDao.observeWithSource(id).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    data class Window(val t0: Long, val t1: Long, val charts: List<Pair<String, ChartSeries>>)

    private val _window = MutableStateFlow<Window?>(null)
    val window: StateFlow<Window?> = _window.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        viewModelScope.launch {
            val a = alert.value ?: run { delay(300); alert.value } ?: return@launch
            val trip = a.alert.tripId ?: return@launch
            val t0 = a.alert.windowStartMs ?: return@launch
            val t1 = a.alert.windowEndMs ?: return@launch
            val samples = sampleDao.window(trip, t0, t1).groupBy { it.signalId }
            val ids = chartSignals(a.alert.signalId).filter { it in samples }
            _window.value = Window(t0, t1, ids.map { id ->
                val s = samples.getValue(id)
                val def = catalog[id]
                "${def?.name ?: id} (${def?.unit.orEmpty()})" to ChartSeries.of(
                    s.map { it.timestampMs }.toLongArray(), s.map { it.value }.toDoubleArray(), t0, t1,
                )
            })
        }
    }

    /** The alert's own signal, or what it is computed from, plus speed and RPM for context. */
    private fun chartSignals(signalId: String?): List<String> {
        val own = when (signalId) {
            null -> emptyList()
            "fuel_trim_total" -> listOf("stft_b1", "ltft_b1")
            else -> BaselineSignals[signalId]?.from?.takeIf { it.isNotEmpty() } ?: listOf(signalId)
        }
        return (own + listOf("speed", "rpm")).distinct()
    }

    fun markNormal() {
        viewModelScope.launch {
            _message.value = if (monitor.markNormal(id)) "Folded into the baseline; this state now tolerates more." else "Couldn't use this alert's data."
        }
    }
}

@Composable
fun AlertDetailScreen(viewModel: AlertDetailViewModel = hiltViewModel()) {
    val item by viewModel.alert.collectAsStateWithLifecycle()
    val window by viewModel.window.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var cursor by remember { mutableStateOf<Long?>(null) }
    val a = item?.alert ?: return
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            InsightCard(levelLabel(a.level), accent = levelColor(a.level)) {
                Text(a.message, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.size(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Note(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(a.timeMs)) + " · rule ${a.ruleId}")
                    item?.source?.let { SourceBadge(it, Modifier.padding(start = 6.dp)) }
                }
                if (a.expectedLow != null || a.expectedHigh != null) {
                    val lo = a.expectedLow?.let { String.format(Locale.US, "%.2f", it) } ?: "…"
                    val hi = a.expectedHigh?.let { String.format(Locale.US, "%.2f", it) } ?: "…"
                    Note("Expected $lo to $hi" + (a.actual?.let { String.format(Locale.US, ", actual %.2f", it) } ?: ""))
                }
                a.binKey?.let { Note("Operating state: ${OperatingBin.describe(it)}") }
            }
        }
        window?.let { w ->
            item {
                InsightCard("The 60 s before") {
                    w.charts.forEach { (label, series) ->
                        Text(label, style = MaterialTheme.typography.bodySmall)
                        TimeChart(series, w.t0, w.t1, shaded = emptyList(), cursor = cursor, onCursor = { cursor = it }, height = 72.dp)
                        Spacer(Modifier.size(6.dp))
                    }
                    if (w.charts.isEmpty()) Note("No samples were stored for this window.")
                }
            }
        }
        if (a.ruleId == Rules.BASELINE_ANOMALY && a.feedback == null && item?.source == TripSource.CAR) {
            item {
                InsightCard("Is this normal?") {
                    Note("If you know why (a full load, a hot day, a known repair), fold this window into the baseline. That state then tolerates a bit more, so the same behaviour won't alert again.")
                    FilledTonalButton(onClick = viewModel::markNormal, modifier = Modifier.padding(top = 6.dp)) { Text("This is normal") }
                }
            }
        }
        message?.let { item { Note(it) } }
        item {
            Note("The app only sees what the ECUs report. It reduces surprises; it doesn't replace a compression test or a mechanic's inspection.")
        }
    }
}
