import SwiftUI
import UIKit

@MainActor
final class PreviewDeletePull: ObservableObject {
    @Published var distance: CGFloat = 0
    var ownsTouch = false
}

/// PreviewDeleteControl.kt. Finger travel and presentation travel are independent;
/// the gesture stays captured when the lever contracts.
struct PreviewDeleteControl: View {
    enum VisualState: Equatable { case idle, deleting, succeeded, failed }
    static let threshold: CGFloat = 64
    private static let bouncy = Animation.interpolatingSpring(mass: 1, stiffness: 400, damping: 20)
    private static let shrink = Animation.timingCurve(0.4, 0, 0.2, 1, duration: 0.22)
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var scheme
    @AppStorage("skin_preset") private var skinPreset = ZTransferButtonSkin.defaultPreset.rawValue
    @ObservedObject var motion: PreviewDeletePull
    private var distance: CGFloat { motion.distance }
    @Binding var expanded: Bool
    let eligible: Bool
    let visualState: VisualState
    private var busy: Bool { visualState != .idle }
    let blockedKey: String?
    let canConfirm: () -> Bool
    let onPullStarted: () -> Void
    let onBlocked: () -> Void
    let onConfirm: () -> Void
    var haptics: ZTransferHaptics = .shared
    @State private var tracking = false
    @State private var beganExpanded = false
    @State private var vertical = false
    @State private var dragOriginY: CGFloat = 0
    @State private var rejected = false
    @State private var thresholdTicked = false
    @State private var returnTask: Task<Void, Never>?
    @State private var bounce: CGFloat?
    @State private var bounceVelocity: CGFloat = 0
    @State private var blinkStarted: ContinuousClock.Instant?
    @State private var lastBlinkAlpha: CGFloat = 1
    @State private var resultAlpha: CGFloat
    @State private var resultScale: CGFloat
    @State private var resultSucceeded: Bool
    @State private var confirmedRetract = false

    init(
        motion: PreviewDeletePull,
        expanded: Binding<Bool>,
        eligible: Bool,
        visualState: VisualState,
        blockedKey: String?,
        canConfirm: @escaping () -> Bool,
        onPullStarted: @escaping () -> Void,
        onBlocked: @escaping () -> Void,
        onConfirm: @escaping () -> Void,
        haptics: ZTransferHaptics = .shared
    ) {
        self.motion = motion
        self._expanded = expanded
        self.eligible = eligible
        self.visualState = visualState
        self.blockedKey = blockedKey
        self.canConfirm = canConfirm
        self.onPullStarted = onPullStarted
        self.onBlocked = onBlocked
        self.onConfirm = onConfirm
        self.haptics = haptics
        let isResult = visualState == .succeeded || visualState == .failed
        _resultAlpha = State(initialValue: isResult ? 1 : 0)
        _resultScale = State(initialValue: isResult ? 1 : 0.55)
        _resultSucceeded = State(initialValue: visualState == .succeeded)
    }

    private var progress: CGFloat { min(max(distance / Self.threshold, 0), 1) }
    private var armed: Bool { vertical && distance >= Self.threshold }
    private var available: Bool { eligible && !busy && scenePhase == .active }
    private var travel: CGFloat {
        let threshold = Self.threshold
        if distance <= threshold {
            let unit = distance / threshold
            return threshold * (unit - 0.14 * unit * unit)
        }
        let maximum = threshold * 0.34
        return threshold * 0.86 + maximum * (1 - exp(-(distance - threshold) * 0.72 / maximum))
    }

