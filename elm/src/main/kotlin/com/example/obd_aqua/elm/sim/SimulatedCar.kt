package com.example.obd_aqua.elm.sim

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A made-up hybrid for the demo adapter. **Nothing here comes from the real car**: the values are
 * shaped like a small Toyota hybrid (engine stops at low speed, warms up from cold, SOC drifts) so
 * the app can be exercised without a car. Never use it to confirm a decode.
 *
 * It drives a 4-minute loop: stop, town speed, stop, faster road, stop. State such as coolant
 * temperature and SOC is integrated in 100 ms steps from the clock.
 */
class SimulatedCar(private val clock: () -> Long = System::currentTimeMillis) {

    /** Engine ECU and hybrid ECU, as on the Aqua. */
    val ecus = listOf("7E8", "7EA")

    var ignitionOn = true

    /**
     * Codes held by the engine ECU. The demo starts with a pending cylinder 3 misfire and a few
     * misfires counted on cylinder 3, so the Health screen has something to show. Invented, like the rest.
     */
    val storedCodes = mutableListOf<String>()
    val pendingCodes = mutableListOf("P0303")
    val permanentCodes = mutableListOf<String>()

    private var freezeFrame: Pair<String, Snapshot>? = null
    private var monitorsReset = false
    private var engineOnSinceClearS = 0.0
    private val misfireCurrent = IntArray(4)
    private val misfireEwma = intArrayOf(0, 0, 2, 0)
    private var misfireClock = 0.0

    /** Stores [code] with the MIL on and captures a freeze frame if none is held. */
    @Synchronized
    fun storeCode(code: String) {
        if (code !in storedCodes) storedCodes += code
        if (freezeFrame == null) freezeFrame = code to snapshotUnlocked()
    }

    data class Snapshot(
        val speedKmh: Double,
        val rpm: Double,
        val engineOn: Boolean,
        val loadPct: Double,
        val coolantC: Double,
        val stftPct: Double,
        val ltftPct: Double,
        val timingDeg: Double,
        val intakeC: Double,
        val mafGs: Double,
        val throttlePct: Double,
        val catalystC: Double,
        val moduleV: Double,
        val socPct: Double,
        val runtimeS: Int,
    )

    private val startMs = clock()
    private var lastStepMs = startMs
    private var t = 0.0
    private var speed = 0.0
    private var accel = 0.0
    private var engineOn = false
    private var engineChangedAt = -100.0
    private var rpm = 0.0
    private var load = 0.0
    private var coolant = 28.0
    private var catalyst = 90.0
    private var soc = 58.0

    @Synchronized
    fun snapshot(): Snapshot = snapshotUnlocked()

    private fun snapshotUnlocked(): Snapshot {
        advance()
        val n = noise(1.0)
        return Snapshot(
            speedKmh = speed,
            rpm = rpm,
            engineOn = engineOn,
            loadPct = load,
            coolantC = coolant,
            stftPct = if (engineOn) 3.0 * n else 0.0,
            ltftPct = 2.3,
            timingDeg = if (engineOn) 8.0 + load * 0.12 + 2.0 * noise(2.0) else 0.0,
            intakeC = 31.0 + 0.5 * noise(3.0),
            mafGs = if (engineOn) rpm * load * 0.00022 else 0.0,
            throttlePct = if (engineOn) 9.0 + load * 0.45 else 0.0,
            catalystC = catalyst,
            moduleV = 14.15 + 0.08 * noise(4.0),
            socPct = soc,
            runtimeS = ((clock() - startMs) / 1000).toInt(),
        )
    }

    /**
     * The positive (or negative) reply payload [ecu] gives to [request], or null for no answer.
     * [physical] is true when the request was addressed to this ECU (not the 7DF broadcast).
     */
    @Synchronized
    fun respond(ecu: String, request: ByteArray, physical: Boolean): ByteArray? {
        if (request.isEmpty()) return null
        val service = request[0].toInt() and 0xFF
        val args = request.drop(1).map { it.toInt() and 0xFF }
        val engine = ecu == "7E8"
        return when (service) {
            0x01 -> mode01(ecu, args)
            0x02 -> if (engine) mode02(args) else null
            0x03 -> codes(service, if (engine) storedCodes else emptyList())
            0x07 -> codes(service, if (engine) pendingCodes else emptyList())
            0x0A -> codes(service, if (engine) permanentCodes else emptyList())
            0x04 -> {
                if (engine) clear()
                bytes(0x44)
            }
            0x06 -> if (engine) mode06(args.firstOrNull()) else null
            0x09 -> mode09(ecu, args.firstOrNull())
            else -> if (physical) bytes(0x7F, service, 0x11) else null
        }
    }

