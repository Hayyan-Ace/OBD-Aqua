package com.example.obd_aqua.ui.nav

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.serialization.Serializable

@Serializable data object DashboardRoute
@Serializable data object HybridRoute
@Serializable data object HealthRoute
@Serializable data object TripsRoute
@Serializable data object ConnectRoute
@Serializable data object DebugRoute
@Serializable data object SettingsRoute
@Serializable data class TripRoute(val id: Long)
/** One alert with its evidence chart. */
@Serializable data class AlertRoute(val id: Long)
/** The 3D x-ray view; [code] highlights the parts that trouble code points to. */
@Serializable data class XrayRoute(val code: String? = null)

/** A screen reachable from the bottom bar or the top bar. */
data class Destination(val route: Any, val label: String, val icon: ImageVector)

val BottomDestinations = listOf(
    Destination(DashboardRoute, "Dashboard", Icons.Filled.Speed),
    Destination(HybridRoute, "Hybrid", Icons.Filled.BatteryChargingFull),
    Destination(HealthRoute, "Health", Icons.Filled.MonitorHeart),
    Destination(TripsRoute, "Trips", Icons.Filled.Route),
)

val TopBarDestinations = listOf(
    Destination(XrayRoute(), "X-ray", Icons.Filled.DirectionsCar),
    Destination(ConnectRoute, "Connect", Icons.Filled.Bluetooth),
    Destination(DebugRoute, "Debug", Icons.Filled.Terminal),
    Destination(SettingsRoute, "Settings", Icons.Filled.Settings),
)
