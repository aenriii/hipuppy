import Foundation
import XCTest
@testable import HiPuppy

final class ApiModelsTests: XCTestCase {

    func testAccountBundleMatchesDocsExample() throws {
        let sample = """
        {
          "username": "jane",
          "public_identity": {"sign": "abc", "enc": "def", "binding": "ghi"},
          "sealed_identity": "jkl",
          "recovery_pk": "mno",
          "wraps": [
            {"unlocker": "recovery", "wrapped": "w1"},
            {"unlocker": "password", "wrapped": "w2"}
          ],
          "age_confirmed": true,
          "terms_version": 1,
          "platform": "ios"
        }
        """

        let decoded = try HiPuppyJSON.decode(AccountBundleDto.self, from: sample)
        XCTAssertEqual(decoded.username, "jane")
        XCTAssertEqual(decoded.wraps.count, 2)
        XCTAssertEqual(decoded.wraps[0].unlocker, "recovery")
        XCTAssertNil(decoded.wraps[0].credential)
        XCTAssertTrue(decoded.ageConfirmed)
        XCTAssertEqual(decoded.termsVersion, 1)
        XCTAssertEqual(decoded.platform, "ios")

        let reencoded = try HiPuppyJSON.encodeToString(decoded)
        XCTAssertEqual(try HiPuppyJSON.decode(AccountBundleDto.self, from: reencoded), decoded)
    }

    func testSessionOutMatchesDocsExample() throws {
        let sample = """
        {
          "access_token": "tok_a",
          "access_expires_at": "2026-12-17T18:00:00Z",
          "refresh_token": "tok_r",
          "refresh_expires_at": "2027-01-17T18:00:00Z",
          "session_id": "01940000-0000-7000-8000-000000000001",
          "keys": {
            "account_id": "01940000-0000-7000-8000-000000000002",
            "public_identity": {"sign": "s", "enc": "e", "binding": "b"},
            "sealed_identity": "si",
            "wraps": [{"unlocker": "password", "credential": null, "wrapped": "ww"}]
          }
        }
        """

        let session = try HiPuppyJSON.decode(SessionOut.self, from: sample)
        XCTAssertEqual(session.accessToken, "tok_a")
        XCTAssertEqual(session.refreshToken, "tok_r")
        XCTAssertEqual(session.keys.wraps.count, 1)
        let roundTripped = try HiPuppyJSON.decode(SessionOut.self, from: HiPuppyJSON.encodeToString(session))
        XCTAssertEqual(roundTripped, session)
    }

    func testContextOutMatchesDocsExample() throws {
        let sample = """
        {
          "id": "01940000-0000-7000-8000-000000000010",
          "role": "dom",
          "dom_id": "01940000-0000-7000-8000-000000000001",
          "sub_id": "01940000-0000-7000-8000-000000000002",
          "partner": {
            "account_id": "01940000-0000-7000-8000-000000000002",
            "username": "john",
            "public_identity": {"sign": "s", "enc": "e", "binding": "b"}
          },
          "status": "active",
          "tz": "America/Indiana/Indianapolis",
          "balance": 12,
          "created_at": "2026-12-17T17:00:00Z",
          "paused_at": null,
          "sealed_key": {"enc": "k1", "ct": "k2", "sig": "k3"},
          "key_sealer_id": "01940000-0000-7000-8000-000000000002",
          "sealed_meta": "meta_ct",
          "meta_version": 3,
          "sealed_limits": null,
          "limits_version": 0,
          "limits_ack_version": 0
        }
        """

        let ctx = try HiPuppyJSON.decode(ContextOut.self, from: sample)
        XCTAssertEqual(ctx.role, "dom")
        XCTAssertTrue(ctx.isDom)
        XCTAssertEqual(ctx.partner?.username, "john")
        XCTAssertEqual(ctx.balance, 12)
        XCTAssertEqual(ctx.metaVersion, 3)
        let roundTripped = try HiPuppyJSON.decode(ContextOut.self, from: HiPuppyJSON.encodeToString(ctx))
        XCTAssertEqual(roundTripped, ctx)
    }

