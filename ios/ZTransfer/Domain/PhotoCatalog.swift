import Foundation

struct PhotoDaySection: Identifiable, Equatable, Sendable {
    let day: String
    let files: [CameraFile]
    var id: String { day }
}

struct BurstPhotoGroup: Identifiable, Equatable, Sendable {
    let id: String
    let files: [CameraFile]
}

struct PublishedPhotoIdentity: Hashable {
    let fileName: String
    let size: UInt64
    let captureDate: String?

    init(_ file: CameraFile) {
        fileName = file.fileName
        size = file.size
        captureDate = file.captureDate
    }
}

/// Dates whose visible logical photos disappeared in an authoritative camera
/// update. A surviving dual-card alias changes the session handle only and is
/// therefore deliberately excluded, matching Android's
/// `publishedCameraRemovalDates`.
func publishedCameraRemovalDays(
    previous: [CameraFile],
    current: [CameraFile]
) -> Set<String> {
    guard !previous.isEmpty else { return [] }
    let currentHandles = Set(current.map(\.id))
    let missing = previous.filter { !currentHandles.contains($0.id) }
    guard !missing.isEmpty else { return [] }
    let currentIdentities = Set(current.map(PublishedPhotoIdentity.init))
    return Set(missing.compactMap { file -> String? in
        guard !currentIdentities.contains(PublishedPhotoIdentity(file)) else { return nil }
        guard let captureDate = file.captureDate, captureDate.count >= 8 else {
            return PhotoCatalogGrouping.unknownDay
        }
        return String(captureDate.prefix(8))
    })
}

/// Keeps an expanded burst expanded when an authoritative camera deletion
/// changes the derived group id. Android matches successor groups by the
/// surviving logical file identity, not by the session-local object handle.
func reconciledExpandedBurstIDs(
    previousGroups: [BurstPhotoGroup],
    currentGroups: [BurstPhotoGroup],
    expandedIDs: Set<String>
) -> Set<String> {
    guard !expandedIDs.isEmpty, !currentGroups.isEmpty else { return [] }
    let currentIDs = Set(currentGroups.map(\.id))
    var reconciled = expandedIDs.intersection(currentIDs)
    guard previousGroups != currentGroups else { return reconciled }
    let previouslyExpanded = previousGroups.filter { expandedIDs.contains($0.id) }
    guard !previouslyExpanded.isEmpty else { return reconciled }

    var successorsByIdentity: [PublishedPhotoIdentity: [String]] = [:]
    for group in currentGroups {
        for file in group.files {
            successorsByIdentity[PublishedPhotoIdentity(file), default: []].append(group.id)
        }
    }
    for group in previouslyExpanded {
        for file in group.files {
            for groupID in successorsByIdentity[PublishedPhotoIdentity(file)] ?? [] {
                reconciled.insert(groupID)
            }
        }
    }
    return reconciled
}

/// Paging model used by the Android preview: a collapsed burst occupies one
/// page and its members are inserted only after the user explicitly expands it.
/// Keeping this separate from the flat camera catalog prevents preview paging
/// from silently changing list order or transfer selection.
enum PhotoPreviewEntry: Identifiable, Equatable, Sendable {
    case photo(CameraFile, burstID: String? = nil)
    case burst(BurstPhotoGroup)

    var id: String {
        switch self {
        case .photo(let file, _): return "photo_\(file.id)"
        case .burst(let group): return "preview_burst_\(group.id)"
        }
    }

    var file: CameraFile? {
        guard case .photo(let value, _) = self else { return nil }
        return value
    }

    var burstID: String? {
        guard case .photo(_, let value) = self else { return nil }
        return value
    }
}

struct PhotoPreviewRemoval {
    struct Destination {
        let originalIndex: Int
        let remainingIndex: Int
        let entry: PhotoPreviewEntry
    }

    let entries: [PhotoPreviewEntry]
    let destination: Destination?
}

/// Camera deletion retains the closest usable page, preferring the right.
func photoPreviewRemovingPhoto(_ entries: [PhotoPreviewEntry], at deletedIndex: Int) -> PhotoPreviewRemoval {
    guard entries.indices.contains(deletedIndex), case .photo(let deleted, let groupID) = entries[deletedIndex] else {
        return .init(entries: entries, destination: nil)
    }
    var indices: [Int] = []
    let remaining = entries.enumerated().compactMap { index, entry -> PhotoPreviewEntry? in
        guard entry.id != entries[deletedIndex].id else { return nil }
        if case .burst(let group) = entry, group.id == groupID {
            let members = group.files.filter { $0.id != deleted.id }
            guard members.count >= 2 else { return nil }
            indices.append(index)
            return .burst(.init(id: group.id, files: members))
        }
        indices.append(index)
        return entry
    }
    let nextIndex = indices.firstIndex { $0 > deletedIndex } ?? indices.lastIndex { $0 < deletedIndex }
    let destination = nextIndex.map {
        PhotoPreviewRemoval.Destination(originalIndex: indices[$0], remainingIndex: $0, entry: remaining[$0])
    }
    return .init(entries: remaining, destination: destination)
}

