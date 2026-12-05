package com.ztransfer.ui.screen

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.ztransfer.crop.*
import org.junit.Assert.*
import org.junit.Test

class PreviewCropPlacementTest {
    @Test fun landscapeCropFitsPhotoToLeftPaneOnCompactAndWideDisplays() {
        for (viewport in listOf(IntSize(430, 260), IntSize(800, 360), IntSize(1280, 800))) {
            for ((left, right) in listOf(25 to 8, 8 to 25)) {
                val panes = landscapeCropLayout(
                    viewport, WindowInsets(left, 16, right, 24), Density(1f), LayoutDirection.Ltr,
                )
                assertTrue(panes.photo.left >= left)
                assertTrue(panes.photo.right < panes.tools.left)
                assertTrue(panes.tools.right <= viewport.width - right)
                assertTrue(panes.tools.bottom <= viewport.height - 24)

                val size = Size(viewport.width.toFloat(), viewport.height.toFloat())
                for (image in listOf(Size(600f, 360f), Size(210f, 400f))) {
                    val start = landscapeCropPhotoLayout(size, image, panes.photo, 0f)
                    val finish = landscapeCropPhotoLayout(size, image, panes.photo, 1f)
                    val preview = landscapePreviewPhotoLayout(size, image, 144f)
                    assertEquals(preview, landscapeCropPhotoLayout(size, image, panes.photo, 0f, preview))
                    val finishFromPreview = landscapeCropPhotoLayout(size, image, panes.photo, 1f, preview)
                    assertEquals(finish.scale, finishFromPreview.scale, .001f)
                    assertEquals(finish.centerY, finishFromPreview.centerY, .001f)
                    assertEquals(requireNotNull(finish.centerX), requireNotNull(finishFromPreview.centerX), .001f)
                    assertEquals(size.width / 2f, requireNotNull(start.centerX), .001f)
                    assertEquals(1f, start.scale, .001f)
                    assertEquals(panes.photo.center.x, requireNotNull(finish.centerX), .001f)
                    assertEquals(panes.photo.center.y, finish.centerY, .001f)
                    assertTrue(image.width * finish.scale <= panes.photo.width + .001f)
                    assertTrue(image.height * finish.scale <= panes.photo.height + .001f)
                }
            }
        }
    }

    @Test fun reflowKeepsTheEditedSourceRectangleAcrossOrientations() {
        val geometry = CropEditorGeometry(JpegCropSource(1620, 1080, 1, 1, 1))
        assertTrue(geometry.updatePlacement(Size(400f, 730f), Rect(20f, 200f, 380f, 440f)))
        geometry.select(CropRatio.FOUR_FIVE)
        geometry.transform(geometry.frame.center, Offset(18f, -12f), 1.7f)
        val initial = geometry.selection(1).bounds
        assertTrue(geometry.updatePlacement(Size(450f, 280f), Rect(30f, 10f, 420f, 270f)))
        assertEquals(CropRatio.FOUR_FIVE, geometry.ratio)
        assertTrue(geometry.frame.left >= 0f && geometry.frame.right <= 450f)
        assertTrue(geometry.frame.top >= 0f && geometry.frame.bottom <= 280f)
        val landscape = geometry.selection(1).bounds
        assertEquals(initial.left, landscape.left, 0.00001)
        assertEquals(initial.top, landscape.top, 0.00001)
        assertEquals(initial.right, landscape.right, 0.00001)
        assertEquals(initial.bottom, landscape.bottom, 0.00001)
        assertFalse(geometry.updatePlacement(Size(450f, 280f), Rect(30f, 10f, 420f, 270f)))
    }

    @Test fun enteringAndChangingRatioPreserveExistingPhotoPlacement() {
        val geometry=CropEditorGeometry(JpegCropSource(1620,1080,1,1,1))
        val photo=Rect(40f,800f,1040f,1466.6667f)
        geometry.initialize(Size(1080f,2400f),photo)
        assertEquals(photo,geometry.image)
        assertEquals(photo,geometry.frame)
        geometry.select(CropRatio.SQUARE)
        assertEquals(photo,geometry.image)
        assertEquals(geometry.frame.width,geometry.frame.height,.001f)
        geometry.transform(geometry.frame.center,Offset(12f,-5f),2f)
        geometry.reset()
        assertEquals(photo,geometry.image)
        assertEquals(photo,geometry.frame)
    }
    @Test fun alreadyZoomedPhotoStartsWithoutRefitting() {
        val photo=Rect(-540f,200f,1620f,1640f)
        val geometry=CropEditorGeometry(JpegCropSource(1620,1080,1,1,1))
        geometry.initialize(Size(1080f,2400f),photo)
        assertEquals(photo,geometry.image)
        assertEquals(Rect(0f,200f,1080f,1640f),geometry.frame)
        val selection=geometry.selection(1)
        assertEquals(.25,selection.bounds.left,1e-9)
        assertEquals(.75,selection.bounds.right,1e-9)
    }
    @Test fun manualPreviewRotationMapsBackToSamePhotoRegion() {
        val original=CropBounds(.12,.23,.62,.83)
        for(manual in listOf(1,3,6,8)) for(canonical in 1..8) {
            val screen=transformCropBounds(original,manual)
            val restored=transformCropBounds(screen,manual,inverse=true)
            val expected=transformCropBounds(original,canonical)
            val actual=transformCropBounds(restored,canonical)
            assertEquals(expected.left,actual.left,1e-9)
            assertEquals(expected.top,actual.top,1e-9)
            assertEquals(expected.right,actual.right,1e-9)
            assertEquals(expected.bottom,actual.bottom,1e-9)
        }
    }
}
