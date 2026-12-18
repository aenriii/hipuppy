import SwiftUI

public enum SignedOutRoute: Hashable {
    case signIn
    case settings
}

public enum UnlockedRoute: Hashable {
    case requests(startOnSend: Bool)
    case context(id: String)
    case settings
}

public struct RootView: View {
    @Environment(\.hiPuppyColors) private var colors
    let container: AppContainer

    @State private var signedOutPath: [SignedOutRoute] = []
    @State private var unlockedPath: [UnlockedRoute] = []

    public init(container: AppContainer) {
        self.container = container
    }

    public var body: some View {
        Group {
            switch container.sessionManager.state {
            case .loading:
                ZStack {
                    colors.background.ignoresSafeArea()
                    ProgressView()
                        .tint(colors.primary)
                }

            case .signedOut:
                NavigationStack(path: $signedOutPath) {
                    OnboardingView(
                        authRepository: container.authRepository,
                        onOpenSignIn: { signedOutPath.append(.signIn) },
                        onOpenThemeSettings: { signedOutPath.append(.settings) }
                    )
                    .navigationDestination(for: SignedOutRoute.self) { route in
                        switch route {
                        case .signIn:
                            SignInView(authRepository: container.authRepository)
                        case .settings:
                            SettingsView(
                                themeStore: container.themeStore,
                                isSignedInUnlocked: false,
                                settingsRepository: container.settingsRepository,
                                authRepository: container.authRepository
                            )
                        }
                    }
                }

            case .locked(_, let username, _, _):
                NavigationStack {
                    UnlockView(
                        username: username,
                        authRepository: container.authRepository
                    )
                }

            case .unlocked(let accountId, _, _, let postRecoveryPrompt):
                NavigationStack(path: $unlockedPath) {
                    HomeView(
                        homeRepository: container.homeRepository,
                        pushManager: container.pushManager,
                        showPostRecoveryPrompt: postRecoveryPrompt,
                        onDismissPostRecovery: { container.sessionManager.dismissPostRecoveryPrompt() },
                        onOpenContext: { id in unlockedPath.append(.context(id: id)) },
                        onOpenRequests: { startOnSend in unlockedPath.append(.requests(startOnSend: startOnSend)) },
                        onOpenSettings: { unlockedPath.append(.settings) }
                    )
                    .navigationDestination(for: UnlockedRoute.self) { route in
                        switch route {
                        case .requests(let startOnSend):
                            RequestsView(
                                homeRepository: container.homeRepository,
                                pushManager: container.pushManager,
                                startOnSend: startOnSend,
                                onContextCreated: { id in
                                    unlockedPath = [.context(id: id)]
                                }
                            )
                        case .context(let contextId):
                            ContextView(
                                contextId: contextId,
                                contextRepository: container.contextRepository,
                                pushManager: container.pushManager,
                                myAccountId: accountId,
                                onLeftContext: {
                                    if !unlockedPath.isEmpty {
                                        unlockedPath.removeLast()
                                    }
                                }
                            )
                        case .settings:
                            SettingsView(
                                themeStore: container.themeStore,
                                isSignedInUnlocked: true,
                                settingsRepository: container.settingsRepository,
                                authRepository: container.authRepository
                            )
                        }
                    }
                }
                .onAppear {
                    container.pushManager.requestRemoteNotificationRegistration()
                }
            }
        }
        .onChange(of: container.sessionManager.state) { _, newState in
            switch newState {
            case .signedOut:
                unlockedPath = []
            case .unlocked:
                signedOutPath = []
                container.pushManager.requestRemoteNotificationRegistration()
            case .loading, .locked:
                break
            }
        }
    }
}
