import SwiftUI
import UIKit

/// RemoteSelfTimerUi.kt: staged settings remain editable between shots.
struct RemoteSelfTimerPanel: View {
    let settings: RemoteSelfTimerSettings
    let anchor: CGRect?
    let hostSize: CGSize
    let landscape: Bool
    let closing: Bool
    let update: (RemoteSelfTimerSettings) -> Void
    let close: () -> Void
    let dismiss: () -> Void

    private var isSeries: Bool { RemoteSelfTimer.isSeries(settings.shotCount) }
    private var editable: Bool { settings.enabled && !closing }

    var body: some View {
        RemoteChoicePopup(anchor: anchor, hostSize: hostSize, landscape: landscape,
            width: 200, contentHeight: isSeries ? 196 : 150,
            closing: closing, trigger: .remoteSelfTimer, accessibilityID: "remote-self-timer-backdrop",
            close: close, dismiss: dismiss, minimumSpaceBelow: 152) { _ in
                ScrollView {
                    VStack(spacing: 0) {
                        DetentWheel(label: AppLocalized.resource("remote_tool_self_timer"),
                            options: [false, true], selected: settings.enabled,
                            optionLabel: { AppLocalized.resource($0 ? "setting_on" : "setting_off") },
                            onCommit: { set(\.enabled, $0) }, rowHeight: 16, wheelHeight: 42,
                            enabled: !closing, optionFontSize: 13,
                            accentColor: settings.enabled ? ZTransferColors.accentBlue : ZTransferColors.statusWaiting,
                            labelColor: settings.enabled ? nil : ZTransferColors.primaryText,
                            emphasized: settings.enabled, onDetent: detent)
                        parameter("remote_self_timer_delay_label", options: RemoteSelfTimer.options,
                                  setting: \.countdownSeconds, format: "remote_self_timer_seconds")
                        parameter("remote_self_timer_count_label", options: RemoteSelfTimer.shotCounts,
                                  setting: \.shotCount, format: "remote_self_timer_shots_format")
                        parameter("remote_self_timer_interval_label", options: RemoteSelfTimer.intervals,
                                  setting: \.intervalSeconds, format: "remote_self_timer_seconds",
                                  enabled: editable && isSeries)
                            .opacity(isSeries ? 1 : 0)
                            .animation(isSeries
                                ? .timingCurve(0.4, 0, 0.2, 1, duration: 0.18).delay(0.045)
                                : .timingCurve(0.4, 0, 0.2, 1, duration: 0.13), value: isSeries)
                            .frame(height: isSeries ? 46 : 0, alignment: .top)
                            .clipped()
                            .allowsHitTesting(isSeries)
                            .accessibilityHidden(!isSeries)
                            .animation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.24), value: isSeries)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                }
                .background(ZTransferColors.surface)
                .clipShape(RoundedRectangle(cornerRadius: 12))
            }
            .animation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.24), value: isSeries)
    }

    private func parameter(_ label: String, options: [Int],
                           setting: WritableKeyPath<RemoteSelfTimerSettings, Int>, format: String,
                           enabled: Bool? = nil) -> some View {
        let rowEnabled = enabled ?? editable
        return HStack(spacing: 8) {
            Text(AppLocalized.resource(label))
                .font(.system(size: 14))
                .foregroundStyle(ZTransferColors.primaryText.opacity(rowEnabled ? 1 : 0.45))
                .frame(maxWidth: .infinity, alignment: .leading)
            DetentWheel(label: "", options: options, selected: settings[keyPath: setting],
                optionLabel: { value in
                    value == -1 ? AppLocalized.resource("remote_self_timer_unlimited")
                        : String(format: AppLocalized.resource(format), value)
                }, onCommit: { set(setting, $0) }, rowHeight: 16, wheelHeight: 42,
                enabled: rowEnabled, optionFontSize: 13, onDetent: detent)
                .frame(width: 76)
                .accessibilityIdentifier("remote-self-timer-\(label)")
        }
        .padding(.top, 4)
        .padding(.leading, 8)
    }

    private func set<T>(_ keyPath: WritableKeyPath<RemoteSelfTimerSettings, T>, _ value: T) {
        var changed = settings
        changed[keyPath: keyPath] = value
        update(changed)
    }

    private func detent() { ZTransferHaptics.shared.play(.navigation) }
}

struct RemoteSelfTimerIcon: View {
    var seconds: Int? = nil
    var body: some View {
        if let seconds {
            Text(String(format: AppLocalized.resource("remote_self_timer_seconds"), seconds))
                .font(.system(size: 10, weight: .bold))
                .lineLimit(1)
                .fixedSize()
        } else {
            Canvas { context, size in
                let scale = size.width / 19
                context.scaleBy(x: scale, y: scale)
                var path = Path()
                path.addEllipse(in: CGRect(x: 3.2, y: 4.4, width: 12.6, height: 12.6))
                for (a, b) in [(CGPoint(x: 7.4, y: 1.5), CGPoint(x: 11.6, y: 1.5)),
                               (CGPoint(x: 9.5, y: 1.5), CGPoint(x: 9.5, y: 3.3)),
                               (CGPoint(x: 14.6, y: 5.6), CGPoint(x: 16.1, y: 4.1)),
                               (CGPoint(x: 9.5, y: 10.7), CGPoint(x: 9.5, y: 6.9))] {
                    path.move(to: a); path.addLine(to: b)
                }
                context.stroke(path, with: .foreground, style: StrokeStyle(lineWidth: 1.6, lineCap: .round))
            }.frame(width: 19, height: 19)
        }
    }
}

/// Only this leaf observes countdown ticks; the monitor/frame tree does not.
struct RemoteSelfTimerShutter: View {
    @ObservedObject var timer: RemoteSelfTimer
    let capture: RemoteCapturePhase
    let movieMode: Bool
    let enabled: Bool
    let focusing: Bool
    let delayEnabled: Bool
    let progressOutsideRing: Bool
    let onQuickTap: () -> Void
    let onFocusStart: () -> Void
    let onRelease: (Bool) -> Void
    let onCancel: () -> Void
    let diameter: CGFloat
    var body: some View {
        let series = !movieMode && RemoteSelfTimer.isSeries(timer.totalShots)
        RemoteShutterButton(capture: capture, movieMode: movieMode, enabled: enabled, focusing: focusing,
            onQuickTap: onQuickTap, onFocusStart: onFocusStart, onRelease: onRelease, diameter: diameter,
            delayEnabled: delayEnabled, timerActive: timer.active, remainingSeconds: timer.remainingSeconds,
            timerFocusing: timer.focusing, series: series, onCancel: onCancel)
            .overlay(alignment: .bottom) {
                if series {
                    let text = timer.totalShots == -1
                        ? String(format: AppLocalized.resource("remote_self_timer_unlimited_progress"), timer.processedShots)
                        : String(format: AppLocalized.resource("remote_self_timer_progress"), timer.processedShots, timer.totalShots)
                    QueueAnimatedValue(text: text, value: Int64(timer.processedShots),
                        style: .init(size: 9, lineHeight: 11), weight: .medium, color: ZTransferColors.accentBlue)
                        .padding(.horizontal, 5).padding(.vertical, 1)
                        .background(ZTransferHintSurface())
                        .offset(y: progressOutsideRing ? 18 : -1)
                        .allowsHitTesting(false)
                }
            }
    }
}
