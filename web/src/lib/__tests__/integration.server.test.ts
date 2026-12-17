import { createHmac, randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { beforeAll, describe, expect, it } from 'vitest';
import { ApiClient } from '$lib/api/client';
import type { ActionRule } from '$lib/api/types';
import {
	ModerationKey,
	RecoveryCode,
	initCoreSync,
	sealBox
} from '$lib/core';
import { createSlowCryptoRunner } from '$lib/core/workerClient';
import { AuthRepository } from '$lib/data/authRepo';
import { ContextRepository } from '$lib/data/contextRepo';
import { HomeRepository } from '$lib/data/homeRepo';
import { SessionManager } from '$lib/data/session';
import { SettingsRepository } from '$lib/data/settingsRepo';
import { InMemoryCredentialStore } from '$lib/storage/memory';

const API_ORIGIN = (process.env.HIPUPPY_TEST_API_BASE ?? 'http://localhost:8787').replace(/\/+$/, '');
const V1_BASE = `${API_ORIGIN}/v1`;

function decodeBase32(input: string): Buffer {
	const clean = input.toUpperCase().replace(/[=\s-]/g, '');
	const bytes: number[] = [];
	let buffer = 0;
	let bitsLeft = 0;
	for (const ch of clean) {
		let val: number;
		const code = ch.charCodeAt(0);
		if (code >= 65 && code <= 90) val = code - 65;
		else if (code >= 50 && code <= 55) val = code - 50 + 26;
		else throw new Error(`Invalid Base32 char: ${ch}`);
		buffer = (buffer << 5) | val;
		bitsLeft += 5;
		if (bitsLeft >= 8) {
			bitsLeft -= 8;
			bytes.push((buffer >>> bitsLeft) & 0xff);
		}
	}
	return Buffer.from(bytes);
}

/** RFC 6238 TOTP (HMAC-SHA1, 6 digits, 30s period). */
function computeTotp(base32Secret: string, unixSeconds = Math.floor(Date.now() / 1000)): string {
	const key = decodeBase32(base32Secret);
	const step = BigInt(Math.floor(unixSeconds / 30));
	const counter = Buffer.alloc(8);
	counter.writeBigUInt64BE(step);
	const hash = createHmac('sha1', key).update(counter).digest();
	const offset = hash[hash.length - 1] & 0x0f;
	const binary =
		((hash[offset] & 0x7f) << 24) |
		((hash[offset + 1] & 0xff) << 16) |
		((hash[offset + 2] & 0xff) << 8) |
		(hash[offset + 3] & 0xff);
	return String(binary % 1_000_000).padStart(6, '0');
}

function makeClientStack() {
	const store = new InMemoryCredentialStore();
	const session = new SessionManager(store);
	const api = new ApiClient(V1_BASE, session);
	const worker = createSlowCryptoRunner();
	return {
		store,
		session,
		api,
		auth: new AuthRepository(api, session, worker),
		home: new HomeRepository(api, session),
		context: new ContextRepository(api, session),
		settings: new SettingsRepository(api, session, worker)
	};
}

async function isServerReachable(): Promise<boolean> {
	try {
		const res = await fetch(`${V1_BASE}/moderation-key`, {
			signal: AbortSignal.timeout(2500)
		});
		return res.status >= 200 && res.status < 500;
	} catch {
		return false;
	}
}

const serverUp = await isServerReachable();

describe('live integration against local dev server', () => {
	beforeAll(() => {
		const here = dirname(fileURLToPath(import.meta.url));
		const wasmPath = resolve(here, '../core/generated/hipuppy_wasm_bg.wasm');
		const wasmBytes = readFileSync(wasmPath);
		initCoreSync(wasmBytes);
	});

	it('round-trips ModerationKey evidence encryption/decryption in wasm', () => {
		const mk = ModerationKey.generate();
		const seed = mk.seed();
		const pub = mk.publicKey();
		mk.free();

		const payload = JSON.stringify({ category: 'spam', note: 'hello mods' });
		const sealed = sealBox(pub, 'report', new TextEncoder().encode(payload));

		const reopened = ModerationKey.fromSeed(seed);
		try {
			expect(reopened.publicKey()).toBe(pub);
			const plain = new TextDecoder().decode(reopened.open('report', sealed));
			expect(plain).toBe(payload);
		} finally {
			reopened.free();
		}
	});

	it.skipIf(!serverUp)(
		'runs full dom/sub workflow including proof photo blob upload/download and decrypted export',
		async () => {
			const suffix = randomUUID().replace(/-/g, '').slice(0, 8);
			const domUser = `wdom_${suffix}`;
			const subUser = `wsub_${suffix}`;
			const domEmail = `${domUser}@example.test`;
			const subEmail = `${subUser}@example.test`;
			const password = 'very-cozy-web-test-password-123';

			const dom = makeClientStack();
			const sub = makeClientStack();

			try {
				// 1. Sign up two email + password + TOTP accounts
				const domPending = await dom.auth.startPasswordSignup(domEmail, password);
				const domRecovery = RecoveryCode.generate();
				try {
					await dom.auth.finishPasswordSignup(
						domPending,
						domUser,
						computeTotp(domPending.totp.secret),
						domRecovery
					);
				} finally {
					domRecovery.free();
				}

				const subPending = await sub.auth.startPasswordSignup(subEmail, password);
				const subRecovery = RecoveryCode.generate();
				try {
					await sub.auth.finishPasswordSignup(
						subPending,
						subUser,
						computeTotp(subPending.totp.secret),
						subRecovery
					);
				} finally {
					subRecovery.free();
				}

				// 2. Dom looks up sub and sends a request with sealed note
				const lookedUp = await dom.home.lookupUser(subUser);
				expect(lookedUp.username).toBe(subUser);
				await dom.home.sendRequest(lookedUp, 'dom', 'wanna be my good web pup?');

				// 3. Sub loads inbox, verifies decrypted note, and accepts
				const subRequests = await sub.home.loadRequests();
				const incoming = subRequests.find(
					(r) => r.raw.direction === 'incoming' && r.raw.from_username === domUser
				);
				expect(incoming).toBeDefined();
				expect(incoming!.message).toBe('wanna be my good web pup?');

				const createdCtx = await sub.home.acceptRequest(incoming!.raw, 'UTC');
				expect(createdCtx.role).toBe('sub');
				const ctxId = createdCtx.id;

				// 4. Dom loads home & context, sets meta, creates an action and a reward
				const domHome = await dom.home.loadHome();
				expect(domHome.contexts.some((c) => c.context.id === ctxId)).toBe(true);
				const domCtx = await dom.api.getContext(ctxId);
				expect(domCtx.role).toBe('dom');

				await dom.context.updateMeta(ctxId, (meta) => ({
					...meta,
					v: 1,
					points_name: 'biscuits',
					pet_name: 'good pup'
				}));

				const actionRule: ActionRule = {
					period: { kind: 'daily' },
					goal: { kind: 'at_least', count: 1 },
					per_completion: 5,
					period_success: 0,
					period_fail: 0,
					cap_per_period: null,
					proof: 'optional',
					marker: 'sub'
				};
				const action = await dom.context.createAction(domCtx, actionRule, {
					v: 1,
					title: 'drink water',
					description: 'big glass',
					icon: 'water',
					reminders: []
				});

				const reward = await dom.context.createReward(domCtx, 3, 2, {
					v: 1,
					title: 'head pats',
					description: 'lots of them',
					icon: 'gift'
				});

				// 5. Sub loads context, verifies decrypted data, and claims with a proof photo blob
				const subSnapBefore = await sub.context.loadContext(ctxId);
				expect(subSnapBefore.meta.points_name).toBe('biscuits');
				expect(subSnapBefore.actions[0].body.title).toBe('drink water');
				expect(subSnapBefore.rewards[0].body.title).toBe('head pats');

				// Minimal synthetic JPEG bytes for blob upload/download/blobOpen round-trip
				const samplePhoto = new Uint8Array([
					0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0x49, 0x46, 0x00, 0x01, 0x01, 0x00,
					0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0xff, 0xd9
				]);
				const compResp = await sub.context.claimAction(
					subSnapBefore.context,
					action.raw.id,
					'all hydrated!',
					samplePhoto
				);
				expect(compResp.balance).toBe(5);
				expect(compResp.period_count).toBe(1);
				expect(compResp.completion.has_proof).toBe(true);

				// 6. Sub redeems the reward and checks balance drops 5 -> 2
				const redResp = await sub.context.redeemReward(
					subSnapBefore.context,
					reward.raw.id,
					'please!'
				);
				expect(redResp.balance).toBe(2);

				// 7. Dom loads context, downloads + opens proof photo, fulfills redemption, checks balances
				const domSnap = await dom.context.loadContext(ctxId);
				expect(domSnap.context.balance).toBe(2);
				const firstCompletion = domSnap.completions[0];
				expect(firstCompletion.body?.note).toBe('all hydrated!');
				expect(firstCompletion.body?.proof).toHaveLength(1);

				const downloadedPhoto = await dom.context.loadBlobImage(firstCompletion.body!.proof[0]);
				expect(Array.from(downloadedPhoto)).toEqual(Array.from(samplePhoto));

				const pendingRed = domSnap.redemptions.find((r) => r.raw.status === 'claimed');
				expect(pendingRed).toBeDefined();
				expect(pendingRed!.body?.note).toBe('please!');

				await dom.context.fulfillRedemption(ctxId, pendingRed!.raw.id);

				const finalSubSnap = await sub.context.loadContext(ctxId);
				expect(finalSubSnap.context.balance).toBe(2);
				expect(
					finalSubSnap.redemptions.find((r) => r.raw.id === pendingRed!.raw.id)?.raw.status
				).toBe('fulfilled');
				expect(finalSubSnap.ledger.length).toBeGreaterThanOrEqual(2);

				// 8. Export decrypts locally
				const exportJson = await sub.settings.buildDecryptedExportJson();
				expect(exportJson).toContain('drink water');
				expect(exportJson).toContain('head pats');
				expect(exportJson).toContain('all hydrated!');
			} finally {
				await dom.settings.deleteAccount(domUser).catch(() => undefined);
				await sub.settings.deleteAccount(subUser).catch(() => undefined);
			}
		}
	);
});
