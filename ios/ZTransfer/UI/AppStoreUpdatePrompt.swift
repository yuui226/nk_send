import SwiftUI
import UIKit

/// Lightweight update prompt. iOS 26 draws the card and both buttons with
/// Liquid Glass. Older systems use the existing frosted panel and frosted
/// buttons; `skinOverride` is normalized by `ZTransferButtonSkin`.
struct AppStoreUpdatePromptHost: View {
    @ObservedObject private var center = AppStoreUpdateCenter.shared
    @State private var displayedVersion = ""

    var body: some View {
        AndroidDialogPresentation(isPresented: center.offeredVersion != nil) {
            AppStoreUpdatePrompt(
                version: center.offeredVersion ?? displayedVersion,
                onLater: center.dismiss,
                onOpen: openStore
            )
        }
        .onAppear { remember(center.offeredVersion) }
        .onChange(of: center.offeredVersion) { remember($0) }
        .task { await center.startIfNeeded() }
    }

    private func remember(_ version: String?) {
        if let version { displayedVersion = version }
    }

    private func openStore() {
        UIApplication.shared.open(AppStoreUpdateLookup.storePage) { accepted in
            guard accepted else { return }
            Task { @MainActor in center.dismiss() }
        }
    }
}

/// Hosts the real prompt so appearance and dismissal can be sampled.
struct AppStoreUpdatePromptFixture: View {
    var presented: Bool
    var version = "2.10"
    var onDismiss: () -> Void = {}

    var body: some View {
        AndroidDialogPresentation(isPresented: presented) {
            AppStoreUpdatePrompt(version: version, onLater: onDismiss, onOpen: onDismiss)
        }
    }
}

private struct AppStoreUpdatePrompt: View {
    let version: String
    let onLater: () -> Void
    let onOpen: () -> Void

    var body: some View {
        GeometryReader { proxy in
            ZStack {
                DialogBackdrop(onDismiss: onLater)
                VStack(alignment: .leading, spacing: 0) {
                    Text(AppLocalized.resource("update_available_title"))
                        .zTransferTypography(.titleMedium, weight: .bold)
                    Spacer().frame(height: 6)
                    Text(AppLocalized.formattedResource("update_version", ["%1$s": version]))
                        .zTransferTypography(.bodyMedium)
                        .foregroundStyle(ZTransferColors.secondaryText)
                        .fixedSize(horizontal: false, vertical: true)
                    Spacer().frame(height: 18)
                    HStack(spacing: 8) {
                        promptButton(
                            AppLocalized.resource("update_later"),
                            tint: ZTransferColors.secondaryText,
                            action: onLater
                        )
                        .accessibilityIdentifier("appStoreUpdate.later")
                        promptButton(
                            AppLocalized.resource("app_store_update_open"),
                            tint: ZTransferColors.primaryText,
                            action: onOpen
                        )
                        .accessibilityIdentifier("appStoreUpdate.open")
                    }
                    .zTransferTypography(.labelLarge, weight: .semibold)
                }
                .foregroundStyle(ZTransferColors.primaryText)
                .padding(20)
                .background { AppStoreUpdatePanelBackground(cornerRadius: 24) }
                .frame(width: min(360, max(0, proxy.size.width - 48)))
                .fixedSize(horizontal: false, vertical: true)
                .androidDialogSurface()
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier("appStoreUpdate.prompt")
                .accessibilityAddTraits(.isModal)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private func promptButton(_ title: String, tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity, minHeight: 44)
        }
        .buttonStyle(ZTransferGlassButtonStyle(
            tint: tint,
            cornerRadius: 14,
            followsSkin: false,
            skinOverride: .liquidGlass
        ))
    }
}

private struct AppStoreUpdatePanelBackground: View {
    let cornerRadius: CGFloat

    var body: some View {
        if #available(iOS 26.0, *) {
            let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
            shape.fill(Color.clear)
                .glassEffect(Glass.regular, in: shape)
        } else {
            ZTransferGlassSurface(cornerRadius: cornerRadius, kind: .panel)
        }
    }
}
