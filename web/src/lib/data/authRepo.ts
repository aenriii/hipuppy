import type { ApiClient } from '$lib/api/client';
import type { TotpSetupDto } from '$lib/api/types';
import { RecoveryCode, Vault } from '$lib/core';
import type { SlowCryptoRunner } from '$lib/core/workerClient';
import { normalizeUsername } from './rules';
import type { SessionManager } from './session';
import { createPasskeyWithPrf, getPasskeyWithPrf, type PasskeyCeremonyResult } from './webauthn';

export const TERMS_VERSION = 1;

export interface PendingPasswordSignup {
	handleId: number;
	ceremony: string;
	registrationResponse: string;
	totp: TotpSetupDto;
}

export interface PendingPasskeyCeremony {
	ceremony: string;
	options: Record<string, unknown>;
}

export class AuthRepository {
	private readonly api: ApiClient;
	private readonly session: SessionManager;
	private readonly worker: SlowCryptoRunner;

	constructor(api: ApiClient, session: SessionManager, worker: SlowCryptoRunner) {
		this.api = api;
		this.session = session;
		this.worker = worker;
	}

	// Email + Password + TOTP Signup ------------------------------------------------------

	async startPasswordSignup(email: string, password: string): Promise<PendingPasswordSignup> {
		const started = await this.worker.passwordRegStart(password);
		try {
			const resp = await this.api.passwordSignupStart({
				email: email.trim(),
				registration_request: started.request
			});
			return {
				handleId: started.handleId,
				ceremony: resp.ceremony,
				registrationResponse: resp.registration_response,
				totp: resp.totp
			};
		} catch (err) {
			await this.worker.passwordRegDrop(started.handleId);
			throw err;
		}
	}

	async finishPasswordSignup(
		pending: PendingPasswordSignup,
		username: string,
		totpCode: string,
		recoveryCode: RecoveryCode
	): Promise<void> {
		const cleanUser = normalizeUsername(username);
		const fin = await this.worker.passwordRegFinish(
			pending.handleId,
			pending.registrationResponse
		);
		const vault = Vault.create();
		try {
			const pwWrapJson = vault.wrap('password', fin.exportKey, null);
			const bundleStr = vault.accountBundle(
				cleanUser,
				recoveryCode,
				`[${pwWrapJson}]`,
				TERMS_VERSION
			);
			const bundleObj = JSON.parse(bundleStr) as Record<string, unknown>;
			const session = await this.api.passwordSignupFinish({
				ceremony: pending.ceremony,
				registration_upload: fin.message,
				totp_code: totpCode.trim(),
				account: bundleObj
			});
			await this.session.onAuthenticatedUnlocked(session, vault, cleanUser);
		} catch (err) {
			try {
				vault.free();
			} catch {
				// ignore
			}
			throw err;
		}
	}

	// Passkey Signup (with PoW in worker + PRF wrap) --------------------------------------

	async startPasskeySignup(username: string): Promise<PendingPasskeyCeremony> {
		const cleanUser = normalizeUsername(username);
		const pow = await this.api.pow();
		const nonce = await this.worker.solvePow(pow.challenge);
		const resp = await this.api.passkeySignupStart({
			username: cleanUser,
			pow_challenge: pow.challenge,
			pow_nonce: nonce
		});
		return {
			ceremony: resp.ceremony,
			options: resp.options
		};
	}

	async runPasskeyCreate(options: Record<string, unknown>): Promise<PasskeyCeremonyResult> {
		return createPasskeyWithPrf(options);
	}

	async finishPasskeySignup(
		ceremony: string,
		username: string,
		passkeyResult: PasskeyCeremonyResult,
		recoveryCode: RecoveryCode
	): Promise<void> {
		const cleanUser = normalizeUsername(username);
		const vault = Vault.create();
		try {
			const bundleStr = vault.accountBundle(cleanUser, recoveryCode, '[]', TERMS_VERSION);
			const bundleObj = JSON.parse(bundleStr) as Record<string, unknown>;
			const session = await this.api.passkeySignupFinish({
				ceremony,
				credential: passkeyResult.credentialJson,
				account: bundleObj
			});
			await this.session.onAuthenticatedUnlocked(session, vault, cleanUser);

			if (passkeyResult.prfFirst && passkeyResult.credentialIdB64) {
				const wrapJson = vault.wrap(
					'passkey',
					passkeyResult.prfFirst,
					passkeyResult.credentialIdB64
				);
				try {
					await this.api.putWrap(wrapJson);
				} catch {
					// Non-fatal: user still has recovery code
				}
			}
		} catch (err) {
			try {
				vault.free();
			} catch {
				// ignore
			}
			throw err;
		}
	}

	// Email + Password + TOTP Sign-in -----------------------------------------------------

