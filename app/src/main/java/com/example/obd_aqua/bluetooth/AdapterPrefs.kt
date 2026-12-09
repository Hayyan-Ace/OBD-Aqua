package com.example.obd_aqua.bluetooth

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.adapterStore by preferencesDataStore("adapter")

data class SavedAdapter(val address: String, val name: String, val method: SocketMethod?)

/** The chosen adapter and the socket method that last worked with it. */
@Singleton
class AdapterPrefs @Inject constructor(@ApplicationContext private val context: Context) {

    val saved: Flow<SavedAdapter?> = context.adapterStore.data.map { p ->
        val address = p[ADDRESS] ?: return@map null
        SavedAdapter(address, p[NAME] ?: address, p[METHOD]?.let { runCatching { SocketMethod.valueOf(it) }.getOrNull() })
    }

    suspend fun current(): SavedAdapter? = saved.first()

    suspend fun select(address: String, name: String) {
        context.adapterStore.edit { p ->
            if (p[ADDRESS] != address) p.remove(METHOD)
            p[ADDRESS] = address
            p[NAME] = name
        }
    }

    suspend fun rememberMethod(address: String, method: SocketMethod) {
        context.adapterStore.edit { p -> if (p[ADDRESS] == address) p[METHOD] = method.name }
    }

    private companion object {
        val ADDRESS = stringPreferencesKey("address")
        val NAME = stringPreferencesKey("name")
        val METHOD = stringPreferencesKey("socket_method")
    }
}
