package com.ztransfer.ui.screen

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Window-driven responsive layout metrics shared across all screens.
 * Width and height follow the space available to the page. In landscape this width
 * excludes the display cutout and side navigation bar, while orientation follows the window.
 */
@Immutable
data class AdaptiveLayoutMetrics(
    val width: Dp = 412.dp,
    val height: Dp = 915.dp,
    val statusBarTop: Dp = 0.dp,
    val isLandscape: Boolean = width > height,
) {
    /** Compact-height landscape (typically phone landscape, height < 500dp). */
    val isCompactHeightLandscape: Boolean
        get() = isLandscape && height < 500.dp

    /** Threshold for side-by-side preview + controls layout in Photo Effects. */
    val usesSideBySideEffectsLayout: Boolean
        get() = isLandscape && width >= 600.dp

    /**
     * Extra top breathing room in landscape only when system status bar insets collapse below 12dp.
     * When Android keeps the status bar visible in landscape (e.g. 24dp), this stays 0dp so top
     * controls don't sit too far below the status bar.
     */
    val landscapeTopMargin: Dp
        get() = if (isLandscape) (12.dp - statusBarTop).coerceAtLeast(0.dp) else 0.dp

    /**
     * Unified top padding for floating headers across all screens.
     * - Portrait: keeps exact `statusBarTop + portraitExtra`.
     * - Landscape: sits snug directly below the thin Android landscape status bar (no extra
     *   detached gap), or falls back to `8.dp` when the system hides the status bar.
     */
    fun topBarTopPadding(portraitExtra: Dp = 6.dp): Dp {
        if (!isLandscape) return statusBarTop + portraitExtra
        return if (statusBarTop > 0.dp) {
            (statusBarTop - 4.dp).coerceAtLeast(8.dp)
        } else {
            8.dp
        }
    }

    val connectionCardsMaxWidth: Dp
        get() = 620.dp

    val transferQueueMaxWidth: Dp
        get() = 760.dp

    val settingsMainMaxWidth: Dp
        get() = 560.dp

    val settingsEffectsSideBySideMaxWidth: Dp
        get() = 1080.dp

    /**
     * Resolves photo grid columns from the user's portrait preference (2 / 3 / 4).
     * Narrow split-screen falls back to the base preference.
     */
    fun effectivePhotoColumns(preferredColumns: Int): Int {
        val base = preferredColumns.coerceIn(2, 4)
        if (!isLandscape) return base
        return when {
            width >= 960.dp -> base + 3
            width >= 560.dp -> base + 2
            else -> base
        }
    }
}

val LocalAdaptiveLayoutMetrics = staticCompositionLocalOf { AdaptiveLayoutMetrics() }