/// A review page represents a capture, while its preferred JPEG handle can
/// arrive later. Keep the page/gesture identity separate from the I/O handle.
struct PhotoPreviewPage: Identifiable {
    let id: String
    let index: Int
    let entry: PhotoPreviewEntry
}

func photoPreviewPages(_ entries: [PhotoPreviewEntry], reviewPhotos: [RemoteReviewPhoto] = []) -> [PhotoPreviewPage] {
    var captureByHandle: [UInt32: UInt32] = [:]
    for photo in reviewPhotos {
        for file in photo.files { captureByHandle[file.id] = photo.id }
    }
    return photoPreviewPages(entries, captureByHandle: captureByHandle)
}

func photoPreviewPages(_ entries: [PhotoPreviewEntry], captureByHandle: [UInt32: UInt32]) -> [PhotoPreviewPage] {
    return entries.enumerated().map { index, entry in
        let identity = entry.file.flatMap { captureByHandle[$0.id] }.map { "review_\($0)" } ?? entry.id
        return PhotoPreviewPage(id: identity, index: index, entry: entry)
    }
}

/// Android bounds preview-only image state to the current page plus two pages
/// on either side. Collection pages do not own a high-resolution bitmap.
func retainedPhotoPreviewIDs(
    entries: [PhotoPreviewEntry],
    currentIndex: Int,
    radius: Int = 2
) -> Set<UInt32> {
    guard !entries.isEmpty, entries.indices.contains(currentIndex), radius >= 0 else { return [] }
    let lower = max(entries.startIndex, currentIndex - radius)
    let upper = min(entries.index(before: entries.endIndex), currentIndex + radius)
    return Set(entries[lower...upper].compactMap { $0.file?.id })
}

/// Neighbor FHD prefetch is deliberately serial and follows Android's order:
/// previous page first, then next page. Collection pages remain in the page
/// sequence but are ignored by the loader because they have no single file.
func neighboringPhotoPreviewIndices(entries: [PhotoPreviewEntry], currentIndex: Int) -> [Int] {
    guard entries.indices.contains(currentIndex) else { return [] }
    return [currentIndex - 1, currentIndex + 1].filter(entries.indices.contains)
}

/// Android's preview pager composes one page beyond the viewport. Farther
/// pages stay in the model so indices remain stable, without a photo view.
func photoPreviewPageIsMounted(itemIndex: Int, currentIndex: Int, radius: Int = 1) -> Bool {
    radius >= 0 && abs(itemIndex - currentIndex) <= radius
}

/// Pages hosted while a collapsed collection inserts its members and slides
/// onto the first photo: everything up to and including that photo. The rest
/// of the burst stays in the model, but putting it in the pager during the
/// 205ms slide keeps moving the destination frame.
func photoPreviewExpandSlidePageCount(collectionIndex: Int) -> Int {
    collectionIndex + 2
}

/// A page inserted into TabView can report a stacked or zero frame for several
/// layouts. Sliding toward that measurement stays put, then the final selection
/// change snaps the photo into place. Use the real center only when it already
/// sits about one page away.
func photoPreviewSlideTarget(measuredCenter: CGFloat?, expectedCenter: CGFloat, pageWidth: CGFloat) -> CGFloat {
    guard pageWidth > 0, let measuredCenter, abs(measuredCenter - expectedCenter) <= pageWidth * 0.25 else {
        return expectedCenter
    }
    return measuredCenter
}

/// Reproduces Android's initial preview item list.  Only the first member of a
/// recognized burst becomes the collection page; all other files retain their
/// catalog order and non-burst photos remain independent pages.
func collapsedPhotoPreviewEntries(files: [CameraFile], burstIDByFile: [UInt32: String]? = nil) -> [PhotoPreviewEntry] {
    let burstIDs = burstIDByFile ?? PhotoCatalogGrouping.bursts(in: files).reduce(into: [:]) { result, group in
        for file in group.files { result[file.id] = group.id }
    }
    let visibleGroups = visiblePhotoBurstMembers(files: files, burstIDs: burstIDs)
    var collected = Set<String>()
    var result: [PhotoPreviewEntry] = []
    result.reserveCapacity(files.count)
    for file in files {
        guard let id = burstIDs[file.id], let members = visibleGroups[id], members.count >= 2 else {
            result.append(.photo(file, burstID: burstIDs[file.id])); continue
        }
        guard collected.insert(id).inserted else { continue }
        result.append(.burst(BurstPhotoGroup(id: id, files: members)))
    }
    return result
}

