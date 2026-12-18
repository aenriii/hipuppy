import Foundation

/// Centralized localization helpers matching `i18n/en.json`, `i18n/ARGS.md`,
/// and `ios/HiPuppy/Resources/Localizable.xcstrings` (`%1$@` / `%1$lld` positional args).
public enum L10n {
    /// Looks up a simple localized string by key from the given bundle.
    public static func text(_ key: String, bundle: Bundle = .main) -> String {
        NSLocalizedString(key, tableName: nil, bundle: bundle, value: key, comment: "")
    }

    /// Formats a localized string using positional arguments (`%1$@`, `%1$lld`, etc.).
    public static func format(_ key: String, bundle: Bundle = .main, _ args: CVarArg...) -> String {
        let fmt = NSLocalizedString(key, tableName: nil, bundle: bundle, value: key, comment: "")
        return String(format: fmt, locale: .current, arguments: args)
    }

    /// Formats a localized plural string catalog entry with explicit `Int64` count first.
    public static func formatPlural(
        _ key: String,
        bundle: Bundle = .main,
        _ args: CVarArg...
    ) -> String {
        let fmt = NSLocalizedString(key, tableName: nil, bundle: bundle, value: key, comment: "")
        return String(format: fmt, locale: .current, arguments: args)
    }

    // Typed helpers following exact argument order from i18n/ARGS.md -----------------------

    public static func usernameAvailable(_ username: String, bundle: Bundle = .main) -> String {
        format("username.available", bundle: bundle, username as NSString)
    }

    public static func usernameTaken(_ username: String, bundle: Bundle = .main) -> String {
        format("username.taken", bundle: bundle, username as NSString)
    }

    public static func homeRequests(count: Int, bundle: Bundle = .main) -> String {
        formatPlural("home.requests", bundle: bundle, Int64(count))
    }

    public static func requestNotFound(_ username: String, bundle: Bundle = .main) -> String {
        format("request.not_found", bundle: bundle, username as NSString)
    }

    public static func requestFound(_ username: String, bundle: Bundle = .main) -> String {
        format("request.found", bundle: bundle, username as NSString)
    }

    public static func requestSent(_ username: String, bundle: Bundle = .main) -> String {
        format("request.sent", bundle: bundle, username as NSString)
    }

    public static func requestIncomingDom(_ username: String, bundle: Bundle = .main) -> String {
        format("request.incoming_dom", bundle: bundle, username as NSString)
    }

    public static func requestIncomingSub(_ username: String, bundle: Bundle = .main) -> String {
        format("request.incoming_sub", bundle: bundle, username as NSString)
    }

    public static func requestOutgoing(_ username: String, bundle: Bundle = .main) -> String {
        format("request.outgoing", bundle: bundle, username as NSString)
    }

    public static func requestBlock(_ username: String, bundle: Bundle = .main) -> String {
        format("request.block", bundle: bundle, username as NSString)
    }

    /// `context.balance`: `count`, `points`
    public static func contextBalance(count: Int64, points: String, bundle: Bundle = .main) -> String {
        formatPlural("context.balance", bundle: bundle, count, points as NSString)
    }

    public static func contextNoTasksSub(title: String, bundle: Bundle = .main) -> String {
        format("context.no_tasks_sub", bundle: bundle, title as NSString)
    }

    public static func actionPeriodEveryN(count: Int, bundle: Bundle = .main) -> String {
        format("action.period_every_n", bundle: bundle, Int64(count))
    }

    public static func actionGoalSummaryAtLeast(count: Int, bundle: Bundle = .main) -> String {
        formatPlural("action.goal_summary_at_least", bundle: bundle, Int64(count))
    }

    public static func actionGoalSummaryAtMost(count: Int, bundle: Bundle = .main) -> String {
        formatPlural("action.goal_summary_at_most", bundle: bundle, Int64(count))
    }

    /// `action.progress`: `done`, `goal`
    public static func actionProgress(done: Int64, goal: Int, bundle: Bundle = .main) -> String {
        format("action.progress", bundle: bundle, done, Int64(goal))
    }

    public static func actionStreak(count: Int64, bundle: Bundle = .main) -> String {
        formatPlural("action.streak", bundle: bundle, count)
    }

    public static func claimPraiseDefault(pet: String, bundle: Bundle = .main) -> String {
        format("claim.praise_default", bundle: bundle, pet as NSString)
    }

