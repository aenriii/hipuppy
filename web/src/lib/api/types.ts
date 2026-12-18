// Wire DTOs and Encrypted Payloads matching docs/api.md, crates/model/src/payloads.rs,
// crates/model/src/rules.rs, and crates/api/src/admin.rs.

export interface ApiErrorBody {
	error?: string;
	message?: string;
}

export interface OkResponse {
	ok: boolean;
}

export interface PublicIdentityDto {
	sign: string;
	enc: string;
	binding: string;
}

export interface WrapDto {
	unlocker: 'password' | 'passkey' | 'recovery' | string;
	credential?: string | null;
	wrapped: string;
}

export interface KeyBundleDto {
	account_id: string;
	public_identity: PublicIdentityDto;
	sealed_identity: string;
	wraps: WrapDto[];
}

export interface SessionOut {
	access_token: string;
	access_expires_at: string;
	refresh_token: string;
	refresh_expires_at: string;
	session_id: string;
	keys: KeyBundleDto;
}

export interface TokensOut {
	access_token: string;
	access_expires_at: string;
	refresh_token: string;
	refresh_expires_at: string;
}

export interface SealedContextKeyDto {
	enc: string;
	ct: string;
	sig: string;
}

// Auth endpoints --------------------------------------------------------------------------

export interface PowOut {
	challenge: string;
	difficulty: number;
}

export interface TotpSetupDto {
	secret: string;
	uri: string;
}

export interface PasswordSignupStartResponse {
	ceremony: string;
	registration_response: string;
	totp: TotpSetupDto;
}

export interface PasswordLoginStartResponse {
	ceremony: string;
	credential_response: string;
}

export interface PasskeyStartResponse {
	ceremony: string;
	options: Record<string, unknown>;
}

export interface RecoveryStartResponse {
	ceremony: string;
	challenge: string;
}

// Me endpoints ----------------------------------------------------------------------------

export interface LoginMethodsDto {
	password: boolean;
	passkeys: number;
	oauth: string[];
}

export interface MeOut {
	account_id: string;
	username: string | null;
	created_at: string;
	public_identity: PublicIdentityDto;
	sealed_profile: string | null;
	login: LoginMethodsDto;
}

export interface PasswordChangeStartResponse {
	ceremony: string;
	registration_response: string;
}

export interface PasskeyOut {
	id: string;
	credential: string;
	created_at: string;
	last_used_at: string | null;
}

export interface PasskeyAddFinishResponse {
	id: string;
	credential: string;
}

export interface SessionInfoDto {
	id: string;
	platform: string;
	current: boolean;
	created_at: string;
	last_seen_at: string;
}

export interface NoticeOut {
	id: string;
	kind: string;
	created_at: string;
}

export interface PersonOut {
	account_id: string;
	username: string;
	public_identity: PublicIdentityDto;
}

// Requests & Contexts ---------------------------------------------------------------------

export interface RequestOut {
	id: string;
	direction: 'incoming' | 'outgoing' | string;
	from_account: string;
	from_username: string | null;
	to_account: string;
	to_username: string | null;
	from_role: 'dom' | 'sub' | string;
	status: string;
	sealed_body: string | null;
	created_at: string;
}

export interface PartnerOut {
	account_id: string;
	username: string | null;
	public_identity: PublicIdentityDto;
}

export interface ContextOut {
	id: string;
	role: 'dom' | 'sub' | 'solo';
	dom_id: string;
	sub_id: string;
	partner: PartnerOut | null;
	status: 'active' | 'paused' | 'ended' | string;
	tz: string;
	balance: number;
	created_at: string;
	paused_at: string | null;
	sealed_key: SealedContextKeyDto | null;
	key_sealer_id: string;
	sealed_meta: string | null;
	meta_version: number;
	sealed_limits: string | null;
	limits_version: number;
	limits_ack_version: number;
}

export function isContextDom(ctx: ContextOut): boolean {
	return ctx.role === 'dom' || ctx.role === 'solo';
}

