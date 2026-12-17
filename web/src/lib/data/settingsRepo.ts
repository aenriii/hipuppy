import type { ApiClient } from '$lib/api/client';
import type { MeOut, PasskeyOut, ProfilePayload, SessionInfoDto } from '$lib/api/types';
import type { RecoveryCode } from '$lib/core';
import type { SlowCryptoRunner } from '$lib/core/workerClient';
import { normalizeUsername } from './rules';
import type { SessionManager } from './session';
import { createPasskeyWithPrf } from './webauthn';

export interface AccountOverview {
	me: MeOut;
	profile: ProfilePayload;
	passkeys: PasskeyOut[];
	sessions: SessionInfoDto[];
	blocks: string[];
}

const decoder = new TextDecoder();

export class SettingsRepository {
	private readonly api: ApiClient;
	private readonly session: SessionManager;
	private readonly worker: SlowCryptoRunner;

	constructor(api: ApiClient, session: SessionManager, worker: SlowCryptoRunner) {
		this.api = api;
		this.session = session;
		this.worker = worker;
	}

	async loadAccountOverview(): Promise<AccountOverview> {
		const [me, passkeys, sessions, blocks] = await Promise.all([
			this.api.getMe(),
			this.api.listPasskeys(),
			this.api.listSessions(),
			this.api.listBlocks()
		]);
		const vault = this.session.requireVault();
		let profile: ProfilePayload = { v: 1, species: { kind: 'puppy' } };
		if (me.sealed_profile) {
			try {
				profile = JSON.parse(vault.openProfile(me.sealed_profile)) as ProfilePayload;
			} catch {
				// keep default
			}
		}
		if (me.username) {
			await this.session.updateUsername(me.username);
		}
		return { me, profile, passkeys, sessions, blocks };
	}

	async saveProfile(profile: ProfilePayload): Promise<void> {
		const vault = this.session.requireVault();
		const sealed = vault.sealProfile(JSON.stringify({ ...profile, v: 1 }));
		await this.api.setProfile(sealed);
	}

	async updateUsername(newUsername: string): Promise<void> {
		const clean = normalizeUsername(newUsername);
		await this.api.setUsername(clean);
		await this.session.updateUsername(clean);
	}

	async addPasskey(): Promise<void> {
		const start = await this.api.addPasskeyStart();
		const cred = await createPasskeyWithPrf(start.options);
		const res = await this.api.addPasskeyFinish(start.ceremony, cred.credentialJson);
		if (cred.prfFirst) {
			const vault = this.session.requireVault();
			const wrapJson = vault.wrap('passkey', cred.prfFirst, res.credential);
			try {
				await this.api.putWrap(wrapJson);
			} catch {
				// non-fatal
			}
		}
	}

	async removePasskey(id: string): Promise<void> {
		await this.api.deletePasskey(id);
	}

	async changePassword(newPassword: string, signOutOthers: boolean): Promise<void> {
		const vault = this.session.requireVault();
		const started = await this.worker.passwordRegStart(newPassword);
		let fin: { message: string; exportKey: Uint8Array };
		let ceremony: string;
		try {
			const start = await this.api.changePasswordStart(started.request);
			ceremony = start.ceremony;
			fin = await this.worker.passwordRegFinish(started.handleId, start.registration_response);
		} catch (err) {
			await this.worker.passwordRegDrop(started.handleId);
			throw err;
		}
		const wrapJson = vault.wrap('password', fin.exportKey, null);
		await this.api.changePasswordFinish(ceremony, fin.message, wrapJson, signOutOthers);
	}

	async endSession(sessionId: string): Promise<void> {
		await this.api.endSession(sessionId);
	}

	async rotateRecovery(newCode: RecoveryCode): Promise<void> {
		const vault = this.session.requireVault();
		const bundleStr = vault.accountBundle('tmp_user', newCode, '[]', 1);
		const bundle = JSON.parse(bundleStr) as { wraps: unknown[] };
		const recWrapJson = JSON.stringify(bundle.wraps[0]);
		await this.api.rotateRecovery(newCode.authPublic(), recWrapJson);
	}

	async unblockUser(username: string): Promise<void> {
		await this.api.unblockUser(username);
	}

	async deleteAccount(confirmUsername: string): Promise<void> {
		await this.api.deleteMe(confirmUsername);
		await this.session.clearSession();
	}

