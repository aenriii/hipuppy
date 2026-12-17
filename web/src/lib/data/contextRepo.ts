import type { ApiClient } from '$lib/api/client';
import { ApiError, PhotoTooLargeError } from '$lib/api/errors';
import type {
	ActionBodyPayload,
	ActionCloseOut,
	ActionOut,
	ActionRule,
	BlobRef,
	CheckInBodyPayload,
	CheckInOut,
	CompletionBodyPayload,
	CompletionOut,
	ContextMetaPayload,
	ContextOut,
	CreateCompletionResponse,
	CreateRedemptionResponse,
	LedgerNotePayload,
	LedgerOut,
	LimitsPayload,
	Mood,
	ReasonBodyPayload,
	RedemptionBodyPayload,
	RedemptionOut,
	ReportCategory,
	RewardBodyPayload,
	RewardOut
} from '$lib/api/types';
import {
	Context as CoreContext,
	blobMaxBytes,
	blobOpen,
	blobSeal,
	newId,
	safetyNumber,
	sealBox
} from '$lib/core';
import type { SessionManager } from './session';

export interface DecryptedAction {
	raw: ActionOut;
	body: ActionBodyPayload;
}

export interface DecryptedCompletion {
	raw: CompletionOut;
	body: CompletionBodyPayload | null;
	voidReason: string | null;
}

export interface DecryptedReward {
	raw: RewardOut;
	body: RewardBodyPayload;
}

export interface DecryptedRedemption {
	raw: RedemptionOut;
	body: RedemptionBodyPayload | null;
	reason: string | null;
}

export interface DecryptedLedgerEntry {
	raw: LedgerOut;
	note: string | null;
}

export interface DecryptedCheckIn {
	raw: CheckInOut;
	body: CheckInBodyPayload;
}

export interface ContextSnapshot {
	context: ContextOut;
	meta: ContextMetaPayload;
	limits: LimitsPayload;
	actions: DecryptedAction[];
	completions: DecryptedCompletion[];
	rewards: DecryptedReward[];
	redemptions: DecryptedRedemption[];
	ledger: DecryptedLedgerEntry[];
	checkins: DecryptedCheckIn[];
}

const encoder = new TextEncoder();

export class ContextRepository {
	private readonly api: ApiClient;
	private readonly session: SessionManager;

	constructor(api: ApiClient, session: SessionManager) {
		this.api = api;
		this.session = session;
	}

