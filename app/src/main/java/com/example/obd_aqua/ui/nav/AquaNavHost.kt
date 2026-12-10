package com.example.obd_aqua.ui.nav

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.obd_aqua.ui.screens.AlertDetailScreen
import com.example.obd_aqua.ui.screens.ConnectScreen
import com.example.obd_aqua.ui.screens.DashboardScreen
import com.example.obd_aqua.ui.screens.DebugScreen
import com.example.obd_aqua.ui.screens.HealthScreen
import com.example.obd_aqua.ui.screens.HybridScreen
import com.example.obd_aqua.ui.screens.SettingsScreen
import com.example.obd_aqua.ui.screens.TripDetailScreen
import com.example.obd_aqua.ui.screens.TripsScreen
import com.example.obd_aqua.ui.screens.XrayScreen
import com.example.obd_aqua.session.ConnectionManager
import com.example.obd_aqua.ui.theme.AlertColors
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AquaNavHost(
    openAlert: Long? = null,
    onAlertOpened: () -> Unit = {},
    viewModel: NavViewModel = hiltViewModel(),
) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val current = backStackEntry?.destination
    val all = BottomDestinations + TopBarDestinations
    val currentDestination = all.firstOrNull { d -> current?.hasRoute(d.route::class) == true }
    val onBottomTab = currentDestination in BottomDestinations
    val onTrip = current?.hasRoute(TripRoute::class) == true
    val onAlert = current?.hasRoute(AlertRoute::class) == true
    LaunchedEffect(openAlert) {
        if (openAlert != null) {
            navController.navigate(AlertRoute(openAlert)) { launchSingleTop = true }
            onAlertOpened()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (onTrip) "Trip" else if (onAlert) "Alert" else currentDestination?.label ?: "Aqua OBD") },
                navigationIcon = {
                    if (!onBottomTab && (currentDestination != null || onTrip || onAlert)) {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    if (onBottomTab) {
                        TopBarDestinations.forEach { d ->
                            IconButton(onClick = { navController.navigate(d.route) { launchSingleTop = true } }) {
                                if (d.route == ConnectRoute) {
                                    ConnectionIcon(status.phase)
                                } else {
                                    Icon(d.icon, contentDescription = d.label)
                                }
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (onBottomTab) {
                NavigationBar {
                    BottomDestinations.forEach { d ->
                        NavigationBarItem(
                            selected = currentDestination == d,
                            onClick = {
                                navController.navigate(d.route) {
                                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(d.icon, contentDescription = null) },
                            label = { Text(d.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(navController, startDestination = DashboardRoute, modifier = Modifier.padding(padding)) {
            composable<DashboardRoute> {
                DashboardScreen(onOpenConnect = { navController.navigate(ConnectRoute) { launchSingleTop = true } })
            }
            composable<HybridRoute> { HybridScreen() }
            composable<HealthRoute> {
                HealthScreen(
                    onShowOnCar = { code -> navController.navigate(XrayRoute(code)) },
                    onOpenAlert = { navController.navigate(AlertRoute(it)) },
                )
            }
            composable<TripsRoute> { TripsScreen(onOpenTrip = { navController.navigate(TripRoute(it)) }) }
            composable<TripRoute> { TripDetailScreen(onDeleted = { navController.popBackStack() }) }
            composable<AlertRoute> { AlertDetailScreen() }
            composable<ConnectRoute> { ConnectScreen() }
            composable<DebugRoute> { DebugScreen() }
            composable<SettingsRoute> { SettingsScreen() }
            composable<XrayRoute> { XrayScreen() }
        }
    }
}

@HiltViewModel
class NavViewModel @Inject constructor(manager: ConnectionManager) : ViewModel() {
    val status = manager.status
}

/** The Connect action's icon shows the connection state; the Connect screen holds Disconnect. */
@Composable
private fun ConnectionIcon(phase: ConnectionManager.Phase) {
    when (phase) {
        ConnectionManager.Phase.CONNECTED ->
            Icon(Icons.Filled.BluetoothConnected, contentDescription = "Connected: open Connect to disconnect", tint = AlertColors.ok)
        ConnectionManager.Phase.CONNECTING, ConnectionManager.Phase.WAITING_TO_RETRY ->
            Icon(Icons.Filled.BluetoothSearching, contentDescription = "Connecting: open Connect", tint = AlertColors.watch)
        ConnectionManager.Phase.IDLE -> Icon(Icons.Filled.Bluetooth, contentDescription = "Connect")
    }
}
