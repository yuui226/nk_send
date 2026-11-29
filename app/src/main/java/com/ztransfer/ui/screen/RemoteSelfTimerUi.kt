package com.ztransfer.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ztransfer.R
import com.ztransfer.ui.theme.AppTheme

/** Uses the monitor host's coordinates, including when that host is rotated. */
@Composable
internal fun RemoteSelfTimerPanel(
    anchorBounds: Rect?,
    settings: RemoteSelfTimerSettings,
    onSettingsChanged: (RemoteSelfTimerSettings) -> Unit,
    onDismiss: () -> Unit,
    hapticsEnabled: Boolean,
    onDetent: () -> Unit,
    landscape: Boolean = false,
    closeRequested: Boolean = false,
) {
    RemoteChoicePopup(
        anchor = anchorBounds,
        landscape = landscape,
        width = 200.dp,
        closeRequested = closeRequested,
        onDismiss = onDismiss,
        minimumSpaceBelow = 152.dp,
    ) { _, closing ->
        Column(
            Modifier.weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            BooleanSettingsWheel(
                label = stringResource(R.string.remote_tool_self_timer),
                checked = settings.enabled,
                onCheckedChange = { onSettingsChanged(settings.copy(enabled = it)) },
                hapticsEnabled = hapticsEnabled,
                modifier = Modifier.fillMaxWidth(),
                enabled = !closing,
                compact = true,
            )
            val editable = settings.enabled && !closing
            val isSeries = isRemoteSelfTimerSeries(settings.shotCount)
            TimerParameterWheel(
                stringResource(R.string.remote_self_timer_delay_label), remoteSelfTimerOptions,
                settings.countdownSeconds, R.string.remote_self_timer_seconds, editable, onDetent,
                { onSettingsChanged(settings.copy(countdownSeconds = it)) },
            )
            TimerParameterWheel(
                stringResource(R.string.remote_self_timer_count_label), remoteSelfTimerShotCounts,
                settings.shotCount, R.string.remote_self_timer_shots_format, editable, onDetent,
                { onSettingsChanged(settings.copy(shotCount = it)) },
            )
            AnimatedContent(
                targetState = isSeries,
                transitionSpec = { panelContentSizeTransition() },
                contentAlignment = Alignment.TopStart,
                modifier = Modifier.fillMaxWidth().clipToBounds(),
                label = "selfTimerInterval",
            ) { showInterval ->
                if (showInterval) {
                    TimerParameterWheel(
                        stringResource(R.string.remote_self_timer_interval_label), remoteSelfTimerIntervals,
                        settings.intervalSeconds, R.string.remote_self_timer_seconds,
                        editable && isSeries, onDetent,
                        { onSettingsChanged(settings.copy(intervalSeconds = it)) },
                    )
                } else Box(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun TimerParameterWheel(
    label: String,
    options: List<Int>,
    selected: Int,
    @androidx.annotation.StringRes optionFormat: Int,
    enabled: Boolean,
    onDetent: () -> Unit,
    onValueCommitted: (Int) -> Unit,
) {
    val optionLabels = options.associateWith {
        if (it == REMOTE_SELF_TIMER_UNLIMITED) stringResource(R.string.remote_self_timer_unlimited)
        else stringResource(optionFormat, it)
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp, start = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = AppTheme.colors.onBackground.copy(alpha = if (enabled) 1f else .45f),
        )
        ReleaseCommitWheel(
            options = options,
            selected = selected,
            optionLabel = optionLabels::getValue,
            onValueCommitted = onValueCommitted,
            modifier = Modifier.width(76.dp),
            enabled = enabled,
            onDetent = onDetent,
            wheelHeight = COMPACT_SETTINGS_WHEEL_HEIGHT,
            optionRowHeight = COMPACT_SETTINGS_WHEEL_ROW_HEIGHT,
            optionFontSize = COMPACT_SETTINGS_WHEEL_FONT_SIZE,
        )
    }
}

/** The parent toolbar supplies tint and accessibility text, as for its other marks. */
@Composable
internal fun RemoteSelfTimerMark(seconds: Int?) {
    if (seconds != null) {
        Text(
            stringResource(R.string.remote_self_timer_seconds, seconds),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
    } else {
        val color = LocalContentColor.current
        Canvas(Modifier.size(19.dp)) {
            val unit = size.width / 19f
            val stroke = 1.6f * unit
            fun point(x: Float, y: Float) = Offset(x * unit, y * unit)
            drawCircle(color, radius = 6.3f * unit, center = point(9.5f, 10.7f), style = Stroke(stroke))
            drawLine(color, point(7.4f, 1.5f), point(11.6f, 1.5f), stroke, StrokeCap.Round)
            drawLine(color, point(9.5f, 1.5f), point(9.5f, 3.3f), stroke, StrokeCap.Round)
            drawLine(color, point(14.6f, 5.6f), point(16.1f, 4.1f), stroke, StrokeCap.Round)
            drawLine(color, point(9.5f, 10.7f), point(9.5f, 6.9f), stroke, StrokeCap.Round)
        }
    }
}

/** Centered countdown with the shared digit motion. */
@Composable
internal fun RemoteSelfTimerCountdown(
    remainingSeconds: Int,
    diameter: Dp,
    color: Color,
) {
    val density = LocalDensity.current
    val style = MaterialTheme.typography.headlineMedium.copy(
        fontSize = with(density) { (diameter * .30f).toSp() },
        lineHeight = with(density) { (diameter * .36f).toSp() },
    )
    AnimatedQueuePillValue(
        text = remainingSeconds.toString(),
        value = remainingSeconds.toLong(),
        color = color,
        style = style,
        fontWeight = FontWeight.SemiBold,
        label = "remoteSelfTimerCountdown",
    )
}

@Composable
internal fun RemoteSelfTimerProgress(
    processedShots: Int,
    totalShots: Int,
    modifier: Modifier = Modifier,
) {
    GlassHintSurface(modifier = modifier) {
        AnimatedQueuePillValue(
            text = if (totalShots == REMOTE_SELF_TIMER_UNLIMITED) {
                stringResource(R.string.remote_self_timer_unlimited_progress, processedShots)
            } else stringResource(R.string.remote_self_timer_progress, processedShots, totalShots),
            value = processedShots.toLong(),
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            color = AppTheme.colors.accentBlue,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp),
            fontWeight = FontWeight.Medium,
            label = "remoteSelfTimerProgress",
        )
    }
}
