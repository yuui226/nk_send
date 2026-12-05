package com.ztransfer.ui.screen

internal const val MonitorFooterControlSize = 36f
internal const val MonitorFooterControlGap = 4f
internal const val MonitorFooterControlStackHeight = 2f * MonitorFooterControlSize + MonitorFooterControlGap
internal const val MonitorPhotoCaptureClearance = 8f
internal const val MonitorFooterControlInset = 4f
private const val LandscapeReviewButtonWidth = 40f
private const val LandscapeReviewButtonHeight = 48f

/** All dimensions are dp in the landscape viewport. */
internal data class MonitorBounds(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right get() = x + width
    val bottom get() = y + height
}

/** Sizes for the photo-only capture pair using the full width of its own row. */
internal data class LandscapePhotoCaptureSizes(val shutter: Float, val reviewScale: Float, val gap: Float) {
    val reviewWidth get() = LandscapeReviewButtonWidth * reviewScale
    val reviewHeight get() = LandscapeReviewButtonHeight * reviewScale
    val width get() = reviewWidth + gap + shutter
}

internal fun landscapePhotoCaptureSizes(availableWidth: Float, preferredShutter: Float): LandscapePhotoCaptureSizes {
    val scale = (availableWidth.coerceAtLeast(0f) /
        (preferredShutter + LandscapeReviewButtonWidth + MonitorPhotoCaptureClearance)).coerceIn(0f, 1f)
    return LandscapePhotoCaptureSizes(preferredShutter * scale, scale, MonitorPhotoCaptureClearance * scale)
}

internal data class LandscapePhotoFooter(
    val capture: LandscapePhotoCaptureSizes,
    val captureLeft: Float,
    val height: Float,
) {
    val captureHeight: Float get() = maxOf(capture.shutter, capture.reviewHeight)
    val shortcutsTop: Float get() = height - MonitorFooterControlStackHeight
}

internal fun landscapePhotoFooter(width: Float, shutterSize: Float): LandscapePhotoFooter {
    val capture = landscapePhotoCaptureSizes(width, shutterSize)
    val captureLeft = (width - capture.width).coerceAtLeast(0f)
    val captureHeight = maxOf(capture.shutter, capture.reviewHeight)
    val shortcutRight = MonitorFooterControlInset + MonitorFooterControlSize
    val shortcutRowPitch = MonitorFooterControlSize + MonitorFooterControlGap
    // Once a button clears DISP horizontally, bring its row closer to the bottom shortcut row.
    // The extra horizontal room eases that change across rail widths without a column-count jump.
    fun spaceBelow(buttonLeft: Float, buttonHeight: Float): Float {
        val horizontalRoom = (buttonLeft - shortcutRight - MonitorPhotoCaptureClearance)
            .coerceIn(0f, shortcutRowPitch)
        val buttonBottom = (captureHeight + buttonHeight) / 2f
        return buttonBottom + MonitorFooterControlStackHeight + MonitorPhotoCaptureClearance - horizontalRoom
    }
    val height = maxOf(
        captureHeight + MonitorFooterControlSize + MonitorPhotoCaptureClearance,
        spaceBelow(captureLeft, capture.reviewHeight),
        spaceBelow(captureLeft + capture.reviewWidth + capture.gap, capture.shutter),
    )
    return LandscapePhotoFooter(capture, captureLeft, height)
}

private fun minimumMonitorRailWidth(photoReview: Boolean): Float = if (photoReview) 128f else 116f

private fun bottomCaptureWidth(shutterSize: Float, photoReview: Boolean): Float =
    maxOf(minimumMonitorRailWidth(photoReview), shutterSize + 52f)

private fun monitorVideoFooterHeight(shutterSize: Float): Float = maxOf(MonitorFooterControlSize, shutterSize) + 40f

internal data class LandscapeMonitorLayout(
    val image: MonitorBounds,
    val controls: MonitorBounds,
    val columns: Int,
    val shutterSize: Float,
    val bottomControls: Boolean = false,
    val photoReview: Boolean = false,
) {
    val footerWidth: Float get() = if (bottomControls) bottomCaptureWidth(shutterSize, photoReview) else controls.width
    val photoFooter: LandscapePhotoFooter? get() = if (photoReview) landscapePhotoFooter(footerWidth, shutterSize) else null
    val footerHeight: Float get() = photoFooter?.height ?: monitorVideoFooterHeight(shutterSize)
    val captureLift: Float get() = if (!photoReview && !bottomControls && columns == 2)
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
    val shutter = (height * .18f).coerceIn(48f, if (photoReview) 74f else 64f)
    val controlsBottom = (height - controlsBottomInset).coerceAtLeast(0f)
    val fullWidth = minOf((width - 8f).coerceAtLeast(0f),
        (controlsBottom - 8f).coerceAtLeast(0f) * imageAspect)
    // Never reserve a two-column rail just because the viewport is short.
    val minimumRail = minimumMonitorRailWidth(photoReview)
    val sideWidth = minOf(fullWidth, (width - minimumRail - 16f).coerceAtLeast(0f))
    // Match the actual bottom layout: 36dp header + 4dp gap, then parameter
    // rows beside the capture cluster. A fixed 164dp reservation wastes the
    // space freed by desqueeze and can incorrectly keep the side rail.
    val bottomFooterHeight = if (photoReview) {
        landscapePhotoFooter(bottomCaptureWidth(shutter, true), shutter).height
    } else monitorVideoFooterHeight(shutter)
    val bottomHeight = 40f + maxOf(46f * 2f + 4f, bottomFooterHeight)
    val bottomWidth = if (width >= 360f && controlsBottom >= bottomHeight + 16f)
        minOf(fullWidth, (controlsBottom - bottomHeight - 16f) * imageAspect) else -1f
    val useBottom = bottomWidth > sideWidth + .01f
    val imageWidth = if (useBottom) bottomWidth else sideWidth
    val imageHeight = imageWidth / imageAspect
    // Split the free band in half. Centering on the whole screen leaves a large top gap and
    // only the 8dp control gap below the image.
    val imageY = if (useBottom) {
        ((controlsBottom - bottomHeight - imageHeight) / 2f).coerceAtLeast(8f)
    } else {
        ((controlsBottom - imageHeight) / 2f).coerceAtLeast(0f)
    }
    val image = MonitorBounds(minOf(4f, width), imageY, imageWidth, imageHeight)
    val controls = if (useBottom) {
        val gap = imageY
        MonitorBounds(4f, image.bottom + gap, (width - 8f).coerceAtLeast(0f),
            (controlsBottom - image.bottom - gap).coerceAtLeast(0f))
    } else {
        val rightX = (image.right + 8f).coerceAtMost(width)
        MonitorBounds(rightX, minOf(8f, height), (width - rightX - 4f).coerceAtLeast(0f),
            (controlsBottom - 12f).coerceAtLeast(0f))
    }
    val columns = if (useBottom) 2 else if (controls.width >= 176f) 2 else 1
    // Enlarge within existing free width only; keep the left DISP/rotation column clear.
    val widthLimitedShutter = (controls.width - 56f).coerceIn(48f, 74f)
    val captureSize = when {
        useBottom -> shutter
        photoReview -> minOf(shutter, widthLimitedShutter)
        else -> widthLimitedShutter
    }
    return LandscapeMonitorLayout(image, controls, columns, captureSize, useBottom, photoReview)
}
