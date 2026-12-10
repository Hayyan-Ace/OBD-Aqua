package com.example.obd_aqua.health.reference

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Published or commonly reported values for this engine and hybrid system, with where each came
 * from. Shown next to the learned baselines, and the source of some rule defaults. Data, not code:
 * `health/reference.json`.
 */
class ReferenceRanges(val ranges: List<Range>) {

    @Serializable
    data class Range(
        val id: String,
        val signalId: String,
        val name: String,
        val low: Double,
        val high: Double,
        val unit: String,
        val condition: String,
        val confidence: Confidence,
        val source: String,
        val url: String? = null,
    )

    @Serializable
    enum class Confidence {
        /** A Toyota repair manual for this engine. */
        toyota_manual,
        /** A Toyota manual for another engine or model, or a test condition rather than a spec. */
        toyota_other,
        /** Owner reports and rules of thumb. */
        forum,
        none;

        val label: String get() = when (this) {
            toyota_manual -> "Toyota manual"
            toyota_other -> "Toyota (other engine or test condition)"
            forum -> "Owner reports"
            none -> "No published value"
        }
    }

    operator fun get(id: String): Range? = ranges.firstOrNull { it.id == id }

    fun forSignal(signalId: String): List<Range> = ranges.filter { it.signalId == signalId }

    @Serializable
    private data class File(val version: Int, val note: String? = null, val ranges: List<Range>)

    companion object {
        const val RESOURCE = "/health/reference.json"

        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String) = ReferenceRanges(json.decodeFromString<File>(text).ranges)

        fun fromResources(): ReferenceRanges {
            val stream = ReferenceRanges::class.java.getResourceAsStream(RESOURCE) ?: error("Missing $RESOURCE")
            return fromJson(stream.bufferedReader().use { it.readText() })
        }
    }
}
