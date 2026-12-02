import SwiftUI
import UIKit

/// HomeScreen.kt: measurements use the space inside the system bars. The GPS
/// detail is an overflow layer so expanding it never moves either card or the
/// bottom workbench entry.
struct ConnectionPage: View {
    #if DEBUG
    var didRender: (() -> Void)?
    #endif
    @ObservedObject var model: ConnectionViewModel
    let effectsStore: PhotoEffectsStore
    let gpsCoordinator: GPSCoordinator
    @StateObject private var gps: GPSEnabledObservation
    let directory: DirectoryAccessStore
    let celebrationStart: Date?
    let onOpenWorkspace: () -> Void
    @Binding var gpsPanelPresented: Bool
    @State private var gpsPanelVisible = false
    @State private var showSettings = false
    @State private var showSTAReset = false
    @State private var showGPSReset = false
    @State private var showSTATips = false
    @State private var tipsWirelessMode: WirelessMode = .sta
    @AppStorage("sta_connection_help_viewed") private var staHelpViewed = false
    @AppStorage("ap_connection_help_viewed") private var apHelpViewed = false
    @AppStorage("app_language") private var appLanguage = "system"
    @State private var attentionOrigin = Date()
    @State private var connectionHint: PhotoEffectsHint?

    init(model: ConnectionViewModel, effectsStore: PhotoEffectsStore,
         gpsCoordinator: GPSCoordinator, directory: DirectoryAccessStore,
         celebrationStart: Date?, onOpenWorkspace: @escaping () -> Void,
         gpsPanelPresented: Binding<Bool>) {
        self.model = model; self.effectsStore = effectsStore
        self.gpsCoordinator = gpsCoordinator; self.directory = directory
        self.celebrationStart = celebrationStart; self.onOpenWorkspace = onOpenWorkspace
        _gpsPanelPresented = gpsPanelPresented
        _gps = StateObject(wrappedValue: GPSEnabledObservation(gpsCoordinator))
    }

    var body: some View {
        #if DEBUG
        let _ = didRender?()
        #endif
        pageBody()
    }

