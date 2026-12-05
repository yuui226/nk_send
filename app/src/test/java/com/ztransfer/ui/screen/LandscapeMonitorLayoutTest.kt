package com.ztransfer.ui.screen

import org.junit.Assert.*
import org.junit.Test

class LandscapeMonitorLayoutTest {
    @Test fun imageAndAllControlHitTargetsNeverOverlap() {
        for (width in listOf(320f, 640f, 800f, 1024f, 1366f)) {
            for (height in listOf(240f, 360f, 600f, 800f)) {
                for (aspect in listOf(1.5f, 16f / 9f, 2.35f, 3.56f)) {
                    val layout = landscapeMonitorLayout(width, height, aspect)
                    assertEquals(aspect, layout.image.width / layout.image.height, .0001f)
                    for (bounds in listOf(layout.image, layout.controls, layout.interactionBounds)) {
                        assertTrue(bounds.x >= 0f && bounds.y >= 0f)
                        assertTrue(bounds.right <= width + .001f)
                        assertTrue(bounds.bottom <= height + .001f)
                    }
                    assertTrue(if (layout.bottomControls) layout.controls.y >= layout.image.bottom + 7.99f
                        else layout.interactionBounds.x >= layout.image.right + 7.99f)
                    assertTrue(layout.controls.width >= 116f)
                }
            }
        }
    }

    @Test fun tallNarrowRailKeepsFourCompactWheelsOutsideImage() {
        val layout = landscapeMonitorLayout(860f, 500f, 1.5f)
        assertEquals(1, layout.columns)
        assertEquals(116f, layout.controls.width, .001f)
        val wheelRoom = layout.controls.height - 36f - 8f - layout.footerHeight
        assertTrue(wheelRoom >= 4 * 46f + 3 * 2f)
    }

    @Test fun videoUsesSingleColumnInsteadOfManufacturingSpaceForTwo() {
        val layout = landscapeMonitorLayout(640f, 360f, 16f / 9f)
        assertFalse(layout.bottomControls)
        assertEquals(1, layout.columns)
        assertEquals(508f, layout.image.width, .001f)
        assertEquals(116f, layout.controls.width, .001f)
        assertTrue(layout.parameterHeight in 42f..46f)
        val available = layout.controls.height - 36f - 8f - layout.footerHeight
        assertTrue(4 * layout.parameterHeight + 6f <= available)
    }

    @Test fun bottomLayoutGivesTheImageEqualSpaceAboveAndBelow() {
        for (photoReview in listOf(false, true)) {
            val aspect = if (photoReview) 1.5f else 16f / 9f
            val layout = landscapeMonitorLayout(800f, 800f, aspect, photoReview)
            assertTrue(layout.bottomControls)
            val above = layout.image.y
            val below = layout.controls.y - layout.image.bottom
            assertEquals(above, below, .01f)
            assertTrue(above >= 8f)
        }
    }

    @Test fun railInsetDoesNotShiftThePhotoOrMovieViewfinder() {
        for (photoReview in listOf(false, true)) {
            val aspect = if (photoReview) 1.5f else 16f / 9f
            val full = landscapeMonitorLayout(1000f, 400f, aspect, photoReview)
            val inset = landscapeMonitorLayout(1000f, 400f, aspect, photoReview, controlsBottomInset = 40f)
            assertFalse(inset.bottomControls)
            assertEquals(full.image, inset.image)
            assertEquals(inset.image.y, 400f - inset.image.bottom, .001f)
            assertEquals(360f, inset.controls.bottom, .001f)
        }
    }

    @Test fun aPhysicalBottomCutoutConstrainsTheViewfinder() {
        val layout = landscapeMonitorLayout(1000f, 400f, 16f / 9f, viewfinderBottomInset = 18f)
        assertFalse(layout.bottomControls)
        assertEquals(layout.image.y, 382f - layout.image.bottom, .001f)
        assertTrue(layout.image.bottom <= 382f)
    }

    @Test fun naturalBottomSpacePreservesFullSizeVideoOnSquareScreen() {
        val layout = landscapeMonitorLayout(800f, 800f, 16f / 9f)
        assertTrue(layout.bottomControls)
        assertEquals(792f, layout.image.width, .001f)
        assertTrue(layout.controls.height >= 40f + maxOf(96f, layout.footerHeight))
        val wheelWidth = (layout.controls.width - 96f - layout.shutterSize - 16f - 6f) / 2f
        assertTrue(wheelWidth >= 80f)
    }

