import type { TokenPair } from '$lib/storage/types';
import { ApiError, NetworkError } from './errors';
import type {
	ActionCloseOut,
	ActionOut,
	ActionRule,
	ApiErrorBody,
	BalanceOut,
	BlobTicketsResponse,
	BlobUploadResponse,
	CheckInOut,
	CompletionOut,
	ContextOut,
	CreateCompletionResponse,
	CreateRedemptionResponse,
	KeyBundleDto,
	LedgerOut,
	MeOut,
	ModerationKeyResponse,
	NoticeOut,
	OkResponse,
	PasskeyAddFinishResponse,
	PasskeyOut,
	PasskeyStartResponse,
	PasswordChangeStartResponse,
	PasswordLoginStartResponse,
	PasswordSignupStartResponse,
	PersonOut,
	PowOut,
	RawExportResponse,
	RecoveryStartResponse,
	RedemptionOut,
	RequestOut,
	RewardOut,
	SealedContextKeyDto,
	SessionInfoDto,
	SessionOut,
	TokensOut,
	VersionOut
} from './types';

export interface TokenProvider {
	getTokens(): Promise<TokenPair | null>;
	saveTokens(tokens: TokenPair): Promise<void>;
	onSessionExpired(): Promise<void>;
}

export class ApiClient {
	private readonly baseUrl: string;
	private readonly tokenProvider: TokenProvider;
	private readonly fetchImpl: typeof fetch;
	private refreshPromise: Promise<TokenPair | null> | null = null;

	constructor(
		baseUrl: string,
		tokenProvider: TokenProvider,
		fetchImpl: typeof fetch = (...args) => globalThis.fetch(...args)
	) {
		this.baseUrl = baseUrl.replace(/\/+$/, '');
		this.tokenProvider = tokenProvider;
		this.fetchImpl = fetchImpl;
	}

	// Auth --------------------------------------------------------------------------------

	pow(): Promise<PowOut> {
		return this.requestJson<PowOut>('POST', '/auth/pow', {}, false);
	}

	passwordSignupStart(req: {
		email: string;
		registration_request: string;
	}): Promise<PasswordSignupStartResponse> {
		return this.requestJson('POST', '/auth/password/signup/start', req, false);
	}

	passwordSignupFinish(req: {
		ceremony: string;
		registration_upload: string;
		totp_code: string;
		account: Record<string, unknown>;
	}): Promise<SessionOut> {
		return this.requestJson('POST', '/auth/password/signup/finish', req, false);
	}

	passwordLoginStart(req: {
		email: string;
		credential_request: string;
	}): Promise<PasswordLoginStartResponse> {
		return this.requestJson('POST', '/auth/password/login/start', req, false);
	}

	passwordLoginFinish(req: {
		ceremony: string;
		credential_finalization: string;
		totp_code: string;
		platform?: string;
	}): Promise<SessionOut> {
		return this.requestJson(
			'POST',
			'/auth/password/login/finish',
			{ ...req, platform: req.platform ?? 'web' },
			false
		);
	}

	passkeySignupStart(req: {
		username: string;
		pow_challenge: string;
		pow_nonce: number;
	}): Promise<PasskeyStartResponse> {
		return this.requestJson('POST', '/auth/passkey/signup/start', req, false);
	}

	passkeySignupFinish(req: {
		ceremony: string;
		credential: Record<string, unknown>;
		account: Record<string, unknown>;
	}): Promise<SessionOut> {
		return this.requestJson('POST', '/auth/passkey/signup/finish', req, false);
	}

	passkeyLoginStart(req: { username: string }): Promise<PasskeyStartResponse> {
		return this.requestJson('POST', '/auth/passkey/login/start', req, false);
	}

	passkeyLoginFinish(req: {
		ceremony: string;
		credential: Record<string, unknown>;
		platform?: string;
	}): Promise<SessionOut> {
		return this.requestJson(
			'POST',
			'/auth/passkey/login/finish',
			{ ...req, platform: req.platform ?? 'web' },
			false
		);
	}

