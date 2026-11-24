import Foundation
import CryptoKit

/// Android File.nameWithoutExtension splits the display name as text. A
/// file URL can decompose Unicode before the name reaches the matcher.
func photoEffectSourceStem(_ name: String) -> String {
    let leaf = (name as NSString).lastPathComponent
    let scalars = leaf.unicodeScalars
    guard let dot = scalars.lastIndex(of: ".") else { return leaf }
    return String(scalars[..<dot])
}

private func jvmPhotoEffectCaseKey(_ name: String) -> String {
    // JVM Unicode case-insensitive matching treats dotted and dotless I
    // as equivalent, including when the device language is not Turkish.
    name.replacingOccurrences(of: "İ", with: "i").replacingOccurrences(of: "ı", with: "i")
}

func photoEffectNamesEqualIgnoringCase(_ lhs: String, _ rhs: String) -> Bool {
    lhs.utf16.count == rhs.utf16.count &&
        jvmPhotoEffectCaseKey(lhs).caseInsensitiveCompare(jvmPhotoEffectCaseKey(rhs)) == .orderedSame
}

/// Android PhotoFrameExporter: short visible names, exact recipe in JPEG APP15.
/// Preserve old identities only where the rendered layout is unchanged.
func photoEffectOutputName(sourceName: String, settings: PhotoEffectsSettings) -> String {
    let decoration = settings.photoFrameEnabled ? (settings.photoFrameBorderEnabled ? "_f" : (settings.watermark.enabled ? "_w" : "")) : ""
    let suffix = decoration + (settings.photoFilterEnabled && settings.selectedFilter != nil ? "_e" : "") + (settings.photoGrain.isEnabled ? "_g" : "")
    let stem = photoEffectSourceStem(sourceName)
    return "\(stem)\(suffix.isEmpty ? "_e" : suffix).jpg"
}

func photoEffectOutputIdentity(sourceName: String, settings: PhotoEffectsSettings,
                               renderedPlace: PhotoFramePlace? = nil) -> String {
    var value = androidPhotoFrameOutputName(sourceName: sourceName, settings: settings).lowercased()
    if settings.photoGrain.isEnabled {
        value += "\0grain-v=1\0i=\(settings.photoGrain.normalizedIntensity)\0seed=\(photoGrainSeed(sourceName))"
        if settings.photoGrain.style != .fine { value += "\0style=\(settings.photoGrain.style.rawValue)" }
    }
    if settings.usesRenderedPlaceIdentity {
        let city = settings.metadata.showCity ? trimmedAndroidPhotoEffectText(renderedPlace?.city ?? "") : ""
        let region = settings.metadata.showRegion ? trimmedAndroidPhotoEffectText(renderedPlace?.region ?? "") : ""
        // Kotlin String.length counts UTF-16 units, not Swift graphemes.
        value += "\0place-v=1\0city=\(city.utf16.count):\(city)\0region=\(region.utf16.count):\(region)"
    }
    return SHA256.hash(data: Data(value.utf8)).map { String(format: "%02x", $0) }.joined()
}

/// Android hasPhotoEffectOutput: legacy names can prove a match only when
/// neither grain nor rendered place text is part of the recipe.
struct PhotoEffectOutputMatch: Sendable {
    private static let shortOutputPattern =
        #"_(?:(?:f|w)(?:_e)?(?:_g)?|e(?:_g)?|g)(?: \([0-9]+\)|_[0-9]+)?\.jpe?g$"#
    private static let legacyOutputPattern: String = {
        let presets = PhotoFramePreset.allCases.map {
            NSRegularExpression.escapedPattern(for: androidFramePresetSuffix($0))
        }.joined(separator: "|")
        return "(?:_frame_(?:\(presets))|_watermark|_filter)" +
            #"(?:_w[0-9a-f]{12})?(?:_f[0-9a-f]{8}i[0-9]{1,3})?(?: \([0-9]+\)|_[0-9]+)?\.jpe?g$"#
    }()

