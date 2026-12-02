import SwiftUI

/// Android SettingsOverlay/AnchorPopup equivalent. It lives in the presenting
/// view's hierarchy so the page remains visible beneath the panel.
struct SettingsPopupOverlay: View {
    @Binding var isPresented: Bool
    let showPhotoEffectsEntry: Bool
    let effectsStore: PhotoEffectsStore
    let directory: DirectoryAccessStore
    let anchor: Anchor<CGRect>
    let requestTransferDirectoryAttention: Bool
    let effectPreviewSource: UIImage?
    let effectPreviewExif: PhotoExif?
    let effectPreviewSourceName: String
    let onEffectPreviewRequested: () -> Void
    let onPhotoLoadingRangeChanged: (PhotoLoadingRange) -> Void

    let onDismissed: () -> Void
    let effectsOnly: Bool
    let effectPreviewInitialRotationQuarterTurns: Int

    init(isPresented: Binding<Bool>, showPhotoEffectsEntry: Bool, effectsStore: PhotoEffectsStore,
         directory: DirectoryAccessStore, anchor: Anchor<CGRect>,
         requestTransferDirectoryAttention: Bool = false, effectPreviewSource: UIImage? = nil,
         effectPreviewExif: PhotoExif? = nil, effectPreviewSourceName: String = "", onEffectPreviewRequested: @escaping () -> Void = {},
         onPhotoLoadingRangeChanged: @escaping (PhotoLoadingRange) -> Void = { _ in },
         effectsOnly: Bool = false, effectPreviewInitialRotationQuarterTurns: Int = 0,
         photoFilterSession: PhotoFilterEditorSession? = nil,
         onDismissed: @escaping () -> Void = {}) {
        _photoFilterLifetime = StateObject(wrappedValue: photoFilterSession.map(PhotoFilterEditorLifetime.init)
            ?? PhotoFilterEditorLifetime(store: effectsStore.np3Store, role: .transfer))
        _isPresented = isPresented
        self.showPhotoEffectsEntry = showPhotoEffectsEntry
        self.effectsStore = effectsStore
        self.directory = directory
        self.anchor = anchor
        self.requestTransferDirectoryAttention = requestTransferDirectoryAttention
        self.effectPreviewSource = effectPreviewSource
        self.effectPreviewExif = effectPreviewExif
        self.effectPreviewSourceName = effectPreviewSourceName
        self.onEffectPreviewRequested = onEffectPreviewRequested
        self.onPhotoLoadingRangeChanged = onPhotoLoadingRangeChanged
        self.onDismissed = onDismissed
        self.effectsOnly = effectsOnly
        self.effectPreviewInitialRotationQuarterTurns = effectPreviewInitialRotationQuarterTurns
    }

    @State private var effectsDraft = PhotoEffectsSettings()
    @StateObject private var photoLUTLifetime = PhotoLUTEditorLifetime(role: .camera)
    private var photoLUTEditor: PhotoLUTEditorState { photoLUTLifetime.editor }
    @StateObject private var photoFilterLifetime: PhotoFilterEditorLifetime
    private var photoFilterSession: PhotoFilterEditorSession { photoFilterLifetime.session }
    @State private var effectsHint: PhotoEffectsHint?
    @State private var panelHeight = SettingsPanelHeight()
    @State private var heightMeasured = false
    @State private var presentationID = 0
    @State private var showingPremium = false
    @State private var backdropProgress = SettingsBackdropProgress()
    @State private var panelVisible = false
    @State private var showingEffectsPage = false
    // The overlay observes launch membership. Its owner only retains lifetime,
    // so starting/finishing a firework does not rebuild the settings/editor tree.
    @State private var fireworks = PremiumFireworks()

    var body: some View {
        GeometryReader { safeViewport in
            popup(in: safeViewport.frame(in: .global))
        }
        .photoEffectsExpandedPresentation()
        .zIndex(100)
        .photoEffectsHint($effectsHint, duration: 1.8, multilineDuration: 3.6)
        .onDisappear { photoFilterSession.end() }
        .onChange(of: effectsDraft) { value in
            effectsStore.persistEditorPreferences(from: value)
        }
    }

