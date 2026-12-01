import SwiftUI
import UIKit
import XCTest
@testable import ZTransfer

@MainActor
final class AppStoreUpdateTests: XCTestCase {
    func testTwoDigitMinorTenIsNewerThanNine() {
        XCTAssertEqual(AppStoreVersion.components("2.09"), [2, 9])
        XCTAssertEqual(AppStoreVersion.components("2.10"), [2, 10])
        XCTAssertTrue(AppStoreVersion.isNewer("2.10", than: "2.09"))
        XCTAssertFalse(AppStoreVersion.isNewer("2.09", than: "2.10"))
        XCTAssertFalse(AppStoreVersion.isNewer("2.09", than: "2.09"))
        XCTAssertFalse(AppStoreVersion.isNewer("2.10", than: "2.10"))
    }

    func testNumericSegmentsDoNotUseStringOrDecimalOrder() {
        XCTAssertTrue(AppStoreVersion.isNewer("2.10", than: "2.9"), "String order treats 2.10 as older than 2.9")
        XCTAssertTrue(AppStoreVersion.isNewer("2.10", than: "2.1"), "Decimal order treats 2.10 as 2.1")
        XCTAssertFalse(AppStoreVersion.isNewer("2.09", than: "2.9"))
        XCTAssertFalse(AppStoreVersion.isNewer("2.9", than: "2.09"))
        XCTAssertTrue(AppStoreVersion.isNewer("2.10", than: "2.09.99"))
        XCTAssertFalse(AppStoreVersion.isNewer("2.10", than: "2.10.0"))
        XCTAssertTrue(AppStoreVersion.isNewer("2.10.1", than: "2.10"))
        XCTAssertTrue(AppStoreVersion.isNewer("02.10", than: "2.09"))
        XCTAssertFalse(AppStoreVersion.isNewer("2.010", than: "2.10"))
        XCTAssertTrue(AppStoreVersion.isNewer("10.0", than: "9.99"))
        XCTAssertTrue(AppStoreVersion.isNewer("2.09", than: "2.08"))
    }

    func testUnreadableVersionsNeverLookNewer() {
        XCTAssertNil(AppStoreVersion.components(""))
        XCTAssertNil(AppStoreVersion.components("2."))
        XCTAssertNil(AppStoreVersion.components(".10"))
        XCTAssertNil(AppStoreVersion.components("2..10"))
        XCTAssertNil(AppStoreVersion.components("v2.10"))
        XCTAssertNil(AppStoreVersion.components("2.10-beta"))
        XCTAssertNil(AppStoreVersion.components("2. 10"))
        XCTAssertNil(AppStoreVersion.components("+2.10"))
        XCTAssertNil(AppStoreVersion.components("2." + String(repeating: "9", count: 40)))
        XCTAssertEqual(AppStoreVersion.components(" 2.10 "), [2, 10])
        XCTAssertFalse(AppStoreVersion.isNewer("2.10", than: ""))
        XCTAssertFalse(AppStoreVersion.isNewer("nope", than: "2.09"))
        XCTAssertEqual(AppStoreUpdateVerdict.make(installed: "2.09", storeVersion: nil), .unavailable)
        XCTAssertEqual(AppStoreUpdateVerdict.make(installed: "", storeVersion: "2.10"), .unavailable)
        XCTAssertEqual(AppStoreUpdateVerdict.make(installed: "2.09", storeVersion: "2.10 "), .newer("2.10"))
        XCTAssertEqual(AppStoreUpdateVerdict.make(installed: "2.10", storeVersion: "2.09"), .current)
    }

