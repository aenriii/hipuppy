import { AdminApiClient } from '$lib/api/adminClient';
import { ApiClient } from '$lib/api/client';
import { getAdminBaseUrl, getV1BaseUrl } from '$lib/config';
import { initCore } from '$lib/core';
import { createSlowCryptoRunner } from '$lib/core/workerClient';
import { IndexedDbCredentialStore } from '$lib/storage/indexeddb';
import { InMemoryCredentialStore } from '$lib/storage/memory';
import { AuthRepository } from './authRepo';
import { ContextRepository } from './contextRepo';
import { HomeRepository } from './homeRepo';
import { SessionManager, type SessionState } from './session';
import { SettingsRepository } from './settingsRepo';

class AppServices {
	readonly store =
		typeof indexedDB !== 'undefined' && typeof crypto !== 'undefined' && crypto.subtle
			? new IndexedDbCredentialStore()
			: new InMemoryCredentialStore();
	readonly session = new SessionManager(this.store);
	readonly api = new ApiClient(getV1BaseUrl(), this.session);
	readonly adminApi = new AdminApiClient(getAdminBaseUrl());
	readonly worker = createSlowCryptoRunner();
	readonly auth = new AuthRepository(this.api, this.session, this.worker);
	readonly home = new HomeRepository(this.api, this.session);
	readonly context = new ContextRepository(this.api, this.session);
	readonly settings = new SettingsRepository(this.api, this.session, this.worker);

	sessionState = $state<SessionState>({ status: 'loading' });
	coreReady = $state<boolean>(false);
	bootError = $state<string | null>(null);
	private bootPromise: Promise<void> | null = null;

	constructor() {
		this.session.subscribe((next) => {
			this.sessionState = next;
		});
	}

	async boot(): Promise<void> {
		if (!this.bootPromise) {
			this.bootPromise = (async () => {
				try {
					await initCore();
					this.coreReady = true;
					await this.session.restore();
				} catch (err) {
					this.bootError = err instanceof Error ? err.message : String(err);
				}
			})();
		}
		await this.bootPromise;
	}
}

export const app = new AppServices();
