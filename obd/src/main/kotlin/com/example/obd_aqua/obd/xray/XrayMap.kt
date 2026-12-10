package com.example.obd_aqua.obd.xray

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The x-ray model's parts list and the trouble-code map, both data files generated from
 * `design/3d/scripts` and shipped as app assets (`models/parts_manifest.json`, `models/dtc_map.json`).
 *
 * [resolve] turns a code (and Toyota's INF sub-code, when known) into the causes to highlight,
 * ranked: parts that share one cause (all four injectors, all ten battery blocks) are one [Cause].
 */
class XrayMap(val parts: Map<String, Part>, private val codes: Map<String, CodeEntry>, private val fallbacks: List<Fallback>) {

    @Serializable
    data class Part(
        @SerialName("part_id") val id: String,
        @SerialName("display_name") val displayName: String,
        val system: String,
        val group: String,
        val location: String,
        @SerialName("position_confidence") val positionConfidence: String,
        /** Bounding-box centre in the glTF frame: metres, +Y up, +Z to the car's front, +X to its left. */
        val center: List<Float>,
        val size: List<Float>,
        /** Linear base colour and alpha of the part's material (glTF baseColorFactor). */
        val color: List<Float>,
    ) {
        val isBody: Boolean get() = group == "Body"
    }

    @Serializable
    data class PartRef(
        @SerialName("part_id") val partId: String,
        val weight: Double,
        val why: String,
        val group: String? = null,
    )

    @Serializable
    data class NotModelled(val name: String, val near: String? = null)

    @Serializable
    data class InfEntry(
        val text: String,
        val source: String,
        val parts: List<PartRef>,
        @SerialName("not_modelled") val notModelled: List<NotModelled> = emptyList(),
        val note: String? = null,
    )

    @Serializable
    data class CodeEntry(
        val parts: List<PartRef>,
        @SerialName("not_modelled") val notModelled: List<NotModelled> = emptyList(),
        val note: String? = null,
        val inf: Map<String, InfEntry> = emptyMap(),
    )

    @Serializable
    data class Fallback(val prefix: String, val parts: List<PartRef>)

    /** One cause: a single part, or a family of parts that share it. */
    data class Cause(val partIds: List<String>, val weight: Double, val why: String, val group: String?)

    enum class Match { CODE, INF, PREFIX, NONE }

    data class Resolution(
        val code: String,
        val match: Match,
        /** Ranked, most likely first. */
        val causes: List<Cause>,
        val notModelled: List<NotModelled>,
        val note: String?,
        /** INF codes with their own list for this code, and what each means. */
        val infOptions: Map<String, String>,
        /** The INF used, when [match] is [Match.INF]; the INF's meaning is in [infOptions]. */
        val inf: String?,
        /** The prefix used, when [match] is [Match.PREFIX]. */
        val prefix: String?,
    ) {
        /** Part ID → rank (0 = most likely). Parts of one cause share its rank. */
        val rankOf: Map<String, Int> by lazy {
            buildMap { causes.forEachIndexed { rank, c -> c.partIds.forEach { putIfAbsent(it, rank) } } }
        }
    }

    fun resolve(rawCode: String, inf: String? = null): Resolution {
        val code = rawCode.trim().uppercase()
        val entry = codes[code]
        if (entry != null) {
            val options = entry.inf.mapValues { it.value.text }
            val infEntry = inf?.let { entry.inf[it] }
            return if (infEntry != null) {
                Resolution(code, Match.INF, causes(infEntry.parts), infEntry.notModelled,
                    infEntry.note ?: entry.note, options, inf, null)
            } else {
                Resolution(code, Match.CODE, causes(entry.parts), entry.notModelled, entry.note, options, null, null)
            }
        }
        // the fallbacks are sorted longest prefix first
        val fallback = fallbacks.firstOrNull { code.startsWith(it.prefix) }
            ?: return Resolution(code, Match.NONE, emptyList(), emptyList(), null, emptyMap(), null, null)
        return Resolution(code, Match.PREFIX, causes(fallback.parts), emptyList(), null, emptyMap(), null, fallback.prefix)
    }

    fun hasEntry(code: String): Boolean = code.trim().uppercase() in codes

    /** Every code with its own entry. */
    val codesWithEntries: Set<String> get() = codes.keys

    private fun causes(refs: List<PartRef>): List<Cause> {
        val ordered = LinkedHashMap<String, MutableList<PartRef>>()
        for (ref in refs) ordered.getOrPut(ref.group ?: ref.partId) { mutableListOf() }.add(ref)
        return ordered.values
            .map { members ->
                Cause(members.map { it.partId }, members.sumOf { it.weight }, members.first().why, members.first().group)
            }
            .sortedByDescending { it.weight }  // stable: keeps the file's order for equal weights
    }

    @Serializable
    private data class ManifestFile(@SerialName("format_version") val formatVersion: Int, val parts: List<Part>)

    @Serializable
    private data class MapFile(
        @SerialName("format_version") val formatVersion: Int,
        val codes: Map<String, CodeEntry>,
        val fallbacks: List<Fallback>,
    )

    companion object {
        const val MODEL_ASSET = "models/aqua_xray.glb"
        const val MANIFEST_ASSET = "models/parts_manifest.json"
        const val MAP_ASSET = "models/dtc_map.json"
        private const val FORMAT_VERSION = 1

        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(manifestText: String, mapText: String): XrayMap {
            val manifest = json.decodeFromString<ManifestFile>(manifestText)
            val map = json.decodeFromString<MapFile>(mapText)
            require(manifest.formatVersion == FORMAT_VERSION) { "parts manifest format ${manifest.formatVersion}" }
            require(map.formatVersion == FORMAT_VERSION) { "dtc map format ${map.formatVersion}" }
            return XrayMap(
                parts = manifest.parts.associateBy { it.id },
                codes = map.codes,
                fallbacks = map.fallbacks.sortedByDescending { it.prefix.length },
            )
        }
    }
}
