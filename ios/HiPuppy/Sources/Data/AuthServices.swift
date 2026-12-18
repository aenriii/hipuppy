import AuthenticationServices
import CryptoKit
import Foundation
import UIKit

public struct PasskeyCeremonyResult: Sendable {
    public let credentialJSON: JSONValue
    public let credentialIdB64: String
    public let prfFirst: Data?
}

/// Native iOS Passkey (WebAuthn + PRF) and Sign in with Apple coordinator using `AuthenticationServices`.
@MainActor
public final class AuthServices {
    public static let shared = AuthServices()

    private init() {}

    // MARK: - Passkey Registration (with PRF extension)

    public func createPasskey(serverOptions: JSONValue) async throws -> PasskeyCeremonyResult {
        let pk = serverOptions["publicKey"] ?? serverOptions
        guard
            let rpId = pk["rp"]?["id"]?.stringValue,
            let challengeB64 = pk["challenge"]?.stringValue,
            let challenge = Base64URL.decode(challengeB64),
            let userObj = pk["user"],
            let userName = userObj["name"]?.stringValue,
            let userIdB64 = userObj["id"]?.stringValue,
            let userID = Base64URL.decode(userIdB64)
        else {
            throw AuthFlowError.passkeyFailed
        }

        let provider = ASAuthorizationPlatformPublicKeyCredentialProvider(relyingPartyIdentifier: rpId)
        let request = provider.createCredentialRegistrationRequest(
            challenge: challenge,
            name: userName,
            userID: userID
        )
        request.userVerificationPreference = .preferred

        if let excluded = pk["excludeCredentials"]?.arrayValue {
            request.excludedCredentials = excluded.compactMap { item in
                guard let idStr = item["id"]?.stringValue, let idData = Base64URL.decode(idStr) else {
                    return nil
                }
                return ASAuthorizationPlatformPublicKeyCredentialDescriptor(credentialID: idData)
            }
        }

        let salt = prfSalt()
        let prfValues = ASAuthorizationPublicKeyCredentialPRFAssertionInput.InputValues(
            saltInput1: salt,
            saltInput2: nil
        )
        request.prf = ASAuthorizationPublicKeyCredentialPRFRegistrationInput.inputValues(prfValues)

        let authorization = try await performAuthorization(requests: [request])
        guard let registration = authorization.credential as? ASAuthorizationPlatformPublicKeyCredentialRegistration,
              let attestation = registration.rawAttestationObject
        else {
            throw AuthFlowError.passkeyFailed
        }

        let credIdB64 = Base64URL.encode(registration.credentialID)
        let credentialJSON: JSONValue = .object([
            "id": .string(credIdB64),
            "rawId": .string(credIdB64),
            "type": .string("public-key"),
            "response": .object([
                "attestationObject": .string(Base64URL.encode(attestation)),
                "clientDataJSON": .string(Base64URL.encode(registration.rawClientDataJSON)),
            ]),
            "extensions": .object([:]),
        ])

        let prfFirst: Data? = registration.prf?.first.map { key in
            key.withUnsafeBytes { Data($0) }
        }

        return PasskeyCeremonyResult(
            credentialJSON: credentialJSON,
            credentialIdB64: credIdB64,
            prfFirst: prfFirst
        )
    }

    // MARK: - Passkey Assertion (with PRF extension)

