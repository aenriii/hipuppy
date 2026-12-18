import Foundation
import Observation
import UIKit
import UserNotifications

/// Manages APNs device token registration (`PUT /me/push`) and triggers in-app data refreshes
/// when content-free remote push pings arrive.
///
/// TODO: Add a Notification Service Extension target (with shared App Group Keychain access)
/// if we later want to decrypt and customize APNs alerts while the app is suspended.
@MainActor
@Observable
public final class PushManager {
    public private(set) var lastSyncPing: Int = 0
    private var apnsTokenHex: String?
    private weak var apiClient: APIClient?

    public init() {}

    public func configure(api: APIClient) {
        self.apiClient = api
    }

    public func requestRemoteNotificationRegistration() {
        Task {
            let center = UNUserNotificationCenter.current()
            let settings = await center.notificationSettings()
            if settings.authorizationStatus == .notDetermined {
                _ = try? await center.requestAuthorization(options: [.alert, .sound, .badge])
            }
            UIApplication.shared.registerForRemoteNotifications()
        }
    }

    public func didRegisterForRemoteNotifications(deviceToken: Data) {
        let hex = deviceToken.map { String(format: "%02x", $0) }.joined()
        self.apnsTokenHex = hex
        Task {
            await uploadTokenIfPossible()
        }
    }

    public func uploadTokenIfPossible() async {
        guard let hex = apnsTokenHex, hex.count == 64, let api = apiClient else { return }
        _ = try? await api.registerPush(provider: "apns", token: hex)
    }

    public func unregisterPushIfPossible() async {
        guard let api = apiClient else { return }
        _ = try? await api.unregisterPush()
    }

    public func didReceiveRemoteSyncPing() {
        lastSyncPing &+= 1
    }
}
