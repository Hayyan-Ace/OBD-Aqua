package com.example.obd_aqua.ui.screens

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.session.ConnectionManager
import com.example.obd_aqua.session.ConnectionManager.Phase
import com.example.obd_aqua.session.LogSharing
import com.example.obd_aqua.transport.log.SessionLogStore
import com.example.obd_aqua.ui.components.rememberConnectAction
import com.example.obd_aqua.ui.theme.AlertColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class DebugViewModel @Inject constructor(
    private val manager: ConnectionManager,
    private val logStore: SessionLogStore,
    val catalog: SignalCatalog,
) : ViewModel() {

    val status = manager.status
    val terminal = manager.terminal
    val frames = manager.frames

    fun now() = manager.now()
    val live = manager.live

    fun setPaused(paused: Boolean) = manager.setPollingPaused(paused)

    private val _sessions = MutableStateFlow<List<SessionLogStore.Session>>(emptyList())
    val sessions: StateFlow<List<SessionLogStore.Session>> = _sessions

    private val _shareError = MutableStateFlow<String?>(null)
    val shareError: StateFlow<String?> = _shareError

    fun send(command: String) = manager.runTerminal(command)

    fun connect() = manager.connect()

    fun disconnect() = manager.disconnect()

    fun runM1Test() = manager.runSequence(ConnectionManager.M1_TEST, label = "M1 car test")

    fun runAddressingTest() = manager.runSequence(ConnectionManager.ADDRESSING_TEST, label = "addressing test")
    fun runMode21Sweep() = manager.runSequence(
        ConnectionManager.MODE21_SWEEP, label = "mode 21 sweep", timeoutMs = ConnectionManager.SWEEP_TIMEOUT_MS,
    )

    fun clearTerminal() = manager.clearTerminal()

    fun refreshSessions() {
        viewModelScope.launch { _sessions.value = withContext(Dispatchers.IO) { logStore.sessions() } }
    }

    fun share(context: Context, sessionId: String) {
        viewModelScope.launch {
            _shareError.value = runCatching { LogSharing.share(context, logStore, sessionId) }
                .exceptionOrNull()?.let { "Could not share: ${it.message}" }
        }
    }
}

private val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 17.sp)

@Composable
fun DebugScreen(viewModel: DebugViewModel = hiltViewModel()) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("Live", "Terminal", "Frames", "Logs", "Catalog")
    Column(Modifier.fillMaxSize()) {
        PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            tabs.forEachIndexed { i, title -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) }) }
        }
        when (tab) {
            0 -> LiveTab(viewModel)
            1 -> TerminalTab(viewModel)
            2 -> FramesTab(viewModel)
            3 -> LogsTab(viewModel)
            else -> CatalogTab(viewModel.catalog)
        }
    }
}

@Composable
private fun TerminalTab(viewModel: DebugViewModel) {
    val entries by viewModel.terminal.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(entries.size, entries.lastOrNull()?.pending) {
        if (entries.isNotEmpty()) listState.animateScrollToItem(entries.lastIndex)
    }
    fun submit() {
        if (input.isNotBlank()) {
            viewModel.send(input)
            input = ""
        }
    }

    val connect = rememberConnectAction(viewModel::connect)
    Column(Modifier.fillMaxSize().imePadding()) {
        ConnectionStrip(status, onConnect = connect, onDisconnect = viewModel::disconnect)
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (entries.isEmpty()) {
                item {
                    Text(
                        "Connect, then tap \"Run M1 test\" or type an AT command or OBD request. " +
                            "Only read services and AT commands are sent. Polling waits while a command runs; " +
                            "after a command that changes adapter settings the session re-initialises.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(entries, key = { it.id }) { e ->
                Column {
                    Text("> ${e.command}", style = Mono, color = MaterialTheme.colorScheme.primary)
                    e.lines.forEach { Text(it, style = Mono) }
                    val meta = when {
                        e.pending -> "waiting…"
                        e.elapsedMs != null -> "${e.result} · ${e.elapsedMs} ms"
                        else -> e.result.orEmpty()
                    }
                    Text(
                        meta,
                        style = Mono.copy(fontSize = 11.sp),
                        color = if (e.failed) AlertColors.critical else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(onClick = viewModel::runM1Test) { Text("Run M1 test") }
            FilledTonalButton(onClick = viewModel::runAddressingTest) { Text("Addressing test") }
            FilledTonalButton(onClick = viewModel::runMode21Sweep) { Text("Mode 21 sweep") }
            ConnectionManager.M1_TEST.forEach { cmd ->
                AssistChip(onClick = { viewModel.send(cmd) }, label = { Text(cmd, style = Mono) })
            }
            AssistChip(onClick = viewModel::clearTerminal, label = { Text("Clear") })
        }
        Row(Modifier.fillMaxWidth().padding(8.dp)) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.uppercase() },
                modifier = Modifier.weight(1f),
                singleLine = true,
                textStyle = Mono.copy(fontSize = 16.sp),
                placeholder = { Text("ATRV or 010C", style = Mono) },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Send,
                ),
                keyboardActions = KeyboardActions(onSend = { submit() }),
            )
            IconButton(onClick = ::submit) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send") }
        }
    }
}

