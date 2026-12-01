import XCTest
@testable import ZTransfer

final class ScanBatchPolicyTests: XCTestCase {
    func testReviewKnownNewestPhotoIsNotHiddenBehindUnloadedOldFilesWhenIndexUnavailable() async throws {
        let wire = STAScriptTransport([
            .init(PTPConstants.getStorageIDs, payload: staU32Array([1])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([2])),
            .init(PTPConstants.getObjectInfo, [2], payload: objectInfo(2, date: "20261108T120000")),
            .init(PTPConstants.getStorageIDs, payload: staU32Array([1])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([2, 90, 91])),
            .init(PTPConstants.getObjectInfo, [91], payload: objectInfo(91, date: "20261101T120000")),
            .init(PTPConstants.getObjectInfo, [90], payload: objectInfo(90, date: "20261031T120000"))
        ])
        let repository = CameraRepository(session: PTPSession(transport: wire))
        let album = try await repository.scanCatalog()
        XCTAssertEqual(album.files.first?.id, 2, "The photo list already knows the latest capture")
        let catalog = try await repository.openRemoteReviewCatalog()
        let photos = try await catalog.loadNextPage(pageSize: 1)
        XCTAssertEqual(photos.first?.file.id, 2, "Review must start with the same known latest capture")
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 1, "One unknown head is enough; do not scan the remaining old files before showing the latest")
    }

    func testReviewUsesFreshDatesForReusedCardAndRefreshesAgainAfterNewCapture() async throws {
        let info = PTPDeviceInfo(standardVersion: 100, vendorExtensionID: 10,
            vendorExtensionVersion: 100, vendorExtensionDescription: "Nikon", functionalMode: 0,
            manufacturer: "Nikon", model: "Z50_2", version: "1", serialNumber: "review",
            operations: [PTPConstants.getObjectsMetadata], events: [], properties: [], captureFormats: [], imageFormats: [])
        func index(_ entries: [(UInt32, UInt8)]) -> Data {
            var data = staInteger(UInt32(100)) + staInteger(UInt32(entries.count))
            for (id, day) in entries {
                data.append(staInteger(id)); data.append(Data(repeating: 0, count: 5))
                data.append(contentsOf: [0, 0, 12, day, 11]); data.append(staInteger(UInt16(2026)))
            }
            return data
        }
        let wire = STAScriptTransport([
            .init(PTPConstants.getStorageIDs, payload: staU32Array([1])),
            // The old body's larger-numbered file is last in the raw array.
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([2, 90])),
            .init(PTPConstants.getObjectsMetadata, [1, 0, 0], payload: index([(90, 1), (2, 8), (999, 9)])),
            .init(PTPConstants.getObjectInfo, [2], payload: objectInfo(2, date: "20261108T120000", name: "DSC_0002.JPG")),
            .init(PTPConstants.getObjectInfo, [90], payload: objectInfo(90, date: "20261101T120000", name: "DSC_9999.JPG")),
            .init(PTPConstants.getStorageIDs, payload: staU32Array([1])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([2, 3, 90])),
            .init(PTPConstants.getObjectsMetadata, [1, 0, 0], payload: index([(90, 1), (2, 8), (3, 9), (999, 10)])),
            .init(PTPConstants.getObjectInfo, [3], payload: objectInfo(3, date: "20261109T120000")),
            .init(PTPConstants.getObjectInfo, [2], payload: objectInfo(2, date: "20261108T120000"))
        ])
        let repository = CameraRepository(session: PTPSession(transport: wire), deviceInfo: info)
        await repository.setRemoteActive(true)
        let first = try await repository.openRemoteReviewCatalog()
        let oldPage = try await first.loadNextPage(pageSize: 1)
        XCTAssertEqual(oldPage.map(\.file.id), [2])
        let reopened = try await repository.openRemoteReviewCatalog()
        let newPage = try await reopened.loadNextPage(pageSize: 1)
        XCTAssertEqual(newPage.map(\.file.id), [3])
        XCTAssertFalse(newPage.contains { $0.id == 999 }, "An index entry absent from current handles must never be shown")
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0, "Only page metadata plus one lookahead is read, not the entire card")
    }

    func testReviewRejectedDateIndexKeepsLazyCameraOrderWithoutFailingReview() async throws {
        let info = PTPDeviceInfo(standardVersion: 100, vendorExtensionID: 10,
            vendorExtensionVersion: 100, vendorExtensionDescription: "", functionalMode: 0,
            manufacturer: "", model: "", version: "", serialNumber: "",
            operations: [PTPConstants.getObjectsMetadata], events: [], properties: [], captureFormats: [], imageFormats: [])
        let wire = STAScriptTransport([
            .init(PTPConstants.getStorageIDs, payload: staU32Array([1])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1, 2])),
            .init(PTPConstants.getObjectsMetadata, [1, 0, 0], response: 0x2005),
            .init(PTPConstants.getObjectInfo, [2], payload: objectInfo(2)),
            .init(PTPConstants.getObjectInfo, [1], payload: objectInfo(1))
        ])
        let repository = CameraRepository(session: PTPSession(transport: wire), deviceInfo: info)
        let catalog = try await repository.openRemoteReviewCatalog()
        let photos = try await catalog.loadNextPage()
        XCTAssertEqual(photos.map(\.file.id), [2, 1])
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    func testSameSessionRefreshDoesNotUseCachedOlderDaysToStopNewestDayMidBatch() async throws {
        for scope in [PhotoLoadingRange.one, .three, .five, .ten] {
            let album = STAAlbumAccess(storageIDs: [1], prefetchedHandles: nil,
                directObjectRead: false, deviceInfo: nil)
            let previousIDs = (1...scope.days).map(UInt32.init)
            let newIDs = (UInt32(scope.days + 1)...UInt32(scope.days + 7)).map { $0 }
            let wire = STAScriptTransport([
                .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array(previousIDs))
            ] + previousIDs.reversed().map { id in
                .init(PTPConstants.getObjectInfo, [id], payload: objectInfo(id, date: String(format: "202610%02dT120000", id)))
            } + [
                .init(PTPConstants.getStorageIDs, payload: staU32Array([1])),
                .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array(previousIDs + newIDs))
            ] + newIDs.reversed().map { id in
                .init(PTPConstants.getObjectInfo, [id], payload: objectInfo(id, date: "20261108T120000"))
            })
            let repository = CameraRepository(session: PTPSession(transport: wire), staAlbum: album)
            _ = try await repository.scanCatalog(loadingRange: scope)
            let result = try await repository.scanCatalog(preserveExisting: true, detectNewHandles: true,
                loadingRange: scope, nextBatchSize: { 3 })
            XCTAssertEqual(Set(result.files.filter { $0.captureDate == "20261108T120000" }.map(\.id)), Set(newIDs))
            let range = try XCTUnwrap(newestCaptureDaysRange(result.files, days: scope.days))
            XCTAssertEqual(range.end, "20261108")
            XCTAssertEqual(Set(result.files.filter { range.contains($0.captureDate) }
                .compactMap { validPhotoCaptureDay($0.captureDate) }).count, scope.days)
            XCTAssertFalse(result.stoppedAtLoadingRange, "No newly read metadata has crossed into an older day")
            let remaining = await wire.remaining
            XCTAssertEqual(remaining, 0)
        }
    }

    func testUSBScanYieldsWithinBatchToPhotoAndResumesWithoutSkippingHandles() async throws {
        let target = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: target, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: target) }
        let entered = GateTestLatch(), release = GateTestLatch()
        let size = transferChunkSize + 1
        var script: [STAExchange] = [
            .init(PTPConstants.getStorageIDs, payload: staU32Array([1])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array(Array(1...8))),
            .init(PTPConstants.getObjectInfo, [8], payload: objectInfo(8)),
            .init(PTPConstants.getObjectInfo, [7], payload: objectInfo(7)),
            .init(PTPConstants.getPartialObjectEx, [8, 0, 0, UInt32(transferChunkSize), 0],
                  payload: Data(repeating: 9, count: Int(transferChunkSize))),
            .init(PTPConstants.getPartialObjectEx, [8, UInt32(transferChunkSize), 0, 1, 0], payload: Data([9])),
        ]
        script += (1...6).reversed().map { .init(PTPConstants.getObjectInfo, [UInt32($0)], payload: objectInfo(UInt32($0))) }
        let wire = STAScriptTransport(script)
        let repository = CameraRepository(session: PTPSession(transport: wire), isUSBConnection: true)
        let scan = Task {
            try await repository.scanCatalog(nextBatchSize: { 48 }) { batch in
                if batch.map(\.id) == [8] {
                    await wire.beforeNextReply(PTPConstants.getObjectInfo) {
                        await entered.signal()
                        await release.wait()
                    }
                }
            }
        }
        await entered.wait()
        let photo = Task {
            try await repository.downloadResult(handle: 8, size: size, fileName: "8.JPG", to: target)
        }
        let deadline = ContinuousClock.now.advanced(by: .seconds(2))
        while await repository.cameraSchedulerSnapshot().queued == 0, ContinuousClock.now < deadline { await Task.yield() }
        let queued = await repository.cameraSchedulerSnapshot().queued
        XCTAssertEqual(queued, 1)
        await release.signal()
        let result = try await photo.value
        let catalog = try await scan.value
        XCTAssertEqual(result.bytes, size)
        XCTAssertEqual(catalog.files.map(\.id), Array(UInt32(1)...8).reversed())
        XCTAssertTrue(catalog.metadataComplete)
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    @MainActor
    func testTypeSelectionNormalizesOnlyAfterScanAndPersistsWholeSelection() async throws {
        let original = PhotoFilterPersistence.load()
        defer { PhotoFilterPersistence.save(original) }
        let jpg = CameraFile(id: 1, storageID: 1, format: 0x3801, size: 10,
            fileName: "photo.JPG", captureDate: "20261016T120000", isProtected: false)
        for selection: Set<String> in [[".nef"], [".nef", ".jpg"], []] {
            for emptyCatalog in [false, true] {
                let files = emptyCatalog ? [] : [jpg]
                let gate = ScanThumbnailAdmissionGate()
                let model = PhotoListViewModel(scanCatalog: { _, _, _, _, onBatch in
                    try await onBatch(files)
                    _ = await gate.wait()
                    return PhotoScanResult(files: files, removedHandles: [], addedHandles: [],
                        handleQueriesSucceeded: true, metadataComplete: true)
                }, setRemoteGate: { _ in })
                defer { model.cancelLoading() }
                model.setFilter(PhotoFilterState(extensions: selection))
                model.load()
                for _ in 0..<200 {
                    if await gate.isWaiting { break }
                    try await Task.sleep(for: .milliseconds(5))
                }
                let waiting = await gate.isWaiting
                XCTAssertTrue(waiting)
                XCTAssertTrue(model.isLoadingFiles)
                XCTAssertFalse(model.hasCompletedFileScan)
                XCTAssertEqual(model.filter.extensions, selection.isEmpty ? nil : selection)
                await gate.release()
                for _ in 0..<200 where model.isLoadingFiles {
                    try await Task.sleep(for: .milliseconds(5))
                }
                XCTAssertFalse(model.isLoadingFiles)
                XCTAssertTrue(model.hasCompletedFileScan)
                let expected = !emptyCatalog && selection.contains(".jpg") ? selection : nil
                XCTAssertEqual(model.filter.extensions, expected)
                XCTAssertEqual(PhotoFilterPersistence.load().extensions, expected)
                XCTAssertEqual(model.sections.flatMap(\.files), files)
                // A later filter edit is subject to the same completed catalog.
                model.setFilter(PhotoFilterState(extensions: [".mov"]))
                XCTAssertNil(model.filter.extensions)
                XCTAssertNil(PhotoFilterPersistence.load().extensions)
            }
        }
    }

    func testOrdinaryThumbnailProtocolMissSettlesButTransientErrorsRemainRetryable() async throws {
        for code in [PTPConstants.noThumbnailPresent, PTPConstants.invalidObjectHandle, PTPConstants.deviceBusy, PTPConstants.responseOK] {
            let transportFailure = code == PTPConstants.responseOK
            let wire = STAScriptTransport([
                .init(PTPConstants.getThumb, [1], response: code),
                .init(PTPConstants.getThumb, [1], payload: Data([1, 2, 3]))
            ])
            if transportFailure {
                await wire.beforeNextReply(PTPConstants.getThumb) { throw URLError(.networkConnectionLost) }
            }
            let repository = CameraRepository(session: PTPSession(transport: wire))
            let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
            defer { try? FileManager.default.removeItem(at: root) }
            let store = PhotoThumbnailStore(disk: PhotoThumbnailDiskCache(root: root))
            let file = CameraFile(id: 1, storageID: 1, format: 0x3801, size: 100,
                fileName: "photo.JPG", captureDate: "20261001T120000", isProtected: false)
            do {
                let result = try await store.prefetchOutcome(file: file, identity: "camera",
                    validate: { !$0.isEmpty }) {
                    try await repository.thumbnail(handle: 1, priority: .backgroundThumbnail)
                }
                XCTAssertNotEqual(code, PTPConstants.deviceBusy)
                XCTAssertFalse(transportFailure)
                XCTAssertEqual(result, .settled)
            } catch PTPSessionError.responseCode(let response) {
                XCTAssertEqual(response, PTPConstants.deviceBusy)
                XCTAssertEqual(code, PTPConstants.deviceBusy)
            } catch let error as URLError {
                XCTAssertTrue(transportFailure)
                XCTAssertEqual(error.code, .networkConnectionLost)
            }
            // A lost connection invalidates its PTP session. Keep the same cache
            // while replacing the failed session, as a reconnect must do.
            let retryRepository = transportFailure
                ? CameraRepository(session: PTPSession(transport: wire)) : repository
            let retry = try await store.prefetchOutcome(file: file, identity: "camera",
                validate: { !$0.isEmpty }) {
                try await retryRepository.thumbnail(handle: 1, priority: .backgroundThumbnail)
            }
            XCTAssertEqual(retry, .settled)
            let commands = await wire.commands.count
            XCTAssertEqual(commands, code == PTPConstants.deviceBusy || transportFailure ? 2 : 1)
            let blocked = await store.diskWritesBlocked
            XCTAssertFalse(blocked)
        }
    }

    @MainActor
    func testRealSecondCacheWriteFailureStopsWorkerAndPreservesCachedReads() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let disk = PhotoThumbnailDiskCache(root: root)
        let cameraDirectory = disk.openCamera(identity: "camera").target("probe").deletingLastPathComponent()
        defer {
            try? FileManager.default.setAttributes([.posixPermissions: 0o755], ofItemAtPath: cameraDirectory.path)
            try? FileManager.default.removeItem(at: root)
        }
        let store = PhotoThumbnailStore(disk: disk)
        let files: [CameraFile] = [1, 2, 3].map { id in
            CameraFile(id: UInt32(id), storageID: 1, format: 0x3801, size: 100,
                fileName: "\(id).JPG", captureDate: "20261001T120000", isProtected: false)
        }
        let requests = STARecorder<UInt32>()
        let model = PhotoListViewModel(scanCatalog: { _, _, _, _, _ in
            PhotoScanResult(files: files, removedHandles: [], addedHandles: [],
                handleQueriesSucceeded: true, metadataComplete: true, filterStorageIDs: [1])
        }, prefetchBatch: { batch in
            var result = ThumbnailBatchResult()
            for file in batch {
                let outcome = try? await store.prefetchOutcome(file: file, identity: "camera") {
                    await requests.append(file.id)
                    if file.id == 2 {
                        try FileManager.default.setAttributes([.posixPermissions: 0o555], ofItemAtPath: cameraDirectory.path)
                    }
                    return Data([1, 2, 3])
                }
                if outcome?.isSettled == true { result.settled.insert(file.id) }
                result.diskWritesBlocked = await store.diskWritesBlocked
            }
            return result
        }, canFill: { true }, setRemoteGate: { _ in }, sequentialLoading: true)
        defer { model.cancelLoading() }
        model.load()
        for _ in 0..<200 where !model.thumbnailFillDiskBlocked {
            try await Task.sleep(for: .milliseconds(5))
        }
        XCTAssertTrue(model.thumbnailFillDiskBlocked)
        let fetched = await requests.values
        XCTAssertEqual(fetched, [1, 2])
        let stoppedQueue = await model.thumbnailFillQueue.state()
        XCTAssertEqual(stoppedQueue.pending, [2, 3])
        XCTAssertEqual(stoppedQueue.settled, [1])
        XCTAssertTrue(stoppedQueue.failed.isEmpty)
        try FileManager.default.setAttributes([.posixPermissions: 0o755], ofItemAtPath: cameraDirectory.path)
        let cached = try await store.prefetchOutcome(file: files[0], identity: "camera") {
            XCTFail("The first cached photo remains readable while writes are blocked")
            return Data()
        }
        XCTAssertEqual(cached, .cached)
        model.wakeThumbnailFill()
        await model.reload()
        let afterWake = await requests.values
        XCTAssertEqual(afterWake, [1, 2])
    }

    @MainActor
    func testDiskFailureStopsScanAndBackgroundPrefetchForTheConnection() async throws {
        for duringScan in [true, false] {
            let files: [CameraFile] = [1, 2, 3].map { id in
                CameraFile(id: UInt32(id), storageID: 1, format: 0x3801, size: 100,
                    fileName: "\(id).JPG", captureDate: "20261001T120000", isProtected: false)
            }
            let requested = STARecorder<UInt32>()
            let model = PhotoListViewModel(scanCatalog: { _, _, _, _, onBatch in
                if duringScan { try await onBatch(files) }
                return PhotoScanResult(files: files, removedHandles: [], addedHandles: [],
                    handleQueriesSucceeded: true, metadataComplete: true, filterStorageIDs: [1])
            }, prefetchBatch: { batch in
                for file in batch { await requested.append(file.id) }
                if batch.contains(where: { $0.id == 2 }) {
                    return ThumbnailBatchResult(diskWritesBlocked: true)
                }
                return ThumbnailBatchResult(settled: Set(batch.map(\.id)))
            }, canFill: { true }, setRemoteGate: { _ in }, sequentialLoading: true)
            defer { model.cancelLoading() }
            model.load()
            for _ in 0..<200 where !model.thumbnailFillDiskBlocked {
                try await Task.sleep(for: .milliseconds(5))
            }
            XCTAssertTrue(model.thumbnailFillDiskBlocked)
            XCTAssertEqual(model.availableFiles.count, 3)
            let before = await requested.values
            XCTAssertEqual(before, [1, 2])
            // An ordinary rescan keeps this connection's stop latch.
            await model.reload()
            model.wakeThumbnailFill()
            let after = await requested.values
            XCTAssertEqual(after, [1, 2])
        }
    }

    @MainActor
    func testDeletedInflightThumbnailCannotSettleReusedHandle() async throws {
        let old = CameraFile(id: 7, storageID: 1, format: 0x3801, size: 100,
            fileName: "old.JPG", captureDate: "20261001T120000", isProtected: false)
        let new = CameraFile(id: 7, storageID: 1, format: 0x3801, size: 200,
            fileName: "new.JPG", captureDate: "20261002T120000", isProtected: false)
        let gate = ScanThumbnailAdmissionGate()
        let fetched = STARecorder<String>()
        let model = PhotoListViewModel(scanCatalog: { _, _, _, _, _ in
            PhotoScanResult(files: [old], removedHandles: [], addedHandles: [],
                handleQueriesSucceeded: true, metadataComplete: true, filterStorageIDs: [1])
        }, prefetchBatch: { files in
            for file in files {
                await fetched.append(file.fileName)
                if file.fileName == "old.JPG" { _ = await gate.wait() }
            }
            return ThumbnailBatchResult(settled: Set(files.map(\.id)))
        }, canFill: { true }, setRemoteGate: { _ in }, sequentialLoading: true)
        defer { model.cancelLoading() }
        model.load()
        for _ in 0..<200 {
            if await gate.isWaiting { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        let waiting = await gate.isWaiting
        XCTAssertTrue(waiting)
        await model.applyCatalogUpdate([])
        await model.applyCatalogUpdate([new])
        await gate.release()
        for _ in 0..<200 {
            if await fetched.values.count >= 2 { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        let requests = await fetched.values
        XCTAssertEqual(requests, ["old.JPG", "new.JPG"])
    }

    @MainActor
    func testDeletedSettledHandleCanFetchNewPhotoReusingThatHandle() async throws {
        let old = CameraFile(id: 7, storageID: 1, format: 0x3801, size: 100,
            fileName: "old.JPG", captureDate: "20261001T120000", isProtected: false)
        let new = CameraFile(id: 7, storageID: 1, format: 0x3801, size: 200,
            fileName: "new.JPG", captureDate: "20261002T120000", isProtected: false)
        let fetched = STARecorder<String>()
        let invalidated = STARecorder<UInt32>()
        let model = PhotoListViewModel(scanCatalog: { _, _, _, _, onBatch in
            try await onBatch([old])
            return PhotoScanResult(files: [old], removedHandles: [], addedHandles: [],
                handleQueriesSucceeded: true, metadataComplete: true, filterStorageIDs: [1])
        }, prefetchBatch: { files in
            for file in files { await fetched.append(file.fileName) }
            let ids = Set(files.map(\.id))
            return ThumbnailBatchResult(settled: ids, cached: ids)
        }, canFill: { true }, invalidateThumbnailState: { files in
            for file in files { await invalidated.append(file.id) }
        }, setRemoteGate: { _ in }, sequentialLoading: true)
        defer { model.cancelLoading() }
        model.load()
        for _ in 0..<200 where model.isLoadingFiles { try await Task.sleep(for: .milliseconds(5)) }
        // The stream can coalesce deletion and creation into one snapshot.
        await model.applyCatalogUpdate([new])
        for _ in 0..<200 {
            if await fetched.values.count >= 2 { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        let requests = await fetched.values
        XCTAssertEqual(requests, ["old.JPG", "new.JPG"])
        let removed = await invalidated.values
        XCTAssertEqual(removed, [7])
    }

    @MainActor
    func testNewConnectionReadsCurrentDualCardFilesWithoutPublishingDeletedPrimary() async throws {
        let album = STAAlbumAccess(storageIDs: [1, 0x10001], prefetchedHandles: nil,
            directObjectRead: false, deviceInfo: nil)
        let wire = STAScriptTransport([
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([3])),
            .init(PTPConstants.getObjectHandles, [0x10001, .max, 0], payload: staU32Array([1])),
            .init(PTPConstants.getObjectInfo, [3], payload: objectInfo(3, storage: 1, date: "20261001T130000", name: "new.JPG")),
            .init(PTPConstants.getObjectInfo, [1], payload: objectInfo(1, storage: 0x10001, date: "20261001T120000", name: "old.JPG"))
        ])
        let repository = CameraRepository(session: PTPSession(transport: wire), staAlbum: album)
        let published = STARecorder<[UInt32]>()
        let model = PhotoListViewModel(scanCatalog: { preserve, cursor, detect, next, batch in
            XCTAssertFalse(preserve)
            XCTAssertFalse(detect)
            XCTAssertNil(cursor)
            return try await repository.scanCatalog(preserveExisting: preserve, resumeSnapshot: cursor,
                detectNewHandles: detect, nextBatchSize: next) { files in
                    await published.append(files.map(\.id))
                    try await batch(files)
                }
        }, prefetchBatch: { files in
            let ids = Set(files.map(\.id))
            return ThumbnailBatchResult(settled: ids, cached: ids)
        }, canFill: { true }, setRemoteGate: { _ in }, sequentialLoading: true)
        model.setNewMediaHandler { _ in XCTFail("Initial discovery is not a new capture event") }
        model.load()
        XCTAssertTrue(model.availableFiles.isEmpty)
        for _ in 0..<200 where model.isLoadingFiles { try await Task.sleep(for: .milliseconds(10)) }
        XCTAssertTrue(model.hasCompletedFileScan)
        XCTAssertEqual(model.availableFiles.map(\.id), [3, 1])
        XCTAssertEqual(model.availableFiles.first(where: { $0.id == 1 })?.storageIDs, [0x10001])
        let rows = await published.values.flatMap { $0 }
        XCTAssertEqual(rows, [3, 1])
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    @MainActor
    func testNewConnectionFailureStaysEmptyWithoutAuthoritativeCacheReconcile() async throws {
        var losses = 0
        let model = PhotoListViewModel(scanCatalog: { preserve, cursor, detect, _, _ in
            XCTAssertFalse(preserve)
            XCTAssertFalse(detect)
            XCTAssertNil(cursor)
            throw CameraRepositoryError.transportLost
        }, reconcileCache: { _, _ in XCTFail("Failure is not authoritative") },
            setRemoteGate: { _ in }, sequentialLoading: true, onTransportLost: { losses += 1 })
        model.setNewMediaHandler { _ in XCTFail("No new media on failure") }
        model.load()
        for _ in 0..<200 where model.isLoadingFiles { try await Task.sleep(for: .milliseconds(10)) }
        XCTAssertEqual(losses, 1)
        XCTAssertTrue(model.availableFiles.isEmpty)
        XCTAssertTrue(model.sections.isEmpty)
        XCTAssertFalse(model.hasCompletedFileScan)
        if case .failed = model.loadState {} else { XCTFail("Expected disconnected failure") }
    }

    @MainActor
    func testInitialListWaitsForCurrentCameraFilesAndDoesNotReplayAutomaticTransfers() async throws {
        let files = [8, 7].map { id in CameraFile(id: UInt32(id), storageID: 1,
            format: 0x3801, size: 100, fileName: "\(id).JPG", captureDate: "20261001T130000", isProtected: false) }
        let entered = GateTestLatch(), release = GateTestLatch()
        let requests = STARecorder<Bool>()
        let model = PhotoListViewModel(scanCatalog: { preserve, cursor, detect, _, onBatch in
            await requests.append(!preserve && !detect && cursor == nil)
            await entered.signal()
            await release.wait()
            try await onBatch(files)
            return PhotoScanResult(files: files, removedHandles: [], addedHandles: [],
                handleQueriesSucceeded: true, metadataComplete: true, filterStorageIDs: [1])
        }, prefetchBatch: { files in
            let ids = Set(files.map(\.id))
            return ThumbnailBatchResult(settled: ids, cached: ids)
        }, canFill: { true }, setRemoteGate: { _ in }, sequentialLoading: true)
        model.setNewMediaHandler { _ in XCTFail("Reconnect must not transfer the whole initial catalog") }
        model.load()
        await entered.wait()
        XCTAssertTrue(model.availableFiles.isEmpty)
        XCTAssertTrue(model.sections.isEmpty)
        await release.signal()
        for _ in 0..<200 where model.isLoadingFiles { try await Task.sleep(for: .milliseconds(10)) }
        XCTAssertTrue(model.hasCompletedFileScan)
        XCTAssertEqual(model.availableFiles.map(\.id), [8, 7])
        model.load() // Same-connection page entry keeps the completed catalog.
        let flags = await requests.values
        XCTAssertEqual(flags, [true])
    }
    @MainActor
    func testReconnectionPublishesFreshSessionWithoutCatalogInheritance() async throws {
        let preferences = UserDefaults(suiteName: "sta_connection")!
        let keys = ["wireless_mode", CameraPresentationMode.preferenceKey]
        let previous = keys.map { preferences.object(forKey: $0) }
        defer {
            for (key, value) in zip(keys, previous) {
                if let value { preferences.set(value, forKey: key) }
                else { preferences.removeObject(forKey: key) }
            }
        }
        for reset in [false, true] {
            let guid = String(repeating: "1", count: 32)
            let album = STAAlbumAccess(storageIDs: [1], prefetchedHandles: nil,
                directObjectRead: false, deviceInfo: nil)
            let oldWire = STAScriptTransport([
                .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([7])),
                .init(PTPConstants.getObjectInfo, [7], payload: objectInfo(7))
            ])
            let old = CameraRepository(session: PTPSession(transport: oldWire), staAlbum: album,
                transportCameraIdentifier: guid)
            let next = CameraRepository(session: PTPSession(transport: STAScriptTransport([])),
                staAlbum: album, transportCameraIdentifier: guid)
            let service = STACatalogReplayService([old, next])
            let model = ConnectionViewModel(wifiService: service)
            model.select(wirelessMode: .sta)
            await model.connectSelectedWiFi()
            let source = try XCTUnwrap(model.cameraSession)
            _ = try await old.scanCatalog()
            await model.handleTransportLost(source)
            XCTAssertNil(model.cameraSession)
            // A cancelled attempt or pairing reset must not reintroduce old catalog rows.
            model.cancelWiFiConnection()
            if reset { await model.resetSTAPairing() }
            await model.connectSelectedWiFi(reconnect: true)
            let replacement = try XCTUnwrap(model.cameraSession)
            XCTAssertFalse(source === replacement)
            let cursor = await next.scanSnapshotForResume()
            XCTAssertNil(cursor)
            let list = PhotoListViewModel.cached(session: replacement)
            XCTAssertTrue(list.availableFiles.isEmpty)
            XCTAssertTrue(list.sections.isEmpty)
            PhotoListViewModel.evict(session: replacement)
            await model.handleTransportLost(source) // Late old failure cannot retire replacement.
            XCTAssertTrue(model.cameraSession === replacement)
        }
    }
    func testAndroidWarmupGrowthColdAndInterruptedRules() {
        XCTAssertEqual(fileScanBatchSize(processed: 0, requested: 12, fastFirstBatch: true), 1)
        XCTAssertEqual(fileScanBatchSize(processed: 1, requested: 12, fastFirstBatch: true), 3)
        XCTAssertEqual(fileScanBatchSize(processed: 2, requested: 12, fastFirstBatch: true), 2)
        XCTAssertEqual(fileScanBatchSize(processed: 4, requested: 12, fastFirstBatch: true), 12)
        XCTAssertEqual(fileScanBatchSize(processed: 16, requested: 24, fastFirstBatch: true), 24)
        XCTAssertEqual(fileScanBatchSize(processed: 40, requested: 48, fastFirstBatch: true), 48)
        XCTAssertEqual(fileScanBatchSize(processed: 0, requested: 20, fastFirstBatch: false), 20)
        XCTAssertEqual(fileScanBatchSize(processed: 1, requested: 1, fastFirstBatch: true), 1)
        var policy = CachedThumbnailBatchPolicy()
        for count in [1, 3, 0, 11] {
            policy.complete(count: count, allCached: true)
            XCTAssertEqual(policy.size, 12)
        }
        policy.complete(count: 12, allCached: true)
        XCTAssertEqual(policy.size, 24)
        policy.complete(count: 24, allCached: true)
        XCTAssertEqual(policy.size, 48)
        for _ in 0..<10 { policy.complete(count: 48, allCached: true) }
        XCTAssertEqual(policy.size, 48)
        policy.complete(count: 48, allCached: false)
        XCTAssertEqual(policy.size, 12)
        policy.complete(count: 12, allCached: true)
        policy.complete(count: 0, allCached: false)
        XCTAssertEqual(policy.size, 12)
    }

    @MainActor
    func testProductionScanConsumesListCacheFeedback() async throws {
        for warm in [true, false] {
            let handles = Array(UInt32(1)...88)
            var script: [STAExchange] = [
                .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1])),
                .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array(handles))
            ]
            script += handles.reversed().map {
                .init(PTPConstants.getObjectInfo, [$0], payload: objectInfo($0))
            }
            let wire = STAScriptTransport(script)
            let repository = CameraRepository(session: PTPSession(transport: wire))
            let batches = STARecorder<Int>()
            let model = PhotoListViewModel(scanCatalog: { preserve, snapshot, detect, next, onBatch in
                try await repository.scanCatalog(preserveExisting: preserve, resumeSnapshot: snapshot,
                    detectNewHandles: detect, nextBatchSize: next) { files in
                        await batches.append(files.count)
                        try await onBatch(files)
                    }
            }, prefetchBatch: { files in
                let ids = Set(files.map(\.id))
                return ThumbnailBatchResult(settled: ids, cached: warm ? ids : [])
            }, canFill: { true }, setRemoteGate: { _ in })
            await model.reload()
            XCTAssertTrue(model.hasCompletedFileScan)
            XCTAssertEqual(model.availableFiles.count, 88)
            let sizes = await batches.values
            XCTAssertEqual(sizes, warm ? [1, 3, 12, 24, 48] : [1, 3, 12, 12, 12, 12, 12, 12, 12])
            let remaining = await wire.remaining
            XCTAssertEqual(remaining, 0)
        }
    }

    @MainActor
    func testWideningDuringFinalBatchAutomaticallyResumesRetainedCursor() async throws {
        let key = PhotoFilterPersistence.photoLoadingRangeKey
        let previous = UserDefaults.standard.object(forKey: key)
        defer {
            if let previous { UserDefaults.standard.set(previous, forKey: key) }
            else { UserDefaults.standard.removeObject(forKey: key) }
        }
        PhotoFilterPersistence.savePhotoLoadingRange(.three)
        var script: [STAExchange] = [
            .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1, 2, 3, 4, 5]))
        ]
        // The first pass reads the boundary witness (2); continuation rereads
        // that unaccepted tail without another StorageIDs/Handles request.
        for id: UInt32 in [5, 4, 3, 2, 2, 1] {
            script.append(.init(PTPConstants.getObjectInfo, [id],
                                payload: objectInfo(id, date: "2026100\(id)T120000")))
        }
        let wire = STAScriptTransport(script)
        let repository = CameraRepository(session: PTPSession(transport: wire))
        let requests = STARecorder<Bool>()
        let gate = ScanThumbnailAdmissionGate()
        let model = PhotoListViewModel(scanCatalog: { preserve, cursor, detect, nextBatch, onBatch in
            await requests.append(preserve)
            if preserve { XCTAssertEqual(cursor?.processedHandles, [5, 4, 3]) }
            return try await repository.scanCatalog(preserveExisting: preserve, resumeSnapshot: cursor,
                detectNewHandles: detect, loadingRange: .three,
                currentLoadingRange: { PhotoFilterPersistence.loadPhotoLoadingRange() },
                nextBatchSize: nextBatch, onBatch: onBatch)
        }, resumeSnapshotProvider: { await repository.scanSnapshotForResume() }, prefetchBatch: { batch in
            // Block inside the second published batch, after its range boundary
            // has already been computed by the real repository.
            if batch.contains(where: { $0.id == 4 }) { _ = await gate.wait() }
            let ids = Set(batch.map(\.id))
            return ThumbnailBatchResult(settled: ids, cached: ids)
        }, canFill: { true }, setRemoteGate: { _ in }, sequentialLoading: true)
        defer { model.cancelLoading() }
        model.load()
        for _ in 0..<200 {
            if await gate.isWaiting { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        let waiting = await gate.isWaiting
        XCTAssertTrue(waiting)
        model.setPhotoLoadingRange(.all)
        await gate.release()
        for _ in 0..<200 where model.isLoadingFiles { try await Task.sleep(for: .milliseconds(5)) }
        XCTAssertEqual(model.availableFiles.map(\.id), [5, 4, 3, 2, 1])
        let scans = await requests.values
        XCTAssertEqual(scans, [false, true])
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
        let commands = await wire.commands
        XCTAssertEqual(commands.filter { $0.code == PTPConstants.getStorageIDs }.count, 1)
        XCTAssertEqual(commands.filter { $0.code == PTPConstants.getObjectHandles }.count, 1)

    }

    @MainActor
    func testShrinkingRangeWhileThumbnailAdmissionWaitsSkipsOlderFiles() async throws {
        let key = PhotoFilterPersistence.photoLoadingRangeKey
        let previous = UserDefaults.standard.object(forKey: key)
        defer {
            if let previous { UserDefaults.standard.set(previous, forKey: key) }
            else { UserDefaults.standard.removeObject(forKey: key) }
        }
        PhotoFilterPersistence.savePhotoLoadingRange(.all)
        let files: [CameraFile] = [5, 4].map { id in
            CameraFile(id: UInt32(id), storageID: 1, format: 0x3801, size: 100,
                       fileName: "\(id).JPG", captureDate: "2026100\(id)T120000", isProtected: false)
        }
        let gate = ScanThumbnailAdmissionGate()
        let fetched = STARecorder<UInt32>()
        let model = PhotoListViewModel(scanCatalog: { _, _, _, _, onBatch in
            try await onBatch(files)
            return PhotoScanResult(files: files, removedHandles: [], addedHandles: [],
                handleQueriesSucceeded: true, metadataComplete: true, filterStorageIDs: [1])
        }, prefetchBatch: { batch in
            for file in batch { await fetched.append(file.id) }
            let ids = Set(batch.map(\.id))
            return ThumbnailBatchResult(settled: ids, cached: ids)
        }, canFill: { await gate.wait() }, setRemoteGate: { _ in }, sequentialLoading: true)
        defer { model.cancelLoading() }
        model.load()
        for _ in 0..<200 {
            if await gate.isWaiting { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        let waiting = await gate.isWaiting
        XCTAssertTrue(waiting)
        model.setPhotoLoadingRange(.one)
        await gate.release()
        for _ in 0..<200 where model.isLoadingFiles { try await Task.sleep(for: .milliseconds(5)) }
        XCTAssertFalse(model.isLoadingFiles)
        let requests = await fetched.values
        XCTAssertEqual(requests, [5], "The older row must not reach the thumbnail request closure")
    }

    func testLoadingRangeChangesApplyToTheNextScanBatch() async throws {
        for widen in [true, false] {
            let initial: PhotoLoadingRange = widen ? .three : .all
            let updated: PhotoLoadingRange = widen ? .all : .one
            var script: [STAExchange] = [
                .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1])),
                .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1, 2, 3, 4, 5]))
            ]
            for id: UInt32 in (widen ? [5, 4, 3, 2, 1] : [5, 4, 3, 2]) {
                script.append(.init(PTPConstants.getObjectInfo, [id],
                                    payload: objectInfo(id, date: "2026100\(id)T120000")))
            }
            let range = STARecorder<PhotoLoadingRange>()
            let wire = STAScriptTransport(script)
            let repository = CameraRepository(session: PTPSession(transport: wire))
            let result = try await repository.scanCatalog(loadingRange: initial,
                currentLoadingRange: { await range.values.last ?? initial }, nextBatchSize: { 48 },
                onBatch: { _ in await range.append(updated) })
            XCTAssertEqual(result.files.map(\.id), widen ? [5, 4, 3, 2, 1] : [5])
            XCTAssertEqual(result.stoppedAtLoadingRange, !widen)
            let remaining = await wire.remaining
            XCTAssertEqual(remaining, 0)
        }
    }

    func testDeletionDuringEnumerationCannotRepublishResumeSnapshot() async throws {
        for operation in [PTPConstants.getObjectHandles, PTPConstants.getObjectInfo] {
            var script: [STAExchange] = [
                .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1])),
                .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1, 2, 3, 4, 5]))
            ]
            for id: UInt32 in [5, 4, 3, 2] {
                script.append(.init(PTPConstants.getObjectInfo, [id],
                                    payload: objectInfo(id, date: "2026100\(id)T120000")))
            }
            let wire = STAScriptTransport(script)
            let repository = CameraRepository(session: PTPSession(transport: wire))
            await wire.beforeNextReply(operation) {
                await repository.receiveEvent(STAEvent(code: 0x4003, handle: 1))
            }
            let result = try await repository.scanCatalog(loadingRange: .three, nextBatchSize: { 48 })
            XCTAssertTrue(result.stoppedAtLoadingRange)
            XCTAssertEqual(result.files.map(\.id), [5, 4, 3])
            let snapshot = await repository.scanSnapshotForResume()
            XCTAssertNil(snapshot, "An older in-flight enumeration must not acquire the deletion's new revision")
            let remaining = await wire.remaining
            XCTAssertEqual(remaining, 0)
        }
    }

    func testDeletionInvalidatesBoundedScanBeforeWideningScope() async throws {
        for duringPreview in [false, true] {
            for deleted: UInt32 in [1, 5] {
                let dates: [UInt32: String] = [5: "20261005T120000", 4: "20261004T120000",
                    3: "20261003T120000", 2: "20261002T120000", 1: "20261001T120000"]
                var script: [STAExchange] = [
                    .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1])),
                    .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1, 2, 3, 4, 5]))
                ]
                for id: UInt32 in [5, 4, 3, 2] {
                    script.append(.init(PTPConstants.getObjectInfo, [id], payload: objectInfo(id, date: dates[id]!)))
                }
                let current = ([1, 2, 3, 4, 5] as [UInt32]).filter { $0 != deleted }
                script.append(.init(PTPConstants.getStorageIDs, [], payload: staU32Array([1])))
                script.append(.init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array(current)))
                for id in current.reversed() where id <= 2 {
                    script.append(.init(PTPConstants.getObjectInfo, [id], payload: objectInfo(id, date: dates[id]!)))
                }
                let wire = STAScriptTransport(script)
                let repository = CameraRepository(session: PTPSession(transport: wire))
                let bounded = try await repository.scanCatalog(loadingRange: .three, nextBatchSize: { 48 })
                XCTAssertEqual(bounded.files.map(\.id), [5, 4, 3])
                let before = await repository.scanSnapshotForResume()
                XCTAssertNotNil(before)
                let result: PhotoScanResult
                if duringPreview {
                    await repository.setFHDActive(true)
                    let commandsBefore = await wire.commands.count
                    let scan = Task {
                        try await repository.scanCatalog(preserveExisting: true, resumeSnapshot: before,
                                                         loadingRange: .all, nextBatchSize: { 48 })
                    }
                    for _ in 0..<200 {
                        if await repository.catalogLoading { break }
                        try await Task.sleep(for: .milliseconds(5))
                    }
                    let waiting = await repository.catalogLoading
                    XCTAssertTrue(waiting)
                    let commandsWhilePaused = await wire.commands.count
                    XCTAssertEqual(commandsWhilePaused, commandsBefore)
                    await repository.receiveEvent(STAEvent(code: 0x4003, handle: deleted))
                    let invalidated = await repository.scanSnapshotForResume()
                    XCTAssertNil(invalidated)
                    await repository.setFHDActive(false)
                    result = try await scan.value
                } else {
                    await repository.receiveEvent(STAEvent(code: 0x4003, handle: deleted))
                    let invalidated = await repository.scanSnapshotForResume()
                    XCTAssertNil(invalidated)
                    result = try await repository.scanCatalog(preserveExisting: true, resumeSnapshot: before,
                                                             loadingRange: .all, nextBatchSize: { 48 })
                }
                XCTAssertEqual(result.files.map(\.id), Array(current.reversed()))
                let remaining = await wire.remaining
                XCTAssertEqual(remaining, 0)
            }
        }
    }

    func testBoundedPhotoScanRetainsTailAndWiderScopeResumesIt() async throws {
        let handles: [UInt32] = [1, 2, 3, 4, 5]
        var script: [STAExchange] = [
            .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array(handles)),
        ]
        let dates: [UInt32: String] = [
            5: "20261005T120000", 4: "20261004T120000", 3: "20261003T120000",
            2: "20261002T120000", 1: "20261001T120000",
        ]
        // The Android warm-up reads one object, then a three-object batch.
        // The second batch crosses the three-day boundary after reading 2;
        // handle 1 remains unread in the retained snapshot.
        for id in [5, 4, 3, 2] as [UInt32] {
            script.append(.init(PTPConstants.getObjectInfo, [id], payload: objectInfo(id, date: dates[id]!)))
        }
        // The bounded pass leaves the first out-of-range handle in the
        // snapshot. The wider pass must request that tail again.
        for id: UInt32 in [2, 1] {
            script.append(.init(PTPConstants.getObjectInfo, [id], payload: objectInfo(id, date: dates[id]!)))
        }
        let wire = STAScriptTransport(script)
        let repository = CameraRepository(session: PTPSession(transport: wire))
        let bounded = try await repository.scanCatalog(loadingRange: .three,
                                                        nextBatchSize: { 48 })
        XCTAssertTrue(bounded.stoppedAtLoadingRange)
        XCTAssertEqual(bounded.files.map(\.id), [5, 4, 3])
        let snapshotValue = await repository.scanSnapshotForResume()
        let snapshot = try XCTUnwrap(snapshotValue)
        XCTAssertEqual(snapshot.remainingHandles.flatMap { $0.handles }, [2, 1])

        let resumed = try await repository.scanCatalog(preserveExisting: true,
                                                       resumeSnapshot: snapshot,
                                                       loadingRange: .all,
                                                       nextBatchSize: { 48 })
        XCTAssertFalse(resumed.stoppedAtLoadingRange)
        XCTAssertEqual(resumed.files.map(\.id), [5, 4, 3, 2, 1])
        let finalSnapshot = await repository.scanSnapshotForResume()
        XCTAssertNil(finalSnapshot)
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    @MainActor
    func testDualCardProductionScanPreservesOrderAndWarmGrowth() async throws {
        let handles = Array(UInt32(1)...88)
        var script: [STAExchange] = [
            .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1, 0x10001])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array(handles.filter { $0 % 2 == 0 })),
            .init(PTPConstants.getObjectHandles, [0x10001, .max, 0], payload: staU32Array(handles.filter { $0 % 2 == 1 }))
        ]
        // Independent oracle: two cards alternate timestamps. The first
        // request reads both heads; every subsequent request consumes only
        // the card with the newer head, producing this exact wire sequence.
        script += handles.reversed().map { id in
            .init(PTPConstants.getObjectInfo, [id], payload: objectInfo(id,
                storage: id % 2 == 0 ? 1 : 0x10001, date: String(format: "20261001T12%02d%02d", id / 60, id % 60)))
        }
        let wire = STAScriptTransport(script)
        let repository = CameraRepository(session: PTPSession(transport: wire))
        let batches = STARecorder<[UInt32]>()
        let model = PhotoListViewModel(scanCatalog: { preserve, snapshot, detect, next, onBatch in
            try await repository.scanCatalog(preserveExisting: preserve, resumeSnapshot: snapshot,
                detectNewHandles: detect, nextBatchSize: next) { files in
                    await batches.append(files.map(\.id))
                    try await onBatch(files)
                }
        }, prefetchBatch: { files in
            let ids = Set(files.map(\.id))
            return ThumbnailBatchResult(settled: ids, cached: ids)
        }, canFill: { true }, setRemoteGate: { _ in })
        await model.reload()
        XCTAssertTrue(model.hasCompletedFileScan)
        let published = await batches.values
        XCTAssertEqual(published.map(\.count), [1, 3, 12, 24, 48])
        XCTAssertEqual(published.flatMap { $0 }, Array(handles.reversed()))
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    @MainActor
    func testBoundedScanPreservesOlderMemoryAndDiskThumbnails() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let disk = PhotoThumbnailDiskCache(root: root)
        let store = PhotoThumbnailStore(disk: disk)
        let old = CameraFile(id: 1, storageID: 1, format: 0x3801, size: 100,
            fileName: "old.JPG", captureDate: "20261001T120000", isProtected: false)
        let recent = CameraFile(id: 2, storageID: 1, format: 0x3801, size: 100,
            fileName: "new.JPG", captureDate: "20261005T120000", isProtected: false)
        for file in [old, recent] {
            _ = try await store.prefetchOutcome(file: file, identity: "range-camera") { Data([1, 2, 3]) }
        }
        let decisions = STARecorder<Bool>()
        let model = PhotoListViewModel(scanCatalog: { _, _, _, _, onBatch in
            try await onBatch([recent])
            return PhotoScanResult(files: [recent], removedHandles: [], addedHandles: [],
                handleQueriesSucceeded: true, metadataComplete: true, filterStorageIDs: [1],
                stoppedAtLoadingRange: true)
        }, reconcileCache: { files, authoritative in
            await decisions.append(authoritative)
            if authoritative { await store.reconcile(files: files, identity: "range-camera", directSTA: false) }
        }, setRemoteGate: { _ in })
        defer { model.cancelLoading() }
        model.load()
        for _ in 0..<200 where model.isLoadingFiles { try await Task.sleep(for: .milliseconds(5)) }
        XCTAssertFalse(model.isLoadingFiles)
        let pruning = await decisions.values
        XCTAssertEqual(pruning, [false])
        let memoryHit = try await store.prefetchOutcome(file: old, identity: "range-camera") {
            XCTFail("Bounded scan must preserve the older memory entry")
            return Data()
        }
        XCTAssertEqual(memoryHit, .cached)
        let freshStore = PhotoThumbnailStore(disk: PhotoThumbnailDiskCache(root: root))
        let diskHit = try await freshStore.prefetchOutcome(file: old, identity: "range-camera") {
            XCTFail("A fresh session must retain the older disk entry")
            return Data()
        }
        XCTAssertEqual(diskHit, .cached)
    }

    func testIncompleteMetadataDoesNotDisableDeletionSyncOrNewObjectResolution() async throws {
        let incomplete = Data(objectInfo(1).dropLast())
        let wire = STAScriptTransport([
            .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1])),
            .init(PTPConstants.getObjectInfo, [1], payload: incomplete),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([2])),
            .init(PTPConstants.nikonCompatibilityInit, [], payload: Data()),
            .init(PTPConstants.getObjectInfo, [2], payload: objectInfo(2))
        ])
        let repository = CameraRepository(session: PTPSession(transport: wire))
        let updates = STARecorder<[UInt32]>()
        let stream = await repository.catalogUpdates()
        let observer = Task {
            for await files in stream { await updates.append(files.map(\.id)) }
        }
        let result = try await repository.scanCatalog()
        XCTAssertFalse(result.metadataComplete, "Cache reconciliation must still see incomplete metadata")
        XCTAssertTrue(result.handleQueriesSucceeded)
        XCTAssertEqual(result.files.map(\.id), [1])
        await repository.receiveEvent(STAEvent(code: 0x4003, handle: 1))
        await repository.maintainCatalogIfIdle()
        for _ in 0..<200 {
            if await updates.values.contains([2]) { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        await repository.stopMonitoring()
        await observer.value
        let published = await updates.values
        XCTAssertEqual(published.last, [2])
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    @MainActor
    func testBoundedIncompleteCatalogKeepsEventsAliveWithoutAuthoritativeCachePruning() async throws {
        let key = PhotoFilterPersistence.photoLoadingRangeKey
        let previous = UserDefaults.standard.object(forKey: key)
        defer {
            if let previous { UserDefaults.standard.set(previous, forKey: key) }
            else { UserDefaults.standard.removeObject(forKey: key) }
        }
        PhotoFilterPersistence.savePhotoLoadingRange(.one)
        let wire = STAScriptTransport([
            .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1, 2, 3])),
            .init(PTPConstants.getObjectInfo, [3], payload: objectInfo(3, date: "20261003T120000")),
            .init(PTPConstants.getObjectInfo, [2], payload: Data(objectInfo(2, date: "20261002T120000").dropLast())),
            .init(PTPConstants.getObjectInfo, [1], payload: objectInfo(1, date: "20261001T120000")),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1, 2, 4])),
            .init(PTPConstants.nikonCompatibilityInit, [], payload: Data()),
            .init(PTPConstants.getObjectInfo, [4], payload: objectInfo(4, date: "20261004T120000"))
        ])
        let repository = CameraRepository(session: PTPSession(transport: wire))
        let scans = STARecorder<PhotoScanResult>()
        let reconciliation = STARecorder<Bool>()
        let updates = STARecorder<[UInt32]>()
        let stream = await repository.catalogUpdates()
        let observer = Task {
            for await files in stream { await updates.append(files.map(\.id)) }
        }
        let model = PhotoListViewModel(scanCatalog: { preserve, cursor, detect, nextBatch, onBatch in
            let result = try await repository.scanCatalog(preserveExisting: preserve,
                resumeSnapshot: cursor, detectNewHandles: detect, loadingRange: .one,
                nextBatchSize: nextBatch, onBatch: onBatch)
            await scans.append(result)
            return result
        }, reconcileCache: { _, authoritative in await reconciliation.append(authoritative) },
           setRemoteGate: { _ in })
        defer { model.cancelLoading() }
        model.load()
        for _ in 0..<200 where model.isLoadingFiles { try await Task.sleep(for: .milliseconds(5)) }
        XCTAssertFalse(model.isLoadingFiles)
        let results = await scans.values
        XCTAssertEqual(results.count, 1)
        XCTAssertEqual(results.first?.stoppedAtLoadingRange, true)
        XCTAssertEqual(results.first?.metadataComplete, false)
        let pruning = await reconciliation.values
        XCTAssertEqual(pruning, [false])
        await repository.receiveEvent(STAEvent(code: 0x4003, handle: 3))
        await repository.maintainCatalogIfIdle()
        for _ in 0..<200 {
            if await updates.values.last?.contains(4) == true { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        await repository.stopMonitoring()
        await observer.value
        let finalIDs = await updates.values.last ?? []
        XCTAssertTrue(finalIDs.contains(4))
        XCTAssertFalse(finalIDs.contains(3))
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    func testIncompleteObjectInfoFreezesAdaptiveSizeWithoutDroppingDisplayRow() async throws {
        let handles = Array(UInt32(1)...40)
        var script: [STAExchange] = [
            .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array(handles))
        ]
        script += handles.reversed().map { id in
            let bytes = objectInfo(id)
            return .init(PTPConstants.getObjectInfo, [id], payload: id == 40 ? Data(bytes.dropLast()) : bytes)
        }
        let repository = CameraRepository(session: PTPSession(transport: STAScriptTransport(script)))
        let batches = STARecorder<Int>()
        let result = try await repository.scanCatalog(nextBatchSize: { 48 }) { await batches.append($0.count) }
        XCTAssertFalse(result.metadataComplete)
        XCTAssertEqual(result.files.count, 40)
        let sizes = await batches.values
        XCTAssertEqual(sizes, [1, 3, 12, 12, 12])
    }

    @MainActor
    func testMembershipReplacementUpdatesListBeforeScanEndsWithoutRefetching() async throws {
        let primary = CameraFile(id: 6, storageID: 1, format: 0x3801, size: 100,
            fileName: "backup.JPG", captureDate: "20261001T120000", isProtected: false)
        let replacement = CameraFile(id: 6, storageID: 1, format: 0x3801, size: 100,
            fileName: "backup.JPG", captureDate: "20261001T120000", isProtected: false,
            storageIDs: [1, 0x10001])
        let gate = ScanThumbnailAdmissionGate()
        let fetched = STARecorder<UInt32>()
        let model = PhotoListViewModel(scanCatalog: { _, _, _, _, onBatch in
            try await onBatch([primary])
            try await onBatch([replacement])
            _ = await gate.wait()
            return PhotoScanResult(files: [replacement], removedHandles: [], addedHandles: [],
                handleQueriesSucceeded: true, metadataComplete: true, filterStorageIDs: [1, 0x10001])
        }, prefetchBatch: { batch in
            for file in batch { await fetched.append(file.id) }
            let ids = Set(batch.map(\.id))
            return ThumbnailBatchResult(settled: ids, cached: ids)
        }, canFill: { true }, setRemoteGate: { _ in }, sequentialLoading: true)
        defer { model.cancelLoading() }
        model.load()
        for _ in 0..<200 {
            if await gate.isWaiting { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        let waiting = await gate.isWaiting
        XCTAssertTrue(waiting)
        XCTAssertTrue(model.isLoadingFiles)
        XCTAssertEqual(model.availableFiles.count, 1)
        XCTAssertEqual(model.availableFiles.first?.storageIDs, [1, 0x10001])
        let requests = await fetched.values
        XCTAssertEqual(requests, [6])
        await gate.release()
        for _ in 0..<200 where model.isLoadingFiles { try await Task.sleep(for: .milliseconds(5)) }
    }

    @MainActor
    func testRealDualCardReplacementUpdatesCardTwoFilterDuringScan() async throws {
        let savedFilter = PhotoFilterPersistence.load()
        defer { PhotoFilterPersistence.save(savedFilter) }
        var script: [STAExchange] = [
            .init(PTPConstants.getStorageIDs, [], payload: staU32Array([0x10001, 0x20001])),
            .init(PTPConstants.getObjectHandles, [0x10001, .max, 0], payload: staU32Array([2, 4, 6])),
            .init(PTPConstants.getObjectHandles, [0x20001, .max, 0], payload: staU32Array([1, 3, 5]))
        ]
        for id: UInt32 in [6, 5, 4, 3, 2, 1] {
            let pair = (id + 1) / 2
            script.append(.init(PTPConstants.getObjectInfo, [id], payload: objectInfo(id,
                storage: id % 2 == 0 ? 0x10001 : 0x20001,
                date: "20261001T12000\(pair)", name: "\(pair).JPG")))
        }
        let wire = STAScriptTransport(script)
        let repository = CameraRepository(session: PTPSession(transport: wire))
        let gate = ScanThumbnailAdmissionGate()
        let fetched = STARecorder<UInt32>()
        let model = PhotoListViewModel(scanCatalog: { preserve, cursor, detect, nextBatch, onBatch in
            try await repository.scanCatalog(preserveExisting: preserve, resumeSnapshot: cursor,
                detectNewHandles: detect, nextBatchSize: nextBatch, onBatch: { batch in
                    try await onBatch(batch)
                    if batch.contains(where: { $0.id == 6 && $0.storageIDs.count == 2 }) {
                        _ = await gate.wait()
                    }
                })
        }, resumeSnapshotProvider: { await repository.scanSnapshotForResume() }, prefetchBatch: { batch in
            for file in batch { await fetched.append(file.id) }
            let ids = Set(batch.map(\.id))
            return ThumbnailBatchResult(settled: ids, cached: ids)
        }, canFill: { true }, setRemoteGate: { _ in }, sequentialLoading: true)
        defer { model.cancelLoading() }
        var filter = PhotoFilterState()
        filter.storageSlot = 2
        model.setFilter(filter)
        model.load()
        for _ in 0..<200 {
            if await gate.isWaiting { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        let waiting = await gate.isWaiting
        XCTAssertTrue(waiting)
        XCTAssertTrue(model.isLoadingFiles)
        XCTAssertEqual(model.availableStorageSlots, [1, 2])
        XCTAssertEqual(model.sections.flatMap(\.files).map(\.id), [6])
        let requested = await fetched.values
        XCTAssertEqual(requested, [6])
        await gate.release()
        for _ in 0..<200 where model.isLoadingFiles { try await Task.sleep(for: .milliseconds(5)) }
        XCTAssertEqual(model.sections.flatMap(\.files).map(\.id), [6, 4, 2])
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    func testBackupDuplicateInSameBatchPublishesBothStorageMemberships() async throws {
        var script: [STAExchange] = [
            .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1, 0x10001])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([2, 4, 6])),
            .init(PTPConstants.getObjectHandles, [0x10001, .max, 0], payload: staU32Array([1, 3, 5]))
        ]
        // Equal timestamp/name/size pairs are logical backup duplicates.
        // Equal timestamps keep the earlier storage group, as on Android.
        for id: UInt32 in [6, 5, 4, 3, 2, 1] {
            let pair = (id + 1) / 2
            script.append(.init(PTPConstants.getObjectInfo, [id], payload: objectInfo(id,
                storage: id % 2 == 0 ? 1 : 0x10001,
                date: "20261001T12000\(pair)", name: "\(pair).JPG")))
        }
        let wire = STAScriptTransport(script)
        let repository = CameraRepository(session: PTPSession(transport: wire))
        let batches = STARecorder<[CameraFile]>()
        let result = try await repository.scanCatalog(onBatch: { await batches.append($0) })
        XCTAssertEqual(result.files.map(\.id), [6, 4, 2])
        XCTAssertTrue(result.files.allSatisfy { $0.storageIDs == [1, 0x10001] })
        let published = await batches.values
        XCTAssertEqual(published.map { $0.map(\.id) }, [[6], [4], [2]])
        XCTAssertEqual(published[0][0].storageIDs, [1, 0x10001])
        XCTAssertEqual(published[1][0].storageIDs, [1, 0x10001])
        XCTAssertEqual(published[2][0].storageIDs, [1, 0x10001])
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    func testCompletedResumeRetainsBackupAliasesInNewMediaBaseline() async throws {
        let enumeration: [STAExchange] = [
            .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1, 0x10001])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([2, 4, 6])),
            .init(PTPConstants.getObjectHandles, [0x10001, .max, 0], payload: staU32Array([1, 3, 5]))
        ]
        func metadata(_ ids: [UInt32]) -> [STAExchange] {
            ids.map { id in
                let pair = (id + 1) / 2
                return .init(PTPConstants.getObjectInfo, [id], payload: objectInfo(id,
                    storage: id % 2 == 0 ? 1 : 0x10001,
                    date: "20261001T12000\(pair)", name: "\(pair).JPG"))
            }
        }
        let wire = STAScriptTransport(enumeration + metadata([6, 5, 4, 3, 2, 1]) +
            enumeration + metadata([5, 3, 1]))
        let repository = CameraRepository(session: PTPSession(transport: wire))
        let initial = try await repository.scanCatalog()
        XCTAssertEqual(initial.files.map(\.id), [6, 4, 2])
        // All handles were accepted, including aliases omitted from visible rows.
        let snapshot = PhotoScanSnapshot(sessionID: repository.catalogSessionID, storageIDs: [1, 0x10001],
            handleOrders: [(1, [2, 4, 6]), (0x10001, [1, 3, 5])],
            processedHandles: [1, 2, 3, 4, 5, 6], handleQueriesSucceeded: true,
            filterStorageIDs: [1, 0x10001], directStorageIDsByHandle: [:])
        _ = try await repository.scanCatalog(preserveExisting: true, resumeSnapshot: snapshot)
        let refreshed = try await repository.scanCatalog(preserveExisting: true, detectNewHandles: true)
        XCTAssertTrue(refreshed.addedHandles.isEmpty)
        XCTAssertTrue(refreshed.removedHandles.isEmpty)
        XCTAssertEqual(refreshed.files.map(\.id), [6, 4, 2])
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    func testForeignScanSnapshotCannotSeedAnotherConnectionEvenForSameBody() async throws {
        let album = STAAlbumAccess(storageIDs: [1], prefetchedHandles: nil,
            directObjectRead: false, deviceInfo: nil)
        let oldWire = STAScriptTransport([
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1, 2, 3])),
            .init(PTPConstants.getObjectInfo, [3], payload: objectInfo(3, date: "20261108T120000")),
            .init(PTPConstants.getObjectInfo, [2], payload: objectInfo(2, date: "20261104T120000")),
            .init(PTPConstants.getObjectInfo, [1], payload: objectInfo(1, date: "20261101T120000"))
        ])
        let source = CameraRepository(session: PTPSession(transport: oldWire), staAlbum: album,
            transportCameraIdentifier: "same-camera")
        _ = try await source.scanCatalog(loadingRange: .one)
        let value = await source.scanSnapshotForResume()
        let oldSnapshot = try XCTUnwrap(value)
        let wire = STAScriptTransport([
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([4])),
            .init(PTPConstants.getObjectInfo, [4], payload: objectInfo(4, date: "20261108T130000"))
        ])
        let replacement = CameraRepository(session: PTPSession(transport: wire), staAlbum: album,
            transportCameraIdentifier: "same-camera")
        let result = try await replacement.scanCatalog(preserveExisting: true, resumeSnapshot: oldSnapshot)
        XCTAssertEqual(result.files.map(\.id), [4])
        for transport in [oldWire, wire] {
            let remaining = await transport.remaining
            XCTAssertEqual(remaining, 0)
        }
    }

    func testNewConnectionRereadsReusedHandlesAndNeverRestoresDeletedFiles() async throws {
        let guid = String(repeating: "1", count: 32)
        let album = STAAlbumAccess(storageIDs: [1], prefetchedHandles: nil,
            directObjectRead: false, deviceInfo: nil)
        let oldWire = STAScriptTransport([
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([6, 7])),
            .init(PTPConstants.getObjectInfo, [7], payload: objectInfo(7, name: "deleted.JPG")),
            .init(PTPConstants.getObjectInfo, [6], payload: objectInfo(6, name: "also-deleted.JPG"))
        ])
        let old = CameraRepository(session: PTPSession(transport: oldWire), staAlbum: album,
            transportCameraIdentifier: guid)
        _ = try await old.scanCatalog()
        await old.beginShutdown()
        for identity in [guid, String(repeating: "2", count: 32), nil] as [String?] {
            let wire = STAScriptTransport([
                .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([7, 8])),
                .init(PTPConstants.getObjectInfo, [8], payload: objectInfo(8, date: "20261108T130000", name: "newest.JPG")),
                .init(PTPConstants.getObjectInfo, [7], payload: objectInfo(7, date: "20261108T120000", name: "reused.JPG"))
            ])
            let repository = CameraRepository(session: PTPSession(transport: wire), staAlbum: album,
                transportCameraIdentifier: identity)
            let result = try await repository.scanCatalog()
            XCTAssertEqual(result.files.map(\.id), [8, 7])
            XCTAssertEqual(result.files.map(\.fileName), ["newest.JPG", "reused.JPG"])
            XCTAssertTrue(result.addedHandles.isEmpty)
            XCTAssertTrue(result.files.allSatisfy { $0.captureDate?.hasPrefix("20261108") == true })
            let remaining = await wire.remaining
            XCTAssertEqual(remaining, 0)
        }
        let remaining = await oldWire.remaining
        XCTAssertEqual(remaining, 0)
    }

    func testCancelledDualCardBatchResumesOnlyAcceptedHandles() async throws {
        var script: [STAExchange] = [
            .init(PTPConstants.getStorageIDs, [], payload: staU32Array([1, 0x10001])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([2, 4, 6])),
            .init(PTPConstants.getObjectHandles, [0x10001, .max, 0], payload: staU32Array([1, 3, 5]))
        ]
        // Second publication is cancelled: its heads were read but have not
        // been accepted, so they must be requested again on resume.
        for id: UInt32 in [6, 5, 4, 3, 2, 4, 5, 3, 2, 1] {
            script.append(.init(PTPConstants.getObjectInfo, [id], payload: objectInfo(id,
                storage: id % 2 == 0 ? 1 : 0x10001, date: "20261001T12000\(id)")))
        }
        let wire = STAScriptTransport(script)
        let repository = CameraRepository(session: PTPSession(transport: wire))
        let batches = STARecorder<Int>()
        do {
            _ = try await repository.scanCatalog(onBatch: { files in
                await batches.append(files.count)
                if await batches.values.count == 2 { throw CancellationError() }
            })
            XCTFail("Second callback must cancel the scan")
        } catch is CancellationError { }
        let snapshotValue = await repository.scanSnapshotForResume()
        let snapshot = try XCTUnwrap(snapshotValue)
        XCTAssertEqual(snapshot.processedHandles, [6])
        let resumed = try await repository.scanCatalog(preserveExisting: true, resumeSnapshot: snapshot)
        XCTAssertEqual(resumed.files.map(\.id), [6, 5, 4, 3, 2, 1])
        XCTAssertTrue(resumed.metadataComplete)
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    func testDiskHitIsDifferentFromDownloadAndNegativeCache() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let store = PhotoThumbnailStore(disk: PhotoThumbnailDiskCache(root: root))
        let file = CameraFile(id: 1, storageID: 1, format: 0x3801, size: 100,
                              fileName: "1.JPG", captureDate: "20261001T120000", isProtected: false)
        let downloaded = try await store.prefetchOutcome(file: file, identity: "camera") { Data([1]) }
        XCTAssertEqual(downloaded, .settled)
        let hit = try await store.prefetchOutcome(file: file, identity: "camera") {
            XCTFail("Warm entry must not fetch")
            return Data()
        }
        XCTAssertEqual(hit, .cached)
        let negative = try await store.prefetchOutcome(file: file, identity: "empty-camera") { Data() }
        XCTAssertEqual(negative, .settled)
        let repeated = try await store.prefetchOutcome(file: file, identity: "empty-camera") {
            XCTFail("Authoritative empty result is settled but cannot accelerate")
            return Data()
        }
        XCTAssertEqual(repeated, .settled)
    }

    func testRejectedStorageQueryPreservesBaselineAndDoesNotBecomeNoCard() async throws {
        for failure in [STAExchange(PTPConstants.getStorageIDs, response: 0x2002),
                        STAExchange(PTPConstants.getStorageIDs, payload: Data([2, 0, 0, 0]))] {
            let wire = STAScriptTransport([
                .init(PTPConstants.getStorageIDs, payload: staU32Array([1])),
                .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1])),
                .init(PTPConstants.getObjectInfo, [1], payload: objectInfo(1)),
                failure,
                .init(PTPConstants.getStorageIDs, payload: staU32Array([1])),
                .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1]))
            ])
            let repository = CameraRepository(session: PTPSession(transport: wire))
            let first = try await repository.scanCatalog(nextBatchSize: { 48 })
            XCTAssertEqual(first.files.map(\.id), [1])
            do {
                _ = try await repository.scanCatalog(preserveExisting: true, nextBatchSize: { 48 })
                XCTFail("Rejected/malformed storage must fail, not publish an empty album")
            } catch {}
            let recovered = try await repository.scanCatalog(preserveExisting: true, nextBatchSize: { 48 })
            XCTAssertEqual(recovered.files.map(\.id), [1])
            XCTAssertTrue(recovered.removedHandles.isEmpty)
            XCTAssertTrue(recovered.addedHandles.isEmpty)
            let remaining = await wire.remaining
            XCTAssertEqual(remaining, 0)
        }
    }

    func testNonSTAStorageBusyRetriesAndSuccessfulEmptyRemovesBaseline() async throws {
        let wire = STAScriptTransport([
            .init(PTPConstants.getStorageIDs, response: PTPConstants.deviceBusy),
            .init(PTPConstants.getStorageIDs, response: PTPConstants.deviceBusy),
            .init(PTPConstants.getStorageIDs, payload: staU32Array([1])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1])),
            .init(PTPConstants.getObjectInfo, [1], payload: objectInfo(1)),
            .init(PTPConstants.getStorageIDs, payload: staU32Array([]))
        ])
        let repository = CameraRepository(session: PTPSession(transport: wire))
        let first = try await repository.scanCatalog(nextBatchSize: { 48 })
        XCTAssertEqual(first.files.map(\.id), [1])
        let empty = try await repository.scanCatalog(preserveExisting: true, nextBatchSize: { 48 })
        XCTAssertTrue(empty.files.isEmpty)
        XCTAssertEqual(empty.removedHandles, [1])
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    func testMonitorPageAndSessionCleanupHoldIndependentBackgroundOwnership() async {
        let repository = CameraRepository(session: PTPSession(transport: STAScriptTransport([])))
        await repository.setRemoteActive(true)
        await repository.setRemoteSessionActive(true)
        await repository.setRemoteActive(false)
        let duringCleanup = await repository.backgroundThumbnailFillAllowed()
        XCTAssertFalse(duringCleanup)
        await repository.setRemoteSessionActive(true)
        await repository.setRemoteSessionActive(false)
        let duringReplacement = await repository.backgroundThumbnailFillAllowed()
        XCTAssertFalse(duringReplacement)
        await repository.setRemoteSessionActive(false)
        let idle = await repository.backgroundThumbnailFillAllowed()
        XCTAssertTrue(idle)
    }

    func testReviewReadsFreshHandlesAndDeduplicatesAliasedCardsWhileMonitorOwnsCamera() async throws {
        let wire = STAScriptTransport([
            .init(PTPConstants.getStorageIDs, response: PTPConstants.deviceBusy),
            .init(PTPConstants.getStorageIDs, payload: staU32Array([1, 0x10001])),
            .init(PTPConstants.getObjectHandles, [1, .max, 0], payload: staU32Array([1, 2])),
            .init(PTPConstants.getObjectHandles, [0x10001, .max, 0], payload: staU32Array([2, 3])),
            .init(PTPConstants.getObjectInfo, [2], payload: objectInfo(2)),
            .init(PTPConstants.getObjectInfo, [3], payload: objectInfo(3)),
            .init(PTPConstants.getObjectInfo, [1], payload: objectInfo(1))
        ])
        let repository = CameraRepository(session: PTPSession(transport: wire), isUSBConnection: true)
        await repository.setRemoteActive(true)
        let catalog = try await repository.openRemoteReviewCatalog()
        let photos = try await catalog.loadNextPage()
        XCTAssertEqual(photos.map(\.file.id), [2, 1, 3])
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
        await repository.setRemoteActive(false)
    }

    func testPreviewDeletePartialDualCardKeepsSurvivingAliasAndChecksBothIdentities() async throws {
        let firstStore: UInt32 = 0x10001, secondStore: UInt32 = 0x20001
        let first = objectInfo(2, storage: firstStore, name: "same.JPG")
        let second = objectInfo(3, storage: secondStore, name: "same.JPG")
        let device = PTPDeviceInfo(standardVersion: 100, vendorExtensionID: 10,
            vendorExtensionVersion: 100, vendorExtensionDescription: "Nikon", functionalMode: 0,
            manufacturer: "Nikon", model: "Z", version: "1", serialNumber: "replay",
            operations: [PreviewPhotoDelete.operation], events: [], properties: [], captureFormats: [], imageFormats: [])
        let wire = STAScriptTransport([
            .init(PTPConstants.getStorageIDs, payload: staU32Array([firstStore, secondStore])),
            .init(PTPConstants.getObjectHandles, [firstStore, .max, 0], payload: staU32Array([2])),
            .init(PTPConstants.getObjectHandles, [secondStore, .max, 0], payload: staU32Array([3])),
            .init(PTPConstants.getObjectInfo, [2], payload: first),
            .init(PTPConstants.getObjectInfo, [3], payload: second),
            .init(PTPConstants.getObjectInfo, [2], payload: first),
            .init(PreviewPhotoDelete.operation, [2, 0]),
            .init(PTPConstants.getObjectInfo, [3], payload: second),
            .init(PreviewPhotoDelete.operation, [3, 0], response: 0x200D),
        ])
        let repo = CameraRepository(session: PTPSession(transport: wire), deviceInfo: device)
        let scan = try await repo.scanCatalog()
        let file = try XCTUnwrap(scan.files.first)
        let slots: [UInt32: Set<UInt32>] = [1: [firstStore], 2: [secondStore]]
        let allCards = repo.previewBackupCopies(for: scan.files, selectedStorage: nil)
        XCTAssertEqual(allCards[file.id]?.id, file.id)
        XCTAssertEqual(allCards[file.id]?.storageIDs, [firstStore])
        let filtered = repo.previewBackupCopies(for: scan.files, selectedStorage: [secondStore])
        XCTAssertEqual(filtered[file.id]?.id, 3)
        XCTAssertEqual(filtered[file.id]?.storageIDs, [secondStore])
        let unresolved = repo.previewBackupCopies(for: scan.files, selectedStorage: [firstStore, secondStore])
        XCTAssertTrue(unresolved.isEmpty)
        let primary = try XCTUnwrap(allCards[file.id])
        let secondary = try XCTUnwrap(filtered[file.id])
        let unresolvedSelection = await repo.previewDeleteSelection(file: file, selectedSlot: 2, storageBySlot: slots)
        XCTAssertTrue(unresolvedSelection.targets.isEmpty)
        let wrongCard = await repo.previewDeleteSelection(file: primary, selectedSlot: 2, storageBySlot: slots)
        XCTAssertTrue(wrongCard.targets.isEmpty)
        let secondOnly = await repo.previewDeleteSelection(file: secondary, selectedSlot: 2, storageBySlot: slots)
        XCTAssertEqual(secondOnly.targets.map(\.file.id), [3])
        let both = await repo.previewDeleteSelection(file: primary, selectedSlot: nil, storageBySlot: slots)
        XCTAssertTrue(both.supported)
        XCTAssertEqual(both.targets.map(\.slot), [1, 2])
        XCTAssertEqual(both.targets.map(\.file.id), [2, 3])

        let defaultsName = "PreviewDeleteQueue-" + UUID().uuidString
        defer { UserDefaults(suiteName: defaultsName)?.removePersistentDomain(forName: defaultsName) }
        let queue = TransferQueue(defaults: try XCTUnwrap(UserDefaults(suiteName: defaultsName)))
        let results = await queue.withPreviewDeleteReservation(handles: [2, 3], targetCount: 2) {
            await repo.deletePreviewPhotos(both.targets, permission: PTPCommandPermission(),
                onCatalogUpdated: { removed, surviving in
                    XCTAssertEqual(removed.map(\.id), [2])
                    XCTAssertEqual(surviving.map(\.id), [3])
                    let scansAllowed = await repo.backgroundThumbnailFillAllowed()
                    XCTAssertFalse(scansAllowed)
                    let queued = await queue.enqueue(primary, storageMode: .unified)
                    XCTAssertNil(queued)
                }) { true }
        }
        XCTAssertEqual(results, [.deleted, .rejected])
        let surviving = await repo.publishedRowsAfterPreviewDeletion(of: [file])
        XCTAssertEqual(surviving.map(\.id), [3])
        XCTAssertEqual(surviving.first?.storageIDs, [secondStore])
        let remaining = await wire.remaining
        XCTAssertEqual(remaining, 0)
    }

    func testPreviewDeleteDoesNotDispatchWhenSelectionIsInvalidatedDuringPreflight() async throws {
        let storage: UInt32 = 0x10001
        let photo = objectInfo(1, storage: storage)
        let device = PTPDeviceInfo(standardVersion: 100, vendorExtensionID: 10,
            vendorExtensionVersion: 100, vendorExtensionDescription: "Nikon", functionalMode: 0,
            manufacturer: "Nikon", model: "Z", version: "1", serialNumber: "replay",
            operations: [PreviewPhotoDelete.operation], events: [], properties: [], captureFormats: [], imageFormats: [])
        let wire = STAScriptTransport([
            .init(PTPConstants.getStorageIDs, payload: staU32Array([storage])),
            .init(PTPConstants.getObjectHandles, [storage, .max, 0], payload: staU32Array([1])),
            .init(PTPConstants.getObjectInfo, [1], payload: photo),
            .init(PTPConstants.getObjectInfo, [1], payload: photo),
        ])
        let repo = CameraRepository(session: PTPSession(transport: wire), deviceInfo: device)
        let scan = try await repo.scanCatalog()
        let file = try XCTUnwrap(scan.files.first)
        let selection = await repo.previewDeleteSelection(file: file, selectedSlot: nil, storageBySlot: [1: [storage]])
        XCTAssertTrue(selection.supported)
        var staleFile = file
        staleFile.objectParentHandle = 9
        let staleSelection = await repo.previewDeleteSelection(file: staleFile, selectedSlot: nil,
                                                                storageBySlot: [1: [storage]])
        XCTAssertTrue(staleSelection.targets.isEmpty)
        let permission = PTPCommandPermission()
        await wire.beforeNextReply(PTPConstants.getObjectInfo) { permission.invalidate() }
        let result = await repo.deletePreviewPhotos(selection.targets, permission: permission) { true }
        XCTAssertEqual(result, [.changed])
        let commands = await wire.commands
        XCTAssertEqual(commands.map(\.code), [0x1004, 0x1007, 0x1008, 0x1008])
        await repo.receiveEvent(STAEvent(code: 0x4005, handle: storage))
        let stale = await repo.previewDeleteSelection(file: file, selectedSlot: nil, storageBySlot: [1: [storage]])
        XCTAssertFalse(stale.supported)
    }

    func testPreviewDeleteDoesNotReturnWhenAPausedScanResumes() async throws {
        let storage: UInt32 = 0x10001
        let photo = objectInfo(1, storage: storage)
        let device = PTPDeviceInfo(standardVersion: 100, vendorExtensionID: 10,
            vendorExtensionVersion: 100, vendorExtensionDescription: "Nikon", functionalMode: 0,
            manufacturer: "Nikon", model: "Z", version: "1", serialNumber: "replay",
            operations: [PreviewPhotoDelete.operation], events: [], properties: [], captureFormats: [], imageFormats: [])
        let wire = STAScriptTransport([
            .init(PTPConstants.getStorageIDs, payload: staU32Array([storage])),
            .init(PTPConstants.getObjectHandles, [storage, .max, 0], payload: staU32Array([1])),
            .init(PTPConstants.getObjectInfo, [1], payload: photo),
            .init(PTPConstants.getObjectInfo, [1], payload: photo),
            .init(PreviewPhotoDelete.operation, [1, 0]),
            .init(PTPConstants.getObjectInfo, [2], payload: objectInfo(2, storage: storage)),
        ])
        let repo = CameraRepository(session: PTPSession(transport: wire), deviceInfo: device)
        let initial = try await repo.scanCatalog()
        let file = try XCTUnwrap(initial.files.first)
        let resume = PhotoScanSnapshot(sessionID: repo.catalogSessionID, storageIDs: [storage],
            handleOrders: [(storage, [1, 2])], processedHandles: [1], handleQueriesSucceeded: true,
            filterStorageIDs: [storage], directStorageIDsByHandle: [:])
        let paused = GateTestLatch(), continueScan = GateTestLatch()
        let pending = Task {
            try await repo.scanCatalog(preserveExisting: true, resumeSnapshot: resume, nextBatchSize: {
                await paused.signal()
                await continueScan.wait()
                return 12
            })
        }
        await paused.wait()
        let selection = await repo.previewDeleteSelection(file: file, selectedSlot: nil, storageBySlot: [1: [storage]])
        let results = await repo.deletePreviewPhotos(selection.targets, permission: PTPCommandPermission()) { true }
        await continueScan.signal()
        let refreshed = try await pending.value
        XCTAssertEqual(results, [.deleted])
        XCTAssertEqual(refreshed.files.map(\.id), [2])
        XCTAssertEqual(refreshed.removedHandles, [1])
    }

    func testPreviewDeleteUsesAndroidFormatMappingForJPEGNEFAndHEIF() {
        func photo(_ name: String, format: UInt16) -> CameraFile {
            CameraFile(id: 1, storageID: 0x10001, format: format, size: 42,
                       fileName: name, captureDate: "20261130T120000", isProtected: false, objectParentHandle: 7)
        }
        XCTAssertTrue(PreviewPhotoDelete.isValid(photo("DSC_0001.JPG", format: 0x3808), directSTA: false))
        XCTAssertEqual(PreviewPhotoDelete.targetIssue(photo("DSC_0001.JPG", format: 0x3000), directSTA: false),
                       "format-extension-mismatch")
        XCTAssertNil(PreviewPhotoDelete.targetIssue(photo("DSC_0001.NEF", format: 0x3000), directSTA: false))
        XCTAssertNil(PreviewPhotoDelete.targetIssue(photo("DSC_0001.NEF", format: 0xB101), directSTA: false))
        XCTAssertEqual(PreviewPhotoDelete.targetIssue(photo("DSC_0001.NEF", format: 0x3801), directSTA: false),
                       "format-extension-mismatch")
        XCTAssertNil(PreviewPhotoDelete.targetIssue(photo("DSC_0001.HIF", format: 0x3000), directSTA: false))
        XCTAssertNil(PreviewPhotoDelete.targetIssue(photo("DSC_0001.HIF", format: 0x3808), directSTA: false))
        XCTAssertNil(PreviewPhotoDelete.targetIssue(photo("DSC_0001.HEIF", format: 0x3808), directSTA: false))
        XCTAssertEqual(PreviewPhotoDelete.targetIssue(photo("DSC_0001.HIF", format: 0x3801), directSTA: false),
                       "format-extension-mismatch")
    }

    func testDualCardBackupDatesAllowSmallFat32ClockSkewButRejectDistantShots() {
        XCTAssertTrue(PreviewPhotoDelete.dualCardBackupDatesMatch("20261130T193000", "20261130T193000"))
        XCTAssertTrue(PreviewPhotoDelete.dualCardBackupDatesMatch("20261130T193000", "20261130T193002"))
        XCTAssertTrue(PreviewPhotoDelete.dualCardBackupDatesMatch("20261130T193058", "20261130T193102"))
        XCTAssertFalse(PreviewPhotoDelete.dualCardBackupDatesMatch("20261130T193000", "20261130T193005"))
        XCTAssertFalse(PreviewPhotoDelete.dualCardBackupDatesMatch("20261130T193000", "20261201T193000"))
        XCTAssertFalse(PreviewPhotoDelete.dualCardBackupDatesMatch("20261130T193000", nil))
    }

    func testBatchBoundaryKeepsBackupCopyWithItsPublishedTwin() {
        let primary = CameraFile(id: 1, storageID: 0x10001, format: 0x3801, size: 100,
                                 fileName: "A.JPG", captureDate: "20261129T152035", isProtected: false, objectParentHandle: 7)
        let second = CameraFile(id: 2, storageID: 0x20001, format: 0x3801, size: 100,
                                fileName: "A.JPG", captureDate: "20261129T152037", isProtected: false, objectParentHandle: 7)
        let other = CameraFile(id: 40, storageID: 0x10001, format: 0x3801, size: 100,
                               fileName: "B.JPG", captureDate: "20261129T152035", isProtected: false, objectParentHandle: 7)
        var output = [second]
        var processed: [UInt32] = [second.id]
        var heads: [CameraFile?] = [primary, nil]
        XCTAssertEqual(takeBackupCopyHeads(into: &output, processed: &processed, heads: &heads), 1)
        XCTAssertEqual(output, [second, primary])
        XCTAssertEqual(processed, [second.id, primary.id])
        XCTAssertEqual(heads, [nil, nil])

        var unrelatedOutput = [second]
        var unrelatedProcessed: [UInt32] = [second.id]
        var unrelatedHeads: [CameraFile?] = [other, nil]
        XCTAssertEqual(takeBackupCopyHeads(into: &unrelatedOutput, processed: &unrelatedProcessed, heads: &unrelatedHeads), 0)
        XCTAssertEqual(unrelatedHeads[0], other)
    }

    func testZ5IIDirectoriesSplitIntoNewestFirstRunsAndKeepInterleavedAndScatteredSafe() {
        let dir558: [UInt32] = [0x0A8B8AAF, 0x2A8B8AAF, 0x0A8B8AB0, 0x2A8B8AB0, 0x0A8B8AB1, 0x2A8B8AB1]
        let dir668: [UInt32] = [0x2AA705AC, 0x2AA705AD, 0x2AA705AE]
        let newestFirst = Array((dir558 + dir668).reversed())
        XCTAssertEqual(splitNewestFirstHandleRuns(newestFirst), [Array(dir668.reversed()), Array(dir558.reversed())])

        let interleaved: [UInt32] = [0x09195C4D, 0x29195C4D, 0x61195C4C, 0x09195C4B, 0x29195C4B]
        XCTAssertEqual(splitNewestFirstHandleRuns(interleaved), [interleaved])

        let scattered: [UInt32] = (0..<200).map { index in
            if index % 2 == 0 {
                return UInt32(index) * 0x10000
            } else {
                return UInt32(0x7000000 - index)
            }
        }
        XCTAssertEqual(splitNewestFirstHandleRuns(scattered), [scattered])
    }

    func testAggregateStorageIDMatchesConcreteFreshStorageForSTACatalogObject() {
        let expected = CameraFile(id: 10, storageID: 0x0001_0000, format: 0x3801, size: 100,
                                  fileName: "DSC_0010.JPG", captureDate: "20261130T120000",
                                  isProtected: false, objectParentHandle: nil)
        let fresh = CameraFile(id: 10, storageID: 0x0001_0001, format: 0x3801, size: 100,
                               fileName: "DSC_0010.JPG", captureDate: "20261130T120000",
                               isProtected: false, objectParentHandle: 7)
        XCTAssertNil(PreviewPhotoDelete.identityIssue(expected: expected, fresh: fresh))
        let wrongCard = CameraFile(id: 10, storageID: 0x0002_0001, format: 0x3801, size: 100,
                                   fileName: "DSC_0010.JPG", captureDate: "20261130T120000",
                                   isProtected: false, objectParentHandle: 7)
        XCTAssertEqual(PreviewPhotoDelete.identityIssue(expected: expected, fresh: wrongCard), "storage-mismatch")
    }

    func testInFlightPreviewDeleteSuppressesObjectRemovedEventSnapshotInvalidation() async throws {
        let storage: UInt32 = 0x10001
        let photo1 = objectInfo(1, storage: storage, date: "20261130T120002", name: "1.JPG")
        let photo2 = objectInfo(2, storage: storage, date: "20261128T120000", name: "2.JPG")
        let device = PTPDeviceInfo(standardVersion: 100, vendorExtensionID: 10,
            vendorExtensionVersion: 100, vendorExtensionDescription: "Nikon", functionalMode: 0,
            manufacturer: "Nikon", model: "Z5 II", version: "1", serialNumber: "replay",
            operations: [PreviewPhotoDelete.operation], events: [], properties: [], captureFormats: [], imageFormats: [])
        let wire = STAScriptTransport([
            .init(PTPConstants.getStorageIDs, payload: staU32Array([storage])),
            .init(PTPConstants.getObjectHandles, [storage, .max, 0], payload: staU32Array([2, 1])),
            .init(PTPConstants.getObjectInfo, [1], payload: photo1),
            .init(PTPConstants.getObjectInfo, [2], payload: photo2),
            .init(PTPConstants.getObjectInfo, [1], payload: photo1),
            .init(PreviewPhotoDelete.operation, [1, 0]),
        ])
        let repo = CameraRepository(session: PTPSession(transport: wire), deviceInfo: device)
        let scan = try await repo.scanCatalog(loadingRange: .one, nextBatchSize: { 1 })
        XCTAssertTrue(scan.stoppedAtLoadingRange)
        let beforeSnapshot = await repo.scanSnapshotForResume()
        XCTAssertNotNil(beforeSnapshot)

        let file = try XCTUnwrap(scan.files.first)
        let selection = await repo.previewDeleteSelection(file: file, selectedSlot: nil, storageBySlot: [1: [storage]])
        await wire.beforeNextReply(PreviewPhotoDelete.operation) {
            await repo.receiveEvent(STAEvent(code: 0x4003, handle: 1))
        }
        let results = await repo.deletePreviewPhotos(selection.targets, permission: PTPCommandPermission()) { true }
        XCTAssertEqual(results, [.deleted])
        let afterSnapshot = await repo.scanSnapshotForResume()
        XCTAssertNotNil(afterSnapshot)
        XCTAssertEqual(afterSnapshot?.catalogRevision, beforeSnapshot?.catalogRevision)
        XCTAssertTrue(afterSnapshot?.processedHandles.contains(1) == true)
    }

    func testGetObjectInfoNonOKWithUnexpectedPayloadReturnsTransportLost() async throws {
        let storage: UInt32 = 0x10001
        let photo = objectInfo(1, storage: storage)
        let device = PTPDeviceInfo(standardVersion: 100, vendorExtensionID: 10,
            vendorExtensionVersion: 100, vendorExtensionDescription: "Nikon", functionalMode: 0,
            manufacturer: "Nikon", model: "Z5 II", version: "1", serialNumber: "replay",
            operations: [PreviewPhotoDelete.operation], events: [], properties: [], captureFormats: [], imageFormats: [])
        let wire = STAScriptTransport([
            .init(PTPConstants.getStorageIDs, payload: staU32Array([storage])),
            .init(PTPConstants.getObjectHandles, [storage, .max, 0], payload: staU32Array([1])),
            .init(PTPConstants.getObjectInfo, [1], payload: photo),
            .init(PTPConstants.getObjectInfo, [1], response: PTPConstants.deviceBusy, payload: Data([1, 2, 3, 4])),
        ])
        let repo = CameraRepository(session: PTPSession(transport: wire), deviceInfo: device)
        let scan = try await repo.scanCatalog()
        let file = try XCTUnwrap(scan.files.first)
        let selection = await repo.previewDeleteSelection(file: file, selectedSlot: nil, storageBySlot: [1: [storage]])
        let results = await repo.deletePreviewPhotos(selection.targets, permission: PTPCommandPermission()) { true }
        XCTAssertEqual(results, [.transportLost])
    }

    func testPreviewDeleteRemovalPrefersRightAndDropsSingleMemberBurstCover() {
        let first = CameraFile(id: 1, storageID: 1, format: 0x3801, size: 100,
                               fileName: "1.JPG", captureDate: "20261001T120000", isProtected: false)
        let second = CameraFile(id: 2, storageID: 1, format: 0x3801, size: 100,
                                fileName: "2.JPG", captureDate: "20261001T120000", isProtected: false)
        let items: [PhotoPreviewEntry] = [.burst(.init(id: "burst", files: [first, second])),
                                          .photo(first, burstID: "burst"), .photo(second, burstID: "burst")]
        let firstRemoved = photoPreviewRemovingPhoto(items, at: 1)
        XCTAssertEqual(firstRemoved.destination?.originalIndex, 2)
        XCTAssertEqual(firstRemoved.entries.map(\.id), ["photo_2"])
        let secondRemoved = photoPreviewRemovingPhoto(items, at: 2)
        XCTAssertEqual(secondRemoved.destination?.originalIndex, 1)
        XCTAssertEqual(secondRemoved.entries.map(\.id), ["photo_1"])
    }

    func testPreviewDeleteResolvesCollectionDestinationBeforePaging() {
        func photo(_ id: UInt32) -> CameraFile {
            CameraFile(id: id, storageID: 1, format: 0x3801, size: 100,
                fileName: "\(id).JPG", captureDate: nil, isProtected: false)
        }
        let group = BurstPhotoGroup(id: "burst", files: [photo(2), photo(3)])
        let entries: [PhotoPreviewEntry] = [.photo(photo(1)), .burst(group), .photo(photo(4))]
        let removed = photoPreviewRemovingPhoto(entries, at: 0)
        XCTAssertEqual(removed.destination?.originalIndex, 1)
        XCTAssertEqual(removed.destination?.remainingIndex, 0)
        XCTAssertEqual(removed.destination?.entry, .burst(group))
    }

    func testSTADirectCrossSlotHandleOverlapBlocksPreviewDeleteWithStorageCountZero() async throws {
        let slot1: UInt32 = 0x10001, slot2: UInt32 = 0x20001
        let sharedHandle: UInt32 = 0x29000001
        let device = PTPDeviceInfo(standardVersion: 100, vendorExtensionID: 10,
            vendorExtensionVersion: 100, vendorExtensionDescription: "Nikon", functionalMode: 0,
            manufacturer: "Nikon", model: "Z5 II", version: "1", serialNumber: "sta-overlap",
            operations: [PreviewPhotoDelete.operation, 0x9805, PTPConstants.getObjectsMetadata, PTPConstants.getObjectSize],
            events: [], properties: [], captureFormats: [], imageFormats: [])
        let album = STAAlbumAccess(storageIDs: [slot1, slot2], prefetchedHandles: nil,
            directObjectRead: true, deviceInfo: device)

        // 0x9805 filename property list: count(1), handle, prop(0xDC07), datatype(0xFFFF), ptpString("DSC_0001.JPG")
        var propList = staInteger(UInt32(1))
        propList.append(staInteger(sharedHandle))
        propList.append(staInteger(UInt16(0xDC07)))
        propList.append(staInteger(UInt16(0xFFFF)))
        propList.append(staString("DSC_0001.JPG"))

        // 0x9434 indexedDates: version(100), count(1), handle, 5 pad bytes, sec, min, hour, day, month, year(UInt16)
        var dateIndex = staInteger(UInt32(100))
        dateIndex.append(staInteger(UInt32(1)))
        dateIndex.append(staInteger(sharedHandle))
        dateIndex.append(Data(repeating: 0, count: 5))
        dateIndex.append(contentsOf: [0, 0, 12, 1, 12])
        dateIndex.append(staInteger(UInt16(2026)))

        // 0x9421 GetObjectSize: UInt64(100)
        var sizeData = Data()
        var size64 = UInt64(100).littleEndian
        withUnsafeBytes(of: &size64) { sizeData.append(contentsOf: $0) }

        let wire = STAScriptTransport([
            .init(PTPConstants.getObjectHandles, [slot1, .max, 0], payload: staU32Array([sharedHandle])),
            .init(PTPConstants.getObjectHandles, [slot2, .max, 0], payload: staU32Array([sharedHandle])),
            .init(0x9805, [.max, 0, 0xDC07, 0, 0], payload: propList),
            .init(PTPConstants.getObjectsMetadata, [slot1, 0, 0], payload: dateIndex),
            .init(PTPConstants.getObjectsMetadata, [slot2, 0, 0], payload: dateIndex),
            // Anchor header read in STAObjectReader.prepare (fails cleanly with unsupported/notFound -> skips anchor)
            .init(PTPConstants.getObjectSize, [sharedHandle], response: PTPConstants.operationNotSupported),
            // Actual file(handle:storage:) size lookup
            .init(PTPConstants.getObjectSize, [sharedHandle], payload: sizeData),
        ])

        let repo = CameraRepository(session: PTPSession(transport: wire), staAlbum: album, deviceInfo: device)
        let scan = try await repo.scanCatalog()
        let file = try XCTUnwrap(scan.files.first)
        let selection = await repo.previewDeleteSelection(
            file: file, selectedSlot: nil, storageBySlot: [1: [slot1], 2: [slot2]])
        XCTAssertFalse(selection.supported)
        XCTAssertTrue(selection.targets.isEmpty)
        XCTAssertEqual(selection.issue, "storage-count=0")
    }

    func testThumbnailMigrationPublishesSurvivorWhenCacheKeyMatches() async throws {
        let store = PhotoThumbnailStore()
        let primary = CameraFile(id: 10, storageID: 0x10001, format: 0x3801, size: 1234,
                                 fileName: "DSC_0010.JPG", captureDate: "20261201T120000", isProtected: false)
        let survivor = CameraFile(id: 20, storageID: 0x20001, format: 0x3801, size: 1234,
                                  fileName: "DSC_0010.JPG", captureDate: "20261201T120000", isProtected: false)
        let stream = await store.updates(handle: survivor.id)
        let notified = expectation(description: "survivor thumbnail update published")
        let waiter = Task {
            for await _ in stream {
                notified.fulfill()
                break
            }
        }
        defer { waiter.cancel() }
        // Same non-direct cache key (name + size + date), migrated via decoded image cache
        await store.migrate(from: primary, to: survivor, identity: "cam-test", directSTA: false, decodedMigrated: true)
        await fulfillment(of: [notified], timeout: 1.0)
    }

    private func objectInfo(_ handle: UInt32, storage: UInt32 = 1, date: String = "20261001T120000", name: String? = nil) -> Data {
        var bytes = Data(repeating: 0, count: 52)
        bytes.replaceSubrange(0..<4, with: staInteger(storage))
        bytes.replaceSubrange(4..<6, with: staInteger(UInt16(0x3801)))
        bytes.replaceSubrange(8..<12, with: staInteger(UInt32(100)))
        bytes.append(staString(name ?? "\(handle).JPG"))
        bytes.append(staString(date))
        return bytes
    }
}