    @Test fun desqueezeMovesControlsBelowAndUsesFullAvailableWidth() {
        val normal = landscapeMonitorLayout(800f, 400f, 16f / 9f)
        assertFalse(normal.bottomControls)
        val wide = landscapeMonitorLayout(800f, 400f, 16f / 9f * 2f)
        assertTrue(wide.bottomControls)
        assertEquals(792f, wide.image.width, .001f)
        assertEquals(16f / 9f * 2f, wide.image.width / wide.image.height, .001f)
        assertTrue(wide.controls.height >= 40f + maxOf(96f, wide.footerHeight))
        assertTrue(wide.controls.y >= wide.image.bottom + 8f)
    }

    @Test fun naturalSideSpacePreservesFullHeightPhoto() {
        val layout = landscapeMonitorLayout(1000f, 400f, 1.5f)
        assertFalse(layout.bottomControls)
        assertEquals(392f, layout.image.height, .001f)
    }

    @Test fun topControlClearanceDoesNotPushTheViewfinderDown() {
        val original = landscapeMonitorLayout(800f, 360f, 1.5f)
        val inset = landscapeMonitorLayout(800f, 360f, 1.5f, controlsTopInset = 12f)
        assertFalse(inset.bottomControls)
        assertEquals(original.image, inset.image)
        assertEquals(inset.image.y, 360f - inset.image.bottom, .001f)
        assertEquals(12f, inset.controls.y, .001f)
        assertEquals(original.controls.bottom, inset.controls.bottom, .001f)
    }

    @Test fun sideControlsUseDeviceClearanceWithoutStackingEdgePadding() {
        val layout = landscapeMonitorLayout(800f, 360f, 1.5f, controlsTopInset = 12f, controlsBottomInset = 18f)
        assertFalse(layout.bottomControls)
        assertEquals(12f, layout.controls.y, .001f)
        assertEquals(342f, layout.controls.bottom, .001f)
    }

    @Test fun shortRailFitsAllWheelsAboveTheCaptureFooter() {
        val layout = landscapeMonitorLayout(640f, 300f, 16f / 9f, controlsTopInset = 12f, controlsBottomInset = 16f)
        assertFalse(layout.bottomControls)
        assertEquals(2, layout.columns)
        assertTrue(layout.parameterHeight >= 42f)
        assertTrue(layout.shutterSize >= 48f)
        val used = MonitorRailHeaderHeight + 2 * MonitorRailSectionGap + layout.footerHeight +
            2 * layout.parameterHeight + layout.parameterGap
        assertTrue(used <= layout.controls.height + .001f)
    }

    @Test fun shutterKeepsClearSpaceBesideTheDispControls() {
        val auxiliaryRight = (MonitorFooterAuxiliaryWidth + MonitorFooterControlSize) / 2f
        for (height in listOf(240f, 360f, 500f, 800f)) {
            val layout = landscapeMonitorLayout(640f, height, 16f / 9f)
            assertTrue(layout.footerHeight >= MonitorFooterControlStackHeight)
            assertTrue(layout.footerHeight >= layout.shutterSize)
            assertTrue(layout.footerWidth - layout.shutterSize - auxiliaryRight >= MonitorPhotoCaptureClearance - .001f)
        }
    }

    @Test fun photoReviewStaysAboveDispWithClearSpaceBesideTheShutter() {
        val auxiliaryRight = (MonitorFooterAuxiliaryWidth + LandscapeReviewButtonWidth) / 2f
        val auxiliaryHeight = MonitorFooterControlStackHeight + LandscapeReviewButtonHeight + MonitorPhotoCaptureClearance
        for (width in listOf(320f, 640f, 860f, 1000f, 1024f, 1366f)) {
            for (height in listOf(240f, 360f, 500f, 800f)) {
                for (aspect in listOf(1.5f, 2.35f, 3.56f)) {
                    val layout = landscapeMonitorLayout(width, height, aspect, photoReview = true)
                    assertTrue(layout.controls.width >= 128f)
                    assertTrue(layout.footerHeight >= auxiliaryHeight)
                    assertTrue(layout.footerHeight >= layout.shutterSize)
                    assertTrue(layout.controls.bottom <= height)
                    assertEquals(auxiliaryRight + MonitorPhotoCaptureClearance, MonitorPhotoShutterStartInset, .001f)
                    assertTrue(layout.footerWidth - layout.shutterSize >=
                        MonitorPhotoShutterStartInset + MonitorPhotoShutterEndInset - .001f)
                }
            }
        }
    }

    @Test fun cameraButtonGrowsWhereTheRailHasRoom() {
        for (photoReview in listOf(false, true)) {
            val phone = landscapeMonitorLayout(640f, 360f, 16f / 9f, photoReview)
            val tablet = landscapeMonitorLayout(1200f, 520f, 1.5f, photoReview)
            assertTrue(phone.shutterSize > if (photoReview) 65f else 60f)
            assertTrue(tablet.shutterSize > phone.shutterSize)
            assertEquals(86f, tablet.shutterSize, .001f)
        }
    }
}
