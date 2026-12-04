package com.ztransfer.ui.screen

internal const val MonitorFooterControlSize = 36f
internal const val MonitorFooterControlGap = 4f
internal const val MonitorFooterControlStackHeight = 2f * MonitorFooterControlSize + MonitorFooterControlGap
internal const val MonitorPhotoCaptureClearance = 8f
private const val LandscapeReviewButtonHeight = 48f

/** All dimensions are dp in the landscape viewport. */
internal data class MonitorBounds(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right get() = x + width
    val bottom get() = y + height
}

/** Sizes for the photo-only capture pair using the full width of its own row. */
internal data class LandscapePhotoCaptureSizes(val shutter: Float, val reviewScale: Float, val gap: Float) {
    val reviewWidth get() = 40f * reviewScale
    val reviewHeight get() = LandscapeReviewButtonHeight * reviewScale
    val width get() = reviewWidth + gap + shutter
}

internal fun landscapePhotoCaptureSizes(availableWidth: Float, preferredShutter: Float): LandscapePhotoCaptureSizes {
    val scale = (availableWidth.coerceAtLeast(0f) / (preferredShutter + 40f + 8f)).coerceIn(0f, 1f)
    return LandscapePhotoCaptureSizes(preferredShutter * scale, scale, 8f * scale)
}

private fun monitorFooterHeight(shutterSize: Float, photoReview: Boolean): Float {
    val captureHeight = maxOf(MonitorFooterControlSize, shutterSize)
    if (!photoReview) return captureHeight + 40f

    // Review is centered vertically beside the shutter and shares its horizontal space with DISP.
    val reviewBottom = (maxOf(captureHeight, LandscapeReviewButtonHeight) + LandscapeReviewButtonHeight) / 2f
    return maxOf(captureHeight + 52f, reviewBottom + MonitorFooterControlStackHeight + MonitorPhotoCaptureClearance)
}

internal data class LandscapeMonitorLayout(
    val image: MonitorBounds,
    val controls: MonitorBounds,
    val columns: Int,
    val shutterSize: Float,
    val bottomControls: Boolean = false,
    val photoReview: Boolean = false,
) {
    val footerHeight: Float get() = monitorFooterHeight(shutterSize, photoReview)
    // Use spare height on wide rails to bring capture closer to the parameter controls.
    val captureLift: Float get() = if (!bottomControls && columns == 2)
        ((controls.height - 36f - 8f - footerHeight - 98f) / 3f).coerceIn(0f, 48f) else 0f
    val parameterHeight: Float get() = when {
        bottomControls -> 46f
        columns == 1 -> ((controls.height - 36f - 8f - footerHeight - 6f) / 4f).coerceIn(42f, 46f)
        else -> 46f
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
): LandscapeMonitorLayout {
    require(width.isFinite() && height.isFinite() && width >= 0f && height >= 0f)
    require(imageAspect.isFinite() && imageAspect > 0f)
    val shutter = (height * .18f).coerceIn(48f, 64f)
    val fullWidth = minOf((width - 8f).coerceAtLeast(0f),
        (height - 8f).coerceAtLeast(0f) * imageAspect)
    val controlsBottom = (height - controlsBottomInset).coerceAtLeast(0f)
    // Never reserve a two-column rail just because the viewport is short.
    val minimumRail = if (photoReview) 128f else 116f
    val sideWidth = minOf(fullWidth, (width - minimumRail - 16f).coerceAtLeast(0f))
    // Match the actual bottom layout: 36dp header + 4dp gap, then parameter
    // rows beside the capture cluster. A fixed 164dp reservation wastes the
    // space freed by desqueeze and can incorrectly keep the side rail.
    val bottomHeight = 40f + maxOf(46f * 2f + 4f, monitorFooterHeight(shutter, photoReview))
    val bottomWidth = if (width >= 360f && controlsBottom >= bottomHeight + 16f)
        minOf(fullWidth, (controlsBottom - bottomHeight - 16f) * imageAspect) else -1f
    val useBottom = bottomWidth > sideWidth + .01f
    val imageWidth = if (useBottom) bottomWidth else sideWidth
    val imageHeight = imageWidth / imageAspect
    val imageY = if (useBottom) minOf((height - imageHeight) / 2f,
        controlsBottom - bottomHeight - 12f - imageHeight).coerceAtLeast(4f)
        else (height - imageHeight) / 2f
    val image = MonitorBounds(minOf(4f, width), imageY, imageWidth, imageHeight)
    val controls = if (useBottom) {
        MonitorBounds(4f, image.bottom + 8f, (width - 8f).coerceAtLeast(0f),
            (controlsBottom - image.bottom - 12f).coerceAtLeast(0f))
    } else {
        val rightX = (image.right + 8f).coerceAtMost(width)
        MonitorBounds(rightX, minOf(8f, height), (width - rightX - 4f).coerceAtLeast(0f),
            (controlsBottom - 12f).coerceAtLeast(0f))
    }
    val columns = if (useBottom) 2 else if (controls.width >= 176f) 2 else 1
    // Enlarge within existing free width only; keep the left DISP/rotation column clear.
    val captureSize = if (useBottom) shutter else (controls.width - 56f).coerceIn(48f, 74f)
    return LandscapeMonitorLayout(image, controls, columns, captureSize, useBottom, photoReview)
}