/// Immutable opening state shared by the real preview and its functional tests.
/// Expanding a collection here never changes the list's expansion state.
struct PhotoPreviewOpeningSnapshot {
    let entries: [PhotoPreviewEntry]
    let index: Int

    init(entries: [PhotoPreviewEntry], index: Int) {
        self.entries = entries
        self.index = index
    }

    init(files: [CameraFile], burstIDByFile: [UInt32: String], collapseBursts: Bool,
         expandedBurstIDs: Set<String>, selectedFileID: UInt32?) {
        let collapsed = collapseBursts
            ? collapsedPhotoPreviewEntries(files: files, burstIDByFile: burstIDByFile)
            : files.map { PhotoPreviewEntry.photo($0, burstID: burstIDByFile[$0.id]) }
        var entries: [PhotoPreviewEntry] = []
        entries.reserveCapacity(collapsed.count)
        for entry in collapsed {
            entries.append(entry)
            if case .burst(let group) = entry, expandedBurstIDs.contains(group.id) {
                entries.append(contentsOf: group.files.map { .photo($0, burstID: group.id) })
            }
        }
        self.entries = entries
        let selected = selectedFileID ?? files.first?.id
        index = selected.flatMap { id in entries.firstIndex { $0.file?.id == id } } ?? 0
    }
}

/// Data projection only, owned independently by each list/review entry point.
/// It never owns paging, drafts, loading or gesture state. Opening and current
/// pages use separate keys because Android freezes the ordinary opening set.
final class PhotoPreviewProjectionCache {
    private struct OpeningInput: Equatable {
        let files: [CameraFile]
        let burstIDs: [UInt32: String]
        let collapse: Bool
        let expanded: Set<String>
    }
    struct Pages {
        let values: [PhotoPreviewPage]
        let loadIDs: [String]
        let indexByID: [String: Int]

        init(values: [PhotoPreviewPage], loadIDs: [String]) {
            self.values = values
            self.loadIDs = loadIDs
            indexByID = Dictionary(values.map { ($0.id, $0.index) }, uniquingKeysWith: { first, _ in first })
        }
    }
    private var openingInput: OpeningInput?
    private var openingEntries: [PhotoPreviewEntry] = []
    private var indexByHandle: [UInt32: Int] = [:]
    private var entries: [PhotoPreviewEntry]?
    private var captures: [UInt32: UInt32] = [:]
    private var pageValue = Pages(values: [], loadIDs: [])
    #if DEBUG
    private(set) var openingBuildCount = 0
    private(set) var pageBuildCount = 0
    #endif

    func opening(files: [CameraFile], burstIDByFile: [UInt32: String], collapseBursts: Bool,
                 expandedBurstIDs: Set<String>, selectedFileID: UInt32?) -> PhotoPreviewOpeningSnapshot {
        let next = OpeningInput(files: files, burstIDs: burstIDByFile, collapse: collapseBursts, expanded: expandedBurstIDs)
        if openingInput != next {
            openingEntries = PhotoPreviewOpeningSnapshot(files: files, burstIDByFile: burstIDByFile,
                collapseBursts: collapseBursts, expandedBurstIDs: expandedBurstIDs, selectedFileID: nil).entries
            indexByHandle.removeAll(keepingCapacity: true)
            for (index, entry) in openingEntries.enumerated() {
                if let file = entry.file, indexByHandle[file.id] == nil { indexByHandle[file.id] = index }
            }
            openingInput = next
            #if DEBUG
            openingBuildCount += 1
            #endif
        }
        let selected = selectedFileID ?? files.first?.id
        return PhotoPreviewOpeningSnapshot(entries: openingEntries, index: selected.flatMap { indexByHandle[$0] } ?? 0)
    }

    func pages(_ next: [PhotoPreviewEntry], captureByHandle: [UInt32: UInt32]) -> Pages {
        if entries != next || captures != captureByHandle {
            pageValue = Pages(values: photoPreviewPages(next, captureByHandle: captureByHandle), loadIDs: next.map(\.id))
            entries = next
            captures = captureByHandle
            #if DEBUG
            pageBuildCount += 1
            #endif
        }
        return pageValue
    }

    func clear() {
        openingInput = nil
        openingEntries = []
        indexByHandle = [:]
        entries = nil
        captures = [:]
        pageValue = Pages(values: [], loadIDs: [])
    }
}