	recoveryStart(req: { username: string }): Promise<RecoveryStartResponse> {
		return this.requestJson('POST', '/auth/recovery/start', req, false);
	}

	recoveryFinish(req: {
		ceremony: string;
		signature: string;
		platform?: string;
	}): Promise<SessionOut> {
		return this.requestJson(
			'POST',
			'/auth/recovery/finish',
			{ ...req, platform: req.platform ?? 'web' },
			false
		);
	}

	refresh(refreshToken: string): Promise<TokensOut> {
		return this.requestJson('POST', '/auth/refresh', { refresh_token: refreshToken }, false);
	}

	logout(): Promise<OkResponse> {
		return this.requestJson('POST', '/auth/logout', {}, true);
	}

	// Me ----------------------------------------------------------------------------------

	getMe(): Promise<MeOut> {
		return this.requestJson('GET', '/me');
	}

	deleteMe(confirmUsername: string): Promise<OkResponse> {
		return this.requestJson('DELETE', '/me', { confirm: confirmUsername });
	}

	setUsername(username: string): Promise<OkResponse> {
		return this.requestJson('PUT', '/me/username', { username });
	}

	setProfile(sealedProfile: string | null): Promise<OkResponse> {
		return this.requestJson('PUT', '/me/profile', { sealed_profile: sealedProfile });
	}

	getKeys(): Promise<KeyBundleDto> {
		return this.requestJson('GET', '/me/keys');
	}

	putWrap(wrapJson: string): Promise<OkResponse> {
		return this.requestJson('PUT', '/me/wraps', JSON.parse(wrapJson));
	}

	deleteWrap(unlocker: string, credential: string | null = null): Promise<OkResponse> {
		return this.requestJson('DELETE', '/me/wraps', { unlocker, credential });
	}

	rotateRecovery(recoveryPk: string, wrapJson: string): Promise<OkResponse> {
		return this.requestJson('PUT', '/me/recovery', {
			recovery_pk: recoveryPk,
			wrap: JSON.parse(wrapJson)
		});
	}

	changePasswordStart(registrationRequest: string): Promise<PasswordChangeStartResponse> {
		return this.requestJson('POST', '/me/password/start', {
			registration_request: registrationRequest
		});
	}

	changePasswordFinish(
		ceremony: string,
		registrationUpload: string,
		wrapJson: string,
		signOutOthers: boolean
	): Promise<OkResponse> {
		return this.requestJson('POST', '/me/password/finish', {
			ceremony,
			registration_upload: registrationUpload,
			wrap: JSON.parse(wrapJson),
			sign_out_others: signOutOthers
		});
	}

	listPasskeys(): Promise<PasskeyOut[]> {
		return this.requestJson('GET', '/me/passkeys');
	}

	addPasskeyStart(): Promise<PasskeyStartResponse> {
		return this.requestJson('POST', '/me/passkeys/start', {});
	}

	addPasskeyFinish(
		ceremony: string,
		credential: Record<string, unknown>
	): Promise<PasskeyAddFinishResponse> {
		return this.requestJson('POST', '/me/passkeys/finish', { ceremony, credential });
	}

	deletePasskey(id: string): Promise<OkResponse> {
		return this.requestJson('DELETE', `/me/passkeys/${encodeURIComponent(id)}`);
	}

	listSessions(): Promise<SessionInfoDto[]> {
		return this.requestJson('GET', '/me/sessions');
	}

	endSession(id: string): Promise<OkResponse> {
		return this.requestJson('DELETE', `/me/sessions/${encodeURIComponent(id)}`);
	}

	listNotices(): Promise<NoticeOut[]> {
		return this.requestJson('GET', '/me/notices');
	}

	dismissNotice(id: string): Promise<OkResponse> {
		return this.requestJson('DELETE', `/me/notices/${encodeURIComponent(id)}`);
	}

