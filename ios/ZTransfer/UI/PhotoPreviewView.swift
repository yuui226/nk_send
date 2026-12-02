import SwiftUI
import UIKit
import ImageIO

#if DEBUG
/// Finite UI-test trace of the actual image rectangle, including its rendered
/// transforms. No probe is mounted in ordinary launches.
private struct PreviewImageGeometryTrace: ViewModifier {
    let source: String
    let id: UInt32
    private static let enabled = ProcessInfo.processInfo.arguments.contains("--preview-motion-fixture")
    func body(content: Content) -> some View {
        content.background {
            if Self.enabled {
                GeometryReader { proxy in
                    let rect = proxy.frame(in: .named("photoPreviewStage"))
                    Color.clear.onAppear { record(rect) }.onChange(of: rect) { record($0) }
                }
            }
        }
    }
    private func record(_ rect: CGRect) {
        ButtonInteractionTrace.recordNow("preview-image:\(source):\(id):\(rect.minX):\(rect.minY):\(rect.width):\(rect.height)")
    }
}
#endif

/// Match Android's previewItems/page/connection/deferred-load effect keys.
/// Transfer activity is intentionally excluded so it cannot cancel an active read.
struct PhotoPreviewLoadIdentity: Equatable {
    let entryIDs: [String]
    let index: Int
    let deferredLoadsEnabled: Bool
    let connected: Bool
    let burstTransitionBusy: Bool
    var retry: Int = 0
}

/// Eviction follows the live page window independently of asynchronous loading.
/// Observing the retained IDs also covers burst changes with an unchanged index.
struct PhotoPreviewRetentionObserver: ViewModifier {
    let retainedIDs: Set<UInt32>
    let trim: () -> Void

    func body(content: Content) -> some View {
        content
            .onAppear(perform: trim)
            .onChange(of: retainedIDs) { _ in trim() }
    }
}

/// Share mode semantics with monitoring, but keep the photo preference scope.
struct PhotoPreviewHistogramPreferences: DynamicProperty {
    @AppStorage private var legacyEnabled: Bool
    @AppStorage private var savedMode: String

    init(store: UserDefaults = .standard) {
        _legacyEnabled = AppStorage(wrappedValue: false, "preview_histogram_enabled", store: store)
        _savedMode = AppStorage(wrappedValue: "", "preview_histogram_mode", store: store)
    }

    var mode: RemoteHistogramMode {
        get { .restore(saved: savedMode, previouslyEnabled: legacyEnabled) }
        nonmutating set { savedMode = newValue.rawValue }
    }
}

/// A source replacement (including a higher-resolution image of the same file)
/// invalidates the prior calculation. Cancellation alone is insufficient when
/// a synchronous image operation has already started.
@MainActor
final class PhotoPreviewHistogramModel: ObservableObject {
    struct Snapshot: Equatable {
        var result = PhotoPreviewHistogram()
        var fileID: UInt32?
    }
    @Published private(set) var snapshot = Snapshot()
    var result: PhotoPreviewHistogram { snapshot.result }
    var bars: [CGFloat] { snapshot.result.luma }
    var fileID: UInt32? { snapshot.fileID }
    private var sourceImage: UIImage?
    private var sourceFileID: UInt32?
    private var requestID: UUID?
    private var task: Task<Void, Never>?
    private let calculate: @Sendable (UIImage) async -> PhotoPreviewHistogram

    init(calculate: @escaping @Sendable (UIImage) async -> PhotoPreviewHistogram = { image in
        let worker = Task.detached(priority: .userInitiated) {
            guard !Task.isCancelled else { return PhotoPreviewHistogram() }
            return autoreleasepool { calculatePhotoPreviewHistogram(image) }
        }
        return await withTaskCancellationHandler {
            await worker.value
        } onCancel: { worker.cancel() }
    }) {
        self.calculate = calculate
    }

    private func cancelPending() {
        task?.cancel()
        task = nil
        requestID = nil
        sourceImage = nil
        sourceFileID = nil
    }

    private func publish(_ next: Snapshot) {
        if snapshot != next { snapshot = next }
    }

    func clear() {
        cancelPending()
        publish(Snapshot())
    }

    func load(fileID: UInt32, image: UIImage) {
        // Android's produceState keys include the actual bitmap. Repeated
        // delivery of that same bitmap shares pending/completed analysis;
        // a replacement image of the same handle still starts a new request.
        if sourceImage === image && sourceFileID == fileID &&
            (task != nil || (snapshot.fileID == fileID && !bars.isEmpty)) { return }
        clear()
        sourceImage = image
        sourceFileID = fileID
        let id = UUID()
        requestID = id
        let calculate = calculate
        task = Task { [weak self] in
            let result = await calculate(image)
            guard !Task.isCancelled, let self, self.requestID == id else { return }
            self.publish(Snapshot(result: result, fileID: fileID))
            self.task = nil
        }
    }

    func show(fileID: UInt32, cached: PhotoPreviewHistogram) {
        cancelPending()
        publish(Snapshot(result: cached, fileID: fileID))
    }

    deinit { task?.cancel() }
}

/// Keep ImageIO decoding off the main actor. ImageIO itself is synchronous;
/// cancellation discards its result before it can enter the page cache.
func loadCameraPhotoPreview(_ data: Data) async throws -> UIImage? {
    try await loadCameraPhotoPreviewContent(data)?.image
}

struct CameraPhotoPreviewContent: Sendable {
    let image: UIImage
    let histogram: PhotoPreviewHistogram?
    let orientation: Int?
}

/// Android review.loadPreview returns a decoded bitmap. Empty/invalid FHD
/// payloads therefore take the same one-time EndLiveView fallback as a read
/// error; a non-nil Data alone is not proof of a usable preview.
@MainActor
func loadRemoteReviewPreview(_ review: RemotePhotoReviewModel,
                             read: () async throws -> Data) async throws -> CameraPhotoPreviewContent? {
    try await review.preview {
        let data: Data
        do {
            data = try await read()
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            return nil
        }
        guard !data.isEmpty else { return nil }
        do {
            return try await loadCameraPhotoPreviewContent(data)
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            return nil
        }
    }
}

func loadCameraPhotoPreviewContent(
    _ data: Data,
    decode: @escaping @Sendable (Data) -> CameraPhotoPreviewContent? = decodeCameraPhotoPreviewContent
) async throws -> CameraPhotoPreviewContent? {
    try Task.checkCancellation()
    let operation = Task.detached(priority: .userInitiated) {
        try Task.checkCancellation()
        let result = autoreleasepool { decode(data) }
        try Task.checkCancellation()
        return result
    }
    return try await withTaskCancellationHandler {
        let image = try await operation.value
        try Task.checkCancellation()
        return image
    } onCancel: {
        operation.cancel()
    }
}

/// Synchronous codec boundary, called only from the detached worker above.
/// Separating it permits deterministic cancellation while the codec is busy.
private func decodeCameraPhotoPreviewContent(_ data: Data) -> CameraPhotoPreviewContent? {
    let histogram = decodePhotoPreviewAnalysisImage(data).map {
        calculatePhotoPreviewHistogram($0, sampleLimit: Int.max)
    }
    guard !Task.isCancelled, let image = decodeCameraPhotoPreview(data) else { return nil }
    return CameraPhotoPreviewContent(image: image, histogram: histogram,
        orientation: parseJpegCropOrientation(data))
}

/// Android previewHistogramFromJpeg: smallest power-of-two sample that brings
/// the long edge to <=512, followed by an exhaustive 8-bit sRGB analysis.
func decodePhotoPreviewAnalysisImage(_ data: Data) -> UIImage? {
    guard let source = CGImageSourceCreateWithData(data as CFData,
        [kCGImageSourceShouldCache: false] as CFDictionary),
        let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
        let width = properties[kCGImagePropertyPixelWidth] as? Int,
        let height = properties[kCGImagePropertyPixelHeight] as? Int,
        width > 0, height > 0 else { return nil }
    let edge = max(width, height)
    var sample = 1
    while (edge + sample - 1) / sample > 512 { sample *= 2 }
    guard let cg = CGImageSourceCreateThumbnailAtIndex(source, 0, [
        kCGImageSourceCreateThumbnailFromImageAlways: true,
        kCGImageSourceCreateThumbnailWithTransform: false,
        kCGImageSourceThumbnailMaxPixelSize: (edge + sample - 1) / sample,
        kCGImageSourceShouldCacheImmediately: true
    ] as CFDictionary) else { return nil }
    return UIImage(cgImage: cg)
}

/// CameraViewModel.loadFhdPreview uses honorExifOrientation=false. Decode the
/// camera pixels without attaching EXIF rotation/mirroring to the UIImage;
/// the preview's shared manual rotation remains the only display transform.
func decodeCameraPhotoPreview(_ data: Data) -> UIImage? {
    let limit = 1920
    guard let source = CGImageSourceCreateWithData(data as CFData,
            [kCGImageSourceShouldCache: false] as CFDictionary),
          let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
          let width = properties[kCGImagePropertyPixelWidth] as? Int,
          let height = properties[kCGImagePropertyPixelHeight] as? Int,
          width > 0, height > 0 else { return nil }
    let longEdge = max(width, height)
    var sample = 1
    while longEdge / (sample * 2) >= limit { sample *= 2 }
    let decoded: CGImage?
    if sample > 1 {
        decoded = CGImageSourceCreateThumbnailAtIndex(source, 0, [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: false,
            kCGImageSourceThumbnailMaxPixelSize: (longEdge + sample - 1) / sample,
            kCGImageSourceShouldCacheImmediately: true
        ] as CFDictionary)
    } else {
        decoded = CGImageSourceCreateImageAtIndex(source, 0,
            [kCGImageSourceShouldCacheImmediately: true] as CFDictionary)
    }
    guard var image = decoded else { return nil }
    if max(image.width, image.height) > limit {
        let scale = Double(limit) / Double(max(image.width, image.height))
        let targetWidth = max(1, Int((Double(image.width) * scale).rounded()))
        let targetHeight = max(1, Int((Double(image.height) * scale).rounded()))
        guard let context = CGContext(data: nil, width: targetWidth, height: targetHeight,
            bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return nil }
        context.interpolationQuality = .high
        context.draw(image, in: CGRect(x: 0, y: 0, width: targetWidth, height: targetHeight))
        guard let scaled = context.makeImage() else { return nil }
        image = scaled
    }
    return UIImage(cgImage: image, scale: 1, orientation: .up)
}

/// Android ThumbnailPreviewPriorityTest: remote fallback belongs exclusively
/// to the current page, after both FHD failure and EXIF completion.
func allowPreviewRemoteThumbnailFallback(
    isCurrent: Bool, fhdUnavailable: Bool, exifFinished: Bool
) -> Bool {
    isCurrent && fhdUnavailable && exifFinished
}

func nearestPreviewPage<Offsets: Sequence>(offsets: Offsets) -> (index: Int, offset: CGFloat)?
    where Offsets.Element == (key: Int, value: CGFloat) {
    guard let nearest = offsets.lazy.filter({ $0.value.isFinite }).min(by: {
        abs($0.value) == abs($1.value) ? $0.key < $1.key : abs($0.value) < abs($1.value)
    }), abs(nearest.value) <= 0.501 else { return nil }
    return (nearest.key, nearest.value)
}

func previewPageInformationAlpha(_ offsetFraction: CGFloat) -> CGFloat {
    min(max(1 - abs(offsetFraction) * 2, 0), 1)
}

private let videoFourGiB = UInt64(4) * 1024 * 1024 * 1024

enum PhotoPreviewQueueDragDirection: Equatable {
    case undecided
    case upward
    case rejected
}

/// Match Android's direction lock: horizontal/downward movement is released
/// to the pager immediately, while a diagonal drag stays undecided until its
/// upward component is at least 1.15x the horizontal component.
func photoPreviewQueueDragDirection(
    translation: CGSize,
    touchSlop: CGFloat = 8
) -> PhotoPreviewQueueDragDirection {
    guard hypot(translation.width, translation.height) >= touchSlop else {
        return .undecided
    }
    let upwardDistance = -translation.height
    if translation.height >= 0 || abs(translation.width) > upwardDistance {
        return .rejected
    }
    return upwardDistance >= abs(translation.width) * 1.15 ? .upward : .undecided
}

func photoPreviewQueueVisualOffset(
    upwardDistance: CGFloat,
    triggerDistance: CGFloat = 96
) -> CGFloat {
    guard triggerDistance > 0 else { return 0 }
    let distance = max(0, upwardDistance)
    let resisted = min(distance, triggerDistance) +
        max(0, distance - triggerDistance) * 0.22
    return -min(resisted, triggerDistance * 1.24)
}

func formatPreviewCaptureDate(_ raw: String?) -> String? {
    guard let raw, raw.count >= 8, raw.prefix(8).allSatisfy(\.isNumber),
          let year = Int(raw.prefix(4)),
          let month = Int(raw.dropFirst(4).prefix(2)),
          let day = Int(raw.dropFirst(6).prefix(2)) else { return nil }
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(secondsFromGMT: 0)!
    guard let dateValue = calendar.date(from: DateComponents(year: year, month: month, day: day)) else {
        return nil
    }
    let resolved = calendar.dateComponents([.year, .month, .day], from: dateValue)
    guard resolved.year == year, resolved.month == month, resolved.day == day else { return nil }
    let date = String(format: "%04d-%02d-%02d", year, month, day)
    guard raw.count >= 15, raw.dropFirst(8).first == "T",
          raw.dropFirst(9).prefix(6).allSatisfy(\.isNumber),
          let hour = Int(raw.dropFirst(9).prefix(2)),
          let minute = Int(raw.dropFirst(11).prefix(2)),
          let second = Int(raw.dropFirst(13).prefix(2)),
          (0...23).contains(hour), (0...59).contains(minute), (0...59).contains(second) else {
        return date
    }
    return date + String(format: " %02d:%02d:%02d", hour, minute, second)
}

func previewDisplayFileName(_ name: String) -> String {
    let stem: Substring
    let suffix: Substring
    if let dot = name.lastIndex(of: "."), dot > name.startIndex {
        stem = name[..<dot]; suffix = name[dot...]
    } else { stem = name[...]; suffix = "" }
    let digits = stem.reversed().prefix { character in
        character.unicodeScalars.allSatisfy(CharacterSet.decimalDigits.contains)
    }.reversed()
    return digits.isEmpty ? name : String(digits) + String(suffix)
}

func videoPreviewMetadata(file: CameraFile) -> String {
    var values: [String] = []
    if file.size == UInt64(UInt32.max) || file.size > videoFourGiB {
        values.append(AppLocalized.resource("video_size_over_4gb"))
    } else if file.size > 0 {
        let bytes = file.size
        if bytes < 1024 { values.append("\(bytes) B") }
        else if bytes < 1024 * 1024 { values.append("\(bytes / 1024) KB") }
        else if bytes < 1024 * 1024 * 1024 {
            values.append(String(format: "%.1f MB", Double(bytes) / (1024 * 1024)))
        } else {
            values.append(String(format: "%.2f GB", Double(bytes) / (1024 * 1024 * 1024)))
        }
    }
    if let date = formatPreviewCaptureDate(file.captureDate) { values.append(date) }
    return values.joined(separator: "  ·  ")
}

struct PhotoPreviewView: View {
    @ObservedObject var queueModel: TransferQueueViewModel
    let session: CameraSession
    let review: RemotePhotoReviewModel?
    let landscapeReview: Bool
    let effectsStore: PhotoEffectsStore?
    let effectsDirectory: DirectoryAccessStore?
    @State private var effectsFile: CameraFile?
    @State private var effectsPresented = false
    @State private var effectsRotation = 0
    let isSessionConnected: Bool
    let files: [CameraFile]
    private let projection: PhotoPreviewProjectionCache
    let burstIDByFile: [UInt32: String]
    let transferredFileIDs: Set<UInt32>
    let queueTarget: CGRect?
    let directory: URL?
    let storageMode: TransferStorageMode
    @Binding var selectedFile: CameraFile?
    /// Returns false when the Android preflight (directory/connection gate)
    /// rejects the task. The queue flight must not play without a real task.
    let onEnqueue: (CameraFile, UUID) -> Bool
    let onEnqueueBurst: ([CameraFile], [UUID]) -> Bool
    let onBurstChanged: (String, Bool) -> Void
    let onQueueFlightStarted: ([UUID]) -> Void
    let onQueueFlightFinished: ([UUID]) -> Void
    let onQueueFlightCancelled: ([UUID]) -> Void
    let prepareDismissTarget: (CameraFile) async -> PhotoPreviewAnchorBounds?
    let onDismiss: (CameraFile?) -> Void
    let onCropConfirmed: (CameraFile, JpegCropSelection, UUID) async -> Bool
    @State private var initialIndex: Int
    @State private var index: Int
    @State private var pagerSelection: Int
    @State private var pagerSelectionID: String
    @State private var pageFeedback = PhotoPreviewPageFeedback()
    private var pageOffsetFraction: CGFloat {
        get { pageFeedback.offset }
        nonmutating set { if pageFeedback.offset != newValue { pageFeedback.offset = newValue } }
    }
    @State private var exifLoadedAlpha: CGFloat = 0
    @State private var reviewRetry = 0
    @State private var reviewTap = PreviewReviewTapGuard()
    @State private var appliedFollowRevision = 0
    @State private var followingLatest = false
    @State private var followIncoming = false
    @State private var followVisibility: CGFloat = 1
    @State private var pendingFollowID: UInt32?
    @State private var followEpoch = 0
    @State private var previewEntries: [PhotoPreviewEntry]
    @State private var rotationDegrees: Double = 0
    @State private var cropPresented = false
    @State private var cropEditor = PhotoCropEditingState()
    @State private var cropRestoring = false
    @State private var cropEnteredAt: TimeInterval = 0
    @State private var cropCloseTask: Task<Void, Never>?
    @StateObject private var cropPreparation = PhotoCropPreparation()
    private var preparedCrop: PreparedPhotoCrop? { cropPreparation.prepared }
    private var cropFailure: CropPreparationError? { cropPreparation.failure }
    @State private var cropRetry = 0
    @State private var cropLoadingVisible = false
    @State private var geometrySnapshot = PhotoPreviewGeometrySnapshot()
    @State private var pagerObservation = PhotoPreviewPagerObservation()
    private var currentCropViewport: PhotoPreviewCropViewport? {
        guard let file = currentPhoto, geometrySnapshot.viewport?.fileID == file.id else { return nil }
        return geometrySnapshot.viewport?.value
    }
    private var currentPreviewPlacement: PhotoPreviewImagePlacement? {
        guard let file = currentPhoto, geometrySnapshot.placement?.fileID == file.id else { return nil }
        return geometrySnapshot.placement?.value
    }
    private var stageWidth: CGFloat {
        if let width = pagerBounds?.width, width > 0 { return width }
        return UIScreen.main.bounds.width
    }
    private var stageHeight: CGFloat {
        if let height = pagerBounds?.height, height > 0 { return height }
        return UIScreen.main.bounds.height
    }
    private var previewHeaderTopPadding: CGFloat {
        (stageWidth > stageHeight && previewSafeInsets.top < 12) ? 12 : 6
    }
    private var usesFullCanvasLandscape: Bool {
        landscapeReview || (review == nil && stageWidth > stageHeight)
    }
    private func previewInfoBottom(for file: CameraFile?) -> CGFloat? {
        usesFullCanvasLandscape ? nil : previewSafeInsets.top + ((file.map(showsDeleteControl) ?? false) ? 120 : 70)
    }
    private var isCompactAlbumLandscape: Bool {
        review == nil && stageWidth > stageHeight && stageHeight < 500
    }
    private var cropTop: CGFloat {
        if let queueTarget, queueTarget.midY < stageHeight / 2 { return queueTarget.maxY + 20 }
        return previewSafeInsets.top + (isCompactAlbumLandscape ? 44 : 62)
    }
    @AppStorage("album_preview_match_orientation") private var albumAutoOrientation = false
    @State private var albumOrientationHintVisible = false
    @State private var cropAutoRotation: Double?
    private var autoOrientationEnabled: Bool { review?.followPhotoOrientation ?? albumAutoOrientation }
    @AppStorage("preview_rotation_quarter_turns") private var rotationQuarterTurns = 0
    @State private var previewSafeInsets = EdgeInsets()
    // Android persists this switch in the transfer preference store, so it
    // survives leaving the preview and reopening the app.
    private var histogramPreferences = PhotoPreviewHistogramPreferences()
    private var histogramMode: RemoteHistogramMode { histogramPreferences.mode }
    private var histogramVisible: Bool { histogramMode != .off }
    @State private var histogram = PhotoPreviewHistogramModel()
    // The preview page publishes the bitmap it is already displaying. Keep
    // that reference so enabling the histogram never starts another camera
    // read or decodes the same image a second time.
    @State private var displayedImages: [UInt32: UIImage] = [:]
    @State private var highResolutionImages: [UInt32: UIImage] = [:]
    @State private var fhdOrientations: [UInt32: Int] = [:]
    @State private var fhdHistograms: [UInt32: PhotoPreviewHistogram] = [:]
    @State private var highResolutionLoading: Set<UInt32> = []
    @State private var fhdUnavailable: Set<UInt32> = []
    @State private var exifByFile: [UInt32: PhotoExif] = [:]
    @State private var exifFinished: Set<UInt32> = []
    @State private var exifLoadingIDs: Set<UInt32> = []
    @Environment(\.scenePhase) private var scenePhase
    private let deleteStorageBySlot: [UInt32: Set<UInt32>]
    private let deleteSelectedSlot: UInt32?
    private let onDeleteDismissHint: ((String) -> Void)?
    private let onDeleteTransportLost: (() -> Void)?
    private let onDeleteCatalogChanged: (([CameraFile], [CameraFile]) async -> Void)?
    @State private var deleteSelection = PreviewPhotoDeleteSelection.unavailable
    @State private var deleteSelectionFileID: UInt32?
    @State private var deleteExpanded = false
    @State private var armedDeleteTargets: [PreviewPhotoDeleteTarget] = []
    @State private var deleteMotion = PreviewDeletePull()
    @State private var deletePermission: PTPCommandPermission?
    @State private var deletingPhoto = false
    @State private var previewMounted = false
    @AppStorage("preview_delete_warning_viewed") private var deleteWarningViewed = false
    @State private var deleteFailedFileID: UInt32?
    @State private var deleteFailureRevision = 0
    @State private var deleteHintCentered = false
    @State private var deleteHintDuration: Duration = .milliseconds(2400)
    @State private var deletedDissolve: PreviewDeleteDissolve?
    @State private var dissolvingFileID: UInt32?
    @State private var deleteSlideBurstID: String?
    @State private var lastDeleteStarted: ContinuousClock.Instant?
    @State private var deletingLastPage = false
    @State private var deleteHint: String?
    @State private var deleteHintRevision = 0
    @State private var deleteSelectionRevision = 0
    private let previewCanonicalRows: [UInt32: CameraFile]
    @State private var deferredLoadsEnabled = false
    @State private var pageWork = PhotoPreviewPageWork()
    @State private var queueMotion = PhotoPreviewQueueMotion()
    private var queueDragOffset: CGFloat {
        get { queueMotion.offset }
        nonmutating set { if queueMotion.offset != newValue { queueMotion.offset = newValue } }
    }
    @State private var queueDragDirection: PhotoPreviewQueueDragDirection = .undecided
    @GestureState private var queueSwipeActive = false
    @State private var currentZoomed = false
    @State private var magnificationActive = false
    @State private var queueFlightTask: Task<Void, Never>?
    @State private var queueFlightActive = false
    @State private var queueFlightStartedAt: Date?
    @State private var queueFlightImage: UIImage?
    @State private var queueFlightImages: [UIImage?] = []
    @State private var queueFlightCount = 0
    @State private var queueFlightTaskIDs: [UUID] = []
    @State private var queueFlightCropFrame: CGRect?
    @State private var queueFlightSourceFrame: CGRect?
    @State private var queueFlightRotation: Double = 0
    @State private var expandedBurstIDs: Set<String> = []
    @State private var presentation = PhotoPreviewPresentationClock()
    private var presentationProgress: CGFloat { presentation.progress }
    @State private var openingSource: PhotoPreviewOpeningSource
    @State private var openingPlacement: PhotoPreviewImagePlacement?
    @State private var closingPlacement: PhotoPreviewImagePlacement?
    @State private var pagerBounds: CGRect?
    @State private var safeInsetsReady = false
    @State private var openingStarted = false
    @State private var closeTask: Task<Void, Never>?
    @State private var closing = false
    @State private var collapseAnchor: PhotoPreviewAnchorBounds?
    @State private var burstTransitionBusy = false
    @State private var isExpandingBurst = false
    @State private var burstTransitionTask: Task<Void, Never>?
    @State private var animatedBurstID: String?
    /// While members are inserted, the pager hosts only up through the first
    /// photo. The remaining pages stay in `previewEntries` and join after the
    /// slide, so their layout cannot yank that photo's frame.
    @State private var burstSlidePageCount: Int?
    /// The stack spread is observed only by the collection artwork. Animating it
    /// on this view would rebuild the pager on every frame and fight the slide.
    @State private var burstStack = PhotoPreviewBurstStackMotion()
    @State private var burstPagerScale: CGFloat = 1
    @State private var burstPagerAlpha: CGFloat = 1
    @State private var burstPagerSlide: CGFloat = 0
    init(session: CameraSession, queueModel: TransferQueueViewModel, files: [CameraFile],
         projection: PhotoPreviewProjectionCache = PhotoPreviewProjectionCache(),
         review: RemotePhotoReviewModel? = nil,
         landscapeReview: Bool = false,
         effectsStore: PhotoEffectsStore? = nil, effectsDirectory: DirectoryAccessStore? = nil,
         isSessionConnected: Bool = true,
         burstIDByFile: [UInt32: String] = [:], transferredFileIDs: Set<UInt32> = [],
         selectedFile: Binding<CameraFile?>,
         directory: URL? = nil, storageMode: TransferStorageMode = .unified,
         queueTarget: CGRect? = nil,
         initialAnchor: CGRect? = nil,
         initialVisibleAnchor: CGRect? = nil,
         initialExpandedBurstIDs: Set<String> = [],
         collapseBursts: Bool = true,
         deleteStorageBySlot: [UInt32: Set<UInt32>] = [:], deleteSelectedSlot: UInt32? = nil,
         previewCanonicalRows: [UInt32: CameraFile] = [:],
         onDeleteDismissHint: ((String) -> Void)? = nil, onDeleteTransportLost: (() -> Void)? = nil,
         onDeleteCatalogChanged: (([CameraFile], [CameraFile]) async -> Void)? = nil,
         onBurstChanged: @escaping (String, Bool) -> Void = { _, _ in },
         onEnqueue: @escaping (CameraFile, UUID) -> Bool = { _, _ in false },
         onEnqueueBurst: @escaping ([CameraFile], [UUID]) -> Bool = { _, _ in false },
         onQueueFlightStarted: @escaping ([UUID]) -> Void = { _ in },
         onQueueFlightFinished: @escaping ([UUID]) -> Void = { _ in },
         onQueueFlightCancelled: @escaping ([UUID]) -> Void = { _ in },
         prepareDismissTarget: @escaping (CameraFile) async -> PhotoPreviewAnchorBounds? = { _ in nil },
         onDismiss: @escaping (CameraFile?) -> Void = { _ in },
         onCropConfirmed: @escaping (CameraFile, JpegCropSelection, UUID) async -> Bool = { _, _, _ in false }) {
        self.queueModel = queueModel
        self.deleteStorageBySlot = deleteStorageBySlot; self.deleteSelectedSlot = deleteSelectedSlot
        self.previewCanonicalRows = previewCanonicalRows
        self.onDeleteDismissHint = onDeleteDismissHint; self.onDeleteTransportLost = onDeleteTransportLost
        self.onDeleteCatalogChanged = onDeleteCatalogChanged
        self.projection = projection
        self.effectsStore = effectsStore; self.effectsDirectory = effectsDirectory
        self.review = review
        self.landscapeReview = landscapeReview
        _appliedFollowRevision = State(initialValue: review?.followRevision ?? 0)
        self.isSessionConnected = isSessionConnected
        self.session = session; self.files = files; self.directory = directory
        self.burstIDByFile = burstIDByFile
        self.transferredFileIDs = transferredFileIDs
        self.queueTarget = queueTarget
        self.storageMode = storageMode; _selectedFile = selectedFile
        self.onEnqueue = onEnqueue; self.onEnqueueBurst = onEnqueueBurst
        self.onQueueFlightStarted = onQueueFlightStarted
        self.onQueueFlightFinished = onQueueFlightFinished
        self.onQueueFlightCancelled = onQueueFlightCancelled
        self.onBurstChanged = onBurstChanged
        self.prepareDismissTarget = prepareDismissTarget
        self.onDismiss = onDismiss
        self.onCropConfirmed = onCropConfirmed
        #if DEBUG
        ButtonInteractionTrace.recordNow("preview-init-begin")
        #endif
        let opening = projection.opening(
            files: files, burstIDByFile: burstIDByFile, collapseBursts: collapseBursts,
            expandedBurstIDs: initialExpandedBurstIDs, selectedFileID: selectedFile.wrappedValue?.id
        )
        _expandedBurstIDs = State(initialValue: initialExpandedBurstIDs)
        _initialIndex = State(initialValue: opening.index)
        let initialPages = projection.pages(
            opening.entries,
            captureByHandle: review?.displaySnapshot.captureByHandle ?? [:]
        ).values
        _previewEntries = State(initialValue: opening.entries)
        _index = State(initialValue: opening.index)
        _pagerSelection = State(initialValue: opening.index)
        _pagerSelectionID = State(initialValue: initialPages.indices.contains(opening.index) ? initialPages[opening.index].id : "")
        let sourceFile = opening.entries.indices.contains(opening.index) ? opening.entries[opening.index].file : nil
        let sourceBounds = initialAnchor.map { PhotoPreviewAnchorBounds(image: $0, visible: initialVisibleAnchor) }
        _openingSource = State(initialValue: PhotoPreviewOpeningSource(anchor: sourceBounds, file: sourceFile,
            thumbnail: sourceFile.flatMap { session.memoryThumbnailImage(file: $0) }))
        _collapseAnchor = State(initialValue: sourceBounds)
        let savedRotation = UserDefaults.standard.integer(forKey: "preview_rotation_quarter_turns")
        _rotationDegrees = State(initialValue: -90 * Double(((savedRotation % 4) + 4) % 4))
        #if DEBUG
        ButtonInteractionTrace.recordNow("preview-init-end")
        #endif
    }

