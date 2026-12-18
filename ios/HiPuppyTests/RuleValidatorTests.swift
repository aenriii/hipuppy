import XCTest
@testable import HiPuppy

final class RuleValidatorTests: XCTestCase {

    private func showerRule() -> ActionRule {
        ActionRule(
            period: .weekly(weekStart: .monday),
            goal: .atLeast(3),
            perCompletion: 2,
            periodSuccess: 0,
            periodFail: -3,
            capPerPeriod: nil,
            proof: .none,
            marker: .sub
        )
    }

    func testShowerRuleIsValid() {
        XCTAssertNil(RuleValidator.validateActionRule(showerRule()))
    }

    func testGoalNeedsPeriod() {
        var r = showerRule()
        r.period = .none
        XCTAssertEqual(RuleValidator.validateActionRule(r), .goalWithoutPeriod)
    }

    func testBonusNeedsGoal() {
        var r = showerRule()
        r.goal = .none
        XCTAssertEqual(RuleValidator.validateActionRule(r), .bonusWithoutGoal)
    }

    func testCapBelowAtLeastGoalIsRejected() {
        var r = showerRule()
        r.capPerPeriod = 2
        XCTAssertEqual(RuleValidator.validateActionRule(r), .badCap)
    }

    func testZeroCapIsRejected() {
        var r = showerRule()
        r.capPerPeriod = 0
        XCTAssertEqual(RuleValidator.validateActionRule(r), .badCap)
    }

    func testAtMostZeroAllowedWhileAtLeastZeroRejected() {
        var atMostZero = showerRule()
        atMostZero.goal = .atMost(0)
        XCTAssertNil(RuleValidator.validateActionRule(atMostZero))

        var atLeastZero = showerRule()
        atLeastZero.goal = .atLeast(0)
        XCTAssertEqual(RuleValidator.validateActionRule(atLeastZero), .goalOutOfRange)
    }

    func testEveryNDaysBoundsChecked() {
        var tooSmall = showerRule()
        tooSmall.period = .everyNDays(n: 1, anchor: "2026-12-10")
        XCTAssertEqual(RuleValidator.validateActionRule(tooSmall), .badInterval)

        var tooBig = showerRule()
        tooBig.period = .everyNDays(n: 367, anchor: "2026-12-10")
        XCTAssertEqual(RuleValidator.validateActionRule(tooBig), .badInterval)

        var ok = showerRule()
        ok.period = .everyNDays(n: 3, anchor: "2026-12-10")
        XCTAssertNil(RuleValidator.validateActionRule(ok))
    }

    func testDeltaBoundsChecked() {
        var tooLarge = showerRule()
        tooLarge.perCompletion = RuleValidator.maxPointDelta + 1
        XCTAssertEqual(RuleValidator.validateActionRule(tooLarge), .deltaTooLarge)
    }

    func testRewardValidationMatchesRust() {
        XCTAssertEqual(RuleValidator.validateRewardRule(RewardRule(cost: 0, maxClaims: nil)), .badCost)
        XCTAssertEqual(RuleValidator.validateRewardRule(RewardRule(cost: -5, maxClaims: nil)), .badCost)
        XCTAssertEqual(RuleValidator.validateRewardRule(RewardRule(cost: 5, maxClaims: 0)), .badLimit)
        XCTAssertNil(RuleValidator.validateRewardRule(RewardRule(cost: 5, maxClaims: 1)))
        XCTAssertNil(RuleValidator.validateRewardRule(RewardRule(cost: 5, maxClaims: nil)))
    }

    func testUsernameValidationMatchesRust() {
        XCTAssertEqual(RuleValidator.normalizeUsername("  @Jane_Doe "), "jane_doe")
        XCTAssertTrue(RuleValidator.isValidUsername("@Jane_Doe"))
        XCTAssertTrue(RuleValidator.isValidUsername("kitty.cat9"))
        XCTAssertFalse(RuleValidator.isValidUsername("ab"))
        XCTAssertFalse(RuleValidator.isValidUsername("a23456789012345678901"))
        XCTAssertFalse(RuleValidator.isValidUsername("jané"))
        XCTAssertFalse(RuleValidator.isValidUsername("_jane"))
        XCTAssertFalse(RuleValidator.isValidUsername("jane."))
        XCTAssertFalse(RuleValidator.isValidUsername("ja..ne"))
        XCTAssertFalse(RuleValidator.isValidUsername("ja._ne"))
        XCTAssertFalse(RuleValidator.isValidUsername("admin"))
        XCTAssertFalse(RuleValidator.isValidUsername("real_hipuppy"))
    }
}
