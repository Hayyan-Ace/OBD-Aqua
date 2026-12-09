package com.example.obd_aqua.transport.log

import com.example.obd_aqua.transport.ObdTransport
import com.example.obd_aqua.transport.TransportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Wraps a transport so every byte is logged before anything else sees it.
 * RX is logged as it arrives, whether or not anyone is listening; TX is logged before the write.
 * State changes are logged as EV lines. Collection runs in [scope]; cancel it to stop.
 */
class LoggingTransport(
    private val inner: ObdTransport,
    private val log: RawFrameLog,
    scope: CoroutineScope,
) : ObdTransport {

    private val received = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024)

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            inner.incoming.collect { bytes ->
                log.rx(bytes)
                received.emit(bytes)
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            inner.state.drop(1).collect { log.event("transport ${describe(it)}") }
        }
    }

    override val state: StateFlow<TransportState> get() = inner.state

    override val incoming: Flow<ByteArray> = received.asSharedFlow()

    override suspend fun connect() = inner.connect()

    override suspend fun write(bytes: ByteArray) {
        log.tx(bytes)
        inner.write(bytes)
    }

    override suspend fun disconnect() = inner.disconnect()

    private fun describe(state: TransportState): String = when (state) {
        TransportState.Disconnected -> "disconnected"
        TransportState.Connecting -> "connecting"
        is TransportState.Connected -> "connected (${state.description})"
        is TransportState.Failed -> "failed: ${state.reason}"
    }
}
