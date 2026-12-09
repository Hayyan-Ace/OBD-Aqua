package com.example.obd_aqua.transport

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * A byte pipe to an OBD adapter. It knows nothing about ELM327 commands or framing.
 *
 * Implementations: BluetoothSppTransport (M1, Android-only, lives in :app) and
 * ReplayTransport (M5, plays back a recorded session log). A BLE transport can be added later.
 */
interface ObdTransport {
    val state: StateFlow<TransportState>

    /** Raw bytes as they arrive, in order. Chunk boundaries carry no meaning. */
    val incoming: Flow<ByteArray>

    suspend fun connect()

    suspend fun write(bytes: ByteArray)

    suspend fun disconnect()
}

sealed interface TransportState {
    data object Disconnected : TransportState
    data object Connecting : TransportState

    /** [description] says how the link was made, e.g. which RFCOMM socket call worked. */
    data class Connected(val description: String) : TransportState

    data class Failed(val reason: String, val cause: Throwable? = null) : TransportState
}
