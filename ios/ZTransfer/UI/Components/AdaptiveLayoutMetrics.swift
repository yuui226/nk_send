import CoreGraphics
import SwiftUI

/// 统一的窗口级自适应布局度量（全部基于当前容器尺寸，不依赖 `UIScreen.main.bounds`），
/// 同时支持 iPhone 横竖屏、iPad 全屏以及 iPad Split View / Stage Manager 自由窗口。
struct AdaptiveLayoutMetrics: Equatable {
    let size: CGSize

    var isLandscape: Bool {
        size.width > size.height && size.width > 0 && size.height > 0
    }

    /// 照片效果横屏双栏（左预览 + 右参数）：同时覆盖 iPhone 横屏与 iPad 横屏/宽分屏，
    /// 窄分屏自动回退上下单列，避免压缩参数拨轮。
    var usesSideBySideEffectsLayout: Bool {
        isLandscape && size.width >= 600
    }

    /// 矮屏横屏（典型为 iPhone 横屏，高度约 375–430 pt）。
    var isCompactHeightLandscape: Bool {
        isLandscape && size.height < 500
    }

    /// 横屏无顶部状态栏安全区时的统一顶部留白，避免顶栏按钮紧贴屏幕上沿。
    var landscapeTopMargin: CGFloat {
        isLandscape ? 12 : 0
    }

    /// 宽屏（典型为 iPad 横屏或大型分屏）。
    var isWideScreen: Bool {
        size.width >= 900
    }

    /// 照片列表在当前窗口宽度下的实际列数：保留用户在设置中选择的 2/3/4 大小偏好，
    /// 横屏时按窗口宽度平滑增列（iPhone 横屏 +2 列，iPad 宽屏 ≥960pt 时 +3 列）。
    func resolvedPhotoListColumns(preferred: Int) -> Int {
        let base = min(max(preferred, 2), 4)
        guard isLandscape else { return base }
        if size.width >= 960 { return base + 3 }
        if size.width >= 560 { return base + 2 }
        return base
    }

    /// 连接首页卡片区域最大内容宽度（防止 iPad 横屏下卡片被过度拉宽）。
    var connectionContentMaxWidth: CGFloat {
        isWideScreen ? 620 : (isLandscape ? 580 : size.width)
    }

    /// 设置窗（主页）弹窗宽度上限。
    var settingsMainMaxWidth: CGFloat {
        560
    }

    /// 设置窗（照片效果双栏页）弹窗宽度上限。
    var settingsEffectsMaxWidth: CGFloat {
        usesSideBySideEffectsLayout ? 1080 : 560
    }

    /// 传输队列宽屏内容居中最大宽度。
    var queueContentMaxWidth: CGFloat {
        760
    }

    /// 照片效果双栏左侧预览区宽度（按总宽 46% 计算，并为右侧参数保留至少 320 pt）。
    func effectsSideBySidePreviewWidth(totalWidth: CGFloat, spacing: CGFloat = 16) -> CGFloat {
        let usable = max(0, totalWidth - spacing)
        let minRight: CGFloat = min(320, usable * 0.52)
        let preferredLeft = usable * 0.46
        return max(180, min(preferredLeft, usable - minRight))
    }
}
