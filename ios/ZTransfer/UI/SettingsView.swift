import SwiftUI
import UIKit
import PhotosUI

private struct SettingsContentHeightKey: PreferenceKey {
    static let defaultValue: [String: CGFloat] = [:]
    static func reduce(value: inout [String: CGFloat], nextValue: () -> [String: CGFloat]) {
        value.merge(nextValue(), uniquingKeysWith: { _, next in next })
    }
}

#if DEBUG
struct SettingsFooterFramesPreferenceKey: PreferenceKey {
    static let defaultValue: [String: CGRect] = [:]
    static func reduce(value: inout [String: CGRect], nextValue: () -> [String: CGRect]) {
        value.merge(nextValue(), uniquingKeysWith: { _, next in next })
    }
}
#endif

private extension View {
    func settingsHeight(_ key: String) -> some View {
        background {
            GeometryReader { proxy in
                Color.clear.preference(key: SettingsContentHeightKey.self,
                                       value: [key: proxy.size.height])
            }
        }
    }

    @ViewBuilder func settingsScrollEdges() -> some View {
        if #available(iOS 26.0, *) {
            scrollEdgeEffectHidden()
        } else {
            self
        }
    }
}

/// Only the settings column: keep native scrolling/focus handling, but do not
/// rubber-band a second sheet of content inside the Android popup surface.
private struct SettingsScrollBounds: UIViewRepresentable {
    final class Probe: UIView {
        override func didMoveToWindow() { super.didMoveToWindow(); configure() }
        override func layoutSubviews() { super.layoutSubviews(); configure() }
        func configure() {
            var ancestor = superview
            while let view = ancestor {
                if let scroll = view as? UIScrollView {
                    if scroll.bounces { scroll.bounces = false }
                    if scroll.alwaysBounceVertical { scroll.alwaysBounceVertical = false }
                    return
                }
                ancestor = view.superview
            }
        }
    }
    func makeUIView(context: Context) -> Probe {
        let view = Probe()
        view.isUserInteractionEnabled = false
        view.isAccessibilityElement = false
        return view
    }
    func updateUIView(_ view: Probe, context: Context) { view.configure() }
}

/// AnchorPopup's single Surface + full-height sheen, with one inset rim.
/// No independent header fill or system scroll-edge material is involved.
private struct SettingsPanelSurface: View {
    @Environment(\.colorScheme) private var scheme
    var body: some View {
        let dark = scheme == .dark
        let shape = RoundedRectangle(cornerRadius: 20)
        shape.fill(dark ? Color(white: 30 / 255).opacity(0.92) : .white.opacity(0.95))
            .overlay(shape.fill(LinearGradient(colors: [.white.opacity(dark ? 0.08 : 0.55), .clear],
                                               startPoint: .top, endPoint: .bottom)))
            .overlay(shape.strokeBorder(dark ? .white.opacity(0.15) : .black.opacity(0.10), lineWidth: 1))
    }
}

struct SettingsView: View {
    @ObservedObject private var entitlements = PremiumEntitlementStore.shared
    @ObservedObject private var updateCenter: AppStoreUpdateCenter
    @ObservedObject private var directory: DirectoryAccessStore
    @ObservedObject private var effectsStore: PhotoEffectsStore
    @StateObject private var photoFilterLifetime: PhotoFilterEditorLifetime
    private var photoFilterSession: PhotoFilterEditorSession { photoFilterLifetime.session }
    private let ownsPhotoFilterSession: Bool
    private var np3Active: Bool {
        settingsPage == .effects && !dismissalRequested &&
        PhotoColorEffectEditorVisibility(settings: effectsDraft, isPro: entitlements.access.isPro).filter
    }
    @StateObject private var photoLUTLifetime: PhotoLUTEditorLifetime
    private var photoLUTEditor: PhotoLUTEditorState { photoLUTLifetime.editor }
    private var photoLUTStore: PhotoLUTStore { photoLUTEditor.store }
    @State private var showingPicker = false
    @State private var feedbackHint = false
    @State private var updateCheckTask: Task<Void, Never>?
    #if DEBUG
    @State private var versionTaps = 0
    @State private var lastVersionTapAt: TimeInterval?
    @State private var revertedHintVisible = false
    @State private var revertedHintNonce = 0
    #endif
    @State private var settingsPage: SettingsPage = .main
    @Binding private var effectsDraft: PhotoEffectsSettings
    @Binding private var effectsHint: PhotoEffectsHint?
    @State private var showingWatermarkPicker = false
    @State private var watermarkPickerItems: [PhotosPickerItem] = []
    @FocusState private var watermarkTextFocused: Bool
    @State private var showingHelp = false
    @State private var showingEffectsHelp = false
    @State private var showingModuleMenu = false
    @State private var settingsTransitionDirection: CGFloat = 1
    @AppStorage(TransferStorageMode.persistenceKey) private var storageModeRaw = ""
    @AppStorage(TransferSaveDestination.persistenceKey) private var saveDestinationRaw = TransferSaveDestination.photoLibrary.rawValue
    @AppStorage("auto_transfer_new_media") private var autoTransfer = false
    @AppStorage("auto_transfer_mode") private var autoTransferModeRaw = ""
    @AppStorage("defer_transfer_start") private var deferStart = true
    @AppStorage("thumbnail_columns") private var columns = 3
    @AppStorage("photo_loading_range_days") private var photoLoadingRangeDays = 0
    @AppStorage("collapse_burst_photos") private var collapseBurst = true
    @AppStorage("tap_to_preview") private var tapToPreview = false
    @AppStorage("haptics_enabled") private var haptics = true
    @AppStorage("keep_screen_on") private var keepScreenOn = true
    @AppStorage(AppOrientationCoordinator.preferenceKey) private var allowLandscape = true
    @AppStorage("theme_mode") private var themeMode = "SYSTEM"
    @AppStorage("app_language") private var appLanguage = "system"
    @AppStorage("skin_preset") private var skinPreset = ZTransferButtonSkin.defaultPreset.rawValue
    @AppStorage("main_settings_help_viewed") private var mainSettingsHelpViewed = false
    @AppStorage("photo_effects_help_viewed") private var photoEffectsHelpViewed = false

    var showPhotoEffectsEntry: Bool = true
    let requestTransferDirectoryAttention: Bool
    var onClose: (() -> Void)? = nil
    var onEffectsPageChanged: (Bool) -> Void = { _ in }
    var dismissalRequested = false
    let popupMotionPaused: Bool
    let effectsOnly: Bool
    let effectPreviewInitialRotationQuarterTurns: Int
    let effectPreviewSource: UIImage?
    let effectPreviewExif: PhotoExif?
    let effectPreviewSourceName: String
    let onEffectPreviewRequested: () -> Void
    let onContentHeightChange: (CGFloat) -> Void
    let onShowPremium: () -> Void
    let onPlayFireworks: () -> Void
    let onPhotoLoadingRangeChanged: (PhotoLoadingRange) -> Void

    private enum SettingsPage {
        case main
        case effects
    }

    private var buttonSkinOptions: [String] {
        var options: [String] = []
        if #available(iOS 26.0, *) { options.append("LIQUID_GLASS") }
        options.append(contentsOf: ["FROSTED_GLASS", "WOOD", "CAMERA_CONTROLS", "TITANIUM"])
        return options
    }

