import Foundation
import XCTest
@testable import HiPuppy

final class L10nTests: XCTestCase {

    private var appBundle: Bundle {
        Bundle(for: AppContainer.self)
    }

    func testPositionalArgumentOrderingMatchesArgsSpec() {
        XCTAssertEqual(L10n.text("app.name", bundle: appBundle), "hi puppy!")
        XCTAssertEqual(L10n.usernameAvailable("barks", bundle: appBundle), "@barks is all yours")
        XCTAssertEqual(L10n.actionProgress(done: 2, goal: 3, bundle: appBundle), "2 of 3")
        XCTAssertEqual(
            L10n.rewardClaimConfirm(count: 5, points: "treats", title: "head pats", bundle: appBundle),
            "spend 5 treats on head pats?"
        )
        XCTAssertEqual(
            L10n.claimPointsGained(count: 4, points: "puppy points", bundle: appBundle),
            "+4 puppy points"
        )
        XCTAssertEqual(
            L10n.claimPointsLost(count: 3, points: "puppy points", bundle: appBundle),
            "−3 puppy points"
        )
        XCTAssertEqual(
            L10n.checkinPartner(username: "jane", mood: "great", bundle: appBundle),
            "@jane is feeling great"
        )
        XCTAssertEqual(
            L10n.historyVoidedReason("forgot photo", bundle: appBundle),
            "reason: forgot photo"
        )
    }

    func testPluralFormattingWithZeroOneOther() {
        XCTAssertEqual(L10n.contextBalance(count: 0, points: "puppy points", bundle: appBundle), "no puppy points yet")
        XCTAssertEqual(L10n.contextBalance(count: 1, points: "puppy points", bundle: appBundle), "1 puppy points")
        XCTAssertEqual(L10n.contextBalance(count: 7, points: "puppy points", bundle: appBundle), "7 puppy points")

        XCTAssertEqual(L10n.homeRequests(count: 1, bundle: appBundle), "1 request waiting")
        XCTAssertEqual(L10n.homeRequests(count: 3, bundle: appBundle), "3 requests waiting")

        XCTAssertEqual(L10n.rewardRemaining(count: 0, bundle: appBundle), "all claimed")
        XCTAssertEqual(L10n.rewardRemaining(count: 1, bundle: appBundle), "1 left")
        XCTAssertEqual(L10n.rewardRemaining(count: 4, bundle: appBundle), "4 left")

        XCTAssertEqual(L10n.actionGoalSummaryAtMost(count: 0, bundle: appBundle), "not at all")
        XCTAssertEqual(L10n.actionGoalSummaryAtMost(count: 1, bundle: appBundle), "no more than once")
        XCTAssertEqual(L10n.actionGoalSummaryAtMost(count: 4, bundle: appBundle), "no more than 4 times")

        XCTAssertEqual(L10n.actionStreak(count: 1, bundle: appBundle), "1 in a row")
        XCTAssertEqual(L10n.actionStreak(count: 5, bundle: appBundle), "5 in a row")
    }

    func testLockScreenReminderCopyIsGeneric() {
        XCTAssertEqual(
            L10n.text("reminder.body_private", bundle: appBundle),
            "a little reminder is waiting for you"
        )
    }
}
