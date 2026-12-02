import SwiftUI
import UIKit

@main
struct ZTransferApp: App {
    @UIApplicationDelegateAdaptor(ZTransferAppDelegate.self) private var appDelegate
    @Environment(\.scenePhase) private var scenePhase
    @AppStorage("keep_screen_on") private var keepScreenOn = true
    @AppStorage(AppOrientationCoordinator.preferenceKey) private var allowLandscape = true
    init() {
        PhotoLibraryTransferStaging.startStartupCleanup()
        ScreenAwakeCoordinator.shared.setPreference(
            UserDefaults.standard.object(forKey: "keep_screen_on") as? Bool ?? true)
        ScreenAwakeCoordinator.shared.setForeground(UIApplication.shared.applicationState == .active)
        AppOrientationCoordinator.shared.syncFromDefaults()
        // Application-scoped, not owned by a settings/purchase popup.
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("--simulate-premium-lifetime") {
            PremiumEntitlementStore.shared.simulatePurchase(.lifetime)
        }
        if ProcessInfo.processInfo.arguments.contains("--report-development-premium") {
            let premium = PremiumEntitlementStore.shared
            let product = premium.developmentPurchase?.product?.rawValue ?? "none"
            let usage = FreeUsageStore.shared.snapshot()
            print("[DevelopmentPremium] simulated_product=\(product) is_pro=\(premium.access.isPro) transfers=\(usage.transfers)")
        }
        #endif
        StoreKitPurchaseStore.shared.start()
        PhotoFramePlaceAvailability.shared.start()
        #if DEBUG
        StoreKitPurchaseStore.shared.traceStartup("app.services.ready")
        #endif
        Task { await PhotoLUTStore().pruneSnapshots() }
    }

    var body: some Scene {
        WindowGroup {
            Group {
                #if DEBUG
                if ProcessInfo.processInfo.arguments.contains("--gps-permission-ui-test") {
                    GPSPermissionAuditHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--gps-gesture-ui-test") {
                    GPSGestureAuditHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--filter-gesture-ui-test") {
                    FilterGestureAuditHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--gesture-audit-ui-test") {
                    EffectsGestureAuditHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--queue-pill-grace-test") {
                    QueuePillGraceHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--queue-top-pill-test") {
                    QueueTopPillPresentationHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--queue-card-presentation-test") {
                    QueueCardPresentationHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--queue-retry-ui-test") {
                    QueueRetryInteractionHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--queue-swipe-ui-test") {
                    QueueSwipeInteractionHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--list-admission-ui-test") {
                    PhotoListAdmissionHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--effects-master-ui-test") {
                    PhotoEffectsSettingsHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--remote-tools-ui-test") {
                    RemoteToolsInteractionHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--photo-preview-ui-test") {
                    PhotoPreviewInteractionHarness()
                } else if ProcessInfo.processInfo.arguments.contains("--button-motion-ui-test") {
                    ButtonInteractionTestHarness()
                } else {
                    RootView()
                }
                #else
                RootView()
                #endif
            }
            .onAppear {
                ScreenAwakeCoordinator.shared.setForeground(scenePhase == .active)
            }
        }
        .onChange(of: keepScreenOn) { ScreenAwakeCoordinator.shared.setPreference($0) }
        .onChange(of: allowLandscape) { AppOrientationCoordinator.shared.setAllowLandscape($0) }
        .onChange(of: scenePhase) { phase in
            ScreenAwakeCoordinator.shared.setForeground(phase == .active)
            #if DEBUG
            if phase == .active { PremiumEntitlementStore.shared.refreshDevelopmentPurchase() }
            #endif
        }
    }
}

/// Application preference and temporary batch holds are independent owners.
/// Releasing a hold recomputes current policy instead of restoring a stale snapshot.
@MainActor
final class ScreenAwakeCoordinator {
    static let shared = ScreenAwakeCoordinator { UIApplication.shared.isIdleTimerDisabled = $0 }
    private var preference = false
    private var foreground = false
    private var holds = Set<UUID>()
    private var applied: Bool?
    private let apply: (Bool) -> Void

    init(apply: @escaping (Bool) -> Void) { self.apply = apply }
    func setPreference(_ enabled: Bool) { preference = enabled; update() }
    func setForeground(_ active: Bool) { foreground = active; update() }
    func acquire() -> UUID {
        let id = UUID()
        holds.insert(id)
        update()
        return id
    }
    func release(_ id: UUID) { holds.remove(id); update() }
    private func update() {
        let enabled = foreground && (preference || !holds.isEmpty)
        guard applied != enabled else { return }
        applied = enabled
        apply(enabled)
    }
}

/// 控制全局是否允许界面横屏；关闭时强制切回竖屏并锁定系统旋转（不影响监看页独立软件横屏）。
@MainActor
final class AppOrientationCoordinator {
    static let preferenceKey = "allow_landscape_orientation"
    static let shared = AppOrientationCoordinator()

    private(set) var allowLandscape: Bool

    init(defaults: UserDefaults = .standard) {
        allowLandscape = defaults.object(forKey: Self.preferenceKey) as? Bool ?? true
    }

    var supportedMask: UIInterfaceOrientationMask {
        if UIDevice.current.userInterfaceIdiom == .pad {
            return allowLandscape ? .all : .portrait
        }
        return allowLandscape ? .allButUpsideDown : .portrait
    }

    func syncFromDefaults(_ defaults: UserDefaults = .standard) {
        allowLandscape = defaults.object(forKey: Self.preferenceKey) as? Bool ?? true
    }

    func setAllowLandscape(_ enabled: Bool) {
        guard allowLandscape != enabled else { return }
        allowLandscape = enabled
        applyToActiveScenes()
    }

    func applyToActiveScenes() {
        let mask = supportedMask
        for scene in UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }) {
            for window in scene.windows {
                window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            }
            if !allowLandscape {
                scene.requestGeometryUpdate(.iOS(interfaceOrientations: .portrait)) { _ in }
            } else {
                scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in }
            }
        }
    }
}

final class ZTransferAppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication,
                     supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        AppOrientationCoordinator.shared.supportedMask
    }
}