    var body: some View {
        let title = AppLocalized.resource("preview_delete_pull")
        let labelWidth = ceil((title as NSString).size(withAttributes: [.font: UIFont.systemFont(ofSize: 12, weight: .medium)]).width) + 4
        let showLabel = expanded && !busy && !confirmedRetract
        let retract = CGFloat(ZTransferAndroidMotion.tween(milliseconds: 1_000).sample(
            at: Int64(progress * 1_000_000_000), from: 0, to: 1, velocity: 0).value)
        let rawY = bounce ?? (vertical ? travel : 0)
        let y = rawY < 0 ? -6 * (1 - exp(rawY / 6)) : rawY
        let pullStretch = min(max((distance - Self.threshold) / Self.threshold, 0), 1) * 0.055
        let speedStretch = min(max(-bounceVelocity / 1100, 0), 0.08)
        let squash = min(max(-y / 6, 0), 1) * 0.07
        let scaleY = vertical ? 1 + pullStretch : (bounce == nil ? 1 : 1 + speedStretch - squash)
        let scaleX = vertical ? 1 - pullStretch * 0.55 : (bounce == nil ? 1 : 1 - speedStretch * 0.55 + squash * 0.75)
        PreviewDeleteLabelPresentation(width: showLabel ? labelWidth : 0) { animatedWidth in
            let visibleWidth = (max(0, animatedWidth) * (1 - retract)).rounded()
            PreviewDeleteArmedPresentation(fraction: armed ? 1 : 0) { fraction in
                PreviewDeleteResultTintPresentation(alpha: resultAlpha) { animatedResultAlpha in
                    chrome(title: title, showLabel: showLabel, retract: retract, visibleWidth: visibleWidth,
                           armedFraction: fraction, animatedResultAlpha: animatedResultAlpha)
                }
            }
            .animation(.interpolatingSpring(mass: 1, stiffness: 1500, damping: sqrt(1500)), value: armed)
            .scaleEffect(x: scaleX, y: scaleY)
            .offset(y: y)
            .overlay(alignment: .leading) {
                let horizontalSlop = min(6, max(0, (48 - (36 + visibleWidth)) / 2))
                PreviewDeleteTouchInput(
                    enabled: available,
                    busy: busy,
                    canPull: expanded && available,
                    horizontalTapInset: 6 - horizontalSlop,
                    onMove: updatePull,
                    onRelease: finishPull,
                    onCancel: resetPull,
                    onTouchEnded: { motion.ownsTouch = false }
                )
                    .frame(width: 48 + visibleWidth, height: 48)
                    .offset(x: -6)
                    .accessibilityHidden(true)
            }
        }
        .animation(confirmedRetract ? nil : (showLabel ? Self.bouncy : Self.shrink), value: showLabel)
        .contentShape(Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(AppLocalized.resource("preview_delete_camera_photo"))
        .accessibilityValue(visualState == .deleting ? AppLocalized.resource("preview_delete_in_progress")
            : (armed ? AppLocalized.resource("preview_delete_release") : blockedKey.map { AppLocalized.resource($0) } ?? ""))
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("preview-delete")
        .accessibilityAction {
            guard expanded || available else { return }
            toggleExpanded()
        }
        .accessibilityActions {
            if expanded && available {
                Button(AppLocalized.resource("preview_delete_confirm")) {
                    guard canConfirm() else { return }
                    onPullStarted()
                    confirm()
                }
            }
        }
        .onChange(of: visualState) { state in
            if state == .deleting { blinkStarted = .now }
            if state == .idle && !expanded { confirmedRetract = false }
            let result = state == .succeeded || state == .failed
            if result {
                lastBlinkAlpha = blinkAlpha()
                resultSucceeded = state == .succeeded
            }
            withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.24)) { resultAlpha = result ? 1 : 0 }
            withAnimation(result ? Self.bouncy : .timingCurve(0.4, 0, 0.2, 1, duration: 0.12)) { resultScale = result ? 1 : 0.55 }
        }
        .onChange(of: expanded) { if !$0 { confirmedRetract = false } }
        .onChange(of: available) { if !$0 && tracking { resetPull() } }
        .onDisappear {
            returnTask?.cancel()
            bounce = nil; bounceVelocity = 0; confirmedRetract = false
            motion.ownsTouch = false
            motion.distance = 0
        }
    }

    private func chrome(title: String, showLabel: Bool, retract: CGFloat, visibleWidth: CGFloat,
                        armedFraction: CGFloat, animatedResultAlpha: CGFloat) -> some View {
        let error = ZTransferColors.statusError
        let success = ZTransferColors.statusConnected
        let tint = resultSucceeded ? success : error
        let successWeight = resultSucceeded ? animatedResultAlpha * 0.28 : 0
        let totalTint = min(armedFraction + animatedResultAlpha * 0.28, 1)
        return HStack(spacing: 0) {
            ZStack {
                TimelineView(.animation(paused: visualState != .deleting)) { _ in
                    let alpha = visualState == .deleting ? blinkAlpha()
                        : (busy ? lastBlinkAlpha : (blockedKey == nil ? 0.76 + 0.24 * progress : 0.42))
                    Image(systemName: "trash.fill").font(.system(size: 16, weight: .medium))
                        .foregroundStyle(error.mix(with: .white, by: armedFraction, scheme: scheme))
                        .opacity(alpha * (1 - animatedResultAlpha))
                        .scaleEffect((1 + 0.16 * progress + 0.10 * armedFraction) * (1 - 0.35 * animatedResultAlpha))
                        .rotationEffect(.degrees(-24 * animatedResultAlpha))
                }
                Image(systemName: resultSucceeded ? "checkmark" : "xmark")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(tint)
                    .scaleEffect(resultScale)
                    .opacity(animatedResultAlpha)
                    .rotationEffect(.degrees((resultSucceeded ? 18 : -18) * (1 - animatedResultAlpha)))
            }
            .frame(width: 18, height: 36)
            .padding(.leading, 9)
            Text(title).font(.system(size: 12, weight: .medium)).lineLimit(1).fixedSize()
                .foregroundStyle(error.opacity(blockedKey == nil ? 1 : 0.42).mix(with: .white, by: armedFraction, scheme: scheme))
                .padding(.horizontal, 2)
                .opacity(max(0, 1 - retract * 1.35))
                .opacity(showLabel ? 1 : 0)
                .animation((busy || confirmedRetract) ? nil : showLabel
                    ? .interpolatingSpring(mass: 1, stiffness: 400, damping: 40)
                    : .timingCurve(0.4, 0, 0.2, 1, duration: 0.15), value: showLabel)
                .frame(width: visibleWidth, alignment: .leading)
                .clipped()
            Color.clear.frame(width: 9, height: 1)
        }
        .frame(height: 36, alignment: .leading)
        .background {
            ZTransferButtonMaterialSurface(skin: .init(storedValue: skinPreset), cornerRadius: 10,
                showOutline: false,
                tintColor: error.mix(with: success, by: totalTint > 0.001 ? successWeight / totalTint : 0, scheme: scheme),
                tintProgress: totalTint)
        }
    }

    private func blinkAlpha() -> CGFloat {
        guard let started = blinkStarted else { return 1 }
        let elapsed = started.duration(to: .now).components
        let seconds = Double(elapsed.seconds) + Double(elapsed.attoseconds) / 1e18
        let cycle = max(0, seconds).truncatingRemainder(dividingBy: 0.76)
        let phase = cycle <= 0.38 ? cycle : 0.76 - cycle
        let timing = ZTransferAndroidMotion.tween(milliseconds: 380)
        return CGFloat(timing.sample(at: Int64(phase * 1_000_000_000), from: 1, to: 0.25, velocity: 0).value)
    }

    private func updatePull(_ translation: CGSize) {
        guard scenePhase == .active, !busy else { return }
        if !tracking {
            tracking = true
            motion.ownsTouch = true
            beganExpanded = expanded && available && canConfirm()
            if beganExpanded { onPullStarted() }
        }
        guard !rejected else { return }
        let x = translation.width, y = translation.height
        if !vertical, hypot(x, y) > 8 {
            guard beganExpanded, available, y > abs(x) else { rejected = true; return }
            returnTask?.cancel()
            bounce = nil; bounceVelocity = 0
            dragOriginY = y
            vertical = true
        }
        guard vertical, available else { return }
        motion.distance = max(0, y - dragOriginY)
        if distance >= Self.threshold, !thresholdTicked {
            thresholdTicked = true
            haptics.play(.deleteThreshold)
        } else if distance < Self.threshold * 0.85, thresholdTicked {
            thresholdTicked = false
            haptics.play(.selection)
        }
    }

    private func finishPull(_ translation: CGSize) {
        guard tracking else { return }
        defer { resetPull() }
        if vertical {
            updatePull(translation)
            if distance >= Self.threshold, expanded, available, canConfirm() { confirm() }
        } else if !rejected, hypot(translation.width, translation.height) <= 8 {
            toggleExpanded()
        }
    }

    private func resetPull() {
        guard tracking else { return }
        let from = travel
        let pull = distance
        let shouldReturn = vertical
        motion.ownsTouch = false
        tracking = false; beganExpanded = false; vertical = false; rejected = false; thresholdTicked = false
        guard shouldReturn else { return }
        returnTask?.cancel()
        guard from > 0.5 else { motion.distance = 0; bounce = nil; return }
        let spring = ZTransferAndroidMotion.underdampedSpring(stiffness: 480, dampingRatio: 0.54, threshold: 0.25)
        let duration = spring.durationNanos(from: Float(from), to: 0, velocity: 0)
        bounce = from
        returnTask = Task { @MainActor in
            let start = ContinuousClock.now
            while !Task.isCancelled {
                let elapsed = start.duration(to: .now).components
                let nanos = elapsed.seconds * 1_000_000_000 + elapsed.attoseconds / 1_000_000_000
                if nanos >= duration { break }
                let frame = spring.sample(at: nanos, from: Float(from), to: 0, velocity: 0)
                bounce = CGFloat(frame.value)
                bounceVelocity = CGFloat(frame.velocity)
                motion.distance = pull * min(1, max(0, CGFloat(frame.value) / from))
                do { try await Task.sleep(for: .milliseconds(8)) } catch { return }
            }
            if !Task.isCancelled {
                bounce = nil; bounceVelocity = 0; motion.distance = 0
            }
        }
    }

    private func toggleExpanded() {
        guard !busy else { return }
        guard expanded || (available && canConfirm()) else { onBlocked(); return }
        confirmedRetract = false
        haptics.play(.selection)
        expanded.toggle()
    }

    private func confirm() {
        confirmedRetract = true
        haptics.play(.selection)
        onConfirm()
    }
}

