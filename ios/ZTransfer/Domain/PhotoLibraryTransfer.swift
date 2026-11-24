import Foundation
import Photos

/// iOS cannot index a user-chosen folder into Photos the way Android's media
/// store indexes the transfer directory. The approved difference (2026-11-09)
/// is one destination per transfer: the Photos album "Z传", or the existing
/// user-chosen folder. New installs default to the album. Android is unchanged.
enum TransferSaveDestination: String, CaseIterable, Sendable {
    case photoLibrary = "PHOTO_LIBRARY"
    case folder = "FOLDER"

    static let persistenceKey = "transfer_save_destination"

    static func load(from defaults: UserDefaults = .standard) -> TransferSaveDestination {
        guard let raw = defaults.string(forKey: persistenceKey),
              let destination = TransferSaveDestination(rawValue: raw) else { return .photoLibrary }
        return destination
    }

    func save(to defaults: UserDefaults = .standard) {
        defaults.set(rawValue, forKey: Self.persistenceKey)
    }

    /// Folder mode keeps the picked directory. Album mode stages bytes privately
    /// and publishes only the finished file into Photos.
    func transferRoot(userDirectory: URL?) -> URL? {
        switch self {
        case .photoLibrary: return PhotoLibraryTransferStaging.url
        case .folder: return userDirectory
        }
    }
}

enum PhotoLibraryAccess: Equatable, Sendable {
    case full, blocked

    /// Creating and finding the named album requires full read-write access.
    /// Add-only and limited selection cannot reliably keep one album.
    static func decide(_ status: PHAuthorizationStatus) -> PhotoLibraryAccess {
        status == .authorized ? .full : .blocked
    }
}

enum PhotoLibraryTransferAccess {
    static func currentStatus() -> PHAuthorizationStatus {
        PHPhotoLibrary.authorizationStatus(for: .readWrite)
    }

    static func requestFullAccess() async -> PhotoLibraryAccess {
        let status = await PHPhotoLibrary.requestAuthorization(for: .readWrite)
        return PhotoLibraryAccess.decide(status)
    }
}

final class PhotoLibraryTransferChanges: NSObject, PHPhotoLibraryChangeObserver, @unchecked Sendable {
    static let changed = Notification.Name("PhotoLibraryTransferDestinationDidChange")
    private static let observer = PhotoLibraryTransferChanges()

    private override init() {
        super.init()
        PHPhotoLibrary.shared().register(self)
    }

    static func start() { _ = observer }

    func photoLibraryDidChange(_ changeInstance: PHChange) {
        NotificationCenter.default.post(name: Self.changed, object: nil)
    }
}

enum PhotoLibraryTransferStaging {
    private static let container = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("ZTransferPhotoStaging", isDirectory: true)
    // A new process owns a new directory. Startup cleanup can then run without
    // waiting for, or deleting files from, a transfer started immediately.
    private static let processDirectory = container.appendingPathComponent(UUID().uuidString, isDirectory: true)
    private static let startupCleanup = Task.detached(priority: .utility) {
        try? removePreviousProcessFiles(in: container, preserving: processDirectory)
    }

    static func startStartupCleanup() {
        _ = startupCleanup
    }

    static var url: URL {
        try? FileManager.default.createDirectory(at: processDirectory, withIntermediateDirectories: true)
        return processDirectory
    }

    /// Covers legacy flat files as well as prior process directories. The live
    /// directory is excluded even if it is created while enumeration is running.
    static func removePreviousProcessFiles(in container: URL, preserving current: URL) throws {
        let manager = FileManager.default
        guard manager.fileExists(atPath: container.path) else { return }
        let entries = try manager.contentsOfDirectory(at: container, includingPropertiesForKeys: nil)
        for entry in entries where entry.standardizedFileURL != current.standardizedFileURL {
            try manager.removeItem(at: entry)
        }
    }

    private static let isolatedOutputPrefix = ".album-output-"

