package com.ztransfer.ui.screen

import com.ztransfer.ui.util.navigationControls
import com.ztransfer.ui.util.landscapeControlInsets
import com.ztransfer.ui.util.navigationControlsPadding
import com.ztransfer.viewmodel.canRetry

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.ztransfer.R
import com.ztransfer.frame.PhotoFramePreset
import com.ztransfer.filter.BuiltInPhotoFilters
import com.ztransfer.filter.PhotoFilterPreset
import com.ztransfer.protocol.CameraConnectionType
import com.ztransfer.protocol.NikonCamera
import com.ztransfer.protocol.PtpConstants
import com.ztransfer.ui.theme.*
import com.ztransfer.ui.util.formatDuration
import com.ztransfer.ui.util.formatFileSize
import com.ztransfer.ui.util.formatSpeed
import com.ztransfer.viewmodel.presentationConnectionType
import com.ztransfer.viewmodel.presentationIsSta
import com.ztransfer.viewmodel.CameraViewModel
import com.ztransfer.viewmodel.CameraState
import com.ztransfer.viewmodel.TransferStatus
import com.ztransfer.viewmodel.TransferTask
import com.ztransfer.viewmodel.TransferViewModel
import com.ztransfer.viewmodel.TransferState
import com.ztransfer.viewmodel.ExportedOriginalIndex
import com.ztransfer.viewmodel.isTransferredOriginal
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val TRANSFER_CARD_WAVE_CYCLE_MS = 2_600
private const val TRANSFER_CARD_WAVE_SEGMENTS = 12
private const val TRANSFER_CARD_WAVE_SPATIAL_SCALE = 0.55f
private const val TRANSFER_CARD_PROGRESS_ALPHA = 0.14f
private val TRANSFER_CARD_WAVE_AMPLITUDE = 3.dp

internal enum class TransferCardPillTone { SIZE, SPEED, SKIPPED, EFFECT, TRANSFER_DURATION, GENERATION_DURATION }

internal enum class TransferCardVisualState { WAITING, TRANSFERRING, GENERATING, COMPLETED, FAILED, CANCELLED }

internal data class TransferQueueActionVisibility(
    val hasRetryable: Boolean,
    val hasClearable: Boolean,
)

internal fun transferQueueActionVisibility(
    tasks: List<TransferTask>,
    isTransferring: Boolean,
    removingTaskIds: Set<Long>,
    suppressAll: Boolean = false,
): TransferQueueActionVisibility = TransferQueueActionVisibility(
    hasRetryable = !suppressAll && !isTransferring && tasks.any { task ->
        task.taskId !in removingTaskIds &&
            task.canRetry
    },
    hasClearable = !suppressAll && tasks.any { task ->
        task.taskId !in removingTaskIds &&
            task.status != TransferStatus.TRANSFERING &&
            !task.isGeneratingFrame
    },
)

private data class TransferCameraUiState(
    val isConnectedToCamera: Boolean,
    val connectionType: CameraConnectionType?,
    val isStaConnection: Boolean,
    val wifiRssi: Int?,
)

private fun CameraState.toTransferCameraUiState(): TransferCameraUiState = TransferCameraUiState(
    isConnectedToCamera = isConnectedToCamera,
    connectionType = presentationConnectionType,
    isStaConnection = presentationIsSta,
    wifiRssi = wifiRssi,
)

/** Settings outside this page must not invalidate the entire queue and its lazy item provider. */
private data class TransferQueueUiState(
    val tasks: List<TransferTask>,
    val isTransferring: Boolean,
    val pauseAfterCurrent: Boolean,
    val existingExportIndex: ExportedOriginalIndex,
    val existingExportRevision: Long,
)

private fun TransferState.toTransferQueueUiState() = TransferQueueUiState(
    tasks, isTransferring, pauseAfterCurrent, existingExportIndex, existingExportRevision,
)

