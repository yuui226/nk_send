package com.ztransfer.ui.screen

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

// 更细的碎片让消散更轻盈细腻（原 12×9）。
internal const val FLAKE_LONG_AXIS_COUNT = 16
internal const val FLAKE_SHORT_AXIS_COUNT = 12

internal data class PreviewDissolveFlake(
    val row: Int,
    val col: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val trigger: Float,
    val duration: Float,
    val driftX: Float,
    val driftY: Float,
    val swayAmplitude: Float,
    val swayCycles: Float,
    val tilt: Float,
    val endScale: Float,
)

/**
 * Generates an adaptive grid of photo flakes that dissolve outward from a random point near the
 * top-left corner (on the top or left edge, slightly inset), carried off by a breeze toward the
 * bottom-right. Untouched flakes tile the intact image seamlessly.
 */
internal fun previewDissolveFlakes(
    landscape: Boolean,
    random: Random,
): List<PreviewDissolveFlake> {
    val cols = if (landscape) FLAKE_LONG_AXIS_COUNT else FLAKE_SHORT_AXIS_COUNT
    val rows = if (landscape) FLAKE_SHORT_AXIS_COUNT else FLAKE_LONG_AXIS_COUNT
    // Normalized coordinates stretch the long axis; scale it back so the wave front stays round.
    val aspectX = if (landscape) cols.toFloat() / rows else 1f
    val aspectY = if (landscape) 1f else rows.toFloat() / cols
    val along = random.nextFloat() * .36f
    val inset = random.nextFloat() * .06f
    val (originX, originY) = if (random.nextBoolean()) along to inset else inset to along
    val maxDistance = listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f).maxOf { (x, y) ->
        hypot((x - originX) * aspectX, (y - originY) * aspectY)
    }.coerceAtLeast(0.001f)
    val breezeAngle = Math.toRadians(33.0 + (random.nextDouble() - .5) * 30.0)
    val breezeX = cos(breezeAngle).toFloat()
    val breezeY = sin(breezeAngle).toFloat()
    val cellW = 1f / cols
    val cellH = 1f / rows
    return List(cols * rows) { index ->
        val row = index / cols
        val col = index % cols
        val left = col * cellW
        val top = row * cellH
        val cx = left + cellW * .5f
        val cy = top + cellH * .5f
        val radialX = (cx - originX) * aspectX
        val radialY = (cy - originY) * aspectY
        val distance = hypot(radialX, radialY)
        val trigger = (distance / maxDistance * .42f + (random.nextFloat() - .5f) * .11f).coerceIn(0f, .46f)
        val duration = (.38f + random.nextFloat() * .16f).coerceAtMost(1f - trigger)
        val speed = .68f + random.nextFloat() * .64f
        // Push away from the origin, but let the shared breeze dominate so the sweep reads as one gust.
        val radialWeight = if (distance > 0.001f) .55f / distance else 0f
        val windX = radialX * radialWeight + breezeX * .45f
        val windY = radialY * radialWeight + breezeY * .45f
        val windLength = hypot(windX, windY).coerceAtLeast(0.001f)
        val spreadAngle = (random.nextDouble() - .5) * Math.toRadians(28.0)
        val ca = cos(spreadAngle).toFloat()
        val sa = sin(spreadAngle).toFloat()
        val dirX = (windX * ca - windY * sa) / windLength
        val dirY = (windX * sa + windY * ca) / windLength
        val swaySign = if (random.nextBoolean()) 1f else -1f
        PreviewDissolveFlake(
            row = row,
            col = col,
            left = left,
            top = top,
            right = left + cellW,
            bottom = top + cellH,
            trigger = trigger,
            duration = duration,
            driftX = dirX * speed,
            driftY = dirY * speed,
            swayAmplitude = swaySign * (.08f + random.nextFloat() * .16f),
            swayCycles = .75f + random.nextFloat() * .65f,
            tilt = swaySign * (14f + random.nextFloat() * 26f),
            endScale = .16f + random.nextFloat() * .18f,
        )
    }
}