    private func popup(in safeViewport: CGRect) -> some View {
        GeometryReader { proxy in
            let measuringPresentation = presentationID
            let layout = AdaptiveLayoutMetrics(size: proxy.size)
            let localAnchor = proxy[anchor]
            let inEffectsPage = effectsOnly || showingEffectsPage
            let maxWidth = inEffectsPage ? layout.settingsEffectsMaxWidth : layout.settingsMainMaxWidth
            let panelWidth = min(max(1, proxy.size.width - 24), maxWidth)
            let panelLeft = max(12, (proxy.size.width - panelWidth) / 2)
            // Read the safe viewport BEFORE expanding the backdrop to the
            // status bar. The expanded proxy reports a zero top inset.
            // Android effectsOnly: statusBarsPadding + 8dp, not toolbar bottom.
            let safeTop = max(0, safeViewport.minY - proxy.frame(in: .global).minY)
            let panelTop = effectsOnly
                ? max(safeTop + 8, layout.isLandscape ? 14 : 8)
                : localAnchor.maxY + 8
            // The geometry already excludes the bottom safe area (including
            // the keyboard). Add a gap only when no system inset provides one;
            // subtracting that inset again would collapse the editor twice.
            let bottomGap: CGFloat = effectsOnly ? 8 : (proxy.safeAreaInsets.bottom > 0 ? 0 : 12)
            let availableHeight = max(1, proxy.size.height - panelTop - bottomGap)
            let sourceAnchor = GeniePopupMotion.attachmentAnchor(
                for: localAnchor, cornerRadius: 22
            ).offsetBy(dx: -panelLeft, dy: -panelTop)
            let fillsViewport = effectsOnly || (inEffectsPage && layout.usesSideBySideEffectsLayout)
            ZStack(alignment: .topLeading) {
                // AnchorPopup dims the page with the same rendered progress
                // as the complete panel and consumes drags outside it.
                SettingsBackdrop(progress: backdropProgress, onDismiss: close)

                GeniePopupPanel(
                    content: SettingsView(
                        showPhotoEffectsEntry: showPhotoEffectsEntry,
                        effectsStore: effectsStore,
                        directory: directory,
                        effectsDraft: $effectsDraft,
                        effectsHint: $effectsHint,
                        dismissalRequested: !isPresented,
                        photoLUTEditor: photoLUTEditor, photoFilterSession: photoFilterSession,
                        popupMotionPaused: !isPresented || showingPremium,
                        effectsOnly: effectsOnly,
                        effectPreviewInitialRotationQuarterTurns: effectPreviewInitialRotationQuarterTurns,
                        requestTransferDirectoryAttention: requestTransferDirectoryAttention,
                        effectPreviewSource: effectPreviewSource,
                        effectPreviewExif: effectPreviewExif, effectPreviewSourceName: effectPreviewSourceName,
                        onEffectPreviewRequested: onEffectPreviewRequested,
                        onPhotoLoadingRangeChanged: onPhotoLoadingRangeChanged,
                        onContentHeightChange: { height in
                            // A retired page can deliver a late preference when
                            // reopening. Only the current presentation may size it.
                            guard measuringPresentation == presentationID else { return }
                            panelHeight.update(height)
                            if !heightMeasured { heightMeasured = true }
                        },
                        onEffectsPageChanged: { active in
                            if showingEffectsPage != active { showingEffectsPage = active }
                        },
                        onShowPremium: { showingPremium = true },
                        onPlayFireworks: { fireworks.launch() },
                        onClose: { close() }
                    )
                    .id(presentationID),
                    trigger: .settings,
                    // Lay out the complete scroll column while hidden. Its
                    // measured height must exist before the first visible frame.
                    targetProgress: isPresented && heightMeasured ? 1 : 0,
                    anchorX: sourceAnchor.midX / max(1, panelWidth),
                    anchorWidth: sourceAnchor.width / max(1, panelWidth),
                    anchorGap: max(0, -sourceAnchor.maxY),
                    fillsProposedSize: true,
                    gentleMotion: effectsOnly,
                    gentleAnchorY: min(1, max(0, (localAnchor.midY - panelTop) / availableHeight)),
                    onSettled: { if $0 == 0 && !isPresented { onDismissed() } },
                    onProgress: {
                        backdropProgress.value = $0
                        if panelVisible != ($0 > 0) { panelVisible = $0 > 0 }
                    }
                )
                .frame(width: panelWidth)
                // Natural whole-page height, capped by the available viewport.
                // The provisional full height is never used by the animation.
                .modifier(SettingsPanelHeightModifier(height: panelHeight, availableHeight: availableHeight,
                                                      fillsViewport: fillsViewport))
                .padding(.leading, panelLeft)
                .padding(.top, panelTop)
                .allowsHitTesting(!showingPremium)
                PhotoLUTChooserPresentation(editor: photoLUTEditor, draft: $effectsDraft)
                PhotoNP3ChooserPresentation(session: photoFilterSession, draft: $effectsDraft)
                AndroidDialogPresentation(isPresented: showingPremium) {
                    PremiumPurchaseView(onClose: { showingPremium = false },
                                        onCelebrate: { fireworks.launch() })
                }
                PremiumFireworksOverlay(state: fireworks)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background { if isPresented || panelVisible { PopupDragBoundary() } }
            // The backdrop consumes outside drags; PopupDragBoundary blocks
            // the page pager. A drag on this whole ancestor competes with the
            // wheel/scroll recognizers inside the separate Genie hosting view.
            .allowsHitTesting(isPresented || panelVisible)
            .onAppear { if isPresented { beginPresentation() } }
            .onChange(of: isPresented) { presented in
                if presented {
                    beginPresentation()
                } else {
                    showingPremium = false
                    showingEffectsPage = effectsOnly
                    photoLUTEditor.close()
                    photoFilterSession.end()
                    effectsHint = nil
                }
            }
        }
        // Android WatermarkTextField brings the focused editor into view.
        // Keep the popup anchored below the toolbar, but let its scroll view
        // shrink above the keyboard so the text stays visible while editing.
        .ignoresSafeArea(.container, edges: [.top, .leading, .trailing])
    }

    private func beginPresentation() {
        photoLUTEditor.resetForPresentation()
        let stored = effectsStore.beginDraft()
        effectsDraft = effectsOnly ? photoEffectsEditorDraft(stored) : stored
        let filterVisible = PhotoColorEffectEditorVisibility(settings: effectsDraft, isPro: PremiumEntitlementStore.shared.access.isPro).filter
        photoFilterSession.begin(draft: $effectsDraft, active: effectsOnly && filterVisible) { [photoLUTEditor] in
            photoLUTEditor.cancelPending(); photoLUTEditor.store.select(nil)
        }
        effectsHint = nil
        panelHeight.reset()
        heightMeasured = false
        presentationID &+= 1
    }

    private func close() {
        guard isPresented else { return }
        isPresented = false
    }
}

/// Module transitions report their actual interpolated height. Observe that
/// at the frame alone, rather than rebuilding the preview and editor each tick.
@MainActor
private final class SettingsPanelHeight: ObservableObject {
    @Published private(set) var value: CGFloat?
    func update(_ height: CGFloat) {
        guard height.isFinite, height > 0, value != height else { return }
        value = height
    }
    func reset() { value = nil }
}

private struct SettingsPanelHeightModifier: ViewModifier {
    @ObservedObject var height: SettingsPanelHeight
    let availableHeight: CGFloat
    let fillsViewport: Bool
    func body(content: Content) -> some View {
        content.frame(height: fillsViewport ? availableHeight : min(height.value ?? availableHeight, availableHeight),
                      alignment: .top)
    }
}

/// Only the backdrop subscribes to display frames; the settings hierarchy is
/// not rebuilt each tick while its recorded layer is expanding/collapsing.
@MainActor
private final class SettingsBackdropProgress: ObservableObject {
    @Published var value: CGFloat = 0
}

private struct SettingsBackdrop: View {
    @ObservedObject var progress: SettingsBackdropProgress
    @Environment(\.colorScheme) private var scheme
    let onDismiss: () -> Void
    var body: some View {
        Color.black.opacity((scheme == .dark ? 0.40 : 0.32) * progress.value)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .ignoresSafeArea()
            .contentShape(Rectangle())
            .onTapGesture(perform: onDismiss)
            .gesture(DragGesture(minimumDistance: 1).onChanged { _ in })
    }
}