@Composable
private fun LiveTab(viewModel: DebugViewModel) {
    val live by viewModel.live.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val connect = rememberConnectAction(viewModel::connect)
    val now by produceState(viewModel.now()) {
        while (true) {
            value = viewModel.now()
            delay(1_000)
        }
    }
    val stats = live.stats
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item { ConnectionStrip(status, onConnect = connect, onDisconnect = viewModel::disconnect) }
        item {
            Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Session ${live.sessionState?.name?.lowercase() ?: "–"} · poller ${live.pollState?.name?.lowercase() ?: "–"}",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { viewModel.setPaused(!live.paused) }) { Text(if (live.paused) "Resume polling" else "Pause polling") }
                }
                Text(
                    String.format(
                        Locale.US, "%.1f req/s · avg %.0f ms · %d ok · %d no data · %d timeouts · %d errors",
                        stats.requestsPerSecond, stats.averageLatencyMs, stats.ok, stats.noData, stats.timeouts, stats.errors,
                    ),
                    style = Mono,
                )
                stats.lastError?.let { Text("last error: $it", style = Mono, color = AlertColors.warning) }
                live.engineRunning?.let { Text("engine ${if (it) "running" else "stopped"} (from RPM)", style = Mono) }
            }
        }
        item { SectionTitle("Adapter profile") }
        item {
            val p = live.profile
            Column(Modifier.padding(horizontal = 12.dp)) {
                if (p == null) {
                    Text("Not probed yet.", style = Mono)
                } else {
                    Text(p.summary(), style = Mono)
                    p.entries.forEach { e ->
                        Text("${e.command.padEnd(9)} ${e.outcome.name.lowercase()}  ${e.reply}", style = Mono.copy(fontSize = 11.sp))
                    }
                }
            }
        }
        item { SectionTitle("Supported Mode 01 PIDs") }
        item {
            Column(Modifier.padding(horizontal = 12.dp)) {
                val support = live.support
                if (support == null) Text("Not read yet.", style = Mono)
                support?.byEcu?.forEach { (ecu, pids) ->
                    Text("$ecu: ${pids.joinToString(" ") { "%02X".format(it) }}", style = Mono.copy(fontSize = 11.sp))
                }
            }
        }
        item { SectionTitle("Readings") }
        items(viewModel.catalog.signals, key = { it.id }) { def ->
            val r = live.readings[def.id]
            val rate = stats.ratesHz["${def.header}:${def.request}"]
            val flags = buildList {
                if (r?.engineGated == true) add("gated")
                if (r != null && !r.inRange) add("OUT OF RANGE")
                if (!def.verified) add("unverified")
            }.joinToString(" ")
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(def.name, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${def.request} · ${def.tier.name.lowercase()}" +
                            (rate?.let { String.format(Locale.US, " · %.1f Hz", it) } ?: "") +
                            (r?.ecu?.let { " · $it" } ?: "") + (if (flags.isNotEmpty()) " · $flags" else ""),
                        style = Mono.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        r?.let { String.format(Locale.US, "%.2f %s", it.value, def.unit) } ?: "—",
                        style = Mono.copy(fontSize = 15.sp),
                        color = if (r != null && !r.inRange) AlertColors.critical else MaterialTheme.colorScheme.onSurface,
                    )
                    r?.let { Text("${(now - it.timestampMs).coerceAtLeast(0) / 1000} s ago", style = Mono.copy(fontSize = 11.sp)) }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun ConnectionStrip(status: ConnectionManager.Status, onConnect: () -> Unit, onDisconnect: () -> Unit) {
    val (text, color) = when (status.phase) {
        Phase.CONNECTED -> when {
            status.replayOf != null -> "Replaying ${status.replayOf} · ${status.method?.removePrefix("replay ")}"
            status.simulated -> "Connected · SIMULATED demo adapter"
            else -> "Connected · ${status.method}"
        } to AlertColors.ok
        Phase.CONNECTING -> "Connecting…" to AlertColors.watch
        Phase.WAITING_TO_RETRY -> "Retrying in ${status.retryInS} s" to AlertColors.warning
        Phase.IDLE -> (status.lastError?.let { "Not connected · $it" } ?: "Not connected") to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = color, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        if (status.phase == Phase.IDLE) {
            TextButton(onClick = onConnect) { Text("Connect") }
        } else {
            TextButton(onClick = onDisconnect) { Text("Disconnect") }
        }
    }
}

@Composable
private fun FramesTab(viewModel: DebugViewModel) {
    val frames by viewModel.frames.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    LaunchedEffect(frames.size) { if (frames.isNotEmpty()) listState.scrollToItem(frames.lastIndex) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                status.sessionId ?: "No session yet",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            status.sessionId?.let { id ->
                IconButton(onClick = { viewModel.share(context, id) }) { Icon(Icons.Filled.Share, contentDescription = "Share log") }
            }
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp)) {
            items(frames) { line ->
                val color = when (line.split(' ').getOrNull(1)) {
                    "TX" -> MaterialTheme.colorScheme.primary
                    "EV" -> AlertColors.watch
                    else -> MaterialTheme.colorScheme.onSurface
                }
                Text(line, style = Mono.copy(fontSize = 11.sp, lineHeight = 14.sp), color = color)
            }
        }
    }
}

