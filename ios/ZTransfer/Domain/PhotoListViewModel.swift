import Foundation
import Combine

enum PhotoListLoadState: Equatable, Sendable {
    case idle
    case loading
    case loaded
    case failed(CameraUserFailure)
}

@MainActor
final class PhotoListViewModel: ObservableObject {
    // The workspace swaps between the photo list, transfer queue and monitor.
    // Keep one model per camera session so those routes never discard the
    // already enumerated files or their in-memory thumbnail work state.
    private static var sessionModels: [ObjectIdentifier: PhotoListViewModel] = [:]

    static func cached(session: CameraSession, onTransportLost: (() -> Void)? = nil) -> PhotoListViewModel {
        let key = ObjectIdentifier(session)
        if let existing = sessionModels[key] { return existing }
        let model = PhotoListViewModel(session: session, onTransportLost: onTransportLost)
        sessionModels[key] = model
        return model
    }

    /// A model survives route changes only while its CameraSession is the
    /// workspace owner. Once reconnect or camera switching replaces that
    /// session, release every task and the strong cache entry together.
    static func evict(session: CameraSession) {
        sessionModels.removeValue(forKey: ObjectIdentifier(session))?.retire()
    }
    static func suspend(session: CameraSession) {
        sessionModels[ObjectIdentifier(session)]?.transportDidDisconnect()
    }
    @Published private(set) var loadState: PhotoListLoadState = .idle
    @Published private(set) var sections: [PhotoDaySection] = []
    private(set) var previewFiles: [CameraFile] = []
    /// The complete session catalog is retained for transfer and event
    /// bookkeeping; this is the range-scoped catalog presented in the grid.
    @Published private(set) var displayedFiles: [CameraFile] = []
    @Published private(set) var burstGroups: [BurstPhotoGroup] = []
    @Published private(set) var burstIDByFile: [UInt32: String] = [:]
    @Published private(set) var exitingTransferredFileIDs: Set<UInt32> = []
    @Published private(set) var filter = PhotoFilterState()
    @Published private(set) var photoLoadingRange = PhotoFilterPersistence.loadPhotoLoadingRange()
    private var appliedPhotoLoadingDays = PhotoFilterPersistence.loadPhotoLoadingRange().days
    private var loadingRangeRevision = 0
    @Published private(set) var availableStorageSlots: [UInt32] = []
    /// Android derives these with `remember(presentedCameraFiles)`. Keep the
    /// same catalog-scoped cache here so opening Filter is a constant-time
    /// state change instead of a fresh walk over every camera file.
    private(set) var availableFilterExtensions: [String] = []
    /// Mirrors Android's `isLoadingFiles`/`hasCompletedFileScan` pair.  The
    /// view may receive several published batches before the scan completes.
    @Published private(set) var isLoadingFiles = false
    @Published private(set) var hasCompletedFileScan = false
    /// Rating filter consumers observe the lifecycle state separately from
    /// the grid, so toggling the loader never replays list animations.
    private(set) var ratingScan = PhotoRatingScan()
    private var catalogSections: [PhotoDaySection] = []
    private var burstFileIDs: Set<UInt32> = []
    #if DEBUG
    private(set) var catalogGroupingCount = 0
    private(set) var filteredSectionBuildCount = 0
    #endif
    let ratingProgress = PhotoRatingProgress()
    /// Newest actual shooting days whose ordered thumbnail batches crossed
    /// the shared rating boundary (USB/AP/STA).
    // Scanner input, not list presentation. The rating controller publishes
    // its own progress; completed batches must not redraw an inactive filter.
    private(set) var recentThumbnailReadyDays = 0
    private var catalog = PhotoFileCatalog()
    private var allFiles: [CameraFile] { catalog.files }
    private var transferredIDs: Set<UInt32> = []
    private var albumOriginals: [String: Set<UInt64>] = [:]
    private var albumIndexTask: Task<Void, Never>?
    private var storageIDsBySlot: [UInt32: Set<UInt32>] = [:]
    var previewDeleteStorageBySlot: [UInt32: Set<UInt32>] { storageIDsBySlot }
    var availableFiles: [CameraFile] { allFiles }
    var transferredFileIDs: Set<UInt32> { transferredIDs }
    private let scanCatalog: (@Sendable (Bool, PhotoScanSnapshot?, Bool, @escaping @Sendable () async -> Int, @escaping @Sendable ([CameraFile]) async throws -> Void) async throws -> PhotoScanResult)?
    private let resumeSnapshotProvider: @Sendable () async -> PhotoScanSnapshot?
    private let prefetchBatch: @Sendable ([CameraFile]) async -> ThumbnailBatchResult
    private let canFill: @Sendable () async -> Bool
    private let reconcileCache: @Sendable ([CameraFile], Bool) async -> Void
    private let invalidateThumbnailState: @Sendable ([CameraFile], [CameraFile]) async -> Void
    private let migrateThumbnail: @Sendable (CameraFile, CameraFile) async -> Void
    private let updateBackupThumbnailAliases: @Sendable ([CameraFile]) -> Void
    private let registerNewThumbnailObjects: @Sendable ([CameraFile]) async -> Void
    private let blockedThumbnailRetryHandles: @Sendable () async -> Set<UInt32>
    private let stopThumbnailRetries: @Sendable () async -> Void
    private(set) var thumbnailFillDiskBlocked = false
    private let setRemoteGate: @Sendable (Bool) async -> Void
    private let onTransportLost: (() -> Void)?
    let thumbnailFillQueue: PhotoThumbnailFillQueue
    private let sequentialLoading: Bool
    /// STA does not expose a trustworthy ProtectionStatus. Keep the persisted
    /// AP/USB preference, but do not apply or present it during an STA session.
    var protectionFilteringEnabled: Bool { !sequentialLoading }
    private let ratingScanController: PhotoRatingScanController
    private var ratingScanObservation: AnyCancellable?
    private var catalogUpdatesTask: Task<Void, Never>?
    private var thumbnailRetryTask: Task<Void, Never>?
    private var loadTask: Task<Void, Never>?
    private var fillTask: Task<Void, Never>?
    private var fillResumeTask: Task<Void, Never>?
    private var fillWorkerActive = false
    private var fillWorkerGeneration = 0
    private var previewPausedScan = false
    private var previewActive = false
    private var remoteActive = false
    private var remotePageOwners = 0
    private var remoteRefreshPending = false
    private var transferBusy = false
    private(set) var transportAvailable = true
    private var newMediaHandler: (([CameraFile]) -> Void)?
    /// Queue retries may refer to files absent from the current photo list;
    /// index changes must publish even when transferredIDs stays unchanged.
    @Published private(set) var transferOriginalIndexRevision: UInt64 = 0
    private var transferIndexDirectory: URL?
    private var transferIndexStorageMode: TransferStorageMode = .unified
    private var originalStore = TransferOriginalStore()
    private var originalObservation: Task<Void, Never>?
    private var observedOriginalRevision: UInt64 = 0
    /// A cancelled/old scan must never publish over a newer camera session.
    private var loadGeneration = 0
    private var loadingRangeScanStopped = false
    /// Matches Android's latestEffectPreviewFile: videos are never used as an
    /// effect demo, and ties are resolved by the camera handle.
    static func latestEffectPreviewFile(in files: [CameraFile]) -> CameraFile? {
        files
            .filter { $0.fileExtension != ".mov" && $0.fileExtension != ".mp4" }
            .max { lhs, rhs in
                let leftDate = lhs.captureDate ?? ""
                let rightDate = rhs.captureDate ?? ""
                if leftDate != rightDate { return leftDate < rightDate }
                return lhs.id < rhs.id
            }
    }

