package ru.example.lessonwidget.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import ru.example.lessonwidget.domain.DefaultSchedule
import ru.example.lessonwidget.domain.Schedule
import ru.example.lessonwidget.domain.ScheduleParser

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "schedule")

/** Единственный источник истины: JSON-строка в DataStore. */
object ScheduleRepository {
    private val KEY = stringPreferencesKey("schedule_json")

    suspend fun loadJson(ctx: Context): String =
        ctx.applicationContext.dataStore.data.first()[KEY] ?: DefaultSchedule.JSON

    suspend fun save(ctx: Context, json: String) {
        ctx.applicationContext.dataStore.edit { it[KEY] = json }
    }

    suspend fun load(ctx: Context): Schedule? = ScheduleParser.parse(loadJson(ctx)).schedule
}