    private fun codes(service: Int, list: List<String>): ByteArray {
        val out = mutableListOf(service + 0x40, list.size)
        list.forEach { code -> encode(code).let { (a, b) -> out += a; out += b } }
        return out.map { it.toByte() }.toByteArray()
    }

    /** Service 04: codes, freeze frame and test results go; permanent codes stay; monitors restart. */
    private fun clear() {
        storedCodes.clear()
        pendingCodes.clear()
        freezeFrame = null
        monitorsReset = true
        engineOnSinceClearS = 0.0
        misfireCurrent.fill(0)
        misfireEwma.fill(0)
    }

    private fun mode02(args: List<Int>): ByteArray? {
        val pid = args.getOrNull(0) ?: return null
        if (args.getOrNull(1) != 0) return null // frame 0 only
        val frame = freezeFrame
        val data: List<Int>? = when {
            pid == 0x02 -> frame?.first?.let { encode(it).toList() } ?: listOf(0, 0)
            frame == null -> null
            pid % 0x20 == 0 -> bitmap(FREEZE_PIDS, pid)
            pid in FREEZE_PIDS -> pidData("7E8", pid, frame.second)
            else -> null
        }
        return data?.let { (listOf(0x42, pid, 0x00) + it).map { b -> b.toByte() }.toByteArray() }
    }

    private fun mode06(mid: Int?): ByteArray? {
        if (mid == null) return null
        if (mid % 0x20 == 0) return bitmap(MODE06_MIDS, mid)?.let { (listOf(0x46, mid) + it).map { b -> b.toByte() }.toByteArray() }
        if (mid !in MODE06_MIDS) return null
        val (ewma, current) = if (mid == 0xA1) misfireEwma.sum() to misfireCurrent.sum()
        else misfireEwma[mid - 0xA2] to misfireCurrent[mid - 0xA2]
        val out = mutableListOf(0x46)
        for ((tid, value) in listOf(0x0B to ewma, 0x0C to current)) {
            out += listOf(mid, tid, 0x24, value shr 8, value and 0xFF, 0x00, 0x00, 0xFF, 0xFF)
        }
        return out.map { it.toByte() }.toByteArray()
    }

    private fun encode(code: String): Pair<Int, Int> {
        val a = ("PCBU".indexOf(code[0]) shl 6) or (code[1].digitToInt() shl 4) or code[2].digitToInt(16)
        return a to ((code[3].digitToInt(16) shl 4) or code[4].digitToInt(16))
    }

    private fun mode01(ecu: String, pids: List<Int>): ByteArray? {
        if (pids.isEmpty()) return null
        val supported = SUPPORTED[ecu] ?: return null
        val s = snapshot()
        val out = mutableListOf(0x41)
        for (pid in pids) {
            val data = if (pid % 0x20 == 0) bitmap(supported, pid) else if (pid in supported) pidData(ecu, pid, s) else null
            if (data != null) {
                out += pid
                out += data
            }
        }
        return if (out.size > 1) out.map { it.toByte() }.toByteArray() else null
    }

    private fun pidData(ecu: String, pid: Int, s: Snapshot): List<Int>? = when (pid) {
        0x01 -> if (ecu == "7E8") {
            // MIL with stored codes; evaporative system incomplete (it needs a long soak), or all after a clear.
            val a = (if (storedCodes.isNotEmpty()) 0x80 else 0) or storedCodes.size
            if (monitorsReset) listOf(a, 0x77, 0x65, 0x65) else listOf(a, 0x07, 0x65, 0x04)
        } else {
            listOf(0x00, 0x00, 0x00, 0x00)
        }
        0x04 -> listOf(pct(s.loadPct))
        0x05 -> listOf(byte(s.coolantC + 40))
        0x06 -> listOf(byte(128 + s.stftPct * 128 / 100))
        0x07 -> listOf(byte(128 + s.ltftPct * 128 / 100))
        0x0C -> word(s.rpm * 4)
        0x0D -> listOf(byte(s.speedKmh))
        0x0E -> listOf(byte((s.timingDeg + 64) * 2))
        0x0F -> listOf(byte(s.intakeC + 40))
        0x10 -> word(s.mafGs * 100)
        0x11 -> listOf(pct(s.throttlePct))
        0x1C -> listOf(0x0B)
        0x1F -> word(s.runtimeS.toDouble())
        0x21 -> word(0.0)
        0x33 -> listOf(101)
        0x3C -> word((s.catalystC + 40) * 10)
        0x42 -> word(s.moduleV * 1000)
        0x46 -> listOf(byte(24.0 + 40))
        0x5B -> listOf(pct(s.socPct))
        else -> null
    }

