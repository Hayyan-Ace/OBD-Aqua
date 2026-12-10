package com.example.obd_aqua.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.obd_aqua.data.db.HvBlockDao
import com.example.obd_aqua.health.HealthSettings
import com.example.obd_aqua.health.hv.BlockResistance
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.trips.TripRecorder
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import com.example.obd_aqua.obd.poll.LivePoller
import com.example.obd_aqua.obd.poll.Reading
import com.example.obd_aqua.session.ConnectionManager
import com.example.obd_aqua.session.ConnectionManager.Phase
import com.example.obd_aqua.ui.components.ChartSeries
import com.example.obd_aqua.ui.components.TimeChart
import com.example.obd_aqua.ui.theme.AlertColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs

@HiltViewModel
class HybridViewModel @Inject constructor(
    private val manager: ConnectionManager,
    val catalog: SignalCatalog,
    trips: TripRecorder,
    hvBlockDao: HvBlockDao,
) : ViewModel() {
    val status = manager.status
    val live = manager.live

    /** This trip's block resistance fit, updated every few seconds while recording. */
    val thisTrip: StateFlow<BlockResistance.Result?> = trips.hvBlocks

    /** Per block: resistance per earlier car trip (mΩ against the pack), oldest first. */
    val pastTrips: StateFlow<List<List<Double>>> = hvBlockDao.observeCarHistory()
        .map { rows ->
            rows.groupBy { it.row.tripId }.values.sortedBy { it.first().startMs }
                .map { trip -> trip.sortedBy { it.row.block }.map { it.row.resistanceMOhm } }
                .filter { it.size == BlockResistance.BLOCKS }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Recent values of the hybrid signals, since this screen was first opened. */
    private val _history = MutableStateFlow<Map<String, List<Pair<Long, Double>>>>(emptyMap())
    val history: StateFlow<Map<String, List<Pair<Long, Double>>>> = _history.asStateFlow()

    init {
        viewModelScope.launch {
            manager.readings.collect { batch ->
                val mine = batch.filter { it.signalId in HYBRID_IDS }
                if (mine.isEmpty()) return@collect
                val next = _history.value.toMutableMap()
                for (r in mine) {
                    val old = next[r.signalId].orEmpty()
                    val cutoff = r.timestampMs - HISTORY_MS
                    next[r.signalId] = (old.dropWhile { it.first < cutoff } + (r.timestampMs to r.value))
                }
                _history.value = next
            }
        }
    }

    fun now() = manager.now()

    companion object {
        val BLOCKS = (1..10).map { "hv_block_v_%02d".format(it) }
        val TEMPS = listOf("hv_battery_intake_temp", "hv_battery_temp_1", "hv_battery_temp_2", "hv_battery_temp_3", "mg2_inverter_temp")
        val HYBRID_IDS = BLOCKS.toSet() + TEMPS + listOf("hv_pack_v", "hv_current", "mg1_rpm", "mg2_rpm", "hv_soc")
        const val HISTORY_MS = 15 * 60_000L
        const val STALE_MS = 5_000L
    }
}

@Composable
fun HybridScreen(viewModel: HybridViewModel = hiltViewModel()) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val live by viewModel.live.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val thisTrip by viewModel.thisTrip.collectAsStateWithLifecycle()
    val pastTrips by viewModel.pastTrips.collectAsStateWithLifecycle()
    val now by produceState(viewModel.now()) {
        while (true) {
            value = viewModel.now()
            delay(500)
        }
    }
    var selectedBlock by remember { mutableStateOf<String?>(null) }
    val polling = status.phase == Phase.CONNECTED && live.pollState == LivePoller.State.POLLING
    val r = live.readings
    fun fresh(id: String) = r[id]?.takeIf { polling && now - it.timestampMs < HybridViewModel.STALE_MS }

    if (HybridViewModel.HYBRID_IDS.none { it in r }) {
        val waiting = if (status.phase == Phase.CONNECTED) "Waiting for the hybrid ECU (7E2/7EA)…"
        else "Connect to the car to see the HV battery blocks, current, temperatures and motor speeds."
        if (pastTrips.isEmpty()) {
            Placeholder("Hybrid", waiting)
        } else {
            // Not live, but earlier drives' block resistance is still worth seeing.
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HybridCard { Text(waiting, style = MaterialTheme.typography.bodyMedium) }
                ResistanceCard(thisTrip, pastTrips)
            }
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PowerFlowCard(
            current = fresh("hv_current")?.value,
            packV = fresh("hv_pack_v")?.value,
            rpm = fresh("rpm")?.value,
            speed = fresh("speed")?.value,
            soc = r["hv_soc"]?.value,
        )
        BlocksCard(
            blocks = HybridViewModel.BLOCKS.mapNotNull { id -> r[id]?.let { id to it } },
            stale = HybridViewModel.BLOCKS.all { fresh(it) == null },
            current = fresh("hv_current")?.value,
            selected = selectedBlock,
            onSelect = { selectedBlock = if (selectedBlock == it) null else it },
            history = selectedBlock?.let { history[it] }.orEmpty(),
            now = now,
        )
        ResistanceCard(thisTrip, pastTrips)
        ValuesCard(
            "Temperatures",
            HybridViewModel.TEMPS.mapNotNull { id -> r[id]?.let { id to it } },
            viewModel.catalog, decimals = 1, stale = { fresh(it) == null },
        )
        ValuesCard(
            "Motor-generators",
            listOf("mg1_rpm", "mg2_rpm").mapNotNull { id -> r[id]?.let { id to it } },
            viewModel.catalog, decimals = 0, stale = { fresh(it) == null },
        )
        Text(
            "Toyota hybrid values come from service 21 of the hybrid ECU. Values marked unverified are decoded " +
                "from published guesses and still have to be confirmed on this car; they never raise alerts.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(4.dp),
        )
    }
}

