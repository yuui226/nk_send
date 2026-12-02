import Foundation
import UIKit

/// Android's three-way storage preference. The raw values intentionally match
/// TransferStorageMode.name at the persistence boundary.
enum TransferStorageMode: String, CaseIterable, Codable, Sendable {
    case unified = "UNIFIED"
    case byDay = "BY_DAY"
    case byType = "BY_TYPE"

    static let persistenceKey = "storage_storage_mode"
    static let legacyByDateKey = "organize_transfers_by_date"

    static func restored(from rawValue: String?, legacyByDate: Bool) -> TransferStorageMode {
        if let rawValue, let mode = TransferStorageMode(rawValue: rawValue) { return mode }
        return legacyByDate ? .byDay : .unified
    }

    static func load(from defaults: UserDefaults = .standard) -> TransferStorageMode {
        let mode = restored(
            from: defaults.string(forKey: persistenceKey),
            legacyByDate: defaults.bool(forKey: legacyByDateKey)
        )
        if defaults.string(forKey: persistenceKey) == nil {
            defaults.set(mode.rawValue, forKey: persistenceKey)
        }
        return mode
    }

    func save(to defaults: UserDefaults = .standard) {
        defaults.set(rawValue, forKey: Self.persistenceKey)
        defaults.set(self == .byDay, forKey: Self.legacyByDateKey)
    }
}

func exportedOriginalBaseName(_ name: String) -> String {
    name.replacingOccurrences(of: " \\([0-9]+\\)(?=\\.[^.]*$|$)", with: "", options: .regularExpression)
}

/// Android's PTP capture date is `yyyyMMdd'T'HHmmss`; malformed or missing
/// dates fall back to the day the task is queued.
func transferDateFolderName(_ captureDate: String?, fallback: Date = Date()) -> String {
    let calendar = Calendar(identifier: .gregorian)
    let fallbackParts = calendar.dateComponents([.year, .month, .day], from: fallback)
    var year = fallbackParts.year ?? 1970
    var month = fallbackParts.month ?? 1
    var day = fallbackParts.day ?? 1
    if let raw = captureDate?.prefix(8), raw.count == 8,
       let y = Int(raw.prefix(4)), let m = Int(raw.dropFirst(4).prefix(2)),
       let d = Int(raw.suffix(2)),
       (1...12).contains(m), (1...31).contains(d), y >= 1,
       let parsed = calendar.date(from: DateComponents(year: y, month: m, day: d)),
       calendar.component(.year, from: parsed) == y,
       calendar.component(.month, from: parsed) == m,
       calendar.component(.day, from: parsed) == d {
        year = y; month = m; day = d
    }
    return String(format: "ZT%04d-%02d-%02d", year, month, day)
}

/// Android's BY_TYPE destination uses an explicit ZT prefix so ordinary user
/// folders and the app's derived-output folder remain distinct.
func storageTypeFolderName(_ fileName: String, mode: TransferStorageMode) -> String? {
    guard mode == .byType else { return nil }
    let rawName = fileName.trimmingCharacters(in: .whitespacesAndNewlines)
    let rawExtension: String
    if let dot = rawName.lastIndex(of: ".") {
        rawExtension = String(rawName[rawName.index(after: dot)...])
    } else {
        rawExtension = "UNKNOWN"
    }
    let extensionName = rawExtension.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
    return "ZT-" + (extensionName.isEmpty ? "UNKNOWN" : extensionName)
}

func transferStorageFolderName(
    file: CameraFile,
    mode: TransferStorageMode,
    fallback: Date = Date()
) -> String? {
    switch mode {
    case .unified: return nil
    case .byDay: return transferDateFolderName(file.captureDate, fallback: fallback)
    case .byType: return storageTypeFolderName(file.fileName, mode: mode)
    }
}