    var latestEffectPreviewFile: CameraFile? {
        Self.latestEffectPreviewFile(in: allFiles)
    }

    private let presentationMode: CameraPresentationMode

    init(session: CameraSession, onTransportLost: (() -> Void)? = nil) {
        presentationMode = CameraPresentationMode(isUSB: session.isUSB, wirelessMode: session.wirelessMode)
        sequentialLoading = session.wirelessMode == .sta
        thumbnailFillQueue = PhotoThumbnailFillQueue(sequential: session.wirelessMode == .sta)
        ratingScanController = PhotoRatingScanController(io: PhotoRatingScanIO(session: session))
        self._filter = Published(initialValue: PhotoFilterPersistence.load())
        self.onTransportLost = onTransportLost
        self.setRemoteGate = { await session.setRemoteActive($0) }
        self.scanCatalog = { preserve, snapshot, detect, nextBatchSize, handler in
            let loadingRange = PhotoFilterPersistence.loadPhotoLoadingRange()
            return try await session.scanCatalog(preserveExisting: preserve,
                                                 resumeSnapshot: snapshot,
                                                 detectNewHandles: detect,
                                                 loadingRange: loadingRange,
                                                 currentLoadingRange: { PhotoFilterPersistence.loadPhotoLoadingRange() },
                                                 nextBatchSize: nextBatchSize,
                                                 onBatch: handler)
        }
        self.resumeSnapshotProvider = { await session.scanSnapshotForResume() }
        self.prefetchBatch = { files in
            var result = ThumbnailBatchResult()
            for file in files {
                if await session.thumbnailDiskWritesBlocked() {
                    result.diskWritesBlocked = true
                    return result
                }
                if session.wirelessMode == .sta {
                    while !Task.isCancelled, !(await session.backgroundThumbnailFillAllowed()) {
                        result.interrupted = true
                        do { try await Task.sleep(for: .milliseconds(50)) }
                        catch { return result }
                    }
                }
                guard !Task.isCancelled, await session.backgroundThumbnailFillAllowed() else {
                    result.interrupted = true
                    return result
                }
                if let outcome = try? await session.prefetchThumbnailOutcome(file: file) {
                    if outcome.isSettled { result.settled.insert(file.id) }
                    if outcome == .cached { result.cached.insert(file.id) }
                }
                if await session.thumbnailDiskWritesBlocked() {
                    result.diskWritesBlocked = true
                    return result
                }
            }
            return result
        }
        self.canFill = { await session.backgroundThumbnailFillAllowed() }
        self.reconcileCache = { files, authoritative in
            await session.reconcileThumbnailCache(files: files, authoritative: authoritative)
        }
        self.invalidateThumbnailState = { files, preserving in
            await session.invalidateThumbnailState(files: files, preserving: preserving)
        }
        self.migrateThumbnail = { previous, survivor in
            await session.migrateThumbnail(from: previous, to: survivor)
        }
        self.updateBackupThumbnailAliases = { files in
            session.updateBackupThumbnailAliases(files)
        }
        self.registerNewThumbnailObjects = { await session.registerNewThumbnailObjects($0) }
        self.blockedThumbnailRetryHandles = { await session.blockedThumbnailRetryHandles() }
        self.stopThumbnailRetries = { await session.stopThumbnailRetries() }
        thumbnailRetryTask = Task { [weak self] in
            for await _ in await session.thumbnailRetryWakes() {
                guard !Task.isCancelled else { return }
                await self?.thumbnailRetryBecameReady()
            }
        }
        catalogUpdatesTask = Task { [weak self] in
            let repository = session.repository
            for await files in await repository.catalogUpdates() {
                guard !Task.isCancelled else { return }
                await self?.applyCatalogUpdate(files)
            }
        }
        ratingScanObservation = ratingScanController.$state.sink { [weak self] value in
            self?.receiveRatingScan(value)
        }
    }

    /// A restored workspace has presentation state but no catalog transport.
    /// It cannot start a scan, manufacture files or claim a completed scan.
    convenience init(disconnected: CameraPresentationMode) {
        self.init(scanCatalog: nil, setRemoteGate: { _ in },
                  sequentialLoading: disconnected == .sta,
                  presentationMode: disconnected)
        self.filter = PhotoFilterPersistence.load()
    }

    /// Dependency seam for lifecycle tests. Production sessions use the
    /// initializer above; keeping the scan and gate closures injectable lets
    /// the remote/FHD preemption contract be verified without a synthetic PTP
    /// transport obscuring the ordering under test.
    init(
        scanCatalog: (@Sendable (Bool, PhotoScanSnapshot?, Bool, @escaping @Sendable () async -> Int, @escaping @Sendable ([CameraFile]) async throws -> Void) async throws -> PhotoScanResult)?,
        resumeSnapshotProvider: @escaping @Sendable () async -> PhotoScanSnapshot? = { nil },
        prefetchBatch: @escaping @Sendable ([CameraFile]) async -> ThumbnailBatchResult = { _ in ThumbnailBatchResult() },
        canFill: @escaping @Sendable () async -> Bool = { false },
        reconcileCache: @escaping @Sendable ([CameraFile], Bool) async -> Void = { _, _ in },
        invalidateThumbnailState: @escaping @Sendable ([CameraFile]) async -> Void = { _ in },
        migrateThumbnail: @escaping @Sendable (CameraFile, CameraFile) async -> Void = { _, _ in },
        updateBackupThumbnailAliases: @escaping @Sendable ([CameraFile]) -> Void = { _ in },
        registerNewThumbnailObjects: @escaping @Sendable ([CameraFile]) async -> Void = { _ in },
        blockedThumbnailRetryHandles: @escaping @Sendable () async -> Set<UInt32> = { [] },
        stopThumbnailRetries: @escaping @Sendable () async -> Void = {},
        setRemoteGate: @escaping @Sendable (Bool) async -> Void,
        sequentialLoading: Bool = false,
        presentationMode: CameraPresentationMode? = nil,
        ratingIO: PhotoRatingScanIO = .noop,
        onTransportLost: (() -> Void)? = nil
    ) {
        self.presentationMode = presentationMode ?? (sequentialLoading ? .sta : .ap)
        self.sequentialLoading = sequentialLoading
        self.thumbnailFillQueue = PhotoThumbnailFillQueue(sequential: sequentialLoading)
        self.ratingScanController = PhotoRatingScanController(io: ratingIO)
        self.scanCatalog = scanCatalog
        self.resumeSnapshotProvider = resumeSnapshotProvider
        self.prefetchBatch = prefetchBatch
        self.canFill = canFill
        self.reconcileCache = reconcileCache
        self.invalidateThumbnailState = { files, _ in await invalidateThumbnailState(files) }
        self.migrateThumbnail = migrateThumbnail
        self.updateBackupThumbnailAliases = updateBackupThumbnailAliases
        self.registerNewThumbnailObjects = registerNewThumbnailObjects
        self.blockedThumbnailRetryHandles = blockedThumbnailRetryHandles
        self.stopThumbnailRetries = stopThumbnailRetries
        self.setRemoteGate = setRemoteGate
        self.onTransportLost = onTransportLost
        ratingScanObservation = ratingScanController.$state.sink { [weak self] value in
            self?.receiveRatingScan(value)
        }
    }
    private(set) var confirmedPreviewRemovalRevision: UInt64 = 0