    @ViewBuilder
    private func pageBody() -> some View {
        ZStack {
            GeometryReader { proxy in
                let layout = ConnectionLayout(size: proxy.size)
                ZStack(alignment: .topLeading) {
                    ZTransferColors.background.ignoresSafeArea()
                    ConnectionSceneLayout(viewport: proxy.size, keepsGPSPanelAnchor: gpsPanelPresented || gpsPanelVisible) {
                        ConnectionMethodCard(
                            mode: .usb, state: model.state,
                            height: layout.usbHeight,
                            dimmed: gps.enabled,
                            attentionActive: model.cameraSession == nil && !gps.enabled,
                            attentionOrigin: attentionOrigin,
                            selected: model.cameraSession?.isUSB == true,
                            celebrationStart: celebrationStart,
                            previewPremiumCelebration: model.previewsPremiumConnectionAnimation)
                            .modifier(GPSBlockedConnectionCard(
                                blocked: gps.enabled,
                                onBlockedTap: showGPSConnectionBlockedHint
                            ))
                        ConnectionSceneFadeTimeline(start: celebrationStart) {
                            let gpsOpensAbove = AdaptiveLayoutMetrics(size: proxy.size).isCompactHeightLandscape
                            GPSConnectionControl(
                                coordinator: gpsCoordinator,
                                expanded: $gpsPanelPresented,
                                showingResetPairing: $showGPSReset,
                                availableHeight: gpsOpensAbove
                                    ? max(1, layout.gpsTop)
                                    : max(1, proxy.size.height - layout.gpsTop),
                                availableWidth: proxy.size.width,
                                entryWidth: layout.cardWidth,
                                reservesExpandedHeight: !gpsOpensAbove,
                                opensAbove: gpsOpensAbove,
                                onPanelVisibilityChanged: { gpsPanelVisible = $0 }
                            )
                        }
                        .zIndex(1)
                        ConnectionMethodCard(
                            mode: .wifi, state: model.state,
                            height: layout.wifiHeight,
                            dimmed: gps.enabled,
                            attentionActive: model.cameraSession == nil && !gps.enabled,
                            attentionOrigin: attentionOrigin,
                            selected: model.cameraSession != nil && model.cameraSession?.isUSB == false,
                            celebrationStart: celebrationStart,
                            previewPremiumCelebration: model.previewsPremiumConnectionAnimation,
                            onWirelessModeChanged: model.select(wirelessMode:),
                            onConnect: {
                                if !model.staBusy { ZTransferHaptics.shared.play(.action) }
                                model.handleSTAConnectTap()
                            },
                            onResetSTAPairing: { Task { await model.refreshSTAProfiles(); showSTAReset = true } },
                            onSTAHelpRequested: {
                                tipsWirelessMode = .sta
                                staHelpViewed = true
                                showSTATips = true
                            },
                            onAPHelpRequested: {
                                tipsWirelessMode = .ap
                                apHelpViewed = true
                                showSTATips = true
                            },
                            staHelpViewed: staHelpViewed,
                            apHelpViewed: apHelpViewed)
                            .frame(width: layout.cardWidth)
                            .modifier(GPSBlockedConnectionCard(
                                blocked: gps.enabled,
                                onBlockedTap: showGPSConnectionBlockedHint
                            ))
                        ConnectionSceneFadeTimeline(start: celebrationStart) {
                            HStack(spacing: 8) {
                                Button {
                                    ZTransferHaptics.shared.play(.navigation)
                                    showSettings = true
                                } label: {
                                    DoubleZMark(tint: ZTransferColors.primaryText)
                                        .frame(width: 20 * DoubleZMark.aspectRatio, height: 20)
                                        .padding(.horizontal, 14)
                                        .frame(height: ConnectionLayout.toolbarHeight)
                                }
                                .buttonStyle(ZTransferGlassButtonStyle(
                                    cornerRadius: 22,
                                    materialContentColor: ZTransferColors.accentYellow,
                                    prominentPressFeedback: true
                                ))
                                .geniePopupAnchor(.settings)
                                .accessibilityIdentifier("popup-trigger-settings")
                                #if DEBUG
                                Button { model.connectDebugSimulator() } label: {
                                    Image(systemName: "photo.on.rectangle.angled")
                                        .font(.system(size: 18, weight: .semibold))
                                        .frame(width: 40, height: ConnectionLayout.toolbarHeight)
                                }
                                .buttonStyle(ZTransferGlassButtonStyle(cornerRadius: 22))
                                // Android combinedClickable uses the platform's
                                // 500 ms long press. A release tap cannot replace
                                // the already-created session or its preview mode.
                                .simultaneousGesture(LongPressGesture(minimumDuration: 0.5)
                                    .onEnded { _ in model.connectDebugSimulator(previewPremiumAnimation: true) })
                                .accessibilityLabel("打开模拟照片")
                                .accessibilityAction(named: Text("播放高级版连接成功动画")) {
                                    model.connectDebugSimulator(previewPremiumAnimation: true)
                                }
                                .accessibilityIdentifier("debug-photo-library")
                                #endif
                            }
                        }
                    }
                    .frame(width: proxy.size.width, height: proxy.size.height)
                }
                .overlay(alignment: layout.usesSideWorkspaceButton ? .bottomTrailing : .bottom) {
                    ConnectionSceneFadeTimeline(start: celebrationStart) {
                        ConnectionWorkspaceButton(
                            enabled: !gps.enabled,
                            vertical: layout.usesSideWorkspaceButton,
                            action: onOpenWorkspace,
                        )
                        .padding(.trailing, layout.usesSideWorkspaceButton ? ConnectionLayout.sideWorkspaceMargin : 0)
                        .padding(.bottom, 18)
                    }
                }
            }

            // Keep dialog surfaces outside the safe-area-constrained card overlay.
            // STA has a transparent input barrier; GPS dims the entire screen.
            AndroidDialogPresentation(isPresented: showSTAReset) {
                ConnectionSceneFadeTimeline(start: celebrationStart) {
                    STAResetPairingOverlay(count: model.pairedCameraCount, models: model.pairedCameraModels,
                        onConfirm: { showSTAReset = false; Task { await model.resetSTAPairing() } },
                        onDismiss: { showSTAReset = false })
                    .ignoresSafeArea()
                }
            }
            AndroidDialogPresentation(isPresented: showGPSReset) {
                ConnectionSceneFadeTimeline(start: celebrationStart) {
                    GPSResetPairingOverlay(
                        onConfirm: {
                            showGPSReset = false
                            gpsCoordinator.clearPairing()
                        },
                        onDismiss: { showGPSReset = false }
                    )
                    .ignoresSafeArea()
                }
            }
        }
        .overlayPreferenceValue(TipPopupAnchorPreferenceKey.self) { anchors in
            TipPopupLayer(isPresented: showSTATips) {
                if let anchor = anchors[tipsWirelessMode == .sta ? .sta : .ap] {
                    ConnectionSceneFadeTimeline(start: celebrationStart) {
                        STATipsOverlay(isPresented: $showSTATips, wirelessMode: tipsWirelessMode, anchor: anchor)
                            .ignoresSafeArea()
                    }
                }
            }
        }
        .overlayPreferenceValue(GeniePopupAnchorPreferenceKey.self) { anchors in
            if let anchor = anchors[.settings] {
                ConnectionSceneFadeTimeline(start: celebrationStart) {
                    SettingsPopupOverlay(
                        isPresented: $showSettings,
                        showPhotoEffectsEntry: false,
                        effectsStore: effectsStore,
                        directory: directory,
                        anchor: anchor,
                        effectPreviewSource: nil,
                        effectPreviewExif: nil,
                        onEffectPreviewRequested: {}
                    )
                    .ignoresSafeArea()
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .photoEffectsHint($connectionHint, duration: 1.8)
        .onChange(of: gps.enabled) { enabled in
            if !enabled { attentionOrigin = Date() }
        }
        // HomeScreen resets the STA guide after a failed discovery so the
        // next attempt can surface the same one-shot entry point again. Keep
        // the persisted unread flag in sync with that boundary; AP and GPS
        // guides remain permanently quiet once acknowledged.
        .onChange(of: model.state.wifiPhase) { phase in
            guard model.state.wirelessMode == .sta else { return }
            switch phase {
            case .failed:
                if staHelpViewed { staHelpViewed = false }
            case .connected:
                if !staHelpViewed { staHelpViewed = true }
            default:
                break
            }
        }
        .task(id: celebrationStart) {
            guard let celebrationStart else { return }
            // HomeScreen fires CONFIRM after the 620ms connection hero delay.
            let remaining = max(0, 0.62 - Date().timeIntervalSince(celebrationStart))
            try? await Task.sleep(nanoseconds: UInt64(remaining * 1_000_000_000))
            guard !Task.isCancelled, model.cameraSession != nil else { return }
            ZTransferHaptics.shared.play(.connectionReady)
        }
        .onChange(of: model.state.hapticOutcome(connectedViaUSB: model.cameraSession?.isUSB)) { outcome in
            if outcome.isFailure { ZTransferHaptics.shared.play(.failure) }
        }
    }

    private func showGPSConnectionBlockedHint() {
        connectionHint = PhotoEffectsHint(resource: "gps_close_before_connect")
    }

}

private struct GPSBlockedConnectionCard: ViewModifier {
    let blocked: Bool
    let onBlockedTap: () -> Void

    func body(content: Content) -> some View {
        content.overlay {
            if blocked {
                RoundedRectangle(cornerRadius: ConnectionLayout.cardRadius, style: .continuous)
                    .fill(Color.clear)
                    .contentShape(RoundedRectangle(
                        cornerRadius: ConnectionLayout.cardRadius,
                        style: .continuous
                    ))
                    .onTapGesture(perform: onBlockedTap)
            }
        }
    }
}

/// Keeps each non-card branch mounted as a static subtree while updating only
/// its Android-matched scene opacity from the shared absolute celebration
/// clock. Independent display callbacks cannot drift because no local clock or
/// accumulated progress is used.
private struct ConnectionSceneFadeTimeline<Content: View>: View {
    let start: Date?
    @ViewBuilder let content: Content

    var body: some View {
        ConnectionAnimationTimeline(start: start, duration: 0.62) { elapsed in
            let hero = CGFloat(min(1, max(0, elapsed / 620)))
            content.opacity(1 - connectionCelebrationEase(hero))
        }
    }
}

/// Keep one mounted content identity, but stop frame updates once this stage
/// reaches its final value. A replacement epoch cancels the old deadline;
/// foreground return samples the original absolute clock, never restarts it.
struct ConnectionAnimationTimeline<Content: View>: View {
    private struct Epoch: Equatable {
        let start: Date?
        let duration: Double
    }
    let start: Date?
    let duration: Double
    @ViewBuilder let content: (Double) -> Content
    @Environment(\.scenePhase) private var scenePhase
    @State private var completed: Epoch?
    private var epoch: Epoch { Epoch(start: start, duration: duration) }

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 120.0,
            paused: start == nil || completed == epoch || scenePhase != .active)) { context in
                let elapsed = completed == epoch ? duration * 1_000 :
                    min(duration * 1_000, connectionCelebrationElapsed(start: start, now: context.date))
                content(start == nil ? 0 : elapsed)
        }
        .task(id: epoch) {
            guard let start else { return }
            let remaining = max(0, duration - Date().timeIntervalSince(start))
            do { try await Task.sleep(for: .seconds(remaining)) } catch { return }
            guard !Task.isCancelled else { return }
            completed = epoch
        }
    }
}