    private var visibleSkinPreset: String {
        buttonSkinOptions.contains(skinPreset) ? skinPreset : "FROSTED_GLASS"
    }

    private var storageMode: TransferStorageMode {
        TransferStorageMode.restored(
            from: storageModeRaw.isEmpty ? nil : storageModeRaw,
            legacyByDate: UserDefaults.standard.bool(forKey: TransferStorageMode.legacyByDateKey)
        )
    }
    private var saveDestination: TransferSaveDestination {
        TransferSaveDestination(rawValue: saveDestinationRaw) ?? .photoLibrary
    }

    init(showPhotoEffectsEntry: Bool, effectsStore: PhotoEffectsStore, directory: DirectoryAccessStore,
         effectsDraft: Binding<PhotoEffectsSettings>,
         effectsHint: Binding<PhotoEffectsHint?>, dismissalRequested: Bool,
         photoLUTEditor: PhotoLUTEditorState? = nil, photoFilterSession: PhotoFilterEditorSession? = nil,
         updateCenter: AppStoreUpdateCenter = .shared,
         popupMotionPaused: Bool = false, effectsOnly: Bool = false,
         effectPreviewInitialRotationQuarterTurns: Int = 0,
         requestTransferDirectoryAttention: Bool = false,
         effectPreviewSource: UIImage? = nil, effectPreviewExif: PhotoExif? = nil, effectPreviewSourceName: String = "",
         onEffectPreviewRequested: @escaping () -> Void = {},
         onPhotoLoadingRangeChanged: @escaping (PhotoLoadingRange) -> Void = { _ in },
         onContentHeightChange: @escaping (CGFloat) -> Void = { _ in },
         onEffectsPageChanged: @escaping (Bool) -> Void = { _ in },
         onShowPremium: @escaping () -> Void = {}, onPlayFireworks: @escaping () -> Void = {},
         onClose: (() -> Void)? = nil) {
        _updateCenter = ObservedObject(wrappedValue: updateCenter)
        _photoLUTLifetime = StateObject(wrappedValue: PhotoLUTEditorLifetime(photoLUTEditor ?? PhotoLUTEditorState(role: .camera)))
        ownsPhotoFilterSession = photoFilterSession == nil
        _photoFilterLifetime = StateObject(wrappedValue: photoFilterSession.map(PhotoFilterEditorLifetime.init) ?? PhotoFilterEditorLifetime(store: effectsStore.np3Store, role: .transfer))
        self.effectsOnly = effectsOnly
        self.effectPreviewInitialRotationQuarterTurns = effectPreviewInitialRotationQuarterTurns
        _settingsPage = State(initialValue: effectsOnly ? .effects : .main)
        self.showPhotoEffectsEntry = showPhotoEffectsEntry
        self.onClose = onClose
        _effectsStore = ObservedObject(wrappedValue: effectsStore)
        _directory = ObservedObject(wrappedValue: directory)
        _effectsDraft = effectsDraft
        _effectsHint = effectsHint
        self.dismissalRequested = dismissalRequested
        self.popupMotionPaused = popupMotionPaused
        self.requestTransferDirectoryAttention = requestTransferDirectoryAttention
        self.effectPreviewSource = effectPreviewSource
        self.effectPreviewExif = effectPreviewExif
        self.effectPreviewSourceName = effectPreviewSourceName
        self.onEffectPreviewRequested = onEffectPreviewRequested
        self.onPhotoLoadingRangeChanged = onPhotoLoadingRangeChanged
        self.onContentHeightChange = onContentHeightChange
        self.onEffectsPageChanged = onEffectsPageChanged
        self.onShowPremium = onShowPremium
        self.onPlayFireworks = onPlayFireworks
    }

