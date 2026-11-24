import UIKit
import Photos
import XCTest
import os
@testable import ZTransfer

final class PhotoLibraryTransferTests: XCTestCase {
    func testNewInstallDefaultsToPhotoLibrary() {
        let defaults = UserDefaults(suiteName: "photo-library-transfer-tests")!
        defaults.removePersistentDomain(forName: "photo-library-transfer-tests")
        XCTAssertEqual(TransferSaveDestination.load(from: defaults), .photoLibrary)
    }

    func testFullPhotoAccessIsTheOnlyAcceptedGrant() {
        XCTAssertEqual(PhotoLibraryAccess.decide(.authorized), .full)
        XCTAssertEqual(PhotoLibraryAccess.decide(.limited), .blocked)
        XCTAssertEqual(PhotoLibraryAccess.decide(.denied), .blocked)
        XCTAssertEqual(PhotoLibraryAccess.decide(.restricted), .blocked)
        XCTAssertEqual(PhotoLibraryAccess.decide(.notDetermined), .blocked)
    }

    func testImporterAcceptsCameraStillAndVideoTypes() {
        XCTAssertEqual(PhotoLibraryTransferImporter.resourceType(for: URL(fileURLWithPath: "/a/DSC_1.JPG")), .photo)
        XCTAssertEqual(PhotoLibraryTransferImporter.resourceType(for: URL(fileURLWithPath: "/a/DSC_1.NEF")), .photo)
        XCTAssertEqual(PhotoLibraryTransferImporter.resourceType(for: URL(fileURLWithPath: "/a/DSC_1.MOV")), .video)
        XCTAssertNil(PhotoLibraryTransferImporter.resourceType(for: URL(fileURLWithPath: "/a/DSC_1.nkpart_")))
    }

    func testEffectIdentityReadStopsAfterSplitHeaderBeforeRequestIDReturns() async throws {
        let identity = String(repeating: "a", count: 64)
        let jpeg = try XCTUnwrap(PhotoEffectIdentityJPEG.inserting(identity, into: Data([0xff, 0xd8, 0xff, 0xda])))
        let cancelled = OSAllocatedUnfairLock(initialState: [PHAssetResourceDataRequestID]())
        let request = PhotoLibraryEffectIdentityRequest(cancel: { id in cancelled.withLock { $0.append(id) } })
        let actual = try await request.read { receive, complete in
            receive(jpeg.prefix(5))
            receive(jpeg.dropFirst(5))
            complete(CocoaError(.userCancelled))
            return 1
        }
        XCTAssertEqual(actual, identity)
        XCTAssertEqual(cancelled.withLock { $0 }, [1])
    }

    func testCancelledEffectIdentityReadCancelsPhotoKitRequestWhenIDArrives() async throws {
        let cancelled = OSAllocatedUnfairLock(initialState: [PHAssetResourceDataRequestID]())
        let request = PhotoLibraryEffectIdentityRequest(cancel: { id in cancelled.withLock { $0.append(id) } })
        let task = Task {
            try await request.read { receive, complete in
                receive(Data([0xff, 0xd8, 0xff]))
                withUnsafeCurrentTask { $0?.cancel() }
                complete(nil)
                return 1
            }
        }
        do {
            _ = try await task.value
            XCTFail("Expected cancellation")
        } catch is CancellationError {}
        XCTAssertEqual(cancelled.withLock { $0 }, [1])
    }

