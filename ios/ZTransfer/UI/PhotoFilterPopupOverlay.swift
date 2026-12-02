import SwiftUI

/// Android FileListScreen.FilterOverlay equivalent.  The filter editor is an
/// anchored, non-dimming popup; every chip commits immediately and the date
/// editor is a second page inside the same popup rather than a system sheet.
@MainActor
struct PhotoFilterPopupOverlay: View {
    @Binding var isPresented: Bool
    let anchor: Anchor<CGRect>
    let initial: PhotoFilterState
    let availableExtensions: [String]
    let availableStorageSlots: [UInt32]
    let ratingProgress: PhotoRatingProgress
    let showProtectionFilter: Bool
    let onChange: (PhotoFilterState) -> Void
    let onReset: () -> Void

    @State private var working: PhotoFilterState
    @State private var editingDate = false
    @State private var pageTransitionsEnabled = false
    @State private var pageHeights: [Bool: CGFloat] = [:]
    @State private var showRatingTip = false
    @State private var ratingTipFrame: CGRect = .zero
    @State private var ratingTipSize: CGSize = .zero
    @State private var shadowProgress = FilterPopupShadowProgress()
    #if DEBUG
    var didRender: (() -> Void)? = nil
    #endif
    @AppStorage("haptics_enabled") private var hapticsEnabled = true
    @Environment(\.scenePhase) private var scenePhase

    // Android AnimatedContent SizeTransform defaults to a critical spring.
    // Keep the popup's top edge attached while its measured height changes.
    // Compose 1.5.4 SizeTransform uses StiffnessMediumLow (400), not
    // Transition's interrupted-tween fallback (1500).
    private let pageResize = Animation.interpolatingSpring(mass: 1, stiffness: 400, damping: 40)

    init(isPresented: Binding<Bool>, anchor: Anchor<CGRect>,
         initial: PhotoFilterState,
         availableExtensions: [String], availableStorageSlots: [UInt32],
         ratingProgress: PhotoRatingProgress,
         showProtectionFilter: Bool = true,
         onChange: @escaping (PhotoFilterState) -> Void,
         onReset: @escaping () -> Void) {
        _isPresented = isPresented
        self.anchor = anchor
        self.initial = initial
        self.availableExtensions = availableExtensions.map { $0.lowercased() }
        self.availableStorageSlots = availableStorageSlots
        self.ratingProgress = ratingProgress
        self.showProtectionFilter = showProtectionFilter
        self.onChange = onChange
        self.onReset = onReset
        _working = State(initialValue: initial)
    }

