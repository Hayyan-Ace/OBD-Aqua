package com.example.obd_aqua.obd.catalog

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One decodable value, as written in a catalog JSON file. Adding a PID means adding an entry.
 *
 * [request] is the hex request sent to [header], e.g. `010C` to `7DF`. The positive reply starts
 * with the service + 0x40 and then the rest of the request (`41 0C`); [offset] counts data bytes
 * after that echo, so A in [formula] is the first byte after `41 0C`.
 */
@Serializable
data class SignalDefinition(
    val id: String,
    val name: String,
    val unit: String,
    val header: String = "7DF",
    val request: String,
    val offset: Int = 0,
    val formula: String,
    val min: Double? = null,
    val max: Double? = null,
    val tier: PollTier,
    /** False until a raw log from this car confirms the decode. Layer 2 baselines ignore unverified signals. */
    val verified: Boolean,
    /** Only meaningful while the engine is running (RPM > 0); readings with the engine stopped are not baselined. */
    val engineRunningOnly: Boolean = false,
    val source: String? = null,
    val notes: String? = null,
)

@Serializable
enum class PollTier {
    @SerialName("fast") FAST,
    @SerialName("medium") MEDIUM,
    @SerialName("slow") SLOW,
    @SerialName("on_demand") ON_DEMAND,
}