    func testStartupCleanupRemovesPreviousProcessAndLegacyFilesPreservingLiveWork() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let active = root.appendingPathComponent("current")
        let previous = root.appendingPathComponent("previous/ZTFrames")
        try FileManager.default.createDirectory(at: active, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: previous, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        for url in [root.appendingPathComponent("old.nkpart_"), root.appendingPathComponent("old.JPG"),
                    previous.appendingPathComponent("effect.JPG"), active.appendingPathComponent("new.JPG")] {
            try Data([1, 2, 3]).write(to: url)
        }
        try PhotoLibraryTransferStaging.removePreviousProcessFiles(in: root, preserving: active)
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: root.path), ["current"])
        XCTAssertEqual(try Data(contentsOf: active.appendingPathComponent("new.JPG")), Data([1, 2, 3]))
    }

    func testStartupCleanupHandlesMissingContainerAndActiveDirectoryCreatedLater() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let active = root.appendingPathComponent("current")
        defer { try? FileManager.default.removeItem(at: root) }
        try PhotoLibraryTransferStaging.removePreviousProcessFiles(in: root, preserving: active)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        try Data([1]).write(to: root.appendingPathComponent("old.JPG"))
        try PhotoLibraryTransferStaging.removePreviousProcessFiles(in: root, preserving: active)
        try FileManager.default.createDirectory(at: active, withIntermediateDirectories: true)
        try Data([2]).write(to: active.appendingPathComponent("new.JPG"))
        XCTAssertTrue(FileManager.default.fileExists(atPath: active.appendingPathComponent("new.JPG").path))
    }

    func testProcessDirectoryRemainsStableAcrossRepeatedAccess() {
        let first = PhotoLibraryTransferStaging.url
        XCTAssertEqual(first, PhotoLibraryTransferStaging.url)
        XCTAssertTrue(PhotoLibraryTransferStaging.isStaging(first))
        XCTAssertFalse(PhotoLibraryTransferStaging.isStaging(first.deletingLastPathComponent()))
    }

    @MainActor
    func testAlbumPublishesOriginalBeforeGenerationAndRetainsItsStagedInput() async throws {
        try await checkGenerationLifetime(album: true, failFirst: false)
    }

    @MainActor
    func testAlbumGenerationWaitsForActualEffectPublication() async throws {
        try await checkGenerationLifetime(album: true, failFirst: false, holdEffectImport: true)
    }

    @MainActor
    func testFailedAlbumGenerationRetainsSourceForOfflineRetry() async throws {
        try await checkGenerationLifetime(album: true, failFirst: true)
    }

    @MainActor
    func testGenerationRetryCannotReadStagingAfterItsPublishedOriginalIsDeleted() async throws {
        try await checkGenerationLifetime(album: true, failFirst: true, deleteOriginalBeforeRetry: true)
    }

    @MainActor
    func testFolderGenerationRetainsOriginalWithoutImportingPhotos() async throws {
        try await checkGenerationLifetime(album: false, failFirst: false)
    }

    @MainActor
    func testAlbumImportFailureRetainsCompletedOriginalAndRetriesWithoutDuplicateImport() async throws {
        try await checkGenerationLifetime(album: true, failFirst: false, failImport: true)
    }

    @MainActor
    func testTwoAttemptsShareCompletedOriginalUntilBothReadersFinish() async throws {
        try await checkGenerationLifetime(album: true, failFirst: false, repeated: true)
    }

    @MainActor
    func testChangedWatermarkReusesAlbumOriginalAndImportsOnlyNewEffect() async throws {
        try await checkGenerationLifetime(album: true, failFirst: false, albumOriginalExists: true)
    }

    #if targetEnvironment(simulator)
    @MainActor
    func testRealPhotoLibraryTransferDedupWatermarkChangeAndOriginalRemoval() async throws {
        try XCTSkipUnless(ProcessInfo.processInfo.environment["ZTRANSFER_DISPOSABLE_PHOTOS_TEST"] == "1",
                         "Requires a disposable simulator with full Photos access")
        if PhotoLibraryTransferAccess.currentStatus() != .authorized {
            let access = await PhotoLibraryTransferAccess.requestFullAccess()
            guard access == .full else {
                XCTFail("The disposable test host needs full Photos access (status \(PhotoLibraryTransferAccess.currentStatus().rawValue))")
                return
            }
        }
        let suite = "PhotoKitParity-\(UUID())"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let root = PhotoLibraryTransferStaging.url
        let image = UIGraphicsImageRenderer(size: CGSize(width: 96, height: 64)).image { context in
            UIColor.systemBlue.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 96, height: 64))
        }
        let bytes = try XCTUnwrap(image.jpegData(compressionQuality: 1))
        let file = CameraFile(id: 1, storageID: 1, format: 0x3801, size: UInt64(bytes.count),
                              fileName: suite + ".JPG", captureDate: nil, isProtected: false)
        let camera = AlbumRepeatCamera(bytes: bytes)
        let queue = TransferQueue(defaults: UserDefaults(suiteName: suite)!, premiumAccess: PremiumAccess(.lifetime),
            importPhotoFile: { try await PhotoLibraryTransferImporter.importFile($0, defaults: UserDefaults(suiteName: suite)!) },
            occupiedAlbumRootNames: { try PhotoLibraryTransferImporter.occupiedRootNames(defaults: UserDefaults(suiteName: suite)!) },
            containsPublishedAsset: { PhotoLibraryTransferImporter.containsPublishedAsset($0, defaults: UserDefaults(suiteName: suite)!) },
            stageAlbumOriginal: { file, directory, staged in
                try await PhotoLibraryTransferImporter.stageExistingOriginal(file, in: directory,
                    reusing: staged, defaults: UserDefaults(suiteName: suite)!)
            }, lookupAlbumEffect: { try await PhotoLibraryTransferImporter.lookupEffect($0, defaults: UserDefaults(suiteName: suite)!) })

        func transfer(_ effects: PhotoEffectsSettings, camera: AlbumRepeatCamera?) async throws -> TransferQueueItem {
            let enqueued = await queue.enqueue(file, effects: effects)
            let id = try XCTUnwrap(enqueued)
            await queue.start(session: camera, directory: root)
            try await waitFor(queue) { snapshot in
                !snapshot.isTransferring && snapshot.items.contains {
                    $0.id == id && !$0.isGeneratingFrame && ($0.status == .completed || $0.status == .failed)
                }
            }
            let snapshot = await queue.snapshot()
            let item = try XCTUnwrap(snapshot.items.first { $0.id == id })
            XCTAssertEqual(item.status, .completed)
            XCTAssertNil(item.error)
            XCTAssertNil(item.frameError)
            return item
        }

        var effects = PhotoEffectsSettings()
        effects.photoFrameEnabled = true
        effects.photoFrameBorderEnabled = false
        effects.watermark.enabled = true
        effects.watermark.text = "First watermark"
        let initial = try await transfer(effects, camera: camera)
        XCTAssertNotNil(initial.elapsedMs)
        XCTAssertNotNil(initial.frameGenerationElapsedMs)
        let albumID = try XCTUnwrap(defaults.string(forKey: PhotoLibraryTransferImporter.albumIdentifierKey))
        let album = try XCTUnwrap(PHAssetCollection.fetchAssetCollections(withLocalIdentifiers: [albumID], options: nil).firstObject)
        XCTAssertEqual(PHAsset.fetchAssets(in: album, options: nil).count, 2)

        let duplicate = try await transfer(effects, camera: nil)
        XCTAssertNil(duplicate.elapsedMs)
        XCTAssertTrue(duplicate.frameGenerationSkipped)
        XCTAssertNil(duplicate.frameGenerationElapsedMs)
        XCTAssertEqual(PHAsset.fetchAssets(in: album, options: nil).count, 2)

        effects.watermark.text = "Updated watermark"
        let updated = try await transfer(effects, camera: nil)
        XCTAssertNil(updated.elapsedMs)
        XCTAssertFalse(updated.frameGenerationSkipped)
        XCTAssertNotNil(updated.frameGenerationElapsedMs)
        let assets = PHAsset.fetchAssets(in: album, options: nil)
        XCTAssertEqual(assets.count, 3)
        let original = try XCTUnwrap((0..<assets.count).map(assets.object(at:)).first { asset in
            PHAssetResource.assetResources(for: asset).contains { $0.originalFilename == file.fileName }
        })
        let originalID = original.localIdentifier
        try await PHPhotoLibrary.shared().performChanges { @Sendable in
            guard let destination = PHAssetCollection.fetchAssetCollections(withLocalIdentifiers: [albumID], options: nil).firstObject,
                  let request = PHAssetCollectionChangeRequest(for: destination) else { return }
            request.removeAssets(PHAsset.fetchAssets(withLocalIdentifiers: [originalID], options: nil))
        }
        XCTAssertEqual(PHAsset.fetchAssets(in: album, options: nil).count, 2)

        let restored = try await transfer(effects, camera: camera)
        XCTAssertNotNil(restored.elapsedMs)
        XCTAssertTrue(restored.frameGenerationSkipped)
        XCTAssertNil(restored.frameGenerationElapsedMs)
        XCTAssertEqual(PHAsset.fetchAssets(in: album, options: nil).count, 3)
        await queue.closePhotoGeneration()
    }
    #endif

    func testAlbumNamesReserveTheNextAndroidSuffix() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: false)
        defer { try? FileManager.default.removeItem(at: root) }
        let name = uniqueOriginalFileName("DSC_1_w.jpg", occupied: ["DSC_1_w.jpg", "DSC_1_W (1).JPG"])
        XCTAssertEqual(name, "DSC_1_w (2).jpg")
        let retained = root.appendingPathComponent(name)
        let fresh = root.appendingPathComponent("new-effect.jpg")
        try Data([1]).write(to: retained)
        try Data([2]).write(to: fresh)
        let output = try PhotoLibraryTransferStaging.moveOutput(fresh, into: root, name: name)
        XCTAssertEqual(output.lastPathComponent, name)
        XCTAssertNotEqual(output, retained)
        XCTAssertEqual(try Data(contentsOf: retained), Data([1]))
        XCTAssertEqual(try Data(contentsOf: output), Data([2]))
        try PhotoLibraryTransferStaging.removeOutput(output)
        XCTAssertTrue(FileManager.default.fileExists(atPath: retained.path))
    }

    @MainActor
    func testDifferentSizeWithSameAlbumNamePublishesNumberedOriginal() async throws {
        let suite = "PhotoCollision-\(UUID())"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let stem = suite + " (1)"
        let name = stem + ".JPG"
        let file = CameraFile(id: 1, storageID: 1, format: 0x3801, size: 3,
                              fileName: name, captureDate: nil, isProtected: false)
        let probe = PublicationProbe(failFirst: false, failImport: false)
        let root = PhotoLibraryTransferStaging.url
        let expected = root.appendingPathComponent(stem + " (2).JPG")
        defer {
            try? FileManager.default.removeItem(at: expected)
            try? FileManager.default.removeItem(at: root.appendingPathComponent(name))
        }
        let queue = TransferQueue(defaults: UserDefaults(suiteName: suite)!, premiumAccess: PremiumAccess(.lifetime),
            importPhotoFile: { url in try await probe.imported(url, original: expected); return nil },
            occupiedAlbumRootNames: { [name, stem + " (1).JPG"] },
            stageAlbumOriginal: { _, _, _ in .init() })
        await queue.enqueue(file)
        await queue.start(session: AlbumRepeatCamera(bytes: Data([1, 2, 3])), directory: root)
        try await waitFor(queue) { !$0.isTransferring && $0.items.first?.status == .completed }
        let imports = await probe.imports
        XCTAssertEqual(imports, [expected])
    }

    @MainActor
    func testDeletedAlbumOriginalDownloadsAgainAfterStagingCleanup() async throws {
        try await checkGenerationLifetime(album: true, failFirst: false, albumOriginalExists: false)
    }

    @MainActor
    func testUnreadableAlbumCandidateDoesNotTriggerAnotherImport() async throws {
        let suite = "PhotoReadFailure-\(UUID())"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let file = CameraFile(id: 1, storageID: 1, format: 0x3801, size: 3,
                              fileName: suite + ".JPG", captureDate: nil, isProtected: false)
        let queue = TransferQueue(defaults: UserDefaults(suiteName: suite)!, premiumAccess: PremiumAccess(.lifetime),
            importPhotoFile: { _ in XCTFail("An unreadable candidate must not be imported again"); return nil },
            stageAlbumOriginal: { _, _, _ in throw PhotoLibraryTransferError.failed })
        await queue.enqueue(file)
        await queue.start(session: AlbumRepeatCamera(bytes: Data([1, 2, 3])), directory: PhotoLibraryTransferStaging.url)
        try await waitFor(queue) { $0.items.first?.status == .failed }
        let snapshot = await queue.snapshot()
        XCTAssertEqual(snapshot.items.first?.error, AppLocalized.resource("error_open_file"))
    }

    @MainActor
    func testFailedAlbumImportIsOnlyReusedByRetryOfThatAttempt() async throws {
        let suite = "PrivateAlbumOriginal-\(UUID())"
        let defaults = UserDefaults(suiteName: suite)!
        let root = PhotoLibraryTransferStaging.url
        let source = root.appendingPathComponent(suite + ".JPG")
        defer {
            try? FileManager.default.removeItem(at: source)
            defaults.removePersistentDomain(forName: suite)
        }
        let file = CameraFile(id: 1, storageID: 1, format: 0x3801, size: 3,
                              fileName: source.lastPathComponent, captureDate: nil, isProtected: false)
        let probe = PublicationProbe(failFirst: false, failImport: false, failOriginalImport: true)
        let queue = TransferQueue(defaults: UserDefaults(suiteName: suite)!, premiumAccess: PremiumAccess(.lifetime),
            importPhotoFile: { url in try await probe.imported(url, original: source); return nil },
            occupiedAlbumRootNames: { [] }, stageAlbumOriginal: { _, _, candidate in
                XCTAssertNil(candidate, "Failed imports are private to their attempts")
                return .init()
            })
        let initial = await queue.enqueue(file)
        let initialID = try XCTUnwrap(initial)
        await queue.start(session: AlbumRepeatCamera(bytes: Data([1, 2, 3])), directory: root)
        try await waitFor(queue) { !$0.isTransferring && $0.items.first?.status == .failed }
        let failed = await queue.snapshot().items.first
        XCTAssertEqual(failed?.outputURL, source)
        XCTAssertEqual(failed?.error, AppLocalized.resource("transfer_photo_import_failed"))

        await queue.enqueue(file)
        await queue.start(session: nil, directory: root)
        try await waitFor(queue) { !$0.isTransferring && $0.items.last?.status == .failed }
        let repeated = await queue.snapshot().items.last
        XCTAssertEqual(repeated?.error, AppLocalized.resource("camera_not_connected"))
        XCTAssertTrue(FileManager.default.fileExists(atPath: source.path))

        let retry = await queue.retry(id: initialID)
        XCTAssertNotNil(retry)
        try await waitFor(queue) { !$0.isTransferring && $0.items.first?.status == .completed }
        let imports = await probe.imports
        XCTAssertEqual(imports, [source])
        XCTAssertFalse(FileManager.default.fileExists(atPath: source.path))
    }

    @MainActor
    func testAlbumNameQueryFailureKeepsOriginalForOfflineRetry() async throws {
        for recovered in [false, true] {
            let suite = "AlbumReservationRetry-\(UUID())"
            let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
            let root = PhotoLibraryTransferStaging.url
            let source = root.appendingPathComponent(suite + ".MOV")
            let suffix = root.appendingPathComponent(suite + " (1).MOV")
            let data = Data([1, 2, 3])
            let file = CameraFile(id: 1, storageID: 1, format: 0x300d, size: UInt64(data.count),
                                  fileName: source.lastPathComponent, captureDate: nil, isProtected: false)
            let part = root.appendingPathComponent(transferPartialFileName(
                size: file.size, captureDate: file.captureDate, fileName: file.fileName))
            defer {
                defaults.removePersistentDomain(forName: suite)
                for url in [source, suffix, part] { try? FileManager.default.removeItem(at: url) }
            }
            if recovered { try data.write(to: part) }
            let canReadAlbum = OSAllocatedUnfairLock(initialState: false)
            let imports = OSAllocatedUnfairLock(initialState: [URL]())
            let usage = FreeUsageStore(defaults: defaults)
            let queue = TransferQueue(defaults: UserDefaults(suiteName: suite)!, premiumAccess: PremiumAccess(.free), freeUsage: usage,
                importPhotoFile: { url in
                    XCTAssertEqual(try Data(contentsOf: url), data)
                    imports.withLock { $0.append(url) }
                    return "verified-original"
                }, occupiedAlbumRootNames: {
                    guard canReadAlbum.withLock({ $0 }) else { throw PhotoLibraryTransferError.failed }
                    return [file.fileName]
                }, stageAlbumOriginal: { _, _, _ in .init() })

            let enqueued = await queue.enqueue(file)
            let id = try XCTUnwrap(enqueued)
            await queue.start(session: AlbumRepeatCamera(bytes: data), directory: root)
            try await waitFor(queue) { !$0.isTransferring && $0.items.first?.status == .failed }
            let failed = await queue.snapshot().items.first
            XCTAssertEqual(failed?.error, AppLocalized.resource("transfer_photo_import_failed"))
            XCTAssertEqual(failed?.outputURL, source)
            XCTAssertEqual(try Data(contentsOf: source), data)
            XCTAssertTrue(imports.withLock { $0.isEmpty })
            XCTAssertEqual(usage.snapshot().transfers, 0)

            canReadAlbum.withLock { $0 = true }
            await queue.attach(session: nil, directory: root)
            let retry = await queue.retry(id: id)
            XCTAssertNotNil(retry)
            try await waitFor(queue) { !$0.isTransferring && $0.items.first?.status == .completed }
            XCTAssertEqual(imports.withLock { $0 }, [suffix])
            XCTAssertFalse(FileManager.default.fileExists(atPath: source.path))
            XCTAssertEqual(usage.snapshot().transfers, recovered ? 0 : 1)
        }
    }

    @MainActor
    private func checkGenerationLifetime(album: Bool, failFirst: Bool,
                                         failImport: Bool = false, repeated: Bool = false,
                                         albumOriginalExists: Bool? = nil, holdEffectImport: Bool = false,
                                         deleteOriginalBeforeRetry: Bool = false) async throws {
        let suite = "PhotoPublication-\(UUID())"
        let defaults = UserDefaults(suiteName: suite)!
        let root = album ? PhotoLibraryTransferStaging.url
            : FileManager.default.temporaryDirectory.appendingPathComponent(suite)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        let source = root.appendingPathComponent(suite + ".JPG")
        let derivative = root.appendingPathComponent(suite + "-effect.JPG")
        defer {
            try? FileManager.default.removeItem(at: source)
            try? FileManager.default.removeItem(at: derivative)
            defaults.removePersistentDomain(forName: suite)
        }
        let data = try XCTUnwrap(UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8)).image { _ in
            UIColor.red.setFill()
            UIBezierPath(rect: CGRect(x: 0, y: 0, width: 8, height: 8)).fill()
        }.jpegData(compressionQuality: 1))
        if !album { try data.write(to: source) }
        let probe = PublicationProbe(failFirst: failFirst, failImport: failImport, holdEffectImport: holdEffectImport)
        let originalExists = TestPhotoAssetPresence()
        let queue = TransferQueue(defaults: UserDefaults(suiteName: suite)!, premiumAccess: PremiumAccess(.lifetime),
            renderFrame: { input, settings, _, _ in
                try await probe.render(input: input, output: derivative, settings: settings)
            }, importPhotoFile: { url in
                _ = try PhotoAllocationBudget.loadOriginalImage(url, availableMemory: { .max })
                try await probe.imported(url, original: source)
                return deleteOriginalBeforeRetry && url == source ? "original" : nil
            }, occupiedAlbumRootNames: { [] }, containsPublishedAsset: { _ in originalExists.exists },
            stageAlbumOriginal: { file, directory, reusable in
                guard albumOriginalExists != false, await probe.imports.contains(source) else { return .init() }
                if let reusable { return .init(original: reusable) }
                let staged = directory.appendingPathComponent(file.fileName)
                try data.write(to: staged, options: .withoutOverwriting)
                return .init(original: IndexedTransferOriginal(url: staged, size: UInt64(data.count)))
            }, lookupAlbumEffect: { match in
                let imports = await probe.imports
                let published = imports.contains(derivative)
                let identities = await probe.renderedIdentities
                return (published && identities.contains(where: { match.matchesIdentity($0) }), [])
            })
        let file = CameraFile(id: 1, storageID: 1, format: 0x3801,
            size: UInt64(data.count), fileName: source.lastPathComponent, captureDate: nil, isProtected: false)
        var effects = PhotoEffectsSettings()
        effects.photoFrameEnabled = true
        let enqueued = await queue.enqueue(file, effects: effects)
        let id = try XCTUnwrap(enqueued)
        if repeated { await queue.enqueue(file, effects: effects) }
        await queue.start(session: album ? AlbumRepeatCamera(bytes: data) : nil, directory: root)
        try await waitFor(queue) { !$0.isTransferring && $0.items.first?.isGeneratingFrame == true }
        XCTAssertTrue(FileManager.default.fileExists(atPath: source.path))
        let earlyImports = await probe.imports
        XCTAssertEqual(earlyImports, album ? [source] : [])
        await probe.release()
        if holdEffectImport {
            var publishing: TransferQueueSnapshot?
            for _ in 0..<300 {
                if await probe.effectImportIsWaiting {
                    publishing = await queue.snapshot()
                    break
                }
                try await Task.sleep(for: .milliseconds(10))
            }
            await probe.releaseEffectImport()
            let snapshot = try XCTUnwrap(publishing)
            XCTAssertTrue(snapshot.items.first?.isGeneratingFrame == true)
            XCTAssertNil(snapshot.items.first?.frameGenerationElapsedMs)
        }
        try await waitFor(queue) { !$0.items.contains(where: \.isGeneratingFrame) }
        if failFirst || failImport {
            try await waitFor(queue) { $0.items.first?.frameError != nil }
            XCTAssertTrue(FileManager.default.fileExists(atPath: source.path))
            if deleteOriginalBeforeRetry { originalExists.remove() }
            _ = await queue.retry(id: id)
            if deleteOriginalBeforeRetry {
                try await waitFor(queue) { $0.items.first?.frameError == AppLocalized.resource("error_dir_invalid") }
                let imports = await probe.imports
                XCTAssertEqual(imports, [source])
                return
            }
            try await waitFor(queue) { !$0.items.contains(where: \.isGeneratingFrame) && $0.items.first?.frameError == nil }
        }
        // Photos publication follows worker completion, so wait for its own boundary.
        for _ in 0..<300 {
            if !album || !FileManager.default.fileExists(atPath: source.path) { break }
            try await Task.sleep(for: .milliseconds(10))
        }
        let final = await queue.snapshot()
        XCTAssertNil(final.items.first?.frameError)
        XCTAssertNil(final.items.first?.error)
        let imports = await probe.imports
        XCTAssertEqual(imports, album ? [source, derivative] : [])
        XCTAssertEqual(FileManager.default.fileExists(atPath: source.path), !album)
        XCTAssertEqual(FileManager.default.fileExists(atPath: derivative.path), !album)
        if let albumOriginalExists {
            effects.watermark.enabled = true
            effects.watermark.text = "Changed watermark"
            let next = await queue.enqueue(file, effects: effects)
            let nextID = try XCTUnwrap(next)
            await queue.start(session: albumOriginalExists ? nil : AlbumRepeatCamera(bytes: data), directory: root)
            try await waitFor(queue) { snapshot in
                snapshot.items.contains { $0.id == nextID && $0.frameGenerationElapsedMs != nil }
            }
            try await waitFor(queue) { _ in !FileManager.default.fileExists(atPath: source.path) }
            let repeatedImports = await probe.imports
            XCTAssertEqual(repeatedImports, albumOriginalExists
                ? [source, derivative, derivative] : [source, derivative, source, derivative])
            let watermarks = await probe.renderedWatermarks
            XCTAssertEqual(watermarks.last, "Changed watermark")
            if albumOriginalExists {
                let repeated = await queue.enqueue(file, effects: effects)
                let repeatedID = try XCTUnwrap(repeated)
                await queue.start(session: nil, directory: root)
                try await waitFor(queue) { snapshot in
                    snapshot.items.contains { $0.id == repeatedID && $0.frameGenerationSkipped }
                }
                try await waitFor(queue) { _ in !FileManager.default.fileExists(atPath: source.path) }
                let skipped = await queue.snapshot().items.first { $0.id == repeatedID }
                XCTAssertNil(skipped?.frameGenerationElapsedMs)
                let finalImports = await probe.imports
                XCTAssertEqual(finalImports, repeatedImports)
            }
        }
    }

    @MainActor
    private func waitFor(_ queue: TransferQueue,
                         predicate: (TransferQueueSnapshot) -> Bool) async throws {
        for _ in 0..<300 {
            if predicate(await queue.snapshot()) { return }
            try await Task.sleep(for: .milliseconds(10))
        }
        XCTFail("Publication did not reach the expected state")
        throw CocoaError(.coderInvalidValue)
    }

}


