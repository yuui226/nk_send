package com.ztransfer.ui.screen

internal const val MonitorFooterControlSize = 36f
internal const val MonitorFooterControlGap = 4f
internal const val MonitorFooterControlStackHeight = 2f * MonitorFooterControlSize + MonitorFooterControlGap
internal const val MonitorPhotoCaptureClearance = 8f
internal const val MonitorFooterControlInset = 4f
internal const val MonitorRailHeaderHeight = 36f
internal const val MonitorRailSectionGap = 4f
private const val MonitorRailEdgeGap = 4f
private const val MonitorTwoColumnRailWidth = 176f
private const val MonitorParameterHeight = 46f
private const val MonitorCompactParameterHeight = 40f
internal const val LandscapeReviewButtonWidth = 40f
internal const val LandscapeReviewButtonHeight = 48f
internal const val MonitorFooterAuxiliaryWidth = MonitorFooterControlSize + 2 * MonitorFooterControlInset
internal const val MonitorPhotoShutterStartInset =
    (MonitorFooterAuxiliaryWidth + LandscapeReviewButtonWidth) / 2f + MonitorPhotoCaptureClearance
internal const val MonitorPhotoShutterEndInset = 6f

/** All dimensions are dp in the landscape viewport. */
internal data class MonitorBounds(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right get() = x + width
    val bottom get() = y + height
}

private fun minimumMonitorRailWidth(photoReview: Boolean): Float = if (photoReview) 128f else 116f

private fun captureHorizontalClearance(photoReview: Boolean): Float =
    if (photoReview) MonitorPhotoShutterStartInset + MonitorPhotoShutterEndInset
    else MonitorFooterControlInset + MonitorFooterControlSize + MonitorPhotoCaptureClearance

private fun bottomCaptureWidth(shutterSize: Float, photoReview: Boolean): Float =
    maxOf(minimumMonitorRailWidth(photoReview), shutterSize + captureHorizontalClearance(photoReview))

private fun monitorCaptureFooterHeight(shutterSize: Float, photoReview: Boolean): Float {
    val auxiliaryHeight = MonitorFooterControlStackHeight +
        if (photoReview) LandscapeReviewButtonHeight + MonitorPhotoCaptureClearance else 0f
    return maxOf(shutterSize, auxiliaryHeight)
}

private fun sideCaptureSize(railWidth: Float, preferredSize: Float, photoReview: Boolean): Float =
    minOf(preferredSize, (railWidth - captureHorizontalClearance(photoReview)).coerceAtLeast(0f))

internal data class LandscapeMonitorLayout(
    val image: MonitorBounds,
    val controls: MonitorBounds,
    val columns: Int,
    val shutterSize: Float,
    val bottomControls: Boolean = false,
    val photoReview: Boolean = false,
) {
    val footerWidth: Float get() = if (bottomControls) bottomCaptureWidth(shutterSize, photoReview) else controls.width
    val footerHeight: Float get() = monitorCaptureFooterHeight(shutterSize, photoReview)
    val parameterGap: Float get() = if (columns == 1) 2f else if (bottomControls) 4f else 6f
    val parameterHeight: Float
        get() {
            val rows = 4 / columns
            val bodyHeight = controls.height - MonitorRailHeaderHeight - MonitorRailSectionGap
            val wheelHeight = if (bottomControls) bodyHeight else bodyHeight - footerHeight - MonitorRailSectionGap
            return ((wheelHeight - (rows - 1) * parameterGap) / rows).coerceIn(0f, MonitorParameterHeight)
        }
    val interactionBounds: MonitorBounds get() = controls
}

/** Fit the largest image first. Use natural side/bottom space before reducing its size.
 * Only when neither fits, compare both arrangements and keep the larger image.
 */
