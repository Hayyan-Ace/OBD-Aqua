package com.example.obd_aqua.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.obd_aqua.data.db.TripSource
import com.example.obd_aqua.session.ConnectionManager
import com.example.obd_aqua.ui.theme.AlertColors

/** SIMULATED for the demo adapter, REPLAY (with progress) for a replayed log; nothing for the car. */
@Composable
fun SourceBadge(status: ConnectionManager.Status, modifier: Modifier = Modifier) {
    val text = when {
        status.replayOf != null -> buildString {
            append("REPLAY")
            if (status.simulated) append(" · DEMO")
            status.replayProgress?.takeIf { status.phase == ConnectionManager.Phase.CONNECTED }?.let { append(" ${(it * 100).toInt()}%") }
        }
        status.simulated -> "SIMULATED"
        else -> return
    }
    Badge(text, if (status.replayOf != null) AlertColors.info else AlertColors.watch, modifier)
}

/** The same marking for a stored trip. */
@Composable
fun SourceBadge(source: TripSource, modifier: Modifier = Modifier) {
    when (source) {
        TripSource.CAR -> Unit
        TripSource.DEMO -> Badge("DEMO", AlertColors.watch, modifier)
        TripSource.REPLAY -> Badge("REPLAY", AlertColors.info, modifier)
    }
}

@Composable
private fun Badge(text: String, color: Color, modifier: Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = Color.Black,
        maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).background(color).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}
