import type { CredentialStore, StoredSessionMeta, TokenPair } from './types';

export class InMemoryCredentialStore implements CredentialStore {
	private tokens: TokenPair | null = null;
	private meta: StoredSessionMeta | null = null;
	private rootKey: Uint8Array | null = null;
	private contextKeys = new Map<string, Uint8Array>();

	async getTokens(): Promise<TokenPair | null> {
		return this.tokens ? { ...this.tokens } : null;
	}

	async saveTokens(tokens: TokenPair): Promise<void> {
		this.tokens = { ...tokens };
	}

	async getSessionMeta(): Promise<StoredSessionMeta | null> {
		return this.meta ? { ...this.meta } : null;
	}

	async saveSessionMeta(meta: StoredSessionMeta): Promise<void> {
		this.meta = { ...meta };
	}

	async getRootKey(): Promise<Uint8Array | null> {
		return this.rootKey ? new Uint8Array(this.rootKey) : null;
	}

	async saveRootKey(rootKey: Uint8Array): Promise<void> {
		this.rootKey = new Uint8Array(rootKey);
	}

	async getContextKey(contextId: string): Promise<Uint8Array | null> {
		const k = this.contextKeys.get(contextId);
		return k ? new Uint8Array(k) : null;
	}

	async saveContextKey(contextId: string, keyBytes: Uint8Array): Promise<void> {
		this.contextKeys.set(contextId, new Uint8Array(keyBytes));
	}

	async removeContextKey(contextId: string): Promise<void> {
		this.contextKeys.delete(contextId);
	}

	async wipe(): Promise<void> {
		if (this.rootKey) this.rootKey.fill(0);
		for (const k of this.contextKeys.values()) k.fill(0);
		this.tokens = null;
		this.meta = null;
		this.rootKey = null;
		this.contextKeys.clear();
	}
}