    var body: some View {
        #if DEBUG
        let _ = ButtonInteractionTrace.recordNow("preview-body")
        #endif
        ZStack {
            // Monitor review owns one edge-to-edge black surface. A second
            // inset backdrop makes its middle fade differently from safe areas.
            if review == nil {
                if deletingLastPage, let started = lastDeleteStarted {
                    Color.black.opacity(0.90)
                        .modifier(PreviewDeleteClosingOpacity(startedAt: started))
                        .ignoresSafeArea()
                } else {
                    Color.black.modifier(PhotoPreviewPresentationOpacity(clock: presentation, factor: 0.90)).ignoresSafeArea()
                }
            }
            GeometryReader { pagerViewport in
                TabView(selection: $pagerSelectionID) {
                    ForEach(pagerPages) { page in
                        let itemIndex = page.index
                        let entry = page.entry
                        ZStack {
                            Color.clear
                            if photoPreviewPageIsMounted(itemIndex: itemIndex, currentIndex: index) {
                                Group {
                                    switch entry {
                                    case .photo(let file, _):
                                        PreviewImage(session: session, file: file,
                                             highResolutionImage: holdIncomingBurstPreview(itemIndex) ? nil : highResolutionImages[file.id],
                                             initialThumbnail: file.id == openingSource.file?.id ? openingSource.thumbnail : nil,
                                             rotationDegrees: photoRotation(for: file),
                                             matchPhotoOrientation: review?.followPhotoOrientation == true,
                                             separatesThumbnailTransform: review == nil && !isVideo(file),
                                             followThumbnailOrientation: review == nil && followsPhotoOrientation(file) && cropAutoRotation == nil,
                                             thumbnailOrientationHint: exifByFile[file.id]?.orientation ?? fhdOrientations[file.id],
                                             holdForOrientation: review?.followPhotoOrientation == true && !isVideo(file) && !reviewOrientationReady(file),
                                             infoBottom: previewInfoBottom(for: file),
                                             interactive: !deletingPhoto && !followingLatest && !closing && effectsFile == nil && !cropPresented && !cropRestoring && !queueFlightActive && !burstTransitionBusy && queueDragDirection != .upward,
                                             pinchEnabled: !deletingPhoto && !followingLatest && !closing && effectsFile == nil && !cropPresented && !cropRestoring && !queueFlightActive && !burstTransitionBusy,
                                             cropActive: cropPresented && itemIndex == index,
                                             cropTop: cropTop, cropEditor: cropEditor,
                                             zoomEnabled: !file.fileExtension.lowercased().hasSuffix(".mov") &&
                                                !file.fileExtension.lowercased().hasSuffix(".mp4"),
                                             isLoadingFHD: highResolutionLoading.contains(file.id),
                                             showsLoadingSpinner: review == nil,
                                             loadEnabled: deferredLoadsEnabled,
                                             allowRemoteThumbnailFallback: isSessionConnected &&
                                                allowPreviewRemoteThumbnailFallback(
                                                    isCurrent: itemIndex == index,
                                                    fhdUnavailable: fhdUnavailable.contains(file.id),
                                                    exifFinished: exifFinished.contains(file.id)
                                                ),
                                             onDisplayImage: { image in
                                                 let retained = retainedPhotoPreviewIDs(
                                                    entries: previewEntries, currentIndex: index
                                                 )
                                                 if retained.contains(file.id), displayedImages[file.id] !== image {
                                                     displayedImages[file.id] = image
                                                 }
                                                 guard photoPreviewHistogramCanAnalyze(
                                                    enabled: histogramVisible, fileExtension: file.fileExtension
                                                 ), currentPhoto?.id == file.id else { return }
                                                 if let image {
                                                     showHistogram(for: file, image: image)
                                                 } else {
                                                     histogram.clear()
                                                 }
                                             }, onTap: {
                                                 if review == nil || (reviewTap.allowed && abs(pageOffsetFraction) < 0.01 && !magnificationActive) {
                                                     startClose()
                                                 }
                                             },
                                             onZoomedChange: { zoomed in
                                                 guard index == itemIndex, currentZoomed != zoomed else { return }
                                                 currentZoomed = zoomed
                                                 updatePagerLock()
                                             },
                                             onViewportChange: { viewport in
                                                 if index == itemIndex, currentPhoto?.id == file.id {
                                                     geometrySnapshot.viewport = (file.id, viewport)
                                                 }
                                                 #if DEBUG
                                                 if ButtonInteractionTrace.enabled { ButtonInteractionTrace.recordNow("preview-viewport:\(file.id):\(viewport.size):\(viewport.infoBottom)") }
                                                 #endif
                                             },
                                             onPlacementChange: { placement in
                                                 if index == itemIndex, currentPhoto?.id == file.id {
                                                     geometrySnapshot.placement = (file.id, placement)
                                                     beginOpeningIfReady()
                                                 }
                                             },
                                             onMagnificationChange: { active in
                                                 guard index == itemIndex else { return }
                                                 magnificationActive = active
                                                 if active {
                                                     queueDragDirection = .rejected
                                                     settleQueueDrag()
                                                 }
                                                 updatePagerLock()
                                             },
                                             isCurrent: index == itemIndex, tapWhenZoomed: review != nil)
                                    .padding(landscapeReview ? 8 : 0)
                                    .padding(.bottom, previewBottomPadding)
                                .modifier(PreviewDeleteArtwork(file: file.id, deleted: dissolvingFileID,
                                                               dissolve: deletedDissolve, startedAt: lastDeleteStarted))
                                    case .burst(let group):
                                        if animatedBurstID == group.id {
                                            BurstCollectionAnimatedPreview(
                                                session: session, group: group,
                                                loadEnabled: deferredLoadsEnabled && isSessionConnected,
                                                motion: burstStack, onTap: startClose)
                                        } else {
                                            BurstCollectionPreview(
                                                session: session, group: group,
                                                loadEnabled: deferredLoadsEnabled && isSessionConnected,
                                                stackMotion: 0, onTap: startClose)
                                        }
                                    }
                                }
                            }
                        }
                        // PageTabView can revise its safe-area proposal after
                        // mounting. The full-screen stage owns this size; a
                        // bitmap arrival must not resize the page mid-animation.
                        .frame(width: pagerViewport.size.width, height: pagerViewport.size.height)
                        // This page already positions its image and controls
                        // from the stage's explicit safe-area measurements.
                        .ignoresSafeArea(.container, edges: review == nil ? .all : [])
                        .background {
                            PhotoPreviewPageObserver(observation: pagerObservation, index: itemIndex) { page, offset in
                                guard !closing, effectsFile == nil, (!burstTransitionBusy || isExpandingBurst),
                                      previewEntries.indices.contains(page) else { return }
                                // A compaction echo can report the pre-removal offset after
                                // the surviving photo is already selected. Ignore it until
                                // that photo is centered, or the open delete lever cannot be pulled.
                                if pagerObservation.holdsSettledPage, page != index || abs(offset) >= 0.01 { return }
                                // Publishing the page index or the per-frame offset rebuilds
                                // chrome and makes TabView pull the offset back to the collection.
                                if isExpandingBurst { return }
                                if index != page { index = page }
                                pageOffsetFraction = offset
                                #if DEBUG
                                if ButtonInteractionTrace.enabled {
                                    ButtonInteractionTrace.recordNow("preview-page:\(page):offset=\(offset)")
                                }
                                #endif
                            }
                            .allowsHitTesting(false)
                        }
                        .tag(page.id)
                    }
                }
                .tabViewStyle(.page(indexDisplayMode: .never))
                .onChange(of: pagerSelectionID) { pageID in
                    guard dissolvingFileID == nil, !burstTransitionBusy,
                          let newIndex = previewProjection.indexByID[pageID],
                          pagerSelection != newIndex else { return }
                    pagerSelection = newIndex
                }
                .onChange(of: pagerSelection) { index = $0 }
                .frame(width: pagerViewport.size.width, height: pagerViewport.size.height)
                .modifier(PhotoPreviewAnchorPresentation(
                    clock: presentation,
                    anchor: closing ? collapseAnchor : openingSource.anchor,
                    placement: closing ? closingPlacement : openingPlacement,
                    viewport: pagerViewport.frame(in: .global),
                    enabled: closing ? collapseAnchor != nil : index == initialIndex,
                    closing: closing, openingReady: !needsOpeningPlacement || openingPlacement != nil
                ))
                .scaleEffect(burstPagerScale)
                .opacity(burstPagerAlpha * followVisibility)
                .offset(x: stageWidth * burstPagerSlide
                    + 36 * (1 - followVisibility) * (followIncoming ? -1 : 1))
                .allowsHitTesting(!followingLatest)
                .modifier(PhotoPreviewQueueMotionTransform(motion: queueMotion))
                // Once an upward queue drag wins direction arbitration, cancel
                // the page scroll recognizer for the rest of this touch. A normal
                // horizontal drag keeps the pager enabled.
                .scrollDisabled(
                    followingLatest || effectsFile != nil || cropPresented || cropRestoring || currentZoomed || magnificationActive || queueDragDirection == .upward ||
                        queueFlightActive || burstTransitionBusy
                )
                .allowsHitTesting(
                    !deletingPhoto && effectsFile == nil && !cropPresented && !cropRestoring && !queueFlightActive && !closing && !burstTransitionBusy
                )
                .onAppear {
                    pagerBounds = pagerViewport.frame(in: .global)
                    beginOpeningIfReady()
                }
                .onChange(of: pagerViewport.frame(in: .global)) {
                    pagerBounds = $0
                    beginOpeningIfReady()
                }
            }
            // Keep the edge-to-edge viewport outside every visual transform.
            // Scaling ignoresSafeArea itself makes its edges leave the safe
            // area; SwiftUI then shrinks its proposal halfway through flight.
            .ignoresSafeArea(edges: review == nil ? .all : [])
            // Queue drag belongs to the pager. A drag that starts on the
            // delete lever must stay with its native touch view until release.
            .simultaneousGesture(previewQueueSwipeGesture)
            if queueFlightActive, previewEntries.indices.contains(index) {
                GeometryReader { proxy in
                    let resolvedTarget = queueTarget.flatMap { frame in
                        frame.isEmpty || frame.isInfinite || frame.isNull ? nil : frame
                    } ?? CGRect(x: proxy.size.width - 13, y: 48, width: 1, height: 36)
                    let viewport = currentCropViewport
                    let placement = photoPreviewPlacement(imageSize: queueFlightImage?.size,
                        viewportSize: viewport?.size ?? proxy.size, rotationDegrees: queueFlightRotation,
                        infoBottom: viewport?.infoBottom)
                    let square = min(proxy.size.width * 0.72, proxy.size.height * 0.46, 360)
                    let frame = queueFlightCropFrame ?? queueFlightSourceFrame ?? (queueFlightCount > 1
                        ? CGRect(x: (proxy.size.width - square) / 2, y: (proxy.size.height - square) / 2, width: square, height: square)
                        : CGRect(x: placement.center.x - placement.size.width / 2, y: placement.center.y - placement.size.height / 2,
                                 width: placement.size.width, height: placement.size.height))
                    let swapped = queueFlightCropFrame == nil && queueFlightCount == 1 && abs(Int((queueFlightRotation / 90).rounded())) % 2 == 1
                    PhotoPreviewQueueFlightView(
                        startedAt: queueFlightStartedAt,
                        image: queueFlightImage,
                        images: queueFlightImages,
                        from: CGPoint(x: frame.midX, y: frame.midY),
                        target: CGPoint(
                            // Match the list/Android landing point: the stable
                            // right edge of the carrier, inset into the capsule.
                            x: resolvedTarget.maxX - 28 - proxy.frame(in: .global).minX,
                            y: resolvedTarget.midY - proxy.frame(in: .global).minY
                        ),
                        size: swapped ? CGSize(width: frame.height, height: frame.width) : frame.size,
                        stackCount: queueFlightCount,
                        rotation: queueFlightCropFrame == nil && queueFlightCount == 1 ? queueFlightRotation : 0,
                        isCrop: queueFlightCropFrame != nil
                    )
                    .allowsHitTesting(false)
                }
                .ignoresSafeArea()
            }
            if review == nil {
                LinearGradient(stops: [.init(color: .black.opacity(0.50), location: 0),
                    .init(color: .black.opacity(0.24), location: 0.55),
                    .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom)
                    .frame(height: 136 + previewSafeInsets.top)
                    .modifier(PhotoPreviewPresentationOpacity(clock: presentation, factor: cropPresented ? 0 : 1))
                    .modifier(PreviewDeleteClosingOpacity(startedAt: deletingLastPage ? lastDeleteStarted : nil))
                    .frame(maxHeight: .infinity, alignment: .top)
                    .ignoresSafeArea(edges: .top)
                    .allowsHitTesting(false)
            }
            if let file = currentPhoto {
                VStack(alignment: .leading, spacing: 0) {
                    previewHeader(file)
                    if review != nil {
                        Group {
                            if let displayExif = currentDisplayExif(for: file) {
                                PreviewExifBar(exif: displayExif, vertical: landscapeReview)
                            } else if isVideo(file) {
                                PreviewInfoText(text: videoPreviewMetadata(file: file))
                            } else { Color.clear }
                        }
                        .frame(height: landscapeReview ? nil : 26, alignment: .topLeading)
                        .fixedSize(horizontal: false, vertical: landscapeReview)
                        .modifier(PhotoPreviewInformationFade(feedback: pageFeedback, base: burstPagerAlpha * (isVideo(file) ? 1 : exifLoadedAlpha)))
                        .modifier(PhotoPreviewPresentationOpacity(clock: presentation))
                        .offset(x: stageWidth * burstPagerSlide)
                    }
                }
                .modifier(PreviewDeleteClosingOpacity(startedAt: deletingLastPage ? lastDeleteStarted : nil))
                .opacity(cropPresented ? 0 : 1)
                .animation(PhotoPreviewControlFade.animation, value: cropPresented)
                .padding(.top, previewHeaderTopPadding).padding(.horizontal, 12)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                .allowsHitTesting(false)
            }
            if let file = currentPhoto, highResolutionLoading.contains(file.id) {
                RemoteReviewFHDLoading()
                    .modifier(PhotoPreviewPresentationOpacity(clock: presentation, factor: burstPagerAlpha * (cropPresented ? 0 : 1)))
                    .offset(x: stageWidth * burstPagerSlide)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                    .allowsHitTesting(false)
            }
            PhotoPreviewHistogramLayer(model: histogram, mode: histogramMode,
                currentPhoto: currentPhoto, cropPresented: cropPresented,
                alpha: burstPagerAlpha, feedback: pageFeedback,
                review: review != nil, landscapeReview: landscapeReview)
                .modifier(PhotoPreviewPresentationOpacity(clock: presentation))
                .modifier(PreviewDeleteClosingOpacity(startedAt: deletingLastPage ? lastDeleteStarted : nil))
            previewDeleteControl
            ZStack {
                if let deleteHint, !closing {
                    previewHint(deleteHint, lines: 3, centered: deleteHintCentered)
                }
                if review == nil && albumOrientationHintVisible && !cropPresented && !closing {
                    previewHint(AppLocalized.resource("remote_review_match_orientation_on"), lines: 1)
                }
            }
            .animation(PhotoPreviewControlFade.animation, value: closing)
            .allowsHitTesting(false)
        }
        .overlay(alignment: .bottomLeading) {
            if let review {
                let imageFailed = currentPhoto.map { fhdUnavailable.contains($0.id) } ?? false
                let pageFailed = index == previewEntries.count - 1 && review.failed
                if imageFailed || pageFailed || !isSessionConnected {
                    RemoteReviewRetryButton(connected: isSessionConnected) {
                        if imageFailed {
                            if let file = currentPhoto { fhdUnavailable.remove(file.id) }
                            reviewRetry += 1
                        }
                        if pageFailed { review.loadMore() }
                    }
                    .padding(.leading, 12).padding(.bottom, landscapeReview ? 60 : 84)
                }
            }
        }
        .coordinateSpace(name: "photoPreviewStage")
        .background {
            GeometryReader { proxy in
                Color.clear
                    .onAppear { previewSafeInsets = review == nil ? proxy.safeAreaInsets : EdgeInsets(); safeInsetsReady = true; beginOpeningIfReady() }
                    .onChange(of: proxy.safeAreaInsets) { previewSafeInsets = review == nil ? $0 : EdgeInsets(); beginOpeningIfReady() }
            }
        }
        #if DEBUG
        .overlay(alignment: .bottomLeading) {
            if ProcessInfo.processInfo.arguments.contains("--photo-preview-ui-test") {
                Text("page=\(index);zoom=\(currentZoomed ? 1 : 0);pinch=\(magnificationActive ? 1 : 0);closing=\(closing ? 1 : 0)")
                    .font(.system(size: 8)).allowsHitTesting(false)
                    .accessibilityIdentifier("preview-state")
            }
        }
        #endif
        .allowsHitTesting(!burstTransitionBusy && !closing)
        .overlay {
            if cropPresented, let file = currentPhoto {
                PhotoCropEditor(editor: cropEditor, confirming: cropPreparation.confirming,
                    loading: cropLoadingVisible, failure: cropFailure,
                    bottomClearance: previewSafeInsets.bottom + 32,
                    onRetry: { ZTransferHaptics.shared.play(.action); cropRetry += 1 },
                    onCancel: { ZTransferHaptics.shared.play(.action); closeCrop() })
                .ignoresSafeArea()
                .transition(.opacity.animation(PhotoPreviewControlFade.animation))
                .task(id: "\(file.id)|\(cropRetry)") {
                    guard cropRetry > 0, highResolutionImages[file.id] == nil, isSessionConnected else { return }
                    fhdUnavailable.remove(file.id)
                    _ = await loadHighResolution(at: index, awaitExisting: true, allowCameraRequest: true)
                }
                .task(id: cropPreparationKey(file)) { await prepareCrop(file) }
                .task(id: "\(cropPreparationKey(file))|\(preparedCrop != nil)|\(cropFailure != nil)") {
                    cropLoadingVisible = false
                    guard preparedCrop == nil, cropFailure == nil else { return }
                    try? await Task.sleep(for: .milliseconds(400))
                    if !Task.isCancelled { cropLoadingVisible = true }
                }
            }
        }
        .overlay(alignment: .bottomTrailing) {
            if deleteSlideBurstID == nil {
                GeometryReader { geometry in
                    previewBottomPhotoControls(in: geometry.size)
                        .compositingGroup()
                        .modifier(PhotoPreviewPresentationOpacity(clock: presentation, factor: burstPagerAlpha))
                        .modifier(PreviewDeleteClosingOpacity(startedAt: deletingLastPage ? lastDeleteStarted : nil))
                        .offset(x: stageWidth * burstPagerSlide)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
                }
            }
        }
        .overlay(alignment: .bottom) { previewBurstActions }
        .overlayPreferenceValue(PreviewEffectsButtonAnchorKey.self) { anchor in
            if let anchor, let store = effectsStore, let directory = effectsDirectory, let file = effectsFile {
                Color.clear.allowsHitTesting(false).preference(key: PreviewPhotoEffectsPresentationKey.self,
                    value: PreviewPhotoEffectsEditor(isPresented: $effectsPresented, store: store, directory: directory,
                    sourceName: file.fileName, source: highResolutionImages[file.id] ?? displayedImages[file.id],
                    exif: exifByFile[file.id], rotation: effectsRotation, anchor: anchor,
                    onDismissed: { if !effectsPresented { effectsFile = nil } }))
            }
        }
        // Keep the arbiter and its hit-test subtree alive until lift-off. Only
        // horizontal scrolling is locked after an upward decision.
        .onChange(of: queueSwipeActive) { active in
            // Android's awaitEachGesture finally block also runs on cancel.
            // SwiftUI onEnded does not: release the pager lock in both cases.
            if !active { finishQueueDrag() }
        }
        .background {
            if review != nil { PreviewReviewTouchObserver(state: reviewTap).allowsHitTesting(false) }
        }
        .onAppear {
            previewMounted = true
            #if DEBUG
            ButtonInteractionTrace.recordNow("preview-appear")
            #endif
            rotationQuarterTurns = ((rotationQuarterTurns % 4) + 4) % 4
            beginOpeningIfReady()
        }
        .onDisappear {
            previewMounted = false
            deletePermission?.invalidate()
            closeTask?.cancel(); closeTask = nil
            presentation.stop()
            pagerObservation.unlockPaging()
            projection.clear()
            cropCloseTask?.cancel()
            cropPresented = false; cropRestoring = false
            cropPreparation.reset(); cropEditor.reset()
            histogram.clear()
            burstTransitionTask?.cancel()
            burstTransitionTask = nil
            pageWork.neighborUpdates?.finish()
            cancelQueueFlight()
        }
        .onChange(of: exifPresentation) { [previous = exifPresentation] new in
            guard new.fileID != nil else { return } // A collection has no EXIF row.
            let alpha: CGFloat = new.loaded ? 1 : 0
            guard exifLoadedAlpha != alpha else { return }
            if previous.fileID == new.fileID {
                withAnimation(PhotoPreviewControlFade.animation) { exifLoadedAlpha = alpha }
                return
            }
            var transaction = Transaction(animation: nil)
            transaction.disablesAnimations = true
            withTransaction(transaction) { exifLoadedAlpha = alpha }
        }
        .onChange(of: currentEntryID) { _ in cancelQueueFlight() }
        .onChange(of: files) { updated in
            guard review != nil else { return }
            if let review, review.followLatest, review.followRevision != appliedFollowRevision { return }
            applyReviewFiles(updated, jumpToNewest: false)
            if let review { appliedFollowRevision = review.followRevision }
        }
        .task(id: reviewFollowTaskID) {
            await consumeReviewFollow()
        }
        .onChange(of: index) { value in
            let nextPhotoID = previewEntries.indices.contains(value) ? previewEntries[value].file?.id : nil
            if nextPhotoID != pageWork.deleteControlFileID {
                if nextPhotoID == nil {
                    // No delete control is mounted on a collection. Revoke
                    // immediately and clear the selection on the next photo.
                    deletePermission?.invalidate()
                } else {
                    resetDeleteControl()
                }
                pageWork.deleteControlFileID = nextPhotoID
            }
            closeCrop()
            if previewEntries.indices.contains(value) {
                selectedFile = previewEntries[value].file ?? {
                    if case .burst(let group) = previewEntries[value] { return group.files.first }
                    return nil
                }()
                if currentZoomed { currentZoomed = false }
                if magnificationActive { magnificationActive = false }
                updatePagerLock()
                refreshHistogramForCurrentPhoto()
            }
        }
        .modifier(PhotoPreviewRetentionObserver(
            retainedIDs: retainedPhotoPreviewIDs(entries: previewEntries, currentIndex: index),
            trim: trimPreviewState))
        .onChange(of: neighborPrefetchMode) { mode in
            pageWork.neighborUpdates?.yield(mode)
        }
        .task(id: albumOrientationHintVisible) {
            guard albumOrientationHintVisible else { return }
            do { try await Task.sleep(for: .milliseconds(1800)) } catch { return }
            withAnimation(.interpolatingSpring(mass: 1, stiffness: 400, damping: 40)) {
                albumOrientationHintVisible = false
            }
        }
        .task(id: DeleteSelectionLoad(file: currentPhoto, revision: deleteSelectionRevision, connected: isSessionConnected,
                                      active: scenePhase == .active, selectedSlot: deleteSelectedSlot, storage: deleteStorageBySlot)) {
            guard let file = currentPhoto, showsDeleteControl(file) else { return }
            if pageWork.deleteControlFileID != file.id {
                resetDeleteControl()
                pageWork.deleteControlFileID = file.id
            }
            guard scenePhase == .active else { return }
            let result = await session.repository.previewDeleteSelection(file: file, selectedSlot: deleteSelectedSlot,
                                                                         storageBySlot: deleteStorageBySlot)
            guard !Task.isCancelled, currentPhoto == file else { return }
            if !isSessionConnected {
                // Keep resolved card-slot targets visible in the header after
                // disconnect while marking deletion unsupported.
                deleteSelection = .init(targets: result.targets, supported: false,
                                        issue: "camera-session-closed", context: result.context)
            } else {
                deleteSelection = result
            }
            deleteSelectionFileID = file.id
        }
        .task(id: deleteHintRevision) {
            guard deleteHint != nil else { return }
            do { try await Task.sleep(for: deleteHintDuration) } catch { return }
            withAnimation(.interpolatingSpring(mass: 1, stiffness: 400, damping: 40)) { deleteHint = nil }
        }
        .task(id: deleteFailureRevision) {
            guard deleteFailedFileID != nil else { return }
            do { try await Task.sleep(for: .milliseconds(900)) } catch { return }
            deleteFailedFileID = nil
        }
        .onChange(of: scenePhase) { phase in if phase != .active { resetDeleteControl() } }
        .onReceive(NotificationCenter.default.publisher(for: UIWindow.didResignKeyNotification)) { event in
            guard let window = event.object as? UIWindow, window === pagerObservation.window(for: index) else { return }
            deletePermission?.invalidate()
            armedDeleteTargets = []
            deleteMotion.distance = 0
        }
        .onChange(of: isSessionConnected) { connected in
            if !connected {
                deletePermission?.invalidate()
                armedDeleteTargets = []
                deleteMotion.distance = 0
                let keptTargets = deleteSelectionFileID == currentPhoto?.id ? deleteSelection.targets : []
                deleteSelection = .init(targets: keptTargets, supported: false,
                                        issue: "camera-session-closed", context: deleteSelection.context)
                deleteSelectionFileID = currentPhoto?.id
            }
        }
        .onChange(of: histogramVisible) { visible in
            if visible { refreshHistogramForCurrentPhoto() }
            else { histogram.clear() }
        }
        .task {
            await session.setFHDActive(true)
            do {
                try await Task.sleep(nanoseconds: .max)
            } catch {}
            await session.setFHDActive(false)
        }
        .task(id: pagerBounds != nil) {
            guard pagerBounds != nil, !deferredLoadsEnabled else { return }
            do { try await Task.sleep(nanoseconds: 340_000_000) } catch { return }
            await presentation.waitForOpeningGrace()
            guard !Task.isCancelled, !closing else { return }
            deferredLoadsEnabled = true
        }
        .task(id: previewLoadIdentity) {
            guard deferredLoadsEnabled, !burstTransitionBusy else { return }
            await loadCurrentThenNeighbors()
        }
    }

    private struct ReviewFollowTaskID: Equatable {
        let snapshot: UUID
        let revision: Int
        let followsLatest: Bool
        let matchesOrientation: Bool
        let connected: Bool
    }

    private var reviewFollowTaskID: ReviewFollowTaskID? {
        guard let review else { return nil }
        return ReviewFollowTaskID(snapshot: review.displaySnapshot.id,
            revision: review.followRevision, followsLatest: review.followLatest,
            matchesOrientation: review.followPhotoOrientation, connected: isSessionConnected)
    }

    private func applyReviewFiles(_ updated: [CameraFile], jumpToNewest: Bool) {
        let currentID = previewEntries.indices.contains(index) ? previewEntries[index].file?.id : selectedFile?.id
        let nextIndex: Int
        if jumpToNewest {
            nextIndex = 0
        } else if let currentID {
            let captureKeys = review?.displaySnapshot.captureByHandle ?? [:]
            let currentKey = captureKeys[currentID] ?? currentID
            nextIndex = updated.firstIndex { (captureKeys[$0.id] ?? $0.id) == currentKey }
                ?? min(index, max(0, updated.count - 1))
        } else {
            nextIndex = min(index, max(0, updated.count - 1))
        }
        // Android keeps the pager keyed by photo and uses scrollToPage, so neither
        // a prepend nor the jump to the newest photo plays a paging animation.
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) {
            previewEntries = updated.map { .photo($0) }
            if index != nextIndex { index = nextIndex }
            setPagerSelection(nextIndex)
        }
    }

