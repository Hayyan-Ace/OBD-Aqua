package com.example.obd_aqua.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.obd_aqua.data.db.TripDao
import com.example.obd_aqua.data.db.TripEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class TripsViewModel @Inject constructor(tripDao: TripDao) : ViewModel() {
    val trips: StateFlow<List<TripEntity>?> =
        tripDao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun TripsScreen(viewModel: TripsViewModel = hiltViewModel()) {
    val trips by viewModel.trips.collectAsStateWithLifecycle()
    val list = trips ?: return
    if (list.isEmpty()) {
        Placeholder("M5", "No trips yet. Trips are recorded automatically once live data works.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list, key = { it.id }) { trip ->
            ListItem(
                headlineContent = { Text(DateFormat.getDateTimeInstance().format(Date(trip.startMs))) },
                supportingContent = { Text(trip.distanceKm?.let { "%.1f km".format(it) } ?: "In progress") },
            )
        }
    }
}