private actor STACatalogReplayService: WiFiConnectionServicing {
    nonisolated let profiles: STAProfileStore
    private let fixture = STAProfileFixture()
    private var repositories: [CameraRepository]
    init(_ repositories: [CameraRepository]) {
        self.repositories = repositories
        profiles = fixture.store
    }
    func connectAP(host: String) async throws -> CameraRepository { throw STAConnectionError.notFound }
    func connectSTA(discovery: PTPIPDiscoveryService,
                    onStage: @escaping @Sendable (STAConnectionStage) async -> Void) async throws -> CameraRepository {
        guard !repositories.isEmpty else { throw STAConnectionError.notFound }
        return repositories.removeFirst()
    }
    func startKeepalive(for repository: CameraRepository, onLost: @escaping @Sendable () async -> Void) {}
    func disconnect() {}
}


private actor ScanThumbnailAdmissionGate {
    private var released = false
    private var waiters: [CheckedContinuation<Bool, Never>] = []
    var isWaiting: Bool { !waiters.isEmpty }
    func wait() async -> Bool {
        if released { return true }
        return await withCheckedContinuation { waiters.append($0) }
    }
    func release() {
        released = true
        let pending = waiters
        waiters.removeAll()
        for waiter in pending { waiter.resume(returning: true) }
    }
}
