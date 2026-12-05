package com.ztransfer.ui.screen

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

/** Cap slow swipe travel on wide screens while keeping small preview cards easy to page. */
internal fun photoPreviewSnapThreshold(pageStepPx: Int, maxDragPx: Float): Float {
    val pageFraction = .22f
    return if (pageStepPx > 0) minOf(pageFraction, maxDragPx / pageStepPx) else pageFraction
}

/** Keep tap-to-close separate from page drags and multi-touch, even if a page is replaced. */
internal class PreviewReviewTapGuard {
    private var start = Offset.Zero
    var allowed = false
        private set

    fun cancel() { allowed = false }

    fun begin(position: Offset) { start = position; allowed = true }

    fun observe(positions: List<Offset>, touchSlop: Float) {
        if (positions.size != 1 || (positions.single() - start).getDistance() > touchSlop) allowed = false
    }
}

/** Keep the pixel under the gesture centroid stationary while applying incremental zoom. */
internal fun previewPinchOffset(offset: Offset, centroidFromCenter: Offset, factor: Float, pan: Offset): Offset =
    offset * factor + centroidFromCenter * (1f - factor) + pan

/** Pan limits use the actual rendered image and its (possibly top-aligned) resting center. */
internal fun clampPreviewPan(scale: Float, offset: Offset, image: Size, viewport: Size, center: Offset): Offset {
    if (scale <= 1f) return Offset.Zero
    fun axis(value: Float, extent: Float, container: Float, origin: Float): Float {
        if (extent <= container) return 0f
        // Keep the resting position reachable even when the image is deliberately off-center.
        val minimum = minOf(0f, container - origin - extent / 2f)
        val maximum = maxOf(0f, extent / 2f - origin)
        return value.coerceIn(minimum, maximum)
    }
    return Offset(axis(offset.x, image.width * scale, viewport.width, center.x),
        axis(offset.y, image.height * scale, viewport.height, center.y))
}

internal data class PreviewPhotoLayout(val scale: Float, val centerY: Float, val centerX: Float? = null)

internal data class LandscapeBurstPreviewLayout(val stackSize: Float, val stackTop: Float, val toolsTop: Float) {
    val stackCenterY: Float get() = stackTop + stackSize / 2f
}

internal fun landscapeBurstPreviewLayout(
    width: Float,
    height: Float,
    topInset: Float,
    bottomInset: Float,
    toolsHeight: Float,
    gap: Float,
): LandscapeBurstPreviewLayout {
    val bottom = (height - bottomInset).coerceAtLeast(0f)
    val top = topInset.coerceIn(0f, (bottom - toolsHeight).coerceAtLeast(0f))
    val stackRoom = (bottom - top - toolsHeight - gap).coerceAtLeast(0f)
    val stackSize = minOf(width.coerceAtLeast(0f), stackRoom)
    val stackTop = top + (stackRoom - stackSize) / 2f
    val toolsTop = minOf(stackTop + stackSize + gap, (bottom - toolsHeight).coerceAtLeast(0f))
    return LandscapeBurstPreviewLayout(stackSize, stackTop, toolsTop)
}

internal fun previewOcclusionIntersectsBand(top: Int, bottom: Int, cutoutTop: Int, cutoutBottom: Int): Boolean =
    top < cutoutBottom && bottom > cutoutTop

/** Keep the window center; fit within the visible sides and clear the bottom-left metadata. */
internal fun landscapePreviewPhotoLayout(
    viewport: Size,
    image: Size,
    leftClearance: Float,
    bottomClearance: Float = viewport.height,
    centerOffset: Float = 0f,
    edgeInset: Float = 0f,
): PreviewPhotoLayout {
    val width = viewport.width.coerceAtLeast(1f)
    val left = leftClearance.coerceIn(0f, width - 1f)
    val centerX = (width / 2f + centerOffset).coerceIn(.5f, width - .5f)
    val centerY = viewport.height / 2f
    val imageWidth = image.width.coerceAtLeast(1f)
    val imageHeight = image.height.coerceAtLeast(1f)
    val visibleHalfWidth = minOf(centerX, width - centerX)
    val horizontalFit = (2f * (visibleHalfWidth - edgeInset)).coerceAtLeast(1f) / imageWidth
    val verticalFit = if (edgeInset > 0f) (viewport.height - 2f * edgeInset).coerceAtLeast(1f) / imageHeight else 1f
    val visibleScale = minOf(1f, horizontalFit, verticalFit)
    val scaleBesideMetadata = (2f * (centerX - left) / imageWidth).coerceAtLeast(0f)
    val scaleAboveMetadata = (2f * (viewport.height - bottomClearance - centerY) / imageHeight).coerceAtLeast(0f)
    val scale = minOf(visibleScale, maxOf(scaleBesideMetadata, scaleAboveMetadata, 1f / imageWidth))
    return PreviewPhotoLayout(scale, centerY, centerX)
}

/** Interpolate between the centered and top-aligned fits as a photo turns. */
internal fun previewPhotoLayout(viewportHeight: Float, imageHeight: Float, infoBottom: Float,
    cropTop: Float, cropExtraBottom: Float, progress: Float, cropTopAlignment: Float = 1f,
    normalExtraBottom: Float = 0f, restingTop: Float? = null, restingTopWeight: Float = 1f): PreviewPhotoLayout {
    val height = viewportHeight.coerceAtLeast(1f)
    val normalBottom = (height - normalExtraBottom).coerceIn(1f, height)
    val topWeight = if (restingTop == null) 0f else restingTopWeight.coerceIn(0f, 1f)
    val normalTop = (infoBottom + ((restingTop ?: infoBottom) - infoBottom) * topWeight)
        .coerceIn(0f, normalBottom - 1f)
    val cropBottom = (height - cropExtraBottom).coerceAtLeast(1f)
    val top = cropTop.coerceIn(0f, cropBottom - 1f)
    val normalScale = minOf(1f, (normalBottom - normalTop) / imageHeight.coerceAtLeast(1f))
    val cropScale = minOf(1f, (cropBottom - top) / imageHeight.coerceAtLeast(1f))
    val p = progress.coerceIn(0f, 1f)
    val centeredY = (normalTop + normalBottom) / 2f
    val topAlignedY = normalTop + imageHeight * normalScale / 2f
    val normalCenter = centeredY + (topAlignedY - centeredY) * topWeight
    val halfCropHeight = imageHeight * cropScale / 2f
    val upperCenter = top + halfCropHeight
    val cropReferenceCenter = (infoBottom.coerceIn(0f, height - 1f) + height) / 2f
    val cropCenter = (cropReferenceCenter + (upperCenter-cropReferenceCenter)*cropTopAlignment.coerceIn(0f, 1f))
        .coerceIn(upperCenter, maxOf(upperCenter, cropBottom-halfCropHeight))
    return PreviewPhotoLayout(normalScale + (cropScale-normalScale)*p,
        normalCenter + (cropCenter-normalCenter)*p)
}
