package com.example.obd_aqua.obd.diag

import com.example.obd_aqua.elm.ElmError
import com.example.obd_aqua.elm.EcuMessage
import com.example.obd_aqua.elm.ObdRequester
import com.example.obd_aqua.elm.ObdResult
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.obd.dtc.DtcDecoder
import com.example.obd_aqua.obd.dtc.DtcType
import com.example.obd_aqua.obd.mode01.PidSupport

/**
 * Codes of one type, per answering ECU. [error] is set when the read itself failed. [noAnswer]: no
 * ECU answered at all (`NO DATA`); on CAN an ECU that supports the service answers even with no
 * codes, so this usually means the car doesn't support it (the Aqua and service `0A`).
 */
data class CodeRead(
    val type: DtcType,
    val byEcu: Map<String, List<String>>,
    val error: String? = null,
    val noAnswer: Boolean = false,
) {
    val codes: List<String> get() = byEcu.values.flatten().distinct()
}

/** Freeze frame 0: the code that stored it and the values captured with it. */
data class FreezeFrame(val ecu: String, val dtc: String, val values: Map<String, Double>)

/** One Mode 06 read of the misfire monitor. [results] keeps every record for history. */
data class MisfireRead(val ecu: String, val counts: List<MisfireCounts>, val results: List<TestResult>)

/**
 * Service 01/02/03/06/07/0A reads for codes, readiness, freeze frame and Mode 06, on top of a
 * session. Read-only: clearing codes is not here (see `ElmSession.clearCodes`).
 */