/// The selected-card hero runs first; once the icon is at its destination the
/// success effect plays behind it. The final 220 ms is owned by RootView's
/// cross-fade into the photo list.
struct ConnectionCelebrationValues: Equatable {
    let hero: CGFloat
    let success: CGFloat

    init(elapsedMilliseconds: Double) {
        let heroDuration = 620.0
        let successDelay = 620.0
        let successDuration = 760.0
        let heroLinear = min(1, max(0, elapsedMilliseconds / heroDuration))
        let successLinear = min(1, max(0, (elapsedMilliseconds - successDelay) / successDuration))
        // HomeScreen.kt exposes the hero clock linearly and applies its
        // smootherstep once inside ConnectionMethodCard. Keep the raw clock
        // here so the iOS card uses the same single easing stage.
        hero = CGFloat(heroLinear)
        // Android's FastOutSlowInEasing is cubic-bezier(0.4, 0, 0.2, 1).
        success = CGFloat(Self.fastOutSlowIn(successLinear))
    }

    private static func fastOutSlowIn(_ value: Double) -> Double {
        let x = min(1, max(0, value))
        // Solve the cubic's x component for t, then evaluate its y component.
        // Binary search is stable at the endpoints and avoids UIKit timing
        // abstractions that use a different curve on older iOS versions.
        func component(_ t: Double, _ p1: Double, _ p2: Double) -> Double {
            let u = 1 - t
            return 3 * u * u * t * p1 + 3 * u * t * t * p2 + t * t * t
        }
        var low = 0.0
        var high = 1.0
        for _ in 0..<24 {
            let mid = (low + high) / 2
            if component(mid, 0.4, 0.2) < x { low = mid } else { high = mid }
        }
        return component((low + high) / 2, 0.0, 1.0)
    }
}

