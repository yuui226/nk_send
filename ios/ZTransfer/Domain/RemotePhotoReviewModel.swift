import Combine
import Foundation

/// Only showing/hiding the review affects the monitor beneath it. Its catalog,
/// loading and retry state are observed by the review surface itself.
@MainActor
final class RemotePhotoReviewLifetime: ObservableObject {
    let review: RemotePhotoReviewModel
    @Published private(set) var active: Bool
    private var observation: AnyCancellable?
    init(_ review: RemotePhotoReviewModel) {
        self.review = review
        active = review.active
        observation = review.$active.removeDuplicates().dropFirst()
            .sink { [weak self] in self?.active = $0 }
    }
}

/// One projection per accepted catalog snapshot, shared by page construction
/// and the RAW/JPEG title. Capture identity stays independent of preferred IO.
final class RemoteReviewDisplaySnapshot {
    let id = UUID()
    let files: [CameraFile]
    let captureByHandle: [UInt32: UInt32]
    let photosByPreferredHandle: [UInt32: RemoteReviewPhoto]
    init(_ items: [RemoteReviewListItem]) {
        let photos = items.map(\.photo)
        files = photos.map(\.file)
        photosByPreferredHandle = Dictionary(uniqueKeysWithValues: zip(files, photos).map { ($0.0.id, $0.1) })
        var identities: [UInt32: UInt32] = [:]
        for item in items {
            identities[item.key] = item.key
            for file in item.photo.files { identities[file.id] = item.key }
        }
        captureByHandle = identities
    }
}

/// One displayed review row. `key` stays stable when a later companion reuses it.
struct RemoteReviewListItem: Equatable {
    var key: UInt32
    var photo: RemoteReviewPhoto
    var file: CameraFile { photo.file }
}

/// Match the photo list's date order and retain page identity across JPG/RAW changes.
func remoteReviewRows(_ photos: [RemoteReviewPhoto], preserving previous: [RemoteReviewListItem]) -> [RemoteReviewListItem] {
    var keys: [UInt32: UInt32] = [:]
    for item in previous {
        keys[item.key] = item.key
        keys[item.file.id] = item.key
    }
    let byHandle = Dictionary(uniqueKeysWithValues: photos.map { ($0.file.id, $0) })
    return PhotoCatalogGrouping.byCaptureDay(photos.map(\.file)).flatMap(\.files).compactMap { file in
        guard let photo = byHandle[file.id] else { return nil }
        let key = photo.files.lazy.compactMap { keys[$0.id] }.first ?? photo.id
        return RemoteReviewListItem(key: key, photo: photo)
    }
}

func remoteReviewShouldFollow(previous: [RemoteReviewListItem], next: [RemoteReviewListItem], added: Set<UInt32>) -> Bool {
    guard let newest = next.first, newest.key != previous.first?.key else { return false }
    return newest.photo.files.allSatisfy { added.contains($0.id) }
}

/// RemotePhotoReview.kt: a frozen catalog per opening, one compatibility stop,
/// and a generation boundary that prevents late reads entering a new opening.
@MainActor
final class RemotePhotoReviewModel: ObservableObject {
    @Published private(set) var active = false
    @Published private(set) var loading = false
    @Published private(set) var failed = false
    @Published private(set) var followPhotoOrientation: Bool
    @Published private(set) var followLatest: Bool
    @Published private(set) var followRevision = 0
    @Published private(set) var photos: [RemoteReviewPhoto] = [] {
        didSet { displayCache = nil }
    }
    private var displayCache: RemoteReviewDisplaySnapshot?
    var displaySnapshot: RemoteReviewDisplaySnapshot {
        if let displayCache { return displayCache }
        let result = RemoteReviewDisplaySnapshot(displayed)
        displayCache = result
        return result
    }
    @Published private(set) var hasMore = false
    private let frames: RemoteReviewFrameGate
    private let openCatalog: () async throws -> RemoteReviewCatalog
    private let endLiveView: () async -> Void
    private let restartLiveView: () -> Void
    private let isConnected: () -> Bool
    private let onActiveChanged: (Bool) -> Void
    private let defaults: UserDefaults
    private var generation = UUID()
    private var catalog: RemoteReviewCatalog?
    private var loadTask: Task<Void, Never>?
    private var pollTask: Task<Void, Never>?
    private var compatibilityTask: Task<Void, Never>?
    private var restartRequired = false
    private var closing = false
    private var displayed: [RemoteReviewListItem] = []

    init(frames: RemoteReviewFrameGate,
         openCatalog: @escaping () async throws -> RemoteReviewCatalog,
         endLiveView: @escaping () async -> Void,
         restartLiveView: @escaping () -> Void,
         isConnected: @escaping () -> Bool,
         onActiveChanged: @escaping (Bool) -> Void = { _ in },
         defaults: UserDefaults = .standard) {
        self.frames = frames
        self.openCatalog = openCatalog
        self.endLiveView = endLiveView
        self.restartLiveView = restartLiveView
        self.isConnected = isConnected
        self.onActiveChanged = onActiveChanged
        self.defaults = defaults
        followLatest = defaults.bool(forKey: "remote_review_follow_latest")
        followPhotoOrientation = defaults.bool(forKey: "remote_review_match_orientation")
    }

    func setFollowPhotoOrientation(_ enabled: Bool) {
        guard followPhotoOrientation != enabled else { return }
        followPhotoOrientation = enabled
        defaults.set(enabled, forKey: "remote_review_match_orientation")
    }

