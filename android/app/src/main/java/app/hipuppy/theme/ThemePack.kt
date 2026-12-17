package app.hipuppy.theme

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Shared JSON parser configured for hi puppy! v1 themepacks.
 */
object ThemePackJson {
    val instance: Json = Json {
        ignoreUnknownKeys = false
        isLenient = false
        encodeDefaults = false
    }
}

/**
 * A parsed hi puppy! v1 themepack (`themes/schema.json`).
 */
@Serializable
data class ThemePack(
    @SerialName("\$schema")
    val schema: String? = null,
    val format: Int,
    val id: String,
    val name: String,
    val author: String,
    val license: String,
    val homepage: String? = null,
    val version: String,
    val dark: Boolean,
    val palette: Map<String, String>,
    val accents: List<String>,
    @SerialName("default_accent")
    val defaultAccent: String,
    val roles: ThemeRoles,
)

/**
 * All 40 required semantic UI roles in a v1 themepack.
 */
@Serializable
data class ThemeRoles(
    // Surfaces & neutrals (17)
    val background: ColorRef,
    @SerialName("on_background")
    val onBackground: ColorRef,
    val surface: ColorRef,
    @SerialName("surface_dim")
    val surfaceDim: ColorRef,
    @SerialName("surface_bright")
    val surfaceBright: ColorRef,
    @SerialName("surface_container_lowest")
    val surfaceContainerLowest: ColorRef,
    @SerialName("surface_container_low")
    val surfaceContainerLow: ColorRef,
    @SerialName("surface_container")
    val surfaceContainer: ColorRef,
    @SerialName("surface_container_high")
    val surfaceContainerHigh: ColorRef,
    @SerialName("surface_container_highest")
    val surfaceContainerHighest: ColorRef,
    @SerialName("on_surface")
    val onSurface: ColorRef,
    @SerialName("on_surface_variant")
    val onSurfaceVariant: ColorRef,
    val outline: ColorRef,
    @SerialName("outline_variant")
    val outlineVariant: ColorRef,
    @SerialName("inverse_surface")
    val inverseSurface: ColorRef,
    @SerialName("inverse_on_surface")
    val inverseOnSurface: ColorRef,
    @SerialName("inverse_primary")
    val inversePrimary: ColorRef,

    // Accents & containers (12)
    val primary: ColorRef,
    @SerialName("on_primary")
    val onPrimary: ColorRef,
    @SerialName("primary_container")
    val primaryContainer: ColorRef,
    @SerialName("on_primary_container")
    val onPrimaryContainer: ColorRef,
    val secondary: ColorRef,
    @SerialName("on_secondary")
    val onSecondary: ColorRef,
    @SerialName("secondary_container")
    val secondaryContainer: ColorRef,
    @SerialName("on_secondary_container")
    val onSecondaryContainer: ColorRef,
    val tertiary: ColorRef,
    @SerialName("on_tertiary")
    val onTertiary: ColorRef,
    @SerialName("tertiary_container")
    val tertiaryContainer: ColorRef,
    @SerialName("on_tertiary_container")
    val onTertiaryContainer: ColorRef,

    // Status, rewards & effects (11)
    val error: ColorRef,
    @SerialName("on_error")
    val onError: ColorRef,
    @SerialName("error_container")
    val errorContainer: ColorRef,
    @SerialName("on_error_container")
    val onErrorContainer: ColorRef,
    val success: ColorRef,
    @SerialName("on_success")
    val onSuccess: ColorRef,
    val warning: ColorRef,
    @SerialName("on_warning")
    val onWarning: ColorRef,
    val points: ColorRef,
    val scrim: ColorRef,
    val shadow: ColorRef,
)

/**
 * A color reference inside a themepack's `roles` map:
 * - [Hex]: 6-digit `#rrggbb` literal
 * - [Palette]: palette color name
 * - [Accent]: `"$accent"` user-selected accent token
 * - [Mix]: `{"mix": [refA, refB, t]}` linear sRGB interpolation (non-nested)
 */
@Serializable(with = ColorRefSerializer::class)
sealed interface ColorRef {

    /**
     * Non-nested string color reference permitted inside a [Mix].
     */
    sealed interface StringRef : ColorRef

    data class Hex(val value: String) : StringRef {
        init {
            require(HEX_REGEX.matches(value)) {
                "Invalid hex color literal '$value' (expected #rrggbb)"
            }
        }
    }

    data class Palette(val name: String) : StringRef {
        init {
            require(PALETTE_NAME_REGEX.matches(name)) {
                "Invalid palette color name '$name'"
            }
        }
    }