/** 队列页固定顶栏；由工作区宿主在页面转场过半后显现，不参与正文横向位移。 */
@Composable
fun TransferTopControls(
    cameraViewModel: CameraViewModel,
    onNavigateBack: () -> Unit,
) {
    val cameraState by remember(cameraViewModel) {
        cameraViewModel.state
            .map(CameraState::toTransferCameraUiState)
            .distinctUntilChanged()
    }.collectAsState(initial = cameraViewModel.state.value.toTransferCameraUiState())
    val metrics = LocalAdaptiveLayoutMetrics.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = metrics.contentSideGutter, end = metrics.contentSideGutter, top = metrics.topBarTopPadding(6.dp), bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassBackButton(onClick = onNavigateBack)

        Spacer(modifier = Modifier.width(8.dp))
        SignalPill(
            rssi = cameraState.wifiRssi,
            connected = cameraState.isConnectedToCamera,
            connectionType = cameraState.connectionType,
            staMode = cameraState.isStaConnection,
            onStaDisconnectedClick = cameraViewModel::retryStaConnection,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun TransferScreen(
    transferViewModel: TransferViewModel,
    cameraViewModel: CameraViewModel,
    queueControlActionNonce: Long,
    backHandlerEnabled: Boolean,
    onNavigateBack: () -> Unit
) {
    BackHandler(enabled = backHandlerEnabled, onBack = onNavigateBack)
    val transferState by remember(transferViewModel) {
        transferViewModel.state.map(TransferState::toTransferQueueUiState).distinctUntilChanged()
    }.collectAsState(initial = transferViewModel.state.value.toTransferQueueUiState())
    // 响应式连接状态：断开/重连即时反映到重试按钮的可用性（getCamera() 不是快照状态，不能作 gating）。
    val connected by remember(cameraViewModel) {
        cameraViewModel.state
            .map { it.isConnectedToCamera }
            .distinctUntilChanged()
    }.collectAsState(initial = cameraViewModel.state.value.isConnectedToCamera)
    val colors = AppTheme.colors
    // 清空/重试二次确认的展开状态（提到这层，便于全屏遮罩接管"点击外部关闭"）。
    var showClearConfirm by remember { mutableStateOf(false) }
    var showRetryConfirm by remember { mutableStateOf(false) }
    // 正在播放移除动画的任务：卡片收合完毕后才真正从队列删除。
    // 等待中的任务在标记的同时已被 withdraw（置 CANCELLED），动画期间队列不会开始传它。
    val removingTaskIds = remember { mutableStateMapOf<Long, Unit>() }
    val removalDelays = remember { mutableStateMapOf<Long, Int>() }
    var clearAllInProgress by remember { mutableStateOf(false) }
    val clearScope = rememberCoroutineScope()
    // 队列清空后再加入任务时从顶部开始，避免沿用上一批任务的滚动位置与遮罩状态。
    val listState = key(transferState.tasks.isEmpty()) { rememberLazyListState() }
    fun scheduleRemoval(targetIds: Set<Long>, suppressAll: Boolean = false) {
        if (targetIds.isEmpty()) return
        val visibleItems = listState.layoutInfo.visibleItemsInfo.mapNotNull { item ->
            (item.key as? Long)?.let { it to item.offset }
        }
        val delays = queueRemovalDelays(visibleItems, targetIds, stagger = suppressAll)
        if (suppressAll) clearAllInProgress = true
        delays.keys.forEach { removingTaskIds[it] = Unit }
        removalDelays.putAll(delays)
        // 页面持有收尾，条目滚出屏幕不会中断；进入 try 后再挂起，页面退出也能执行 finally。
        // 只动画当前可见目标，其余立即定向清理，避免整队卡片接力补进视口后再退场。
        clearScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                transferViewModel.finishClearQueue(targetIds - delays.keys)
                awaitQueueRemovalCleanup(delays)
            } finally {
                transferViewModel.finishClearQueue(targetIds)
                delays.keys.forEach {
                    removingTaskIds.remove(it)
                    removalDelays.remove(it)
                }
                if (suppressAll) clearAllInProgress = false
            }
        }
    }
    val listAtTop by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 8
        }
    }
    // 卡片顶部 sheen 高光刷（与玻璃面板同族材质）；提升到列表外，所有卡片共用一个实例。
    // 透明度封顶 10%：面板用的 glassSheen 在浅色主题高达 55%（白面板上白高光看不出来），
    // 直接叠在蓝/绿调的状态卡上会把卡片上半部洗白；深色主题 8% 原样通过。
    val cardSheen = remember(colors) {
        val sheen = colors.glassSheen.copy(alpha = minOf(colors.glassSheen.alpha, 0.10f))
        Brush.verticalGradient(listOf(sheen, Color.Transparent))
    }

    // A target retried during its exit is real waiting work again, even before cleanup removes
    // the old animation marker. Its count must return immediately with its protected card.
    val removalSnapshot = removingTaskIds.toMap()
    val excludedSummaryIds = remember(removalSnapshot, transferState.tasks) {
        if (removalSnapshot.isEmpty()) emptySet() else removalSnapshot.keys.toMutableSet().apply {
            transferState.tasks.forEach { if (it.status == TransferStatus.WAITING) remove(it.taskId) }
        }
    }
    val summary = remember(transferState.tasks, transferState.isTransferring,
        transferState.pauseAfterCurrent, excludedSummaryIds) {
        transferQueuePresentation(transferState.tasks, transferState.isTransferring,
            excludedSummaryIds, pauseAfterCurrent = transferState.pauseAfterCurrent)
    }

    // 正在收合退场的任务不再参与按钮状态；特别是 WAITING 被 withdraw 成 CANCELLED 后，
    // 不能在退场动画期间让“重试全部”闪现。
    val actionVisibility = remember(transferState.tasks, transferState.isTransferring,
        removalSnapshot, clearAllInProgress) {
        transferQueueActionVisibility(
            tasks = transferState.tasks,
            isTransferring = transferState.isTransferring,
            removingTaskIds = removalSnapshot.keys,
            suppressAll = clearAllInProgress,
        )
    }
    val hasRetryable = actionVisibility.hasRetryable
    val retryNeedsCamera = remember(transferState.tasks, transferState.existingExportIndex,
        transferState.existingExportRevision, removalSnapshot) {
        transferState.tasks.any {
            it.taskId !in removalSnapshot && it.canRetry &&
                it.savedOriginalOutput == null && !isTransferredOriginal(
                    it.file, transferState.existingExportIndex, it.destinationFolderName,
                )
        }
    }
    // 清空队列只作用于"不在传输中"的任务（正在传的文件会传完，中途打断会让相机关 Wi-Fi）：
    // 有可清的卡片才显示扫帚 FAB；确认后卡片集体收合退场、FAB 随之消失。
    val hasClearable = actionVisibility.hasClearable
    val retryConfirmVisibility=rememberGenieVisibility(hasRetryable && showRetryConfirm)
    val clearConfirmVisibility=rememberGenieVisibility(hasClearable && showClearConfirm)
    LaunchedEffect(hasRetryable,hasClearable) {
        if(!hasRetryable) showRetryConfirm=false
        if(!hasClearable) showClearConfirm=false
    }
    BackHandler(enabled=retryConfirmVisibility.mounted.value || clearConfirmVisibility.mounted.value) {
        showRetryConfirm=false
        showClearConfirm=false
    }
    // 共用顶部控制按钮仍沿用本页原行为：操作时收起已展开的清空/重试确认卡。
    LaunchedEffect(queueControlActionNonce) {
        if (queueControlActionNonce > 0L) {
            showClearConfirm = false
            showRetryConfirm = false
        }
    }

    val metrics = LocalAdaptiveLayoutMetrics.current
    val summaryGap = if (metrics.isLandscape) 8.dp else 10.dp
    val summaryTop = metrics.topBarTopPadding(6.dp) + AppToolbarButtonHeight + summaryGap
    val listInsets = landscapeControlInsets()
    val bottomInset = WindowInsets.navigationControls.asPaddingValues().calculateBottomPadding()
    // 内容 edge-to-edge（与 "Z传" 页一致，无顶部黑条）：顶部让出状态栏 + 悬浮控件；
    // 底部只需让出重试与清空；开始/暂停已经与顶部状态胶囊组成固定右缘的操作组。
    val fabCount = (if (hasClearable) 1 else 0) + (if (hasRetryable) 1 else 0)

    // 根需不透明底色：与"Z传"页左右滑动转场期间两页同屏层叠，透明根会让底层页面透出。
    // 与 Scaffold 共用全局背景刷（浅色纯色/深色微渐变）。
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize()
            .background(rememberAppBackgroundBrush()),
    ) {
        val compactLayout = maxHeight < 420.dp
        var summaryHeightPx by remember { mutableIntStateOf(0) }
        val summaryHeight = if (summaryHeightPx > 0) with(LocalDensity.current) { summaryHeightPx.toDp() }
            else 220.dp // Conservative until the first measurement; independent of task activity.
        val spaceBelowSummary = maxHeight - summaryTop - summaryHeight - bottomInset - 24.dp
        // Two 68dp trigger blocks, 12dp spacing and 8dp clearance. Use measured content so
        // taller text and windows near the compact breakpoint cannot put a FAB over a summary.
        val horizontalActions = compactLayout || spaceBelowSummary < 156.dp
        val listPadding = PaddingValues(
            start = metrics.contentSideGutter,
            end = metrics.contentSideGutter,
            // Keep the viewport edge-to-edge. Only resting content clears the floating
            // controls; scrolled rows must continue beneath them and the status-bar scrim.
            top = summaryTop,
            bottom = bottomInset + when {
                horizontalActions && fabCount > 0 -> 96.dp
                fabCount >= 3 -> 240.dp
                fabCount == 2 -> 168.dp
                fabCount == 1 -> 96.dp
                else -> 12.dp
            }
        )
        // One stable first item scrolls with history; there is no separate pinned copy.
        val emptyHeight = (maxHeight - summaryHeight -
            listPadding.calculateTopPadding() - listPadding.calculateBottomPadding()).coerceAtLeast(64.dp)
        LazyColumn(
            state = listState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(listInsets)
                .widthIn(max = metrics.transferQueueMaxWidth)
                .fillMaxSize()
                .testTag("queue_history_list").semantics { testTagsAsResourceId = true },
            contentPadding = listPadding,
            // Each row owns its bottom spacing, including its removal animation.
        ) {
            item(key = "queue_status_group", contentType = "queue_status_group") {
                TransferQueueStatusGroup(
                    presentation = summary,
                    tasks = transferState.tasks,
                    transferViewModel = transferViewModel,
                    cardSheen = cardSheen,
                    compact = compactLayout,
                    modifier = Modifier.onSizeChanged { summaryHeightPx = it.height }
                        .padding(bottom = 8.dp),
                )
            }
            if (transferState.tasks.isEmpty()) {
                item(key = "queue_empty", contentType = "queue_empty") {
                    // Enter only when the queue becomes empty; ordinary recomposition never restarts it.
                    val emptyReveal = remember { Animatable(0f) }
                    LaunchedEffect(Unit) { emptyReveal.animateTo(1f, Motion.overlayExpand) }
                    Box(modifier = Modifier.fillMaxWidth().height(emptyHeight), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            // 空状态只保留品牌双 Z 的低对比度剪影。透明度与尺寸做极轻的慢呼吸，
                            // 文案保持稳定，避免整个空状态像加载中一样闪烁。
                            val breathe = rememberInfiniteTransition(label = "emptyQueue")
                            val breatheAlpha by breathe.animateFloat(
                                initialValue = 0.42f,
                                targetValue = 0.54f,
                                animationSpec = infiniteRepeatable(
                                    tween(2400, easing = FastOutSlowInEasing),
                                    RepeatMode.Reverse
                                ),
                                label = "emptyQueueAlpha"
                            )
                            val breatheScale by breathe.animateFloat(
                                initialValue = 0.985f,
                                targetValue = 1.015f,
                                animationSpec = infiniteRepeatable(
                                    tween(2400, easing = FastOutSlowInEasing),
                                    RepeatMode.Reverse
                                ),
                                label = "emptyQueueScale"
                            )
                            ZMark(
                                modifier = Modifier
                                    .height(58.dp)
                                    .graphicsLayer {
                                        alpha = breatheAlpha * emptyReveal.value
                                        scaleX = breatheScale
                                        scaleY = breatheScale
                                },
                                color = colors.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                // 倒序显示：最新加入队列的排在最上方（asReversed 是视图，不复制列表）。
                items(transferState.tasks.asReversed(), key = { it.taskId }) { task ->
                    val taskId = task.taskId
                    val protectedTask = task.status == TransferStatus.TRANSFERING ||
                        task.status == TransferStatus.WAITING || task.isGeneratingFrame
                    val removing = removingTaskIds.containsKey(taskId) && !protectedTask
                    val cardActionsVisible = !removing && !clearAllInProgress
                    // 先淡出和轻缩，再收合实际高度；只有初始可见目标短暂错开，不逐个排队。
                    val removeProgress = remember(taskId) { Animatable(1f) }
                    LaunchedEffect(removing) {
                        if (removing) {
                            removeProgress.animateTo(0f, queueRemovalAnimationSpec(removalDelays[taskId] ?: 0))
                            // 先清标记再删数据：同一照片的其它边框任务不受影响。
                            removingTaskIds.remove(taskId)
                            removalDelays.remove(taskId)
                            transferViewModel.removeTask(taskId)
                        } else if (removeProgress.value < 1f) {
                            // 忙碌/重试项拒绝移除时，由取消标记后的新 effect 回弹；不能放在
                            // 上面的旧 effect 内，否则 removing 改变会把它的回弹一起取消。
                            removeProgress.animateTo(1f, tween(200, easing = FastOutSlowInEasing))
                        }
                    }
                    val removeLabel = stringResource(R.string.cd_remove_from_queue)
                    Box(
                        Modifier.animateItem(
                            fadeInSpec = tween(180, easing = FastOutSlowInEasing),
                            // 高度已连续推动下一张；退场期间不再叠一层追赶位置的弹簧。
                            placementSpec = if (removingTaskIds.isEmpty()) Motion.itemPlacement else null,
                            fadeOutSpec = null,
                        )
                            .queueCardRemoval { if (protectedTask) 1f else removeProgress.value }
                            .padding(bottom = 8.dp)
                    ) {
                        TransferTaskCard(
                            task = task,
                            transferViewModel = transferViewModel,
                            cameraViewModel = cameraViewModel,
                            isTransferring = transferState.isTransferring,
                            cardSheen = cardSheen,
                            retryVisible = cardActionsVisible && task.canRetry && task.status != TransferStatus.CANCELLED,
                            retryEnabled = cardActionsVisible && (task.savedOriginalOutput != null || connected ||
                                isTransferredOriginal(task.file, transferState.existingExportIndex, task.destinationFolderName)),
                            onRetry = { transferViewModel.retrySingleTask(taskId, cameraViewModel::getCamera) },
                            modifier = Modifier.queueCardSwipe(
                                enabled = cardActionsVisible && task.status != TransferStatus.TRANSFERING && !task.isGeneratingFrame,
                                removing = removing,
                                removeLabel = removeLabel,
                                onRemove = {
                                    // 无障碍动作/手势结束可能晚于任务状态变化，不使用旧卡片快照。
                                    val latest = transferViewModel.state.value.tasks.firstOrNull { it.taskId == taskId }
                                    if (taskId !in removingTaskIds && latest != null &&
                                        latest.status != TransferStatus.TRANSFERING && !latest.isGeneratingFrame
                                    ) {
                                        transferViewModel.withdrawTask(taskId)
                                        scheduleRemoval(setOf(taskId))
                                    }
                                },
                            ),
                        )
                    }
                }
            }
        }

        // 顶部渐变跨过左右留白，保证悬浮控件在滚动内容上可读。
        if (!listAtTop && transferState.tasks.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(summaryTop)
                    .background(
                        Brush.verticalGradient(
                            0f to colors.backgroundTop.copy(alpha = 0.85f),
                            0.45f to colors.backgroundTop.copy(alpha = 0.5f),
                            1f to Color.Transparent
                        )
                    )
            )
        }

        // ---------- 右下角悬浮控件：只保留清空与重试，并继续沿用二次确认 ----------
        // Keep input interception alive for exactly the same interval as the outgoing cards.
        if (retryConfirmVisibility.mounted.value || clearConfirmVisibility.mounted.value) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(colors.scrim,alpha=maxOf(retryConfirmVisibility.progress.value,clearConfirmVisibility.progress.value))
                    }
                    .pointerInput(Unit) {
                        detectTapGestures {
                            showClearConfirm = false
                            showRetryConfirm = false
                        }
                    }
                    // 连拖动一起消费：否则手指在遮罩上滑动会穿透，底下列表照样滚。
                    .pointerInput(Unit) { detectDragGestures { change, _ -> change.consume() } }
            )
        }
        TransferQueueActionsLayout(
            compact = horizontalActions,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(listInsets)
                .navigationControlsPadding()
                .padding(end = 20.dp, bottom = 24.dp),
            retry = { actionModifier, triggerEndPadding ->
                // 断开时重试置灰禁用而非消失（配合顶栏红色断连图标，用户能看懂"等重连"）。
                AnimatedVisibility(
                    visible = hasRetryable || retryConfirmVisibility.mounted.value,
                    enter = fadeIn() + scaleIn(initialScale = 0.6f),
                    exit = fadeOut() + scaleOut(targetScale = 0.6f),
                    modifier = actionModifier,
                ) {
                    ConfirmFab(
                        visibility = retryConfirmVisibility,
                        triggerEndPadding = triggerEndPadding,
                        icon = {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.cd_retry_failed),
                                tint = if (connected) colors.accentBlue else colors.onSurfaceVariant,
                                modifier = Modifier.size(26.dp)
                            )
                        },
                        title = stringResource(R.string.retry_failed_title),
                        confirmText = stringResource(R.string.retry),
                        confirmColor = colors.accentBlue,
                        enabled = hasRetryable && (connected || !retryNeedsCamera),
                        onToggle = {
                            showRetryConfirm = !showRetryConfirm
                            showClearConfirm = false   // 两张确认卡互斥
                        },
                        onConfirm = {
                            showRetryConfirm = false
                            transferViewModel.retryFailed(
                                cameraProvider = cameraViewModel::getCamera,
                                excludedTaskIds = removingTaskIds.keys.toSet(),
                            )
                        },
                        onDismiss = { showRetryConfirm = false }
                    )
                }
            },
            clear = { actionModifier ->
                AnimatedVisibility(
                    visible = hasClearable || clearConfirmVisibility.mounted.value,
                    enter = fadeIn() + scaleIn(initialScale = 0.6f),
                    exit = fadeOut() + scaleOut(targetScale = 0.6f),
                    modifier = actionModifier,
                ) {
                    ConfirmFab(
                        visibility = clearConfirmVisibility,
                        icon = {
                            // 自绘斜握扫帚（CleaningServices 官方图标像叉子，弃用）。
                            BroomMark(
                                modifier = Modifier.size(26.dp),
                                color = colors.onBackground,
                                contentDescription = stringResource(R.string.cd_clear_queue)
                            )
                        },
                        title = stringResource(R.string.clear_queue_title),
                        subtitle = stringResource(R.string.clear_queue_subtitle),
                        confirmText = stringResource(R.string.clear),
                        confirmColor = colors.statusError,
                        enabled = hasClearable,
                        onToggle = {
                            showClearConfirm = !showClearConfirm
                            showRetryConfirm = false   // 两张确认卡互斥
                        },
                        onConfirm = {
                            showClearConfirm = false
                            // 用 VM 的即时快照固定目标，不能在 320ms 后重新扫全部终态任务。
                            val clearTargetIds = transferViewModel.beginClearQueue()
                            scheduleRemoval(clearTargetIds, suppressAll = true)
                        },
                        onDismiss = { showClearConfirm = false }
                    )
                }
            },
        )
    }
}