    func testLookupPayloadReadsOnlyAComparableVersion() throws {
        let payload = Data(#"{"resultCount":1,"results":[{"version":" 2.10 ","trackId":6830945574}]}"#.utf8)
        XCTAssertEqual(AppStoreUpdateLookup.version(from: payload), "2.10")
        XCTAssertNil(AppStoreUpdateLookup.version(from: Data(#"{"resultCount":0,"results":[]}"#.utf8)))
        XCTAssertNil(AppStoreUpdateLookup.version(from: Data(#"{"results":[{"version":2.10}]}"#.utf8)))
        XCTAssertNil(AppStoreUpdateLookup.version(from: Data(#"{"results":[{"version":"2.10-beta"}]}"#.utf8)))
        XCTAssertNil(AppStoreUpdateLookup.version(from: Data("not-json".utf8)))
        XCTAssertEqual(AppStoreUpdateLookup.lookupURL.absoluteString, "https://itunes.apple.com/lookup?id=6830945574&country=cn")
        XCTAssertEqual(AppStoreUpdateLookup.storePage.absoluteString, "https://apps.apple.com/app/id6830945574")
    }

    func testLookupClientIgnoresFailedResponses() async {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [AppStoreLookupStub.self]
        let session = URLSession(configuration: configuration)
        defer { session.finishTasksAndInvalidate() }

        AppStoreLookupStub.respond(status: 200, body: Data(#"{"resultCount":1,"results":[{"version":"2.10"}]}"#.utf8))
        let newer = await AppStoreLookupClient.fetchVersion(session: session)
        XCTAssertEqual(newer, "2.10")

        AppStoreLookupStub.respond(status: 500, body: Data(#"{"results":[{"version":"9.0"}]}"#.utf8))
        let failed = await AppStoreLookupClient.fetchVersion(session: session)
        XCTAssertNil(failed)

        AppStoreLookupStub.respond(status: 200, body: Data(#"{"resultCount":0,"results":[]}"#.utf8))
        let empty = await AppStoreLookupClient.fetchVersion(session: session)
        XCTAssertNil(empty)
    }

    func testSameLocalDayChecksOnceAndFailureDoesNotConsumeTheDay() async {
        let calendar = shanghaiCalendar()
        let dayName = uniqueSuite()
        let defaults = isolatedDefaults(name: dayName)
        defer { defaults.removePersistentDomain(forName: dayName) }
        let clock = MutableDate(calendar.date(from: DateComponents(year: 2026, month: 12, day: 1, hour: 8))!)
        let fetches = FetchCount()
        let first = center(defaults: defaults, clock: clock, calendar: calendar, installed: "2.09", fetches: fetches) {
            "2.10"
        }
        await first.startIfNeeded()
        XCTAssertEqual(first.offeredVersion, "2.10")
        XCTAssertEqual(fetches.value, 1)
        XCTAssertNotNil(AppStoreUpdateLookup.lastSuccess(in: defaults))

        let later = center(defaults: defaults, clock: clock, calendar: calendar, installed: "2.09", fetches: fetches) {
            "2.10"
        }
        clock.date = calendar.date(from: DateComponents(year: 2026, month: 12, day: 1, hour: 23, minute: 50))!
        await later.startIfNeeded()
        XCTAssertNil(later.offeredVersion)
        XCTAssertEqual(fetches.value, 1)

        let failedName = uniqueSuite()
        let failedDefaults = isolatedDefaults(name: failedName)
        defer { failedDefaults.removePersistentDomain(forName: failedName) }
        let failedFetches = FetchCount()
        let failed = center(defaults: failedDefaults, clock: clock, calendar: calendar, installed: "2.09", fetches: failedFetches) {
            nil
        }
        await failed.startIfNeeded()
        XCTAssertNil(failed.offeredVersion)
        XCTAssertNil(AppStoreUpdateLookup.lastSuccess(in: failedDefaults))
        let retry = center(defaults: failedDefaults, clock: clock, calendar: calendar, installed: "2.09", fetches: failedFetches) {
            "2.10"
        }
        await retry.startIfNeeded()
        XCTAssertEqual(retry.offeredVersion, "2.10")
        XCTAssertEqual(failedFetches.value, 2)
    }

    func testNextLocalDayChecksAgainUntilTheInstalledVersionCatchesUp() async {
        let calendar = shanghaiCalendar()
        let dayName = uniqueSuite()
        let defaults = isolatedDefaults(name: dayName)
        defer { defaults.removePersistentDomain(forName: dayName) }
        let clock = MutableDate(calendar.date(from: DateComponents(year: 2026, month: 12, day: 1, hour: 8))!)
        let installed = MutableVersion("2.09")
        let fetches = FetchCount()
        let first = center(defaults: defaults, clock: clock, calendar: calendar, installed: installed, fetches: fetches) {
            "2.10"
        }
        await first.startIfNeeded()
        first.dismiss()
        XCTAssertNil(first.offeredVersion)

        clock.date = calendar.date(from: DateComponents(year: 2026, month: 12, day: 2, hour: 0, minute: 5))!
        let second = center(defaults: defaults, clock: clock, calendar: calendar, installed: installed, fetches: fetches) {
            "2.10"
        }
        await second.startIfNeeded()
        XCTAssertEqual(second.offeredVersion, "2.10")
        XCTAssertEqual(fetches.value, 2)

        installed.value = "2.10"
        clock.date = calendar.date(from: DateComponents(year: 2026, month: 12, day: 3, hour: 9))!
        let current = center(defaults: defaults, clock: clock, calendar: calendar, installed: installed, fetches: fetches) {
            "2.10"
        }
        await current.startIfNeeded()
        XCTAssertNil(current.offeredVersion)
        XCTAssertEqual(fetches.value, 3)
        XCTAssertFalse(AppStoreUpdateLookup.shouldCheck(
            lastSuccess: AppStoreUpdateLookup.lastSuccess(in: defaults),
            now: clock.date,
            calendar: calendar
        ))
    }

    func testPromptAppearsAndDismissesWithDialogMotion() async throws {
        let previousLanguage = UserDefaults.standard.string(forKey: "app_language")
        UserDefaults.standard.set("zh", forKey: "app_language")
        defer {
            if let previousLanguage { UserDefaults.standard.set(previousLanguage, forKey: "app_language") }
            else { UserDefaults.standard.removeObject(forKey: "app_language") }
        }
        let state = PromptVisibility()
        let root = PromptMotionPage(state: state)
        let controller = UIHostingController(rootView: root)
        if #available(iOS 16.4, *) { controller.safeAreaRegions = [] }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previous = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 393, height: 852)
        window.rootViewController = controller
        window.makeKeyAndVisible()
        defer { window.isHidden = true; window.rootViewController = nil; previous?.makeKey() }
        controller.view.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(50))

        state.presented = true
        let entering = try await track(window, marks: [0, 30, 60, 100, 150, 220, 300], prefix: "enter")
        let settled = try XCTUnwrap(entering.last)
        state.patterned = true
        try await Task.sleep(for: .milliseconds(400))
        try await save(window, name: "settled-pattern")
        try "ready".write(toFile: "/tmp/ztransfer-appstore-ready", atomically: true, encoding: .utf8)
        try await Task.sleep(for: .seconds(4))
        XCTAssertGreaterThan(entering[0].backdrop, 220, "Entrance starts undimmed \(series(entering))")
        XCTAssertLessThan(settled.backdrop, 180, "Entrance ends dimmed \(series(entering))")
        XCTAssertGreaterThan(settled.cardPixels, 2_000, "The settled card should be visible")
        let rising = entering.filter { $0.cardTop < 700 }
        let firstCard = try XCTUnwrap(rising.first)
        XCTAssertGreaterThan(firstCard.cardTop, settled.cardTop + 4, "The card should rise into place \(series(entering))")
        XCTAssertTrue(entering.contains { frame in
            frame.backdrop > settled.backdrop + 12 && frame.backdrop < entering[0].backdrop - 12
        }, "The dimming should pass through the middle of the entrance \(series(entering))")

        state.presented = false
        let leaving = try await track(window, marks: [0, 30, 70, 110, 160], prefix: "exit")
        let fading = try XCTUnwrap(leaving.first { $0.ms >= 60 })
        XCTAssertGreaterThan(fading.backdrop, settled.backdrop + 8, "Dismissal should lighten the backdrop \(series(leaving))")
        XCTAssertLessThan(fading.cardTop, settled.cardTop - 2, "The card should move upward as it leaves \(series(leaving))")
        XCTAssertGreaterThan(fading.cardPixels, 2_000, "The card should still be visible while it leaves \(series(leaving))")
        XCTAssertGreaterThan(try XCTUnwrap(leaving.last).backdrop, 230, "The dialog should be gone after the exit \(series(leaving))")
    }

    func testAutomatedLaunchesDoNotCheck() {
        XCTAssertFalse(AppStoreUpdateLaunch.allowsAutomaticCheck())
        XCTAssertFalse(AppStoreUpdateLaunch.allowsAutomaticCheck(
            environment: ["XCTestConfigurationFilePath": "/tmp/config"],
            arguments: [],
            bundles: []
        ))
        XCTAssertFalse(AppStoreUpdateLaunch.allowsAutomaticCheck(
            environment: [:],
            arguments: ["--photo-preview-ui-test"],
            bundles: []
        ))
        XCTAssertTrue(AppStoreUpdateLaunch.allowsAutomaticCheck(
            environment: [:],
            arguments: [],
            bundles: []
        ))
    }

    private func uniqueSuite() -> String { "AppStoreUpdateTests.\(UUID().uuidString)" }

    private func shanghaiCalendar() -> Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai")!
        return calendar
    }

    private func isolatedDefaults(name: String) -> UserDefaults {
        let defaults = UserDefaults(suiteName: name)!
        defaults.removePersistentDomain(forName: name)
        return defaults
    }

    private func center(
        defaults: UserDefaults,
        clock: MutableDate,
        calendar: Calendar,
        installed: String,
        fetches: FetchCount,
        store: @escaping @Sendable () -> String?
    ) -> AppStoreUpdateCenter {
        let version = MutableVersion(installed)
        return center(defaults: defaults, clock: clock, calendar: calendar, installed: version, fetches: fetches, store: store)
    }

    private func center(
        defaults: UserDefaults,
        clock: MutableDate,
        calendar: Calendar,
        installed: MutableVersion,
        fetches: FetchCount,
        store: @escaping @Sendable () -> String?
    ) -> AppStoreUpdateCenter {
        AppStoreUpdateCenter(
            defaults: defaults,
            now: { clock.date },
            calendar: calendar,
            installedVersion: { installed.value },
            fetchVersion: {
                fetches.increment()
                return store()
            },
            allowsAutomaticCheck: { true }
        )
    }
}

@MainActor
private final class PromptVisibility: ObservableObject {
    @Published var presented = false
    @Published var patterned = false
}

private struct PromptMotionPage: View {
    @ObservedObject var state: PromptVisibility
    var body: some View {
        ZStack {
            ZTransferColors.background.ignoresSafeArea()
            if state.patterned {
                VStack(spacing: 0) {
                    ForEach(0..<16, id: \.self) { index in
                        Rectangle().fill(index.isMultiple(of: 2)
                            ? Color(red: 0.12, green: 0.38, blue: 0.92)
                            : Color(red: 0.95, green: 0.46, blue: 0.12))
                    }
                }
                .ignoresSafeArea()
            } else {
                VStack {
                    RoundedRectangle(cornerRadius: 28).fill(ZTransferColors.accentBlue).frame(height: 140)
                    Spacer()
                }
                .padding(24)
            }
            AppStoreUpdatePromptFixture(presented: state.presented, onDismiss: { state.presented = false })
        }
        .frame(width: 393, height: 852)
    }
}

private struct PromptSample {
    var ms: Int
    var backdrop: Double
    var cardTop: Int
    var cardPixels: Int
}

@MainActor
private func track(_ window: UIWindow, marks: [Int], prefix: String) async throws -> [PromptSample] {
    var samples: [PromptSample] = []
    var yielded = 0
    for mark in marks {
        if mark > yielded {
            try await Task.sleep(for: .milliseconds(mark - yielded))
            yielded = mark
        }
        let image = try snapshot(window)
        samples.append(try promptSample(image, ms: mark))
        try image.pngData()?.write(to: URL(fileURLWithPath: "/tmp/ztransfer-appstore-update-\(prefix)-\(mark).png"))
    }
    let lines = samples.map { "\($0.ms) backdrop=\(String(format: "%.1f", $0.backdrop)) top=\($0.cardTop) pixels=\($0.cardPixels)" }
    try (lines.joined(separator: "\n") + "\n").write(
        toFile: "/tmp/ztransfer-appstore-motion-\(prefix).txt", atomically: true, encoding: .utf8)
    return samples
}

@MainActor
private func save(_ window: UIWindow, name: String) async throws {
    try await Task.sleep(for: .milliseconds(50))
    try snapshot(window).pngData()?.write(to: URL(fileURLWithPath: "/tmp/ztransfer-appstore-update-\(name).png"))
}

@MainActor
private func snapshot(_ window: UIWindow) throws -> UIImage {
    let format = UIGraphicsImageRendererFormat()
    format.scale = 1
    return UIGraphicsImageRenderer(size: window.bounds.size, format: format).image { _ in
        _ = window.drawHierarchy(in: window.bounds, afterScreenUpdates: false)
    }
}

private func series(_ samples: [PromptSample]) -> String {
    samples.map { "\($0.ms):\($0.backdrop):\($0.cardTop)" }.joined(separator: " ")
}

private func promptSample(_ image: UIImage, ms: Int) throws -> PromptSample {
    let cg = try XCTUnwrap(image.cgImage)
    var pixels = [UInt8](repeating: 0, count: cg.width * cg.height * 4)
    let bitmap = try XCTUnwrap(CGContext(
        data: &pixels, width: cg.width, height: cg.height,
        bitsPerComponent: 8, bytesPerRow: cg.width * 4,
        space: CGColorSpaceCreateDeviceRGB(),
        bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
    ))
    bitmap.draw(cg, in: CGRect(x: 0, y: 0, width: cg.width, height: cg.height))
    func luminance(_ x: Int, _ y: Int) -> Double {
        let index = (y * cg.width + x) * 4
        return 0.2126 * Double(pixels[index]) + 0.7152 * Double(pixels[index + 1]) + 0.0722 * Double(pixels[index + 2])
    }
    let backdrop = (luminance(196, 790) + luminance(196, 820)) / 2
    var top = cg.height
    var count = 0
    for y in 180..<(cg.height - 120) {
        var row = 0
        for x in stride(from: 70, to: cg.width - 70, by: 8) {
            if luminance(x, y) > backdrop + 28 { row += 1 }
        }
        if row >= 8 {
            count += row
            if y < top { top = y }
        }
    }
    return PromptSample(ms: ms, backdrop: backdrop, cardTop: top == cg.height ? cg.height : top, cardPixels: count)
}

private final class MutableDate: @unchecked Sendable {
    var date: Date
    init(_ date: Date) { self.date = date }
}

private final class MutableVersion: @unchecked Sendable {
    var value: String
    init(_ value: String) { self.value = value }
}

private final class FetchCount: @unchecked Sendable {
    private let lock = NSLock()
    private(set) var value = 0
    func increment() {
        lock.lock()
        value += 1
        lock.unlock()
    }
}

private final class AppStoreLookupStubState: @unchecked Sendable {
    static let shared = AppStoreLookupStubState()
    private let lock = NSLock()
    private var status = 200
    private var body = Data()

    func respond(status: Int, body: Data) {
        lock.lock()
        self.status = status
        self.body = body
        lock.unlock()
    }

    func current() -> (status: Int, body: Data) {
        lock.lock()
        defer { lock.unlock() }
        return (status, body)
    }
}

private final class AppStoreLookupStub: URLProtocol, @unchecked Sendable {
    static func respond(status: Int, body: Data) {
        AppStoreLookupStubState.shared.respond(status: status, body: body)
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let payload = AppStoreLookupStubState.shared.current()
        let response = HTTPURLResponse(
            url: request.url ?? AppStoreUpdateLookup.lookupURL,
            statusCode: payload.status,
            httpVersion: nil,
            headerFields: nil
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: payload.body)
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}
