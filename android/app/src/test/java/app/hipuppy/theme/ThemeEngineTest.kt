package app.hipuppy.theme

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

class ThemeEngineTest {

    private fun bundledPacksDir(): File {
        val configured = System.getProperty("hipuppy.themes.packs.dir")
        if (!configured.isNullOrBlank()) {
            val dir = File(configured)
            if (dir.isDirectory) return dir
        }
        val candidates = listOf(
            File("../../themes/packs"),
            File("../themes/packs"),
            File("themes/packs"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate themes/packs directory (user.dir=${System.getProperty("user.dir")})")
    }

    @Test
    fun parseColorRef_allFourKinds() {
        val json = ThemePackJson.instance

        val hex = json.decodeFromString(ColorRef.serializer(), "\"#f5c2e7\"")
        assertEquals(ColorRef.Hex("#f5c2e7"), hex)

        val palette = json.decodeFromString(ColorRef.serializer(), "\"subtext0\"")
        assertEquals(ColorRef.Palette("subtext0"), palette)

        val accent = json.decodeFromString(ColorRef.serializer(), "\"\$accent\"")
        assertEquals(ColorRef.Accent, accent)

        val mix = json.decodeFromString(
            ColorRef.serializer(),
            """{"mix":["base","${'$'}accent",0.3]}""",
        )
        assertEquals(
            ColorRef.Mix(
                refA = ColorRef.Palette("base"),
                refB = ColorRef.Accent,
                t = 0.3,
            ),
            mix,
        )

        // Round-trip serialization check
        val reencoded = json.encodeToString(ColorRef.serializer(), mix)
        assertEquals(mix, json.decodeFromString(ColorRef.serializer(), reencoded))
    }

    @Test
    fun parseColorRef_rejectsNestedMixAndInvalidInputs() {
        val json = ThemePackJson.instance

        // Nested mixes are forbidden by schema
        assertThrows(SerializationException::class.java) {
            json.decodeFromString(
                ColorRef.serializer(),
                """{"mix":[{"mix":["base","text",0.5]},"base",0.5]}""",
            )
        }

        // Factor out of range
        assertThrows(SerializationException::class.java) {
            json.decodeFromString(
                ColorRef.serializer(),
                """{"mix":["#000000","#ffffff",1.5]}""",
            )
        }

        // Invalid hex length
        assertThrows(SerializationException::class.java) {
            json.decodeFromString(ColorRef.serializer(), "\"#fff\"")
        }

        // Extra keys in mix object
        assertThrows(SerializationException::class.java) {
            json.decodeFromString(
                ColorRef.serializer(),
                """{"mix":["#000000","#ffffff",0.5],"extra":true}""",
            )
        }
    }

    @Test
    fun mixSrgb_interpolatesLinearlyInSrgb() {
        val black = ThemeResolver.parseHexColor("#000000")
        val white = ThemeResolver.parseHexColor("#ffffff")

        val mid = ThemeResolver.mixSrgb(black, white, 0.5)
        assertColorCloseToRgb(mid, expectedR = 0x80, expectedG = 0x80, expectedB = 0x80, tolerance = 1)

        // t = 0 -> refA, t = 1 -> refB
        assertEquals(black, ThemeResolver.mixSrgb(black, white, 0.0))
        assertEquals(white, ThemeResolver.mixSrgb(black, white, 1.0))

        // t weights refB
        val red = ThemeResolver.parseHexColor("#ff0000")
        val quarterRed = ThemeResolver.mixSrgb(black, red, 0.25)
        assertColorCloseToRgb(quarterRed, expectedR = 64, expectedG = 0, expectedB = 0, tolerance = 1)
    }

    @Test
    fun resolveAllFourBundledPacks_forEveryAccent() {
        val packsDir = bundledPacksDir()
        val packFiles = packsDir.listFiles { file ->
            file.isFile && file.name.startsWith("catppuccin-") && file.extension == "json"
        }?.sortedBy { it.name }.orEmpty()

        assertEquals(
            "Expected the 4 bundled Catppuccin packs in ${packsDir.absolutePath}",
            4,
            packFiles.size,
        )

        for (file in packFiles) {
            val pack = ThemeRepository.parsePack(file.readText())
            assertEquals(1, pack.format)
            assertTrue("Pack ${pack.id} must have accents", pack.accents.isNotEmpty())
            assertTrue(
                "Pack ${pack.id} default_accent must be in accents",
                pack.defaultAccent in pack.accents,
            )

            for (accent in pack.accents) {
                val resolved = ThemeResolver.resolve(pack, accent)
                val expectedAccentColor = ThemeResolver.parseHexColor(
                    requireNotNull(pack.palette[accent]) {
                        "Accent '$accent' missing from palette of ${pack.id}"
                    },
                )
                assertEquals(
                    "Pack ${pack.id} primary should match accent '$accent'",
                    expectedAccentColor,
                    resolved.primary,
                )

                val scheme = resolved.toColorScheme(isDark = pack.dark)
                assertEquals(resolved.primary, scheme.primary)
                assertEquals(resolved.onPrimary, scheme.onPrimary)
                assertEquals(resolved.primaryContainer, scheme.primaryContainer)
                assertEquals(resolved.onPrimaryContainer, scheme.onPrimaryContainer)
                assertEquals(resolved.secondary, scheme.secondary)
                assertEquals(resolved.tertiary, scheme.tertiary)
                assertEquals(resolved.background, scheme.background)
                assertEquals(resolved.surface, scheme.surface)
                assertEquals(resolved.surfaceDim, scheme.surfaceDim)
                assertEquals(resolved.surfaceBright, scheme.surfaceBright)
                assertEquals(resolved.surfaceContainerLowest, scheme.surfaceContainerLowest)
                assertEquals(resolved.surfaceContainerLow, scheme.surfaceContainerLow)
                assertEquals(resolved.surfaceContainer, scheme.surfaceContainer)
                assertEquals(resolved.surfaceContainerHigh, scheme.surfaceContainerHigh)
                assertEquals(resolved.surfaceContainerHighest, scheme.surfaceContainerHighest)
                assertEquals(resolved.inverseSurface, scheme.inverseSurface)
                assertEquals(resolved.inverseOnSurface, scheme.inverseOnSurface)
                assertEquals(resolved.inversePrimary, scheme.inversePrimary)
                assertEquals(resolved.outline, scheme.outline)
                assertEquals(resolved.outlineVariant, scheme.outlineVariant)
                assertEquals(resolved.scrim, scheme.scrim)
                assertEquals(resolved.error, scheme.error)
                assertEquals(resolved.errorContainer, scheme.errorContainer)
            }
        }
    }

    @Test
    fun resolve_unknownPaletteNameThrowsClearError() {
        val mochaFile = File(bundledPacksDir(), "catppuccin-mocha.json")
        val mocha = ThemeRepository.parsePack(mochaFile.readText())
        val broken = mocha.copy(
            roles = mocha.roles.copy(
                background = ColorRef.Palette("does_not_exist"),
            ),
        )

        val ex = assertThrows(ThemeResolutionException::class.java) {
            ThemeResolver.resolve(broken)
        }
        assertNotNull(ex.message)
        assertTrue(
            "Error message should mention unknown palette name, got: ${ex.message}",
            ex.message!!.contains("does_not_exist"),
        )
        assertTrue(
            "Error message should mention role name, got: ${ex.message}",
            ex.message!!.contains("background"),
        )
    }

    @Test
    fun resolve_unknownPaletteNameInsideMixThrowsClearError() {
        val mochaFile = File(bundledPacksDir(), "catppuccin-mocha.json")
        val mocha = ThemeRepository.parsePack(mochaFile.readText())
        val broken = mocha.copy(
            roles = mocha.roles.copy(
                primaryContainer = ColorRef.Mix(
                    refA = ColorRef.Palette("ghost_color"),
                    refB = ColorRef.Accent,
                    t = 0.3,
                ),
            ),
        )

        val ex = assertThrows(ThemeResolutionException::class.java) {
            ThemeResolver.resolve(broken)
        }
        assertTrue(ex.message!!.contains("ghost_color"))
    }

    @Test
    fun resolve_unknownAccentThrowsClearError() {
        val mochaFile = File(bundledPacksDir(), "catppuccin-mocha.json")
        val mocha = ThemeRepository.parsePack(mochaFile.readText())

        val ex = assertThrows(ThemeResolutionException::class.java) {
            ThemeResolver.resolve(mocha, accent = "chartreuse")
        }
        assertTrue(ex.message!!.contains("chartreuse"))
        assertFalse(mocha.accents.contains("chartreuse"))
    }

    private fun assertColorCloseToRgb(
        actual: Color,
        expectedR: Int,
        expectedG: Int,
        expectedB: Int,
        tolerance: Int,
    ) {
        val actualR = (actual.red * 255f).roundToInt()
        val actualG = (actual.green * 255f).roundToInt()
        val actualB = (actual.blue * 255f).roundToInt()
        assertTrue(
            "Expected R~$expectedR (±$tolerance), got $actualR",
            abs(actualR - expectedR) <= tolerance,
        )
        assertTrue(
            "Expected G~$expectedG (±$tolerance), got $actualG",
            abs(actualG - expectedG) <= tolerance,
        )
        assertTrue(
            "Expected B~$expectedB (±$tolerance), got $actualB",
            abs(actualB - expectedB) <= tolerance,
        )
    }
}
