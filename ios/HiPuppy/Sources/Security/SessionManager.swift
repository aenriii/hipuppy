import Foundation
import Observation

public enum SessionState: Equatable, Sendable {
    case loading
    case signedOut
    case locked(accountId: String, username: String?, sealedIdentity: String, publicIdentityJson: String)
    case unlocked(accountId: String, username: String?, publicIdentityJson: String, postRecoveryPrompt: Bool)
}

/// Actor holding the live Rust `Vault`, open `Context` keys, and memory-only decrypted blob LRU cache.
actor KeyVaultStorage {
    private let store: any CredentialStore
    private var vault: Vault?
    private var openContexts: [String: Context] = [:]
    private var blobCache: [String: Data] = [:]
    private var blobOrder: [String] = []
    private let maxBlobCacheEntries = 40

    init(store: any CredentialStore) {
        self.store = store
    }

    func restore() async -> SessionState {
        let tokens = await store.getTokens()
        let meta = await store.getSessionMeta()
        guard tokens != nil, let meta else {
            return .signedOut
        }
        if let rootKey = await store.getRootKey(),
           let restored = try? Vault.fromRootKey(rootKey: rootKey, sealedIdentity: meta.sealedIdentity)
        {
            self.vault = restored
            return .unlocked(
                accountId: meta.accountId,
                username: meta.username,
                publicIdentityJson: meta.publicIdentityJson,
                postRecoveryPrompt: false
            )
        }
        return .locked(
            accountId: meta.accountId,
            username: meta.username,
            sealedIdentity: meta.sealedIdentity,
            publicIdentityJson: meta.publicIdentityJson
        )
    }

    func onAuthenticatedUnlocked(
        session: SessionOut,
        unlockedVault: Vault,
        username: String?,
        postRecoveryPrompt: Bool
    ) async -> SessionState {
        let publicIdJson = (try? HiPuppyJSON.encodeToString(session.keys.publicIdentity)) ?? "{}"
        let tokens = TokenPair(
            accessToken: session.accessToken,
            accessExpiresAt: session.accessExpiresAt,
            refreshToken: session.refreshToken,
            refreshExpiresAt: session.refreshExpiresAt
        )
        let meta = StoredSessionMeta(
            accountId: session.keys.accountId,
            sessionId: session.sessionId,
            username: username,
            sealedIdentity: session.keys.sealedIdentity,
            publicIdentityJson: publicIdJson
        )
        await store.saveTokens(tokens)
        await store.saveSessionMeta(meta)
        await store.saveRootKey(unlockedVault.rootKey())
        self.vault = unlockedVault
        return .unlocked(
            accountId: meta.accountId,
            username: username,
            publicIdentityJson: publicIdJson,
            postRecoveryPrompt: postRecoveryPrompt
        )
    }

    func onAuthenticatedLocked(session: SessionOut, username: String?) async -> SessionState {
        let publicIdJson = (try? HiPuppyJSON.encodeToString(session.keys.publicIdentity)) ?? "{}"
        let tokens = TokenPair(
            accessToken: session.accessToken,
            accessExpiresAt: session.accessExpiresAt,
            refreshToken: session.refreshToken,
            refreshExpiresAt: session.refreshExpiresAt
        )
        let meta = StoredSessionMeta(
            accountId: session.keys.accountId,
            sessionId: session.sessionId,
            username: username,
            sealedIdentity: session.keys.sealedIdentity,
            publicIdentityJson: publicIdJson
        )
        await store.saveTokens(tokens)
        await store.saveSessionMeta(meta)
        self.vault = nil
        return .locked(
            accountId: meta.accountId,
            username: username,
            sealedIdentity: meta.sealedIdentity,
            publicIdentityJson: publicIdJson
        )
    }

    func unlockExistingSession(
        unlockedVault: Vault,
        sealedIdentity: String?,
        publicIdentityJson: String?,
        postRecoveryPrompt: Bool
    ) async throws -> SessionState {
        guard var meta = await store.getSessionMeta() else {
            throw CoreError.Unlock
        }
        if let sealedIdentity { meta.sealedIdentity = sealedIdentity }
        if let publicIdentityJson { meta.publicIdentityJson = publicIdentityJson }
        await store.saveSessionMeta(meta)
        await store.saveRootKey(unlockedVault.rootKey())
        self.vault = unlockedVault
        return .unlocked(
            accountId: meta.accountId,
            username: meta.username,
            publicIdentityJson: meta.publicIdentityJson,
            postRecoveryPrompt: postRecoveryPrompt
        )
    }

    func updateUsername(_ username: String?) async {
        guard var meta = await store.getSessionMeta() else { return }
        meta.username = username
        await store.saveSessionMeta(meta)
    }

    func requireVault() throws -> Vault {
        guard let vault else {
            throw CoreError.Unlock
        }
        return vault
    }

    func openContext(_ ctx: ContextOut, myAccountId: String?) async throws -> Context {
        if let existing = openContexts[ctx.id] {
            return existing
        }
        if let cachedBytes = await store.getContextKey(contextId: ctx.id),
           let restored = try? Context.fromBytes(contextId: ctx.id, key: cachedBytes)
        {
            openContexts[ctx.id] = restored
            return restored
        }

        let v = try requireVault()
        guard let sealedKey = ctx.sealedKey else {
            throw CoreError.Malformed("Missing sealed_key for context \(ctx.id)")
        }
        let sealedKeyJson = try HiPuppyJSON.encodeToString(sealedKey)
        let sealerIdentityJson: String
        if ctx.keySealerId == myAccountId {
            sealerIdentityJson = v.publicIdentity()
        } else {
            guard let partnerId = ctx.partner?.publicIdentity else {
                throw CoreError.Malformed("Missing partner identity for sealer \(ctx.keySealerId)")
            }
            sealerIdentityJson = try HiPuppyJSON.encodeToString(partnerId)
        }

        let opened = try v.openContext(
            contextId: ctx.id,
            sealedKeyJson: sealedKeyJson,
            sealerIdentityJson: sealerIdentityJson
        )
        await store.saveContextKey(contextId: ctx.id, keyBytes: opened.keyBytes())
        openContexts[ctx.id] = opened
        return opened
    }

    func cacheOpenContext(contextId: String, coreContext: Context) async {
        openContexts[contextId] = coreContext
        await store.saveContextKey(contextId: contextId, keyBytes: coreContext.keyBytes())
    }

    func evictContext(contextId: String) async {
        openContexts.removeValue(forKey: contextId)
        await store.removeContextKey(contextId: contextId)
    }

    func getCachedBlob(blobId: String) -> Data? {
        guard let value = blobCache[blobId] else { return nil }
        if let idx = blobOrder.firstIndex(of: blobId) {
            blobOrder.remove(at: idx)
            blobOrder.append(blobId)
        }
        return value
    }

    func putCachedBlob(blobId: String, plaintext: Data) {
        blobCache[blobId] = plaintext
        if let idx = blobOrder.firstIndex(of: blobId) {
            blobOrder.remove(at: idx)
        }
        blobOrder.append(blobId)
        while blobOrder.count > maxBlobCacheEntries {
            let evicted = blobOrder.removeFirst()
            blobCache.removeValue(forKey: evicted)
        }
    }

    func clearSession() async {
        openContexts.removeAll()
        vault = nil
        blobCache.removeAll()
        blobOrder.removeAll()
        await store.wipe()
    }
}

