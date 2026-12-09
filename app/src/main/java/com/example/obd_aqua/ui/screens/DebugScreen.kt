package com.example.obd_aqua.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.example.obd_aqua.obd.catalog.SignalCatalog
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class DebugViewModel @Inject constructor(val catalog: SignalCatalog) : ViewModel()

/** M0: shows the loaded signal catalog. The raw terminal and frame log arrive in M1. */
@Composable
fun DebugScreen(viewModel: DebugViewModel = hiltViewModel()) {
    val signals = viewModel.catalog.signals
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ListItem(
                headlineContent = { Text("Signal catalog: ${signals.size} signals") },
                supportingContent = { Text("Raw terminal and frame log arrive in M1") },
            )
        }
        items(signals, key = { it.id }) { s ->
            ListItem(
                headlineContent = { Text(s.name) },
                supportingContent = {
                    Text(
                        "${s.header} ${s.request}  ·  ${s.formula}  ${s.unit}  ·  ${s.tier.name.lowercase()}" +
                            if (s.verified) "" else "  ·  unverified",
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
            )
        }
    }
}
