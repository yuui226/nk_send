package com.ztransfer.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ztransfer.R
import com.ztransfer.protocol.NikonCamera
import com.ztransfer.protocol.PreviewDeleteTarget
import com.ztransfer.protocol.PreviewPhotoDeleteResult
import com.ztransfer.ui.theme.AppTheme
import com.ztransfer.ui.theme.Motion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class PreviewDeleteBlock(val message: Int, val detail: String)

internal sealed interface PreviewDeleteOutcome {
    data object AllDeleted : PreviewDeleteOutcome
    data class DismissWithHint(
        val messageRes: Int? = null,
        val copyStatuses: List<Pair<Int, Int>> = emptyList(),
    ) : PreviewDeleteOutcome
    data class KeepOpen(
        val survivingCopy: NikonCamera.FileInfo? = null,
        val messageRes: Int? = null,
        val copyStatuses: List<Pair<Int, Int>> = emptyList(),
    ) : PreviewDeleteOutcome
}

internal fun resolvePreviewDeleteOutcome(
    displayedFile: NikonCamera.FileInfo,
    targets: List<PreviewDeleteTarget>,
    results: List<PreviewPhotoDeleteResult>,
): PreviewDeleteOutcome {
    if (results.isEmpty() || targets.size != results.size) {
        return PreviewDeleteOutcome.KeepOpen(messageRes = R.string.preview_delete_failed)
    }
    if (results.all { it == PreviewPhotoDeleteResult.Deleted }) {
        return PreviewDeleteOutcome.AllDeleted
    }
    if (results.size == 1) {
        return when (results.single()) {
            PreviewPhotoDeleteResult.Unconfirmed ->
                PreviewDeleteOutcome.KeepOpen(messageRes = R.string.preview_delete_unconfirmed)
            PreviewPhotoDeleteResult.UnconfirmedTransportLost ->
                PreviewDeleteOutcome.DismissWithHint(messageRes = R.string.preview_delete_unconfirmed)
            PreviewPhotoDeleteResult.Busy ->
                PreviewDeleteOutcome.KeepOpen(messageRes = R.string.preview_delete_busy)
            else -> PreviewDeleteOutcome.KeepOpen(messageRes = R.string.preview_delete_failed)
        }
    }
    if (results.all { it == PreviewPhotoDeleteResult.Busy }) {
        return PreviewDeleteOutcome.KeepOpen(messageRes = R.string.preview_delete_busy)
    }
    if (results.all {
            it == PreviewPhotoDeleteResult.Changed || it == PreviewPhotoDeleteResult.TransportLost
        }
    ) {
        return PreviewDeleteOutcome.KeepOpen(messageRes = R.string.preview_delete_failed)
    }
    val outcomes = targets.zip(results)
    val copyStatuses = outcomes.map { (target, result) ->
        val status = when (result) {
            PreviewPhotoDeleteResult.Deleted -> R.string.preview_delete_copy_deleted
            PreviewPhotoDeleteResult.Unconfirmed, PreviewPhotoDeleteResult.UnconfirmedTransportLost ->
                R.string.preview_delete_copy_unknown
            PreviewPhotoDeleteResult.Rejected -> R.string.preview_delete_copy_failed
            else -> R.string.preview_delete_copy_not_sent
        }
        checkNotNull(target.slot) to status
    }
    if (results.any { it == PreviewPhotoDeleteResult.UnconfirmedTransportLost }) {
        return PreviewDeleteOutcome.DismissWithHint(copyStatuses = copyStatuses)
    }
    val displayedCopyDeleted = outcomes.any { (target, result) ->
        target.file.handle == displayedFile.handle && result == PreviewPhotoDeleteResult.Deleted
    }
    val survivingCopy = if (displayedCopyDeleted) {
        outcomes.first { (_, result) -> result != PreviewPhotoDeleteResult.Deleted }.first.file
    } else null
    return PreviewDeleteOutcome.KeepOpen(survivingCopy = survivingCopy, copyStatuses = copyStatuses)
}

internal fun formatPreviewDeleteHint(
    context: android.content.Context,
    messageRes: Int?,
    copyStatuses: List<Pair<Int, Int>>,
): String = messageRes?.let(context::getString) ?: copyStatuses.joinToString("  ·  ") { (slot, status) ->
    "${context.getString(R.string.filter_storage_slot, slot)} ${context.getString(status)}"
}

internal const val PREVIEW_DELETE_PULL_THRESHOLD_DP = 92

internal fun previewDeletePullProgress(distancePx: Float, thresholdPx: Float): Float =
    (distancePx / thresholdPx).coerceIn(0f, 1f)

