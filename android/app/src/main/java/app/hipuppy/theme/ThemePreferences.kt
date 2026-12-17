package app.hipuppy.theme

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.themeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "hipuppy_theme_prefs",
)

/**
 * User's persisted theme choice.
 * When [packId] is `null`, the app follows system light/dark mode
 * (`catppuccin-latte` in light mode, `catppuccin-mocha` in dark mode).
 */
data class ThemeSelection(
    val packId: String? = null,
    val accent: String = ThemeRepository.DEFAULT_ACCENT,
)

class ThemePreferences(
    private val context: Context,
) {
    val selection: Flow<ThemeSelection> = context.themeDataStore.data.map { prefs ->
        ThemeSelection(
            packId = prefs[KEY_PACK_ID],
            accent = prefs[KEY_ACCENT] ?: ThemeRepository.DEFAULT_ACCENT,
        )
    }

    suspend fun setPackId(packId: String?) {
        context.themeDataStore.edit { prefs ->
            if (packId == null) {
                prefs.remove(KEY_PACK_ID)
            } else {
                prefs[KEY_PACK_ID] = packId
            }
        }
    }

    suspend fun setAccent(accent: String) {
        context.themeDataStore.edit { prefs ->
            prefs[KEY_ACCENT] = accent
        }
    }

    companion object {
        private val KEY_PACK_ID = stringPreferencesKey("theme_pack_id")
        private val KEY_ACCENT = stringPreferencesKey("theme_accent")
    }
}