    /// `claim.points_gained`: `count`, `points`
    public static func claimPointsGained(count: Int, points: String, bundle: Bundle = .main) -> String {
        format("claim.points_gained", bundle: bundle, Int64(count), points as NSString)
    }

    /// `claim.points_lost`: `count`, `points`
    public static func claimPointsLost(count: Int, points: String, bundle: Bundle = .main) -> String {
        format("claim.points_lost", bundle: bundle, Int64(count), points as NSString)
    }

    public static func rewardRemaining(count: Int, bundle: Bundle = .main) -> String {
        formatPlural("reward.remaining", bundle: bundle, Int64(count))
    }

    /// `reward.claim_confirm`: `count`, `points`, `title`
    public static func rewardClaimConfirm(count: Int64, points: String, title: String, bundle: Bundle = .main) -> String {
        format("reward.claim_confirm", bundle: bundle, count, points as NSString, title as NSString)
    }

    public static func rewardNotEnough(count: Int64, bundle: Bundle = .main) -> String {
        format("reward.not_enough", bundle: bundle, count)
    }

    public static func rewardClaimed(title: String, bundle: Bundle = .main) -> String {
        format("reward.claimed", bundle: bundle, title as NSString)
    }

    public static func rewardPending(title: String, bundle: Bundle = .main) -> String {
        format("reward.pending", bundle: bundle, title as NSString)
    }

    public static func historyCompletion(title: String, bundle: Bundle = .main) -> String {
        format("history.completion", bundle: bundle, title as NSString)
    }

    public static func historyVoided(title: String, bundle: Bundle = .main) -> String {
        format("history.voided", bundle: bundle, title as NSString)
    }

    public static func historyVoidedReason(_ reason: String, bundle: Bundle = .main) -> String {
        format("history.voided_reason", bundle: bundle, reason as NSString)
    }

    public static func historyPeriodSuccess(title: String, bundle: Bundle = .main) -> String {
        format("history.period_success", bundle: bundle, title as NSString)
    }

    public static func historyPeriodFail(title: String, bundle: Bundle = .main) -> String {
        format("history.period_fail", bundle: bundle, title as NSString)
    }

    public static func historyRedemption(title: String, bundle: Bundle = .main) -> String {
        format("history.redemption", bundle: bundle, title as NSString)
    }

    public static func historyRefund(title: String, bundle: Bundle = .main) -> String {
        format("history.refund", bundle: bundle, title as NSString)
    }

    public static func historyManualGive(title: String, bundle: Bundle = .main) -> String {
        format("history.manual_give", bundle: bundle, title as NSString)
    }

    public static func historyManualTake(title: String, bundle: Bundle = .main) -> String {
        format("history.manual_take", bundle: bundle, title as NSString)
    }

    public static func metaPraiseHint(pet: String = "{pet}", bundle: Bundle = .main) -> String {
        format("meta.praise_hint", bundle: bundle, pet as NSString)
    }

    public static func limitsBodySub(title: String, bundle: Bundle = .main) -> String {
        format("limits.body_sub", bundle: bundle, title as NSString)
    }

    /// `checkin.partner`: `username`, `mood`
    public static func checkinPartner(username: String, mood: String, bundle: Bundle = .main) -> String {
        format("checkin.partner", bundle: bundle, username as NSString, mood as NSString)
    }

    public static func pauseByPartner(username: String, bundle: Bundle = .main) -> String {
        format("pause.by_partner", bundle: bundle, username as NSString)
    }

    public static func safetyBody(username: String, bundle: Bundle = .main) -> String {
        format("safety.body", bundle: bundle, username as NSString)
    }

    public static func reportTitle(username: String, bundle: Bundle = .main) -> String {
        format("report.title", bundle: bundle, username as NSString)
    }

    public static func blockTitle(username: String, bundle: Bundle = .main) -> String {
        format("block.title", bundle: bundle, username as NSString)
    }

    public static func settingsDeleteBody(username: String, bundle: Bundle = .main) -> String {
        format("settings.delete_body", bundle: bundle, username as NSString)
    }

    public static func settingsVersion(_ version: String, bundle: Bundle = .main) -> String {
        format("settings.version", bundle: bundle, version as NSString)
    }

    public static func reminderBody(title: String, bundle: Bundle = .main) -> String {
        format("reminder.body", bundle: bundle, title as NSString)
    }
}