/** What the THS-II is doing, from the pack current, engine RPM and speed. Positive current = discharge. */
internal fun flowState(current: Double?, rpm: Double?, speed: Double?): String? {
    if (current == null) return null
    val engine = (rpm ?: 0.0) > 0
    val moving = (speed ?: 0.0) > 0
    return when {
        current < -IDLE_A && engine && !moving -> "Engine charging the battery"
        current < -IDLE_A && !engine && moving -> "Regenerative braking"
        current < -IDLE_A && engine && moving -> "Engine driving and charging"
        current > IDLE_A && moving && engine -> "Engine and battery driving"
        current > IDLE_A && moving -> "Battery driving the car (EV)"
        engine && moving -> "Engine driving"
        current > IDLE_A -> "Battery powering the car's systems"
        else -> "Battery at rest"
    }
}

private const val IDLE_A = 1.0

@Composable
private fun PowerFlowCard(current: Double?, packV: Double?, rpm: Double?, speed: Double?, soc: Double?) {
    val kw = if (current != null && packV != null) current * packV / 1000 else null
    val charging = current != null && current < -IDLE_A
    val color = when {
        current == null -> MaterialTheme.colorScheme.onSurfaceVariant
        charging -> AlertColors.ok
        current > IDLE_A -> AlertColors.watch
        else -> MaterialTheme.colorScheme.onSurface
    }
    HybridCard {
        Text("Hybrid battery", style = MaterialTheme.typography.titleMedium)
        Text(
            flowState(current, rpm, speed) ?: "No current reading",
            style = MaterialTheme.typography.bodyLarge,
            color = color,
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            BigValue(kw?.let { fmt(abs(it), 1) } ?: "—", "kW", if (charging) "into the battery" else "out of the battery")
            BigValue(current?.let { fmt(it, 1) } ?: "—", "A", "+ = discharge")
            BigValue(packV?.let { fmt(it, 1) } ?: "—", "V", "pack")
            BigValue(soc?.let { fmt(it, 0) } ?: "—", "%", "charge")
        }
    }
}

