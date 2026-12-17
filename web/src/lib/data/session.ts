import type { TokenProvider } from '$lib/api/client';
import type { ContextOut, SessionOut } from '$lib/api/types';
import { Context as CoreContext, Vault } from '$lib/core';
import type { CredentialStore, StoredSessionMeta, TokenPair } from '$lib/storage/types';

export type SessionState =
	| { status: 'loading' }
	| { status: 'signed_out' }
	| {
			status: 'locked';
			accountId: string;
			username: string | null;
			sealedIdentity: string;
			publicIdentityJson: string;
	  }
	| {
			status: 'unlocked';
			accountId: string;
			username: string | null;
			publicIdentityJson: string;
			postRecoveryPrompt: boolean;
	  };

type Listener = (state: SessionState) => void;

const MAX_BLOB_CACHE = 40;

/**
 * Holds the unlocked Vault, cached open Context keys, and memory-only LRU cache
 * for decrypted proof images. Persists secrets only through CredentialStore.
 */
export class SessionManager implements TokenProvider {
	private readonly store: CredentialStore;
	private state: SessionState = { status: 'loading' };
	private listeners = new Set<Listener>();
	private vault: Vault | null = null;
	private openContexts = new Map<string, CoreContext>();
	private blobCache = new Map<string, Uint8Array>();

	constructor(store: CredentialStore) {
		this.store = store;
	}

	getState(): SessionState {
		return this.state;
	}

	subscribe(listener: Listener): () => void {
		this.listeners.add(listener);
		listener(this.state);
		return () => {
			this.listeners.delete(listener);
		};
	}

	private setState(next: SessionState): void {
		this.state = next;
		for (const l of this.listeners) {
			l(next);
		}
	}

	async restore(): Promise<void> {
		const [tokens, meta] = await Promise.all([
			this.store.getTokens(),
			this.store.getSessionMeta()
		]);
		if (!tokens || !meta) {
			this.setState({ status: 'signed_out' });
			return;
		}
		const rootKey = await this.store.getRootKey();
		if (rootKey) {
			try {
				const restored = Vault.fromRootKey(rootKey, meta.sealedIdentity);
				this.replaceVault(restored);
				this.setState({
					status: 'unlocked',
					accountId: meta.accountId,
					username: meta.username,
					publicIdentityJson: meta.publicIdentityJson,
					postRecoveryPrompt: false
				});
				return;
			} catch {
				// Fall through to locked state
			}
		}
		this.setState({
			status: 'locked',
			accountId: meta.accountId,
			username: meta.username,
			sealedIdentity: meta.sealedIdentity,
			publicIdentityJson: meta.publicIdentityJson
		});
	}

	async onAuthenticatedUnlocked(
		session: SessionOut,
		unlockedVault: Vault,
		username: string | null,
		postRecoveryPrompt = false
	): Promise<void> {
		const publicIdentityJson = JSON.stringify(session.keys.public_identity);
		const tokens: TokenPair = {
			accessToken: session.access_token,
			accessExpiresAt: session.access_expires_at,
			refreshToken: session.refresh_token,
			refreshExpiresAt: session.refresh_expires_at
		};
		const meta: StoredSessionMeta = {
			accountId: session.keys.account_id,
			sessionId: session.session_id,
			username,
			sealedIdentity: session.keys.sealed_identity,
			publicIdentityJson
		};
		await this.store.saveTokens(tokens);
		await this.store.saveSessionMeta(meta);
		await this.store.saveRootKey(unlockedVault.rootKey());
		this.replaceVault(unlockedVault);
		this.setState({
			status: 'unlocked',
			accountId: meta.accountId,
			username,
			publicIdentityJson,
			postRecoveryPrompt
		});
	}

	async onAuthenticatedLocked(session: SessionOut, username: string | null): Promise<void> {
		const publicIdentityJson = JSON.stringify(session.keys.public_identity);
		const tokens: TokenPair = {
			accessToken: session.access_token,
			accessExpiresAt: session.access_expires_at,
			refreshToken: session.refresh_token,
			refreshExpiresAt: session.refresh_expires_at
		};
		const meta: StoredSessionMeta = {
			accountId: session.keys.account_id,
			sessionId: session.session_id,
			username,
			sealedIdentity: session.keys.sealed_identity,
			publicIdentityJson
		};
		await this.store.saveTokens(tokens);
		await this.store.saveSessionMeta(meta);
		this.replaceVault(null);
		this.setState({
			status: 'locked',
			accountId: meta.accountId,
			username,
			sealedIdentity: meta.sealedIdentity,
			publicIdentityJson
		});
	}

	async unlockExistingSession(
		unlockedVault: Vault,
		sealedIdentity?: string,
		publicIdentityJson?: string,
		postRecoveryPrompt = false
	): Promise<void> {
		const existing = await this.store.getSessionMeta();
		if (!existing) {
			throw new Error('Cannot unlock: no active session metadata');
		}
		const updated: StoredSessionMeta = {
			...existing,
			sealedIdentity: sealedIdentity ?? existing.sealedIdentity,
			publicIdentityJson: publicIdentityJson ?? existing.publicIdentityJson
		};
		await this.store.saveSessionMeta(updated);
		await this.store.saveRootKey(unlockedVault.rootKey());
		this.replaceVault(unlockedVault);
		this.setState({
			status: 'unlocked',
			accountId: updated.accountId,
			username: updated.username,
			publicIdentityJson: updated.publicIdentityJson,
			postRecoveryPrompt
		});
	}

