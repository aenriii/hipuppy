package app.hipuppy.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.hipuppy.AppContainer
import app.hipuppy.session.SessionState
import app.hipuppy.theme.ThemePack
import app.hipuppy.theme.ThemeSelection
import app.hipuppy.ui.screens.ContextScreen
import app.hipuppy.ui.screens.HomeScreen
import app.hipuppy.ui.screens.OnboardingScreen
import app.hipuppy.ui.screens.RequestsScreen
import app.hipuppy.ui.screens.SettingsScreen
import app.hipuppy.ui.screens.SignInScreen
import app.hipuppy.ui.screens.UnlockScreen
import kotlinx.serialization.Serializable

@Serializable
data object OnboardingRoute

@Serializable
data object SignInRoute

@Serializable
data object HomeRoute

@Serializable
data class RequestsRoute(val startOnSend: Boolean = false)

@Serializable
data class ContextDetailRoute(val contextId: String)

@Serializable
data object SettingsRoute

@Composable
fun HiPuppyNavHost(
    container: AppContainer,
    availablePacks: List<ThemePack>,
    themeSelection: ThemeSelection,
    onSelectPack: (String?) -> Unit,
    onSelectAccent: (String) -> Unit,
) {
    val sessionState by container.sessionManager.state.collectAsStateWithLifecycle()

    when (val state = sessionState) {
        is SessionState.Loading -> {
            Surface(modifier = Modifier.fillMaxSize()) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }

        is SessionState.SignedOut -> {
            val navController = rememberNavController()
            NavHost(
                navController = navController,
                startDestination = OnboardingRoute,
            ) {
                composable<OnboardingRoute> {
                    OnboardingScreen(
                        authRepository = container.authRepository,
                        discordOAuth = container.discordOAuth,
                        onOpenSignIn = { navController.navigate(SignInRoute) },
                        onOpenThemeSettings = { navController.navigate(SettingsRoute) },
                    )
                }
                composable<SignInRoute> {
                    SignInScreen(
                        authRepository = container.authRepository,
                        discordOAuth = container.discordOAuth,
                        onNavigateBack = { navController.navigateUp() },
                    )
                }
                composable<SettingsRoute> {
                    SettingsScreen(
                        availablePacks = availablePacks,
                        themeSelection = themeSelection,
                        onSelectPack = onSelectPack,
                        onSelectAccent = onSelectAccent,
                        isSignedInUnlocked = false,
                        settingsRepository = container.settingsRepository,
                        authRepository = container.authRepository,
                        discordOAuth = container.discordOAuth,
                        onNavigateBack = { navController.navigateUp() },
                    )
                }
            }
        }

        is SessionState.Locked -> {
            UnlockScreen(
                username = state.username,
                authRepository = container.authRepository,
            )
        }

        is SessionState.Unlocked -> {
            val navController = rememberNavController()
            NavHost(
                navController = navController,
                startDestination = HomeRoute,
            ) {
                composable<HomeRoute> {
                    HomeScreen(
                        homeRepository = container.homeRepository,
                        showPostRecoveryPrompt = state.postRecoveryPrompt,
                        onDismissPostRecovery = { container.sessionManager.dismissPostRecoveryPrompt() },
                        onOpenContext = { id -> navController.navigate(ContextDetailRoute(id)) },
                        onOpenRequests = { startOnSend -> navController.navigate(RequestsRoute(startOnSend)) },
                        onOpenSettings = { navController.navigate(SettingsRoute) },
                    )
                }
                composable<RequestsRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<RequestsRoute>()
                    RequestsScreen(
                        homeRepository = container.homeRepository,
                        startOnSend = route.startOnSend,
                        onNavigateBack = { navController.navigateUp() },
                        onContextCreated = { id ->
                            navController.navigate(ContextDetailRoute(id)) {
                                popUpTo(HomeRoute)
                            }
                        },
                    )
                }
                composable<ContextDetailRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<ContextDetailRoute>()
                    ContextScreen(
                        contextId = route.contextId,
                        contextRepository = container.contextRepository,
                        myAccountId = state.accountId,
                        onNavigateBack = { navController.navigateUp() },
                    )
                }
                composable<SettingsRoute> {
                    SettingsScreen(
                        availablePacks = availablePacks,
                        themeSelection = themeSelection,
                        onSelectPack = onSelectPack,
                        onSelectAccent = onSelectAccent,
                        isSignedInUnlocked = true,
                        settingsRepository = container.settingsRepository,
                        authRepository = container.authRepository,
                        discordOAuth = container.discordOAuth,
                        onNavigateBack = { navController.navigateUp() },
                    )
                }
            }
        }
    }
}