internal data class PreviewShredSource(
    val bitmap: ImageBitmap,
    val placement: PreviewImagePlacement,
    val flakes: List<PreviewDissolveFlake>,
)

internal data class BitmapSubRect(
    val srcOffset: IntOffset,
    val srcSize: IntSize,
    val dstOffset: IntOffset,
    val dstSize: IntSize,
    val pivot: Offset,
)

/**
 * Maps a screen sub-rectangle inside [imageBounds] to its exact integer source region in an
 * orthogonally rotated bitmap, enabling clip-free GPU sprite draws.
 */
internal fun mapScreenRectToBitmapSubRect(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    imageBounds: Rect,
    bitmapWidth: Int,
    bitmapHeight: Int,
    quarterTurnsCw: Int,
): BitmapSubRect {
    val u0 = ((left - imageBounds.left) / imageBounds.width).coerceIn(0f, 1f)
    val u1 = ((right - imageBounds.left) / imageBounds.width).coerceIn(0f, 1f)
    val v0 = ((top - imageBounds.top) / imageBounds.height).coerceIn(0f, 1f)
    val v1 = ((bottom - imageBounds.top) / imageBounds.height).coerceIn(0f, 1f)
    val turns = Math.floorMod(quarterTurnsCw, 4)
    val su0: Float
    val su1: Float
    val sv0: Float
    val sv1: Float
    when (turns) {
        1 -> { su0 = v0; su1 = v1; sv0 = 1f - u1; sv1 = 1f - u0 }
        2 -> { su0 = 1f - u1; su1 = 1f - u0; sv0 = 1f - v1; sv1 = 1f - v0 }
        3 -> { su0 = 1f - v1; su1 = 1f - v0; sv0 = u0; sv1 = u1 }
        else -> { su0 = u0; su1 = u1; sv0 = v0; sv1 = v1 }
    }
    val sx0 = (su0 * bitmapWidth).roundToInt().coerceIn(0, (bitmapWidth - 1).coerceAtLeast(0))
    val sy0 = (sv0 * bitmapHeight).roundToInt().coerceIn(0, (bitmapHeight - 1).coerceAtLeast(0))
    val sx1 = (su1 * bitmapWidth).roundToInt().coerceIn(sx0 + 1, bitmapWidth)
    val sy1 = (sv1 * bitmapHeight).roundToInt().coerceIn(sy0 + 1, bitmapHeight)

    val pivot = Offset((left + right) * .5f, (top + bottom) * .5f)
    val screenW = (right - left).coerceAtLeast(1f)
    val screenH = (bottom - top).coerceAtLeast(1f)
    val unrotW = if (turns % 2 == 0) screenW else screenH
    val unrotH = if (turns % 2 == 0) screenH else screenW
    val dx0 = (pivot.x - unrotW * .5f).roundToInt()
    val dy0 = (pivot.y - unrotH * .5f).roundToInt()
    val dx1 = (pivot.x + unrotW * .5f).roundToInt().coerceAtLeast(dx0 + 1)
    val dy1 = (pivot.y + unrotH * .5f).roundToInt().coerceAtLeast(dy0 + 1)
    return BitmapSubRect(
        srcOffset = IntOffset(sx0, sy0),
        srcSize = IntSize(sx1 - sx0, sy1 - sy0),
        dstOffset = IntOffset(dx0, dy0),
        dstSize = IntSize(dx1 - dx0, dy1 - dy0),
        pivot = pivot,
    )
}

private data class FlakeRenderGeometry(
    val row: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val subRect: BitmapSubRect?,
    val pivot: Offset,
    val trigger: Float,
    val durationInv: Float,
    val driftX: Float,
    val driftY: Float,
    val perpX: Float,
    val perpY: Float,
    val swayAmplitude: Float,
    val swayRadians: Float,
    val tilt: Float,
    val endScale: Float,
)

