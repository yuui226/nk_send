import Foundation

/// Once-a-day App Store update check for Z传 (Apple ID 6830945574).
///
/// The compared value is the marketing version, `CFBundleShortVersionString`.
/// Segments are base-10 integers, so `2.09` is `[2, 9]` and `2.10` is `[2, 10]`.
/// A failed or unreadable response does not consume that day's check.
enum AppStoreVersion {
    /// `nil` when any segment is empty or is not an ASCII decimal integer.
    /// Leading zeros count as part of the integer: `09` is `9`, `010` is `10`.
    static func components(_ raw: String) -> [Int]? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let parts = trimmed.split(separator: ".", omittingEmptySubsequences: false)
        guard !parts.isEmpty else { return nil }
        var values: [Int] = []
        values.reserveCapacity(parts.count)
        for part in parts {
            guard let value = integer(part) else { return nil }
            values.append(value)
        }
        return values
    }

    /// True only when both sides parse and the store version is strictly newer.
    /// Missing trailing segments compare as zero, so `2.10` equals `2.10.0`.
    static func isNewer(_ store: String, than installed: String) -> Bool {
        guard let storeParts = components(store), let installedParts = components(installed) else { return false }
        let count = max(storeParts.count, installedParts.count)
        for index in 0..<count {
            let left = index < storeParts.count ? storeParts[index] : 0
            let right = index < installedParts.count ? installedParts[index] : 0
            if left != right { return left > right }
        }
        return false
    }

    private static func integer(_ part: Substring) -> Int? {
        guard !part.isEmpty, part.allSatisfy({ $0.isASCII && $0.isNumber }) else { return nil }
        return Int(part)
    }
}

enum AppStoreUpdateVerdict: Equatable {
    case unavailable
    case current
    case newer(String)

    /// `unavailable` covers a missing response and any version that cannot be
    /// compared. Those cases must not be recorded as a successful daily check.
    static func make(installed: String, storeVersion: String?) -> Self {
        guard let storeVersion else { return .unavailable }
        let store = storeVersion.trimmingCharacters(in: .whitespacesAndNewlines)
        guard AppStoreVersion.components(store) != nil,
              AppStoreVersion.components(installed) != nil else { return .unavailable }
        return AppStoreVersion.isNewer(store, than: installed) ? .newer(store) : .current
    }
}

enum AppStoreUpdateLookup {
    static let appID = "6830945574"
    static let lookupURL = URL(string: "https://itunes.apple.com/lookup?id=6830945574&country=cn")!
    static let storePage = URL(string: "https://apps.apple.com/app/id6830945574")!
    static let successKey = "app_store_update_last_success"

    static func version(from data: Data) -> String? {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let results = root["results"] as? [Any],
              let first = results.first as? [String: Any],
              let raw = first["version"] as? String else { return nil }
        let version = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard AppStoreVersion.components(version) != nil else { return nil }
        return version
    }

    static func shouldCheck(lastSuccess: Date?, now: Date, calendar: Calendar) -> Bool {
        guard let lastSuccess else { return true }
        return !calendar.isDate(lastSuccess, inSameDayAs: now)
    }

    static func lastSuccess(in defaults: UserDefaults) -> Date? {
        guard defaults.object(forKey: successKey) != nil else { return nil }
        return Date(timeIntervalSince1970: defaults.double(forKey: successKey))
    }

    static func recordSuccess(_ date: Date, in defaults: UserDefaults) {
        defaults.set(date.timeIntervalSince1970, forKey: successKey)
    }
}

enum AppStoreLookupClient {
    static func makeSession() -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 12
        configuration.timeoutIntervalForResource = 15
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.waitsForConnectivity = false
        return URLSession(configuration: configuration)
    }

    static func fetchVersion() async -> String? {
        let session = makeSession()
        defer { session.finishTasksAndInvalidate() }
        return await fetchVersion(session: session)
    }

    static func fetchVersion(session: URLSession) async -> String? {
        var request = URLRequest(url: AppStoreUpdateLookup.lookupURL)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.timeoutInterval = 12
        do {
            let (data, response) = try await session.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { return nil }
            return AppStoreUpdateLookup.version(from: data)
        } catch {
            return nil
        }
    }
}