    var body: some View {
        ZStack(alignment: .topLeading) {
            Group {
                if settingsPage == .main {
                    // Android SettingsOverlay scrolls one whole Column: title,
                    // cards and footer. The header is not a separate fixed bar.
                    ScrollView(.vertical, showsIndicators: false) {
                        VStack(spacing: 0) {
                            header
                            mainSettingsContent.padding(.top, 14)
                        }
                        .padding(16)
                        .settingsHeight("main")
                        .background(SettingsScrollBounds())
                    }
                    .settingsScrollEdges()
                    .transition(.asymmetric(
                        insertion: .offset(x: settingsTransitionDirection * 24)
                            .combined(with: .opacity),
                        removal: .offset(x: -settingsTransitionDirection * 24)
                            .combined(with: .opacity)
                    ))
                } else {
                    GeometryReader { effectsViewport in
                        let layout = AdaptiveLayoutMetrics(size: effectsViewport.size)
                        if layout.usesSideBySideEffectsLayout {
                            let contentWidth = max(1, effectsViewport.size.width - 32)
                            let leftWidth = layout.effectsSideBySidePreviewWidth(totalWidth: contentWidth, spacing: 16)
                            VStack(spacing: 0) {
                                effectsHeader
                                HStack(alignment: .top, spacing: 16) {
                                    PhotoEffectsSettingsPreview(source: effectPreviewSource,
                                        metadata: effectPreviewExif.map(PhotoFrameMetadata.init),
                                        settings: effectivePhotoEffectsSettings(effectsDraft, isPro: entitlements.access.isPro),
                                        onRequest: onEffectPreviewRequested,
                                        initialRotationQuarterTurns: effectPreviewInitialRotationQuarterTurns,
                                        sourceName: effectPreviewSourceName)
                                        .frame(width: leftWidth)
                                        .frame(maxHeight: .infinity, alignment: .center)

                                    ScrollView(.vertical, showsIndicators: false) {
                                        PhotoEffectsControls(draft: $effectsDraft,
                                            showingWatermarkPicker: $showingWatermarkPicker,
                                            textFieldFocused: $watermarkTextFocused,
                                            showLocationFields: true,
                                            imageImporting: effectsStore.watermarkImageImporting,
                                            photoLUTEditor: photoLUTEditor,
                                            photoFilterSession: photoFilterSession,
                                            onFilterFavorite: effectsStore.toggleFilterFavorite,
                                            onWatermarkTextCommitted: { _ in commitFrameDraft() },
                                            onFavoriteImageMissing: { effectsHint = .init(resource: "photo_effect_favorite_image_missing") })
                                            .padding(.bottom, 14)
                                    }
                                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                                }
                                .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 12)
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                            }
                            .frame(width: effectsViewport.size.width, height: effectsViewport.size.height, alignment: .top)
                            .settingsHeight("effects")
                            .photoEffectsBackgroundFocusDismiss {
                                if watermarkTextFocused { watermarkTextFocused = false }
                            }
                        } else {
                            ScrollView(.vertical, showsIndicators: false) {
                                VStack(spacing: 0) {
                                    effectsHeader
                                    PhotoEffectsSettingsPreview(source: effectPreviewSource,
                                        metadata: effectPreviewExif.map(PhotoFrameMetadata.init),
                                        settings: effectivePhotoEffectsSettings(effectsDraft, isPro: entitlements.access.isPro),
                                        onRequest: onEffectPreviewRequested,
                                        initialRotationQuarterTurns: effectPreviewInitialRotationQuarterTurns,
                                        sourceName: effectPreviewSourceName)
                                        .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 10)
                                    PhotoEffectsControls(draft: $effectsDraft,
                                        showingWatermarkPicker: $showingWatermarkPicker,
                                        textFieldFocused: $watermarkTextFocused,
                                        showLocationFields: true,
                                        imageImporting: effectsStore.watermarkImageImporting,
                                        photoLUTEditor: photoLUTEditor,
                                        photoFilterSession: photoFilterSession,
                                        onFilterFavorite: effectsStore.toggleFilterFavorite,
                                        onWatermarkTextCommitted: { _ in commitFrameDraft() },
                                        onFavoriteImageMissing: { effectsHint = .init(resource: "photo_effect_favorite_image_missing") })
                                        .padding(.horizontal, 16)
                                        .padding(.bottom, 14)
                                }
                                .settingsHeight("effects")
                                .background(SettingsScrollBounds())
                                .frame(maxWidth: .infinity)
                                .photoEffectsBackgroundFocusDismiss {
                                    if watermarkTextFocused { watermarkTextFocused = false }
                                }
                            }
                            .settingsScrollEdges()
                        }
                    }
                    .transition(.asymmetric(
                        insertion: .offset(x: settingsTransitionDirection * 24)
                            .combined(with: .opacity),
                        removal: .offset(x: -settingsTransitionDirection * 24)
                            .combined(with: .opacity)
                    ))
                }
            }

        }
        .modifier(PhotoEffectModuleMenuOverlay(isPresented: $showingModuleMenu,
            draft: $effectsDraft, lutStore: photoLUTStore, isPro: entitlements.access.isPro))
        .overlayPreferenceValue(TipPopupAnchorPreferenceKey.self) { anchors in
            ZStack(alignment: .topLeading) {
                TipPopupLayer(isPresented: showingHelp && settingsPage == .main) {
                    if let anchor = anchors[.settings] {
                        Color.clear.contentShape(Rectangle()).onTapGesture { dismissHelp() }
                            .gesture(DragGesture(minimumDistance: 10).onChanged { _ in })
                        SettingsHelpBubble(anchor: anchor, showEffects: showPhotoEffectsEntry, close: dismissHelp)
                    }
                }
                TipPopupLayer(isPresented: showingEffectsHelp && settingsPage == .effects) {
                    if let anchor = anchors[.photoEffects] {
                        Color.clear.contentShape(Rectangle()).onTapGesture { dismissEffectsHelp() }
                            .gesture(DragGesture(minimumDistance: 10).onChanged { _ in })
                        TipGuideBubble(anchor: anchor, titleKey: "photo_effects_info_title",
                            sections: TipGuides.effects(local: false), close: dismissEffectsHelp)
                    }
                }
            }
        }
        .onPreferenceChange(SettingsContentHeightKey.self) { heights in
            let page = settingsPage == .main ? "main" : "effects"
            if let height = heights[page], height.isFinite, height > 0 {
                onContentHeightChange(height)
            }
        }
        .onAppear { onEffectsPageChanged(settingsPage == .effects) }
        .onChange(of: settingsPage) { page in onEffectsPageChanged(page == .effects) }
        .background(SettingsPanelSurface())
        .clipShape(RoundedRectangle(cornerRadius: 20))
        .sheet(isPresented: $showingPicker) { DirectoryPicker { url in directory.setDirectory(url); showingPicker = false } }
        .photosPicker(isPresented: $showingWatermarkPicker, selection: $watermarkPickerItems,
                      maxSelectionCount: 1, matching: .images, preferredItemEncoding: .current)
        .onReceive(photoLUTEditor.$notice.dropFirst()) { notice in
            if let notice { effectsHint = .init(resource: notice.resource) }
        }
        .onChange(of: watermarkPickerItems) { items in
            guard let item = items.last else { return }
            // Persist the current frame draft before the picker result starts
            // its background lifetime. The store can then finish the import
            // even if this popup is removed before the bytes are copied.
            commitFrameDraft()
            guard let generation = effectsStore.beginWatermarkImageImport() else { return }
            Task { @MainActor in
                let hash = await importPhotoPickerWatermarkImage(item)
                let accepted = effectsStore.finishWatermarkImageImport(generation: generation, hash: hash)
                watermarkPickerItems = []
                guard accepted else { return }
                if hash == nil || effectsStore.settings.watermark.imageHash != hash {
                    effectsHint = .init(resource: "photo_frame_image_import_failed")
                }
            }
        }
        .onChange(of: effectsStore.watermarkImportRevision) { _ in
            guard let hash = effectsStore.lastImportedWatermarkHash else { return }
            effectsDraft.watermark.content = .image
            effectsDraft.watermark.imageHash = hash
            if effectsDraft.photoFrameBorderEnabled,
               let index = effectsDraft.favoriteFrameEffects.firstIndex(where: {
                   $0.preset == effectsDraft.photoFramePreset
               }) {
                effectsDraft.favoriteFrameEffects[index].watermark = effectsDraft.watermark
            }
            commitFrameDraft()
        }
        .onChange(of: dismissalRequested) { closing in
            if closing {
                updateCheckTask?.cancel(); updateCheckTask = nil
                photoLUTEditor.close()
                if settingsPage == .effects { commitEffectsDraft() }
                if ownsPhotoFilterSession { photoFilterSession.end() }
            }
        }
        .onChange(of: np3Active) { photoFilterSession.setActive($0) }
        .onChange(of: effectsDraft.photoFilterEnabled && effectsDraft.colorEffectModule == .filter) { _ in
            photoFilterSession.draftChanged(effectsDraft)
        }
        .onReceive(photoFilterSession.$notice.compactMap { $0 }) { effectsHint = .init(resource: $0.resource) }
        .onReceive(effectsStore.filterFavorites.changes) { keys in
            if effectsDraft.favoriteFilterIDs != keys { effectsDraft.favoriteFilterIDs = keys }
        }
        .onReceive(photoLUTStore.folderChanges) {
            if effectsDraft.colorEffectModule == .lut {
                effectsDraft.photoFilterEnabled = false
                effectsDraft.selectedFilter = effectsDraft.rememberedBuiltinFilter
            }
        }
        .onDisappear {
            updateCheckTask?.cancel(); updateCheckTask = nil
            if ownsPhotoFilterSession { photoFilterSession.end() }
        }
        .coordinateSpace(name: "settings-panel")
        .animation(.timingCurve(0.2, 0.8, 0.2, 1, duration: 0.24), value: settingsPage)
        .onAppear {
            if ownsPhotoFilterSession {
                photoFilterSession.begin(draft: $effectsDraft, active: np3Active) { [photoLUTEditor] in
                    photoLUTEditor.cancelPending(); photoLUTEditor.store.select(nil)
                }
            } else { photoFilterSession.setActive(np3Active) }
            // Migrate the early preview value ("自动") to the same BCP-47
            // tags used by Android so the selection actually changes the app
            // locale instead of only changing the wheel label.
            if !["system", "en", "zh-Hans", "zh-Hant"].contains(appLanguage) {
                appLanguage = "system"
            }
            let restoredSkin = normalizedSkinPreset(skinPreset)
            if skinPreset != restoredSkin { skinPreset = restoredSkin }
        }

    }

    private var mainSettingsContent: some View {
        VStack(spacing: 0) {
            directoryCard
            Spacer().frame(height: 16)
            listCard
            Spacer().frame(height: 8)
            if showPhotoEffectsEntry {
                photoEffectsCard
                Spacer().frame(height: 8)
            }
            appearanceCard
            Spacer().frame(height: 14)
            footer
        }
    }

    private var effectsHeader: some View {
        HStack(spacing: 8) {
            Button(action: showMainSettings) {
                Image(systemName: "chevron.left")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(ZTransferColors.primaryText)
                    .frame(width: 30, height: 30)
            }
            .buttonStyle(ZTransferGlassButtonStyle.iconControl(cornerRadius: 12))
            .accessibilityIdentifier("photo-effects-editor-back")
            Text(AppLocalized.resource("photo_effects_editor_title"))
                .zTransferText(size: ZTransferMetrics.title, weight: .bold)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
            Spacer()
            PhotoEffectModuleMenuButton(isPresented: $showingModuleMenu, size: 28)
            TipLightbulbButton(
                attention: !photoEffectsHelpViewed, size: 28,
                accessibilityLabel: AppLocalized.resource("photo_effects_info_title")
            ) {
                photoEffectsHelpViewed = true
                showingEffectsHelp.toggle()
            }
            .tipPopupAnchor(.photoEffects)
        }
        .padding(.horizontal, 16)
        .padding(.top, 12)
        .padding(.bottom, 8)
    }

    private func showEffectsSettings() {
        effectsDraft = photoEffectsEditorDraft(effectsStore.beginDraft())
        settingsTransitionDirection = 1
        withAnimation(.timingCurve(0.2, 0.8, 0.2, 1, duration: 0.24)) {
            showingHelp = false
            settingsPage = .effects
        }
    }

    private func showMainSettings() {
        commitEffectsDraft()
        if effectsOnly { onClose?(); return }
        settingsTransitionDirection = -1
        withAnimation(.timingCurve(0.2, 0.8, 0.2, 1, duration: 0.24)) {
            showingEffectsHelp = false
            settingsPage = .main
        }
    }

    private func commitFrameDraft() {
        var persisted = effectsStore.settings.persistingEditorPreferences(from: effectsDraft)
        persisted.photoFrameEnabled = effectsDraft.photoFrameEnabled
        persisted.photoFrameBorderEnabled = effectsDraft.photoFrameBorderEnabled
        persisted.photoFramePreset = effectsDraft.photoFramePreset
        persisted.metadata = effectsDraft.metadata
        persisted.watermark = effectsDraft.watermark
        effectsStore.updateFromEditor(persisted)
    }

    private func commitEffectsDraft() {
        watermarkTextFocused = false
        let source = photoFilterSession.source(for: effectsDraft)
        guard effectsStore.canCommitNP3(effectsDraft, source: source),
              photoLUTStore.canCommitSelection(effectsDraft.selectedFilter), photoLUTStore.commitDraft() else { return }
        effectsStore.commitFromEditor(effectsDraft, np3Source: source)
    }

    private var header: some View {
        HStack(spacing: 8) {
            // Keep the title in one line.  The Android title occupies a single
            // titleLarge slot; allowing SwiftUI to compress it produces the
            // two-character vertical title seen in the old iOS panel.
            Text(AppLocalized.resource("settings"))
                .zTransferText(size: ZTransferMetrics.title, weight: .bold)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
            TipLightbulbButton(
                attention: !mainSettingsHelpViewed, size: 30,
                accessibilityLabel: AppLocalized.resource("settings_help_title")
            ) {
                mainSettingsHelpViewed = true
                showingHelp.toggle()
            }
            .tipPopupAnchor(.settings)
            Spacer()
            PremiumSettingsActions(motionPaused: popupMotionPaused,
                                   onShowPremium: onShowPremium, onPlayFireworks: onPlayFireworks)
            Button { onClose?() } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 18, weight: .medium))
                    .foregroundStyle(ZTransferColors.secondaryText)
                    .frame(width: 32, height: 32)
                    .contentShape(Rectangle())
            }
            .buttonStyle(ZTransferGlassButtonStyle.iconControl(cornerRadius: 12))
            .accessibilityLabel(AppLocalized.resource("cd_close"))
        }
        .frame(minHeight: 32)
    }

    private var directoryCard: some View {
        let missingDirectory = saveDestination == .folder && directory.directoryURL == nil
        return SettingsDirectoryAttentionCard(
            borderColor: missingDirectory
                ? ZTransferColors.accentOrange.opacity(0.8)
                : ZTransferColors.primaryText.opacity(0.10),
            active: directoryAttentionActive
        ) {
            destinationWheel
            PhotoEffectModuleSection(visible: saveDestination == .folder, spacing: 0) {
                VStack(spacing: 0) {
                    SettingsDivider()
                    transferDirectoryRow
                }
            }
            SettingsDivider()
            SettingsTransferWheelRow(showLeading: saveDestination == .folder, spacing: 8) {
                storageModeWheel
            } middle: {
                autoTransferWheel
            } trailing: {
                ToggleWheel(label: AppLocalized.resource("defer_transfer_start"), isOn: $deferStart,
                            disabled: missingDirectory)
            }
        }
    }

    private var transferDirectoryRow: some View {
        HStack(spacing: 10) {
            Image(systemName: "location.fill").foregroundStyle(directory.directoryURL == nil ? ZTransferColors.accentOrange : .green)
            VStack(alignment: .leading, spacing: 3) {
                Text(AppLocalized.resource("transfer_directory")).zTransferText(size: ZTransferMetrics.caption, weight: .semibold)
                Text(directory.directoryURL?.lastPathComponent ?? AppLocalized.resource(
                    directoryAttentionActive ? "dir_please_set" : "dir_not_set"
                ))
                .zTransferText(size: ZTransferMetrics.caption,
                               weight: directoryAttentionActive ? .bold : .regular)
                .foregroundStyle(directory.directoryURL == nil
                                 ? ZTransferColors.accentOrange : ZTransferColors.secondaryText)
                .lineLimit(1)
            }
            Spacer()
            Button { showingPicker = true } label: {
                Text(directory.directoryURL == nil ? AppLocalized.resource("choose_directory") : AppLocalized.resource("change_directory"))
                    .zTransferText(size: ZTransferMetrics.caption, weight: .semibold)
                    .lineLimit(1)
                    .padding(.horizontal, 12)
                    .frame(height: 30)
            }
            .buttonStyle(ZTransferGlassButtonStyle(cornerRadius: 12, panel: true))
        }
    }

    private var destinationWheel: some View {
        DetentWheel(
            label: AppLocalized.resource("transfer_save_destination"),
            options: TransferSaveDestination.allCases,
            selected: saveDestination,
            optionLabel: { destination in
                switch destination {
                case .photoLibrary: return AppLocalized.resource("transfer_save_photo_library")
                case .folder: return AppLocalized.resource("transfer_save_folder")
                }
            },
            onCommit: { destination in
                destination.save()
                saveDestinationRaw = destination.rawValue
            },
            rowHeight: 18,
            wheelHeight: 50,
            optionFontSize: 14,
            accentColor: saveDestination == .photoLibrary ? ZTransferColors.accentBlue : ZTransferColors.statusWaiting,
            labelColor: saveDestination == .photoLibrary ? nil : ZTransferColors.primaryText,
            emphasized: saveDestination == .photoLibrary,
            onDetent: { ZTransferHaptics.shared.play(.selection) }
        )
        .frame(maxWidth: .infinity)
        .accessibilityIdentifier("settings-transfer-destination")
    }

    private var directoryAttentionActive: Bool {
        requestTransferDirectoryAttention && saveDestination == .folder && directory.directoryURL == nil
    }

    /// Android's StorageModeWheel: unified, by day, and by type are one
    /// persisted three-detent choice, not a pair of unrelated booleans.
    private var storageModeWheel: some View {
        DetentWheel(
            label: AppLocalized.resource("storage_mode"),
            options: TransferStorageMode.allCases,
            selected: storageMode,
            optionLabel: { mode in
                switch mode {
                case .unified: return AppLocalized.resource("storage_mode_unified")
                case .byDay: return AppLocalized.resource("storage_mode_by_day")
                case .byType: return AppLocalized.resource("storage_mode_by_type")
                }
            },
            onCommit: { mode in
                mode.save()
                storageModeRaw = mode.rawValue
            },
            rowHeight: 18,
            wheelHeight: 50,
            enabled: directory.directoryURL != nil,
            optionFontSize: 14,
            accentColor: storageMode == .unified ? ZTransferColors.statusWaiting : ZTransferColors.accentBlue,
            labelColor: storageMode == .unified ? ZTransferColors.primaryText : nil,
            emphasized: storageMode != .unified,
            onDetent: { ZTransferHaptics.shared.play(.selection) }
        )
        .frame(maxWidth: .infinity)
    }

    /// Android AutoTransferSettingsWheel: same five detents, 50/18/14 metrics,
    /// release-to-commit gesture and global haptic preference as other wheels.
    private var autoTransferWheel: some View {
        let mode = AutoTransferMode.restored(autoTransferModeRaw, legacyEnabled: autoTransfer)
        return DetentWheel(
            label: AppLocalized.resource("auto_transfer_new_media"),
            options: AutoTransferMode.allCases,
            selected: mode,
            optionLabel: { value in
                switch value {
                case .off: return AppLocalized.resource("setting_off")
                case .all: return AppLocalized.resource("filter_all")
                case .jpg: return "JPG"
                case .raw: return "RAW"
                case .video: return AppLocalized.resource("auto_transfer_video")
                }
            },
            onCommit: { $0.save() },
            rowHeight: 18, wheelHeight: 50,
            enabled: saveDestination == .photoLibrary || directory.directoryURL != nil,
            optionFontSize: 14,
            accentColor: mode == .off ? ZTransferColors.statusWaiting : ZTransferColors.accentBlue,
            labelColor: mode == .off ? ZTransferColors.primaryText : nil,
            emphasized: mode != .off,
            onDetent: { ZTransferHaptics.shared.play(.selection) }
        )
        .frame(maxWidth: .infinity)
        .accessibilityIdentifier("settings-auto-transfer-mode")
    }

    private var listCard: some View {
        SettingsCard {
            HStack(spacing: 8) {
                DetentWheel(label: AppLocalized.resource("columns"), options: [2, 3, 4], selected: columns, optionLabel: String.init, onCommit: { columns = $0 }, rowHeight: 18, wheelHeight: 50).frame(maxWidth: .infinity)
                ToggleWheel(label: AppLocalized.resource("collapse_burst_photos"), isOn: $collapseBurst).frame(maxWidth: .infinity)
            }
            SettingsDivider()
            HStack(spacing: 8) {
                DetentWheel(label: AppLocalized.resource("photo_interaction"), options: [false, true], selected: tapToPreview, optionLabel: { $0 ? AppLocalized.resource("tap_preview_hold_transfer") : AppLocalized.resource("tap_transfer_hold_preview") }, onCommit: { tapToPreview = $0 }, rowHeight: 32, wheelHeight: 50, optionMaxLines: 2, optionFontSize: 13)
                    .frame(maxWidth: .infinity)
                DetentWheel(label: AppLocalized.resource("photo_loading_range"), options: PhotoLoadingRange.allCases,
                            selected: PhotoLoadingRange(days: photoLoadingRangeDays),
                            optionLabel: { $0 == .all ? AppLocalized.resource("filter_rating_range_all") : String(format: AppLocalized.resource("filter_rating_range_days"), $0.days) },
                            onCommit: { range in
                                photoLoadingRangeDays = range.days
                                onPhotoLoadingRangeChanged(range)
                            }, rowHeight: 32, wheelHeight: 50,
                            onDetent: { ZTransferHaptics.shared.play(.selection) })
                    .frame(maxWidth: .infinity)
            }
        }
    }

    private var appearanceCard: some View {
        SettingsCard {
            HStack(spacing: 8) {
                DetentWheel(label: AppLocalized.resource("light_dark_mode"), options: ["SYSTEM", "DARK", "LIGHT"], selected: themeMode, optionLabel: {
                    switch $0 {
                    case "DARK": return AppLocalized.resource("theme_dark")
                    case "LIGHT": return AppLocalized.resource("theme_light")
                    default: return AppLocalized.resource("theme_system")
                    }
                }, onCommit: { themeMode = $0 }, rowHeight: 16, wheelHeight: 42, optionFontSize: 13).frame(maxWidth: .infinity)
                DetentWheel(label: AppLocalized.resource("language"), labelGlobe: true, options: ["system", "en", "zh-Hans", "zh-Hant"], selected: appLanguage, optionLabel: { language in
                    switch language {
                    case "en": return "English"
                    case "zh-Hans": return AppLocalized.text("简体中文")
                    case "zh-Hant": return AppLocalized.text("繁體中文")
                    default: return AppLocalized.resource("language_system")
                    }
                }, onCommit: { appLanguage = $0; onClose?() }, rowHeight: 16, wheelHeight: 42, optionFontSize: 13).frame(maxWidth: .infinity)
                DetentWheel(label: AppLocalized.resource("button_style"), options: buttonSkinOptions, selected: visibleSkinPreset, optionLabel: {
                    switch $0 {
                    case "LIQUID_GLASS": return AppLocalized.resource("skin_liquid_glass")
                    case "WOOD": return AppLocalized.resource("skin_wood")
                    case "CAMERA_CONTROLS": return AppLocalized.resource("skin_camera_controls")
                    case "TITANIUM": return AppLocalized.resource("skin_titanium")
                    default: return AppLocalized.resource("skin_frosted_glass")
                    }
                }, onCommit: { skinPreset = $0 }, rowHeight: 16, wheelHeight: 42, optionFontSize: 13).frame(maxWidth: .infinity)
            }
            SettingsDivider()
            HStack(spacing: 8) {
                ToggleWheel(label: AppLocalized.resource("allow_landscape_orientation"), isOn: $allowLandscape, compact: true)
                ToggleWheel(label: AppLocalized.resource("haptic_feedback"), isOn: $haptics, isHapticsPreference: true, compact: true)
                ToggleWheel(label: AppLocalized.resource("keep_screen_on"), isOn: $keepScreenOn, compact: true)
            }
        }
    }

    @ViewBuilder
    private var photoEffectsCard: some View {
        let settings = effectivePhotoEffectsSettings(effectsStore.settings, isPro: entitlements.access.isPro)
        let filterName: String = {
            guard settings.photoFilterEnabled, let selection = settings.selectedFilter else {
                return AppLocalized.resource("photo_filter_off_option")
            }
            return Np3FilterCatalog.preset(id: selection.preset.id).map {
                AppLocalized.resource("photo_filter_builtin_\($0.legacyID)")
            } ?? selection.preset.name
        }()
        let filterIntensity: String? = settings.photoFilterEnabled
            ? settings.selectedFilter.map { "\($0.intensityPercent)%" }
            : nil
        let frameSummary = settings.photoFrameEnabled && settings.photoFrameBorderEnabled
            ? settings.photoFramePreset.displayName : AppLocalized.resource("photo_frame_off")
        let watermarkSummary: String = {
            guard settings.photoFrameEnabled, settings.watermark.enabled else { return AppLocalized.resource("photo_frame_no_watermark") }
            switch settings.watermark.content {
            case .text: return settings.watermark.displayText
            case .image: return AppLocalized.resource("photo_frame_image_watermark")
            }
        }()
        let colorSummaryIsLut = settings.photoFilterEnabled && settings.colorEffectModule == .lut
        VStack(spacing: 8) {
            HStack(spacing: 0) {
                Button(action: showEffectsSettings) {
                    HStack {
                        Text(AppLocalized.resource("photo_effects"))
                            .zTransferTypography(.titleSmall, weight: .semibold)
                            .foregroundStyle(ZTransferColors.accentOrange)
                        Spacer()
                    }.contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("photo-effects-open-editor")
                PhotoEffectsMasterSwitch(checked: effectsStore.isEnabled, onCheckedChange: effectsStore.setEnabled)
                Button(action: showEffectsSettings) {
                    Image(systemName: "chevron.right")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(ZTransferColors.secondaryText)
                        .frame(width: 20, height: 20)
                }
                .buttonStyle(.plain)
                .padding(.leading, 8)
                .accessibilityLabel(AppLocalized.resource("photo_effects_open_editor"))
            }
            Divider().overlay(ZTransferColors.primaryText.opacity(0.10))
            Button(action: showEffectsSettings) {
              HStack(alignment: .top, spacing: 8) {
                PhotoEffectsSummaryTile(
                    accent: colorSummaryIsLut ? ZTransferColors.photoLUTAccent : ZTransferColors.accentBlue,
                    title: colorSummaryIsLut ? "LUT" : AppLocalized.resource("photo_filter"),
                    values: [filterName] + (filterIntensity.map { [$0] } ?? []) + (settings.photoGrain.isEnabled ? [
                        AppLocalized.formattedResource("photo_grain_intensity_summary", ["%1$s": AppLocalized.resource(settings.photoGrain.style.localizationKey), "%2$d": String(settings.photoGrain.normalizedIntensity)]).replacingOccurrences(of: "%%", with: "%")
                    ] : [])
                )
                PhotoEffectsSummaryTile(
                    accent: ZTransferColors.accentBlue,
                    title: AppLocalized.resource("photo_frame_and_watermark_short"),
                    values: [
                        AppLocalized.formattedResource("photo_frame_summary_line", ["%1$s": frameSummary]),
                        AppLocalized.formattedResource("photo_watermark_summary_line", ["%1$s": watermarkSummary])
                    ]
                )
              }
              .fixedSize(horizontal: false, vertical: true)
            }.buttonStyle(.plain)
             .accessibilityIdentifier("photo-effects-summary")
        }
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 14).fill(ZTransferColors.primaryText.opacity(0.04)))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous)
            .stroke(ZTransferColors.accentOrange.opacity(effectsStore.isEnabled && settings.hasEffect ? 0.56 : 0.30), lineWidth: 1.2))
        .background { Button(action: showEffectsSettings) { Color.clear }.buttonStyle(.plain) }
    }

    // User-requested build marker belongs only to the settings version plaque.
    private var versionPlaqueText: String {
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "2.02"
        #if DEBUG
        return AppLocalized.versionText(version + "-D")
        #else
        return AppLocalized.versionText(version)
        #endif
    }

    private var footer: some View {
        ViewThatFits(in: .horizontal) {
            footerRow(compact: false)
            footerRow(compact: true)
        }
        .frame(minWidth: 0, maxWidth: .infinity)
        #if DEBUG
        .overlay(alignment: .bottom) {
            if revertedHintVisible {
                Text(AppLocalized.resource("revert_free"))
                    .font(.system(size: 12, weight: .medium))
                    .padding(.horizontal, 12).padding(.vertical, 8)
                    .background(ZTransferHintSurface(cornerRadius: 18))
                    .allowsHitTesting(false)
            }
        }
        .task(id: revertedHintNonce) {
            guard revertedHintVisible else { return }
            do { try await Task.sleep(for: .milliseconds(1800)) }
            catch { return }
            revertedHintVisible = false
        }
        #endif
        .alert(AppLocalized.formattedResource("feedback_qq_copied", ["%1$s": "953000922"]), isPresented: $feedbackHint) { Button(AppLocalized.resource("cd_close"), role: .cancel) {} }
    }

    private func footerRow(compact: Bool) -> some View {
        HStack(spacing: compact ? 2 : 6) {
            VersionPlaque(text: versionPlaqueText, horizontalPadding: compact ? 4 : 8, dotSpacing: compact ? 3 : 5)
                .fixedSize(horizontal: true, vertical: false)
                #if DEBUG
                .background(GeometryReader { proxy in
                    Color.clear.preference(key: SettingsFooterFramesPreferenceKey.self,
                                           value: ["version": proxy.frame(in: .named("settings-panel"))])
                })
                .contentShape(Rectangle())
                .onTapGesture(perform: handleVersionTap)
                #endif
            Spacer(minLength: compact ? 0 : 4)
            SettingsFooterButton(
                AppLocalized.resource(updateCenter.isCheckingManually ? "checking_update" : "check_update"),
                compact: compact,
                action: handleCheckUpdateTap
            )
            .disabled(updateCenter.isCheckingManually)
            .fixedSize(horizontal: true, vertical: false)
            .accessibilityIdentifier("settings-check-update")
            #if DEBUG
            .background(GeometryReader { proxy in
                Color.clear.preference(key: SettingsFooterFramesPreferenceKey.self,
                                       value: ["update": proxy.frame(in: .named("settings-panel"))])
            })
            #endif
            // User-approved iOS addition (2026-10-21): always one row to the
            // left of feedback. Narrow layouts reduce gaps/padding, not text.
            AppLegalLinks(compactSpacing: compact)
                .fixedSize(horizontal: true, vertical: false)
                #if DEBUG
                .background(GeometryReader { proxy in
                    Color.clear.preference(key: SettingsFooterFramesPreferenceKey.self,
                                           value: ["legal": proxy.frame(in: .named("settings-panel"))])
                })
                #endif
            SettingsFooterButton(AppLocalized.resource("feedback"), compact: compact) {
                UIPasteboard.general.string = "953000922"; feedbackHint = true
            }
            .fixedSize(horizontal: true, vertical: false)
            .accessibilityIdentifier("settings-feedback")
            #if DEBUG
            .background(GeometryReader { proxy in
                Color.clear.preference(key: SettingsFooterFramesPreferenceKey.self,
                                       value: ["feedback": proxy.frame(in: .named("settings-panel"))])
            })
            #endif
        }
    }

    static func manualUpdateHintResource(for verdict: AppStoreUpdateVerdict) -> String? {
        switch verdict {
        case .newer: nil
        case .current: "update_latest"
        case .unavailable: "update_check_failed"
        }
    }

    private func handleCheckUpdateTap() {
        guard !updateCenter.isCheckingManually else { return }
        updateCheckTask?.cancel()
        updateCheckTask = Task { @MainActor in
            let verdict = await updateCenter.checkManually()
            guard !Task.isCancelled, !dismissalRequested else { return }
            if let resource = Self.manualUpdateHintResource(for: verdict) {
                effectsHint = .init(resource: resource)
            }
        }
    }

    #if DEBUG
    /// Android SettingsScreen: seven taps, each gap strictly below 1500 ms.
    /// Only local simulated ownership is cleared; StoreKit grants and usage stay intact.
    private func handleVersionTap() {
        let now = ProcessInfo.processInfo.systemUptime
        versionTaps = lastVersionTapAt.map { now - $0 < 1.5 } == true ? versionTaps + 1 : 1
        lastVersionTapAt = now
        guard versionTaps >= 7, entitlements.entitlement.isPro(),
              entitlements.developmentPurchase != nil else { return }
        versionTaps = 0
        entitlements.endSimulatedPurchase()
        if !entitlements.entitlement.isPro() {
            revertedHintVisible = true
            revertedHintNonce += 1
        }
    }
    #endif

    private func dismissHelp() {
        showingHelp = false
    }

    private func dismissEffectsHelp() {
        showingEffectsHelp = false
    }
}

