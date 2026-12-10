package com.example.obd_aqua.health

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.healthStore by preferencesDataStore("health")

/** Health thresholds (as JSON, so new fields take their defaults) and when the baselines started. */
@Singleton
class HealthPrefs @Inject constructor(@ApplicationContext private val context: Context) {

    val settings: Flow<HealthSettings> = context.healthStore.data.map { p ->
        p[SETTINGS]?.let { runCatching { json.decodeFromString<HealthSettings>(it) }.getOrNull() } ?: HealthSettings()
    }

    /**
     * Baselines learn from car trips starting at this time (0: every car trip). Set to the engine
     * repair date, or "now" when learning is restarted.
     */
    val baselineStartMs: Flow<Long> = context.healthStore.data.map { it[BASELINE_START] ?: 0L }

    suspend fun current(): HealthSettings = settings.first()

    suspend fun save(settings: HealthSettings) {
        context.healthStore.edit { it[SETTINGS] = json.encodeToString(HealthSettings.serializer(), settings) }
    }

    suspend fun setBaselineStart(ms: Long) {
        context.healthStore.edit { it[BASELINE_START] = ms }
    }

    private companion object {
        val SETTINGS = stringPreferencesKey("settings_json")
        val BASELINE_START = longPreferencesKey("baseline_start_ms")
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
