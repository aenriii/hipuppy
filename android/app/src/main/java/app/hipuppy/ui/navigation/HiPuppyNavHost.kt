package app.hipuppy.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.hipuppy.theme.ThemePack
import app.hipuppy.theme.ThemeSelection
import app.hipuppy.ui.screens.ContextDashboardScreen
import app.hipuppy.ui.screens.HomeScreen
import app.hipuppy.ui.screens.SettingsScreen
import app.hipuppy.ui.screens.WelcomeScreen
import kotlinx.serialization.Serializable

@Serializable
data object WelcomeRoute

@Serializable
data object HomeRoute

@Serializable
data object ContextDashboardRoute

@Serializable
data object SettingsRoute

@Composable
fun HiPuppyNavHost(
    availablePacks: List<ThemePack>,
    themeSelection: ThemeSelection,
    onSelectPack: (String?) -> Unit,
    onSelectAccent: (String) -> Unit,
) {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = HomeRoute,
    ) {
        composable<WelcomeRoute> {
            WelcomeScreen(
                onContinue = {
                    navController.navigate(HomeRoute) {
                        popUpTo(WelcomeRoute) { inclusive = true }
                    }
                },
                onOpenSettings = { navController.navigate(SettingsRoute) },
            )
        }

        composable<HomeRoute> {
            HomeScreen(
                onOpenSettings = { navController.navigate(SettingsRoute) },
                onOpenSampleContext = { navController.navigate(ContextDashboardRoute) },
                onOpenWelcome = { navController.navigate(WelcomeRoute) },
            )
        }

        composable<ContextDashboardRoute> {
            ContextDashboardScreen(
                onNavigateBack = { navController.navigateUp() },
                onOpenSettings = { navController.navigate(SettingsRoute) },
            )
        }

        composable<SettingsRoute> {
            SettingsScreen(
                availablePacks = availablePacks,
                themeSelection = themeSelection,
                onSelectPack = onSelectPack,
                onSelectAccent = onSelectAccent,
                onNavigateBack = { navController.navigateUp() },
            )
        }
    }
}
