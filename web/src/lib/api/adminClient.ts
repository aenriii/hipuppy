import { parseApiError } from './client';
import { NetworkError } from './errors';
import type {
	AdminAuditOut,
	AdminMeOut,
	AdminReportOut,
	AdminStatsOut,
	OkResponse
} from './types';

export class AdminApiClient {
	private readonly baseUrl: string;
	private readonly fetchImpl: typeof fetch;

	constructor(
		baseUrl: string,
		fetchImpl: typeof fetch = (...args) => globalThis.fetch(...args)
	) {
		this.baseUrl = baseUrl.replace(/\/+$/, '');
		this.fetchImpl = fetchImpl;
	}

	get loginUrl(): string {
		return `${this.baseUrl}/login`;
	}

	me(): Promise<AdminMeOut> {
		return this.request('GET', '/me');
	}

	logout(): Promise<OkResponse> {
		return this.request('POST', '/logout', {});
	}

	stats(): Promise<AdminStatsOut> {
		return this.request('GET', '/stats');
	}

	reports(status: 'open' | 'actioned' | 'dismissed' | 'any' = 'open'): Promise<AdminReportOut[]> {
		const qs = `?status=${encodeURIComponent(status)}`;
		return this.request('GET', `/reports${qs}`);
	}

	resolveReport(
		id: string,
		status: 'actioned' | 'dismissed',
		ban: boolean
	): Promise<OkResponse> {
		return this.request('POST', `/reports/${encodeURIComponent(id)}/resolve`, {
			status,
			ban
		});
	}

	setBanned(accountId: string, banned: boolean): Promise<OkResponse> {
		return this.request('POST', `/accounts/${encodeURIComponent(accountId)}/ban`, {
			banned
		});
	}

	audit(): Promise<AdminAuditOut[]> {
		return this.request('GET', '/audit');
	}

	private async request<T>(method: 'GET' | 'POST', path: string, body?: unknown): Promise<T> {
		const headers: Record<string, string> = {};
		let bodyStr: string | undefined;
		if (method === 'POST') {
			headers['x-admin'] = '1';
		}
		if (body !== undefined) {
			headers['content-type'] = 'application/json';
			bodyStr = JSON.stringify(body);
		}
		let resp: Response;
		try {
			resp = await this.fetchImpl(`${this.baseUrl}${path}`, {
				method,
				credentials: 'include',
				headers,
				body: bodyStr
			});
		} catch (err) {
			throw new NetworkError(err instanceof Error ? err.message : 'Network error');
		}
		const bytes = new Uint8Array(await resp.arrayBuffer());
		if (resp.status < 200 || resp.status >= 300) {
			throw parseApiError(resp.status, bytes);
		}
		if (bytes.byteLength === 0) return {} as T;
		return JSON.parse(new TextDecoder().decode(bytes)) as T;
	}
}
