package com.example.obd_aqua.health.trend

import com.example.obd_aqua.health.HealthSettings
import com.example.obd_aqua.health.alerts.Rules
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrendsTest {
    private val s = HealthSettings()
    private val history = listOf(1.0, 1.5, 0.8, 1.2, 1.1, 0.9).map { mapOf(Trends.LTFT_WARM to it) }

    @Test
    fun `a trip far from its own history raises a watch`() {
        val alerts = Trends.check(mapOf(Trends.LTFT_WARM to 6.0), history, s, 0)
        assertEquals(Rules.TREND, alerts.single().ruleId)
        assertTrue("over the last 6 trips" in alerts.single().message, alerts.single().message)
    }

    @Test
    fun `a normal trip, or too little history, is quiet`() {
        assertTrue(Trends.check(mapOf(Trends.LTFT_WARM to 1.6), history, s, 0).isEmpty())
        assertTrue(Trends.check(mapOf(Trends.LTFT_WARM to 6.0), history.take(4), s, 0).isEmpty())
    }
}