    func applyConfirmedPreviewDeletion(_ removed: [CameraFile], survivingRows: [CameraFile]) async {
        guard transportAvailable, !removed.isEmpty else { return }
        let removedIDs = Set(removed.map(\.id))
        var removedByBucket: [String: [CameraFile]] = [:]
        for file in removed { removedByBucket[PreviewPhotoDelete.logicalBucketKey(file), default: []].append(file) }
        var survivorsByBucket: [String: [CameraFile]] = [:]
        for file in survivingRows { survivorsByBucket[PreviewPhotoDelete.logicalBucketKey(file), default: []].append(file) }
        var migrations: [(previous: CameraFile, survivor: CameraFile)] = []
        let revised = allFiles.compactMap { file -> CameraFile? in
            let bucket = PreviewPhotoDelete.logicalBucketKey(file)
            let affected = removedByBucket[bucket]?.contains { PreviewPhotoDelete.isDualCardBackupCopy(file, $0) } == true
            guard affected else { return file }
            let survivor = survivorsByBucket[bucket]?.first { PreviewPhotoDelete.isDualCardBackupCopy(file, $0) }
            if let survivor, removedIDs.contains(file.id), survivor.id != file.id {
                migrations.append((file, survivor))
            }
            return survivor
        }
        for pair in migrations {
            await migrateThumbnail(pair.previous, pair.survivor)
        }
        if revised != allFiles {
            confirmedPreviewRemovalRevision &+= 1
            catalog.replaceAll(revised)
            publishSections()
        }
        await thumbnailFillQueue.remove(removedIDs)
        await invalidateThumbnailState(removed, survivingRows)
    }

    func applyCatalogUpdate(_ files: [CameraFile]) async {
        guard transportAvailable, loadState == .loaded else { return }
        let generation = loadGeneration
        let oldFiles = allFiles
        let oldByID = Dictionary(uniqueKeysWithValues: oldFiles.map { ($0.id, $0) })
        var oldByBucket: [String: [CameraFile]] = [:]
        for file in oldFiles { oldByBucket[PreviewPhotoDelete.logicalBucketKey(file), default: []].append(file) }
        let currentByID = Dictionary(uniqueKeysWithValues: files.map { ($0.id, $0) })
        var currentByBucket: [String: [CameraFile]] = [:]
        for file in files { currentByBucket[PreviewPhotoDelete.logicalBucketKey(file), default: []].append(file) }
        // A dual-card backup alias can replace a deleted primary handle
        // without representing new media. Android compares the published
        // logical identity (with ±4s FAT32 tolerance), so that replacement must not auto-transfer.
        let additions = files.filter { file in
            oldByBucket[PreviewPhotoDelete.logicalBucketKey(file)]?
                .contains { PreviewPhotoDelete.isDualCardBackupCopy(file, $0) } != true
        }
        // The conflated catalog stream may omit the intermediate deletion.
        // A reused handle with a different photo must retire its old queue owner.
        let removals = oldByID.values.filter { old in
            guard let current = currentByID[old.id] else { return true }
            return !PreviewPhotoDelete.isDualCardBackupCopy(old, current)
        }
        if !additions.isEmpty || !removals.isEmpty {
            var preservedSurvivors: [CameraFile] = []
            for old in removals {
                if let survivor = currentByBucket[PreviewPhotoDelete.logicalBucketKey(old)]?
                    .first(where: { PreviewPhotoDelete.isDualCardBackupCopy(old, $0) && $0.id != old.id }) {
                    await migrateThumbnail(old, survivor)
                    preservedSurvivors.append(survivor)
                }
            }
            await thumbnailFillQueue.remove(Set(removals.map(\.id)))
            await invalidateThumbnailState(removals, preservedSurvivors)
            guard !Task.isCancelled, generation == loadGeneration else { return }
            // Register before exposing rows or dispatching automatic transfer:
            // either consumer may immediately request the first thumbnail.
            await registerNewThumbnailObjects(additions)
            guard !Task.isCancelled, generation == loadGeneration else { return }
            if !removals.isEmpty && files != allFiles {
                confirmedPreviewRemovalRevision &+= 1
            }
            catalog.replaceAll(files)
            publishSections()
            newMediaHandler?(additions.filter(Self.isAutoTransferMedia))
            await thumbnailFillQueue.enqueueNew(additions)
            guard !Task.isCancelled, generation == loadGeneration else { return }
            startThumbnailFillWorker()
        } else {
            catalog.replaceAll(files)
            publishSections()
        }
    }

    /// Installs the host-level automatic transfer sink. The handler is kept
    /// outside the scanner so queue policy remains identical to Android's
    /// TransferViewModel and does not affect catalog ordering/backpressure.
    func setNewMediaHandler(_ handler: @escaping ([CameraFile]) -> Void) {
        guard transportAvailable else { return }
        newMediaHandler = handler
    }

    private static func isAutoTransferMedia(_ file: CameraFile) -> Bool {
        [".jpg", ".jpeg", ".tif", ".png", ".bmp", ".gif", ".ico",
         ".mov", ".avi", ".mp4", ".nef", ".crw", ".cr2", ".cr3",
         ".arw"].contains(file.fileExtension)
    }

    deinit {
        originalObservation?.cancel()
        albumIndexTask?.cancel()
        loadTask?.cancel()
        fillTask?.cancel()
        fillResumeTask?.cancel()
        catalogUpdatesTask?.cancel()
        thumbnailRetryTask?.cancel()
    }

    /// A retained offline catalog is presentation/cache only. The replacement
    /// CameraSession owns a new model; this old protocol owner never restarts.
    /// Android CameraViewModel.onCameraTransportLost cancels fileLoadJob.
    func transportDidDisconnect() {
        guard transportAvailable else { return }
        transportAvailable = false
        loadGeneration &+= 1
        loadTask?.cancel(); loadTask = nil
        fillTask?.cancel(); fillTask = nil
        fillResumeTask?.cancel(); fillResumeTask = nil
        catalogUpdatesTask?.cancel(); catalogUpdatesTask = nil
        thumbnailRetryTask?.cancel(); thumbnailRetryTask = nil
        let stopRetries = stopThumbnailRetries
        Task { await stopRetries() }
        ratingScanController.cancel()
        newMediaHandler = nil
        isLoadingFiles = false
    }

    private func retire() {
        // Eviction is terminal even if a disconnect callback did not arrive.
        // Share the same shutdown gate so retained view callbacks cannot wake
        // a removed session model while its replacement is already active.
        transportDidDisconnect()
        originalObservation?.cancel(); originalObservation = nil
        fillWorkerGeneration &+= 1
        fillWorkerActive = false
        displayedFiles.removeAll()
    }

    func load() {
        guard transportAvailable, scanCatalog != nil else { return }
        guard case .idle = loadState else {
            // Returning from another workspace must not start a second scan.
            return
        }
        loadTask?.cancel()
        fillTask?.cancel()
        fillTask = nil
        fillResumeTask?.cancel()
        fillResumeTask = nil
        fillWorkerActive = false
        loadGeneration &+= 1
        let generation = loadGeneration
        // A new connection always enumerates its own newest-first catalog.
        // Only thumbnails may be reused after a current camera file is known.
        catalog.clear()
        displayedFiles.removeAll(keepingCapacity: true)
        sections.removeAll()
        recentThumbnailReadyDays = 0
        hasCompletedFileScan = false
        isLoadingFiles = true
        loadState = .loading
        loadTask = Task { [weak self] in
            await self?.reload(generation: generation, resumeSnapshot: nil, preserve: false)
        }
    }