    private func resolvedPhotoRotation(_ file: CameraFile) -> Double? {
        guard let image = highResolutionImages[file.id] ?? displayedImages[file.id] ?? session.memoryThumbnailImage(file: file) else { return nil }
        return reviewDisplayRotationDegrees(sourceOrientation: exifByFile[file.id]?.orientation,
            embeddedOrientation: fhdOrientations[file.id], width: Int(image.size.width), height: Int(image.size.height))
    }

    private func followsPhotoOrientation(_ file: CameraFile) -> Bool {
        (review?.followPhotoOrientation ?? albumAutoOrientation) && !isVideo(file)
    }

    private func photoRotation(for file: CameraFile) -> Double {
        if isVideo(file) { return 0 }
        if (cropPresented || cropRestoring), currentPhoto?.id == file.id, let cropAutoRotation { return cropAutoRotation }
        return followsPhotoOrientation(file) ? (resolvedPhotoRotation(file) ?? 0) : rotationDegrees
    }

    private func reviewOrientationReady(_ file: CameraFile) -> Bool {
        guard review?.followPhotoOrientation == true else { return true }
        let done = exifFinished.contains(file.id)
        guard reviewOrientationSettled(embeddedOrientation: fhdOrientations[file.id], exifFinished: done) else { return false }
        return resolvedPhotoRotation(file) != nil || (done && (fhdUnavailable.contains(file.id) || highResolutionImages[file.id] != nil))
    }

    /// Read the original header only when the preview tag cannot settle orientation.
    @MainActor
    private func loadPreviewOrientation(_ file: CameraFile) async {
        while exifLoadingIDs.contains(file.id) {
            do { try await Task.sleep(for: .milliseconds(16)) } catch { return }
        }
        guard !Task.isCancelled, !exifFinished.contains(file.id), exifByFile[file.id] == nil else { return }
        exifLoadingIDs.insert(file.id)
        defer { exifLoadingIDs.remove(file.id) }
        let metadata = try? await session.exif(file: file)
        guard !Task.isCancelled, previewKeepIDs().contains(file.id) else { return }
        finishRemoteExifLoad(file: file, metadata: metadata, loadedExif: true)
    }

    /// Old photo exits right over 100ms; the decoded newest photo then enters from the left over 220ms.
    /// A newer photo supersedes an in-flight transition; the older task must not write back over it.
    private func consumeReviewFollow() async {
        guard let review else { return }
        let revision = review.followRevision
        guard revision != appliedFollowRevision else { return }
        let updated = files
        followEpoch += 1
        let epoch = followEpoch
        pendingFollowID = nil
        followingLatest = false
        reviewTap.blocked = false
        guard review.followLatest, let target = updated.first else {
            applyReviewFiles(updated, jumpToNewest: false)
            if followEpoch == epoch { appliedFollowRevision = revision }
            return
        }
        pendingFollowID = target.id
        defer {
            if followEpoch == epoch {
                pendingFollowID = nil
                followingLatest = false
                reviewTap.blocked = false
                followIncoming = false
                var transaction = Transaction()
                transaction.disablesAnimations = true
                withTransaction(transaction) { followVisibility = 1 }
            }
        }
        // Retain the current photo until the next capture has an FHD image
        // or a usable thumbnail. Retry even when the catalog stays unchanged.
        while highResolutionImages[target.id] == nil && session.memoryThumbnailImage(file: target) == nil {
            _ = try? await session.withInteractivePreviewPriority { @MainActor in
                _ = await loadHighResolution(file: target, awaitExisting: true,
                    allowCameraRequest: isSessionConnected, interactivePriority: false)
            }
            guard followEpoch == epoch, !Task.isCancelled else { return }
            // The shared thumbnail request runs in a lower-priority lane.
            // Release the preview reservation before waiting on that lane.
            if highResolutionImages[target.id] == nil {
                _ = try? await session.thumbnailImage(file: target, allowRemote: isSessionConnected)
            }
            guard followEpoch == epoch, !Task.isCancelled else { return }
            if highResolutionImages[target.id] == nil && session.memoryThumbnailImage(file: target) == nil {
                do { try await Task.sleep(for: .milliseconds(1500)) } catch { return }
            }
        }
        if review.followPhotoOrientation &&
            !reviewOrientationSettled(embeddedOrientation: fhdOrientations[target.id], exifFinished: exifFinished.contains(target.id)) {
            _ = try? await session.withInteractivePreviewPriority { @MainActor in
                await loadPreviewOrientation(target)
            }
        }
        guard followEpoch == epoch, !Task.isCancelled else { return }
        guard review.followRevision == revision else { return }
        followingLatest = true
        reviewTap.blocked = true
        reviewTap.cancel()
        followIncoming = false
        await animateFollowVisibility(to: 0, milliseconds: 100)
        guard followEpoch == epoch, !Task.isCancelled else { return }
        followIncoming = true
        applyReviewFiles(updated, jumpToNewest: true)
        appliedFollowRevision = revision
        await animateFollowVisibility(to: 1, milliseconds: 220)
    }