	listBlocks(): Promise<string[]> {
		return this.requestJson('GET', '/me/blocks');
	}

	blockUser(username: string): Promise<OkResponse> {
		return this.requestJson('PUT', `/me/blocks/${encodeURIComponent(username)}`, {});
	}

	unblockUser(username: string): Promise<OkResponse> {
		return this.requestJson('DELETE', `/me/blocks/${encodeURIComponent(username)}`);
	}

	exportData(): Promise<RawExportResponse> {
		return this.requestJson('GET', '/me/export');
	}

	lookupUser(username: string): Promise<PersonOut> {
		return this.requestJson('GET', `/users/${encodeURIComponent(username)}`);
	}

	// Requests ----------------------------------------------------------------------------

	listRequests(): Promise<RequestOut[]> {
		return this.requestJson('GET', '/requests');
	}

	createRequest(req: {
		to_username: string;
		role: 'dom' | 'sub';
		sealed_body?: string | null;
	}): Promise<RequestOut> {
		return this.requestJson('POST', '/requests', req);
	}

	acceptRequest(
		id: string,
		req: {
			context_id: string;
			tz: string;
			key_for_me: SealedContextKeyDto;
			key_for_them: SealedContextKeyDto;
		}
	): Promise<ContextOut> {
		return this.requestJson('POST', `/requests/${encodeURIComponent(id)}/accept`, req);
	}

	denyRequest(id: string): Promise<OkResponse> {
		return this.requestJson('POST', `/requests/${encodeURIComponent(id)}/deny`, {});
	}

	cancelRequest(id: string): Promise<OkResponse> {
		return this.requestJson('POST', `/requests/${encodeURIComponent(id)}/cancel`, {});
	}

	// Contexts ----------------------------------------------------------------------------

	listContexts(): Promise<ContextOut[]> {
		return this.requestJson('GET', '/contexts');
	}

	getContext(id: string): Promise<ContextOut> {
		return this.requestJson('GET', `/contexts/${encodeURIComponent(id)}`);
	}

	createSoloContext(req: {
		id: string;
		tz: string;
		key: SealedContextKeyDto;
	}): Promise<ContextOut> {
		return this.requestJson('POST', '/contexts/solo', req);
	}

	leaveContext(id: string): Promise<OkResponse> {
		return this.requestJson('DELETE', `/contexts/${encodeURIComponent(id)}`);
	}

	setMeta(contextId: string, sealed: string, baseVersion: number): Promise<VersionOut> {
		return this.requestJson('PUT', `/contexts/${encodeURIComponent(contextId)}/meta`, {
			sealed,
			base_version: baseVersion
		});
	}

	setTz(contextId: string, tz: string): Promise<OkResponse> {
		return this.requestJson('PUT', `/contexts/${encodeURIComponent(contextId)}/tz`, { tz });
	}

	setLimits(contextId: string, sealed: string, baseVersion: number): Promise<VersionOut> {
		return this.requestJson('PUT', `/contexts/${encodeURIComponent(contextId)}/limits`, {
			sealed,
			base_version: baseVersion
		});
	}

	ackLimits(contextId: string, version: number): Promise<OkResponse> {
		return this.requestJson('POST', `/contexts/${encodeURIComponent(contextId)}/limits/ack`, {
			version
		});
	}

	pauseContext(contextId: string): Promise<OkResponse> {
		return this.requestJson('POST', `/contexts/${encodeURIComponent(contextId)}/pause`, {});
	}

	resumeContext(contextId: string): Promise<OkResponse> {
		return this.requestJson('POST', `/contexts/${encodeURIComponent(contextId)}/resume`, {});
	}

	listCheckins(contextId: string, limit?: number): Promise<CheckInOut[]> {
		const qs = buildQuery({ limit });
		return this.requestJson('GET', `/contexts/${encodeURIComponent(contextId)}/checkins${qs}`);
	}