func expandPhotoPreviewBurst(_ entries: [PhotoPreviewEntry], at index: Int) -> [PhotoPreviewEntry] {
    guard entries.indices.contains(index), case .burst(let group) = entries[index] else { return entries }
    let members = group.files.map { PhotoPreviewEntry.photo($0, burstID: group.id) }
    return Array(entries.prefix(index + 1)) + members + Array(entries.dropFirst(index + 1))
}

func collapsePhotoPreviewBurst(_ entries: [PhotoPreviewEntry], burstID: String) -> [PhotoPreviewEntry] {
    entries.filter { entry in
        guard case .photo(_, let memberBurstID) = entry else { return true }
        return memberBurstID != burstID
    }
}

func photoPreviewCollectionIndex(_ entries: [PhotoPreviewEntry], memberIndex: Int) -> Int? {
    guard entries.indices.contains(memberIndex), let burstID = entries[memberIndex].burstID else { return nil }
    let collectionIndex = entries.firstIndex { entry in
        if case .burst(let group) = entry { return group.id == burstID }
        return false
    }
    return collectionIndex.flatMap { $0 < memberIndex ? $0 : nil }
}

enum PhotoCatalogGrouping {
    static let unknownDay = "zzz_unknown"

    static func byCaptureDay(_ files: [CameraFile]) -> [PhotoDaySection] {
        var sections: [String: [CameraFile]] = [:]
        for file in files {
            let day = normalizedDay(file.captureDate)
            sections[day, default: []].append(file)
        }
        return sections.keys.sorted { lhs, rhs in
            if lhs == rhs { return false }
            // Android's synthetic `zzz_unknown` key sorts first in descending
            // order, so files without capture time stay at the top.
            return lhs > rhs
        }.map { day in
            // Kotlin's sortedByDescending is stable. Preserve the camera's
            // enumeration order for equal timestamps so JPG/RAW pairs are not
            // reordered by Swift's unspecified equal-element sort behavior.
            let stable = (sections[day] ?? []).enumerated().sorted { lhs, rhs in
                let left = lhs.element.captureDate.orEmpty
                let right = rhs.element.captureDate.orEmpty
                return left == right ? lhs.offset < rhs.offset : left > right
            }.map(\.element)
            return PhotoDaySection(day: day, files: stable)
        }
    }

    /// Same rule as Android: same extension, consecutive filename number and a
    /// 0–1 second capture gap; only runs of at least three are a burst.
    static func bursts(in files: [CameraFile]) -> [BurstPhotoGroup] {
        guard files.count >= 3 else { return [] }
        struct Shot { let file: CameraFile; let number: Int; let daySeconds: Int; let day: String }
        var result: [BurstPhotoGroup] = []
        for (extensionName, values) in Dictionary(grouping: files, by: { $0.fileExtension }) {
            let shots = values.compactMap { file -> Shot? in
                guard let stamp = file.captureDate, stamp.count >= 15 else { return nil }
                let chars = Array(stamp)
                guard let hour = Int(String(chars[9...10])), let minute = Int(String(chars[11...12])), let second = Int(String(chars[13...14])) else { return nil }
                let stem = file.fileName.split(separator: ".", omittingEmptySubsequences: false).dropLast().joined(separator: ".")
                let digits = String(stem.reversed().prefix(while: { $0.isNumber }).reversed())
                guard !digits.isEmpty, digits.count <= 9, let number = Int(digits) else { return nil }
                return Shot(file: file, number: number, daySeconds: hour * 3600 + minute * 60 + second, day: String(stamp.prefix(8)))
            }.sorted { $0.day == $1.day ? $0.number < $1.number : $0.day < $1.day }
            guard !shots.isEmpty else { continue }
            var start = 0
            for end in 1...shots.count {
                let broken: Bool
                if end == shots.count { broken = true }
                else {
                    let previous = shots[end - 1], current = shots[end]
                    broken = current.day != previous.day || current.number != previous.number + 1 || current.daySeconds - previous.daySeconds < 0 || current.daySeconds - previous.daySeconds > 1
                }
                if broken {
                    if end - start >= 3 {
                        let first = shots[start]
                        result.append(BurstPhotoGroup(id: "\(extensionName)_\(first.day)_\(first.number)_\(first.file.id)", files: shots[start..<end].map(\.file)))
                    }
                    start = end
                }
            }
        }
        return result
    }

    private static func normalizedDay(_ value: String?) -> String {
        guard let value, value.count >= 8 else { return PhotoCatalogGrouping.unknownDay }
        // Android keeps the raw YYYYMMDD grouping key and formats it only at
        // render time. Keeping that key is required for collapse/filter state
        // and unknown-date ordering to match the source implementation.
        return String(value.prefix(8))
    }
}

private extension Optional where Wrapped == String {
    var orEmpty: String { self ?? "" }
}