	async loadContext(contextId: string): Promise<ContextSnapshot> {
		const [ctx, rawActions, rawCompletions, rawRewards, rawRedemptions, rawLedger, rawCheckins] =
			await Promise.all([
				this.api.getContext(contextId),
				this.api.listActions(contextId),
				this.api.listCompletions(contextId, { limit: 100 }),
				this.api.listRewards(contextId),
				this.api.listRedemptions(contextId, { limit: 100 }),
				this.api.listLedger(contextId, { limit: 100 }),
				this.api.listCheckins(contextId, 50)
			]);

		const key = await this.session.openContext(ctx);
		const meta = this.decryptMeta(key, ctx);
		const limits = this.decryptLimits(key, ctx);

		const actions: DecryptedAction[] = rawActions.map((a) => {
			const opened = this.openPayload<ActionBodyPayload>(key, 'action', a.id, a.sealed_body);
			return {
				raw: a,
				body: opened ?? { v: 1, title: '?', reminders: [] }
			};
		});

		const completions: DecryptedCompletion[] = rawCompletions.map((c) => {
			const body = c.sealed_body
				? this.openPayload<CompletionBodyPayload>(key, 'completion', c.id, c.sealed_body)
				: null;
			const voidReason = c.sealed_void_reason
				? (this.openPayload<ReasonBodyPayload>(key, 'void', c.id, c.sealed_void_reason)?.reason ??
					null)
				: null;
			return { raw: c, body, voidReason };
		});

		const rewards: DecryptedReward[] = rawRewards.map((r) => {
			const opened = this.openPayload<RewardBodyPayload>(key, 'reward', r.id, r.sealed_body);
			return {
				raw: r,
				body: opened ?? { v: 1, title: '?' }
			};
		});

		const redemptions: DecryptedRedemption[] = rawRedemptions.map((red) => {
			const body = red.sealed_body
				? this.openPayload<RedemptionBodyPayload>(key, 'redemption', red.id, red.sealed_body)
				: null;
			const reason = red.sealed_reason
				? (this.openPayload<ReasonBodyPayload>(key, 'decline', red.id, red.sealed_reason)?.reason ??
					null)
				: null;
			return { raw: red, body, reason };
		});

		const ledger: DecryptedLedgerEntry[] = rawLedger.map((entry) => {
			let note: string | null = null;
			if (entry.sealed_note) {
				if (entry.reason === 'void' && entry.ref_id) {
					note =
						this.openPayload<ReasonBodyPayload>(key, 'void', entry.ref_id, entry.sealed_note)
							?.reason ?? null;
				} else {
					note =
						this.openPayload<LedgerNotePayload>(key, 'ledger_note', ctx.id, entry.sealed_note)
							?.note ??
						this.openPayload<LedgerNotePayload>(key, 'ledger_note', entry.id, entry.sealed_note)
							?.note ??
						null;
				}
			}
			return { raw: entry, note };
		});

		const checkins: DecryptedCheckIn[] = [];
		for (const ci of rawCheckins) {
			const body = this.openPayload<CheckInBodyPayload>(key, 'checkin', ci.id, ci.sealed_body);
			if (body) {
				checkins.push({ raw: ci, body });
			}
		}

		return {
			context: ctx,
			meta,
			limits,
			actions,
			completions,
			rewards,
			redemptions,
			ledger,
			checkins
		};
	}

	// Actions -----------------------------------------------------------------------------

	async createAction(
		context: ContextOut,
		rule: ActionRule,
		body: ActionBodyPayload
	): Promise<DecryptedAction> {
		const key = await this.session.openContext(context);
		const id = newId();
		const sealed = key.seal('action', id, JSON.stringify({ ...body, v: 1 }));
		const out = await this.api.createAction(context.id, {
			id,
			rule,
			sealed_body: sealed
		});
		return { raw: out, body: { ...body, v: 1 } };
	}

	async updateAction(
		context: ContextOut,
		actionId: string,
		patch: { rule?: ActionRule; body?: ActionBodyPayload; active?: boolean }
	): Promise<DecryptedAction> {
		const key = await this.session.openContext(context);
		const sealed = patch.body
			? key.seal('action', actionId, JSON.stringify({ ...patch.body, v: 1 }))
			: undefined;
		const out = await this.api.updateAction(context.id, actionId, {
			...(patch.rule !== undefined ? { rule: patch.rule } : {}),
			...(sealed !== undefined ? { sealed_body: sealed } : {}),
			...(patch.active !== undefined ? { active: patch.active } : {})
		});
		const resolvedBody =
			patch.body ??
			this.openPayload<ActionBodyPayload>(key, 'action', actionId, out.sealed_body) ?? {
				v: 1,
				title: '?',
				reminders: []
			};
		return { raw: out, body: resolvedBody };
	}

	async deleteAction(contextId: string, actionId: string): Promise<void> {
		await this.api.deleteAction(contextId, actionId);
	}

	actionHistory(contextId: string, actionId: string): Promise<ActionCloseOut[]> {
		return this.api.actionHistory(contextId, actionId);
	}

	// Completions & Proof Blobs -----------------------------------------------------------

