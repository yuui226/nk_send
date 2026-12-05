package com.ztransfer.ui.screen

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import com.ztransfer.crop.*

internal class PreviewViewportState {
    val scale=mutableFloatStateOf(1f)
    val offset=mutableStateOf(Offset.Zero)
}

internal data class PreviewImagePlacement(val image: Rect,val viewport: Size,val rotation: Float,
    val baseCenter: Offset = Offset(viewport.width/2f, viewport.height/2f),
    val layoutProgress: Float = 0f,
    val baseImage: Rect = image,
    val cropViewport: Rect? = null,
) {
    fun content(preview: CropPreview): Rect {
        val c=preview.content
        val bounds=transformCropBounds(CropBounds(c.left.toDouble()/preview.image.width,c.top.toDouble()/preview.image.height,
            c.right.toDouble()/preview.image.width,c.bottom.toDouble()/preview.image.height),preview.displayOrientation)
        return Rect(image.left+bounds.left.toFloat()*image.width,image.top+bounds.top.toFloat()*image.height,
            image.left+bounds.right.toFloat()*image.width,image.top+bounds.bottom.toFloat()*image.height)
    }
}

internal data class LandscapeCropLayout(val photo: Rect, val tools: Rect)

internal fun landscapeCropLayout(
    viewport: IntSize,
    insets: WindowInsets,
    density: Density,
    direction: LayoutDirection,
): LandscapeCropLayout = with(density) {
    val gap = 12.dp.roundToPx()
    val left = (insets.getLeft(this, direction) + gap).coerceAtMost((viewport.width - 1).coerceAtLeast(0))
    val top = (insets.getTop(this) + gap).coerceAtMost((viewport.height - 1).coerceAtLeast(0))
    val right = (viewport.width - insets.getRight(this, direction) - gap).coerceAtLeast(left + 1)
    val bottom = (viewport.height - insets.getBottom(this) - gap).coerceAtLeast(top + 1)
    val width = right - left
    val toolsWidth = maxOf(width * .38f, minOf(204.dp.toPx(), width * .46f))
        .coerceAtMost(344.dp.toPx())
        .toInt().coerceIn(1, width)
    val split = right - toolsWidth
    LandscapeCropLayout(
        photo = Rect(left.toFloat(), top.toFloat(), (split - gap).coerceAtLeast(left + 1).toFloat(), bottom.toFloat()),
        tools = Rect(split.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()),
    )
}

internal fun landscapeCropPhotoLayout(
    viewport: Size, image: Size, photoArea: Rect, progress: Float,
    preview: PreviewPhotoLayout = PreviewPhotoLayout(1f, viewport.height / 2f),
): PreviewPhotoLayout {
    val fit = minOf(1f, photoArea.width / image.width.coerceAtLeast(1f), photoArea.height / image.height.coerceAtLeast(1f))
    val previewX = preview.centerX ?: viewport.width / 2f
    return PreviewPhotoLayout(
        scale = preview.scale + (fit - preview.scale) * progress,
        centerY = preview.centerY + (photoArea.center.y - preview.centerY) * progress,
        centerX = previewX + (photoArea.center.x - previewX) * progress,
    )
}

internal data class CropQueueVisual(val bitmap: ImageBitmap,val source: CropRect,val start: Rect,val rotation: Float)

/** One clipped draw of the shared FHD texture. No bitmap allocation or original-photo decode. */
@androidx.compose.runtime.Composable
internal fun CropQueueFlightGhost(visual: CropQueueVisual, progress: Float, target: Rect?, root: Rect?) {
    androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.fillMaxSize()) {
        val p=progress.coerceIn(0f,1f)
        if(p<=0f || target==null || root==null) return@Canvas
        val end=Offset(target.right-root.left-28.dp.toPx(),target.center.y-root.top)
        val center=queueFlightBezierPoint(p,visual.start.center,end,36.dp.toPx(),90.dp.toPx(),12.dp.toPx(),52.dp.toPx(),160.dp.toPx())
        val scale=1f+(18.dp.toPx()/maxOf(visual.start.width,visual.start.height)-1f)*p
        val source=visual.source
        val rotation=visual.rotation
        val swapped=Math.floorMod(kotlin.math.round(rotation/90f).toInt(),2)!=0
        val rawWidth=if(swapped) visual.start.height else visual.start.width
        val rawHeight=if(swapped) visual.start.width else visual.start.height
        val alpha=(p/.12f).coerceAtMost(1f)*(if(p>.94f) (1f-p)/.06f else 1f)
        withTransform({
            translate(center.x,center.y)
            rotate(rotation,Offset.Zero)
            scale(scale,scale,Offset.Zero)
            translate(-rawWidth/2f,-rawHeight/2f)
        }) {
            drawImage(visual.bitmap,srcOffset=androidx.compose.ui.unit.IntOffset(source.left,source.top),
                srcSize=androidx.compose.ui.unit.IntSize(source.width,source.height),
                dstSize=androidx.compose.ui.unit.IntSize(rawWidth.toInt().coerceAtLeast(1),rawHeight.toInt().coerceAtLeast(1)),alpha=alpha)
        }
    }
}