    /// A short suffix by itself is also a valid camera filename.
    static func isEffectOutput(name: String, readIdentity: () throws -> String?) rethrows -> Bool {
        if name.range(of: legacyOutputPattern, options: [.regularExpression, .caseInsensitive]) != nil { return true }
        guard requiresIdentityToClassify(name: name) else { return false }
        return try readIdentity() != nil
    }

    static func requiresIdentityToClassify(name: String) -> Bool {
        name.range(of: shortOutputPattern, options: [.regularExpression, .caseInsensitive]) != nil
    }

    private struct Pattern: Sendable {
        let expression: NSRegularExpression
        let stemScalars: Int
    }

    private let legacy: Pattern?
    private let short: Pattern?
    let identity: String

    init(sourceName: String, settings: PhotoEffectsSettings, renderedPlace: PhotoFramePlace?) {
        legacy = settings.photoGrain.isEnabled || settings.usesRenderedPlaceIdentity ? nil
            : Self.pattern(androidPhotoFrameOutputName(sourceName: sourceName, settings: settings))
        short = Self.pattern(photoEffectOutputName(sourceName: sourceName, settings: settings))
        identity = photoEffectOutputIdentity(sourceName: sourceName, settings: settings, renderedPlace: renderedPlace)
    }

    func matchesLegacyName(_ name: String) -> Bool { Self.matches(name, legacy) }
    func matchesShortName(_ name: String) -> Bool { Self.matches(name, short) }

    func matchesIdentity(_ candidate: String?) -> Bool {
        candidate?.caseInsensitiveCompare(identity) == .orderedSame
    }

    private static func pattern(_ name: String) -> Pattern? {
        let source = photoEffectSourceStem(name)
        let stem = NSRegularExpression.escapedPattern(for: jvmPhotoEffectCaseKey(source))
        let ext = NSRegularExpression.escapedPattern(for: String(name.dropFirst(source.count + 1)))
        guard let expression = try? NSRegularExpression(
            pattern: "^(" + stem + #")(?: \([0-9]+\)|_[0-9]+)?\."# + ext + "$",
            options: .caseInsensitive
        ) else { return nil }
        return Pattern(expression: expression, stemScalars: source.unicodeScalars.count)
    }

    private static func matches(_ name: String, _ pattern: Pattern?) -> Bool {
        guard let pattern else { return false }
        let name = jvmPhotoEffectCaseKey(name)
        // Kotlin Regex.matches consumes the full filename; ICU's $ alone
        // can also match immediately before a terminal newline.
        let full = NSRange(name.startIndex..., in: name)
        guard let match = pattern.expression.firstMatch(in: name, range: full), match.range == full else { return false }
        // ICU may match a multi-scalar fold (ß/SS); the JVM literal does not.
        return (name as NSString).substring(with: match.range(at: 1)).unicodeScalars.count == pattern.stemScalars
    }
}

enum PhotoEffectIdentityJPEG {
    private static let magic = Data("ZTransfer.PhotoEffectIdentity\0v1\0".utf8)
    private static let maximumHeaderBytes = 4 * 1024 * 1024