	addCheckin(
		contextId: string,
		req: { id: string; sealed_body: string }
	): Promise<OkResponse> {
		return this.requestJson('POST', `/contexts/${encodeURIComponent(contextId)}/checkins`, req);
	}

	// Actions, Completions, Rewards, Redemptions, Ledger ----------------------------------

	listActions(contextId: string): Promise<ActionOut[]> {
		return this.requestJson('GET', `/contexts/${encodeURIComponent(contextId)}/actions`);
	}

	createAction(
		contextId: string,
		req: { id: string; rule: ActionRule; sealed_body: string }
	): Promise<ActionOut> {
		return this.requestJson('POST', `/contexts/${encodeURIComponent(contextId)}/actions`, req);
	}

	updateAction(
		contextId: string,
		actionId: string,
		req: { rule?: ActionRule; sealed_body?: string; active?: boolean }
	): Promise<ActionOut> {
		return this.requestJson(
			'PUT',
			`/contexts/${encodeURIComponent(contextId)}/actions/${encodeURIComponent(actionId)}`,
			req
		);
	}

	deleteAction(contextId: string, actionId: string): Promise<OkResponse> {
		return this.requestJson(
			'DELETE',
			`/contexts/${encodeURIComponent(contextId)}/actions/${encodeURIComponent(actionId)}`
		);
	}

	actionHistory(contextId: string, actionId: string): Promise<ActionCloseOut[]> {
		return this.requestJson(
			'GET',
			`/contexts/${encodeURIComponent(contextId)}/actions/${encodeURIComponent(actionId)}/history`
		);
	}

	listCompletions(
		contextId: string,
		params?: { action?: string; before?: string; limit?: number }
	): Promise<CompletionOut[]> {
		const qs = buildQuery(params ?? {});
		return this.requestJson('GET', `/contexts/${encodeURIComponent(contextId)}/completions${qs}`);
	}

	createCompletion(
		contextId: string,
		req: { id: string; action_id: string; sealed_body?: string | null; has_proof: boolean }
	): Promise<CreateCompletionResponse> {
		return this.requestJson('POST', `/contexts/${encodeURIComponent(contextId)}/completions`, req);
	}

	voidCompletion(
		contextId: string,
		completionId: string,
		sealedReason: string | null
	): Promise<BalanceOut> {
		return this.requestJson(
			'POST',
			`/contexts/${encodeURIComponent(contextId)}/completions/${encodeURIComponent(completionId)}/void`,
			{ sealed_reason: sealedReason }
		);
	}

	listRewards(contextId: string): Promise<RewardOut[]> {
		return this.requestJson('GET', `/contexts/${encodeURIComponent(contextId)}/rewards`);
	}

	createReward(
		contextId: string,
		req: { id: string; cost: number; max_claims?: number | null; sealed_body: string }
	): Promise<RewardOut> {
		return this.requestJson('POST', `/contexts/${encodeURIComponent(contextId)}/rewards`, req);
	}

	updateReward(
		contextId: string,
		rewardId: string,
		req: {
			cost?: number;
			max_claims?: number | null;
			sealed_body?: string;
			active?: boolean;
		}
	): Promise<RewardOut> {
		return this.requestJson(
			'PUT',
			`/contexts/${encodeURIComponent(contextId)}/rewards/${encodeURIComponent(rewardId)}`,
			req
		);
	}

	deleteReward(contextId: string, rewardId: string): Promise<OkResponse> {
		return this.requestJson(
			'DELETE',
			`/contexts/${encodeURIComponent(contextId)}/rewards/${encodeURIComponent(rewardId)}`
		);
	}

	listRedemptions(
		contextId: string,
		params?: { before?: string; limit?: number }
	): Promise<RedemptionOut[]> {
		const qs = buildQuery(params ?? {});
		return this.requestJson('GET', `/contexts/${encodeURIComponent(contextId)}/redemptions${qs}`);
	}

