package com.ztransfer.ui.screen

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ztransfer.ui.util.layoutStatusBarInsets
import com.ztransfer.ui.util.windowControlDisplayInsets

internal val AppContentGutter = 12.dp
internal val LandscapeContentGutter = 8.dp
internal val AppToolbarButtonHeight = 36.dp
internal val EffectsControlsMinWidth = 272.dp
private val EffectsPreviewMinWidth = 240.dp
internal val PreviewActionButtonSize = 44.dp
internal val PreviewPortraitToolbarBottom = 32.dp

internal fun portraitPreviewBottomPadding(navigationBottom: Dp): Dp =
    navigationBottom + PreviewPortraitToolbarBottom + PreviewActionButtonSize + AppContentGutter

internal fun connectionCardHeight(
    windowHeight: Dp,
    cardWidth: Dp,
    availableHeight: Dp,
    compactLandscape: Boolean,
    textLineScale: Float,
): Dp {
    val preferredHeight = if (compactLandscape) {
        windowHeight * 0.84f
    } else {
        (cardWidth * 1.7f).coerceIn(windowHeight * 0.40f, windowHeight * 0.48f)
    }
    // Scale the text area while keeping space for the fixed controls and card margins.
    val textHeightGrowth = preferredHeight * 0.5f * (textLineScale - 1f).coerceAtLeast(0f)
    return (preferredHeight + textHeightGrowth).coerceIn(0.dp, availableHeight.coerceAtLeast(0.dp))
}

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
    val displaySafeTop: Dp = 0.dp,
) {
    val contentSideGutter: Dp get() = if (isLandscape) LandscapeContentGutter else AppContentGutter

    /** Compact-height landscape (typically phone landscape, height < 500dp). */
    val isCompactHeightLandscape: Boolean
        get() = isLandscape && height < 500.dp

    /** Both columns must fit, including the gap and the panel's two content gutters. */
    val usesSideBySideEffectsLayout: Boolean
        get() = isLandscape && width >= EffectsPreviewMinWidth + EffectsControlsMinWidth + AppContentGutter * 3

    /** Space above controls in landscape, independent of temporary status bar visibility. */
    val landscapeTopMargin: Dp
        get() = if (isLandscape) 12.dp else 0.dp

    /**
     * Unified top padding for floating headers across all screens.
     * - Portrait: keeps exact `statusBarTop + portraitExtra`.
     * - Landscape: clears the display's top safe area even when the status bar is hidden.
     *   Layouts that already apply the safe area as a window inset can opt out here.
     */
    fun topBarTopPadding(portraitExtra: Dp = 6.dp, includeDisplaySafeTop: Boolean = true): Dp {
        if (!isLandscape) return statusBarTop + portraitExtra
        val barSpacing = 8.dp
        return if (includeDisplaySafeTop) maxOf(barSpacing, displaySafeTop) else barSpacing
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

@Composable
internal fun adaptiveLayoutMetrics(
    windowWidth: Dp,
    windowHeight: Dp,
    contentInsets: WindowInsets,
): AdaptiveLayoutMetrics {
    val direction = LocalLayoutDirection.current
    val safe = contentInsets.asPaddingValues()
    val isLandscape = windowWidth > windowHeight
    return AdaptiveLayoutMetrics(
        width = (windowWidth - safe.calculateLeftPadding(direction) - safe.calculateRightPadding(direction))
            .coerceAtLeast(0.dp),
        height = (windowHeight - safe.calculateTopPadding() - safe.calculateBottomPadding()).coerceAtLeast(0.dp),
        statusBarTop = layoutStatusBarInsets(isLandscape).asPaddingValues().calculateTopPadding(),
        isLandscape = isLandscape,
        displaySafeTop = if (isLandscape) windowControlDisplayInsets().asPaddingValues().calculateTopPadding() else 0.dp,
    )
}