    private func animateFollowVisibility(to value: CGFloat, milliseconds: Int) async {
        withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: Double(milliseconds) / 1000)) {
            followVisibility = value
        }
        try? await Task.sleep(for: .milliseconds(milliseconds))
    }

    private var currentEntryID: String? {
        guard previewEntries.indices.contains(index) else { return nil }
        return previewPages[index].id
    }

    private var previewProjection: PhotoPreviewProjectionCache.Pages {
        projection.pages(previewEntries, captureByHandle: review?.displaySnapshot.captureByHandle ?? [:])
    }

    private var previewPages: [PhotoPreviewPage] {
        previewProjection.values
    }

    private var pagerPages: [PhotoPreviewPage] {
        let pages = previewPages
        guard let limit = burstSlidePageCount else { return pages }
        return Array(pages.prefix(max(0, limit)))
    }

    /// The first member is created for the slide. Its FHD reveal samples alpha
    /// every 16ms and resizes a clip; that fights the pager until the photo is current.
    private func holdIncomingBurstPreview(_ itemIndex: Int) -> Bool {
        burstSlidePageCount != nil && isExpandingBurst && itemIndex == index + 1
    }

    private func setPagerSelection(_ newIndex: Int) {
        if pagerSelection != newIndex { pagerSelection = newIndex }
        let pages = previewPages
        let targetID = pages.indices.contains(newIndex) ? pages[newIndex].id : ""
        if pagerSelectionID != targetID { pagerSelectionID = targetID }
    }

    private var currentPhoto: CameraFile? {
        guard previewEntries.indices.contains(index) else { return nil }
        return previewEntries[index].file
    }

    private var currentBurstGroup: BurstPhotoGroup? {
        guard review == nil, previewEntries.indices.contains(index),
              case .burst(let group) = previewEntries[index],
              deleteSlideBurstID == nil || deleteSlideBurstID == group.id else { return nil }
        return group
    }

    private var previewBurstActions: some View {
        PhotoPreviewBurstActions(
            group: currentBurstGroup,
            burstTransitionInProgress: burstTransitionBusy,
            canTransfer: !cropPresented && !cropRestoring && !burstTransitionBusy,
            bottomPadding: isCompactAlbumLandscape ? 28 : 112,
            onTransfer: { group in
                if let first = group.files.first {
                    startQueueFlight(for: first, burstFiles: group.files)
                }
            },
            onExpand: { group in expandBurst(group) }
        )
        .compositingGroup()
        .modifier(PhotoPreviewPresentationOpacity(clock: presentation, factor: burstPagerAlpha * (cropPresented ? 0 : 1)))
        .offset(x: stageWidth * burstPagerSlide)
        .allowsHitTesting(!closing && !deletingPhoto && !cropPresented && effectsFile == nil)
    }

    /// Split out of the preview stage so the stage's view builder stays within
    /// the type checker's time limit.
    private func previewBottomPhotoControls(in stageSize: CGSize) -> some View {
        let toolSelection = currentPhoto.map { file in
            PhotoPreviewToolSelection(
                file: file,
                canCollapse: photoPreviewCollectionIndex(previewEntries, memberIndex: index) != nil
            )
        }
        let inputsEnabled = photoPreviewInputsEnabled
        let editEnabled = !burstTransitionBusy && !queueFlightActive && queueDragDirection != .upward
        let collapseEnabled = !queueFlightActive && queueDragDirection != .upward && queueFlightTask == nil
        let bottomInset: CGFloat = landscapeReview ? 8 : photoPreviewControlsBottomPadding
        let toolTrailingInset: CGFloat = landscapeReview ? 12 : (review != nil ? 20 : 76)
        let availableToolSpace = review != nil && landscapeReview
            ? max(0, stageSize.height - bottomInset)
            : max(0, stageSize.width - toolTrailingInset)
        return PhotoPreviewBottomControls(
            selection: toolSelection,
            availableToolSpace: availableToolSpace,
            burstTransitionInProgress: burstTransitionBusy,
            isReview: review != nil,
            landscapeReview: landscapeReview,
            compactLandscape: isCompactAlbumLandscape,
            followLatest: review?.followLatest == true,
            followPhotoOrientation: autoOrientationEnabled,
            effectsAvailable: effectsStore != nil && effectsDirectory != nil,
            effectsEnabled: effectsStore?.isEnabled == true,
            histogramMode: histogramMode,
            pager: pagerObservation,
            pagingSettled: { pagingSettled },
            inputsEnabled: inputsEnabled,
            inputLocked: deletingPhoto,
            editEnabled: editEnabled,
            collapseEnabled: collapseEnabled,
            rotationEnabled: !burstTransitionBusy && review?.followPhotoOrientation != true,
            cropEditor: cropEditor,
            cropPresented: cropPresented,
            cropConfirming: cropPreparation.confirming,
            queueEnabled: cropPresented || (inputsEnabled && !queueFlightActive && !burstTransitionBusy),
            onCollapse: { collapseCurrentBurst() },
            onEffects: { file in
                ZTransferHaptics.shared.play(.navigation)
                effectsFile = file
                effectsRotation = ((Int((-photoRotation(for: file) / 90).rounded()) % 4) + 4) % 4
                effectsPresented = true
            },
            onCrop: { file in
                cropAutoRotation = albumAutoOrientation ? photoRotation(for: file) : nil
                ZTransferHaptics.shared.play(.navigation)
                cropPreparation.reset()
                cropRetry = 0
                cropLoadingVisible = false
                cropCloseTask?.cancel()
                cropEditor.reset()
                cropEnteredAt = ProcessInfo.processInfo.systemUptime
                withAnimation(PhotoPreviewControlFade.animation) { cropPresented = true }
            },
            onHistogram: { histogramPreferences.mode = histogramMode.next },
            onRotate: { file in rotatePreview(file) },
            onFollow: { review?.setFollowLatest(!(review?.followLatest == true)) },
            onOrientation: {
                if let review { review.setFollowPhotoOrientation(!review.followPhotoOrientation) }
                else {
                    albumAutoOrientation.toggle()
                    withAnimation(.interpolatingSpring(mass: 1, stiffness: 400, damping: 40)) {
                        albumOrientationHintVisible = albumAutoOrientation
                    }
                }
            },
            onQueueAction: { file in
                if cropPresented { confirmCrop(file) }
                else if pagingSettled && !deletingPhoto { startQueueFlight(for: file) }
            }
        )
    }


    private var photoPreviewInputsEnabled: Bool {
        !followingLatest && !closing && effectsFile == nil &&
            !cropPresented && !cropRestoring
    }

    private func rotatePreview(_ file: CameraFile) {
        let next = photoRotation(for: file) - 90
        withAnimation(photoPreviewRotationAnimation) {
            if review == nil && albumAutoOrientation {
                albumAutoOrientation = false
                albumOrientationHintVisible = false
            }
            rotationDegrees = next
        }
        rotationQuarterTurns = ((Int((-next / 90).rounded()) % 4) + 4) % 4
    }

    private func currentDisplayExif(for file: CameraFile) -> PhotoExif? {
        guard let metadata = exifByFile[file.id] else { return nil }
        let hasExposure = metadata.aperture != nil || metadata.shutterSpeed != nil || metadata.iso != nil ||
            metadata.exposureCompensation != nil || metadata.focalLength != nil
        return hasExposure ? metadata : nil
    }

    private struct ExifPresentation: Equatable {
        let fileID: UInt32?
        let loaded: Bool
    }

    private var exifPresentation: ExifPresentation {
        let file = currentPhoto
        return .init(fileID: file?.id, loaded: file.flatMap { currentDisplayExif(for: $0) } != nil)
    }

    private func previewHeader(_ file: CameraFile) -> some View {
        let targets: [PreviewPhotoDeleteTarget]
        if !armedDeleteTargets.isEmpty {
            targets = armedDeleteTargets
        } else if deleteSelectionFileID == file.id {
            targets = deleteSelection.targets
        } else {
            targets = []
        }
        let slots = targets.compactMap(\.slot)
        let summary = QueuePillTaskSummary(items: queueModel.snapshot.items)
        let active = review == nil && (queueModel.snapshot.isTransferring || !summary.allDone)
        return PreviewHUDInset(queueExpanded: active, review: review != nil) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 8) {
                    PreviewHUDTitle(text: reviewTitle(file), slots: slots, protected: file.isProtected,
                        burst: burstIDByFile[file.id] != nil || previewEntries[index].burstID != nil,
                        video: isVideo(file), compact: review == nil, motion: deleteMotion)
                    if review == nil, let task = queueModel.task(for: file.id, canonicalFileID: canonicalPreviewFile(file).id),
                        task.status != .completed {
                        PhotoPreviewLiveTransferBadge(task: task, progressModel: queueModel.progressModel)
                            .frame(width: 20, height: 20).layoutPriority(1)
                    } else if review == nil && transferredOriginal(file) {
                        TransferredPhotoBadge(size: 20).layoutPriority(1)
                    }
                }.frame(height: 36)
                if review == nil {
                    let displayExif = currentDisplayExif(for: file)
                    let parts = [displayExif?.aperture, displayExif?.shutterSpeed, displayExif?.iso,
                                 displayExif?.exposureCompensation, displayExif?.focalLength].compactMap { $0 }
                    let detail = parts.isEmpty || isVideo(file) ? videoPreviewMetadata(file: file) : parts.joined(separator: "\u{2009}·\u{2009}")
                    PreviewHUDDetail(loading: !isVideo(file) && !exifFinished.contains(file.id), text: detail)
                }
            }
            .modifier(PhotoPreviewInformationFade(feedback: pageFeedback, base: burstPagerAlpha))
            .modifier(PhotoPreviewPresentationOpacity(clock: presentation))
            .offset(x: stageWidth * burstPagerSlide)
        }
    }

    private struct DeleteSelectionLoad: Equatable {
        let file: CameraFile?
        let revision: Int
        let connected: Bool
        let active: Bool
        let selectedSlot: UInt32?
        let storage: [UInt32: Set<UInt32>]
    }

    private func showsDeleteControl(_ file: CameraFile) -> Bool {
        review == nil && onDeleteDismissHint != nil && !isVideo(file)
    }

    @ViewBuilder
    private func previewHint(_ text: String, lines: Int, centered: Bool = false) -> some View {
        let content = Text(text)
            .zTransferTypography(.labelLarge)
            .foregroundStyle(ZTransferColors.primaryText)
            .lineLimit(lines)
            .padding(.horizontal, 16).padding(.vertical, 10)
            .background(ZTransferHintSurface())
            .padding(.horizontal, centered ? 24 : 16)
            .padding(.bottom, centered ? 0 : 88)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: centered ? .center : .bottom)
            .transition(.opacity)
            .allowsHitTesting(false)
        if centered {
            content.ignoresSafeArea()
        } else {
            content
        }
    }

    private struct PreviewDeleteBlockInfo {
        let messageKey: String
        let detail: String
    }

    @ViewBuilder private var previewDeleteControl: some View {
        if deleteSlideBurstID == nil, let file = currentPhoto, showsDeleteControl(file) {
            let targets = currentDeleteTargets
            let selectionResolved = deleteSelectionFileID == file.id
            let visualState: PreviewDeleteControl.VisualState = dissolvingFileID == file.id ? .succeeded
                : (deletingPhoto && dissolvingFileID == nil ? .deleting : (deleteFailedFileID == file.id ? .failed : .idle))
            let blockInfo = visualState == .idle ? previewDeleteBlockInfo(targets: targets, selectionResolved: selectionResolved) : nil
            let blocked = blockInfo?.messageKey
            PreviewDeleteControl(motion: deleteMotion, expanded: Binding(
                get: { deleteExpanded },
                set: { expanded in
                    deleteExpanded = expanded
                    if !deletingPhoto { armedDeleteTargets = expanded ? deleteSelection.targets : [] }
                    if expanded && !deleteWarningViewed {
                        deleteWarningViewed = true
                        showDeleteHint(AppLocalized.resource("preview_delete_first_warning"),
                                       duration: .milliseconds(5200), centered: true)
                    }
                }),
                // The pager and presentation clocks update outside this view's
                // render cycle. Read them live through canConfirm on touch down.
                eligible: !deletingPhoto && dissolvingFileID == nil && selectionResolved && blocked == nil,
                visualState: visualState, blockedKey: blocked,
                canConfirm: {
                    !deletingPhoto && selectionResolved && mayConfirmDeletion(file) &&
                        previewDeleteBlockInfo(targets: targets, selectionResolved: selectionResolved) == nil
                }, onPullStarted: {
                    if armedDeleteTargets.isEmpty && selectionResolved { armedDeleteTargets = deleteSelection.targets }
                }, onBlocked: {
                    guard !closing, pagingSettled else { return }
                    let format = String(format: " format=0x%04X", file.format)
                    let reason = blockInfo?.detail ?? previewDeleteIneligibleReason(file: file, selectionResolved: selectionResolved)
                    let contextPrefix = deleteSelection.context.isEmpty ? "" : " \(deleteSelection.context)"
                    _ = PreviewPhotoDeleteDiagnostics.begin("photo=\(file.fileExtension)\(contextPrefix) blocked before submission: \(reason)\(format)")
                    if let blocked {
                        ZTransferHaptics.shared.play(.failure)
                        showDeleteHint(AppLocalized.resource(blocked))
                    }
                }, onConfirm: { requestPreviewDelete(file: file) })
                .id(file.id)
                .padding(.leading, 12).padding(.top, 64 + previewHeaderTopPadding)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                .modifier(PhotoPreviewInformationFade(feedback: pageFeedback, base: burstPagerAlpha))
                .modifier(PhotoPreviewPresentationOpacity(clock: presentation, factor: cropPresented ? 0 : 1))
                .modifier(PreviewDeleteClosingOpacity(startedAt: deletingLastPage ? lastDeleteStarted : nil))
                .offset(x: stageWidth * burstPagerSlide)
                .transition(.opacity)
                .allowsHitTesting(!cropPresented && !cropRestoring && effectsFile == nil && !closing)
        }
    }

    private func previewDeleteIneligibleReason(file: CameraFile, selectionResolved: Bool) -> String {
        if !selectionResolved { return "selection-loading" }
        return previewDeleteSelectionIssue(file) ?? "ineligible"
    }

    private func previewDeleteSelectionIssue(_ file: CameraFile) -> String? {
        if closing || presentationProgress < 1 || burstTransitionBusy { return "preview-transition-active" }
        if cropPresented || cropRestoring || effectsFile != nil { return "editor-active" }
        if queueFlightActive || queueDragDirection == .upward { return "queue-gesture-active" }
        if !pagingSettled { return "pager-not-settled" }
        if displayedImages[file.id] == nil { return "preview-image-not-ready" }
        if currentPhoto != file { return "current-photo-changed" }
        if !isSessionConnected { return "camera-disconnected" }
        if pagerObservation.window(for: index)?.isKeyWindow == false { return "preview-window-unfocused" }
        if scenePhase != .active { return "preview-not-resumed" }
        return nil
    }

    private func previewDeleteBlockInfo(targets: [PreviewPhotoDeleteTarget], selectionResolved: Bool) -> PreviewDeleteBlockInfo? {
        if !isSessionConnected {
            return .init(messageKey: "preview_delete_failed", detail: "camera-disconnected")
        }
        if queueModel.snapshot.isTransferring {
            return .init(messageKey: "preview_delete_transfer_active", detail: "transfer-active")
        }
        if !selectionResolved {
            return nil
        }
        guard !targets.isEmpty else {
            return .init(messageKey: "preview_delete_failed", detail: deleteSelection.issue ?? "delete-target-unresolved")
        }
        if queueModel.snapshot.blocksPreviewDeletion(handles: Set(targets.map { $0.file.id })) {
            return .init(messageKey: "preview_delete_queued", detail: "photo-queued")
        }
        guard deleteSelection.supported else {
            return .init(messageKey: "preview_delete_failed", detail: deleteSelection.issue ?? "delete-unsupported")
        }
        return nil
    }

    private func mayConfirmDeletion(_ file: CameraFile) -> Bool {
        previewDeleteSelectionIssue(file) == nil
    }

    private var pagingSettled: Bool {
        pagerObservation.isSettled && !pagerObservation.isScrolling && abs(pageOffsetFraction) < 0.01
    }

    private func resetDeleteControl() {
        deletePermission?.invalidate()
        if !armedDeleteTargets.isEmpty { armedDeleteTargets = [] }
        if deleteMotion.distance != 0 { deleteMotion.distance = 0 }
        if deleteSelection != .unavailable { deleteSelection = .unavailable }
        if deleteSelectionFileID != nil { deleteSelectionFileID = nil }
    }

    private var currentDeleteTargets: [PreviewPhotoDeleteTarget] {
        armedDeleteTargets.isEmpty ? deleteSelection.targets : armedDeleteTargets
    }

    private func showDeleteHint(_ hint: String, duration: Duration = .milliseconds(2400), centered: Bool = false) {
        deleteHintDuration = duration
        deleteHintCentered = centered
        withAnimation(.interpolatingSpring(mass: 1, stiffness: 400, damping: 40)) { deleteHint = hint }
        deleteHintRevision &+= 1
    }

    private func requestPreviewDelete(file: CameraFile) {
        let targets = armedDeleteTargets
        let selectionResolved = deleteSelectionFileID == file.id
        guard !deletingPhoto, !targets.isEmpty, selectionResolved, mayConfirmDeletion(file),
              previewDeleteBlockInfo(targets: targets, selectionResolved: selectionResolved) == nil else {
            deleteExpanded = false
            armedDeleteTargets = []
            let format = String(format: " format=0x%04X", file.format)
            let contextPrefix = deleteSelection.context.isEmpty ? "" : " \(deleteSelection.context)"
            _ = PreviewPhotoDeleteDiagnostics.begin("photo=\(file.fileExtension)\(contextPrefix) blocked before submission: confirmation-no-longer-current\(format)")
            return
        }
        let permission = PTPCommandPermission()
        deletePermission = permission
        deletingPhoto = true
        updatePagerLock()
        Task { @MainActor in
            let results = await queueModel.deletePreviewPhotos(targets, session: session,
                permission: permission, onCatalogUpdated: { removed, surviving in
                    await onDeleteCatalogChanged?(removed, surviving)
                }) {
                previewDeleteSelectionIssue(file)
            }
            if results.contains(.transportLost) || results.contains(.unconfirmedTransportLost) {
                onDeleteTransportLost?()
            }
            guard previewMounted else { return }
            let resolvedFile = targets.count == 1 ? targets[0].file : file
            let outcome = PreviewPhotoDeleteOutcome.resolve(displayed: resolvedFile, targets: targets,
                                                            results: results, localize: { AppLocalized.resource($0) })
            deletePermission = nil
            armedDeleteTargets = []
            switch outcome {
            case .allDeleted:
                await animateDeletedPhoto(file)
            case .keepOpen(let survivor, let hint):
                deletingPhoto = false
                deleteExpanded = false
                deleteSelection = .unavailable
                deleteSelectionFileID = nil
                deleteSelectionRevision &+= 1
                deleteFailedFileID = survivor?.id ?? file.id
                deleteFailureRevision &+= 1
                updatePagerLock()
                if let survivor {
                    pageWork.deleteControlFileID = survivor.id
                    replacePreviewCopy(file, with: survivor)
                }
                showDeleteHint(hint)
                ZTransferHaptics.shared.play(.failure)
            case .dismiss(let hint):
                deletingPhoto = false
                onDeleteDismissHint?(hint)
                ZTransferHaptics.shared.play(.failure)
                onDismiss(nil)
            }
        }
    }

    private func replacePreviewCopy(_ file: CameraFile, with survivor: CameraFile) {
        displayedImages[survivor.id] = displayedImages[survivor.id] ?? displayedImages[file.id]
        highResolutionImages[survivor.id] = highResolutionImages[survivor.id] ?? highResolutionImages[file.id]
        fhdHistograms[survivor.id] = fhdHistograms[survivor.id] ?? fhdHistograms[file.id]
        fhdOrientations[survivor.id] = fhdOrientations[survivor.id] ?? fhdOrientations[file.id]
        exifByFile[survivor.id] = exifByFile[survivor.id] ?? exifByFile[file.id]
        if fhdUnavailable.contains(file.id) { fhdUnavailable.insert(survivor.id) }
        if exifFinished.contains(file.id) { exifFinished.insert(survivor.id) }
        previewEntries = previewEntries.map { entry in
            if entry.file == file { return .photo(survivor, burstID: entry.burstID) }
            if case .burst(let group) = entry, group.files.contains(file) {
                return .burst(.init(id: group.id, files: group.files.map { $0 == file ? survivor : $0 }))
            }
            return entry
        }
    }

    private func animateDeletedPhoto(_ file: CameraFile) async {
        guard let deletedPage = previewEntries.firstIndex(where: { $0.file == file }) else {
            deletingPhoto = false
            deleteExpanded = false
            updatePagerLock()
            return
        }
        let removal = photoPreviewRemovingPhoto(previewEntries, at: deletedPage)
        var dissolve = if let image = displayedImages[file.id], let placement = currentPreviewPlacement {
            PreviewDeleteDissolve(image: image, placement: placement)
        } else { nil as PreviewDeleteDissolve? }
        let started = ContinuousClock.now
        dissolve?.startedAt = started
        deletedDissolve = dissolve
        deletingLastPage = removal.destination == nil
        lastDeleteStarted = started
        dissolvingFileID = file.id
        ZTransferHaptics.shared.play(.deleteDissolve)
        defer {
            let destination = removal.destination
            var update = Transaction(animation: nil)
            update.disablesAnimations = true
            withTransaction(update) {
                dissolvingFileID = nil; deletedDissolve = nil; lastDeleteStarted = nil
                deletingPhoto = false; deletingLastPage = false; deleteSlideBurstID = nil
                if let destination {
                    // Keep the same TabView selection identity when original
                    // page indices are compacted after the native slide.
                    // Android also leaves the lever expanded on the survivor.
                    previewEntries = removal.entries
                    index = destination.remainingIndex
                    setPagerSelection(destination.remainingIndex)
                    pageOffsetFraction = 0
                    if currentZoomed { currentZoomed = false }
                    if magnificationActive { magnificationActive = false }
                    deleteMotion.ownsTouch = false
                    deleteMotion.distance = 0
                    if let file = destination.entry.file {
                        pageWork.deleteControlFileID = file.id
                        if deleteSelectionFileID != file.id { deleteSelectionRevision &+= 1 }
                    }
                }
            }
            if let destination {
                updatePagerLock()
                let settledIndex = destination.remainingIndex
                pagerObservation.holdSettledPage(settledIndex)
                Task { @MainActor in
                    try? await ZTransferNextDisplayFrame.wait()
                    guard previewMounted, !deletingPhoto, !closing, index == settledIndex,
                          pagerObservation.holdsSettledPage else { return }
                    pageOffsetFraction = 0
                    pagerObservation.snapHeldPage()
                }
            } else { onDismiss(nil) }
        }
        let clock = ContinuousClock()
        do {
            if let destination = removal.destination {
                try await clock.sleep(until: started.advanced(by: .milliseconds(680)))
                guard previewMounted else { return }
                // Bypass the normal outgoing toolbar fade for this automatic
                // handoff. It would keep photo actions visible on the collection.
                if case .burst(let group) = destination.entry { deleteSlideBurstID = group.id }
                try await pagerObservation.animatePage(from: deletedPage, to: destination.originalIndex, milliseconds: 300)
                guard previewMounted else { return }
                setPagerSelection(destination.originalIndex)
            }
            try await clock.sleep(until: started.advanced(by: .milliseconds(1100)))
        } catch {
            // Deletion has already succeeded. The deferred catalog update
            // still selects the surviving page if the animation is cancelled.
        }
    }

    private func refreshHistogramForCurrentPhoto() {
        guard let file = currentPhoto,
              photoPreviewHistogramCanAnalyze(enabled: histogramVisible, fileExtension: file.fileExtension),
              let image = displayedImages[file.id] else { histogram.clear(); return }
        showHistogram(for: file, image: image)
    }

    private func showHistogram(for file: CameraFile, image: UIImage) {
        if image === highResolutionImages[file.id], let cached = fhdHistograms[file.id] {
            histogram.show(fileID: file.id, cached: cached)
        } else {
            histogram.load(fileID: file.id, image: image)
        }
    }

    private var previewQueueSwipeGesture: some Gesture {
        DragGesture(minimumDistance: 8)
            .updating($queueSwipeActive) { _, active, _ in if !deleteMotion.ownsTouch, !active { active = true } }
            .onChanged { value in
                #if DEBUG
                if ButtonInteractionTrace.enabled {
                    ButtonInteractionTrace.recordNow("queue-move:\(value.translation):\(queueDragDirection):page=\(pageOffsetFraction):progress=\(presentationProgress)")
                }
                #endif
                if deletingPhoto || deleteMotion.ownsTouch {
                    if queueDragDirection != .rejected { queueDragDirection = .rejected }
                    return
                }
                guard effectsFile == nil, !cropPresented, !cropRestoring else { return }
                guard review == nil, currentPhoto != nil, !currentZoomed, !magnificationActive,
                      effectsFile == nil, presentationProgress >= 0.99, !queueFlightActive,
                      !closing, !burstTransitionBusy else {
                    if queueDragDirection != .rejected { queueDragDirection = .rejected }
                    return
                }
                if queueDragDirection == .undecided {
                    guard abs(pageOffsetFraction) < 0.01 else {
                        queueDragDirection = .rejected
                        return
                    }
                    let resolved = photoPreviewQueueDragDirection(translation: value.translation)
                    if resolved != .undecided {
                        if resolved == .upward { pagerObservation.lockPaging(to: index) }
                        queueDragDirection = resolved
                    }
                }
                guard queueDragDirection == .upward else { return }
                queueDragOffset = photoPreviewQueueVisualOffset(
                    upwardDistance: -value.translation.height
                )
            }
            .onEnded { value in
                #if DEBUG
                if ButtonInteractionTrace.enabled {
                    ButtonInteractionTrace.recordNow("queue-end:\(value.translation):\(queueDragDirection)")
                }
                #endif
                defer { finishQueueDrag() }
                guard review == nil else { return }
                guard !deletingPhoto, !deleteMotion.ownsTouch, effectsFile == nil, !cropPresented, !cropRestoring,
                      !closing, !burstTransitionBusy, presentationProgress >= 0.99 else {
                    settleQueueDrag()
                    return
                }
                let resolved: PhotoPreviewQueueDragDirection
                if queueDragDirection == .undecided {
                    guard abs(pageOffsetFraction) < 0.01 else {
                        settleQueueDrag()
                        return
                    }
                    resolved = photoPreviewQueueDragDirection(translation: value.translation)
                } else {
                    resolved = queueDragDirection
                }
                guard resolved == .upward,
                      !currentZoomed, !magnificationActive, !queueFlightActive,
                      previewEntries.indices.contains(index) else {
                    settleQueueDrag()
                    return
                }
                if -value.translation.height >= 96, let file = currentPhoto {
                    startQueueFlight(for: file)
                } else {
                    settleQueueDrag()
                }
            }
    }

    private func finishQueueDrag() {
        if queueDragDirection != .undecided { queueDragDirection = .undecided }
        updatePagerLock()
        if !queueFlightActive { settleQueueDrag() }
    }

    private func updatePagerLock() {
        if deletingPhoto || currentZoomed || magnificationActive || queueDragDirection == .upward {
            // Android disables user scrolling during deletion and leaves the
            // already-settled page in place until the dissolve switches pages.
            pagerObservation.lockPaging(to: index, recenter: !deletingPhoto)
        } else {
            pagerObservation.unlockPaging()
        }
    }

    private func settleQueueDrag() {
        guard abs(queueDragOffset) >= 0.5 else {
            queueDragOffset = 0
            return
        }
        withAnimation(.interpolatingSpring(mass: 1, stiffness: 400, damping: 2 * 0.82 * sqrt(400))) {
            queueDragOffset = 0
        }
    }

    private func reviewTitle(_ file: CameraFile) -> String {
        let title = previewDisplayFileName(file.fileName)
        guard let raw = review?.displaySnapshot.photosByPreferredHandle[file.id]?.pairedRawExtension else {
            return title
        }
        return title + " +" + raw.trimmingCharacters(in: CharacterSet(charactersIn: ".")).uppercased()
    }

    private var needsOpeningPlacement: Bool {
        review == nil && openingSource.anchor != nil && openingSource.hasImage
    }
    private var previewBottomPadding: CGFloat { usesFullCanvasLandscape ? 0 : previewSafeInsets.bottom + 88 }
    private func beginOpeningIfReady() {
        guard !openingStarted, !closing, let bounds = pagerBounds,
              bounds.width > 0, bounds.height > 0 else { return }
        if needsOpeningPlacement {
            guard safeInsetsReady else { return }
            let infoBottom = previewInfoBottom(for: openingSource.file) ?? 0
            let angle: Double? = openingSource.file.map { followsPhotoOrientation($0) ? nil : photoRotation(for: $0) } ?? rotationDegrees
            // The image owns a smaller viewport than the pager because of the
            // bottom tools. Wait for that actual layout and the resolved safe
            // insets, not a synthetic full-screen image rectangle or the first
            // callback produced with zero safe-area insets.
            guard let placement = readyPhotoPreviewOpeningPlacement(currentPreviewPlacement,
                pageSize: bounds.size, bottomPadding: previewBottomPadding,
                rotation: angle, infoBottom: infoBottom) else { return }
            openingPlacement = placement
        }
        openingStarted = true
        presentation.animate(to: 1)
    }

    private func startClose() {
        if cropPresented { closeCrop(); return }
        guard !cropRestoring else { return }
        guard !closing, !burstTransitionBusy, !deletingPhoto else { return }
        resetDeleteControl()
        closingPlacement = currentPhoto.flatMap { file in
            [".mov", ".mp4"].contains(file.fileExtension.lowercased()) ? nil : currentPreviewPlacement
        }
        closing = true
        queueFlightTask?.cancel()
        queueFlightTask = nil
        if review != nil {
            // Android delegates review dismissal to the full black surface.
            // Do not fade this inner layer first or resume frame reads early.
            onDismiss(nil)
            return
        }
        let returnFile = currentPhoto.map(canonicalPreviewFile)
        closeTask = Task { @MainActor in
            collapseAnchor = if let returnFile {
                await prepareDismissTarget(returnFile)
            } else {
                nil
            }
            guard !Task.isCancelled else { return }
            presentation.animate(to: 0)
            guard await presentation.waitUntilRest(at: 0), !Task.isCancelled else { return }
            onDismiss(collapseAnchor == nil ? nil : returnFile)
        }
    }

    private var previewLoadIdentity: PhotoPreviewLoadIdentity {
        PhotoPreviewLoadIdentity(entryIDs: previewProjection.loadIDs, index: index,
            deferredLoadsEnabled: deferredLoadsEnabled, connected: isSessionConnected,
            burstTransitionBusy: burstTransitionBusy, retry: reviewRetry)
    }

    @MainActor
    private func loadCurrentThenNeighbors() async {
        let page = index
        guard let file = currentPhoto else {
            await observeNeighborPrefetch(around: page)
            return
        }
        guard isSessionConnected else { return }

        // Keep one interactive priority reservation across in-flight neighbor
        // drain, current FHD read, and current EXIF read (Android PhotoPreview.kt:1293).
        _ = try? await session.withInteractivePreviewPriority { @MainActor in
            while highResolutionLoading.contains(file.id) {
                try await Task.sleep(nanoseconds: 16_000_000)
            }
            try Task.checkCancellation()
            let needsPreview = !isVideo(file) && highResolutionImages[file.id] == nil
            var holdsPreviewLoading = needsPreview
            if needsPreview {
                fhdUnavailable.remove(file.id)
                highResolutionLoading.insert(file.id)
            } else if isVideo(file) {
                fhdUnavailable.insert(file.id)
            }
            defer {
                if holdsPreviewLoading {
                    holdsPreviewLoading = false
                    highResolutionLoading.remove(file.id)
                }
            }
            @MainActor func releasePreviewLoading() {
                if holdsPreviewLoading {
                    holdsPreviewLoading = false
                    highResolutionLoading.remove(file.id)
                }
            }
            let loadExifAfterFHD = !exifFinished.contains(file.id) && !exifLoadingIDs.contains(file.id)
            var holdsExifLoading = loadExifAfterFHD
            if loadExifAfterFHD { exifLoadingIDs.insert(file.id) }
            defer {
                if holdsExifLoading {
                    holdsExifLoading = false
                    exifLoadingIDs.remove(file.id)
                }
            }
            let metadata: PhotoExif?
            if let review, needsPreview {
                let content: CameraPhotoPreviewContent?
                do {
                    content = try await loadRemoteReviewPreview(review) { try await session.preview(handle: file.id) }
                } catch is CancellationError {
                    throw CancellationError()
                } catch {
                    content = nil
                }
                finishRemoteImageLoad(file: file, content: content)
                releasePreviewLoading()
                if loadExifAfterFHD {
                    let (_, details) = await session.previewAndExif(file: file, loadPreview: false, loadExif: true)
                    metadata = details
                } else {
                    metadata = nil
                }
            } else {
                (_, metadata) = await session.previewAndExif(
                    file: file, loadPreview: needsPreview, loadExif: loadExifAfterFHD,
                    onPreviewLoaded: { data in
                        await finishRemoteImageLoad(file: file, data: data)
                        releasePreviewLoading()
                    }
                )
                releasePreviewLoading()
            }
            if holdsExifLoading {
                holdsExifLoading = false
                exifLoadingIDs.remove(file.id)
            }
            try Task.checkCancellation()
            finishRemoteExifLoad(file: file, metadata: metadata, loadedExif: loadExifAfterFHD)
            if !loadExifAfterFHD && !exifFinished.contains(file.id) {
                while exifLoadingIDs.contains(file.id) {
                    try await Task.sleep(nanoseconds: 16_000_000)
                }
                try Task.checkCancellation()
                if !exifFinished.contains(file.id) {
                    await loadPreviewOrientation(file)
                }
            }
        }
        guard !Task.isCancelled else { return }
        if review != nil && index >= previewEntries.count - 3 { review?.loadMore() }
        await observeNeighborPrefetch(around: page)
    }

    @MainActor
    private func loadHighResolution(
        at page: Int,
        awaitExisting: Bool = false,
        allowCameraRequest: Bool
    ) async -> Bool {
        guard previewEntries.indices.contains(page), let file = previewEntries[page].file else { return false }
        return await loadHighResolution(file: file, awaitExisting: awaitExisting, allowCameraRequest: allowCameraRequest)
    }

    @MainActor
    private func loadHighResolution(
        file: CameraFile,
        awaitExisting: Bool = false,
        allowCameraRequest: Bool,
        interactivePriority: Bool = false
    ) async -> Bool {
        let id = file.id
        if isVideo(file) {
            fhdUnavailable.insert(id)
            return false
        }
        if highResolutionImages[id] != nil { return false }
        if highResolutionLoading.contains(id) {
            guard awaitExisting else { return false }
            // Android waits when a former neighbor becomes the current page.
            // The old task may be finishing or unwinding cancellation; do not
            // start a duplicate FHD request or clear its loading ownership.
            while highResolutionLoading.contains(id), highResolutionImages[id] == nil {
                do { try await Task.sleep(nanoseconds: 16_000_000) }
                catch { return false }
            }
            if highResolutionImages[id] != nil { return false }
        }
        guard allowCameraRequest, isSessionConnected, !Task.isCancelled else { return false }
        fhdUnavailable.remove(id)
        highResolutionLoading.insert(id)
        defer { highResolutionLoading.remove(id) }
        let decoded: CameraPhotoPreviewContent?
        do {
            if let review {
                if interactivePriority {
                    decoded = try await session.withInteractivePreviewPriority {
                        try await loadRemoteReviewPreview(review) { try await session.preview(handle: id) }
                    }
                } else {
                    decoded = try await loadRemoteReviewPreview(review) { try await session.preview(handle: id) }
                }
            } else {
                let data = try await session.preview(handle: id)
                decoded = try await loadCameraPhotoPreviewContent(data)
            }
        } catch is CancellationError {
            return false
        } catch {
            decoded = nil
        }
        guard let content = decoded,
              !Task.isCancelled else {
            if !Task.isCancelled { fhdUnavailable.insert(id) }
            return false
        }
        // A page change can trim this handle while its synchronous codec is
        // finishing. Recheck the live retention window before repopulating it.
        guard previewKeepIDs().contains(id) else { return false }
        fhdOrientations[id] = content.orientation
        fhdHistograms[id] = content.histogram
        highResolutionImages[id] = content.image
        fhdUnavailable.remove(id)
        return true
    }

    @MainActor
    private func finishRemoteImageLoad(file: CameraFile, data: Data?) async {
        let content: CameraPhotoPreviewContent?
        if let data { content = try? await loadCameraPhotoPreviewContent(data) }
        else { content = nil }
        finishRemoteImageLoad(file: file, content: content)
    }

    @MainActor
    private func finishRemoteImageLoad(file: CameraFile, content: CameraPhotoPreviewContent?) {
        guard !Task.isCancelled, previewKeepIDs().contains(file.id) else { return }
        if let content {
            fhdOrientations[file.id] = content.orientation
            fhdHistograms[file.id] = content.histogram
            highResolutionImages[file.id] = content.image
            fhdUnavailable.remove(file.id)
            ZTransferHaptics.shared.play(.contentReady)
        } else if highResolutionImages[file.id] == nil {
            fhdUnavailable.insert(file.id)
        }
    }

    @MainActor
    private func finishRemoteExifLoad(file: CameraFile, metadata: PhotoExif?, loadedExif: Bool) {
        if loadedExif {
            if let metadata { exifByFile[file.id] = metadata }
            exifFinished.insert(file.id)
        }
    }

    private var neighborPrefetchMode: Bool? {
        queueModel.snapshot.isTransferring ? nil : autoOrientationEnabled
    }

    @MainActor
    private func observeNeighborPrefetch(around page: Int) async {
        guard isSessionConnected, !Task.isCancelled else { return }
        let (updates, continuation) = AsyncStream<Bool?>.makeStream(bufferingPolicy: .bufferingNewest(1))
        pageWork.neighborUpdates = continuation
        continuation.yield(neighborPrefetchMode)
        defer { continuation.finish() }
        for await mode in updates {
            guard !Task.isCancelled, index == page else { return }
            guard let followOrientation = mode else { continue }
            for neighbor in neighboringPhotoPreviewIndices(entries: previewEntries, currentIndex: page) {
                guard !Task.isCancelled, index == page else { return }
                if queueModel.snapshot.isTransferring { break }
                guard previewEntries.indices.contains(neighbor) else { continue }
                if case .burst(let group) = previewEntries[neighbor] {
                    // Prepare the adjacent stack from the existing thumbnail
                    // cache, without issuing extra camera commands.
                    for member in group.files.prefix(3) {
                        guard !Task.isCancelled, index == page else { return }
                        if session.memoryThumbnailImage(file: member) == nil {
                            _ = try? await session.thumbnailImage(file: member, allowRemote: false)
                        }
                    }
                    continue
                }
                guard let file = previewEntries[neighbor].file else { continue }
                _ = await loadHighResolution(file: file, allowCameraRequest: true)
                guard followOrientation, followsPhotoOrientation(file), !Task.isCancelled, index == page,
                      !queueModel.snapshot.isTransferring else { continue }
                if !reviewOrientationSettled(embeddedOrientation: fhdOrientations[file.id],
                                             exifFinished: exifFinished.contains(file.id)) {
                    await loadPreviewOrientation(file)
                }
            }
        }
    }

    private func previewKeepIDs(around page: Int? = nil) -> Set<UInt32> {
        var keep = retainedPhotoPreviewIDs(entries: previewEntries, currentIndex: page ?? index)
        if let pendingFollowID { keep.insert(pendingFollowID) }
        return keep
    }

    @MainActor
    private func trimPreviewState() {
        let keep = previewKeepIDs()
        func pruned<Value>(_ values: [UInt32: Value]) -> [UInt32: Value]? {
            guard values.keys.contains(where: { !keep.contains($0) }) else { return nil }
            return values.filter { keep.contains($0.key) }
        }
        if let kept = pruned(highResolutionImages) { highResolutionImages = kept }
        if let kept = pruned(fhdOrientations) { fhdOrientations = kept }
        if let kept = pruned(fhdHistograms) { fhdHistograms = kept }
        if let kept = pruned(displayedImages) { displayedImages = kept }
        if !fhdUnavailable.isSubset(of: keep) { fhdUnavailable.formIntersection(keep) }
        if let kept = pruned(exifByFile) { exifByFile = kept }
        if !exifFinished.isSubset(of: keep) { exifFinished.formIntersection(keep) }
    }

    private func cropPreparationKey(_ file: CameraFile) -> String {
        "\(file.id)|\(cropRetry)|\(highResolutionImages[file.id] != nil)|\(fhdUnavailable.contains(file.id))|\(isSessionConnected)"
    }

    @MainActor
    private func prepareCrop(_ file: CameraFile) async {
        guard cropEditor.geometry == nil else { return }
        let prepared: PreparedPhotoCrop?
        if let cached = preparedCrop { prepared = cached }
        else { prepared = await cropPreparation.load({
            try Task.checkCancellation()
            guard let image = highResolutionImages[file.id] else {
                if !isSessionConnected { throw CropPreparationError.connection() }
                if fhdUnavailable.contains(file.id) { throw CropPreparationError.previewRead() }
                return nil // The existing page load will restart this task when FHD arrives.
            }
            let sessionOrientation = await session.cachedExif(file: file)?.orientation
            let orientation = try await cropPreparationOrientation(
                cached: exifByFile[file.id]?.orientation ?? sessionOrientation, connected: isSessionConnected) {
                    try await session.readPrefix(file: file, length: 128 * 1024, retryDeviceBusy: true)
                }
            try Task.checkCancellation()
            let embedded = fhdOrientations[file.id]
            let rotation = photoRotation(for: file)
            let operation = Task.detached(priority: .userInitiated) {
                try preparePhotoCrop(image: image, orientation: orientation,
                    embeddedOrientation: embedded, rotation: rotation)
            }
            return try await withTaskCancellationHandler {
                try await operation.value
            } onCancel: { operation.cancel() }
        }) }
        guard let prepared, !Task.isCancelled, cropPresented, currentPhoto?.id == file.id else { return }
        let previous = photoRotation(for: file)
        let corrected = prepared.preview.correctedRotation(from: previous)
        let rotationChanged = corrected != previous
        if rotationChanged {
            withAnimation(photoPreviewRotationAnimation) {
                if cropAutoRotation != nil { cropAutoRotation = corrected }
                else { rotationDegrees = corrected }
            }
            currentZoomed = false
        }
        // Android waits for the entry layout, and only adds 240ms when it
        // corrects orientation. A slow FHD read must not add another fixed wait.
        let remaining = rotationChanged ? 0.24 : max(0, cropEnteredAt + 0.22 - ProcessInfo.processInfo.systemUptime)
        if remaining > 0 { try? await Task.sleep(for: .seconds(remaining)) }
        await Task.yield()
        guard !Task.isCancelled, cropPresented, currentPhoto?.id == file.id,
              let viewport = currentCropViewport else { return }
        let placement = photoPreviewPlacement(imageSize: CGSize(width: prepared.preview.imageWidth,
            height: prepared.preview.imageHeight), viewportSize: viewport.size,
            rotationDegrees: corrected, infoBottom: viewport.infoBottom, cropTop: cropTop, cropProgress: 1)
        let frame = CGRect(x: placement.center.x - placement.size.width / 2,
            y: placement.center.y - placement.size.height / 2, width: placement.size.width, height: placement.size.height)
        try? cropEditor.begin(preview: prepared.preview,
            placement: CropImagePlacement(image: frame, viewport: viewport.size, rotation: corrected))
    }

    private func closeCrop() {
        guard cropPresented else { return }
        withAnimation(PhotoPreviewControlFade.animation) { cropPresented = false }
        cropRestoring = true
        cropCloseTask?.cancel()
        cropCloseTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(220))
            guard !Task.isCancelled else { return }
            cropPreparation.reset()
            cropEditor.reset()
            cropRestoring = false
            cropAutoRotation = nil
        }
    }

    private func confirmCrop(_ file: CameraFile) {
        guard let selection = cropEditor.selection, let prepared = preparedCrop,
              let geometry = cropEditor.geometry else { return }
        let taskID = UUID()
        onQueueFlightStarted([taskID])
        Task { @MainActor in
            let accepted = await cropPreparation.confirm(selection: selection) { selection in
                return await onCropConfirmed(canonicalPreviewFile(file), selection, taskID)
            }
            guard accepted, cropPresented, currentPhoto?.id == file.id else {
                onQueueFlightCancelled([taskID])
                return
            }
            let bounds = selection.bounds
            let source = prepared.image.cgImage
            let rect = CGRect(x: bounds.left * Double(source?.width ?? 0), y: bounds.top * Double(source?.height ?? 0),
                width: (bounds.right - bounds.left) * Double(source?.width ?? 0), height: (bounds.bottom - bounds.top) * Double(source?.height ?? 0))
            let image = source?.cropping(to: rect).map { UIImage(cgImage: $0) }
            startQueueFlight(for: file, acceptedCrop: (image, geometry.frame, taskID))
            closeCrop()
        }
    }

    private func isVideo(_ file: CameraFile) -> Bool {
        [".mov", ".mp4"].contains(file.fileExtension.lowercased())
    }

    private func isJPEG(_ file: CameraFile) -> Bool {
        [".jpg", ".jpeg"].contains(file.fileExtension.lowercased())
    }

    private func transferredOriginal(_ file: CameraFile) -> Bool {
        // FileListScreen passes the current destination index to the preview.
        // Task completion and an opening-time URL are not current file presence.
        transferredFileIDs.contains(canonicalPreviewFile(file).id)
    }

    private func canonicalPreviewFile(_ file: CameraFile) -> CameraFile {
        previewCanonicalRows[file.id] ?? file
    }

    private func collapseCurrentBurst() {
        guard !closing, effectsFile == nil, !burstTransitionBusy, !queueFlightActive,
              abs(queueDragOffset) < 0.5 else { return }
        guard let collectionIndex = photoPreviewCollectionIndex(previewEntries, memberIndex: index),
              case let .burst(group) = previewEntries[collectionIndex] else { return }
        burstTransitionBusy = true
        animatedBurstID = group.id
        ZTransferHaptics.shared.play(.navigation)
        burstTransitionTask?.cancel()
        burstTransitionTask = Task { @MainActor in
            burstStack.value = 1
            withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.12)) {
                burstPagerScale = 0.985
                burstPagerAlpha = 0
                burstPagerSlide = 0.22
            }
            try? await Task.sleep(nanoseconds: 120_000_000)
            guard !Task.isCancelled else { return }
            let transaction = Transaction(animation: nil)
            withTransaction(transaction) {
                previewEntries = collapsePhotoPreviewBurst(previewEntries, burstID: group.id)
                index = collectionIndex
                setPagerSelection(collectionIndex)
                pageOffsetFraction = 0
                expandedBurstIDs.remove(group.id)
                burstPagerSlide = -0.22
            }
            onBurstChanged(group.id, false)
            await Task.yield()
            withAnimation(.spring(response: 0.28, dampingFraction: 0.7)) {
                burstStack.value = 0
                burstPagerScale = 1
            }
            withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.15)) {
                burstPagerAlpha = 1
            }
            withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.165)) {
                burstPagerSlide = 0
            }
            try? await Task.sleep(nanoseconds: 260_000_000)
            guard !Task.isCancelled else { return }
            resetBurstTransition()
        }
    }

    private func expandBurst(_ group: BurstPhotoGroup) {
        guard !closing, effectsFile == nil, !burstTransitionBusy, !group.files.isEmpty else { return }
        guard let collectionIndex = previewEntries.firstIndex(where: { entry in
            if case .burst(let value) = entry { return value.id == group.id }
            return false
        }), index == collectionIndex else { return }
        burstTransitionBusy = true
        isExpandingBurst = true
        animatedBurstID = group.id
        ZTransferHaptics.shared.play(.navigation)
        burstTransitionTask?.cancel()
        burstTransitionTask = Task { @MainActor in
            var reportExpanded = false
            defer {
                let report = reportExpanded
                resetBurstTransition()
                // The grid rebuild is not visible under the preview. Doing it
                // after the slide keeps that layout off the animation frames.
                if report { onBurstChanged(group.id, true) }
            }
            burstStack.value = 0
            if !expandedBurstIDs.contains(group.id) {
                reportExpanded = true
                let transaction = Transaction(animation: nil)
                withTransaction(transaction) {
                    burstSlidePageCount = photoPreviewExpandSlidePageCount(collectionIndex: collectionIndex)
                    previewEntries = expandPhotoPreviewBurst(previewEntries, at: collectionIndex)
                    expandedBurstIDs.insert(group.id)
                }
                do { try await ZTransferNextDisplayFrame.wait(timeoutMilliseconds: 80) } catch { return }
            }
            // The artwork owns this interpolation. Keeping it out of the pager
            // state stops TabView from rebuilding and yanking the slide backward.
            withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.165)) {
                burstStack.value = 1
            }
            let next = collectionIndex + 1
            do {
                try await Task.sleep(for: .milliseconds(24))
                if reportExpanded {
                    var extraFrames = 0
                    while !pagerObservation.slideTargetIsStable(from: collectionIndex, to: next), extraFrames < 4 {
                        try await ZTransferNextDisplayFrame.wait(timeoutMilliseconds: 80)
                        extraFrames += 1
                    }
                }
                try await pagerObservation.animatePage(from: collectionIndex, to: next, milliseconds: 205)
            } catch { return }
            withTransaction(Transaction(animation: nil)) {
                index = next
                setPagerSelection(next)
                pageOffsetFraction = 0
            }
            if burstSlidePageCount != nil {
                do { try await ZTransferNextDisplayFrame.wait(timeoutMilliseconds: 80) } catch { return }
            }
        }
    }

    private func resetBurstTransition() {
        let transaction = Transaction(animation: nil)
        withTransaction(transaction) {
            burstStack.value = 0
            burstPagerScale = 1
            burstPagerAlpha = 1
            burstPagerSlide = 0
            burstSlidePageCount = nil
            animatedBurstID = nil
            isExpandingBurst = false
            burstTransitionBusy = false
            burstTransitionTask = nil
        }
    }

    /// Android's current-item effect and disposal both settle the old flight.
    private func cancelQueueFlight() {
        guard queueFlightTask != nil || queueFlightActive || !queueFlightTaskIDs.isEmpty else {
            if queueDragOffset != 0 { queueDragOffset = 0 }
            return
        }
        queueFlightTask?.cancel()
        queueFlightTask = nil
        let cancelledTaskIDs = queueFlightTaskIDs
        queueFlightTaskIDs = []
        queueFlightCount = 0
        queueFlightActive = false
        queueDragOffset = 0
        queueFlightStartedAt = nil
        queueFlightImage = nil
        queueFlightImages = []
        queueFlightCropFrame = nil; queueFlightSourceFrame = nil
        // Match Android's finally cleanup before notifying the parent.
        // A retained preview must be able to admit another flight on return.
        if !cancelledTaskIDs.isEmpty { onQueueFlightCancelled(cancelledTaskIDs) }
    }

    private func startQueueFlight(for file: CameraFile, burstFiles: [CameraFile]? = nil, acceptedCrop: (UIImage?, CGRect, UUID)? = nil) {
        guard review == nil, !deletingPhoto, !closing, !burstTransitionBusy, !queueFlightActive else {
            if let cropTaskID = acceptedCrop?.2 { onQueueFlightCancelled([cropTaskID]) }
            return
        }
        let flightTaskIDs: [UUID]
        if let cropTaskID = acceptedCrop?.2 {
            flightTaskIDs = [cropTaskID]
        } else {
            flightTaskIDs = burstFiles?.map { _ in UUID() } ?? [UUID()]
            // Android admits the real task before acquiring a visual hold.
            // A rejected enqueue must not publish transient queue state.
            let admitted = burstFiles.map { onEnqueueBurst($0.map(canonicalPreviewFile), flightTaskIDs) }
                ?? onEnqueue(canonicalPreviewFile(file), flightTaskIDs[0])
            guard admitted else { return }
            onQueueFlightStarted(flightTaskIDs)
        }
        let flightCount = flightTaskIDs.count
        ZTransferHaptics.shared.play(.enqueue)
        queueFlightCount = flightCount
        queueFlightTaskIDs = flightTaskIDs
        queueFlightActive = true
        queueFlightStartedAt = Date().addingTimeInterval(0.032)
        let flightFiles = burstFiles?.prefix(3).map { $0 } ?? [file]
        queueFlightImages = flightFiles.map { displayedImages[$0.id] ?? session.memoryThumbnailImage(file: $0) }
        queueFlightImage = acceptedCrop?.0 ?? displayedImages[file.id] ?? highResolutionImages[file.id]
            ?? queueFlightImages.compactMap { $0 }.first
        queueFlightCropFrame = acceptedCrop?.1
        queueFlightRotation = acceptedCrop == nil && displayedImages[file.id] != nil
            ? (currentPreviewPlacement?.rotation ?? photoRotation(for: file)) : photoRotation(for: file)
        queueFlightSourceFrame = nil
        if acceptedCrop == nil, burstFiles == nil, let viewport = currentCropViewport {
            let placement = photoPreviewPlacement(imageSize: queueFlightImage?.size, viewportSize: viewport.size,
                rotationDegrees: queueFlightRotation, infoBottom: viewport.infoBottom)
            let size = CGSize(width: placement.size.width * viewport.scale, height: placement.size.height * viewport.scale)
            queueFlightSourceFrame = CGRect(x: placement.center.x + viewport.offset.width - size.width / 2,
                y: placement.center.y + viewport.offset.height - size.height / 2, width: size.width, height: size.height)
        }
        let riseDuration: UInt64 = queueDragOffset < -1 ? 105_000_000 : 155_000_000
        withAnimation(.timingCurve(
            0.4, 0.0, 0.2, 1.0,
            duration: Double(riseDuration) / 1_000_000_000
        )) {
            if acceptedCrop == nil { queueDragOffset = -132 }
        }
        queueFlightTask?.cancel()
        queueFlightTask = Task { @MainActor in
            // Cancellation can precede the first actor turn, before any sleep.
            guard !Task.isCancelled, queueFlightActive else { return }
            // The immutable start time already includes Android's 32 ms
            // preroll. Wait for the complete rise before issuing the return.
            try? await Task.sleep(nanoseconds: riseDuration)
            guard !Task.isCancelled, queueFlightActive else { return }
            withAnimation(.interpolatingSpring(mass: 1, stiffness: 1500, damping: 2 * 0.78 * sqrt(1500))) {
                queueDragOffset = 0
            }
            try? await Task.sleep(nanoseconds: 592_000_000 - riseDuration)
            guard !Task.isCancelled else { return }
            queueDragOffset = 0
            queueFlightActive = false
            queueFlightCount = 0
            queueFlightTaskIDs = []
            queueFlightStartedAt = nil; queueFlightImage = nil; queueFlightImages = []
            queueFlightCropFrame = nil; queueFlightSourceFrame = nil
            queueFlightTask = nil
            onQueueFlightFinished(flightTaskIDs)
        }
    }
}