    func testActionRuleMatchesDocsExampleAndAllPeriodVariants() throws {
        let sample = """
        {
          "period": {"kind": "weekly", "week_start": "monday"},
          "goal": {"kind": "at_least", "count": 3},
          "per_completion": 2,
          "period_success": 0,
          "period_fail": -3,
          "cap_per_period": null,
          "proof": "optional",
          "marker": "sub"
        }
        """

        let rule = try HiPuppyJSON.decode(ActionRule.self, from: sample)
        XCTAssertEqual(rule.period, .weekly(weekStart: .monday))
        XCTAssertEqual(rule.goal, .atLeast(3))
        XCTAssertEqual(rule.perCompletion, 2)
        XCTAssertEqual(rule.periodFail, -3)
        XCTAssertEqual(rule.proof, .optional)
        XCTAssertEqual(rule.marker, .sub)

        let reencoded = try HiPuppyJSON.encodeToString(rule)
        XCTAssertEqual(try HiPuppyJSON.decode(ActionRule.self, from: reencoded), rule)

        let everyN = ActionRule(
            period: .everyNDays(n: 3, anchor: "2026-12-10"),
            goal: .atMost(1),
            perCompletion: -1,
            periodSuccess: 4,
            periodFail: -2,
            capPerPeriod: 2,
            proof: .required,
            marker: .either
        )
        let everyNJson = try HiPuppyJSON.encodeToString(everyN)
        XCTAssertTrue(everyNJson.contains(#""kind":"every_n_days""#))
        XCTAssertTrue(everyNJson.contains(#""kind":"at_most""#))
        XCTAssertEqual(try HiPuppyJSON.decode(ActionRule.self, from: everyNJson), everyN)
    }

    func testPayloadsIgnoreUnknownFieldsAndRoundTripCustomSpecies() throws {
        let metaJson = #"{"v":1,"pet_name":"bun","from_the_future":true}"#
        let meta = try HiPuppyJSON.decode(ContextMetaPayload.self, from: metaJson)
        XCTAssertEqual(meta.petName, "bun")
        XCTAssertEqual(meta.subSpecies, .puppy)

        let custom = Species.custom("axolotl")
        let customJson = try HiPuppyJSON.encodeToString(custom)
        let customVal = try JSONValue.parse(customJson)
        XCTAssertEqual(customVal, .object(["kind": .string("custom"), "custom": .string("axolotl")]))
        XCTAssertEqual(try HiPuppyJSON.decode(Species.self, from: customJson), custom)

        let foxJson = try HiPuppyJSON.encodeToString(Species.fox)
        XCTAssertEqual(foxJson, #"{"kind":"fox"}"#)
    }

    func testStripJpegMetadataRemovesExifAndComments() {
        // Minimal synthetic JPEG: SOI + APP1 (EXIF "GPS_DATA") + COM ("note") + SOS + data + EOI
        let exifPayload = Array("Exif\0\0GPS_DATA".utf8)
        let app1Len = UInt16(exifPayload.count + 2)
        let comPayload = Array("secret_comment".utf8)
        let comLen = UInt16(comPayload.count + 2)

        var jpeg: [UInt8] = [0xFF, 0xD8] // SOI
        jpeg += [0xFF, 0xE1, UInt8(app1Len >> 8), UInt8(app1Len & 0xFF)] + exifPayload
        jpeg += [0xFF, 0xFE, UInt8(comLen >> 8), UInt8(comLen & 0xFF)] + comPayload
        jpeg += [0xFF, 0xDA, 0x00, 0x02, 0x11, 0x22, 0xFF, 0xD9] // SOS + entropy + EOI

        let stripped = ImageSanitizer.stripJpegMetadata(Data(jpeg))
        let strippedStr = String(decoding: stripped, as: UTF8.self)
        XCTAssertFalse(strippedStr.contains("GPS_DATA"))
        XCTAssertFalse(strippedStr.contains("secret_comment"))
        XCTAssertEqual(Array(stripped.prefix(2)), [0xFF, 0xD8])
        XCTAssertEqual(Array(stripped.suffix(2)), [0xFF, 0xD9])
    }
}
