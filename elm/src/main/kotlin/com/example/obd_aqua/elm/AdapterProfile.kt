package com.example.obd_aqua.elm

import kotlinx.serialization.Serializable

/**
 * How one probe step went. [IGNORED]: the adapter said OK but the command had no effect (seen on
 * the developer's clone for `ATSH` and `ATCRA`). [UNTESTED]: the car gave nothing to test against.
 */
@Serializable
enum class ProbeOutcome { OK, ANSWERED, REJECTED, TIMED_OUT, FAILED, IGNORED, UNTESTED }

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
    /** Probe version; a profile from an older probe is probed again. Absent (1) before v0.5. */
    val version: Int = 1,
) {
    fun outcome(command: String): ProbeOutcome? = entries.firstOrNull { it.command == command }?.outcome

    /** The receive filter was accepted and, where it could be tested, really filtered. */
    val craSupported: Boolean
        get() = outcome("ATCRA7EA") == ProbeOutcome.OK && outcome("ATCRA") == ProbeOutcome.OK &&
            outcome(FILTER_TEST) != ProbeOutcome.IGNORED

    /** `ATSH` changes who receives a request. False: every request is broadcast, replies filtered in software. */
    val headerSwitchWorks: Boolean
        get() = outcome("ATSH7E2") != ProbeOutcome.REJECTED && outcome(HEADER_TEST) != ProbeOutcome.IGNORED

    /** A trailing response count (`010C2`) works, so a request returns as soon as the known ECUs answered. */
    val responseCountWorks: Boolean get() = outcome(COUNT_TEST) == ProbeOutcome.OK

    val isCurrent: Boolean get() = version >= VERSION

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
        if (!headerSwitchWorks) append(", ATSH ignored (everything broadcast)")
        if (responseCountWorks) append(", response count works")
    }

    companion object {
        const val VERSION = 2

        /** Probe steps that check an effect, not just the "OK" (version 2). */
        const val HEADER_TEST = "ATSH7E0 then 0100"
        const val FILTER_TEST = "ATCRA7E8 then 0100"
        const val COUNT_TEST = "01001"
    }
}
