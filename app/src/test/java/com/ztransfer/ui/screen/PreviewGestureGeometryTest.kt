package com.ztransfer.ui.screen

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewGestureGeometryTest {
    @Test fun landscapeBurstMakesTheStackLargerAndReservesSpaceForItsButtons() {
        val layout = landscapeBurstPreviewLayout(760f, 360f, 56f, 28f, 48f, 12f)
        assertEquals(216f, layout.stackSize, .001f)
        assertEquals(164f, layout.stackCenterY, .001f)
        assertEquals(12f, layout.toolsTop - layout.stackTop - layout.stackSize, .001f)
        assertEquals(332f, layout.toolsTop + 48f, .001f)
    }

    @Test fun landscapeBurstCentersTheStackAndButtonsWhenWidthLimitsTheStack() {
        val layout = landscapeBurstPreviewLayout(200f, 560f, 56f, 28f, 48f, 12f)
        assertEquals(200f, layout.stackSize, .001f)
        assertEquals(56f, layout.stackTop - (532f - layout.toolsTop - 48f), .001f)
    }

    @Test fun smallPhotoPreviewsCommitAtTwentyTwoPercent() {
        assertEquals(.22f, photoPreviewSnapThreshold(pageStepPx = 0, maxDragPx = 80f), .001f)
        assertEquals(.22f, photoPreviewSnapThreshold(pageStepPx = 240, maxDragPx = 80f), .001f)
    }

    @Test fun widePhotoPreviewsUseTheSameMaximumSwipeDistanceAcrossDensities() {
        assertEquals(.10f, photoPreviewSnapThreshold(pageStepPx = 800, maxDragPx = 80f), .001f)
        assertEquals(.10f, photoPreviewSnapThreshold(pageStepPx = 2400, maxDragPx = 240f), .001f)
        assertEquals(80f, 1200 * photoPreviewSnapThreshold(pageStepPx = 1200, maxDragPx = 80f), .001f)
    }

    @Test fun reviewTapRejectsPageDragsEvenWhenTheyReturnToTheStartingPoint() {
        val guard = PreviewReviewTapGuard()
        guard.begin(Offset(100f, 100f))
        guard.observe(listOf(Offset(140f, 100f)), 8f)
        guard.observe(listOf(Offset(100f, 100f)), 8f)
        org.junit.Assert.assertFalse(guard.allowed)
        guard.begin(Offset(100f, 100f))
        guard.observe(listOf(Offset(102f, 101f)), 8f)
        org.junit.Assert.assertTrue(guard.allowed)
    }

    @Test fun reviewPinchCannotBecomeATapWhenOneFingerLifts() {
        val guard = PreviewReviewTapGuard()
        guard.begin(Offset(100f, 100f))
        guard.observe(listOf(Offset(100f, 100f), Offset(110f, 100f)), 8f)
        guard.observe(listOf(Offset(100f, 100f)), 8f)
        org.junit.Assert.assertFalse(guard.allowed)
    }

    @Test fun pinchKeepsTheSamePixelUnderTheFingersAtAnExistingZoom() {
        val offset = Offset(30f, -50f)
        val centroid = Offset(80f, 90f)
        val oldScale = 2f
        val newScale = 3f
        val pixel = (centroid - offset) / oldScale
        val result = previewPinchOffset(offset, centroid, newScale / oldScale, Offset.Zero)
        assertEquals(centroid, pixel * newScale + result)
    }
    @Test fun upwardPositionUsesAsymmetricPanLimits() {
        val image = Size(400f, 600f)
        val viewport = Size(400f, 800f)
        val center = Offset(200f, 340f)
        assertEquals(Offset(200f, 260f), clampPreviewPan(2f, Offset(1000f, 1000f), image, viewport, center))
        assertEquals(Offset(-200f, -140f), clampPreviewPan(2f, Offset(-1000f, -1000f), image, viewport, center))
    }
    @Test fun returningToOriginalSizeClearsPan() {
        assertEquals(Offset.Zero, clampPreviewPan(1f, Offset(90f, 120f),
            Size(400f, 600f), Size(400f, 800f), Offset(200f, 340f)))
    }
    @Test fun normalPreviewCentersBetweenInformationAndActions() {
        val result = previewPhotoLayout(800f, 400f, 80f, 60f, 84f, 0f)
        assertEquals(1f, result.scale, .001f)
        assertEquals(440f, result.centerY, .001f)
    }
    @Test fun cropAlignsToItsTopAndFitsAboveControls() {
        for (imageHeight in listOf(400f, 1200f)) {
            val result = previewPhotoLayout(800f, imageHeight, 80f, 60f, 84f, 1f)
            assertEquals(60f, result.centerY-imageHeight*result.scale/2f, .001f)
            org.junit.Assert.assertTrue(result.centerY+imageHeight*result.scale/2f <= 716.001f)
        }
    }
    @Test fun layoutTransitionInterpolatesWithoutOvershootingAndSupportsSmallScreens() {
        val start = previewPhotoLayout(800f, 1200f, 80f, 60f, 84f, 0f)
        val end = previewPhotoLayout(800f, 1200f, 80f, 60f, 84f, 1f)
        val middle = previewPhotoLayout(800f, 1200f, 80f, 60f, 84f, .5f)
        assertEquals((start.scale+end.scale)/2f, middle.scale, .001f)
        assertEquals((start.centerY+end.centerY)/2f, middle.centerY, .001f)
        val small = previewPhotoLayout(100f, 1200f, 112f, 140f, 84f, 1f)
        org.junit.Assert.assertTrue(small.scale > 0f && small.centerY.isFinite())
    }

    @Test fun landscapeCropMovesLessButStillClearsControls() {
        val normal = previewPhotoLayout(800f, 300f, 80f, 140f, 84f, 0f)
        val upper = previewPhotoLayout(800f, 300f, 80f, 140f, 84f, 1f)
        val landscape = previewPhotoLayout(800f, 300f, 80f, 140f, 84f, 1f, .5f)
        org.junit.Assert.assertTrue(landscape.centerY > upper.centerY)
        org.junit.Assert.assertTrue(landscape.centerY < normal.centerY)
        org.junit.Assert.assertTrue(landscape.centerY + 150f * landscape.scale <= 716f)
    }

}
