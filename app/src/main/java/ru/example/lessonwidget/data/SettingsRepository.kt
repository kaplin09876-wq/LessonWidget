package ru.example.lessonwidget.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.aiStore: DataStore<Preferences> by preferencesDataStore(name = "ai_settings")

data class AiSettings(val apiKey: String, val model: String)

/**
 * Ключ Gemini хранится в приватном DataStore приложения (не шифруется!) и исключён из бэкапа
 * (res/xml/backup_rules.xml, data_extraction_rules.xml).
 */
object SettingsRepository {
    private val KEY = stringPreferencesKey("gemini_api_key")
    private val MODEL = stringPreferencesKey("gemini_model")

    suspend fun load(ctx: Context): AiSettings {
        val p = ctx.applicationContext.aiStore.data.first()
        return AiSettings(p[KEY].orEmpty(), p[MODEL]?.takeIf { it.isNotBlank() } ?: GeminiClient.DEFAULT_MODEL)
    }

    suspend fun save(ctx: Context, apiKey: String, model: String) {
        ctx.applicationContext.aiStore.edit {
            it[KEY] = apiKey.trim()
            it[MODEL] = model.trim().ifEmpty { GeminiClient.DEFAULT_MODEL }
        }
    }
}