/// Observable session state coordinator and `TokenProvider` implementation.
@MainActor
@Observable
public final class SessionManager: TokenProvider {
    public private(set) var state: SessionState = .loading

    private let store: any CredentialStore
    private let storage: KeyVaultStorage
    private let onSignedOut: (@Sendable () async -> Void)?

    public init(
        store: any CredentialStore = KeychainCredentialStore(),
        onSignedOut: (@Sendable () async -> Void)? = nil
    ) {
        self.store = store
        self.storage = KeyVaultStorage(store: store)
        self.onSignedOut = onSignedOut
    }

    public func restore() async {
        state = await storage.restore()
    }

    public func onAuthenticatedUnlocked(
        session: SessionOut,
        unlockedVault: Vault,
        username: String?,
        postRecoveryPrompt: Bool = false
    ) async {
        state = await storage.onAuthenticatedUnlocked(
            session: session,
            unlockedVault: unlockedVault,
            username: username,
            postRecoveryPrompt: postRecoveryPrompt
        )
    }

    public func onAuthenticatedLocked(session: SessionOut, username: String?) async {
        state = await storage.onAuthenticatedLocked(session: session, username: username)
    }

    public func unlockExistingSession(
        unlockedVault: Vault,
        sealedIdentity: String? = nil,
        publicIdentityJson: String? = nil,
        postRecoveryPrompt: Bool = false
    ) async throws {
        state = try await storage.unlockExistingSession(
            unlockedVault: unlockedVault,
            sealedIdentity: sealedIdentity,
            publicIdentityJson: publicIdentityJson,
            postRecoveryPrompt: postRecoveryPrompt
        )
    }

