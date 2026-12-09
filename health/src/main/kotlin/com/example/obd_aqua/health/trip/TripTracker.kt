package com.example.obd_aqua.health.trip

/**
 * Trip boundaries: a trip starts with the first data and ends after [endAfterMs] without data.
 * Time comes from the readings (and [check]'s argument), so replays use the recording's clock.
 */
class TripTracker(private val endAfterMs: Long = END_AFTER_MS) {

    sealed interface Event {
        data class Started(val startMs: Long) : Event
        data class Ended(val startMs: Long, val endMs: Long) : Event
    }

    var startMs: Long? = null
        private set
    var lastDataMs: Long? = null
        private set

    val isOpen: Boolean get() = startMs != null

    /** Call with each reading's time. Returns [Event.Started] when this data opens a trip. */
    fun onData(timeMs: Long): Event.Started? {
        val opened = if (startMs == null) {
            startMs = timeMs
            Event.Started(timeMs)
        } else null
        lastDataMs = maxOf(lastDataMs ?: timeMs, timeMs)
        return opened
    }

    /** Ends the open trip when nothing has arrived for [endAfterMs] before [nowMs]. Its end is the last data. */
    fun check(nowMs: Long): Event.Ended? {
        val last = lastDataMs ?: return null
        return if (nowMs - last >= endAfterMs) endNow() else null
    }

    /** Ends the open trip at its last data, whatever the time (e.g. a replay finished). */
    fun endNow(): Event.Ended? {
        val start = startMs ?: return null
        val end = lastDataMs ?: start
        startMs = null
        lastDataMs = null
        return Event.Ended(start, end)
    }

    companion object {
        const val END_AFTER_MS = 120_000L
    }
}
