package app.hipuppy

import android.content.Intent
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
import app.hipuppy.theme.ThemeSelection
import app.hipuppy.ui.navigation.HiPuppyNavHost
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val appContainer: AppContainer
        get() = (application as HiPuppyApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        handleOAuthIntent(intent)

        val container = appContainer

        setContent {
            val selection by container.themePreferences.selection.collectAsStateWithLifecycle(
                initialValue = ThemeSelection(),
            )
            val scope = rememberCoroutineScope()
            val availablePacks = remember(container.themeRepository) {
                container.themeRepository.loadBundledPacks()
            }

            HiPuppyTheme(
                packId = selection.packId,
                accent = selection.accent,
                repository = container.themeRepository,
            ) {
                HiPuppyNavHost(
                    container = container,
                    availablePacks = availablePacks,
                    themeSelection = selection,
                    onSelectPack = { packId ->
                        scope.launch { container.themePreferences.setPackId(packId) }
                    },
                    onSelectAccent = { accent ->
                        scope.launch { container.themePreferences.setAccent(accent) }
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOAuthIntent(intent)
    }

    private fun handleOAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        appContainer.discordOAuth.handleRedirectUri(data)
    }
}