    func retryFailedLoad() {
        guard transportAvailable, scanCatalog != nil, case .failed = loadState else { return }
        loadState = .idle
        load()
    }

    /// Explicit refresh for non-STA owners. The list has no pull-to-refresh;
    /// repeated STA entry requests cannot replace the session's scan.
    func reload() async {
        guard transportAvailable, scanCatalog != nil else { return }
        // STA has one session-owned scan. UI refreshes cannot replace its cursor.
        guard !sequentialLoading else { load(); return }
        loadGeneration &+= 1
        let generation = loadGeneration
        // CameraViewModel.loadFiles cancels the previous fileLoadJob before
        // starting a refresh. Without this, the old scan could keep issuing
        // metadata commands until its next generation check, competing with
        // the new scan for the same PTP session.
        let previous = loadTask
        previous?.cancel()
        await previous?.value
        guard !Task.isCancelled, generation == loadGeneration else { return }
        loadTask = nil
        await reload(generation: generation, resumeSnapshot: nil)
    }

    private func reload(generation: Int, resumeSnapshot: PhotoScanSnapshot?, preserve: Bool? = nil) async {
        guard transportAvailable, generation == loadGeneration, let scanCatalog else { return }
        // Android's fill collector is gated by hasCompletedFileScan. Cancel
        // the existing worker for refreshes too, otherwise an old worker can
        // issue GetThumb while this generation is enumerating handles.
        fillTask?.cancel()
        fillTask = nil
        fillResumeTask?.cancel()
        fillResumeTask = nil
        fillWorkerGeneration &+= 1
        fillWorkerActive = false
        await thumbnailFillQueue.beginScan()
        guard !Task.isCancelled, generation == loadGeneration else { return }
        loadingRangeScanStopped = false
        recentThumbnailReadyDays = 0
        loadState = .loading
        isLoadingFiles = true
        hasCompletedFileScan = false
        do {
            // Pull-to-refresh keeps the published snapshot while Android
            // re-queries handles and removes only confirmed missing objects.
            // Android's FHD resume is keyed by the explicit handle snapshot,
            // not by whether a metadata row happened to reach the UI yet.
            let preserveExisting = preserve ?? (!allFiles.isEmpty || resumeSnapshot != nil)
            if !preserveExisting {
                catalog.clear()
                sections.removeAll()
                previewFiles.removeAll()
            }
            let initialFiles = allFiles
            let accumulator = ScanAccumulator()
            accumulator.publishedIDs = Set(initialFiles.map(\.id))
            accumulator.recordInitialLogicalFiles(initialFiles)
            let result = try await scanCatalog(preserveExisting, resumeSnapshot, preserveExisting, { [weak self] in
                guard let self else { return 12 }
                return await self.nextScanBatchSize(generation: generation, accumulator: accumulator)
            }) { [weak self] batch in
                guard let self else { throw CancellationError() }
                try await self.acceptBatch(batch, generation: generation, accumulator: accumulator)
            }
            guard !Task.isCancelled, generation == loadGeneration else { return }
            if !result.removedHandles.isEmpty {
                let removed = initialFiles.filter { result.removedHandles.contains($0.id) }
                var survivorsByBucket: [String: [CameraFile]] = [:]
                for file in result.files {
                    survivorsByBucket[PreviewPhotoDelete.logicalBucketKey(file), default: []].append(file)
                }
                var preserved: [CameraFile] = []
                for old in removed {
                    if let survivor = survivorsByBucket[PreviewPhotoDelete.logicalBucketKey(old)]?
                        .first(where: { PreviewPhotoDelete.isDualCardBackupCopy(old, $0) && $0.id != old.id }) {
                        await migrateThumbnail(old, survivor)
                        preserved.append(survivor)
                    }
                }
                await thumbnailFillQueue.remove(result.removedHandles)
                await invalidateThumbnailState(removed, preserved)
            }
            guard !Task.isCancelled, generation == loadGeneration else { return }
            // Repository returns the merged logical rows in stable display
            // order, including dual-card membership replacements.
            catalog.replaceAll(result.files)
            if sequentialLoading {
                // A completed or range-bounded catalog is the authoritative
                // shorter-range boundary, just like CameraViewModel's final
                // updateRecentThumbnailReady call.
                recentThumbnailReadyDays = max(
                    recentThumbnailReadyDays,
                    PhotoRatingScanPolicy.dates(allFiles).count
                )
            }
            loadingRangeScanStopped = result.stoppedAtLoadingRange
            if result.handleQueriesSucceeded {
                storageIDsBySlot = photoStorageIDsBySlot(result.filterStorageIDs)
                availableStorageSlots = storageIDsBySlot.keys.sorted()
                let normalizedSlot = normalizedPhotoStorageSlot(filter.storageSlot,
                                                                available: availableStorageSlots,
                                                                scanComplete: true)
                if normalizedSlot != filter.storageSlot { filter.storageSlot = normalizedSlot }
            }
            guard !Task.isCancelled, generation == loadGeneration else { return }
            await thumbnailFillQueue.seed(
                allFiles,
                priorityRange: filter.dateRange,
                loadingRange: catalog.loadingRange(days: photoLoadingRange.days)
            )
            guard !Task.isCancelled, generation == loadGeneration else { return }
            // Monitor return identifies new objects by the authoritative handle
            // delta. Give those rows the same range-independent admission as
            // ObjectAdded; historical rows discovered by a wider scan stay scoped.
            if preserveExisting {
                await thumbnailFillQueue.enqueueNew(result.files.filter {
                    result.addedHandles.contains($0.id) &&
                        !accumulator.hadInitialLogicalFile($0)
                })
            }
            guard !Task.isCancelled, generation == loadGeneration else { return }
            // Android returns at a loading-range boundary before pruning:
            // older files are unscanned, not confirmed absent from the camera.
            await reconcileCache(allFiles, result.handleQueriesSucceeded && result.metadataComplete && !result.stoppedAtLoadingRange)
            // Cache IO can finish after disconnect, preview preemption, or a
            // replacement scan. Android's fileLoadGeneration/camera guard
            // also applies after this iOS-specific suspension boundary.
            guard !Task.isCancelled, generation == loadGeneration else { return }
            loadState = .loaded
            // The scanner may have returned the old finite boundary while
            // settings widened it. Do not advertise that as the new complete
            // catalog before its saved cursor resumes (Android rating plan).
            let needsRangeResume = result.loadingRangeAtStop.map {
                $0.days > 0 && (photoLoadingRange.days == 0 || photoLoadingRange.days > $0.days)
            } ?? false
            hasCompletedFileScan = !needsRangeResume
            isLoadingFiles = needsRangeResume
            if needsRangeResume, let stoppedRange = result.loadingRangeAtStop {
                recentThumbnailReadyDays = min(recentThumbnailReadyDays, stoppedRange.days)
            }
            publishSections()
            updateRatingScanFromCurrentState()
            if !result.addedHandles.isEmpty {
                let added = result.files.filter {
                    result.addedHandles.contains($0.id) &&
                        !accumulator.hadInitialLogicalFile($0) &&
                        Self.isAutoTransferMedia($0)
                }
                if !added.isEmpty { newMediaHandler?(added) }
            }
            // A setting change can occur inside the final batch callback,
            // before hasCompletedFileScan allows the settings path to resume.
            if needsRangeResume {
                let snapshot = await resumeSnapshotProvider()
                guard !Task.isCancelled, generation == loadGeneration else { return }
                loadGeneration &+= 1
                let nextGeneration = loadGeneration
                loadState = .loading
                isLoadingFiles = true
                hasCompletedFileScan = false
                loadTask = Task { [weak self] in
                    await self?.reload(generation: nextGeneration, resumeSnapshot: snapshot, preserve: true)
                }
            } else {
                startThumbnailFillWorker()
            }
        } catch is CancellationError {
            return
        } catch CameraRepositoryError.foregroundPreempted {
            // Remote monitor owns the command channel. Keep the rows already
            // shown and let the monitor dismissal trigger a fresh handle scan.
            guard generation == loadGeneration else { return }
            isLoadingFiles = false
            loadState = allFiles.isEmpty ? .idle : .loaded
            hasCompletedFileScan = false
        } catch {
            guard generation == loadGeneration else { return }
            let failure = CameraErrorPresentation.classify(error, mode: presentationMode)
            if failure.isDisconnected {
                isLoadingFiles = false
                hasCompletedFileScan = false
                loadState = allFiles.isEmpty ? .failed(failure) : .loaded
                onTransportLost?()
                return
            }
            guard !Task.isCancelled else { return }
            // Preserve any already published files. A failed/incomplete scan
            // must not be treated as authoritative empty storage and must not
            // trigger disk-cache reconciliation.
            isLoadingFiles = false
            loadState = allFiles.isEmpty ? .failed(failure) : .loaded
        }
    }

