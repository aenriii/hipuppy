package app.hipuppy.screenshots

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.hipuppy.R
import app.hipuppy.api.ApiClient
import app.hipuppy.data.AuthRepository
import app.hipuppy.data.ContextRepository
import app.hipuppy.data.DiscordOAuthManager
import app.hipuppy.data.HomeRepository
import app.hipuppy.data.SettingsRepository
import app.hipuppy.integration.EndToEndServerTest
import app.hipuppy.reminders.NoOpReminderCoordinator
import app.hipuppy.secure.InMemoryCredentialStore
import app.hipuppy.session.SessionManager
import app.hipuppy.session.SessionState
import app.hipuppy.theme.HiPuppyTheme
import app.hipuppy.theme.ThemeRepository
import app.hipuppy.theme.ThemeSelection
import app.hipuppy.ui.screens.ContextScreen
import app.hipuppy.ui.screens.HomeScreen
import app.hipuppy.ui.screens.OnboardingScreen
import app.hipuppy.ui.screens.SettingsScreen
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders real screens against the seeded dev server (web/src/lib/__tests__/demo.seed.test.ts).
 * Skipped unless run with -Phipuppy.screenshots=<output dir>.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val outDir = System.getProperty("hipuppy.screenshots")
    private val accounts by lazy {
        Json.parseToJsonElement(File(System.getProperty("hipuppy.demo.accounts")!!).readText()).jsonObject
    }
    private val baseUrl = System.getProperty("hipuppy.test.server.url") ?: "http://localhost:8787/v1"

    private class Stack(val session: SessionManager, val api: ApiClient) {
        val auth = AuthRepository(api, session, NoOpReminderCoordinator)
        val home = HomeRepository(api, session)
        val context = ContextRepository(api, session, NoOpReminderCoordinator)
        val settings = SettingsRepository(api, session, NoOpReminderCoordinator)
    }

    private fun signIn(who: String): Stack {
        val session = SessionManager(InMemoryCredentialStore())
        val stack = Stack(session, ApiClient(baseUrl = baseUrl, tokenProvider = session))
        val acct = accounts[who]!!.jsonObject
        val email = acct["email"]!!.jsonPrimitive.content
        val secret = acct["totp"]!!.jsonPrimitive.content
        val pw = accounts["password"]!!.jsonPrimitive.content
        runBlocking {
            try {
                stack.auth.loginWithPassword(email, pw, EndToEndServerTest.computeTotp(secret))
            } catch (e: Exception) {
                Thread.sleep(31_000) // TOTP step already used: wait for the next one
                stack.auth.loginWithPassword(email, pw, EndToEndServerTest.computeTotp(secret))
            }
        }
        return stack
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(400)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(outDir, "$name.png").path)
    }

    private fun waitForText(text: String) {
        compose.waitUntil(20_000) {
            compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun clickTab(res: Int) {
        val label = ApplicationProvider.getApplicationContext<android.content.Context>().getString(res)
        compose.onAllNodes(hasText(label) and hasClickAction())[0].performClick()
    }

    @Test
    fun onboarding() {
        assumeTrue(outDir != null)
        val session = SessionManager(InMemoryCredentialStore())
        val auth = AuthRepository(ApiClient(baseUrl = baseUrl, tokenProvider = session), session, NoOpReminderCoordinator)
        compose.setContent {
            HiPuppyTheme(packId = ThemeRepository.DEFAULT_DARK_PACK_ID) {
                OnboardingScreen(auth, DiscordOAuthManager(), onOpenSignIn = {}, onOpenThemeSettings = {})
            }
        }
        shot("01-welcome")
    }

    @Test
    fun biscuitDark() {
        assumeTrue(outDir != null)
        val s = signIn("biscuit")
        val me = (s.session.state.value as SessionState.Unlocked).accountId
        val ctxId = accounts["context"]!!.jsonPrimitive.content
        var screen by mutableStateOf("home")
        compose.setContent {
            HiPuppyTheme(packId = ThemeRepository.DEFAULT_DARK_PACK_ID) {
                when (screen) {
                    "home" -> HomeScreen(s.home, false, {}, {}, {}, {})
                    "context" -> ContextScreen(ctxId, s.context, me, onNavigateBack = {})
                    else -> {
                        val repo = ThemeRepository(ApplicationProvider.getApplicationContext<android.content.Context>().assets)
                        SettingsScreen(
                            availablePacks = repo.loadBundledPacks(),
                            themeSelection = ThemeSelection(),
                            onSelectPack = {}, onSelectAccent = {},
                            isSignedInUnlocked = true,
                            settingsRepository = s.settings,
                            authRepository = s.auth,
                            discordOAuth = DiscordOAuthManager(),
                            onNavigateBack = {},
                        )
                    }
                }
            }
        }
        waitForText("@luna"); shot("02-home")
        screen = "context"
        waitForText("drink a glass of water"); shot("03-tasks")
        clickTab(R.string.context_tab_treats); waitForText("a new plushie"); shot("04-treats")
        clickTab(R.string.context_tab_history); waitForText("smells like strawberries"); shot("05-history")
        clickTab(R.string.context_tab_us); shot("06-us")
        screen = "settings"; shot("07-settings")
    }

    @Test
    fun lunaLight() {
        assumeTrue(outDir != null)
        val s = signIn("luna")
        val me = (s.session.state.value as SessionState.Unlocked).accountId
        val ctxId = accounts["context"]!!.jsonPrimitive.content
        var screen by mutableStateOf("home")
        compose.setContent {
            HiPuppyTheme(packId = ThemeRepository.DEFAULT_LIGHT_PACK_ID, accent = "pink") {
                if (screen == "home") HomeScreen(s.home, false, {}, {}, {}, {})
                else ContextScreen(ctxId, s.context, me, onNavigateBack = {})
            }
        }
        waitForText("@biscuit"); shot("08-home-dom-light")
        screen = "context"
        waitForText("drink a glass of water"); shot("09-tasks-dom-light")
        clickTab(R.string.context_tab_treats); waitForText("pleeease"); shot("10-treats-dom-light")
    }
}
