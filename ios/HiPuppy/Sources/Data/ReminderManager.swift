import Foundation
import UserNotifications

public struct ScheduledReminder: Equatable, Hashable, Sendable {
    public let contextId: String
    public let actionId: String
    public let time: String // "HH:MM"

    public init(contextId: String, actionId: String, time: String) {
        self.contextId = contextId
        self.actionId = actionId
        self.time = time
    }

    public var identifier: String {
        "\(ReminderManager.identifierPrefix)\(contextId).\(actionId).\(time)"
    }
}

public protocol ReminderCoordinating: Sendable {
    func syncContextReminders(contextId: String, reminders: [ScheduledReminder]) async
    func clearContextReminders(contextId: String) async
    func clearAll() async
}

/// Schedules local daily reminders via `UNUserNotificationCenter`.
///
/// Privacy rule: Notification content NEVER includes decrypted task titles on the lock screen.
/// It always uses the generic localized copy `reminder.body_private`; task titles are only shown
/// inside the unlocked app.
public actor ReminderManager: ReminderCoordinating {
    public static let identifierPrefix = "hipuppy.reminder."

    public init() {}

    public static func parseTime(_ hhmm: String) -> (hour: Int, minute: Int)? {
        let parts = hhmm.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: ":")
        guard parts.count == 2,
              let hour = Int(parts[0]),
              let minute = Int(parts[1]),
              (0...23).contains(hour),
              (0...59).contains(minute)
        else {
            return nil
        }
        return (hour, minute)
    }

    public static func formatTime(hour: Int, minute: Int) -> String {
        String(format: "%02d:%02d", hour, minute)
    }

    public func requestAuthorizationIfNeeded() async {
        let center = UNUserNotificationCenter.current()
        let settings = await center.notificationSettings()
        if settings.authorizationStatus == .notDetermined {
            _ = try? await center.requestAuthorization(options: [.alert, .sound, .badge])
        }
    }

    public func syncContextReminders(contextId: String, reminders: [ScheduledReminder]) async {
        let center = UNUserNotificationCenter.current()
        await clearContextReminders(contextId: contextId)

        let valid = reminders.compactMap { rem -> (ScheduledReminder, Int, Int)? in
            guard let parsed = Self.parseTime(rem.time) else { return nil }
            return (rem, parsed.hour, parsed.minute)
        }
        guard !valid.isEmpty else { return }

        await requestAuthorizationIfNeeded()

        for (rem, hour, minute) in valid {
            let content = UNMutableNotificationContent()
            content.title = L10n.text("app.name")
            // Never leak task titles to the lock screen.
            content.body = L10n.text("reminder.body_private")
            content.sound = .default
            content.userInfo = [
                "context_id": rem.contextId,
                "action_id": rem.actionId,
            ]

            var components = DateComponents()
            components.hour = hour
            components.minute = minute
            let trigger = UNCalendarNotificationTrigger(dateMatching: components, repeats: true)
            let request = UNNotificationRequest(identifier: rem.identifier, content: content, trigger: trigger)
            try? await center.add(request)
        }
    }

    public func clearContextReminders(contextId: String) async {
        let center = UNUserNotificationCenter.current()
        let pending = await center.pendingNotificationRequests()
        let prefix = "\(Self.identifierPrefix)\(contextId)."
        let ids = pending.map(\.identifier).filter { $0.hasPrefix(prefix) }
        if !ids.isEmpty {
            center.removePendingNotificationRequests(withIdentifiers: ids)
        }
    }

    public func clearAll() async {
        let center = UNUserNotificationCenter.current()
        let pending = await center.pendingNotificationRequests()
        let ids = pending.map(\.identifier).filter { $0.hasPrefix(Self.identifierPrefix) }
        if !ids.isEmpty {
            center.removePendingNotificationRequests(withIdentifiers: ids)
        }
    }
}

public struct NoOpReminderCoordinator: ReminderCoordinating {
    public init() {}
    public func syncContextReminders(contextId: String, reminders: [ScheduledReminder]) async {}
    public func clearContextReminders(contextId: String) async {}
    public func clearAll() async {}
}
