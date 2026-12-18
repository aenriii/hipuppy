import SwiftUI
import UIKit
import UserNotifications

@main
public struct HiPuppyApp: App {
    @UIApplicationDelegateAdaptor(HiPuppyAppDelegate.self) private var appDelegate
    @State private var container = AppContainer()

    public init() {}

    public var body: some Scene {
        WindowGroup {
            ThemedRootHost(container: container)
                .task {
                    appDelegate.pushManager = container.pushManager
                    await container.bootstrap()
                }
        }
    }
}

private struct ThemedRootHost: View {
    @Environment(\.colorScheme) private var systemColorScheme
    let container: AppContainer

    var body: some View {
        let colors = container.themeStore.resolvedColors(systemColorScheme: systemColorScheme)
        RootView(container: container)
            .environment(\.hiPuppyColors, colors)
            .tint(colors.primary)
            .preferredColorScheme(container.themeStore.preferredColorScheme)
    }
}

@MainActor
public final class HiPuppyAppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    weak var pushManager: PushManager?

    public func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        return true
    }

    public func application(
        _ application: UIApplication,
        didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data
    ) {
        pushManager?.didRegisterForRemoteNotifications(deviceToken: deviceToken)
    }

    public func application(
        _ application: UIApplication,
        didFailToRegisterForRemoteNotificationsWithError error: Error
    ) {
        // Simulator or denied push permission: silent no-op.
    }

    public func application(
        _ application: UIApplication,
        didReceiveRemoteNotification userInfo: [AnyHashable: Any]
    ) async -> UIBackgroundFetchResult {
        pushManager?.didReceiveRemoteSyncPing()
        return .newData
    }

    public nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        await MainActor.run {
            self.pushManager?.didReceiveRemoteSyncPing()
        }
        return [.banner, .sound]
    }

    public nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse
    ) async {
        await MainActor.run {
            self.pushManager?.didReceiveRemoteSyncPing()
        }
    }
}
