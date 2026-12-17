package app.hipuppy

import android.app.Application
import android.content.Context
import app.hipuppy.api.ApiClient
import app.hipuppy.data.AuthRepository
import app.hipuppy.data.ContextRepository
import app.hipuppy.data.DiscordOAuthManager
import app.hipuppy.data.HomeRepository
import app.hipuppy.data.SettingsRepository
import app.hipuppy.reminders.ReminderScheduler
import app.hipuppy.secure.AndroidSecureStore
import app.hipuppy.session.SessionManager
import app.hipuppy.theme.ThemePreferences
import app.hipuppy.theme.ThemeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val themeRepository: ThemeRepository = ThemeRepository(appContext.assets).apply {
        loadBundledPacks()
    }
    val themePreferences: ThemePreferences = ThemePreferences(appContext)

    val reminderScheduler: ReminderScheduler = ReminderScheduler(appContext)
    val secureStore: AndroidSecureStore = AndroidSecureStore(appContext)
    val sessionManager: SessionManager = SessionManager(
        store = secureStore,
        onSignedOutCallback = {
            appScope.launch(Dispatchers.IO) { reminderScheduler.clearAll() }
        },
    )

    val apiClient: ApiClient = ApiClient(
        baseUrl = BuildConfig.API_BASE_URL,
        tokenProvider = sessionManager,
    )

    val discordOAuth: DiscordOAuthManager = DiscordOAuthManager()

    val authRepository: AuthRepository = AuthRepository(apiClient, sessionManager, reminderScheduler)
    val homeRepository: HomeRepository = HomeRepository(apiClient, sessionManager)
    val contextRepository: ContextRepository = ContextRepository(apiClient, sessionManager, reminderScheduler)
    val settingsRepository: SettingsRepository = SettingsRepository(apiClient, sessionManager, reminderScheduler)
}

class HiPuppyApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.appScope.launch {
            container.sessionManager.restore()
        }
    }
}