private struct PhotoPreviewLiveTransferBadge: View {
    let task: TransferQueueItem
    @ObservedObject var progressModel: TransferQueueProgressViewModel

    var body: some View {
        let progress = progressModel.activeProgress
        TransferStatusBadge(
            status: task.status,
            progress: progress.flatMap { $0.taskID == task.id ? $0.fraction : nil } ?? task.progress,
            taskID: task.id
        )
    }
}

/// Collections have no source; video covers must not be analysed as photos.
/// This affects eligibility only and never changes the saved user preference.
func photoPreviewHistogramCanAnalyze(enabled: Bool, fileExtension: String?) -> Bool {
    guard enabled, let fileExtension else { return false }
    return ![".mov", ".mp4"].contains(fileExtension.lowercased())
}

func photoPreviewHistogramOverlayVisible(
    enabled: Bool,
    currentPhotoID: UInt32?,
    histogramFileID: UInt32?,
    binCount: Int
) -> Bool {
    enabled && currentPhotoID != nil && currentPhotoID == histogramFileID && binCount > 0
}

struct PhotoPreviewHistogram: Equatable, Sendable {
    var luma: [CGFloat] = []
    var rgb: [[CGFloat]] = []
}

func previewLuminanceHistogram(_ image: UIImage) -> [CGFloat] {
    calculatePhotoPreviewHistogram(image).luma
}