@Composable
internal fun PreviewDeleteControl(
    file: NikonCamera.FileInfo,
    pullDistancePx: MutableFloatState,
    thresholdPx: Float,
    isExpanded: () -> Boolean,
    eligible: Boolean,
    inProgress: Boolean,
    blockedReason: Int?,
    blockedDetail: String?,
    onBlockedTap: (String) -> Unit,
    onToggleFeedback: () -> Unit,
    onPullThreshold: () -> Unit,
    onPullDisarm: () -> Unit,
    onExpandedChange: (Boolean) -> Unit,
    onPullStarted: () -> Unit,
    canConfirm: () -> Boolean,
    onConfirmed: (NikonCamera.FileInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.preview_delete_camera_photo)
    val instruction = stringResource(R.string.preview_delete_pull)
    val releaseInstruction = stringResource(R.string.preview_delete_release)
    val accessibleConfirm = stringResource(R.string.preview_delete_confirm)
    val blockedDescription = blockedReason?.let { stringResource(it) }
    val deletingDescription = stringResource(R.string.preview_delete_in_progress)
    val latestBlockedTap by rememberUpdatedState(onBlockedTap)
    val latestBlockedDetail by rememberUpdatedState(blockedDetail)
    val latestToggleFeedback by rememberUpdatedState(onToggleFeedback)
    val latestThresholdFeedback by rememberUpdatedState(onPullThreshold)
    val latestDisarmFeedback by rememberUpdatedState(onPullDisarm)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val view = LocalView.current
    val enabled = eligible && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val expanded = isExpanded()
    var pulling by remember(file) { mutableStateOf(false) }
    var pullDistance by pullDistancePx
    var returnJob by remember(file) { mutableStateOf<Job?>(null) }
    var focusLossRevision by remember(view) { mutableIntStateOf(0) }
    val canRelease by remember(file, thresholdPx) { derivedStateOf { pulling && pullDistance >= thresholdPx } }
    val scope = rememberCoroutineScope()
    val latestIsExpanded by rememberUpdatedState(isExpanded)
    val latestExpandedChange by rememberUpdatedState(onExpandedChange)
    val latestPullStarted by rememberUpdatedState(onPullStarted)
    val latestConfirm by rememberUpdatedState(onConfirmed)
    val latestCheck by rememberUpdatedState(canConfirm)

    fun reportEligibilityIssue(): Boolean {
        val reason = when {
            !view.hasWindowFocus() -> "preview-window-unfocused"
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) -> "preview-not-resumed"
            !latestCheck() -> "confirmation-no-longer-current"
            else -> return false
        }
        latestBlockedTap(reason)
        return true
    }
    fun returnToStart() {
        pulling = false
        returnJob?.cancel()
        if (pullDistance > 0f) {
            returnJob = scope.launch {
                animate(pullDistance, 0f, animationSpec = Motion.bouncy()) { value, _ ->
                    pullDistance = value.coerceAtLeast(0f)
                }
            }
        }
    }
    fun toggleExpanded(): Boolean {
        if (latestIsExpanded()) {
            latestToggleFeedback()
            latestExpandedChange(false)
            return true
        }
        if (!enabled) {
            if (!inProgress) latestBlockedTap(latestBlockedDetail ?: "preview-not-resumed")
            return false
        }
        if (reportEligibilityIssue()) return false
        latestToggleFeedback()
        latestExpandedChange(true)
        return true
    }
    fun confirm(): Boolean {
        if (!enabled || !latestIsExpanded() || reportEligibilityIssue()) return false
        latestToggleFeedback()
        latestConfirm(file)
        return true
    }
    DisposableEffect(view) {
        val observer = view.viewTreeObserver
        val focusListener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (!hasFocus) focusLossRevision++
        }
        observer.addOnWindowFocusChangeListener(focusListener)
        onDispose {
            if (observer.isAlive) observer.removeOnWindowFocusChangeListener(focusListener)
        }
    }
    DisposableEffect(pullDistancePx) {
        onDispose {
            returnJob?.cancel()
            pullDistance = 0f
        }
    }
    val errorColor = AppTheme.colors.statusError
    val baseGlassColor = AppTheme.colors.glassSurfaceHeavy
    val baseBorderColor = AppTheme.colors.glassPanelBorder
    // Paging disables input while the overlay already fades with the photo.
    val dimmed = blockedReason != null
    val color = errorColor.copy(alpha = if (dimmed) .42f else 1f)
    val armedFraction by animateFloatAsState(
        targetValue = if (canRelease) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "deleteArmed",
    )
    fun pullProgress(): Float = previewDeletePullProgress(pullDistance, thresholdPx)
    fun travel(): Float = pullDistance.coerceAtMost(thresholdPx) +
        (pullDistance - thresholdPx).coerceIn(0f, thresholdPx) * .3f
    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
                if (expanded || enabled) onClick { toggleExpanded() } else disabled()
                when {
                    inProgress -> stateDescription = deletingDescription
                    !enabled -> blockedDescription?.let { stateDescription = it }
                    canRelease -> stateDescription = releaseInstruction
                }
                if (expanded && enabled) {
                    customActions = listOf(CustomAccessibilityAction(accessibleConfirm) {
                        latestPullStarted()
                        confirm()
                    })
                }
            }
            .pointerInput(file, enabled, inProgress, thresholdPx) {
                // Keep the recognizer alive while width animates. A pull requires a fresh
                // pointer down after the tap opened the lever.
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (currentEvent.changes.size != 1) return@awaitEachGesture
                    down.consume()
                    val focusAtDown = focusLossRevision
                    val canPull = latestIsExpanded() && enabled && view.hasWindowFocus() && latestCheck()
                    if (canPull) latestPullStarted()
                    var vertical = false
                    var ticked = false
                    val slop = viewConfiguration.touchSlop
                    val slopSquared = slop * slop
                    try {
                        while (true) {
                            val changes = awaitPointerEvent().changes
                            if (changes.size != 1 || focusAtDown != focusLossRevision || !view.hasWindowFocus()) break
                            val change = changes[0]
                            if (change.id != down.id || change.isConsumed) break
                            val delta = change.position - down.position
                            if (!vertical && delta.x * delta.x + delta.y * delta.y > slopSquared) {
                                if (!canPull || delta.y <= abs(delta.x)) break
                                vertical = true
                                returnJob?.cancel()
                                pulling = true
                            }
                            if (!vertical && change.isOutOfBounds(size, extendedTouchPadding)) break
                            if (vertical) {
                                pullDistance = delta.y.coerceAtLeast(0f)
                                if (pullDistance >= thresholdPx && !ticked) {
                                    ticked = true
                                    latestThresholdFeedback()
                                } else if (ticked && pullDistance < thresholdPx * .85f) {
                                    ticked = false
                                    latestDisarmFeedback()
                                }
                            }
                            val released = change.changedToUp()
                            change.consume()
                            if (!change.pressed) {
                                if (released) {
                                    if (!vertical) toggleExpanded()
                                    else if (pullDistance >= thresholdPx) confirm()
                                }
                                break
                            }
                        }
                    } finally {
                        if (vertical) returnToStart()
                    }
                }
            },
    ) {
        Layout(
            modifier = Modifier.graphicsLayer { translationY = travel() },
            content = {
                GlassHintSurface(
                    color = lerp(baseGlassColor, errorColor, armedFraction * .88f),
                    border = BorderStroke(
                        width = if (armedFraction > .01f) 1.25.dp else 1.dp,
                        color = lerp(baseBorderColor, errorColor.copy(alpha = .95f), armedFraction),
                    ),
                ) {}
                if (inProgress) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = errorColor,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        tint = lerp(errorColor, Color.White, armedFraction),
                        modifier = Modifier.size(20.dp).graphicsLayer {
                            val progress = pullProgress()
                            alpha = if (dimmed) .42f else .76f + .24f * progress
                            scaleX = 1f + .22f * progress + .14f * armedFraction
                            scaleY = scaleX
                        },
                    )
                }
                Box {
                    AnimatedVisibility(
                        visible = expanded,
                        enter = expandHorizontally(Motion.bouncy(), expandFrom = Alignment.Start) + fadeIn(),
                        exit = shrinkHorizontally(
                            tween(220, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Start,
                        ) + fadeOut(tween(160)),
                    ) {
                        Text(
                            text = instruction,
                            color = color,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(start = 6.dp).graphicsLayer {
                                val fade = (pullProgress() / .48f).coerceIn(0f, 1f)
                                alpha = 1f - fade
                                translationX = -4.dp.toPx() * fade
                            },
                        )
                    }
                }
            },
        ) { (surface, icon, label), constraints ->
            val height = constraints.constrainHeight(44.dp.roundToPx())
            val contentConstraints = constraints.copy(minWidth = 0, minHeight = 0, maxHeight = height)
            val iconPlaceable = icon.measure(contentConstraints)
            val collapsedWidth = constraints.constrainWidth(iconPlaceable.width + 2 * 12.dp.roundToPx())
            val labelPlaceable = label.measure(contentConstraints.offset(horizontal = -collapsedWidth))
            val width = collapsedWidth + labelPlaceable.width
            // Keep the hit area and label measurement at the full width while the glass contracts.
            val shrink = ((pullProgress() - .42f) / .58f).coerceIn(0f, 1f)
            val surfaceWidth = width - (labelPlaceable.width * shrink).roundToInt()
            val inset = (width - surfaceWidth) / 2
            val iconX = inset + (collapsedWidth - iconPlaceable.width) / 2
            val surfacePlaceable = surface.measure(Constraints.fixed(surfaceWidth, height))
            layout(width, height) {
                surfacePlaceable.placeRelative(inset, 0)
                iconPlaceable.placeRelative(iconX, (height - iconPlaceable.height) / 2)
                labelPlaceable.placeRelative(iconX + iconPlaceable.width, (height - labelPlaceable.height) / 2)
            }
        }
    }
}
