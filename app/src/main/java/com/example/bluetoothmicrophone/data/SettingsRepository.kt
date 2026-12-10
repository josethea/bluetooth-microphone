package com.example.bluetoothmicrophone.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.bluetoothmicrophone.audio.PcmProcessor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** User settings. Never stores audio, session state or device addresses. */
interface SettingsStore {
    val gain: Flow<Float>
    /** Display name of the last chosen speaker, used only to preselect it in the list. */
    val lastOutputName: Flow<String?>
    suspend fun setGain(gain: Float)
    suspend fun setLastOutputName(name: String)
}

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsRepository(context: Context) : SettingsStore {
    private val store = context.applicationContext.settingsDataStore

    override val gain: Flow<Float> =
        store.data.map { PcmProcessor.clampGain(it[GAIN] ?: PcmProcessor.DEFAULT_GAIN) }

    override val lastOutputName: Flow<String?> = store.data.map { it[LAST_OUTPUT_NAME] }

    override suspend fun setGain(gain: Float) {
        store.edit { it[GAIN] = PcmProcessor.clampGain(gain) }
    }

    override suspend fun setLastOutputName(name: String) {
        store.edit { it[LAST_OUTPUT_NAME] = name }
    }

    private companion object {
        val GAIN = floatPreferencesKey("voice_gain")
        val LAST_OUTPUT_NAME = stringPreferencesKey("last_output_name")
    }
}