@Composable
private fun LogsTab(viewModel: DebugViewModel) {
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val shareError by viewModel.shareError.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.refreshSessions() }
    LazyColumn(Modifier.fillMaxSize()) {
        shareError?.let { item { Text(it, color = AlertColors.critical, modifier = Modifier.padding(12.dp)) } }
        if (sessions.isEmpty()) {
            item { Text("No session logs yet. Each Connect starts one.", modifier = Modifier.padding(16.dp)) }
        }
        items(sessions, key = { it.id }) { s ->
            ListItem(
                headlineContent = { Text(s.id, style = Mono) },
                supportingContent = {
                    Text(
                        "${Formatter.formatShortFileSize(context, s.totalBytes)} · ${s.files.size} file(s) · " +
                            DateUtils.getRelativeTimeSpanString(s.lastModifiedMs),
                    )
                },
                trailingContent = {
                    IconButton(onClick = { viewModel.share(context, s.id) }) { Icon(Icons.Filled.Share, contentDescription = "Share") }
                },
            )
        }
    }
}

@Composable
private fun CatalogTab(catalog: SignalCatalog) {
    val signals = catalog.signals
    LazyColumn(Modifier.fillMaxSize()) {
        item { ListItem(headlineContent = { Text("Signal catalog: ${signals.size} signals") }) }
        items(signals, key = { it.id }) { s ->
            ListItem(
                headlineContent = { Text(s.name) },
                supportingContent = {
                    Text(
                        "${s.header} ${s.request}  ·  ${s.formula}  ${s.unit}  ·  ${s.tier.name.lowercase()}" +
                            if (s.verified) "" else "  ·  unverified",
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
            )
        }
    }
}
