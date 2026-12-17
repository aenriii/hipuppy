package app.hipuppy.theme

import android.content.res.AssetManager
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Loads and caches [ThemePack] definitions from bundled Android assets (`themes/` JSON files)
 * and external files (for future user-imported themepacks).
 */
class ThemeRepository(
    private val assetManager: AssetManager,
) {
    private val cache = ConcurrentHashMap<String, ThemePack>()
    @Volatile
    private var bundledLoaded = false

    /**
     * Loads all bundled `.json` themepacks from `assets/themes/` and caches them by pack [ThemePack.id].
     */
    fun loadBundledPacks(): List<ThemePack> {
        if (!bundledLoaded) {
            synchronized(this) {
                if (!bundledLoaded) {
                    val files = assetManager.list(BUNDLED_ASSET_DIR).orEmpty()
                        .filter { it.endsWith(".json") }
                        .sorted()
                    for (fileName in files) {
                        val json = assetManager.open("$BUNDLED_ASSET_DIR/$fileName")
                            .bufferedReader()
                            .use { it.readText() }
                        val pack = parsePack(json)
                        cache[pack.id] = pack
                    }
                    bundledLoaded = true
                }
            }
        }
        return allCachedPacks()
    }

    /**
     * Loads a themepack from a [File] on disk and adds it to the in-memory cache.
     */
    fun loadPackFromFile(file: File): ThemePack {
        val pack = parsePack(file.readText())
        cache[pack.id] = pack
        return pack
    }

    /**
     * Returns a cached pack by [packId], lazily loading bundled packs if needed.
     */
    fun getPack(packId: String): ThemePack? {
        cache[packId]?.let { return it }
        if (!bundledLoaded) {
            loadBundledPacks()
        }
        return cache[packId]
    }

    /**
     * Returns all currently cached packs in a deterministic display order
     * (Catppuccin Latte, Frappé, Macchiato, Mocha first, followed by any others by name).
     */
    fun allCachedPacks(): List<ThemePack> = cache.values.sortedWith(
        compareBy<ThemePack>(
            { BUNDLED_ORDER.indexOf(it.id).let { idx -> if (idx == -1) Int.MAX_VALUE else idx } },
            { it.name.lowercase() },
        ),
    )

    companion object {
        const val BUNDLED_ASSET_DIR = "themes"
        const val DEFAULT_LIGHT_PACK_ID = "catppuccin-latte"
        const val DEFAULT_DARK_PACK_ID = "catppuccin-mocha"
        const val DEFAULT_ACCENT = "mauve"

        private val BUNDLED_ORDER = listOf(
            "catppuccin-latte",
            "catppuccin-frappe",
            "catppuccin-macchiato",
            "catppuccin-mocha",
        )

        fun parsePack(jsonString: String): ThemePack =
            ThemePackJson.instance.decodeFromString(ThemePack.serializer(), jsonString)
    }
}