    private func publishSections(originalsSynchronized: Bool = false) {
        updateBackupThumbnailAliases(allFiles)
        if !originalsSynchronized { _ = synchronizeOriginals() }
        // A refreshed catalog may reuse a handle for another file. Resolve
        // current file identity against the indexes, never a stale handle set.
        let loadingRange = catalog.loadingRange(days: photoLoadingRange.days)
        let scopedFiles = loadingRange == nil
            ? allFiles
            : allFiles.filter { file in
                file.captureDate == nil || loadingRange?.contains(file.captureDate) == true
            }
        if scopedFiles != displayedFiles {
            displayedFiles = scopedFiles
            var extensions = Set<String>()
            for file in scopedFiles {
                extensions.insert(file.fileExtension.lowercased())
            }
            availableFilterExtensions = extensions.sorted()
            let groups = PhotoCatalogGrouping.bursts(in: scopedFiles)
            if burstGroups != groups { burstGroups = groups }
            let ids = groups.reduce(into: [UInt32: String]()) { result, group in
                for file in group.files { result[file.id] = group.id }
            }
            if burstIDByFile != ids { burstIDByFile = ids }
            burstFileIDs = Set(ids.keys)
            // Sorting and burst recognition depend on the catalog, not on a
            // filter toggle or every completed rating read (FileListScreen's
            // remember(displayedCameraFiles) and activeRatingValues boundary).
            catalogSections = PhotoCatalogGrouping.byCaptureDay(scopedFiles)
            #if DEBUG
            catalogGroupingCount += 1
            #endif
        }
        normalizeFilterExtensions()
        publishFilteredSections()
        updateRatingScanFromCurrentState()
    }

    private func normalizeFilterExtensions() {
        // Preserve selections throughout scanning and keep the whole selection
        // if even one type still exists, exactly as FileListScreen does.
        if let selected = filter.extensions,
           selected.isEmpty || (hasCompletedFileScan && !isLoadingFiles &&
                                selected.isDisjoint(with: availableFilterExtensions)) {
            filter.extensions = nil
            PhotoFilterPersistence.save(filter)
        }
    }

    private func receiveRatingScan(_ value: PhotoRatingScan) {
        let affectsGrid = filter.rating != nil && ratingScan.values != value.values
        ratingScan = value
        ratingProgress.update(value)
        if affectsGrid { publishFilteredSections() }
    }

    /// Filtering preserves the already sorted catalog's day/file order. The
    /// full-scope burst set must be used even when a date/type/star hides peers.
    private func publishFilteredSections() {
        let transferred = transferredIDs.subtracting(exitingTransferredFileIDs)
        let next = catalogSections.compactMap { section -> PhotoDaySection? in
            let files = PhotoFilter.apply(section.files, state: filter,
                transferredIDs: transferred, storageIDsBySlot: storageIDsBySlot,
                ratingValues: ratingScan.values, protectionAvailable: protectionFilteringEnabled,
                burstFileIDs: burstFileIDs)
            return files.isEmpty ? nil : PhotoDaySection(day: section.day, files: files)
        }
        #if DEBUG
        filteredSectionBuildCount += 1
        #endif
        if sections != next {
            previewFiles = next.flatMap(\.files)
            sections = next
        }
    }

    private func acceptBatch(
        _ batch: [CameraFile],
        generation: Int,
        accumulator: ScanAccumulator
    ) async throws {
        try Task.checkCancellation()
        guard generation == loadGeneration else { throw CancellationError() }
        // Android publishes the scan's storage layout before its batches.
        // Use the same authoritative snapshot while the final result is pending.
        let snapshot = await resumeSnapshotProvider()
        try Task.checkCancellation()
        guard generation == loadGeneration else { throw CancellationError() }
        if let snapshot {
            storageIDsBySlot = photoStorageIDsBySlot(snapshot.filterStorageIDs)
            availableStorageSlots = storageIDsBySlot.keys.sorted()
        }
        let newObjects = batch.filter {
            snapshot?.addedHandles.contains($0.id) == true &&
                !accumulator.publishedIDs.contains($0.id) &&
                !accumulator.hadInitialLogicalFile($0)
        }
        if !newObjects.isEmpty {
            await registerNewThumbnailObjects(newObjects)
            try Task.checkCancellation()
            guard generation == loadGeneration else { throw CancellationError() }
            accumulator.newObjectIDs.formUnion(newObjects.map(\.id))
            await thumbnailFillQueue.enqueueNew(newObjects)
            try Task.checkCancellation()
            guard generation == loadGeneration else { throw CancellationError() }
        }
        var additions: [CameraFile] = []
        for file in batch {
            if accumulator.publishedIDs.insert(file.id).inserted {
                catalog.upsert(file)
                additions.append(file)
            } else if catalog.file(for: file.id) != nil {
                // Membership replacements refresh filters without requeueing
                // a logical photo or fetching its thumbnail a second time.
                catalog.upsert(file)
            }
        }
        publishSections()
        var allCached = !additions.isEmpty
        var batchSettled = !additions.isEmpty
        for file in additions {
            try Task.checkCancellation()
            guard generation == loadGeneration else { throw CancellationError() }
            if thumbnailFillDiskBlocked { allCached = false; batchSettled = false; break }
            if sequentialLoading {
                let allowed = await canFill()
                if transferBusy || previewActive || remoteActive || !allowed { allCached = false }
                try await waitForSequentialChannel()
            } else {
                let allowed = await canFill()
                guard !transferBusy, !previewActive, !remoteActive, allowed else {
                    allCached = false
                    batchSettled = false
                    break
                }
            }
            // Range changes while waiting for the foreground channel must
            // also affect thumbnail admission, not just visible sections.
            let thumbnailRange = catalog.loadingRange(days: photoLoadingRange.days)
            if !accumulator.newObjectIDs.contains(file.id),
               let date = file.captureDate, let thumbnailRange, !thumbnailRange.contains(date) { continue }
            let result = await prefetchBatch([file])
            if result.diskWritesBlocked {
                thumbnailFillDiskBlocked = true
                allCached = false
                batchSettled = false
                break
            }
            for id in result.settled { await thumbnailFillQueue.markSettled(id) }
            allCached = allCached && result.cached.contains(file.id) && !result.interrupted
            batchSettled = batchSettled && result.settled.contains(file.id) && !result.interrupted
        }
        updateRecentThumbnailReadyDays(completedBatch: additions, batchSettled: batchSettled)
        accumulator.batchPolicy.complete(count: additions.count, allCached: allCached)
        // Misses and transient errors are intentionally not marked failed here.
        // They are discovered by the post-scan seed and handled by the same
        // background worker as every other unsettled file, matching Android's
        // prefetchPublishedFileBatch behavior.
        try Task.checkCancellation()
        guard generation == loadGeneration else { throw CancellationError() }
        await Task.yield()
    }