/// The glass and hit area use the animated width before finger-driven retraction.
private struct PreviewDeleteLabelPresentation<Content: View>: View, Animatable {
    var width: CGFloat
    @ViewBuilder let content: (CGFloat) -> Content

    nonisolated var animatableData: CGFloat {
        get { width }
        set { width = newValue }
    }

    var body: some View { content(width) }
}

/// Only the armed tint and glyph spring. The lever's translation stays under the finger.
private struct PreviewDeleteArmedPresentation<Content: View>: View, Animatable {
    var fraction: CGFloat
    @ViewBuilder let content: (CGFloat) -> Content

    nonisolated var animatableData: CGFloat {
        get { fraction }
        set { fraction = newValue }
    }

    var body: some View { content(fraction) }
}

private struct PreviewDeleteResultTintPresentation<Content: View>: View, Animatable {
    var alpha: CGFloat
    @ViewBuilder let content: (CGFloat) -> Content

    nonisolated var animatableData: CGFloat {
        get { alpha }
        set { alpha = newValue }
    }

    var body: some View { content(alpha) }
}

/// Owns just one finger from down to release. UIKit delivers interruptions
/// directly so a cancelled or multi-touch pull cannot commit a delete.
struct PreviewDeleteTouchInput: UIViewRepresentable {
    var enabled: Bool = true
    var busy: Bool = false
    var canPull: Bool = true
    var horizontalTapInset: CGFloat = 0
    let onMove: (CGSize) -> Void
    let onRelease: (CGSize) -> Void
    let onCancel: () -> Void
    var onTouchEnded: () -> Void = {}