/// Match Android's regular grid sampling; resizing would average tiny highlights.
func calculatePhotoPreviewHistogram(_ image: UIImage, sampleLimit: Int = 24_000) -> PhotoPreviewHistogram {
    guard let cg = image.cgImage else { return PhotoPreviewHistogram() }
    let width = cg.width, height = cg.height
    let step = max(1, Int(ceil(sqrt(Double(width) * Double(height) / Double(max(1, sampleLimit))))))
    var pixels = [UInt8](repeating: 0, count: width * height * 4)
    guard let context = CGContext(data: &pixels, width: width, height: height,
        bitsPerComponent: 8, bytesPerRow: width * 4,
        space: CGColorSpace(name: CGColorSpace.sRGB)!,
        bitmapInfo: CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.premultipliedLast.rawValue)
    else { return PhotoPreviewHistogram() }
    context.draw(cg, in: CGRect(x: 0, y: 0, width: width, height: height))
    var bins = [Int](repeating: 0, count: 256)
    var channels = [[Int]](repeating: [Int](repeating: 0, count: 256), count: 3)
    for y in stride(from: 0, to: height, by: step) {
        for x in stride(from: 0, to: width, by: step) {
            let offset = (y * width + x) * 4
            let r = Int(pixels[offset]), g = Int(pixels[offset + 1]), b = Int(pixels[offset + 2])
            bins[(54 * r + 183 * g + 19 * b) >> 8] += 1
            channels[0][r] += 1; channels[1][g] += 1; channels[2][b] += 1
        }
    }
    let peak = CGFloat(max(1, bins.max() ?? 1))
    let rgbPeak = CGFloat(max(1, channels.flatMap { $0 }.max() ?? 1))
    return PhotoPreviewHistogram(luma: bins.map { CGFloat($0) / peak },
                                rgb: channels.map { $0.map { CGFloat($0) / rgbPeak } })
}

/// Analysis results invalidate only this overlay, never the pager, EXIF,
/// cropping or transfer controls. The previous opacity/transition stays local.
struct PhotoPreviewHistogramLayer: View {
    @ObservedObject var model: PhotoPreviewHistogramModel
    let mode: RemoteHistogramMode
    let currentPhoto: CameraFile?
    let cropPresented: Bool
    let alpha: CGFloat
    let feedback: PhotoPreviewPageFeedback
    var review = false
    var landscapeReview = false
    #if DEBUG
    var didRender: ((Bool) -> Void)? = nil
    #endif
    var body: some View {
        let visible = photoPreviewHistogramOverlayVisible(
            enabled: photoPreviewHistogramCanAnalyze(enabled: mode != .off, fileExtension: currentPhoto?.fileExtension),
            currentPhotoID: currentPhoto?.id, histogramFileID: model.fileID, binCount: model.bars.count)
        #if DEBUG
        let _ = didRender?(visible)
        #endif
        if !model.bars.isEmpty {
            PreviewHistogramOverlay(values: model.bars, rgb: model.result.rgb, mode: mode)
                .padding(.leading, landscapeReview ? 12 : 20)
                .padding(.bottom, landscapeReview ? 8 : review ? 72 : 80)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
                .modifier(PhotoPreviewInformationFade(feedback: feedback, base: visible && !cropPresented ? alpha : 0))
                .animation(PhotoPreviewControlFade.animation, value: visible)
                .transition(.opacity)
                .allowsHitTesting(false)
        }
    }
}

/// Android's shared 118x62 histogram: 256-bin filled luminance curve, bright
/// outline and a faint baseline. This is intentionally not a bar chart.
struct PreviewHistogramOverlay: View {
    let values: [CGFloat]
    let rgb: [[CGFloat]]?
    let mode: RemoteHistogramMode

    var body: some View {
        AndroidBooleanCrossfade(selected: mode == .rgb, durationMilliseconds: PhotoPreviewControlFade.durationMilliseconds) { showRGB in
            if showRGB { PreviewRGBHistogram(values: values, rgb: rgb) }
            else { PreviewLuminanceHistogram(values: values) }
        }
        .frame(width: 118, height: 62)
        .allowsHitTesting(false)
    }
}

/// RemoteMonitorScopes.ScopeCard/MonitorHistogramOverlay: centres of bins,
/// additive filled channels, separate contour (never stroke the closing edges).
private struct PreviewRGBHistogram: View {
    let values: [CGFloat]
    let rgb: [[CGFloat]]?

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                Text("RGB").font(.system(size: 8, design: .monospaced)).foregroundStyle(.white.opacity(0.85))
                Spacer(minLength: 0)
                Text("0–255").font(.system(size: 7, design: .monospaced)).foregroundStyle(.white.opacity(0.4))
            }
            .frame(height: 10)
            Canvas { surface, size in
                // Grid and channels share one offscreen layer; Plus adds to
                // the grid as well, while the translucent card stays outside.
                surface.drawLayer { context in
                let height = max(1, size.height - 2)
                for index in 0..<5 {
                    let x = size.width * CGFloat(index) / 4
                    var line = Path(); line.move(to: CGPoint(x: x, y: 0))
                    line.addLine(to: CGPoint(x: x, y: height))
                    context.stroke(line, with: .color(.white.opacity(0.07)), lineWidth: 0.5)
                }
                do {
                    var channelsContext = context
                    channelsContext.blendMode = .plusLighter
                    let channels = rgb?.count == 3 ? rgb! : [values]
                    let colors = [Color(red: 1, green: 48/255, blue: 48/255),
                                  Color(red: 48/255, green: 239/255, blue: 48/255),
                                  Color(red: 64/255, green: 64/255, blue: 1)]
                    for (channel, bins) in channels.enumerated() where !bins.isEmpty {
                        var contour = Path()
                        for (index, value) in bins.enumerated() {
                            let y = height * (1 - min(1, max(0, value)))
                            if index == 0 { contour.move(to: CGPoint(x: 0, y: y)) }
                            contour.addLine(to: CGPoint(x: size.width * (CGFloat(index) + 0.5) / CGFloat(bins.count), y: y))
                        }
                        contour.addLine(to: CGPoint(x: size.width, y: height * (1 - min(1, max(0, bins.last ?? 0)))))
                        var fill = contour
                        fill.addLine(to: CGPoint(x: size.width, y: height))
                        fill.addLine(to: CGPoint(x: 0, y: height)); fill.closeSubpath()
                        let color = channels.count == 3 ? colors[channel] : Color(red: 228/255, green: 235/255, blue: 231/255)
                        channelsContext.fill(fill, with: .color(color.opacity(0.34)))
                        channelsContext.stroke(contour, with: .color(color.opacity(0.62)), lineWidth: 0.65)
                    }
                }
                var baseline = Path(); baseline.move(to: CGPoint(x: 0, y: height))
                baseline.addLine(to: CGPoint(x: size.width, y: height))
                context.stroke(baseline, with: .color(.white.opacity(0.22)), lineWidth: 0.5)
                }
            }
        }
        .padding(.horizontal, 5).padding(.vertical, 3)
        .background(.black.opacity(0.22), in: RoundedRectangle(cornerRadius: 7))
        .overlay(RoundedRectangle(cornerRadius: 7).strokeBorder(.white.opacity(0.12), lineWidth: 0.5))
    }
}

private struct PreviewLuminanceHistogram: View {
    let values: [CGFloat]

    var body: some View {
        Canvas { context, size in
            guard values.count > 1 else { return }
            let left: CGFloat = 7
            let top: CGFloat = 6
            let width = max(0, size.width - left * 2)
            let height = max(0, size.height - top * 2)
            let bottom = top + height
            var curve = Path()
            curve.move(to: CGPoint(x: left, y: bottom))
            for (index, value) in values.enumerated() {
                curve.addLine(to: CGPoint(
                    x: left + width * CGFloat(index) / CGFloat(values.count - 1),
                    y: top + height * (1 - min(1, max(0, value)))
                ))
            }
            curve.addLine(to: CGPoint(x: left + width, y: bottom))
            curve.closeSubpath()
            context.fill(curve, with: .color(.white.opacity(0.28)))
            context.stroke(
                curve,
                with: .color(.white.opacity(0.90)),
                style: StrokeStyle(lineWidth: 1.05, lineCap: .round)
            )
            var baseline = Path()
            baseline.move(to: CGPoint(x: left, y: bottom))
            baseline.addLine(to: CGPoint(x: left + width, y: bottom))
            context.stroke(baseline, with: .color(.white.opacity(0.22)), lineWidth: 0.75)
        }
        .frame(width: 118, height: 62)
        .background(Color.black.opacity(0.48), in: RoundedRectangle(cornerRadius: 8))
    }
}

private struct PhotoPreviewQueueFlightView: View {
    let startedAt: Date?
    let image: UIImage?
    let images: [UIImage?]
    let from: CGPoint
    let target: CGPoint
    let size: CGSize
    let stackCount: Int
    let rotation: Double
    let isCrop: Bool

    var body: some View {
        let count = stackCount > 1 ? min(stackCount, 3) : 1
        let specs = (0..<count).map { layer in
            QueueFlightLayerSpec(image: count > 1 ? (images.indices.contains(layer) ? images[layer] : nil) : image,
                size: size, corner: count > 1 ? 12 : 0, borderAlpha: count > 1 ? 0.32 : 0,
                background: count > 1 ? UIColor.white.withAlphaComponent(0.14) : .clear,
                aspectFill: count > 1)
        }
        if let startedAt {
            QueueFlightLayers(startedAt: startedAt, duration: 0.56, specs: specs) { elapsed in
                let p = queueFlightEasedProgress(CGFloat(min(max(elapsed / 0.56, 0), 1)))
                let center = queueFlightPoint(progress: p, start: from, end: target)
                let initial: CGFloat = isCrop ? 1 : 0.82
                let scale = initial + (18 / max(max(size.width, size.height), 1) - initial) * p
                let angle: CGFloat = CGFloat(rotation) + (isCrop ? 0 : 2.2 * sin(.pi * p))
                let alpha = min(p / 0.12, 1) * (p > 0.94 ? (1 - p) / 0.06 : 1) * (isCrop ? 1 : count > 1 ? 0.86 : 0.82)
                return (0..<count).map { layer in
                    let dx: CGFloat = count > 1 ? CGFloat(layer - 1) * 12 : 0
                    let dy: CGFloat = count > 1 ? CGFloat(1 - layer) * 5 : 0
                    let rad = angle * .pi / 180
                    return QueueFlightLayerFrame(center: CGPoint(x: center.x + (dx * cos(rad) - dy * sin(rad)) * scale,
                        y: center.y + (dx * sin(rad) + dy * cos(rad)) * scale), scale: scale,
                        rotation: angle + (count > 1 ? CGFloat(layer - 1) * 9 : 0), alpha: alpha)
                }
            }
        }
    }
}

struct PhotoPreviewToolSelection: Equatable {
    let file: CameraFile
    let canCollapse: Bool
}

struct PhotoPreviewToolLayout {
    let size: CGFloat
    let gap: CGFloat
    init(width: CGFloat, effects: Bool, collapse: Bool, isReview: Bool = false) {
        let count = CGFloat(isReview ? 4 : 3 + (effects ? 1 : 0) + (collapse ? 1 : 0))
        gap = min(12, max(4, (width - 44 * count) / (count - 1)))
        size = min(44, max(0, (width - gap * (count - 1)) / count))
    }
}

/// Single source of truth for preview control visibility fades (photo bottom
/// tools, manual rotation/queue controls, burst actions, crop editor, EXIF and
/// histogram crossfade).
enum PhotoPreviewControlFade {
    static let durationMilliseconds: Int64 = 180
    static let duration: TimeInterval = Double(durationMilliseconds) / 1000
    static let animation: Animation = .timingCurve(0.4, 0, 0.2, 1, duration: duration)
}

/// PhotoPreview.PreviewPhotoActionVisibility: retain the button AND its trailing
/// gap through fade-out. A Boolean crossfade with an empty false branch gives
/// the same fixed-size slot without scale/expand transitions or parent ticks.
struct PreviewActionVisibility<Content: View>: View {
    let visible: Bool
    var immediateExit = false
    var alignment: Alignment = .center
    @ViewBuilder let content: () -> Content
    var body: some View {
        if !visible && immediateExit { EmptyView() }
        else {
            AndroidBooleanCrossfade(
                selected: visible,
                durationMilliseconds: PhotoPreviewControlFade.durationMilliseconds,
                alignment: alignment,
                blocksOutgoingTouches: false
            ) { showing in
                if showing { content().compositingGroup() }
            }
        }
    }
}

/// Retains the last active value across a single shared `PreviewActionVisibility`
/// clock so a group of preview controls fades in and out in lockstep on page
/// transitions without splitting clocks or duplicating fade constants.
struct PhotoPreviewRetainedVisibility<Value: Equatable, Content: View>: View {
    let value: Value?
    var immediateExit = false
    var alignment: Alignment = .center
    @ViewBuilder let content: (_ resolved: Value, _ isCurrent: Bool) -> Content
    @State private var retained: Value?

    init(value: Value?, immediateExit: Bool = false, alignment: Alignment = .center,
         @ViewBuilder content: @escaping (_ resolved: Value, _ isCurrent: Bool) -> Content) {
        self.value = value
        self.immediateExit = immediateExit
        self.alignment = alignment
        self.content = content
        _retained = State(initialValue: value)
    }

    var body: some View {
        let active = value != nil
        let resolved = value ?? (immediateExit ? nil : retained)
        PreviewActionVisibility(visible: active, immediateExit: immediateExit, alignment: alignment) {
            if let resolved {
                content(resolved, active)
            }
        }
        .onAppear { if let value { retained = value } }
        .onChange(of: value) { if let value = $0 { retained = value } }
    }
}

/// Shared safe-area-relative bottom spacing for portrait photo controls.
let photoPreviewControlsBottomPadding: CGFloat = 32

/// Unified owner for all photo bottom-trailing controls (tool row, manual
/// rotation, and queue/crop confirmation). One `PhotoPreviewRetainedVisibility`
/// drives the entire cluster so paging between a regular photo and a burst
/// collection fades every bottom photo button with identical timing and curve.
struct PhotoPreviewBottomControls: View {
    let selection: PhotoPreviewToolSelection?
    let availableToolSpace: CGFloat
    var burstTransitionInProgress = false
    let isReview: Bool
    var landscapeReview = false
    var compactLandscape = false
    var followLatest = false
    var followPhotoOrientation = false
    let effectsAvailable: Bool
    let effectsEnabled: Bool
    let histogramMode: RemoteHistogramMode
    let pager: PhotoPreviewPagerObservation
    var pagingSettled: () -> Bool = { true }
    let inputsEnabled: Bool
    var inputLocked = false
    let editEnabled: Bool
    let collapseEnabled: Bool
    let rotationEnabled: Bool
    let cropEditor: PhotoCropEditingState
    let cropPresented: Bool
    let cropConfirming: Bool
    let queueEnabled: Bool
    let onCollapse: () -> Void
    let onEffects: (CameraFile) -> Void
    let onCrop: (CameraFile) -> Void
    let onHistogram: () -> Void
    let onRotate: (CameraFile) -> Void
    var onFollow: () -> Void = {}
    var onOrientation: () -> Void = {}
    let onQueueAction: (CameraFile) -> Void

    private func isVideo(_ file: CameraFile) -> Bool {
        [".mov", ".mp4"].contains(file.fileExtension.lowercased())
    }

    var body: some View {
        let trailingInset: CGFloat = landscapeReview ? 12 : 20
        let bottomInset: CGFloat = landscapeReview ? 8 : (compactLandscape ? 14 : photoPreviewControlsBottomPadding)
        PhotoPreviewRetainedVisibility(
            value: selection,
            immediateExit: burstTransitionInProgress,
            alignment: .bottomTrailing
        ) { item, isCurrent in
            let file = item.file
            let showsRotation = !isVideo(file)
            HStack(alignment: .bottom, spacing: 12) {
                PhotoPreviewTools(
                    selection: item,
                    activeSelectionID: selection?.file.id,
                    availableSpace: availableToolSpace,
                    managesSelectionVisibility: false,
                    burstTransitionInProgress: burstTransitionInProgress,
                    isReview: isReview,
                    landscapeReview: landscapeReview,
                    followLatest: followLatest,
                    followPhotoOrientation: followPhotoOrientation,
                    effectsAvailable: effectsAvailable,
                    effectsEnabled: effectsEnabled,
                    histogramMode: histogramMode,
                    pager: pager,
                    pagingSettled: pagingSettled,
                    inputsEnabled: inputsEnabled,
                    inputLocked: inputLocked,
                    editEnabled: editEnabled,
                    collapseEnabled: collapseEnabled,
                    rotationEnabled: rotationEnabled,
                    onCollapse: onCollapse,
                    onEffects: onEffects,
                    onCrop: onCrop,
                    onHistogram: onHistogram,
                    onRotate: { onRotate(file) },
                    onFollow: onFollow,
                    onOrientation: onOrientation
                )
                .compositingGroup()
                .opacity(cropPresented ? 0 : 1)
                .allowsHitTesting(!cropPresented)
                .accessibilityHidden(cropPresented)
                .animation(PhotoPreviewControlFade.animation, value: cropPresented)

                if !isReview {
                    VStack(alignment: .trailing, spacing: 0) {
                        PreviewActionVisibility(visible: showsRotation) {
                            PreviewCircleButton(icon: .rotateLeft, accessibilityKey: "cd_rotate_photo") {
                                if isCurrent && showsRotation && pagingSettled() && !inputLocked {
                                    onRotate(file)
                                }
                            }
                            .accessibilityIdentifier("preview-manual-rotation")
                            .disabled(!inputsEnabled || burstTransitionInProgress)
                            .padding(.bottom, 12)
                        }
                        .compositingGroup()
                        .opacity(cropPresented ? 0 : 1)
                        .allowsHitTesting(!cropPresented)
                        .accessibilityHidden(cropPresented)
                        .animation(PhotoPreviewControlFade.animation, value: cropPresented)

                        PhotoPreviewQueueAction(
                            editor: cropEditor,
                            editing: cropPresented,
                            confirming: cropConfirming,
                            enabled: queueEnabled
                        ) {
                            if isCurrent { onQueueAction(file) }
                        }
                        .accessibilityIdentifier("preview-queue-action")
                    }
                }
            }
        }
        .padding(.trailing, trailingInset)
        .padding(.bottom, bottomInset)
        .allowsHitTesting(!inputLocked)
    }
}

/// Shared fade owner for burst-collection bottom actions (`+` transfer group
/// and `>` expand), using the same `PhotoPreviewRetainedVisibility` and
/// `PhotoPreviewControlFade` timing as photo bottom controls.
struct PhotoPreviewBurstActions: View {
    let group: BurstPhotoGroup?
    var burstTransitionInProgress = false
    let canTransfer: Bool
    var bottomPadding: CGFloat = 112
    let onTransfer: (BurstPhotoGroup) -> Void
    let onExpand: (BurstPhotoGroup) -> Void

    var body: some View {
        PhotoPreviewRetainedVisibility(value: group, immediateExit: burstTransitionInProgress) { resolved, isCurrent in
            HStack(spacing: 22) {
                PreviewCircleButton(icon: .add, accessibilityKey: "cd_transfer_group", size: 48) {
                    if isCurrent && canTransfer { onTransfer(resolved) }
                }
                .accessibilityIdentifier("preview-burst-transfer")
                PreviewCircleButton(icon: .expand, accessibilityKey: "cd_expand", size: 48) {
                    if isCurrent { onExpand(resolved) }
                }
                .accessibilityIdentifier("preview-burst-expand")
            }
        }
        .padding(.bottom, bottomPadding)
    }
}

struct PhotoPreviewTools: View {
    let selection: PhotoPreviewToolSelection?
    var activeSelectionID: UInt32? = nil
    var availableSpace: CGFloat? = nil
    var managesSelectionVisibility = true
    var burstTransitionInProgress = false
    let isReview: Bool
    var landscapeReview = false
    var compactLandscape = false
    var followLatest = false
    var followPhotoOrientation = false
    let effectsAvailable: Bool
    let effectsEnabled: Bool
    let histogramMode: RemoteHistogramMode
    let pager: PhotoPreviewPagerObservation
    var pagingSettled: () -> Bool = { true }
    let inputsEnabled: Bool
    var inputLocked = false
    let editEnabled: Bool
    let collapseEnabled: Bool
    let rotationEnabled: Bool
    let onCollapse: () -> Void
    let onEffects: (CameraFile) -> Void
    let onCrop: (CameraFile) -> Void
    let onHistogram: () -> Void
    let onRotate: () -> Void
    var onFollow: () -> Void = {}
    var onOrientation: () -> Void = {}

    private var currentSelectionID: UInt32? {
        managesSelectionVisibility ? selection?.file.id : activeSelectionID
    }

    private func accepts(_ file: CameraFile) -> Bool {
        !inputLocked && inputsEnabled && currentSelectionID == file.id && pagingSettled()
    }

    @ViewBuilder
    private func toolRow(for item: PhotoPreviewToolSelection, availableSpace: CGFloat) -> some View {
        let file = item.file
        let metrics = PhotoPreviewToolLayout(width: availableSpace,
            effects: effectsAvailable && effectsEnabled, collapse: item.canCollapse, isReview: isReview)
        let effects = effectsAvailable && showPreviewPhotoEffects(enabled: effectsEnabled,
                                                                   isReview: isReview, file: file)
        let crop = !isReview && [".jpg", ".jpeg"].contains(file.fileExtension.lowercased())
        let image = ![".mov", ".mp4"].contains(file.fileExtension.lowercased())
        HStack(spacing: 0) {
            if item.canCollapse {
                PreviewCircleButton(icon: .collapse, accessibilityKey: "cd_collapse", size: metrics.size) {
                    if accepts(file) && collapseEnabled { onCollapse() }
                }
                .padding(.trailing, metrics.gap)
            }
            PreviewActionVisibility(visible: effects) {
                Button { if effects && accepts(file) && editEnabled { onEffects(file) } } label: {
                    QueueBadgeIcon(state: .generating).fill(ZTransferColors.accentOrange)
                        .frame(width: 20, height: 20).frame(width: metrics.size, height: metrics.size)
                }
                .accessibilityLabel(AppLocalized.resource("photo_effects_open_editor"))
                .anchorPreference(key: PreviewEffectsButtonAnchorKey.self, value: .bounds) { $0 }
                .buttonStyle(ZTransferGlassButtonStyle(cornerRadius: metrics.size / 2, showOutline: false))
                .padding(.trailing, metrics.gap)
            }
            PreviewActionVisibility(visible: crop) {
                PreviewCircleButton(icon: .crop, accessibilityKey: "crop_title", size: metrics.size) {
                    if crop && accepts(file) && editEnabled { onCrop(file) }
                }
                .padding(.trailing, metrics.gap)
            }
            PreviewActionVisibility(visible: image) {
                let imageTools = Group {
                    if isReview {
                        Button(action: { if !inputLocked { onFollow() } }) {
                            Text(verbatim: "NEW")
                                .zTransferTypography(.labelSmall, weight: .bold)
                                .foregroundStyle(followLatest ? ZTransferColors.accentYellow : ZTransferColors.accentBlue)
                                .lineLimit(1)
                                .frame(width: metrics.size, height: metrics.size)
                        }
                        .buttonStyle(ZTransferGlassButtonStyle(cornerRadius: metrics.size / 2,
                            active: followLatest, activeColor: ZTransferColors.accentYellow,
                            activeOutline: true, showOutline: false))
                        .accessibilityLabel(AppLocalized.resource("remote_review_follow"))
                        .accessibilityValue(followLatest ? "1" : "0")
                    }
                    PreviewCircleButton(icon: .histogram, accessibilityKey: "cd_preview_histogram",
                        active: histogramMode != .off, histogramRGB: histogramMode == .rgb, size: metrics.size,
                        tint: histogramMode == .off ? ZTransferColors.accentBlue : ZTransferColors.accentYellow,
                        activeColor: ZTransferColors.accentYellow, activeOutline: true) {
                        if image && accepts(file) { onHistogram() }
                    }
                    Group {
                        Button(action: { if !inputLocked && (isReview || accepts(file)) { onOrientation() } }) {
                            ReviewPhotoOrientationMark()
                                .foregroundStyle(followPhotoOrientation ? ZTransferColors.accentYellow : ZTransferColors.accentBlue)
                                .frame(width: metrics.size * 0.64, height: metrics.size * 0.64)
                                .frame(width: metrics.size, height: metrics.size)
                        }
                        .buttonStyle(ZTransferGlassButtonStyle(cornerRadius: metrics.size / 2,
                            active: followPhotoOrientation, activeColor: ZTransferColors.accentYellow,
                            activeOutline: true, showOutline: false))
                        .accessibilityLabel(AppLocalized.resource("remote_review_match_orientation"))
                        .accessibilityIdentifier("preview-auto-orientation")
                        .accessibilityValue(followPhotoOrientation ? "1" : "0")
                    }
                    if isReview {
                        PreviewReviewRotation(pager: pager, size: metrics.size,
                            enabled: inputsEnabled && currentSelectionID == file.id && rotationEnabled,
                            inputLocked: inputLocked) {
                            if image && accepts(file) && rotationEnabled { onRotate() }
                        }
                    }
                }
                if isReview && landscapeReview {
                    VStack(spacing: metrics.gap) { imageTools }
                } else {
                    HStack(spacing: metrics.gap) { imageTools }
                }
            }
        }
    }