private struct PhotoEffectsSummaryTile: View {
    let accent: Color
    let title: String
    let values: [String]

    var body: some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(title)
                .zTransferTypography(.labelSmall, weight: .semibold)
                .foregroundStyle(accent)
                .lineLimit(1)
                .padding(.bottom, 2)
            ForEach(Array(values.enumerated()), id: \.offset) { _, value in
                Text(value)
                    .zTransferTypography(.bodySmall, weight: .regular)
                    .foregroundStyle(ZTransferColors.secondaryText)
                    .lineLimit(2)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(.horizontal, 9)
        .padding(.vertical, 7)
        .background(accent.opacity(0.07), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous)
            .stroke(accent.opacity(0.18), lineWidth: 1))
    }
}


/// StoreKit changes are observed only while this guide is visible.
private struct SettingsHelpBubble: View {
    let anchor: Anchor<CGRect>
    let showEffects: Bool
    let close: () -> Void
    @ObservedObject private var access = PremiumEntitlementStore.shared
    @ObservedObject private var purchases = StoreKitPurchaseStore.shared
    var body: some View {
        TipGuideBubble(anchor: anchor, titleKey: "settings_help_title",
            sections: TipGuides.settings(showEffects: showEffects, isPro: access.access.isPro,
                showManagement: PremiumSettingsActions.showsManagement(access: access, purchases: purchases),
                managementTitleKey: PremiumSettingsActions.managementTitleKey(for: access.entitlement)),
            introductionKey: "settings_help_wheels", alignLeading: true, close: close)
    }
}

