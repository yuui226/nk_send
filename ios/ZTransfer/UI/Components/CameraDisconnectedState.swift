import SwiftUI
import UIKit
import Combine

/// Same bar geometry and disconnected strike as Android StaSignalIcon.
struct STASignalIcon: View {
    let connected: Bool
    var tint: Color = ZTransferColors.accentBlue

    var body: some View {
        Canvas { context, size in
            let unit = min(size.width, size.height) / 19
            let width = 3.2 * unit, gap = 1.65 * unit
            let bottom = size.height * 0.88
            let start = (size.width - width * 4 - gap * 3) / 2
            for (index, bar) in [5.0, 8, 11, 14].enumerated() {
                let height = bar * unit
                let rect = CGRect(x: start + CGFloat(index) * (width + gap),
                                  y: bottom - height, width: width, height: height)
                context.fill(Path(roundedRect: rect, cornerRadius: 1.35 * unit),
                             with: .color(tint.opacity(connected ? 1 : 0.28)))
            }
            if !connected {
                var strike = Path()
                strike.move(to: CGPoint(x: size.width * 0.15, y: size.height * 0.12))
                strike.addLine(to: CGPoint(x: size.width * 0.87, y: size.height * 0.88))
                context.stroke(strike, with: .color(tint),
                               style: StrokeStyle(lineWidth: 2.15 * unit, lineCap: .round))
            }
        }
        .accessibilityLabel(AppLocalized.resource(connected ? "sta_signal_connected" : "sta_signal_disconnected_reconnect"))
    }
}

/// No loading indicator supersedes this state when an empty session disconnects.
/// Existing thumbnails remain mounted; this is only the empty-catalog fallback.
struct CameraDisconnectedState: View {
    let mode: CameraPresentationMode
    let onRetrySTA: () -> Void
    @AppStorage("app_language") private var appLanguage = "system"

    var body: some View {
        let _ = appLanguage
        VStack(spacing: 0) {
            icon.frame(width: 64, height: 64)
            Spacer().frame(height: 16)
            Text(AppLocalized.resource(mode.disconnectedTitle))
                .zTransferTypography(.titleMedium, weight: .medium)
                .foregroundStyle(ZTransferColors.primaryText)
            Spacer().frame(height: 6)
            Text(AppLocalized.resource(mode.disconnectedHint))
                .zTransferTypography(.bodySmall)
                .foregroundStyle(ZTransferColors.secondaryText)
                .multilineTextAlignment(.center)
            if let action = mode.disconnectedAction {
                Spacer().frame(height: 20)
                Button {
                    onRetrySTA()
                } label: {
                    HStack(spacing: 6) {
                        Text(AppLocalized.resource(action))
                            .zTransferTypography(.labelLarge, weight: .medium)
                            .foregroundStyle(ZTransferColors.primaryText)
                    }.padding(.horizontal, 16).padding(.vertical, 10)
                }
                .buttonStyle(ZTransferGlassButtonStyle(cornerRadius: 22))
                .accessibilityIdentifier("disconnected-camera-action")
            }
        }
        .accessibilityIdentifier("disconnected-camera-\(mode.rawValue)")
    }

    @ViewBuilder private var icon: some View {
        CameraModeErrorIcon(mode: mode)
    }
}

/// Shared 64pt mode icon in disconnected/error style, matching Android's
/// `FileListEmptyState` so transport errors and camera rejections share one
/// consistent visual language instead of raw single-line error text.
struct CameraModeErrorIcon: View {
    let mode: CameraPresentationMode
    var tint: Color = ZTransferColors.statusError

    var body: some View {
        switch mode {
        case .usb:
            ClassicUSBIcon(tint: tint)
        case .sta:
            STASignalIcon(connected: false, tint: tint)
        case .ap:
            Image(systemName: "wifi.slash")
                .resizable()
                .scaledToFit()
                .foregroundStyle(tint)
        }
    }
}

