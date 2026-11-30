package com.ztransfer.ui.screen

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewDeleteMotionTest {
    @Test
    fun eachSeedProducesAStableDifferentDissolvePattern() {
        val first = previewDissolveFlakes(landscape = true, Random(11))
        assertEquals(first, previewDissolveFlakes(landscape = true, Random(11)))
        val second = previewDissolveFlakes(landscape = true, Random(43))
        assertNotEquals(first.map { it.trigger }, second.map { it.trigger })
        assertNotEquals(first.map { it.tilt }, second.map { it.tilt })
    }

    @Test
    fun allPatternsCoverThePhotoAndFinishWithinTheAnimationWindow() {
        for (landscape in listOf(true, false)) {
            val cols = if (landscape) FLAKE_LONG_AXIS_COUNT else FLAKE_SHORT_AXIS_COUNT
            val rows = if (landscape) FLAKE_SHORT_AXIS_COUNT else FLAKE_LONG_AXIS_COUNT
            repeat(16) { seed ->
                val flakes = previewDissolveFlakes(landscape, Random(seed))
                assertEquals(cols * rows, flakes.size)
                assertEquals(0f, flakes.minOf { it.left }, 1e-5f)
                assertEquals(1f, flakes.maxOf { it.right }, 1e-5f)
                assertEquals(0f, flakes.minOf { it.top }, 1e-5f)
                assertEquals(1f, flakes.maxOf { it.bottom }, 1e-5f)
                val totalArea = flakes.sumOf { ((it.right - it.left) * (it.bottom - it.top)).toDouble() }
                assertEquals(1.0, totalArea, 1e-4)
                assertTrue(flakes.all { flake ->
                    flake.trigger in 0f.. .46f &&
                        flake.duration in .38f.. .54f &&
                        flake.trigger + flake.duration <= 1f + 1e-5f &&
                        abs(flake.tilt) in 14f..40f &&
                        flake.endScale in .16f.. .34f
                })
            }
        }
    }

    @Test
    fun screenSubRectMapsAccuratelyAcrossAllQuarterTurnRotations() {
        // 400x200 bitmap; top-left quadrant on screen for each quarter-turn CW rotation:
        // 0 deg: screen 400x200 -> top-left [0..100, 0..100] maps to bitmap [0..100, 0..100]
        val r0 = mapScreenRectToBitmapSubRect(
            left = 0f, top = 0f, right = 100f, bottom = 100f,
            imageBounds = Rect(0f, 0f, 400f, 200f),
            bitmapWidth = 400, bitmapHeight = 200, quarterTurnsCw = 0,
        )
        assertEquals(IntOffset(0, 0), r0.srcOffset)
        assertEquals(IntSize(100, 100), r0.srcSize)
        assertEquals(IntSize(100, 100), r0.dstSize)

        // 90 deg CW: screen is 200x400; screen top-left [0..100, 0..100] is bitmap bottom-left [0..100, 100..200]
        val r90 = mapScreenRectToBitmapSubRect(
            left = 0f, top = 0f, right = 100f, bottom = 100f,
            imageBounds = Rect(0f, 0f, 200f, 400f),
            bitmapWidth = 400, bitmapHeight = 200, quarterTurnsCw = 1,
        )
        assertEquals(IntOffset(0, 100), r90.srcOffset)
        assertEquals(IntSize(100, 100), r90.srcSize)

        // 180 deg: screen is 400x200; screen top-left [0..100, 0..100] is bitmap bottom-right [300..400, 100..200]
        val r180 = mapScreenRectToBitmapSubRect(
            left = 0f, top = 0f, right = 100f, bottom = 100f,
            imageBounds = Rect(0f, 0f, 400f, 200f),
            bitmapWidth = 400, bitmapHeight = 200, quarterTurnsCw = 2,
        )
        assertEquals(IntOffset(300, 100), r180.srcOffset)
        assertEquals(IntSize(100, 100), r180.srcSize)

        // -90 deg (270 deg CW): screen is 200x400; screen top-left [0..100, 0..100] is bitmap top-right [300..400, 0..100]
        val r270 = mapScreenRectToBitmapSubRect(
            left = 0f, top = 0f, right = 100f, bottom = 100f,
            imageBounds = Rect(0f, 0f, 200f, 400f),
            bitmapWidth = 400, bitmapHeight = 200, quarterTurnsCw = -1,
        )
        assertEquals(IntOffset(300, 0), r270.srcOffset)
        assertEquals(IntSize(100, 100), r270.srcSize)
    }
}