    private func updateRecentThumbnailReadyDays(completedBatch: [CameraFile], batchSettled: Bool) {
        guard batchSettled, !completedBatch.isEmpty else { return }
        let dates = PhotoRatingScanPolicy.dates(allFiles)
        guard !dates.isEmpty else { return }
        var ready = recentThumbnailReadyDays
        for (index, date) in dates.enumerated() {
            if completedBatch.contains(where: { file in
                guard let fileDate = file.captureDate, fileDate.count >= 8 else { return false }
                return String(fileDate.prefix(8)) < date
            }) {
                ready = max(ready, index + 1)
            }
        }
        if recentThumbnailReadyDays != ready {
            recentThumbnailReadyDays = ready
            updateRatingScanFromCurrentState()
        }
    }

    private func nextScanBatchSize(generation: Int, accumulator: ScanAccumulator) async -> Int {
        guard generation == loadGeneration else { return 12 }
        let allowed = await canFill()
        if transferBusy || previewActive || remoteActive || !allowed {
            accumulator.batchPolicy.complete(count: 0, allCached: false)
        }
        return accumulator.batchPolicy.size
    }

    private final class ScanAccumulator: @unchecked Sendable {
        var batchPolicy = CachedThumbnailBatchPolicy()
        var publishedIDs = Set<UInt32>()
        var initialLogicalByBucket: [String: [CameraFile]] = [:]
        var newObjectIDs = Set<UInt32>()

        func recordInitialLogicalFiles(_ files: [CameraFile]) {
            initialLogicalByBucket.removeAll(keepingCapacity: true)
            for file in files {
                initialLogicalByBucket[PreviewPhotoDelete.logicalBucketKey(file), default: []].append(file)
            }
        }

        func hadInitialLogicalFile(_ file: CameraFile) -> Bool {
            initialLogicalByBucket[PreviewPhotoDelete.logicalBucketKey(file)]?
                .contains { PreviewPhotoDelete.isDualCardBackupCopy(file, $0) } == true
        }
    }

    func cancelLoading() {
        guard !sequentialLoading else { return }
        loadGeneration &+= 1
        loadTask?.cancel()
        loadTask = nil
        isLoadingFiles = false
    }

    /// Android pauses the metadata pipeline while an interactive FHD preview
    /// owns the camera channel, retaining the published rows for resumption.
    func pauseForPreview() {
        previewActive = true
        updateRatingScanFromCurrentState()
        guard !sequentialLoading else { return }
        guard isLoadingFiles else { return }
        previewPausedScan = true
        loadGeneration &+= 1
        loadTask?.cancel()
        loadTask = nil
        isLoadingFiles = false
    }

    func resumeAfterPreview() {
        previewActive = false
        guard transportAvailable else { return }
        updateRatingScanFromCurrentState()
        if sequentialLoading { wakeThumbnailFill(); return }
        guard !remoteActive else { return }
        if remoteRefreshPending {
            remoteRefreshPending = false
            refreshAfterRemote()
            return
        }
        guard previewPausedScan else { return }
        previewPausedScan = false
        loadTask?.cancel()
        loadGeneration &+= 1
        let generation = loadGeneration
        loadState = .loading
        isLoadingFiles = true
        hasCompletedFileScan = false
        loadTask = Task { [weak self] in
            let snapshot = await self?.resumeSnapshotProvider()
            guard !Task.isCancelled else { return }
            await self?.reload(generation: generation, resumeSnapshot: snapshot)
        }
    }

    /// Android criteriaForPersistence reads live state, not the popup's old
    /// capture. A later STA edit must never revive protection after reset.
    func filterForPersistence(_ requested: PhotoFilterState) -> PhotoFilterState {
        var next = requested
        if !protectionFilteringEnabled { next.protectedOnly = filter.protectedOnly }
        return next
    }

    func setFilter(_ requested: PhotoFilterState) {
        var filter = requested
        filter.ratingDays = PhotoFilterPersistence.normalizedRatingDays(filter.ratingDays)
        if self.filter != filter { self.filter = filter }
        if !filter.untransferredOnly && !exitingTransferredFileIDs.isEmpty { exitingTransferredFileIDs.removeAll() }
        PhotoFilterPersistence.save(filter)
        normalizeFilterExtensions()
        publishFilteredSections()
        updateRatingScanFromCurrentState()
        guard !sequentialLoading else { return }
        Task { [weak self] in
            guard let self else { return }
            await thumbnailFillQueue.updatePriorityRange(allFiles, range: filter.dateRange)
            await thumbnailFillQueue.retryFailed(excluding: blockedThumbnailRetryHandles())
            startThumbnailFillWorker()
        }
    }

    /// Persists the Android-compatible newest-shooting-day scope. Shrinking
    /// only changes the presented set and queue admission. If an earlier
    /// bounded scan retained a handle snapshot, widening resumes that same
    /// snapshot instead of starting a second enumeration from the camera.
    func setPhotoLoadingRange(_ range: PhotoLoadingRange) {
        let previous = photoLoadingRange
        guard previous != range else { return }
        PhotoFilterPersistence.savePhotoLoadingRange(range)
        photoLoadingRange = range
        loadingRangeRevision &+= 1
        let rangeRevision = loadingRangeRevision
        let widened = previous.days > 0 && (range.days == 0 || range.days > previous.days)
        if transportAvailable, widened, loadingRangeScanStopped, hasCompletedFileScan, scanCatalog != nil {
            // Close readiness synchronously, before rating evaluation can run.
            // Snapshot acquisition may suspend; the old completed catalog must
            // not become a fixed scan for the newly expanded scope.
            loadTask?.cancel()
            loadGeneration &+= 1
            let generation = loadGeneration
            loadState = .loading
            isLoadingFiles = true
            hasCompletedFileScan = false
            recentThumbnailReadyDays = 0
            loadTask = Task { [weak self] in
                guard let self else { return }
                let snapshot = await resumeSnapshotProvider()
                guard !Task.isCancelled, generation == loadGeneration, transportAvailable else { return }
                await reload(generation: generation, resumeSnapshot: snapshot, preserve: true)
            }
        }
        publishSections()
        updateRatingScanFromCurrentState()
        let allowed = catalog.loadingRange(days: range.days)
        Task { [weak self] in
            guard let self, self.loadingRangeRevision == rangeRevision, transportAvailable else { return }
            await thumbnailFillQueue.updateLoadingRange(allFiles, range: allowed)
            await thumbnailFillQueue.wake()
            guard self.loadingRangeRevision == rangeRevision, transportAvailable else { return }
            appliedPhotoLoadingDays = range.days
            updateRatingScanFromCurrentState()
        }
    }