    func makeUIView(context: Context) -> Input {
        let view = Input()
        view.isMultipleTouchEnabled = true
        view.lastEnabled = enabled
        view.lastBusy = busy
        return view
    }

    func updateUIView(_ view: Input, context: Context) {
        view.move = onMove
        view.release = onRelease
        view.cancel = onCancel
        view.touchEnded = onTouchEnded
        view.canPull = canPull
        view.horizontalTapInset = horizontalTapInset
        // Mirror Compose `.pointerInput(file, enabled, busy)`: only restart an
        // in-progress gesture when `enabled` or `busy` transitions mid-touch,
        // so tapping an already-disabled delete button still reaches `onRelease`.
        let keyChanged = (view.lastEnabled != enabled) || (view.lastBusy != busy)
        view.lastEnabled = enabled
        view.lastBusy = busy
        if keyChanged && view.hasActiveTouch { view.reset() }
    }

    final class Input: UIView {
        var move: (CGSize) -> Void = { _ in }
        var release: (CGSize) -> Void = { _ in }
        var cancel: () -> Void = {}
        var touchEnded: () -> Void = {}
        var canPull = true
        var horizontalTapInset: CGFloat = 0
        var lastEnabled = true
        var lastBusy = false
        private var finger: UITouch?
        var hasActiveTouch: Bool { finger != nil }
        private var origin = CGPoint.zero
        private var boundsAtDown = CGRect.zero
        private var pulling = false
        private var gestureRejected = false

