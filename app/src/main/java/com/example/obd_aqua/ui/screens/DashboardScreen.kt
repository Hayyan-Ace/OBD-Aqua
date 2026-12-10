package com.example.obd_aqua.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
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
import com.example.obd_aqua.bluetooth.AdapterPrefs
import com.example.obd_aqua.bluetooth.SavedAdapter
import com.example.obd_aqua.elm.ElmSession
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.obd.poll.LivePoller
import com.example.obd_aqua.obd.poll.Reading
import com.example.obd_aqua.session.ConnectionManager
import com.example.obd_aqua.session.ConnectionManager.Phase
import com.example.obd_aqua.ui.components.SourceBadge
import com.example.obd_aqua.ui.components.rememberConnectAction
import com.example.obd_aqua.ui.theme.AlertColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.util.Locale
import kotlin.math.abs
import javax.inject.Inject

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val manager: ConnectionManager,
    prefs: AdapterPrefs,
    val catalog: SignalCatalog,
) : ViewModel() {
    val status = manager.status
    val live = manager.live

    fun now() = manager.now()
    val saved: StateFlow<SavedAdapter?> = prefs.saved.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun connect() = manager.connect()
}

/** One tile. [signalId] null means the value is not available yet (shown with [pending]). */
private data class Gauge(
    val signalId: String?,
    val label: String,
    val decimals: Int = 0,
    val big: Boolean = false,
    val pending: String? = null,
)

private val GAUGES = listOf(
    Gauge("speed", "Speed", big = true),
    Gauge("rpm", "Engine", big = true),
    Gauge(ENGINE_STATE, "Engine state"),
    Gauge("hv_soc", "Hybrid battery"),
    Gauge("coolant_temp", "Coolant"),
    Gauge("engine_load", "Load"),
    Gauge("stft_b1", "Short fuel trim", decimals = 1),
    Gauge("ltft_b1", "Long fuel trim", decimals = 1),
    Gauge("module_voltage", "12 V system", decimals = 1),
    Gauge("maf", "Air flow", decimals = 1),
    Gauge("timing_advance", "Timing", decimals = 1),
    Gauge("intake_air_temp", "Intake air"),
    Gauge("throttle", "Throttle"),
    Gauge("catalyst_temp_b1s1", "Catalyst"),
    Gauge("hv_current", "HV current", decimals = 1),
    Gauge(HV_POWER, "HV power", decimals = 1),
)

private const val ENGINE_STATE = "engine_state"
private const val HV_POWER = "hv_power"
private const val STALE_MS = 5_000L

@Composable
fun DashboardScreen(onOpenConnect: () -> Unit, viewModel: DashboardViewModel = hiltViewModel()) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val live by viewModel.live.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val connect = rememberConnectAction(viewModel::connect)
    // The session clock: during a replay, the time of the drive being played.
    val now by produceState(viewModel.now()) {
        while (true) {
            value = viewModel.now()
            delay(500)
        }
    }
    val polling = status.phase == Phase.CONNECTED && live.pollState == LivePoller.State.POLLING

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(2) }) { StatusStrip(status, live) }
        if (status.phase == Phase.IDLE) {
            item(span = { GridItemSpan(2) }) {
                NotConnected(saved, onConnect = connect, onOpenConnect = onOpenConnect)
            }
        }
        items(GAUGES, key = { it.label }) { g ->
            val reading = g.signalId?.let { live.readings[it] }
            val def = g.signalId?.let { viewModel.catalog[it] }
            val fresh = reading != null && polling && now - reading.timestampMs < STALE_MS
            val tile = when {
                g.pending != null -> TileText("—", "", g.pending, dim = true)
                g.signalId == ENGINE_STATE -> engineTile(live.engineRunning, polling)
                g.signalId == HV_POWER -> powerTile(live.readings["hv_current"], live.readings["hv_pack_v"], polling, now)
                def != null && live.support != null && !LivePoller.isSupported(def, live.support!!) ->
                    TileText("n/a", "", "not reported by the car", dim = true)
                reading == null -> TileText("—", def?.unit.orEmpty(), null, dim = true)
                // Engine-only values mean nothing while the engine is stopped, however recently they were read.
                else -> valueTile(reading, g.decimals, fresh, engineOff = def?.engineRunningOnly == true && live.engineRunning != true)
            }
            GaugeTile(g.label, tile, g.big)
        }
    }
}

