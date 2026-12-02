import Combine
import Foundation

/// FileListScreen.buildLatestTaskIndexByHandle: queue order determines the
/// latest attempt, irrespective of status or the UUID used as its identity.
func latestTransferTaskIndices(_ items: [TransferQueueItem]) -> [UInt32: Int] {
    var result: [UInt32: Int] = [:]
    result.reserveCapacity(items.count)
    for (index, item) in items.enumerated() { result[item.file.id] = index }
    return result
}

/// High-frequency transfer progress has its own invalidation scope. Keeping it
/// on `TransferQueueViewModel.objectWillChange` caused the entire photo grid to
/// be recomputed for every 200 ms sample even though only one badge and the
/// queue capsule needed the value.
@MainActor
final class TransferQueueProgressViewModel: ObservableObject {
    @Published fileprivate(set) var activeProgress: TransferActiveProgress?
}

@MainActor
final class TransferQueueViewModel: ObservableObject {
    @Published private(set) var snapshot = TransferQueueSnapshot(items: [], isTransferring: false, pauseAfterCurrent: false) {
        // @Published emits before assignment. Keep the previous index valid
        // during synchronous subscribers, then replace it with the new snapshot.
        didSet { latestTaskIndices = latestTransferTaskIndices(snapshot.items) }
    }
    let progressModel = TransferQueueProgressViewModel()
    var activeProgress: TransferActiveProgress? { progressModel.activeProgress }
    private let queue: TransferQueue
    var originalStore: TransferOriginalStore { queue.originalStore }
    private var observation: Task<Void, Never>?
    private var progressObservation: Task<Void, Never>?
    private var latestTaskIndices: [UInt32: Int] = [:]

    init(queue: TransferQueue) {
        self.queue = queue
        observation = Task { [weak self] in
            let stream = await queue.snapshots()
            for await value in stream {
                guard !Task.isCancelled else { return }
                guard let self else { return }
                self.snapshot = value
            }
        }
        progressObservation = Task { [weak self] in
            let stream = await queue.progressSnapshots()
            for await value in stream {
                guard !Task.isCancelled else { return }
                self?.progressModel.activeProgress = value
            }
        }
    }

    deinit { observation?.cancel(); progressObservation?.cancel() }

    func task(for fileID: UInt32, canonicalFileID: UInt32? = nil) -> TransferQueueItem? {
        let direct = latestTaskIndices[fileID]
        let canonical = canonicalFileID.flatMap { latestTaskIndices[$0] }
        switch (direct, canonical) {
        case let (direct?, canonical?): return snapshot.items[max(direct, canonical)]
        case let (direct?, nil): return snapshot.items[direct]
        case let (nil, canonical?): return snapshot.items[canonical]
        case (nil, nil): return nil
        }
    }

    func deletePreviewPhotos(_ targets: [PreviewPhotoDeleteTarget],
                             session: CameraSession, permission: PTPCommandPermission,
                             onCatalogUpdated: @escaping @MainActor @Sendable ([CameraFile], [CameraFile]) async -> Void,
                             selectionIssue: @escaping @MainActor @Sendable () -> String?) async -> [PreviewPhotoDeleteResult] {
        let handles = Set(targets.map { $0.file.id })
        let slots = targets.map { $0.slot.map(String.init) ?? "single" }.joined(separator: ",")
        let trace = PreviewPhotoDeleteDiagnostics.begin(
            "photo=\(targets.first?.file.fileExtension ?? "") slots=\(slots)")
        let queue = self.queue
        let results = await queue.withPreviewDeleteReservation(handles: handles, targetCount: targets.count, trace: trace) {
            let context = await session.repository.previewPhotoDeleteContext()
            trace.record(context)
            return await session.repository.deletePreviewPhotos(targets, permission: permission, trace: trace,
                                                                onCatalogUpdated: onCatalogUpdated) {
                let blockedByQueue = await queue.snapshot().blocksPreviewDeletion(handles: handles)
                if blockedByQueue {
                    trace.record("blocked: transfer queue became active")
                    return false
                }
                if let issue = await selectionIssue() {
                    trace.record("blocked: \(issue)")
                    return false
                }
                return true
            }
        }
        return results
    }