        private func hasUnexpectedOtherTouches(_ event: UIEvent?, allowed: UITouch) -> Bool {
            guard let ownTouches = event?.touches(for: self) else { return false }
            return ownTouches.contains { $0 !== allowed && $0.phase != .ended && $0.phase != .cancelled }
        }

        private func withinTapBounds(_ point: CGPoint) -> Bool {
            boundsAtDown.insetBy(dx: horizontalTapInset, dy: 0).contains(point)
        }

        override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
            guard finger == nil, touches.count == 1, let touch = touches.first,
                  !hasUnexpectedOtherTouches(event, allowed: touch),
                  let window, window.isKeyWindow else { reset(); return }
            finger = touch
            gestureRejected = false
            pulling = false
            origin = touch.location(in: window)
            boundsAtDown = convert(bounds, to: window)
            move(.zero)
        }

        override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
            guard let finger, touches.contains(finger),
                  !hasUnexpectedOtherTouches(event, allowed: finger),
                  let window, window.isKeyWindow else { reset(); return }
            if gestureRejected { return }
            let point = finger.location(in: window)
            let delta = CGSize(width: point.x - origin.x, height: point.y - origin.y)
            if !pulling && hypot(delta.width, delta.height) > 8 {
                guard canPull, delta.height > abs(delta.width) else {
                    // Keep `finger` claimed until lift so the parent queue-swipe
                    // recognizer cannot hijack a drag that started on the delete
                    // button (matching Compose consuming `down`).
                    gestureRejected = true
                    move(delta)
                    return
                }
                pulling = true
            }
            guard pulling || withinTapBounds(point) else {
                gestureRejected = true
                move(delta)
                return
            }
            move(delta)
        }

        override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
            guard let finger, touches.contains(finger),
                  !hasUnexpectedOtherTouches(event, allowed: finger),
                  let window, window.isKeyWindow else { reset(); return }
            let point = finger.location(in: window)
            let delta = CGSize(width: point.x - origin.x, height: point.y - origin.y)
            let wasPulling = pulling
            let wasRejected = gestureRejected
            self.finger = nil
            pulling = false
            gestureRejected = false
            if !wasRejected, (wasPulling || withinTapBounds(point)) { release(delta) }
            else { cancel() }
            touchEnded()
        }

        override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) { reset() }
        override func didMoveToWindow() {
            super.didMoveToWindow()
            let center = NotificationCenter.default
            center.removeObserver(self, name: UIWindow.didResignKeyNotification, object: nil)
            if finger != nil { reset() }
            if let window {
                center.addObserver(self, selector: #selector(windowLostFocus),
                                   name: UIWindow.didResignKeyNotification, object: window)
            }
        }

        // Android invalidates the entire pointer sequence on focus loss, even
        // if the same window regains focus before the finger is released.
        @objc private func windowLostFocus() { if finger != nil { reset() } }

        deinit { NotificationCenter.default.removeObserver(self) }

        func reset() {
            finger = nil
            pulling = false
            gestureRejected = false
            cancel()
            touchEnded()
        }
    }
}

