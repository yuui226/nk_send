import SwiftUI
import UIKit

/// Read the pager in its own UIScrollView coordinates. SwiftUI's visual frame
/// preferences include opening/throw transforms and can falsely report a page
/// change while the scroll view is stationary (PhotoPreview.kt pager state).
@MainActor
final class PhotoPreviewPagerObservation: ObservableObject {
    private final class WeakPage {
        weak var view: PhotoPreviewPageObserver.Marker?
        init(_ view: PhotoPreviewPageObserver.Marker) { self.view = view }
    }
    private var pages: [ObjectIdentifier: WeakPage] = [:]
    private var scheduled = false
    private var lastPage: (index: Int, offset: CGFloat)?
    private weak var lockedScroll: UIScrollView?
    private var panWasEnabled = false
    /// The delete handoff compacts pages without changing the selected page id.
    /// TabView then leaves the old content offset, and disabling the pan can
    /// leave `isDragging` or `isDecelerating` true. Either one makes the next
    /// pull fail silently. Hold this page settled until its marker is centered.
    private(set) var holdsSettledPage = false
    private var pendingSettleIndex: Int?
    private var snapArmed = false
    private var settleAttempts = 0
    private var releasingPan = false
    private var ignoreStuckScrolling = false
    /// Programmatic slides set this so a later pager layout cannot pull the
    /// offset back to the still-selected page between frames.
    private weak var drivenScroll: UIScrollView?
    private var drivenX: CGFloat?
    private var drivenDepth = 0
    @Published private(set) var isSettled = true

    var isScrolling: Bool {
        if ignoreStuckScrolling { return false }
        return rawScrolling
    }

    private var rawScrolling: Bool {
        pages.values.contains { page in
            guard let scroll = page.view?.scroll else { return false }
            return scroll.isDragging || scroll.isDecelerating
        }
    }

    /// PageTabView does not reliably inherit scrollDisabled. Cancel only its
    /// native horizontal pan; the overlay's upward drag must keep its touches.
    /// PhotoPreview.kt consumes every pointer change once UPWARD has won.
    func lockPaging(to index: Int, recenter: Bool = true) {
        guard lockedScroll == nil,
              let page = pages.values.compactMap(\.view).first(where: { $0.index == index && $0.window != nil }),
              let scroll = page.scroll else { return }
        lockedScroll = scroll
        panWasEnabled = scroll.panGestureRecognizer.isEnabled
        scroll.panGestureRecognizer.isEnabled = false
        if recenter {
            let rect = page.convert(page.bounds, to: scroll)
            scroll.setContentOffset(CGPoint(x: scroll.contentOffset.x + rect.midX - scroll.bounds.midX,
                                           y: scroll.contentOffset.y), animated: false)
        }
    }

    func window(for index: Int) -> UIWindow? {
        pages.values.compactMap(\.view).first { $0.index == index && $0.window != nil }?.window
    }

    /// True once the destination page is actually about one page width away.
    /// Callers can wait a few frames before a burst slide instead of animating
    /// toward a frame TabView has not placed yet.
    func slideTargetIsStable(from source: Int, to destination: Int) -> Bool {
        guard let slide = slideMetrics(from: source, to: destination), let measured = slide.measuredCenter else { return false }
        return abs(measured - slide.expectedCenter) <= slide.pageWidth * 0.25
    }

    /// Drive the native pager through real intermediate offsets. Changing a
    /// PageTabView selection can jump immediately while its input is locked.
    func animatePage(from source: Int, to destination: Int, milliseconds: Int64) async throws {
        guard let slide = slideMetrics(from: source, to: destination) else { return }
        let scroll = slide.scroll
        let start = scroll.contentOffset
        let targetCenter = photoPreviewSlideTarget(measuredCenter: slide.measuredCenter,
                                                    expectedCenter: slide.expectedCenter, pageWidth: slide.pageWidth)
        let delta = targetCenter - scroll.bounds.midX
        // Paging would otherwise snap this programmatic slide back to a page
        // boundary between frames. Restore it when the tween finishes.
        let pagingEnabled = scroll.isPagingEnabled
        scroll.isPagingEnabled = false
        drivenScroll = scroll
        defer {
            drivenX = nil
            drivenScroll = nil
            scroll.isPagingEnabled = pagingEnabled
        }
        let clock = ContinuousClock()
        let started = clock.now
        let motion = ZTransferAndroidMotion.tween(milliseconds: milliseconds)
        let duration = motion.durationNanos(from: 0, to: 1, velocity: 0)
        while scroll.window != nil {
            // A missed display frame must not leave the delete handoff waiting.
            try await ZTransferNextDisplayFrame.wait(timeoutMilliseconds: 80)
            let elapsed = started.duration(to: clock.now).components
            let nanos = elapsed.seconds * 1_000_000_000 + elapsed.attoseconds / 1_000_000_000
            let progress = motion.sample(at: nanos, from: 0, to: 1, velocity: 0).value
            if scroll.isPagingEnabled { scroll.isPagingEnabled = false }
            drive(scroll, to: start.x + delta * CGFloat(progress))
            if nanos >= duration { return }
        }
    }