    var body: some View {
        if !managesSelectionVisibility, let availableSpace, let item = selection {
            toolRow(for: item, availableSpace: availableSpace)
        } else {
            GeometryReader { geometry in
                let resolvedSpace = availableSpace ?? (isReview && landscapeReview ? geometry.size.height : geometry.size.width)
                PhotoPreviewRetainedVisibility(
                    value: selection,
                    immediateExit: burstTransitionInProgress,
                    alignment: .bottomTrailing
                ) { item, _ in
                    toolRow(for: item, availableSpace: resolvedSpace)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
            }
        }
    }
}

private struct PreviewReviewRotation: View {
    @ObservedObject var pager: PhotoPreviewPagerObservation
    let size: CGFloat
    let enabled: Bool
    let inputLocked: Bool
    let action: () -> Void

    var body: some View {
        PreviewCircleButton(icon: .rotateLeft, accessibilityKey: "cd_rotate_photo", size: size, action: action)
            .disabled(!enabled || (!inputLocked && !pager.isSettled))
    }
}

enum PreviewControlIcon: Equatable {
    case collapse, expand, histogram, rotateLeft, crop, add, check, close
}

struct PreviewCircleButton: View {
    let icon: PreviewControlIcon
    let accessibilityKey: String
    var active = false
    var histogramRGB = false
    var size: CGFloat = 44
    var tint: Color = ZTransferColors.accentBlue
    var activeColor: Color = ZTransferColors.accentBlue
    var activeOutline = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            PreviewControlMark(icon: icon, tint: tint, histogramRGB: histogramRGB)
                .frame(width: markSize, height: markSize)
                .foregroundStyle(tint)
                .frame(width: size, height: size)
        }
        // Android BurstCollectionNavigationButton,
        // PreviewHistogramButton and TransferQueueButton all use GlassButton.
        .buttonStyle(ZTransferGlassButtonStyle(
            cornerRadius: size / 2,
            active: active,
            activeColor: activeColor,
            activeOutline: activeOutline, showOutline: false
        ))
        .accessibilityLabel(AppLocalized.resource(accessibilityKey))
    }

    private var markSize: CGFloat {
        switch icon {
        case .collapse, .expand: return 25
        case .histogram, .crop: return 20
        case .rotateLeft, .add, .check, .close: return size * 0.5
        }
    }
}

/// Code-drawn copies of the Android Material/control marks. SF Symbols use a
/// different taper, optical width and bar count, which is obvious when the
/// four controls are stacked together.
struct PreviewControlMark: View {
    let icon: PreviewControlIcon
    var tint: Color = ZTransferColors.accentBlue
    var histogramRGB = false

    var body: some View {
        Canvas { context, size in
            let tint = GraphicsContext.Shading.color(tint)
            switch icon {
            case .histogram:
                let lineWidth: CGFloat = 1.5
                let barWidth = (size.width - 7) / 5
                let gap: CGFloat = 1.5
                let baseY = size.height - 2
                let heights: [CGFloat] = [0.38, 0.62, 0.85, 0.55, 0.28]
                for index in 0..<5 {
                    let x = 2.5 + CGFloat(index) * (barWidth + gap)
                    var bar = Path()
                    bar.move(to: CGPoint(x: x, y: baseY))
                    bar.addLine(to: CGPoint(x: x, y: baseY - baseY * heights[index]))
                    context.stroke(
                        bar,
                        with: histogramRGB ? .color(RemoteToolMark.rgb[min(index * 3 / 5, 2)]) : tint,
                        style: StrokeStyle(lineWidth: lineWidth, lineCap: .round)
                    )
                }

            case .add:
                let scale = min(size.width, size.height) / 24
                var plus = Path()
                plus.addRect(CGRect(x: 5 * scale, y: 11 * scale,
                                    width: 14 * scale, height: 2 * scale))
                plus.addRect(CGRect(x: 11 * scale, y: 5 * scale,
                                    width: 2 * scale, height: 14 * scale))
                context.fill(plus, with: tint)

            case .collapse, .expand:
                let scale = min(size.width, size.height) / 24
                var chevron = Path()
                if icon == .collapse {
                    chevron.move(to: CGPoint(x: 15.41 * scale, y: 7.41 * scale))
                    chevron.addLine(to: CGPoint(x: 14 * scale, y: 6 * scale))
                    chevron.addLine(to: CGPoint(x: 8 * scale, y: 12 * scale))
                    chevron.addLine(to: CGPoint(x: 14 * scale, y: 18 * scale))
                    chevron.addLine(to: CGPoint(x: 15.41 * scale, y: 16.59 * scale))
                    chevron.addLine(to: CGPoint(x: 10.83 * scale, y: 12 * scale))
                } else {
                    chevron.move(to: CGPoint(x: 8.59 * scale, y: 16.59 * scale))
                    chevron.addLine(to: CGPoint(x: 10 * scale, y: 18 * scale))
                    chevron.addLine(to: CGPoint(x: 16 * scale, y: 12 * scale))
                    chevron.addLine(to: CGPoint(x: 10 * scale, y: 6 * scale))
                    chevron.addLine(to: CGPoint(x: 8.59 * scale, y: 7.41 * scale))
                    chevron.addLine(to: CGPoint(x: 13.17 * scale, y: 12 * scale))
                }
                chevron.closeSubpath()
                context.fill(chevron, with: tint)

            case .rotateLeft:
                let scale = min(size.width, size.height) / 24
                let rotation = materialRotateLeftPath(scale: scale)
                context.fill(rotation, with: tint)

            case .crop:
                let scale = min(size.width, size.height) / 24
                // Material 1.5.4 filled CropKt, verified against the Android
                // dependency bytecode: two separate L paths and rounded joints.
                func p(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: x * scale, y: y * scale) }
                var crop = Path()
                crop.move(to: p(17, 15)); crop.addLine(to: p(19, 15)); crop.addLine(to: p(19, 7))
                crop.addCurve(to: p(17, 5), control1: p(19, 5.9), control2: p(18.1, 5))
                crop.addLine(to: p(9, 5)); crop.addLine(to: p(9, 7)); crop.addLine(to: p(17, 7)); crop.closeSubpath()
                crop.move(to: p(7, 17)); crop.addLine(to: p(7, 1)); crop.addLine(to: p(5, 1))
                crop.addLine(to: p(5, 5)); crop.addLine(to: p(1, 5)); crop.addLine(to: p(1, 7)); crop.addLine(to: p(5, 7))
                crop.addLine(to: p(5, 17))
                crop.addCurve(to: p(7, 19), control1: p(5, 18.1), control2: p(5.9, 19))
                crop.addLine(to: p(17, 19)); crop.addLine(to: p(17, 23)); crop.addLine(to: p(19, 23))
                crop.addLine(to: p(19, 19)); crop.addLine(to: p(23, 19)); crop.addLine(to: p(23, 17)); crop.closeSubpath()
                context.fill(crop, with: tint)
            case .check, .close:
                let scale = min(size.width, size.height) / 24
                let points: [CGPoint] = icon == .check
                    ? [CGPoint(x: 9, y: 16.17), CGPoint(x: 4.83, y: 12), CGPoint(x: 3.41, y: 13.41), CGPoint(x: 9, y: 19), CGPoint(x: 21, y: 7), CGPoint(x: 19.59, y: 5.59)]
                    : [CGPoint(x: 19, y: 6.41), CGPoint(x: 17.59, y: 5), CGPoint(x: 12, y: 10.59), CGPoint(x: 6.41, y: 5), CGPoint(x: 5, y: 6.41), CGPoint(x: 10.59, y: 12), CGPoint(x: 5, y: 17.59), CGPoint(x: 6.41, y: 19), CGPoint(x: 12, y: 13.41), CGPoint(x: 17.59, y: 19), CGPoint(x: 19, y: 17.59), CGPoint(x: 13.41, y: 12)]
                var path = Path()
                path.addLines(points.map { CGPoint(x: $0.x * scale, y: $0.y * scale) }); path.closeSubpath()
                context.fill(path, with: tint)
            }
        }
    }
}

/// `Icons.Default.RotateLeft` from the Android Material icon set, expressed in
/// its native 24x24 viewport and scaled only at draw time.
private func materialRotateLeftPath(scale: CGFloat) -> Path {
    func point(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
        CGPoint(x: x * scale, y: y * scale)
    }
    var path = Path()
    path.move(to: point(7.11, 8.53))
    path.addLine(to: point(5.70, 7.11))
    path.addCurve(to: point(4.07, 11), control1: point(4.80, 8.27), control2: point(4.24, 9.61))
    path.addLine(to: point(6.09, 11))
    path.addCurve(to: point(7.11, 8.53), control1: point(6.23, 10.13), control2: point(6.58, 9.28))
    path.closeSubpath()

    path.move(to: point(6.09, 13))
    path.addLine(to: point(4.07, 13))
    path.addCurve(to: point(5.69, 16.89), control1: point(4.24, 14.39), control2: point(4.79, 15.73))
    path.addLine(to: point(7.10, 15.47))
    path.addCurve(to: point(6.09, 13), control1: point(6.58, 14.72), control2: point(6.23, 13.88))
    path.closeSubpath()

    path.move(to: point(7.10, 18.32))
    path.addCurve(to: point(11, 19.93), control1: point(8.26, 19.22), control2: point(9.61, 19.76))
    path.addLine(to: point(11, 17.90))
    path.addCurve(to: point(8.54, 16.87), control1: point(10.13, 17.75), control2: point(9.29, 17.41))
    path.addLine(to: point(7.10, 18.32))
    path.closeSubpath()

    path.move(to: point(13, 4.07))
    path.addLine(to: point(13, 1))
    path.addLine(to: point(8.45, 5.55))
    path.addLine(to: point(13, 10))
    path.addLine(to: point(13, 6.09))
    path.addCurve(to: point(18, 12), control1: point(15.84, 6.57), control2: point(18, 9.03))
    path.addCurve(to: point(13, 17.91), control1: point(18, 14.97), control2: point(15.84, 17.43))
    path.addLine(to: point(13, 19.93))
    path.addCurve(to: point(20, 12), control1: point(16.95, 19.44), control2: point(20, 16.08))
    path.addCurve(to: point(13, 4.07), control1: point(20, 7.92), control2: point(16.95, 4.56))
    path.closeSubpath()
    return path
}

/// Android's collapsed burst page uses the same thumbnail artwork and count
/// badge as the grid, with the larger preview-specific offsets.
@MainActor
final class PhotoPreviewBurstStackMotion: ObservableObject {
    @Published var value: CGFloat = 0
}

/// Observes the stack spread without subscribing the pager that owns the object.
private struct BurstCollectionAnimatedPreview: View {
    let session: CameraSession
    let group: BurstPhotoGroup
    let loadEnabled: Bool
    @ObservedObject var motion: PhotoPreviewBurstStackMotion
    let onTap: () -> Void

    var body: some View {
        BurstCollectionPreview(session: session, group: group, loadEnabled: loadEnabled,
            stackMotion: motion.value, onTap: onTap)
    }
}

/// Stack motion only changes the card transform. The thumbnail view stays
/// equatable so the 165ms spread does not rebuild its loader every frame.
private struct BurstStackCardImage: View, Equatable {
    let session: CameraSession
    let file: CameraFile
    let loadEnabled: Bool
    let showsPlaceholderIcon: Bool

    nonisolated static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.session === rhs.session && lhs.file == rhs.file && lhs.loadEnabled == rhs.loadEnabled &&
            lhs.showsPlaceholderIcon == rhs.showsPlaceholderIcon
    }

    var body: some View {
        PhotoThumbnailImage(session: session, file: file, loadEnabled: loadEnabled,
            allowRemote: true, transfersBusy: false, cornerRadius: 10,
            showsPlaceholderIcon: showsPlaceholderIcon, stacked: true)
    }
}

private struct BurstCollectionPreview: View {
    let session: CameraSession
    let group: BurstPhotoGroup
    let loadEnabled: Bool
    let stackMotion: CGFloat
    let onTap: () -> Void

    var body: some View {
        ZStack {
            Color.clear.contentShape(Rectangle()).overlay {
                PhotoEffectsImageInput(comparing: .constant(false), comparisonEnabled: false,
                    onTap: { _ in onTap() })
            }
            BurstCollectionArtwork(session: session, group: group, loadEnabled: loadEnabled, stackMotion: stackMotion)
                .equatable()
                .allowsHitTesting(false)
        }
    }
}

private struct BurstCollectionArtwork: View, Equatable {
    let session: CameraSession
    let group: BurstPhotoGroup
    let loadEnabled: Bool
    let stackMotion: CGFloat

    nonisolated static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.session === rhs.session && lhs.group == rhs.group &&
            lhs.loadEnabled == rhs.loadEnabled && lhs.stackMotion == rhs.stackMotion
    }

    var body: some View {
        #if DEBUG
        let _ = ButtonInteractionTrace.recordNow("preview-burst-artwork:\(group.id)")
        #endif
        GeometryReader { proxy in
            let side = min(proxy.size.width * 0.72, proxy.size.height * 0.46, 360)
            let files = Array(group.files.prefix(3))
            let motion = min(max(stackMotion, 0), 1)
            ZStack {
                ForEach(Array(files.enumerated().reversed()), id: \.element.id) { index, file in
                        let card = PhotoThumbnailStackCard(frontIndex: index, visibleCount: files.count,
                            horizontalSpacing: 12 + 6 * motion, frontYOffset: 2, backYOffset: 5)
                        BurstStackCardImage(session: session, file: file, loadEnabled: loadEnabled,
                            showsPlaceholderIcon: index == 0)
                            .equatable()
                            .frame(width: side * 0.86, height: side * 0.86)
                            .scaleEffect(1 + 0.012 * motion)
                            .rotationEffect(.degrees(card.rotation))
                            .offset(x: card.x, y: card.y)
                }
            }
            .frame(width: side, height: side)
            .overlay(alignment: .topLeading) {
                BurstCollectionBadge(count: group.files.count, iconSize: 16)
                    .padding([.top, .leading], side * 0.07 + 6)
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(String(format: AppLocalized.resource("burst_collection_a11y"), group.files.count))
            .accessibilityIdentifier("preview-burst-stack")
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }
}

/// Android keeps the thumbnail opaque during the reveal, then hides it at
/// the rendered endpoint. Testing the @State target would hide it at frame 0.
@preconcurrency
struct PhotoPreviewThumbnailVisibility: AnimatableModifier {
    var progress: CGFloat
    let hasFHD: Bool
    nonisolated var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }
    func body(content: Content) -> some View {
        content.opacity(hasFHD && progress >= 1 ? 0 : 1)
    }
}

private enum PreviewRotationLayer: Hashable { case thumbnail, highResolution }

private final class PreviewRotationFrames {
    var fileID: UInt32?
    var rendered: [PreviewRotationLayer: Double] = [:]
    var targets: [PreviewRotationLayer: Double] = [:]
    var displayedImage: UIImage?

    var settled: Bool {
        guard !targets.isEmpty else { return false }
        return targets.allSatisfy { layer, target in
            guard let actual = rendered[layer] else { return false }
            return abs(nearestRotationDegrees(from: actual, to: target) - actual) < 0.1
        }
    }

    func syncTargets(fileID: UInt32, thumbnail: Double?, highResolution: Double) {
        if self.fileID != fileID {
            self.fileID = fileID
            rendered.removeAll(keepingCapacity: true)
            targets.removeAll(keepingCapacity: true)
            displayedImage = nil
        }
        targets[.highResolution] = highResolution
        if rendered[.highResolution] == nil { rendered[.highResolution] = highResolution }
        if let thumbnail {
            targets[.thumbnail] = thumbnail
            if rendered[.thumbnail] == nil { rendered[.thumbnail] = thumbnail }
        } else {
            targets.removeValue(forKey: .thumbnail)
            rendered.removeValue(forKey: .thumbnail)
        }
    }
}

struct PreviewImage: View {
    let session: CameraSession
    let file: CameraFile
    let highResolutionImage: UIImage?
    var initialThumbnail: UIImage? = nil
    let rotationDegrees: Double
    var matchPhotoOrientation = false
    var separatesThumbnailTransform = false
    var followThumbnailOrientation = false
    var thumbnailOrientationHint: Int?
    var holdForOrientation = false
    let infoBottom: CGFloat?
    let interactive: Bool
    // Keep observing a second finger during an upward queue drag so it can
    // reject that drag, as Android's pressedCount > 1 guard does.
    let pinchEnabled: Bool
    let cropActive: Bool
    let cropTop: CGFloat
    let cropEditor: PhotoCropEditingState
    let zoomEnabled: Bool
    var isLoadingFHD = false
    var showsLoadingSpinner = true
    let loadEnabled: Bool
    let allowRemoteThumbnailFallback: Bool
    let onDisplayImage: (UIImage?) -> Void
    let onTap: () -> Void
    let onZoomedChange: (Bool) -> Void
    let onViewportChange: (PhotoPreviewCropViewport) -> Void
    let onPlacementChange: (PhotoPreviewImagePlacement?) -> Void
    let onMagnificationChange: (Bool) -> Void
    let isCurrent: Bool
    var tapWhenZoomed = false
    @State private var settledRotation: Double?
    @State private var settledThumbnailRotation: Double?
    @State private var lastLoadedFileID: UInt32?
    @State private var rotationFrames = PreviewRotationFrames()
    /// Matching a photo shows its angle immediately. Turning that off animates the
    /// remembered angle back along the short arc; the manual button uses that same tween.
    private var renderedRotation: Double { matchPhotoOrientation ? rotationDegrees : (settledRotation ?? rotationDegrees) }
    @State private var thumbnail: UIImage?
    @State private var remoteThumbnailUnavailable = false
    @State private var highResolutionAlpha: CGFloat = 0
    @State private var scale: CGFloat = 1
    @State private var offset: CGSize = .zero
    @State private var gestureStartScale: CGFloat = 1
    @State private var gestureStartOffset: CGSize = .zero
    @GestureState private var panActive = false
    @State private var zoomAnimationTask: Task<Void, Never>?
    @State private var zoomAnimationActive = false
    @State private var magnifying = false
    @State private var cropProgress: CGFloat = 0
    @State private var cropReturnScale: CGFloat = 1
    @State private var cropReturnOffset: CGSize = .zero

