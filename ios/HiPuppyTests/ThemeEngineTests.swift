import Foundation
import XCTest
@testable import HiPuppy

final class ThemeEngineTests: XCTestCase {

    private func loadBundledPackFiles() throws -> [(name: String, data: Data)] {
        let appBundle = Bundle(for: AppContainer.self)
        let testBundle = Bundle(for: ThemeEngineTests.self)

        for bundle in [appBundle, testBundle, Bundle.main] {
            let sub = bundle.urls(forResourcesWithExtension: "json", subdirectory: "packs") ?? []
            let root = (bundle.urls(forResourcesWithExtension: "json", subdirectory: nil) ?? [])
                .filter { $0.lastPathComponent.hasPrefix("catppuccin-") }
            let combined = (sub + root).sorted { $0.lastPathComponent < $1.lastPathComponent }
            if combined.count == 4 {
                return try combined.map { ($0.lastPathComponent, try Data(contentsOf: $0)) }
            }
        }

        // Fallback to relative source tree when running directly from checkout
        let fileURL = URL(fileURLWithPath: #filePath)
        let repoRoot = fileURL
            .deletingLastPathComponent() // HiPuppyTests
            .deletingLastPathComponent() // ios
            .deletingLastPathComponent() // repo root
        let packsDir = repoRoot.appendingPathComponent("themes/packs")
        let files = try FileManager.default.contentsOfDirectory(at: packsDir, includingPropertiesForKeys: nil)
            .filter { $0.lastPathComponent.hasPrefix("catppuccin-") && $0.pathExtension == "json" }
            .sorted { $0.lastPathComponent < $1.lastPathComponent }
        return try files.map { ($0.lastPathComponent, try Data(contentsOf: $0)) }
    }

    func testParseColorRefAllFourKinds() throws {
        let decoder = JSONDecoder()
        let encoder = JSONEncoder()

        let hex = try decoder.decode(ColorRef.self, from: Data("\"#f5c2e7\"".utf8))
        XCTAssertEqual(hex, .hex("#f5c2e7"))

        let palette = try decoder.decode(ColorRef.self, from: Data("\"subtext0\"".utf8))
        XCTAssertEqual(palette, .palette("subtext0"))

        let accent = try decoder.decode(ColorRef.self, from: Data("\"$accent\"".utf8))
        XCTAssertEqual(accent, .accent)

        let mix = try decoder.decode(ColorRef.self, from: Data(#"{"mix":["base","$accent",0.3]}"#.utf8))
        XCTAssertEqual(mix, .mix(refA: .palette("base"), refB: .accent, t: 0.3))

        // Round-trip
        let reencoded = try encoder.encode(mix)
        XCTAssertEqual(try decoder.decode(ColorRef.self, from: reencoded), mix)
    }

    func testParseColorRefRejectsNestedMixAndInvalidInputs() {
        let decoder = JSONDecoder()

        XCTAssertThrowsError(try decoder.decode(ColorRef.self, from: Data(#"{"mix":[{"mix":["base","text",0.5]},"base",0.5]}"#.utf8)))
        XCTAssertThrowsError(try decoder.decode(ColorRef.self, from: Data(##"{"mix":["#000000","#ffffff",1.5]}"##.utf8)))
        XCTAssertThrowsError(try decoder.decode(ColorRef.self, from: Data("\"#fff\"".utf8)))
        XCTAssertThrowsError(try decoder.decode(ColorRef.self, from: Data(##"{"mix":["#000000","#ffffff",0.5],"extra":true}"##.utf8)))
    }

    func testMixSrgbInterpolatesLinearlyMatchingAndroid() throws {
        let black = try ThemeResolver.parseHexColor("#000000")
        let white = try ThemeResolver.parseHexColor("#ffffff")

        let mid = ThemeResolver.mixSrgb(black, white, t: 0.5)
        XCTAssertEqual(mid, RGBColor(r: 0x80, g: 0x80, b: 0x80))
        XCTAssertEqual(mid.hexString, "#808080")

        // t = 0 -> a, t = 1 -> b
        XCTAssertEqual(ThemeResolver.mixSrgb(black, white, t: 0.0), black)
        XCTAssertEqual(ThemeResolver.mixSrgb(black, white, t: 1.0), white)

        // t weights b: 0.25 * 255 = 63.75 -> rounds to 64
        let red = try ThemeResolver.parseHexColor("#ff0000")
        let quarterRed = ThemeResolver.mixSrgb(black, red, t: 0.25)
        XCTAssertEqual(quarterRed, RGBColor(r: 64, g: 0, b: 0))

        // Catppuccin Mocha primary_container = mix(base #1e1e2e, mauve #cba6f7, 0.3)
        let base = try ThemeResolver.parseHexColor("#1e1e2e")
        let mauve = try ThemeResolver.parseHexColor("#cba6f7")
        let mixed = ThemeResolver.mixSrgb(base, mauve, t: 0.3)
        // r: 30*0.7 + 203*0.3 = 21 + 60.9 = 81.9 -> 82 (0x52)
        // g: 30*0.7 + 166*0.3 = 21 + 49.8 = 70.8 -> 71 (0x47)
        // b: 46*0.7 + 247*0.3 = 32.2 + 74.1 = 106.3 -> 106 (0x6a)
        XCTAssertEqual(mixed, RGBColor(r: 82, g: 71, b: 106))
        XCTAssertEqual(mixed.hexString, "#52476a")
    }

    func testResolveAllFourCatppuccinPacksEveryAccentAndRoleValidHex() throws {
        let files = try loadBundledPackFiles()
        XCTAssertEqual(files.count, 4, "Expected all 4 bundled Catppuccin packs")

        for (name, data) in files {
            let pack = try ThemePack.parse(data: data)
            XCTAssertEqual(pack.format, 1, "Pack \(name)")
            XCTAssertFalse(pack.accents.isEmpty, "Pack \(pack.id) must have accents")
            XCTAssertTrue(pack.accents.contains(pack.defaultAccent), "Pack \(pack.id) default_accent in accents")

            for accent in pack.accents {
                let resolved = try ThemeResolver.resolve(pack: pack, accent: accent)
                let expectedAccentHex = try XCTUnwrap(pack.palette[accent])
                XCTAssertEqual(resolved.primaryRGB.hexString, expectedAccentHex.lowercased())

                let allRoles = resolved.allRoleHexes
                XCTAssertEqual(allRoles.count, 40, "All 40 roles must be resolved")
                for (roleName, hex) in allRoles {
                    XCTAssertTrue(
                        ColorStringRef.isValidHex(hex),
                        "Pack \(pack.id) accent \(accent) role \(roleName) produced invalid hex '\(hex)'"
                    )
                }
            }
        }
    }

    func testResolveUnknownPaletteAndAccentErrors() throws {
        let files = try loadBundledPackFiles()
        let mochaData = try XCTUnwrap(files.first(where: { $0.name == "catppuccin-mocha.json" })?.data)
        let mocha = try ThemePack.parse(data: mochaData)

        var badRoles = mocha.roles
        badRoles.background = .palette("does_not_exist")
        let broken = ThemePack(
            schema: mocha.schema,
            format: mocha.format,
            id: mocha.id,
            name: mocha.name,
            author: mocha.author,
            license: mocha.license,
            homepage: mocha.homepage,
            version: mocha.version,
            dark: mocha.dark,
            palette: mocha.palette,
            accents: mocha.accents,
            defaultAccent: mocha.defaultAccent,
            roles: badRoles
        )
        XCTAssertThrowsError(try ThemeResolver.resolve(pack: broken)) { error in
            let msg = error.localizedDescription
            XCTAssertTrue(msg.contains("does_not_exist"))
            XCTAssertTrue(msg.contains("background"))
        }

        var badMixRoles = mocha.roles
        badMixRoles.primaryContainer = .mix(refA: .palette("ghost_color"), refB: .accent, t: 0.3)
        let brokenMix = ThemePack(
            schema: mocha.schema,
            format: mocha.format,
            id: mocha.id,
            name: mocha.name,
            author: mocha.author,
            license: mocha.license,
            homepage: mocha.homepage,
            version: mocha.version,
            dark: mocha.dark,
            palette: mocha.palette,
            accents: mocha.accents,
            defaultAccent: mocha.defaultAccent,
            roles: badMixRoles
        )
        XCTAssertThrowsError(try ThemeResolver.resolve(pack: brokenMix)) { error in
            XCTAssertTrue(error.localizedDescription.contains("ghost_color"))
        }

        XCTAssertThrowsError(try ThemeResolver.resolve(pack: mocha, accent: "chartreuse")) { error in
            XCTAssertTrue(error.localizedDescription.contains("chartreuse"))
        }
    }
}
