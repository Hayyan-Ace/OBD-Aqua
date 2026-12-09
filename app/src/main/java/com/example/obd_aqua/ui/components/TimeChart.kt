package com.example.obd_aqua.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * One signal over a trip, already thinned to at most a few points per pixel ([ChartSeries.of]).
 * [t0]..[t1] is the shared time axis; [shaded] spans are drawn behind the line (engine stopped).
 * Tapping or dragging sideways moves the shared cursor ([onCursor]); vertical scrolling still works.
 */
@Composable
fun TimeChart(
    series: ChartSeries,
    t0: Long,
    t1: Long,
    shaded: List<LongRange>,
    cursor: Long?,
    onCursor: (Long) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 96.dp,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val shade = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val cursorColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
    val span = (t1 - t0).coerceAtLeast(1)
    fun timeAt(x: Float, width: Float) = t0 + (x / width * span).toLong().coerceIn(0, span)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(t0, t1) { detectTapGestures { onCursor(timeAt(it.x, size.width.toFloat())) } }
            .pointerInput(t0, t1) {
                detectHorizontalDragGestures { change, _ -> onCursor(timeAt(change.position.x, size.width.toFloat())) }
            },
    ) {
        val w = size.width
        val h = size.height
        fun x(t: Long) = (t - t0).toFloat() / span * w
        for (r in shaded) {
            val a = x(r.first).coerceIn(0f, w)
            val b = x(r.last).coerceIn(0f, w)
            if (b > a) drawRect(shade, Offset(a, 0f), Size(b - a, h))
        }
        drawLine(grid, Offset(0f, h), Offset(w, h), strokeWidth = 1f)
        drawLine(grid, Offset(0f, 0f), Offset(w, 0f), strokeWidth = 1f)
        val lo = series.min
        val hi = if (series.max > series.min) series.max else series.min + 1f
        fun y(v: Float) = h - 2f - (v - lo) / (hi - lo) * (h - 4f)
        val path = Path()
        var started = false
        var lastT = Long.MIN_VALUE
        for (i in series.times.indices) {
            val t = series.times[i]
            val px = x(t)
            val py = y(series.values[i])
            // Break the line across dropouts.
            if (!started || t - lastT > series.gapMs) path.moveTo(px, py) else path.lineTo(px, py)
            started = true
            lastT = t
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))
        cursor?.let { c ->
            val cx = x(c)
            drawLine(cursorColor, Offset(cx, 0f), Offset(cx, h), strokeWidth = 1.5f)
        }
    }
}

/** A signal's points for [TimeChart], with its range and mean. */
class ChartSeries(
    val times: LongArray,
    val values: FloatArray,
    val min: Float,
    val max: Float,
    val mean: Double,
    /** Points further apart than this are a dropout: the line breaks there. */
    val gapMs: Long = GAP_MS,
) {

    /** The value at [t]: the last point at or before it, if not older than [gapMs]. */
    fun valueAt(t: Long): Float? {
        var lo = 0
        var hi = times.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (times[mid] <= t) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        if (found < 0 || t - times[found] > gapMs) return null
        return values[found]
    }

    companion object {
        const val GAP_MS = 5_000L

        /** Thins [times]/[values] (time order) to the min and max of each of [buckets] time slices. */
        fun of(times: LongArray, values: DoubleArray, t0: Long, t1: Long, buckets: Int = 500): ChartSeries {
            if (times.isEmpty()) return ChartSeries(LongArray(0), FloatArray(0), 0f, 1f, 0.0)
            val span = (t1 - t0).coerceAtLeast(1)
            val outT = ArrayList<Long>(buckets * 2)
            val outV = ArrayList<Float>(buckets * 2)
            var i = 0
            while (i < times.size) {
                val b = ((times[i] - t0) * buckets / span).coerceIn(0, buckets.toLong())
                var minI = i
                var maxI = i
                var j = i
                while (j < times.size && ((times[j] - t0) * buckets / span).coerceIn(0, buckets.toLong()) == b) {
                    if (values[j] < values[minI]) minI = j
                    if (values[j] > values[maxI]) maxI = j
                    j++
                }
                for (k in listOf(minI, maxI).distinct().sorted()) {
                    outT += times[k]
                    outV += values[k].toFloat()
                }
                i = j
            }
            return ChartSeries(
                outT.toLongArray(), outV.toFloatArray(),
                values.min().toFloat(), values.max().toFloat(), values.average(),
                gapMs = maxOf(GAP_MS, span * 5 / (buckets * 2)),
            )
        }
    }
}
