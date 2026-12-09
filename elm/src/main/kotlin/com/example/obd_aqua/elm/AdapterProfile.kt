package com.example.obd_aqua.elm

import kotlinx.serialization.Serializable

/** How one probe command went. */
@Serializable
enum class ProbeOutcome { OK, ANSWERED, REJECTED, TIMED_OUT, FAILED }

@Serializable
data class ProbeEntry(val command: String, val outcome: ProbeOutcome, val reply: String)

/**
 * What one adapter supports, learned by [ElmSession.probe] and saved per adapter.
 * The session picks code paths from it instead of assuming every clone behaves the same.
 */
@Serializable
data class AdapterProfile(
    val firmware: String? = null,
    val firmwareDetail: String? = null,
    /** Raw `ATDPN` answer from the last successful connect, e.g. `A6` (auto, found 6) or `6`. */
    val protocol: String? = null,
    val entries: List<ProbeEntry> = emptyList(),
    val probedAtMs: Long = 0,
) {
    fun outcome(command: String): ProbeOutcome? = entries.firstOrNull { it.command == command }?.outcome

    /** True when both setting and clearing the receive filter were accepted. */
    val craSupported: Boolean
        get() = outcome("ATCRA7EA") == ProbeOutcome.OK && outcome("ATCRA") == ProbeOutcome.OK

    val adaptiveTimingSupported: Boolean get() = outcome("ATAT1") != ProbeOutcome.REJECTED

    /** The protocol number to pin with `ATSPn`, or null to keep auto-detect. `A6` → `6`. */
    val pinnableProtocol: String?
        get() = protocol?.trim()?.uppercase()?.removePrefix("A")?.takeIf { it.length == 1 && it in "123456789ABC" }

    fun summary(): String = buildString {
        append(firmware ?: "unknown firmware")
        protocol?.let { append(", protocol $it") }
        val rejected = entries.filter { it.outcome == ProbeOutcome.REJECTED }.map { it.command }
        if (rejected.isNotEmpty()) append(", rejects ${rejected.joinToString(" ")}")
        val timedOut = entries.filter { it.outcome == ProbeOutcome.TIMED_OUT }.map { it.command }
        if (timedOut.isNotEmpty()) append(", no answer to ${timedOut.joinToString(" ")}")
        append(if (craSupported) ", ATCRA works" else ", no ATCRA (software filter)")
    }
}