struct ConnectionLayout {
    static let cardSpacing: CGFloat = 12
    static let gpsSpacing: CGFloat = 10
    static let gpsHeight: CGFloat = 50
    static let cardRadius: CGFloat = 24
    static let toolbarHeight: CGFloat = 36
    static let preferredToolbarTop: CGFloat = 6
    static let sideWorkspaceWidth: CGFloat = 52
    static let sideWorkspaceMargin: CGFloat = 18
    static let sideWorkspaceGap: CGFloat = 16
    let horizontalPadding: CGFloat
    let cardWidth: CGFloat
    let cardsTop: CGFloat
    let isLandscape: Bool
    let usesSideWorkspaceButton: Bool
    // 296 dp in the Android reference maps to 310 pt on the iPhone 14
    // screenshot scale; compact landscape scales down to stay inside the viewport.
    let wifiHeight: CGFloat
    var usbHeight: CGFloat { wifiHeight - Self.gpsSpacing - Self.gpsHeight }
    var gpsTop: CGFloat { cardsTop + usbHeight + Self.gpsSpacing }

    /// User-approved iOS difference: reserve the real GPS panel before it is
    /// opened, reducing only the whitespace above the entire connection scene.
    /// In the tightest layouts, also reclaim the toolbar's existing 6 pt top
    /// whitespace. Its 36 pt buttons stay inside the safe area; leave 1 pt
    /// after the USB card's original 1.04x centered breathing overflow.
    /// Portrait and spacious iPad landscape reserve 44 + 18 pt at the bottom;
    /// compact-height landscape moves the workbench button to the bottom-right.
    func cardsTop(reservingGPSHeight height: CGFloat, viewportHeight: CGFloat) -> CGFloat {
        let sceneHeight = max(wifiHeight, usbHeight + Self.gpsSpacing + height)
        let workspaceTop = viewportHeight - (usesSideWorkspaceButton ? 18 : 62)
        let baseTop = isLandscape ? 12 : Self.preferredToolbarTop
        let minimumTop = baseTop + Self.toolbarHeight + toolbarCardClearance
        return min(cardsTop, max(minimumTop, workspaceTop - 8 - sceneHeight))
    }