    private static func valid(_ identity: String) -> Bool {
        identity.utf8.count == 64 && identity.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) }
    }

    static func inserting(_ identity: String, into jpeg: Data) -> Data? {
        guard valid(identity), jpeg.count >= 4 else { return nil }
        // Data's starting index need not be zero (callers may pass a slice).
        let bytes = jpeg.prefix(6).map { $0 }
        guard bytes[0] == 0xff, bytes[1] == 0xd8 else { return nil }
        var offset = 2
        if bytes[2] == 0xff, bytes[3] == 0xe0 {
            guard bytes.count == 6 else { return nil }
            let length = Int(bytes[4]) * 256 + Int(bytes[5])
            guard length >= 2, length <= jpeg.count - 4 else { return nil }
            offset = 4 + length
        }
        let payload = magic + Data(identity.utf8)
        let length = payload.count + 2
        let segment = Data([0xff, 0xef, UInt8(length >> 8), UInt8(length & 255)]) + payload
        var result = Data(jpeg)
        result.insert(contentsOf: segment, at: offset)
        return result
    }

    /// Android readOutputIdentity treats inaccessible files as unmatched,
    /// while cancellation still stops the enclosing lookup.
    static func read(from url: URL) throws -> String? {
        try Task.checkCancellation()
        do {
            let file = try FileHandle(forReadingFrom: url)
            defer { try? file.close() }
            return try read { try file.read(upToCount: $0) ?? Data() }
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            try Task.checkCancellation()
            return nil
        }
    }

    static func read(using source: (Int) throws -> Data) throws -> String? {
        var reader = HeaderReader()
        while reader.remainingBytes > 0 {
            try Task.checkCancellation()
            let requested = min(8 * 1024, reader.remainingBytes)
            let bytes = try source(requested)
            guard !bytes.isEmpty, bytes.count <= requested else { return nil }
            if case .finished(let identity) = reader.consume(bytes) { return identity }
        }
        return nil
    }

    /// Read the same bounded header from disk or PhotoKit callbacks. Only a
    /// possible APP15 identity payload is retained across chunks.
    struct HeaderReader {
        enum Progress { case needsData, finished(String?) }
        private enum State {
            case startPrefix, startMarker, segmentPrefix, segmentMarker
            case lengthHigh(UInt8), lengthLow(marker: UInt8, high: UInt8)
            case payload(length: Int, readsIdentity: Bool)
            case finished(String?)
        }
        private var state: State = .startPrefix
        private var identityPayload = Data()
        private(set) var remainingBytes = maximumHeaderBytes

        mutating func consume(_ bytes: Data) -> Progress {
            if case .finished(let identity) = state { return .finished(identity) }
            var cursor = bytes.startIndex
            let end = cursor + min(bytes.count, remainingBytes)
            while cursor < end {
                if case let .payload(length, readsIdentity) = state {
                    let count = min(length, end - cursor)
                    if readsIdentity {
                        // The provider may release the chunk when its callback returns.
                        bytes[cursor..<cursor + count].withUnsafeBytes { identityPayload.append(contentsOf: $0) }
                    }
                    cursor += count
                    remainingBytes -= count
                    if count < length {
                        state = .payload(length: length - count, readsIdentity: readsIdentity)
                    } else if readsIdentity, identityPayload.starts(with: magic) {
                        let identity = String(data: identityPayload.dropFirst(magic.count), encoding: .ascii)
                        return finish(identity.flatMap { valid($0) ? $0 : nil })
                    } else {
                        identityPayload.removeAll(keepingCapacity: true)
                        state = .segmentPrefix
                    }
                    continue
                }
                let byte = bytes[cursor]
                cursor += 1
                remainingBytes -= 1
                switch state {
                case .startPrefix:
                    guard byte == 0xff else { return finish(nil) }
                    state = .startMarker
                case .startMarker:
                    guard byte == 0xd8 else { return finish(nil) }
                    state = .segmentPrefix
                case .segmentPrefix:
                    guard byte == 0xff else { return finish(nil) }
                    state = .segmentMarker
                case .segmentMarker:
                    switch byte {
                    case 0xff: continue
                    case 0x01, 0xd0...0xd7: state = .segmentPrefix
                    case 0xda, 0xd8, 0xd9, 0..<0xc0: return finish(nil)
                    default: state = .lengthHigh(byte)
                    }
                case let .lengthHigh(marker):
                    state = .lengthLow(marker: marker, high: byte)
                case let .lengthLow(marker, high):
                    let length = Int(high) * 256 + Int(byte) - 2
                    guard length >= 0, length <= remainingBytes else { return finish(nil) }
                    let readsIdentity = marker == 0xef && length == magic.count + 64
                    state = length == 0 ? .segmentPrefix : .payload(length: length, readsIdentity: readsIdentity)
                case .finished(let identity): return .finished(identity)
                case .payload: preconditionFailure("Payload is consumed before marker parsing")
                }
            }
            return remainingBytes == 0 ? finish(nil) : .needsData
        }

        private mutating func finish(_ identity: String?) -> Progress {
            state = .finished(identity)
            return .finished(identity)
        }
    }
}
