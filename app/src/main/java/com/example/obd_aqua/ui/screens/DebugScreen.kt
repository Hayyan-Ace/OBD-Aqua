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
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import com.example.obd_aqua.ui.theme.AlertColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

    private val _sessions = MutableStateFlow<List<SessionLogStore.Session>>(emptyList())
    val sessions: StateFlow<List<SessionLogStore.Session>> = _sessions

    private val _shareError = MutableStateFlow<String?>(null)
    val shareError: StateFlow<String?> = _shareError

    fun send(command: String) = manager.runTerminal(command)

    fun connect() = manager.connect()

    fun disconnect() = manager.disconnect()

    fun runM1Test() = manager.runSequence(ConnectionManager.M1_TEST, label = "M1 car test")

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
    val tabs = listOf("Terminal", "Frames", "Logs", "Catalog")
    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = tab) {
            tabs.forEachIndexed { i, title -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) }) }
        }
        when (tab) {
            0 -> TerminalTab(viewModel)
            1 -> FramesTab(viewModel)
            2 -> LogsTab(viewModel)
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

    Column(Modifier.fillMaxSize().imePadding()) {
        ConnectionStrip(status, onConnect = viewModel::connect, onDisconnect = viewModel::disconnect)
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
                            "Only read services and AT commands are sent.",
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
private fun ConnectionStrip(status: ConnectionManager.Status, onConnect: () -> Unit, onDisconnect: () -> Unit) {
    val (text, color) = when (status.phase) {
        Phase.CONNECTED -> "Connected · ${status.method}" to AlertColors.ok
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