	async loginWithPassword(email: string, password: string, totpCode: string): Promise<void> {
		const started = await this.worker.passwordLoginStart(password);
		let fin: { message: string; exportKey: Uint8Array };
		let ceremony: string;
		try {
			const startResp = await this.api.passwordLoginStart({
				email: email.trim(),
				credential_request: started.request
			});
			ceremony = startResp.ceremony;
			fin = await this.worker.passwordLoginFinish(
				started.handleId,
				startResp.credential_response
			);
		} catch (err) {
			await this.worker.passwordLoginDrop(started.handleId);
			throw err;
		}

		const session = await this.api.passwordLoginFinish({
			ceremony,
			credential_finalization: fin.message,
			totp_code: totpCode.trim(),
			platform: 'web'
		});
		const vault = Vault.unlock(JSON.stringify(session.keys), 'password', fin.exportKey, null);
		await this.session.onAuthenticatedUnlocked(session, vault, null);
		try {
			const me = await this.api.getMe();
			if (me.username) {
				await this.session.updateUsername(me.username);
			}
		} catch {
			// username can load later
		}
	}

	// Passkey Sign-in ---------------------------------------------------------------------

	async loginWithPasskey(username: string): Promise<void> {
		const cleanUser = normalizeUsername(username);
		const startResp = await this.api.passkeyLoginStart({ username: cleanUser });
		const passkeyRes = await getPasskeyWithPrf(startResp.options);
		await this.finishPasskeyLogin(startResp.ceremony, cleanUser, passkeyRes);
	}

	async finishPasskeyLogin(
		ceremony: string,
		username: string,
		passkeyResult: PasskeyCeremonyResult
	): Promise<void> {
		const cleanUser = normalizeUsername(username);
		const session = await this.api.passkeyLoginFinish({
			ceremony,
			credential: passkeyResult.credentialJson,
			platform: 'web'
		});
		const prf = passkeyResult.prfFirst;
		const credId = passkeyResult.credentialIdB64;
		const hasMatchingWrap =
			prf !== null &&
			Boolean(credId) &&
			session.keys.wraps.some((w) => w.unlocker === 'passkey' && w.credential === credId);

		if (hasMatchingWrap && prf && credId) {
			try {
				const unlocked = Vault.unlock(JSON.stringify(session.keys), 'passkey', prf, credId);
				await this.session.onAuthenticatedUnlocked(session, unlocked, cleanUser);
				return;
			} catch {
				// Fall through to locked state
			}
		}
		await this.session.onAuthenticatedLocked(session, cleanUser);
	}

	// Recovery Code Sign-in ---------------------------------------------------------------

	async loginWithRecovery(username: string, recoveryCodeText: string): Promise<void> {
		const cleanUser = normalizeUsername(username);
		const rc = RecoveryCode.parse(recoveryCodeText);
		try {
			const startResp = await this.api.recoveryStart({ username: cleanUser });
			const signature = rc.signChallenge(startResp.challenge);
			const session = await this.api.recoveryFinish({
				ceremony: startResp.ceremony,
				signature,
				platform: 'web'
			});
			const vault = Vault.unlockWithRecovery(JSON.stringify(session.keys), rc);
			await this.session.onAuthenticatedUnlocked(session, vault, cleanUser, true);
		} finally {
			rc.free();
		}
	}

	// Unlock existing session (signed in, no keys on device) ------------------------------

	async unlockWithRecovery(recoveryCodeText: string): Promise<void> {
		const rc = RecoveryCode.parse(recoveryCodeText);
		try {
			const keys = await this.api.getKeys();
			const vault = Vault.unlockWithRecovery(JSON.stringify(keys), rc);
			await this.session.unlockExistingSession(
				vault,
				keys.sealed_identity,
				JSON.stringify(keys.public_identity)
			);
		} finally {
			rc.free();
		}
	}

	async unlockWithPasskey(username: string): Promise<void> {
		const cleanUser = normalizeUsername(username);
		const startResp = await this.api.passkeyLoginStart({ username: cleanUser });
		const res = await getPasskeyWithPrf(startResp.options);
		if (!res.prfFirst || !res.credentialIdB64) {
			throw new Error('unlock: passkey did not return PRF secret');
		}
		const keys = await this.api.getKeys();
		const vault = Vault.unlock(
			JSON.stringify(keys),
			'passkey',
			res.prfFirst,
			res.credentialIdB64
		);
		await this.session.unlockExistingSession(
			vault,
			keys.sealed_identity,
			JSON.stringify(keys.public_identity)
		);
	}

	async signOut(): Promise<void> {
		try {
			await this.api.logout();
		} catch {
			// Best effort server logout
		}
		await this.session.clearSession();
	}
}