extension PhotoFramePreset {
    var displayName: String {
        switch self {
        case .mist: return AppLocalized.resource("photo_frame_mist"); case .cinema: return AppLocalized.resource("photo_frame_cinema"); case .minimal: return AppLocalized.resource("photo_frame_minimal"); case .frosted: return AppLocalized.resource("photo_frame_frosted"); case .plaque: return AppLocalized.resource("photo_frame_plaque"); case .immersive: return AppLocalized.resource("photo_frame_immersive"); case .brandInset: return AppLocalized.resource("photo_frame_brand_inset"); case .brandGallery: return AppLocalized.resource("photo_frame_brand_gallery"); case .classicSignature: return AppLocalized.resource("photo_frame_classic_signature"); case .galleryMat: return AppLocalized.resource("photo_frame_gallery_mat"); case .colorArchive: return AppLocalized.resource("photo_frame_color_archive"); case .filmGallery: return AppLocalized.resource("photo_frame_film_gallery"); case .filmEdge: return AppLocalized.resource("photo_frame_film_edge"); case .filmNegative: return AppLocalized.resource("photo_frame_film_negative"); case .parameterPoster: return AppLocalized.resource("photo_frame_parameter_poster")
        }
    }
}

/// Android SettingsScreen's two 180/280ms prompts and 220ms settle.
/// Local state keeps these finite visual updates out of the complete form.
struct SettingsDirectoryAttentionCard<Content: View>: View {
    let borderColor: Color
    let active: Bool
    @ViewBuilder let content: Content
    @State private var progress: CGFloat = 0
    #if DEBUG
    var didRender: ((CGFloat) -> Void)?
    #endif
    var body: some View {
        #if DEBUG
        let _ = didRender?(progress)
        #endif
        SettingsCard(borderColor: borderColor,
                     attentionColor: active ? ZTransferColors.accentOrange : nil,
                     attentionProgress: progress) { content }
            .scaleEffect(1 + progress * 0.008)
            .task(id: active) {
                guard active else {
                    progress = 0
                    return
                }
                progress = 0.25
                for _ in 0..<2 {
                    withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.18)) {
                        progress = 1
                    }
                    try? await Task.sleep(nanoseconds: 180_000_000)
                    guard !Task.isCancelled else { return }
                    withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.28)) {
                        progress = 0.32
                    }
                    try? await Task.sleep(nanoseconds: 280_000_000)
                    guard !Task.isCancelled else { return }
                }
                withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.22)) {
                    progress = 0.55
                }
            }
    }
}