    public func assertPasskey(serverOptions: JSONValue) async throws -> PasskeyCeremonyResult {
        let pk = serverOptions["publicKey"] ?? serverOptions
        guard
            let rpId = pk["rpId"]?.stringValue,
            let challengeB64 = pk["challenge"]?.stringValue,
            let challenge = Base64URL.decode(challengeB64)
        else {
            throw AuthFlowError.passkeyFailed
        }

        let provider = ASAuthorizationPlatformPublicKeyCredentialProvider(relyingPartyIdentifier: rpId)
        let request = provider.createCredentialAssertionRequest(challenge: challenge)
        request.userVerificationPreference = .preferred

        if let allowed = pk["allowCredentials"]?.arrayValue {
            request.allowedCredentials = allowed.compactMap { item in
                guard let idStr = item["id"]?.stringValue, let idData = Base64URL.decode(idStr) else {
                    return nil
                }
                return ASAuthorizationPlatformPublicKeyCredentialDescriptor(credentialID: idData)
            }
        }

        let salt = prfSalt()
        let prfValues = ASAuthorizationPublicKeyCredentialPRFAssertionInput.InputValues(
            saltInput1: salt,
            saltInput2: nil
        )
        request.prf = ASAuthorizationPublicKeyCredentialPRFAssertionInput(
            inputValues: prfValues,
            perCredentialInputValues: nil
        )

        let authorization = try await performAuthorization(requests: [request])
        guard let assertion = authorization.credential as? ASAuthorizationPlatformPublicKeyCredentialAssertion else {
            throw AuthFlowError.passkeyFailed
        }

        let credIdB64 = Base64URL.encode(assertion.credentialID)
        let userHandleValue: JSONValue = assertion.userID.isEmpty
            ? .null
            : .string(Base64URL.encode(assertion.userID))

        let credentialJSON: JSONValue = .object([
            "id": .string(credIdB64),
            "rawId": .string(credIdB64),
            "type": .string("public-key"),
            "response": .object([
                "authenticatorData": .string(Base64URL.encode(assertion.rawAuthenticatorData)),
                "clientDataJSON": .string(Base64URL.encode(assertion.rawClientDataJSON)),
                "signature": .string(Base64URL.encode(assertion.signature)),
                "userHandle": userHandleValue,
            ]),
            "extensions": .object([:]),
        ])

        let prfFirst: Data? = assertion.prf.map { output in
            output.first.withUnsafeBytes { Data($0) }
        }

        return PasskeyCeremonyResult(
            credentialJSON: credentialJSON,
            credentialIdB64: credIdB64,
            prfFirst: prfFirst
        )
    }

    // MARK: - Sign in with Apple

    public func signInWithApple() async throws -> String {
        let provider = ASAuthorizationAppleIDProvider()
        let request = provider.createRequest()
        // We don't request email or full name: server verifies identityToken and keeps only HMAC(sub).
        request.requestedScopes = []

        let authorization = try await performAuthorization(requests: [request])
        guard
            let appleCredential = authorization.credential as? ASAuthorizationAppleIDCredential,
            let tokenData = appleCredential.identityToken,
            let idToken = String(data: tokenData, encoding: .utf8),
            !idToken.isEmpty
        else {
            throw AuthFlowError.appleSignInFailed
        }
        return idToken
    }

    // MARK: - ASAuthorizationController Bridge

    private func performAuthorization(requests: [ASAuthorizationRequest]) async throws -> ASAuthorization {
        try await withCheckedThrowingContinuation { continuation in
            let runner = AuthorizationRunner(continuation: continuation)
            let controller = ASAuthorizationController(authorizationRequests: requests)
            controller.delegate = runner
            controller.presentationContextProvider = runner
            runner.retainSelf(controller: controller)
            controller.performRequests()
        }
    }
}

@MainActor
private final class AuthorizationRunner: NSObject, ASAuthorizationControllerDelegate, ASAuthorizationControllerPresentationContextProviding {
    private var continuation: CheckedContinuation<ASAuthorization, Error>?
    private var retainedController: ASAuthorizationController?
    private var selfCycle: AuthorizationRunner?

    init(continuation: CheckedContinuation<ASAuthorization, Error>) {
        self.continuation = continuation
        super.init()
    }

    func retainSelf(controller: ASAuthorizationController) {
        self.retainedController = controller
        self.selfCycle = self
    }

    private func finish(with result: Result<ASAuthorization, Error>) {
        guard let cont = continuation else { return }
        continuation = nil
        retainedController = nil
        selfCycle = nil
        cont.resume(with: result)
    }

    nonisolated func presentationAnchor(for controller: ASAuthorizationController) -> ASPresentationAnchor {
        MainActor.assumeIsolated {
            let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            if let keyWindow = scenes.flatMap(\.windows).first(where: \.isKeyWindow) {
                return keyWindow
            }
            if let firstWindow = scenes.flatMap(\.windows).first {
                return firstWindow
            }
            if let scene = scenes.first {
                return UIWindow(windowScene: scene)
            }
            return UIWindow()
        }
    }

    nonisolated func authorizationController(
        controller: ASAuthorizationController,
        didCompleteWithAuthorization authorization: ASAuthorization
    ) {
        Task { @MainActor in
            self.finish(with: .success(authorization))
        }
    }

    nonisolated func authorizationController(
        controller: ASAuthorizationController,
        didCompleteWithError error: Error
    ) {
        Task { @MainActor in
            if let authErr = error as? ASAuthorizationError, authErr.code == .canceled {
                self.finish(with: .failure(AuthFlowError.cancelled))
            } else {
                self.finish(with: .failure(AuthFlowError.passkeyFailed))
            }
        }
    }
}
