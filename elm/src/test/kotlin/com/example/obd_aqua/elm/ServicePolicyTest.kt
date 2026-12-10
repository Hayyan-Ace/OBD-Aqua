package com.example.obd_aqua.elm

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.junit.jupiter.api.Test

class ServicePolicyTest {

    @ParameterizedTest
    @ValueSource(strings = ["ATZ", "ati", "AT SH 7E2", "AT@1", "ATCRA7EA"])
    fun `AT commands are allowed`(cmd: String) {
        assertEquals(PolicyDecision.Allowed, ServicePolicy.check(cmd))
    }

    @ParameterizedTest
    @ValueSource(strings = ["0100", "010C", "01 0C", "03", "07", "0A", "0902", "06A2", "2181", "21 98", "22F190", "020200"])
    fun `read services are allowed`(cmd: String) {
        assertEquals(PolicyDecision.Allowed, ServicePolicy.check(cmd))
    }

    @ParameterizedTest
    @ValueSource(strings = ["2E F1 90 00", "3101FF00", "10 03", "27 01", "2F 01", "08", "11 01", "14FFFFFF", "3E00"])
    fun `write, control and session services are rejected`(cmd: String) {
        assertTrue(ServicePolicy.check(cmd) is PolicyDecision.Rejected)
    }

    @Test
    fun `clear codes is rejected without confirmation and allowed with it`() {
        assertTrue(ServicePolicy.check("04") is PolicyDecision.Rejected)
        assertEquals(PolicyDecision.Allowed, ServicePolicy.check("04", clearCodesConfirmed = true))
    }

    @ParameterizedTest
    @ValueSource(strings = ["01042", "01001", "010C1", "0100F"])
    fun `a trailing ELM327 response count is allowed on read services`(cmd: String) {
        assertEquals(PolicyDecision.Allowed, ServicePolicy.check(cmd))
    }

    @Test
    fun `a response count does not open other services`() {
        assertTrue(ServicePolicy.check("041", clearCodesConfirmed = true) is PolicyDecision.Rejected)
        assertTrue(ServicePolicy.check("2E01001") is PolicyDecision.Rejected)
        assertTrue(ServicePolicy.check("01040") is PolicyDecision.Rejected)
    }

    @Test
    fun `clear codes with trailing bytes is rejected even when confirmed`() {
        assertTrue(ServicePolicy.check("0401", clearCodesConfirmed = true) is PolicyDecision.Rejected)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "   ", "010", "STDI", "hello", "01 0G"])
    fun `malformed input is rejected`(cmd: String) {
        assertTrue(ServicePolicy.check(cmd) is PolicyDecision.Rejected)
    }
}
