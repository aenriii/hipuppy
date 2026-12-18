import { createHmac } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { writeFileSync, mkdirSync } from 'node:fs';
import { beforeAll, describe, it } from 'vitest';
import { ApiClient } from '$lib/api/client';
import type { ActionRule } from '$lib/api/types';
import { ModerationKey, RecoveryCode, initCoreSync } from '$lib/core';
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


/**
 * Seeds demo accounts for screenshots and manual testing:
 *   HIPUPPY_SEED_DEMO=1 pnpm vitest run src/lib/__tests__/demo.seed.test.ts
 * Writes credentials (incl. TOTP secrets) to ../.dev/demo-accounts.json.
 * Dev server only; never point this at production.
 */
const SEED = process.env.HIPUPPY_SEED_DEMO === '1';

function rule(r: Partial<ActionRule>): ActionRule {
	return {
		period: { kind: 'daily' },
		goal: { kind: 'none' },
		per_completion: 1,
		period_success: 0,
		period_fail: 0,
		cap_per_period: null,
		proof: 'none',
		marker: 'sub',
		...r
	} as ActionRule;
}

async function signup(stack: ReturnType<typeof makeClientStack>, username: string, email: string, password: string) {
	const pending = await stack.auth.startPasswordSignup(email, password);
	const rc = RecoveryCode.generate();
	try {
		await stack.auth.finishPasswordSignup(pending, username, computeTotp(pending.totp.secret), rc);
	} finally {
		rc.free();
	}
	return pending.totp.secret as string;
}

describe.skipIf(!SEED)('demo seed', () => {
	beforeAll(() => {
		const here = dirname(fileURLToPath(import.meta.url));
		initCoreSync(readFileSync(resolve(here, '../core/generated/hipuppy_wasm_bg.wasm')));
	});

	it('creates luna (dom) and biscuit (sub) with a lived-in context', async () => {
		const tz = 'America/Indiana/Indianapolis';
		const pw = 'demo-password-please-change';
		const dom = makeClientStack();
		const sub = makeClientStack();
		const lunaTotp = await signup(dom, 'luna', 'luna@demo.hipuppy.test', pw);
		const biscuitTotp = await signup(sub, 'biscuit', 'biscuit@demo.hipuppy.test', pw);

		await dom.home.sendRequest(await dom.home.lookupUser('biscuit'), 'dom', 'wanna be my good pup? 🐾');
		const req = (await sub.home.loadRequests()).find((r) => r.raw.from_username === 'luna')!;
		const ctx = await sub.home.acceptRequest(req.raw, tz);
		const domCtx = await dom.api.getContext(ctx.id);

		await dom.context.updateMeta(ctx.id, (m) => ({
			...m,
			v: 1,
			points_name: 'bones',
			points_name_one: 'bone',
			pet_name: 'biscuit',
			dom_title: 'miss',
			praise: 'such a good pup!',
			sub_species: { kind: 'puppy' }
		}));

		const water = await dom.context.createAction(domCtx, rule({ goal: { kind: 'at_least', count: 6 }, per_completion: 1, period_success: 2 }), { v: 1, title: 'drink a glass of water', description: 'six a day, little by little', icon: 'water', reminders: [] });
		const shower = await dom.context.createAction(domCtx, rule({ period: { kind: 'weekly', week_start: 'monday' }, goal: { kind: 'at_least', count: 3 }, per_completion: 2, period_fail: -3 }), { v: 1, title: 'shower', description: 'warm water, fresh pup', icon: 'shower', reminders: [] });
		const goodnight = await dom.context.createAction(domCtx, rule({ per_completion: 2, cap_per_period: 1, proof: 'optional' }), { v: 1, title: 'text me goodnight', description: '', icon: 'moon', reminders: [] });
		await dom.context.createAction(domCtx, rule({ goal: { kind: 'at_most', count: 0 }, per_completion: 0, period_success: 1, period_fail: -1, marker: 'either' }), { v: 1, title: 'no doomscrolling after 11', description: 'phone goes on the charger', icon: 'phone', reminders: [] });

		const pats = await dom.context.createReward(domCtx, 5, null, { v: 1, title: 'head pats', description: 'as many as you want', icon: 'gift' });
		await dom.context.createReward(domCtx, 15, null, { v: 1, title: 'you pick the movie', description: '', icon: 'movie' });
		await dom.context.createReward(domCtx, 60, 1, { v: 1, title: 'a new plushie', description: 'any one you like', icon: 'gift' });

		const subCtx = (await sub.context.loadContext(ctx.id)).context;
		for (const note of ['first one!', 'with lemon', 'ok that was a big one']) await sub.context.claimAction(subCtx, water.raw.id, note, null);
		await sub.context.claimAction(subCtx, shower.raw.id, null, null);
		await sub.context.claimAction(subCtx, shower.raw.id, 'smells like strawberries', null);
		await sub.context.claimAction(subCtx, goodnight.raw.id, 'night night miss 💜', null);
		await sub.context.redeemReward(subCtx, pats.raw.id, 'pleeease');
		await dom.context.adjustPoints(domCtx, 10, 'so brave at the dentist today');
		await sub.context.addCheckIn(subCtx, 'good', 'feeling floaty and happy');
		await sub.context.updateLimits(ctx.id, (l) => ({ ...l, v: 1, hard: ['no public stuff', 'nothing about my job'], soft: ['ask before new rules'], notes: null }));

		// biscuit's own solo context
		const solo = await sub.home.createSolo(tz);
		await sub.context.updateMeta(solo.id, (m) => ({ ...m, v: 1, points_name: 'stars', points_name_one: 'star' }));
		const stretch = await sub.context.createAction(solo, rule({ per_completion: 1, marker: 'either' }), { v: 1, title: 'stretch for five minutes', description: '', icon: 'yoga', reminders: [] });
		await sub.context.createAction(solo, rule({ period: { kind: 'weekly', week_start: 'monday' }, goal: { kind: 'at_least', count: 2 }, per_completion: 3, marker: 'either' }), { v: 1, title: 'go for a walk', description: '', icon: 'walk', reminders: [] });
		await sub.context.claimAction(solo, stretch.raw.id, null, null);

		const here = dirname(fileURLToPath(import.meta.url));
		const out = resolve(here, '../../../../.dev/demo-accounts.json');
		mkdirSync(dirname(out), { recursive: true });
		writeFileSync(out, JSON.stringify({ password: pw, luna: { email: 'luna@demo.hipuppy.test', totp: lunaTotp }, biscuit: { email: 'biscuit@demo.hipuppy.test', totp: biscuitTotp }, context: ctx.id }, null, 2));
	}, 120_000);
});

