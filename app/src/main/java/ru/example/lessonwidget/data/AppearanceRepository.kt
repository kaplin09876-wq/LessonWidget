package ru.example.lessonwidget.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import ru.example.lessonwidget.domain.WidgetAppearance

private val Context.appearanceStore: DataStore<Preferences> by preferencesDataStore(name = "appearance")

object AppearanceRepository {
    private val CORNER = intPreferencesKey("corner_dp")
    private val TRANSPARENCY = intPreferencesKey("bg_transparency_pct")
    private val SYSTEM = booleanPreferencesKey("use_system_colors")
    private val CUSTOM = booleanPreferencesKey("custom")
    private val BG = intPreferencesKey("bg_color")
    private val TEXT = intPreferencesKey("text_color")
    private val PROGRESS = intPreferencesKey("progress_color")
    private val PHOTO = stringPreferencesKey("photo_path")
    private val DIM = intPreferencesKey("dim_pct")
    private val STICKER = stringPreferencesKey("sticker_path")
    private val STICKER_SIZE = intPreferencesKey("sticker_size_dp")

    suspend fun load(ctx: Context): WidgetAppearance {
        val p = ctx.applicationContext.appearanceStore.data.first()
        val d = WidgetAppearance()
        return WidgetAppearance(
            cornerDp = p[CORNER] ?: d.cornerDp,
            bgTransparencyPct = p[TRANSPARENCY] ?: d.bgTransparencyPct,
            useSystemColors = p[SYSTEM] ?: d.useSystemColors,
            custom = p[CUSTOM] ?: d.custom,
            bgColor = p[BG] ?: d.bgColor,
            textColor = p[TEXT] ?: d.textColor,
            progressColor = p[PROGRESS] ?: d.progressColor,
            photoPath = p[PHOTO],
            dimPct = p[DIM] ?: d.dimPct,
            stickerPath = p[STICKER],
            stickerSizeDp = p[STICKER_SIZE] ?: d.stickerSizeDp,
        )
    }

    suspend fun save(ctx: Context, a: WidgetAppearance) {
        ctx.applicationContext.appearanceStore.edit {
            it[CORNER] = a.cornerDp
            it[TRANSPARENCY] = a.bgTransparencyPct
            it[SYSTEM] = a.useSystemColors
            it[CUSTOM] = a.custom
            it[BG] = a.bgColor
            it[TEXT] = a.textColor
            it[PROGRESS] = a.progressColor
            if (a.photoPath != null) it[PHOTO] = a.photoPath else it.remove(PHOTO)
            it[DIM] = a.dimPct
            if (a.stickerPath != null) it[STICKER] = a.stickerPath else it.remove(STICKER)
            it[STICKER_SIZE] = a.stickerSizeDp
        }
    }
}
