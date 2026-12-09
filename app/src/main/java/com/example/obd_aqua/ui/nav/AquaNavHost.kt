package com.example.obd_aqua.ui.nav

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.obd_aqua.ui.screens.ConnectScreen
import com.example.obd_aqua.ui.screens.DashboardScreen
import com.example.obd_aqua.ui.screens.DebugScreen
import com.example.obd_aqua.ui.screens.HealthScreen
import com.example.obd_aqua.ui.screens.HybridScreen
import com.example.obd_aqua.ui.screens.SettingsScreen
import com.example.obd_aqua.ui.screens.TripsScreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AquaNavHost() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val current = backStackEntry?.destination
    val all = BottomDestinations + TopBarDestinations
    val currentDestination = all.firstOrNull { d -> current?.hasRoute(d.route::class) == true }
    val onBottomTab = currentDestination in BottomDestinations

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(currentDestination?.label ?: "Aqua OBD") },
                navigationIcon = {
                    if (!onBottomTab && currentDestination != null) {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    if (onBottomTab) {
                        TopBarDestinations.forEach { d ->
                            IconButton(onClick = { navController.navigate(d.route) { launchSingleTop = true } }) {
                                Icon(d.icon, contentDescription = d.label)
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
            composable<HealthRoute> { HealthScreen() }
            composable<TripsRoute> { TripsScreen() }
            composable<ConnectRoute> { ConnectScreen() }
            composable<DebugRoute> { DebugScreen() }
            composable<SettingsRoute> { SettingsScreen() }
        }
    }
}