    var body: some View {
        #if DEBUG
        let _ = didRender?()
        #endif
        GeometryReader { proxy in
            let localAnchor = proxy[anchor]
            // Android 18145b3a: 300pt panel, fixed five-star slot; the
            // switch and range wheel share the remaining flexible width.
            let width = min(300, max(1, proxy.size.width - 24))
            // Android FilterOverlay centers the fixed-width panel. The trigger
            // only supplies the genie origin and the vertical attachment.
            let left = max(12, (proxy.size.width - width) / 2)
            let top = localAnchor.maxY + 8
            let maxPanelHeight = max(1, proxy.size.height - top - 20)
            let panelHeight = min(maxPanelHeight, pageHeights[editingDate] ?? pageHeights[!editingDate] ?? maxPanelHeight)
            let sourceAnchor = GeniePopupMotion.attachmentAnchor(
                for: localAnchor, cornerRadius: 22
            )
            let unitAnchorX = (sourceAnchor.midX - left) / width
            ZStack(alignment: .topLeading) {
                Color.clear
                    .ignoresSafeArea()
                    .contentShape(Rectangle())
                    .onTapGesture { close() }
                    .gesture(DragGesture(minimumDistance: 8).onChanged { _ in })

                // This shell is intentionally permanent. Presentation state
                // drives only visual progress, so a late close completion can
                // never destroy a panel that has already been reopened.
                GeniePopupPanel(
                    content: panelContent(width: width, maxHeight: maxPanelHeight),
                    trigger: .filter,
                    targetProgress: isPresented && !pageHeights.isEmpty ? 1 : 0,
                    anchorX: unitAnchorX,
                    anchorWidth: sourceAnchor.width / width,
                    anchorGap: top - localAnchor.maxY,
                    fillsProposedSize: true,
                    onProgress: { shadowProgress.value = $0 }
                )
                .background {
                    FilterPopupShadow(progress: shadowProgress, cornerRadius: 16)
                }
                .frame(width: width)
                .modifier(FilterPopupHeight(height: panelHeight))
                .animation(pageTransitionsEnabled && pageHeights.count > 1 && isPresented ? pageResize : nil, value: panelHeight)
                .padding(.leading, left)
                    .padding(.top, top)
                .allowsHitTesting(!showRatingTip)

                if showRatingTip {
                    // Android AnchorPopup owns its own transparent input layer:
                    // outside taps dismiss only help, and drags cannot reach
                    // the filter controls or the photo list underneath.
                    Color.clear
                        .ignoresSafeArea()
                        .contentShape(Rectangle())
                        .onTapGesture { showRatingTip = false }
                        .gesture(DragGesture(minimumDistance: 1).onChanged { _ in })
                        .zIndex(1)
                    if ratingTipFrame != .zero {
                        ratingHelpBubble(in: proxy, anchor: ratingTipFrame)
                    }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .coordinateSpace(name: "filter-root")
            .onPreferenceChange(RatingTipSizePreferenceKey.self) { if ratingTipSize != $0 { ratingTipSize = $0 } }
            .background { if isPresented { PopupDragBoundary() } }
            // The backdrop owns outside drags; the panel's wheels/ScrollView
            // must not compete with another recognizer on their ancestor.
            .allowsHitTesting(isPresented)
        }
        .ignoresSafeArea()
        .zIndex(150)
        .onAppear {
            if isPresented { resetDraft() }
        }
        .onChange(of: isPresented) { presented in
            showRatingTip = false
            if presented { resetDraft() }
        }
        .onChange(of: initial) { value in
            // Android's remember(current) follows an external clear while the
            // popup is still mounted; keep the draft from resurrecting it.
            if working != value { working = value }
        }

    }

    @ViewBuilder
    private func panelContent(width: CGFloat, maxHeight: CGFloat) -> some View {
        // Measure the natural page inside the scroll view, never the flexible
        // viewport. Android wraps its column; only oversized content scrolls.
        // Retain both page identities for Android's 150ms in / 100ms out.
        // A single changing ScrollView id would destroy the outgoing page
        // before any opacity animation could draw its first frame.
        AndroidBooleanCrossfade(selected: editingDate, durationMilliseconds: 150,
                                exitDurationMilliseconds: 100, alignment: .top,
                                isActive: pageTransitionsEnabled && isPresented && scenePhase == .active,
                                incomingAbove: true) { page in
            ScrollView(.vertical, showsIndicators: false) {
                Group {
                    if page { dateEditor } else { filterForm }
                }
                .frame(width: max(1, width - 28))
                .fixedSize(horizontal: false, vertical: true)
                .padding(14)
                .background {
                    GeometryReader { geometry in
                        Color.clear.preference(key: FilterPageHeightKey.self,
                                               value: [page: geometry.size.height])
                    }
                }
            }
            .id(page) // Each retained page owns its scroll offset and date draft.
            .frame(height: min(maxHeight, pageHeights[page] ?? maxHeight), alignment: .top)
        }
        .onPreferenceChange(FilterPageHeightKey.self) { heights in
            for (page, height) in heights where height > 0 {
                if pageHeights[page] != height { pageHeights[page] = height }
            }
        }
        // The outer host is the sole animated height owner. A second explicit
        // height animation inside UIHostingController re-centers the page as
        // the two layout transactions arrive, moving its top edge mid-flight.
        .frame(width: width)
        // Retained outgoing content can be taller than the new viewport.
        // A zero minimum lets the root accept that smaller proposal; otherwise
        // UIHostingController centers its oversized root above the anchor.
        .frame(minHeight: 0, maxHeight: .infinity, alignment: .top)
        .clipped()
        .background {
            ZTransferGlassSurface(cornerRadius: 16, kind: .panel)
        }
    }

    private var filterForm: some View {
        let extensions = allExtensions
        let columns = min(5, max(1, extensions.count + 1))
        let choices: [String?] = [nil] + extensions.map(Optional.some)
        let rows = stride(from: 0, to: choices.count, by: columns).map {
            Array(choices[$0..<min($0 + columns, choices.count)])
        }
        return VStack(alignment: .leading, spacing: 0) {
            VStack(spacing: 8) {
                ForEach(rows.indices, id: \.self) { rowIndex in
                    let row = rows[rowIndex]
                    HStack(spacing: 8) {
                        ForEach(0..<columns, id: \.self) { columnIndex in
                            Group {
                                if columnIndex < row.count {
                                    fileTypeChip(row[columnIndex])
                                } else {
                                    Color.clear.frame(minHeight: 38)
                                }
                            }
                            .frame(maxWidth: .infinity)
                        }
                    }
                }
            }
            divider
            HStack(spacing: 8) {
                if showProtectionFilter {
                    FilterChip(label: AppLocalized.resource("filter_protected"), selected: working.protectedOnly, systemImage: "key.fill") { commit(working.togglingProtected()) }
                }
                FilterChip(label: AppLocalized.resource("burst_label"), selected: working.burstOnly, burstIcon: true) { commit(working.togglingBurst()) }
                FilterChip(label: AppLocalized.resource("filter_untransferred"), selected: working.untransferredOnly, systemImage: "arrow.down.to.line") { commit(working.togglingUntransferred()) }
            }
            if !availableStorageSlots.isEmpty {
                divider
                HStack(spacing: 8) {
                    ForEach(availableStorageSlots, id: \.self) { slot in
                        FilterChip(label: AppLocalized.formattedResource("filter_storage_slot", ["%1$d": String(slot)]),
                                   selected: isPhotoStorageSlotSelected(working.storageSlot, slot: slot)) {
                            commit(working.withStorageSlot(toggledPhotoStorageSlot(
                                working.storageSlot,
                                toggled: slot,
                                available: availableStorageSlots
                            )))
                            }
                    }
                    if availableStorageSlots.count == 1 {
                        Color.clear.frame(maxWidth: .infinity)
                    }
                }
            }
            divider
            ratingFilterRow
            divider
            HStack(spacing: 8) {
                PhotoFilterActionButton(title: working.dateRange.map(formatRange) ?? AppLocalized.resource("filter_date"),
                                        systemImage: "calendar", selected: working.dateRange != nil) {
                    pageTransitionsEnabled = true
                    editingDate = true
                }
                .accessibilityIdentifier("photo-filter-date")
                if working.dateRange != nil {
                    FilterClearButton { commit(working.withDateRange(nil)) }
                }
            }
            divider
            PhotoFilterActionButton(title: AppLocalized.resource("reset_filters"), systemImage: "arrow.clockwise") {
                // Android 89018097: explicit reset also clears STA's hidden
                // protection preference; ordinary edits must preserve it.
                working = PhotoFilterState()
                onReset()
            }
            .accessibilityIdentifier("photo-filter-reset")
        }
    }

    private var dateEditor: some View {
        PhotoFilterDateEditor(current: working.dateRange,
                              onBack: { editingDate = false }) { range in
            commit(working.withDateRange(range))
            editingDate = false
        }
    }

    /// Android's fixed-width rating row. The loader switch is independent from
    /// the concrete star filter: enabling it alone keeps the photo grid intact
    /// while it fills the connection-scoped snapshot.
    private var ratingFilterRow: some View {
        // Genie captures the closing frame before hiding its live hierarchy.
        // Stop at that boundary; waiting for settle would update an already
        // hidden hosting tree whose SwiftUI layout may be deferred by UIKit.
        HStack(spacing: 8) {
            PhotoRatingProgressChip(progress: ratingProgress, enabled: working.ratingEnabled,
                                    visible: isPresented) {
                commit(working.withRating(
                    enabled: !working.ratingEnabled,
                    rating: working.ratingEnabled ? nil : working.rating
                ))
                ZTransferHaptics.shared.play(.toggle)
            }

            ZStack(alignment: .leading) {
                if !working.ratingEnabled {
                    HStack(spacing: 6) {
                        DetentWheel(
                            label: AppLocalized.resource("filter_rating_range_label"),
                            options: [1, 3, 5, 0],
                            selected: PhotoFilterPersistence.normalizedRatingDays(working.ratingDays),
                            optionLabel: { days in
                                days == 0
                                    ? AppLocalized.resource("filter_rating_range_all")
                                    : AppLocalized.formattedResource("filter_rating_range_days", ["%1$d": String(days)])
                            },
                            onCommit: { days in commit(working.withRatingDays(days)) },
                            rowHeight: 18,
                            wheelHeight: 34,
                            cornerRadius: 10,
                            optionFontSize: 12,
                            optionFontWeight: .medium,
                            showDragHint: false,
                            onDetent: { ZTransferHaptics.shared.play(.selection) }
                        )
                        .frame(maxWidth: .infinity)
                        .frame(height: 34)
                        TipLightbulbButton(
                            attention: false,
                            size: 34,
                            accessibilityLabel: AppLocalized.resource("filter_rating_help_title"),
                            action: { showRatingTip = true }
                        )
                        .background(
                            GeometryReader { geometry in
                                Color.clear.preference(
                                    key: RatingTipFramePreferenceKey.self,
                                    value: geometry.frame(in: .named("filter-root"))
                                )
                            }
                        )
                    }
                    .transition(.opacity)
                } else {
                HStack(spacing: 1) {
                    ForEach(1...5, id: \.self) { star in
                        PhotoEffectFavoriteButton(
                            favorite: star <= (working.rating ?? 0),
                            enabled: true,
                            compact: true,
                            compactSize: 30,
                            description: AppLocalized.formattedResource("filter_rating_stars", ["%1$d": String(star)])
                        ) {
                            commit(working.withRating(
                                enabled: true,
                                rating: working.rating == star ? nil : star
                            ))
                        }
                    }
                }
                    .frame(width: 154, height: 34, alignment: .leading)
                    .transition(.opacity)
                }
            }
            .frame(width: 154, height: 34, alignment: .leading)
            .animation(.linear(duration: 0.18), value: working.ratingEnabled)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .onPreferenceChange(RatingTipFramePreferenceKey.self) { if ratingTipFrame != $0 { ratingTipFrame = $0 } }
    }

    @ViewBuilder
    private func ratingHelpBubble(in proxy: GeometryProxy, anchor: CGRect) -> some View {
        let width = min(260, max(220, proxy.size.width - 36))
        VStack(alignment: .leading, spacing: 8) {
            Text(AppLocalized.resource("filter_rating_help_title"))
                .zTransferTypography(.titleMedium, weight: .semibold)
            HStack(alignment: .top, spacing: 6) {
                Text("•")
                Text(AppLocalized.resource("filter_rating_help_description"))
                    .zTransferText(size: ZTransferMetrics.caption)
                    .foregroundStyle(ZTransferColors.primaryText)
            }
        }
        .padding(16)
        .frame(width: width, alignment: .leading)
        .background(
            GeometryReader { geometry in
                Color.clear.preference(key: RatingTipSizePreferenceKey.self, value: geometry.size)
            }
        )
        .background {
            ZTransferGlassSurface(cornerRadius: 16, kind: .panel)
                .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(ZTransferColors.primaryText.opacity(0.12), lineWidth: 1))
                .shadow(color: .black.opacity(0.16), radius: 14, y: 7)
        }
        .contentShape(Rectangle())
        .onTapGesture { }
        .gesture(DragGesture(minimumDistance: 1).onChanged { _ in })
        .position(
            x: proxy.size.width - 18 - width / 2,
            y: anchor.maxY + 8 + (ratingTipSize.height > 0 ? ratingTipSize.height / 2 : 48)
        )
        .transition(.opacity)
        .zIndex(2)
        .animation(.timingCurve(0.4, 0, 0.2, 1, duration: showRatingTip ? 0.34 : 0.26), value: showRatingTip)
    }

    private var divider: some View {
        Rectangle().fill(ZTransferColors.secondaryText.opacity(0.16)).frame(height: 1).padding(.vertical, 13)
    }

    private var allExtensions: [String] {
        Set(availableExtensions + (working.extensions ?? [])).sorted()
    }

    @ViewBuilder
    private func fileTypeChip(_ extensionValue: String?) -> some View {
        if let ext = extensionValue {
            FilterChip(
                label: ext.hasPrefix(".") ? String(ext.dropFirst()).uppercased() : ext.uppercased(),
                selected: working.extensions?.contains(ext) ?? true
            ) {
                var selected = working.extensions ?? Set(allExtensions)
                if selected.contains(ext) { selected.remove(ext) } else { selected.insert(ext) }
                commit(working.withExtensions(
                    selected.count == allExtensions.count || selected.isEmpty ? nil : selected
                ))
            }
        } else {
            FilterChip(
                label: AppLocalized.resource("filter_all"),
                selected: working.extensions == nil
            ) {
                commit(working.withExtensions(nil))
            }
        }
    }

    private func commit(_ next: PhotoFilterState) {
        guard next != working else { return }
        working = next
        onChange(next)
    }

    private func formatRange(_ range: PhotoDateRange) -> String {
        // Android's compactDateRangeLabel is yy/MM/dd (including the year).
        func short(_ value: String) -> String {
            guard value.count >= 8 else { return value }
            let year = String(value.prefix(4)).suffix(2)
            let month = String(value.dropFirst(4).prefix(2))
            let day = String(value.dropFirst(6).prefix(2))
            return "\(year)/\(month)/\(day)"
        }
        let start = short(range.start)
        let end = short(range.end)
        return start == end ? start : "\(start)–\(end)"
    }

    private func close() {
        isPresented = false
    }

    private func resetDraft() {
        // Opening the popup is its own Genie transition, never a replay of the
        // previously dismissed date page fading back into the filter form.
        pageTransitionsEnabled = false
        working = initial
        editingDate = false
    }
}

private struct FilterClearButton: View {
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: "xmark")
                .font(.system(size: 16, weight: .medium))
                .foregroundStyle(ZTransferColors.secondaryText)
            .frame(width: 34, height: 34)
        }
        .buttonStyle(ZTransferGlassButtonStyle(cornerRadius: 9, panel: true))
    }
}

