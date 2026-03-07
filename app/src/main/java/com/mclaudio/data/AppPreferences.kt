package com.mclaudio.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "mclaudio_prefs")

@Singleton
class AppPreferences @Inject constructor(
    private val context: Context
) {
    companion object {
        private val KEY_API_KEY = stringPreferencesKey("openai_api_key")
        private val KEY_MODEL = stringPreferencesKey("model")
        private val KEY_VOICE = stringPreferencesKey("voice")
        private val KEY_INSTRUCTIONS = stringPreferencesKey("instructions")
    }

    val apiKey: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_API_KEY] ?: ""
    }

    val model: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_MODEL] ?: "gpt-4o-realtime-mini"
    }

    val voice: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_VOICE] ?: "alloy"
    }

    val instructions: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_INSTRUCTIONS] ?: ""
    }

    suspend fun setApiKey(key: String) {
        context.dataStore.edit { it[KEY_API_KEY] = key }
    }

    suspend fun setModel(model: String) {
        context.dataStore.edit { it[KEY_MODEL] = model }
    }

    suspend fun setVoice(voice: String) {
        context.dataStore.edit { it[KEY_VOICE] = voice }
    }

    suspend fun setInstructions(instructions: String) {
        context.dataStore.edit { it[KEY_INSTRUCTIONS] = instructions }
    }
}
