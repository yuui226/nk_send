package com.ztransfer.ui.util

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * 语义化触感反馈：调用点只表达"发生了什么"，由此处映射到系统震动常量。
 * [enabled] 为 false（设置开关默认开启，用户可关）时所有调用零开销 no-op；
 * 系统全局"触摸震动"设置关闭时由 performHapticFeedback 自行忽略，双重尊重用户意愿。
 */
class Haptics(private val view: View, private val enabled: Boolean) {
    private val vibrator: Vibrator? by lazy {
        val context = view.context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    }

    /** 轻点入队（单张 / 整组各一次）：最细的 tick，短促细腻。 */
    fun tick() {
        if (enabled && confirmationDepth == 0) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** 长按弹出预览：系统标准长按震感。 */
    fun longPress() {
        if (enabled && confirmationDepth == 0) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    /** 成功确认：用于连接建立、有效传输完成等明确完成事件。 */
    fun success() {
        if (!enabled) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        } else {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    /**
     * 长按蓄力使用单条渐强波形，避免高频 performHapticFeedback 被系统合并或限频。
     * 波形末尾刻意留白；只有真正按满后 [completeProgressiveHold] 才补上独立确认脉冲。
     */
    fun startProgressiveHold(durationMs: Long = PROGRESSIVE_HOLD_HAPTIC_DURATION_MS.toLong()) {
        if (!progressiveFeedbackEnabled()) return
        val device = vibrator?.takeIf { it.hasVibrator() } ?: return
        device.cancel()
        progressiveOwner = this
        device.vibrate(
            VibrationEffect.createWaveform(
                progressiveHoldTimings(durationMs),
                PROGRESSIVE_HOLD_AMPLITUDES,
                -1,
            )
        )
    }

    /** 手指提前松开时立即停止尚未完成的蓄力反馈。 */
    fun cancelProgressiveHold() {
        if (progressiveOwner === this) {
            progressiveOwner = null
            vibrator?.cancel()
        }
    }

    /** 按满后使用设备调校过的重点击；旧系统退化为短促脉冲，不使用闷重的长振动。 */
    fun completeProgressiveHold() {
        cancelProgressiveHold()
        if (!progressiveFeedbackEnabled()) return
        val device = vibrator?.takeIf { it.hasVibrator() } ?: return
        progressiveOwner = null
        device.cancel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            device.vibrate(
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
            )
        } else {
            device.vibrate(
                VibrationEffect.createOneShot(
                    PROGRESSIVE_HOLD_CONFIRM_DURATION_MS,
                    PROGRESSIVE_HOLD_CONFIRM_AMPLITUDE,
                )
            )
        }
    }

    /** Shared actions may already contain a tap/preview pulse; emit only the hold confirmation. */
    internal fun completeLongPress(action: () -> Unit) {
        completeProgressiveHold()
        confirmationDepth++
        try { action() } finally { confirmationDepth-- }
    }

    private fun progressiveFeedbackEnabled(): Boolean = enabled && view.isHapticFeedbackEnabled &&
        Settings.System.getInt(view.context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0

    private companion object {
        // All gesture callbacks run on the main thread. Suppression lasts only for this callback.
        var confirmationDepth = 0
        var progressiveOwner: Haptics? = null
    }

    /** 操作失败：新系统使用拒绝触感，旧系统以两次轻 tick 与成功确认明确区分。 */
    fun failure() {
        if (!enabled) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            view.performHapticFeedback(HapticFeedbackConstants.REJECT)
        } else {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            view.postDelayed({
                if (view.isAttachedToWindow) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }, FAILURE_SECOND_TICK_DELAY_MS)
        }
    }

    /** 下拉删除越过松手阈值：干脆利落的机械卡扣重击，与普通轻点明确区分。 */
    fun deleteThreshold() {
        if (!progressiveFeedbackEnabled()) return
        val device = vibrator?.takeIf { it.hasVibrator() }
        if (device == null) {
            tick()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            device.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
        } else {
            device.vibrate(
                VibrationEffect.createOneShot(
                    DELETE_THRESHOLD_DURATION_MS,
                    DELETE_THRESHOLD_AMPLITUDE,
                )
            )
        }
    }

    /** 照片通过碎纸缝隙时的细密机械触感，末尾补一次清脆落定。 */
    fun shredDelete() {
        if (!enabled) return
        val device = if (progressiveFeedbackEnabled()) vibrator?.takeIf { it.hasVibrator() } else null
        if (device == null) {
            success()
            return
        }
        device.vibrate(
            VibrationEffect.createWaveform(
                SHRED_DELETE_TIMINGS_MS,
                SHRED_DELETE_AMPLITUDES,
                -1,
            )
        )
    }
}

@Composable
fun rememberHaptics(enabled: Boolean): Haptics {
    val view = LocalView.current
    val haptics = remember(view, enabled) { Haptics(view, enabled) }
    DisposableEffect(haptics) { onDispose { haptics.cancelProgressiveHold() } }
    return haptics
}

private const val FAILURE_SECOND_TICK_DELAY_MS = 65L
private const val DELETE_THRESHOLD_DURATION_MS = 16L
private const val DELETE_THRESHOLD_AMPLITUDE = 200

// Delicate breeze-dissolve cadence: swells across the center of the photo, then tapers to a whisper.
// Gaps are stretched to follow the slower (1.1 s) wave so the pulses track flakes lifting off.
private val SHRED_DELETE_TIMINGS_MS = longArrayOf(
    0L,
    8L, 52L,
    8L, 54L,
    9L, 58L,
    9L, 64L,
    8L, 74L,
    8L, 86L,
    7L, 40L,
)
private val SHRED_DELETE_AMPLITUDES = intArrayOf(
    0,
    54, 0,
    76, 0,
    98, 0,
    106, 0,
    84, 0,
    58, 0,
    34, 0,
)

const val PROGRESSIVE_HOLD_HAPTIC_DURATION_MS = 800
private const val PROGRESSIVE_HOLD_CONFIRM_DURATION_MS = 18L
private const val PROGRESSIVE_HOLD_CONFIRM_AMPLITUDE = 220

// Ten very short impulses accelerate from 120 ms to 45 ms apart and gradually gain strength.
// The last 63 ms stay silent so the independent completion click has a clean leading edge.
private val PROGRESSIVE_HOLD_TIMINGS_MS = longArrayOf(
    0L,
    8L, 112L,
    8L, 102L,
    9L, 91L,
    9L, 81L,
    10L, 70L,
    10L, 60L,
    11L, 49L,
    11L, 39L,
    12L, 33L,
    12L, 63L,
)
private val PROGRESSIVE_HOLD_AMPLITUDES = intArrayOf(
    0,
    24, 0,
    28, 0,
    34, 0,
    42, 0,
    52, 0,
    64, 0,
    78, 0,
    96, 0,
    118, 0,
    142, 0,
)

/** Scale interval boundaries, keeping total duration exact and preserving the final quiet gap. */
internal fun progressiveHoldTimings(durationMs: Long): LongArray {
    val duration = durationMs.coerceAtLeast(1L)
    var elapsed = 0L
    var previous = 0L
    return LongArray(PROGRESSIVE_HOLD_TIMINGS_MS.size) { index ->
        elapsed += PROGRESSIVE_HOLD_TIMINGS_MS[index]
        val boundary = duration / PROGRESSIVE_HOLD_HAPTIC_DURATION_MS * elapsed +
            duration % PROGRESSIVE_HOLD_HAPTIC_DURATION_MS * elapsed / PROGRESSIVE_HOLD_HAPTIC_DURATION_MS
        (boundary - previous).also { previous = boundary }
    }
}