    /// Feeds the Android-equivalent rating lifecycle. The UI owns the switch,
    /// pause boundary and selected rating days; the controller owns snapshot,
    /// cache, progress and cancellation semantics.
    func updateRatingScan(enabled: Bool, paused: Bool = false,
                          recentThumbnailReadyDays: Int = 0,
                          ratingDays: Int = PhotoFilterState.defaultRatingDays,
                          files: [CameraFile]? = nil) {
        let input = PhotoRatingScanInput(
            files: files ?? allFiles,
            paused: paused,
            useObjectRating: !sequentialLoading,
            staConnection: sequentialLoading,
            listLoading: isLoadingFiles,
            recentThumbnailReadyDays: recentThumbnailReadyDays,
            ratingDays: ratingDays,
            photoLoadingDays: photoLoadingRange.days,
            appliedPhotoLoadingDays: appliedPhotoLoadingDays,
            hasCompletedFileScan: hasCompletedFileScan
        )
        ratingScanController.update(input, enabled: enabled && transportAvailable)
    }

    private func updateRatingScanFromCurrentState() {
        updateRatingScan(
            enabled: filter.ratingEnabled,
            paused: transferBusy || previewActive || remoteActive,
            recentThumbnailReadyDays: recentThumbnailReadyDays,
            ratingDays: filter.ratingDays,
            files: allFiles
        )
    }

    func cancelRatingScan() {
        ratingScanController.cancel()
    }

    /// TransferViewModel exposes the same foreground gate Android feeds into
    /// CameraViewModel. A running transfer owns the PTP channel, so the list
    /// fill worker must stop and wake only after the transfer becomes idle.
    func setTransferBusy(_ busy: Bool) {
        guard transferBusy != busy else { return }
        transferBusy = busy
        updateRatingScanFromCurrentState()
        if sequentialLoading {
            if !busy { wakeThumbnailFill() }
            return
        }
        fillResumeTask?.cancel()
        fillResumeTask = nil
        if busy {
            // Android's collectLatest cancels the active background-fill
            // coroutine as soon as a transfer takes ownership. Cancelling the
            // waiter also cancels its sole thumbnail flight, so the first file
            // chunk is not left waiting behind a full GetThumb transaction.
            fillTask?.cancel()
        } else {
            // A cancelled worker clears fillWorkerActive in its defer. Wait
            // for that cleanup before restarting or startThumbnailFillWorker
            // would observe the old worker and lose this resume edge.
            let stoppingWorker = fillTask
            fillResumeTask = Task { [weak self] in
                await stoppingWorker?.value
                guard let self, !Task.isCancelled, !self.transferBusy else { return }
                self.startThumbnailFillWorker()
            }
        }
    }

    /// Reawaken background filling after a remote/FHD full-screen owner closes.
    func wakeThumbnailFill() {
        guard !sequentialLoading || hasCompletedFileScan else { return }
        startThumbnailFillWorker()
    }

    /// Remote monitor can capture new media, therefore its return path starts
    /// a fresh handle enumeration rather than resuming the old scan snapshot.
    /// Android RemoteScreen sets its page gate before loading any parameters.
    /// Drain the current command, then stop before the next metadata request;
    /// cancelling a live iOS PTP transaction would invalidate the connection.
    func pauseForRemote() async {
        remotePageOwners += 1
        guard !remoteActive else { return }
        remoteActive = true
        updateRatingScanFromCurrentState()
        await setRemoteGate(true)
        guard !sequentialLoading else { return }
        await loadTask?.value
        isLoadingFiles = false
    }

    func resumeAfterRemote(isConnected: Bool) async {
        guard remotePageOwners > 0 else { return }
        remotePageOwners -= 1
        guard remotePageOwners == 0, remoteActive else { return }
        remoteActive = false
        updateRatingScanFromCurrentState()
        // Balance pauseForRemote's ownership here instead of relying on the
        // monitor model to release the same repository flag as a side effect.
        // The fresh handle scan must not be queued until the foreground gate
        // is visibly open, matching Android setRemoteActive(false).
        await setRemoteGate(false)
        guard isConnected else { return }
        if sequentialLoading { wakeThumbnailFill(); return }
        if previewActive { remoteRefreshPending = true; return }
        refreshAfterRemote()
    }

    private func refreshAfterRemote() {
        guard transportAvailable, scanCatalog != nil else { return }
        loadTask?.cancel()
        loadGeneration &+= 1
        let generation = loadGeneration
        loadState = .loading
        isLoadingFiles = true
        hasCompletedFileScan = false
        loadTask = Task { [weak self] in
            await self?.reload(generation: generation, resumeSnapshot: nil, preserve: true)
        }
    }

    func finishTransferredExit(_ fileID: UInt32) {
        guard exitingTransferredFileIDs.remove(fileID) != nil else { return }
        publishSections()
    }

    func useOriginalStore(_ store: TransferOriginalStore) {
        if originalStore !== store {
            originalObservation?.cancel(); originalObservation = nil
            originalStore = store
            // The new observer gets current folder membership and scans Photos.
            // Historical notifications cannot prove that an album asset remains.
            observedOriginalRevision = store.currentRevision
        }
        guard originalObservation == nil else { return }
        originalObservation = Task { [weak self, store] in
            for await _ in store.updates() {
                guard !Task.isCancelled, let self, self.originalStore === store else { return }
                self.originalStoreDidChange()
            }
        }
    }

    private func originalStoreDidChange() {
        if synchronizeOriginals(), loadState == .loaded { publishSections(originalsSynchronized: true) }
    }

    @discardableResult private func synchronizeOriginals() -> Bool {
        let album = transferIndexDirectory.map(PhotoLibraryTransferStaging.isStaging) ?? false
        let snapshot = originalStore.membership(allFiles, root: transferIndexDirectory,
            mode: transferIndexStorageMode, since: observedOriginalRevision, album: album)
        var ids = snapshot.ids
        if album {
            for (name, sizes) in snapshot.publishedAlbumSizes {
                albumOriginals[name, default: []].formUnion(sizes)
            }
            ids = Set(allFiles.lazy.filter { self.matchesIndexedAlbumOriginal($0) }.map(\.id))
        }
        let changed = snapshot.revision != observedOriginalRevision || ids != transferredIDs
        if filter.untransferredOnly {
            exitingTransferredFileIDs.formUnion(ids.subtracting(transferredIDs).intersection(snapshot.publishedIDs))
        }
        observedOriginalRevision = snapshot.revision
        if ids != transferredIDs { transferredIDs = ids }
        if changed { transferOriginalIndexRevision &+= 1 }
        return changed
    }

    /// Queue retries use the task's captured destination folder, not today's
    /// storage preference. Reuse the current index without synchronous I/O.
    func hasTransferredOriginal(_ file: CameraFile, folderName: String?, directory: URL?) -> Bool {
        guard let directory, transferIndexDirectory == directory else { return false }
        if PhotoLibraryTransferStaging.isStaging(directory) { return matchesIndexedAlbumOriginal(file) }
        return originalStore.original(for: file, folder: folderName, root: directory) != nil
    }