    private struct SlideMetrics {
        let scroll: UIScrollView
        let measuredCenter: CGFloat?
        let expectedCenter: CGFloat
        let pageWidth: CGFloat
    }

    private func slideMetrics(from source: Int, to destination: Int) -> SlideMetrics? {
        let mounted = pages.values.compactMap(\.view).filter { $0.window != nil }
        guard let page = mounted.first(where: { $0.index == source }),
              let scroll = page.scroll, page.bounds.width > 0 else { return nil }
        let sourceRect = page.convert(page.bounds, to: scroll)
        let measured = mounted.first(where: { $0.index == destination && $0.scroll === scroll && $0.bounds.width > 0 })
            .map { $0.convert($0.bounds, to: scroll).midX }
        return SlideMetrics(scroll: scroll, measuredCenter: measured,
                            expectedCenter: sourceRect.midX + CGFloat(destination - source) * sourceRect.width,
                            pageWidth: sourceRect.width)
    }

    private func drive(_ scroll: UIScrollView, to x: CGFloat) {
        drivenScroll = scroll
        drivenX = x
        guard drivenDepth < 2, abs(scroll.contentOffset.x - x) > 0.5 else { return }
        drivenDepth += 1
        scroll.setContentOffset(CGPoint(x: x, y: scroll.contentOffset.y), animated: false)
        drivenDepth -= 1
    }

    /// Re-apply the in-flight slide if pager layout wrote a different offset.
    /// Returns true when it corrected, so the caller can skip a redundant page publish.
    func correctDrivenOffset(_ scroll: UIScrollView) -> Bool {
        guard drivenDepth < 2, let drivenX, drivenScroll === scroll,
              abs(scroll.contentOffset.x - drivenX) > 0.5 else { return false }
        drivenDepth += 1
        scroll.setContentOffset(CGPoint(x: drivenX, y: scroll.contentOffset.y), animated: false)
        drivenDepth -= 1
        return true
    }

    func unlockPaging() {
        lockedScroll?.panGestureRecognizer.isEnabled = panWasEnabled
        lockedScroll = nil
    }

    /// Re-enable every pager pan and ignore a drag flag left behind by the
    /// lock. The offset is corrected later, after the surviving page has its
    /// post-compaction frame.
    func holdSettledPage(_ index: Int) {
        pendingSettleIndex = index
        snapArmed = false
        settleAttempts = 0
        holdsSettledPage = true
        ignoreStuckScrolling = true
        releasingPan = true
        enableAllPans()
        releasingPan = false
        lockedScroll = nil
        panWasEnabled = true
        lastPage = (index, 0)
        if !isSettled { isSettled = true }
    }

    /// Center the held page. Later layout echoes are pulled back until the
    /// page is actually aligned or the user starts a new pan.
    func snapHeldPage() {
        guard holdsSettledPage, pendingSettleIndex != nil else { return }
        snapArmed = true
        settleAttempts = 0
        applyPendingSettle()
        schedule()
    }

    func noteUserPan(_ state: UIGestureRecognizer.State) {
        if releasingPan { return }
        if holdsSettledPage, state == .began || state == .changed {
            holdsSettledPage = false
            snapArmed = false
            pendingSettleIndex = nil
            ignoreStuckScrolling = false
        }
        schedule()
    }

    private func enableAllPans() {
        var scrolls: [UIScrollView] = []
        for page in pages.values {
            guard let scroll = page.view?.scroll, !scrolls.contains(where: { $0 === scroll }) else { continue }
            scrolls.append(scroll)
        }
        for scroll in scrolls {
            let pan = scroll.panGestureRecognizer
            if scroll.isDragging || scroll.isDecelerating || !pan.isEnabled {
                pan.isEnabled = false
                pan.isEnabled = true
            }
        }
    }

    private func applyPendingSettle() {
        guard snapArmed, let index = pendingSettleIndex else { return }
        let mounted = pages.values.compactMap(\.view).filter { $0.window != nil }
        var scrolls: [UIScrollView] = []
        for page in mounted {
            guard let scroll = page.scroll, !scrolls.contains(where: { $0 === scroll }) else { continue }
            scrolls.append(scroll)
        }
        for scroll in scrolls {
            guard let page = mounted.first(where: { $0.scroll === scroll && $0.index == index && $0.bounds.width > 0 }) else { continue }
            let rect = page.convert(page.bounds, to: scroll)
            let x = scroll.contentOffset.x + rect.midX - scroll.bounds.midX
            guard abs(x - scroll.contentOffset.x) > 0.5 else { continue }
            scroll.setContentOffset(CGPoint(x: x, y: scroll.contentOffset.y), animated: false)
        }
    }