func isValidTransferFolderName(_ name: String) -> Bool {
    name.range(of: #"\A[A-Za-z0-9][A-Za-z0-9._-]{0,63}\z"#, options: .regularExpression) != nil
}

let transferFrameOutputDirectoryName = "ZTFrames"

/// Android's SAF providers are not assumed to have one filesystem's case
/// rules. Derived output names therefore compare case-insensitively and use
/// the first free ` (n)` suffix from the visible directory snapshot.
func uniquePhotoFrameName(_ preferred: String, occupied: Set<String>, fallbackMillis: Int64? = nil) -> String {
    let normalized = Set(occupied.map { $0.lowercased() })
    guard normalized.contains(preferred.lowercased()) else { return preferred }
    let url = URL(fileURLWithPath: preferred)
    let ext = url.pathExtension
    let stem = url.deletingPathExtension().lastPathComponent
    for index in 1...999 {
        let candidate = ext.isEmpty ? "\(stem) (\(index))" : "\(stem) (\(index)).\(ext)"
        if !normalized.contains(candidate.lowercased()) { return candidate }
    }
    let millis = fallbackMillis ?? Int64((Date().timeIntervalSince1970 * 1_000).rounded(.down))
    return ext.isEmpty ? "\(stem)_\(millis)" : "\(stem)_\(millis).\(ext)"
}

/// Transfer originals and effects use Android's unbounded numeric suffixes.
/// Other exporters can retain their existing timestamp fallback.
enum OutputFileNamePolicy { case original, derived }

func uniqueOriginalFileName(_ preferred: String, occupied: Set<String>) -> String {
    let normalized = Set(occupied.map { $0.lowercased() })
    var candidate = preferred
    var number = 1
    while normalized.contains(candidate.lowercased()) {
        candidate = suffixedOriginalFileName(preferred, number: number)
        number += 1
    }
    return candidate
}

private func suffixedOriginalFileName(_ name: String, number: Int) -> String {
    guard let dot = name.lastIndex(of: "."), dot != name.startIndex else { return "\(name) (\(number))" }
    return "\(name[..<dot]) (\(number))\(name[dot...])"
}

/// Shared by originals, derived JPEG and local MP4 publication. Following Android's
/// PhotoFrameExporter.reservePhotoFrameName, every exporter targeting the same
/// directory shares in-flight names, but encoding and disk writes stay outside
/// the lock. Once released, successful outputs are discovered on disk again.
final class OutputFileNameReservations: @unchecked Sendable {
    static let shared = OutputFileNameReservations()
    private let lock = NSLock()
    private var reserved: [URL: Set<String>] = [:]

    func withReservedName<T>(_ preferred: URL, policy: OutputFileNamePolicy = .derived, write: (URL) throws -> T) throws -> T {
        try withReservedName(preferred, select: { occupied in
            if policy == .original {
                return uniqueOriginalFileName(preferred.lastPathComponent, occupied: occupied)
            }
            var millis = Int64((Date().timeIntervalSince1970 * 1_000).rounded(.down))
            var candidate = uniquePhotoFrameName(preferred.lastPathComponent, occupied: occupied, fallbackMillis: millis)
            let normalized = Set(occupied.map { $0.lowercased() })
            // Android's timestamp fallback can coincide for two exports after
            // all 999 suffixes are occupied. Keep the same naming format while
            // preserving the reservation invariant in that boundary case.
            while normalized.contains(candidate.lowercased()) {
                millis += 1
                candidate = uniquePhotoFrameName(preferred.lastPathComponent, occupied: occupied, fallbackMillis: millis)
            }
            return candidate
        }, write: write)
    }

    /// Android DL_RESUME_COMPLETE tries a plain rename, then suffixes 1...99.
    func renameCompletedPart(_ temporary: URL, preferred: URL, move: (URL, URL) throws -> Void) throws -> URL {
        let name = preferred.lastPathComponent
        var nextSuffix = 0
        var lastError: any Error = CocoaError(.fileWriteFileExists)
        while nextSuffix <= 99 {
            try Task.checkCancellation()
            let moved = try withReservedName(preferred, select: { occupied in
                let normalized = Set(occupied.map { $0.lowercased() })
                while nextSuffix <= 99 {
                    let suffix = nextSuffix
                    nextSuffix += 1
                    let candidate = suffix == 0 ? name : suffixedOriginalFileName(name, number: suffix)
                    if !normalized.contains(candidate.lowercased()) { return candidate }
                }
                throw lastError
            }) { target -> URL? in
                do {
                    try move(temporary, target)
                    return target
                } catch is CancellationError {
                    throw CancellationError()
                } catch {
                    lastError = error
                    return nil
                }
            }
            if let moved { return moved }
        }
        throw lastError
    }

    private func withReservedName<T>(_ preferred: URL, select: (Set<String>) throws -> String,
                                     write: (URL) throws -> T) throws -> T {
        let directory = preferred.deletingLastPathComponent().resolvingSymlinksInPath().standardizedFileURL
        let name = try lock.withLock {
            let existing = try FileManager.default.contentsOfDirectory(atPath: directory.path)
            let name = try select(Set(existing).union(reserved[directory] ?? []))
            reserved[directory, default: []].insert(name)
            return name
        }
        defer {
            lock.withLock {
                reserved[directory]?.remove(name)
                if reserved[directory]?.isEmpty == true { reserved.removeValue(forKey: directory) }
            }
        }
        return try write(preferred.deletingLastPathComponent().appendingPathComponent(name))
    }
}

enum TransferStatus: String, Codable, Sendable { case waiting, transferring, completed, failed, cancelled }

struct TransferQueueItem: Identifiable, Equatable, Sendable {
    /// Android's increasing Long task ID carries attempt order. UUID remains
    /// the iOS identity; this separate ordinal also advances for in-place retries.
    var attemptOrder: UInt64 = 0
    var id: UUID
    let file: CameraFile
    var status: TransferStatus = .waiting
    var progress: Double = 0
    var downloadedBytes: UInt64 = 0
    var bytesPerSecond: Int64 = 0
    /// Android stores the end-to-end average for a completed real download
    /// (MB/s). Local existing-file hits intentionally keep this at zero.
    var downloadMBps: Double = 0
    /// Android records the active file transfer duration on completion.
    /// A skipped existing file has no transfer duration.
    var elapsedMs: Int64?
    var error: String?
    var skipped = false
    var outputURL: URL?
    /// Android locks the destination folder when the task is created. Keeping
    /// it on the item prevents a later settings change from moving a queued
    /// task between the root and a dated folder.
    var destinationFolderName: String?
    /// Android snapshots the complete effects editor at enqueue time.
    /// A later editor change must never alter an already queued export.
    var effects: PhotoEffectsSettings?
    var frameGenerationSkipped = false
    var cropEffectsSkipped = false
    var isGeneratingFrame = false
    /// Busy/protected preflight; not yet confirmed work for generation UI.
    var frameGenerationPendingCheck = false
    var frameGenerationStartedAtElapsedMs: Int64?
    var frameGenerationAccumulatedMs: Int64 = 0
    var frameGenerationElapsedMs: Int64?
    var frameURL: URL?
    var frameError: String?
    var metadataSourceBound = false
    var metadataCameraIdentity: PhotoMetadataCameraIdentity?
    var sourceMetadataSnapshot: PhotoFrameMetadata?
    var sourceMetadataPrepared = false
    /// Optional lossless crop captured from the preview; the original transfer
    /// is published first, then the derived JPEG is generated beside it.
    var cropTask: LosslessCropTask?
    var cropSelection: JpegCropSelection?
    var hasCrop: Bool { cropTask != nil || cropSelection != nil }
    var cropURL: URL?
    var isQueuedForFrameGeneration: Bool { isGeneratingFrame && !frameGenerationPendingCheck }

    /// Android TransferTask.canRetry; a stale error must not expose retry while
    /// a derived output is running. Cancelled tasks participate in retry-all.
    var canRetry: Bool {
        !isGeneratingFrame && (status == .failed || status == .cancelled || frameError != nil)
    }

    func retryNeedsCamera(hasIndexedOriginal: Bool) -> Bool {
        outputURL == nil && !hasIndexedOriginal
    }


}

struct TransferQueueSnapshot: Equatable, Sendable {
    let items: [TransferQueueItem]
    let isTransferring: Bool
    let pauseAfterCurrent: Bool
    var invalidatedDirectory: URL? = nil

    func blocksPreviewDeletion(handles: Set<UInt32>) -> Bool {
        isTransferring || items.contains {
            handles.contains($0.file.id) && ($0.status != .completed || ($0.isGeneratingFrame && !$0.sourceMetadataPrepared))
        }
    }

    struct ActionVisibility: Equatable, Sendable {
        let hasRetryable: Bool
        let hasClearable: Bool
    }

    /// Android transferQueueActionVisibility: the confirmation and its FAB
    /// share eligibility, including collapsing cards and clear-all cleanup.
    func actionVisibility(excluding ids: Set<UUID>, suppressAll: Bool) -> ActionVisibility {
        guard !suppressAll else { return .init(hasRetryable: false, hasClearable: false) }
        let actionable = items.lazy.filter { !ids.contains($0.id) }
        return .init(hasRetryable: !isTransferring && actionable.contains { $0.canRetry },
                     hasClearable: actionable.contains { $0.status != .transferring && !$0.isGeneratingFrame })
    }

    enum ExecutionControl: Hashable, Sendable { case start, pause }

    /// User-requested iOS rule (2026-10-19): pause is useful only while another
    /// file is waiting. Hiding it never changes the worker or an existing pause
    /// request. Flight holds and generation jobs do not count as waiting files.
    var executionControl: ExecutionControl? {
        guard items.contains(where: { $0.status == .waiting }) else { return nil }
        return isTransferring ? .pause : .start
    }
}

/// High-frequency progress is kept separate from the low-frequency queue
/// snapshot, matching Android's activeTransferProgress StateFlow. This keeps
/// inactive cards and list layout out of the 200 ms progress loop.
struct TransferActiveProgress: Equatable, Sendable {
    let taskID: UUID
    let fraction: Double
    let bytesPerSecond: Int64
    /// Last non-zero sample retained across the short preparation gap between
    /// files so the queue capsule does not flash to zero.
    let retainedBytesPerSecond: Int64
    var downloadedBytes: UInt64 = 0
}

/// Android's endToEndBytesPerSecond: use only bytes transferred in this
/// attempt and a monotonic elapsed duration; invalid samples are zero.
internal func endToEndBytesPerSecond(transferredBytes: UInt64, elapsedMs: Int64) -> Int64 {
    guard transferredBytes > 0, elapsedMs > 0 else { return 0 }
    let value = Double(transferredBytes) * 1_000.0 / Double(elapsedMs)
    guard value < Double(Int64.max) else { return .max }
    return Int64(value)
}

internal func retainLastValidTransferSpeed(previous: Int64, sample: Int64) -> Int64 {
    sample > 0 ? sample : max(0, previous)
}

struct TransferDownloadProgress: Equatable, Sendable {
    let fraction: Double
    let downloaded: UInt64
    let total: UInt64
    var bytesPerSecond: Int64 = 0
}

/// UIKit's expiration handler must return the assertion before waiting for
/// network/file cleanup. Android TransferService.onTimeout similarly ends its
/// system keep-alive promptly. This owns only the assertion, never a socket.
/// The injected identifiers/callbacks keep the exact lifecycle host-testable.
@MainActor
final class TransferBackgroundActivity<Identifier> {
    typealias Begin = (@escaping @MainActor @Sendable () -> Void) -> Identifier?
    private let end: (Identifier) -> Void
    private let onExpiration: @MainActor @Sendable () -> Void
    private var identifier: Identifier?
    private var starting = true
    private var expirationPending = false
    private var finished = false

    init(begin: Begin, end: @escaping (Identifier) -> Void,
         onExpiration: @escaping @MainActor @Sendable () -> Void) {
        self.end = end
        self.onExpiration = onExpiration
        identifier = begin { [weak self] in self?.expire() }
        starting = false
        if identifier == nil {
            // Failure to grant extra background time must not stop foreground
            // transfer (as when Android's foreground service cannot start).
            finished = true
        } else if expirationPending {
            expire()
        }
    }

    func finish() {
        guard !finished else { return }
        finished = true
        let current = identifier
        identifier = nil
        if let current { end(current) }
    }

    private func expire() {
        guard !finished else { return }
        if starting { expirationPending = true; return }
        finish()
        // End first, then notify the queue. No actor hop or PTP drain delays
        // UIApplication.endBackgroundTask past the system's deadline.
        onExpiration()
    }
}

/// The queue only needs the existing camera download operation. Keeping this
/// boundary explicit also lets state-transition tests hold a real task in flight.
protocol TransferDownloading: Sendable {
    var allowsBackgroundTransferContinuation: Bool { get }
    func download(file: CameraFile, to directory: URL,
                  progress: (@Sendable (Double) -> Void)?) async throws -> URL

    func downloadWithMetrics(file: CameraFile, to directory: URL,
                             progress: (@Sendable (TransferDownloadProgress) -> Void)?) async throws -> URL
    func downloadResult(file: CameraFile, to directory: URL, captureHeader: Bool,
                        progress: (@Sendable (TransferDownloadProgress) -> Void)?) async throws -> CameraDownloadResult
    func frameMetadataHeader(file: CameraFile) async throws -> Data?
    func photoMetadataIdentity() async -> PhotoMetadataCameraIdentity?
    func frameMetadataHeader(file: CameraFile, expectedSource: PhotoMetadataCameraIdentity?) async throws -> Data?
    func frameMetadataHeader(file: CameraFile, expectedSource: PhotoMetadataCameraIdentity?, maxBytes: Int) async throws -> Data?
}

extension CameraSession: TransferDownloading {}

extension TransferDownloading {
    var allowsBackgroundTransferContinuation: Bool { true }
    func frameMetadataHeader(file: CameraFile) async throws -> Data? { nil }
    func photoMetadataIdentity() async -> PhotoMetadataCameraIdentity? { nil }
    func frameMetadataHeader(file: CameraFile, expectedSource: PhotoMetadataCameraIdentity?) async throws -> Data? {
        // Legacy/test downloaders cannot prove a reconnected source identity.
        guard expectedSource == nil else { return nil }
        return try await frameMetadataHeader(file: file)
    }

    func frameMetadataHeader(file: CameraFile, expectedSource: PhotoMetadataCameraIdentity?, maxBytes: Int) async throws -> Data? {
        try await frameMetadataHeader(file: file, expectedSource: expectedSource)
    }

    func downloadResult(file: CameraFile, to directory: URL, captureHeader: Bool,
                        progress: (@Sendable (TransferDownloadProgress) -> Void)?) async throws -> CameraDownloadResult {
        let started = ContinuousClock.now
        let output = try await downloadWithMetrics(file: file, to: directory, progress: progress)
        let bytes = UInt64(max(0, (try? output.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0))
        return CameraDownloadResult(url: output, bytes: bytes, transferredBytes: bytes,
                                    startedAt: started, headerPrefix: nil)
    }
    /// Compatibility path for deterministic test cameras and platform
    /// transports that only expose a fraction. Production CameraSession
    /// supplies actual bytes from the PTP transaction.
    func downloadWithMetrics(file: CameraFile, to directory: URL,
                             progress: (@Sendable (TransferDownloadProgress) -> Void)?) async throws -> URL {
        try await download(file: file, to: directory) { fraction in
            let total = file.size == UInt64(UInt32.max) ? 0 : file.size
            let downloaded = total > 0 ? UInt64((Double(total) * fraction).rounded()) : 0
            progress?(TransferDownloadProgress(fraction: fraction, downloaded: downloaded, total: total))
        }
    }
}

/// Android keeps execution order separate from the visible task history.
/// Retrying a card replaces it in place, but appends its attempt to this FIFO.
struct PendingTransferQueue {
    private var order: [UUID] = []
    private var head = 0
    private var pending: Set<UUID> = []

    mutating func append(_ id: UUID) {
        if pending.insert(id).inserted { order.append(id) }
    }

    mutating func withdraw(_ id: UUID) { pending.remove(id) }

    mutating func takeFirst() -> UUID? {
        while head < order.count {
            let id = order[head]
            head += 1
            if pending.remove(id) != nil {
                if head >= 256 && head * 2 >= order.count {
                    order.removeFirst(head)
                    head = 0
                }
                return id
            }
        }
        order.removeAll(keepingCapacity: true)
        head = 0
        return nil
    }

    mutating func clear() { self = PendingTransferQueue() }
}

/// Actor-owned equivalent of Android PhotoGenerationQueue's admission and
/// ordering state. Entries are lightweight IDs, never one suspended Task per
/// waiting photo. Capacity includes preparing, pending and active work.
struct PhotoGenerationQueueState: Sendable {
    enum Admission { case accepted, duplicate, full, closed }
    private struct Entry: Sendable {
        let order: UInt64
        var ready: Bool
    }
    private let capacity: Int
    private var entries: [UUID: Entry] = [:]
    private var pending: [UUID] = []
    private var nextOrder: UInt64 = 0
    private(set) var active: UUID?
    private(set) var isClosed = false
    var count: Int { entries.count }

    init(capacity: Int = 4096) {
        precondition(capacity > 0)
        self.capacity = capacity
    }

    mutating func submit(_ id: UUID, ready: Bool = true) -> Admission {
        guard !isClosed else { return .closed }
        guard entries[id] == nil else { return .duplicate }
        guard entries.count < capacity else { return .full }
        entries[id] = Entry(order: nextOrder, ready: ready)
        nextOrder += 1
        pending.append(id)
        return .accepted
    }

    mutating func markReady(_ id: UUID) { entries[id]?.ready = true }

    mutating func takeReady(runWhilePreparing: (UUID) -> Bool = { _ in false }) -> UUID? {
        guard !isClosed, active == nil,
              let index = pending.firstIndex(where: { entries[$0]?.ready == true || runWhilePreparing($0) }) else { return nil }
        let id = pending.remove(at: index)
        active = id
        return id
    }

    mutating func finish(_ id: UUID) {
        entries[id] = nil
        pending.removeAll { $0 == id }
        if active == id { active = nil }
    }

    /// Recheck after async preparation/runtime gates without losing original
    /// admission order or a readiness update that arrived during execution.
    mutating func deferActive(_ id: UUID) {
        guard active == id, let entry = entries[id] else { return }
        active = nil
        guard !isClosed else { entries[id] = nil; return }
        let position = pending.firstIndex { (entries[$0]?.order ?? .max) > entry.order } ?? pending.endIndex
        pending.insert(id, at: position)
    }

    @discardableResult
    mutating func close() -> [UUID] {
        isClosed = true
        let abandoned = pending
        pending.removeAll()
        for id in abandoned { entries[id] = nil }
        return abandoned
    }
}

/// Android treats an already exported original as a completed, skipped task.
/// Keeping this check separate makes the rule deterministic and unit-testable.
func existingTransferDestination(for file: CameraFile, in directory: URL) -> URL? {
    TransferDirectoryIndex.scan(directory: directory).existingOriginal(for: file)
}

/// Android reuses an existing child directory regardless of its name's case.
func transferDestinationDirectory(root: URL, folderName: String?, createIfMissing: Bool = false) throws -> URL {
    guard let folderName, !folderName.isEmpty else { return root }
    let children = try FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: [.isDirectoryKey])
    for child in children where child.lastPathComponent.caseInsensitiveCompare(folderName) == .orderedSame {
        if (try? child.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) == true {
            return root.appendingPathComponent(child.lastPathComponent, isDirectory: true)
        }
    }
    let target = root.appendingPathComponent(folderName, isDirectory: true)
    if createIfMissing { try FileManager.default.createDirectory(at: target, withIntermediateDirectories: true) }
    return target
}

/// Serial transfer queue. Android permits repeated manual exports of one camera
/// handle; only the automatic-new-media path uses an identity de-duplication key.
/// The active file is never user-cancelled and pause takes effect at its boundary.
actor TransferQueue {
    typealias CropRenderer = @Sendable (LosslessCropTask, URL, URL, PhotoCaptureLocation?) async throws -> URL
    typealias MetadataParser = @Sendable (PhotoMetadataHeaderStore.Header) async throws -> PreparedPhotoMetadata
    typealias FrameRenderer = @Sendable (URL, PhotoEffectsSettings, URL, PhotoFrameMetadata?) async throws -> URL
    private struct FrameJob: Sendable {
        let id: UUID
        let source: URL
        let settings: PhotoEffectsSettings
        let directory: URL
        let access: DirectoryAccessLease
        var metadata: PhotoFrameMetadata?
        var preparedMetadata: PreparedPhotoMetadata? = nil
        var metadataReady = false
        var activeCropURL: URL? = nil
        let cropTask: LosslessCropTask?
        var cropSelection: JpegCropSelection? = nil
        var hasCrop: Bool { cropTask != nil || cropSelection != nil }
    }
    private(set) var items: [TransferQueueItem] = []
    private(set) var isTransferring = false
    private(set) var pauseAfterCurrent = false
    private var worker: Task<Void, Never>?
    private var previewDeleteReservation: Set<UInt32> = []
    private var startAfterPreviewDelete: URL?
    /// iOS has no Android-style foreground service. Wireless work may use one
    /// bounded background assertion to finish a short transition. USB opts out
    /// because ImageCaptureCore itself suspends device communication as soon as
    /// the app backgrounds; the assertion cannot override that platform rule.
    private var backgroundActivity: TransferBackgroundActivity<UIBackgroundTaskIdentifier>?
    private var backgroundTaskToken: UUID?
    private var pending = PendingTransferQueue()
    private var nextAttemptOrder: UInt64 = 0

    private func allocateAttemptOrder() -> UInt64 {
        nextAttemptOrder += 1
        return nextAttemptOrder
    }
    private var frameWorkers: [UUID: Task<Void, Never>] = [:]
    private var frameJobs: [UUID: FrameJob] = [:]
    private struct FrameDestination: Hashable {
        let root: URL
        let parent: URL

        init(root: URL, parent: URL) {
            self.root = root.standardizedFileURL
            self.parent = parent.standardizedFileURL
        }
    }
    /// Warm name-only proof for admission. Exact recipe/existence checks stay
    /// in the worker; unknown destinations never trigger transfer-side IO.
    private var knownFrameOutputNames: [FrameDestination: Set<String>] = [:]
    private var frameQueueState: PhotoGenerationQueueState
    private struct FrameAdmissionJob: Sendable {
        let frame: FrameJob
        let file: CameraFile
        let camera: (any TransferDownloading)?
        let header: PhotoMetadataHeaderStore.Header?
    }
    private var frameAdmissionJobs: [UUID: FrameAdmissionJob] = [:]
    private var pendingFrameAdmissions = PendingTransferQueue()
    private var frameAdmissionWorker: Task<Void, Never>?
    private struct FrameMetadataJob: Sendable {
        let frame: FrameJob
        let file: CameraFile
        let camera: (any TransferDownloading)?
        let expectedIdentity: PhotoMetadataCameraIdentity?
        let key: MetadataKey
    }
    private struct FrameParserJob: Sendable {
        let preparation: FrameMetadataJob
        let header: PhotoMetadataHeaderStore.Header
    }
    private var frameParserJobs: [UUID: FrameParserJob] = [:]
    private var pendingFrameParses = PendingTransferQueue()
    private var frameParserWorker: Task<Void, Never>?
    private let metadataHeaderStore: PhotoMetadataHeaderStore
    private let parseMetadata: MetadataParser
    private let metadataParser: PhotoMetadataParser
    private var metadataWaiters: [MetadataKey: [FrameJob]] = [:]
    private var frameMetadataJobs: [UUID: FrameMetadataJob] = [:]
    private var pendingFrameMetadata = PendingTransferQueue()
    private var frameMetadataWorker: Task<Void, Never>?
    private var pendingFramePlaces = PendingTransferQueue()
    private var framePlaceWorker: Task<Void, Never>?
    private var photoEffectsEnabled: Bool
    private let preparationCapacity: Int
    private var preparingFrameIDs: Set<UUID> = []
    private let generationNow: @Sendable () -> Int64
    private let renderCrop: CropRenderer
    private let renderFrame: FrameRenderer?
    private let placeResolver: PhotoFramePlaceResolver
    private let placeAllowed: @Sendable () async -> Bool
    private var session: (any TransferDownloading)?
    // Android's destination index is shared by downloads and published crops.
    // Keep the transfer worker's indexes on the actor while file IO suspends.
    private var downloadIndexRoot: URL?
    private var directorySelectionRevision: UInt64 = 0
    private var downloadIndexRevision: UInt64 = 0
    private var directoryIndexes: [URL: TransferDirectoryIndex] = [:]
    private var indexedDestinationDirectories: [String: URL] = [:]
    private var cropsDuringDirectoryScan: [URL: [IndexedTransferOriginal]]?
    /// Immutable publication locations survive changes to the current picker.
    /// Retain URLs, not an open scope; each retry acquires its own root lease.
    private struct SavedGenerationSource {
        let source: URL
        let parent: URL
        let root: URL
        var pendingMetadataIdentity: Task<PhotoMetadataCameraIdentity?, Never>?
    }
    private var savedGenerationSources: [UUID: SavedGenerationSource] = [:]
    private var publishedPhotoOutputs: Set<URL> = []
    private var stagedPhotoAssetIDs: [URL: String] = [:]
    private var albumRootReservations: [URL: String] = [:]
    private var albumRootPublicationRevision: UInt64 = 0
    private let occupiedAlbumRootNames: @Sendable () throws -> Set<String>
    private var uncountedAlbumDownloads: [URL: UUID] = [:]
    private let importPhotoFile: @Sendable (URL) async throws -> String?
    private let containsPublishedAsset: @Sendable (String) -> Bool
    private let stageAlbumOriginal: @Sendable (CameraFile, URL, IndexedTransferOriginal?) async throws -> PhotoLibraryOriginalLookup
    private let lookupAlbumEffect: @Sendable (PhotoEffectOutputMatch) async throws -> (exists: Bool, names: Set<String>)

    private var directoryAccess: DirectoryAccessLease?
    private var directory: URL? { directoryAccess?.url }
    private let accessOperations: DirectoryAccessOperations
    private let directoryPreparation: TransferDirectoryPreparation
    private var invalidatedDirectory: URL?
    private struct MetadataKey: Hashable, Sendable {
        enum Source: Hashable, Sendable {
            case file(URL)
            case photoAsset(String)
        }
        let source: Source
        let camera: String?
        let handle: UInt32
        let size: UInt64
        let name: String
        let captureDate: String?
    }
    private var frameMetadataCache = PhotoMetadataResultCache<MetadataKey>()
    private var continuations: [UUID: AsyncStream<TransferQueueSnapshot>.Continuation] = [:]
    private var progressContinuations: [UUID: AsyncStream<TransferActiveProgress?>.Continuation] = [:]
    private var activeProgress: TransferActiveProgress?
    private var lastValidTransferSpeed: Int64 = 0
    private var speedDisplaySampler = TransferSpeedDisplaySampler()
    private let transferSpeedNow: @Sendable () -> Int64
    nonisolated let originalStore: TransferOriginalStore
    private let verifyOriginal: @Sendable (IndexedTransferOriginal) throws -> IndexedTransferOriginal?
    private let premiumAccess: PremiumAccess
    private let freeUsage: FreeUsageStore
    init(defaults: UserDefaults = .standard, premiumAccess: PremiumAccess = .shared,
         freeUsage: FreeUsageStore = .shared,
         accessOperations: DirectoryAccessOperations = .system,
         directoryPreparation: TransferDirectoryPreparation = .shared,
         generationCapacity: Int = 4096,
         generationNow: @escaping @Sendable () -> Int64 = PhotoGenerationClock.now,
         transferSpeedNow: @escaping @Sendable () -> Int64 = PhotoGenerationClock.now,
         originalStore: TransferOriginalStore = TransferOriginalStore(),
         verifyOriginal: @escaping @Sendable (IndexedTransferOriginal) throws -> IndexedTransferOriginal? = readExistingTransferOriginal,
         metadataHeaderStore: PhotoMetadataHeaderStore = PhotoMetadataHeaderStore(),
         parseMetadata: MetadataParser? = nil,
         placeResolver: PhotoFramePlaceResolver = .shared,
         placeAllowed: @escaping @Sendable () async -> Bool = { await PhotoFramePlaceAvailability.shared.allowed },
         renderCrop: @escaping CropRenderer = { task, source, directory, location in
             try await LosslessCropProcessor.processAsync(task: task, sourceURL: source, directory: directory, locationFallback: location)
         },
         renderFrame: FrameRenderer? = nil,
         importPhotoFile: @escaping @Sendable (URL) async throws -> String? = {
             try await PhotoLibraryTransferImporter.importFile($0)
         },
         occupiedAlbumRootNames: @escaping @Sendable () throws -> Set<String> = {
             try PhotoLibraryTransferImporter.occupiedRootNames()
         },
         containsPublishedAsset: @escaping @Sendable (String) -> Bool = {
             PhotoLibraryTransferImporter.containsPublishedAsset($0)
         },
         stageAlbumOriginal: @escaping @Sendable (CameraFile, URL, IndexedTransferOriginal?) async throws -> PhotoLibraryOriginalLookup = {
             try await PhotoLibraryTransferImporter.stageExistingOriginal($0, in: $1, reusing: $2)
         },
         lookupAlbumEffect: @escaping @Sendable (PhotoEffectOutputMatch) async throws -> (exists: Bool, names: Set<String>) = {
             try await PhotoLibraryTransferImporter.lookupEffect($0)
         }) {
        self.importPhotoFile = importPhotoFile
        self.occupiedAlbumRootNames = occupiedAlbumRootNames
        self.containsPublishedAsset = containsPublishedAsset
        self.stageAlbumOriginal = stageAlbumOriginal
        self.lookupAlbumEffect = lookupAlbumEffect
        defaults.removeObject(forKey: "photo_library_transfer_records")
        self.photoEffectsEnabled = defaults.object(forKey: "photo_effects_enabled") as? Bool ?? true
        self.preparationCapacity = generationCapacity
        self.generationNow = generationNow
        self.transferSpeedNow = transferSpeedNow
        self.originalStore = originalStore
        self.verifyOriginal = verifyOriginal
        self.metadataHeaderStore = metadataHeaderStore
        let metadataParser = PhotoMetadataParser()
        self.metadataParser = metadataParser
        self.parseMetadata = parseMetadata ?? { try await metadataParser.parse($0) }
        self.frameQueueState = PhotoGenerationQueueState(capacity: generationCapacity)
        self.accessOperations = accessOperations
        self.directoryPreparation = directoryPreparation
        self.renderCrop = renderCrop
        self.renderFrame = renderFrame
        self.placeResolver = placeResolver
        self.placeAllowed = placeAllowed
        self.premiumAccess = premiumAccess
        self.freeUsage = freeUsage
        // Android TransferState.tasks is in-memory only. Discard the earlier
        // iOS-only snapshot once; settings and on-disk partials have their own
        // existing stores and are unaffected by this queue lifecycle.
        defaults.removeObject(forKey: "transferQueue.items.v1")
    }

    deinit {
        metadataHeaderStore.close()
        frameParserWorker?.cancel()
        frameQueueState.close()
        frameAdmissionWorker?.cancel()
        frameMetadataWorker?.cancel()
        worker?.cancel()
        framePlaceWorker?.cancel()
        frameWorkers.values.forEach { $0.cancel() }
    }

    var pendingMetadataPreparationCount: Int { preparingFrameIDs.count }

    /// Runtime gate: queued recipe and watermark snapshots remain unchanged.
    func setPhotoEffectsEnabled(_ enabled: Bool) {
        guard !Task.isCancelled else { return }
        photoEffectsEnabled = enabled
        startWaitingFrames()
    }

    func snapshots() -> AsyncStream<TransferQueueSnapshot> {
        // Like Android StateFlow, this is current state, not an event log.
        AsyncStream(bufferingPolicy: .bufferingNewest(1)) { continuation in
            let id = UUID()
            continuations[id] = continuation
            continuation.yield(snapshot())
            continuation.onTermination = { [weak self] _ in
                Task { await self?.removeObserver(id) }
            }
        }
    }

    private func removeObserver(_ id: UUID) { continuations[id] = nil }

    func progressSnapshots() -> AsyncStream<TransferActiveProgress?> {
        // StateFlow on Android is conflated: a slow UI collector receives the
        // latest progress, not an unbounded history of obsolete samples.
        AsyncStream(bufferingPolicy: .bufferingNewest(1)) { continuation in
            let id = UUID()
            progressContinuations[id] = continuation
            continuation.yield(activeProgress)
            continuation.onTermination = { [weak self] _ in
                Task { await self?.removeProgressObserver(id) }
            }
        }
    }

    func withPreviewDeleteReservation(handles: Set<UInt32>, targetCount: Int,
                                      trace: PreviewPhotoDeleteDiagnostics.Attempt? = nil,
                                      _ operation: @Sendable () async -> [PreviewPhotoDeleteResult]) async -> [PreviewPhotoDeleteResult] {
        let busy = Array(repeating: PreviewPhotoDeleteResult.busy, count: targetCount)
        guard !handles.isEmpty else {
            trace?.record("blocked: empty delete handles")
            return busy
        }
        guard previewDeleteReservation.isEmpty else {
            trace?.record("blocked: another preview delete is active")
            return busy
        }
        guard worker == nil else {
            trace?.record("blocked: transfer worker active")
            return busy
        }
        let current = TransferQueueSnapshot(items: items, isTransferring: isTransferring,
                                            pauseAfterCurrent: pauseAfterCurrent)
        guard !current.blocksPreviewDeletion(handles: handles) else {
            trace?.record("blocked: transfer queue blocks target")
            return busy
        }
        previewDeleteReservation = handles
        defer {
            previewDeleteReservation = []
            let requestedDirectory = startAfterPreviewDelete
            startAfterPreviewDelete = nil
            if let requestedDirectory, directory == requestedDirectory,
               items.contains(where: { $0.status == .waiting }) {
                startWorkerIfAllowed()
            }
        }
        return await operation()
    }

    private func removeProgressObserver(_ id: UUID) { progressContinuations[id] = nil }

    @discardableResult
    func enqueue(_ file: CameraFile, storageMode: TransferStorageMode,
                 effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil,
                 id: UUID = UUID()) -> UUID? {
        guard !previewDeleteReservation.contains(file.id) else { return nil }
        let effects = queuedEffects(effects, enabled: photoEffectsEnabled)
        let item = TransferQueueItem(
            attemptOrder: allocateAttemptOrder(),
            id: id, file: file,
            destinationFolderName: transferStorageFolderName(file: file, mode: storageMode),
            effects: Self.effectsForFile(effects, file: file)
        )
        items.append(item); pending.append(item.id); publish(); return item.id
    }

    @discardableResult
    func enqueue(_ file: CameraFile, organizeByDate: Bool = false,
                 effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil,
                 id: UUID = UUID()) -> UUID? {
        enqueue(file, storageMode: organizeByDate ? .byDay : .unified, effects: effects, photoEffectsEnabled: photoEffectsEnabled, id: id)
    }

    @discardableResult
    func enqueueCrop(_ file: CameraFile, selection: JpegCropSelection,
                     storageMode: TransferStorageMode, effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil,
                     id: UUID = UUID()) -> UUID? {
        guard !Task.isCancelled, !previewDeleteReservation.contains(file.id), Self.isJpegPhotoName(file.fileName) else { return nil }
        let effects = queuedEffects(effects, enabled: photoEffectsEnabled)
        let item = TransferQueueItem(attemptOrder: allocateAttemptOrder(), id: id, file: file,
            destinationFolderName: transferStorageFolderName(file: file, mode: storageMode),
            effects: Self.effectsForFile(effects, file: file),
            cropSelection: selection)
        items.append(item); pending.append(item.id); publish(); return item.id
    }

    @discardableResult
    func enqueueCrop(_ file: CameraFile, task: LosslessCropTask,
                     storageMode: TransferStorageMode,
                     effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil) -> UUID? {
        guard !Task.isCancelled, !previewDeleteReservation.contains(file.id), Self.isJpegPhotoName(file.fileName) else { return nil }
        let effects = queuedEffects(effects, enabled: photoEffectsEnabled)
        let item = TransferQueueItem(attemptOrder: allocateAttemptOrder(), id: UUID(), file: file,
                                     destinationFolderName: transferStorageFolderName(file: file, mode: storageMode),
                                     effects: Self.effectsForFile(effects, file: file),
                                     cropTask: task)
        items.append(item); pending.append(item.id); publish(); return item.id
    }

    @discardableResult
    func enqueueCrop(_ file: CameraFile, task: LosslessCropTask,
                     organizeByDate: Bool = false, effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil) -> UUID? {
        enqueueCrop(file, task: task, storageMode: organizeByDate ? .byDay : .unified, effects: effects, photoEffectsEnabled: photoEffectsEnabled)
    }

    @discardableResult
    func enqueue(_ files: [CameraFile], storageMode: TransferStorageMode,
                 effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil,
                 ids: [UUID]? = nil) -> [UUID] {
        // Snapshot the editor once; Android resolves the watermark entitlement
        // against the requested preference when generation actually runs.
        let effects = queuedEffects(effects, enabled: photoEffectsEnabled)
        var seen: Set<UInt32> = []
        let queuedAt = Date()
        let additions = files.enumerated().compactMap { index, file -> TransferQueueItem? in
            guard !previewDeleteReservation.contains(file.id), seen.insert(file.id).inserted else { return nil }
            let itemID = (ids != nil && index < ids!.count) ? ids![index] : UUID()
            return TransferQueueItem(attemptOrder: allocateAttemptOrder(), id: itemID, file: file,
                                     destinationFolderName: transferStorageFolderName(
                                        file: file, mode: storageMode, fallback: queuedAt
                                     ),
                                     effects: Self.effectsForFile(effects, file: file))
        }
        guard !additions.isEmpty else { return [] }
        items.append(contentsOf: additions)
        additions.forEach { pending.append($0.id) }
        publish()
        return additions.map(\.id)
    }

    @discardableResult
    func enqueue(_ files: [CameraFile], organizeByDate: Bool = false,
                 effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil) -> [UUID] {
        enqueue(files, storageMode: organizeByDate ? .byDay : .unified, effects: effects, photoEffectsEnabled: photoEffectsEnabled)
    }

    @discardableResult
    func enqueueAutomatic(_ file: CameraFile, mode: AutoTransferMode = .all,
                          storageMode: TransferStorageMode,
                          effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil) -> UUID? {
        enqueueAutomatic([file], mode: mode, storageMode: storageMode, effects: effects, photoEffectsEnabled: photoEffectsEnabled).first
    }

    @discardableResult
    func enqueueAutomatic(_ file: CameraFile, mode: AutoTransferMode = .all, organizeByDate: Bool = false,
                          effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil) -> UUID? {
        enqueueAutomatic(file, mode: mode, storageMode: organizeByDate ? .byDay : .unified, effects: effects, photoEffectsEnabled: photoEffectsEnabled)
    }

    @discardableResult
    func enqueueAutomatic(_ files: [CameraFile], mode: AutoTransferMode = .all,
                          storageMode: TransferStorageMode,
                          effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil) -> [UUID] {
        // Android addNewMediaToQueue excludes cropRecipe tasks: a derived
        // crop must not suppress a later automatic transfer of the original.
        var identities = Set(items.lazy.filter { !$0.hasCrop }
            .map { self.automaticIdentity(for: $0.file) })
        let candidates = files.filter {
            !previewDeleteReservation.contains($0.id) &&
                mode.accepts($0.fileName) &&
                identities.insert(automaticIdentity(for: $0)).inserted
        }
        return enqueue(candidates, storageMode: storageMode, effects: effects, photoEffectsEnabled: photoEffectsEnabled)
    }

    @discardableResult
    func enqueueAutomatic(_ files: [CameraFile], mode: AutoTransferMode = .all, organizeByDate: Bool = false,
                          effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil) -> [UUID] {
        enqueueAutomatic(files, mode: mode, storageMode: organizeByDate ? .byDay : .unified, effects: effects, photoEffectsEnabled: photoEffectsEnabled)
    }

    /// Android createQueueTasks: capture the master switch with the user's
    /// enqueue command. The worker resolves the captured watermark preference
    /// against the entitlement in force when it checks the destination.
    private func queuedEffects(_ settings: PhotoEffectsSettings?, enabled: Bool?) -> PhotoEffectsSettings? {
        guard enabled ?? photoEffectsEnabled else { return nil }
        return settings
    }

    private func setDirectory(_ url: URL?, resetDirectoryIndex: Bool = false) {
        originalStore.select(url)
        let changed = directory != url
        guard changed || resetDirectoryIndex else { return }
        directorySelectionRevision &+= 1
        if worker == nil { clearDownloadIndexes() }
        knownFrameOutputNames.removeAll()
        if changed { directoryAccess = url.map { DirectoryAccessLease(url: $0, operations: accessOperations) } }
    }

    private func clearDownloadIndexes() {
        downloadIndexRoot = nil
        directoryIndexes.removeAll()
        indexedDestinationDirectories.removeAll()
    }

    func start(session: (any TransferDownloading)?, directory: URL) {
        self.session = session; setDirectory(directory)
        invalidatedDirectory = nil
        startWorkerIfAllowed()
    }

    private func startWorkerIfAllowed() {
        guard worker == nil, !pauseAfterCurrent else { return }
        guard previewDeleteReservation.isEmpty else {
            startAfterPreviewDelete = directory
            return
        }
        // Publish before scheduling, as Android's lazy worker does. An enqueue
        // must not flash a paused state while its worker waits to run.
        isTransferring = true
        publish()
        worker = Task { [weak self] in await self?.run() }
    }

    private func beginBackgroundTransferActivity() async {
        guard backgroundTaskToken == nil else { return }
        let token = UUID()
        backgroundTaskToken = token
        let expiringWorker = worker
        let activity = await MainActor.run { [weak self] in
            TransferBackgroundActivity<UIBackgroundTaskIdentifier>(begin: { expiration in
                let id = UIApplication.shared.beginBackgroundTask(withName: "ZTransfer transfer", expirationHandler: expiration)
                return id == .invalid ? nil : id
            }, end: { UIApplication.shared.endBackgroundTask($0) }, onExpiration: {
                // Cancel the captured owner immediately, not whatever worker
                // happens to be current when a later actor callback executes.
                expiringWorker?.cancel()
                Task { await self?.backgroundTransferExpired(token: token) }
            })
        }
        // Expiration may have been delivered before MainActor.run returned.
        // Never install that expired assertion on a newer worker generation.
        guard backgroundTaskToken == token else { await activity.finish(); return }
        backgroundActivity = activity
    }

    private func endBackgroundTransferActivity() {
        let activity = backgroundActivity
        backgroundActivity = nil
        backgroundTaskToken = nil
        Task { @MainActor in activity?.finish() }
    }

    private func backgroundTransferExpired(token: UUID) {
        guard backgroundTaskToken == token else { return }
        backgroundTaskToken = nil
        backgroundActivity = nil
        // The assertion owner has already been cancelled synchronously.
        // Cancellation preserves the current .nkpart_ file. The worker's
        // normal cancellation path returns the item to WAITING so a later
        // foreground reconnect can resume it from the next chunk boundary.
    }

    /// Explicitly starting the pending queue is the Android
    /// `startPendingTransfers` path: it clears a previously requested
    /// boundary pause before creating the worker. Automatic enqueue uses
    /// `start` directly so a deferred queue remains deferred.
    func startPendingTransfers(session: (any TransferDownloading)?, directory: URL) {
        guard worker == nil, items.contains(where: { $0.status == .waiting }) else { return }
        pauseAfterCurrent = false
        start(session: session, directory: directory)
    }

    /// Refreshes the transport used by later retries without changing the
    /// deferred-start decision or interrupting an active transfer.
    func attach(session: (any TransferDownloading)?, directory: URL?, resetDirectoryIndex: Bool = false) {
        self.session = session
        // A nil bookmark is meaningful: Android clears the destination after
        // an invalid directory and must not let a reconnect resurrect the
        // stale URL for an automatically started task.
        setDirectory(directory, resetDirectoryIndex: resetDirectoryIndex)
        if directory != nil, invalidatedDirectory != nil {
            invalidatedDirectory = nil
            publish()
        }
    }

    /// Clears the live camera reference when the root connection disappears.
    /// The queue remains in memory and its active transfer is allowed to
    /// unwind; the next task then observes the same nil-provider state as
    /// Android and is marked camera-not-connected instead of using a stale
    /// session object.
    func detach() {
        session = nil
    }

    /// A delayed loss callback from a previous CameraSession must not clear
    /// the provider installed by a faster reconnect.
    func detach(ifCurrentSessionIs failedSession: CameraSession) {
        guard let current = session as? CameraSession, current === failedSession else { return }
        session = nil
    }

    /// Android only records this request while a transfer worker is active.
    /// An idle queue must remain startable; setting the flag before the first
    /// task would incorrectly suppress the next explicit start.
    func pauseAfterCurrentFile() {
        guard isTransferring else { return }
        pauseAfterCurrent = true
        publish()
    }
    func resume() {
        guard let directory else { return }
        startPendingTransfers(session: session, directory: directory)
    }

    /// Withdraw one waiting task from the queue. Android has no user action
    /// that cancels an active file transfer, so transferring tasks are left
    /// untouched here and finish normally.
    func withdraw(id: UUID) {
        guard let index = items.firstIndex(where: { $0.id == id }), items[index].status == .waiting,
              !items[index].isGeneratingFrame else { return }
        pending.withdraw(id)
        items[index].status = .cancelled
        items[index].bytesPerSecond = 0
        publish()
    }

    /// Single-card equivalent of beginClearQueue, atomically protecting a
    /// download/generation claimed between the gesture and its actor callback.
    func beginRemoval(id: UUID) -> Set<UUID> {
        guard let item = items.first(where: { $0.id == id }),
              item.status != .transferring, !item.isGeneratingFrame else { return [] }
        withdraw(id: id)
        return [id]
    }

    /// Android's clear flow first withdraws every waiting item so the worker
    /// cannot claim another file during the removal animation.  The active item
    /// is intentionally left untouched.
    func withdrawPending() {
        var changed = false
        for index in items.indices where items[index].status == .waiting && !items[index].isGeneratingFrame {
            pending.withdraw(items[index].id)
            items[index].status = .cancelled
            items[index].bytesPerSecond = 0
            changed = true
        }
        if changed { publish() }
    }

    /// Android beginClearQueue: capture and withdraw atomically in the queue
    /// actor. The returned IDs are the entire scope of this UI operation.
    func beginClearQueue() -> Set<UUID> {
        let targets = clearQueueTargetIDs(items)
        for index in items.indices where targets.contains(items[index].id) && items[index].status == .waiting {
            pending.withdraw(items[index].id)
            items[index].status = .cancelled
            items[index].bytesPerSecond = 0
        }
        if !targets.isEmpty { publish() }
        return targets
    }

    func finishClearQueue(targetIDs: Set<UUID>) {
        remove(ids: targetIDs)
    }

    /// Return only targets still protected by live work. An already removed
    /// ID must not be mistaken for a rejected removal and visually restored.
    func removeAndReturnRetained(ids: Set<UUID>) -> Set<UUID> {
        remove(ids: ids)
        return Set(items.lazy.filter { ids.contains($0.id) }.map(\.id))
    }

    /// Replace the visible card with a fresh attempt. Published originals retry
    /// directly through generation; download failures return to the download queue.
    @discardableResult
    func retry(id: UUID) async -> UUID? {
        await retryAttempts { $0.id == id }.first
    }

    /// Android applies all replacements together, then dispatches downloads
    /// and generation-only retries without releasing a paused download queue.
    private func retryAttempts(where includes: (TransferQueueItem) -> Bool) async -> [UUID] {
        var replacementIDs: [UUID] = []
        var generationAttempts: [(item: TransferQueueItem, source: SavedGenerationSource)] = []
        var hasDownloads = false
        for index in items.indices where includes(items[index]) && items[index].canRetry && !previewDeleteReservation.contains(items[index].file.id) {
            let old = items[index]
            if old.frameError != nil, let saved = savedGenerationSources.removeValue(forKey: old.id) {
                var replacement = old
                replacement.id = UUID()
                replacement.attemptOrder = allocateAttemptOrder()
                replacement.status = .completed
                replacement.error = nil
                replacement.skipped = false
                replacement.cropEffectsSkipped = false
                // A retry can supplement only from the previously verified body.
                replacement.metadataSourceBound = true
                replacement.queueFrameGeneration(pendingCheck: true)
                items[index] = replacement
                savedGenerationSources[replacement.id] = saved
                generationAttempts.append((replacement, saved))
            } else {
                guard directory != nil else { continue }
                let replacement = TransferQueueItem(
                    attemptOrder: allocateAttemptOrder(), id: UUID(), file: old.file,
                    outputURL: old.outputURL, destinationFolderName: old.destinationFolderName,
                    effects: old.effects,
                    metadataSourceBound: old.metadataSourceBound,
                    metadataCameraIdentity: old.metadataCameraIdentity,
                    sourceMetadataSnapshot: old.sourceMetadataSnapshot,
                    sourceMetadataPrepared: old.sourceMetadataPrepared,
                    cropTask: old.cropTask, cropSelection: old.cropSelection, cropURL: old.cropURL
                )
                items[index] = replacement
                savedGenerationSources[old.id] = nil
                pending.append(replacement.id)
                hasDownloads = true
            }
            replacementIDs.append(items[index].id)
        }
        guard !replacementIDs.isEmpty else { return [] }
        publish()
        if hasDownloads { startWorkerIfAllowed() }
        for (item, saved) in generationAttempts {
            let access = DirectoryAccessLease(url: saved.root, operations: accessOperations)
            await startFrameGeneration(for: item.id, source: saved.source, file: item.file,
                settings: item.effects ?? PhotoEffectsSettings(), in: saved.parent, access: access)
            // A disabled or closed queue can finish without a generation worker.
            cleanupAlbumStaging(itemID: item.id, directory: saved.root)
        }
        return replacementIDs
    }

    /// Removes only terminal cards. Active downloads are deliberately left alone,
    /// matching Android's clear action which never interrupts the current file.
    @discardableResult
    func remove(id: UUID) -> Bool {
        remove(ids: [id]).contains(id)
    }

    /// The same terminal-only check as Android removeTask, batched for cards
    /// whose 280ms exits finish together. New/retried/active work is untouched.
    @discardableResult
    func remove(ids: Set<UUID>) -> Set<UUID> {
        guard !ids.isEmpty else { return [] }
        var removed: Set<UUID> = []
        items.removeAll { item in
            guard ids.contains(item.id), !item.isGeneratingFrame,
                  item.status == .completed || item.status == .failed || item.status == .cancelled else { return false }
            removed.insert(item.id)
            return true
        }
        guard !removed.isEmpty else { return [] }
        for id in removed { savedGenerationSources[id] = nil }
        publish()
        return removed
    }

    func clearFinished() {
        removeCleared()
    }

    /// Immediate history cleanup for callers without an animated clear flow.
    /// UI cleanup must use finishClearQueue with its captured target IDs.
    func removeCleared() {
        let before = items.count
        items.removeAll { !$0.isGeneratingFrame &&
            ($0.status == .completed || $0.status == .failed || $0.status == .cancelled) }
        if items.count != before {
            let retainedIDs = Set(items.map(\.id))
            savedGenerationSources = savedGenerationSources.filter { retainedIDs.contains($0.key) }
            publish()
        }
    }

    func retryFailed(excluding excludedIDs: Set<UUID> = []) async {
        _ = await retryAttempts { !excludedIDs.contains($0.id) }
    }

    private func processCrop(itemID: UUID, task: LosslessCropTask, sourceURL: URL, directory: URL,
                             root: URL, metadata: PhotoFrameMetadata?) async throws -> URL {
        let location = PhotoCaptureLocation(latitude: metadata?.latitude, longitude: metadata?.longitude, altitude: metadata?.altitude)
        let staged = try await renderCrop(task, sourceURL, directory, location)
        let output: URL
        if PhotoLibraryTransferStaging.isStaging(root) {
            do {
                let preferredName = LosslessCropProcessor.outputURL(for: sourceURL, in: directory).lastPathComponent
                guard let reserved = try await reserveAlbumOutputName(staged, preferredName: preferredName) else {
                    throw CancellationError()
                }
                output = reserved
                try await publishAlbumDerivative(output, directory: root)
            } catch {
                try? FileManager.default.removeItem(at: staged)
                throw error
            }
        } else {
            output = staged
            if downloadIndexRoot == root.standardizedFileURL,
               (directoryIndexes[directory] != nil || cropsDuringDirectoryScan != nil),
               let size = try? TransferFileOperations.system.size(output) {
                let published = IndexedTransferOriginal(url: output, size: size)
                directoryIndexes[directory]?.addOriginal(published)
                cropsDuringDirectoryScan?[directory, default: []].append(published)
            }
        }
        // Match Android's NonCancellable publication + savedCropOutput update.
        // Record before observing cancellation so a foreground retry reuses it.
        if let index = items.firstIndex(where: { $0.id == itemID }) {
            items[index].cropURL = output
        }
        try Task.checkCancellation()
        return output
    }

    private func run() async {
        let retainedAccess = directoryAccess
        let selectionRevision = directorySelectionRevision
        let savesToAlbum = retainedAccess.map { PhotoLibraryTransferStaging.isStaging($0.url) } ?? false
        let holdsBackgroundActivity = session?.allowsBackgroundTransferContinuation ?? true
        if holdsBackgroundActivity { await beginBackgroundTransferActivity() }
        var stoppedAfterCurrent = false
        defer {
            if holdsBackgroundActivity { endBackgroundTransferActivity() }
            // Android keeps the folder index across transfers in this selection.
            // PhotoKit membership is queried separately from private staging.
            if Task.isCancelled || savesToAlbum || selectionRevision != directorySelectionRevision {
                clearDownloadIndexes()
            }
            activeProgress = nil
            lastValidTransferSpeed = 0
            publishProgress()
            isTransferring = false
            worker = nil
            pauseAfterCurrent = stoppedAfterCurrent
            publish()
        }
        guard let retainedAccess else { invalidateDirectory(); return }
        let directory = retainedAccess.url
        let root = directory.standardizedFileURL
        if downloadIndexRoot != root || downloadIndexRevision != selectionRevision {
            clearDownloadIndexes()
            downloadIndexRoot = root
            downloadIndexRevision = selectionRevision
        }
        defer { withExtendedLifetime(retainedAccess) {} }
        do { try await directoryPreparation.waitUntilReady(directory) }
        catch { return } // No task has been claimed; cancellation keeps it waiting.
        let directoryValid = await Task.detached(priority: .utility) {
            let resolved = directory.resolvingSymlinksInPath()
            let attributes = try? FileManager.default.attributesOfItem(atPath: resolved.path)
            return attributes?[.type] as? FileAttributeType == .typeDirectory
        }.value
        guard !Task.isCancelled else { return }
        guard directoryValid else { invalidateDirectory(directory); return }
        do {
            if directoryIndexes[directory] == nil {
                _ = try await indexTransferDirectory(root: directory, folder: nil, resolved: directory)
            }
        } catch is CancellationError {
            return
        } catch {
            failDirectoryIndex(directory, message: transferErrorMessage(error))
            return
        }

        // SAF indexing is off the UI/scheduler thread on Android. Each await
        // below is also a withdrawal point; identify tasks by ID after it.
        var taskToRecheck: UUID?
        while !Task.isCancelled {
            if pauseAfterCurrent && taskToRecheck == nil { stoppedAfterCurrent = true; break }
            guard let itemID = taskToRecheck ?? pending.takeFirst() else { break }
            taskToRecheck = nil
            guard let task = items.first(where: { $0.id == itemID && $0.status == .waiting }) else { continue }
            let hasEffects = task.effects?.hasEffect == true && Self.supportsRenderedOutput(task.file.fileExtension)
            // Android getOrCreateTransferDirectory checks before lookup or
            // creation. Recheck queued/retried recipes, not only new input.
            if let folder = task.destinationFolderName, !isValidTransferFolderName(folder) {
                failDirectoryIndex(directory, message: "Invalid transfer folder name: \(folder)")
                return
            }
            let folder = savesToAlbum ? nil : task.destinationFolderName
            var resolvedDirectory: URL?
            do {
                let cachedDirectory = folder.flatMap { indexedDestinationDirectories[$0] } ?? (folder == nil ? directory : nil)
                let destinationDirectory: URL
                if let cachedDirectory, directoryIndexes[cachedDirectory] != nil {
                    destinationDirectory = cachedDirectory
                } else {
                    do {
                        destinationDirectory = try await indexTransferDirectory(root: directory, folder: folder,
                                                                                 resolved: cachedDirectory)
                    } catch is CancellationError {
                        throw CancellationError()
                    } catch {
                        failDirectoryIndex(directory, message: transferErrorMessage(error))
                        return
                    }
                    if let folder { indexedDestinationDirectories[folder] = destinationDirectory }
                }
                resolvedDirectory = destinationDirectory
                guard isWaiting(itemID) else { continue }
                try Task.checkCancellation()
                var original: IndexedTransferOriginal?
                if savesToAlbum {
                    do {
                        original = try await findAlbumOriginal(for: task, in: destinationDirectory,
                            candidate: directoryIndexes[destinationDirectory]?.candidate(for: task.file))
                    } catch is CancellationError {
                        throw CancellationError()
                    } catch {
                        guard isWaiting(itemID) else { continue }
                        fail(itemID, message: AppLocalized.resource("error_open_file"))
                        continue
                    }
                    guard isWaiting(itemID) else { continue }
                } else {
                    do {
                        original = try await findVerifiedOriginal(for: task.file, in: destinationDirectory,
                                                                  root: directory, folder: task.destinationFolderName)
                    } catch is CancellationError {
                        throw CancellationError()
                    } catch {
                        // Android keeps the candidate on a verification error.
                        guard isWaiting(itemID) else { continue }
                        fail(itemID, message: AppLocalized.resource("error_open_file"))
                        continue
                    }
                    guard isWaiting(itemID) else { continue }
                }
                if var original {
                    guard let destination = try await publishAlbumOriginal(original.url, task: task, directory: directory),
                          isWaiting(itemID) else { continue }
                    if original.url != destination {
                        original = IndexedTransferOriginal(url: destination, size: original.size)
                    }
                    guard let index = items.firstIndex(where: { $0.id == itemID }) else { continue }
                    if savesToAlbum { directoryIndexes[destinationDirectory]?.addOriginal(original) }
                    items[index].status = .completed
                    items[index].progress = 1
                    items[index].bytesPerSecond = 0
                    items[index].downloadMBps = 0
                    items[index].elapsedMs = nil
                    items[index].downloadedBytes = original.size ?? 0
                    items[index].outputURL = destination
                    recordTransferredOriginal(original, task: task, root: directory, savesToAlbum: savesToAlbum)
                    items[index].skipped = !task.hasCrop && !(photoEffectsEnabled && hasEffects)
                    if task.hasCrop || hasEffects {
                        await startFrameGeneration(for: itemID, source: destination, file: task.file,
                            settings: task.effects ?? PhotoEffectsSettings(), in: destinationDirectory,
                            access: retainedAccess)
                    }
                    cleanupAlbumStaging(itemID: itemID, directory: directory)
                    publish()
                    continue
                }

                // LicenseManager / TransferViewModel: check only at the file
                // boundary, after an existing original; never interrupt a download.
                if !premiumAccess.isPro {
                    if freeUsage.snapshot().transfersLeft == 0 {
                        fail(itemID, message: AppLocalized.resource("transfer_limit_reached"))
                        continue
                    }
                    if task.file.size > FreeUsageStore.maximumFileBytes {
                        fail(itemID, message: AppLocalized.formattedResource("transfer_size_limit", ["%1$d": "400"]))
                        continue
                    }
                }
                // No TRANSFERING state for a local hit or disconnected task.
                // Resolve the current session only after local-file preflight.
                guard let session else {
                    fail(itemID, message: AppLocalized.resource("camera_not_connected"))
                    continue
                }
                // Android gates complete video recovery on quota, size and
                // the current camera. Recovery itself consumes no quota.
                // DL_RESUME_COMPLETE: a complete,
                // identity-matching .nkpart_ means the previous download
                // finished before its final rename. Finalize it while the
                // card is still WAITING, then run the same local-original
                // effect check without touching the camera session.
                if let partial = directoryIndexes[destinationDirectory]?.completePartial(for: task.file) {
                    do {
                        let staged = try finalizeTransferTemporary(
                            temporary: partial, directory: destinationDirectory, fileName: task.file.fileName, allowCopy: false
                        )
                        directoryIndexes[destinationDirectory]?.removePartial(partial)
                        if !savesToAlbum {
                            directoryIndexes[destinationDirectory]?.addOriginal(staged, size: task.file.size)
                            originalStore.record(IndexedTransferOriginal(url: staged, size: task.file.size),
                                                 root: directory, folder: task.destinationFolderName, fileID: task.file.id)
                            // Android re-enters original verification ahead of
                            // the next task, including when pause was requested.
                            taskToRecheck = itemID
                            continue
                        }
                        guard let output = try await publishAlbumOriginal(staged, task: task, directory: directory),
                              isWaiting(itemID) else { continue }
                        guard let index = items.firstIndex(where: { $0.id == itemID }) else { continue }
                        directoryIndexes[destinationDirectory]?.addOriginal(output, size: task.file.size)
                        items[index].status = .completed
                        items[index].progress = 1
                        items[index].bytesPerSecond = 0
                        items[index].downloadMBps = 0
                        items[index].elapsedMs = nil
                        items[index].skipped = !task.hasCrop && !(photoEffectsEnabled && hasEffects)
                        items[index].downloadedBytes = task.file.size
                        items[index].outputURL = output
                        originalStore.recordAlbumOriginal(.init(url: output, size: task.file.size),
                                                          root: directory, fileID: task.file.id)
                        if task.hasCrop || hasEffects {
                            await startFrameGeneration(for: itemID, source: output, file: task.file,
                                settings: task.effects ?? PhotoEffectsSettings(), in: destinationDirectory,
                                access: retainedAccess)
                        }
                        cleanupAlbumStaging(itemID: itemID, directory: directory)
                        publish()
                        continue
                    } catch is CancellationError {
                        throw CancellationError()
                    } catch {
                        // Android deletes a part that could not be renamed and
                        // falls through to a fresh download in the same slot.
                        try? FileManager.default.removeItem(at: partial)
                        directoryIndexes[destinationDirectory]?.removePartial(partial)
                    }
                }
                guard let index = items.firstIndex(where: { $0.id == itemID && $0.status == .waiting }) else { continue }
                items[index].status = .transferring
                items[index].downloadedBytes = 0
                items[index].error = nil
                items[index].elapsedMs = nil
                speedDisplaySampler = .init()
                activeProgress = TransferActiveProgress(taskID: itemID, fraction: 0, bytesPerSecond: 0,
                                                        retainedBytesPerSecond: lastValidTransferSpeed)
                publishProgress()
                publish()
                let result = try await session.downloadResult(file: task.file, to: destinationDirectory,
                                                              captureHeader: Self.needsCameraMetadata(task.effects, file: task.file)) { [weak self] progress in
                    Task { await self?.updateProgress(id: itemID, progress: progress) }
                }
                if let part = directoryIndexes[destinationDirectory]?.partialURL(for: task.file) {
                    directoryIndexes[destinationDirectory]?.removePartial(part)
                }
                if savesToAlbum { uncountedAlbumDownloads[result.url] = itemID }
                guard let output = try await publishAlbumOriginal(result.url, task: task, directory: directory) else {
                    continue
                }
                directoryIndexes[destinationDirectory]?.addOriginal(output, size: result.bytes)
                // The original is committed. Derived rendering failure must
                // not undo this count or count its offline retry a second time.
                if !savesToAlbum { freeUsage.recordTransfer(id: itemID, isPro: premiumAccess.isPro) }
                if let index = items.firstIndex(where: { $0.id == itemID }) {
                    let elapsed = Self.milliseconds(since: result.startedAt)
                    let completedSpeed = endToEndBytesPerSecond(transferredBytes: result.transferredBytes,
                                                                 elapsedMs: elapsed)
                    // Android also publishes the completed measurement when a
                    // fast file finishes before its first periodic sample.
                    lastValidTransferSpeed = retainLastValidTransferSpeed(previous: lastValidTransferSpeed,
                                                                          sample: completedSpeed)
                    if let progress = activeProgress, progress.taskID == itemID {
                        activeProgress = TransferActiveProgress(taskID: itemID, fraction: 1,
                                                                bytesPerSecond: completedSpeed,
                                                                retainedBytesPerSecond: retainLastValidTransferSpeed(
                                                                    previous: progress.retainedBytesPerSecond,
                                                                    sample: completedSpeed
                                                                ), downloadedBytes: result.bytes)
                        publishProgress()
                    }
                    items[index].status = .completed
                    items[index].progress = 1
                    items[index].bytesPerSecond = 0
                    items[index].downloadMBps = Double(Float(completedSpeed) / (1024 * 1024))
                    items[index].elapsedMs = elapsed
                    items[index].downloadedBytes = result.bytes
                    items[index].outputURL = output
                    if let source = result.metadataSource, !items[index].metadataSourceBound {
                        items[index].metadataSourceBound = true
                        items[index].metadataCameraIdentity = source
                    }
                    recordTransferredOriginal(.init(url: output, size: result.bytes), task: task,
                                              root: directory, savesToAlbum: savesToAlbum)
                    if task.hasCrop || hasEffects {
                        await startFrameGeneration(
                            for: itemID, source: output, file: task.file, settings: task.effects ?? PhotoEffectsSettings(), in: destinationDirectory, access: retainedAccess,
                            capturedHeader: result.headerPrefix,
                            sourceCamera: session
                        )
                    }
                    cleanupAlbumStaging(itemID: itemID, directory: directory)
                    publish()
                }
            } catch is CancellationError {
                if let index = items.firstIndex(where: { $0.id == itemID }),
                   items[index].status == .waiting || items[index].status == .transferring {
                    items[index].status = .waiting
                    items[index].progress = 0
                    items[index].bytesPerSecond = 0
                    items[index].error = nil
                    pending.append(itemID)
                    if activeProgress?.taskID == itemID {
                        activeProgress = nil
                        publishProgress()
                    }
                    publish()
                }
                if activeProgress?.taskID == itemID {
                    activeProgress = nil
                    publishProgress()
                }
                // A cancelled session must not be retried in a tight loop.
                break
            } catch CameraRepositoryError.resumeUnavailable {
                // Android deletes the identity-matching part when a resumed
                // stream cannot use partial-object reads. Keeping it would
                // make every retry fail at the same preflight boundary.
                if let destinationDirectory = resolvedDirectory,
                   let partial = directoryIndexes[destinationDirectory]?.partialURL(for: task.file) {
                    try? FileManager.default.removeItem(at: partial)
                    directoryIndexes[destinationDirectory]?.removePartial(partial)
                }
                if activeProgress?.taskID == itemID {
                    activeProgress = nil
                    publishProgress()
                }
                fail(itemID, message: AppLocalized.resource("transfer_failed"))
            } catch {
                // Android refreshes only the failed task's part index so a
                // retry queued on the same worker can see a newly preserved
                // .nkpart_ without rescanning unrelated destinations.
                if let destinationDirectory = resolvedDirectory,
                   let partial = directoryIndexes[destinationDirectory]?.partialURL(for: task.file) {
                    let recorded: URL?
                    if supportsVideoResume(fileName: task.file.fileName) {
                        recorded = await Task.detached(priority: .utility) {
                            (try? readTransferPartialSize(partial)) != nil ? partial : nil
                        }.value
                    } else { recorded = nil }
                    if let recorded { directoryIndexes[destinationDirectory]?.recordPartial(recorded) }
                    else { directoryIndexes[destinationDirectory]?.removePartial(partial) }
                }
                if activeProgress?.taskID == itemID {
                    activeProgress = nil
                    publishProgress()
                }
                if items.contains(where: { $0.id == itemID && ($0.status == .waiting || $0.status == .transferring) }) {
                    fail(itemID, message: transferErrorMessage(error))
                }
            }
        }
    }

    private func indexTransferDirectory(root: URL, folder: String?, resolved: URL?) async throws -> URL {
        cropsDuringDirectoryScan = [:]
        defer { cropsDuringDirectoryScan = nil }
        let scan = Task.detached(priority: .utility) {
            try Task.checkCancellation()
            let directory = try resolved ?? transferDestinationDirectory(root: root, folderName: folder, createIfMissing: true)
            return try TransferDirectoryIndex.read(directory: directory)
        }
        let result = await withTaskCancellationHandler {
            await scan.result
        } onCancel: { scan.cancel() }
        try Task.checkCancellation()
        var index = try result.get()
        for crop in cropsDuringDirectoryScan?[index.directory] ?? [] {
            index.addOriginal(crop)
        }
        directoryIndexes[index.directory] = index
        return index.directory
    }

    private func findVerifiedOriginal(for file: CameraFile, in directory: URL,
                                      root: URL, folder: String?) async throws -> IndexedTransferOriginal? {
        let verify = verifyOriginal
        while let cached = directoryIndexes[directory]?.candidate(for: file) {
            try Task.checkCancellation()
            let lookup = Task.detached(priority: .utility) { try verify(cached) }
            let result = await withTaskCancellationHandler {
                await lookup.result
            } onCancel: { lookup.cancel() }
            try Task.checkCancellation()
            let actual = try result.get()
            switch directoryIndexes[directory]?.applyVerification(of: cached, actual: actual) {
            case .matched: return cached
            case .invalidated: _ = originalStore.forget(cached, root: root, folder: folder)
            case .superseded, nil: break
            }
        }
        return nil
    }

    private func isWaiting(_ id: UUID) -> Bool {
        items.contains { $0.id == id && $0.status == .waiting }
    }

    private func recordTransferredOriginal(_ entry: IndexedTransferOriginal, task: TransferQueueItem,
                                           root: URL, savesToAlbum: Bool) {
        if savesToAlbum {
            originalStore.recordAlbumOriginal(entry, root: root, fileID: task.file.id)
        } else {
            originalStore.record(entry, root: root, folder: task.destinationFolderName, fileID: task.file.id)
        }
    }

    private func findAlbumOriginal(for task: TransferQueueItem, in directory: URL,
                                   candidate: IndexedTransferOriginal?) async throws -> IndexedTransferOriginal? {
        let retained = task.outputURL.flatMap { output -> URL? in
            guard !publishedPhotoOutputs.contains(output),
                  PhotoLibraryTransferStaging.outputDirectory(for: output).standardizedFileURL.path == directory.standardizedFileURL.path
            else { return nil }
            return output
        }
        // Only a verified Photos hit can reuse another task's saved original.
        // A private copy retained after an import failure belongs to its retry.
        let reusable = candidate.flatMap { publishedPhotoOutputs.contains($0.url) ? $0 : nil }
        var lookup = try await stageAlbumOriginal(task.file, directory, reusable)
        if isWaiting(task.id), let staged = lookup.original, staged.url == reusable?.url,
           !FileManager.default.fileExists(atPath: staged.url.path) || stagedPhotoAssetIDs[staged.url] != lookup.assetID {
            try Task.checkCancellation()
            lookup = try await stageAlbumOriginal(task.file, directory, nil)
        }
        if Task.isCancelled || !isWaiting(task.id) {
            if let staged = lookup.original, staged.url != reusable?.url {
                try? PhotoLibraryTransferStaging.removeOutput(staged.url)
            }
            try Task.checkCancellation()
            return nil
        }
        if let staged = lookup.original {
            if let retained, retained != staged.url {
                uncountedAlbumDownloads[retained] = nil
                try? PhotoLibraryTransferStaging.removeOutput(retained)
            }
            publishedPhotoOutputs.insert(staged.url)
            stagedPhotoAssetIDs[staged.url] = lookup.assetID
            return staged
        }
        guard let retained, let verified = try verifyOriginal(.init(url: retained, size: nil)),
              let size = verified.size,
              size == task.file.size || task.file.size == UInt64(UInt32.max) else { return nil }
        return verified
    }

    // The destination original must be committed before marking the transfer
    // complete or handing its staged bytes to the generation worker.
    private func publishAlbumOriginal(_ staged: URL, task: TransferQueueItem, directory: URL) async throws -> URL? {
        guard PhotoLibraryTransferStaging.isStaging(directory),
              !publishedPhotoOutputs.contains(staged) else { return staged }
        let id = task.id
        guard let index = albumOriginalPublicationIndex(id) else { return nil }
        // Keep the completed private source on this card even when the
        // album name query fails before PhotoKit can start publishing.
        items[index].outputURL = staged
        var reserved: URL?
        defer {
            if let reserved { releaseAlbumRootName(reserved, published: publishedPhotoOutputs.contains(reserved)) }
        }
        do {
            guard let output = try await reserveAlbumOutputName(staged, preferredName: task.file.fileName,
                                                                forOriginal: id) else { return nil }
            reserved = output
            guard albumOriginalPublicationIndex(id) != nil else { return nil }
            stagedPhotoAssetIDs[output] = try await importPhotoFile(output)
            publishedPhotoOutputs.insert(output)
            if let downloadID = uncountedAlbumDownloads.removeValue(forKey: output) {
                freeUsage.recordTransfer(id: downloadID, isPro: premiumAccess.isPro)
            }
            return output
        } catch is CancellationError where Task.isCancelled {
            throw CancellationError()
        } catch {
            if activeProgress?.taskID == id {
                activeProgress = nil
                publishProgress()
            }
            if albumOriginalPublicationIndex(id) != nil {
                fail(id, message: AppLocalized.resource("transfer_photo_import_failed"))
            }
            return nil
        }
    }

    private func albumOriginalPublicationIndex(_ id: UUID) -> Int? {
        items.firstIndex { $0.id == id && ($0.status == .waiting || $0.status == .transferring) }
    }

    private func reserveAlbumOutputName(_ output: URL, preferredName: String,
                                        forOriginal id: UUID? = nil) async throws -> URL? {
        let preferred = URL(fileURLWithPath: preferredName).lastPathComponent
        let query = occupiedAlbumRootNames
        while true {
            let revision = albumRootPublicationRevision
            let scan = Task.detached(priority: .utility) { try query() }
            let occupied = try await withTaskCancellationHandler {
                try await scan.value
            } onCancel: { scan.cancel() }
            try Task.checkCancellation()
            let originalIndex = id.flatMap(albumOriginalPublicationIndex)
            if id != nil && originalIndex == nil { return nil }
            // A commit during the query can make its snapshot stale.
            guard revision == albumRootPublicationRevision else { continue }
            let name = uniqueOriginalFileName(preferred, occupied: occupied.union(albumRootReservations.values))
            let destination = try PhotoLibraryTransferStaging.moveOutput(output, into: output.deletingLastPathComponent(), name: name)
            albumRootReservations[destination] = name
            if let originalIndex {
                // The move and the card's retained source change together.
                items[originalIndex].outputURL = destination
                if let downloadID = uncountedAlbumDownloads.removeValue(forKey: output) {
                    uncountedAlbumDownloads[destination] = downloadID
                }
            }
            return destination
        }
    }

    private func releaseAlbumRootName(_ output: URL, published: Bool) {
        if albumRootReservations.removeValue(forKey: output) != nil, published {
            albumRootPublicationRevision &+= 1
        }
    }

    private func publishAlbumDerivative(_ output: URL, directory: URL) async throws {
        guard PhotoLibraryTransferStaging.isStaging(directory),
              !publishedPhotoOutputs.contains(output) else { return }
        defer { releaseAlbumRootName(output, published: publishedPhotoOutputs.contains(output)) }
        do {
            try Task.checkCancellation()
            stagedPhotoAssetIDs[output] = try await importPhotoFile(output)
            publishedPhotoOutputs.insert(output)
        } catch is CancellationError {
            try? PhotoLibraryTransferStaging.removeOutput(output)
            throw CancellationError()
        } catch {
            // Android leaves the original available when a derivative cannot
            // be published, and retries the same recipe from that original.
            try? PhotoLibraryTransferStaging.removeOutput(output)
            throw PhotoLibraryTransferError.publicationFailed
        }
    }

    private func cleanupAlbumStaging(itemID: UUID, directory: URL) {
        guard PhotoLibraryTransferStaging.isStaging(directory),
              let item = items.first(where: { $0.id == itemID }),
              item.status == .completed, let output = item.outputURL,
              publishedPhotoOutputs.contains(output) else { return }
        // Failed generation/import retains its input for a local retry.
        let readers = items.filter { $0.outputURL == output }
        guard readers.allSatisfy({ !$0.isGeneratingFrame && $0.frameError == nil }) else { return }
        let derivatives = Set(readers.flatMap { [$0.cropURL, $0.frameURL].compactMap { $0 } })
        for derivative in derivatives where publishedPhotoOutputs.contains(derivative) {
            guard (try? PhotoLibraryTransferStaging.removeOutput(derivative)) != nil else { continue }
            publishedPhotoOutputs.remove(derivative)
            stagedPhotoAssetIDs[derivative] = nil
            for index in items.indices where items[index].outputURL == output {
                if items[index].cropURL == derivative { items[index].cropURL = nil }
                if items[index].frameURL == derivative { items[index].frameURL = nil }
            }
        }
        if (try? PhotoLibraryTransferStaging.removeOutput(output)) != nil {
            publishedPhotoOutputs.remove(output)
            stagedPhotoAssetIDs[output] = nil
        }
    }

    private func fail(_ id: UUID, message: String) {
        guard let index = items.firstIndex(where: { $0.id == id }) else { return }
        items[index].status = .failed
        items[index].error = message
        items[index].bytesPerSecond = 0
        publish()
    }

    private func invalidateDirectory(_ root: URL? = nil) {
        // An earlier worker may finish its check after a new selection.
        if directory == root {
            invalidatedDirectory = root
            setDirectory(nil)
        }
        failDirectoryIndex(root, message: AppLocalized.resource("error_dir_invalid"))
    }

    private func failDirectoryIndex(_ root: URL?, message: String) {
        pending.clear()
        if root == nil || root?.standardizedFileURL == downloadIndexRoot { clearDownloadIndexes() }
        if let root {
            knownFrameOutputNames = knownFrameOutputNames.filter { $0.key.root != root.standardizedFileURL }
        }
        for index in items.indices where items[index].status == .waiting || items[index].status == .transferring {
            if items[index].status == .transferring, let activeProgress, activeProgress.taskID == items[index].id {
                items[index].progress = activeProgress.fraction
                items[index].downloadedBytes = activeProgress.downloadedBytes
            }
            items[index].status = .failed
            items[index].bytesPerSecond = 0
            items[index].error = message
        }
        publish()
    }

    private static func milliseconds(since start: ContinuousClock.Instant) -> Int64 {
        let elapsed = start.duration(to: .now).components
        return max(0, elapsed.seconds * 1_000 + elapsed.attoseconds / 1_000_000_000_000_000)
    }

    private static func supportsRenderedOutput(_ ext: String) -> Bool {
        // Android's PhotoFrameExporter deliberately limits transfer effects
        // to JPG/JPEG/PNG; RAW, TIFF, HEIC and video remain original-only.
        [".jpg", ".jpeg", ".png"].contains(ext.lowercased())
    }

    /// Mark generation before publishing COMPLETED, including time waiting for
    /// Android's bounded single-worker pool. Clear/remove must protect both active
    /// and queued renders, without delaying subsequent original downloads.
    private func startFrameGeneration(for id: UUID, source: URL, file: CameraFile, settings: PhotoEffectsSettings,
                                      in directory: URL, access: DirectoryAccessLease,
                                      metadata: PhotoFrameMetadata? = nil, capturedHeader: Data? = nil,
                                      sourceCamera: (any TransferDownloading)? = nil) async {
        guard let index = items.firstIndex(where: { $0.id == id }) else { return }
        guard items[index].hasCrop || Self.supportsRenderedOutput(file.fileExtension) else { return }
        if !items[index].hasCrop && !photoEffectsEnabled {
            items[index].skipFrameGeneration()
            // Offline retry already published its protected preparation state.
            // It has no download worker left to publish this synchronous skip.
            publish()
            return
        }
        let pendingMetadataIdentity = savedGenerationSources[id]?.pendingMetadataIdentity
        savedGenerationSources[id] = SavedGenerationSource(source: source, parent: directory, root: access.url,
                                                           pendingMetadataIdentity: pendingMetadataIdentity)
        switch frameQueueState.submit(id, ready: false) {
        case .duplicate: return
        case .closed:
            items[index].isGeneratingFrame = false
            items[index].frameGenerationPendingCheck = false
            publish()
            return
        case .full:
            // Android captures the source identity even when admission fails.
            // Capture it off the download path for a generation-only retry.
            if pendingMetadataIdentity == nil, !items[index].metadataSourceBound,
               Self.needsCameraMetadata(settings, file: file), let camera = sourceCamera ?? session {
                savedGenerationSources[id]?.pendingMetadataIdentity = Task { await camera.photoMetadataIdentity() }
            }
            items[index].isGeneratingFrame = false
            items[index].frameGenerationPendingCheck = false
            items[index].frameError = "Photo generation queue capacity reached"
            items[index].frameGenerationElapsedMs = nil
            publish()
            return
        case .accepted: break
        }
        var frame = FrameJob(id: id, source: source, settings: settings, directory: directory, access: access,
                             metadata: metadata,
                             cropTask: items[index].cropTask, cropSelection: items[index].cropSelection)
        let destination = FrameDestination(root: access.url, parent: directory)
        let sameSourceInProgress = frameJobs.values.contains { other in
            other.id != id && FrameDestination(root: other.access.url, parent: other.directory) == destination &&
                photoEffectNamesEqualIgnoringCase(photoEffectSourceStem(other.source.lastPathComponent),
                                                   photoEffectSourceStem(source.lastPathComponent))
        }
        let confirmed = canConfirmPhotoGeneration(sourceName: source.lastPathComponent,
            knownOutputNames: knownFrameOutputNames[destination],
            sameSourceInProgress: sameSourceInProgress,
            cropRequested: items[index].hasCrop, hasSavedCrop: items[index].cropURL != nil)
        items[index].queueFrameGeneration(pendingCheck: !confirmed)
        frameJobs[id] = frame
        let retainedMetadata = items[index].sourceMetadataSnapshot
        let retainedIsReady = items[index].sourceMetadataPrepared &&
            (!settings.usesRenderedPlaceIdentity || retainedMetadata == nil)
        if !Self.needsCameraMetadata(settings, file: file) || retainedIsReady {
            if retainedIsReady { frame.metadata = retainedMetadata }
            frame.metadataReady = true
            frameJobs[id] = frame
            frameQueueState.markReady(id)
            startWaitingFrames()
            publish()
            return
        }
        // Preparation has its own bound: skipped computations can finish
        // while their already-running camera preparation still owns a slot.
        guard preparingFrameIDs.count < preparationCapacity else {
            frame.metadataReady = true
            frame.metadata = retainedMetadata
            frame.preparedMetadata = PreparedPhotoMetadata(value: nil, state: .failed)
            frameJobs[id] = frame
            frameQueueState.markReady(id)
            startWaitingFrames()
            return
        }
        preparingFrameIDs.insert(id)
        startWaitingFrames()
        // Only an overflow spool write may suspend this handoff. Identity,
        // EXIF parsing and supplemental camera reads have separate consumers.
        let header: PhotoMetadataHeaderStore.Header?
        do {
            if let capturedHeader {
                header = try await metadataHeaderStore.retain(capturedHeader)
                if header == nil { frame.preparedMetadata = PreparedPhotoMetadata(value: nil, state: .failed) }
            } else { header = nil }
        } catch {
            header = nil
            frame.preparedMetadata = PreparedPhotoMetadata(value: nil, state: .failed)
        }
        guard !frameQueueState.isClosed, items.contains(where: { $0.id == id && $0.isGeneratingFrame }) else {
            preparingFrameIDs.remove(id)
            return
        }
        frameAdmissionJobs[id] = FrameAdmissionJob(frame: frame, file: file, camera: sourceCamera ?? session,
                                                   header: header)
        pendingFrameAdmissions.append(id)
        publish()
        guard frameAdmissionWorker == nil else { return }
        frameAdmissionWorker = Task(priority: .utility) { [weak self] in
            await self?.prepareFrameAdmissions()
        }
    }

    private func prepareFrameAdmissions() async {
        defer { frameAdmissionWorker = nil }
        while !Task.isCancelled, !frameQueueState.isClosed, let id = pendingFrameAdmissions.takeFirst() {
            guard let admission = frameAdmissionJobs.removeValue(forKey: id) else { continue }
            var frame = admission.frame
            let capturedIdentity = await savedGenerationSources[id]?.pendingMetadataIdentity?.value
            let currentIdentity = await admission.camera?.photoMetadataIdentity()
            guard !Task.isCancelled, !frameQueueState.isClosed,
                  let index = items.firstIndex(where: { $0.id == id && $0.isGeneratingFrame }) else { preparingFrameIDs.remove(id); continue }
            let wasBound = items[index].metadataSourceBound
            let expected = wasBound ? (items[index].metadataCameraIdentity ?? capturedIdentity) : currentIdentity
            savedGenerationSources[id]?.pendingMetadataIdentity = nil
            items[index].metadataSourceBound = true
            items[index].metadataCameraIdentity = expected
            // Android keys preparation by the published source URI. A Photos
            // staging path can be reused by an entirely different asset.
            let source = stagedPhotoAssetIDs[frame.source].map(MetadataKey.Source.photoAsset) ?? .file(frame.source)
            let key = MetadataKey(source: source, camera: expected?.camera,
                                  handle: admission.file.id, size: admission.file.size,
                                  name: admission.file.fileName, captureDate: admission.file.captureDate)
            let matches = expected.map { $0.camera == currentIdentity?.camera } ?? (!wasBound && currentIdentity == nil)
            let cached = frameMetadataCache.value(for: key)
            let retained = items[index].sourceMetadataPrepared
                ? PreparedPhotoMetadata(value: items[index].sourceMetadataSnapshot, state: .complete)
                : nil
            if let available = retained ?? cached {
                frame.preparedMetadata = available
                frame.metadata = available.value
                makeFrameReady(frame)
                continue
            }
            if frame.metadata != nil {
                makeFrameReady(frame)
                continue
            }
            // Same-source callers share preparation, including a FAILED result.
            // Each waiter keeps only its own small recipe and directory lease.
            if metadataWaiters[key] != nil {
                metadataWaiters[key]?.append(frame)
                continue
            }
            if frame.preparedMetadata != nil {
                makeFrameReady(frame)
                continue
            }
            metadataWaiters[key] = [frame]
            // The captured header belongs to the saved original. Android
            // limits only supplemental reads to the original camera body.
            let camera = matches && Self.needsCameraMetadata(frame.settings, file: admission.file) ? admission.camera : nil
            let preparation = FrameMetadataJob(frame: frame, file: admission.file, camera: camera,
                                                expectedIdentity: expected, key: key)
            if let header = admission.header {
                frameParserJobs[id] = FrameParserJob(preparation: preparation, header: header)
                pendingFrameParses.append(id)
                startFrameParserWorker()
            } else if camera != nil {
                enqueueMetadataRead(preparation)
            } else {
                finishMetadata(preparation, result: PreparedPhotoMetadata(value: nil, state: .failed))
            }
        }
    }

    private func startFrameParserWorker() {
        guard frameParserWorker == nil, !frameQueueState.isClosed else { return }
        frameParserWorker = Task(priority: .utility) { [weak self] in await self?.parseWaitingFrameHeaders() }
    }

    private func parseWaitingFrameHeaders() async {
        defer { frameParserWorker = nil }
        while !Task.isCancelled, !frameQueueState.isClosed, let id = pendingFrameParses.takeFirst() {
            guard let job = frameParserJobs.removeValue(forKey: id) else { continue }
            let result: PreparedPhotoMetadata
            do { result = try await parseMetadata(job.header) }
            catch { result = PreparedPhotoMetadata(value: nil, state: .failed) }
            guard !Task.isCancelled, !frameQueueState.isClosed else { continue }
            if result.state == .partial {
                guard let camera = job.preparation.camera else {
                    finishMetadata(job.preparation, result: PreparedPhotoMetadata(value: result.value, state: .failed))
                    continue
                }
                var frame = job.preparation.frame
                frame.preparedMetadata = result; frame.metadata = result.value
                enqueueMetadataRead(FrameMetadataJob(frame: frame, file: job.preparation.file,
                    camera: camera, expectedIdentity: job.preparation.expectedIdentity,
                    key: job.preparation.key))
            } else { finishMetadata(job.preparation, result: result) }
            // `job` is the last owner of the captured header. It is released
            // before this consumer awaits the next parse, independently of reads.
        }
    }

    private func enqueueMetadataRead(_ preparation: FrameMetadataJob) {
        frameMetadataJobs[preparation.frame.id] = preparation
        pendingFrameMetadata.append(preparation.frame.id)
        startFrameMetadataWorker()
    }

    private func finishMetadata(_ preparation: FrameMetadataJob, result: PreparedPhotoMetadata) {
        guard !frameQueueState.isClosed,
              let waiters = metadataWaiters.removeValue(forKey: preparation.key) else { return }
        frameMetadataCache.insert(
            PreparedPhotoMetadata(value: result.value?.boundedForQueue(), state: result.state),
            for: preparation.key
        )
        for var frame in waiters {
            frame.preparedMetadata = result; frame.metadata = result.value
            makeFrameReady(frame)
        }
    }

    private func makeFrameReady(_ frame: FrameJob) {
        var frame = frame
        frame.metadata = frame.metadata?.boundedForQueue()
        guard !frameQueueState.isClosed,
              let index = items.firstIndex(where: { $0.id == frame.id && $0.isGeneratingFrame }) else {
            preparingFrameIDs.remove(frame.id)
            return
        }
        if let prepared = frame.preparedMetadata {
            // A conclusive no-EXIF result is prepared even with no snapshot.
            // A failed read remains retryable and keeps any prior snapshot.
            items[index].sourceMetadataPrepared = prepared.state != .failed
            frame.metadata = frame.metadata ?? items[index].sourceMetadataSnapshot
        }
        if let metadata = frame.metadata {
            items[index].sourceMetadataSnapshot = metadata
        }
        if frame.settings.usesRenderedPlaceIdentity, frame.metadata != nil {
            // Android prepares places before the compute consumer. Keep this
            // bounded slot until lookup ends, even if effects get skipped.
            frameJobs[frame.id]?.metadata = frame.metadata
            pendingFramePlaces.append(frame.id)
            if framePlaceWorker == nil {
                framePlaceWorker = Task(priority: .utility) { [weak self] in
                    await self?.prepareWaitingFramePlaces()
                }
            }
        } else { completeFramePreparation(frame) }
    }

    private func completeFramePreparation(_ frame: FrameJob) {
        preparingFrameIDs.remove(frame.id)
        guard !frameQueueState.isClosed,
              items.contains(where: { $0.id == frame.id && $0.isGeneratingFrame }) else { return }
        frameJobs[frame.id]?.metadata = frame.metadata
        frameJobs[frame.id]?.metadataReady = true
        frameQueueState.markReady(frame.id)
        startWaitingFrames()
    }

    private func prepareWaitingFramePlaces() async {
        defer { framePlaceWorker = nil }
        while !Task.isCancelled, !frameQueueState.isClosed, let id = pendingFramePlaces.takeFirst() {
            guard var frame = frameJobs[id], let metadata = frame.metadata,
                  items.contains(where: { $0.id == id && $0.isGeneratingFrame }) else {
                preparingFrameIDs.remove(id)
                continue
            }
            frame.metadata = await placeResolver.enriching(metadata, settings: frame.settings.metadata, allowed: placeAllowed)
                .boundedForQueue()
            guard !Task.isCancelled else { return }
            completeFramePreparation(frame)
        }
    }

    private func startFrameMetadataWorker() {
        guard frameMetadataWorker == nil, !frameQueueState.isClosed else { return }
        frameMetadataWorker = Task(priority: .utility) { [weak self] in
            await self?.prepareWaitingFrameMetadata()
        }
    }

    private func prepareWaitingFrameMetadata() async {
        defer { frameMetadataWorker = nil }
        while !Task.isCancelled, !frameQueueState.isClosed, let id = pendingFrameMetadata.takeFirst() {
            guard let preparation = frameMetadataJobs[id], let camera = preparation.camera else { continue }
            var frame = preparation.frame
            do {
                // A delayed read cannot use a replacement camera identity.
                // The repository also verifies the file after reconnection and
                // acquires Android's background-thumbnail metadata lane.
                var size = frame.preparedMetadata?.state == .partial ? 1024 * 1024 : cameraExifHeaderCaptureBytes
                var verifiedSource = preparation.expectedIdentity
                while true {
                    try Task.checkCancellation()
                    let current = await camera.photoMetadataIdentity()
                    let matches = preparation.expectedIdentity.map { $0.camera == current?.camera } ?? (current == nil)
                    let parsed: PreparedPhotoMetadata
                    if matches, let header = try await camera.frameMetadataHeader(
                        file: preparation.file, expectedSource: verifiedSource, maxBytes: size
                    ) {
                        // Android clears the reconnect check after the first
                        // successful read. Use this session for expansions,
                        // while still checking again if a different session appears.
                        verifiedSource = current
                        parsed = await metadataParser.parse(header)
                    } else {
                        parsed = PreparedPhotoMetadata(value: nil, state: .failed)
                    }
                    frame.preparedMetadata = parsed.merging(previous: frame.metadata)
                    frame.metadata = frame.preparedMetadata?.value
                    if parsed.state != .partial || size >= 2 * 1024 * 1024 { break }
                    size = size < 1024 * 1024 ? 1024 * 1024 : 2 * 1024 * 1024
                }
                try Task.checkCancellation()
            } catch is CancellationError where Task.isCancelled || frameQueueState.isClosed {
                frameMetadataJobs[id] = nil
                let waiters = metadataWaiters.removeValue(forKey: preparation.key) ?? []
                for frame in waiters {
                    preparingFrameIDs.remove(frame.id)
                    frameQueueState.finish(frame.id)
                    if let index = items.firstIndex(where: { $0.id == frame.id }) {
                        items[index].isGeneratingFrame = false
                        items[index].frameGenerationPendingCheck = false
                        items[index].frameGenerationStartedAtElapsedMs = nil
                    }
                }
                publish()
                startWaitingFrames()
                continue
            } catch {
                // Keep reliable partial fields, but never cache a failed read.
                frame.preparedMetadata = PreparedPhotoMetadata(value: frame.metadata, state: .failed)
            }
            frameMetadataJobs[id] = nil
            finishMetadata(preparation, result: frame.preparedMetadata ?? PreparedPhotoMetadata(value: frame.metadata, state: .failed))
        }
    }

    /// Stop generation independently of original-file ownership. Pending
    /// recipes complete immediately; active CPU/I/O keeps its lease until its
    /// cancellation boundary, and late preparation cannot republish work.
    func closePhotoGeneration() {
        let abandoned = frameQueueState.close()
        metadataHeaderStore.close()
        frameParserWorker?.cancel()
        frameParserJobs.removeAll()
        pendingFrameParses.clear()
        metadataWaiters.removeAll()
        preparingFrameIDs.removeAll()
        frameMetadataCache.removeAll()
        frameAdmissionWorker?.cancel()
        frameMetadataWorker?.cancel()
        framePlaceWorker?.cancel()
        pendingFramePlaces.clear()
        for id in abandoned {
            frameAdmissionJobs[id] = nil
            pendingFrameAdmissions.withdraw(id)
            frameMetadataJobs[id] = nil
            pendingFrameMetadata.withdraw(id)
            frameJobs[id] = nil
            if let index = items.firstIndex(where: { $0.id == id }) {
                items[index].finishFrameGeneration(now: generationNow(), savedOutput: items[index].cropURL != nil)
            }
        }
        frameWorkers.values.forEach { $0.cancel() }
        publish()
    }

    private func startWaitingFrames() {
        while let id = frameQueueState.takeReady(runWhilePreparing: { !photoEffectsEnabled && frameJobs[$0] != nil }) {
            guard let job = frameJobs[id] else { frameQueueState.finish(id); continue }
            frameWorkers[id] = Task(priority: .utility) { [weak self] in
                await self?.generateFrame(job)
                await self?.cleanupAlbumStaging(itemID: id, directory: job.access.url)
            }
        }
    }

    private func savedPhotoSourceExists(_ url: URL) -> Bool {
        guard let id = stagedPhotoAssetIDs[url] else { return true }
        return containsPublishedAsset(id)
    }

    private func generateFrame(_ job: FrameJob) async {
        let destination = FrameDestination(root: job.access.url, parent: job.directory)
        var savedOutput = false
        var deferForMetadata = false
        defer { withExtendedLifetime(job.access) {} }
        defer {
            frameWorkers[job.id] = nil
            if deferForMetadata, !frameQueueState.isClosed {
                if let index = items.firstIndex(where: { $0.id == job.id }) {
                    items[index].pauseFrameGeneration(now: generationNow())
                }
                frameQueueState.deferActive(job.id)
            } else {
                if let index = items.firstIndex(where: { $0.id == job.id }) {
                    items[index].finishFrameGeneration(now: generationNow(), savedOutput: savedOutput)
                }
                frameJobs[job.id] = nil
                frameQueueState.finish(job.id)
            }
            publish()
            startWaitingFrames()
        }
        do {
            try Task.checkCancellation()
            if !job.hasCrop && !photoEffectsEnabled {
                if let index = items.firstIndex(where: { $0.id == job.id }) { items[index].skipFrameGeneration() }
                return
            }
            if !job.metadataReady && photoEffectsEnabled { deferForMetadata = true; return }
            var effectSource = job.activeCropURL ?? job.source
            if job.hasCrop {
                if job.activeCropURL == nil,
                   let saved = items.first(where: { $0.id == job.id })?.cropURL,
                   savedPhotoSourceExists(saved),
                   (PhotoLibraryTransferStaging.isStaging(job.access.url)
                     ? PhotoLibraryTransferStaging.outputDirectory(for: saved) : saved.deletingLastPathComponent())
                    .standardizedFileURL.path == job.directory.standardizedFileURL.path,
                   let handle = try? FileHandle(forReadingFrom: saved) {
                    defer { try? handle.close() }
                    if (try? handle.read(upToCount: 1))?.isEmpty == false { effectSource = saved }
                }
                if effectSource == job.source {
                    startPhotoFrameWork(job.id)
                    guard savedPhotoSourceExists(job.source) else { throw CocoaError(.fileNoSuchFile) }
                    let crop: LosslessCropTask
                    if let existing = job.cropTask {
                        crop = existing
                    } else {
                        guard let selection = job.cropSelection,
                              let fileID = items.first(where: { $0.id == job.id })?.file.id else {
                            throw LosslessCropProcessorError.cropFailed
                        }
                        let header = try LosslessCropInput.sourceHeader(from: job.source)
                        guard let source = parseJpegCropHeader(header), LosslessCropInput.accepts(source) else {
                            throw LosslessCropProcessorError.cropFailed
                        }
                        crop = LosslessCropTask(fileID: fileID, recipe: try selection.resolve(source))
                    }
                    effectSource = try await processCrop(itemID: job.id, task: crop,
                        sourceURL: job.source, directory: job.directory, root: job.access.url,
                        metadata: frameJobs[job.id]?.metadata ?? job.metadata)
                }
                try await publishAlbumDerivative(effectSource, directory: job.access.url)
                savedOutput = true
                if let index = items.firstIndex(where: { $0.id == job.id }) {
                    items[index].cropEffectsSkipped = !photoEffectsEnabled && job.settings.hasEffect
                }
                if !photoEffectsEnabled || !job.settings.hasEffect { return }
                if frameJobs[job.id]?.metadataReady != true {
                    // As on Android, resuming after preparation keeps this attempt's crop.
                    // A new attempt checks the published crop before reusing it.
                    frameJobs[job.id]?.activeCropURL = effectSource
                    deferForMetadata = true
                    return
                }
            }
            let folder: FrameOutputFolder?
            if PhotoLibraryTransferStaging.isStaging(job.access.url) {
                folder = nil
            } else {
                let prepare = Task.detached(priority: .utility) {
                    try Task.checkCancellation()
                    let directory = try transferDestinationDirectory(root: job.directory,
                        folderName: transferFrameOutputDirectoryName, createIfMissing: true)
                    return try FrameOutputFolder(directory: directory, cleanStaleFiles: true)
                }
                folder = try await withTaskCancellationHandler {
                    try await prepare.value
                } onCancel: { prepare.cancel() }
            }
            try Task.checkCancellation()
            // Android prepares the destination before sampling the entitlement,
            // then uses that watermark for both lookup and export.
            var effectiveSettings = job.settings
            if effectiveSettings.photoFrameEnabled {
                effectiveSettings.watermark = effectivePhotoFrameWatermark(
                    isPro: premiumAccess.isPro,
                    preference: job.settings.watermark,
                    borderEnabled: effectiveSettings.photoFrameBorderEnabled
                )
            } else {
                effectiveSettings.watermark = PhotoFrameWatermark(enabled: false)
            }
            let preparedSettings = effectiveSettings
            var preparedMetadata = frameJobs[job.id]?.metadata ?? job.metadata
            if job.settings.usesRenderedPlaceIdentity {
                preparedMetadata = preparedMetadata?.withAllowedFramePlace(await placeAllowed())
            }
            try Task.checkCancellation()
            // Recheck when a worker becomes available: an earlier identical
            // export may have completed while this job was waiting.
            let match = PhotoEffectOutputMatch(sourceName: effectSource.lastPathComponent,
                                               settings: preparedSettings, renderedPlace: preparedMetadata?.renderedPlace)
            let existing: URL?
            let alreadyExists: Bool
            let albumOutputNames: Set<String>?
            if let folder {
                let scan = Task.detached(priority: .utility) {
                    try folder.existingOutput(matching: match)
                }
                existing = try await withTaskCancellationHandler {
                    try await scan.value
                } onCancel: { scan.cancel() }
                try Task.checkCancellation()
                alreadyExists = existing != nil
                albumOutputNames = nil
                knownFrameOutputNames[destination] = Set(folder.entries.map(\.lastPathComponent))
            } else {
                let album = try await lookupAlbumEffect(match)
                try Task.checkCancellation()
                existing = nil
                alreadyExists = album.exists
                albumOutputNames = album.names
                knownFrameOutputNames[destination] = album.names
            }
            if alreadyExists {
                if let index = items.firstIndex(where: { $0.id == job.id }) {
                    items[index].skipFrameGeneration()
                    items[index].frameURL = existing
                    items[index].skipped = true
                    items[index].error = nil
                }
                return
            }
            // Android uses EMPTY_METADATA for absent EXIF or failed preparation.
            // Missing fields do not invalidate the pixels or permit local EXIF reads.
            startPhotoFrameWork(job.id)
            guard savedPhotoSourceExists(effectSource) else { throw CocoaError(.fileNoSuchFile) }
            let output: URL
            if let renderFrame {
                output = try await renderFrame(effectSource, preparedSettings, job.directory, preparedMetadata)
                if !PhotoLibraryTransferStaging.isStaging(job.access.url) { try Task.checkCancellation() }
            } else {
                output = try await Self.renderFrameFile(source: effectSource, settings: preparedSettings,
                    directory: job.directory, metadata: preparedMetadata, placeAlreadyPrepared: true,
                    placeAlreadyAuthorized: true, albumOutputNames: albumOutputNames,
                    preparedFramesDirectory: folder?.directory)
            }
            try await publishAlbumDerivative(output, directory: job.access.url)
            savedOutput = true
            knownFrameOutputNames[destination]?.insert(output.lastPathComponent)
            if let index = items.firstIndex(where: { $0.id == job.id }) { items[index].frameURL = output }
        } catch is CancellationError {
            // Completion cleanup above runs even when the renderer is cancelled.
        } catch {
            savedOutput = false
            knownFrameOutputNames[destination] = nil
            if let index = items.firstIndex(where: { $0.id == job.id }) {
                items[index].frameError = transferErrorMessage(error)
                // Android preserves the published original and its download metrics.
                // Only the derivative fails, regardless of how the original was found.
            }
        }
    }

    /// Exact preflight has finished. Crop and following effects share one
    /// stopwatch; preparation and duplicate lookup never start it.
    private func startPhotoFrameWork(_ id: UUID) {
        guard let index = items.firstIndex(where: { $0.id == id }),
              items[index].isGeneratingFrame, items[index].frameGenerationStartedAtElapsedMs == nil else { return }
        items[index].startFrameGeneration(now: generationNow())
        publish()
    }

    nonisolated static func renderFrameFile(source: URL, settings: PhotoEffectsSettings, directory: URL, metadata: PhotoFrameMetadata?,
                                          availableMemory: @escaping @Sendable () -> Int64 = PhotoAllocationBudget.availableMemory,
                                          placeResolver: PhotoFramePlaceResolver = .shared,
                                          placeAllowed: @escaping @Sendable () async -> Bool = { await PhotoFramePlaceAvailability.shared.allowed },
                                          placeAlreadyPrepared: Bool = false,
                                          placeAlreadyAuthorized: Bool = false,
                                          albumOutputNames: Set<String>? = nil,
                                          preparedFramesDirectory: URL? = nil) async throws -> URL {
        let resolvedMetadata: PhotoFrameMetadata?
        if placeAlreadyAuthorized { resolvedMetadata = metadata }
        else if settings.photoFrameEnabled && settings.photoFrameBorderEnabled, let metadata {
            resolvedMetadata = placeAlreadyPrepared
                ? metadata.withAllowedFramePlace(await placeAllowed())
                : await placeResolver.enriching(metadata, settings: settings.metadata, allowed: placeAllowed)
        } else { resolvedMetadata = metadata }
        try Task.checkCancellation()
        let task = Task.detached(priority: .utility) {
            try Task.checkCancellation()
            return try autoreleasepool {
                // TransferViewModel passes the immutable camera metadata snapshot
                // with allowLocalMetadataRead=false. Decode the saved image without
                // allocating another full Data buffer or rereading local EXIF.
                let image = try PhotoAllocationBudget.loadOriginalImage(source, availableMemory: availableMemory)
                let rendered = try PhotoEffectsRenderer.render(image, settings: settings, metadata: resolvedMetadata, sourceName: source.lastPathComponent, availableMemory: availableMemory)
                try Task.checkCancellation()
                guard let jpeg = PhotoEffectsJPEGEncoder.encode(
                    rendered, copyingMetadataFrom: source, cameraMetadata: metadata
                ), let encoded = PhotoEffectIdentityJPEG.inserting(
                    photoEffectOutputIdentity(sourceName: source.lastPathComponent, settings: settings,
                        renderedPlace: resolvedMetadata?.renderedPlace), into: jpeg
                ) else { throw CocoaError(.fileWriteUnknown) }
                let framesDirectory = try preparedFramesDirectory ?? transferDestinationDirectory(root: directory,
                    folderName: transferFrameOutputDirectoryName, createIfMissing: true)
                let preferred = frameURL(source: source, settings: settings, framesDirectory: framesDirectory)
                if let albumOutputNames {
                    let temporary = framesDirectory.appendingPathComponent(PhotoFrameTemporaryFiles.makeName())
                    defer { try? FileManager.default.removeItem(at: temporary) }
                    try encoded.write(to: temporary, options: .withoutOverwriting)
                    try Task.checkCancellation()
                    let name = uniqueOriginalFileName(preferred.lastPathComponent, occupied: albumOutputNames)
                    return try PhotoLibraryTransferStaging.moveOutput(temporary, into: framesDirectory, name: name)
                }
                return try OutputFileNameReservations.shared.withReservedName(preferred, policy: .original) { destination in
                    let temporary = framesDirectory.appendingPathComponent(PhotoFrameTemporaryFiles.makeName())
                    defer { try? FileManager.default.removeItem(at: temporary) }
                    try encoded.write(to: temporary, options: .withoutOverwriting)
                    try Task.checkCancellation()
                    // Android's exporter falls back to a verified copy if the
                    // provider rejects rename after encoding has finished.
                    try publishCompletedTransferFile(temporary, to: destination)
                    return destination
                }
            }
        }
        return try await withTaskCancellationHandler {
            try await task.value
        } onCancel: { task.cancel() }
    }

    private nonisolated static func effectsForFile(_ settings: PhotoEffectsSettings?, file: CameraFile) -> PhotoEffectsSettings? {
        guard var settings, supportsRenderedOutput(file.fileExtension) else { return nil }
        settings.metadata = settings.metadata.normalized
        settings.photoGrain = settings.photoGrain.normalized
        return settings
    }

    private nonisolated static func needsCameraMetadata(_ settings: PhotoEffectsSettings?, file: CameraFile) -> Bool {
        needsCameraMetadata(settings, name: file.fileName)
    }

    private nonisolated static func needsCameraMetadata(_ settings: PhotoEffectsSettings?, name: String) -> Bool {
        guard let settings, settings.photoFrameEnabled, settings.photoFrameBorderEnabled,
              settings.metadata.requiresCameraMetadata else { return false }
        return isJpegPhotoName(name)
    }

    private nonisolated static func isJpegPhotoName(_ name: String) -> Bool {
        guard let dot = name.lastIndex(of: ".") else { return false }
        let ext = name.suffix(from: name.index(after: dot)).lowercased()
        return ext == "jpg" || ext == "jpeg"
    }

    nonisolated static func existingFrameURL(source: URL, settings: PhotoEffectsSettings, in directory: URL,
                                            renderedPlace: PhotoFramePlace? = nil) -> URL? {
        let match = PhotoEffectOutputMatch(sourceName: source.lastPathComponent, settings: settings, renderedPlace: renderedPlace)
        guard let frames = try? transferDestinationDirectory(root: directory, folderName: transferFrameOutputDirectoryName) else { return nil }
        return try? FrameOutputFolder(directory: frames, cleanStaleFiles: false).existingOutput(matching: match)
    }

    private struct FrameOutputFolder: Sendable {
        let directory: URL
        let entries: [URL]

        init(directory: URL, cleanStaleFiles: Bool) throws {
            try Task.checkCancellation()
            self.directory = directory
            // Android prepareDestination excludes every temporary name and
            // removes only files belonging to a previous process.
            entries = try FileManager.default.contentsOfDirectory(at: directory,
                includingPropertiesForKeys: [.isRegularFileKey]).filter { url in
                    try Task.checkCancellation()
                    guard url.lastPathComponent.hasPrefix(PhotoFrameTemporaryFiles.prefix) else { return true }
                    if cleanStaleFiles { _ = PhotoFrameTemporaryFiles.removeStaleFile(url) }
                    return false
                }
        }

        func existingOutput(matching match: PhotoEffectOutputMatch) throws -> URL? {
            func isRegularFile(_ entry: URL) -> Bool {
                var url = entry
                url.removeAllCachedResourceValues()
                return (try? url.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile) == true
            }
            let legacy = try entries.first {
                try Task.checkCancellation()
                return match.matchesLegacyName($0.lastPathComponent) && isRegularFile($0)
            }
            let existing = try legacy ?? entries.first {
                try Task.checkCancellation()
                guard match.matchesShortName($0.lastPathComponent), isRegularFile($0) else { return false }
                return match.matchesIdentity(try PhotoEffectIdentityJPEG.read(from: $0))
            }
            return existing.map { directory.appendingPathComponent($0.lastPathComponent, isDirectory: false) }
        }
    }

    private nonisolated static func frameURL(source: URL, settings: PhotoEffectsSettings, framesDirectory: URL) -> URL {
        framesDirectory.appendingPathComponent(
            photoEffectOutputName(sourceName: source.lastPathComponent, settings: settings)
        )
    }

    private func updateProgress(id: UUID, progress: TransferDownloadProgress) {
        guard activeProgress?.taskID == id,
              let index = items.firstIndex(where: { $0.id == id }),
              items[index].status == .transferring, !items[index].isGeneratingFrame else { return }
        let displayedSpeed = speedDisplaySampler.sample(progress.bytesPerSecond, nowMs: transferSpeedNow())
        items[index].bytesPerSecond = displayedSpeed
        items[index].downloadedBytes = progress.downloaded
        lastValidTransferSpeed = retainLastValidTransferSpeed(previous: lastValidTransferSpeed,
                                                              sample: progress.bytesPerSecond)
        let retained = retainLastValidTransferSpeed(previous: activeProgress?.retainedBytesPerSecond ?? 0,
                                                     sample: displayedSpeed)
        items[index].progress = min(max(progress.fraction, 0), 1)
        activeProgress = TransferActiveProgress(taskID: id, fraction: items[index].progress,
                                                bytesPerSecond: items[index].bytesPerSecond,
                                                retainedBytesPerSecond: retained,
                                                downloadedBytes: progress.downloaded)
        publishProgress()
    }

    func snapshot() -> TransferQueueSnapshot {
        TransferQueueSnapshot(items: items, isTransferring: isTransferring,
                              pauseAfterCurrent: pauseAfterCurrent, invalidatedDirectory: invalidatedDirectory)
    }
    private func publish() {
        let value = snapshot()
        continuations.values.forEach { $0.yield(value) }
    }

    private func publishProgress() {
        let value = activeProgress
        progressContinuations.values.forEach { $0.yield(value) }
    }

    private func automaticIdentity(for file: CameraFile) -> String {
        "\(file.fileName)|\(file.size)|\(file.captureDate ?? "")"
    }

    private func transferErrorMessage(_ error: Error) -> String {
        if CameraErrorPresentation.isTransportLoss(error) {
            // Android normalizes transport/socket/session drops to reconnect/resume guidance.
            return AppLocalized.resource("error_camera_connection_lost")
        }
        switch error {
        case PTPSessionError.responseCode(let code):
            return AppLocalized.formattedResource("error_transfer_failed_reason",
                                                  ["%1$s": PTPResponseTranslator.message(for: code)])
        case CameraRepositoryError.invalidDataset:
            return AppLocalized.resource("error_camera_metadata_unavailable")
        case CameraRepositoryError.resumeUnavailable:
            return AppLocalized.resource("transfer_failed")
        case PhotoLibraryTransferError.failed:
            return AppLocalized.resource("error_open_file")
        case PhotoLibraryTransferError.publicationFailed:
            return AppLocalized.resource("transfer_photo_import_failed")
        case let localized as LocalizedError where localized.errorDescription?.isEmpty == false:
            return localized.errorDescription ?? AppLocalized.resource("transfer_failed")
        default:
            // Android's friendlyError normalizes transport failures even when
            // ImageCaptureCore/PTP wraps them in an NSError with only a text
            // description. Preserve that user-facing classification here.
            let message = error.localizedDescription
            let lower = message.lowercased()
            if ["connection abort", "connection reset", "broken pipe", "network is unreachable",
                "timed out", "timeout", "socket", "econn", "etimedout"].contains(where: { lower.contains($0) }) {
                return AppLocalized.resource("error_camera_connection_lost")
            }
            let native = error as NSError
            if native.domain == NSCocoaErrorDomain &&
                [CocoaError.fileNoSuchFile.rawValue, CocoaError.fileReadNoSuchFile.rawValue].contains(native.code) ||
                native.domain == NSPOSIXErrorDomain && native.code == Int(ENOENT) {
                return AppLocalized.resource("error_dir_invalid")
            }
            if native.domain.hasPrefix("ZTransfer.") {
                return AppLocalized.resource("transfer_failed")
            }
            return message
        }
    }
}
