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

    @Test fun portraitPreviewFitsAboveMetadataWithoutChangingCropPlacement() {
        val normal = previewPhotoLayout(700f, 620f, 80f, 100f, 84f, 0f, normalExtraBottom = 52f)
        assertEquals(364f, normal.centerY, .001f)
        assertEquals(648f, normal.centerY + 310f * normal.scale, .001f)

        val crop = previewPhotoLayout(700f, 620f, 80f, 100f, 84f, 1f, cropTopAlignment = .5f)
        val cropWithMetadata = previewPhotoLayout(
            700f, 620f, 80f, 100f, 84f, 1f, cropTopAlignment = .5f, normalExtraBottom = 52f,
        )
        assertEquals(crop, cropWithMetadata)
    }

    @Test fun portraitPhotoKeepsItsTopGapWithoutChangingCropPlacement() {
        for (imageHeight in listOf(460f, 700f)) {
            val preview = previewPhotoLayout(700f, imageHeight, 104f, 90f, 84f, 0f,
                normalExtraBottom = 52f, restingTop = 84f)
            assertEquals(84f, preview.centerY - imageHeight * preview.scale / 2f, .001f)
            org.junit.Assert.assertTrue(preview.centerY + imageHeight * preview.scale / 2f <= 648.001f)

            val crop = previewPhotoLayout(700f, imageHeight, 104f, 90f, 84f, 1f)
            val cropFromRestingTop = previewPhotoLayout(700f, imageHeight, 104f, 90f, 84f, 1f, restingTop = 84f)
            assertEquals(crop.scale, cropFromRestingTop.scale, .001f)
            assertEquals(crop.centerY, cropFromRestingTop.centerY, .001f)
        }
    }

    @Test fun landscapePhotoBypassesTheTopAnchorUntilRotated() {
        val centered = previewPhotoLayout(700f, 260f, 104f, 90f, 84f, 0f, normalExtraBottom = 52f)
        val landscape = previewPhotoLayout(700f, 260f, 104f, 90f, 84f, 0f,
            normalExtraBottom = 52f, restingTop = 84f, restingTopWeight = 0f)
        val rotating = previewPhotoLayout(700f, 260f, 104f, 90f, 84f, 0f,
            normalExtraBottom = 52f, restingTop = 84f, restingTopWeight = .5f)
        val portrait = previewPhotoLayout(700f, 260f, 104f, 90f, 84f, 0f,
            normalExtraBottom = 52f, restingTop = 84f, restingTopWeight = 1f)
        assertEquals(centered, landscape)
        assertEquals(84f, portrait.centerY - 130f * portrait.scale, .001f)
        org.junit.Assert.assertTrue(rotating.centerY > portrait.centerY && rotating.centerY < landscape.centerY)
    }

    @Test fun landscapePreviewKeepsItsCenterWhenThePhotoAlreadyClearsMetadata() {
        val viewport = Size(800f, 360f)
        val centered = landscapePreviewPhotoLayout(viewport, Size(490f, 360f), 144f)
        assertEquals(400f, requireNotNull(centered.centerX), .001f)
        assertEquals(1f, centered.scale, .001f)

        val limited = landscapePreviewPhotoLayout(viewport, Size(600f, 360f), 144f)
        assertEquals(400f, requireNotNull(limited.centerX), .001f)
        assertEquals(512f / 600f, limited.scale, .001f)

        val fitted = landscapePreviewPhotoLayout(viewport, Size(800f, 360f), 144f)
        val halfWidth = 400f * fitted.scale
        assertEquals(144f, requireNotNull(fitted.centerX) - halfWidth, .001f)
        assertEquals(400f, requireNotNull(fitted.centerX), .001f)
    }

    @Test fun landscapePreviewUsesThePhysicalCenterWithInsetsOnEitherSide() {
        val viewport = Size(760f, 360f)
        for (leftInset in listOf(0f, 40f)) {
            val centerOffset = 20f - leftInset
            val preview = landscapePreviewPhotoLayout(viewport, Size(760f, 350f), 144f, 112f, centerOffset)
            assertEquals(400f, leftInset + requireNotNull(preview.centerX), .001f)
            val halfWidth = 380f * preview.scale
            org.junit.Assert.assertTrue(requireNotNull(preview.centerX) - halfWidth >= 144f - .001f)
        }
    }

    @Test fun panoramicPreviewKeepsFullWidthWhenItsLowerEdgeClearsMetadata() {
        val result = landscapePreviewPhotoLayout(Size(800f, 360f), Size(800f, 120f), 144f, 120f)
        assertEquals(1f, result.scale, .001f)
        assertEquals(400f, requireNotNull(result.centerX), .001f)
    }

    @Test fun landscapeVideoFrameKeepsAnInsetWithEitherAspectRatio() {
        val viewport = Size(800f, 360f)
        for (video in listOf(Size(640f, 360f), Size(800f, 280f))) {
            val result = landscapePreviewPhotoLayout(viewport, video, 0f, 0f, edgeInset = 27f)
            assertEquals(400f, requireNotNull(result.centerX), .001f)
            assertEquals(180f, result.centerY, .001f)
            val margin = minOf((viewport.width - video.width * result.scale) / 2f,
                (viewport.height - video.height * result.scale) / 2f)
            assertEquals(27f, margin, .001f)
        }
    }

    @Test fun previewOnlyReservesTheCutoutDepthWhereItsVerticalBandsOverlap() {
        assertEquals(false, previewOcclusionIntersectsBand(8, 100, 130, 180))
        assertEquals(false, previewOcclusionIntersectsBand(180, 280, 130, 180))
        assertEquals(true, previewOcclusionIntersectsBand(160, 280, 130, 180))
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