enum AppStoreUpdateLaunch {
    /// Unit tests host this app, and UI harnesses pass a `ui-test` argument.
    /// Neither should contact the store or present the prompt.
    static func allowsAutomaticCheck(
        environment: [String: String] = ProcessInfo.processInfo.environment,
        arguments: [String] = ProcessInfo.processInfo.arguments,
        bundles: [Bundle] = Bundle.allBundles
    ) -> Bool {
        if environment["XCTestConfigurationFilePath"] != nil { return false }
        if environment["XCTestBundlePath"] != nil { return false }
        if environment["XCTestSessionIdentifier"] != nil { return false }
        if arguments.contains(where: { $0.contains("ui-test") }) { return false }
        if bundles.contains(where: { $0.bundlePath.hasSuffix(".xctest") }) { return false }
        return true
    }
}

@MainActor
final class AppStoreUpdateCenter: ObservableObject {
    static let shared = AppStoreUpdateCenter()

    @Published private(set) var offeredVersion: String?
    @Published private(set) var isCheckingManually = false
    private var didStart = false
    private var manualCheckTask: Task<AppStoreUpdateVerdict, Never>?
    private let defaults: UserDefaults
    private let now: () -> Date
    private let calendar: Calendar
    private let installedVersion: () -> String
    private let fetchVersion: () async -> String?
    private let allowsAutomaticCheck: () -> Bool

    init(
        defaults: UserDefaults = .standard,
        now: @escaping () -> Date = Date.init,
        calendar: Calendar = .current,
        installedVersion: @escaping () -> String = {
            Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        },
        fetchVersion: @escaping () async -> String? = { await AppStoreLookupClient.fetchVersion() },
        allowsAutomaticCheck: @escaping () -> Bool = { AppStoreUpdateLaunch.allowsAutomaticCheck() }
    ) {
        self.defaults = defaults
        self.now = now
        self.calendar = calendar
        self.installedVersion = installedVersion
        self.fetchVersion = fetchVersion
        self.allowsAutomaticCheck = allowsAutomaticCheck
    }

    /// One attempt per process. A later cold start retries when the previous
    /// attempt never received a comparable store version. Cancelling this call
    /// before a verdict leaves the attempt unused.
    func startIfNeeded() async {
        guard !didStart else { return }
        didStart = true
        guard allowsAutomaticCheck() else { return }
        guard AppStoreUpdateLookup.shouldCheck(
            lastSuccess: AppStoreUpdateLookup.lastSuccess(in: defaults),
            now: now(),
            calendar: calendar
        ) else { return }
        let store = await fetchVersion()
        guard !Task.isCancelled else {
            didStart = false
            return
        }
        finish(storeVersion: store)
    }

    /// User-triggered check from Settings. Bypasses the daily automatic throttle
    /// and test-launch gate, coalesces duplicate taps, and presents the prompt
    /// directly when a newer store version is found.
    func checkManually() async -> AppStoreUpdateVerdict {
        if let existing = manualCheckTask {
            return await existing.value
        }
        isCheckingManually = true
        let task = Task<AppStoreUpdateVerdict, Never> { @MainActor in
            let store = await fetchVersion()
            guard !Task.isCancelled else { return .unavailable }
            return finish(storeVersion: store)
        }
        manualCheckTask = task
        let verdict = await withTaskCancellationHandler {
            await task.value
        } onCancel: {
            task.cancel()
        }
        if manualCheckTask == task {
            manualCheckTask = nil
            isCheckingManually = false
        }
        return verdict
    }

    func dismiss() {
        offeredVersion = nil
    }

    @discardableResult
    private func finish(storeVersion: String?) -> AppStoreUpdateVerdict {
        let verdict = AppStoreUpdateVerdict.make(installed: installedVersion(), storeVersion: storeVersion)
        switch verdict {
        case .unavailable:
            break
        case .current:
            AppStoreUpdateLookup.recordSuccess(now(), in: defaults)
        case .newer(let version):
            AppStoreUpdateLookup.recordSuccess(now(), in: defaults)
            offeredVersion = version
        }
        return verdict
    }
}
