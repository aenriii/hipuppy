import Foundation

public enum AppConfig {
    /// Base URL read from `Info.plist` (`APIBaseURL`), set per build configuration in `project.yml`:
    /// - Debug: `http://localhost:8787/v1`
    /// - Release: `https://api.hipuppy.app/v1`
    public static var apiBaseURL: String {
        if let raw = Bundle.main.object(forInfoDictionaryKey: "APIBaseURL") as? String,
           !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        {
            return raw
        }
        #if DEBUG
        return "http://localhost:8787/v1"
        #else
        return "https://api.hipuppy.app/v1"
        #endif
    }

    public static var appVersion: String {
        let short = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0.0"
        return short
    }

    public static let agplSourceURL = URL(string: "https://github.com/aenriii/hipuppy")!
}
