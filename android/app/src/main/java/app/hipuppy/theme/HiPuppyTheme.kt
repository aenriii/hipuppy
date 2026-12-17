package app.hipuppy.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * Provides all 40 resolved themepack colors, including extended roles
 * (`success`, `onSuccess`, `warning`, `onWarning`, `points`, `shadow`).
 */
val LocalHiPuppyColors = staticCompositionLocalOf<HiPuppyColors> {
    error("LocalHiPuppyColors not provided. Wrap your UI in HiPuppyTheme.")
}

val HiPuppyShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

val HiPuppyTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 36.sp,
        lineHeight = 44.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.25).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
)

/**
 * Applies a hi puppy! themepack using Material 3 Expressive ([MaterialExpressiveTheme])
 * with [MotionScheme.expressive] and rounded shapes.
 *
 * When [packId] is `null`, defaults to `catppuccin-mocha` in dark mode and
 * `catppuccin-latte` in light mode, with default accent `"mauve"`.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HiPuppyTheme(
    packId: String? = null,
    accent: String = ThemeRepository.DEFAULT_ACCENT,
    repository: ThemeRepository? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val themeRepository = repository ?: remember(context) {
        ThemeRepository(context.assets).also { it.loadBundledPacks() }
    }
    val systemDark = isSystemInDarkTheme()
    val effectivePackId = packId ?: if (systemDark) {
        ThemeRepository.DEFAULT_DARK_PACK_ID
    } else {
        ThemeRepository.DEFAULT_LIGHT_PACK_ID
    }

    val pack = remember(effectivePackId, themeRepository) {
        themeRepository.getPack(effectivePackId)
            ?: themeRepository.getPack(
                if (systemDark) ThemeRepository.DEFAULT_DARK_PACK_ID else ThemeRepository.DEFAULT_LIGHT_PACK_ID,
            )
            ?: themeRepository.loadBundledPacks().first()
    }

    val effectiveAccent = remember(pack, accent) {
        if (accent in pack.accents) accent else pack.defaultAccent
    }

    val colors = remember(pack, effectiveAccent) {
        ThemeResolver.resolve(pack, effectiveAccent)
    }

    val colorScheme = remember(colors, pack.dark) {
        colors.toColorScheme(isDark = pack.dark)
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !pack.dark
            insetsController.isAppearanceLightNavigationBars = !pack.dark
        }
    }

    CompositionLocalProvider(LocalHiPuppyColors provides colors) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            shapes = HiPuppyShapes,
            typography = HiPuppyTypography,
            content = content,
        )
    }
}
