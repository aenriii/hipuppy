import Foundation

public struct PendingPasswordSignup: Sendable {
    public let registration: PasswordRegistration
    public let ceremony: String
    public let registrationResponse: String
    public let totp: TotpSetupDto
}

public struct PendingPasskeyCeremony: Sendable {
    public let ceremony: String
    public let options: JSONValue
}

public final class AuthRepository: Sendable {
    public static let termsVersion: Int32 = 1
    public static let platform = "ios"

    private let api: APIClient
    private let sessionManager: SessionManager
    private let reminders: any ReminderCoordinating
    private let pushManager: PushManager

    public init(
        api: APIClient,
        sessionManager: SessionManager,
        reminders: any ReminderCoordinating,
        pushManager: PushManager
    ) {
        self.api = api
        self.sessionManager = sessionManager
        self.reminders = reminders
        self.pushManager = pushManager
    }

    // MARK: - Email + Password Signup

    public func startPasswordSignup(email: String, password: String) async throws -> PendingPasswordSignup {
        let reg = try await Task.detached(priority: .userInitiated) {
            try PasswordRegistration.start(password: password)
        }.value

        let start = try await api.passwordSignupStart(
            PasswordSignupStartRequest(
                email: email.trimmingCharacters(in: .whitespacesAndNewlines),
                registrationRequest: reg.request()
            )
        )
        return PendingPasswordSignup(
            registration: reg,
            ceremony: start.ceremony,
            registrationResponse: start.registrationResponse,
            totp: start.totp
        )
    }

    public func finishPasswordSignup(
        pending: PendingPasswordSignup,
        username: String,
        totpCode: String,
        recoveryCode: RecoveryCode
    ) async throws {
        let cleanUser = RuleValidator.normalizeUsername(username)
        let (uploadMsg, vault, bundleVal) = try await Task.detached(priority: .userInitiated) {
            let fin = try pending.registration.finish(registrationResponse: pending.registrationResponse)
            let v = Vault.create()
            let pwWrap = v.wrap(unlocker: .password, secret: fin.exportKey, credential: nil)
            let bundleStr = try v.accountBundle(
                username: cleanUser,
                recovery: recoveryCode,
                extraWraps: [pwWrap],
                termsVersion: Self.termsVersion,
                platform: Self.platform
            )
            let val = try JSONValue.parse(bundleStr)
            return (fin.message, v, val)
        }.value

        let session = try await api.passwordSignupFinish(
            PasswordSignupFinishRequest(
                ceremony: pending.ceremony,
                registrationUpload: uploadMsg,
                totpCode: totpCode.trimmingCharacters(in: .whitespacesAndNewlines),
                account: bundleVal
            )
        )
        await sessionManager.onAuthenticatedUnlocked(session: session, unlockedVault: vault, username: cleanUser)
        await pushManager.uploadTokenIfPossible()
    }

    // MARK: - Passkey Signup

    public func startPasskeySignup(username: String) async throws -> PendingPasskeyCeremony {
        let cleanUser = RuleValidator.normalizeUsername(username)
        let powOut = try await api.pow()
        let nonce = try await Task.detached(priority: .userInitiated) {
            try solvePow(challenge: powOut.challenge)
        }.value

        let start = try await api.passkeySignupStart(
            PasskeySignupStartRequest(
                username: cleanUser,
                powChallenge: powOut.challenge,
                powNonce: nonce
            )
        )
        return PendingPasskeyCeremony(ceremony: start.ceremony, options: start.options)
    }

