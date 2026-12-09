package com.example.obd_aqua.transport

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * In-memory transport for tests. [onWrite] decides what the "adapter" answers;
 * [receive] pushes bytes as if they came off the socket.
 */
class FakeTransport(
    var onWrite: suspend FakeTransport.(String) -> Unit = {},
) : ObdTransport {

    val written = mutableListOf<String>()

    private val _state = MutableStateFlow<TransportState>(TransportState.Disconnected)
    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024)

    override val state: StateFlow<TransportState> = _state
    override val incoming: Flow<ByteArray> = _incoming.asSharedFlow()

    var failWrites = false

    override suspend fun connect() {
        _state.value = TransportState.Connected("fake")
    }

    override suspend fun write(bytes: ByteArray) {
        if (failWrites) throw java.io.IOException("Broken pipe")
        val text = String(bytes, Charsets.ISO_8859_1)
        written += text
        onWrite(text)
    }

    override suspend fun disconnect() {
        _state.value = TransportState.Disconnected
    }

    suspend fun receive(text: String) = _incoming.emit(text.toByteArray(Charsets.ISO_8859_1))

    fun fail(reason: String) {
        _state.value = TransportState.Failed(reason)
    }
}
