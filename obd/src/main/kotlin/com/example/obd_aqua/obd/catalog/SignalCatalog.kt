package com.example.obd_aqua.obd.catalog

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The set of signals the app knows how to request and decode, loaded from catalog JSON. */
class SignalCatalog(val signals: List<SignalDefinition>) {

    private val byId: Map<String, SignalDefinition> = signals.associateBy { it.id }
    private val formulas: Map<String, Formula> = signals.associate { it.id to Formula.parse(it.formula) }

    init {
        val duplicates = signals.groupBy { it.id }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "Duplicate signal ids: $duplicates" }
        signals.forEach(::validate)
    }

    operator fun get(id: String): SignalDefinition? = byId[id]

    fun formula(id: String): Formula = formulas.getValue(id)

    /** Signals answered by one request, so one reply can feed several values (e.g. 0101). */
    fun byRequest(): Map<Pair<String, String>, List<SignalDefinition>> =
        signals.groupBy { it.header to it.request }

    /**
     * Decodes a positive reply [payload] (`41 0C 1A F8`, header bytes already removed) for [id].
     * Returns null when the reply does not belong to this signal's request or is too short.
     */
    fun decode(id: String, payload: ByteArray): Double? {
        val def = byId[id] ?: return null
        val echo = expectedEcho(def.request)
        if (payload.size < echo.size) return null
        for (i in echo.indices) if (payload[i] != echo[i]) return null
        val formula = formulas.getValue(id)
        if (payload.size < echo.size + def.offset + formula.bytesNeeded) return null
        return formula.evaluate(payload, echo.size + def.offset)
    }

    private fun validate(def: SignalDefinition) {
        require(def.request.length >= 2 && def.request.length % 2 == 0 && def.request.all { it in HEX }) {
            "${def.id}: request '${def.request}' is not hex"
        }
        require(def.header.length == 3 && def.header.all { it in HEX }) {
            "${def.id}: header '${def.header}' is not an 11-bit CAN id"
        }
        require(def.offset >= 0) { "${def.id}: negative offset" }
    }

    @Serializable
    private data class CatalogFile(val version: Int, val signals: List<SignalDefinition>)

    companion object {
        const val STANDARD_PIDS = "/catalog/standard_pids.json"
        const val TOYOTA_HYBRID = "/catalog/toyota_hybrid.json"
        val ALL = arrayOf(STANDARD_PIDS, TOYOTA_HYBRID)

        private const val HEX = "0123456789ABCDEF"

        private val json = Json { ignoreUnknownKeys = false }

        fun fromJson(vararg files: String): SignalCatalog =
            SignalCatalog(files.flatMap { json.decodeFromString<CatalogFile>(it).signals })

        /** Loads catalog files bundled as resources of this module. */
        fun fromResources(vararg paths: String = ALL): SignalCatalog =
            fromJson(*paths.map { path ->
                val stream = SignalCatalog::class.java.getResourceAsStream(path)
                    ?: error("Catalog resource not found: $path")
                stream.bufferedReader().use { it.readText() }
            }.toTypedArray())

        /** `010C` → `41 0C`, `2181` → `61 81`: the bytes a positive reply starts with. */
        fun expectedEcho(request: String): ByteArray {
            val bytes = request.chunked(2).map { it.toInt(16) }
            return (listOf(bytes[0] + 0x40) + bytes.drop(1)).map { it.toByte() }.toByteArray()
        }
    }
}
