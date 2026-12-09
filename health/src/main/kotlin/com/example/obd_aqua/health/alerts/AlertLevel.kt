package com.example.obd_aqua.health.alerts

/** Alert severity, lowest first. Warning and Critical post a notification; Critical also plays a sound while driving. */
enum class AlertLevel {
    INFO,
    WATCH,
    WARNING,
    CRITICAL;

    val notifies: Boolean get() = this >= WARNING
}