    /// Album names are reserved against the public destination. A private
    /// input that another job still owns must not consume a public suffix.
    static func moveOutput(_ input: URL, into directory: URL, name: String) throws -> URL {
        let name = URL(fileURLWithPath: name).lastPathComponent
        let preferred = directory.appendingPathComponent(name)
        if preferred.standardizedFileURL == input.standardizedFileURL { return input }
        let siblings = try FileManager.default.contentsOfDirectory(atPath: directory.path)
        let collides = siblings.contains { $0.caseInsensitiveCompare(name) == .orderedSame }
        if !collides {
            do {
                try FileManager.default.moveItem(at: input, to: preferred)
                return preferred
            } catch CocoaError.fileWriteFileExists {
                // A writer may claim the staging path after enumeration.
            }
        }
        let isolated = directory.appendingPathComponent(isolatedOutputPrefix + UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: isolated, withIntermediateDirectories: false)
        do {
            let output = isolated.appendingPathComponent(name)
            try FileManager.default.moveItem(at: input, to: output)
            return output
        } catch {
            try? FileManager.default.removeItem(at: isolated)
            throw error
        }
    }

    static func outputDirectory(for output: URL) -> URL {
        let parent = output.deletingLastPathComponent()
        return parent.lastPathComponent.hasPrefix(isolatedOutputPrefix)
            ? parent.deletingLastPathComponent() : parent
    }

    static func removeOutput(_ output: URL) throws {
        try FileManager.default.removeItem(at: output)
        let parent = output.deletingLastPathComponent()
        if parent.lastPathComponent.hasPrefix(isolatedOutputPrefix) {
            try? FileManager.default.removeItem(at: parent)
        }
    }

    static func isStaging(_ url: URL) -> Bool {
        url.resolvingSymlinksInPath().standardizedFileURL ==
            processDirectory.resolvingSymlinksInPath().standardizedFileURL
    }
}

enum PhotoLibraryTransferError: Error {
    case unsupported
    case failed
    case publicationFailed
}

struct PhotoLibraryOriginalLookup: Sendable {
    var original: IndexedTransferOriginal? = nil
    var assetID: String? = nil
}

enum PhotoLibraryTransferImporter {
    static let albumIdentifierKey = "photo_library_transfer_album_id"
    private static let commitGate = PhotoLibraryCommitGate()

    static var albumTitle: String {
        if let name = Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String,
           !name.isEmpty, !name.contains("$(") { return name }
        return "Z传"
    }

    static func resourceType(for url: URL) -> PHAssetResourceType? {
        switch url.pathExtension.lowercased() {
        case "jpg", "jpeg", "png", "heic", "tif", "tiff", "nef", "nrw":
            return .photo
        case "mov", "mp4", "m4v":
            return .video
        default:
            return nil
        }
    }

