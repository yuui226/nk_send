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
    let issue: String?
    let context: String

    init(targets: [PreviewPhotoDeleteTarget], supported: Bool, issue: String? = nil, context: String = "") {
        self.targets = targets
        self.supported = supported
        self.issue = issue
        self.context = context
    }

    static let unavailable = Self(targets: [], supported: false, issue: "delete-target-unresolved")
}

enum PreviewPhotoDelete {
    static let operation: UInt16 = 0x100B
    static let timeout: UInt64 = 5_000_000_000
    static let ptpFormatUndefined: UInt16 = 0x3000
    static let dualCardBackupDateToleranceSeconds: Int64 = 4
    private static let deletableExtensions: Set<String> = [".jpg", ".png", ".nef", ".heif", ".heic", ".tiff"]

    static func canonicalExtension(_ value: String) -> String {
        switch value {
        case ".jpeg": ".jpg"
        case ".tif": ".tiff"
        case ".heic", ".hif": ".heif"
        default: value
        }
    }

    static func extensionForFormat(_ value: UInt16) -> String {
        canonicalExtension(CameraFile.defaultExtension(for: value))
    }

    /// Nikon ObjectInfo reports vendor formats such as NEF on Z5 II as Undefined (0x3000), not only 0xB10x.
    /// HEIF has no generic table entry; 0x3808 is the STA direct code from `staDirectDeleteFormatCode`.
    static func deleteFormatMatchesExtension(_ format: UInt16, extension ext: String) -> Bool {
        switch ext {
        case ".nef":
            return format == ptpFormatUndefined || CameraFile.defaultExtension(for: format) == ".nef"
        case ".heif":
            return format == ptpFormatUndefined || format == 0x3808
        default:
            return extensionForFormat(format) == ext
        }
    }

