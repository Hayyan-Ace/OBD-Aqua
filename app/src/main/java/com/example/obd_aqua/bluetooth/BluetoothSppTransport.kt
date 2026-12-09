package com.example.obd_aqua.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import com.example.obd_aqua.transport.ObdTransport
import com.example.obd_aqua.transport.TransportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Serial over Bluetooth Classic RFCOMM/SPP to an already-paired adapter.
 * Tries each [SocketMethod] in [methods] order until one connects. One instance is one
 * connection: after a disconnect or failure, make a new instance.
 */
class BluetoothSppTransport(
    private val adapter: BluetoothAdapter,
    private val device: BluetoothDevice,
    private val methods: List<SocketMethod>,
    private val canCancelDiscovery: Boolean,
    private val scope: CoroutineScope,
    private val onEvent: (String) -> Unit,
) : ObdTransport {

    private val _state = MutableStateFlow<TransportState>(TransportState.Disconnected)
    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024)

    override val state: StateFlow<TransportState> = _state
    override val incoming: Flow<ByteArray> = _incoming.asSharedFlow()

    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var closing = false
    private var reader: Job? = null

    var connectedWith: SocketMethod? = null
        private set

    @SuppressLint("MissingPermission")
    override suspend fun connect() = withContext(Dispatchers.IO) {
        _state.value = TransportState.Connecting
        if (canCancelDiscovery) {
            runCatching { adapter.cancelDiscovery() }
                .onFailure { onEvent("cancelDiscovery failed: ${it.message}") }
        }
        val failures = mutableListOf<String>()
        for (method in methods) {
            if (closing) break
            val s = try {
                method.create(device)
            } catch (e: Exception) {
                val reason = (e.cause ?: e).toString()
                failures += "${method.label}: $reason"
                onEvent("socket ${method.name}: create failed: $reason")
                continue
            }
            socket = s
            try {
                onEvent("socket ${method.name}: connecting")
                s.connect()
                connectedWith = method
                onEvent("socket ${method.name}: connected")
                startReader(s)
                _state.value = TransportState.Connected(method.label)
                return@withContext
            } catch (e: IOException) {
                runCatching { s.close() }
                socket = null
                failures += "${method.label}: ${e.message}"
                onEvent("socket ${method.name}: connect failed: ${e.message}")
            }
        }
        _state.value = if (closing) TransportState.Disconnected
        else TransportState.Failed("No socket method worked (${failures.joinToString("; ")})")
    }

    private fun startReader(s: BluetoothSocket) {
        reader = scope.launch(Dispatchers.IO) {
            val input = s.inputStream
            val buffer = ByteArray(1024)
            try {
                while (isActive) {
                    val n = input.read(buffer)
                    if (n < 0) throw IOException("Stream closed by adapter")
                    if (n > 0) _incoming.emit(buffer.copyOf(n))
                }
            } catch (e: IOException) {
                if (!closing) _state.value = TransportState.Failed("Connection lost: ${e.message}")
            }
        }
    }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val s = socket ?: throw IOException("Not connected")
        try {
            s.outputStream.write(bytes)
            s.outputStream.flush()
        } catch (e: IOException) {
            if (!closing) _state.value = TransportState.Failed("Write failed: ${e.message}")
            throw e
        }
    }

    override suspend fun disconnect() {
        closing = true
        withContext(Dispatchers.IO) { runCatching { socket?.close() } }
        reader?.cancel()
        socket = null
        _state.value = TransportState.Disconnected
    }
}