/// Android DateRangeEditor owns these two values only while its page exists.
/// Opening the filter popup itself must not parse or initialize date drafts.
@MainActor
private struct PhotoFilterDateEditor: View {
    let onBack: () -> Void
    let onApply: (PhotoDateRange?) -> Void
    @State private var draft: PhotoFilterDateDraft

    init(current: PhotoDateRange?,
         onBack: @escaping () -> Void, onApply: @escaping (PhotoDateRange?) -> Void) {
        self.onBack = onBack
        self.onApply = onApply
        _draft = State(initialValue: PhotoFilterDateDraft(current: current))
    }

    var body: some View {
        let years = draft.years
        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Button { onBack() } label: {
                    Image(systemName: "chevron.left").frame(width: 28, height: 28)
                }.buttonStyle(ZTransferGlassButtonStyle.iconControl(cornerRadius: 10))
                    .accessibilityLabel(AppLocalized.resource("cd_back"))
                    .accessibilityIdentifier("photo-filter-date-back")
                Text(AppLocalized.resource("date_range"))
                    .zTransferTypography(.titleSmall, weight: .semibold)
                Spacer(minLength: 0)
            }
            DateEndpointEditor(date: $draft.upperDate, years: years)
            DateEndpointEditor(date: $draft.lowerDate, years: years)
            HStack(spacing: 8) {
                PhotoFilterActionButton(title: AppLocalized.resource("clear"), height: 40) {
                    onApply(nil)
                }
                .accessibilityIdentifier("photo-filter-date-clear")
                PhotoFilterActionButton(title: AppLocalized.resource("done"), selected: true, height: 40) {
                    onApply(draft.range)
                }
                .accessibilityIdentifier("photo-filter-date-done")
            }
        }
    }

}

