import Foundation

enum PreviewPhotoDeleteResult: Equatable, Sendable {
    case busy, changed, rejected, deleted, unconfirmed, transportLost, unconfirmedTransportLost
}

struct PreviewPhotoDeleteTarget: Equatable, Sendable {
    let file: CameraFile
    let slot: UInt32?
    let epoch: UInt64
}

struct PreviewPhotoDeleteSelection: Equatable, Sendable {
    let targets: [PreviewPhotoDeleteTarget]
    let supported: Bool
    static let unavailable = Self(targets: [], supported: false)
}

enum PreviewPhotoDelete {
    static let operation: UInt16 = 0x100B
    static let timeout: UInt64 = 5_000_000_000

    static func canonicalExtension(_ value: String) -> String {
        switch value {
        case ".jpeg": ".jpg"
        case ".tif": ".tiff"
        case ".heic": ".heif"
        default: value
        }
    }

    static func extensionForFormat(_ value: UInt16) -> String {
        canonicalExtension(CameraFile.defaultExtension(for: value))
    }

    static func isValid(_ file: CameraFile, directSTA: Bool) -> Bool {
        guard file.storageIDs.count == 1, let storage = file.storageIDs.first, storage != 0, storage != .max,
              file.id != 0, file.id != .max, file.size > 0, file.size < UInt64(UInt32.max),
              !file.fileName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              file.captureDate?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false else { return false }
        let ext = canonicalExtension(file.fileExtension)
        guard [".jpg", ".png", ".nef", ".heif", ".tiff"].contains(ext) else { return false }
        return directSTA || (file.storageID == storage && file.objectParentHandle != nil && extensionForFormat(file.format) == ext)
    }

    static func samePublishedObject(_ expected: CameraFile, _ actual: CameraFile) -> Bool {
        expected.id == actual.id && expected.storageID == actual.storageID && expected.storageIDs == actual.storageIDs
            && expected.format == actual.format && expected.fileName == actual.fileName
            && expected.captureDate == actual.captureDate && expected.size == actual.size
            && expected.objectParentHandle == actual.objectParentHandle
    }

    static func matchesFreshObject(_ expected: CameraFile, _ fresh: CameraFile) -> Bool {
        isValid(expected, directSTA: false) && isValid(fresh, directSTA: false)
            && samePublishedObject(expected, fresh)
    }

    static func reportedSlot(_ storage: UInt32) -> UInt32? {
        let physical = storage >> 16
        let logical = storage & 0xFFFF
        if (1...2).contains(physical) { return physical }
        return physical == 0 && (1...2).contains(logical) ? logical : nil
    }

    static func samePrefix(_ cached: Data, _ fresh: Data) -> Bool {
        let count = min(cached.count, fresh.count, 4096)
        return count >= 256 && cached.prefix(count) == fresh.prefix(count)
    }

    static func matchesSTADate(_ expected: String?, _ fresh: String?, indexed: Bool) -> Bool {
        guard let expected, let fresh, !expected.isEmpty, !fresh.isEmpty else { return false }
        if expected == fresh { return true }
        guard indexed else { return false }
        let format = DateFormatter()
        format.locale = Locale(identifier: "en_US_POSIX")
        format.timeZone = TimeZone(secondsFromGMT: 0)
        format.dateFormat = "yyyyMMdd'T'HHmmss"
        func parse(_ string: String) -> Date? {
            let prefix = String(string.prefix(15))
            guard let value = format.date(from: prefix), format.string(from: value) == prefix else { return nil }
            return value
        }
        guard let lhs = parse(expected), let rhs = parse(fresh) else { return false }
        return abs(lhs.timeIntervalSince(rhs)) <= 10
    }

    static func singleProperty(_ data: Data, handle: UInt32, property: UInt16, type: UInt16) -> Data? {
        var reader = PTPDataReader(data)
        guard reader.readUInt32() == 1, reader.readUInt32() == handle,
              reader.readUInt16() == property, reader.readUInt16() == type, reader.remaining > 0 else { return nil }
        return Data(data.dropFirst(reader.offset))
    }
}

enum PreviewPhotoDeleteOutcome: Equatable {
    case allDeleted
    case keepOpen(survivor: CameraFile?, hint: String)
    case dismiss(hint: String)

