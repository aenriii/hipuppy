import Foundation
import Observation

@MainActor
@Observable
public final class AppContainer {
    public let themeStore: ThemeStore
    public let sessionManager: SessionManager
    public let apiClient: APIClient
    public let reminderManager: ReminderManager
    public let pushManager: PushManager

    public let authRepository: AuthRepository
    public let homeRepository: HomeRepository
    public let contextRepository: ContextRepository
    public let settingsRepository: SettingsRepository

    public init(
        baseURL: String = AppConfig.apiBaseURL,
        credentialStore: any CredentialStore = KeychainCredentialStore()
    ) {
        let reminders = ReminderManager()
        let push = PushManager()
        let session = SessionManager(
            store: credentialStore,
            onSignedOut: {
                await reminders.clearAll()
            }
        )
        let api = APIClient(baseURL: baseURL, tokenProvider: session)
        push.configure(api: api)

        self.themeStore = ThemeStore()
        self.sessionManager = session
        self.apiClient = api
        self.reminderManager = reminders
        self.pushManager = push

        self.authRepository = AuthRepository(
            api: api,
            sessionManager: session,
            reminders: reminders,
            pushManager: push
        )
        self.homeRepository = HomeRepository(api: api, sessionManager: session)
        self.contextRepository = ContextRepository(
            api: api,
            sessionManager: session,
            reminders: reminders
        )
        self.settingsRepository = SettingsRepository(
            api: api,
            sessionManager: session,
            reminders: reminders,
            pushManager: push
        )
    }

    public func bootstrap() async {
        await sessionManager.restore()
        if case .unlocked = sessionManager.state {
            pushManager.requestRemoteNotificationRegistration()
        }
    }
}