    var body: some View {
        let cachedThumbnail = thumbnail ?? initialThumbnail ?? session.memoryThumbnailImage(file: file)
        let thumbnailTarget: Double? = cachedThumbnail.map { thumbnailRotation($0) }
        let resolvedThumbnailTarget = thumbnailTarget ?? rotationDegrees
        let _ = rotationFrames.syncTargets(fileID: file.id, thumbnail: thumbnailTarget, highResolution: rotationDegrees)
        let thumbnailAngle = settledThumbnailRotation ?? resolvedThumbnailTarget
        let fhdAlpha = effectiveFHDAlpha(thumbnail: cachedThumbnail)
        let thumbnailTaskID = "\(file.id)|\(thumbnailTarget.map { String($0) } ?? "none")"
        let rotationTaskID = "\(file.id)|\(rotationDegrees)"
        let fhdIdentity = highResolutionImage.map { ObjectIdentifier($0).hashValue } ?? 0
        let fhdTaskID = "\(file.id)|\(fhdIdentity)"
        GeometryReader { proxy in
            // Mirror Android ZoomablePreviewViewport (PhotoPreview.kt:3584, 3849-4041):
            // gesture geometry always follows `visibleBitmap` (`highResolutionImage ?? cachedThumbnail`)
            // and `rotationDegrees`; `fhdAlpha < 0.5` switches displayed placement/texture only.
            let visibleImage = highResolutionImage ?? cachedThumbnail
            let imageSize = visibleImage?.size
            let interactiveImageSize = holdForOrientation ? nil : imageSize
            let cropViewport = PhotoPreviewCropViewport(size: proxy.size, scale: scale, offset: offset,
                rotation: renderedRotation, infoBottom: infoBottom ?? 0)
            let placement = zoomEnabled ? photoPreviewImagePlacement(
                imageSize: imageSize, viewportSize: proxy.size,
                rotation: renderedRotation, infoBottom: infoBottom, scale: scale, offset: offset,
                cropTop: cropTop, cropProgress: cropProgress) : nil
            let reportFrame: (Bool) -> Void = { forceImage in
                publishPreviewFrame(viewportSize: proxy.size, thumbnail: cachedThumbnail, thumbnailAngle: thumbnailAngle,
                                    fallback: placement, forceImage: forceImage)
            }
            ZStack {
                imageLayers(proxySize: proxy.size, cachedThumbnail: cachedThumbnail,
                            thumbnailAngle: thumbnailAngle, fhdAlpha: fhdAlpha)
                statusOverlay(cachedThumbnail: cachedThumbnail)
            }
            // Android attaches input to the full viewport. Fit, rotation, zoom,
            // and hiding pixels while waiting for orientation affect only artwork.
            .frame(width: proxy.size.width, height: proxy.size.height)
            .contentShape(Rectangle())
            .overlay {
                PhotoEffectsImageInput(comparing: .constant(false), enabled: interactive && isCurrent,
                    comparisonEnabled: false, onTap: { _ in
                        if interactive, isCurrent, (tapWhenZoomed || scale <= 1.01), !magnifying { onTap() }
                    }, onDoubleTap: { location in
                        guard isCurrent, !magnifying else { return }
                        handleDoubleTap(at: location, viewportSize: proxy.size,
                                        imageSize: interactiveImageSize, rotation: rotationDegrees)
                    })
            }
            .simultaneousGesture(panGesture(
                viewportSize: proxy.size,
                imageSize: interactiveImageSize,
                rotation: rotationDegrees
            ), including: zoomEnabled && interactiveImageSize != nil && scale > 1.01 ? .all : .subviews)
            .overlay {
                PreviewPinchObserver(enabled: pinchEnabled && zoomEnabled && isCurrent && interactiveImageSize != nil,
                    onActive: { active in
                        magnifying = active
                        if !active { gestureStartOffset = offset; gestureStartScale = scale }
                    },
                    onChange: { factor, centroid, pan in
                        applyPinch(factor: factor, centroid: centroid, pan: pan,
                                   viewportSize: proxy.size,
                                   imageSize: interactiveImageSize,
                                   rotation: rotationDegrees)
                    })
            }
            .onAppear { if isCurrent { onViewportChange(cropViewport); reportFrame(false) } }
            .onChange(of: placement) { _ in if isCurrent { reportFrame(false) } }
            .onChange(of: cropViewport) { if isCurrent { onViewportChange($0) } }
            .onChange(of: isCurrent) { if $0 { onViewportChange(cropViewport); reportFrame(true) } }
            .onChange(of: cachedThumbnail) { _ in if isCurrent { reportFrame(false) } }
            .onChange(of: highResolutionImage) { _ in
                if isCurrent { reportFrame(false) }
            }
            .onChange(of: fhdAlpha >= 0.5) { _ in
                if isCurrent { reportFrame(false) }
            }
            .onChange(of: holdForOrientation) { _ in if isCurrent { reportFrame(false) } }
        }
        .onChange(of: panActive) { active in
            if !active { gestureStartOffset = scale > 1.01 ? offset : .zero }
        }
        .onChange(of: cropActive) { active in
            zoomAnimationTask?.cancel(); zoomAnimationTask = nil
            zoomAnimationActive = false; magnifying = false
            if active { cropReturnScale = scale; cropReturnOffset = offset }
            withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.22)) {
                cropProgress = active ? 1 : 0
                scale = active ? 1 : cropReturnScale
                offset = active ? .zero : cropReturnOffset
            }
            gestureStartScale = scale; gestureStartOffset = offset
            onZoomedChange(scale > 1.01)
        }
        .onChange(of: magnifying) { active in
            onMagnificationChange(active)
        }
        .onChange(of: isCurrent) { current in
            if !current {
                zoomAnimationTask?.cancel()
                zoomAnimationTask = nil
                zoomAnimationActive = false
                scale = 1
                offset = .zero
                gestureStartScale = 1
                gestureStartOffset = .zero
                onMagnificationChange(false)
            }
        }
        .onAppear {
            if settledRotation == nil { settledRotation = rotationDegrees }
            if settledThumbnailRotation == nil, let thumbnailTarget { settledThumbnailRotation = thumbnailTarget }
        }
        .onChange(of: thumbnailTarget) { target in
            if let target {
                if settledThumbnailRotation == nil { settledThumbnailRotation = target }
                rotationFrames.targets[.thumbnail] = target
            }
        }
        .onChange(of: rotationDegrees) { target in
            rotationFrames.targets[.highResolution] = target
            if !separatesThumbnailTransform { adoptSettledRotation(target) }
        }
        .task(id: thumbnailTaskID) {
            guard separatesThumbnailTransform, let thumbnailTarget else { return }
            if settledThumbnailRotation == nil { settledThumbnailRotation = thumbnailTarget }
            await turnPreviewLayer(.thumbnail, to: thumbnailTarget)
        }
        .task(id: rotationTaskID) {
            if separatesThumbnailTransform { await turnPreviewLayer(.highResolution, to: rotationDegrees) }
        }
        .onChange(of: matchPhotoOrientation) { _ in adoptSettledRotation(rotationDegrees) }
        .onChange(of: rotationDegrees) { _ in
            if cropActive { cropReturnScale = 1; cropReturnOffset = .zero }
            // Zoom reset is not part of the rotation tween. Keeping it out of
            // the inherited transaction prevents a scale jump from looking
            // like a one-frame image replacement.
            var transaction = Transaction(animation: nil)
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                zoomAnimationTask?.cancel()
                zoomAnimationTask = nil
                zoomAnimationActive = false
                scale = 1
                offset = .zero
                gestureStartScale = 1
                gestureStartOffset = .zero
            }
            onZoomedChange(false)
        }
        .task(id: fhdTaskID) {
            guard highResolutionImage != nil else {
                highResolutionAlpha = 0
                return
            }
            guard cachedThumbnail != nil else {
                highResolutionAlpha = 1
                return
            }
            highResolutionAlpha = 0
            if separatesThumbnailTransform {
                while !rotationFrames.settled {
                    do { try await Task.sleep(for: .milliseconds(8)) } catch { return }
                }
            }
            // PhotoPreview.kt samples the 300ms reveal from a monotonic clock.
            // Opacity and the displayed texture use the same sampled progress.
            let start = ContinuousClock.now
            let reveal = ZTransferAndroidMotion.tween(milliseconds: 300)
            while !Task.isCancelled {
                let elapsed = start.duration(to: .now).components
                let nanos = elapsed.seconds * 1_000_000_000 + elapsed.attoseconds / 1_000_000_000
                highResolutionAlpha = CGFloat(reveal.sample(at: nanos, from: 0, to: 1, velocity: 0).value)
                if nanos >= 300_000_000 { break }
                do { try await Task.sleep(for: .milliseconds(16)) } catch { return }
            }
        }
        .task(id: file.id) {
            let switched = lastLoadedFileID != nil && lastLoadedFileID != file.id
            lastLoadedFileID = file.id
            let immediateThumb = initialThumbnail ?? session.memoryThumbnailImage(file: file)
            if switched {
                var transaction = Transaction(animation: nil)
                transaction.disablesAnimations = true
                withTransaction(transaction) {
                    zoomAnimationTask?.cancel()
                    zoomAnimationTask = nil
                    zoomAnimationActive = false
                    scale = 1
                    offset = .zero
                    gestureStartScale = 1
                    gestureStartOffset = .zero
                    settledRotation = rotationDegrees
                    settledThumbnailRotation = immediateThumb.map { thumbnailRotation($0) }
                    highResolutionAlpha = highResolutionImage != nil && immediateThumb == nil ? 1 : 0
                }
            }
            thumbnail = immediateThumb
            remoteThumbnailUnavailable = false
        }
        .task(id: "\(file.id)|\(loadEnabled)|\(allowRemoteThumbnailFallback)") {
            guard loadEnabled, thumbnail == nil, !remoteThumbnailUnavailable else { return }
            guard let thumb = try? await session.thumbnailImage(file: file, allowRemote: allowRemoteThumbnailFallback) else {
                if !Task.isCancelled && allowRemoteThumbnailFallback { remoteThumbnailUnavailable = true }
                return
            }
            guard !Task.isCancelled else { return }
            thumbnail = thumb
        }
        .onDisappear {
            zoomAnimationTask?.cancel()
            zoomAnimationTask = nil
            onMagnificationChange(false)
        }
    }

    private func imageLayers(proxySize: CGSize, cachedThumbnail: UIImage?,
                             thumbnailAngle: Double, fhdAlpha: CGFloat) -> some View {
        let thumbAngle = zoomEnabled ? (separatesThumbnailTransform ? thumbnailAngle : renderedRotation) : 0
        let fhdAngle = zoomEnabled ? renderedRotation : 0
        let revealBounds = fhdRevealBounds(thumb: cachedThumbnail, thumbAngle: thumbAngle,
            fhdAngle: fhdAngle, viewport: proxySize, progress: fhdAlpha)
        return ZStack {
            if let cachedThumbnail {
                Image(uiImage: cachedThumbnail)
                    .resizable().scaledToFit()
                    #if DEBUG
                    .modifier(PreviewImageGeometryTrace(source: "thumb", id: file.id))
                    #endif
                    .modifier(PreviewRotationTransform(
                        rotationDegrees: thumbAngle, imageSize: cachedThumbnail.size,
                        viewportSize: proxySize, infoBottom: infoBottom,
                        zoomScale: zoomEnabled ? scale : 1, cropTop: zoomEnabled ? cropTop : 0,
                        cropProgress: zoomEnabled ? cropProgress : 0))
                    .modifier(PhotoPreviewThumbnailVisibility(progress: fhdAlpha, hasFHD: highResolutionImage != nil))
            }
            if let highResolutionImage {
                Image(uiImage: highResolutionImage)
                    .resizable().scaledToFit()
                    .opacity(fhdAlpha)
                    #if DEBUG
                    .modifier(PreviewImageGeometryTrace(source: "fhd", id: file.id))
                    #endif
                    .modifier(PreviewRotationTransform(
                        rotationDegrees: fhdAngle, imageSize: zoomEnabled ? highResolutionImage.size : nil,
                        viewportSize: proxySize, infoBottom: zoomEnabled ? infoBottom : nil,
                        zoomScale: zoomEnabled ? scale : 1, cropTop: cropTop,
                        cropProgress: zoomEnabled ? cropProgress : 0))
            }
        }
        .frame(width: proxySize.width, height: proxySize.height)
        #if DEBUG
        .modifier(PreviewImageGeometryTrace(source: "stack", id: file.id))
        #endif
        .modifier(PreviewRevealClip(bounds: revealBounds))
        .opacity(holdForOrientation ? 0 : 1)
        .offset(offset)
        .modifier(PhotoCropImageTransform(editor: cropEditor, active: cropActive))
    }

    private func fhdRevealBounds(thumb: UIImage?, thumbAngle: Double, fhdAngle: Double,
                                 viewport: CGSize, progress: CGFloat) -> CGRect? {
        guard zoomEnabled, progress > 0, progress < 1, let thumb, let highResolutionImage else { return nil }
        func bounds(_ image: UIImage, angle: Double) -> CGRect? {
            photoPreviewImagePlacement(imageSize: image.size, viewportSize: viewport, rotation: angle,
                infoBottom: infoBottom, scale: scale, cropTop: cropTop, cropProgress: cropProgress)?.image
        }
        guard let start = bounds(thumb, angle: thumbAngle), let end = bounds(highResolutionImage, angle: fhdAngle),
              start != end else { return nil }
        // The thumbnail stays opaque beneath FHD. Reveal any difference in
        // the fitted edges on the same clock instead of removing a visible
        // thumbnail border all at once when its layer disappears.
        func interpolate(_ from: CGFloat, _ to: CGFloat) -> CGFloat { from + (to - from) * progress }
        return CGRect(x: interpolate(start.minX, end.minX), y: interpolate(start.minY, end.minY),
            width: interpolate(start.width, end.width), height: interpolate(start.height, end.height))
    }

    @ViewBuilder
    private func statusOverlay(cachedThumbnail: UIImage?) -> some View {
        // Fixed dark-surface Android AccentBlue (#4FC3F7) & DarkOnSurfaceVariant (#B0B0B0)
        // because the preview backdrop is always black regardless of Light/Dark theme.
        let spinnerTint = Color(red: 79 / 255, green: 195 / 255, blue: 247 / 255)
        let emptyTint = Color(red: 176 / 255, green: 176 / 255, blue: 176 / 255)
        if !holdForOrientation {
            if zoomEnabled && cachedThumbnail == nil && highResolutionImage == nil {
                if isLoadingFHD || !remoteThumbnailUnavailable {
                    if showsLoadingSpinner { ProgressView().tint(spinnerTint) }
                } else {
                    Text(AppLocalized.resource("no_preview"))
                        .foregroundStyle(emptyTint)
                }
            }
            if !zoomEnabled {
                if cachedThumbnail != nil {
                    Color.black.opacity(0.28)
                    PreviewVideoBadge(fileExtension: file.fileExtension)
                } else if isLoadingFHD || !remoteThumbnailUnavailable {
                    if showsLoadingSpinner { ProgressView().tint(spinnerTint) }
                } else {
                    PreviewVideoBadge(fileExtension: file.fileExtension)
                }
            }
        }
    }

    private func effectiveFHDAlpha(thumbnail: UIImage?) -> CGFloat {
        thumbnail == nil || matchPhotoOrientation ? 1 : highResolutionAlpha
    }

    /// Android owns the rendered angles independently of image visibility.
    /// An FHD layer can wait at alpha zero while either angle is turning.
    @MainActor
    private func turnPreviewLayer(_ layer: PreviewRotationLayer, to target: Double) async {
        let previous = rotationFrames.rendered[layer] ?? target
        let endpoint = nearestRotationDegrees(from: previous, to: target)
        guard abs(endpoint - previous) >= 0.1 else { return }
        let start = ContinuousClock.now
        let turn = ZTransferAndroidMotion.tween(milliseconds: 220)
        while !Task.isCancelled {
            let elapsed = start.duration(to: .now).components
            let nanos = elapsed.seconds * 1_000_000_000 + elapsed.attoseconds / 1_000_000_000
            let angle = Double(turn.sample(at: nanos, from: Float(previous), to: Float(endpoint), velocity: 0).value)
            var frame = Transaction(animation: nil)
            frame.disablesAnimations = true
            withTransaction(frame) {
                rotationFrames.rendered[layer] = angle
                switch layer {
                case .thumbnail: settledThumbnailRotation = angle
                case .highResolution: settledRotation = angle
                }
            }
            if nanos >= 220_000_000 { break }
            do { try await Task.sleep(for: .milliseconds(8)) } catch { return }
        }
    }

    private func publishPreviewFrame(viewportSize: CGSize, thumbnail: UIImage?, thumbnailAngle: Double,
                                     fallback: PhotoPreviewImagePlacement?, forceImage: Bool) {
        let useFHD = highResolutionImage != nil && effectiveFHDAlpha(thumbnail: thumbnail) >= 0.5
        let image = holdForOrientation ? nil : (useFHD ? highResolutionImage : thumbnail)
        if forceImage || rotationFrames.displayedImage !== image {
            rotationFrames.displayedImage = image
            onDisplayImage(image)
        }
        guard separatesThumbnailTransform else { onPlacementChange(fallback); return }
        let angle = useFHD ? rotationFrames.rendered[.highResolution] ?? renderedRotation
            : rotationFrames.rendered[.thumbnail] ?? thumbnailAngle
        onPlacementChange(photoPreviewImagePlacement(imageSize: image?.size, viewportSize: viewportSize,
            rotation: angle, infoBottom: infoBottom, scale: scale, offset: offset,
            cropTop: cropTop, cropProgress: cropProgress))
    }

    // These recognizers coexist with PageTabViewStyle's UIScrollView pan.
    // At 1x the image pan stays dormant so a one-finger horizontal drag belongs
    // only to the pager; a two-finger gesture explicitly rejects queue swiping.
    private func thumbnailRotation(_ image: UIImage?) -> Double {
        guard followThumbnailOrientation, let image else { return rotationDegrees }
        return reviewDisplayRotationDegrees(sourceOrientation: thumbnailOrientationHint,
            embeddedOrientation: nil, width: Int(image.size.width), height: Int(image.size.height)) ?? 0
    }

    private func adoptSettledRotation(_ target: Double) {
        if matchPhotoOrientation {
            var transaction = Transaction(animation: nil)
            transaction.disablesAnimations = true
            withTransaction(transaction) { settledRotation = target }
        } else {
            let nearest = nearestRotationDegrees(from: settledRotation ?? target, to: target)
            withAnimation(photoPreviewRotationAnimation) { settledRotation = nearest }
        }
    }

    private func applyPinch(factor: CGFloat, centroid: CGPoint, pan: CGSize,
                            viewportSize: CGSize, imageSize: CGSize?, rotation: Double) {
        guard pinchEnabled, zoomEnabled, isCurrent else { return }
        zoomAnimationTask?.cancel()
        zoomAnimationTask = nil
        zoomAnimationActive = false
        let maximum = photoPreviewMaximumZoom(imageSize: imageSize,
                                               viewportSize: viewportSize,
                                               rotationDegrees: rotation, infoBottom: infoBottom)
        let nextScale = min(max(scale * factor, 1), maximum)
        let placement = photoPreviewPlacement(imageSize: imageSize, viewportSize: viewportSize,
                                              rotationDegrees: rotation, infoBottom: infoBottom)
        let proposed = previewPinchOffset(offset: offset,
            centroidFromCenter: CGPoint(x: centroid.x - placement.center.x,
                                        y: centroid.y - placement.center.y),
            factor: nextScale / scale, pan: pan)
        offset = photoPreviewClampedOffset(proposed, scale: nextScale, imageSize: imageSize,
                                           viewportSize: viewportSize, rotationDegrees: rotation, infoBottom: infoBottom)
        scale = nextScale
        onZoomedChange(scale > 1.01)
    }

    private func panGesture(viewportSize: CGSize, imageSize: CGSize?, rotation: Double) -> some Gesture {
        DragGesture(minimumDistance: photoPreviewZoomPanMinimumDistance)
            .updating($panActive) { _, active, _ in active = true }
            .onChanged { value in
                guard interactive, zoomEnabled, !magnifying, scale > 1.01 else { return }
                offset = photoPreviewClampedOffset(
                    CGSize(
                        width: gestureStartOffset.width + value.translation.width,
                        height: gestureStartOffset.height + value.translation.height
                    ),
                    scale: scale,
                    imageSize: imageSize,
                    viewportSize: viewportSize,
                    rotationDegrees: rotation, infoBottom: infoBottom
                )
            }
            .onEnded { _ in
                gestureStartOffset = scale > 1.01 ? offset : .zero
                if scale <= 1.01 { offset = .zero }
            }
    }

    private func handleDoubleTap(at location: CGPoint, viewportSize: CGSize, imageSize: CGSize?, rotation: Double) {
        guard interactive, zoomEnabled, let imageSize else { return }
        zoomAnimationTask?.cancel()
        let restoring = scale > 1.01
        let targetScale: CGFloat = restoring ? 1 : photoPreviewDoubleTapZoom
        let targetOffset = restoring ? .zero : photoPreviewDoubleTapOffset(
            location: location,
            scale: targetScale,
            imageSize: imageSize,
            viewportSize: viewportSize,
            rotationDegrees: rotation, infoBottom: infoBottom
        )
        zoomAnimationActive = true
        if !restoring { onZoomedChange(true) }
        withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: photoPreviewDoubleTapDuration)) {
            scale = targetScale
            offset = targetOffset
        }
        gestureStartScale = targetScale
        gestureStartOffset = targetOffset
        zoomAnimationTask = Task { @MainActor in
            try? await Task.sleep(nanoseconds: UInt64(photoPreviewDoubleTapDuration * 1_000_000_000))
            guard !Task.isCancelled else { return }
            zoomAnimationActive = false
            zoomAnimationTask = nil
            if restoring { onZoomedChange(false) }
        }
    }
}

let photoPreviewRotationDuration = 0.22
let photoPreviewZoomPanMinimumDistance: CGFloat = 8
let photoPreviewDoubleTapDuration = 0.24
let photoPreviewDoubleTapZoom: CGFloat = 2.5
private let photoPreviewRotationAnimation =
    Animation.timingCurve(0.4, 0, 0.2, 1, duration: photoPreviewRotationDuration)

struct PhotoPreviewCropViewport: Equatable {
    let size: CGSize
    let scale: CGFloat
    let offset: CGSize
    let rotation: Double
    let infoBottom: CGFloat

    func visibleBounds(for preview: CropPreview) throws -> CropBounds {
        let placement = photoPreviewPlacement(imageSize: CGSize(width: preview.imageWidth, height: preview.imageHeight),
            viewportSize: size, rotationDegrees: rotation, infoBottom: infoBottom)
        let imageSize = CGSize(width: placement.size.width * scale, height: placement.size.height * scale)
        let frame = CGRect(x: placement.center.x + offset.width - imageSize.width / 2,
            y: placement.center.y + offset.height - imageSize.height / 2,
            width: imageSize.width, height: imageSize.height)
        return try preview.visibleBounds(viewport: CGRect(origin: .zero, size: size), imageFrame: frame)
    }
}

@preconcurrency
private struct PreviewRevealClip: ViewModifier {
    let bounds: CGRect?

    @ViewBuilder func body(content: Content) -> some View {
        if let bounds { content.clipShape(PreviewRevealBounds(bounds: bounds)) }
        else { content }
    }
}

private struct PreviewRevealBounds: Shape {
    var bounds: CGRect

    nonisolated var animatableData: AnimatablePair<AnimatablePair<CGFloat, CGFloat>, AnimatablePair<CGFloat, CGFloat>> {
        get { .init(.init(bounds.minX, bounds.minY), .init(bounds.width, bounds.height)) }
        set {
            bounds = CGRect(x: newValue.first.first, y: newValue.first.second,
                            width: newValue.second.first, height: newValue.second.second)
        }
    }

    func path(in rect: CGRect) -> Path { Path(bounds) }
}

struct PreviewRotationTransform: AnimatableModifier {
    var rotationDegrees: Double
    let imageSize: CGSize?
    let viewportSize: CGSize
    var infoBottom: CGFloat? = nil
    var zoomScale: CGFloat = 1
    var cropTop: CGFloat = 0
    var cropProgress: CGFloat = 0

    nonisolated var animatableData: AnimatablePair<Double, AnimatablePair<CGFloat, CGFloat>> {
        get { AnimatablePair(rotationDegrees, AnimatablePair(zoomScale, cropProgress)) }
        set { rotationDegrees = newValue.first; zoomScale = newValue.second.first; cropProgress = newValue.second.second }
    }

    func body(content: Content) -> some View {
        let placement = photoPreviewPlacement(imageSize: imageSize, viewportSize: viewportSize,
                                              rotationDegrees: rotationDegrees, infoBottom: infoBottom,
                                              cropTop: cropTop, cropProgress: cropProgress)
        content
            .scaleEffect(placement.scale * zoomScale)
            .rotationEffect(.degrees(rotationDegrees))
            .offset(y: placement.center.y - viewportSize.height / 2)
    }
}

struct PreviewInfoText: View {
    let text: String
    var body: some View {
        ViewThatFits(in: .horizontal) {
            ForEach([14, 13, 12], id: \.self) { size in
                Text(text).font(.system(size: CGFloat(size), weight: .medium))
                    .tracking(0.1).lineLimit(1).fixedSize(horizontal: true, vertical: true)
            }
            Text(text).font(.system(size: 11, weight: .medium))
                .tracking(0.1).lineLimit(1).truncationMode(.tail)
        }
        .foregroundStyle(.white.opacity(0.88))
    }
}

private struct PreviewExifBar: View {
    let exif: PhotoExif
    var vertical = false
    var body: some View {
        let values = [exif.aperture, exif.shutterSpeed, exif.iso, exif.exposureCompensation, exif.focalLength].compactMap { $0 }
        if vertical {
            VStack(alignment: .leading, spacing: 6) {
                ForEach(Array(values.enumerated()), id: \.offset) { _, value in
                    PreviewInfoText(text: value)
                }
            }
        } else if !values.isEmpty {
            PreviewInfoText(text: values.joined(separator: "\u{2009}·\u{2009}"))
        }
    }
}

@MainActor
final class PhotoPreviewPageFeedback: ObservableObject {
    @Published var offset: CGFloat = 0
}

/// Only lightweight information layers observe the per-frame pager offset.
/// The parent keeps the exact offset for gesture admission without observing it.
struct PhotoPreviewInformationFade: ViewModifier {
    @ObservedObject var feedback: PhotoPreviewPageFeedback
    let base: CGFloat
    func body(content: Content) -> some View {
        content.opacity(Double(base * previewPageInformationAlpha(feedback.offset)))
    }
}

private struct PreviewEffectsButtonAnchorKey: PreferenceKey {
    static let defaultValue: Anchor<CGRect>? = nil
    static func reduce(value: inout Anchor<CGRect>?, nextValue: () -> Anchor<CGRect>?) {
        value = nextValue() ?? value
    }
}

@MainActor
private final class PhotoPreviewPageWork {
    var neighborUpdates: AsyncStream<Bool?>.Continuation?
    var deleteControlFileID: UInt32?
}

final class PhotoPreviewGeometrySnapshot {
    // A cached page can hand off its geometry before the parent's index
    // callback. Key the snapshot to the photo instead of clearing that handoff.
    var viewport: (fileID: UInt32, value: PhotoPreviewCropViewport)?
    var placement: (fileID: UInt32, value: PhotoPreviewImagePlacement?)?
}

@MainActor
final class PhotoPreviewQueueMotion: ObservableObject {
    @Published var offset: CGFloat = 0
}

struct PhotoPreviewQueueMotionTransform: ViewModifier {
    @ObservedObject var motion: PhotoPreviewQueueMotion
    func body(content: Content) -> some View {
        let lift = min(max(-motion.offset / 96, 0), 1)
        content.scaleEffect(1 - lift * 0.055).opacity(1 - lift * 0.07).offset(y: motion.offset)
    }
}

struct PhotoPreviewQueueAction: View {
    @ObservedObject private var controls: PhotoCropControlState
    let editing: Bool
    let confirming: Bool
    let enabled: Bool
    let action: () -> Void
    init(editor: PhotoCropEditingState, editing: Bool, confirming: Bool, enabled: Bool, action: @escaping () -> Void) {
        controls = editor.controls
        self.editing = editing
        self.confirming = confirming
        self.enabled = enabled
        self.action = action
    }
    var body: some View {
        let admitted = enabled && (!editing || (controls.snapshot.hasCrop && !confirming))
        Button(action: action) {
            ZStack {
                PreviewControlMark(icon: .add).opacity(editing ? 0 : 1)
                PreviewControlMark(icon: .check).opacity(editing ? 1 : 0)
            }
            .frame(width: 22, height: 22).opacity(admitted ? 1 : 0.35)
            .animation(PhotoPreviewControlFade.animation, value: editing)
            .frame(width: 44, height: 44)
        }
        .buttonStyle(ZTransferGlassButtonStyle(cornerRadius: 22, showOutline: false))
        .accessibilityLabel(AppLocalized.resource(editing ? "crop_confirm" : "cd_transfer"))
        .disabled(!admitted)
    }
}
