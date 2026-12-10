package com.example.obd_aqua.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.obd_aqua.trips.Backup
import com.example.obd_aqua.trips.TripExport
import com.example.obd_aqua.ui.theme.AlertColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.obd_aqua.health.HealthMonitor
import com.example.obd_aqua.health.HealthSettings
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val backup: Backup,
    private val export: TripExport,
    private val health: HealthMonitor,
) : ViewModel() {

    val healthSettings = health.settings

    fun saveHealthSettings(s: HealthSettings) = run("Saving thresholds") {
        health.saveSettings(s)
        "Thresholds saved"
    }

    fun restartLearning() = run("Restart") {
        health.restartLearning()
        "Baselines cleared; learning again from the next car trip"
    }

    data class Message(val text: String, val error: Boolean = false)

    private val _message = MutableStateFlow<Message?>(null)
    val message: StateFlow<Message?> = _message.asStateFlow()

    fun backUp(uri: Uri) = run("Backup") {
        val r = backup.write(uri)
        "Backed up ${r.baselines} baseline bins, ${r.trips} car trips" + (r.adapter?.let { " and adapter $it" } ?: "")
    }

    fun restore(uri: Uri) = run("Restore") {
        val r = backup.restore(uri)
        "Restored ${r.baselines} baseline bins and ${r.trips} new car trips" + (r.adapter?.let { "; adapter $it" } ?: "")
    }

    fun exportCsv() = run("Export") {
        export.shareSummaries()
        null
    }

    private fun run(what: String, block: suspend () -> String?) {
        viewModelScope.launch {
            _message.value = runCatching { block()?.let { Message(it) } }
                .getOrElse { Message("$what failed: ${it.message ?: it.javaClass.simpleName}", error = true) }
        }
    }
}

@Composable
fun SettingsScreen(viewModel: SettingsViewModel = hiltViewModel()) {
    val message by viewModel.message.collectAsStateWithLifecycle()
    val healthSettings by viewModel.healthSettings.collectAsStateWithLifecycle()
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(viewModel::backUp)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> restoreUri = uri }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Section("Learned data") {
                Text(
                    "A backup holds the chosen adapter and its profile, the baselines, the alert thresholds and every finished car trip's " +
                        "summary, so a reset phone doesn't start learning from zero. Samples, logs and demo or replay " +
                        "trips are not included.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = {
                    create.launch("aqua_obd_backup_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) + ".json")
                }) { Text("Back up…") }
                OutlinedButton(onClick = { open.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }) {
                    Text("Restore from a backup…")
                }
            }
        }
        item {
            Section("Export") {
                Text(
                    "Every trip's summary and every alert as CSV (a zip with trips.csv and alerts.csv). " +
                        "One trip's full data: open it in Trips → Export CSV.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = viewModel::exportCsv) { Text("Export trips and alerts") }
            }
        }
        message?.let { m ->
            item { Text(m.text, style = MaterialTheme.typography.bodyMedium, color = if (m.error) AlertColors.critical else AlertColors.ok) }
        }
        item {
            Section("Alerts and baselines") {
                HealthSettingsSection(healthSettings, onSave = viewModel::saveHealthSettings, onRestartLearning = viewModel::restartLearning)
            }
        }
        item {
            Section("Coming in M7") {
                Text(
                    "Units, poll rates, auto-connect and keep-screen-on.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    restoreUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { restoreUri = null },
            title = { Text("Restore this backup?") },
            text = {
                Text(
                    "Baselines in the backup replace the ones with the same signal and bin. Car trips not already " +
                        "here are added. The backup's adapter becomes the chosen adapter.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    restoreUri = null
                    viewModel.restore(uri)
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { restoreUri = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
