package com.example.obd_aqua.ui.screens

import android.text.format.DateUtils
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.obd_aqua.diagnostics.DiagnosticsManager
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.obd.diag.CodeRead
import com.example.obd_aqua.obd.diag.Mode06
import com.example.obd_aqua.obd.diag.Readiness
import com.example.obd_aqua.obd.dtc.DtcDescriptions
import com.example.obd_aqua.obd.poll.LivePoller
import com.example.obd_aqua.session.ConnectionManager
import com.example.obd_aqua.session.ConnectionManager.Phase
import com.example.obd_aqua.ui.components.SourceBadge
import com.example.obd_aqua.ui.theme.AlertColors
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class HealthViewModel @Inject constructor(
    private val diagnostics: DiagnosticsManager,
    manager: ConnectionManager,
    val descriptions: DtcDescriptions,
    val catalog: SignalCatalog,
) : ViewModel() {
    val state = diagnostics.state
    val status = manager.status
    val live = manager.live

    fun readNow() = diagnostics.readNow()

    /** Only called from the confirmation dialog. */
    fun confirmClearCodes() = diagnostics.clearCodes()
}

private val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 15.sp)

@Composable
fun HealthScreen(
    onShowOnCar: (String) -> Unit = {},
    onOpenAlert: (Long) -> Unit = {},
    viewModel: HealthViewModel = hiltViewModel(),
    insights: HealthInsightsViewModel = hiltViewModel(),
) {
    val alerts by insights.alerts.collectAsStateWithLifecycle()
    val learning by insights.learning.collectAsStateWithLifecycle()
    val progress by insights.progress.collectAsStateWithLifecycle()
    val history by insights.history.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val live by viewModel.live.collectAsStateWithLifecycle()
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val polling = status.phase == Phase.CONNECTED && live.pollState == LivePoller.State.POLLING
    val speed = live.readings["speed"]?.value
    val moving = speed != null && speed > 0.5

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { Summary(state, status, polling, onReadNow = viewModel::readNow) }
        item { AlertsCard(alerts, onOpen = onOpenAlert) }

        state.pending?.let { pending ->
            item {
                CodeSection(
                    title = "Pending codes",
                    explanation = if (pending.codes.isEmpty()) "None pending." else
                        "Logged on the first failed drive cycle, before the check-engine light comes on. The earliest warning the ECU gives.",
                    read = pending,
                    accent = AlertColors.warning,
                    newCodes = state.newCodes,
                    descriptions = viewModel.descriptions,
                    onShowOnCar = onShowOnCar,
                )
            }
        }
        state.stored?.let { stored ->
            item {
                CodeSection(
                    title = "Stored codes",
                    explanation = if (stored.codes.isEmpty()) "None stored." else "Confirmed faults; these turn the check-engine light on.",
                    read = stored,
                    accent = AlertColors.critical,
                    newCodes = state.newCodes,
                    descriptions = viewModel.descriptions,
                    onShowOnCar = onShowOnCar,
                )
            }
        }
        state.permanent?.let { permanent ->
            item {
                CodeSection(
                    title = "Permanent codes",
                    explanation = if (permanent.noAnswer) "No ECU answers this request: the car most likely doesn't support permanent codes (common on Japanese-market cars)." else if (permanent.codes.isEmpty()) "None." else "Only the ECU can clear these, after the fault stops showing over several drive cycles.",
                    read = permanent,
                    accent = AlertColors.watch,
                    newCodes = state.newCodes,
                    descriptions = viewModel.descriptions,
                    onShowOnCar = onShowOnCar,
                )
            }
        }
        state.freezeFrame?.let { ff ->
            item {
                SectionCard("Freeze frame · ${ff.dtc}") {
                    Text(
                        "Values the ECU captured when ${ff.dtc} was stored (${ff.ecu}).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ff.values.forEach { (id, value) ->
                        val def = viewModel.catalog[id]
                        KeyValue(def?.name ?: id, String.format(Locale.US, "%.1f %s", value, def?.unit.orEmpty()))
                    }
                }
            }
        }
        if (state.readiness.isNotEmpty()) {
            item { ReadinessCard(state.readiness) }
        }
        item { MisfireCard(state) }
        item { LearningCard(learning, progress, insights.reference) }
        item { TrendsCard(history) }
        item { ReferenceCard(insights.reference) }
        if (polling) {
            item {
                Column(Modifier.padding(top = 8.dp)) {
                    OutlinedButton(
                        onClick = { confirmClear = true },
                        enabled = !moving && state.busy == null,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AlertColors.critical),
                    ) { Text("Clear codes…") }
                    if (moving) Text("Stop the car to clear codes.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Text(
                "The app only sees what the ECUs report. Some mechanical faults show no code until they are severe. " +
                    "This reduces surprises; it doesn't replace a compression test or a mechanic's inspection.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear trouble codes?") },
            text = {
                Text(
                    "This sends service 04 to every ECU. It erases stored and pending codes and the freeze frame, " +
                        "and resets the readiness monitors and Mode 06 counters. Permanent codes stay.\n\n" +
                        "If the fault is still there, the codes come back. Clear codes only after a repair, with the car stopped." +
                        when {
                            status.replayOf != null -> "\n\n(Replay: nothing is sent to a car; the recording answers.)"
                            status.simulated -> "\n\n(Demo adapter: only the pretend car is affected.)"
                            else -> ""
                        },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        viewModel.confirmClearCodes()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = AlertColors.critical),
                ) { Text("Clear codes") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Summary(state: DiagnosticsManager.State, status: ConnectionManager.Status, polling: Boolean, onReadNow: () -> Unit) {
    val engine = state.readiness["7E8"] ?: state.readiness.values.firstOrNull()
    val mil = state.readiness.values.any { it.milOn }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(14.dp).clip(CircleShape)
                        .background(if (engine == null) Color(0xFF6F7A7C) else if (mil) AlertColors.critical else AlertColors.ok),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    when {
                        engine == null -> "Codes not read yet"
                        mil -> "Check-engine light ON"
                        else -> "Check-engine light off"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                SourceBadge(status)
            }
            val counts = listOfNotNull(
                state.stored?.let { "${it.codes.size} stored" },
                state.pending?.let { "${it.codes.size} pending" },
                state.permanent?.let { "${it.codes.size} permanent" },
            )
            if (counts.isNotEmpty()) Text(counts.joinToString(" · "), style = MaterialTheme.typography.bodyLarge)
            val read = state.codesReadAtMs?.let { "Read ${DateUtils.getRelativeTimeSpanString(it)}" }
            Text(
                state.busy ?: state.message ?: read ?: if (polling) "Reading after the bus is up…" else "Connect to read codes.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (polling) {
                FilledTonalButton(onClick = onReadNow, enabled = state.busy == null) { Text("Read now") }
            }
        }
    }
}

@Composable
private fun CodeSection(
    title: String,
    explanation: String,
    read: CodeRead,
    accent: Color,
    newCodes: Set<String>,
    descriptions: DtcDescriptions,
    onShowOnCar: (String) -> Unit,
) {
    SectionCard(title, accent = if (read.codes.isEmpty()) null else accent) {
        Text(explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        read.error?.let { Text("Read failed: $it", color = AlertColors.warning) }
        for ((ecu, codes) in read.byEcu) for (code in codes) {
            val entry = descriptions[code]
            Column(Modifier.padding(top = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(code, style = Mono.copy(fontWeight = FontWeight.Bold, fontSize = 18.sp), color = accent)
                    Spacer(Modifier.width(8.dp))
                    Text(ecuName(ecu), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if ("${read.type.name}:$code" in newCodes) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "NEW",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.Black,
                            modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(accent).padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
                Text(entry?.text ?: DtcDescriptions.category(code), style = MaterialTheme.typography.bodyLarge)
                entry?.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                TextButton(onClick = { onShowOnCar(code) }, contentPadding = PaddingValues(0.dp)) { Text("Show on car") }
            }
        }
    }
}

@Composable
private fun ReadinessCard(readiness: Map<String, Readiness>) {
    SectionCard("Readiness monitors") {
        Text(
            "Self-tests the ECU runs while driving. Incomplete after a clear or a battery disconnect until enough driving.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for ((ecu, r) in readiness) {
            val available = r.monitors.filter { it.available }
            if (available.isEmpty()) continue
            Text(ecuName(ecu), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
            available.forEach { m ->
                KeyValue(m.name, if (m.complete) "complete" else "incomplete", if (m.complete) AlertColors.ok else AlertColors.watch)
            }
        }
    }
}

@Composable
private fun MisfireCard(state: DiagnosticsManager.State) {
    SectionCard("Misfires per cylinder (Mode 06)") {
        val read = state.misfires
        val support = state.mode06Support
        when {
            read != null && read.counts.isNotEmpty() -> {
                Text(
                    "Counts rise before the ECU sets P0301–P0304." +
                        (state.misfiresReadAtMs?.let { " Read ${DateUtils.getRelativeTimeSpanString(it)}." } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text("", Modifier.weight(1f))
                    Text("This cycle", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    Text("10-cycle avg", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                }
                val worst = read.counts.maxOf { maxOf(it.currentCycle ?: 0, it.ewma10 ?: 0) }
                read.counts.forEach { c ->
                    val highlight = worst > 0 && maxOf(c.currentCycle ?: 0, c.ewma10 ?: 0) == worst
                    val color = if (highlight) AlertColors.warning else MaterialTheme.colorScheme.onSurface
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Text("Cylinder ${c.cylinder}", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Text(c.currentCycle?.toString() ?: "—", Modifier.weight(1f), style = Mono, color = color)
                        Text(c.ewma10?.toString() ?: "—", Modifier.weight(1f), style = Mono, color = color)
                    }
                }
            }
            support != null && support.values.none { mids -> Mode06.misfireMids().any { it in mids } } ->
                Text("No ECU reports Mode 06 misfire counters (A2–A5) through this adapter.", style = MaterialTheme.typography.bodyMedium)
            else -> Text("Not read yet.", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun SectionCard(title: String, accent: Color? = null, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = accent ?: MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.size(4.dp))
            content()
        }
    }
}

@Composable
private fun KeyValue(key: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(key, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

private fun ecuName(ecu: String): String = when (ecu) {
    "7E8" -> "Engine (7E8)"
    "7EA" -> "Hybrid (7EA)"
    "7EB" -> "Battery (7EB)"
    else -> ecu
}
