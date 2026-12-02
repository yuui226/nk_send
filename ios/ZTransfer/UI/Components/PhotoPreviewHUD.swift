import SwiftUI

/// PhotoPreview.kt keeps the narrow header clear of the queue capsule,
/// including the two seconds where the capsule still shows its Done state.
struct PreviewHUDInset<Content: View>: View {
    let queueExpanded: Bool
    let review: Bool
    @ViewBuilder let content: () -> Content
    @State private var reserved: Bool?

    var body: some View {
        content()
            .padding(.trailing, !review && (reserved ?? queueExpanded) ? 172 : 52)
            .task(id: queueExpanded) {
                if !queueExpanded, reserved == true {
                    do { try await Task.sleep(for: .seconds(2)) } catch { return }
                }
                withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.22)) {
                    reserved = queueExpanded
                }
            }
    }
}

struct PreviewHUDTitle: View {
    let text: String
    let slots: [UInt32]
    let protected: Bool
    let burst: Bool
    let video: Bool
    let compact: Bool
    @ObservedObject var motion: PreviewDeletePull
    @Environment(\.colorScheme) private var scheme

    private var fontSize: CGFloat { compact ? 10 : 11 }
    private var lineHeight: CGFloat { compact ? 12 : 14 }
    private var corner: CGFloat { compact ? 4 : 7 }
    private var iconSide: CGFloat { compact ? 11 : 12 }
    private var gap: CGFloat { compact ? 4 : 5 }
    private var innerGap: CGFloat { compact ? 2 : 3 }
    private var padding: CGFloat { compact ? 5 : 6 }
    private var fillAlpha: Double { compact ? 0.72 : 0.85 }

    @Environment(\.displayScale) private var displayScale

    var body: some View {
        let badges = badgeData()
        // The Android row measures the badges first and gives the filename
        // the remaining width, keeping fonts and badges at their full size.
        HStack(spacing: 6) {
            title
            if !badges.isEmpty {
                badgeRow(badges).layoutPriority(1)
            }
        }
    }

    private var title: some View {
        Text(text)
            .zTransferTypography(.init(size: 14, lineHeight: compact ? 18 : 20), weight: .medium)
            .lineLimit(1)
            .truncationMode(.tail)
            .foregroundStyle(.white.opacity(compact ? 0.94 : 0.88))
            .shadow(color: .black.opacity(compact ? 0.35 : 0), radius: 6 / max(displayScale, 1))
    }

    private func badgeRow(_ badges: [Badge]) -> some View {
        HStack(spacing: gap) {
            ForEach(badges) { badge in
                HStack(spacing: innerGap) {
                    if badge.id == "burst" {
                        BurstGlyph(size: iconSide)
                            .foregroundStyle(.white)
                            .accessibilityHidden(true)
                    } else if let icon = badge.icon {
                        Image(systemName: icon).font(.system(size: iconSide - 1, weight: .medium))
                            .foregroundStyle(.white.opacity(badge.iconAlpha))
                            .frame(width: iconSide, height: iconSide)
                    }
                    Text(badge.text).zTransferTypography(.init(size: fontSize, lineHeight: lineHeight), weight: .medium)
                        .lineLimit(1).frame(height: lineHeight)
                }
                .foregroundStyle(.white)
                .padding(.horizontal, padding).padding(.vertical, compact ? 2 : 3)
                .background(badge.fill, in: RoundedRectangle(cornerRadius: corner))
                .overlay {
                    if badge.border { RoundedRectangle(cornerRadius: corner).strokeBorder(.white.opacity(0.22)) }
                }
            }
        }
    }

    private struct Badge: Identifiable {
        let id: String
        let text: String
        let fill: Color
        var icon: String?
        var iconAlpha: Double = 1
        var border = false
    }

    private func badgeData() -> [Badge] {
        var output: [Badge] = []
        let pairBase = Color(red: 92 / 255, green: 107 / 255, blue: 192 / 255)
        let pair = pairBase.opacity(fillAlpha)
        if slots.count == 2 {
            output.append(.init(id: "pair",
                text: String(format: AppLocalized.resource("preview_storage_slots_pair"), Int(slots[0]), Int(slots[1])),
                fill: pair.mix(with: ZTransferColors.statusError.opacity(0.92), by: min(max(motion.distance / PreviewDeleteControl.threshold, 0), 1), scheme: scheme)))
        } else if let slot = slots.first {
            let fill: Color
            switch slot {
            case 1: fill = Color(red: 30 / 255, green: 136 / 255, blue: 229 / 255)
            case 2: fill = Color(red: 239 / 255, green: 108 / 255, blue: 0)
            default: fill = pairBase
            }
            output.append(.init(id: "slot", text: String(format: AppLocalized.resource("preview_storage_slot"), Int(slot)),
                                fill: fill.opacity(fillAlpha)))
        }
        if video {
            output.append(.init(id: "video", text: AppLocalized.resource("auto_transfer_video"),
                               fill: ZTransferColors.accentOrange.opacity(fillAlpha), icon: "video.fill"))
        }
        if burst {
            output.append(.init(id: "burst", text: AppLocalized.resource("burst_label"),
                               fill: burstBadgeColor.opacity(fillAlpha)))
        }
        if protected {
            output.append(.init(id: "protected", text: AppLocalized.resource("filter_protected"),
                                fill: .black.opacity(0.45), icon: "key.fill", iconAlpha: 0.9, border: true))
        }
        return output
    }
}

struct PreviewHUDDetail: View {
    let loading: Bool
    let text: String

    @Environment(\.displayScale) private var displayScale

    var body: some View {
        ZStack(alignment: .leading) {
            if loading {
                TimelineView(.animation) { frame in
                    let phase = frame.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.8)
                    let progress = phase < 0.9 ? phase : 1.8 - phase
                    let alpha = ZTransferAndroidMotion.tween(milliseconds: 900).sample(
                        at: Int64(progress * 1_000_000_000), from: 0.10, to: 0.22, velocity: 0).value
                    HStack(spacing: 6) {
                        ForEach(0..<4) { _ in
                            RoundedRectangle(cornerRadius: 4).fill(.white.opacity(Double(alpha)))
                                .frame(width: 30, height: 8)
                        }
                    }
                }.transition(.opacity)
            } else if !text.isEmpty {
                Text(text).zTransferTypography(.init(size: 12, lineHeight: 16))
                    .lineLimit(1).foregroundStyle(.white.opacity(0.72))
                    .shadow(color: .black.opacity(0.35), radius: 6 / max(displayScale, 1))
                    .id(text).transition(.opacity)
            }
        }
        .frame(height: 18, alignment: .leading)
        .animation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.20), value: loading)
        .animation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.20), value: text)
    }
}

struct PreviewVideoBadge: View {
    let fileExtension: String

    var body: some View {
        let label = AppLocalized.resource("auto_transfer_video")
        let format = fileExtension.trimmingCharacters(in: CharacterSet(charactersIn: ".")).uppercased()
        HStack(spacing: 8) {
            Image(systemName: "video.fill").font(.system(size: 17)).foregroundStyle(ZTransferColors.accentOrange)
                .frame(width: 22, height: 22)
            Text(format.isEmpty ? label : label + " · " + format)
                .zTransferTypography(.labelLarge, weight: .semibold).foregroundStyle(.white)
        }
        .padding(.horizontal, 16).padding(.vertical, 10)
        .background(.black.opacity(0.58), in: RoundedRectangle(cornerRadius: 24))
        .overlay(RoundedRectangle(cornerRadius: 24).strokeBorder(.white.opacity(0.28)))
    }
}
