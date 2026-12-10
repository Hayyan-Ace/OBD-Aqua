package com.example.obd_aqua.elm

/**
 * The read-only rule: decides whether a command may be sent to the adapter at all.
 *
 * Every path that writes to the adapter (session, poll scheduler, debug console) goes through
 * [check]. AT commands talk to the adapter itself and are allowed. OBD requests are allowed
 * only for read services. Service 04 (clear codes) needs an explicit, confirmed user action.
 * Everything else is rejected.
 */
object ServicePolicy {

    val READ_SERVICES: Set<Int> = setOf(0x01, 0x02, 0x03, 0x06, 0x07, 0x09, 0x0A, 0x21, 0x22)

    const val CLEAR_CODES_SERVICE: Int = 0x04

    fun check(command: String, clearCodesConfirmed: Boolean = false): PolicyDecision {
        val compact = command.filterNot { it.isWhitespace() }.uppercase()
        if (compact.isEmpty()) return PolicyDecision.Rejected("Empty command")
        if (compact.startsWith("AT")) return PolicyDecision.Allowed

        // An odd last digit is an ELM327 response count (`01042`), not part of the request.
        val withCount = compact.length % 2 != 0 && compact.length >= 3 && compact.last() != '0'
        if ((compact.length % 2 != 0 && !withCount) || !compact.all { it in HEX_DIGITS }) {
            return PolicyDecision.Rejected("Not an AT command or a hex OBD request: $command")
        }
        val service = compact.substring(0, 2).toInt(16)
        return when {
            service in READ_SERVICES -> PolicyDecision.Allowed
            service == CLEAR_CODES_SERVICE && compact.length == 2 && clearCodesConfirmed -> PolicyDecision.Allowed
            service == CLEAR_CODES_SERVICE ->
                PolicyDecision.Rejected("Service 04 (clear codes) needs a confirmed user action")
            else -> PolicyDecision.Rejected("Service %02X is not on the read-only allowlist".format(service))
        }
    }

    private const val HEX_DIGITS = "0123456789ABCDEF"
}

sealed interface PolicyDecision {
    data object Allowed : PolicyDecision
    data class Rejected(val reason: String) : PolicyDecision
}
