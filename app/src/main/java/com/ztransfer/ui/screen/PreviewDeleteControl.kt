package com.ztransfer.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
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
import kotlin.math.exp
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

internal const val PREVIEW_DELETE_PULL_THRESHOLD_DP = 64
private val PreviewDeleteShape = RoundedCornerShape(PREVIEW_INFO_CORNER)
internal val PreviewDeleteControlHeight = 36.dp

internal fun previewDeletePullProgress(distancePx: Float, thresholdPx: Float): Float =
    (distancePx / thresholdPx).coerceIn(0f, 1f)

internal enum class PreviewDeleteVisualState {
    IDLE,
    DELETING,
    SUCCEEDED,
    /** 删除失败且照片仍在：短暂显示叉号，随后由调用方切回 [IDLE]。 */
    FAILED,
}

@Composable
internal fun PreviewDeleteControl(
    file: NikonCamera.FileInfo,
    pullDistancePx: MutableFloatState,
    thresholdPx: Float,
    isExpanded: () -> Boolean,
    eligible: Boolean,
    visualState: PreviewDeleteVisualState,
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
    val busy = visualState != PreviewDeleteVisualState.IDLE
    val enabled = eligible && !busy && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val expanded = isExpanded() && !busy
    var pulling by remember(file) { mutableStateOf(false) }
    var returnAnimating by remember(file) { mutableStateOf(false) }
    var pullDistance by pullDistancePx
    val bounceY = remember(file) { mutableFloatStateOf(0f) }
    val bounceVelocity = remember(file) { mutableFloatStateOf(0f) }
    var returnJob by remember(file) { mutableStateOf<Job?>(null) }
    // 松手触发后文字保持完全收起：回弹时只剩垃圾桶圆钮，宽度不再随回弹变化。
    var confirmedRetract by remember(file) { mutableStateOf(false) }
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
    fun travel(): Float {
        val d = pullDistance.coerceAtLeast(0f)
        if (d <= thresholdPx) {
            // 柔和渐增阻尼：起步跟手，临近触发点能感到拉杆绷紧。
            val u = d / thresholdPx
            return thresholdPx * (u - 0.14f * u * u)
        }
        // 过阈值后 C1 连续渐近橡胶阻尼（左右斜率均为 0.72），无速度拐点也无死锁感。
        val base = thresholdPx * 0.86f
        val excess = d - thresholdPx
        val maxOverpull = thresholdPx * 0.34f
        return base + maxOverpull * (1f - exp(-excess * 0.72f / maxOverpull))
    }
    fun returnToStart() {
        pulling = false
        returnJob?.cancel()
        val startY = travel()
        val startPull = pullDistance
        if (startY > 0.5f || startPull > 0.5f) {
            returnAnimating = true
            bounceY.floatValue = startY
            bounceVelocity.floatValue = 0f
            lateinit var job: Job
            job = scope.launch {
                try {
                    animate(
                        initialValue = startY,
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = 0.54f,
                            stiffness = 480f,
                            visibilityThreshold = 0.25f,
                        ),
                    ) { value, velocity ->
                        bounceY.floatValue = value
                        bounceVelocity.floatValue = velocity
                        pullDistance = if (startY > 0f) {
                            startPull * (value / startY).coerceIn(0f, 1f)
                        } else 0f
                    }
                } finally {
                    if (returnJob === job) {
                        pullDistance = 0f
                        bounceY.floatValue = 0f
                        bounceVelocity.floatValue = 0f
                        returnAnimating = false
                    }
                }
            }
            returnJob = job
        } else {
            returnJob = null
            pullDistance = 0f
            bounceY.floatValue = 0f
            bounceVelocity.floatValue = 0f
            returnAnimating = false
        }
    }
    fun toggleExpanded(): Boolean {
        if (busy) return false
        if (latestIsExpanded()) {
            latestToggleFeedback()
            latestExpandedChange(false)
            return true
        }
        if (!enabled) {
            latestBlockedTap(latestBlockedDetail ?: "preview-not-resumed")
            return false
        }
        if (reportEligibilityIssue()) return false
        latestToggleFeedback()
        confirmedRetract = false
        latestExpandedChange(true)
        return true
    }
    fun confirm(): Boolean {
        if (!enabled || !latestIsExpanded() || reportEligibilityIssue()) return false
        latestToggleFeedback()
        confirmedRetract = true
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
            returnJob = null
            pullDistance = 0f
            bounceY.floatValue = 0f
            bounceVelocity.floatValue = 0f
            returnAnimating = false
        }
    }
    val errorColor = AppTheme.colors.statusError
    val successColor = AppTheme.colors.statusConnected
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
    val blinkAlpha = if (visualState == PreviewDeleteVisualState.DELETING) {
        val transition = rememberInfiniteTransition(label = "deleteBlink")
        transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.25f,
            animationSpec = infiniteRepeatable(
                animation = tween(380, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "deleteBlinkAlpha",
        ).value
    } else {
        1f
    }
    var lastDeletingAlpha by remember(file) { mutableFloatStateOf(1f) }
    if (visualState == PreviewDeleteVisualState.DELETING) {
        lastDeletingAlpha = blinkAlpha
    }
    val succeededProgress by animateFloatAsState(
        targetValue = if (visualState == PreviewDeleteVisualState.SUCCEEDED) 1f else 0f,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "deleteSucceeded",
    )
    val checkScale by animateFloatAsState(
        targetValue = if (visualState == PreviewDeleteVisualState.SUCCEEDED) 1f else 0.55f,
        animationSpec = if (visualState == PreviewDeleteVisualState.SUCCEEDED) Motion.bouncy() else tween(120),
        label = "deleteCheckScale",
    )
    val failedProgress by animateFloatAsState(
        targetValue = if (visualState == PreviewDeleteVisualState.FAILED) 1f else 0f,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "deleteFailed",
    )
    val crossScale by animateFloatAsState(
        targetValue = if (visualState == PreviewDeleteVisualState.FAILED) 1f else 0.55f,
        animationSpec = if (visualState == PreviewDeleteVisualState.FAILED) Motion.bouncy() else tween(120),
        label = "deleteCrossScale",
    )
    fun resultProgress(): Float = maxOf(succeededProgress, failedProgress)
    fun pullProgress(): Float = previewDeletePullProgress(pullDistance, thresholdPx)
    // 文字区右侧随下拉进度回缩：到达触发位置时恰好只剩垃圾桶。
    fun labelRetract(): Float = if (confirmedRetract) 1f else FastOutSlowInEasing.transform(pullProgress())
    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
                if (expanded || enabled) onClick { toggleExpanded() } else disabled()
                when {
                    visualState == PreviewDeleteVisualState.DELETING -> stateDescription = deletingDescription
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
            .pointerInput(file, enabled, busy, thresholdPx) {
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
                    var dragOriginY = down.position.y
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
                                // 从越过 touchSlop 的当前触点归零起算，避免起步瞬间突然跳动一个 slop 距离。
                                dragOriginY = change.position.y
                                returnJob?.cancel()
                                returnJob = null
                                returnAnimating = false
                                bounceVelocity.floatValue = 0f
                                pulling = true
                            }
                            if (!vertical && change.isOutOfBounds(size, extendedTouchPadding)) break
                            if (vertical) {
                                pullDistance = (change.position.y - dragOriginY).coerceAtLeast(0f)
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
            modifier = if (pulling || returnAnimating) {
                Modifier.graphicsLayer {
                    val y = if (pulling) travel() else bounceY.floatValue
                    // 软限制向上回弹过冲在 6dp 以内：既有清脆弹簧余韵，又不会撞到上方 EXIF 行。
                    val maxOvershootPx = 6.dp.toPx()
                    val clampedY = if (y < 0f) {
                        -maxOvershootPx * (1f - exp(y / maxOvershootPx))
                    } else {
                        y
                    }
                    translationY = clampedY
                    if (pulling) {
                        // 拉过触发点后呈现柔和的橡皮筋纵拉形变，松手前更有张力。
                        val overpull = ((pullDistance - thresholdPx) / thresholdPx).coerceIn(0f, 1f)
                        val pullStretch = overpull * 0.055f
                        scaleY = 1f + pullStretch
                        scaleX = 1f - pullStretch * 0.55f
                    } else if (returnAnimating) {
                        // 上冲时轻微纵拉、触顶过冲时轻微横压，呈现橡皮筋回弹的弹性质感。
                        val speedStretch = ((-bounceVelocity.floatValue) / 1100.dp.toPx()).coerceIn(0f, 0.08f)
                        val topSquash = ((-clampedY) / maxOvershootPx).coerceIn(0f, 1f) * 0.07f
                        scaleY = 1f + speedStretch - topSquash
                        scaleX = 1f - speedStretch * 0.55f + topSquash * 0.75f
                    }
                }
            } else Modifier,
            content = {
                val successTintWeight = succeededProgress * 0.28f
                val totalTint = (armedFraction + successTintWeight + failedProgress * 0.28f).coerceAtMost(1f)
                val surfaceTintColor = if (totalTint > 0.001f) {
                    lerp(errorColor, successColor, (successTintWeight / totalTint).coerceIn(0f, 1f))
                } else {
                    errorColor
                }
                GlassButtonSurface(
                    shape = PreviewDeleteShape,
                    showOutline = false,
                    tintColor = surfaceTintColor,
                    tintProgress = totalTint,
                )
                Box(modifier = Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                    if (resultProgress() < 0.999f) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            tint = lerp(errorColor, Color.White, armedFraction),
                            modifier = Modifier.size(18.dp).graphicsLayer {
                                val progress = pullProgress()
                                val result = resultProgress()
                                val baseAlpha = when {
                                    dimmed -> .42f
                                    visualState == PreviewDeleteVisualState.DELETING -> blinkAlpha
                                    visualState == PreviewDeleteVisualState.SUCCEEDED ||
                                        visualState == PreviewDeleteVisualState.FAILED -> lastDeletingAlpha
                                    else -> .76f + .24f * progress
                                }
                                alpha = baseAlpha * (1f - result)
                                scaleX = (1f + .16f * progress + .10f * armedFraction) * (1f - 0.35f * result)
                                scaleY = scaleX
                                rotationZ = -24f * result
                            },
                        )
                    }
                    if (failedProgress > 0.001f) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = null,
                            tint = errorColor,
                            modifier = Modifier.size(18.dp).graphicsLayer {
                                alpha = failedProgress
                                scaleX = crossScale
                                scaleY = crossScale
                                rotationZ = -18f * (1f - failedProgress)
                            },
                        )
                    }
                    if (succeededProgress > 0.001f) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = successColor,
                            modifier = Modifier.size(18.dp).graphicsLayer {
                                alpha = succeededProgress
                                scaleX = checkScale
                                scaleY = checkScale
                                rotationZ = 18f * (1f - succeededProgress)
                            },
                        )
                    }
                }
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .clipToBounds()
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            val visibleWidth = if (placeable.width == 0) 0
                            else (placeable.width * (1f - labelRetract())).roundToInt()
                            layout(visibleWidth, placeable.height) { placeable.placeRelative(0, 0) }
                        },
                ) {
                    AnimatedVisibility(
                        visible = expanded,
                        enter = expandHorizontally(Motion.bouncy(), expandFrom = Alignment.Start) + fadeIn(),
                        exit = if (confirmedRetract) {
                            // 松手确认前文字已随下拉完全收至 0 宽，直接卸载避免回弹期间空跑 220ms 退场动画。
                            ExitTransition.None
                        } else {
                            shrinkHorizontally(
                                tween(220, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Start,
                            ) + fadeOut(tween(150))
                        },
                    ) {
                        Text(
                            text = instruction,
                            color = lerp(color, Color.White, armedFraction),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .padding(start = 2.dp, end = 2.dp)
                                .graphicsLayer { alpha = (1f - labelRetract() * 1.35f).coerceIn(0f, 1f) },
                        )
                    }
                }
            },
        ) { (surface, icon, label), constraints ->
            val height = constraints.constrainHeight(PreviewDeleteControlHeight.roundToPx())
            val contentConstraints = constraints.copy(minWidth = 0, minHeight = 0, maxHeight = height)
            val iconPlaceable = icon.measure(contentConstraints)
            val collapsedWidth = constraints.constrainWidth(iconPlaceable.width + 2 * 9.dp.roundToPx())
            val labelPlaceable = label.measure(contentConstraints.offset(horizontal = -collapsedWidth))
            val width = collapsedWidth + labelPlaceable.width
            val iconX = (collapsedWidth - iconPlaceable.width) / 2
            val surfacePlaceable = surface.measure(Constraints.fixed(width, height))
            layout(width, height) {
                surfacePlaceable.placeRelative(0, 0)
                iconPlaceable.placeRelative(iconX, (height - iconPlaceable.height) / 2)
                labelPlaceable.placeRelative(iconX + iconPlaceable.width, (height - labelPlaceable.height) / 2)
            }
        }
    }
}