    public func finishPasskeySignup(
        ceremony: String,
        username: String,
        result: PasskeyCeremonyResult,
        recoveryCode: RecoveryCode
    ) async throws {
        let cleanUser = RuleValidator.normalizeUsername(username)
        let (vault, bundleVal) = try await Task.detached(priority: .userInitiated) {
            let v = Vault.create()
            let bundleStr = try v.accountBundle(
                username: cleanUser,
                recovery: recoveryCode,
                extraWraps: [],
                termsVersion: Self.termsVersion,
                platform: Self.platform
            )
            let val = try JSONValue.parse(bundleStr)
            return (v, val)
        }.value

        let session = try await api.passkeySignupFinish(
            PasskeySignupFinishRequest(
                ceremony: ceremony,
                credential: result.credentialJSON,
                account: bundleVal
            )
        )
        await sessionManager.onAuthenticatedUnlocked(session: session, unlockedVault: vault, username: cleanUser)

        if let prfFirst = result.prfFirst {
            let wrap = vault.wrap(unlocker: .passkey, secret: prfFirst, credential: result.credentialIdB64)
            _ = try? await api.putWrap(wrapJSON: wrap.json)
        }
        await pushManager.uploadTokenIfPossible()
    }

    // MARK: - Sign in with Apple (OAuth)

    public func signInWithApple(idToken: String) async throws -> OAuthSignInResponse {
        let resp = try await api.oauthSignIn(
            OAuthSignInRequest(provider: "apple", idToken: idToken, platform: Self.platform)
        )
        if resp.status == "signed_in", let session = resp.session {
            await sessionManager.onAuthenticatedLocked(session: session, username: nil)
            if let me = try? await api.getMe(), let username = me.username {
                await sessionManager.updateUsername(username)
            }
            await pushManager.uploadTokenIfPossible()
        }
        return resp
    }

    public func finishOAuthSignup(ceremony: String, username: String, recoveryCode: RecoveryCode) async throws {
        let cleanUser = RuleValidator.normalizeUsername(username)
        let (vault, bundleVal) = try await Task.detached(priority: .userInitiated) {
            let v = Vault.create()
            let bundleStr = try v.accountBundle(
                username: cleanUser,
                recovery: recoveryCode,
                extraWraps: [],
                termsVersion: Self.termsVersion,
                platform: Self.platform
            )
            let val = try JSONValue.parse(bundleStr)
            return (v, val)
        }.value

        let session = try await api.oauthSignup(OAuthSignupRequest(ceremony: ceremony, account: bundleVal))
        await sessionManager.onAuthenticatedUnlocked(session: session, unlockedVault: vault, username: cleanUser)
        await pushManager.uploadTokenIfPossible()
    }

    // MARK: - Password Sign-in

    public func loginWithPassword(email: String, password: String, totpCode: String) async throws {
        let login = try await Task.detached(priority: .userInitiated) {
            try PasswordLogin.start(password: password)
        }.value

        let start = try await api.passwordLoginStart(
            PasswordLoginStartRequest(
                email: email.trimmingCharacters(in: .whitespacesAndNewlines),
                credentialRequest: login.request()
            )
        )
        let fin = try await Task.detached(priority: .userInitiated) {
            try login.finish(credentialResponse: start.credentialResponse)
        }.value

        let session = try await api.passwordLoginFinish(
            PasswordLoginFinishRequest(
                ceremony: start.ceremony,
                credentialFinalization: fin.message,
                totpCode: totpCode.trimmingCharacters(in: .whitespacesAndNewlines),
                platform: Self.platform
            )
        )
        let keysJson = try HiPuppyJSON.encodeToString(session.keys)
        let vault = try await Task.detached(priority: .userInitiated) {
            try Vault.unlock(keyBundleJson: keysJson, unlocker: .password, secret: fin.exportKey, credential: nil)
        }.value

        await sessionManager.onAuthenticatedUnlocked(session: session, unlockedVault: vault, username: nil)
        if let me = try? await api.getMe(), let username = me.username {
            await sessionManager.updateUsername(username)
        }
        await pushManager.uploadTokenIfPossible()
    }

    // MARK: - Passkey Sign-in

    public func startPasskeyLogin(username: String) async throws -> PendingPasskeyCeremony {
        let cleanUser = RuleValidator.normalizeUsername(username)
        let start = try await api.passkeyLoginStart(PasskeyLoginStartRequest(username: cleanUser))
        return PendingPasskeyCeremony(ceremony: start.ceremony, options: start.options)
    }