    func toolbarTop(forCardsTop top: CGFloat) -> CGFloat {
        let preferred = isLandscape ? 12 : Self.preferredToolbarTop
        return min(preferred, max(isLandscape ? 8 : 0, top - Self.toolbarHeight - toolbarCardClearance))
    }

    private var toolbarCardClearance: CGFloat { usbHeight * 0.02 + 1 }

    init(size: CGSize) {
        let metrics = AdaptiveLayoutMetrics(size: size)
        isLandscape = metrics.isLandscape
        usesSideWorkspaceButton = metrics.isCompactHeightLandscape
        if usesSideWorkspaceButton {
            let sideReserve = Self.sideWorkspaceMargin + Self.sideWorkspaceWidth + Self.sideWorkspaceGap
            let availableLeftWidth = max(0, size.width - sideReserve)
            let contentWidth = min(max(0, availableLeftWidth - 20), 560)
            horizontalPadding = max(20, (availableLeftWidth - contentWidth) / 2)
            cardWidth = max(0, (contentWidth - Self.cardSpacing) / 2)
        } else if metrics.isLandscape {
            let contentWidth = min(max(0, size.width - 40), metrics.connectionContentMaxWidth)
            horizontalPadding = max(20, (size.width - contentWidth) / 2)
            cardWidth = max(0, (contentWidth - Self.cardSpacing) / 2)
        } else {
            horizontalPadding = size.width < 360 ? 14 : 20
            cardWidth = max(0, (size.width - horizontalPadding * 2 - Self.cardSpacing) / 2)
        }
        let topReserve: CGFloat = metrics.isLandscape ? 62 : 56
        let bottomReserve: CGFloat = usesSideWorkspaceButton ? 18 : 62
        // HomeScreen.kt: 56 top toolbar, measured 310 pt iOS card, 44 + 18 bottom entry.
        wifiHeight = usesSideWorkspaceButton
            ? max(200, min(310, size.height - topReserve - bottomReserve - 8))
            : 310
        let spacerRoom = max(0, size.height - topReserve - wifiHeight - bottomReserve)
        let proportionalSpacer = spacerRoom * (0.28 / 1.28)
        cardsTop = topReserve + proportionalSpacer * 0.94
    }
}

/// Reserve room for the mounted GPS detail before opening. While open, keep
/// that placement so the guide, coordinates and hints can resize downward.
struct ConnectionSceneLayout: Layout {
    let viewport: CGSize
    let keepsGPSPanelAnchor: Bool

    struct Cache {
        var viewport: CGSize = .zero
        var cardsTop: CGFloat?
    }

    func makeCache(subviews: Subviews) -> Cache { Cache() }

