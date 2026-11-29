package com.ztransfer.ui.screen

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoPreviewRotationTest {
    @Test(timeout = 5_000)
    fun revealWaitsForBothRenderedAnglesWhenFramesPauseAndTargetChanges() = runBlocking {
        val clock = BroadcastFrameClock()
        val durationScale = object : MotionDurationScale {
            override val scaleFactor = 2f
        }
        withContext(clock + durationScale) {
            val image = Animatable(0f)
            val thumbnail = Animatable(0f)
            val imageTarget = mutableFloatStateOf(90f)
            val thumbnailTarget = mutableFloatStateOf(-90f)
            var imageTurn = launch(start = CoroutineStart.UNDISPATCHED) {
                image.turnPreviewTo(imageTarget.floatValue)
            }
            val thumbnailTurn = launch(start = CoroutineStart.UNDISPATCHED) {
                thumbnail.turnPreviewTo(thumbnailTarget.floatValue)
            }
            val reveal = launch(start = CoroutineStart.UNDISPATCHED) {
                awaitPreviewRotationForReveal(
                    imageAngle = { image.value },
                    imageTarget = { imageTarget.floatValue },
                    thumbnailAngle = { thumbnail.value },
                    thumbnailTarget = { thumbnailTarget.floatValue },
                )
            }

            suspend fun frame(millis: Long) {
                clock.sendFrame(millis * 1_000_000L)
                yield()
                Snapshot.sendApplyNotifications()
                yield()
            }

            frame(0)
            frame(120)
            assertTrue(image.value in 1f..89f)
            assertFalse(reveal.isCompleted)
            delay(250)
            assertFalse("Wall time alone must not reveal FHD", reveal.isCompleted)

            imageTarget.floatValue = -90f
            imageTurn.cancelAndJoin()
            imageTurn = launch(start = CoroutineStart.UNDISPATCHED) {
                image.turnPreviewTo(imageTarget.floatValue)
            }
            frame(136)
            frame(450)
            assertEquals(-90f, thumbnail.value, .001f)
            assertFalse("A settled thumbnail is insufficient", reveal.isCompleted)

            frame(650)
            withTimeout(1_000) {
                imageTurn.join()
                thumbnailTurn.join()
                reveal.join()
            }
            assertEquals(-90f, image.value, .001f)
        }
    }

    @Test(timeout = 5_000)
    fun cancellingTheRevealWaitPreventsALateUpdate() = runBlocking {
        val imageAngle = mutableFloatStateOf(0f)
        var revealed = false
        val reveal = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitPreviewRotationForReveal(
                imageAngle = { imageAngle.floatValue },
                imageTarget = { 90f },
                thumbnailAngle = { null },
                thumbnailTarget = { 0f },
            )
            revealed = true
        }
        assertTrue(reveal.isActive)
        reveal.cancelAndJoin()
        imageAngle.floatValue = 90f
        Snapshot.sendApplyNotifications()
        yield()
        assertFalse(revealed)
    }

    @Test(timeout = 5_000)
    fun equivalentAnglesCanRevealImmediately() = runBlocking {
        awaitPreviewRotationForReveal(
            imageAngle = { 270f },
            imageTarget = { -90f },
            thumbnailAngle = { 0f },
            thumbnailTarget = { 360f },
        )
    }
}