	async updateUsername(username: string | null): Promise<void> {
		const existing = await this.store.getSessionMeta();
		if (!existing) return;
		await this.store.saveSessionMeta({ ...existing, username });
		if (this.state.status === 'unlocked' || this.state.status === 'locked') {
			this.setState({ ...this.state, username });
		}
	}

	dismissPostRecoveryPrompt(): void {
		if (this.state.status === 'unlocked' && this.state.postRecoveryPrompt) {
			this.setState({ ...this.state, postRecoveryPrompt: false });
		}
	}

	requireVault(): Vault {
		if (!this.vault) {
			throw new Error('unlock: Vault is locked');
		}
		return this.vault;
	}

	currentAccountId(): string | null {
		if (this.state.status === 'unlocked' || this.state.status === 'locked') {
			return this.state.accountId;
		}
		return null;
	}

	currentUsername(): string | null {
		if (this.state.status === 'unlocked' || this.state.status === 'locked') {
			return this.state.username;
		}
		return null;
	}

	async openContext(ctx: ContextOut): Promise<CoreContext> {
		const existing = this.openContexts.get(ctx.id);
		if (existing) return existing;

		const cachedBytes = await this.store.getContextKey(ctx.id);
		if (cachedBytes) {
			try {
				const restored = CoreContext.fromBytes(ctx.id, cachedBytes);
				this.openContexts.set(ctx.id, restored);
				return restored;
			} catch {
				// Re-open from sealed key
			}
		}

		const v = this.requireVault();
		if (!ctx.sealed_key) {
			throw new Error(`unlock: Missing sealed_key for context ${ctx.id}`);
		}
		const sealedKeyJson = JSON.stringify(ctx.sealed_key);
		const myAccountId = this.currentAccountId();
		let sealerIdentityJson: string;
		if (ctx.key_sealer_id === myAccountId) {
			sealerIdentityJson = v.publicIdentity();
		} else {
			if (!ctx.partner?.public_identity) {
				throw new Error(`signature: Missing partner identity for sealer ${ctx.key_sealer_id}`);
			}
			sealerIdentityJson = JSON.stringify(ctx.partner.public_identity);
		}

		const opened = v.openContext(ctx.id, sealedKeyJson, sealerIdentityJson);
		await this.store.saveContextKey(ctx.id, opened.keyBytes());
		this.openContexts.set(ctx.id, opened);
		return opened;
	}

	async cacheOpenContext(contextId: string, coreContext: CoreContext): Promise<void> {
		const old = this.openContexts.get(contextId);
		if (old && old !== coreContext) {
			try {
				old.free();
			} catch {
				// ignore
			}
		}
		this.openContexts.set(contextId, coreContext);
		await this.store.saveContextKey(contextId, coreContext.keyBytes());
	}

	async evictContext(contextId: string): Promise<void> {
		const old = this.openContexts.get(contextId);
		this.openContexts.delete(contextId);
		if (old) {
			try {
				old.free();
			} catch {
				// ignore
			}
		}
		await this.store.removeContextKey(contextId);
	}

	getCachedBlob(blobId: string): Uint8Array | null {
		const found = this.blobCache.get(blobId);
		if (!found) return null;
		// Refresh LRU position
		this.blobCache.delete(blobId);
		this.blobCache.set(blobId, found);
		return found;
	}

	putCachedBlob(blobId: string, plaintext: Uint8Array): void {
		if (this.blobCache.has(blobId)) {
			this.blobCache.delete(blobId);
		}
		this.blobCache.set(blobId, plaintext);
		while (this.blobCache.size > MAX_BLOB_CACHE) {
			const oldestKey = this.blobCache.keys().next().value;
			if (oldestKey === undefined) break;
			this.blobCache.delete(oldestKey);
		}
	}

	async clearSession(): Promise<void> {
		for (const ctx of this.openContexts.values()) {
			try {
				ctx.free();
			} catch {
				// ignore
			}
		}
		this.openContexts.clear();
		this.replaceVault(null);
		this.blobCache.clear();
		await this.store.wipe();
		this.setState({ status: 'signed_out' });
	}

	// TokenProvider -----------------------------------------------------------------------

	getTokens(): Promise<TokenPair | null> {
		return this.store.getTokens();
	}

	saveTokens(tokens: TokenPair): Promise<void> {
		return this.store.saveTokens(tokens);
	}

	async onSessionExpired(): Promise<void> {
		await this.clearSession();
	}

	private replaceVault(next: Vault | null): void {
		if (this.vault && this.vault !== next) {
			try {
				this.vault.free();
			} catch {
				// ignore
			}
		}
		this.vault = next;
	}
}