	/**
	 * Fetches `/me/export` and decrypts all sealed fields locally into readable JSON.
	 */
	async buildDecryptedExportJson(): Promise<string> {
		const raw = await this.api.exportData();
		const vault = this.session.requireVault();

		let decryptedProfile: unknown = null;
		if (raw.account.sealed_profile) {
			try {
				decryptedProfile = JSON.parse(vault.openProfile(raw.account.sealed_profile));
			} catch {
				decryptedProfile = null;
			}
		}

		const decryptedRequests = raw.requests.map((req) => {
			let body: unknown = null;
			if (req.direction === 'incoming' && req.sealed_body) {
				try {
					const pt = decoder.decode(vault.openBox('request', req.sealed_body));
					body = JSON.parse(pt);
				} catch {
					body = null;
				}
			}
			return {
				id: req.id,
				direction: req.direction,
				from_username: req.from_username,
				to_username: req.to_username,
				from_role: req.from_role,
				status: req.status,
				created_at: req.created_at,
				body
			};
		});

		const decryptedContexts = [];
		for (const ctxExport of raw.contexts) {
			const c = ctxExport.context;
			let key = null;
			try {
				key = await this.session.openContext(c);
			} catch {
				key = null;
			}

			const openJson = (kind: string, entityId: string, sealed: string | null): unknown => {
				if (!key || !sealed) return null;
				try {
					return JSON.parse(key.open(kind, entityId, sealed));
				} catch {
					return '<undecryptable>';
				}
			};

			decryptedContexts.push({
				id: c.id,
				role: c.role,
				partner: c.partner?.username ?? null,
				status: c.status,
				tz: c.tz,
				balance: c.balance,
				created_at: c.created_at,
				meta: openJson('meta', c.id, c.sealed_meta),
				limits: openJson('limits', c.id, c.sealed_limits),
				actions: ctxExport.actions.map((a) => ({
					id: a.id,
					active: a.active,
					streak: a.streak,
					rule: a.rule,
					body: openJson('action', a.id, a.sealed_body)
				})),
				completions: ctxExport.completions.map((comp) => ({
					id: comp.id,
					action_id: comp.action_id,
					period_key: comp.period_key,
					points: comp.points,
					has_proof: comp.has_proof,
					created_at: comp.created_at,
					voided_at: comp.voided_at,
					body: openJson('completion', comp.id, comp.sealed_body),
					void_reason: openJson('void', comp.id, comp.sealed_void_reason)
				})),
				rewards: ctxExport.rewards.map((r) => ({
					id: r.id,
					cost: r.cost,
					max_claims: r.max_claims,
					claimed_count: r.claimed_count,
					active: r.active,
					body: openJson('reward', r.id, r.sealed_body)
				})),
				redemptions: ctxExport.redemptions.map((red) => ({
					id: red.id,
					reward_id: red.reward_id,
					cost: red.cost,
					status: red.status,
					created_at: red.created_at,
					resolved_at: red.resolved_at,
					body: openJson('redemption', red.id, red.sealed_body),
					reason: openJson('decline', red.id, red.sealed_reason)
				})),
				ledger: ctxExport.ledger.map((entry) => ({
					id: entry.id,
					delta: entry.delta,
					reason: entry.reason,
					ref_id: entry.ref_id,
					created_at: entry.created_at,
					note:
						entry.reason === 'void' && entry.ref_id
							? openJson('void', entry.ref_id, entry.sealed_note)
							: openJson('ledger_note', c.id, entry.sealed_note)
				})),
				checkins: ctxExport.checkins.map((ci) => ({
					id: ci.id,
					account_id: ci.account_id,
					created_at: ci.created_at,
					body: openJson('checkin', ci.id, ci.sealed_body)
				}))
			});
		}

		const doc = {
			format: 'hipuppy-export-decrypted-v1',
			exported_at: raw.exported_at,
			account: {
				account_id: raw.account.account_id,
				username: raw.account.username,
				created_at: raw.account.created_at,
				profile: decryptedProfile
			},
			sessions: raw.sessions,
			blocked: raw.blocked,
			requests: decryptedRequests,
			contexts: decryptedContexts
		};

		return JSON.stringify(doc, null, 2);
	}
}