@Composable
private fun BlocksCard(
    blocks: List<Pair<String, Reading>>,
    stale: Boolean,
    current: Double?,
    selected: String?,
    onSelect: (String) -> Unit,
    history: List<Pair<Long, Double>>,
    now: Long,
) {
    HybridCard {
        Text("Battery blocks", style = MaterialTheme.typography.titleMedium)
        if (blocks.isEmpty()) {
            Text("Not read yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@HybridCard
        }
        val values = blocks.map { it.second.value }
        val lo = values.min()
        val hi = values.max()
        val spread = hi - lo
        val atRest = current != null && abs(current) < 5
        Text(
            "Spread ${fmt(spread, 2)} V${if (atRest) " at rest" else " under load"} · each block is 2 modules (12 cells)" +
                if (stale) " · last known" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Bars show each block between (lowest − 0.5 V) and (highest + 0.1 V), so small differences are visible.
        val floor = lo - 0.5
        val span = (hi + 0.1 - floor).coerceAtLeast(0.1)
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            blocks.forEachIndexed { i, (id, reading) ->
                val v = reading.value
                val barColor = when {
                    spread >= 0.05 && v == lo -> AlertColors.warning
                    spread >= 0.05 && v == hi -> AlertColors.ok
                    else -> MaterialTheme.colorScheme.primary
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                        .background(if (id == selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                        .clickable { onSelect(id) }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${i + 1}", style = Mono, modifier = Modifier.width(24.dp))
                    Box(
                        Modifier.weight(1f).height(16.dp).clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Box(
                            Modifier.fillMaxHeight().fillMaxWidth(((v - floor) / span).toFloat().coerceIn(0.02f, 1f))
                                .background(barColor.copy(alpha = if (stale) 0.45f else 1f)),
                        )
                    }
                    Text(fmt(v, 2) + " V", style = Mono, modifier = Modifier.padding(start = 8.dp).width(72.dp))
                }
            }
        }
        if (selected != null) {
            val label = "Block ${selected.takeLast(2).trimStart('0')}"
            if (history.size < 2) {
                Text("$label: collecting history…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            } else {
                val t0 = history.first().first
                val t1 = maxOf(now, history.last().first)
                val series = ChartSeries.of(
                    history.map { it.first }.toLongArray(), history.map { it.second }.toDoubleArray(), t0, t1,
                )
                Text(
                    "$label, last ${((t1 - t0) / 60_000).coerceAtLeast(1)} min: ${fmt(series.min.toDouble(), 2)}–${fmt(series.max.toDouble(), 2)} V",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
                TimeChart(series, t0, t1, shaded = emptyList(), cursor = null, onCursor = {}, height = 80.dp)
            }
        } else {
            Text(
                "Tap a block to see its history.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/**
 * Each block's internal resistance relative to the pack average (from [BlockResistance]): this trip so
 * far, and the average over earlier car trips. A block that keeps rising gets a Watch alert (BlockTrend).
 */
@Composable
private fun ResistanceCard(thisTrip: BlockResistance.Result?, pastTrips: List<List<Double>>) {
    HybridCard {
        Text("Block resistance", style = MaterialTheme.typography.titleMedium)
        Text(
            "How much more (+) or less (−) each block's voltage moves with the current than the pack's average " +
                "block, in mΩ. Rising resistance is how a NiMH block usually starts to age. You get an alert when " +
                "a block keeps rising over ${HealthSettings().hvBlockRecentTrips} drives.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (thisTrip == null && pastTrips.isEmpty()) {
            Text(
                "Measured while driving, once the battery has both charged and discharged.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            return@HybridCard
        }
        val usual = if (pastTrips.isEmpty()) null else List(BlockResistance.BLOCKS) { k -> pastTrips.map { it[k] }.average() }
        val highest = (thisTrip?.resistanceMOhm ?: usual)?.let { v -> v.indices.maxBy { v[it] } }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("Block", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(56.dp))
            Text("This drive", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            Text(
                if (usual == null) "Usual" else "Usual (${pastTrips.size} ${if (pastTrips.size == 1) "drive" else "drives"})",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f),
            )
        }
        for (k in 0 until BlockResistance.BLOCKS) {
            val weight = if (k == highest) FontWeight.SemiBold else FontWeight.Normal
            Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                Text("${k + 1}", style = Mono.copy(fontWeight = weight), modifier = Modifier.width(56.dp))
                Text(
                    thisTrip?.let { String.format(Locale.US, "%+.1f", it.resistanceMOhm[k]) } ?: "—",
                    style = Mono.copy(fontWeight = weight),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    usual?.let { String.format(Locale.US, "%+.1f", it[k]) } ?: "—",
                    style = Mono.copy(fontWeight = weight),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        thisTrip?.let {
            Text(
                "This drive: ${it.pairs} readings" + (it.spreadRestV?.let { v -> String.format(Locale.US, ", spread at rest %.2f V", v) } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun ValuesCard(
    title: String,
    values: List<Pair<String, Reading>>,
    catalog: SignalCatalog,
    decimals: Int,
    stale: (String) -> Boolean,
) {
    HybridCard {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (values.isEmpty()) Text("Not read yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
        values.forEach { (id, reading) ->
            val def = catalog[id]
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(def?.name ?: id, style = MaterialTheme.typography.bodyMedium)
                    if (def?.verified == false) {
                        Text("unverified", style = MaterialTheme.typography.labelSmall, color = AlertColors.watch)
                    }
                }
                Text(
                    "${fmt(reading.value, decimals)} ${reading.unit}",
                    style = Mono.copy(fontSize = 16.sp),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (stale(id)) 0.45f else 1f),
                )
            }
        }
    }
}

@Composable
private fun BigValue(value: String, unit: String, caption: String) {
    Column {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = TextStyle(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold, fontSize = 26.sp))
            Text(unit, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 2.dp, bottom = 3.dp))
        }
        Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HybridCard(content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) { content() }
    }
}

private val Mono = TextStyle(fontFeatureSettings = "tnum", fontSize = 13.sp)

private fun fmt(v: Double, decimals: Int) = String.format(Locale.US, "%.${decimals}f", v)