/// Freeze the image once in viewport coordinates. The resulting 16×12 or
/// 12×16 sprites are cropped once and drawn without per-frame clipping.
struct PreviewDeleteDissolve: View {
    struct Flake {
        var source: Image
        var frame: CGRect
        var trigger: CGFloat
        var duration: CGFloat
        var drift: CGVector
        var sway: CGFloat
        var cycles: CGFloat
        var tilt: CGFloat
        var endScale: CGFloat
    }

    let flakes: [Flake]
    let viewport: CGSize
    let fluttersVertically: Bool
    var startedAt = ContinuousClock.now
    static let duration: TimeInterval = 1.100

    init(image: UIImage, placement: PhotoPreviewImagePlacement) {
        viewport = placement.viewport
        let quarterTurns = (placement.rotation / 90).rounded()
        // Android's orthogonal sprite route compresses the bitmap's x axis.
        fluttersVertically = abs(placement.rotation - quarterTurns * 90) < 0.01 &&
            abs(quarterTurns.truncatingRemainder(dividingBy: 2)) == 1
        let visible = placement.image.intersection(CGRect(origin: .zero, size: placement.viewport))
        guard !visible.isNull, !visible.isEmpty, image.size.width > 0, image.size.height > 0 else {
            flakes = []
            return
        }
        let angle = placement.rotation * .pi / 180
        let aspect = image.size.width / image.size.height
        let width = placement.image.width / (abs(cos(angle)) + abs(sin(angle)) / aspect)
        let textureSize = CGSize(width: width, height: width / aspect)
        let frozen = UIGraphicsImageRenderer(size: visible.size).image { renderer in
            let context = renderer.cgContext
            context.translateBy(x: placement.image.midX - visible.minX, y: placement.image.midY - visible.minY)
            context.rotate(by: angle)
            image.draw(in: CGRect(x: -textureSize.width / 2, y: -textureSize.height / 2,
                                  width: textureSize.width, height: textureSize.height))
        }
        guard let bitmap = frozen.cgImage else { flakes = []; return }
        let landscape = placement.image.width >= placement.image.height
        let columns = landscape ? 16 : 12
        let rows = landscape ? 12 : 16
        let aspectX: CGFloat = landscape ? CGFloat(columns) / CGFloat(rows) : 1
        let aspectY: CGFloat = landscape ? 1 : CGFloat(rows) / CGFloat(columns)
        let along = CGFloat.random(in: 0...0.36), inset = CGFloat.random(in: 0...0.06)
        let origin = Bool.random() ? CGPoint(x: along, y: inset) : CGPoint(x: inset, y: along)
        let corners: [CGPoint] = [.zero, CGPoint(x: 1, y: 0), CGPoint(x: 0, y: 1), CGPoint(x: 1, y: 1)]
        let farthest = max(0.001, corners.map { hypot(($0.x - origin.x) * aspectX, ($0.y - origin.y) * aspectY) }.max() ?? 1)
        let breeze = CGFloat.random(in: 18...48) * .pi / 180
        let travel = min(visible.width, visible.height) * 0.34
        flakes = (0..<(rows * columns)).compactMap { index in
            let row = index / columns, column = index % columns
            let pixelX = column * bitmap.width / columns, pixelY = row * bitmap.height / rows
            let pixelWidth = (column + 1) * bitmap.width / columns - pixelX
            let pixelHeight = (row + 1) * bitmap.height / rows - pixelY
            guard let sprite = bitmap.cropping(to: CGRect(x: pixelX, y: pixelY, width: pixelWidth, height: pixelHeight)) else { return nil }
            let frame = CGRect(x: visible.minX + CGFloat(pixelX) / frozen.scale,
                               y: visible.minY + CGFloat(pixelY) / frozen.scale,
                               width: CGFloat(pixelWidth) / frozen.scale, height: CGFloat(pixelHeight) / frozen.scale)
            let radialX = ((CGFloat(column) + 0.5) / CGFloat(columns) - origin.x) * aspectX
            let radialY = ((CGFloat(row) + 0.5) / CGFloat(rows) - origin.y) * aspectY
            let distance = hypot(radialX, radialY)
            let trigger = min(max(0, distance / farthest * 0.42 + CGFloat.random(in: -0.055...0.055)), 0.46)
            let radialWeight = distance > 0.001 ? 0.55 / distance : 0
            let windX = radialX * radialWeight + cos(breeze) * 0.45
            let windY = radialY * radialWeight + sin(breeze) * 0.45
            let windLength = max(0.001, hypot(windX, windY))
            let variance = CGFloat.random(in: -14...14) * .pi / 180
            let speed = CGFloat.random(in: 0.68...1.32) * travel
            let sign: CGFloat = Bool.random() ? 1 : -1
            return Flake(source: Image(decorative: sprite, scale: frozen.scale), frame: frame, trigger: trigger,
                duration: min(1 - trigger, CGFloat.random(in: 0.38...0.54)),
                drift: CGVector(dx: (windX * cos(variance) - windY * sin(variance)) * speed / windLength,
                                dy: (windX * sin(variance) + windY * cos(variance)) * speed / windLength),
                sway: sign * CGFloat.random(in: 0.08...0.24) * travel, cycles: .random(in: 0.75...1.40),
                tilt: sign * .random(in: 14...40), endScale: .random(in: 0.16...0.34))
        }
    }