    private fun mode09(ecu: String, pid: Int?): ByteArray? {
        if (ecu != "7E8") return null
        return when (pid) {
            0x00 -> bytes(0x49, 0x00, 0x40, 0x00, 0x00, 0x00) // only 0902 supported
            0x02 -> (listOf(0x49, 0x02, 0x01) + VIN.map { it.code }).map { it.toByte() }.toByteArray()
            else -> null
        }
    }

    /** Supported-PID bitmap for `01 base`; ranges past the last supported PID are not answered. */
    private fun bitmap(supported: Set<Int>, base: Int): List<Int>? {
        if (base != 0 && supported.none { it > base }) return null
        var bits = 0L
        for (i in 1..0x20) {
            val pid = base + i
            val on = if (i == 0x20) supported.any { it > pid } else pid in supported
            if (on) bits = bits or (1L shl (32 - i))
        }
        return listOf((bits shr 24).toInt() and 0xFF, (bits shr 16).toInt() and 0xFF, (bits shr 8).toInt() and 0xFF, bits.toInt() and 0xFF)
    }

    private fun advance() {
        val now = clock()
        if (now - lastStepMs > 600_000) lastStepMs = now - 600_000
        while (lastStepMs + STEP_MS <= now) {
            lastStepMs += STEP_MS
            step(STEP_MS / 1000.0)
        }
    }

    private fun step(dt: Double) {
        t += dt
        val previous = speed
        speed = if (ignitionOn) profile(t % CYCLE_S) else 0.0
        accel = (speed - previous) / dt
        val wantOn = ignitionOn && (coolant < 45 || speed > 45 || (accel > 2.5 && speed > 12) || soc < 46)
        if (wantOn != engineOn && t - engineChangedAt > 8) {
            engineOn = wantOn
            engineChangedAt = t
        }
        if (engineOn) {
            val target = if (speed < 1) 1150.0 else 1000.0 + speed * 18 + max(accel, 0.0) * 90
            rpm += (target + 25 * noise(5.0) - rpm) * 0.3
            load = (18 + max(accel, 0.0) * 6 + speed * 0.25 + 2 * noise(6.0)).coerceIn(12.0, 92.0)
            coolant += (90 - coolant) * 0.025 * dt
            engineOnSinceClearS += dt
            if (monitorsReset && engineOnSinceClearS > 120) monitorsReset = false
            // An occasional cylinder 3 misfire, to give the demo Mode 06 counters something to count.
            misfireClock += dt
            if (misfireClock >= 35) {
                misfireClock = 0.0
                misfireCurrent[2]++
            }
            catalyst += (640 - catalyst) * 0.03 * dt
            soc += 0.03 * dt
        } else {
            rpm = 0.0
            load = 0.0
            coolant -= (coolant - 25) * 0.001 * dt
            catalyst -= (catalyst - 100) * 0.008 * dt
            soc -= speed * 0.0004 * dt
        }
        if (accel < 0) soc += -accel * 0.01 * dt
        soc = soc.coerceIn(40.0, 80.0)
    }

    /** Speed in km/h at [x] seconds into the loop. */
    private fun profile(x: Double): Double = when {
        x < 15 -> 0.0
        x < 40 -> 50 * (x - 15) / 25
        x < 110 -> 50 + 6 * sin(3 * PI * (x - 40) / 70)
        x < 135 -> 50 * (135 - x) / 25
        x < 155 -> 0.0
        x < 185 -> 85 * (x - 155) / 30
        x < 215 -> 85 + 3 * sin(2 * PI * (x - 185) / 30)
        else -> 85 * (CYCLE_S - x) / 25
    }

    private fun noise(k: Double) = 0.6 * sin(t * 1.3 + k) + 0.4 * sin(t * 3.7 + k * 1.9)

    private fun byte(v: Double) = v.roundToInt().coerceIn(0, 255)
    private fun pct(v: Double) = byte(v * 255 / 100)
    private fun word(v: Double): List<Int> {
        val w = min(max(v.roundToInt(), 0), 0xFFFF)
        return listOf(w shr 8, w and 0xFF)
    }

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    companion object {
        const val VIN = "SIMULATED00000001"
        private const val STEP_MS = 100L
        private val FREEZE_PIDS = setOf(0x02, 0x04, 0x05, 0x06, 0x07, 0x0C, 0x0D, 0x0E, 0x0F, 0x11)
        private val MODE06_MIDS = setOf(0xA1, 0xA2, 0xA3, 0xA4, 0xA5)
        private const val CYCLE_S = 240.0

        private val SUPPORTED: Map<String, Set<Int>> = mapOf(
            "7E8" to setOf(0x01, 0x04, 0x05, 0x06, 0x07, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x1C, 0x1F, 0x21, 0x33, 0x3C, 0x42, 0x46),
            "7EA" to setOf(0x01, 0x1C, 0x5B),
        )
    }
}