	createRedemption(
		contextId: string,
		req: { id: string; reward_id: string; sealed_body?: string | null }
	): Promise<CreateRedemptionResponse> {
		return this.requestJson('POST', `/contexts/${encodeURIComponent(contextId)}/redemptions`, req);
	}

	fulfillRedemption(contextId: string, redemptionId: string): Promise<OkResponse> {
		return this.requestJson(
			'POST',
			`/contexts/${encodeURIComponent(contextId)}/redemptions/${encodeURIComponent(redemptionId)}/fulfill`,
			{}
		);
	}

	declineRedemption(
		contextId: string,
		redemptionId: string,
		sealedReason: string | null
	): Promise<BalanceOut> {
		return this.requestJson(
			'POST',
			`/contexts/${encodeURIComponent(contextId)}/redemptions/${encodeURIComponent(redemptionId)}/decline`,
			{ sealed_reason: sealedReason }
		);
	}

	listLedger(
		contextId: string,
		params?: { before?: string; limit?: number }
	): Promise<LedgerOut[]> {
		const qs = buildQuery(params ?? {});
		return this.requestJson('GET', `/contexts/${encodeURIComponent(contextId)}/ledger${qs}`);
	}

	adjustLedger(
		contextId: string,
		req: { delta: number; sealed_note?: string | null; idempotency_key: string }
	): Promise<BalanceOut> {
		return this.requestJson('POST', `/contexts/${encodeURIComponent(contextId)}/ledger`, req);
	}

	// Blobs -------------------------------------------------------------------------------

	getBlobTickets(count = 1): Promise<BlobTicketsResponse> {
		const clamped = Math.max(1, Math.min(10, Math.floor(count)));
		return this.requestJson('POST', '/blobs/tickets', { count: clamped });
	}

	/** Uploads raw sealed blob bytes WITHOUT an Authorization header. */
	async uploadBlob(ticket: string, sealedBytes: Uint8Array): Promise<BlobUploadResponse> {
		const body = new Uint8Array(sealedBytes).buffer;
		const res = await this.performRaw('PUT', '/blobs', {
			headers: {
				'x-blob-ticket': ticket,
				'content-type': 'application/octet-stream'
			},
			body,
			auth: false
		});
		const text = new TextDecoder().decode(res);
		return JSON.parse(text) as BlobUploadResponse;
	}

	/** Downloads raw sealed blob bytes WITHOUT an Authorization header. */
	async downloadBlob(blobId: string): Promise<Uint8Array> {
		return this.performRaw('GET', `/blobs/${encodeURIComponent(blobId)}`, { auth: false });
	}

	/** Deletes a blob using its delete token WITHOUT an Authorization header. */
	async deleteBlob(blobId: string, deleteToken: string): Promise<OkResponse> {
		const res = await this.performRaw('DELETE', `/blobs/${encodeURIComponent(blobId)}`, {
			headers: { 'x-delete-token': deleteToken },
			auth: false
		});
		return JSON.parse(new TextDecoder().decode(res)) as OkResponse;
	}

	// Safety ------------------------------------------------------------------------------

	createReport(req: {
		username?: string | null;
		category: string;
		sealed_evidence?: string | null;
	}): Promise<OkResponse> {
		return this.requestJson('POST', '/reports', req);
	}

	getModerationKey(): Promise<ModerationKeyResponse> {
		return this.requestJson('GET', '/moderation-key', undefined, false);
	}

	// HTTP machinery ----------------------------------------------------------------------

	private async requestJson<T>(
		method: string,
		path: string,
		body?: unknown,
		auth = true
	): Promise<T> {
		const headers: Record<string, string> = {};
		let bodyStr: string | undefined;
		if (body !== undefined) {
			headers['content-type'] = 'application/json';
			bodyStr = JSON.stringify(body);
		}
		const bytes = await this.performRaw(method, path, { headers, body: bodyStr, auth });
		if (bytes.byteLength === 0) {
			return {} as T;
		}
		return JSON.parse(new TextDecoder().decode(bytes)) as T;
	}