    static func resolve(displayed: CameraFile, targets: [PreviewPhotoDeleteTarget],
                        results: [PreviewPhotoDeleteResult], localize: (String) -> String) -> Self {
        func keep(_ key: String) -> Self { .keepOpen(survivor: nil, hint: localize(key)) }
        guard !results.isEmpty, targets.count == results.count else { return keep("preview_delete_failed") }
        if results.allSatisfy({ $0 == .deleted }) { return .allDeleted }
        if results.count == 1 {
            switch results[0] {
            case .unconfirmed: return keep("preview_delete_unconfirmed")
            case .unconfirmedTransportLost: return .dismiss(hint: localize("preview_delete_unconfirmed"))
            case .busy: return keep("preview_delete_busy")
            default: return keep("preview_delete_failed")
            }
        }
        if results.allSatisfy({ $0 == .busy }) { return keep("preview_delete_busy") }
        if results.allSatisfy({ $0 == .changed || $0 == .transportLost }) { return keep("preview_delete_failed") }
        let hint = zip(targets, results).compactMap { target, result -> String? in
            guard let slot = target.slot else { return nil }
            let key: String
            switch result {
            case .deleted: key = "preview_delete_copy_deleted"
            case .rejected: key = "preview_delete_copy_failed"
            case .unconfirmed, .unconfirmedTransportLost: key = "preview_delete_copy_unknown"
            default: key = "preview_delete_copy_not_sent"
            }
            return String(format: localize("filter_storage_slot"), Int(slot)) + " " + localize(key)
        }.joined(separator: "  ·  ")
        if results.contains(.unconfirmedTransportLost) { return .dismiss(hint: hint) }
        let displayedWasDeleted = zip(targets, results).contains { $0.file.id == displayed.id && $1 == .deleted }
        let survivor = displayedWasDeleted ? zip(targets, results).first { $0.1 != .deleted }?.0.file : nil
        return .keepOpen(survivor: survivor, hint: hint)
    }
}

/// DebugPhotoGenerationProbePanel keeps a bounded report for sharing after
/// an attempt. The report omits filenames, handles, and camera serial numbers.
enum PreviewPhotoDeleteDiagnostics {
    struct Attempt: Sendable {
        #if DEBUG
        let number: Int
        let started: ContinuousClock.Instant
        #endif

        func record(_ event: String) {
            #if DEBUG
            let elapsed = started.duration(to: .now).components
            let ms = elapsed.seconds * 1000 + elapsed.attoseconds / 1_000_000_000_000_000
            buffer.append("#\(number) +\(ms)ms \(event)")
            #endif
        }
    }

    static func begin(_ summary: String) -> Attempt {
        #if DEBUG
        let attempt = Attempt(number: buffer.next(), started: .now)
        attempt.record(summary)
        return attempt
        #else
        return Attempt()
        #endif
    }

    #if DEBUG
    private static let buffer = Buffer()

    static func report() -> String {
        reportLines(buffer.snapshot()).joined(separator: "\n")
    }

    static func reportLines(_ lines: [String]) -> [String] {
        lines.isEmpty ? ["暂无删除诊断。请在照片预览中操作一次后返回查看。"] : lines
    }

    static func updates() -> AsyncStream<[String]> { buffer.updates() }

    static func clear() { buffer.clear() }

    private final class Buffer: @unchecked Sendable {
        private let lock = NSLock()
        private var sequence = 0
        private var lines: [String] = []
        private var observers: [UUID: AsyncStream<[String]>.Continuation] = [:]
        func next() -> Int { lock.withLock { sequence += 1; return sequence } }
        func snapshot() -> [String] { lock.withLock { lines } }
        func clear() {
            lock.withLock {
                lines.removeAll()
                publish()
            }
        }
        func append(_ line: String) {
            lock.withLock {
                lines.append(line)
                if lines.count > 120 { lines.removeFirst(lines.count - 120) }
                publish()
            }
        }

        func updates() -> AsyncStream<[String]> {
            let (stream, continuation) = AsyncStream<[String]>.makeStream(bufferingPolicy: .bufferingNewest(1))
            let id = UUID()
            continuation.onTermination = { [weak self] _ in self?.removeObserver(id) }
            lock.withLock {
                observers[id] = continuation
                continuation.yield(lines)
            }
            return stream
        }

        private func publish() {
            for continuation in observers.values { continuation.yield(lines) }
        }

        private func removeObserver(_ id: UUID) {
            lock.withLock { observers[id] = nil }
        }
    }
    #endif
}