/**
 * Admin-panel demo: step 1 (HIPUPPY_SEED_MODKEY=1) writes ../.dev/moderation.json;
 * restart the server with HIPUPPY_MODERATION_KEY set to its public key, then
 * step 2 (HIPUPPY_SEED_REPORT=1) files a report as biscuit, with evidence.
 */
describe.skipIf(process.env.HIPUPPY_SEED_MODKEY !== '1' && process.env.HIPUPPY_SEED_REPORT !== '1')('demo moderation', () => {
	const here = dirname(fileURLToPath(import.meta.url));
	const devDir = resolve(here, '../../../../.dev');
	beforeAll(() => {
		initCoreSync(readFileSync(resolve(here, '../core/generated/hipuppy_wasm_bg.wasm')));
	});

	it.skipIf(process.env.HIPUPPY_SEED_MODKEY !== '1')('generates a moderation key', () => {
		const k = ModerationKey.generate();
		writeFileSync(resolve(devDir, 'moderation.json'), JSON.stringify({ seed: k.seed(), public: k.publicKey() }, null, 2));
		k.free();
	});

	it.skipIf(process.env.HIPUPPY_SEED_REPORT !== '1')('files a report as biscuit', async () => {
		const acc = JSON.parse(readFileSync(resolve(devDir, 'demo-accounts.json'), 'utf8'));
		const s = makeClientStack();
		await s.auth.loginWithPassword(acc.biscuit.email, acc.password, computeTotp(acc.biscuit.totp));
		const snap = await s.context.loadContext(acc.context);
		await s.context.submitReport(snap, 'harassment', true, 'just testing the report flow for screenshots, luna is lovely');
	}, 60_000);
});