    public func updateUsername(_ username: String?) async {
        await storage.updateUsername(username)
        switch state {
        case .unlocked(let accountId, _, let pubId, let prompt):
            state = .unlocked(accountId: accountId, username: username, publicIdentityJson: pubId, postRecoveryPrompt: prompt)
        case .locked(let accountId, _, let sealedId, let pubId):
            state = .locked(accountId: accountId, username: username, sealedIdentity: sealedId, publicIdentityJson: pubId)
        case .loading, .signedOut:
            break
        }
    }

    public func dismissPostRecoveryPrompt() {
        if case .unlocked(let accountId, let username, let pubId, true) = state {
            state = .unlocked(accountId: accountId, username: username, publicIdentityJson: pubId, postRecoveryPrompt: false)
        }
    }

    public var currentAccountId: String? {
        switch state {
        case .unlocked(let accountId, _, _, _), .locked(let accountId, _, _, _):
            return accountId
        case .loading, .signedOut:
            return nil
        }
    }

    public var currentUsername: String? {
        switch state {
        case .unlocked(_, let username, _, _), .locked(_, let username, _, _):
            return username
        case .loading, .signedOut:
            return nil
        }
    }

    public func requireVault() async throws -> Vault {
        try await storage.requireVault()
    }

    public func openContext(_ ctx: ContextOut) async throws -> Context {
        let myId = currentAccountId
        return try await storage.openContext(ctx, myAccountId: myId)
    }

    public func cacheOpenContext(contextId: String, coreContext: Context) async {
        await storage.cacheOpenContext(contextId: contextId, coreContext: coreContext)
    }

    public func evictContext(contextId: String) async {
        await storage.evictContext(contextId: contextId)
    }

    public func getCachedBlob(blobId: String) async -> Data? {
        await storage.getCachedBlob(blobId: blobId)
    }

    public func putCachedBlob(blobId: String, plaintext: Data) async {
        await storage.putCachedBlob(blobId: blobId, plaintext: plaintext)
    }

    public func clearSession() async {
        await storage.clearSession()
        state = .signedOut
        if let onSignedOut {
            await onSignedOut()
        }
    }

    // MARK: - TokenProvider (nonisolated so APIClient actor can call off-MainActor)

    public nonisolated func getTokens() async -> TokenPair? {
        await store.getTokens()
    }

    public nonisolated func saveTokens(_ tokens: TokenPair) async {
        await store.saveTokens(tokens)
    }

    public nonisolated func onSessionExpired() async {
        await clearSession()
    }
}
