package com.example.obd_aqua.obd.dtc

/** Where a trouble code was read from: service 03, 07 or 0A. */
enum class DtcType(val service: Int) {
    STORED(0x03),
    PENDING(0x07),
    PERMANENT(0x0A),
}
