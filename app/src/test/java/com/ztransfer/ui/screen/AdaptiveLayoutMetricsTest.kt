package com.ztransfer.ui.screen

import androidx.compose.ui.unit.dp
import com.ztransfer.ui.util.roundedCornerClearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutMetricsTest {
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
