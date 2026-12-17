export interface TokenPair {
	accessToken: string;
	accessExpiresAt: string;
	refreshToken: string;
	refreshExpiresAt: string;
}

export interface StoredSessionMeta {
	accountId: string;
	sessionId: string;
	username: string | null;
	sealedIdentity: string;
	publicIdentityJson: string;
}

export interface CredentialStore {
	getTokens(): Promise<TokenPair | null>;
	saveTokens(tokens: TokenPair): Promise<void>;
	getSessionMeta(): Promise<StoredSessionMeta | null>;
	saveSessionMeta(meta: StoredSessionMeta): Promise<void>;
	getRootKey(): Promise<Uint8Array | null>;
	saveRootKey(rootKey: Uint8Array): Promise<void>;
	getContextKey(contextId: string): Promise<Uint8Array | null>;
	saveContextKey(contextId: string, keyBytes: Uint8Array): Promise<void>;
	removeContextKey(contextId: string): Promise<void>;
	wipe(): Promise<void>;
}