private extension PhotoFilterState {
    func withExtensions(_ value: Set<String>?) -> PhotoFilterState { var copy = self; copy.extensions = value; return copy }
    func withStorageSlot(_ value: UInt32?) -> PhotoFilterState { var copy = self; copy.storageSlot = value; return copy }
    func withDateRange(_ value: PhotoDateRange?) -> PhotoFilterState { var copy = self; copy.dateRange = value; return copy }
    func withRating(enabled: Bool, rating: Int?) -> PhotoFilterState { var copy = self; copy.ratingEnabled = enabled; copy.rating = rating; return copy }
    func withRatingDays(_ value: Int) -> PhotoFilterState { var copy = self; copy.ratingDays = value; return copy }
    func togglingProtected() -> PhotoFilterState { var copy = self; copy.protectedOnly.toggle(); return copy }
    func togglingBurst() -> PhotoFilterState { var copy = self; copy.burstOnly.toggle(); return copy }
    func togglingUntransferred() -> PhotoFilterState { var copy = self; copy.untransferredOnly.toggle(); return copy }
}

private struct RatingTipFramePreferenceKey: PreferenceKey {
    static let defaultValue: CGRect = .zero
    static func reduce(value: inout CGRect, nextValue: () -> CGRect) {
        let next = nextValue()
        if next != .zero { value = next }
    }
}

