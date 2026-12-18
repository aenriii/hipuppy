import Foundation
import XCTest
@testable import HiPuppy

final class ErrorMapperTests: XCTestCase {

    func testMapsAllKnownApiErrorCodes() {
        let expected: [String: String] = [
            "network": "error.network",
            "internal": "error.internal",
            "unauthorized": "error.unauthorized",
            "not_found": "error.not_found",
            "rate_limited": "error.rate_limited",
            "too_large": "error.too_large",
            "bad_username": "error.bad_username",
            "username_taken": "error.username_taken",
            "email_taken": "error.email_taken",
            "bad_email": "error.bad_email",
            "bad_credentials": "error.bad_credentials",
            "bad_totp": "error.bad_totp",
            "totp_reused": "error.totp_reused",
            "ceremony_expired": "error.ceremony_expired",
            "passkey_failed": "error.passkey_failed",
            "age_required": "error.age_required",
            "dom_only": "error.dom_only",
            "sub_only": "error.sub_only",
            "not_your_mark": "error.not_your_mark",
            "proof_required": "error.proof_required",
            "cap_reached": "error.cap_reached",
            "paused": "error.paused",
            "ended": "error.ended",
            "insufficient_points": "error.insufficient_points",
            "sold_out": "error.sold_out",
            "stale": "error.stale",
            "context_exists": "error.context_exists",
            "request_exists": "error.request_exists",
            "last_login_method": "error.last_login_method",
            "unlock": "error.unlock",
            "signature": "error.signature",
        ]

        for (code, key) in expected {
            XCTAssertEqual(ErrorMapper.localizationKey(forCode: code), key, "Code \(code)")
        }
    }

    func testUnknownCodesFallBackToGeneric() {
        XCTAssertEqual(ErrorMapper.localizationKey(forCode: "some_future_error"), "error.generic")
        XCTAssertEqual(ErrorMapper.localizationKey(forCode: ""), "error.generic")
    }

    func testMapsTypedErrorsAppropriately() {
        XCTAssertEqual(
            ErrorMapper.localizationKey(for: ApiError(code: "stale", status: 409, serverMessage: "conflict")),
            "error.stale"
        )
        XCTAssertEqual(ErrorMapper.localizationKey(for: CoreError.Unlock), "error.unlock")
        XCTAssertEqual(ErrorMapper.localizationKey(for: CoreError.Signature), "error.signature")
        XCTAssertEqual(ErrorMapper.localizationKey(for: CoreError.Used), "error.generic")
        XCTAssertEqual(ErrorMapper.localizationKey(for: PhotoTooLargeError()), "error.photo_too_large")
        XCTAssertEqual(ErrorMapper.localizationKey(for: URLError(.notConnectedToInternet)), "error.network")
    }
}