export function isContextSub(ctx: ContextOut): boolean {
	return ctx.role === 'sub' || ctx.role === 'solo';
}

export function isContextSolo(ctx: ContextOut): boolean {
	return ctx.role === 'solo';
}

export function isContextPaused(ctx: ContextOut): boolean {
	return ctx.status === 'paused';
}

export interface VersionOut {
	version: number;
}

export interface CheckInOut {
	id: string;
	account_id: string;
	sealed_body: string;
	created_at: string;
}

// Rules & Schedule ------------------------------------------------------------------------

export type WeekStart = 'monday' | 'sunday' | 'saturday';

export type Period =
	| { kind: 'none' }
	| { kind: 'daily' }
	| { kind: 'weekly'; week_start: WeekStart }
	| { kind: 'monthly' }
	| { kind: 'every_n_days'; n: number; anchor: string };

export type Goal =
	| { kind: 'none' }
	| { kind: 'at_least'; count: number }
	| { kind: 'at_most'; count: number };

export type ProofRequirement = 'none' | 'optional' | 'required';
export type Marker = 'sub' | 'dom' | 'either';

export interface ActionRule {
	period: Period;
	goal: Goal;
	per_completion: number;
	period_success: number;
	period_fail: number;
	cap_per_period: number | null;
	proof: ProofRequirement;
	marker: Marker;
}

export interface RewardRule {
	cost: number;
	max_claims: number | null;
}

// Actions, Completions, Rewards, Redemptions, Ledger --------------------------------------

export interface ActionProgressDto {
	period_key: string;
	starts_at: string | null;
	ends_at: string | null;
	count: number;
	can_complete: boolean;
}

export interface ActionOut {
	id: string;
	rule: ActionRule;
	sealed_body: string;
	active: boolean;
	created_at: string;
	updated_at: string;
	current: ActionProgressDto;
	streak: number;
}

export interface ActionCloseOut {
	period_key: string;
	outcome: 'success' | 'fail' | 'neutral' | string;
	count: number;
	delta: number;
	closed_at: string;
}

export interface CompletionOut {
	id: string;
	action_id: string;
	period_key: string;
	marked_by: string | null;
	points: number;
	has_proof: boolean;
	sealed_body: string | null;
	created_at: string;
	voided_at: string | null;
	sealed_void_reason: string | null;
}

export interface CreateCompletionResponse {
	completion: CompletionOut;
	balance: number;
	period_count: number;
}

export interface BalanceOut {
	balance: number;
}

export interface RewardOut {
	id: string;
	cost: number;
	max_claims: number | null;
	claimed_count: number;
	active: boolean;
	sealed_body: string;
	created_at: string;
	updated_at: string;
}

export interface RedemptionOut {
	id: string;
	reward_id: string;
	cost: number;
	status: 'claimed' | 'fulfilled' | 'declined' | string;
	sealed_body: string | null;
	sealed_reason: string | null;
	created_at: string;
	resolved_at: string | null;
}

export interface CreateRedemptionResponse {
	redemption: RedemptionOut;
	balance: number;
}

export interface LedgerOut {
	id: string;
	delta: number;
	reason:
		| 'completion'
		| 'void'
		| 'period_success'
		| 'period_fail'
		| 'redemption'
		| 'refund'
		| 'manual'
		| string;
	ref_id: string | null;
	sealed_note: string | null;
	created_at: string;
}

// Blobs & Safety --------------------------------------------------------------------------

export interface BlobTicketsResponse {
	tickets: string[];
}

export interface BlobUploadResponse {
	id: string;
	delete_token: string;
	expires_in_days: number;
}

export interface ModerationKeyResponse {
	key: string | null;
}

export type ReportCategory =
	| 'harassment'
	| 'underage'
	| 'non_consensual'
	| 'spam'
	| 'impersonation'
	| 'illegal'
	| 'other';