    private func matchesIndexedAlbumOriginal(_ file: CameraFile) -> Bool {
        guard let sizes = albumOriginals[transferDirectoryLookupKey(file.fileName)] else { return false }
        return file.size == UInt64(UInt32.max) ? !sizes.isEmpty : sizes.contains(file.size)
    }

    /// FileListScreen admits a disconnected batch only when every source is
    /// in the exported-original index for the currently selected destination.
    func canEnqueueManually(_ files: [CameraFile], connected: Bool,
                            directory: URL?, storageMode: TransferStorageMode) -> Bool {
        guard !files.isEmpty, let directory else { return false }
        if connected { return true }
        guard transferIndexDirectory == directory else { return false }
        return files.allSatisfy { file in
            let folder = transferStorageFolderName(file: file, mode: storageMode)
            return hasTransferredOriginal(file, folderName: folder, directory: directory)
        }
    }

    /// Android refreshes the exported-original index independently of the
    /// queue. This keeps the list's "untransferred" filter correct even when
    /// the app is reopened with an empty in-memory queue.
    func refreshTransferredIDs(directory: URL?, storageMode: TransferStorageMode,
                               resetDirectoryIndex: Bool = false, pendingAlbumFiles: [CameraFile] = [],
                               scanAlbum: @escaping @Sendable ([CameraFile], URL) async throws -> [String: Set<UInt64>] = {
                                   try await PhotoLibraryTransferImporter.indexedOriginals($0, in: $1)
                               }) {
        if transferIndexDirectory != directory { albumOriginals.removeAll() }
        transferIndexDirectory = directory
        transferIndexStorageMode = storageMode
        useOriginalStore(originalStore)
        let previousAlbumScan = albumIndexTask
        previousAlbumScan?.cancel()
        if let directory, PhotoLibraryTransferStaging.isStaging(directory) {
            originalStore.select(directory)
            let files = allFiles + pendingAlbumFiles
            albumIndexTask = Task { [weak self] in
                await previousAlbumScan?.value
                while !Task.isCancelled {
                    self?.originalStoreDidChange()
                    guard let revision = self?.observedOriginalRevision,
                          let store = self?.originalStore else { return }
                    let scan = Task.detached(priority: .utility) {
                        try await scanAlbum(files, directory)
                    }
                    let result = await withTaskCancellationHandler {
                        await scan.result
                    } onCancel: { scan.cancel() }
                    guard let indexed = try? result.get(),
                          !Task.isCancelled, let self, self.transferIndexDirectory == directory,
                          self.originalStore === store else { return }
                    // Consume publications before comparing the scan snapshot.
                    // A scan started before a commit cannot replace its marker.
                    self.originalStoreDidChange()
                    guard revision == self.observedOriginalRevision else { continue }
                    if self.albumOriginals != indexed {
                        self.albumOriginals = indexed
                        let updated = self.synchronizeOriginals()
                        if !updated { self.transferOriginalIndexRevision &+= 1 }
                        if updated, self.loadState == .loaded { self.publishSections(originalsSynchronized: true) }
                    }
                    return
                }
            }
        } else {
            originalStore.refresh(directory: directory, mode: storageMode, reset: resetDirectoryIndex)
        }
        originalStoreDidChange()
    }

    /// Compatibility entry point for older callers/tests that only know the
    /// former boolean setting.
    func refreshTransferredIDs(directory: URL?, organizeByDate: Bool) {
        refreshTransferredIDs(directory: directory, storageMode: organizeByDate ? .byDay : .unified)
    }

    func clearFilter() { setFilter(PhotoFilterState()) }

    private func waitForSequentialChannel() async throws {
        while true {
            try Task.checkCancellation()
            guard transportAvailable else { throw CancellationError() }
            if !transferBusy && !previewActive && !remoteActive, await canFill() { return }
            try await Task.sleep(for: .milliseconds(50))
        }
    }

    private func thumbnailRetryBecameReady() async {
        guard transportAvailable else { return }
        // The current scan already owns ordered first reads. Leave one wake
        // pending so its post-scan worker can promote anything due meanwhile.
        await thumbnailFillQueue.wake()
        guard !isLoadingFiles, loadState == .loaded else { return }
        await thumbnailFillQueue.retryFailed(excluding: blockedThumbnailRetryHandles())
        guard transportAvailable, !isLoadingFiles else { return }
        startThumbnailFillWorker()
    }

    private func startThumbnailFillWorker() {
        guard transportAvailable, !thumbnailFillDiskBlocked else { return }
        if fillWorkerActive {
            Task { await thumbnailFillQueue.wake() }
            return
        }
        fillWorkerActive = true
        fillWorkerGeneration &+= 1
        let generation = fillWorkerGeneration
        fillTask = Task { [weak self] in
            guard let self else { return }
            defer {
                if self.fillWorkerGeneration == generation { self.fillWorkerActive = false }
            }
            while !Task.isCancelled {
                guard self.transportAvailable, !self.thumbnailFillDiskBlocked else { return }
                guard let polled = await thumbnailFillQueue.poll() else {
                    guard await thumbnailFillQueue.waitForWake(), !Task.isCancelled else { return }
                    // Android promotes transient failures only after an external
                    // wake-up (network/session/foreground state), never in a
                    // hot loop. Keep the same retry boundary here.
                    await thumbnailFillQueue.retryFailed(excluding: blockedThumbnailRetryHandles())
                    continue
                }
                let id = polled.id
                // Android's queue resolves the current file when a task is
                // consumed. Do not capture a one-time catalog snapshot here:
                // ObjectAdded can enqueue a file after the worker starts.
                guard let file = self.catalog.file(for: id) else {
                    continue
                }
                if sequentialLoading {
                    do { try await waitForSequentialChannel() }
                    catch { return }
                    let result = await prefetchBatch([file])
                    if result.diskWritesBlocked {
                        thumbnailFillDiskBlocked = true
                        await thumbnailFillQueue.returnToFront(id, expectedRevision: polled.revision, owner: polled.owner)
                        return
                    }
                    let settled = result.settled
                    await thumbnailFillQueue.finish(id, expectedRevision: polled.revision,
                        owner: polled.owner, settled: settled.contains(id))
                    continue
                }
                guard !self.transferBusy, await canFill() else {
                    await thumbnailFillQueue.returnToFront(id, expectedRevision: polled.revision, owner: polled.owner)
                    return
                }
                let result = await prefetchBatch([file])
                if result.diskWritesBlocked {
                    thumbnailFillDiskBlocked = true
                    await thumbnailFillQueue.returnToFront(id, expectedRevision: polled.revision, owner: polled.owner)
                    return
                }
                let settled = result.settled
                // The Android worker treats a foreground owner taking the
                // channel as a pause, not as a thumbnail failure. The session
                // prefetch closure can return an empty set when that gate
                // closes during the request, so check it before classifying
                // the result and put the item back on the same scan revision.
                guard !self.transferBusy, await canFill() else {
                    await thumbnailFillQueue.returnToFront(id, expectedRevision: polled.revision, owner: polled.owner)
                    return
                }
                await thumbnailFillQueue.finish(id, expectedRevision: polled.revision,
                    owner: polled.owner, settled: settled.contains(id))
            }
        }
    }
}