	async claimAction(
		context: ContextOut,
		actionId: string,
		note?: string | null,
		photoJpegBytes?: Uint8Array | null
	): Promise<CreateCompletionResponse> {
		const key = await this.session.openContext(context);
		const completionId = newId();
		const proofRefs: BlobRef[] = [];

		if (photoJpegBytes) {
			if (photoJpegBytes.byteLength > blobMaxBytes()) {
				throw new PhotoTooLargeError();
			}
			const { tickets } = await this.api.getBlobTickets(1);
			const ticket = tickets[0];
			const sealedBlob = blobSeal(photoJpegBytes);
			let blobKey: string;
			let sealedBytes: Uint8Array;
			try {
				blobKey = sealedBlob.key;
				sealedBytes = new Uint8Array(sealedBlob.sealed);
			} finally {
				sealedBlob.free();
			}
			const uploaded = await this.api.uploadBlob(ticket, sealedBytes);
			this.session.putCachedBlob(uploaded.id, photoJpegBytes);
			proofRefs.push({
				id: uploaded.id,
				key: blobKey,
				delete_token: uploaded.delete_token,
				mime: 'image/jpeg',
				len: photoJpegBytes.byteLength
			});
		}

		const cleanNote = note?.trim() || null;
		let sealedBody: string | null = null;
		if (cleanNote || proofRefs.length > 0) {
			const payload: CompletionBodyPayload = {
				v: 1,
				note: cleanNote,
				proof: proofRefs
			};
			sealedBody = key.seal('completion', completionId, JSON.stringify(payload));
		}

		return this.api.createCompletion(context.id, {
			id: completionId,
			action_id: actionId,
			sealed_body: sealedBody,
			has_proof: proofRefs.length > 0
		});
	}

	async voidCompletion(
		context: ContextOut,
		completionId: string,
		reason?: string | null
	): Promise<number> {
		const key = await this.session.openContext(context);
		const clean = reason?.trim() || null;
		const sealed = clean
			? key.seal('void', completionId, JSON.stringify({ v: 1, reason: clean }))
			: null;
		const res = await this.api.voidCompletion(context.id, completionId, sealed);
		return res.balance;
	}

	async loadBlobImage(ref: BlobRef): Promise<Uint8Array> {
		const cached = this.session.getCachedBlob(ref.id);
		if (cached) return cached;
		const sealed = await this.api.downloadBlob(ref.id);
		const plain = blobOpen(ref.key, sealed);
		this.session.putCachedBlob(ref.id, plain);
		return plain;
	}

	// Rewards & Redemptions ---------------------------------------------------------------

	async createReward(
		context: ContextOut,
		cost: number,
		maxClaims: number | null,
		body: RewardBodyPayload
	): Promise<DecryptedReward> {
		const key = await this.session.openContext(context);
		const id = newId();
		const sealed = key.seal('reward', id, JSON.stringify({ ...body, v: 1 }));
		const out = await this.api.createReward(context.id, {
			id,
			cost,
			max_claims: maxClaims,
			sealed_body: sealed
		});
		return { raw: out, body: { ...body, v: 1 } };
	}

	async updateReward(
		context: ContextOut,
		rewardId: string,
		cost: number,
		maxClaims: number | null,
		body: RewardBodyPayload,
		active: boolean
	): Promise<DecryptedReward> {
		const key = await this.session.openContext(context);
		const sealed = key.seal('reward', rewardId, JSON.stringify({ ...body, v: 1 }));
		const out = await this.api.updateReward(context.id, rewardId, {
			cost,
			max_claims: maxClaims,
			sealed_body: sealed,
			active
		});
		return { raw: out, body: { ...body, v: 1 } };
	}

	async deleteReward(contextId: string, rewardId: string): Promise<void> {
		await this.api.deleteReward(contextId, rewardId);
	}

	async redeemReward(
		context: ContextOut,
		rewardId: string,
		note?: string | null
	): Promise<CreateRedemptionResponse> {
		const key = await this.session.openContext(context);
		const id = newId();
		const clean = note?.trim() || null;
		const sealed = clean
			? key.seal('redemption', id, JSON.stringify({ v: 1, note: clean }))
			: null;
		return this.api.createRedemption(context.id, {
			id,
			reward_id: rewardId,
			sealed_body: sealed
		});
	}