    /// The album, like Android's destination folder, is the source of truth.
    /// Older supported iOS versions require reading the resource to verify its size.
    static func stageExistingOriginal(_ file: CameraFile, in directory: URL,
                                      reusing stagedOriginal: IndexedTransferOriginal? = nil,
                                      defaults: UserDefaults = .standard) async throws -> PhotoLibraryOriginalLookup {
        guard let albumID = defaults.string(forKey: albumIdentifierKey),
              let type = resourceType(for: URL(fileURLWithPath: file.fileName)) else { return .init() }
        guard PhotoLibraryTransferAccess.currentStatus() == .authorized else {
            throw PhotoLibraryTransferError.failed
        }
        guard let album = PHAssetCollection.fetchAssetCollections(
            withLocalIdentifiers: [albumID], options: nil
        ).firstObject else { return .init() }

        let assets = PHAsset.fetchAssets(in: album, options: nil)
        let lookupKey = transferDirectoryLookupKey(file.fileName)
        var candidates: [(asset: PHAsset, resource: PHAssetResource)] = []
        for index in 0..<assets.count {
            try Task.checkCancellation()
            let asset = assets.object(at: index)
            for resource in PHAssetResource.assetResources(for: asset) where
                resource.type == type && transferDirectoryLookupKey(resource.originalFilename) == lookupKey {
                candidates.append((asset, resource))
            }
        }
        candidates.sort {
            $0.resource.originalFilename == file.fileName && $1.resource.originalFilename != file.fileName
        }
        for (asset, resource) in candidates {
            try Task.checkCancellation()
            if PhotoEffectOutputMatch.isEffectOutput(name: resource.originalFilename, readIdentity: { nil }) {
                continue
            }
            if let size = reportedSize(of: resource), file.size != UInt64(UInt32.max), file.size != size {
                continue
            }
            let scratch = directory.appendingPathComponent(".photos-original-\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: scratch, withIntermediateDirectories: false)
            defer { try? FileManager.default.removeItem(at: scratch) }
            let temporary = scratch.appendingPathComponent("original")
            do {
                try await writeResource(resource, to: temporary)
            } catch {
                try Task.checkCancellation()
                if PhotoLibraryTransferAccess.currentStatus() != .authorized ||
                    PHAsset.fetchAssets(in: album, options: nil).contains(asset) {
                    throw PhotoLibraryTransferError.failed
                }
                continue
            }
            try Task.checkCancellation()
            guard PhotoLibraryTransferAccess.currentStatus() == .authorized else {
                throw PhotoLibraryTransferError.failed
            }
            guard PHAsset.fetchAssets(in: album, options: nil).contains(asset) else { continue }
            guard let size = try readExistingTransferOriginal(.init(url: temporary, size: nil))?.size else {
                throw PhotoLibraryTransferError.failed
            }
            guard size == file.size || file.size == UInt64(UInt32.max) else { continue }
            if try PhotoEffectOutputMatch.isEffectOutput(name: resource.originalFilename, readIdentity: {
                try PhotoEffectIdentityJPEG.read(from: temporary)
            }) { continue }
            if let stagedOriginal, stagedOriginal.name == resource.originalFilename,
               stagedOriginal.size == size, FileManager.default.fileExists(atPath: stagedOriginal.url.path) {
                return .init(original: stagedOriginal, assetID: asset.localIdentifier)
            }
            let output = try PhotoLibraryTransferStaging.moveOutput(temporary, into: directory,
                                                                  name: resource.originalFilename)
            return .init(original: IndexedTransferOriginal(url: output, size: size), assetID: asset.localIdentifier)
        }
        return .init()
    }

    /// Live destination membership for the photo list. Keep this scoped to
    /// camera candidates and never persist the result as a transfer receipt.
    static func indexedOriginals(_ files: [CameraFile], in staging: URL,
                                 defaults: UserDefaults = .standard) async throws -> [String: Set<UInt64>] {
        guard !files.isEmpty, let albumID = defaults.string(forKey: albumIdentifierKey) else { return [:] }
        guard PhotoLibraryTransferAccess.currentStatus() == .authorized else {
            throw PhotoLibraryTransferError.failed
        }
        guard let album = PHAssetCollection.fetchAssetCollections(
            withLocalIdentifiers: [albumID], options: nil
        ).firstObject else { return [:] }
        let byName = Dictionary(grouping: files) { transferDirectoryLookupKey($0.fileName) }
        let assets = PHAsset.fetchAssets(in: album, options: nil)
        var matched: [String: Set<UInt64>] = [:]
        for index in 0..<assets.count {
            try Task.checkCancellation()
            let asset = assets.object(at: index)
            for resource in PHAssetResource.assetResources(for: asset) {
                let name = resource.originalFilename
                let key = transferDirectoryLookupKey(name)
                guard let candidates = byName[key], candidates.contains(where: {
                    resourceType(for: URL(fileURLWithPath: $0.fileName)) == resource.type
                }),
                      !PhotoEffectOutputMatch.isEffectOutput(name: name, readIdentity: { nil }) else { continue }
                let knownSizes = matched[key] ?? []
                guard candidates.contains(where: {
                    $0.size == UInt64(UInt32.max) ? knownSizes.isEmpty : !knownSizes.contains($0.size)
                }) else { continue }
                let requiresIdentity = PhotoEffectOutputMatch.requiresIdentityToClassify(name: name)
                do {
                    let size: UInt64
                    if let reportedSize = reportedSize(of: resource) {
                        size = reportedSize
                        if !requiresIdentity {
                            matched[key, default: []].insert(size)
                            continue
                        }
                        let identity = try await readEffectIdentity(resource)
                        if PhotoEffectOutputMatch.isEffectOutput(name: name, readIdentity: { identity }) { continue }
                    } else {
                        let temporary = staging.appendingPathComponent(PhotoFrameTemporaryFiles.makeName())
                        defer { try? FileManager.default.removeItem(at: temporary) }
                        try await writeResource(resource, to: temporary)
                        try Task.checkCancellation()
                        guard let actual = try readExistingTransferOriginal(.init(url: temporary, size: nil))?.size else {
                            throw PhotoLibraryTransferError.failed
                        }
                        guard try !PhotoEffectOutputMatch.isEffectOutput(name: name, readIdentity: {
                            try PhotoEffectIdentityJPEG.read(from: temporary)
                        }) else { continue }
                        size = actual
                    }
                    try Task.checkCancellation()
                    guard PhotoLibraryTransferAccess.currentStatus() == .authorized else {
                        throw PhotoLibraryTransferError.failed
                    }
                    guard PHAsset.fetchAssets(in: album, options: nil).contains(asset) else { continue }
                    matched[key, default: []].insert(size)
                } catch {
                    try Task.checkCancellation()
                    // A provider error is not a successful empty scan. Only
                    // confirmed disappearance from the destination is a miss.
                    if PhotoLibraryTransferAccess.currentStatus() != .authorized ||
                        PHAsset.fetchAssets(in: album, options: nil).contains(asset) {
                        throw error
                    }
                }
            }
        }
        return matched
    }

    static func occupiedRootNames(defaults: UserDefaults = .standard) throws -> Set<String> {
        guard let albumID = defaults.string(forKey: albumIdentifierKey) else { return [] }
        guard PhotoLibraryTransferAccess.currentStatus() == .authorized else {
            throw PhotoLibraryTransferError.failed
        }
        guard let album = PHAssetCollection.fetchAssetCollections(
            withLocalIdentifiers: [albumID], options: nil
        ).firstObject else { return [] }
        let assets = PHAsset.fetchAssets(in: album, options: nil)
        var names = Set<String>()
        for index in 0..<assets.count {
            try Task.checkCancellation()
            for resource in PHAssetResource.assetResources(for: assets.object(at: index)) {
                names.insert(resource.originalFilename)
            }
        }
        return names
    }

    static func lookupEffect(_ match: PhotoEffectOutputMatch,
                             defaults: UserDefaults = .standard) async throws -> (exists: Bool, names: Set<String>) {
        guard let albumID = defaults.string(forKey: albumIdentifierKey) else { return (false, []) }
        guard PhotoLibraryTransferAccess.currentStatus() == .authorized else {
            throw PhotoLibraryTransferError.failed
        }
        guard let album = PHAssetCollection.fetchAssetCollections(
            withLocalIdentifiers: [albumID], options: nil
        ).firstObject else { return (false, []) }

        let assets = PHAsset.fetchAssets(in: album, options: nil)
        var names = Set<String>()
        var legacyCandidates: [PHAsset] = []
        var candidates: [(asset: PHAsset, resource: PHAssetResource)] = []
        for index in 0..<assets.count {
            try Task.checkCancellation()
            let asset = assets.object(at: index)
            for resource in PHAssetResource.assetResources(for: asset) where resource.type == .photo {
                let name = resource.originalFilename
                names.insert(name)
                if match.matchesLegacyName(name) { legacyCandidates.append(asset) }
                if match.matchesShortName(name) { candidates.append((asset, resource)) }
            }
        }
        if !legacyCandidates.isEmpty {
            try Task.checkCancellation()
            let currentAssets = PHAsset.fetchAssets(in: album, options: nil)
            if legacyCandidates.contains(where: { currentAssets.contains($0) }) { return (true, names) }
        }
        for (asset, resource) in candidates {
            try Task.checkCancellation()
            // As in Android, an unreadable short-name candidate cannot prove
            // the recipe. Only candidates with matching names are opened.
            let identity: String?
            do {
                identity = try await readEffectIdentity(resource)
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                try Task.checkCancellation()
                continue
            }
            try Task.checkCancellation()
            guard PhotoLibraryTransferAccess.currentStatus() == .authorized else {
                throw PhotoLibraryTransferError.failed
            }
            if match.matchesIdentity(identity),
               PHAsset.fetchAssets(in: album, options: nil).contains(asset) {
                return (true, names)
            }
        }
        return (false, names)
    }

    private static func reportedSize(of resource: PHAssetResource) -> UInt64? {
        #if compiler(>=6.3)
        if #available(iOS 27, *), let bytes = resource.dataSize, bytes >= 0 {
            return UInt64(bytes)
        }
        #endif
        return nil
    }

