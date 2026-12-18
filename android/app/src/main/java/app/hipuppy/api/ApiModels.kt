package app.hipuppy.api

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@OptIn(ExperimentalSerializationApi::class)
val HiPuppyJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    classDiscriminator = "kind"
}

// Common wire types -----------------------------------------------------------------------

@Serializable
data class ApiErrorBody(
    val error: String = "generic",
    val message: String = "",
)

@Serializable
data class OkResponse(
    val ok: Boolean = true,
)

@Serializable
data class PublicIdentityDto(
    val sign: String,
    val enc: String,
    val binding: String,
)

@Serializable
data class WrapDto(
    val unlocker: String,
    val credential: String? = null,
    val wrapped: String,
)

@Serializable
data class KeyBundleDto(
    @SerialName("account_id") val accountId: String,
    @SerialName("public_identity") val publicIdentity: PublicIdentityDto,
    @SerialName("sealed_identity") val sealedIdentity: String,
    val wraps: List<WrapDto>,
)

@Serializable
data class AccountBundleDto(
    val username: String,
    @SerialName("public_identity") val publicIdentity: PublicIdentityDto,
    @SerialName("sealed_identity") val sealedIdentity: String,
    @SerialName("recovery_pk") val recoveryPk: String,
    val wraps: List<WrapDto>,
    @SerialName("age_confirmed") val ageConfirmed: Boolean,
    @SerialName("terms_version") val termsVersion: Int,
    val platform: String = "android",
)

@Serializable
data class SessionOut(
    @SerialName("access_token") val accessToken: String,
    @SerialName("access_expires_at") val accessExpiresAt: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("refresh_expires_at") val refreshExpiresAt: String,
    @SerialName("session_id") val sessionId: String,
    val keys: KeyBundleDto,
)

@Serializable
data class TokensOut(
    @SerialName("access_token") val accessToken: String,
    @SerialName("access_expires_at") val accessExpiresAt: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("refresh_expires_at") val refreshExpiresAt: String,
)

@Serializable
data class SealedContextKeyDto(
    val enc: String,
    val ct: String,
    val sig: String,
)

// Auth endpoints --------------------------------------------------------------------------

@Serializable
data class PowOut(
    val challenge: String,
    val difficulty: Int,
)

@Serializable
data class PasswordSignupStartRequest(
    val email: String,
    @SerialName("registration_request") val registrationRequest: String,
)

@Serializable
data class TotpSetupDto(
    val secret: String,
    val uri: String,
)

@Serializable
data class PasswordSignupStartResponse(
    val ceremony: String,
    @SerialName("registration_response") val registrationResponse: String,
    val totp: TotpSetupDto,
)

@Serializable
data class PasswordSignupFinishRequest(
    val ceremony: String,
    @SerialName("registration_upload") val registrationUpload: String,
    @SerialName("totp_code") val totpCode: String,
    val account: JsonObject,
)

@Serializable
data class PasswordLoginStartRequest(
    val email: String,
    @SerialName("credential_request") val credentialRequest: String,
)

@Serializable
data class PasswordLoginStartResponse(
    val ceremony: String,
    @SerialName("credential_response") val credentialResponse: String,
)

@Serializable
data class PasswordLoginFinishRequest(
    val ceremony: String,
    @SerialName("credential_finalization") val credentialFinalization: String,
    @SerialName("totp_code") val totpCode: String,
    val platform: String = "android",
)

@Serializable
data class PasskeySignupStartRequest(
    val username: String,
    @SerialName("pow_challenge") val powChallenge: String,
    @SerialName("pow_nonce") val powNonce: Long,
)

@Serializable
data class PasskeyStartResponse(
    val ceremony: String,
    val options: JsonObject,
)

@Serializable
data class PasskeySignupFinishRequest(
    val ceremony: String,
    val credential: JsonObject,
    val account: JsonObject,
)

@Serializable
data class PasskeyLoginStartRequest(
    val username: String,
)

@Serializable
data class PasskeyLoginFinishRequest(
    val ceremony: String,
    val credential: JsonObject,
    val platform: String = "android",
)

@Serializable
data class OAuthSignInRequest(
    val provider: String,
    @SerialName("id_token") val idToken: String? = null,
    val code: String? = null,
    @SerialName("code_verifier") val codeVerifier: String? = null,
    @SerialName("redirect_uri") val redirectUri: String? = null,
    val platform: String = "android",
)