	async fulfillRedemption(contextId: string, redemptionId: string): Promise<void> {
		await this.api.fulfillRedemption(contextId, redemptionId);
	}

	async declineRedemption(
		context: ContextOut,
		redemptionId: string,
		reason?: string | null
	): Promise<number> {
		const key = await this.session.openContext(context);
		const clean = reason?.trim() || null;
		const sealed = clean
			? key.seal('decline', redemptionId, JSON.stringify({ v: 1, reason: clean }))
			: null;
		const res = await this.api.declineRedemption(context.id, redemptionId, sealed);
		return res.balance;
	}

	// Manual points -----------------------------------------------------------------------

	async adjustPoints(context: ContextOut, delta: number, note?: string | null): Promise<number> {
		const key = await this.session.openContext(context);
		const clean = note?.trim() || null;
		const sealed = clean
			? key.seal('ledger_note', context.id, JSON.stringify({ v: 1, note: clean }))
			: null;
		const res = await this.api.adjustLedger(context.id, {
			delta,
			sealed_note: sealed,
			idempotency_key: newId()
		});
		return res.balance;
	}

	// Meta & Limits (optimistic concurrency with 409 stale reload & reapply) --------------

	async updateMeta(
		contextId: string,
		transform: (current: ContextMetaPayload) => ContextMetaPayload
	): Promise<{ meta: ContextMetaPayload; version: number }> {
		let ctx = await this.api.getContext(contextId);
		const key = await this.session.openContext(ctx);
		for (let attempt = 0; attempt < 3; attempt++) {
			const current = this.decryptMeta(key, ctx);
			const updated: ContextMetaPayload = { ...transform(current), v: 1 };
			const sealed = key.seal('meta', ctx.id, JSON.stringify(updated));
			try {
				const res = await this.api.setMeta(ctx.id, sealed, ctx.meta_version);
				return { meta: updated, version: res.version };
			} catch (err) {
				if (err instanceof ApiError && err.status === 409 && err.code === 'stale' && attempt < 2) {
					ctx = await this.api.getContext(contextId);
					continue;
				}
				throw err;
			}
		}
		throw new ApiError('stale', 409, 'Could not save meta after retries');
	}

	async updateTimezone(contextId: string, tz: string): Promise<void> {
		await this.api.setTz(contextId, tz);
	}

	async updateLimits(
		contextId: string,
		transform: (current: LimitsPayload) => LimitsPayload
	): Promise<{ limits: LimitsPayload; version: number }> {
		let ctx = await this.api.getContext(contextId);
		const key = await this.session.openContext(ctx);
		for (let attempt = 0; attempt < 3; attempt++) {
			const current = this.decryptLimits(key, ctx);
			const updated: LimitsPayload = { ...transform(current), v: 1 };
			const sealed = key.seal('limits', ctx.id, JSON.stringify(updated));
			try {
				const res = await this.api.setLimits(ctx.id, sealed, ctx.limits_version);
				return { limits: updated, version: res.version };
			} catch (err) {
				if (err instanceof ApiError && err.status === 409 && err.code === 'stale' && attempt < 2) {
					ctx = await this.api.getContext(contextId);
					continue;
				}
				throw err;
			}
		}
		throw new ApiError('stale', 409, 'Could not save limits after retries');
	}

	async ackLimits(contextId: string, version: number): Promise<void> {
		try {
			await this.api.ackLimits(contextId, version);
		} catch (err) {
			if (err instanceof ApiError && err.status === 409 && err.code === 'stale') {
				const refreshed = await this.api.getContext(contextId);
				await this.api.ackLimits(contextId, refreshed.limits_version);
			} else {
				throw err;
			}
		}
	}