private struct SettingsCard<Content: View>: View {
    @Environment(\.colorScheme) private var scheme
    var borderColor: Color?
    var attentionColor: Color?
    var attentionProgress: CGFloat = 0
    @ViewBuilder let content: Content
    var body: some View {
        // Materialize the builder as one vertical group before applying the
        // surface. Without this wrapper SwiftUI can propagate the background
        // proposal to tuple children, making each divider look like a second
        // empty rounded card in the popup.
        VStack(spacing: 0) { content }
            .padding(12)
            .background(RoundedRectangle(cornerRadius: 14).fill(ZTransferColors.primaryText.opacity(0.04)))
            .overlay(RoundedRectangle(cornerRadius: 14)
                .strokeBorder(borderColor ?? (scheme == .dark ? .white.opacity(0.15) : .black.opacity(0.10)), lineWidth: 1)
                .animation(ZTransferMotion.inlineExpansion, value: borderColor))
            .overlay {
                if let attentionColor {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .stroke(attentionColor.opacity(0.18 + 0.62 * attentionProgress), lineWidth: 1.5)
                        .shadow(color: attentionColor.opacity(0.28 * attentionProgress), radius: 8)
                }
            }
    }
}

private struct ToggleWheel: View {
    let label: String
    @Binding var isOn: Bool
    var disabled = false
    var isHapticsPreference = false
    var compact = false
    var labelColor: Color? = nil
    var body: some View {
        DetentWheel(
            label: label,
            options: [false, true],
            selected: isOn,
            optionLabel: { AppLocalized.settingState($0) },
            onCommit: { isOn = $0 },
            rowHeight: compact ? 16 : 18,
            wheelHeight: compact ? 42 : 50,
            enabled: !disabled,
            optionFontSize: compact ? 13 : 14,
            accentColor: isOn ? ZTransferColors.accentBlue : ZTransferColors.statusWaiting,
            labelColor: labelColor ?? (isOn ? nil : ZTransferColors.primaryText),
            emphasized: isOn,
            onDetent: { ZTransferHaptics.shared.play(.toggle, isPreferenceToggle: isHapticsPreference) },
        )
        .frame(maxWidth: .infinity)
    }
}