	private async performRaw(
		method: string,
		path: string,
		opts: {
			headers?: Record<string, string>;
			body?: BodyInit;
			auth: boolean;
		}
	): Promise<Uint8Array> {
		const firstTokens = opts.auth ? await this.tokenProvider.getTokens() : null;
		const res = await this.executeOnce(method, path, opts.headers, opts.body, opts.auth ? firstTokens?.accessToken : undefined);
		if (res.status >= 200 && res.status < 300) {
			return res.bytes;
		}

		if (res.status === 401 && opts.auth && firstTokens) {
			const refreshed = await this.singleFlightRefresh(firstTokens.accessToken);
			if (refreshed) {
				const retry = await this.executeOnce(method, path, opts.headers, opts.body, refreshed.accessToken);
				if (retry.status >= 200 && retry.status < 300) {
					return retry.bytes;
				}
				if (retry.status === 401) {
					await this.tokenProvider.onSessionExpired();
				}
				throw parseApiError(retry.status, retry.bytes);
			}
			await this.tokenProvider.onSessionExpired();
		}

		throw parseApiError(res.status, res.bytes);
	}

	private async executeOnce(
		method: string,
		path: string,
		baseHeaders: Record<string, string> | undefined,
		body: BodyInit | undefined,
		accessToken: string | undefined
	): Promise<{ status: number; bytes: Uint8Array }> {
		const headers: Record<string, string> = { ...(baseHeaders ?? {}) };
		if (accessToken) {
			headers['authorization'] = `Bearer ${accessToken}`;
		}
		let resp: Response;
		try {
			resp = await this.fetchImpl(`${this.baseUrl}${path}`, {
				method,
				headers,
				body
			});
		} catch (err) {
			throw new NetworkError(err instanceof Error ? err.message : 'Network error');
		}
		const buf = await resp.arrayBuffer();
		return { status: resp.status, bytes: new Uint8Array(buf) };
	}

	private async singleFlightRefresh(failedAccessToken: string): Promise<TokenPair | null> {
		if (!this.refreshPromise) {
			this.refreshPromise = (async () => {
				try {
					const current = await this.tokenProvider.getTokens();
					if (!current) return null;
					if (current.accessToken !== failedAccessToken) {
						return current;
					}
					const out = await this.refresh(current.refreshToken);
					const updated: TokenPair = {
						accessToken: out.access_token,
						accessExpiresAt: out.access_expires_at,
						refreshToken: out.refresh_token,
						refreshExpiresAt: out.refresh_expires_at
					};
					await this.tokenProvider.saveTokens(updated);
					return updated;
				} catch {
					return null;
				} finally {
					this.refreshPromise = null;
				}
			})();
		}
		return this.refreshPromise;
	}
}

export function parseApiError(status: number, bytes: Uint8Array): ApiError {
	const text = new TextDecoder().decode(bytes);
	let parsed: ApiErrorBody | null = null;
	try {
		parsed = JSON.parse(text) as ApiErrorBody;
	} catch {
		parsed = null;
	}
	const code =
		parsed?.error && parsed.error.trim().length > 0
			? parsed.error.trim()
			: status === 401
				? 'unauthorized'
				: status === 404
					? 'not_found'
					: status === 413
						? 'too_large'
						: status === 429
							? 'rate_limited'
							: status >= 500
								? 'internal'
								: 'generic';
	return new ApiError(code, status, parsed?.message ?? text);
}

function buildQuery(params: Record<string, string | number | undefined>): string {
	const usp = new URLSearchParams();
	for (const [k, v] of Object.entries(params)) {
		if (v !== undefined && String(v).length > 0) {
			usp.set(k, String(v));
		}
	}
	const s = usp.toString();
	return s ? `?${s}` : '';
}