class DiagnosticsReader(
    private val requester: ObdRequester,
    private val catalog: SignalCatalog,
) {

    suspend fun readCodes(type: DtcType): CodeRead {
        val result = requester.request(BROADCAST, "%02X".format(type.service))
        return when (result) {
            is ObdResult.Messages -> CodeRead(
                type,
                result.messages.mapNotNull { m -> DtcDecoder.decode(m.payload, type)?.let { ecuOf(m) to it } }.toMap(),
            )
            // Some ECUs stay silent instead of answering "no codes".
            is ObdResult.Error -> if (result.error == ElmError.NO_DATA) CodeRead(type, emptyMap(), noAnswer = true)
            else CodeRead(type, emptyMap(), result.error.text)
            else -> CodeRead(type, emptyMap(), describe(result))
        }
    }

    /** `0101` per answering ECU. */
    suspend fun readReadiness(): Map<String, Readiness> {
        val result = requester.request(BROADCAST, "0101") as? ObdResult.Messages ?: return emptyMap()
        return result.messages.mapNotNull { m -> Readiness.decode(m.payload)?.let { ecuOf(m) to it } }.toMap()
    }

    /**
     * Freeze frame 0, or null if no ECU stored one. Reads every catalog Mode 01 signal the ECU says
     * it captured, from that ECU only.
     */
    suspend fun readFreezeFrame(): FreezeFrame? {
        val cause = requester.request(BROADCAST, "020200") as? ObdResult.Messages ?: return null
        val (ecuMessage, dtc) = cause.messages.firstNotNullOfOrNull { m ->
            val p = m.payload
            if (p.size >= 5 && p[0] == 0x42.toByte() && p[1] == 0x02.toByte()) {
                val a = p[3].toInt() and 0xFF
                val b = p[4].toInt() and 0xFF
                if (a != 0 || b != 0) m to DtcDecoder.format(a, b) else null
            } else {
                null
            }
        } ?: return null
        val ecu = ecuOf(ecuMessage)
        val header = physicalHeaderFor(ecu)
        val supported = mutableSetOf<Int>()
        for (base in listOf(0x00, 0x20, 0x40, 0x60)) {
            if (base != 0 && base !in supported) break
            val bitmap = (requester.request(header, "02%02X00".format(base)) as? ObdResult.Messages)
                ?.messages?.firstOrNull { it.payload.size >= 7 && it.payload[0] == 0x42.toByte() && it.payload[1].toInt() and 0xFF == base }
                ?: break
            supported += PidSupport.decodeBits(bitmap.payload, 3, base)
        }
        val values = linkedMapOf<String, Double>()
        for (def in catalog.signals) {
            if (def.header != BROADCAST || def.request.length != 4 || !def.request.startsWith("01")) continue
            val pid = def.request.substring(2).toInt(16)
            if (pid !in supported || pid == 0x01 || pid == 0x02) continue
            val reply = requester.request(header, "02%02X00".format(pid)) as? ObdResult.Messages ?: continue
            val m = reply.messages.firstOrNull {
                it.payload.size >= 3 && it.payload[0] == 0x42.toByte() && it.payload[1].toInt() and 0xFF == pid
            } ?: continue
            val formula = catalog.formula(def.id)
            if (m.payload.size < 3 + def.offset + formula.bytesNeeded) continue
            values[def.id] = formula.evaluate(m.payload, 3 + def.offset)
        }
        return FreezeFrame(ecu, dtc, values)
    }

    /** Supported Mode 06 MIDs per ECU (`0600`, `0620` … while announced). */
    suspend fun readMode06Support(): Map<String, Set<Int>> {
        val byEcu = linkedMapOf<String, MutableSet<Int>>()
        for (base in Mode06.RANGES) {
            if (base != 0 && byEcu.values.none { base in it }) break
            val result = requester.request(BROADCAST, "06%02X".format(base)) as? ObdResult.Messages ?: break
            for (m in result.messages) {
                val p = m.payload
                if (p.size < 6 || p[0] != 0x46.toByte() || p[1].toInt() and 0xFF != base) continue
                byEcu.getOrPut(ecuOf(m)) { sortedSetOf() } += PidSupport.decodeBits(p, 2, base)
            }
        }
        // Some ECUs answer the 0600 bitmap with all zeros (the Aqua's engine ECU did, car log
        // 2026-12-09) yet may still answer a MID asked for directly. Ask the misfire MIDs once.
        if (byEcu.values.none { mids -> Mode06.misfireMids().any { it in mids } }) {
            for (mid in Mode06.misfireMids()) {
                val result = requester.request(BROADCAST, "06%02X".format(mid)) as? ObdResult.Messages ?: continue
                for (m in result.messages) {
                    if (Mode06.parse(m.payload)?.any { it.mid == mid } == true) byEcu.getOrPut(ecuOf(m)) { sortedSetOf() } += mid
                }
            }
        }
        return byEcu
    }

    /**
     * Misfire counters from the engine ECU, one request per cylinder MID it supports.
     * Null when no ECU supports any of `A2`–`A5`.
     */
    suspend fun readMisfires(support: Map<String, Set<Int>>): MisfireRead? {
        val engine = support.keys.sortedWith(compareBy { if (it == ENGINE_ECU) 0 else 1 })
            .firstOrNull { ecu -> Mode06.misfireMids().any { it in support.getValue(ecu) } } ?: return null
        val mids = Mode06.misfireMids().filter { it in support.getValue(engine) }
        val results = mutableListOf<TestResult>()
        for (mid in mids) {
            val reply = requester.request(BROADCAST, "06%02X".format(mid)) as? ObdResult.Messages ?: continue
            reply.messages.filter { ecuOf(it) == engine }.forEach { m -> Mode06.parse(m.payload)?.let { results += it } }
        }
        return MisfireRead(engine, Mode06.misfires(results), results)
    }

    private fun ecuOf(m: EcuMessage) = m.ecu ?: PidSupport.UNKNOWN_ECU

    private fun describe(result: ObdResult): String = when (result) {
        is ObdResult.Error -> result.error.text
        is ObdResult.LinkFailure -> result.outcome.toString()
        is ObdResult.Unparsed -> "unparsed reply"
        ObdResult.NotReady -> "adapter not ready"
        is ObdResult.Messages -> "ok"
    }

    companion object {
        const val BROADCAST = "7DF"
        const val ENGINE_ECU = "7E8"

        /** `7E8` → `7E0`; broadcast when the ECU is unknown. */
        fun physicalHeaderFor(ecu: String): String {
            val id = ecu.toIntOrNull(16) ?: return BROADCAST
            return if (ecu.length == 3 && id in 0x7E8..0x7EF) "%03X".format(id - 8) else BROADCAST
        }
    }
}
