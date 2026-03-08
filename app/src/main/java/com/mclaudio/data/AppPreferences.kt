package com.mclaudio.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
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
        private val KEY_PROJECTS = stringPreferencesKey("projects")
        private val KEY_SELECTED_PROJECT = stringPreferencesKey("selected_project")
    }

    private val gson = Gson()

    val apiKey: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_API_KEY] ?: ""
    }

    val model: Flow<String> = context.dataStore.data.map { prefs ->
        val stored = prefs[KEY_MODEL] ?: ""
        if (stored.isBlank()) "gpt-4o-mini-realtime-preview" else stored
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

    val projects: Flow<List<Project>> = context.dataStore.data.map { prefs ->
        val json = prefs[KEY_PROJECTS] ?: "[]"
        try {
            gson.fromJson(json, object : TypeToken<List<Project>>() {}.type)
        } catch (e: Exception) {
            emptyList()
        }
    }

    val selectedProjectName: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_SELECTED_PROJECT] ?: ""
    }

    suspend fun setProjects(projects: List<Project>) {
        context.dataStore.edit { it[KEY_PROJECTS] = gson.toJson(projects) }
    }

    suspend fun setSelectedProject(name: String) {
        context.dataStore.edit { it[KEY_SELECTED_PROJECT] = name }
    }
}