/**
 * Dissolves the frozen preview photo in place along a graceful diagonal breeze.
 * Orthogonal rotations use clip-free bitmap sub-rects and row-coalesced untouched spans so
 * 120 Hz rendering stays well within budget without per-frame allocations.
 */
internal fun Modifier.shredDeletedPreview(
    source: PreviewShredSource,
    progress: () -> Float,
): Modifier = drawWithCache {
    val bitmap = source.bitmap
    val placement = source.placement
    val viewport = Rect(0f, 0f, min(size.width, placement.viewport.width), min(size.height, placement.viewport.height))
    val bounds = placement.image.intersect(viewport)
    if (bounds.isEmpty || bitmap.width <= 0 || bitmap.height <= 0) {
        onDrawWithContent { if (progress() <= 0f) drawContent() }
    } else {
        val snappedQuarterTurns = (placement.rotation / 90f).roundToInt()
        val isOrthogonal = abs(placement.rotation - snappedQuarterTurns * 90f) < 0.01f
        val quarterTurns = Math.floorMod(snappedQuarterTurns, 4)
        val baseRotation = quarterTurns * 90f
        val fallbackTexture = if (isOrthogonal) null else {
            val angle = Math.toRadians(placement.rotation.toDouble())
            val aspect = bitmap.width.toFloat() / bitmap.height
            val width = placement.image.width / (abs(cos(angle)).toFloat() + abs(sin(angle)).toFloat() / aspect)
            val textureScale = width / bitmap.width
            val center = placement.image.center
            Matrix().apply {
                translate(center.x, center.y)
                rotateZ(placement.rotation)
                scale(textureScale, textureScale)
                translate(-bitmap.width / 2f, -bitmap.height / 2f)
            }
        }
        val travelUnit = min(bounds.width, bounds.height) * .34f
        val flakes = source.flakes.map { flake ->
            val left = bounds.left + bounds.width * flake.left
            val top = bounds.top + bounds.height * flake.top
            val right = bounds.left + bounds.width * flake.right
            val bottom = bounds.top + bounds.height * flake.bottom
            val dx = flake.driftX * travelUnit
            val dy = flake.driftY * travelUnit
            val len = hypot(dx, dy).coerceAtLeast(1f)
            val subRect = if (isOrthogonal) {
                mapScreenRectToBitmapSubRect(
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    imageBounds = placement.image,
                    bitmapWidth = bitmap.width,
                    bitmapHeight = bitmap.height,
                    quarterTurnsCw = quarterTurns,
                )
            } else null
            FlakeRenderGeometry(
                row = flake.row,
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                subRect = subRect,
                pivot = subRect?.pivot ?: Offset((left + right) * .5f, (top + bottom) * .5f),
                trigger = flake.trigger,
                durationInv = 1f / flake.duration.coerceAtLeast(0.01f),
                driftX = dx,
                driftY = dy,
                perpX = -dy / len,
                perpY = dx / len,
                swayAmplitude = flake.swayAmplitude * travelUnit,
                swayRadians = (flake.swayCycles * Math.PI * 2.0).toFloat(),
                tilt = flake.tilt,
                endScale = flake.endScale,
            )
        }

        fun DrawScope.drawUntouchedSpan(spanLeft: Float, spanTop: Float, spanRight: Float, spanBottom: Float) {
            if (isOrthogonal) {
                val rect = mapScreenRectToBitmapSubRect(
                    left = spanLeft,
                    top = spanTop,
                    right = spanRight,
                    bottom = spanBottom,
                    imageBounds = placement.image,
                    bitmapWidth = bitmap.width,
                    bitmapHeight = bitmap.height,
                    quarterTurnsCw = quarterTurns,
                )
                if (quarterTurns == 0) {
                    drawImage(bitmap, rect.srcOffset, rect.srcSize, rect.dstOffset, rect.dstSize)
                } else {
                    withTransform({ rotate(baseRotation, rect.pivot) }) {
                        drawImage(bitmap, rect.srcOffset, rect.srcSize, rect.dstOffset, rect.dstSize)
                    }
                }
            } else {
                val matrix = checkNotNull(fallbackTexture)
                clipRect(
                    spanLeft,
                    spanTop,
                    min(bounds.right, spanRight + .5f),
                    min(bounds.bottom, spanBottom + .5f),
                ) {
                    withTransform({ transform(matrix) }) { drawImage(bitmap) }
                }
            }
        }

        onDrawWithContent {
            val p = progress()
            if (p <= 0f) {
                drawContent()
                return@onDrawWithContent
            }
            if (p >= 1f) return@onDrawWithContent
            val tailAlpha = ((1f - p) / .14f).coerceIn(0f, 1f)
            clipRect(viewport.left, viewport.top, viewport.right, viewport.bottom) {
                // Pass 1: coalesce contiguous untouched tiles per row into <= 1 draw call per span.
                var spanRow = -1
                var spanLeft = 0f
                var spanTop = 0f
                var spanRight = 0f
                var spanBottom = 0f
                for (index in flakes.indices) {
                    val flake = flakes[index]
                    if (p <= flake.trigger) {
                        if (spanRow == flake.row) {
                            spanRight = flake.right
                        } else {
                            if (spanRow >= 0) drawUntouchedSpan(spanLeft, spanTop, spanRight, spanBottom)
                            spanRow = flake.row
                            spanLeft = flake.left
                            spanTop = flake.top
                            spanRight = flake.right
                            spanBottom = flake.bottom
                        }
                    } else if (spanRow >= 0) {
                        drawUntouchedSpan(spanLeft, spanTop, spanRight, spanBottom)
                        spanRow = -1
                    }
                }
                if (spanRow >= 0) drawUntouchedSpan(spanLeft, spanTop, spanRight, spanBottom)

                // Pass 2: draw only actively drifting flakes on top, clip-free for orthogonal photos.
                for (index in flakes.indices) {
                    val flake = flakes[index]
                    if (p <= flake.trigger) continue
                    val t = (p - flake.trigger) * flake.durationInv
                    if (t >= 1f) continue
                    // 先保持不透明飘一段，再柔和淡出，避免刚离开就发灰。
                    val fadeT = ((t - .28f) / .72f).coerceIn(0f, 1f)
                    val alpha = min(1f - fadeT * fadeT * (3f - 2f * fadeT), tailAlpha)
                    if (alpha <= 0f) continue
                    // 被风“托起”：起步柔和加速、离开时保持速度，不再一触发就猛地弹出。
                    val ease = t * t * (2f - t)
                    val sway = sin(t * flake.swayRadians) * flake.swayAmplitude * t
                    // 像纸片一样轻轻翻动：单轴周期性压扁，营造立体飘落感。
                    val flutter = 1f - .32f * (.5f - .5f * cos(t * flake.swayRadians * 1.5f))
                    val scale = 1f - (1f - flake.endScale) * (t * t)
                    val tx = flake.driftX * ease + flake.perpX * sway
                    val ty = flake.driftY * ease + flake.perpY * sway
                    val subRect = flake.subRect
                    if (subRect != null) {
                        withTransform({
                            translate(tx, ty)
                            rotate(baseRotation + flake.tilt * ease, flake.pivot)
                            scale(scale * flutter, scale, flake.pivot)
                        }) {
                            drawImage(
                                image = bitmap,
                                srcOffset = subRect.srcOffset,
                                srcSize = subRect.srcSize,
                                dstOffset = subRect.dstOffset,
                                dstSize = subRect.dstSize,
                                alpha = alpha,
                            )
                        }
                    } else {
                        val matrix = checkNotNull(fallbackTexture)
                        withTransform({
                            translate(tx, ty)
                            rotate(flake.tilt * ease, flake.pivot)
                            scale(scale * flutter, scale, flake.pivot)
                            clipRect(flake.left, flake.top, flake.right, flake.bottom)
                            transform(matrix)
                        }) {
                            drawImage(bitmap, alpha = alpha)
                        }
                    }
                }
            }
        }
    }
}
