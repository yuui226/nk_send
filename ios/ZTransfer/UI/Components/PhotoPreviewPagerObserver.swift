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
    @Published private(set) var isSettled = true

    var isScrolling: Bool {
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

    /// Drive the native pager through real intermediate offsets. Changing a
    /// PageTabView selection can jump immediately while its input is locked.
    func animatePage(from source: Int, to destination: Int, milliseconds: Int64) async throws {
        let mounted = pages.values.compactMap(\.view).filter { $0.window != nil }
        guard let page = mounted.first(where: { $0.index == source }),
              let scroll = page.scroll, page.bounds.width > 0 else { return }
        let start = scroll.contentOffset
        let sourceRect = page.convert(page.bounds, to: scroll)
        let targetCenter = mounted.first(where: { $0.index == destination && $0.scroll === scroll })
            .map { $0.convert($0.bounds, to: scroll).midX }
            ?? (sourceRect.midX + CGFloat(destination - source) * sourceRect.width)
        let delta = targetCenter - scroll.bounds.midX
        let clock = ContinuousClock()
        let started = clock.now
        let motion = ZTransferAndroidMotion.tween(milliseconds: milliseconds)
        let duration = motion.durationNanos(from: 0, to: 1, velocity: 0)
        while scroll.window != nil {
            try await ZTransferNextDisplayFrame.wait()
            let elapsed = started.duration(to: clock.now).components
            let nanos = elapsed.seconds * 1_000_000_000 + elapsed.attoseconds / 1_000_000_000
            let progress = motion.sample(at: nanos, from: 0, to: 1, velocity: 0).value
            scroll.setContentOffset(CGPoint(x: start.x + delta * CGFloat(progress), y: start.y), animated: false)
            if nanos >= duration { return }
        }
    }

    func unlockPaging() {
        lockedScroll?.panGestureRecognizer.isEnabled = panWasEnabled
        lockedScroll = nil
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
            guard let nearest = nearestPreviewPage(offsets: offsets) else { return }
            let aligned = abs(nearest.offset) < 0.01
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
                    pager.panGestureRecognizer.addTarget(self, action: #selector(panChanged))
                    offsetObservation = pager.observe(\.contentOffset, options: [.new]) { [weak self] _, _ in
                        MainActor.assumeIsolated { self?.observation?.schedule() }
                    }
                    observation?.add(self)
                    return
                }
                ancestor = view.superview
            }
        }
        @objc private func panChanged() { observation?.schedule() }

        func detach() {
            observation?.remove(self)
            scroll?.panGestureRecognizer.removeTarget(self, action: #selector(panChanged))
            offsetObservation = nil; scroll = nil; measuredFrame = .null
        }
    }
}
