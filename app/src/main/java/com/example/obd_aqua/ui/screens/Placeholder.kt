package com.example.obd_aqua.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Empty-tab state used until each screen's milestone lands. */
@Composable
fun Placeholder(milestone: String, text: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(milestone, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
fun DashboardScreen() = Placeholder("M2", "Live gauges: speed, RPM, coolant, load, fuel trims, 12 V, SOC and HV current.")

@Composable
fun HybridScreen() = Placeholder("M4", "HV block voltages, pack current and temperatures, MG1/MG2 and inverter values.")

@Composable
fun HealthScreen() = Placeholder("M3 / M6", "Codes, readiness, Mode 06 misfire counts, alerts and learned baselines.")

@Composable
fun ConnectScreen() = Placeholder("M1", "Pick the paired ELM327 adapter and connect.")

@Composable
fun SettingsScreen() = Placeholder("M7", "Units, alert thresholds, poll tiers and auto-connect.")
