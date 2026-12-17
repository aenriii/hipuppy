import type { ApiClient } from '$lib/api/client';
import type {
	ContextMetaPayload,
	ContextOut,
	NoticeOut,
	PersonOut,
	RequestBodyPayload,
	RequestOut,
	SealedContextKeyDto
} from '$lib/api/types';
import { newId, sealBox, verifyIdentity } from '$lib/core';
import { normalizeUsername } from './rules';
import type { SessionManager } from './session';

export interface HomeContextItem {
	context: ContextOut;
	meta: ContextMetaPayload;
}

export interface DecryptedRequest {
	raw: RequestOut;
	message: string | null;
}

export interface HomeSnapshot {
	contexts: HomeContextItem[];
	incomingRequestCount: number;
	notices: NoticeOut[];
}

const encoder = new TextEncoder();
const decoder = new TextDecoder();

export function detectBrowserTimeZone(): string {
	try {
		return Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
	} catch {
		return 'UTC';
	}
}

export class HomeRepository {
	private readonly api: ApiClient;
	private readonly session: SessionManager;

	constructor(api: ApiClient, session: SessionManager) {
		this.api = api;
		this.session = session;
	}

	async loadHome(): Promise<HomeSnapshot> {
		const [rawContexts, requests, notices] = await Promise.all([
			this.api.listContexts(),
			this.api.listRequests(),
			this.api.listNotices()
		]);

		const contexts: HomeContextItem[] = await Promise.all(
			rawContexts.map(async (ctx) => ({
				context: ctx,
				meta: await this.decryptMetaSafe(ctx)
			}))
		);

		return {
			contexts,
			incomingRequestCount: requests.filter((r) => r.direction === 'incoming').length,
			notices
		};
	}

	private async decryptMetaSafe(ctx: ContextOut): Promise<ContextMetaPayload> {
		if (!ctx.sealed_meta) return { v: 1 };
		try {
			const open = await this.session.openContext(ctx);
			const json = open.open('meta', ctx.id, ctx.sealed_meta);
			return JSON.parse(json) as ContextMetaPayload;
		} catch {
			return { v: 1 };
		}
	}

	async loadRequests(): Promise<DecryptedRequest[]> {
		const vault = this.session.requireVault();
		const requests = await this.api.listRequests();
		return requests.map((req) => {
			let message: string | null = null;
			if (req.direction === 'incoming' && req.sealed_body) {
				try {
					const bytes = vault.openBox('request', req.sealed_body);
					const payload = JSON.parse(decoder.decode(bytes)) as RequestBodyPayload;
					message = payload.message ?? null;
				} catch {
					message = null;
				}
			}
			return { raw: req, message };
		});
	}

	async lookupUser(username: string): Promise<PersonOut> {
		const clean = normalizeUsername(username);
		const person = await this.api.lookupUser(clean);
		const idJson = JSON.stringify(person.public_identity);
		if (!verifyIdentity(idJson)) {
			throw new Error('signature: partner identity binding failed');
		}
		return person;
	}

	async sendRequest(
		partner: PersonOut,
		role: 'dom' | 'sub',
		message?: string | null
	): Promise<RequestOut> {
		const trimmed = message?.trim();
		let sealedBody: string | null = null;
		if (trimmed && trimmed.length > 0) {
			const payload: RequestBodyPayload = { v: 1, message: trimmed };
			sealedBody = sealBox(
				partner.public_identity.enc,
				'request',
				encoder.encode(JSON.stringify(payload))
			);
		}
		return this.api.createRequest({
			to_username: partner.username,
			role,
			sealed_body: sealedBody
		});
	}

	async acceptRequest(
		request: RequestOut,
		tz: string = detectBrowserTimeZone()
	): Promise<ContextOut> {
		const vault = this.session.requireVault();
		if (!request.from_username) {
			throw new Error('Requester has no username');
		}
		const partner = await this.lookupUser(request.from_username);
		const contextId = newId();
		const nc = vault.newContext(contextId, JSON.stringify(partner.public_identity));
		try {
			const key = nc.takeKey();
			if (!key) throw new Error('Missing generated context key');
			const forMe = JSON.parse(nc.forMe) as SealedContextKeyDto;
			if (!nc.forThem) throw new Error('Missing partner sealed key');
			const forThem = JSON.parse(nc.forThem) as SealedContextKeyDto;

			const created = await this.api.acceptRequest(request.id, {
				context_id: contextId,
				tz,
				key_for_me: forMe,
				key_for_them: forThem
			});
			await this.session.cacheOpenContext(contextId, key);
			return created;
		} finally {
			nc.free();
		}
	}

	async denyRequest(id: string): Promise<void> {
		await this.api.denyRequest(id);
	}

	async cancelRequest(id: string): Promise<void> {
		await this.api.cancelRequest(id);
	}

	async blockUser(username: string): Promise<void> {
		await this.api.blockUser(normalizeUsername(username));
	}

	async dismissNotice(id: string): Promise<void> {
		await this.api.dismissNotice(id);
	}

	async createSolo(tz: string = detectBrowserTimeZone()): Promise<ContextOut> {
		const vault = this.session.requireVault();
		const contextId = newId();
		const nc = vault.newContext(contextId, null);
		try {
			const key = nc.takeKey();
			if (!key) throw new Error('Missing generated solo context key');
			const forMe = JSON.parse(nc.forMe) as SealedContextKeyDto;
			const created = await this.api.createSoloContext({
				id: contextId,
				tz,
				key: forMe
			});
			await this.session.cacheOpenContext(contextId, key);
			return created;
		} finally {
			nc.free();
		}
	}
}
