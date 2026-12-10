package com.example.obd_aqua.health

import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.obd.poll.Reading
import java.io.File

val CATALOG: SignalCatalog = SignalCatalog.fromResources()

fun reading(id: String, value: Double, t: Long, engineRunning: Boolean? = true) = Reading(
    signalId = id, value = value, unit = "", timestampMs = t, ecu = "7E8",
    engineRunning = engineRunning, engineGated = false, inRange = true,
)

/**
 * A steady drive: every second for [seconds] s, the given signals with the engine running.
 * [values] may depend on the second.
 */
fun drive(seconds: Int, startMs: Long = 0, values: (Int) -> Map<String, Double>): List<Reading> =
    (0 until seconds).flatMap { i ->
        val t = startMs + i * 1000L
        values(i).map { (id, v) -> reading(id, v, t, engineRunning = (values(i)["rpm"] ?: 1.0) > 0) }
    }

/** The first car log's decoded values, one ECU per reading (7E8 first, like the poller). */
fun carFixtureReadings(name: String = "car_20261209_221603"): List<Reading> {
    val file = File("../obd/src/test/resources/fixtures/$name.expected.tsv")
    val rows = file.readLines().filter { it.isNotBlank() }.map { it.split('\t') }
        .map { Triple(it[0].toLong(), it[1], it[2]) to it[3].toDouble() }
    val firstEcu = rows.groupBy { it.first.first to it.first.second }.mapValues { (_, v) -> v.minBy { it.first.third } }
    var rpm: Double? = null
    return firstEcu.values.sortedBy { it.first.first }.map { (key, value) ->
        if (key.second == "rpm") rpm = value
        val running = rpm?.let { it > 0 }
        val def = CATALOG[key.second]
        Reading(
            key.second, value, def?.unit.orEmpty(), key.first, key.third, running,
            engineGated = def?.engineRunningOnly == true && running != true, inRange = true,
        )
    }
}