    static func targetIssue(_ file: CameraFile, directSTA: Bool) -> String? {
        guard file.storageIDs.count == 1, let storage = file.storageIDs.first else {
            return "storage-count=\(file.storageIDs.count)"
        }
        guard file.id != 0, file.id != .max else { return "invalid-handle" }
        guard storage != 0, storage != .max else { return "invalid-storage" }
        if !directSTA, file.objectParentHandle != nil, file.storageID != storage {
            return "stamp-storage-mismatch"
        }
        guard file.size > 0, file.size < UInt64(UInt32.max) else { return "invalid-size" }
        guard !file.fileName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return "missing-filename" }
        guard file.captureDate?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false else {
            return "missing-capture-date"
        }
        let ext = canonicalExtension(file.fileExtension)
        guard deletableExtensions.contains(ext) else { return "unsupported-extension" }
        if !directSTA {
            if file.objectParentHandle == nil { return "missing-object-stamp" }
            if !deleteFormatMatchesExtension(file.format, extension: ext) { return "format-extension-mismatch" }
        }
        return nil
    }

    static func isValid(_ file: CameraFile, directSTA: Bool) -> Bool {
        targetIssue(file, directSTA: directSTA) == nil
    }

    static func samePublishedObject(_ expected: CameraFile, _ actual: CameraFile) -> Bool {
        expected.id == actual.id && expected.storageID == actual.storageID && expected.storageIDs == actual.storageIDs
            && expected.format == actual.format && expected.fileName == actual.fileName
            && expected.captureDate == actual.captureDate && expected.size == actual.size
            && expected.objectParentHandle == actual.objectParentHandle
    }

    static func identityIssue(expected: CameraFile, fresh: CameraFile?) -> String? {
        guard let fresh else { return "no-photo" }
        let expectedHasObjectStamp = expected.objectParentHandle != nil
        if let issue = targetIssue(expected, directSTA: !expectedHasObjectStamp) { return "expected-\(issue)" }
        if let issue = targetIssue(fresh, directSTA: false) { return "fresh-\(issue)" }
        guard let expectedStorage = expected.storageIDs.first, expected.storageIDs.count == 1,
              let freshStorage = fresh.storageIDs.first, fresh.storageIDs.count == 1 else {
            return "storage-mismatch"
        }
        // Some STA catalogs enumerate an aggregate ID; fresh metadata supplies the concrete store.
        let matchesStorage = expectedStorage == freshStorage ||
            (!expectedHasObjectStamp && (expectedStorage & 0xFFFF) == 0 &&
             (freshStorage & 0xFFFF_0000) == expectedStorage)
        guard fresh.objectParentHandle != nil else { return "incomplete-fresh-stamp" }
        if expectedHasObjectStamp, expected.objectParentHandle != fresh.objectParentHandle { return "parent-mismatch" }
        if expectedHasObjectStamp, expected.format != fresh.format { return "format-mismatch" }
        if !matchesStorage { return "storage-mismatch" }
        if expected.id != fresh.id { return "handle-mismatch" }
        if expected.fileName != fresh.fileName { return "filename-mismatch" }
        if expected.size != fresh.size { return "size-mismatch" }
        if expected.captureDate != fresh.captureDate { return "capture-date-mismatch" }
        return nil
    }

    static func matchesFreshObject(_ expected: CameraFile, _ fresh: CameraFile) -> Bool {
        identityIssue(expected: expected, fresh: fresh) == nil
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

    static func parseCompactCaptureEpochSeconds(_ value: String) -> Int64? {
        let bytes = Array(value.utf8)
        guard bytes.count >= 15, bytes[8] == UInt8(ascii: "T") else { return nil }
        func digits(_ start: Int, _ count: Int) -> Int? {
            var total = 0
            for index in start..<(start + count) {
                let byte = bytes[index]
                guard byte >= UInt8(ascii: "0"), byte <= UInt8(ascii: "9") else { return nil }
                total = total * 10 + Int(byte - UInt8(ascii: "0"))
            }
            return total
        }
        guard let year = digits(0, 4), let month = digits(4, 2), let day = digits(6, 2),
              let hour = digits(9, 2), let minute = digits(11, 2), let second = digits(13, 2) else { return nil }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 0)!
        var components = DateComponents()
        components.year = year
        components.month = month
        components.day = day
        components.hour = hour
        components.minute = minute
        components.second = second
        guard let date = calendar.date(from: components) else { return nil }
        let check = calendar.dateComponents([.year, .month, .day, .hour, .minute, .second], from: date)
        guard check.year == year, check.month == month, check.day == day,
              check.hour == hour, check.minute == minute, check.second == second else { return nil }
        return Int64(date.timeIntervalSince1970.rounded(.towardZero))
    }

    /// 双卡备份写入 FAT32 时可能跨过 2 秒时间戳边界；在文件名与精确字节大小一致的前提下，
    /// 允许两张卡的 captureDate 存在 4 秒以内的写入偏差。
    static func dualCardBackupDatesMatch(_ first: String?, _ second: String?) -> Bool {
        if first == second { return true }
        guard let first, let second,
              !first.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              !second.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              let lhs = parseCompactCaptureEpochSeconds(first),
              let rhs = parseCompactCaptureEpochSeconds(second) else { return false }
        return abs(lhs - rhs) <= dualCardBackupDateToleranceSeconds
    }

    static func isDualCardBackupCopy(_ first: CameraFile, _ second: CameraFile) -> Bool {
        first.fileName == second.fileName &&
            first.size == second.size &&
            dualCardBackupDatesMatch(first.captureDate, second.captureDate)
    }

    static func logicalBucketKey(_ file: CameraFile) -> String {
        "\(file.fileName)|\(file.size)"
    }

    /// Pure synchronous mirror of Android `previewBackupCopy`: binds each
    /// dual-card logical row to one concrete card copy before opening preview.
    static func backupCopies(for rows: [CameraFile], selectedStorage: Set<UInt32>?) -> [UInt32: CameraFile] {
        var copies: [UInt32: CameraFile] = [:]
        for row in rows where !row.backupCopies.isEmpty {
            let matches = row.backupCopies.filter { file in
                if let selectedStorage {
                    return file.storageIDs.count == 1 && !file.storageIDs.isDisjoint(with: selectedStorage)
                }
                return file.id == row.id
            }
            if matches.count == 1 { copies[row.id] = matches[0] }
        }
        return copies
    }

    static func matchesSTADate(_ expected: String?, _ fresh: String?, indexed: Bool) -> Bool {
        guard let expected, let fresh,
              !expected.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              !fresh.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return false }
        if expected == fresh { return true }
        guard indexed else { return false }
        guard let lhs = parseCompactCaptureEpochSeconds(expected),
              let rhs = parseCompactCaptureEpochSeconds(fresh) else { return false }
        return abs(lhs - rhs) <= 10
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

    /// Catalog-order evidence shares the delete log so testers export a single file.
    static func note(_ event: String) {
        #if DEBUG
        buffer.appendDeduplicated("[scan] \(event)")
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
        func appendDeduplicated(_ line: String) {
            lock.withLock {
                guard lines.last != line else { return }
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