private struct SettingsDivider: View {
    var body: some View {
        Divider()
            .overlay(ZTransferColors.primaryText.opacity(0.10))
            .padding(.vertical, 8)
    }
}

private struct SettingsTransferWheelRow<Leading: View, Middle: View, Trailing: View>: View {
    let showLeading: Bool
    let spacing: CGFloat
    let leading: Leading
    let middle: Middle
    let trailing: Trailing
    @State private var mounted: Bool
    @State private var progress: CGFloat
    @State private var opacity: Double

    init(showLeading: Bool, spacing: CGFloat = 8,
         @ViewBuilder leading: () -> Leading,
         @ViewBuilder middle: () -> Middle,
         @ViewBuilder trailing: () -> Trailing) {
        self.showLeading = showLeading
        self.spacing = spacing
        self.leading = leading()
        self.middle = middle()
        self.trailing = trailing()
        _mounted = State(initialValue: showLeading)
        _progress = State(initialValue: showLeading ? 1 : 0)
        _opacity = State(initialValue: showLeading ? 1 : 0)
    }

    var body: some View {
        SettingsTransferWheelRowAnimated(
            progress: progress,
            spacing: spacing,
            leadingMounted: mounted || showLeading,
            leadingInteractive: showLeading,
            leadingOpacity: opacity,
            leading: leading,
            middle: middle,
            trailing: trailing
        )
        .onChange(of: showLeading) { visible in
            if visible { mounted = true }
            withAnimation(ZTransferMotion.inlineExpansion) { progress = visible ? 1 : 0 }
            withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.2)) { opacity = visible ? 1 : 0 }
        }
        .task(id: showLeading) {
            guard !showLeading, mounted else { return }
            do { try await Task.sleep(for: .milliseconds(240)) } catch { return }
            guard !Task.isCancelled else { return }
            mounted = false
        }
    }
}