	// Check-ins, Pause/Resume, Safety Number, Report, Leave -------------------------------

	async addCheckIn(context: ContextOut, mood: Mood, note?: string | null): Promise<void> {
		const key = await this.session.openContext(context);
		const id = newId();
		const payload: CheckInBodyPayload = {
			v: 1,
			mood,
			note: note?.trim() || null
		};
		const sealed = key.seal('checkin', id, JSON.stringify(payload));
		await this.api.addCheckin(context.id, { id, sealed_body: sealed });
	}

	async pauseContext(contextId: string): Promise<void> {
		await this.api.pauseContext(contextId);
	}

	async resumeContext(contextId: string): Promise<void> {
		await this.api.resumeContext(contextId);
	}

	async leaveContext(contextId: string): Promise<void> {
		await this.api.leaveContext(contextId);
		await this.session.evictContext(contextId);
	}

	computeSafetyNumber(context: ContextOut): string | null {
		if (!context.partner?.public_identity) return null;
		const vault = this.session.requireVault();
		try {
			return safetyNumber(vault.publicIdentity(), JSON.stringify(context.partner.public_identity));
		} catch {
			return null;
		}
	}

	async submitReport(
		snapshot: ContextSnapshot,
		category: ReportCategory,
		includeRecentHistory: boolean,
		extraNote?: string | null
	): Promise<void> {
		const username = snapshot.context.partner?.username ?? null;
		let modKey: string | null = null;
		try {
			modKey = (await this.api.getModerationKey()).key;
		} catch {
			modKey = null;
		}

		let sealedEvidence: string | null = null;
		const cleanNote = extraNote?.trim() || null;
		if (modKey && (includeRecentHistory || cleanNote)) {
			const evidence: Record<string, unknown> = { category };
			if (cleanNote) evidence.note = cleanNote;
			if (includeRecentHistory) {
				evidence.context_id = snapshot.context.id;
				evidence.actions = snapshot.actions.slice(0, 20).map((a) => ({
					title: a.body.title,
					...(a.body.description ? { description: a.body.description } : {})
				}));
				evidence.recent_completions = snapshot.completions.slice(0, 20).map((c) => ({
					created_at: c.raw.created_at,
					...(c.body?.note ? { note: c.body.note } : {}),
					...(c.voidReason ? { void_reason: c.voidReason } : {})
				}));
				evidence.recent_checkins = snapshot.checkins.slice(0, 10).map((ci) => ({
					created_at: ci.raw.created_at,
					mood: ci.body.mood,
					...(ci.body.note ? { note: ci.body.note } : {})
				}));
			}
			sealedEvidence = sealBox(modKey, 'report', encoder.encode(JSON.stringify(evidence)));
		}

		await this.api.createReport({
			username,
			category,
			sealed_evidence: sealedEvidence
		});
	}

	// Helpers -----------------------------------------------------------------------------

	private decryptMeta(key: CoreContext, ctx: ContextOut): ContextMetaPayload {
		if (!ctx.sealed_meta) return { v: 1 };
		return this.openPayload<ContextMetaPayload>(key, 'meta', ctx.id, ctx.sealed_meta) ?? { v: 1 };
	}

	private decryptLimits(key: CoreContext, ctx: ContextOut): LimitsPayload {
		if (!ctx.sealed_limits) return { v: 1, hard: [], soft: [] };
		const opened = this.openPayload<LimitsPayload>(key, 'limits', ctx.id, ctx.sealed_limits);
		return opened
			? { v: 1, hard: opened.hard ?? [], soft: opened.soft ?? [], notes: opened.notes ?? null }
			: { v: 1, hard: [], soft: [] };
	}

	private openPayload<T>(
		key: CoreContext,
		kind: string,
		entityId: string,
		sealed: string
	): T | null {
		try {
			const pt = key.open(kind, entityId, sealed);
			return JSON.parse(pt) as T;
		} catch {
			return null;
		}
	}
}
