package com.example.obd_aqua.health.hv

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Per-block internal resistance, relative to the pack, from one drive.
 *
 * Every block carries the same current, so a block with more internal resistance sags further below
 * the others while the battery discharges and rises further above them while it charges. Each block's
 * offset from the pack average (its voltage minus the mean of the 10) is fitted against the current:
 * offset = restOffset − r × current. `r` is the block's resistance above (+) or below (−) the pack's
 * average block, in mΩ; `restOffset` is its voltage difference at 0 A (state of charge imbalance).
 *
 * A block reading is paired with the current read nearest to it, within [maxPairMs] (they come from
 * two requests, `2181` and `2198`). The fit needs both charging and discharging, so a drive with too
 * little current change gives no result.
 */
class BlockResistance(private val maxPairMs: Long = MAX_PAIR_MS) {

    data class Result(
        /** Per block 1–10: resistance above the pack average, mΩ. */
        val resistanceMOhm: List<Double>,
        /** Per block 1–10: voltage difference from the pack average at 0 A, mV. */
        val restOffsetMv: List<Double>,
        val pairs: Int,
        /** Median spread (highest − lowest block) with |current| below [REST_A], V; null if never at rest. */
        val spreadRestV: Double?,
    )

    private var n = 0
    private var sx = 0.0
    private var sxx = 0.0
    private var minI = Double.POSITIVE_INFINITY
    private var maxI = Double.NEGATIVE_INFINITY
    private val sy = DoubleArray(BLOCKS)
    private val sxy = DoubleArray(BLOCKS)
    private val restSpreads = ArrayList<Double>()

    private var setTime = -1L
    private val set = arrayOfNulls<Double>(BLOCKS)
    /** A complete block set still waiting for a current reading. */
    private var pending: Pair<Long, DoubleArray>? = null
    private var lastCurrent: Pair<Long, Double>? = null

    fun add(timeMs: Long, signalId: String, value: Double) {
        when {
            signalId == CURRENT -> onCurrent(timeMs, value)
            signalId.startsWith(BLOCK_PREFIX) -> {
                val i = signalId.removePrefix(BLOCK_PREFIX).toIntOrNull()?.minus(1) ?: return
                if (i !in 0 until BLOCKS) return
                // The 10 blocks of one reply share its timestamp.
                if (timeMs != setTime) {
                    set.fill(null)
                    setTime = timeMs
                }
                set[i] = value
                if (set.all { it != null }) onBlocks(timeMs, DoubleArray(BLOCKS) { set[it]!! })
            }
        }
    }

    private fun onBlocks(t: Long, blocks: DoubleArray) {
        val c = lastCurrent
        if (c != null && abs(t - c.first) <= maxPairMs) {
            // A current read after this set could be nearer: wait for it unless this one is already close.
            if (abs(t - c.first) <= maxPairMs / 2) pair(blocks, c.second) else pending = t to blocks
        } else {
            pending = t to blocks
        }
    }

    private fun onCurrent(t: Long, amps: Double) {
        val p = pending
        if (p != null && abs(p.first - t) <= maxPairMs) {
            val prev = lastCurrent
            val useNew = prev == null || abs(p.first - t) <= abs(p.first - prev.first) || abs(p.first - prev.first) > maxPairMs
            pair(p.second, if (useNew) amps else prev!!.second)
            pending = null
        } else if (p != null && t - p.first > maxPairMs) {
            // This current is too late; the one before it may still be close enough.
            lastCurrent?.let { (pt, pa) -> if (abs(p.first - pt) <= maxPairMs) pair(p.second, pa) }
            pending = null
        }
        lastCurrent = t to amps
    }

    private fun pair(blocks: DoubleArray, amps: Double) {
        val mean = blocks.average()
        n++
        sx += amps
        sxx += amps * amps
        minI = minOf(minI, amps)
        maxI = maxOf(maxI, amps)
        for (k in 0 until BLOCKS) {
            val y = blocks[k] - mean
            sy[k] += y
            sxy[k] += amps * y
        }
        if (abs(amps) < REST_A) restSpreads += blocks.max() - blocks.min()
    }

    /** Null until the drive had [MIN_PAIRS] pairs with both charging and discharging. */
    fun result(): Result? {
        if (n < MIN_PAIRS || minI > -MIN_SWING_A || maxI < MIN_SWING_A) return null
        val mx = sx / n
        val varX = sxx / n - mx * mx
        if (sqrt(varX.coerceAtLeast(0.0)) < MIN_CURRENT_SD_A) return null
        val r = DoubleArray(BLOCKS)
        val rest = DoubleArray(BLOCKS)
        for (k in 0 until BLOCKS) {
            val my = sy[k] / n
            val slope = (sxy[k] / n - mx * my) / varX
            r[k] = -slope * 1000
            rest[k] = (my - slope * mx) * 1000
        }
        val spread = restSpreads.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
        return Result(r.toList(), rest.toList(), n, spread)
    }

    companion object {
        const val BLOCKS = 10
        const val BLOCK_PREFIX = "hv_block_v_"
        const val CURRENT = "hv_current"
        const val MAX_PAIR_MS = 800L
        const val MIN_PAIRS = 30
        /** The drive must both charge and discharge by at least this much. */
        const val MIN_SWING_A = 10.0
        const val MIN_CURRENT_SD_A = 8.0
        const val REST_A = 5.0
    }
}
