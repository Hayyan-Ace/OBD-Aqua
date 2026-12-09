package com.example.obd_aqua.bluetooth

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.obd_aqua.elm.AdapterProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.profileStore by preferencesDataStore("adapter_profiles")

/** The probed [AdapterProfile] of each adapter, by Bluetooth address, as JSON. */
@Singleton
class AdapterProfileStore @Inject constructor(@ApplicationContext private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    fun observe(address: String): Flow<AdapterProfile?> =
        context.profileStore.data.map { p -> p[key(address)]?.let { runCatching { json.decodeFromString<AdapterProfile>(it) }.getOrNull() } }

    suspend fun get(address: String): AdapterProfile? = observe(address).first()

    suspend fun save(address: String, profile: AdapterProfile) {
        context.profileStore.edit { it[key(address)] = json.encodeToString(AdapterProfile.serializer(), profile) }
    }

    suspend fun clear(address: String) {
        context.profileStore.edit { it.remove(key(address)) }
    }

    private fun key(address: String) = stringPreferencesKey("profile_$address")
}