private data class TileText(val value: String, val unit: String, val caption: String?, val dim: Boolean, val color: Color? = null)

private fun valueTile(r: Reading, decimals: Int, fresh: Boolean, engineOff: Boolean): TileText {
    val text = String.format(Locale.US, "%.${decimals}f", r.value)
    val caption = when {
        engineOff -> "engine off"
        !fresh -> "last known"
        else -> null
    }
    return TileText(text, r.unit, caption, dim = !fresh || engineOff)
}

/** Pack power from current × voltage. Positive current = discharge. */
private fun powerTile(current: Reading?, packV: Reading?, polling: Boolean, now: Long): TileText {
    if (current == null || packV == null) return TileText("—", "kW", null, dim = true)
    val kw = current.value * packV.value / 1000
    val fresh = polling && now - minOf(current.timestampMs, packV.timestampMs) < STALE_MS
    val caption = when {
        !fresh -> "last known"
        current.value < -1 -> "charging"
        current.value > 1 -> "from the battery"
        else -> null
    }
    return TileText(String.format(Locale.US, "%.1f", abs(kw)), "kW", caption, dim = !fresh)
}

private fun engineTile(running: Boolean?, polling: Boolean): TileText = when (running) {
    null -> TileText("—", "", null, dim = true)
    true -> TileText("ON", "", null, dim = !polling, color = AlertColors.ok)
    false -> TileText("OFF", "", "EV or stopped", dim = !polling)
}

private val Numbers = TextStyle(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold)

@Composable
private fun GaugeTile(label: String, t: TileText, big: Boolean) {
    val alpha = if (t.dim) 0.45f else 1f
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    t.value,
                    style = Numbers.copy(fontSize = if (big) 52.sp else 34.sp, lineHeight = if (big) 58.sp else 40.sp),
                    color = (t.color ?: MaterialTheme.colorScheme.onSurface).copy(alpha = alpha),
                )
                if (t.unit.isNotEmpty()) {
                    Text(
                        t.unit,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                        modifier = Modifier.padding(start = 4.dp, bottom = if (big) 8.dp else 5.dp),
                    )
                }
            }
            Text(
                t.caption ?: " ",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatusStrip(status: ConnectionManager.Status, live: ConnectionManager.Live) {
    val (text, color) = statusLine(status, live)
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        SourceBadge(status)
    }
}

private fun statusLine(status: ConnectionManager.Status, live: ConnectionManager.Live): Pair<String, Color> = when (status.phase) {
    Phase.IDLE -> "Not connected" to Color(0xFF6F7A7C)
    Phase.CONNECTING -> "Connecting…" to AlertColors.watch
    Phase.WAITING_TO_RETRY -> "Connection lost · retrying in ${status.retryInS} s" to AlertColors.warning
    Phase.CONNECTED -> when {
        live.paused -> "Polling paused (Debug)" to AlertColors.watch
        live.sessionState == ElmSession.State.INITIALIZING -> "Setting up the adapter…" to AlertColors.watch
        live.sessionState == ElmSession.State.PROBING -> "Learning what the adapter supports…" to AlertColors.watch
        live.sessionState == ElmSession.State.WAITING_FOR_CAR ||
            live.pollState == LivePoller.State.WAITING_FOR_CAR -> "Waiting for the car · ignition on?" to AlertColors.watch
        live.pollState == LivePoller.State.DISCOVERING -> "Reading what the car reports…" to AlertColors.watch
        live.pollState == LivePoller.State.POLLING ->
            String.format(Locale.US, "Live · %.1f req/s", live.stats.requestsPerSecond) to AlertColors.ok
        else -> "Connected" to AlertColors.ok
    }
}

@Composable
private fun NotConnected(saved: SavedAdapter?, onConnect: () -> Unit, onOpenConnect: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (saved == null) {
                Text("No adapter chosen", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Pick your paired ELM327, or the demo adapter to try the app without the car.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onOpenConnect) { Text("Choose adapter") }
            } else {
                Text(saved.name, style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onConnect) { Text("Connect") }
                    TextButton(onClick = onOpenConnect) { Text("Change adapter") }
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}