private struct RatingTipSizePreferenceKey: PreferenceKey {
    static let defaultValue: CGSize = .zero
    static func reduce(value: inout CGSize, nextValue: () -> CGSize) {
        let next = nextValue()
        if next != .zero { value = next }
    }
}


private struct FilterPageHeightKey: PreferenceKey {
    static let defaultValue: [Bool: CGFloat] = [:]
    static func reduce(value: inout [Bool: CGFloat], nextValue: () -> [Bool: CGFloat]) {
        value.merge(nextValue(), uniquingKeysWith: { _, next in next })
    }
}

/// Interpolate the actual proposed height before crossing the UIKit host.
/// An ordinary animated frame lets SwiftUI temporarily transform the hosted
/// view around its center; resizing its inner hosting controller at the same
/// time makes the page jump vertically. Each sample here is a plain layout.
private struct FilterPopupHeight: AnimatableModifier {
    var height: CGFloat
    nonisolated var animatableData: CGFloat {
        get { height }
        set { height = newValue }
    }
    func body(content: Content) -> some View {
        content.frame(height: height, alignment: .top)
            .transaction { $0.animation = nil }
    }
}

@MainActor
private final class FilterPopupShadowProgress: ObservableObject {
    @Published var value: CGFloat = 0
}

/// Draw a simple rounded-path drop shadow outside the Genie snapshot host so
/// the shadow fades smoothly with popup progress instead of popping in after
/// the Genie capture hands off to the live view.
private struct FilterPopupShadow: View {
    @ObservedObject var progress: FilterPopupShadowProgress
    let cornerRadius: CGFloat
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let p = min(max(progress.value, 0), 1)
        let weight = p * p
        let baseOpacity: CGFloat = colorScheme == .dark ? 0.24 : 0.14
        ZTransferRoundedPathShadow(
            cornerRadius: cornerRadius,
            opacity: baseOpacity * weight,
            radius: 14,
            y: 6
        )
        .allowsHitTesting(false)
    }
}