    func setFollowLatest(_ enabled: Bool) {
        guard followLatest != enabled else { return }
        followLatest = enabled
        defaults.set(enabled, forKey: "remote_review_follow_latest")
    }

    func open() {
        guard !active, !closing else { return }
        generation = UUID()
        active = true
        onActiveChanged(true)
        pollTask?.cancel()
        displayed = []
        if followRevision != 0 { followRevision = 0 }
        if !photos.isEmpty { photos = [] }
        catalog = nil
        if hasMore { hasMore = false }
        frames.pause()
        retry()
    }

    private func current(_ id: UUID) -> Bool {
        active && !closing && generation == id && isConnected()
    }

    func retry() {
        guard active, !closing, !loading else { return }
        if !photos.isEmpty { loadMore(); return }
        loading = true
        if failed { failed = false }
        let id = generation
        loadTask = Task { [self] in
            defer { if generation == id { loading = false; loadTask = nil } }
            do {
                try await frames.awaitIdle()
                try await Task.sleep(for: .milliseconds(200))
                do { try await readFirst(id) }
                catch is CancellationError { throw CancellationError() }
                catch {
                    guard await stopForCompatibility(id) else { throw error }
                    try await Task.sleep(for: .milliseconds(200))
                    try await readFirst(id)
                }
                if photos.isEmpty, await stopForCompatibility(id) {
                    try await Task.sleep(for: .milliseconds(200))
                    try await readFirst(id)
                }
            } catch is CancellationError { }
            catch { if current(id) { failed = true } }
        }
    }

    private func readFirst(_ id: UUID) async throws {
        guard current(id) else { throw CancellationError() }
        let snapshot = try await openCatalog()
        let result = try await snapshot.loadNextPage()
        let more = await snapshot.hasMore
        try Task.checkCancellation()
        guard current(id) else { throw CancellationError() }
        catalog = snapshot
        replaceDisplayed(remoteReviewRows(result, preserving: displayed))
        if hasMore != more { hasMore = more }
        startFollowPolling(id)
    }

    func loadMore() {
        guard let catalog, active, !closing, !loading, hasMore else { return }
        loading = true
        if failed { failed = false }
        let id = generation
        loadTask = Task { [self] in
            defer { if generation == id { loading = false; loadTask = nil } }
            do {
                let result = try await catalog.loadNextPage()
                let more = await catalog.hasMore
                try Task.checkCancellation()
                guard current(id), self.catalog === catalog else { return }
                replaceDisplayed(remoteReviewRows(result, preserving: displayed))
                if hasMore != more { hasMore = more }
            } catch is CancellationError { }
            catch { if current(id) { failed = true } }
        }
    }

    /// Shared by enumeration and preview fallback; ambiguous EndLiveView also
    /// requires a fresh session when closing. The command survives caller cancel.
    private func stopForCompatibility(_ id: UUID) async -> Bool {
        guard current(id), !restartRequired else { return false }
        restartRequired = true
        let task = Task { [endLiveView] in await endLiveView() }
        compatibilityTask = task
        await task.value
        compatibilityTask = nil
        return current(id)
    }

    func preview<T>(_ operation: () async throws -> T?) async throws -> T? {
        let id = generation
        guard current(id) else { throw CancellationError() }
        var result = try await operation()
        try Task.checkCancellation()
        if result == nil, await stopForCompatibility(id) {
            try await Task.sleep(for: .milliseconds(200))
            guard current(id) else { throw CancellationError() }
            result = try await operation()
        }
        try Task.checkCancellation()
        guard current(id) else { throw CancellationError() }
        return result
    }

    func close() async {
        guard active, !closing else { return }
        closing = true
        loadTask?.cancel()
        pollTask?.cancel()
        await loadTask?.value
        pollTask = nil
        await compatibilityTask?.value
        if restartRequired && isConnected() { restartLiveView() }
        restartRequired = false
        catalog = nil
        active = false
        onActiveChanged(false)
        if loading { loading = false }
        frames.resume()
        closing = false
    }

    private func replaceDisplayed(_ items: [RemoteReviewListItem]) {
        let next = items.map(\.photo)
        if displayed != items { displayed = items; displayCache = nil }
        if photos != next { photos = next }
    }

    /// Poll every 1.5s. Rebuild the displayed window when handles change,
    /// including removals. Only genuinely new captures advance follow.
    private func startFollowPolling(_ id: UUID) {
        pollTask?.cancel()
        pollTask = Task { [self] in
            while !Task.isCancelled {
                do { try await Task.sleep(for: .milliseconds(1500)) }
                catch { return }
                guard current(id), !loading, let previous = catalog else { continue }
                do {
                    let fresh = try await openCatalog()
                    guard current(id), !loading, catalog === previous,
                          fresh.handles != previous.handles else { continue }
                    let added = fresh.handles.subtracting(previous.handles)
                    let loadedCount = displayed.count
                    await fresh.inheritReadCache(from: previous)
                    let page = try await fresh.loadNextPage(pageSize: max(12, loadedCount + added.count))
                    let more = await fresh.hasMore
                    guard !Task.isCancelled, current(id), !loading, catalog === previous,
                          displayed.count == loadedCount else { continue }
                    let next = remoteReviewRows(page, preserving: displayed)
                    if followLatest && remoteReviewShouldFollow(previous: displayed, next: next, added: added) {
                        followRevision += 1
                    }
                    catalog = fresh
                    replaceDisplayed(next)
                    if hasMore != more { hasMore = more }
                    if failed { failed = false }
                } catch is CancellationError { return }
                catch { }
            }
        }
    }
}