    var body: some View {
        TimelineView(.animation) { _ in
            let progress = Self.progress(since: startedAt)
            Canvas { context, size in
                guard progress < 1 else { return }
                var context = context
                context.clip(to: Path(CGRect(origin: .zero, size: CGSize(
                    width: min(viewport.width, size.width), height: min(viewport.height, size.height)))))
                for flake in flakes where progress <= flake.trigger { context.draw(flake.source, in: flake.frame) }
                for flake in flakes where progress > flake.trigger {
                    let t = (progress - flake.trigger) / flake.duration
                    guard t < 1 else { continue }
                    let ease = t * t * (2 - t)
                    let fade = min(1, max(0, (t - 0.28) / 0.72))
                    let flutter = 1 - 0.32 * (0.5 - 0.5 * cos(t * flake.cycles * .pi * 3))
                    let sway = sin(t * flake.cycles * .pi * 2) * flake.sway * t
                    let length = max(1, hypot(flake.drift.dx, flake.drift.dy))
                    let scale = 1 - (1 - flake.endScale) * t * t
                    var sprite = context
                    sprite.opacity = min(1 - fade * fade * (3 - 2 * fade), max(0, (1 - progress) / 0.14))
                    sprite.translateBy(x: flake.frame.midX + flake.drift.dx * ease - flake.drift.dy / length * sway,
                                       y: flake.frame.midY + flake.drift.dy * ease + flake.drift.dx / length * sway)
                    sprite.rotate(by: .degrees(flake.tilt * ease))
                    sprite.scaleBy(x: fluttersVertically ? scale : scale * flutter,
                                   y: fluttersVertically ? scale * flutter : scale)
                    sprite.draw(flake.source, in: CGRect(x: -flake.frame.width / 2, y: -flake.frame.height / 2,
                                                          width: flake.frame.width, height: flake.frame.height))
                }
            }
        }.accessibilityHidden(true).allowsHitTesting(false)
    }

    static func progress(since start: ContinuousClock.Instant) -> Double {
        let elapsed = start.duration(to: .now).components
        return min(1, max(0, (Double(elapsed.seconds) + Double(elapsed.attoseconds) / 1e18) / duration))
    }
}

struct PreviewDeleteArtwork: ViewModifier {
    let file: UInt32
    let deleted: UInt32?
    let dissolve: PreviewDeleteDissolve?
    let startedAt: ContinuousClock.Instant?

    func body(content: Content) -> some View {
        if file == deleted, let startedAt {
            if let dissolve { content.hidden().overlay { dissolve } }
            else {
                TimelineView(.animation) { _ in
                    content.opacity(1 - PreviewDeleteDissolve.progress(since: startedAt))
                }
            }
        } else { content }
    }
}

struct PreviewDeleteClosingOpacity: ViewModifier {
    let startedAt: ContinuousClock.Instant?

    func body(content: Content) -> some View {
        TimelineView(.animation(paused: startedAt == nil)) { _ in
            let progress = startedAt.map(PreviewDeleteDissolve.progress(since:)) ?? 0
            content.opacity(min(1, max(0, (1 - progress) / 0.28)))
        }
    }
}