/** Short windows keep both triggers below the status group, while panels retain the full width. */
@Composable
private fun TransferQueueActionsLayout(
    compact: Boolean,
    modifier: Modifier,
    retry: @Composable (Modifier, Dp) -> Unit,
    clear: @Composable (Modifier) -> Unit,
) {
    if (compact) {
        Box(modifier) {
            // Fixed positions also avoid a sideways jump while the other trigger fades out.
            // Only the trigger moves: its confirmation panel remains aligned to the right edge,
            // with the actual button bounds as its Genie anchor, rather than a narrow Row cell.
            retry(Modifier.align(Alignment.BottomEnd), 70.dp)
            clear(Modifier.align(Alignment.BottomEnd))
        }
    } else {
        Column(modifier, horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            retry(Modifier, 0.dp)
            clear(Modifier)
        }
    }
}

/** Full task history retains transfer, generation, failure and retry details. */
@Composable
private fun TransferTaskCard(
    task: TransferTask,
    transferViewModel: TransferViewModel,
    cameraViewModel: CameraViewModel,
    isTransferring: Boolean,
    cardSheen: Brush,
    retryVisible: Boolean,
    retryEnabled: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val taskId = task.taskId
    val downloading = task.status == TransferStatus.TRANSFERING && !task.isGeneratingFrame
    // Only the actual downloading card subscribes to high-frequency bytes/speed snapshots.
    val activeProgress = if (downloading) {
        val progress by transferViewModel.activeTransferProgress.collectAsState()
        progress?.takeIf { it.taskId == taskId }
    } else null
    val displayedProgress = activeProgress?.fraction ?: task.progress
    val displayedSpeed = activeProgress?.bytesPerSecond ?: task.speed
    var generationClockMs by remember(taskId) {
        mutableLongStateOf(android.os.SystemClock.elapsedRealtime())
    }
    LaunchedEffect(taskId, task.isGeneratingFrame, task.frameGenerationStartedAtElapsedMs) {
        while (task.isGeneratingFrame && task.frameGenerationStartedAtElapsedMs != null) {
            generationClockMs = android.os.SystemClock.elapsedRealtime()
            delay(200L)
        }
    }
    val displayedFrameGenerationElapsedMs = if (task.isGeneratingFrame) {
        task.frameGenerationStartedAtElapsedMs?.let { startedAt ->
            task.frameGenerationAccumulatedMs + (generationClockMs - startedAt).coerceAtLeast(0L)
        }
    } else task.frameGenerationElapsedMs
    val cardAccent = animateColorAsState(
        targetValue = transferCardStateColor(task, colors),
        animationSpec = tween(300, easing = FastOutSlowInEasing),
        label = "transferCardStateAccent",
    )
    val cardBorder = remember(colors) {
        Brush.verticalGradient(listOf(
            colors.glassSheen.copy(alpha = 0.32f),
            colors.cardHairline,
            Color.Black.copy(alpha = 0.08f),
        ))
    }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 6.dp,
                shape = RoundedCornerShape(16.dp),
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.08f),
                spotColor = Color.Black.copy(alpha = 0.12f),
            )
            .then(
                if (downloading) {
                    Modifier.semantics {
                        progressBarRangeInfo = ProgressBarRangeInfo(
                            current = normalizedTransferProgress(displayedProgress),
                            range = 0f..1f,
                        )
                    }
                } else {
                    Modifier
                },
            ),
        shape = RoundedCornerShape(16.dp),
        // Use the faint, wider shadow above; avoid stacking a second Material shadow.
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, cardBorder),
        colors = CardDefaults.cardColors(
            containerColor = Color.Transparent,
        )
    ) {
        // Keep the identical state tint underneath all card layers, but read its animated
        // value in drawing. A 300ms color transition must not recompose the thumbnail/text.
        Box(modifier = Modifier.fillMaxWidth().drawBehind {
            drawRect(lerp(colors.surface, cardAccent.value, 0.09f))
        }) {
            androidx.compose.animation.AnimatedVisibility(
                visible = downloading,
                enter = fadeIn(tween(180)),
                exit = if (task.status == TransferStatus.COMPLETED) {
                    // 先给平滑进度一点补满时间，再让蓝色液面退入绿色完成底。
                    fadeOut(tween(durationMillis = 220, delayMillis = 100))
                } else {
                    fadeOut(tween(180))
                },
                modifier = Modifier.matchParentSize(),
            ) {
                // 完成时顺滑补满再淡入绿色底；失败/取消只淡出当前进度，
                // 不把未完成任务错误表达成 100%。
                val animatedProgress = rememberSmoothTransferProgress(
                    targetProgress = transferCardProgressTarget(
                        status = task.status,
                        progress = displayedProgress,
                    ),
                    resetKey = taskId,
                )
                LiquidProgressFill(
                    progress = { animatedProgress.value },
                    waveEligible = transferCardWaveEligible(task.status),
                    seedKey = taskId,
                    color = colors.accentBlue.copy(
                        alpha = TRANSFER_CARD_PROGRESS_ALPHA,
                    ),
                    modifier = Modifier.fillMaxSize(),
                    amplitude = TRANSFER_CARD_WAVE_AMPLITUDE,
                    cycleMillis = TRANSFER_CARD_WAVE_CYCLE_MS,
                    segments = TRANSFER_CARD_WAVE_SEGMENTS,
                    spatialScale = TRANSFER_CARD_WAVE_SPATIAL_SCALE,
                    label = "transferCardWave",
                )
            }

            // 状态色标不参与测量；正常状态切换保持高度，错误说明仍可自然展开。
            Column(
                modifier = Modifier
                    .background(cardSheen)
                    .drawBehind {
                        val width = 2.5.dp.toPx()
                        val markerHeight = 32.dp.toPx()
                        drawRoundRect(
                            color = cardAccent.value.copy(alpha = 0.65f),
                            topLeft = Offset(5.dp.toPx(), (size.height - markerHeight) / 2f),
                            size = Size(width, markerHeight),
                            cornerRadius = CornerRadius(width, width),
                        )
                    }
                    .animateContentSize(tween(250, easing = FastOutSlowInEasing))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.size(72.dp)) {
                        QueueThumbnail(
                            file = task.file,
                            retryNudge = isTransferring,
                            cameraViewModel = cameraViewModel,
                            modifier = Modifier.align(Alignment.Center).size(68.dp),
                        )
                        TaskStatusBadge(
                            task = task,
                            taskId = taskId,
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    TransferTaskCardContent(
                        task = task,
                        displayedSpeed = displayedSpeed,
                        displayedFrameGenerationElapsedMs = displayedFrameGenerationElapsedMs,
                        modifier = Modifier.weight(1f),
                    )
                    TransferRetryButton(
                        visible = retryVisible,
                        enabled = retryEnabled,
                        onClick = onRetry,
                    )
                }
            }
        }
    }
}