    public func finishPasskeyLogin(
        ceremony: String,
        username: String,
        result: PasskeyCeremonyResult
    ) async throws {
        let cleanUser = RuleValidator.normalizeUsername(username)
        let session = try await api.passkeyLoginFinish(
            PasskeyLoginFinishRequest(
                ceremony: ceremony,
                credential: result.credentialJSON,
                platform: Self.platform
            )
        )

        if let prf = result.prfFirst,
           session.keys.wraps.contains(where: { $0.unlocker == "passkey" && $0.credential == result.credentialIdB64 })
        {
            let keysJson = try HiPuppyJSON.encodeToString(session.keys)
            let credId = result.credentialIdB64
            let unlocked = await Task.detached(priority: .userInitiated) {
                try? Vault.unlock(keyBundleJson: keysJson, unlocker: .passkey, secret: prf, credential: credId)
            }.value
            if let unlocked {
                await sessionManager.onAuthenticatedUnlocked(session: session, unlockedVault: unlocked, username: cleanUser)
                await pushManager.uploadTokenIfPossible()
                return
            }
        }

        await sessionManager.onAuthenticatedLocked(session: session, username: cleanUser)
        await pushManager.uploadTokenIfPossible()
    }

    // MARK: - Recovery Sign-in

    public func loginWithRecovery(username: String, recoveryCodeText: String) async throws {
        let cleanUser = RuleValidator.normalizeUsername(username)
        let rc = try await Task.detached(priority: .userInitiated) {
            try RecoveryCode.parse(text: recoveryCodeText)
        }.value

        let start = try await api.recoveryStart(RecoveryStartRequest(username: cleanUser))
        let sig = try await Task.detached(priority: .userInitiated) {
            try rc.signChallenge(challenge: start.challenge)
        }.value

        let session = try await api.recoveryFinish(
            RecoveryFinishRequest(ceremony: start.ceremony, signature: sig, platform: Self.platform)
        )
        let keysJson = try HiPuppyJSON.encodeToString(session.keys)
        let vault = try await Task.detached(priority: .userInitiated) {
            try Vault.unlockWithRecovery(keyBundleJson: keysJson, code: rc)
        }.value

        await sessionManager.onAuthenticatedUnlocked(
            session: session,
            unlockedVault: vault,
            username: cleanUser,
            postRecoveryPrompt: true
        )
        await pushManager.uploadTokenIfPossible()
    }

    // MARK: - Unlock existing session

    public func unlockWithRecovery(recoveryCodeText: String) async throws {
        let rc = try await Task.detached(priority: .userInitiated) {
            try RecoveryCode.parse(text: recoveryCodeText)
        }.value

        let keys = try await api.getKeys()
        let keysJson = try HiPuppyJSON.encodeToString(keys)
        let pubIdJson = try HiPuppyJSON.encodeToString(keys.publicIdentity)
        let vault = try await Task.detached(priority: .userInitiated) {
            try Vault.unlockWithRecovery(keyBundleJson: keysJson, code: rc)
        }.value

        try await sessionManager.unlockExistingSession(
            unlockedVault: vault,
            sealedIdentity: keys.sealedIdentity,
            publicIdentityJson: pubIdJson
        )
    }

    public func unlockWithPasskeyResult(_ result: PasskeyCeremonyResult) async throws {
        guard let prf = result.prfFirst else {
            throw CoreError.Unlock
        }
        let keys = try await api.getKeys()
        let keysJson = try HiPuppyJSON.encodeToString(keys)
        let pubIdJson = try HiPuppyJSON.encodeToString(keys.publicIdentity)
        let credId = result.credentialIdB64
        let vault = try await Task.detached(priority: .userInitiated) {
            try Vault.unlock(keyBundleJson: keysJson, unlocker: .passkey, secret: prf, credential: credId)
        }.value

        try await sessionManager.unlockExistingSession(
            unlockedVault: vault,
            sealedIdentity: keys.sealedIdentity,
            publicIdentityJson: pubIdJson
        )
    }

    // MARK: - Sign out

    public func signOut() async {
        await pushManager.unregisterPushIfPossible()
        _ = try? await api.logout()
        await reminders.clearAll()
        await sessionManager.clearSession()
    }
}
