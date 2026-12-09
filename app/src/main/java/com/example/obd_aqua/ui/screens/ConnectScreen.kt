package com.example.obd_aqua.ui.screens

import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.example.obd_aqua.transport.log.SessionLogStore
import com.example.obd_aqua.transport.replay.ReplayTransport
import kotlinx.coroutines.Dispatchers
import java.text.DateFormat
import java.util.Date
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.obd_aqua.bluetooth.AdapterPrefs
import com.example.obd_aqua.bluetooth.AdapterProfileStore
import com.example.obd_aqua.elm.AdapterProfile
import com.example.obd_aqua.elm.ProbeOutcome
import com.example.obd_aqua.elm.sim.SimulatedElm327
import com.example.obd_aqua.ui.components.rememberConnectAction
import com.example.obd_aqua.bluetooth.SavedAdapter
import com.example.obd_aqua.session.ConnectionManager
import com.example.obd_aqua.session.ConnectionManager.Phase
import com.example.obd_aqua.ui.theme.AlertColors
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PairedDevice(val name: String, val address: String)

@HiltViewModel
class ConnectViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val manager: ConnectionManager,
    private val prefs: AdapterPrefs,
    profiles: AdapterProfileStore,
    private val logStore: SessionLogStore,
) : ViewModel() {

    data class BluetoothInfo(val permitted: Boolean, val enabled: Boolean, val paired: List<PairedDevice>)

    val status = manager.status
    val saved: StateFlow<SavedAdapter?> = prefs.saved.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The probed profile of the chosen adapter, if any. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val profile: StateFlow<AdapterProfile?> = prefs.saved
        .flatMapLatest { s -> s?.let { profiles.observe(it.address) } ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _bluetooth = MutableStateFlow(BluetoothInfo(permitted = false, enabled = false, paired = emptyList()))
    val bluetooth: StateFlow<BluetoothInfo> = _bluetooth

    @SuppressLint("MissingPermission")
    fun refresh() {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        val permitted = manager.hasConnectPermission()
        val enabled = adapter?.isEnabled == true
        val paired = if (permitted && enabled) {
            adapter.bondedDevices.orEmpty()
                .map { PairedDevice(it.name ?: it.address, it.address) }
                .sortedWith(compareByDescending<PairedDevice> { looksLikeObd(it.name) }.thenBy { it.name.lowercase() })
        } else {
            emptyList()
        }
        _bluetooth.value = BluetoothInfo(permitted, enabled, paired)
    }

    fun select(device: PairedDevice) {
        viewModelScope.launch { prefs.select(device.address, device.name) }
    }

    fun selectDemo() {
        viewModelScope.launch { prefs.select(SimulatedElm327.ADDRESS, SimulatedElm327.NAME) }
    }

    fun connect() = manager.connect()

    fun disconnect() = manager.disconnect()

    fun reprobe() = manager.reprobe()

    private val _logs = MutableStateFlow<List<SessionLogStore.Session>>(emptyList())
    /** Saved session logs that can be replayed, newest first. */
    val logs: StateFlow<List<SessionLogStore.Session>> = _logs

    fun refreshLogs() {
        viewModelScope.launch(Dispatchers.IO) { _logs.value = logStore.sessions() }
    }

    fun replay(sessionId: String, speed: Double) = manager.replay(sessionId, speed)

    private fun looksLikeObd(name: String) =
        listOf("obd", "elm", "v-link", "vlink", "scan", "car").any { name.lowercase().contains(it) }
}

@Composable
fun ConnectScreen(viewModel: ConnectViewModel = hiltViewModel()) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val bt by viewModel.bluetooth.collectAsStateWithLifecycle()
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val connect = rememberConnectAction(viewModel::connect)
    val demoChosen = saved?.address == SimulatedElm327.ADDRESS

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
        viewModel.refreshLogs()
    }
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    LaunchedEffect(status.phase) { if (status.phase == Phase.IDLE) viewModel.refreshLogs() }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.refresh()
    }
    val enableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.refresh()
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { StatusCard(status) }
        item {
            val active = status.phase != Phase.IDLE
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (active) {
                    Button(onClick = viewModel::disconnect, modifier = Modifier.weight(1f)) {
                        Text(if (status.replayOf != null) "Stop replay" else "Disconnect")
                    }
                } else {
                    Button(
                        onClick = connect,
                        enabled = saved != null && (demoChosen || (bt.permitted && bt.enabled)),
                        modifier = Modifier.weight(1f),
                    ) { Text(saved?.let { "Connect to ${it.name}" } ?: "Connect") }
                }
            }
        }
        if (saved != null) item { ProfileCard(profile, onReprobe = viewModel::reprobe) }
        item {
            Text(
                "Adapters",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
            )
        }
        item {
            ListItem(
                headlineContent = { Text(SimulatedElm327.NAME) },
                supportingContent = { Text("Invented data from a pretend car. Try the app without the car; never use it to check a decode.") },
                leadingContent = {
                    RadioButton(selected = demoChosen, onClick = viewModel::selectDemo, enabled = status.phase == Phase.IDLE)
                },
            )
        }
        when {
            !bt.permitted -> item {
                Notice(
                    "Bluetooth permission is needed to talk to the paired adapter.",
                    "Grant permission",
                ) {
                    permissionLauncher.launch(
                        arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN),
                    )
                }
            }
            !bt.enabled -> item {
                Notice("Bluetooth is off.", "Turn on Bluetooth") {
                    enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                }
            }
            bt.paired.isEmpty() -> item {
                Notice(
                    "No paired devices. Pair the adapter in Android Bluetooth settings first (the PIN is usually 1234 or 0000).",
                    "Open Bluetooth settings",
                ) { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
            }
            else -> {
                items(bt.paired, key = { it.address }) { device ->
                    ListItem(
                        headlineContent = { Text(device.name) },
                        supportingContent = { Text(device.address, fontFamily = FontFamily.Monospace) },
                        leadingContent = {
                            RadioButton(
                                selected = saved?.address == device.address,
                                onClick = { viewModel.select(device) },
                                enabled = status.phase == Phase.IDLE,
                            )
                        },
                    )
                }
            }
        }
        item {
            ReplayCard(
                logs = logs,
                currentLog = status.sessionId.takeIf { status.phase != Phase.IDLE },
                enabled = status.phase == Phase.IDLE,
                onReplay = viewModel::replay,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReplayCard(
    logs: List<SessionLogStore.Session>,
    currentLog: String?,
    enabled: Boolean,
    onReplay: (String, Double) -> Unit,
) {
    val choices = logs.filter { it.id != currentLog }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = choices.firstOrNull { it.id == chosen }
        ?: choices.firstOrNull { !it.id.contains("_replay") }
        ?: choices.firstOrNull()
    var speed by rememberSaveable { mutableDoubleStateOf(4.0) }
    var expanded by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(top = 24.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Replay a recorded session", style = MaterialTheme.typography.titleMedium)
            Text(
                "Plays a saved log back through the whole app as if it came from the adapter: dashboard, " +
                    "Health and a trip. Nothing is sent to a car. Replayed trips are marked REPLAY and " +
                    "never teach the app what is normal.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (selected == null) {
                Text("No saved logs yet.", style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it && enabled }) {
                OutlinedTextField(
                    value = selected.id,
                    onValueChange = {},
                    readOnly = true,
                    enabled = enabled,
                    label = { Text("Log") },
                    supportingText = { Text(logInfo(selected)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
                )
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    choices.forEach { log ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(log.id, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                                    Text(logInfo(log), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            },
                            onClick = {
                                chosen = log.id
                                expanded = false
                            },
                        )
                    }
                }
            }
            Text("Speed", style = MaterialTheme.typography.labelLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                REPLAY_SPEEDS.forEachIndexed { i, s ->
                    SegmentedButton(
                        selected = speed == s,
                        onClick = { speed = s },
                        enabled = enabled,
                        shape = SegmentedButtonDefaults.itemShape(i, REPLAY_SPEEDS.size),
                    ) { Text(ReplayTransport.formatSpeed(s)) }
                }
            }
            Button(onClick = { onReplay(selected.id, speed) }, enabled = enabled) { Text("Start replay") }
            if (!enabled) {
                Text("Disconnect first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private val REPLAY_SPEEDS = listOf(1.0, 4.0, 10.0, 30.0)

private fun logInfo(log: SessionLogStore.Session): String {
    val kind = when {
        log.id.contains("_replay") -> "replay"
        log.id.contains("_sim") -> "demo"
        else -> "car"
    }
    val size = if (log.totalBytes >= 1_000_000) "%.1f MB".format(log.totalBytes / 1e6) else "${log.totalBytes / 1000} kB"
    val parts = if (log.files.size > 1) " · ${log.files.size} parts" else ""
    return "$kind · $size$parts · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(log.lastModifiedMs))
}

@Composable
private fun ProfileCard(profile: AdapterProfile?, onReprobe: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Adapter profile", style = MaterialTheme.typography.titleMedium)
            if (profile == null) {
                Detail("Status", "Not probed yet. The first connect probes it.")
            } else {
                profile.firmware?.let { Detail("Firmware", it + (profile.firmwareDetail?.let { d -> " · $d" } ?: "")) }
                Detail("Protocol", profile.protocol ?: "unknown")
                Detail("Reply filter", if (profile.craSupported) "ATCRA works" else "ATCRA not supported, filtered in software")
                val rejected = profile.entries.filter { it.outcome == ProbeOutcome.REJECTED }.map { it.command }
                Detail("Rejects", rejected.joinToString(" ").ifEmpty { "nothing probed" })
                val silent = profile.entries.filter { it.outcome == ProbeOutcome.TIMED_OUT }.map { it.command }
                if (silent.isNotEmpty()) Detail("No answer", silent.joinToString(" "), AlertColors.warning)
            }
            TextButton(onClick = onReprobe, contentPadding = PaddingValues(0.dp)) { Text("Re-run probe") }
        }
    }
}

@Composable
private fun StatusCard(status: ConnectionManager.Status) {
    val (text, color) = when (status.phase) {
        Phase.IDLE -> "Disconnected" to MaterialTheme.colorScheme.onSurfaceVariant
        Phase.CONNECTING -> "Connecting${if (status.attempt > 1) " (attempt ${status.attempt})" else ""}…" to AlertColors.watch
        Phase.CONNECTED -> "Connected" to AlertColors.ok
        Phase.WAITING_TO_RETRY -> "Retrying in ${status.retryInS} s" to AlertColors.warning
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text, style = MaterialTheme.typography.headlineMedium, color = color)
            status.adapterName?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            if (status.phase == Phase.CONNECTED) status.method?.let { Detail("Socket", it) }
            status.lastError?.let { Detail("Last error", it, AlertColors.critical) }
            status.sessionId?.let { Detail("Log", it) }
        }
    }
}

@Composable
private fun Detail(label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text("$label: $value", style = MaterialTheme.typography.bodyMedium, color = color)
}

@Composable
private fun Notice(text: String, action: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(onClick = onClick) { Text(action) }
    }
}