    private static func readEffectIdentity(_ resource: PHAssetResource) async throws -> String? {
        let options = PHAssetResourceRequestOptions()
        options.isNetworkAccessAllowed = true
        let manager = PHAssetResourceManager.default()
        return try await PhotoLibraryEffectIdentityRequest(cancel: { manager.cancelDataRequest($0) })
            .read { receive, complete in
                manager.requestData(for: resource, options: options,
                                    dataReceivedHandler: receive, completionHandler: complete)
            }
    }

    private static func writeResource(_ resource: PHAssetResource, to url: URL) async throws {
        let options = PHAssetResourceRequestOptions()
        options.isNetworkAccessAllowed = true
        try await PHAssetResourceManager.default().writeData(for: resource, toFile: url, options: options)
    }

    static func containsPublishedAsset(_ id: String, defaults: UserDefaults = .standard) -> Bool {
        guard PhotoLibraryTransferAccess.currentStatus() == .authorized,
              let albumID = defaults.string(forKey: albumIdentifierKey),
              let album = PHAssetCollection.fetchAssetCollections(
                withLocalIdentifiers: [albumID], options: nil
              ).firstObject,
              let asset = PHAsset.fetchAssets(withLocalIdentifiers: [id], options: nil).firstObject else {
            return false
        }
        return PHAsset.fetchAssets(in: album, options: nil).contains(asset)
    }

