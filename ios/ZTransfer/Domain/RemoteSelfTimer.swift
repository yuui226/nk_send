import Combine
import Foundation

/// RemoteSelfTimer.kt. One owner survives orientation changes.
/// Per-second notifications reach only the shutter; active edges update gates.
@MainActor
final class RemoteSelfTimer: ObservableObject {
    static let options = [0, 2, 3, 5, 10, 30]
    static let shotCounts = [1, 3, 5, 10, 20, -1]
    static let intervals = [1, 2, 3, 5, 10, 30, 60]
    static func isSeries(_ shots: Int) -> Bool { shots > 1 || shots == -1 }
    @Published private(set) var active = false
    @Published private(set) var remainingSeconds = 0
    @Published private(set) var focusing = false
    @Published private(set) var totalShots = 0
    @Published private(set) var processedShots = 0
    var onActiveChanged: (Bool) -> Void = { _ in }
    private let now: () -> ContinuousClock.Instant
    private let sleep: (Duration) async throws -> Void
    private var worker: Task<Void, Never>?
    private var permission: PTPCommandPermission?

    init(now: @escaping () -> ContinuousClock.Instant = { .now },
         sleep: @escaping (Duration) async throws -> Void = { try await Task.sleep(for: $0) }) {
        self.now = now; self.sleep = sleep
    }

    @discardableResult
    func start(seconds: Int, shotCount: Int = 1, intervalSeconds: Int = 1,
               isValid: @escaping () -> Bool,
               focus: @escaping () async throws -> Bool,
               capture: @escaping (PTPCommandPermission) async throws -> Void,
               onFailure: @escaping (any Error) -> Void) -> Bool {
        precondition(seconds >= 0 && intervalSeconds >= 1 && (shotCount >= 1 || shotCount == -1))
        guard !active, !Task.isCancelled, isValid() else { return false }
        let permission = PTPCommandPermission()
        self.permission = permission
        onActiveChanged(true); active = true
        remainingSeconds = seconds
        totalShots = shotCount
        processedShots = 0
        let deadline = now().advanced(by: .seconds(seconds))
        worker = Task { [self] in
            defer {
                permission.invalidate()
                remainingSeconds = 0; focusing = false; worker = nil; self.permission = nil
                totalShots = 0; processedShots = 0
                onActiveChanged(false); active = false
            }
            func valid() -> Bool { !Task.isCancelled && permission.isCurrent && isValid() }
            @MainActor func awaitDeadline(_ deadline: ContinuousClock.Instant) async throws -> Bool {
                while valid() {
                    let remaining = now().duration(to: deadline)
                    if remaining <= .zero {
                        remainingSeconds = 0
                        return true
                    }
                    let parts = remaining.components
                    let count = Int(parts.seconds) + (parts.attoseconds > 0 ? 1 : 0)
                    if remainingSeconds != count { remainingSeconds = count }
                    try await sleep(remaining - .seconds(count - 1))
                }
                return false
            }
            do {
                guard try await awaitDeadline(deadline) else { return }
                let unlimited = shotCount == -1
                while valid() && (unlimited || processedShots < shotCount) {
                    focusing = true
                    // An already dispatched AF owns its response even after Cancel.
                    let autofocus = Task { try await focus() }
                    let focused = try await autofocus.value
                    guard valid() else { return }
                    focusing = false
                    if focused { try await capture(permission) }
                    guard valid() else { return }
                    processedShots += 1
                    if unlimited || processedShots < shotCount {
                        guard try await awaitDeadline(now() + .seconds(intervalSeconds)) else { return }
                    }
                }
            } catch is CancellationError {
            } catch {
                if valid() { onFailure(error) }
            }
        }
        return true
    }

    func cancel() {
        permission?.invalidate()
        remainingSeconds = 0; focusing = false
        totalShots = 0
        worker?.cancel()
        // Keep active until an accepted AF/shutter response has drained.
    }

    func cancelAndWait() async {
        let pending = worker
        cancel()
        await pending?.value
    }
}