@Serializable
data class OAuthSignInResponse(
    val status: String,
    val session: SessionOut? = null,
    val ceremony: String? = null,
)

@Serializable
data class OAuthSignupRequest(
    val ceremony: String,
    val account: JsonObject,
)

@Serializable
data class RecoveryStartRequest(
    val username: String,
)

@Serializable
data class RecoveryStartResponse(
    val ceremony: String,
    val challenge: String,
)

@Serializable
data class RecoveryFinishRequest(
    val ceremony: String,
    val signature: String,
    val platform: String = "android",
)

@Serializable
data class RefreshRequest(
    @SerialName("refresh_token") val refreshToken: String,
)

// Me endpoints ----------------------------------------------------------------------------

@Serializable
data class LoginMethodsDto(
    val password: Boolean,
    val passkeys: Int,
    val oauth: List<String> = emptyList(),
)

@Serializable
data class MeOut(
    @SerialName("account_id") val accountId: String,
    val username: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("public_identity") val publicIdentity: PublicIdentityDto,
    @SerialName("sealed_profile") val sealedProfile: String? = null,
    val login: LoginMethodsDto,
)

@Serializable
data class DeleteMeRequest(
    val confirm: String,
)

@Serializable
data class SetUsernameRequest(
    val username: String,
)

@Serializable
data class SetProfileRequest(
    @SerialName("sealed_profile") val sealedProfile: String?,
)

@Serializable
data class DeleteWrapRequest(
    val unlocker: String,
    val credential: String? = null,
)

@Serializable
data class RotateRecoveryRequest(
    @SerialName("recovery_pk") val recoveryPk: String,
    val wrap: JsonObject,
)

@Serializable
data class PasswordChangeStartRequest(
    @SerialName("registration_request") val registrationRequest: String,
)

@Serializable
data class PasswordChangeStartResponse(
    val ceremony: String,
    @SerialName("registration_response") val registrationResponse: String,
)

@Serializable
data class PasswordChangeFinishRequest(
    val ceremony: String,
    @SerialName("registration_upload") val registrationUpload: String,
    val wrap: JsonObject,
    @SerialName("sign_out_others") val signOutOthers: Boolean = false,
)

@Serializable
data class PasskeyAddFinishRequest(
    val ceremony: String,
    val credential: JsonObject,
)

@Serializable
data class PasskeyAddFinishResponse(
    val id: String,
    val credential: String,
)

@Serializable
data class PasskeyOut(
    val id: String,
    val credential: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("last_used_at") val lastUsedAt: String? = null,
)

@Serializable
data class OAuthLinkRequest(
    val provider: String,
    @SerialName("id_token") val idToken: String? = null,
    val code: String? = null,
    @SerialName("code_verifier") val codeVerifier: String? = null,
    @SerialName("redirect_uri") val redirectUri: String? = null,
)

@Serializable
data class SessionInfoDto(
    val id: String,
    val platform: String,
    val current: Boolean,
    @SerialName("created_at") val createdAt: String,
    @SerialName("last_seen_at") val lastSeenAt: String,
)