    func add(_ view: PhotoPreviewPageObserver.Marker) {
        pages[ObjectIdentifier(view)] = WeakPage(view)
        schedule()
    }
    func remove(_ view: PhotoPreviewPageObserver.Marker) {
        pages[ObjectIdentifier(view)] = nil
        if let lockedScroll, !pages.values.contains(where: { $0.view?.scroll === lockedScroll }) {
            unlockPaging()
        }
        if pages.isEmpty {
            lastPage = nil
            if !isSettled { isSettled = true }
        }
    }

    func schedule(after delay: DispatchTimeInterval = .milliseconds(0)) {
        guard !scheduled else { return }
        scheduled = true
        DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self] in
            guard let self else { return }
            self.scheduled = false
            if self.holdsSettledPage, self.snapArmed {
                self.applyPendingSettle()
            }
            let mounted = self.pages.values.compactMap { page in
                page.view.flatMap { $0.window != nil ? $0 : nil }
            }
            let offsets = mounted.lazy.compactMap { page -> (key: Int, value: CGFloat)? in
                guard let scroll = page.scroll, page.bounds.width > 0 else { return nil }
                let rect = page.convert(page.bounds, to: scroll)
                guard rect.width > 0 else { return nil }
                let offset = (rect.midX - scroll.bounds.midX) / rect.width
                return (page.index, abs(offset) < 0.0001 ? 0 : offset)
            }
            guard let nearest = nearestPreviewPage(offsets: offsets) else {
                if self.holdsSettledPage, !self.isSettled { self.isSettled = true }
                return
            }
            let aligned = abs(nearest.offset) < 0.01
            if self.holdsSettledPage {
                let held = aligned && nearest.index == self.pendingSettleIndex && !self.rawScrolling
                if held {
                    self.holdsSettledPage = false
                    self.snapArmed = false
                    self.pendingSettleIndex = nil
                    self.ignoreStuckScrolling = false
                } else if !self.isSettled {
                    self.isSettled = true
                }
                if !held {
                    if self.snapArmed, self.settleAttempts < 8 {
                        self.settleAttempts += 1
                        self.schedule(after: .milliseconds(16))
                    }
                    return
                }
            }
            let settled = aligned && !self.isScrolling
            if self.isSettled != settled { self.isSettled = settled }
            // The final offset KVO can arrive before UIKit clears deceleration.
            if aligned && mounted.contains(where: { $0.scroll?.isDecelerating == true }) {
                self.schedule(after: .milliseconds(16))
            }
            guard self.lastPage?.index != nearest.index || self.lastPage?.offset != nearest.offset else { return }
            self.lastPage = nearest
            mounted.first?.onPage?(nearest.index, nearest.offset)
        }
    }
}

struct PhotoPreviewPageObserver: UIViewRepresentable {
    let observation: PhotoPreviewPagerObservation
    let index: Int
    let onPage: (Int, CGFloat) -> Void

    func makeUIView(context: Context) -> Marker { Marker() }
    func updateUIView(_ view: Marker, context: Context) {
        view.index = index; view.onPage = onPage
        view.observation = observation
        view.attach()
        observation.schedule()
    }
    static func dismantleUIView(_ view: Marker, coordinator: ()) {
        view.detach(); view.onPage = nil; view.observation = nil
    }

    final class Marker: UIView {
        var index = 0
        var onPage: ((Int, CGFloat) -> Void)?
        var observation: PhotoPreviewPagerObservation?
        private(set) weak var scroll: UIScrollView?
        private var offsetObservation: NSKeyValueObservation?
        private var measuredFrame = CGRect.null
        override init(frame: CGRect) { super.init(frame: frame); isUserInteractionEnabled = false }
        required init?(coder: NSCoder) { nil }
        override func didMoveToWindow() {
            super.didMoveToWindow()
            if window == nil { detach() } else { attach() }
        }
        override func layoutSubviews() {
            super.layoutSubviews(); attach()
            // Visual lifting/scaling does not change the page's local layout.
            // Do not measure every mounted page again for that kind of layout pass.
            if measuredFrame != frame {
                measuredFrame = frame
                observation?.schedule()
            }
        }
        func attach() {
            guard window != nil, scroll == nil else { return }
            var ancestor = superview
            while let view = ancestor {
                if let pager = view as? UIScrollView {
                    scroll = pager
                    pager.panGestureRecognizer.addTarget(self, action: #selector(panChanged(_:)))
                    offsetObservation = pager.observe(\.contentOffset, options: [.new]) { [weak self] scroll, _ in
                        MainActor.assumeIsolated {
                            guard let observation = self?.observation else { return }
                            if observation.correctDrivenOffset(scroll) { return }
                            observation.schedule()
                        }
                    }
                    observation?.add(self)
                    return
                }
                ancestor = view.superview
            }
        }
        @objc private func panChanged(_ sender: UIPanGestureRecognizer) {
            observation?.noteUserPan(sender.state)
        }

        func detach() {
            observation?.remove(self)
            scroll?.panGestureRecognizer.removeTarget(self, action: #selector(panChanged(_:)))
            offsetObservation = nil; scroll = nil; measuredFrame = .null
        }
    }
}