private struct SettingsTransferWheelRowAnimated<Leading: View, Middle: View, Trailing: View>: View, Animatable {
    var progress: CGFloat
    let spacing: CGFloat
    let leadingMounted: Bool
    let leadingInteractive: Bool
    var leadingOpacity: Double
    let leading: Leading
    let middle: Middle
    let trailing: Trailing

    nonisolated var animatableData: AnimatablePair<CGFloat, Double> {
        get { AnimatablePair(progress, leadingOpacity) }
        set { progress = newValue.first; leadingOpacity = newValue.second }
    }

    var body: some View {
        let clamped = min(1, max(0, progress))
        SettingsTransferWheelRowLayout(leadingProgress: clamped, spacing: spacing) {
            if leadingMounted {
                leading
                    .mask(alignment: .leading) {
                        Rectangle().scaleEffect(x: max(0.0001, clamped), y: 1, anchor: .leading)
                    }
                    .opacity(min(1, max(0, leadingOpacity)))
                    .allowsHitTesting(leadingInteractive)
                    .accessibilityHidden(!leadingInteractive)
            }
            middle
            trailing
        }
    }
}

/// Smoothly interpolates the transfer wheel row between 2 equal wheels
/// (photo library) and 3 equal wheels (selected folder). The leading wheel
/// keeps its full 1/3 width while masked so its label never squashes or wraps.
struct SettingsTransferWheelRowLayout: Layout {
    var leadingProgress: CGFloat
    var spacing: CGFloat = 8

    struct Metrics: Equatable {
        let origins: [CGFloat]
        let widths: [CGFloat]
    }

    func rowMetrics(totalWidth: CGFloat, count: Int) -> Metrics {
        let p = min(1, max(0, leadingProgress))
        if count == 3 {
            let slot3 = max(0, (totalWidth - 2 * spacing) / 3)
            let visibleLeading = slot3 * p
            let leadingGap = spacing * p
            let otherWidth = max(0, (totalWidth - visibleLeading - leadingGap - spacing) / 2)
            let middleX = visibleLeading + leadingGap
            let trailingX = middleX + otherWidth + spacing
            return Metrics(
                origins: [0, middleX, trailingX],
                widths: [slot3, otherWidth, otherWidth]
            )
        }
        let gaps = CGFloat(max(0, count - 1)) * spacing
        let itemWidth = count > 0 ? max(0, (totalWidth - gaps) / CGFloat(count)) : 0
        let origins = (0..<count).map { CGFloat($0) * (itemWidth + spacing) }
        return Metrics(origins: origins, widths: Array(repeating: itemWidth, count: count))
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard !subviews.isEmpty else { return .zero }
        let width = proposal.width ?? subviews.reduce(CGFloat(max(0, subviews.count - 1)) * spacing) {
            $0 + $1.sizeThatFits(.unspecified).width
        }
        let metrics = rowMetrics(totalWidth: max(0, width), count: subviews.count)
        let maxHeight = subviews.enumerated().reduce(CGFloat(0)) { current, item in
            let subviewWidth = item.offset < metrics.widths.count ? metrics.widths[item.offset] : 0
            let size = item.element.sizeThatFits(ProposedViewSize(width: subviewWidth, height: proposal.height))
            return max(current, size.height)
        }
        return CGSize(width: width, height: maxHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard !subviews.isEmpty else { return }
        let metrics = rowMetrics(totalWidth: max(0, bounds.width), count: subviews.count)
        for (index, subview) in subviews.enumerated() where index < metrics.origins.count {
            let x = bounds.minX + metrics.origins[index]
            subview.place(
                at: CGPoint(x: x, y: bounds.minY),
                anchor: .topLeading,
                proposal: ProposedViewSize(width: metrics.widths[index], height: bounds.height)
            )
        }
    }
}

private struct SettingsFooterButton: View {
    let title: String
    var compact = false
    let action: () -> Void
    init(_ title: String, compact: Bool = false, action: @escaping () -> Void) {
        self.title = title
        self.compact = compact
        self.action = action
    }
    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: compact ? 11 : ZTransferTypography.labelMedium.size, weight: .medium))
                .foregroundStyle(ZTransferColors.primaryText)
                .lineLimit(1)
                .padding(.horizontal, compact ? 4 : 10)
                .frame(height: 28)
        }
        .buttonStyle(ZTransferGlassButtonStyle(cornerRadius: 14))
    }
}

private struct VersionPlaque: View {
    let text: String
    var horizontalPadding: CGFloat = 8
    var dotSpacing: CGFloat = 5
    var body: some View {
        HStack(spacing: dotSpacing) {
            Circle().fill(ZTransferColors.secondaryText.opacity(0.42)).frame(width: 3, height: 3)
            Text(text).zTransferTypography(.labelSmall, weight: .medium)
                .foregroundStyle(ZTransferColors.secondaryText.opacity(0.82))
                .lineLimit(1)
            Circle().fill(ZTransferColors.secondaryText.opacity(0.42)).frame(width: 3, height: 3)
        }
        .padding(.horizontal, horizontalPadding)
        .padding(.vertical, 5)
        .background(ZTransferColors.primaryText.opacity(0.035), in: RoundedRectangle(cornerRadius: 7, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 7, style: .continuous).stroke(ZTransferColors.primaryText.opacity(0.10), lineWidth: 1))
    }
}