@Serializable
data class NoticeOut(
    val id: String,
    val kind: String,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class PersonOut(
    @SerialName("account_id") val accountId: String,
    val username: String,
    @SerialName("public_identity") val publicIdentity: PublicIdentityDto,
)

// Requests & Contexts ---------------------------------------------------------------------

@Serializable
data class RequestOut(
    val id: String,
    val direction: String,
    @SerialName("from_account") val fromAccount: String,
    @SerialName("from_username") val fromUsername: String? = null,
    @SerialName("to_account") val toAccount: String,
    @SerialName("to_username") val toUsername: String? = null,
    @SerialName("from_role") val fromRole: String,
    val status: String,
    @SerialName("sealed_body") val sealedBody: String? = null,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class CreateRequestBody(
    @SerialName("to_username") val toUsername: String,
    val role: String,
    @SerialName("sealed_body") val sealedBody: String? = null,
)

@Serializable
data class AcceptRequestBody(
    @SerialName("context_id") val contextId: String,
    val tz: String,
    @SerialName("key_for_me") val keyForMe: SealedContextKeyDto,
    @SerialName("key_for_them") val keyForThem: SealedContextKeyDto,
)

@Serializable
data class PartnerOut(
    @SerialName("account_id") val accountId: String,
    val username: String? = null,
    @SerialName("public_identity") val publicIdentity: PublicIdentityDto,
)

@Serializable
data class ContextOut(
    val id: String,
    val role: String,
    @SerialName("dom_id") val domId: String,
    @SerialName("sub_id") val subId: String,
    val partner: PartnerOut? = null,
    val status: String,
    val tz: String,
    val balance: Long,
    @SerialName("created_at") val createdAt: String,
    @SerialName("paused_at") val pausedAt: String? = null,
    @SerialName("sealed_key") val sealedKey: SealedContextKeyDto? = null,
    @SerialName("key_sealer_id") val keySealerId: String,
    @SerialName("sealed_meta") val sealedMeta: String? = null,
    @SerialName("meta_version") val metaVersion: Int = 0,
    @SerialName("sealed_limits") val sealedLimits: String? = null,
    @SerialName("limits_version") val limitsVersion: Int = 0,
    @SerialName("limits_ack_version") val limitsAckVersion: Int = 0,
) {
    val isDom: Boolean get() = role == "dom" || role == "solo"
    val isSub: Boolean get() = role == "sub" || role == "solo"
    val isSolo: Boolean get() = role == "solo"
    val isPaused: Boolean get() = status == "paused"
}

@Serializable
data class CreateSoloRequest(
    val id: String,
    val tz: String,
    val key: SealedContextKeyDto,
)

@Serializable
data class VersionedSealedRequest(
    val sealed: String,
    @SerialName("base_version") val baseVersion: Int,
)

@Serializable
data class VersionOut(
    val version: Int,
)

@Serializable
data class SetTzRequest(
    val tz: String,
)

@Serializable
data class AckLimitsRequest(
    val version: Int,
)

@Serializable
data class CheckInCreateRequest(
    val id: String,
    @SerialName("sealed_body") val sealedBody: String,
)

@Serializable
data class CheckInOut(
    val id: String,
    @SerialName("account_id") val accountId: String,
    @SerialName("sealed_body") val sealedBody: String,
    @SerialName("created_at") val createdAt: String,
)

// Rules & Schedule ------------------------------------------------------------------------

@Serializable
enum class WeekStart {
    @SerialName("monday") MONDAY,
    @SerialName("sunday") SUNDAY,
    @SerialName("saturday") SATURDAY,
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("kind")
sealed class Period {
    @Serializable
    @SerialName("none")
    data object None : Period()

    @Serializable
    @SerialName("daily")
    data object Daily : Period()

    @Serializable
    @SerialName("weekly")
    data class Weekly(
        @SerialName("week_start") val weekStart: WeekStart = WeekStart.MONDAY,
    ) : Period()

    @Serializable
    @SerialName("monthly")
    data object Monthly : Period()

    @Serializable
    @SerialName("every_n_days")
    data class EveryNDays(
        val n: Int,
        val anchor: String,
    ) : Period()
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("kind")
sealed class Goal {
    @Serializable
    @SerialName("none")
    data object None : Goal()

    @Serializable
    @SerialName("at_least")
    data class AtLeast(val count: Int) : Goal()

    @Serializable
    @SerialName("at_most")
    data class AtMost(val count: Int) : Goal()
}

@Serializable
enum class ProofRequirement {
    @SerialName("none") NONE,
    @SerialName("optional") OPTIONAL,
    @SerialName("required") REQUIRED,
}

@Serializable
enum class Marker {
    @SerialName("sub") SUB,
    @SerialName("dom") DOM,
    @SerialName("either") EITHER,
}

@Serializable
data class ActionRule(
    val period: Period = Period.None,
    val goal: Goal = Goal.None,
    @SerialName("per_completion") val perCompletion: Int = 1,
    @SerialName("period_success") val periodSuccess: Int = 0,
    @SerialName("period_fail") val periodFail: Int = 0,
    @SerialName("cap_per_period") val capPerPeriod: Int? = null,
    val proof: ProofRequirement = ProofRequirement.NONE,
    val marker: Marker = Marker.SUB,
)

@Serializable
data class RewardRule(
    val cost: Long,
    @SerialName("max_claims") val maxClaims: Int? = null,
)

// Actions, Completions, Rewards, Redemptions, Ledger --------------------------------------

@Serializable
data class ActionProgressDto(
    @SerialName("period_key") val periodKey: String,
    @SerialName("starts_at") val startsAt: String? = null,
    @SerialName("ends_at") val endsAt: String? = null,
    val count: Long,
    @SerialName("can_complete") val canComplete: Boolean,
)

@Serializable
data class ActionOut(
    val id: String,
    val rule: ActionRule,
    @SerialName("sealed_body") val sealedBody: String,
    val active: Boolean,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    val current: ActionProgressDto,
    val streak: Long,
)

@Serializable
data class CreateActionRequest(
    val id: String,
    val rule: ActionRule,
    @SerialName("sealed_body") val sealedBody: String,
)

@Serializable
data class UpdateActionRequest(
    val rule: ActionRule? = null,
    @SerialName("sealed_body") val sealedBody: String? = null,
    val active: Boolean? = null,
)

@Serializable
data class ActionCloseOut(
    @SerialName("period_key") val periodKey: String,
    val outcome: String,
    val count: Int,
    val delta: Int,
    @SerialName("closed_at") val closedAt: String,
)

@Serializable
data class CompletionOut(
    val id: String,
    @SerialName("action_id") val actionId: String,
    @SerialName("period_key") val periodKey: String,
    @SerialName("marked_by") val markedBy: String? = null,
    val points: Int,
    @SerialName("has_proof") val hasProof: Boolean,
    @SerialName("sealed_body") val sealedBody: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("voided_at") val voidedAt: String? = null,
    @SerialName("sealed_void_reason") val sealedVoidReason: String? = null,
)

@Serializable
data class CreateCompletionRequest(
    val id: String,
    @SerialName("action_id") val actionId: String,
    @SerialName("sealed_body") val sealedBody: String? = null,
    @SerialName("has_proof") val hasProof: Boolean = false,
)

@Serializable
data class CreateCompletionResponse(
    val completion: CompletionOut,
    val balance: Long,
    @SerialName("period_count") val periodCount: Long,
)

@Serializable
data class SealedReasonRequest(
    @SerialName("sealed_reason") val sealedReason: String? = null,
)

@Serializable
data class BalanceOut(
    val balance: Long,
)

@Serializable
data class RewardOut(
    val id: String,
    val cost: Long,
    @SerialName("max_claims") val maxClaims: Int? = null,
    @SerialName("claimed_count") val claimedCount: Int,
    val active: Boolean,
    @SerialName("sealed_body") val sealedBody: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
data class CreateRewardRequest(
    val id: String,
    val cost: Long,
    @SerialName("max_claims") val maxClaims: Int? = null,
    @SerialName("sealed_body") val sealedBody: String,
)

@Serializable
data class RedemptionOut(
    val id: String,
    @SerialName("reward_id") val rewardId: String,
    val cost: Long,
    val status: String,
    @SerialName("sealed_body") val sealedBody: String? = null,
    @SerialName("sealed_reason") val sealedReason: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("resolved_at") val resolvedAt: String? = null,
)

@Serializable
data class CreateRedemptionRequest(
    val id: String,
    @SerialName("reward_id") val rewardId: String,
    @SerialName("sealed_body") val sealedBody: String? = null,
)

@Serializable
data class CreateRedemptionResponse(
    val redemption: RedemptionOut,
    val balance: Long,
)

@Serializable
data class LedgerOut(
    val id: String,
    val delta: Long,
    val reason: String,
    @SerialName("ref_id") val refId: String? = null,
    @SerialName("sealed_note") val sealedNote: String? = null,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class AdjustLedgerRequest(
    val delta: Long,
    @SerialName("sealed_note") val sealedNote: String? = null,
    @SerialName("idempotency_key") val idempotencyKey: String,
)

// Blobs & Safety --------------------------------------------------------------------------

@Serializable
data class BlobTicketsRequest(
    val count: Int,
)

@Serializable
data class BlobTicketsResponse(
    val tickets: List<String>,
)

@Serializable
data class BlobUploadResponse(
    val id: String,
    @SerialName("delete_token") val deleteToken: String,
    @SerialName("expires_in_days") val expiresInDays: Int,
)

@Serializable
data class ReportRequest(
    val username: String? = null,
    val category: String,
    @SerialName("sealed_evidence") val sealedEvidence: String? = null,
)

@Serializable
data class ModerationKeyResponse(
    val key: String? = null,
)

// Encrypted Payloads (crates/model/src/payloads.rs) ---------------------------------------

@Serializable
data class Species(
    val kind: String = "puppy",
    val custom: String? = null,
) {
    companion object {
        val PUPPY = Species("puppy")
        val KITTY = Species("kitty")
        val BUNNY = Species("bunny")
        val FOX = Species("fox")
        val WOLF = Species("wolf")
        val MOUSE = Species("mouse")
        val PONY = Species("pony")
        val DRAGON = Species("dragon")
        fun custom(name: String) = Species("custom", name)

        val BUILTIN_KINDS = listOf("puppy", "kitty", "bunny", "fox", "wolf", "mouse", "pony", "dragon")
    }
}

@Serializable
data class BlobRef(
    val id: String,
    val key: String,
    @SerialName("delete_token") val deleteToken: String? = null,
    val mime: String,
    val len: Long,
)

@Serializable
data class ProfilePayload(
    val v: Int = 1,
    @SerialName("display_name") val displayName: String? = null,
    val pronouns: String? = null,
    val species: Species = Species.PUPPY,
    val bio: String? = null,
    val avatar: BlobRef? = null,
)

@Serializable
data class ContextMetaPayload(
    val v: Int = 1,
    @SerialName("points_name") val pointsName: String? = null,
    @SerialName("points_name_one") val pointsNameOne: String? = null,
    @SerialName("points_glyph") val pointsGlyph: String? = null,
    @SerialName("pet_name") val petName: String? = null,
    @SerialName("dom_title") val domTitle: String? = null,
    val praise: String? = null,
    @SerialName("sub_species") val subSpecies: Species = Species.PUPPY,
    @SerialName("dom_profile") val domProfile: ProfilePayload? = null,
    @SerialName("sub_profile") val subProfile: ProfilePayload? = null,
)

@Serializable
data class LimitsPayload(
    val v: Int = 1,
    val hard: List<String> = emptyList(),
    val soft: List<String> = emptyList(),
    val notes: String? = null,
)

@Serializable
data class ActionBodyPayload(
    val v: Int = 1,
    val title: String = "",
    val description: String? = null,
    val icon: String? = null,
    val reminders: List<String> = emptyList(),
)

@Serializable
data class RewardBodyPayload(
    val v: Int = 1,
    val title: String = "",
    val description: String? = null,
    val icon: String? = null,
)

@Serializable
data class CompletionBodyPayload(
    val v: Int = 1,
    val note: String? = null,
    val proof: List<BlobRef> = emptyList(),
)

@Serializable
data class ReasonBodyPayload(
    val v: Int = 1,
    val reason: String? = null,
)

@Serializable
data class RedemptionBodyPayload(
    val v: Int = 1,
    val note: String? = null,
)

@Serializable
enum class Mood {
    @SerialName("great") GREAT,
    @SerialName("good") GOOD,
    @SerialName("okay") OKAY,
    @SerialName("wobbly") WOBBLY,
    @SerialName("need_care") NEED_CARE,
}

@Serializable
data class CheckInBodyPayload(
    val v: Int = 1,
    val mood: Mood,
    val note: String? = null,
)

@Serializable
data class RequestBodyPayload(
    val v: Int = 1,
    val message: String? = null,
)

@Serializable
data class LedgerNotePayload(
    val v: Int = 1,
    val note: String? = null,
)

// Export wrapper shape (raw JsonElement used for flexible decryption)
@Serializable
data class RawExportContext(
    val context: ContextOut,
    val actions: List<ActionOut> = emptyList(),
    val completions: List<CompletionOut> = emptyList(),
    val rewards: List<RewardOut> = emptyList(),
    val redemptions: List<RedemptionOut> = emptyList(),
    val ledger: List<LedgerOut> = emptyList(),
    val checkins: List<CheckInOut> = emptyList(),
)

@Serializable
data class RawExportResponse(
    val format: String = "hipuppy-export-v1",
    @SerialName("exported_at") val exportedAt: String = "",
    val note: String = "",
    val account: MeOut,
    val keys: KeyBundleDto,
    val sessions: List<SessionInfoDto> = emptyList(),
    val blocked: List<String> = emptyList(),
    val requests: List<RequestOut> = emptyList(),
    val contexts: List<RawExportContext> = emptyList(),
)

// Helper for arbitrary JSON export
typealias JsonMap = Map<String, JsonElement>