export const REPORT_CATEGORIES: ReportCategory[] = [
	'harassment',
	'underage',
	'non_consensual',
	'spam',
	'impersonation',
	'illegal',
	'other'
];

// Encrypted Payloads (crates/model/src/payloads.rs) ---------------------------------------

export const BUILTIN_SPECIES = [
	'puppy',
	'kitty',
	'bunny',
	'fox',
	'wolf',
	'mouse',
	'pony',
	'dragon'
] as const;

export type BuiltinSpeciesKind = (typeof BUILTIN_SPECIES)[number];

export type Species =
	| { kind: BuiltinSpeciesKind }
	| { kind: 'custom'; custom: string };

export interface BlobRef {
	id: string;
	key: string;
	delete_token?: string | null;
	mime: string;
	len: number;
}

export interface ProfilePayload {
	v: number;
	display_name?: string | null;
	pronouns?: string | null;
	species?: Species;
	bio?: string | null;
	avatar?: BlobRef | null;
}

export interface ContextMetaPayload {
	v: number;
	points_name?: string | null;
	points_name_one?: string | null;
	points_glyph?: string | null;
	pet_name?: string | null;
	dom_title?: string | null;
	praise?: string | null;
	sub_species?: Species;
	dom_profile?: ProfilePayload | null;
	sub_profile?: ProfilePayload | null;
}

export interface LimitsPayload {
	v: number;
	hard: string[];
	soft: string[];
	notes?: string | null;
}

export interface ActionBodyPayload {
	v: number;
	title: string;
	description?: string | null;
	icon?: string | null;
	reminders: string[];
}

export interface RewardBodyPayload {
	v: number;
	title: string;
	description?: string | null;
	icon?: string | null;
}

export interface CompletionBodyPayload {
	v: number;
	note?: string | null;
	proof: BlobRef[];
}

export interface ReasonBodyPayload {
	v: number;
	reason?: string | null;
}

export interface RedemptionBodyPayload {
	v: number;
	note?: string | null;
}

export type Mood = 'great' | 'good' | 'okay' | 'wobbly' | 'need_care';

export const MOODS: Mood[] = ['great', 'good', 'okay', 'wobbly', 'need_care'];

export interface CheckInBodyPayload {
	v: number;
	mood: Mood;
	note?: string | null;
}

export interface RequestBodyPayload {
	v: number;
	message?: string | null;
}

export interface LedgerNotePayload {
	v: number;
	note?: string | null;
}

// Export shape ----------------------------------------------------------------------------

export interface RawExportContext {
	context: ContextOut;
	actions: ActionOut[];
	completions: CompletionOut[];
	rewards: RewardOut[];
	redemptions: RedemptionOut[];
	ledger: LedgerOut[];
	checkins: CheckInOut[];
}

export interface RawExportResponse {
	format: string;
	exported_at: string;
	note?: string;
	account: MeOut;
	keys: KeyBundleDto;
	sessions: SessionInfoDto[];
	blocked: string[];
	requests: RequestOut[];
	contexts: RawExportContext[];
}

// Admin API (/admin/api) ------------------------------------------------------------------

export interface AdminMeOut {
	sub: string;
	name: string | null;
	moderation_key: string | null;
}

export interface AdminStatsOut {
	accounts: number;
	accounts_7d: number;
	contexts: number;
	solo_contexts: number;
	completions_7d: number;
	open_reports: number;
	blobs: number;
	blob_bytes: number;
}

export interface AdminReportOut {
	id: string;
	reported_id: string | null;
	reported_username: string | null;
	reported_banned: boolean;
	category: string;
	sealed_evidence: string | null;
	status: 'open' | 'actioned' | 'dismissed' | string;
	created_at: string;
	resolved_at: string | null;
	resolved_by: string | null;
}

export interface AdminAuditOut {
	id: string;
	admin_sub: string;
	action: string;
	target: string | null;
	details: unknown;
	created_at: string;
}
