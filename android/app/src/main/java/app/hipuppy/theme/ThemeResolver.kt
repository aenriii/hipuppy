package app.hipuppy.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

/**
 * Thrown when a [ThemePack] cannot be resolved (for example, unknown accent or palette reference).
 */
class ThemeResolutionException(message: String) : IllegalArgumentException(message)

/**
 * All 40 semantic colors resolved from a [ThemePack] and accent selection.
 */
@Immutable
data class HiPuppyColors(
    // Surfaces & neutrals (17)
    val background: Color,
    val onBackground: Color,
    val surface: Color,
    val surfaceDim: Color,
    val surfaceBright: Color,
    val surfaceContainerLowest: Color,
    val surfaceContainerLow: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val outlineVariant: Color,
    val inverseSurface: Color,
    val inverseOnSurface: Color,
    val inversePrimary: Color,

    // Accents & containers (12)
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,

    // Status, rewards & effects (11)
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val success: Color,
    val onSuccess: Color,
    val warning: Color,
    val onWarning: Color,
    val points: Color,
    val scrim: Color,
    val shadow: Color,
) {
    /**
     * Maps all standard Material 3 roles to a Material 3 [ColorScheme].
     * Extended roles (`success`, `onSuccess`, `warning`, `onWarning`, `points`, `shadow`)
     * remain accessible through [LocalHiPuppyColors].
     */
    fun toColorScheme(isDark: Boolean = false): ColorScheme = if (isDark) {
        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            inversePrimary = inversePrimary,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            onTertiary = onTertiary,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onTertiaryContainer,
            background = background,
            onBackground = onBackground,
            surface = surface,
            onSurface = onSurface,
            surfaceVariant = surfaceContainerHighest,
            onSurfaceVariant = onSurfaceVariant,
            surfaceTint = primary,
            inverseSurface = inverseSurface,
            inverseOnSurface = inverseOnSurface,
            error = error,
            onError = onError,
            errorContainer = errorContainer,
            onErrorContainer = onErrorContainer,
            outline = outline,
            outlineVariant = outlineVariant,
            scrim = scrim,
            surfaceBright = surfaceBright,
            surfaceDim = surfaceDim,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceContainerHigh,
            surfaceContainerHighest = surfaceContainerHighest,
            surfaceContainerLow = surfaceContainerLow,
            surfaceContainerLowest = surfaceContainerLowest,
        )
    } else {
        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            inversePrimary = inversePrimary,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            onTertiary = onTertiary,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onTertiaryContainer,
            background = background,
            onBackground = onBackground,
            surface = surface,
            onSurface = onSurface,
            surfaceVariant = surfaceContainerHighest,
            onSurfaceVariant = onSurfaceVariant,
            surfaceTint = primary,
            inverseSurface = inverseSurface,
            inverseOnSurface = inverseOnSurface,
            error = error,
            onError = onError,
            errorContainer = errorContainer,
            onErrorContainer = onErrorContainer,
            outline = outline,
            outlineVariant = outlineVariant,
            scrim = scrim,
            surfaceBright = surfaceBright,
            surfaceDim = surfaceDim,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceContainerHigh,
            surfaceContainerHighest = surfaceContainerHighest,
            surfaceContainerLow = surfaceContainerLow,
            surfaceContainerLowest = surfaceContainerLowest,
        )
    }
}

/**
 * Resolves a [ThemePack] + accent choice into concrete [HiPuppyColors].
 */
object ThemeResolver {