    func enqueue(_ file: CameraFile, storageMode: TransferStorageMode, effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil, taskID: UUID? = nil) {
        Task { _ = await queue.enqueue(file, storageMode: storageMode, effects: effects, photoEffectsEnabled: photoEffectsEnabled, id: taskID ?? UUID()) }
    }
    func enqueue(_ file: CameraFile, organizeByDate: Bool = false, effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil, taskID: UUID? = nil) {
        enqueue(file, storageMode: organizeByDate ? .byDay : .unified, effects: effects, photoEffectsEnabled: photoEffectsEnabled, taskID: taskID)
    }
    func acceptCrop(_ file: CameraFile, selection: JpegCropSelection, storageMode: TransferStorageMode,
                    session: CameraSession? = nil, directory: URL? = nil,
                    effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil,
                    taskID: UUID? = nil) async -> Bool {
        guard !Task.isCancelled,
              await queue.enqueueCrop(file, selection: selection, storageMode: storageMode, effects: effects, photoEffectsEnabled: photoEffectsEnabled, id: taskID ?? UUID()) != nil else { return false }
        if let directory { Task { await queue.start(session: session, directory: directory) } }
        return true
    }

    func enqueueCrop(_ file: CameraFile, selection: JpegCropSelection, storageMode: TransferStorageMode,
                     session: CameraSession? = nil, directory: URL? = nil,
                     effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil) {
        Task {
            guard await queue.enqueueCrop(file, selection: selection, storageMode: storageMode, effects: effects, photoEffectsEnabled: photoEffectsEnabled) != nil else { return }
            if let directory { await queue.start(session: session, directory: directory) }
        }
    }
    func enqueueCrop(_ file: CameraFile, task: LosslessCropTask, storageMode: TransferStorageMode,
                     session: CameraSession? = nil, directory: URL? = nil,
                     effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil) {
        Task {
            guard await queue.enqueueCrop(file, task: task, storageMode: storageMode, effects: effects, photoEffectsEnabled: photoEffectsEnabled) != nil else { return }
            if let directory { await queue.start(session: session, directory: directory) }
        }
    }
    func enqueueCrop(_ file: CameraFile, task: LosslessCropTask, organizeByDate: Bool = false,
                     session: CameraSession? = nil, directory: URL? = nil,
                     effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil) {
        enqueueCrop(file, task: task, storageMode: organizeByDate ? .byDay : .unified,
                    session: session, directory: directory, effects: effects, photoEffectsEnabled: photoEffectsEnabled)
    }
    /// Batch entry point used by Android's collapsed burst preview. Tasks are
    /// appended in source order and the worker is started once, so a burst
    /// cannot interleave with another enqueue between members.
    func enqueue(_ files: [CameraFile], autoStart session: CameraSession?, directory: URL?, storageMode: TransferStorageMode, effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil, taskIDs: [UUID]? = nil) {
        guard !files.isEmpty else { return }
        Task {
            let added = await queue.enqueue(files, storageMode: storageMode, effects: effects, photoEffectsEnabled: photoEffectsEnabled, ids: taskIDs)
            guard !added.isEmpty else { return }
            if let directory { await queue.start(session: session, directory: directory) }
        }
    }
    func enqueue(_ files: [CameraFile], autoStart session: CameraSession?, directory: URL?, organizeByDate: Bool = false, effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil, taskIDs: [UUID]? = nil) {
        enqueue(files, autoStart: session, directory: directory, storageMode: organizeByDate ? .byDay : .unified, effects: effects, photoEffectsEnabled: photoEffectsEnabled, taskIDs: taskIDs)
    }
    func enqueue(_ files: [CameraFile], storageMode: TransferStorageMode, effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil, taskIDs: [UUID]? = nil) {
        guard !files.isEmpty else { return }
        Task {
            await queue.enqueue(files, storageMode: storageMode, effects: effects, photoEffectsEnabled: photoEffectsEnabled, ids: taskIDs)
        }
    }
    func enqueue(_ files: [CameraFile], organizeByDate: Bool = false, effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil, taskIDs: [UUID]? = nil) {
        enqueue(files, storageMode: organizeByDate ? .byDay : .unified, effects: effects, photoEffectsEnabled: photoEffectsEnabled, taskIDs: taskIDs)
    }
    /// Android's automatic-new-media entry point deduplicates by logical
    /// identity before adding and starts the worker only when the user has not
    /// deferred transfer start.
    func enqueueAutomatic(_ files: [CameraFile], mode: AutoTransferMode, session: CameraSession?, directory: URL?, autoStart: Bool, storageMode: TransferStorageMode, effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil) {
        guard mode != .off, !files.isEmpty, let session, let directory else { return }
        Task {
            let accepted = await queue.enqueueAutomatic(files, mode: mode, storageMode: storageMode, effects: effects, photoEffectsEnabled: photoEffectsEnabled)
            if !accepted.isEmpty, autoStart {
                await queue.start(session: session, directory: directory)
            }
        }
    }
    func enqueueAutomatic(_ files: [CameraFile], mode: AutoTransferMode, session: CameraSession?, directory: URL?, autoStart: Bool, organizeByDate: Bool = false, effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil) {
        enqueueAutomatic(files, mode: mode, session: session, directory: directory, autoStart: autoStart,
                         storageMode: organizeByDate ? .byDay : .unified, effects: effects, photoEffectsEnabled: photoEffectsEnabled)
    }
    func enqueue(_ file: CameraFile, autoStart session: CameraSession?, directory: URL?, storageMode: TransferStorageMode, effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil, taskID: UUID? = nil) {
        Task {
            guard await queue.enqueue(file, storageMode: storageMode, effects: effects, photoEffectsEnabled: photoEffectsEnabled, id: taskID ?? UUID()) != nil else { return }
            if let directory { await queue.start(session: session, directory: directory) }
        }
    }
    func enqueue(_ file: CameraFile, autoStart session: CameraSession?, directory: URL?, organizeByDate: Bool = false, effects: PhotoEffectsSettings? = nil, photoEffectsEnabled: Bool? = nil, taskID: UUID? = nil) {
        enqueue(file, autoStart: session, directory: directory, storageMode: organizeByDate ? .byDay : .unified, effects: effects, photoEffectsEnabled: photoEffectsEnabled, taskID: taskID)
    }
    func attach(session: CameraSession?, directory: URL?, resetDirectoryIndex: Bool = false) {
        Task { await queue.attach(session: session, directory: directory, resetDirectoryIndex: resetDirectoryIndex) }
    }
    func detach() { Task { await queue.detach() } }
    func start(session: CameraSession?, directory: URL) { Task { await queue.startPendingTransfers(session: session, directory: directory) } }
    func pause() { Task { await queue.pauseAfterCurrentFile() } }
    func resume() { Task { await queue.resume() } }
    func withdraw(id: UUID) { Task { await queue.withdraw(id: id) } }
    func beginRemoval(id: UUID) async -> Set<UUID> { await queue.beginRemoval(id: id) }
    func beginClearQueue() async -> Set<UUID> { await queue.beginClearQueue() }
    func finishClearQueue(targetIDs: Set<UUID>) async { await queue.finishClearQueue(targetIDs: targetIDs) }
    func retryFailed(excluding ids: Set<UUID> = []) { Task { await queue.retryFailed(excluding: ids) } }
    func retry(id: UUID) { Task { await queue.retry(id: id) } }
    func remove(id: UUID) async -> Bool { await queue.remove(id: id) }
    func remove(ids: Set<UUID>) async -> Set<UUID> { await queue.remove(ids: ids) }
    func removeAndReturnRetained(ids: Set<UUID>) async -> Set<UUID> { await queue.removeAndReturnRetained(ids: ids) }
    func clearFinished() { Task { await queue.clearFinished() } }
}