internal fun transferCardVisualState(task: TransferTask): TransferCardVisualState = when {
    task.isGeneratingFrame -> TransferCardVisualState.GENERATING
    task.status == TransferStatus.WAITING -> TransferCardVisualState.WAITING
    task.status == TransferStatus.TRANSFERING -> TransferCardVisualState.TRANSFERRING
    task.status == TransferStatus.FAILED || task.frameGenerationError != null -> TransferCardVisualState.FAILED
    task.status == TransferStatus.COMPLETED -> TransferCardVisualState.COMPLETED
    else -> TransferCardVisualState.CANCELLED
}

@Composable
private fun TransferRetryButton(
    visible: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + expandHorizontally(expandFrom = Alignment.Start),
        exit = fadeOut() + shrinkHorizontally(shrinkTowards = Alignment.Start),
        modifier = modifier,
    ) {
        GlassButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.padding(start = 10.dp),
            shape = CircleShape,
            contentPadding = PaddingValues(6.dp),
        ) {
            Icon(
                Icons.Default.Refresh,
                contentDescription = stringResource(R.string.retry),
                tint = AppTheme.colors.accentBlue,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private fun transferCardStateColor(task: TransferTask, colors: AppColors): Color = when (
    transferCardVisualState(task)
) {
    TransferCardVisualState.WAITING -> colors.accentYellow
    TransferCardVisualState.TRANSFERRING -> colors.accentBlue
    TransferCardVisualState.GENERATING -> colors.accentPurple
    TransferCardVisualState.COMPLETED -> colors.statusConnected
    TransferCardVisualState.FAILED -> colors.statusError
    TransferCardVisualState.CANCELLED -> colors.onSurfaceVariant
}

@Composable
private fun TaskStatusBadge(
    task: TransferTask,
    taskId: Long,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val visualState = transferCardVisualState(task)
    val badgeColor = transferCardStateColor(task, colors)
    val iconPop = remember(taskId) { Animatable(1f) }
    var previousState by remember(taskId) { mutableStateOf(visualState) }
    LaunchedEffect(visualState) {
        val was = previousState
        previousState = visualState
        if (was != visualState) {
            iconPop.snapTo(0.62f)
            iconPop.animateTo(1f, Motion.bouncy())
        }
    }
    Surface(
        modifier = modifier.graphicsLayer {
            scaleX = iconPop.value
            scaleY = iconPop.value
        },
        shape = CircleShape,
        color = badgeColor,
        border = BorderStroke(2.dp, colors.surface),
    ) {
        Box(
            modifier = Modifier.size(22.dp),
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(
                targetState = visualState,
                animationSpec = tween(180),
                label = "taskStatusBadge",
            ) { state ->
                Icon(
                    imageVector = when (state) {
                        TransferCardVisualState.WAITING -> Icons.Default.Schedule
                        TransferCardVisualState.TRANSFERRING -> Icons.Default.Downloading
                        TransferCardVisualState.GENERATING -> Icons.Default.AutoAwesome
                        TransferCardVisualState.COMPLETED -> Icons.Default.Check
                        TransferCardVisualState.FAILED -> Icons.Default.PriorityHigh
                        TransferCardVisualState.CANCELLED -> Icons.Default.Close
                    },
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}
@Composable
private fun TransferTaskCardContent(
    task: TransferTask,
    displayedSpeed: Long,
    displayedFrameGenerationElapsedMs: Long?,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val isFailed = task.status == TransferStatus.FAILED || task.frameGenerationError != null
    val transferred = task.status == TransferStatus.COMPLETED
    // 本地原片仍可继续生成效果；派生图查重也会置 skipped，不能覆盖真实下载的统计。
    val transferSkipped = transferred && task.elapsedMs == null &&
        (task.skipped || task.savedOriginalOutput != null)
    val speedText = when {
        task.status == TransferStatus.TRANSFERING && displayedSpeed > 0L -> formatSpeed(displayedSpeed)
        transferred && task.downloadMBps > 0f -> "%.1f MB/s".format(task.downloadMBps)
        else -> null
    }
    val transferDuration = task.elapsedMs?.let(::formatDuration)
    val generationWaiting = task.isGeneratingFrame && task.frameGenerationStartedAtElapsedMs == null &&
        !task.frameGenerationSkipped
    val generationDuration = displayedFrameGenerationElapsedMs
        ?.takeUnless { task.frameGenerationSkipped }?.let(::formatDuration)
    val effectText = transferTaskEffectText(task)
    val animateTransferPills = task.status == TransferStatus.TRANSFERING
    val animateGenerationPills = task.isGeneratingFrame && !task.frameGenerationSkipped

    val rowGap = 5.dp
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (task.cropRecipe != null) Icon(Icons.Default.ContentCut,
                contentDescription = stringResource(R.string.crop_task),
                tint = colors.accentBlue, modifier = Modifier.size(14.dp))
            TransferFileTitle(
                name = task.file.fileName,
                cancelled = task.status == TransferStatus.CANCELLED,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(rowGap))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            TransferInfoPill(
                text = transferTaskFileSizeText(task),
                tone = TransferCardPillTone.SIZE,
                respond = animateTransferPills && speedText != null,
            )
            TransferPillVisibility(
                visible = transferSkipped || speedText != null,
                delayMillis = 60,
                modifier = Modifier.weight(1f, fill = false),
            ) {
                if (transferSkipped) {
                    TransferInfoPill(
                        text = stringResource(R.string.status_skipped),
                        tone = TransferCardPillTone.SKIPPED,
                    )
                } else speedText?.let {
                    TransferInfoPill(
                        text = it,
                        tone = TransferCardPillTone.SPEED,
                        respond = transferDuration != null,
                        animatedValue = if (transferred) (task.downloadMBps * 1024 * 1024).toLong()
                            else displayedSpeed,
                    )
                }
            }
            TransferPillVisibility(
                visible = transferDuration != null,
                delayMillis = 150,
            ) {
                transferDuration?.let {
                    TransferInfoPill(text = it, tone = TransferCardPillTone.TRANSFER_DURATION)
                }
            }
        }

        if (isFailed) {
            Spacer(modifier = Modifier.height(rowGap))
            Text(
                text = task.frameGenerationError?.let {
                    stringResource(R.string.local_photo_batch_failed) + ": " + it
                } ?: task.error ?: stringResource(R.string.transfer_failed),
                style = MaterialTheme.typography.labelMedium,
                color = colors.statusError,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else if (effectText != null) {
            Spacer(modifier = Modifier.height(rowGap))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                TransferInfoPill(
                    text = effectText,
                    tone = TransferCardPillTone.EFFECT,
                    respond = animateGenerationPills && generationDuration != null,
                    modifier = Modifier.weight(1f, fill = false),
                )
                TransferPillVisibility(
                    visible = task.frameGenerationSkipped || generationWaiting || generationDuration != null,
                    delayMillis = 80,
                ) {
                    TransferInfoPill(
                        text = if (task.frameGenerationSkipped) stringResource(R.string.status_skipped)
                            else generationDuration.orEmpty(),
                        tone = if (task.frameGenerationSkipped) TransferCardPillTone.SKIPPED
                            else TransferCardPillTone.GENERATION_DURATION,
                        waiting = generationWaiting,
                    )
                }
            }
        }
    }
}

/** Title remains one line; preserve both the file number and extension when space is tight. */
@Composable
internal fun TransferFileTitle(
    name: String,
    cancelled: Boolean,
    modifier: Modifier = Modifier,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color? = null,
) {
    val colors = AppTheme.colors
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        val title = remember(name, widthPx, style, colors, cancelled, color, measurer) {
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            val stem = name.substring(0, dot)
            val extension = name.substring(dot)
            fun label(value: String) = buildAnnotatedString {
                withStyle(SpanStyle(
                    color = color ?: if (cancelled) colors.onSurfaceVariant else colors.onBackground,
                    fontWeight = FontWeight.SemiBold,
                )) { append(value) }
                withStyle(SpanStyle(color = color ?: colors.onSurfaceVariant, fontWeight = FontWeight.Normal)) {
                    append(extension)
                }
            }
            val full = label(stem)
            if (measurer.measure(full, style, maxLines = 1, softWrap = false).size.width <= widthPx) full
            else {
                var low = 0
                var high = (stem.length - 1).coerceAtLeast(0)
                var fitted = label("…")
                while (low <= high) {
                    val kept = (low + high) / 2
                    val candidate = label(stem.take((kept + 1) / 2) + "…" + stem.takeLast(kept / 2))
                    if (measurer.measure(candidate, style, maxLines = 1, softWrap = false).size.width <= widthPx) {
                        fitted = candidate
                        low = kept + 1
                    } else high = kept - 1
                }
                fitted
            }
        }
        Text(title, style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TransferPillVisibility(
    visible: Boolean,
    delayMillis: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // 初次组合时直接采用真实状态；只有当前卡片留在组合内发生 false → true，才播放
    // “从左侧胶囊分裂”动画。LazyColumn 滚出再滚回不会重播，速度数值更新也不会触发。
    val visibilityState = remember {
        MutableTransitionState(visible).apply { targetState = visible }
    }
    LaunchedEffect(visible) {
        visibilityState.targetState = visible
    }
    AnimatedVisibility(
        visibleState = visibilityState,
        modifier = modifier,
        enter = transferCardPillEnter(delayMillis),
        exit = fadeOut(tween(100)) + shrinkHorizontally(shrinkTowards = Alignment.Start, clip = false),
    ) { content() }
}

private fun transferCardPillEnter(delayMillis: Int) =
    fadeIn(tween(200, delayMillis = delayMillis)) +
        expandHorizontally(
            expandFrom = Alignment.Start,
            clip = false,
            animationSpec = Motion.bouncy(),
        ) +
        slideInHorizontally(
            initialOffsetX = { -minOf(it, 8) },
            animationSpec = spring(
                dampingRatio = 0.62f,
                stiffness = 360f,
            ),
        ) +
        scaleIn(
            initialScale = 0.78f,
            transformOrigin = TransformOrigin(0f, 0.5f),
            animationSpec = tween(200, delayMillis = delayMillis),
        )

@Composable
internal fun TransferInfoPill(
    text: String,
    tone: TransferCardPillTone,
    modifier: Modifier = Modifier,
    respond: Boolean = false,
    waiting: Boolean = false,
    compact: Boolean = false,
    animatedValue: Long? = null,
) {
    val colors = AppTheme.colors
    val pillHeight = with(LocalDensity.current) {
        MaterialTheme.typography.labelSmall.lineHeight.toDp().coerceAtLeast(16.dp) + 4.dp
    }
    val accent = when (tone) {
        TransferCardPillTone.SIZE, TransferCardPillTone.SKIPPED -> colors.onSurfaceVariant
        TransferCardPillTone.SPEED -> colors.statusConnected
        TransferCardPillTone.EFFECT -> colors.accentPurple
        TransferCardPillTone.TRANSFER_DURATION -> colors.accentBlue
        TransferCardPillTone.GENERATION_DURATION -> colors.accentYellow
    }
    val pillShape = remember { RoundedCornerShape(6.dp) }
    val pillFill = remember(accent, colors.glassSheen) {
        Brush.verticalGradient(listOf(
            lerp(accent.copy(alpha = 0.10f), colors.glassSheen.copy(alpha = 0.15f), 0.30f),
            accent.copy(alpha = 0.09f),
            accent.copy(alpha = 0.12f),
        ))
    }
    val pillEdge = remember(accent, colors.glassSheen) {
        Brush.verticalGradient(listOf(
            lerp(accent.copy(alpha = 0.22f), colors.glassSheen.copy(alpha = 0.32f), 0.45f),
            accent.copy(alpha = 0.16f),
            accent.copy(alpha = 0.25f),
        ))
    }
    val sourceScale = remember { Animatable(1f) }
    var previouslyResponding by remember { mutableStateOf(respond) }
    LaunchedEffect(respond) {
        val shouldRespond = respond && !previouslyResponding
        previouslyResponding = respond
        if (shouldRespond) {
            sourceScale.snapTo(1f)
            sourceScale.animateTo(0.94f, tween(105, easing = FastOutSlowInEasing))
            sourceScale.animateTo(1f, Motion.bouncy())
        }
    }
    Box(
        modifier = modifier
            .height(pillHeight)
            // 左侧为分裂锚点；仅改变 X 缩放，左边界始终固定，回弹发生在右缘。
            .graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0.5f)
                scaleX = sourceScale.value
            }
            .clip(pillShape)
            .background(pillFill)
            .border(1.dp, pillEdge, pillShape)
            // Draw the shell around the animated size, not inside a shrinking clip layer.
            .animateContentSize(tween(140, easing = FastOutSlowInEasing))
            .padding(horizontal = if (compact) 4.dp else 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (waiting) {
            Icon(Icons.Default.Schedule, contentDescription = stringResource(R.string.status_waiting),
                tint = accent, modifier = Modifier.size(16.dp))
        } else if (animatedValue != null) {
            AnimatedQueuePillValue(
                text = text,
                value = animatedValue,
                color = accent,
                label = "transferPillValue",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Normal,
            )
        } else Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun transferTaskEffectText(task: TransferTask): String? {
    val frameName = task.framePreset
        ?.let {
            if (task.frameBorderRequested) photoFramePresetLabel(it)
            else stringResource(R.string.photo_frame_watermark_short)
        }
    val filterName = task.photoFilterRequested?.let {
        "${photoFilterDisplayName(it.preset)} ${it.normalizedIntensityPercent}%"
    }
    val cropName = if (task.cropRecipe != null) stringResource(R.string.crop_title) else null
    val grainName = task.photoGrainRequested.takeIf { it.isEnabled }?.let {
        stringResource(R.string.photo_grain_intensity_summary,
            photoGrainStyleLabel(it.style), it.normalized().intensityPercent)
    }
    val parts = if (task.cropEffectsSkipped) listOfNotNull(cropName, stringResource(R.string.crop_effects_skipped))
        else listOfNotNull(cropName, frameName, filterName, grainName)
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

internal fun transferTaskFileSizeText(task: TransferTask): String = when {
    task.file.size != PtpConstants.SIZE_UNKNOWN -> formatFileSize(task.file.size)
    task.downloaded > 0L -> formatFileSize(task.downloaded)
    else -> "—"
}

@Composable
private fun photoFramePresetLabel(preset: PhotoFramePreset): String = stringResource(
    when (preset) {
        PhotoFramePreset.MIST -> R.string.photo_frame_mist
        PhotoFramePreset.CINEMA -> R.string.photo_frame_cinema
        PhotoFramePreset.MINIMAL -> R.string.photo_frame_minimal
        PhotoFramePreset.FROSTED -> R.string.photo_frame_frosted
        PhotoFramePreset.PLAQUE -> R.string.photo_frame_plaque
        PhotoFramePreset.IMMERSIVE -> R.string.photo_frame_immersive
        PhotoFramePreset.BRAND_INSET -> R.string.photo_frame_brand_inset
        PhotoFramePreset.BRAND_GALLERY -> R.string.photo_frame_brand_gallery
        PhotoFramePreset.CLASSIC_SIGNATURE -> R.string.photo_frame_classic_signature
        PhotoFramePreset.GALLERY_MAT -> R.string.photo_frame_gallery_mat
        PhotoFramePreset.COLOR_ARCHIVE -> R.string.photo_frame_color_archive
        PhotoFramePreset.FILM_GALLERY -> R.string.photo_frame_film_gallery
        PhotoFramePreset.FILM_EDGE -> R.string.photo_frame_film_edge
        PhotoFramePreset.FILM_NEGATIVE -> R.string.photo_frame_film_negative
        PhotoFramePreset.PARAMETER_POSTER -> R.string.photo_frame_parameter_poster
    }
)

@Composable
private fun photoFilterDisplayName(filter: PhotoFilterPreset): String =
    BuiltInPhotoFilters.nameResId(filter.id)?.let { stringResource(it) } ?: filter.name

/**
 * 右下角悬浮的"图标 FAB + 二次确认"控件（清空/重试全部共用）：毛玻璃圆形按钮，
 * 点击后确认卡片沿统一 Genie 动画从 FAB 向左上展开，关闭后收回原按钮，
 * 确认后才真正执行。外边距由调用方的叠放容器统一提供（可能同时叠两颗）。
 */
@Composable
private fun ConfirmFab(
    visibility: GenieVisibilityState,
    icon: @Composable () -> Unit,
    title: String,
    confirmText: String,
    confirmColor: Color,
    onToggle: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
    triggerEndPadding: Dp = 0.dp,
    modifier: Modifier = Modifier
) {
    var triggerBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    Column(horizontalAlignment = Alignment.End, modifier = modifier) {
        GenieInlinePanel(visibility,anchor={triggerBounds}) {
            ConfirmCard(
                title = title,
                subtitle = subtitle,
                confirmText = confirmText,
                confirmColor = confirmColor,
                onConfirm = onConfirm,
                onDismiss = onDismiss
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        GlassButton(
            onClick = onToggle,
            enabled = enabled,
            shape = CircleShape,
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier.align(Alignment.End).padding(end = triggerEndPadding)
                .onGloballyPositioned { triggerBounds=it.boundsInRoot() }
        ) {
            icon()
        }
    }
}

@Composable
private fun ConfirmCard(
    title: String,
    confirmText: String,
    confirmColor: Color,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null
) {
    GlassHintSurface(
        shape = RoundedCornerShape(16.dp),
        // 与设置面板/提示条同一"重毛玻璃"面板语言，深浅主题下观感统一。
        border = BorderStroke(1.dp, confirmColor.copy(alpha = 0.4f)),
        // 消费卡片区域的点击，避免穿透到背后的全屏遮罩而被误关闭。
        modifier = Modifier
            .widthIn(max = 260.dp)
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = AppTheme.colors.onBackground
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppTheme.colors.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.align(Alignment.End),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel), color = AppTheme.colors.onSurfaceVariant)
                }
                Button(
                    onClick = onConfirm,
                    colors = ButtonDefaults.buttonColors(containerColor = confirmColor),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(confirmText)
                }
            }
        }
    }
}

/** Visible history thumbnails reuse the cache, then load through the camera's existing queue. */
@Composable
private fun QueueThumbnail(
    file: NikonCamera.FileInfo,
    retryNudge: Boolean,
    cameraViewModel: CameraViewModel,
    modifier: Modifier = Modifier,
) {
    var thumbnail by remember(file.handle, cameraViewModel) {
        mutableStateOf(cameraViewModel.cachedThumbnail(file.handle))
    }
    LaunchedEffect(file.handle, retryNudge, cameraViewModel) {
        if (thumbnail == null) {
            thumbnail = cameraViewModel.loadThumbnail(file)
        }
    }
    Box(
        modifier = modifier
            .size(68.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(AppTheme.colors.thumbPlaceholder),
        contentAlignment = Alignment.Center
    ) {
        val image = thumbnail
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                // 黑边已在解码时精确裁除（与列表页同源，见 CameraViewModel.cropLetterbox）。
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                Icons.Default.Image,
                contentDescription = null,
                tint = AppTheme.colors.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