private struct AlbumRepeatCamera: TransferDownloading {
    let bytes: Data

    func download(file: CameraFile, to directory: URL, progress: (@Sendable (Double) -> Void)?) async throws -> URL {
        let output = directory.appendingPathComponent(file.fileName)
        try bytes.write(to: output, options: .withoutOverwriting)
        return output
    }
}

private final class TestPhotoAssetPresence: @unchecked Sendable {
    private let lock = NSLock()
    private var present = true
    var exists: Bool { lock.withLock { present } }
    func remove() { lock.withLock { present = false } }
}

private actor PublicationProbe {
    var imports: [URL] = []
    var renderedWatermarks: [String] = []
    var renderedIdentities: [String] = []
    private var failFirst: Bool
    private var failImport: Bool
    private var failOriginalImport: Bool
    private var released = false
    private var waiter: CheckedContinuation<Void, Never>?
    private var holdEffectImport: Bool
    private var effectImportWaiter: CheckedContinuation<Void, Never>?
    var effectImportIsWaiting: Bool { effectImportWaiter != nil }

    init(failFirst: Bool, failImport: Bool, holdEffectImport: Bool = false, failOriginalImport: Bool = false) {
        self.failFirst = failFirst
        self.failImport = failImport
        self.holdEffectImport = holdEffectImport
        self.failOriginalImport = failOriginalImport
    }

    func release() {
        released = true
        waiter?.resume()
        waiter = nil
    }

    func releaseEffectImport() {
        holdEffectImport = false
        effectImportWaiter?.resume()
        effectImportWaiter = nil
    }

    func imported(_ url: URL, original: URL) async throws {
        if failOriginalImport, url == original {
            failOriginalImport = false
            throw CocoaError(.fileWriteUnknown)
        }
        if failImport, url != original {
            failImport = false
            throw CocoaError(.fileWriteUnknown)
        }
        if holdEffectImport, url != original {
            await withCheckedContinuation { effectImportWaiter = $0 }
        }
        imports.append(url)
    }

    func render(input: URL, output: URL, settings: PhotoEffectsSettings) async throws -> URL {
        if !released { await withCheckedContinuation { waiter = $0 } }
        _ = try PhotoAllocationBudget.loadOriginalImage(input, availableMemory: { .max })
        if failFirst {
            failFirst = false
            throw CocoaError(.fileReadCorruptFile)
        }
        try Data(contentsOf: input).write(to: output)
        renderedWatermarks.append(settings.watermark.displayText)
        renderedIdentities.append(photoEffectOutputIdentity(sourceName: input.lastPathComponent, settings: settings))
        return output
    }
}
