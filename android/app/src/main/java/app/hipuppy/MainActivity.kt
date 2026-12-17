package app.hipuppy

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hipuppy.theme.HiPuppyTheme
import app.hipuppy.theme.ThemePreferences
import app.hipuppy.theme.ThemeRepository
import app.hipuppy.theme.ThemeSelection
import app.hipuppy.ui.navigation.HiPuppyNavHost
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val themeRepository = ThemeRepository(applicationContext.assets).apply {
            loadBundledPacks()
        }
        val themePreferences = ThemePreferences(applicationContext)

        setContent {
            val selection by themePreferences.selection.collectAsStateWithLifecycle(
                initialValue = ThemeSelection(),
            )
            val scope = rememberCoroutineScope()
            val availablePacks = remember(themeRepository) {
                themeRepository.loadBundledPacks()
            }

            HiPuppyTheme(
                packId = selection.packId,
                accent = selection.accent,
                repository = themeRepository,
            ) {
                HiPuppyNavHost(
                    availablePacks = availablePacks,
                    themeSelection = selection,
                    onSelectPack = { packId ->
                        scope.launch { themePreferences.setPackId(packId) }
                    },
                    onSelectAccent = { accent ->
                        scope.launch { themePreferences.setAccent(accent) }
                    },
                )
            }
        }
    }
}
