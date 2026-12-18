import Foundation
import Security

public struct StoredSessionMeta: Codable, Equatable, Sendable {
    public let accountId: String
    public let sessionId: String
    public var username: String?
    public var sealedIdentity: String
    public var publicIdentityJson: String

    public init(
        accountId: String,
        sessionId: String,
        username: String?,
        sealedIdentity: String,
        publicIdentityJson: String
    ) {
        self.accountId = accountId
        self.sessionId = sessionId
        self.username = username
        self.sealedIdentity = sealedIdentity
        self.publicIdentityJson = publicIdentityJson
    }
}

public protocol CredentialStore: Sendable {
    func saveTokens(_ tokens: TokenPair) async
    func getTokens() async -> TokenPair?
    func saveSessionMeta(_ meta: StoredSessionMeta) async
    func getSessionMeta() async -> StoredSessionMeta?
    func saveRootKey(_ rootKey: Data) async
    func getRootKey() async -> Data?
    func saveContextKey(contextId: String, keyBytes: Data) async
    func getContextKey(contextId: String) async -> Data?
    func removeContextKey(contextId: String) async
    func wipe() async
}

/// Keychain-backed store for account root key, cached context keys, tokens, and session metadata.
/// Uses `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` for every item so keys never leave
/// the device via iCloud Keychain or unencrypted backups, and wipes all items on sign-out.
public actor KeychainCredentialStore: CredentialStore {
    private let service: String

    private static let tokensAccount = "session.tokens"
    private static let metaAccount = "session.meta"
    private static let rootKeyAccount = "vault.root_key"
    private static func contextKeyAccount(_ id: String) -> String { "vault.ctx.\(id)" }

    public init(service: String = "app.hipuppy.ios.vault") {
        self.service = service
    }

    public func saveTokens(_ tokens: TokenPair) {
        guard let data = try? HiPuppyJSON.makeEncoder().encode(tokens) else { return }
        upsert(data, account: Self.tokensAccount)
    }

    public func getTokens() -> TokenPair? {
        guard let data = read(account: Self.tokensAccount) else { return nil }
        return try? HiPuppyJSON.makeDecoder().decode(TokenPair.self, from: data)
    }

    public func saveSessionMeta(_ meta: StoredSessionMeta) {
        guard let data = try? HiPuppyJSON.makeEncoder().encode(meta) else { return }
        upsert(data, account: Self.metaAccount)
    }

    public func getSessionMeta() -> StoredSessionMeta? {
        guard let data = read(account: Self.metaAccount) else { return nil }
        return try? HiPuppyJSON.makeDecoder().decode(StoredSessionMeta.self, from: data)
    }

    public func saveRootKey(_ rootKey: Data) {
        upsert(rootKey, account: Self.rootKeyAccount)
    }

    public func getRootKey() -> Data? {
        read(account: Self.rootKeyAccount)
    }

    public func saveContextKey(contextId: String, keyBytes: Data) {
        upsert(keyBytes, account: Self.contextKeyAccount(contextId))
    }

    public func getContextKey(contextId: String) -> Data? {
        read(account: Self.contextKeyAccount(contextId))
    }

    public func removeContextKey(contextId: String) {
        delete(account: Self.contextKeyAccount(contextId))
    }

    public func wipe() {
        let query: [CFString: Any] = [
            kSecClass: kSecClassGenericPassword,
            kSecAttrService: service,
        ]
        SecItemDelete(query as CFDictionary)
    }

    private func upsert(_ data: Data, account: String) {
        let baseQuery: [CFString: Any] = [
            kSecClass: kSecClassGenericPassword,
            kSecAttrService: service,
            kSecAttrAccount: account,
        ]
        let attributes: [CFString: Any] = [
            kSecValueData: data,
            kSecAttrAccessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        let status = SecItemUpdate(baseQuery as CFDictionary, attributes as CFDictionary)
        if status == errSecItemNotFound {
            var addQuery = baseQuery
            addQuery[kSecValueData] = data
            addQuery[kSecAttrAccessible] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            SecItemAdd(addQuery as CFDictionary, nil)
        }
    }

    private func read(account: String) -> Data? {
        let query: [CFString: Any] = [
            kSecClass: kSecClassGenericPassword,
            kSecAttrService: service,
            kSecAttrAccount: account,
            kSecReturnData: true,
            kSecMatchLimit: kSecMatchLimitOne,
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess else { return nil }
        return result as? Data
    }

    private func delete(account: String) {
        let query: [CFString: Any] = [
            kSecClass: kSecClassGenericPassword,
            kSecAttrService: service,
            kSecAttrAccount: account,
        ]
        SecItemDelete(query as CFDictionary)
    }
}

/// In-memory credential store for unit tests and previews.
public actor InMemoryCredentialStore: CredentialStore {
    private var tokens: TokenPair?
    private var meta: StoredSessionMeta?
    private var rootKey: Data?
    private var contextKeys: [String: Data] = [:]

    public init() {}

    public func saveTokens(_ tokens: TokenPair) { self.tokens = tokens }
    public func getTokens() -> TokenPair? { tokens }
    public func saveSessionMeta(_ meta: StoredSessionMeta) { self.meta = meta }
    public func getSessionMeta() -> StoredSessionMeta? { meta }
    public func saveRootKey(_ rootKey: Data) { self.rootKey = rootKey }
    public func getRootKey() -> Data? { rootKey }
    public func saveContextKey(contextId: String, keyBytes: Data) { contextKeys[contextId] = keyBytes }
    public func getContextKey(contextId: String) -> Data? { contextKeys[contextId] }
    public func removeContextKey(contextId: String) { contextKeys.removeValue(forKey: contextId) }

    public func wipe() {
        tokens = nil
        meta = nil
        rootKey = nil
        contextKeys.removeAll()
    }
}