/// Android-aligned error placeholder for non-disconnect camera failures (e.g.
/// camera busy, storage unavailable, or protocol rejection): 64pt mode icon,
/// inferred cause title, friendly hint, optional compact error code, and retry.
struct CameraErrorStateView: View {
    let mode: CameraPresentationMode
    let failure: CameraUserFailure
    let onRetry: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            CameraModeErrorIcon(mode: mode)
                .frame(width: 64, height: 64)
            Spacer().frame(height: 16)
            Text(failure.title)
                .zTransferTypography(.titleMedium, weight: .medium)
                .foregroundStyle(ZTransferColors.primaryText)
                .multilineTextAlignment(.center)
            Spacer().frame(height: 6)
            Text(failure.message)
                .zTransferTypography(.bodySmall)
                .foregroundStyle(ZTransferColors.secondaryText)
                .multilineTextAlignment(.center)
            if let formattedCode = failure.formattedCode {
                Spacer().frame(height: 6)
                Text(formattedCode)
                    .zTransferTypography(.labelSmall)
                    .foregroundStyle(ZTransferColors.secondaryText.opacity(0.72))
                    .multilineTextAlignment(.center)
            }
            Spacer().frame(height: 20)
            Button(action: onRetry) {
                HStack(spacing: 6) {
                    Text(AppLocalized.resource("retry"))
                        .zTransferTypography(.labelLarge, weight: .medium)
                        .foregroundStyle(ZTransferColors.primaryText)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
            }
            .buttonStyle(ZTransferGlassButtonStyle(cornerRadius: 22))
            .accessibilityIdentifier("camera-error-retry")
        }
        .accessibilityIdentifier("camera-error-\(mode.rawValue)")
    }
}

/// Android offline SignalPill: 1→1.09, 550ms FastOutSlowIn, reversing.
/// Remove the animation owner when online, so no idle frame work remains.
struct DisconnectedSignalBreath: ViewModifier {
    let connected: Bool
    func body(content: Content) -> some View {
        if connected { content }
        else { OfflineSignalBreath { content } }
    }
}

private struct OfflineSignalBreath<Content: View>: View {
    @ViewBuilder let content: Content
    @State private var origin = Date()
    @Environment(\.scenePhase) private var scenePhase
    var body: some View {
        NativeAttentionHost(configuration: .init(
            kind: .scalePulse(minimum: 1, maximum: 1.09, halfPeriod: 0.55),
            origin: origin, enabled: true, paused: scenePhase != .active)) { content }
    }
}


/// FileListSignalPill: a 120 ms FastOutSlowIn pulse followed by Motion.bouncy.
/// Retriggering interrupts from the displayed value, independently of breath.
struct PhotoListSignalAttentionMotion {
    private(set) var scale = ZTransferScalarAnimation(value: 1)
    private var returning = false
    mutating func trigger() {
        returning = false
        scale.retarget(1.15, using: .tween(milliseconds: 120), force: true)
    }
    mutating func advance(_ nanos: Int64) {
        scale.advance(frameNanos: nanos)
        if !scale.isRunning, !returning {
            returning = true
            scale.retarget(1, using: .underdampedSpring(stiffness: 400, dampingRatio: 0.5))
        }
    }
}

@MainActor
final class PhotoListSignalAttentionClock: NSObject, @preconcurrency ObservableObject {
    let objectWillChange = ObservableObjectPublisher()
    private(set) var motion = PhotoListSignalAttentionMotion()
    private var link: CADisplayLink?
    @MainActor
    private final class Target: NSObject {
        weak var owner: PhotoListSignalAttentionClock?
        init(_ owner: PhotoListSignalAttentionClock) { self.owner = owner }
        @objc func frame(_ link: CADisplayLink) {
            guard let owner else { link.invalidate(); return }
            owner.frame(link)
        }
    }
    func trigger() {
        motion.trigger()
        guard link == nil else { return }
        let next = CADisplayLink(target: Target(self), selector: #selector(Target.frame(_:)))
        link = next
        next.add(to: .main, forMode: .common)
    }
    @objc private func frame(_ sender: CADisplayLink) {
        let previous = motion.scale.value
        motion.advance(Int64(sender.timestamp * 1_000_000_000))
        if motion.scale.value != previous { objectWillChange.send() }
        if !motion.scale.isRunning { stop() }
    }
    func stop() {
        link?.invalidate()
        link = nil
        let changed = motion.scale.value != 1
        motion = PhotoListSignalAttentionMotion()
        if changed { objectWillChange.send() }
    }
}

/// The list owns the trigger; only this visual leaf observes display frames.
struct PhotoListSignalAttention: ViewModifier {
    @ObservedObject var clock: PhotoListSignalAttentionClock
    func body(content: Content) -> some View {
        content.scaleEffect(CGFloat(clock.motion.scale.value))
    }
}