    static func importFile(_ url: URL, defaults: UserDefaults = .standard) async throws -> String {
        guard let type = resourceType(for: url) else { throw PhotoLibraryTransferError.unsupported }
        // Read the destination ID only once this write owns the commit slot.
        // Two writers recovering a missing album must not create two albums.
        await commitGate.acquire()
        do {
            let assetID = try await commitFile(url, type: type, defaults: defaults)
            await commitGate.release()
            return assetID
        } catch {
            await commitGate.release()
            throw error
        }
    }

    private static func commitFile(_ url: URL, type: PHAssetResourceType,
                                   defaults: UserDefaults) async throws -> String {
        let title = albumTitle
        let filename = url.lastPathComponent
        let existingAlbumID = defaults.string(forKey: albumIdentifierKey)
        let created = AlbumIdentifierBox()
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            PHPhotoLibrary.shared().performChanges({
                let destination: PHAssetCollectionChangeRequest
                if let existingAlbumID,
                   let album = PHAssetCollection.fetchAssetCollections(
                    withLocalIdentifiers: [existingAlbumID], options: nil
                   ).firstObject {
                    // If the selected album cannot accept the asset, do not
                    // create a loose asset elsewhere in Photos.
                    guard let change = PHAssetCollectionChangeRequest(for: album) else { return }
                    destination = change
                } else {
                    let creation = PHAssetCollectionChangeRequest.creationRequestForAssetCollection(withTitle: title)
                    created.id = creation.placeholderForCreatedAssetCollection.localIdentifier
                    destination = creation
                }
                let request = PHAssetCreationRequest.forAsset()
                let options = PHAssetResourceCreationOptions()
                options.originalFilename = filename
                request.addResource(with: type, fileURL: url, options: options)
                guard let placeholder = request.placeholderForCreatedAsset else { return }
                created.assetID = placeholder.localIdentifier
                destination.addAssets([placeholder] as NSArray)
            }, completionHandler: { success, error in
                if success {
                    continuation.resume()
                } else {
                    continuation.resume(throwing: error ?? PhotoLibraryTransferError.failed)
                }
            })
        }
        if let id = created.id { defaults.set(id, forKey: albumIdentifierKey) }
        guard let assetID = created.assetID else { throw PhotoLibraryTransferError.failed }
        return assetID
    }
}

