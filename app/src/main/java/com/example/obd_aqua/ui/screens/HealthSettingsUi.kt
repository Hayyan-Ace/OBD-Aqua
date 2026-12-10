package com.example.obd_aqua.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.obd_aqua.health.HealthSettings
import com.example.obd_aqua.ui.theme.AlertColors
import java.util.Locale

/** One editable threshold. */
private class Threshold(
    val label: String,
    val unit: String,
    val get: (HealthSettings) -> Double,
    val set: (HealthSettings, Double) -> HealthSettings,
    val range: ClosedFloatingPointRange<Double>,
)

private val THRESHOLDS = listOf(
    Threshold("Coolant overheat", "°C", { it.coolantOverheatC }, { s, v -> s.copy(coolantOverheatC = v) }, 90.0..125.0),
    Threshold("Slow warm-up: below", "°C", { it.slowWarmupBelowC }, { s, v -> s.copy(slowWarmupBelowC = v) }, 40.0..85.0),
    Threshold("Slow warm-up: after engine time", "min", { it.slowWarmupAfterEngineMin }, { s, v -> s.copy(slowWarmupAfterEngineMin = v) }, 5.0..60.0),
    Threshold("12 V low, READY off", "V", { it.aux12vMinReadyOffV }, { s, v -> s.copy(aux12vMinReadyOffV = v) }, 10.0..13.0),
    Threshold("12 V low, READY on", "V", { it.aux12vMinReadyOnV }, { s, v -> s.copy(aux12vMinReadyOnV = v) }, 11.5..14.5),
    Threshold("Fuel trim total, lean", "%", { it.fuelTrimTotalHighPct }, { s, v -> s.copy(fuelTrimTotalHighPct = v) }, 5.0..33.0),
    Threshold("Fuel trim total, rich", "%", { it.fuelTrimTotalLowPct }, { s, v -> s.copy(fuelTrimTotalLowPct = v) }, -30.0..-5.0),
    Threshold("Catalyst too hot", "°C", { it.catalystHighC }, { s, v -> s.copy(catalystHighC = v) }, 700.0..1100.0),
    Threshold("Misfire rise per trip", "", { it.misfireRisePerTrip.toDouble() }, { s, v -> s.copy(misfireRisePerTrip = v.toInt()) }, 1.0..100.0),
    Threshold("HV block spread at rest", "V", { it.hvBlockSpreadRestV }, { s, v -> s.copy(hvBlockSpreadRestV = v) }, 0.1..2.0),
    Threshold("HV block spread under load", "V", { it.hvBlockSpreadLoadV }, { s, v -> s.copy(hvBlockSpreadLoadV = v) }, 0.2..3.0),
    Threshold("HV block resistance rise", "mΩ", { it.hvBlockRiseMOhm }, { s, v -> s.copy(hvBlockRiseMOhm = v) }, 1.0..20.0),
    Threshold("HV battery too hot", "°C", { it.hvBatteryMaxC }, { s, v -> s.copy(hvBatteryMaxC = v) }, 35.0..70.0),
    Threshold("HV battery sensor spread", "°C", { it.hvBatterySpreadC }, { s, v -> s.copy(hvBatterySpreadC = v) }, 2.0..20.0),
    Threshold("Baseline anomaly at", "σ", { it.anomalyZ }, { s, v -> s.copy(anomalyZ = v) }, 2.5..10.0),
    Threshold("Learning: drives", "", { it.learningDrives.toDouble() }, { s, v -> s.copy(learningDrives = v.toInt()) }, 1.0..100.0),
    Threshold("Learning: engine hours", "h", { it.learningEngineHours }, { s, v -> s.copy(learningEngineHours = v) }, 0.5..50.0),
)

private fun show(x: Double) = if (x == Math.floor(x)) String.format(Locale.US, "%.0f", x) else String.format(Locale.US, "%.2f", x).trimEnd('0')

/**
 * The health engine's thresholds (defaults from the spec and from Toyota references, see Health →
 * Reference values) and restarting the baselines, e.g. after the engine repair.
 */
@Composable
fun HealthSettingsSection(
    settings: HealthSettings,
    onSave: (HealthSettings) -> Unit,
    onRestartLearning: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirmRestart by rememberSaveable { mutableStateOf(false) }
    Column {
        Text(
            "Thresholds for the fixed rules and the learned baselines. Defaults come from the spec and Toyota's published values.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!editing) {
            THRESHOLDS.forEach { t ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(t.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("${show(t.get(settings))} ${t.unit}", style = MaterialTheme.typography.bodyMedium)
                }
            }
            Row {
                OutlinedButton(onClick = { editing = true }) { Text("Edit thresholds") }
                if (settings != HealthSettings()) {
                    TextButton(onClick = { onSave(HealthSettings()) }) { Text("Reset to defaults") }
                }
            }
        } else {
            var draft by remember { mutableStateOf(settings) }
            THRESHOLDS.forEach { t ->
                key(t.label) {
                    var text by remember { mutableStateOf(show(t.get(settings))) }
                    val v = text.toDoubleOrNull()
                    val ok = v != null && v in t.range
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(t.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(
                            value = text,
                            onValueChange = {
                                text = it
                                it.toDoubleOrNull()?.takeIf { x -> x in t.range }?.let { x -> draft = t.set(draft, x) }
                            },
                            singleLine = true,
                            isError = !ok,
                            suffix = { Text(t.unit) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.width(130.dp),
                        )
                    }
                }
            }
            Row {
                OutlinedButton(onClick = { onSave(draft); editing = false }) { Text("Save") }
                TextButton(onClick = { editing = false }) { Text("Cancel") }
            }
        }
        Text(
            "Baselines should start from after the engine repair. Restarting forgets everything learned and learns again from the next car trip.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        OutlinedButton(
            onClick = { confirmRestart = true },
            colors = ButtonDefaults.outlinedButtonColors(contentColor = AlertColors.warning),
        ) { Text("Restart learning…") }
    }
    if (confirmRestart) {
        AlertDialog(
            onDismissRequest = { confirmRestart = false },
            title = { Text("Restart learning?") },
            text = { Text("Every learned baseline is deleted, and the learning period starts again from the next car trip. Alerts, trips and codes are kept. Back up first if you might want them back.") },
            confirmButton = {
                TextButton(onClick = { confirmRestart = false; onRestartLearning() }) { Text("Restart") }
            },
            dismissButton = { TextButton(onClick = { confirmRestart = false }) { Text("Cancel") } },
        )
    }
}