    // Content updates can invalidate intrinsic sizes, not the open anchor.
    func updateCache(_ cache: inout Cache, subviews: Subviews) {}

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout Cache) -> CGSize {
        viewport
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews,
                       cache: inout Cache) {
        guard subviews.count == 4 else { return }
        let layout = ConnectionLayout(size: viewport)
        let gpsSize = subviews[1].sizeThatFits(.init(width: layout.cardWidth, height: nil))
        if cache.viewport != viewport {
            cache = Cache(viewport: viewport)
        }
        if !keepsGPSPanelAnchor || cache.cardsTop == nil {
            cache.cardsTop = layout.cardsTop(reservingGPSHeight: gpsSize.height, viewportHeight: viewport.height)
        }
        let top = cache.cardsTop ?? layout.cardsTop
        let left = bounds.minX + layout.horizontalPadding
        subviews[0].place(at: CGPoint(x: left, y: bounds.minY + top), anchor: .topLeading,
                         proposal: .init(width: layout.cardWidth, height: layout.usbHeight))
        subviews[1].place(at: CGPoint(x: left,
                                     y: bounds.minY + top + layout.usbHeight + ConnectionLayout.gpsSpacing),
                         anchor: .topLeading, proposal: .init(width: layout.cardWidth, height: gpsSize.height))
        subviews[2].place(at: CGPoint(x: left + layout.cardWidth + ConnectionLayout.cardSpacing,
                                     y: bounds.minY + top), anchor: .topLeading,
                         proposal: .init(width: layout.cardWidth, height: layout.wifiHeight))
        subviews[3].place(at: CGPoint(x: bounds.minX + 12,
                                     y: bounds.minY + layout.toolbarTop(forCardsTop: top)),
                         anchor: .topLeading,
                         proposal: .init(width: nil, height: ConnectionLayout.toolbarHeight))
    }
}

private struct ConnectionWorkspaceButton: View {
    let enabled: Bool
    var vertical = false
    let action: () -> Void
    @AppStorage("app_language") private var appLanguage = "system"

    var body: some View {
        let _ = appLanguage
        let title = AppLocalized.resource("photo_effects")
        Button(action: action) {
            if vertical {
                VStack(spacing: 0) {
                    Image(systemName: ZTransferIcon.workspace)
                        .font(.system(size: 18)).frame(width: 18, height: 18)
                        .foregroundStyle(ZTransferColors.accentBlue)
                    Spacer().frame(height: 8)
                    verticalTitle(title)
                    Spacer().frame(height: 6)
                    Image(systemName: "chevron.down")
                        .font(.system(size: 12, weight: .medium)).frame(width: 18, height: 18)
                        .foregroundStyle(ZTransferColors.secondaryText)
                }
                .padding(.vertical, 14)
                .frame(width: ConnectionLayout.sideWorkspaceWidth)
            } else {
                HStack(spacing: 0) {
                    Image(systemName: ZTransferIcon.workspace)
                        .font(.system(size: 18)).frame(width: 18, height: 18)
                        .foregroundStyle(ZTransferColors.accentBlue)
                    Spacer().frame(width: 8)
                    Text(title)
                        .zTransferTypography(.labelLarge, weight: .semibold)
                        .foregroundStyle(ZTransferColors.primaryText)
                    Spacer().frame(width: 4)
                    Image(systemName: "chevron.down")
                        .font(.system(size: 12, weight: .medium)).frame(width: 18, height: 18)
                        .foregroundStyle(ZTransferColors.secondaryText)
                }
                .padding(.horizontal, 18)
                .frame(height: 44)
            }
        }
        .buttonStyle(ZTransferGlassButtonStyle(cornerRadius: 16))
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.45)
        .fixedSize(horizontal: true, vertical: true)
        .accessibilityIdentifier("connection-workspace")
    }

    @ViewBuilder
    private func verticalTitle(_ title: String) -> some View {
        if title.unicodeScalars.contains(where: { $0.properties.isIdeographic }) {
            VStack(spacing: 1) {
                ForEach(Array(title.enumerated()), id: \.offset) { _, ch in
                    Text(String(ch))
                        .zTransferTypography(.labelLarge, weight: .semibold)
                        .foregroundStyle(ZTransferColors.primaryText)
                }
            }
        } else {
            VerticalRotatedLabel {
                Text(title)
                    .zTransferTypography(.labelLarge, weight: .semibold)
                    .foregroundStyle(ZTransferColors.primaryText)
                    .fixedSize()
                    .rotationEffect(.degrees(90))
            }
        }
    }
}

private struct VerticalRotatedLabel: Layout {
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let child = subviews.first else { return .zero }
        let natural = child.sizeThatFits(.unspecified)
        return CGSize(width: natural.height, height: natural.width)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard let child = subviews.first else { return }
        child.place(at: CGPoint(x: bounds.midX, y: bounds.midY), anchor: .center, proposal: .unspecified)
    }
}
