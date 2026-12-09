package com.example.obd_aqua.obd.dtc

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Offline descriptions for trouble codes, loaded from `dtc/descriptions.json` (data, not code).
 * Unknown codes still get a category so the raw code is never shown bare.
 */
class DtcDescriptions(entries: List<Entry>) {

    @Serializable
    data class Entry(val code: String, val text: String, val source: String, val note: String? = null)

    private val byCode = entries.associateBy { it.code }

    val size: Int get() = byCode.size

    operator fun get(code: String): Entry? = byCode[code]

    /** The description, or null when the table has none. */
    fun describe(code: String): String? = byCode[code]?.text

    @Serializable
    private data class File(val version: Int, val codes: List<Entry>)

    companion object {
        const val RESOURCE = "/dtc/descriptions.json"

        fun fromJson(text: String): DtcDescriptions =
            DtcDescriptions(Json.decodeFromString<File>(text).codes)

        fun fromResources(): DtcDescriptions {
            val stream = DtcDescriptions::class.java.getResourceAsStream(RESOURCE) ?: error("Missing $RESOURCE")
            return fromJson(stream.bufferedReader().use { it.readText() })
        }

        /** What kind of code this is, from its letter and first digits (SAE J2012). */
        fun category(code: String): String {
            if (code.length != 5) return "Unknown code"
            val system = when (code[0]) {
                'P' -> "Powertrain"
                'C' -> "Chassis"
                'B' -> "Body"
                'U' -> "Network"
                else -> return "Unknown code"
            }
            // P0, P2 and P34-P39 are SAE-defined; P1 and P30-P33 belong to the manufacturer.
            // For C, B and U only the 0 range is generic.
            val generic = when {
                code[0] != 'P' -> code[1] == '0'
                code[1] == '0' || code[1] == '2' -> true
                code[1] == '3' -> code[2] in "456789"
                else -> false
            }
            return "$system, ${if (generic) "generic (SAE)" else "manufacturer-specific"}"
        }
    }
}