internal fun landscapeMonitorLayout(
    width: Float,
    height: Float,
    imageAspect: Float,
    photoReview: Boolean = false,
    controlsBottomInset: Float = 0f,
    controlsTopInset: Float = 0f,
    viewfinderBottomInset: Float = 0f,
): LandscapeMonitorLayout {
    require(width.isFinite() && height.isFinite() && width >= 0f && height >= 0f)
    require(imageAspect.isFinite() && imageAspect > 0f)
    val shutter = (height * .21f).coerceIn(60f, 86f)
    val controlsBottom = (height - controlsBottomInset).coerceAtLeast(0f)
    val viewfinderBottom = (height - viewfinderBottomInset).coerceAtLeast(0f)
    val railBottom = controlsBottom.coerceAtMost((height - MonitorRailEdgeGap).coerceAtLeast(0f))
    val railTop = maxOf(MonitorRailEdgeGap, controlsTopInset).coerceAtMost(railBottom)
    val fullWidth = minOf((width - 8f).coerceAtLeast(0f),
        (viewfinderBottom - 8f).coerceAtLeast(0f) * imageAspect)
    // Use two columns only when the four compact wheel rows would exceed the rail.
    val minimumRail = minimumMonitorRailWidth(photoReview)
    val preferredSideWidth = minOf(fullWidth, (width - minimumRail - 16f).coerceAtLeast(0f))
    val preferredRailWidth = (width - preferredSideWidth - 16f).coerceAtLeast(0f)
    val preferredCapture = sideCaptureSize(preferredRailWidth, shutter, photoReview)
    val preferredFooterHeight = monitorCaptureFooterHeight(preferredCapture, photoReview)
    val singleColumnHeight = MonitorRailHeaderHeight + 2 * MonitorRailSectionGap + preferredFooterHeight +
        4 * MonitorCompactParameterHeight + 6f
    val twoColumnImageWidth = width - MonitorTwoColumnRailWidth - 16f
    val sideWidth = if (railBottom - railTop < singleColumnHeight && twoColumnImageWidth >= minimumRail) {
        minOf(preferredSideWidth, twoColumnImageWidth)
    } else {
        preferredSideWidth
    }
    // Match the actual bottom layout: 36dp header + 4dp gap, then parameter
    // rows beside the capture cluster. A fixed 164dp reservation wastes the
    // space freed by desqueeze and can incorrectly keep the side rail.
    val bottomFooterHeight = monitorCaptureFooterHeight(shutter, photoReview)
    val bottomHeight = MonitorRailHeaderHeight + MonitorRailSectionGap +
        maxOf(MonitorParameterHeight * 2f + 4f, bottomFooterHeight)
    val bottomWidth = if (width >= 360f && controlsBottom >= bottomHeight + 16f)
        minOf(fullWidth, (controlsBottom - bottomHeight - 16f) * imageAspect) else -1f
    val useBottom = bottomWidth > sideWidth + .01f
    val imageWidth = if (useBottom) bottomWidth else sideWidth
    val imageHeight = imageWidth / imageAspect
    // Button-only navigation insets affect the rail, not the center of the viewfinder beside it.
    val imageAreaBottom = if (useBottom) minOf(viewfinderBottom, controlsBottom - bottomHeight) else viewfinderBottom
    val imageY = ((imageAreaBottom - imageHeight) / 2f).coerceAtLeast(0f)
    val image = MonitorBounds(minOf(4f, width), imageY, imageWidth, imageHeight)
    val controls = if (useBottom) {
        val gap = (controlsBottom - bottomHeight - image.bottom).coerceAtLeast(8f)
        MonitorBounds(4f, image.bottom + gap, (width - 8f).coerceAtLeast(0f),
            (controlsBottom - image.bottom - gap).coerceAtLeast(0f))
    } else {
        val rightX = (image.right + 8f).coerceAtMost(width)
        MonitorBounds(rightX, railTop, (width - rightX - 4f).coerceAtLeast(0f), railBottom - railTop)
    }
    val columns = if (useBottom || controls.width >= MonitorTwoColumnRailWidth) 2 else 1
    // Enlarge within existing free width only; keep the left DISP/rotation column clear.
    val captureSize = if (useBottom) shutter else sideCaptureSize(controls.width, shutter, photoReview)
    return LandscapeMonitorLayout(image, controls, columns, captureSize, useBottom, photoReview)
}