/// PhotoKit supplies serial chunks, but task cancellation can race with either
/// callback and with delivery of the request ID.
final class PhotoLibraryEffectIdentityRequest: @unchecked Sendable {
    typealias Receive = @Sendable (Data) -> Void
    typealias Complete = @Sendable ((any Error)?) -> Void

    private let lock = NSLock()
    private let cancel: @Sendable (PHAssetResourceDataRequestID) -> Void
    private var reader = PhotoEffectIdentityJPEG.HeaderReader()
    private var continuation: CheckedContinuation<String?, any Error>?
    private var requestID = PHInvalidAssetResourceDataRequestID
    private var finished = false
    private var shouldCancelRequest = false

    init(cancel: @escaping @Sendable (PHAssetResourceDataRequestID) -> Void) {
        self.cancel = cancel
    }

    func read(
        isolation: isolated (any Actor)? = #isolation,
        start: (_ receive: @escaping Receive, _ complete: @escaping Complete) -> PHAssetResourceDataRequestID
    ) async throws -> String? {
        let identity = try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                let registered = lock.withLock {
                    guard !finished else { return false }
                    self.continuation = continuation
                    return true
                }
                guard registered else {
                    continuation.resume(throwing: CancellationError())
                    return
                }
                let id = start({ self.receive($0) }, { error in
                    self.finish(error.map { .failure($0) } ?? .success(nil), stopRequest: false)
                })
                let stop = lock.withLock {
                    requestID = id
                    return shouldCancelRequest
                }
                if stop, id != PHInvalidAssetResourceDataRequestID { cancel(id) }
            }
        } onCancel: {
            self.finish(.failure(CancellationError()), stopRequest: true)
        }
        try Task.checkCancellation()
        return identity
    }

    private func receive(_ data: Data) {
        let progress = lock.withLock { finished ? .needsData : reader.consume(data) }
        if case .finished(let identity) = progress {
            finish(.success(identity), stopRequest: true)
        }
    }

    private func finish(_ result: Result<String?, any Error>, stopRequest: Bool) {
        let resolution = lock.withLock {
            () -> (CheckedContinuation<String?, any Error>?, PHAssetResourceDataRequestID)? in
            guard !finished else { return nil }
            finished = true
            shouldCancelRequest = stopRequest
            let resolution = (continuation, requestID)
            continuation = nil
            return resolution
        }
        guard let (continuation, id) = resolution else { return }
        if stopRequest, id != PHInvalidAssetResourceDataRequestID { cancel(id) }
        continuation?.resume(with: result)
    }
}

private actor PhotoLibraryCommitGate {
    private var committing = false
    private var waiters: [CheckedContinuation<Void, Never>] = []

    func acquire() async {
        if committing {
            await withCheckedContinuation { waiters.append($0) }
        } else {
            committing = true
        }
    }

    func release() {
        if waiters.isEmpty {
            committing = false
        } else {
            waiters.removeFirst().resume()
        }
    }
}

private final class AlbumIdentifierBox: @unchecked Sendable {
    var id: String?
    var assetID: String?
}