    data object Accent : StringRef

    data class Mix(
        val refA: StringRef,
        val refB: StringRef,
        val t: Double,
    ) : ColorRef {
        init {
            require(!t.isNaN() && t in 0.0..1.0) {
                "Mix factor t must be in [0.0, 1.0], got $t"
            }
        }
    }

    companion object {
        const val ACCENT_TOKEN = "\$accent"
        val HEX_REGEX = Regex("^#[0-9a-fA-F]{6}$")
        val PALETTE_NAME_REGEX = Regex("^[a-z][a-z0-9_]{0,31}$")
    }
}

object ColorRefSerializer : KSerializer<ColorRef> {
    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("app.hipuppy.theme.ColorRef")

    override fun deserialize(decoder: Decoder): ColorRef {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("ColorRef can only be deserialized from JSON")
        return decodeElement(jsonDecoder.decodeJsonElement())
    }

    override fun serialize(encoder: Encoder, value: ColorRef) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("ColorRef can only be serialized to JSON")
        jsonEncoder.encodeJsonElement(encodeElement(value))
    }

    private fun decodeElement(element: JsonElement): ColorRef = when (element) {
        is JsonPrimitive -> {
            if (!element.isString) {
                throw SerializationException("Expected string or mix object for ColorRef, got $element")
            }
            parseStringRef(element.content)
        }

        is JsonObject -> {
            if (element.keys != setOf("mix")) {
                throw SerializationException(
                    "Mix ColorRef object must contain only the 'mix' key, got keys: ${element.keys}",
                )
            }
            val mixArray = element["mix"] as? JsonArray
                ?: throw SerializationException("'mix' value must be a 3-element JSON array")
            if (mixArray.size != 3) {
                throw SerializationException(
                    "'mix' array must contain exactly 3 elements [refA, refB, t], got ${mixArray.size}",
                )
            }

            val refAElem = mixArray[0] as? JsonPrimitive
                ?: throw SerializationException("mix[0] must be a string color reference (nested mixes are not allowed)")
            if (!refAElem.isString) {
                throw SerializationException("mix[0] must be a string color reference, got $refAElem")
            }

            val refBElem = mixArray[1] as? JsonPrimitive
                ?: throw SerializationException("mix[1] must be a string color reference (nested mixes are not allowed)")
            if (!refBElem.isString) {
                throw SerializationException("mix[1] must be a string color reference, got $refBElem")
            }

            val tElem = mixArray[2] as? JsonPrimitive
                ?: throw SerializationException("mix[2] must be a number in [0, 1]")
            if (tElem.isString) {
                throw SerializationException("mix[2] must be a number, not a string: $tElem")
            }
            val t = tElem.doubleOrNull
                ?: throw SerializationException("mix[2] must be a valid number, got $tElem")
            if (t.isNaN() || t < 0.0 || t > 1.0) {
                throw SerializationException("mix[2] must be within [0, 1], got $t")
            }

            ColorRef.Mix(
                refA = parseStringRef(refAElem.content),
                refB = parseStringRef(refBElem.content),
                t = t,
            )
        }

        else -> throw SerializationException("Unexpected JSON element for ColorRef: $element")
    }

    private fun parseStringRef(raw: String): ColorRef.StringRef = when {
        raw == ColorRef.ACCENT_TOKEN -> ColorRef.Accent
        raw.startsWith("#") -> {
            if (!ColorRef.HEX_REGEX.matches(raw)) {
                throw SerializationException("Invalid hex color reference '$raw' (expected #rrggbb)")
            }
            ColorRef.Hex(raw)
        }

        ColorRef.PALETTE_NAME_REGEX.matches(raw) -> ColorRef.Palette(raw)
        else -> throw SerializationException(
            "Invalid color reference '$raw': expected #rrggbb, palette name, or '${ColorRef.ACCENT_TOKEN}'",
        )
    }

    private fun encodeElement(ref: ColorRef): JsonElement = when (ref) {
        is ColorRef.Hex -> JsonPrimitive(ref.value)
        is ColorRef.Palette -> JsonPrimitive(ref.name)
        ColorRef.Accent -> JsonPrimitive(ColorRef.ACCENT_TOKEN)
        is ColorRef.Mix -> JsonObject(
            mapOf(
                "mix" to JsonArray(
                    listOf(
                        encodeElement(ref.refA),
                        encodeElement(ref.refB),
                        JsonPrimitive(ref.t),
                    ),
                ),
            ),
        )
    }
}