    fun resolve(
        pack: ThemePack,
        accent: String = pack.defaultAccent,
    ): HiPuppyColors {
        if (pack.format != 1) {
            throw ThemeResolutionException(
                "Unsupported themepack format ${pack.format} in pack '${pack.id}' (expected 1)",
            )
        }
        if (accent !in pack.accents) {
            throw ThemeResolutionException(
                "Unknown accent '$accent' for pack '${pack.id}'. Available accents: ${pack.accents.joinToString()}",
            )
        }

        val parsedPalette = pack.palette.mapValues { (name, hex) ->
            parseHexColor(hex, context = "palette['$name'] in pack '${pack.id}'")
        }

        val accentColor = parsedPalette[accent]
            ?: throw ThemeResolutionException(
                "Accent '$accent' is listed in accents but missing from palette of pack '${pack.id}'",
            )

        fun resolveRole(roleName: String, ref: ColorRef): Color =
            resolveRef(ref, roleName, pack.id, parsedPalette, accentColor)

        val roles = pack.roles
        return HiPuppyColors(
            background = resolveRole("background", roles.background),
            onBackground = resolveRole("on_background", roles.onBackground),
            surface = resolveRole("surface", roles.surface),
            surfaceDim = resolveRole("surface_dim", roles.surfaceDim),
            surfaceBright = resolveRole("surface_bright", roles.surfaceBright),
            surfaceContainerLowest = resolveRole("surface_container_lowest", roles.surfaceContainerLowest),
            surfaceContainerLow = resolveRole("surface_container_low", roles.surfaceContainerLow),
            surfaceContainer = resolveRole("surface_container", roles.surfaceContainer),
            surfaceContainerHigh = resolveRole("surface_container_high", roles.surfaceContainerHigh),
            surfaceContainerHighest = resolveRole("surface_container_highest", roles.surfaceContainerHighest),
            onSurface = resolveRole("on_surface", roles.onSurface),
            onSurfaceVariant = resolveRole("on_surface_variant", roles.onSurfaceVariant),
            outline = resolveRole("outline", roles.outline),
            outlineVariant = resolveRole("outline_variant", roles.outlineVariant),
            inverseSurface = resolveRole("inverse_surface", roles.inverseSurface),
            inverseOnSurface = resolveRole("inverse_on_surface", roles.inverseOnSurface),
            inversePrimary = resolveRole("inverse_primary", roles.inversePrimary),
            primary = resolveRole("primary", roles.primary),
            onPrimary = resolveRole("on_primary", roles.onPrimary),
            primaryContainer = resolveRole("primary_container", roles.primaryContainer),
            onPrimaryContainer = resolveRole("on_primary_container", roles.onPrimaryContainer),
            secondary = resolveRole("secondary", roles.secondary),
            onSecondary = resolveRole("on_secondary", roles.onSecondary),
            secondaryContainer = resolveRole("secondary_container", roles.secondaryContainer),
            onSecondaryContainer = resolveRole("on_secondary_container", roles.onSecondaryContainer),
            tertiary = resolveRole("tertiary", roles.tertiary),
            onTertiary = resolveRole("on_tertiary", roles.onTertiary),
            tertiaryContainer = resolveRole("tertiary_container", roles.tertiaryContainer),
            onTertiaryContainer = resolveRole("on_tertiary_container", roles.onTertiaryContainer),
            error = resolveRole("error", roles.error),
            onError = resolveRole("on_error", roles.onError),
            errorContainer = resolveRole("error_container", roles.errorContainer),
            onErrorContainer = resolveRole("on_error_container", roles.onErrorContainer),
            success = resolveRole("success", roles.success),
            onSuccess = resolveRole("on_success", roles.onSuccess),
            warning = resolveRole("warning", roles.warning),
            onWarning = resolveRole("on_warning", roles.onWarning),
            points = resolveRole("points", roles.points),
            scrim = resolveRole("scrim", roles.scrim),
            shadow = resolveRole("shadow", roles.shadow),
        )
    }

    /**
     * Resolves a single [ColorRef] against a parsed palette and accent color.
     */
    private fun resolveRef(
        ref: ColorRef,
        roleName: String,
        packId: String,
        palette: Map<String, Color>,
        accentColor: Color,
    ): Color = when (ref) {
        is ColorRef.Hex -> parseHexColor(ref.value, context = "role '$roleName' in pack '$packId'")
        is ColorRef.Palette -> palette[ref.name]
            ?: throw ThemeResolutionException(
                "Unknown palette color '${ref.name}' referenced by role '$roleName' in pack '$packId'",
            )
        ColorRef.Accent -> accentColor
        is ColorRef.Mix -> {
            val a = resolveRef(ref.refA, roleName, packId, palette, accentColor)
            val b = resolveRef(ref.refB, roleName, packId, palette, accentColor)
            mixSrgb(a, b, ref.t)
        }
    }

    /**
     * Parses a `#rrggbb` hex string into an opaque Compose [Color] without Android framework calls.
     */
    fun parseHexColor(hex: String, context: String = "color"): Color {
        if (!ColorRef.HEX_REGEX.matches(hex)) {
            throw ThemeResolutionException("Invalid hex color '$hex' in $context (expected #rrggbb)")
        }
        val r = hex.substring(1, 3).toInt(16)
        val g = hex.substring(3, 5).toInt(16)
        val b = hex.substring(5, 7).toInt(16)
        return Color(red = r, green = g, blue = b, alpha = 255)
    }

    /**
     * Linearly interpolates [a] toward [b] in sRGB channel space, where [t] in `[0, 1]` is the
     * weight of [b] (`0` = all [a], `1` = all [b]).
     */
    fun mixSrgb(a: Color, b: Color, t: Double): Color {
        require(!t.isNaN() && t in 0.0..1.0) { "Mix factor t must be in [0, 1], got $t" }
        val rA = (a.red * 255f).roundToInt()
        val gA = (a.green * 255f).roundToInt()
        val bA = (a.blue * 255f).roundToInt()
        val rB = (b.red * 255f).roundToInt()
        val gB = (b.green * 255f).roundToInt()
        val bB = (b.blue * 255f).roundToInt()

        val r = (rA * (1.0 - t) + rB * t).roundToInt().coerceIn(0, 255)
        val g = (gA * (1.0 - t) + gB * t).roundToInt().coerceIn(0, 255)
        val bl = (bA * (1.0 - t) + bB * t).roundToInt().coerceIn(0, 255)
        return Color(red = r, green = g, blue = bl, alpha = 255)
    }
}
