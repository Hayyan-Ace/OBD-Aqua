package com.example.obd_aqua.health.trip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TripTest {

    @Test
    fun `a trip starts with the first data and ends two minutes after the last`() {
        val t = TripTracker()
        assertEquals(TripTracker.Event.Started(1_000), t.onData(1_000))
        assertNull(t.onData(5_000))
        assertNull(t.check(5_000 + 119_999))
        assertEquals(TripTracker.Event.Ended(1_000, 5_000), t.check(5_000 + 120_000))
        assertNull(t.check(999_999))
        assertEquals(TripTracker.Event.Started(500_000), t.onData(500_000))
        assertEquals(TripTracker.Event.Ended(500_000, 500_000), t.endNow())
        assertNull(t.endNow())
    }

    @Test
    fun `distance integrates speed and skips dropouts`() {
        val s = TripStats()
        // 36 km/h for 10 s = 100 m, sampled every second.
        for (i in 0..10) s.add(i * 1_000L, "speed", 36.0)
        // A 60 s dropout adds nothing.
        s.add(70_000, "speed", 36.0)
        assertEquals(0.1, s.summary().distanceKm, 1e-9)
        assertEquals(36.0, s.summary().maxSpeedKmh)
        assertNull(s.summary().evShare, "engine state unknown without RPM")
    }

    @Test
    fun `EV share is the distance with the engine stopped`() {
        val s = TripStats()
        // 0–100 s engine running at 72 km/h, then 100–200 s engine off at 72 km/h.
        for (i in 0..200) {
            val t = i * 1_000L
            s.add(t, "rpm", if (i < 100) 1_500.0 else 0.0)
            s.add(t, "speed", 72.0)
        }
        val sum = s.summary()
        assertEquals(4.0, sum.distanceKm, 1e-9)
        // The segment ending at 100 s is counted with the state at its end (stopped).
        assertEquals(0.5, sum.evShare!!, 0.01)
        assertEquals(100.0, sum.engineOnS, 1e-9)
    }

    @Test
    fun `fuel is estimated from MAF while the engine runs`() {
        val s = TripStats()
        // 14.7 g/s of air = 1 g/s of fuel for 745 s = 1 L, over 745 s at 60 km/h (12.4 km).
        for (i in 0..745) {
            val t = i * 1_000L
            s.add(t, "rpm", 1_200.0)
            s.add(t, "speed", 60.0)
            s.add(t, "maf", 14.7)
        }
        val sum = s.summary()
        assertEquals(1.0, sum.fuelL!!, 1e-6)
        assertEquals(1.0 / sum.distanceKm * 100, sum.avgConsumptionLPer100Km!!, 1e-9)
    }

    @Test
    fun `warm fuel trim and idle spread need the right conditions`() {
        val s = TripStats()
        s.add(0, "rpm", 1_000.0)
        s.add(0, "coolant_temp", 40.0)
        s.add(1, "ltft_b1", 10.0) // cold: ignored
        s.add(2, "coolant_temp", 85.0)
        s.add(3, "ltft_b1", 2.0)
        s.add(4, "ltft_b1", 4.0)
        assertEquals(3.0, s.summary().ltftWarmAvg)
        assertNull(s.summary().idleRpmStdDev)
        s.add(5, "speed", 0.0)
        for (i in 0 until 10) s.add(10L + i, "rpm", if (i % 2 == 0) 990.0 else 1_010.0)
        assertEquals(10.54, s.summary().idleRpmStdDev!!, 0.01)
        assertEquals(85.0, s.summary().maxCoolantC)
    }
}
