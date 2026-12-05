package com.ztransfer.ui.screen

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.ztransfer.ui.util.layoutStatusBarInsets
import com.ztransfer.ui.util.roundedCornerClearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutMetricsTest {
    @Test fun connectionCardsUseWindowProportionsAndRespectAvailableHeight() {
        val phone = connectionCardHeight(780.dp, 155.dp, 640.dp, compactLandscape = false, textLineScale = 1f)
        val tallerPhone = connectionCardHeight(920.dp, 155.dp, 780.dp, compactLandscape = false, textLineScale = 1f)
        assertTrue(tallerPhone > phone)
        assertEquals(222.dp, connectionCardHeight(320.dp, 225.dp, 222.dp, compactLandscape = true, textLineScale = 1f))
        assertEquals(0.dp, connectionCardHeight(140.dp, 90.dp, (-8).dp, compactLandscape = true, textLineScale = 1f))
    }

    @Test fun largerTextGetsMoreCardHeightWithinTheSameWindow() {
        val standard = connectionCardHeight(780.dp, 155.dp, 640.dp, compactLandscape = false, textLineScale = 1f)
        val enlarged = connectionCardHeight(780.dp, 155.dp, 640.dp, compactLandscape = false, textLineScale = 1.4f)
        assertTrue(enlarged > standard)
        assertEquals(420.dp, connectionCardHeight(780.dp, 155.dp, 420.dp, compactLandscape = false, textLineScale = 2f))
        assertEquals(222.dp, connectionCardHeight(320.dp, 225.dp, 222.dp, compactLandscape = true, textLineScale = 2f))
    }

    @Test fun statusBarVisibilityDoesNotChangeTheDestinationLayout() {
        val density = Density(1f)
        val stableStatusBar = WindowInsets(0, 36, 0, 0)
        assertEquals(36, layoutStatusBarInsets(false, stableStatusBar).getTop(density))
        assertEquals(0, layoutStatusBarInsets(true, stableStatusBar).getTop(density))

        val portrait = AdaptiveLayoutMetrics(width = 360.dp, height = 760.dp, statusBarTop = 36.dp)
        assertEquals(42.dp, portrait.topBarTopPadding())
        val landscape = portrait.copy(width = 760.dp, height = 360.dp, isLandscape = true, displaySafeTop = 17.dp)
        assertEquals(17.dp, landscape.topBarTopPadding())
        assertEquals(8.dp, landscape.topBarTopPadding(includeDisplaySafeTop = false))
        assertEquals(12.dp, landscape.landscapeTopMargin)
    }

    @Test fun landscapeTightensOnlyTheAddedSideGutter() {
        assertEquals(8.dp, AdaptiveLayoutMetrics(width = 760.dp, height = 360.dp).contentSideGutter)
        assertEquals(12.dp, AdaptiveLayoutMetrics(width = 360.dp, height = 760.dp).contentSideGutter)
    }

    @Test fun portraitPreviewKeepsItsViewportAboveTheToolbar() {
        assertEquals(88.dp, portraitPreviewBottomPadding(0.dp))
        assertEquals(112.dp, portraitPreviewBottomPadding(24.dp))
        assertEquals(136.dp, portraitPreviewBottomPadding(48.dp))

        val height = 891.dp - portraitPreviewBottomPadding(24.dp)
        val preview = previewPhotoLayout(height.value, 560f, 94f, 100f, 84f, 0f)
        assertEquals(436.5f, preview.centerY, .001f)
        assertEquals(1f, preview.scale, .001f)
    }

    @Test fun effectColumnsDependOnUsableWidthAndTheWindowOrientation() {
        val phone = AdaptiveLayoutMetrics(width = 520.dp, height = 360.dp)
        assertFalse(phone.usesSideBySideEffectsLayout)
        assertTrue(phone.copy(width = 568.dp).usesSideBySideEffectsLayout)
        assertTrue(AdaptiveLayoutMetrics(width = 1024.dp, height = 768.dp).usesSideBySideEffectsLayout)
        assertFalse(AdaptiveLayoutMetrics(width = 768.dp, height = 1024.dp).usesSideBySideEffectsLayout)
    }

    @Test fun roundedCornerClearanceFollowsEachReportedRadius() {
        assertEquals(0, roundedCornerClearance(0))
        assertEquals(6, roundedCornerClearance(20))
        assertEquals(18, roundedCornerClearance(60))
        assertEquals(30, roundedCornerClearance(100))
    }
}
