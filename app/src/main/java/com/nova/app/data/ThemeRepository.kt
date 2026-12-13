package com.nova.app.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.nova.app.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.themeDataStore by preferencesDataStore(name = "nova_theme")

/** Хранит выбранный режим темы (System / Light / Dark) в DataStore. */
class ThemeRepository private constructor(private val context: Context) {

    val themeMode: Flow<ThemeMode> = context.themeDataStore.data
        .map { prefs ->
            prefs[KEY_THEME_MODE]?.let { name ->
                runCatching { ThemeMode.valueOf(name) }.getOrNull()
            } ?: ThemeMode.SYSTEM
        }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.themeDataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")

        @Volatile
        private var instance: ThemeRepository? = null

        fun get(context: Context): ThemeRepository =
            instance ?: synchronized(this) {
                instance ?: ThemeRepository(context.applicationContext).also { instance = it }
            }
    }
}
