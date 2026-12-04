package com.ztransfer.ui.screen

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState

import com.ztransfer.ui.util.landscapeControlInsets
import com.ztransfer.ui.util.landscapeLeftCutout
import com.ztransfer.ui.util.navigationControls
import com.ztransfer.ui.util.navigationControlsPadding
import com.ztransfer.util.HistogramMode

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ztransfer.R
import com.ztransfer.gps.NikonGpsService
import com.ztransfer.diagnostics.PreviewPhotoDeleteDiagnostics
import com.ztransfer.diagnostics.RatingDiagnostics
import com.ztransfer.license.LicenseManager
import com.ztransfer.protocol.PreviewPhotoDeleteResult
import com.ztransfer.protocol.matchesPublishedPreviewPhotoDeleteTarget
import com.ztransfer.protocol.previewBackupCopy
import com.ztransfer.protocol.PreviewDeleteTarget
import com.ztransfer.protocol.previewDeleteTargets
import com.ztransfer.protocol.CameraConnectionType
import com.ztransfer.protocol.NikonCamera
import com.ztransfer.ui.theme.*
import com.ztransfer.ui.util.Haptics
import com.ztransfer.ui.util.formatSpeed
import com.ztransfer.ui.util.rememberHaptics
import com.ztransfer.viewmodel.ActiveTransferProgress
import com.ztransfer.viewmodel.CameraState
import com.ztransfer.viewmodel.presentationConnectionType
import com.ztransfer.viewmodel.presentationIsSta
import com.ztransfer.viewmodel.CameraViewModel
import com.ztransfer.viewmodel.ExportedOriginalIndex
import com.ztransfer.viewmodel.PhotoExif
import com.ztransfer.viewmodel.PhotoFilterCriteria
import com.ztransfer.viewmodel.PhotoDateRange
import com.ztransfer.viewmodel.newestCaptureDaysRange
import com.ztransfer.viewmodel.TransferState
import com.ztransfer.viewmodel.TransferStatus
import com.ztransfer.viewmodel.TransferTask
import com.ztransfer.viewmodel.TransferStorageMode
import com.ztransfer.viewmodel.TransferViewModel
import com.ztransfer.viewmodel.compactDateRangeLabel
import com.ztransfer.viewmodel.blocksPreviewCameraDelete
import com.ztransfer.viewmodel.isTransferredOriginal
import com.ztransfer.viewmodel.isQueuedForFrameGeneration
import com.ztransfer.viewmodel.storageIdsBySlot
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

data class FileGroup(
    val date: String,
    val files: List<NikonCamera.FileInfo>
)

/** 已由自动传输入口接纳、等待照片页播放一次入队反馈的文件批次。 */
data class AutoQueueFlightRequest(
    val id: Long,
    val camera: NikonCamera,
    val files: List<NikonCamera.FileInfo>,
)

internal fun burstCollectionGridKey(id: String): String = "burst_collection_$id"

/** Resolve only when an interaction consumes the anchor, using its current scroll/animation position. */
private fun LayoutCoordinates?.validBoundsInRoot(): Rect? {
    if (this == null || !isAttached || size.width <= 0 || size.height <= 0) return null
    return boundsInRoot().takeIf { it.width > 0f && it.height > 0f }
}

/** Ordinary references: scrolling updates coordinates without allocating a root-space Rect per cell. */
private class VisibleItemBoundsRegistry<K> {
    private val coordinates = HashMap<K, LayoutCoordinates>()

    operator fun set(key: K, value: LayoutCoordinates) { coordinates[key] = value }
    operator fun get(key: K): Rect? = coordinates[key].validBoundsInRoot()
    // Only preview needs the full square behind a partially clipped visible cell. Keep queue
    // flights on the existing visible bounds and do this lookup only when opening a preview.
    fun fullBounds(key: K): Rect? = coordinates[key]?.takeIf { it.isAttached }?.let { source ->
        source.findRootCoordinates().localBoundingBoxOf(source, clipBounds = false)
            .takeIf { it.width > 0f && it.height > 0f }
    }
    fun remove(key: K) { coordinates.remove(key) }

    fun snapshot(include: (K) -> Boolean): Map<K, Rect> = buildMap {
        coordinates.forEach { (key, value) ->
            if (include(key)) value.validBoundsInRoot()?.let { put(key, it) }
        }
    }
}

private suspend fun prepareFileListPreviewReturn(
    previewed: PhotoPreviewItem,
    groups: List<FileGroup>,
    collapsedDates: Map<String, Boolean>,
    collapseBurstPhotos: Boolean,
    burstIdByHandle: Map<Int, String>,
    expandedBurstCollections: MutableMap<String, Boolean>,
    gridState: LazyGridState,
    columns: Int,
    density: Density,
    photoBounds: VisibleItemBoundsRegistry<Int>,
    burstBounds: VisibleItemBoundsRegistry<String>,
): PreviewReturnTarget? {
    val item = when (previewed) {
        is PhotoPreviewItem.Photo -> {
            val file = withContext(Dispatchers.Default) {
                groups.asSequence().flatMap { it.files.asSequence() }
                    .firstOrNull { matchesPublishedPreviewPhotoDeleteTarget(previewed.file, it) }
            } ?: return null
            val burstId = burstIdByHandle[file.handle]
            // A single photo needs its own card even if its collection was folded during preview.
            if (collapseBurstPhotos && burstId != null && expandedBurstCollections[burstId] != true) {
                expandedBurstCollections[burstId] = true
                withFrameNanos { }
            }
            ThumbnailGridItem.Photo(file)
        }
        is PhotoPreviewItem.BurstCollection -> ThumbnailGridItem.BurstCollection(previewed.id, previewed.files)
    }
    if (gridState.layoutInfo.visibleItemsInfo.none { it.key == item.key }) {
        val collapsed = collapsedDates.filterValues { it }.keys
        val expanded = expandedBurstCollections.keys.toSet()
        val index = withContext(Dispatchers.Default) {
            thumbnailGridIndexForKey(groups, collapsed, burstIdByHandle, collapseBurstPhotos, expanded, item.key)
        } ?: return null
        val current = gridState.firstVisibleItemIndex
        val runway = columns.coerceIn(1, 8) * 3
        // Pre-position distant rows behind the preview, then scroll the last few rows smoothly.
        if (abs(index - current) > runway * 2) {
            gridState.scrollToItem(if (index > current) (index - runway).coerceAtLeast(0) else index + runway)
            withFrameNanos { }
        }
        gridState.animateScrollToItem(index, -with(density) { 88.dp.roundToPx() })
    }
    withFrameNanos { }
    if (gridState.layoutInfo.visibleItemsInfo.none { it.key == item.key }) return null
    val bounds = when (item) {
        is ThumbnailGridItem.Photo -> photoBounds[item.file.handle]?.let { visible ->
            PreviewAnchorBounds(photoBounds.fullBounds(item.file.handle) ?: visible, visible)
        }
        is ThumbnailGridItem.BurstCollection -> burstBounds[item.id]?.let { visible ->
            PreviewAnchorBounds(burstBounds.fullBounds(item.id) ?: visible, visible)
        }
    } ?: return null
    return PreviewReturnTarget(item.key, bounds)
}

/** 只从当前真实可见的普通格位或折叠合集格位选择自动入队动画起点。 */
internal fun resolveAutoQueueFlightSource(
    files: List<NikonCamera.FileInfo>,
    visibleKeys: Set<Any>,
    cellBoundsByHandle: Map<Int, Rect>,
    burstBoundsById: Map<String, Rect>,
    burstIdByHandle: Map<Int, String>,
): Rect? = files.firstNotNullOfOrNull { file ->
    cellBoundsByHandle[file.handle]?.takeIf { file.handle in visibleKeys }
        ?: burstIdByHandle[file.handle]?.let { burstId ->
            burstBoundsById[burstId]?.takeIf {
                burstCollectionGridKey(burstId) in visibleKeys
            }
        }
}

/** 照片页正文只观察会改变其内容或交互的相机状态，避免 RSSI 等顶栏更新重组网格。 */
internal data class FileListCameraUiState(
    val isConnectedToCamera: Boolean,
    val connectionType: CameraConnectionType?,
    val isStaConnection: Boolean,
    val files: List<NikonCamera.FileInfo>,
    val fileRemovalRevision: Long,
    val storageIds: List<Int>,
    val isLoadingFiles: Boolean,
    val hasCompletedFileScan: Boolean,
    val effectPreviewBitmap: Bitmap?,
    val cameraManufacturer: String?,
    val cameraModel: String?,
    val effectPreviewExif: PhotoExif?,
    val effectPreviewFileName: String? = null,
)

internal fun CameraState.toFileListCameraUiState(): FileListCameraUiState =
    FileListCameraUiState(
        isConnectedToCamera = isConnectedToCamera,
        connectionType = presentationConnectionType,
        isStaConnection = presentationIsSta,
        files = files,
        fileRemovalRevision = fileRemovalRevision,
        storageIds = storageIds,
        isLoadingFiles = isLoadingFiles,
        hasCompletedFileScan = hasCompletedFileScan,
        effectPreviewBitmap = effectPreviewBitmap,
        cameraManufacturer = cameraManufacturer,
        cameraModel = cameraModel,
        effectPreviewExif = effectPreviewExif,
        effectPreviewFileName = effectPreviewFileName,
    )

/** 与网格和预览直接相关的传输状态；高频下载进度仍走独立的 activeProgress 流。 */
internal data class FileListTransferUiState(
    val tasks: List<TransferTask>,
    val taskStructureRevision: Long,
    val isTransferring: Boolean,
    val transferDirUri: String?,
    val existingExportIndex: ExportedOriginalIndex,
    val existingExportRevision: Long,
    val thumbnailColumns: Int,
    val collapseBurstPhotos: Boolean,
    val tapToPreview: Boolean,
    val hapticsEnabled: Boolean,
    val storageMode: TransferStorageMode,
    val filterExtensions: Set<String>?,
    val filterProtectedOnly: Boolean,
    val filterRatingEnabled: Boolean = false,
    val filterRating: Int? = null,
    val filterRatingDays: Int = PhotoFilterCriteria.DEFAULT_RATING_DAYS,
    val photoLoadingDays: Int = 0,
    val filterBurstOnly: Boolean,
    val filterUntransferredOnly: Boolean,
    val filterStorageSlot: Int?,
    val filterDateRange: PhotoDateRange?,
    val previewRotationQuarterTurns: Int,
    val photoEffectsEnabled: Boolean,
    val previewHistogramMode: HistogramMode,
)

internal fun TransferState.toFileListTransferUiState(): FileListTransferUiState =
    FileListTransferUiState(
        tasks = tasks,
        taskStructureRevision = taskStructureRevision,
        isTransferring = isTransferring,
        transferDirUri = transferDirUri,
        existingExportIndex = existingExportIndex,
        existingExportRevision = existingExportRevision,
        thumbnailColumns = thumbnailColumns,
        collapseBurstPhotos = collapseBurstPhotos,
        tapToPreview = tapToPreview,
        hapticsEnabled = hapticsEnabled,
        storageMode = storageMode,
        filterExtensions = filterExtensions,
        filterProtectedOnly = filterProtectedOnly,
        filterRatingEnabled = filterRatingEnabled,
        filterRating = filterRating,
        filterRatingDays = filterRatingDays,
        photoLoadingDays = photoLoadingRange.days,
        filterBurstOnly = filterBurstOnly,
        filterUntransferredOnly = filterUntransferredOnly,
        filterStorageSlot = filterStorageSlot,
        filterDateRange = filterDateRange,
        previewRotationQuarterTurns = previewRotationQuarterTurns,
        photoEffectsEnabled = photoEffectsEnabled,
        previewHistogramMode = previewHistogramMode,
    )

internal data class FileListSignalUiState(
    val rssi: Int?,
    val connected: Boolean,
    val connectionType: CameraConnectionType?,
    val staMode: Boolean,
)

internal fun CameraState.toFileListSignalUiState(): FileListSignalUiState =
    FileListSignalUiState(
        rssi = wifiRssi,
        connected = isConnectedToCamera,
        connectionType = presentationConnectionType,
        staMode = presentationIsSta,
    )

/** 一段真实连拍。它只描述检测结果；是否折成虚拟卡位由列表设置决定。 */
internal data class BurstPhotoGroup(
    val id: String,
    val files: List<NikonCamera.FileInfo>
)

/** LazyGrid 的展示层条目；合集卡不是相机文件，使用独立类型避免混入照片语义。 */
internal sealed interface ThumbnailGridItem {
    val key: Any

    data class Photo(
        val file: NikonCamera.FileInfo,
        val burstId: String? = null
    ) : ThumbnailGridItem {
        override val key: Any = file.handle
    }

    data class BurstCollection(
        val id: String,
        val files: List<NikonCamera.FileInfo>
    ) : ThumbnailGridItem {
        override val key: Any = burstCollectionGridKey(id)
    }
}

internal val ThumbnailGridItem.reuseContentType: String
    get() = when (this) {
        is ThumbnailGridItem.Photo -> "photo"
        is ThumbnailGridItem.BurstCollection -> "burst_collection"
    }

internal fun buildLatestTaskIndexByHandle(tasks: List<TransferTask>): Map<Int, Int> = buildMap {
    tasks.forEachIndexed { index, task -> put(task.file.handle, index) }
}

internal fun buildBackupRowByHandle(
    files: List<NikonCamera.FileInfo>,
): Map<Int, NikonCamera.FileInfo> {
    var map: HashMap<Int, NikonCamera.FileInfo>? = null
    files.forEach { row ->
        if (row.backupCopies.isNotEmpty()) {
            val target = map ?: HashMap<Int, NikonCamera.FileInfo>().also { map = it }
            row.backupCopies.forEach { copy ->
                if (copy.handle != row.handle) target[copy.handle] = row
            }
        }
    }
    return map ?: emptyMap()
}

internal fun latestQueueTaskForPreviewFile(
    file: NikonCamera.FileInfo,
    backupRowByHandle: Map<Int, NikonCamera.FileInfo>,
    queuedIndexByHandle: Map<Int, Int>,
    tasks: List<TransferTask>,
): TransferTask? {
    val canonicalHandle = backupRowByHandle[file.handle]?.handle ?: file.handle
    val direct = queuedIndexByHandle[file.handle]
    val canonical = if (canonicalHandle != file.handle) queuedIndexByHandle[canonicalHandle] else null
    val index = when {
        direct == null -> canonical
        canonical == null -> direct
        else -> maxOf(direct, canonical)
    }
    return index?.let(tasks::getOrNull)
        ?.takeIf { it.file.handle == file.handle || it.file.handle == canonicalHandle }
}

internal fun exportedHandlesForUntransferredFilter(
    files: List<NikonCamera.FileInfo>,
    index: ExportedOriginalIndex,
    organizeTransfersByDate: Boolean,
    enabled: Boolean,
): Set<Int> = exportedHandlesForUntransferredFilter(
    files, index,
    if (organizeTransfersByDate) TransferStorageMode.BY_DAY else TransferStorageMode.UNIFIED,
    enabled,
)

internal fun exportedHandlesForUntransferredFilter(
    files: List<NikonCamera.FileInfo>,
    index: ExportedOriginalIndex,
    storageMode: TransferStorageMode,
    enabled: Boolean,
): Set<Int> = if (enabled) {
    files.asSequence()
        .filter { file ->
            isTransferredOriginal(file, index, storageMode)
        }
        .mapTo(HashSet()) { it.handle }
} else {
    emptySet()
}

/** 展开后的队列胶囊内容；入口图标由主题按钮独立绘制。 */
internal enum class PillMode { DONE, PAUSED, GENERATING, COUNTING }

/** Right-bottom queue control and the compact paused pill deliberately share one vector. */
internal val TransferQueuePauseIcon = Icons.Default.Pause

internal fun queuePillMode(
    downloadRemaining: Int,
    generationRemaining: Int,
    paused: Boolean = false,
): PillMode = when {
    paused && downloadRemaining > 0 -> PillMode.PAUSED
    downloadRemaining > 0 -> PillMode.COUNTING
    generationRemaining > 0 -> PillMode.GENERATING
    else -> PillMode.DONE
}

/**
 * 队列胶囊可安全共用宽度的文本类别。同单位、同整数位数的速度在 tnum 下等宽；
 * 单位、速度整数位数或计数位数变化时必须重新测量，不能沿用此前的最大宽度。
 */
internal data class QueuePillWidthKey(
    val mode: PillMode,
    val speedUnit: String?,
    val speedIntegerDigits: Int,
    val countDigits: Int,
)

internal fun queuePillWidthKey(
    mode: PillMode,
    speedText: String?,
    count: Int,
): QueuePillWidthKey {
    if (mode != PillMode.COUNTING && mode != PillMode.PAUSED) {
        return QueuePillWidthKey(mode, speedUnit = null, speedIntegerDigits = 0, countDigits = 0)
    }
    val numericPart = speedText?.substringBefore(' ')
    return QueuePillWidthKey(
        mode = mode,
        speedUnit = speedText?.substringAfter(' ', missingDelimiterValue = ""),
        speedIntegerDigits = numericPart?.substringBefore('.')?.length ?: 0,
        countDigits = count.coerceAtLeast(0).toString().length,
    )
}

internal fun queuePillDisplayRemaining(actualRemaining: Int, heldCount: Int): Int {
    val actual = actualRemaining.coerceAtLeast(0)
    // The real queue is updated as soon as a card is tapped, while heldCount represents cards
    // that have not reached the queue pill yet. Keep displaying the number that has actually
    // landed, including zero. Falling back to the real count at zero makes overlapping flights
    // jump 2 -> 1 -> 2 as the first and second holds are released independently.
    return (actual - heldCount.coerceAtLeast(0)).coerceAtLeast(0)
}

internal fun queuePillAllRemainingTasksAreInFlight(
    actualRemaining: Int,
    heldCount: Int,
): Boolean = actualRemaining > 0 &&
    heldCount > 0 &&
    queuePillDisplayRemaining(actualRemaining, heldCount) == 0

internal enum class QueueExecutionControl { START, PAUSE }

internal fun queueExecutionControl(
    isTransferring: Boolean,
    waitingCount: Int,
): QueueExecutionControl? = when {
    isTransferring -> QueueExecutionControl.PAUSE
    waitingCount > 0 -> QueueExecutionControl.START
    else -> null
}

/** 队列入口收起为普通按钮时使用固定材质种子，保证木纹/金属微纹在重组后保持一致。 */
private const val QUEUE_ENTRY_BUTTON_TEXTURE_SEED = 0x2A71E001
internal val AlbumQueueEndPadding = 12.dp
private const val REMOTE_BUSY_VISUAL_DELAY_MS = 180L
private val FileGridSidePadding = AppContentGutter
private val THUMBNAIL_THEME_BORDER_WIDTH = 0.75.dp
private val TOP_BAR_COMPACT_BUTTON_MIN_WIDTH = 40.dp

// 缩略图后台填充没有任何窗口/视口参数：未传输=从新到旧全量填充；传输中=完全停止。
// 填充逻辑住在 CameraViewModel.startThumbnailFill（与页面无关）。

// 主筛选与日期编辑共用宽度：标准内容宽 272dp，类型最多五列，标记三列。
// 评级右侧固定容纳五颗星，左侧吸收窄屏差额；开关和切页都不改变面板宽度。
private val FILTER_PANEL_MAX_WIDTH = 300.dp
private val FILTER_PANEL_SCREEN_MARGIN = AppContentGutter
private val FILTER_PANEL_CONTENT_PADDING = 14.dp
private val FILTER_CONTROL_GAP = 8.dp
private val FILTER_COMPACT_CONTROL_HEIGHT = 34.dp
private val FILTER_RATING_CONTROLS_WIDTH = (30.dp * 5) + (1.dp * 4)
private val DATE_FILTER_WHEEL_HEIGHT = 50.dp

// 有彩色角标底（白字）的类型：其余走灰底灰字。提到顶层，避免每个格子每次重组都新建集合。
private val TYPE_BADGE_COLORED_EXTS = setOf(".jpg", ".nef", ".mov", ".mp4")

// 回到顶部：翻过多少条目（含分组头）才算"够深"。
private const val BACK_TO_TOP_MIN_INDEX = 30

/** 正在播放收合动画的分组：[date] + 保留参与动画的前 [keep] 个格子（收起瞬间可见的那部分）。 */
private data class CollapsingGroup(val date: String, val keep: Int)

private const val BURST_REFLOW_DURATION_MS = 300
private const val BURST_MEMBER_ENTER_DURATION_MS = 180
private const val BURST_MEMBER_EXIT_DURATION_MS = 150

/**
 * 手风琴收合：按 [progress]（1→0）缩减条目报告给布局的高度（内容顶部对齐、超出裁掉），
 * 绘制时同步淡出。高度变化是逐帧真实布局，下方内容随之连续上移——不经过条目位移
 * 动画器，不存在"移出屏幕的条目在边缘悬停"的框架问题。
 * 列表页分组收合与队列页卡片移除共用（包内共享）。
 */
internal fun Modifier.collapseHeight(clip: Boolean = true, progress: () -> Float): Modifier =
    then(if (clip) Modifier.clipToBounds() else Modifier).layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val p = progress().coerceIn(0f, 1f)
        layout(placeable.width, (placeable.height * p).roundToInt()) {
            placeable.placeRelativeWithLayer(0, 0) { alpha = p }
        }
    }

/** 从 Compose 的 Context 逐层向上找到宿主 Activity（用于返回键退出应用等窗口操作）。 */
internal fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

fun groupFilesByDate(files: List<NikonCamera.FileInfo>): List<FileGroup> {
    val grouped = files.groupBy { it.captureDate?.take(8) ?: UNKNOWN_DATE_KEY }
    return grouped.map { (date, groupFiles) ->
        FileGroup(date = date, files = groupFiles.sortedByDescending { it.captureDate ?: "" })
    }.sortedByDescending { it.date }
}

@Composable
fun FileListScreen(
    cameraViewModel: CameraViewModel,
    transferViewModel: TransferViewModel,
    queueTargetBounds: Rect?,
    onQueueFlightStarted: (Int) -> Unit,
    onQueueFlightFinished: (Int) -> Unit,
    onQueueFlightsCancelled: (Int) -> Unit,
    onQueueFlightCaught: () -> Unit,
    autoQueueFlightRequest: AutoQueueFlightRequest? = null,
    onAutoQueueFlightConsumed: (Long) -> Unit = {},
    onPreviewVisibilityChanged: (Boolean) -> Unit,
    topControlsAlpha: () -> Float = { 1f },
    backHandlerEnabled: Boolean,
    onRequestExitConfirmation: () -> Unit,
    onNavigateToRemote: () -> Unit
) {
    val state by remember(cameraViewModel) {
        cameraViewModel.state
            .map(CameraState::toFileListCameraUiState)
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = cameraViewModel.state.value.toFileListCameraUiState(),
    )
    val transferState by remember(transferViewModel) {
        transferViewModel.state
            .map(TransferState::toFileListTransferUiState)
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = transferViewModel.state.value.toFileListTransferUiState(),
    )
    // Only the rating scan uses this readiness. Background thumbnail batches must not
    // recompose the whole page while ratings are off; enabling collects the current values.
    val recentThumbnailReadyDays = if (transferState.filterRatingEnabled) {
        cameraViewModel.recentThumbnailReadyDays.collectAsStateWithLifecycle().value
    } else cameraViewModel.recentThumbnailReadyDays.value
    val appliedPhotoLoadingDays = if (transferState.filterRatingEnabled) {
        cameraViewModel.appliedPhotoLoadingDays.collectAsStateWithLifecycle().value
    } else cameraViewModel.appliedPhotoLoadingDays.value
    val gpsContext = LocalContext.current
    val gpsBlockedByAp = state.isConnectedToCamera &&
        state.connectionType == CameraConnectionType.WIFI &&
        !state.isStaConnection
    LaunchedEffect(gpsBlockedByAp) {
        NikonGpsService.setApModeBlocked(gpsContext, gpsBlockedByAp)
    }
    val cameraCatalog = rememberPhotoCatalogPresentation(
        files = state.files,
        connected = state.isConnectedToCamera,
        catalogReady = state.isConnectedToCamera && state.hasCompletedFileScan && !state.isLoadingFiles,
        removalRevision = state.fileRemovalRevision,
    )
    val presentedCameraFiles = cameraCatalog.files
    val cameraCatalogReflowActive = cameraCatalog.motionActive
    val cameraCatalogAffectedDates = cameraCatalog.affectedDates
    // The catalog remains complete for transfer/rating bookkeeping, while the visible grid and
    // its rating source snapshot honor the user's newest actual-shooting-day boundary.
    val photoLoadingRange = remember(presentedCameraFiles, transferState.photoLoadingDays) {
        newestCaptureDaysRange(presentedCameraFiles, transferState.photoLoadingDays)
    }
    val displayedCameraFiles = remember(presentedCameraFiles, photoLoadingRange) {
        if (photoLoadingRange == null) presentedCameraFiles else presentedCameraFiles.filter { file ->
            file.captureDate == null || photoLoadingRange.containsCaptureDate(file.captureDate)
        }
    }
    val colors = AppTheme.colors
    // 设置以轻量面板呈现（点击左上角 "Z传" 打开），不再跳转独立页面。
    var showSettings by remember { mutableStateOf(false) }
    var transferDirectoryAttention by remember { mutableStateOf(false) }
    // 双 Z 标按钮在根坐标系中的边界：设置面板贴其下缘展开（下拉弹窗），并以其中心为动画原点。
    var zAnchor by remember { mutableStateOf<Rect?>(null) }
    // 高级版烟花彩蛋：设置面板里的"高级版"徽标点击时在本页放烟花（与连接页共用实现）。
    val fireworks = rememberFireworksState()
    // "整组吸入"动画：飞行中的卡片摞可并发多摞；终点、押扣和胶囊接住回弹
    // 由照片页与传输页共同的顶部队列控件持有，切页不会重建胶囊。
    val queueFlights = remember { mutableStateListOf<QueueFlight>() }
    var nextFlightId by remember { mutableStateOf(0L) }
    // 根坐标每次布局直接写普通容器；只有首次可用时发布一次状态，避免页面滑动转场期间
    // boundsInRoot 的位置变化反复重组整张照片页。
    val pageBoundsRef = remember { arrayOfNulls<Rect>(1) }
    var pageLayoutReady by remember { mutableStateOf(false) }
    val latestQueueFlightsCancelled by rememberUpdatedState(onQueueFlightsCancelled)
    DisposableEffect(queueFlights) {
        onDispose {
            val abandonedCount = queueFlights.sumOf { flight ->
                if (flight.holdsQueueCount) flight.count else 0
            }
            if (abandonedCount > 0) latestQueueFlightsCancelled(abandonedCount)
        }
    }
    // 只登记布局坐标引用，点击/预览/入队时才求根坐标，避免每帧给全部格子做坐标转换。
    // 非快照容器不触发重组；格子离开组合时主动删除，容量只随组合项数量增长。
    val cellBoundsRegistry = remember { VisibleItemBoundsRegistry<Int>() }
    // 折叠连拍是虚拟格位，没有单个 handle 的 ThumbnailCell；单独按稳定 burst id 记录，
    // 自动传输才能在合集确实可见时从合集本身起飞，而不是误用“屏外新增”的顶部起点。
    val burstBoundsRegistry = remember { VisibleItemBoundsRegistry<String>() }
    // 类型筛选下拉：开关 + 筛选按钮在根坐标系中的边界（面板贴其下缘展开）。
    var showFilter by remember { mutableStateOf(false) }
    var filterAnchor by remember { mutableStateOf<Rect?>(null) }
    // 网格滚动状态提升到页面层供回顶按钮使用，但不能跨“列表被连接流程清空”保留。
    // 用空/非空作为状态槽身份：新连接的第一批照片会自然拿到全新的 0 位置状态；
    // 普通重组、继续分批加载以及离开子页面再返回都仍复用当前状态。
    val gridState = key(presentedCameraFiles.isEmpty() && !cameraCatalogReflowActive) {
        rememberLazyGridState()
    }
    val scrollScope = rememberCoroutineScope()
    val previewDensity = LocalDensity.current
    // 提升到页面层：关闭预览前需要用同一份折叠状态定位照片所在的真实 LazyGrid 下标。
    val collapsedDates = remember { mutableStateMapOf<String, Boolean>() }
    val atTop by remember(gridState) {
        derivedStateOf {
            gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset < 8
        }
    }
    // 监看入口离开顶部后缩进左侧；用户点开后保持完整，继续滚动或回到顶部时重置手动状态。
    var remoteExpandedAwayFromTop by remember { mutableStateOf(false) }
    // Each list entry offers one reminder; V2 preferences reset the old campaign once.
    var remoteIntroHandledForEntry by rememberSaveable { mutableStateOf(false) }
    var remoteIntroExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!remoteIntroHandledForEntry && transferViewModel.shouldShowRemoteEntryIntro()) {
            delay(800)
            // A click during the delay permanently cancels this and future reminders.
            if (!transferViewModel.shouldShowRemoteEntryIntro()) return@LaunchedEffect
            remoteIntroHandledForEntry = true
            transferViewModel.recordRemoteEntryIntroPlayed()
            remoteIntroExpanded = true
            delay(4000)
            remoteIntroExpanded = false
        }
    }
    LaunchedEffect(gridState) {
        // Observe scroll starts/stops outside composition: they must not recompose the
        // whole photo page just to update these small entry controls.
        snapshotFlow { atTop to gridState.isScrollInProgress }
            .collect { (isAtTop, isScrolling) ->
                if (isAtTop) {
                    remoteExpandedAwayFromTop = false
                } else if (isScrolling) {
                    // 首次提示也必须服从真实滚动：一旦离开顶部，立即恢复贴边收起态。
                    remoteIntroExpanded = false
                    remoteExpandedAwayFromTop = false
                }
            }
    }
    // 回到顶部按钮的可见性：翻得够深 + 正向顶部方向滚动才出现；往深处翻/接近顶部
    // 立即隐藏；停止滚动一段时间后自动隐藏——静止画面上没有按钮，误触窗口极小。
    var showBackTop by remember { mutableStateOf(false) }
    // 点击回顶后的程序化滚动本身也是"向顶部移动"，会把按钮再次触发出来闪一下——
    // 返回期间抑制显示。
    var returningToTop by remember { mutableStateOf(false) }
    LaunchedEffect(gridState) {
        var lastIndex = gridState.firstVisibleItemIndex
        var lastOffset = gridState.firstVisibleItemScrollOffset
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                val towardTop = index < lastIndex ||
                        (index == lastIndex && offset < lastOffset - 4)
                val towardBottom = index > lastIndex ||
                        (index == lastIndex && offset > lastOffset + 4)
                val deep = index >= BACK_TO_TOP_MIN_INDEX
                when {
                    towardTop && deep && !returningToTop -> showBackTop = true
                    towardBottom || !deep -> showBackTop = false
                }
                if ((towardTop || towardBottom) && !(index == 0 && offset < 8)) {
                    remoteExpandedAwayFromTop = false
                }
                lastIndex = index
                lastOffset = offset
            }
    }
    LaunchedEffect(gridState) {
        snapshotFlow { showBackTop && !gridState.isScrollInProgress }
            .collectLatest { shouldHideAfterIdle ->
                if (shouldHideAfterIdle) {
                    delay(1800)
                    showBackTop = false
                }
            }
    }

    // 底部玻璃提示条（通用）：退出确认、"相机未连接"等复用，替代系统 Toast。
    // hintText 在淡出期间保留，避免退场动画里文字先消失；nonce 保证连续触发重启计时。
    var hintText by remember { mutableStateOf("") }
    var hintVisible by remember { mutableStateOf(false) }
    var hintNonce by remember { mutableStateOf(0) }
    val showHint: (String) -> Unit = { text ->
        hintText = text
        hintVisible = true
        hintNonce++
    }
    LaunchedEffect(hintNonce) {
        if (hintVisible) {
            delay(1800)
            hintVisible = false
        }
    }
    // 断开时点击缩略图/整组按钮：信号按钮放大缩回强调一下，配合提示条指向"病因"。
    var signalPulse by remember { mutableStateOf(0) }
    val notConnectedHint = stringResource(R.string.camera_not_connected)
    val transferDirectoryRequiredHint = stringResource(R.string.transfer_directory_required_hint)
    // 免费版监看时长用完的引导（指向设置里的"高级版"入口），轻提示不打断。
    val remoteEndedHint = stringResource(R.string.remote_trial_ended)
    // 带参数的文案组合期取不到,回调/协程里经 context.getString 现取;返回键退出也用它。
    val context = LocalContext.current
    val requestTransferDirectory: () -> Unit = {
        transferDirectoryAttention = true
        showSettings = true
        showHint(transferDirectoryRequiredHint)
    }

    // 监看时长归零自动退回本页:落地后弹提示气泡（监看页已消失，提示只能显示在这里）。
    // 本页在去监看页时离开组合、返回时重新进入，LaunchedEffect(Unit) 恰好每次落地都跑。
    LaunchedEffect(Unit) {
        if (RemoteTrialNotice.pending) {
            RemoteTrialNotice.pending = false
            showHint(remoteEndedHint)
        }
    }

    // 额度预警:订阅"传输完成计数"流,每完成一个(+1 之后)在临近上限时提示最新剩余——
    // 提示与计数同源,失败/跳过不触发。drop(1) 跳过订阅时的当前值,只对新完成反应。
    LaunchedEffect(Unit) {
        LicenseManager.quotaLeft.drop(1).collect { left ->
            if (left in 1..5) {
                showHint(
                    context.getString(
                        R.string.quota_left_hint,
                        left, LicenseManager.FREE_DAILY_TRANSFER_LIMIT
                    )
                )
            }
        }
    }

    // 照片列表是连接成功后的主工作页：系统返回不能走 NavHost 默认 popBackStack，
    // 否则会把用户带回连接页。这里必须保留页内拦截，并复用宿主的全局二次退出确认；
    // 队列页打开时交给 TransferScreen，筛选/预览等更深层的 BackHandler 仍优先消费。
    BackHandler(
        enabled = backHandlerEnabled,
        onBack = onRequestExitConfirmation,
    )
    // 筛选浮层的返回键收起由 FilterOverlay 内部（AnchorPopup 的 BackHandler）处理。

    val metrics = LocalAdaptiveLayoutMetrics.current
    val effectiveColumns = metrics.effectivePhotoColumns(transferState.thumbnailColumns)
    var lastLayoutSize by remember { mutableStateOf(metrics.width to metrics.height) }
    LaunchedEffect(metrics.width, metrics.height) {
        val nextSize = metrics.width to metrics.height
        if (nextSize != lastLayoutSize) {
            lastLayoutSize = nextSize
            if (queueFlights.isNotEmpty()) {
                val cancelledCount = queueFlights.sumOf { if (it.holdsQueueCount) it.count else 0 }
                queueFlights.clear()
                if (cancelledCount > 0) latestQueueFlightsCancelled(cancelledCount)
            }
        }
    }
    val topInset = metrics.topBarTopPadding(0.dp)
    val listInsets = landscapeControlInsets()
    val sidePadding = listInsets.asPaddingValues()
    val layoutDirection = LocalLayoutDirection.current
    val bottomInset = WindowInsets.navigationControls.asPaddingValues().calculateBottomPadding()
    // 列表内容内边距：顶部让出状态栏 + 悬浮控件高度；底部让出导航栏。内容本身 edge-to-edge。
    val listPadding = PaddingValues(
        start = sidePadding.calculateStartPadding(layoutDirection) + FileGridSidePadding,
        end = sidePadding.calculateEndPadding(layoutDirection) + FileGridSidePadding,
        top = topInset + 54.dp,
        bottom = bottomInset + 12.dp
    )

    // 筛选不修改原始 state.files；星级按需补读文件头，其余条件均为本地过滤。
    // 预览翻页/分组/网格全部基于过滤后的数据，自然一致。
    //（曾有"横竖构图"筛选,已摘除:ObjectInfo 的宽高是传感器原生方向,竖拍的方向
    // 只在 EXIF Orientation 里且依赖机内"自动旋转图像"设置——ObjectInfo 这条路
    // 判不出构图。将来若做,走 EXIF 头懒采集 + 磁盘缓存,可顺带修显示旋转。）
    val filterExts = transferState.filterExtensions
    var previewIndex by remember { mutableStateOf<Int?>(null) }
    val filterRating = transferState.filterRating
    val filterRatingEnabled = transferState.filterRatingEnabled
    val filterRatingDays = transferState.filterRatingDays
    val photoLoadingDays = transferState.photoLoadingDays
    val ratingScan = rememberPhotoRatings(
        cameraViewModel.getCamera().takeIf { state.isConnectedToCamera },
        filterRatingEnabled, state.files, paused = transferState.isTransferring || previewIndex != null,
        useObjectRating = state.connectionType == CameraConnectionType.USB || !state.isStaConnection,
        staConnection = state.isStaConnection,
        listLoading = state.isLoadingFiles,
        hasCompletedFileScan = state.hasCompletedFileScan,
        recentThumbnailReadyDays = recentThumbnailReadyDays,
        ratingDays = filterRatingDays,
        photoLoadingDays = photoLoadingDays,
        appliedPhotoLoadingDays = appliedPhotoLoadingDays)
    // Nikon STA does not expose a reliable protection value. Keep the existing AP/USB
    // protection filter intact, but do not apply a stale persisted value while in STA.
    val showProtectionFilter = !state.isStaConnection
    val filterProtected = showProtectionFilter && transferState.filterProtectedOnly
    val filterBurst = transferState.filterBurstOnly
    val filterUntransferred = transferState.filterUntransferredOnly
    val filterStorageSlot = transferState.filterStorageSlot
    val filterDateRange = transferState.filterDateRange
    val storageIdBySlot = remember(state.storageIds) { storageIdsBySlot(state.storageIds) }
    val visibleStorageSlots = remember(storageIdBySlot) {
        storageFilterSlots(storageIdBySlot.keys)
    }
    val selectedStorageIds = filterStorageSlot?.let(storageIdBySlot::get)
    val filterCriteria = remember(
        filterExts,
        filterRating,
        filterRatingEnabled,
        filterRatingDays,
        filterProtected,
        filterBurst,
        filterUntransferred,
        filterStorageSlot,
        filterDateRange,
    ) {
        PhotoFilterCriteria(
            extensions = filterExts,
            protectedOnly = filterProtected,
            ratingEnabled = filterRatingEnabled,
            rating = filterRating,
            ratingDays = filterRatingDays,
            burstOnly = filterBurst,
            untransferredOnly = filterUntransferred,
            storageSlot = filterStorageSlot,
            dateRange = filterDateRange,
        )
    }
    // Protection filtering is unavailable in STA, but its AP/USB preference must survive a
    // temporary STA session so switching modes does not silently erase the user's setting.
    fun criteriaForPersistence(criteria: PhotoFilterCriteria): PhotoFilterCriteria =
        if (state.isStaConnection) {
            // A reset can precede recomposition; never restore the pre-reset hidden preference.
            criteria.copy(protectedOnly = transferViewModel.state.value.filterProtectedOnly)
        } else {
            criteria
        }
    // Turning on the rating loader alone must not filter or re-layout the photo grid.
    // Only a concrete star value is a visible list filter.
    val filterActive = filterRating != null || filterExts != null || filterProtected || filterBurst ||
        filterUntransferred || filterStorageSlot != null || filterDateRange != null

    // 设备上实际存在的类型（从未过滤的原始列表提取，供下拉选项自动生成）。
    val availableExts = remember(displayedCameraFiles) {
        displayedCameraFiles.asSequence().map { it.extension }.distinct().sorted().toList()
    }
    // 扫描途中保留当前选择；完整扫描后只有确认存在双卡才允许卡槽筛选。
    // 单卡时筛选没有意义，归回“全部”也能保证入口按钮不会卡在激活状态。
    LaunchedEffect(state.hasCompletedFileScan, state.isLoadingFiles, visibleStorageSlots, availableExts, filterCriteria) {
        val normalized = normalizeStorageSlotFilter(
            selectedSlot = filterStorageSlot,
            availableSlots = visibleStorageSlots,
            hasCompletedFileScan = state.hasCompletedFileScan,
        )
        val normalizedExts = filterExts?.takeIf { selected ->
            selected.isNotEmpty() && (
                !state.hasCompletedFileScan || state.isLoadingFiles ||
                    selected.any { it in availableExts }
                )
        }
        if (normalized != filterStorageSlot || normalizedExts != filterExts) {
            // 清除/编辑可能已经更新 ViewModel，但尚未触发本层重组；不能用旧快照
            // 归一化后把日期、星级等条件写回。此检查到提交之间没有挂起点。
            val current = transferViewModel.state.value
            if (current.filterExtensions != filterExts ||
                current.filterProtectedOnly != transferState.filterProtectedOnly ||
                current.filterRatingEnabled != filterRatingEnabled ||
                current.filterRating != filterRating ||
                current.filterRatingDays != filterRatingDays ||
                current.filterBurstOnly != filterBurst ||
                current.filterUntransferredOnly != filterUntransferred ||
                current.filterStorageSlot != filterStorageSlot ||
                current.filterDateRange != filterDateRange
            ) return@LaunchedEffect
            transferViewModel.setFilters(criteriaForPersistence(filterCriteria.copy(
                storageSlot = normalized,
                extensions = normalizedExts,
            )))
        }
    }
    // 筛选确定后的级联入场（复用分组展开的入场动画）：tick 每次确定递增（重播存量格子）,
    // window 开 600ms（窗口内组成的格子播入场,之后滚动进入的不播——与 recentlyExpanded 同构）。
    var filterRevealTick by remember { mutableStateOf(0) }
    var filterRevealWindow by remember { mutableStateOf(false) }
    LaunchedEffect(filterRevealTick) {
        if (filterRevealTick > 0) {
            delay(600)
            filterRevealWindow = false
        }
    }
    // 连拍检测基于原始列表，只在文件列表变化时重算。角标、筛选和合集都共享这一份
    // 结果，避免三个功能对“哪些照片属于连拍”产生分歧。
    val burstGroups = remember(displayedCameraFiles) {
        computeBurstGroups(displayedCameraFiles)
    }
    val burstIdByHandle = remember(burstGroups) {
        buildMap {
            burstGroups.forEach { group ->
                group.files.forEach { file ->
                    put(file.handle, group.id)
                    file.backupCopies.forEach { copy -> put(copy.handle, group.id) }
                }
            }
        }
    }
    // This index is immutable after construction; its key view serves every membership check.
    val burstHandles = remember(burstIdByHandle) { burstIdByHandle.keys }
    // 已传对号与“未传输”筛选必须共用这一个判定，避免界面同时出现
    // “带对号却仍在未传输列表”的自相矛盾。
    val exportedHandlesForFilter: Set<Int> = remember(
        presentedCameraFiles,
        transferState.existingExportIndex,
        transferState.existingExportRevision,
        transferState.storageMode,
        filterUntransferred,
    ) {
        exportedHandlesForUntransferredFilter(
            files = presentedCameraFiles,
            index = transferState.existingExportIndex,
            storageMode = transferState.storageMode,
            enabled = filterUntransferred,
        )
    }
    // “未传输”筛选下，本次队列刚完成的照片先留在网格中播放单格退场，再真正加入过滤集合。
    // 导出目录扫描发现的历史文件不需要动画，仍然同步过滤，避免列表初次加载时闪现旧照片。
    val animatedExportCandidates = remember(transferState.tasks, filterUntransferred) {
        if (filterUntransferred) {
            transferState.tasks.asSequence()
                .filter {
                    it.status == TransferStatus.WAITING ||
                        it.status == TransferStatus.TRANSFERING ||
                        it.status == TransferStatus.COMPLETED
                }
                .mapTo(HashSet()) { it.file.handle }
        } else {
            emptySet()
        }
    }
    var finishedExportExitHandles by remember(filterUntransferred) {
        mutableStateOf(exportedHandlesForFilter.intersect(animatedExportCandidates))
    }
    val exitingExportHandles = remember { mutableStateMapOf<Int, Unit>() }
    var exportReflowActive by remember { mutableStateOf(false) }
    var exportReflowTick by remember { mutableStateOf(0) }
    val filteredExportHandles = remember(
        exportedHandlesForFilter,
        animatedExportCandidates,
        finishedExportExitHandles
    ) {
        if (filterUntransferred) {
            (exportedHandlesForFilter - animatedExportCandidates) + finishedExportExitHandles
        } else {
            emptySet()
        }
    }

    LaunchedEffect(exportedHandlesForFilter, animatedExportCandidates, filterUntransferred) {
        finishedExportExitHandles = finishedExportExitHandles.intersect(exportedHandlesForFilter)
        exitingExportHandles.keys
            .filterNot { it in exportedHandlesForFilter }
            .forEach(exitingExportHandles::remove)

        if (!filterUntransferred) {
            // 筛选未开启时没有退场语义，也不保留任何已传 handle 集合。
            exitingExportHandles.clear()
            finishedExportExitHandles = emptySet()
            exportReflowActive = false
        } else {
            val newlyExported = exportedHandlesForFilter
                .intersect(animatedExportCandidates)
                .minus(finishedExportExitHandles)
                .minus(exitingExportHandles.keys)
            if (newlyExported.isNotEmpty()) {
                newlyExported.forEach { exitingExportHandles[it] = Unit }
                // 在条目真正移除前启用 placement modifier，让 LazyGrid 已经持有旧位置。
                exportReflowActive = true
            }
        }
    }
    LaunchedEffect(exportReflowTick) {
        if (exportReflowTick > 0) {
            delay(320)
            if (exitingExportHandles.isEmpty()) exportReflowActive = false
        }
    }
    // 分组 / 扁平列表（供长按预览翻页）/ 传输忙碌（缩略图让路）——提到顶层，供内容区与预览层共用。
    val matchingRatingHandles = remember(filterRating, ratingScan.values) {
        if (filterRating == null) emptySet() else ratingScan.values.asSequence()
            .filter { it.value == filterRating }
            .mapTo(HashSet()) { it.key }
    }
    val groups = remember(
        displayedCameraFiles, filterExts, filterProtected, filterBurst, filterUntransferred,
        filterRating, matchingRatingHandles,
        filterStorageSlot, selectedStorageIds, filterDateRange,
        burstHandles, filteredExportHandles
    ) {
        val files = displayedCameraFiles.asSequence()
            .filter { filterExts == null || it.extension in filterExts }
            .filter { filterRating == null || it.handle in matchingRatingHandles }
            .filter { !filterProtected || it.isProtected }
            .filter { !filterBurst || it.handle in burstHandles }
            .filter { !filterUntransferred || it.handle !in filteredExportHandles }
            .filter { file ->
                filterStorageSlot == null ||
                    selectedStorageIds?.any { storageId -> storageId in file.storageIds } == true
            }
            .filter { filterDateRange == null || filterDateRange.containsCaptureDate(it.captureDate) }
            .toList()
        groupFilesByDate(files)
    }
    LaunchedEffect(presentedCameraFiles) {
        // Filters temporarily hide complete date groups; that must not erase the user's collapsed
        // choices. Only camera rows actually disappearing make a remembered date stale.
        if (collapsedDates.isEmpty()) return@LaunchedEffect
        val validDates = presentedCameraFiles
            .mapTo(HashSet()) { it.captureDate?.take(8) ?: UNKNOWN_DATE_KEY }
        collapsedDates.keys
            .filterNot { it in validDates }
            .forEach(collapsedDates::remove)
    }
    // 列表与预览共享同一份“合集是否展开”状态。预览页主动展开后，关闭预览仍能看到
    // 底层列表已展开；反之亦然。合集关闭设置时，模型退化为原来的纯照片序列。
    val expandedBurstCollections = remember { mutableStateMapOf<String, Boolean>() }
    // Only burst-id reconciliation reads this history; a plain holder avoids a redundant
    // recomposition after recording the latest groups.
    val previousBurstGroups = remember { arrayOf(burstGroups) }
    val requestedExpandedBurstIds by remember {
        derivedStateOf { expandedBurstCollections.keys.toSet() }
    }
    val expandedBurstIds = remember(
        transferState.collapseBurstPhotos,
        burstGroups,
        requestedExpandedBurstIds,
    ) {
        if (transferState.collapseBurstPhotos) {
            reconciledExpandedBurstIds(
                previousGroups = previousBurstGroups[0],
                currentGroups = burstGroups,
                expandedIds = requestedExpandedBurstIds,
            )
        } else {
            emptySet()
        }
    }
    LaunchedEffect(transferState.collapseBurstPhotos, burstGroups, expandedBurstIds) {
        expandedBurstCollections.keys
            .filterNot { it in expandedBurstIds }
            .forEach(expandedBurstCollections::remove)
        expandedBurstIds
            .filterNot { expandedBurstCollections[it] == true }
            .forEach { id -> expandedBurstCollections[id] = true }
        previousBurstGroups[0] = burstGroups
    }
    // 该状态表只保存 true，收起时直接 remove；无需再构造 filterValues 视图。
    // 只用一个轻量身份对象追踪“底层展示模型是否还是打开预览时那一版”；真正的预览
    // 分页列表仅在长按发生时构建，避免每次连拍展开都为尚未打开的预览额外扫描全表。
    val previewSourceIdentity = remember(
        groups, burstIdByHandle, transferState.collapseBurstPhotos, expandedBurstIds, filterStorageSlot, selectedStorageIds
    ) { Any() }
    val currentPreviewSourceIdentity by rememberUpdatedState(previewSourceIdentity)
    // 只有实际传输会占用相机通道；暂停后的 WAITING 队列不影响监看入口。
    val transfersBusy = transferState.isTransferring
    // 队列限制即时生效；视觉压暗稍后确认，过滤瞬时传输产生的单帧闪烁。
    var transfersBusyVisual by remember { mutableStateOf(false) }
    LaunchedEffect(transfersBusy) {
        if (transfersBusy) {
            delay(REMOTE_BUSY_VISUAL_DELAY_MS)
            transfersBusyVisual = true
        } else {
            transfersBusyVisual = false
        }
    }
    // 触感反馈（开关在设置里，默认开）。
    val haptics = rememberHaptics(transferState.hapticsEnabled)

    // 长按预览：全屏翻页 + 从被长按格子的位置放大展开。
    // Every explicit open owns a new pager/cache/gesture lifetime, including close→open races.
    var previewSessionId by remember { mutableStateOf(0L) }
    val latestPreviewVisibilityChanged by rememberUpdatedState(onPreviewVisibilityChanged)
    val updatePreviewIndex: (Int?) -> Unit = { nextIndex ->
        previewIndex = nextIndex
        latestPreviewVisibilityChanged(nextIndex != null)
    }
    DisposableEffect(Unit) {
        onDispose { latestPreviewVisibilityChanged(false) }
    }
    var previewAnchor by remember { mutableStateOf<Rect?>(null) }
    var previewAnchorClip by remember { mutableStateOf<Rect?>(null) }
    var previewSourceAtOpen by remember { mutableStateOf<Any?>(null) }
    var previewBuildJob by remember { mutableStateOf<Job?>(null) }
    var previewReturnKey by remember { mutableStateOf<Any?>(null) }
    var previewReturnNonce by remember { mutableStateOf(0) }
    // 预览会话固定为打开瞬间的展示模型。“未传输”激活时，当前照片在
    // 后台传完会从网格派生列表移除；若预览仍直接引用实时模型，固定下标会
    // 突然指向下一张，末尾项还会直接让 overlay 消失。快照保证当次浏览稳定，
    // 关闭后底下列表已是最新筛选结果。
    var previewItems by remember { mutableStateOf<List<PhotoPreviewItem>>(emptyList()) }
    var previewStorageSlot by remember { mutableStateOf<Int?>(null) }

    // 自动传输已经在共同宿主完成真实入队，这里只补视觉反馈：若新文件正在视口内，
    // 从它的真实格位起飞；否则从列表顶部边缘凝聚出来。绝不擅自滚回顶部，也不押扣
    // 已经实时变化的队列数字。预览或队列页挡在上层时请求留在宿主，等照片页可见再消费。
    LaunchedEffect(
        autoQueueFlightRequest?.id,
        previewIndex,
        queueTargetBounds,
        pageLayoutReady,
    ) {
        val request = autoQueueFlightRequest ?: return@LaunchedEffect
        if (cameraViewModel.getCamera() !== request.camera) {
            // 切换相机后旧批次仍留在真实队列，但不能伪装成从新相机的照片列表飞出。
            onAutoQueueFlightConsumed(request.id)
            return@LaunchedEffect
        }
        if (previewIndex != null || queueTargetBounds == null || !pageLayoutReady) {
            return@LaunchedEffect
        }
        // CameraViewModel 先发布文件列表再发新增事件；再让出两帧，给新格位完成测量。
        withFrameNanos { }
        withFrameNanos { }
        val visibleKeys = gridState.layoutInfo.visibleItemsInfo
            .mapTo(HashSet()) { it.key }
        val visibleSource = resolveAutoQueueFlightSource(
            files = request.files,
            visibleKeys = visibleKeys,
            cellBoundsByHandle = cellBoundsRegistry.snapshot { it in visibleKeys },
            burstBoundsById = burstBoundsRegistry.snapshot { burstCollectionGridKey(it) in visibleKeys },
            burstIdByHandle = burstIdByHandle,
        )
        val root = pageBoundsRef[0] ?: return@LaunchedEffect
        val originSize = with(previewDensity) { 44.dp.toPx() }
        val topEdgeSource = Rect(
            left = root.center.x - originSize / 2f,
            top = root.top + with(previewDensity) { (topInset + 62.dp).toPx() },
            right = root.center.x + originSize / 2f,
            bottom = root.top + with(previewDensity) { (topInset + 62.dp).toPx() } + originSize,
        )
        queueFlights += QueueFlight(
            id = nextFlightId++,
            from = visibleSource ?: topEdgeSource,
            packs = emptyList(),
            count = request.files.size,
            topThumb = request.files.firstNotNullOfOrNull { file ->
                cameraViewModel.cachedThumbnail(file.handle)
            },
            holdsQueueCount = false,
        )
        onAutoQueueFlightConsumed(request.id)
    }
    fun previewFile(file: NikonCamera.FileInfo): NikonCamera.FileInfo =
        previewBackupCopy(file, selectedStorageIds)
    val buildPreviewSnapshot: (Set<String>) -> List<PhotoPreviewItem> = { expandedIds ->
        groups.flatMap { group ->
            buildThumbnailGridItems(
                files = group.files,
                burstIdByHandle = burstIdByHandle,
                collapseBurstPhotos = transferState.collapseBurstPhotos,
                expandedBurstIds = expandedIds
            ).map { item ->
                when (item) {
                    is ThumbnailGridItem.Photo ->
                        PhotoPreviewItem.Photo(previewFile(item.file), item.burstId)
                    is ThumbnailGridItem.BurstCollection ->
                        PhotoPreviewItem.BurstCollection(item.id, item.files.map(::previewFile))
                }
            }
        }
    }
    val onPreview: (NikonCamera.FileInfo, Rect) -> Unit = { file, rect ->
        val target = previewFile(file)
        val fullSource = cellBoundsRegistry.fullBounds(file.handle) ?: rect
        // 几千张照片时构建分页快照会产生一批临时集合；不要把这段 O(n) 工作塞在
        // 长按手势的主线程回调里，否则动画第一帧会被推迟甚至直接错过。
        haptics.longPress()
        val sourceAtOpen = previewSourceIdentity
        val expandedAtOpen = expandedBurstIds
        previewBuildJob?.cancel()
        previewBuildJob = scrollScope.launch {
            val snapshot = withContext(Dispatchers.Default) {
                buildPreviewSnapshot(expandedAtOpen)
            }
            val idx = snapshot.indexOfFirst {
                it is PhotoPreviewItem.Photo && it.file.handle == target.handle
            }
            if (idx >= 0 && currentPreviewSourceIdentity === sourceAtOpen) {
                previewSessionId++
                previewItems = snapshot
                previewStorageSlot = filterStorageSlot
                updatePreviewIndex(idx)
                previewAnchor = fullSource
                previewAnchorClip = rect
                previewSourceAtOpen = sourceAtOpen
            }
        }
    }
    val onPreviewBurst: (String, List<NikonCamera.FileInfo>, Rect) -> Unit =
        onPreviewBurst@{ burstId, files, rect ->
            val first = files.firstOrNull()?.let(::previewFile) ?: return@onPreviewBurst
            // 快照直接包含目标成员并落到第一张；长按不提前改变底层网格，避免预览层
            // 挂载前露出合集重排/箭头旋转。退出成员预览时会在黑幕下无感展开底层合集。
            haptics.longPress()
            val sourceAtOpen = previewSourceIdentity
            val expandedAtOpen = expandedBurstIds + burstId
            previewBuildJob?.cancel()
            previewBuildJob = scrollScope.launch {
                val snapshot = withContext(Dispatchers.Default) {
                    buildPreviewSnapshot(expandedAtOpen)
                }
                val idx = snapshot.indexOfFirst {
                    it is PhotoPreviewItem.Photo && it.file.handle == first.handle
                }
                if (idx >= 0 && currentPreviewSourceIdentity === sourceAtOpen) {
                    previewSessionId++
                    previewItems = snapshot
                    previewStorageSlot = filterStorageSlot
                    updatePreviewIndex(idx)
                    previewAnchor = rect
                    previewAnchorClip = rect
                    previewSourceAtOpen = sourceAtOpen
                }
            }
        }

    // 任务状态变化只替换原列表元素，handle -> 下标结构不变；仅在增删/重试时重建一次。
    val queuedIndexByHandle = remember(
        transferViewModel,
        transferState.taskStructureRevision,
    ) {
        buildLatestTaskIndexByHandle(transferState.tasks)
    }
    val hasLocalOriginal: (NikonCamera.FileInfo) -> Boolean = { file ->
        isTransferredOriginal(
            file,
            transferState.existingExportIndex,
            transferState.storageMode,
        )
    }
    // 单文件入队共用同一套前置检查与任务创建；只有动画按操作来源分流：列表继续
    // QueueFlight，预览页由自己的上滑投递动画反馈，不能隔着遮罩再飞一次底层格子。
    val enqueueSingleFile: (NikonCamera.FileInfo, Boolean) -> Boolean =
        enqueueSingleFile@{ file, animateFromList ->
            if (transferState.transferDirUri == null) {
                // 预览层盖在设置面板之上，先关掉预览再弹设置，否则用户看不见。
                updatePreviewIndex(null)
                previewItems = emptyList()
                previewSourceAtOpen = null
                requestTransferDirectory()
                return@enqueueSingleFile false
            }
            if (!state.isConnectedToCamera && !hasLocalOriginal(file)) {
                signalPulse++
                showHint(notConnectedHint)
                false
            } else {
                haptics.tick()
                transferViewModel.addToQueue(listOf(file), cameraViewModel::getCamera)
                if (animateFromList) {
                    // 单张"吸入":缩略图从格子位置起飞(count=1 → 单卡无叠影),
                    // 同一条弧线进胶囊。预览来源明确不走这里。
                    val fromCell = cellBoundsRegistry[file.handle]
                    // 同源去重:同帧双击防重复残影。
                    if (fromCell != null && queueFlights.none { it.from == fromCell }) {
                        queueFlights += QueueFlight(
                            id = nextFlightId++, from = fromCell,
                            packs = emptyList(), count = 1,
                            topThumb = cameraViewModel.cachedThumbnail(file.handle)
                        )
                        onQueueFlightStarted(1)
                    }
                }
                true
            }
        }
    val backupRowByHandle = remember(state.files) { buildBackupRowByHandle(state.files) }
    fun canonicalRow(file: NikonCamera.FileInfo): NikonCamera.FileInfo =
        backupRowByHandle[file.handle] ?: file
    val onTapFile: (NikonCamera.FileInfo) -> Unit = { file ->
        enqueueSingleFile(file, true)
    }
    val onTransferFromPreview: (NikonCamera.FileInfo) -> Boolean = { file ->
        enqueueSingleFile(canonicalRow(file), false)
    }

    val onTransferBurstPreview: (List<NikonCamera.FileInfo>) -> Boolean =
        onTransferBurstPreview@{ files ->
            val remaining = files.map(::canonicalRow)
            if (remaining.isEmpty()) return@onTransferBurstPreview false
            if (transferState.transferDirUri == null) {
                updatePreviewIndex(null)
                previewItems = emptyList()
                previewSourceAtOpen = null
                requestTransferDirectory()
                return@onTransferBurstPreview false
            }
            if (!state.isConnectedToCamera && remaining.any { !hasLocalOriginal(it) }) {
                signalPulse++
                showHint(notConnectedHint)
                return@onTransferBurstPreview false
            }
            // 整组只震一次；返回 true 后由预览层复用当前合集叠片播放入队动画。
            haptics.tick()
            transferViewModel.addToQueue(remaining, cameraViewModel::getCamera)
            true
        }

    val preparePreviewDismissTarget: suspend (PhotoPreviewItem) -> PreviewReturnTarget? = { previewed ->
        prepareFileListPreviewReturn(
            previewed = previewed,
            groups = groups,
            collapsedDates = collapsedDates,
            collapseBurstPhotos = transferState.collapseBurstPhotos,
            burstIdByHandle = burstIdByHandle,
            expandedBurstCollections = expandedBurstCollections,
            gridState = gridState,
            columns = effectiveColumns,
            density = previewDensity,
            photoBounds = cellBoundsRegistry,
            burstBounds = burstBoundsRegistry,
        )
    }

    // 根需不透明底色：与队列页左右滑动转场期间两页同屏层叠，透明根会让底层页面透出。
    // 与 Scaffold 共用全局背景刷（浅色纯色/深色微渐变）。
    // 遥控页入口是左下角圆钮（曾试过横滑手势进入，误触率高已去掉）。
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(rememberAppBackgroundBrush())
            .onGloballyPositioned {
                pageBoundsRef[0] = it.boundsInRoot()
                if (!pageLayoutReady) pageLayoutReady = true
            }
    ) {
        // ---------- 内容（铺满，延伸到系统栏后面）----------
        if (state.isConnectedToCamera && state.isLoadingFiles && presentedCameraFiles.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().windowInsetsPadding(listInsets),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = colors.accentBlue)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(stringResource(R.string.loading_file_list), color = colors.onSurfaceVariant)
                }
            }
        }

        if (presentedCameraFiles.isEmpty() &&
            !cameraCatalogReflowActive &&
            (!state.isConnectedToCamera || (!state.isLoadingFiles && state.hasCompletedFileScan))
        ) {
            FileListEmptyState(
                connected = state.isConnectedToCamera,
                connectionType = state.connectionType,
                staMode = state.isStaConnection,
                onReconnect = {
                    if (state.isStaConnection) {
                        cameraViewModel.retryStaConnection()
                    } else try {
                        context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                    } catch (_: Exception) {}
                },
            )
        }

        if (presentedCameraFiles.isNotEmpty() || cameraCatalogReflowActive) {
            // 分组批量传输。gating 用响应式的 isConnectedToCamera；
            // 队列内部经 provider 现取当前相机实例，中途重连后续传任务自动用新连接。
            // 单文件入队见外层 enqueueSingleFile；这里仅处理日期整组。
            val onTransferGroup: (List<NikonCamera.FileInfo>, Rect?) -> Unit = onTransferGroup@{ remaining, fromBounds ->
                if (transferState.transferDirUri == null) {
                    requestTransferDirectory()
                    return@onTransferGroup
                }
                if (!state.isConnectedToCamera && remaining.any { !hasLocalOriginal(it) }) {
                    // 未连接：信号按钮放大强调 + 提示，而不是静默无响应。
                    signalPulse++
                    showHint(notConnectedHint)
                } else if (remaining.isNotEmpty()) {
                    // 批量对免费版同样开放:额度按"传输完成"计数,超限的任务由队列
                    // 逐个标注"已达上限"卡片(见 TransferViewModel),入队本身不设卡。
                    haptics.tick()   // 整组入队只震一次
                    // 只加入队列、原地继续浏览，不跳转到队列页（想看进度可点右上角胶囊进入）。
                    transferViewModel.addToQueue(remaining, cameraViewModel::getCamera)
                    // 两幕动画:先"打包"(该组可见缩略图的残影错峰汇聚到 + 按钮),
                    // 再"吸入"(成摞飞向右上角队列胶囊)。真正的入队/传输已在上面发生,
                    // 动画纯叙事。可见格子坐标 = 网格根原点 + 视口内偏移;超过上限均匀抽样,
                    // 组收起时一张可见格子也没有,自动只播第二幕。
                    // 同源去重:同帧双击会穿过 remaining 的快照守卫(状态未及重组),
                    // addToQueue 会去重、押扣也对称,但会飞出两摞一样的残影——
                    // 同一起点已有在途飞行就不再放飞。
                    if (fromBounds != null && queueFlights.none { it.from == fromBounds }) {
                        // 起点取注册表里的真实格子 bounds(可见 key 过滤掉滚出屏幕的旧记录),
                        // 顺序即传输顺序——"灵魂"按将要传输的先后依次被吸走;
                        // 每个灵魂带自己格子的缩略图(缓存同步引用,未缓存回退半透明色块)。
                        val visibleKeys = gridState.layoutInfo.visibleItemsInfo
                            .mapNotNullTo(HashSet()) { it.key as? Int }
                        val cells = remaining
                            .filter { it.handle in visibleKeys }
                            .mapNotNull { f ->
                                cellBoundsRegistry[f.handle]?.let {
                                    PackSoul(it, cameraViewModel.cachedThumbnail(f.handle))
                                }
                            }
                        val sampled = if (cells.size <= MAX_PACK_GHOSTS) cells
                            else List(MAX_PACK_GHOSTS) { cells[it * cells.size / MAX_PACK_GHOSTS] }
                        queueFlights += QueueFlight(
                            id = nextFlightId++, from = fromBounds,
                            packs = sampled, count = remaining.size,
                            // 摞顶显示本次传输顺序第一张的缩略图(内存缓存同步引用,
                            // 未缓存则为 null,摞顶回退为纯色+图标)。
                            topThumb = cameraViewModel.cachedThumbnail(remaining.first().handle)
                        )
                        onQueueFlightStarted(remaining.size)
                    }
                }
            }

            ThumbnailGrid(
                groups = groups,
                transferState = transferState,
                queuedIndexByHandle = queuedIndexByHandle,
                activeProgressFlow = transferViewModel.activeTransferProgress,
                isLoading = state.isLoadingFiles,
                transfersBusy = transfersBusy,
                allowRemoteThumbnails = allowGridRemoteThumbnails(previewIndex != null),
                collapsedDates = collapsedDates,
                cameraViewModel = cameraViewModel,
                onTransferGroup = onTransferGroup,
                onTapFile = onTapFile,
                onPreview = onPreview,
                onPreviewBurst = onPreviewBurst,
                cellBoundsRegistry = cellBoundsRegistry,
                burstBoundsRegistry = burstBoundsRegistry,
                burstHandles = burstHandles,
                burstIdByHandle = burstIdByHandle,
                expandedBursts = expandedBurstCollections,
                expandedBurstIds = expandedBurstIds,
                contentPadding = listPadding,
                gridState = gridState,
                transition = ThumbnailGridTransitionState(
                    filterRevealTick = filterRevealTick,
                    filterRevealWindow = filterRevealWindow,
                    exitingExportHandles = exitingExportHandles.keys,
                    exportReflowActive = exportReflowActive,
                    cameraCatalogReflowActive = cameraCatalogReflowActive,
                    cameraCatalogAffectedDates = cameraCatalogAffectedDates,
                    returnFocusKey = previewReturnKey,
                    returnFocusNonce = previewReturnNonce,
                    onExportExitFinished = { handle ->
                        if (handle in exitingExportHandles) {
                            finishedExportExitHandles = finishedExportExitHandles + handle
                            exitingExportHandles.remove(handle)
                            exportReflowTick++
                        }
                    },
                ),
                modifier = Modifier.fillMaxSize()
            )

            // 空态放在网格之后：空网格仍会命中滚动手势，不能盖住“清除筛选”。
            // 保持网格挂载，保留滚动及列表动画状态；其他浮层仍显示在空态之上。
            if (filterActive && groups.isEmpty() && state.hasCompletedFileScan &&
                !cameraCatalogReflowActive
            ) {
                FileListFilterEmptyState(
                    hideMessage = filterRatingEnabled && filterRating != null && ratingScan.loading,
                    onClearFilters = {
                        showFilter = false
                        transferViewModel.clearFilters()
                    },
                )
            }
        }

        // ---------- 监看入口（左下角毛玻璃相机钮） ----------
        // 左侧有可用的挖孔空位时贴入空位，其他情况下按竖屏方式缩进左边。
        // 收起态第一次点击只展开，第二次点击才进入监看，避免浏览照片时误触跳页。
        // 传输进行中禁止进入监看：监看要独占相机通道（LV 取帧连续占锁），与下载抢锁会两败俱伤。
        // 图标压暗示意不可用，点击给出提示而非静默无响应。
        val remoteBlockedHint = stringResource(R.string.remote_blocked_transfer)
        val remoteExpanded = atTop || remoteExpandedAwayFromTop || remoteIntroExpanded
        val openRemote: () -> Unit = {
            // 端侧录制与照片传输共用同一个 SAF 保存目录。与加入传输队列的
            // 拦截顺序一致：目录未设置时先引导设置，不进入监看后再让用户返工。
            if (transferState.transferDirUri == null) requestTransferDirectory()
            else if (transfersBusy) showHint(remoteBlockedHint)
            // 免费版当日监看时长已用完:入口处直接提示,不进页再弹回。
            else if (LicenseManager.remoteTimeLeftMs() <= 0L) showHint(remoteEndedHint)
            else {
                remoteIntroExpanded = false
                remoteExpandedAwayFromTop = false
                onNavigateToRemote()
            }
        }
        FileListRemoteEntry(
            expanded = remoteExpanded,
            introExpanded = remoteIntroExpanded,
            busyVisual = transfersBusyVisual,
            onClick = {
                transferViewModel.markRemoteEntryUsed()
                remoteIntroExpanded = false
                if (remoteExpanded) {
                    openRemote()
                } else {
                    haptics.tick()
                    remoteExpandedAwayFromTop = true
                }
            },
            onPeek = {
                transferViewModel.markRemoteEntryUsed()
                remoteIntroExpanded = false
                haptics.tick()
                remoteExpandedAwayFromTop = true
            },
        )

        // ---------- 回到顶部（右下角毛玻璃圆钮）：仅在深处向顶部滚动时短暂出现 ----------
        FileListBackToTopButton(
            visible = showBackTop,
            gridState = gridState,
            thumbnailColumns = effectiveColumns,
            scrollScope = scrollScope,
            onStartReturn = {
                showBackTop = false
                returningToTop = true
            },
            onEndReturn = { returningToTop = false },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(listInsets)
                .navigationControlsPadding()
                .padding(end = 20.dp, bottom = 24.dp),
        )

        // ---------- 悬浮顶部控件（抽离以控制 FileListScreen DEX 寄存器数）----------
        FileListTopBar(
            topControlsAlpha = topControlsAlpha,
            visible = previewIndex == null,
            cameraViewModel = cameraViewModel,
            signalPulse = signalPulse,
            filterActive = filterActive,
            onSettingsAnchorChanged = { zAnchor = it },
            onFilterAnchorChanged = { filterAnchor = it },
            onOpenSettings = {
                transferDirectoryAttention = false
                showSettings = true
            },
            onOpenFilter = { showFilter = true },
        )

        // ---------- "整组吸入"动画层：一摞卡片残影沿弧线飞向队列胶囊，到达即触发胶囊弹跳 ----------
        queueFlights.forEach { flight ->
            key(flight.id) {
                QueueFlightGhost(
                    flight = flight,
                    target = queueTargetBounds,
                    onDone = {
                        queueFlights.remove(flight)
                        if (flight.holdsQueueCount) {
                            onQueueFlightFinished(flight.count)
                        } else {
                            onQueueFlightCaught()
                        }
                    }
                )
            }
        }

        // ---------- 类型/标记筛选浮层：从筛选按钮变形弹出、关闭缩回按钮（见 FilterOverlay）----------
        if (showFilter) {
            FilterOverlay(
                anchorBounds = filterAnchor,
                availableExts = availableExts,
                current = filterCriteria,
                ratingProgress = ratingScan,
                storageSlots = visibleStorageSlots,
                showProtectionFilter = showProtectionFilter,
                hapticsEnabled = transferState.hapticsEnabled,
                onChange = { criteria, animateList ->
                    // FilterOverlay 只在工作状态确实变化时回调；这里每次都提交。
                    // 不能用父层上一帧的 filter* 闭包拦截：快速双击同一项时，第二次
                    // 取消可能在重组前到达，会被误判为“未变化”而无法持久化。
                    if (animateList) {
                        filterRevealTick++
                        filterRevealWindow = true
                    }
                    transferViewModel.setFilters(
                        criteriaForPersistence(criteria.copy(
                            storageSlot = normalizeStorageSlotFilter(
                                selectedSlot = criteria.storageSlot,
                                availableSlots = visibleStorageSlots,
                                hasCompletedFileScan = true,
                            )
                        ))
                    )
                },
                onReset = transferViewModel::clearFilters,
                onDismiss = { showFilter = false },
            )
        }

        // 设置面板（点击 "Z传" 或未设目录时弹出），从 "Z传" 按钮位置变形展开。
        if (showSettings) {
            SettingsOverlay(
                viewModel = transferViewModel,
                effectPreviewSource = state.effectPreviewBitmap,
                effectPreviewSourceName = state.effectPreviewFileName.orEmpty(),
                effectPreviewCameraManufacturer = state.cameraManufacturer,
                effectPreviewCameraModel = state.cameraModel,
                effectPreviewExif = state.effectPreviewExif,
                requestTransferDirectoryAttention = transferDirectoryAttention,
                onEffectPreviewRequested = cameraViewModel::requestEffectPreview,
                anchorBounds = zAnchor,
                onDismiss = {
                    showSettings = false
                    transferDirectoryAttention = false
                },
                onPlayFireworks = { fireworks.launch() },
                onCelebrateFireworks = { fireworks.launchCelebration() },
                cameraConnectionType = state.connectionType,
                cameraConnected = state.isConnectedToCamera,
                cameraIsStaMode = state.isStaConnection,
                // 本页是连着相机时的主界面,购买入口多半从这里进——不接上这条,
                // 购买时就不会断开相机、相机热点不关、付款没网。
                onHoldCameraWifi = { cameraViewModel.holdCameraWifi(it) }
            )
        }

        // 长按预览层：全屏翻页，从被长按格子的位置放大展开/收回。
        // 抽离到独立组合函数，避免超大 FileListScreen 超过 ART DEX 寄存器校验上限。
        previewIndex?.let { idx ->
            if (idx in previewItems.indices) {
                FileListPreviewOverlayHost(
                    FileListPreviewHostParams(
                        openedSession = previewSessionId,
                        initialIndex = idx,
                        previewItems = previewItems,
                        previewStorageSlot = previewStorageSlot,
                        storageIdBySlot = storageIdBySlot,
                        anchorRect = previewAnchor.takeIf { previewSourceAtOpen === previewSourceIdentity },
                        anchorVisibleRect = previewAnchorClip.takeIf { previewSourceAtOpen === previewSourceIdentity },
                        cameraViewModel = cameraViewModel,
                        transferViewModel = transferViewModel,
                        state = state,
                        transferState = transferState,
                        transfersBusy = transfersBusy,
                        burstHandles = burstHandles,
                        backupRowByHandle = backupRowByHandle,
                        queuedIndexByHandle = queuedIndexByHandle,
                        hasLocalOriginal = hasLocalOriginal,
                        queueTargetBounds = queueTargetBounds,
                        onQueueFlightStarted = onQueueFlightStarted,
                        onQueueFlightFinished = onQueueFlightFinished,
                        onQueueFlightsCancelled = onQueueFlightsCancelled,
                        onQueueFlightCaught = onQueueFlightCaught,
                        onTransferFromPreview = onTransferFromPreview,
                        onTransferBurstPreview = onTransferBurstPreview,
                        canonicalRow = ::canonicalRow,
                        prepareDismissTarget = preparePreviewDismissTarget,
                        isSessionActive = { session -> previewSessionId == session && previewIndex != null },
                        showHint = showHint,
                        notConnectedHint = notConnectedHint,
                        onRequestTransferDirectory = {
                            updatePreviewIndex(null)
                            previewItems = emptyList()
                            previewSourceAtOpen = null
                            requestTransferDirectory()
                        },
                        onBurstExpandedChange = { id, expanded ->
                            if (expanded) expandedBurstCollections[id] = true
                            else expandedBurstCollections.remove(id)
                        },
                        onDismiss = { session, returnTarget ->
                            if (session == previewSessionId) {
                                updatePreviewIndex(null)
                                previewItems = emptyList()
                                previewSourceAtOpen = null
                                returnTarget?.let { target ->
                                    val nonce = previewReturnNonce + 1
                                    previewReturnNonce = nonce
                                    previewReturnKey = target.gridKey
                                    scrollScope.launch {
                                        delay(760)
                                        if (previewReturnNonce == nonce) previewReturnKey = null
                                    }
                                }
                            }
                        },
                    )
                )
            }
        }

        // 底部通用玻璃提示条（退出确认 / 相机未连接等）。
        // 放在预览层之上：预览中点传输但未连接时，提示仍能看见。
        AnimatedVisibility(
            visible = hintVisible,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(listInsets)
                .navigationControlsPadding()
                .padding(bottom = 28.dp)
        ) {
            GlassHintSurface {
                Text(
                    hintText,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onBackground
                )
            }
        }

        // 高级版烟花彩蛋（最上层，含设置面板与预览层之上）：不拦截触摸，播完自行移除。
        FireworksOverlay(
            state = fireworks,
            hapticsEnabled = transferState.hapticsEnabled,
        )

        // Debug 构建显示照片诊断入口；Release 为同名空实现，不产生节点。
        FileListDebugProbes(
            state = state,
            displayedCameraFiles = displayedCameraFiles,
            cameraViewModel = cameraViewModel,
        )
    }
}

@Composable
private fun FileListFilterEmptyState(
    hideMessage: Boolean,
    onClearFilters: () -> Unit,
) {
    val colors = AppTheme.colors
    Box(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(landscapeControlInsets()),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val breathe = rememberInfiniteTransition(label = "emptyFilter")
            val breatheAlpha = breathe.animateFloat(
                initialValue = 0.35f, targetValue = 0.6f,
                animationSpec = infiniteRepeatable(tween(1600), RepeatMode.Reverse),
                label = "emptyFilterAlpha"
            )
            FilterMark(
                modifier = Modifier.size(44.dp).graphicsLayer { alpha = breatheAlpha.value },
                color = colors.onSurfaceVariant.copy(alpha = 1f)
            )
            Spacer(modifier = Modifier.height(12.dp))
            if (!hideMessage) {
                Text(
                    stringResource(R.string.no_photos_match_filter),
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp),
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            GlassButton(onClick = onClearFilters) {
                Text(
                    text = stringResource(R.string.clear_filters),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.onBackground,
                )
            }
        }
    }
}

@Composable
private fun FileListBackToTopButton(
    visible: Boolean,
    gridState: LazyGridState,
    thumbnailColumns: Int,
    scrollScope: kotlinx.coroutines.CoroutineScope,
    onStartReturn: () -> Unit,
    onEndReturn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val density = LocalDensity.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(initialScale = 0.6f),
        exit = fadeOut() + scaleOut(targetScale = 0.6f),
        modifier = modifier,
    ) {
        GlassButton(
            onClick = {
                onStartReturn()
                scrollScope.launch {
                    try {
                        val visibleItems = gridState.layoutInfo.visibleItemsInfo
                        val rowOffsets = visibleItems
                            .map { it.offset.y }
                            .distinct()
                            .sorted()
                        val rowStep = rowOffsets
                            .zipWithNext { a, b -> b - a }
                            .filter { it > 0 }
                            .average()
                            .takeIf { it.isFinite() && it > 0.0 }
                            ?.toFloat()
                            ?: visibleItems.firstOrNull()?.size?.height?.toFloat()
                            ?: with(density) { 120.dp.toPx() }
                        val columnCount = thumbnailColumns.coerceIn(1, 8)
                        val estimatedRows =
                            (gridState.firstVisibleItemIndex + columnCount - 1) / columnCount
                        val estimatedDistance = (
                            estimatedRows * rowStep +
                                gridState.firstVisibleItemScrollOffset
                            ) * 1.45f
                        val distance = estimatedDistance.coerceAtLeast(
                            with(density) { 1_200.dp.toPx() }
                        )
                        val duration = (distance / 42f)
                            .toInt()
                            .coerceIn(420, 1_050)
                        gridState.animateScrollBy(
                            value = -distance,
                            animationSpec = tween(
                                durationMillis = duration,
                                easing = FastOutSlowInEasing,
                            ),
                        )
                        if (gridState.firstVisibleItemIndex != 0 ||
                            gridState.firstVisibleItemScrollOffset != 0
                        ) {
                            gridState.scrollToItem(0)
                        }
                    } finally {
                        onEndReturn()
                    }
                }
            },
            shape = CircleShape,
            contentPadding = PaddingValues(14.dp),
        ) {
            BackToTopMark(
                modifier = Modifier.size(24.dp),
                color = colors.accentBlue,
                contentDescription = stringResource(R.string.cd_back_to_top),
            )
        }
    }
}

@Composable
private fun FileListTopBar(
    topControlsAlpha: () -> Float,
    visible: Boolean,
    cameraViewModel: CameraViewModel,
    signalPulse: Int,
    filterActive: Boolean,
    onSettingsAnchorChanged: (Rect) -> Unit,
    onFilterAnchorChanged: (Rect) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFilter: () -> Unit,
) {
    val colors = AppTheme.colors
    val metrics = LocalAdaptiveLayoutMetrics.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(landscapeControlInsets())
            .graphicsLayer {
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                alpha = topControlsAlpha()
            }
            .padding(bottom = 16.dp)
            .padding(start = 12.dp, end = 12.dp, top = metrics.topBarTopPadding(6.dp), bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(220, delayMillis = 30)) +
                slideInHorizontally(
                    animationSpec = tween(260, easing = FastOutSlowInEasing),
                    initialOffsetX = { -it / 5 },
                ) +
                scaleIn(
                    animationSpec = tween(260, easing = FastOutSlowInEasing),
                    initialScale = 0.94f,
                ),
            exit = fadeOut(tween(150, easing = LinearEasing)) +
                slideOutHorizontally(
                    animationSpec = tween(210, easing = FastOutSlowInEasing),
                    targetOffsetX = { -it / 6 },
                ) +
                scaleOut(
                    animationSpec = tween(210, easing = FastOutSlowInEasing),
                    targetScale = 0.96f,
                ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassButton(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(22.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    enforceMinimumTouchTarget = false,
                    materialContentColor = colors.accentYellow,
                    modifier = Modifier
                        .height(AppToolbarButtonHeight)
                        .onGloballyPositioned { if (it.isAttached) onSettingsAnchorChanged(it.boundsInRoot()) }
                ) {
                    ZMark(modifier = Modifier.height(20.dp))
                }

                Spacer(modifier = Modifier.width(8.dp))
                FileListSignalPill(
                    cameraViewModel = cameraViewModel,
                    pulseTrigger = signalPulse,
                )

                Spacer(modifier = Modifier.width(8.dp))
                val buttonSkin = LocalButtonTexturePalette.current?.skin ?: SkinPreset.FROSTED_GLASS
                val buttonDark = colors.background.luminance() < 0.5f
                val filterButtonColors = remember(
                    buttonSkin,
                    buttonDark,
                    colors.onBackground,
                    colors.accentYellow,
                ) {
                    filterButtonPalette(
                        skin = buttonSkin,
                        dark = buttonDark,
                        defaultInactiveIcon = colors.onBackground,
                        defaultActive = colors.accentYellow,
                    )
                }
                val filterMarkColor by animateColorAsState(
                    targetValue = if (filterActive) {
                        filterButtonColors.activeIcon
                    } else {
                        filterButtonColors.inactiveIcon
                    },
                    animationSpec = tween(180),
                    label = "filterMarkActive"
                )
                val filterMarkFill by animateFloatAsState(
                    targetValue = if (filterActive) 1f else 0f,
                    animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                    label = "filterMarkFill",
                )
                GlassButton(
                    onClick = onOpenFilter,
                    shape = RoundedCornerShape(22.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    enforceMinimumTouchTarget = false,
                    active = filterActive,
                    activeColor = filterButtonColors.activeMaterial,
                    activeOutline = true,
                    materialContentColor = filterMarkColor,
                    modifier = Modifier
                        .height(AppToolbarButtonHeight)
                        .widthIn(min = TOP_BAR_COMPACT_BUTTON_MIN_WIDTH)
                        .onGloballyPositioned { if (it.isAttached) onFilterAnchorChanged(it.boundsInRoot()) }
                ) {
                    FilterMark(
                        modifier = Modifier.size(19.dp),
                        color = filterMarkColor,
                        fillProgress = filterMarkFill,
                        contentDescription = stringResource(R.string.cd_filter_type)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))
    }
}

@Composable
private fun FileListDebugProbes(
    state: FileListCameraUiState,
    displayedCameraFiles: List<NikonCamera.FileInfo>,
    cameraViewModel: CameraViewModel,
) {
    DebugPhotoGenerationProbePanel(
        modifier = Modifier.fillMaxSize(),
        onProbeRawRating = if (state.connectionType == CameraConnectionType.USB || !state.isStaConnection) {
            {
                val raw = displayedCameraFiles.firstOrNull {
                    it.extension.equals(".NEF", true) || it.extension.equals(".NRW", true)
                }
                if (raw == null) null else {
                    val previousCapture = RatingDiagnostics.beginProbe()
                    try {
                        runCatching { cameraViewModel.getCamera()?.probeRawRating(raw) }
                            .onFailure { RatingDiagnostics.note("probe error=${it.javaClass.simpleName}") }
                        RatingDiagnostics.snapshot()
                    } finally {
                        RatingDiagnostics.restore(previousCapture, preserveEntries = true)
                    }
                }
            }
        } else null,
        onProbeProtectionHeader = if (state.isStaConnection) {
            {
                val candidates = displayedCameraFiles
                    .asSequence()
                    .filter { it.extension in setOf(".jpg", ".jpeg", ".nef", ".nrw", ".mov", ".mp4") }
                    .distinctBy { it.handle }
                    .take(4)
                    .toList()
                if (candidates.isEmpty()) null else {
                    val previousCapture = RatingDiagnostics.beginProbe(keepExisting = true)
                    try {
                        runCatching { cameraViewModel.getCamera()?.probeProtectionHeaders(candidates) }
                            .onFailure { RatingDiagnostics.note("protection probe error=${it.javaClass.simpleName}") }
                        RatingDiagnostics.snapshot()
                    } finally {
                        RatingDiagnostics.restore(previousCapture, preserveEntries = true)
                    }
                }
            }
        } else null,
        onProbeProtectionProperty = if (state.isStaConnection) {
            {
                val candidates = displayedCameraFiles
                    .asSequence()
                    .filter { it.extension in setOf(".jpg", ".jpeg", ".nef", ".nrw", ".mov", ".mp4") }
                    .distinctBy { it.handle }
                    .take(4)
                    .toList()
                if (candidates.isEmpty()) null else {
                    val previousCapture = RatingDiagnostics.beginProbe(keepExisting = true)
                    try {
                        runCatching { cameraViewModel.getCamera()?.probeProtectionProperties(candidates) }
                            .onFailure { RatingDiagnostics.note("protection property probe error=${it.javaClass.simpleName}") }
                        RatingDiagnostics.snapshot()
                    } finally {
                        RatingDiagnostics.restore(previousCapture, preserveEntries = true)
                    }
                }
            }
        } else null,
    )
}

private class FileListPreviewHostParams(
    val openedSession: Long,
    val initialIndex: Int,
    val previewItems: List<PhotoPreviewItem>,
    val previewStorageSlot: Int?,
    val storageIdBySlot: Map<Int, Set<Int>>,
    val anchorRect: Rect?,
    val anchorVisibleRect: Rect?,
    val cameraViewModel: CameraViewModel,
    val transferViewModel: TransferViewModel,
    val state: FileListCameraUiState,
    val transferState: FileListTransferUiState,
    val transfersBusy: Boolean,
    val burstHandles: Set<Int>,
    val backupRowByHandle: Map<Int, NikonCamera.FileInfo>,
    val queuedIndexByHandle: Map<Int, Int>,
    val hasLocalOriginal: (NikonCamera.FileInfo) -> Boolean,
    val queueTargetBounds: Rect?,
    val onQueueFlightStarted: (Int) -> Unit,
    val onQueueFlightFinished: (Int) -> Unit,
    val onQueueFlightsCancelled: (Int) -> Unit,
    val onQueueFlightCaught: () -> Unit,
    val onTransferFromPreview: (NikonCamera.FileInfo) -> Boolean,
    val onTransferBurstPreview: (List<NikonCamera.FileInfo>) -> Boolean,
    val canonicalRow: (NikonCamera.FileInfo) -> NikonCamera.FileInfo,
    val prepareDismissTarget: suspend (PhotoPreviewItem) -> PreviewReturnTarget?,
    val isSessionActive: (Long) -> Boolean,
    val showHint: (String) -> Unit,
    val notConnectedHint: String,
    val onRequestTransferDirectory: () -> Unit,
    val onBurstExpandedChange: (String, Boolean) -> Unit,
    val onDismiss: (Long, PreviewReturnTarget?) -> Unit,
)

/** Keep preview overlay wiring out of the large photo-list composition for ART verification. */
@Composable
private fun FileListPreviewOverlayHost(params: FileListPreviewHostParams) {
    val openedSession = params.openedSession
    val state = params.state
    val transferState = params.transferState
    val cameraViewModel = params.cameraViewModel
    val transferViewModel = params.transferViewModel
    val context = LocalContext.current
    val findDeleteTargets: (NikonCamera.FileInfo) -> List<PreviewDeleteTarget> =
        remember(state.files, params.previewStorageSlot, params.storageIdBySlot) {
            val slot = params.previewStorageSlot
            val publishedFiles = state.files
            return@remember { file: NikonCamera.FileInfo ->
                val row = publishedFiles.firstOrNull { matchesPublishedPreviewPhotoDeleteTarget(file, it) }
                if (row == null) emptyList() else previewDeleteTargets(file, row, slot, params.storageIdBySlot)
            }
        }
    fun beginDeleteTrace(file: NikonCamera.FileInfo, camera: NikonCamera?): (String) -> Unit {
        val cameraContext = camera?.previewPhotoDeleteContext()
            ?: "camera=disconnected mode=${if (state.isStaConnection) "STA" else state.connectionType}"
        return PreviewPhotoDeleteDiagnostics.begin("photo=${file.extension} $cameraContext")
    }
    androidx.compose.runtime.key(openedSession) {
        PhotoPreviewOverlay(
            items = params.previewItems,
            initialIndex = params.initialIndex,
            // 打开仍从原格子坐标展开；关闭时会重新定位当前照片并使用最新坐标，
            // 此处的旧坐标只负责首帧，模型改变也不会再缩回错误格位。
            anchorRect = params.anchorRect,
            anchorVisibleRect = params.anchorVisibleRect,
            cameraViewModel = cameraViewModel,
            hapticsEnabled = transferState.hapticsEnabled,
            transfersBusy = params.transfersBusy,
            photoEffectsViewModel = transferViewModel,
            photoEffectsEnabled = transferState.photoEffectsEnabled,
            initialRotationQuarterTurns = transferState.previewRotationQuarterTurns,
            histogramMode = transferState.previewHistogramMode,
            burstHandles = params.burstHandles,
            queueTaskFor = { file ->
                latestQueueTaskForPreviewFile(
                    file = file,
                    backupRowByHandle = params.backupRowByHandle,
                    queuedIndexByHandle = params.queuedIndexByHandle,
                    tasks = transferState.tasks,
                )
            },
            isTransferred = params.hasLocalOriginal,
            deleteTargets = findDeleteTargets,
            deletePhotoBlockReason = { targets ->
                when {
                    targets.isEmpty() ->
                        PreviewDeleteBlock(R.string.preview_delete_failed, "delete-target-unresolved")
                    transferState.isTransferring ->
                        PreviewDeleteBlock(R.string.preview_delete_transfer_active, "transfer-active")
                    targets.any { blocksPreviewCameraDelete(it.file, false, transferState.tasks) } ->
                        PreviewDeleteBlock(R.string.preview_delete_queued, "photo-queued")
                    else -> {
                        val camera = cameraViewModel.getCamera()
                        val issue = if (camera == null || !state.isConnectedToCamera) "camera-disconnected"
                        else targets.firstNotNullOfOrNull { camera.previewPhotoDeleteIssue(it.file) }
                        issue?.let { PreviewDeleteBlock(R.string.preview_delete_failed, it) }
                    }
                }
            },
            onDeleteBlocked = { file, reason ->
                val format = file.photoObjectStamp?.format?.let { " format=0x%04X".format(it) }.orEmpty()
                beginDeleteTrace(file, cameraViewModel.getCamera())("blocked before submission: $reason$format")
            },
            onDeletePhoto = { targets, stillSelected, onResult ->
                val camera = cameraViewModel.getCamera()
                val files = targets.map { it.file }
                val trace = beginDeleteTrace(files.first(), camera)
                if (camera == null) {
                    trace("blocked before submission: camera-disconnected")
                    trace("result=Changed")
                    onResult(List(files.size) { PreviewPhotoDeleteResult.Changed })
                } else {
                    trace("confirmation accepted slots=${targets.map { it.slot }}")
                    transferViewModel.submitPreviewCameraDelete(
                        camera, files,
                        trace = trace,
                        holdPreviewActivity = cameraViewModel::acquirePreviewActivity,
                        stillCurrent = {
                            val liveState = cameraViewModel.state.value
                            val issue = when {
                                cameraViewModel.getCamera() !== camera || !liveState.isConnectedToCamera ->
                                    "camera-session-changed"
                                !params.isSessionActive(openedSession) -> "preview-session-changed"
                                files.any { file ->
                                    liveState.files.none { matchesPublishedPreviewPhotoDeleteTarget(file, it) }
                                } ->
                                    "photo-missing-from-current-catalog"
                                else -> stillSelected()
                            }
                            if (issue != null) trace("blocked: $issue")
                            issue == null
                        },
                        onResult = { results ->
                            trace("result=$results")
                            cameraViewModel.onPreviewPhotoDeleteResult(camera, files, results)
                            if (params.isSessionActive(openedSession)) {
                                onResult(results)
                                val outcome = resolvePreviewDeleteOutcome(files.first(), targets, results)
                                if (outcome is PreviewDeleteOutcome.DismissWithHint) {
                                    params.showHint(formatPreviewDeleteHint(context, outcome.messageRes, outcome.copyStatuses))
                                }
                            }
                        },
                    )
                }
            },
            activeProgressFlow = transferViewModel.activeTransferProgress,
            queueTargetBounds = params.queueTargetBounds,
            onQueueFlightStarted = params.onQueueFlightStarted,
            onQueueFlightFinished = params.onQueueFlightFinished,
            onQueueFlightsCancelled = params.onQueueFlightsCancelled,
            onQueueFlightCaught = params.onQueueFlightCaught,
            onTransfer = params.onTransferFromPreview,
            onCropTransfer = { file, recipe ->
                when {
                    transferState.transferDirUri == null -> {
                        params.onRequestTransferDirectory()
                        false
                    }
                    !state.isConnectedToCamera -> { params.showHint(params.notConnectedHint); false }
                    else -> {
                        transferViewModel.addToQueue(listOf(params.canonicalRow(file)), cameraViewModel::getCamera, recipe)
                        params.showHint(context.getString(R.string.crop_added))
                        true
                    }
                }
            },
            onTransferBurst = params.onTransferBurstPreview,
            onBurstExpandedChange = params.onBurstExpandedChange,
            onRotationChanged = transferViewModel::setPreviewRotationQuarterTurns,
            onHistogramModeChanged = transferViewModel::setPreviewHistogramMode,
            prepareDismissTarget = params.prepareDismissTarget,
            onDismiss = { returnTarget -> params.onDismiss(openedSession, returnTarget) },
        )
    }
}

/** Keep empty-state layout and its animation out of the large photo-list composition. */
@Composable
private fun FileListEmptyState(
    connected: Boolean,
    connectionType: CameraConnectionType?,
    staMode: Boolean,
    onReconnect: () -> Unit,
) {
    val colors = AppTheme.colors
    Box(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(landscapeControlInsets()),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 32.dp)
        ) {
            if (!connected) {
                // 首次加载失败、重连后再次掉线、进程恢复都可能进入空列表断开态。
                // 与顶栏使用同一套会话/恢复模式，不能把所有无线连接都当作 AP。
                val usbMode =
                    disconnectedConnectionType(connectionType) ==
                        CameraConnectionType.USB
                val presentation = disconnectedCameraPresentation(connectionType, staMode)
                if (usbMode) {
                    ClassicUsbIcon(
                        tint = colors.statusError,
                        modifier = Modifier.size(64.dp)
                    )
                } else if (staMode) {
                    StaSignalIcon(
                        connected = false,
                        tint = colors.statusError,
                        modifier = Modifier.size(64.dp),
                    )
                } else {
                    Icon(
                        Icons.Default.WifiOff,
                        contentDescription = null,
                        modifier = Modifier.size(64.dp),
                        tint = colors.statusError
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    stringResource(presentation.title),
                    color = colors.onBackground,
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    stringResource(presentation.hint),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
                presentation.actionLabel?.let { actionLabel ->
                    Spacer(modifier = Modifier.height(20.dp))
                    GlassButton(
                        onClick = onReconnect
                    ) {
                        if (!staMode) {
                            Icon(Icons.Default.WifiOff, contentDescription = null, tint = colors.statusError, modifier = Modifier.size(20.dp))
                        }
                        Text(
                            stringResource(actionLabel),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = colors.onBackground
                        )
                    }
                }
            } else {
                // 空态缓慢呼吸（与队列页空态同参数）：页面此时无其它动态，不至于死板。
                val breathe = rememberInfiniteTransition(label = "emptyList")
                val breatheAlpha = breathe.animateFloat(
                    initialValue = 0.35f, targetValue = 0.6f,
                    animationSpec = infiniteRepeatable(tween(1600), RepeatMode.Reverse),
                    label = "emptyListAlpha"
                )
                Icon(
                    Icons.Default.FolderOff, contentDescription = null,
                    modifier = Modifier.size(64.dp).graphicsLayer { alpha = breatheAlpha.value },
                    tint = colors.onSurfaceVariant.copy(alpha = 1f)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(stringResource(R.string.no_photos_on_camera), color = colors.onSurfaceVariant)
                if (connectionType == CameraConnectionType.USB) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.usb_turn_on_camera_hint),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

/** Entry measurements/animations compile separately; navigation state stays in FileListScreen. */
@Composable
private fun BoxScope.FileListRemoteEntry(
    expanded: Boolean,
    introExpanded: Boolean,
    busyVisual: Boolean,
    onClick: () -> Unit,
    onPeek: () -> Unit,
) {
    val colors = AppTheme.colors
    val remoteEntryDescription = stringResource(R.string.cd_remote_entry)
    val iconColor = if (busyVisual) colors.onSurfaceVariant.copy(alpha = 0.5f) else colors.accentBlue
    val dock = remoteEntryCutoutDock()
    val remoteReveal = animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 360f),
        label = "remoteEntryReveal"
    )
    val remotePeekInteraction = remember { MutableInteractionSource() }
    val density = LocalDensity.current
    val hiddenTravelPx = with(density) { 48.dp.toPx() }
    val playfulLiftPx = with(density) { 6.dp.toPx() }
    val introLabel = stringResource(R.string.remote_entry_intro)
    val introTextStyle = MaterialTheme.typography.labelMedium.copy(
        fontSize = 13.sp, fontWeight = FontWeight.Medium,
    )
    val introTextMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
    val introLabelWidth = remember(introLabel, introTextStyle, density) {
        with(density) {
            introTextMeasurer.measure(introLabel, introTextStyle, softWrap = false).size.width.toDp()
        }
    }
    val introButtonWidth = maxOf(140.dp, introLabelWidth + 62.dp)
    val remoteButtonWidth = animateDpAsState(
        targetValue = when {
            introExpanded -> introButtonWidth
            !expanded && dock != null -> dock.width
            else -> 52.dp
        },
        animationSpec = if (introExpanded) {
            Motion.bouncy()
        } else {
            tween(300, easing = FastOutSlowInEasing)
        },
        label = "remoteEntryWidth",
    )
    Box(
        modifier = Modifier
            .align(AbsoluteAlignment.BottomLeft)
            .then(if (dock == null) Modifier.windowInsetsPadding(landscapeControlInsets()) else Modifier)
            .navigationControlsPadding()
            .padding(bottom = dock?.bottomPadding ?: 40.dp)
            .size(width = introButtonWidth + (dock?.expandedOffset ?: 20.dp) + 4.dp, height = 56.dp),
        contentAlignment = AbsoluteAlignment.CenterLeft,
    ) {
        GlassButton(
            onClick = onClick,
            modifier = Modifier
                .then(if (dock == null) Modifier.absoluteOffset(x = 20.dp) else Modifier)
                .layout { measurable, constraints ->
                    val width = remoteButtonWidth.value.roundToPx()
                        .coerceIn(constraints.minWidth, constraints.maxWidth)
                    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                    layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
                }
                .height(if (dock == null) 52.dp else 48.dp)
                .graphicsLayer {
                    // 弹簧允许轻微越界；路径中段上抬，收起时带一点俏皮歪头。
                    val progress = remoteReveal.value.coerceIn(-0.12f, 1.12f)
                    val pathProgress = progress.coerceIn(0f, 1f)
                    val arc = sin(pathProgress * Math.PI).toFloat()
                    if (dock != null) {
                        val offset = dock.edgePadding + (dock.expandedOffset - dock.edgePadding) * pathProgress
                        translationX = offset.toPx()
                    } else {
                        translationX = -hiddenTravelPx * (1f - progress)
                        translationY = -playfulLiftPx * arc
                        val scale = 0.88f + 0.12f * progress
                        scaleX = scale
                        scaleY = scale
                        rotationZ = -3.5f * (1f - pathProgress) + arc * 1.25f
                        transformOrigin = TransformOrigin.Center
                    }
                },
            shape = CircleShape,
            contentPadding = PaddingValues(if (dock == null) 14.dp else 4.dp),
            showSheen = false,
            active = introExpanded && !busyVisual,
            activeColor = colors.accentBlue,
            // 深色由 0.38 提至约 0.60，浅色由 0.80 提至约 0.87；
            // 仍能透出背景，但入口不会再像一层几乎看不见的薄膜。
            frostedOpacityBoost = 0.35f,
            // 入口必须走公共按钮材质：毛玻璃、钛合金、木纹均与当前主题同步。
            // 按压缩放由 GlassButton 统一提供，不在此重复实现。
            shadowElevation = if (dock == null) 6.dp else 3.dp,
            enforceMinimumTouchTarget = dock == null,
        ) {
            RemoteMark(
                modifier = Modifier
                    .size(if (!expanded && dock != null) minOf(24.dp, dock.width - 8.dp) else 24.dp),
                color = iconColor,
                contentDescription = remoteEntryDescription.takeIf { expanded || dock != null }
            )
            AnimatedVisibility(
                visible = introExpanded,
                enter = fadeIn(tween(180, delayMillis = 70)) +
                    expandHorizontally(
                        animationSpec = tween(250, easing = FastOutSlowInEasing),
                        expandFrom = Alignment.Start,
                    ),
                exit = fadeOut(tween(120)) +
                    shrinkHorizontally(
                        animationSpec = tween(240, easing = FastOutSlowInEasing),
                        shrinkTowards = Alignment.Start,
                    ),
            ) {
                Text(
                    text = introLabel,
                    color = if (busyVisual) colors.onSurfaceVariant else colors.onBackground,
                    style = introTextStyle,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }
        if (!expanded && dock == null) {
            // 视觉上只露出半颗，但保留 48dp 的屏内点击热区，兼顾发现性与可访问性。
            Box(
                modifier = Modifier
                    .align(AbsoluteAlignment.CenterLeft)
                    .fillMaxHeight()
                    .width(48.dp)
                    .semantics { contentDescription = remoteEntryDescription }
                    .clickable(
                        interactionSource = remotePeekInteraction,
                        indication = null,
                        role = Role.Button
                    ) {
                        onPeek()
                    }
            )
        }
    }
}

private data class RemoteEntryCutoutDock(
    val width: Dp,
    val edgePadding: Dp,
    val expandedOffset: Dp,
    val bottomPadding: Dp,
)

@Composable
private fun remoteEntryCutoutDock(): RemoteEntryCutoutDock? {
    val cutout = landscapeLeftCutout() ?: return null
    val bounds = cutout.bounds ?: return null
    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    val sideInset = cutout.inset
    val navigationPadding = WindowInsets.navigationControls.asPaddingValues()
    val navigationSide = navigationPadding.calculateLeftPadding(layoutDirection)
    val usableWidth = sideInset + FileGridSidePadding - navigationSide
    val width = minOf(40.dp, usableWidth - 8.dp)
    if (width < 24.dp) return null

    val availableBottom = LocalAdaptiveLayoutMetrics.current.height - navigationPadding.calculateBottomPadding()
    val cutoutTop = with(density) { bounds.top.toDp() }
    val cutoutBottom = with(density) { bounds.bottom.toDp() }
    val belowCutout = availableBottom - cutoutBottom - 8.dp - 48.dp
    val bottomPadding = if (belowCutout >= 8.dp) {
        minOf(40.dp, belowCutout)
    } else {
        maxOf(40.dp, availableBottom - cutoutTop + 8.dp)
    }
    if (bottomPadding + 48.dp > availableBottom - 8.dp) return null
    return RemoteEntryCutoutDock(
        width = width,
        edgePadding = (usableWidth - width) / 2f,
        expandedOffset = (sideInset - navigationSide).coerceAtLeast(0.dp) + 20.dp,
        bottomPadding = bottomPadding,
    )
}

internal data class QueuePillTaskSummary(
    val downloadRemaining: Int,
    val generationRemaining: Int,
    val activeDownloadTask: TransferTask?,
    val hasActive: Boolean,
)

/** 单次遍历生成胶囊所需的低频队列摘要；高频进度重组期间直接复用。 */
internal fun summarizeQueuePillTasks(tasks: List<TransferTask>): QueuePillTaskSummary {
    var downloadRemaining = 0
    var generationRemaining = 0
    var activeDownloadTask: TransferTask? = null

    tasks.forEach { task ->
        when (task.status) {
            TransferStatus.WAITING -> {
                if (!task.isGeneratingFrame) downloadRemaining++
            }
            TransferStatus.TRANSFERING -> {
                // Crop tasks remain TRANSFERING until crop/effects finish; the network
                // download has already ended once their generation stage starts.
                if (!task.isGeneratingFrame) {
                    downloadRemaining++
                    if (activeDownloadTask == null) activeDownloadTask = task
                }
            }
            TransferStatus.CANCELLED,
            TransferStatus.COMPLETED,
            TransferStatus.FAILED -> Unit
        }
        if (task.isQueuedForFrameGeneration) {
            generationRemaining++
        }
    }

    return QueuePillTaskSummary(
        downloadRemaining = downloadRemaining,
        generationRemaining = generationRemaining,
        activeDownloadTask = activeDownloadTask,
        hasActive = activeDownloadTask != null || generationRemaining > 0,
    )
}

/** 与状态胶囊同材质的顶部队列操作按钮，不跟随可选按钮皮肤。 */
@Composable
internal fun QueueExecutionButton(
    control: QueueExecutionControl,
    pauseRequested: Boolean,
    startEnabled: Boolean,
    onStart: () -> Unit,
    onPause: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val accent by animateColorAsState(
        targetValue = if (control == QueueExecutionControl.START) {
            colors.accentBlue
        } else {
            colors.accentYellow
        },
        animationSpec = tween(180),
        label = "queueExecutionAccent",
    )
    val activeProgress by animateFloatAsState(
        targetValue = if (
            control == QueueExecutionControl.PAUSE && pauseRequested
        ) 1f else 0f,
        animationSpec = tween(180),
        label = "queueExecutionActive",
    )
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed &&
            (control == QueueExecutionControl.PAUSE || startEnabled)
        ) {
            0.92f
        } else {
            1f
        },
        animationSpec = if (pressed) tween(80) else Motion.bouncy(),
        label = "queueExecutionPress",
    )
    val enabled = control == QueueExecutionControl.PAUSE || startEnabled
    val visualAlpha = if (enabled) 1f else 0.45f
    // 与通用毛玻璃按钮一致，不让半透明 Surface、投影和缩放共用矩形 RenderNode。
    // 部分 GPU 会把那层缓存边界显成浅色方框；固定外层尺寸、只改变圆形内容尺寸，
    // 禁用态透明度直接落到绘制颜色上，深色/浅色及按压态都不会生成矩形边框。
    Box(
        modifier = modifier.size(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size((32f * pressScale).dp)
                .clip(CircleShape)
                .background(
                    colors.glassSurface.copy(
                        alpha = colors.glassSurface.alpha * visualAlpha,
                    )
                )
                .background(
                    Brush.verticalGradient(
                        listOf(
                            colors.glassHighlightTop.copy(
                                alpha = colors.glassHighlightTop.alpha * visualAlpha,
                            ),
                            colors.glassHighlightBottom.copy(
                                alpha = colors.glassHighlightBottom.alpha * visualAlpha,
                            ),
                        )
                    )
                )
                .background(
                    accent.copy(alpha = 0.16f * activeProgress * visualAlpha)
                )
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = if (control == QueueExecutionControl.START) onStart else onPause,
                ),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = control,
                transitionSpec = {
                    (fadeIn(tween(150, delayMillis = 35)) +
                        scaleIn(initialScale = 0.72f, animationSpec = tween(175, delayMillis = 25)))
                        .togetherWith(
                            fadeOut(tween(100)) +
                                scaleOut(targetScale = 0.72f, animationSpec = tween(120))
                        )
                },
                contentAlignment = Alignment.Center,
                label = "queueExecutionIcon",
            ) { current ->
                Icon(
                    imageVector = if (current == QueueExecutionControl.START) {
                        Icons.Rounded.PlayArrow
                    } else {
                        TransferQueuePauseIcon
                    },
                    contentDescription = stringResource(
                        when {
                            current == QueueExecutionControl.START -> R.string.cd_start_transfers
                            pauseRequested -> R.string.cd_pause_after_current_scheduled
                            else -> R.string.cd_pause_after_current
                        }
                    ),
                    tint = accent.copy(alpha = accent.alpha * visualAlpha),
                    modifier = Modifier.size(
                        if (current == QueueExecutionControl.START) 21.dp else 18.dp
                    ),
                )
            }
        }
    }
}

@Composable
fun QueuePill(
    transferState: com.ztransfer.viewmodel.TransferState,
    activeProgressFlow: StateFlow<ActiveTransferProgress?>,
    haptics: Haptics,
    onClick: () -> Unit,
    // 显示层押扣:飞行中的"整组包裹"承载的文件数,落袋前不计入读数
    //（数字在包裹到达时才跳上去);实际队列不受影响,仅影响本胶囊显示。
    heldCount: Int = 0,
    visible: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val liveProgress by activeProgressFlow.collectAsStateWithLifecycle()
    val widthAnim = remember { Animatable(0f).apply { updateBounds(lowerBound = 0f) } }
    val animateContents by remember(visible) {
        derivedStateOf { visible || widthAnim.value > 0f }
    }
    val taskSummary = remember(transferState.tasks) {
        summarizeQueuePillTasks(transferState.tasks)
    }
    val downloadRemaining = taskSummary.downloadRemaining
    val generationRemaining = taskSummary.generationRemaining
    val remaining = if (downloadRemaining > 0) {
        queuePillDisplayRemaining(downloadRemaining, heldCount)
    } else {
        generationRemaining
    }
    // Flight bookkeeping can intentionally display zero until the first card lands. Completion
    // still follows the real task state: that temporary zero uses the icon, never the Done state.
    val allDone = downloadRemaining == 0 && generationRemaining == 0
    val transferring = transferState.isTransferring
    val downloadDisplay = rememberQueueDownloadDisplay(
        transferState.tasks, taskSummary.activeDownloadTask, liveProgress,
        animate = animateContents,
    )
    // Keep the last valid batch speed across the short preparation gap between two files.
    val activeSpeed = liveProgress?.retainedBytesPerSecond ?: 0L
    val activeSpeedText = activeSpeed
        .takeIf { transferring && it > 0L }
        ?.let(::formatSpeed)
    val paused = !transferring && downloadRemaining > 0
    val mode = queuePillMode(downloadRemaining, generationRemaining, paused = paused)
    val widthKey = queuePillWidthKey(mode, activeSpeedText, remaining)
    val hasActive = taskSummary.hasActive
    // 数字延迟显现：刚入队的任务可能马上被"已存在"跳过（remaining 1→0 一闪而过），
    // 那种情况只播 done→图标转场、不闪数字。真正开始下载(TRANSFERING)立即显示数字；
    // 纯等待超过宽限期（说明确实在排队，如目录扫描慢）也显示。
    var countingVisible by remember { mutableStateOf(false) }
    LaunchedEffect(remaining > 0, hasActive, paused) {
        countingVisible = when {
            paused -> true
            hasActive -> true
            remaining > 0 -> { delay(350); true }
            else -> false
        }
    }
    // Evaluate each structural snapshot once. Committing the reducer below must not consume
    // its event again on route, width, speed or timer recompositions. Only this batch's
    // observed outcomes count; old failed/cancelled history cannot suppress a new success.
    var completionState by remember { mutableStateOf(QueueCompletionState()) }
    val completionUpdate = remember(transferState.tasks) {
        queueCompletionUpdate(completionState, transferState.tasks)
    }
    var showDoneLabel by remember { mutableStateOf(false) }
    var doneNonce by remember { mutableLongStateOf(0L) }
    // Keep the active pill mounted on the very first completion frame, before the effect runs.
    // Otherwise it briefly becomes GlassButton, destroying AnimatedContent before Done appears.
    val completionPending = completionState != completionUpdate.nextState &&
        completionUpdate.completion?.showDone == true
    LaunchedEffect(transferState.tasks) {
        completionState = completionUpdate.nextState
        // Hidden existing-output checks are still unfinished work, even with no visible count.
        if (completionUpdate.nextState.unresolvedTaskIds.isNotEmpty()) showDoneLabel = false
        completionUpdate.completion?.let { feedback ->
            showDoneLabel = feedback.showDone
            if (feedback.showDone) doneNonce++
            if (feedback.celebrate) haptics.success()
        }
    }
    // Unrelated terminal metadata updates must not cancel the timeout and leave Done stuck.
    LaunchedEffect(showDoneLabel, doneNonce) {
        if (showDoneLabel) {
            delay(1800)
            showDoneLabel = false
        }
    }
    // 尚无飞行卡片落袋时显示默认图标而不是数字 0；这条优先于 PAUSED，确保“选完再传”
    // 模式也遵循相同叙事。其余情况保持原有规则：完成或尚未准许显示数字时收为图标。
    val allRemainingTasksAreInFlight = queuePillAllRemainingTasksAreInFlight(
        actualRemaining = downloadRemaining,
        heldCount = heldCount,
    )
    // A successful visible download gets its own short finish even if another task or its
    // following generation failed. Include the frame before the display effect runs.
    val finishingDownload = downloadDisplay.completing || queueDownloadCompletedTask(
        downloadDisplay.task?.taskId, taskSummary.activeDownloadTask, transferState.tasks,
    ) != null
    val collapsedToIcon = allRemainingTasksAreInFlight ||
        (!finishingDownload && mode != PillMode.PAUSED && (
            (allDone && !showDoneLabel && !completionPending) ||
                // Actual work and the previous file's finish hold take effect in this frame,
                // before the countingVisible effect; otherwise a fast handoff flashes the icon.
                (!allDone && !countingVisible && !hasActive)
        ))

    // 普通按钮与胶囊共用同一条宽度弹簧。切换材质实现时右缘仍固定，只向左平滑伸缩，
    // 不会因为图标态改用 GlassButton 而丢掉原先的胶囊变形手感。
    val density = LocalDensity.current
    var contentWidthPx by remember { mutableStateOf(0) }
    var activeQueueMaxWidthPx by remember { mutableStateOf(0) }
    var measuredWidthKey by remember { mutableStateOf<QueuePillWidthKey?>(null) }
    val collapsedWidthPx = with(density) { 40.dp.toPx() } // 22dp 图标 + 左右各 9dp
    var firstMeasure by remember { mutableStateOf(true) }
    var lastAnimatedVisibility by remember { mutableStateOf(visible) }
    var visibilityTransition by remember { mutableStateOf(false) }
    val stableContentWidthPx = if (
        mode == PillMode.COUNTING && measuredWidthKey == widthKey
    ) {
        maxOf(contentWidthPx, activeQueueMaxWidthPx)
    } else {
        contentWidthPx
    }
    val naturalWidthPx = if (collapsedToIcon) collapsedWidthPx else stableContentWidthPx.toFloat()
    val targetWidthPx = if (visible) naturalWidthPx else 0f
    LaunchedEffect(targetWidthPx, visible) {
        if (lastAnimatedVisibility != visible) {
            visibilityTransition = true
            lastAnimatedVisibility = visible
        }
        if (!visible || targetWidthPx > 0f) {
            if (firstMeasure) {
                widthAnim.snapTo(targetWidthPx)
                firstMeasure = false
            } else {
                widthAnim.animateTo(targetWidthPx, Motion.bouncy())
            }
            visibilityTransition = false
        }
    }

    // Route changes use this same width spring, not a second visibility animation. Keep the
    // content measured at its natural width so hidden speed/count changes are ready on return.
    val widthModifier = if (!firstMeasure || !visible) {
        // Read animated width in measurement, as the remote-entry button does. The capsule
        // still takes real layout space, without recomposing its contents on every spring frame.
        Modifier.layout { measurable, constraints ->
            val width = widthAnim.value.roundToInt()
                .coerceIn(constraints.minWidth, constraints.maxWidth)
            val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
            layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
        }
    } else Modifier
    val pillModifier = modifier.height(AppToolbarButtonHeight).then(widthModifier).graphicsLayer {
        // Normal data-driven changes stay opaque; only the final few pixels fade at zero.
        alpha = if (firstMeasure && visible) 1f else
            (widthAnim.value / with(density) { 8.dp.toPx() }).coerceIn(0f, 1f)
    }.queuePillVisibilityEdgeFade {
        // Only route visibility uses the feathered edge. Normal speed/count width changes
        // keep their original opaque shell, and a reversed route change retraces the same fade.
        if (!visibilityTransition || naturalWidthPx <= 0f) 0f else {
            val fade = ((1f - widthAnim.value / naturalWidthPx) / 0.18f).coerceIn(0f, 1f)
            fade * fade * (3f - 2f * fade)
        }
    }

    // 图标态已经是普通入口按钮，不再沿用下方固定毛玻璃胶囊的手写 Surface。
    // 直接复用全局按钮组件后，毛玻璃、钛合金（含钢印）与随机稳定木纹都会自动生效；
    // 一旦出现 Done、速度或数量，仍回到原胶囊实现，不受按钮主题影响。
    if (collapsedToIcon) {
        GlassButton(
            onClick = onClick,
            enabled = visible,
            disabledAlpha = 1f,
            shape = RoundedCornerShape(22.dp),
            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 7.dp),
            enforceMinimumTouchTarget = false,
            textureSeed = QUEUE_ENTRY_BUTTON_TEXTURE_SEED,
            modifier = pillModifier,
        ) {
            Icon(
                imageVector = Icons.Default.Checklist,
                contentDescription = stringResource(R.string.cd_transfer),
                tint = colors.statusConnected,
                modifier = Modifier.size(22.dp)
            )
        }
        return
    }

    // 按压微缩放：本胶囊是顶栏唯一手写 Surface（不经 GlassButton），手感与全局按钮对齐。
    val pillInteraction = remember { MutableInteractionSource() }
    val pillPressed by pillInteraction.collectIsPressedAsState()
    val pillPressScale = animateFloatAsState(
        targetValue = if (pillPressed) 0.95f else 1f,
        animationSpec = if (pillPressed) tween(80) else Motion.bouncy(),
        label = "pillPress"
    )
    Surface(
        onClick = onClick,
        enabled = visible,
        shape = RoundedCornerShape(22.dp),
        color = colors.glassSurface,   // 毛玻璃半透明底（与 "Z传" 一致）
        shadowElevation = 4.dp,
        interactionSource = pillInteraction,
        modifier = pillModifier
            .graphicsLayer {
                scaleX = pillPressScale.value
                scaleY = pillPressScale.value
            }
    ) {
        Box(contentAlignment = Alignment.CenterEnd) {
            // 1) 单文件进度填充（填满当前动画宽度；收起为图标后不显示）。
            if (downloadDisplay.task != null && animateContents) {
                LiquidProgressFill(
                    progress = { downloadDisplay.progress.value },
                    waveEligible = animateContents,
                    seedKey = downloadDisplay.task?.taskId,
                    color = colors.accentBlue.copy(alpha = 0.35f),
                    modifier = Modifier.matchParentSize(),
                )
            }
            // 2) 毛玻璃高光 + 描边叠层（与 "Z传" 同款，略有区别）。
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        brush = Brush.verticalGradient(
                            listOf(colors.glassHighlightTop, colors.glassHighlightBottom)
                        )
                    )
                    .border(
                        width = 1.dp,
                        brush = Brush.verticalGradient(
                            listOf(colors.glassBorderTop, colors.glassBorderBottom)
                        ),
                        shape = RoundedCornerShape(22.dp)
                    )
            )

            // 3) 内容：以自然宽度测量(unbounded)、靠右对齐；宽度动画滞后时左侧溢出被圆角裁掉。
            Box(modifier = Modifier.wrapContentWidth(Alignment.End, unbounded = true)) {
                Box(modifier = Modifier.onGloballyPositioned {
                    contentWidthPx = it.size.width
                    if (measuredWidthKey != widthKey) {
                        measuredWidthKey = widthKey
                        activeQueueMaxWidthPx = it.size.width
                    } else if (
                        mode == PillMode.COUNTING && it.size.width > activeQueueMaxWidthPx
                    ) {
                        activeQueueMaxWidthPx = it.size.width
                    }
                }) {
                    // 模式切换用轻柔交叉淡化；退场内容持有自己的数量/速度快照，不先跳到 0。
                    // 尺寸动画交给外层的弹性宽度弹簧（snap 禁用 AnimatedContent 自带的尺寸
                    // 动画，避免两套叠加）；计数态内部的数字/速度更新不触发转场，原地刷新。
                    AnimatedContent(
                        targetState = Triple(mode, remaining, activeSpeedText to activeSpeed) to (showDoneLabel || completionPending),
                        contentKey = { it.first.first },
                        // 胶囊右缘钉死、向左伸缩：新旧内容必须都锚定右缘（CenterEnd），
                        // 否则容器 snap 到新宽度时，退场内容会从右对齐跳成左对齐（文字漂移）。
                        contentAlignment = Alignment.CenterEnd,
                        transitionSpec = {
                            val entering = if (animateContents) fadeIn(tween(220, delayMillis = 35))
                                else androidx.compose.animation.EnterTransition.None
                            val exiting = if (animateContents) fadeOut(tween(160))
                                else androidx.compose.animation.ExitTransition.None
                            entering.togetherWith(exiting)
                                .using(SizeTransform(clip = false, sizeAnimationSpec = { _, _ -> snap() }))
                        },
                        label = "pillContent"
                    ) { (displayed, displayDoneLabel) ->
                        val (displayedMode, displayedCount, displayedSpeedSnapshot) = displayed
                        val (displayedSpeed, displayedSpeedValue) = displayedSpeedSnapshot
                        when (displayedMode) {
                            PillMode.DONE -> if (displayDoneLabel) {
                                Text(
                                    // 刻意不走字符串资源:所有语言统一显示 "Done"(短暂闪现的
                                    // 状态徽记,当装饰性标识处理,不参与本地化)。
                                    text = "Done",
                                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                    color = colors.statusConnected,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                )
                            } else {
                                // Only a successful download's finish can keep this otherwise
                                // collapsed state mounted. Preserve its width without claiming
                                // the whole batch succeeded (e.g. another batch member failed).
                                Spacer(Modifier.width(with(density) {
                                    contentWidthPx.coerceAtLeast(collapsedWidthPx.toInt()).toDp()
                                }))
                            }
                            PillMode.PAUSED ->
                                AnimatedQueuePillCount(
                                    count = displayedCount,
                                    color = colors.onBackground,
                                    label = "pausedCount",
                                    animate = animateContents,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            PillMode.GENERATING ->
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = stringResource(R.string.queue_pill_generating),
                                        tint = colors.accentPurple,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    AnimatedQueuePillCount(
                                        count = displayedCount,
                                        color = colors.onBackground,
                                        label = "generationCount",
                                        animate = animateContents,
                                    )
                                }
                            PillMode.COUNTING ->
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // 速度在前（仅传输且有速度时显示）。tnum：等宽数字，位数相同则宽度恒定。
                                    if (displayedSpeed != null) {
                                        AnimatedQueuePillValue(
                                            text = displayedSpeed,
                                            value = displayedSpeedValue,
                                            color = colors.accentBlue,
                                            label = "queueSpeed",
                                            style = MaterialTheme.typography.labelMedium,
                                            animate = animateContents,
                                        )
                                    }
                                    // 数字滚动：减少（传输推进）时旧数上滑、新数自下滑入；增加（新入队）反向。
                                    // 尺寸仍 snap 交给外层宽度弹簧；clip 让滑动的数字在行内裁切，像里程表。
                                    AnimatedQueuePillCount(
                                        count = displayedCount,
                                        color = colors.onBackground,
                                        label = "downloadCount",
                                        animate = animateContents,
                                    )
                                }
                        }
                    }
                }
            }
        }
    }
}

/** Erase the closing/opening right edge without painting over the page behind the pill. */
private fun Modifier.queuePillVisibilityEdgeFade(amount: () -> Float): Modifier = drawWithCache {
    val spill = 16.dp.toPx()
    val bounds = Rect(-spill, -spill, size.width + spill, size.height + spill)
    val feather = minOf(24.dp.toPx(), size.width)
    val edge = Brush.horizontalGradient(
        listOf(Color.Transparent, Color.Black),
        startX = (size.width - feather).coerceAtLeast(0f),
        endX = size.width.coerceAtLeast(1f),
    )
    val layerPaint = Paint()
    onDrawWithContent {
        val fade = amount()
        if (fade <= 0f || size.width <= 0f) {
            drawContent()
        } else {
            // Include the existing shadow; an exact-size offscreen layer would introduce a
            // new rectangular shadow crop. The temporary layer isolates DstOut from siblings.
            val canvas = drawContext.canvas
            canvas.saveLayer(bounds, layerPaint)
            try {
                drawContent()
                drawRect(edge, topLeft = bounds.topLeft, size = bounds.size,
                    alpha = fade, blendMode = BlendMode.DstOut)
            } finally {
                canvas.restore()
            }
        }
    }
}

/**
 * 文件列表只会在建立过相机会话后出现；极端恢复场景拿不到类型时沿用原有 Wi-Fi 兜底。
 * 一旦识别过 USB，本次会话即使掉线也必须持续展示 USB 提示。
 */
internal fun disconnectedConnectionType(
    connectionType: CameraConnectionType?
): CameraConnectionType = connectionType ?: CameraConnectionType.WIFI

internal data class DisconnectedCameraPresentation(
    val title: Int,
    val hint: Int,
    val actionLabel: Int?,
)

internal fun disconnectedCameraPresentation(
    connectionType: CameraConnectionType?,
    staMode: Boolean,
): DisconnectedCameraPresentation = when {
    connectionType == CameraConnectionType.USB -> DisconnectedCameraPresentation(
        R.string.usb_connection_lost, R.string.reconnect_camera_usb, null,
    )
    staMode -> DisconnectedCameraPresentation(
        R.string.connection_lost, R.string.reconnect_camera_sta, R.string.reconnect_camera,
    )
    else -> DisconnectedCameraPresentation(
        R.string.connection_lost, R.string.connect_camera_wifi, R.string.open_wifi_settings,
    )
}

internal data class FilterButtonPalette(
    val inactiveIcon: Color,
    val activeIcon: Color,
    val activeMaterial: Color,
)

/**
 * 筛选按钮按实体材质选择刻印与激活指示色。强调色同时驱动轻染、轮廓和图标，
 * 但强度仍由 GlassButton 的统一 active 动画控制，切换主题不会增加额外绘制层。
 */
internal fun filterButtonPalette(
    skin: SkinPreset,
    dark: Boolean,
    defaultInactiveIcon: Color,
    defaultActive: Color,
): FilterButtonPalette = when (skin) {
    SkinPreset.FROSTED_GLASS -> FilterButtonPalette(
        inactiveIcon = defaultInactiveIcon,
        activeIcon = defaultActive,
        activeMaterial = defaultActive,
    )

    SkinPreset.TITANIUM -> {
        FilterButtonPalette(
            inactiveIcon = if (dark) Color(0xFFE4ECEF) else Color(0xFF344149),
            activeIcon = if (dark) Color(0xFFF0FAFF) else Color(0xFF053A54),
            activeMaterial = if (dark) Color(0xFF45A9D8) else Color(0xFF167DA7),
        )
    }

    SkinPreset.WOOD -> {
        FilterButtonPalette(
            inactiveIcon = if (dark) Color(0xFFF1D6A7) else Color(0xFF472A18),
            activeIcon = if (dark) Color(0xFFD8F6E8) else Color(0xFF062D22),
            activeMaterial = if (dark) Color(0xFF43A37B) else Color(0xFF1A7658),
        )
    }

    SkinPreset.CAMERA_CONTROLS -> FilterButtonPalette(
        // 相机键帽在深浅界面里始终是黑色，统一使用冷灰丝印与琥珀状态灯。
        inactiveIcon = Color(0xFFD5D8DA),
        activeIcon = Color(0xFFFFE2A3),
        activeMaterial = Color(0xFFFF9F1A),
    )
}

/** 缩略图只借用材质色相，不复制按钮纹理、投影或高光。 */
internal fun thumbnailThemeBorderColor(skin: SkinPreset, dark: Boolean): Color = when (skin) {
    SkinPreset.FROSTED_GLASS -> if (dark) {
        Color.White.copy(alpha = 0.12f)
    } else {
        Color.Black.copy(alpha = 0.09f)
    }

    SkinPreset.TITANIUM -> if (dark) {
        Color(0xFFD7E2E7).copy(alpha = 0.20f)
    } else {
        Color(0xFF46545B).copy(alpha = 0.17f)
    }

    SkinPreset.WOOD -> if (dark) {
        Color(0xFFE4B979).copy(alpha = 0.20f)
    } else {
        Color(0xFF623519).copy(alpha = 0.17f)
    }

    SkinPreset.CAMERA_CONTROLS -> if (dark) {
        Color(0xFFCDD3D6).copy(alpha = 0.16f)
    } else {
        Color(0xFF23272A).copy(alpha = 0.18f)
    }
}

internal fun stackedThumbnailThemeBorderColor(skin: SkinPreset, dark: Boolean): Color {
    val base = thumbnailThemeBorderColor(skin, dark)
    return base.copy(alpha = (base.alpha * 1.55f).coerceAtMost(0.36f))
}

internal data class SignalBarPalette(
    val lit: Color,
    val unlit: Color,
)

/** 木纹表面使用与胡桃/蜂蜜底色反向的指示灯色，档位靠明暗和格数共同表达。 */
internal fun signalBarPalette(
    skin: SkinPreset,
    dark: Boolean,
    level: Int,
    defaultLit: Color,
    defaultUnlit: Color,
): SignalBarPalette {
    if (skin != SkinPreset.WOOD) return SignalBarPalette(defaultLit, defaultUnlit)

    val lit = if (dark) {
        when {
            level >= 4 -> Color(0xFFA8E7BC) // 胡桃木上的柔和薄荷绿
            level >= 2 -> Color(0xFFFFD58A) // 暖金色，与木纹同族但亮度充分
            else -> Color(0xFFFF9D91)       // 低信号保持克制的珊瑚红警示
        }
    } else {
        when {
            level >= 4 -> Color(0xFF164F32) // 蜂蜜木上的深森林绿
            level >= 2 -> Color(0xFF4B2A12) // 深琥珀棕，不与橙色木纹融在一起
            else -> Color(0xFF8A2025)       // 深酒红，弱信号仍清楚可辨
        }
    }
    val unlitBase = if (dark) Color(0xFFFFE4B5) else Color(0xFF321D10)
    return SignalBarPalette(lit = lit, unlit = unlitBase.copy(alpha = 0.34f))
}

/** RSSI 的周期更新只在这个小范围内重组，不再使照片页正文和网格失效。 */
@Composable
private fun FileListSignalPill(
    cameraViewModel: CameraViewModel,
    pulseTrigger: Int,
) {
    val state by remember(cameraViewModel) {
        cameraViewModel.state
            .map(CameraState::toFileListSignalUiState)
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = cameraViewModel.state.value.toFileListSignalUiState(),
    )
    SignalPill(
        rssi = state.rssi,
        connected = state.connected,
        pulseTrigger = pulseTrigger,
        connectionType = state.connectionType,
        staMode = state.staMode,
        onStaDisconnectedClick = cameraViewModel::retryStaConnection,
    )
}

/**
 * 连接状态毛玻璃按钮：AP 显示信号格与 dBm，STA 显示专属拓扑状态，USB 显示经典三叉标；
 * AP 断开进入 Wi-Fi 设置，STA 断开重试局域网发现，USB 断开则等待重新插线。
 * [pulseTrigger] 递增时按钮轻微放大再弹性缩回（断开时点缩略图的"病因指向"反馈）。
 * "Z传"页与队列页顶栏共用。
 */
@Composable
fun SignalPill(
    rssi: Int?,
    connected: Boolean,
    pulseTrigger: Int = 0,
    connectionType: CameraConnectionType? = null,
    staMode: Boolean = false,
    onStaDisconnectedClick: () -> Unit = {},
) {
    val colors = AppTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val usbMode = connectionType == CameraConnectionType.USB
    val mode = signalPillMode(connectionType, staMode, connected, rssi)
    val online = mode == SignalPillMode.USB_ONLINE ||
        mode == SignalPillMode.STA_ONLINE || mode == SignalPillMode.WIFI_ONLINE
    LaunchedEffect(online) { if (!online) expanded = false }
    val r = rssi ?: -999
    // dBm 越接近 0 越强。判定从严：满格只给极好信号，稍差立刻掉格。
    //  -30↑ 满格 / -45↑ 三格 / -55↑ 两格 / -65↑ 一格 / 更弱 0 格。
    val level = when {
        r >= -30 -> 4
        r >= -45 -> 3
        r >= -55 -> 2
        r >= -65 -> 1
        else -> 0
    }
    val color = when {
        !online -> colors.statusError
        usbMode || staMode -> colors.accentBlue
        level == 4 -> colors.statusConnected
        level >= 2 -> colors.accentOrange
        else -> colors.statusError
    }
    val skin = LocalButtonTexturePalette.current?.skin ?: SkinPreset.FROSTED_GLASS
    val dark = colors.background.luminance() < 0.5f
    val signalBars = remember(skin, dark, level, color, colors.onSurfaceVariant) {
        signalBarPalette(
            skin = skin,
            dark = dark,
            level = level,
            defaultLit = color,
            defaultUnlit = colors.onSurfaceVariant.copy(alpha = 0.28f),
        )
    }

    // 强调动画：trigger 递增时轻微放大、再弹性缩回（比左右抖动柔和）。
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(pulseTrigger) {
        if (pulseTrigger > 0) {
            pulse.animateTo(1.15f, tween(120, easing = FastOutSlowInEasing))
            pulse.animateTo(1f, Motion.bouncy())
        }
    }
    // 断开呼吸：整个按钮持续轻微放大缩小，把“该重连相机了”顶到眼前。仅断开时
    // 组合 infinite transition，在线零开销；值在 graphicsLayer
    // 里读，每帧只更新图层不重组。与 pulse 强调相乘叠加，互不打架。
    val breath = if (!online) {
        rememberInfiniteTransition(label = "signalBreath").animateFloat(
            initialValue = 1f, targetValue = 1.09f,
            animationSpec = infiniteRepeatable(tween(550, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "signalBreathScale"
        )
    } else null

    val context = LocalContext.current
    GlassButton(
        onClick = {
            if (usbMode) {
                if (online) expanded = !expanded
            } else if (staMode) {
                expanded = false
                if (!connected) {
                    onStaDisconnectedClick()
                }
            } else if (online) expanded = !expanded
            // 断开态：断连图标即"去连 Wi-Fi"的入口，跳系统 Wi-Fi 设置（与连接页
            // 的 Wi-Fi 按钮同款行为）；离线时展开 dBm 本来就无意义。
            else if (!usbMode) try {
                context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            } catch (_: Exception) {}
        },
        shape = RoundedCornerShape(22.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
        enforceMinimumTouchTarget = false,
        // 顶栏按钮统一 36dp 高；信号条内容 15dp，在按钮内垂直居中。
        modifier = Modifier
            .height(AppToolbarButtonHeight)
            // 收起状态与筛选按钮共用 40dp 宽度基线；展开的 dBm 文本仍可自然增宽。
            .widthIn(min = TOP_BAR_COMPACT_BUTTON_MIN_WIDTH)
            .graphicsLayer {
                val s = pulse.value * (breath?.value ?: 1f)
                scaleX = s
                scaleY = s
            }
    ) {
        // dBm 文本用 AnimatedVisibility 逐帧驱动宽度+透明度，按钮宽度随内容自然过渡。
        // 不能用 animateContentSize + if(expanded)：那是"内容瞬间增删、容器尺寸补动画"，
        // 文字会凭空闪现/先消失再缩壳，且外层 spacedBy 间距在元素移除瞬间跳变。
        // 单一子元素（外层 spacedBy 不参与），文字的起始间距放进动画宽度内一起过渡。
        // 内容高度锁定为信号条高度：文字比信号条略高，靠 unbounded 溢出居中进 padding，
        // 展开/收起时按钮高度不跳动。
        Row(
            modifier = Modifier.height(15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // AP、STA、USB 各自使用独立图形；连接状态变化时交叉淡化切换。
            Crossfade(
                targetState = mode,
                animationSpec = tween(220),
                label = "signalMode"
            ) { mode ->
                when (mode) {
                    SignalPillMode.USB_ONLINE,
                    SignalPillMode.USB_OFFLINE -> ClassicUsbIcon(
                            tint = if (mode == SignalPillMode.USB_ONLINE) colors.accentBlue else colors.statusError,
                            modifier = Modifier
                                .wrapContentHeight(unbounded = true)
                                .size(18.dp),
                        )

                    SignalPillMode.STA_ONLINE,
                    SignalPillMode.STA_OFFLINE -> StaSignalIcon(
                        connected = mode == SignalPillMode.STA_ONLINE,
                        tint = color,
                        modifier = Modifier
                            .wrapContentHeight(unbounded = true)
                            .size(19.dp),
                    )

                    SignalPillMode.WIFI_ONLINE -> Row(
                            modifier = Modifier.fillMaxHeight(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                        ) {
                            repeat(4) { i ->
                                val lit = i < level.coerceAtLeast(1)
                                Box(
                                    modifier = Modifier
                                        .width(4.dp)
                                        .height((6 + i * 3).dp)
                                        .clip(RoundedCornerShape(1.5.dp))
                                        .background(if (lit) signalBars.lit else signalBars.unlit),
                                )
                            }
                        }

                    SignalPillMode.WIFI_OFFLINE -> Icon(
                            Icons.Default.WifiOff,
                            contentDescription = stringResource(R.string.camera_not_connected),
                            tint = colors.statusError,
                            modifier = Modifier
                                .wrapContentHeight(unbounded = true)
                                .size(18.dp),
                        )
                }
            }
            AnimatedVisibility(
                visible = expanded && online && !staMode,
                // 展开带一点弹性（与胶囊同款手感），从左侧展开、文字先露出开头。
                enter = expandHorizontally(
                    animationSpec = Motion.bouncy(),
                    expandFrom = Alignment.Start
                ) + fadeIn(),
                // 收起不用弹簧：宽度弹向 0 以下没有意义，干脆利落更自然。
                exit = shrinkHorizontally(
                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                    shrinkTowards = Alignment.Start
                ) + fadeOut(tween(160))
            ) {
                Text(
                    text = if (usbMode) stringResource(R.string.connection_usb) else "$r dBm",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = if (usbMode) color else signalBars.lit,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .wrapContentHeight(unbounded = true)
                )
            }
        }
    }
}

internal enum class SignalPillMode {
    WIFI_OFFLINE,
    WIFI_ONLINE,
    STA_OFFLINE,
    STA_ONLINE,
    USB_ONLINE,
    USB_OFFLINE,
}

internal fun signalPillMode(
    connectionType: CameraConnectionType?,
    staMode: Boolean,
    connected: Boolean,
    rssi: Int?,
): SignalPillMode = when {
    connectionType == CameraConnectionType.USB -> if (connected) SignalPillMode.USB_ONLINE else SignalPillMode.USB_OFFLINE
    staMode -> if (connected) SignalPillMode.STA_ONLINE else SignalPillMode.STA_OFFLINE
    connected && rssi != null -> SignalPillMode.WIFI_ONLINE
    else -> SignalPillMode.WIFI_OFFLINE
}

/** STA does not expose a meaningful client-Wi-Fi RSSI, so connected state stays visually full. */
@Composable
private fun StaSignalIcon(
    connected: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(
        if (connected) R.string.sta_signal_connected
        else R.string.sta_signal_disconnected_reconnect,
    )
    Canvas(
        modifier = modifier.semantics { contentDescription = description },
    ) {
        val unit = size.minDimension / 19f
        val barWidth = 3.2f * unit
        val gap = 1.65f * unit
        val bottom = size.height * 0.88f
        val barHeights = floatArrayOf(5f, 8f, 11f, 14f).map { it * unit }
        val totalWidth = barWidth * barHeights.size + gap * (barHeights.size - 1)
        val startX = (size.width - totalWidth) / 2f
        val barColor = if (connected) tint else tint.copy(alpha = 0.28f)

        barHeights.forEachIndexed { index, height ->
            drawRoundRect(
                color = barColor,
                topLeft = Offset(startX + index * (barWidth + gap), bottom - height),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(1.35f * unit),
            )
        }

        if (!connected) {
            drawLine(
                color = tint,
                start = Offset(size.width * 0.15f, size.height * 0.12f),
                end = Offset(size.width * 0.87f, size.height * 0.88f),
                strokeWidth = 2.15f * unit,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun GroupHeader(
    group: FileGroup,
    collapsed: Boolean,
    onToggleCollapse: () -> Unit,
    onTransferGroup: (List<NikonCamera.FileInfo>, Rect?) -> Unit
) {
    val colors = AppTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 日期 + 展开箭头 + 张数合并为一颗毛玻璃"日期胶囊"，整颗可点切换收起/展开：
        // 触点比原来的小图标大得多，规格与右侧"传输"按钮同语言（28dp 高、8dp 圆角）。
        // 箭头用旋转动画（收起朝下、展开转 180°），比图标切换更顺滑。
        val chevron = animateFloatAsState(
            targetValue = if (collapsed) 0f else 180f,
            label = "chevron"
        )
        GlassButton(
            onClick = onToggleCollapse,
            shape = RoundedCornerShape(14.dp),   // 半高全圆，胶囊观感
            contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier.height(28.dp)
        ) {
            Text(
                text = if (group.date == UNKNOWN_DATE_KEY) stringResource(R.string.unknown_date)
                       else remember(group.date) { formatDateHeader(group.date) },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = colors.onBackground
            )
            Icon(
                Icons.Default.ExpandMore,
                contentDescription = stringResource(if (collapsed) R.string.cd_expand else R.string.cd_collapse),
                tint = colors.accentBlue,
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = chevron.value }
            )
            // 仅数字（去掉"张"），tnum 等宽，界面更简约
            AnimatedContent(
                targetState = group.files.size,
                transitionSpec = {
                    (slideInVertically { it / 2 } + fadeIn(tween(140)))
                        .togetherWith(slideOutVertically { -it / 2 } + fadeOut(tween(100)))
                        .using(SizeTransform(clip = true, sizeAnimationSpec = { _, _ -> snap() }))
                },
                label = "dateGroupCount",
            ) { count ->
                Text(
                    text = "$count",
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.weight(1f))
        // 整组传输始终允许再次加入；任务执行时分别检查原片和边框是否已经存在。
        // 按钮在根坐标系的 bounds 供"整组吸入"动画定位起飞点。
        // Bounds are consumed only by a click. Layout/scroll updates must not recompose the header.
        val plusCoordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
        GlassButton(
            onClick = { onTransferGroup(group.files, plusCoordinates[0].validBoundsInRoot()) },
            enabled = group.files.isNotEmpty(),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .width(40.dp)
                .height(28.dp)
                .onGloballyPositioned { plusCoordinates[0] = it },
            contentPadding = PaddingValues(horizontal = 10.dp),
            enforceMinimumTouchTarget = false,
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = stringResource(R.string.cd_transfer_group),
                tint = colors.accentBlue,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

internal fun buildThumbnailGridItems(
    files: List<NikonCamera.FileInfo>,
    burstIdByHandle: Map<Int, String>,
    collapseBurstPhotos: Boolean,
    expandedBurstIds: Set<String>
): List<ThumbnailGridItem> {
    if (!collapseBurstPhotos || burstIdByHandle.isEmpty()) {
        return files.map { file ->
            ThumbnailGridItem.Photo(file, burstId = burstIdByHandle[file.handle])
        }
    }

    // 先按当前筛选后的日期组收集成员。筛选可能令原本 ≥3 张的连拍只剩 1 张；
    // 单张不再画“合集”，避免用户为看一张照片还要多点一次。
    // Keep member order identical to the filtered list without allocating a Pair and an
    // intermediate full-size list for every member whenever a collection is toggled.
    val visibleBursts = HashMap<String, MutableList<NikonCamera.FileInfo>>()
    files.forEach { file ->
        val burstId = burstIdByHandle[file.handle] ?: return@forEach
        visibleBursts.getOrPut(burstId) { ArrayList() }.add(file)
    }
    val collected = HashSet<String>()
    val result = ArrayList<ThumbnailGridItem>(files.size)

    files.forEach { file ->
        val burstId = burstIdByHandle[file.handle]
        val members = burstId?.let(visibleBursts::get)
        if (burstId == null || members == null || members.size < 2) {
            result += ThumbnailGridItem.Photo(file, burstId = burstId)
        } else if (collected.add(burstId)) {
            result += ThumbnailGridItem.BurstCollection(burstId, members)
            if (burstId in expandedBurstIds) {
                members.forEach { member ->
                    result += ThumbnailGridItem.Photo(
                        file = member,
                        burstId = burstId
                    )
                }
            }
        }
    }
    return result
}

internal fun thumbnailGridIndexForKey(
    groups: List<FileGroup>,
    collapsedDates: Set<String>,
    burstIdByHandle: Map<Int, String>,
    collapseBurstPhotos: Boolean,
    expandedBurstIds: Set<String>,
    key: Any,
): Int? {
    var index = 0
    for (group in groups) {
        index++ // Date header
        if (group.date in collapsedDates) continue
        val items = buildThumbnailGridItems(group.files, burstIdByHandle, collapseBurstPhotos, expandedBurstIds)
        val offset = items.indexOfFirst { it.key == key }
        if (offset >= 0) return index + offset
        index += items.size
    }
    return null
}

/** Keeps an expanded burst expanded when camera-side deletion changes its derived collection id. */
internal fun reconciledExpandedBurstIds(
    previousGroups: List<BurstPhotoGroup>,
    currentGroups: List<BurstPhotoGroup>,
    expandedIds: Set<String>,
): Set<String> {
    if (expandedIds.isEmpty() || currentGroups.isEmpty()) return emptySet()
    val currentIds = currentGroups.mapTo(HashSet(currentGroups.size)) { it.id }
    val reconciled = expandedIds
        .filterTo(LinkedHashSet()) { it in currentIds }
    if (previousGroups == currentGroups) return reconciled
    val previouslyExpandedGroups = previousGroups.filter { it.id in expandedIds }
    if (previouslyExpandedGroups.isEmpty()) return reconciled

    val successorIdsByFile = HashMap<PublishedCameraFileIdentity, MutableSet<String>>()
    currentGroups.forEach { group ->
        group.files.forEach { file ->
            successorIdsByFile
                .getOrPut(file.publishedIdentity()) { LinkedHashSet(1) }
                .add(group.id)
        }
    }
    previouslyExpandedGroups.asSequence()
        .flatMap { it.files.asSequence() }
        .mapNotNull { successorIdsByFile[it.publishedIdentity()] }
        .forEach(reconciled::addAll)
    return reconciled
}

private class ThumbnailGridTransitionState(
    val filterRevealTick: Int = 0,
    val filterRevealWindow: Boolean = false,
    val exitingExportHandles: Set<Int> = emptySet(),
    val exportReflowActive: Boolean = false,
    val cameraCatalogReflowActive: Boolean = false,
    val cameraCatalogAffectedDates: Set<String> = emptySet(),
    val returnFocusKey: Any? = null,
    val returnFocusNonce: Int = 0,
    val onExportExitFinished: (Int) -> Unit = {},
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThumbnailGrid(
    groups: List<FileGroup>,
    transferState: FileListTransferUiState,
    queuedIndexByHandle: Map<Int, Int>,
    activeProgressFlow: StateFlow<ActiveTransferProgress?>,
    isLoading: Boolean,
    transfersBusy: Boolean,
    allowRemoteThumbnails: Boolean,
    collapsedDates: MutableMap<String, Boolean>,
    cameraViewModel: CameraViewModel,
    onTransferGroup: (List<NikonCamera.FileInfo>, Rect?) -> Unit,
    onTapFile: (NikonCamera.FileInfo) -> Unit,
    onPreview: (NikonCamera.FileInfo, Rect) -> Unit,
    onPreviewBurst: (String, List<NikonCamera.FileInfo>, Rect) -> Unit,
    cellBoundsRegistry: VisibleItemBoundsRegistry<Int>,
    burstBoundsRegistry: VisibleItemBoundsRegistry<String>,
    burstHandles: Set<Int>,
    burstIdByHandle: Map<Int, String>,
    expandedBursts: MutableMap<String, Boolean>,
    expandedBurstIds: Set<String>,
    contentPadding: PaddingValues,
    gridState: LazyGridState,
    transition: ThumbnailGridTransitionState = ThumbnailGridTransitionState(),
    modifier: Modifier = Modifier,
) {
    val tasks = transferState.tasks
    val existingExportIndex = transferState.existingExportIndex
    val existingExportRevision = transferState.existingExportRevision
    val storageMode = transferState.storageMode
    val columns = LocalAdaptiveLayoutMetrics.current.effectivePhotoColumns(transferState.thumbnailColumns)
    val tapToPreview = transferState.tapToPreview
    val collapseBurstPhotos = transferState.collapseBurstPhotos
    val filterRevealTick = transition.filterRevealTick
    val filterRevealWindow = transition.filterRevealWindow
    val exitingExportHandles = transition.exitingExportHandles
    val exportReflowActive = transition.exportReflowActive
    val cameraCatalogReflowActive = transition.cameraCatalogReflowActive
    val cameraCatalogAffectedDates = transition.cameraCatalogAffectedDates
    val returnFocusKey = transition.returnFocusKey
    val returnFocusNonce = transition.returnFocusNonce
    val onExportExitFinished = transition.onExportExitFinished
    val colors = AppTheme.colors
    val thumbnailSkin = LocalButtonTexturePalette.current?.skin ?: SkinPreset.FROSTED_GLASS
    val thumbnailDark = colors.background.luminance() < 0.5f
    val thumbnailBorderColor = remember(thumbnailSkin, thumbnailDark) {
        thumbnailThemeBorderColor(thumbnailSkin, thumbnailDark)
    }
    // Cached and newly loaded first-screen cells share one entrance, without per-cell jobs or
    // added layout/scale work. The settled state stays at 1 for scrolling and subsequent scans.
    val firstBatchOpacity = rememberThumbnailBatchEntrance(groups.isNotEmpty())
    val firstBatchAlpha: () -> Float = remember(firstBatchOpacity) { { firstBatchOpacity.value } }

    // 日期展开/收起动画（手风琴方案；不用条目位移动画——它对"被推出屏幕的条目"有框架级
    // 边缘悬停，对"从屏外移入"的条目又根本不生效，大日期组收起时什么动画都看不到）：
    // - 收起：真实的高度收合。收起瞬间只保留该组当前可见的前 keep 个格子参与动画
    //  （其余在屏外，立即移除、无感知）；这些格子按 collapseProgress 收合高度并淡出，
    //   下方内容随布局逐帧连续上移——是布局本身在变化，不经过位移动画器，无任何钳制。
    //   行间距烘焙在格子内部（底部 6dp），随高度一起收合，动画结束零跳变。
    // - 展开：瞬时重排 + 被展开组格子的级联入场（淡入+放大）。不做反向增高动画：
    //   格子从 0 高度长起时视口会一次性容纳数百行，组合成本爆炸。
    var collapsing by remember { mutableStateOf<CollapsingGroup?>(null) }
    val collapseProgress = remember { Animatable(1f) }
    val toggleScope = rememberCoroutineScope()
    var recentlyExpanded by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(recentlyExpanded) {
        if (recentlyExpanded != null) {
            delay(600)   // 入场窗口：展开瞬间组成的格子播入场，之后滚动进入的不播
            recentlyExpanded = null
        }
    }

    // 连拍展开/收起只做一次原子模型更新。成员的出现/消失与所有存量条目的重排均交给
    // Foundation 1.7 的 LazyGrid animateItem：不裁剪屏外成员、不分批、不逐排改模型。
    var burstReflowActive by remember { mutableStateOf(false) }
    var activeBurstReflowId by remember { mutableStateOf<String?>(null) }
    var burstAnimationBusy by remember { mutableStateOf(false) }
    val burstScope = rememberCoroutineScope()
    var burstAnimationJob by remember { mutableStateOf<Job?>(null) }

    // 设置切换会直接替换网格展示模型；取消尚未完成的展开/收起任务，避免旧协程
    // 在新模型生效后晚一帧写回展开状态或留下半程 placement 动画。
    LaunchedEffect(collapseBurstPhotos) {
        burstAnimationJob?.cancel()
        burstAnimationJob = null
        burstAnimationBusy = false
        burstReflowActive = false
        activeBurstReflowId = null
    }

    val itemsByDate = remember(
        groups,
        burstIdByHandle,
        collapseBurstPhotos,
        expandedBurstIds
    ) {
        groups.associate { group ->
            group.date to buildThumbnailGridItems(
                files = group.files,
                burstIdByHandle = burstIdByHandle,
                collapseBurstPhotos = collapseBurstPhotos,
                expandedBurstIds = expandedBurstIds
            )
        }
    }

    // “未传输”筛选的单格退场原本由 ThumbnailCell 回调完成。折叠合集里的成员不会
    // compose，必须在这里直接结算，否则它会永远滞留在过滤快照中。
    val hasExitingExports = exitingExportHandles.isNotEmpty()
    val hiddenBurstHandles = remember(itemsByDate, expandedBurstIds, hasExitingExports) {
        if (!hasExitingExports) emptySet() else itemsByDate.values.asSequence()
            .flatten()
            .filterIsInstance<ThumbnailGridItem.BurstCollection>()
            .filter { it.id !in expandedBurstIds }
            .flatMap { it.files.asSequence() }
            .mapTo(HashSet()) { it.handle }
    }
    // The caller can pass live SnapshotStateMap.keys; do not memoize that mutable view.
    val hiddenExitingHandles = if (exitingExportHandles.isEmpty()) emptySet()
        else exitingExportHandles.intersect(hiddenBurstHandles)
    LaunchedEffect(hiddenExitingHandles) {
        hiddenExitingHandles.forEach(onExportExitFinished)
    }

    val toggleBurstCollection: (String) -> Unit = { burstId ->
        if (!burstAnimationBusy && collapsing == null && !cameraCatalogReflowActive) {
            burstAnimationBusy = true
            burstAnimationJob = burstScope.launch {
                try {
                    val exists = itemsByDate.values.asSequence()
                        .flatten()
                        .filterIsInstance<ThumbnailGridItem.BurstCollection>()
                        .any { it.id == burstId }
                    if (!exists) return@launch

                    // 先让所有条目的 animateItem 节点进入同一个重排窗口，再在下一帧只提交
                    // 一次最终列表。无论连拍有几张，所有既有照片、合集和标题共享同一起点。
                    activeBurstReflowId = burstId
                    burstReflowActive = true
                    withFrameNanos { }
                    if (burstId in expandedBurstIds) {
                        expandedBursts.remove(burstId)
                    } else {
                        expandedBursts[burstId] = true
                    }
                    delay((BURST_REFLOW_DURATION_MS + 48).toLong())
                } finally {
                    burstReflowActive = false
                    activeBurstReflowId = null
                    burstAnimationBusy = false
                }
            }
        }
    }

    // 后台缩略图填充已移入 CameraViewModel.startThumbnailFill（与连接同生共死、
    // 与页面无关——停在队列页也照常推进）；本页只负责可见格子的即时加载。

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(columns.coerceIn(1, 8)),
        modifier = modifier,
        contentPadding = contentPadding,
        // 竖向行距烘焙在每个格子底部（6dp），随收合动画一起缩放；这里只留横向间距。
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        groups.forEach { group ->
            val collapsed = collapsedDates[group.date] == true
            val collapsingThis = collapsing?.date == group.date
            val groupItems = itemsByDate[group.date].orEmpty()
            // Only the date groups with actual camera additions/removals own item motion.
            // Unchanged groups do not acquire per-cell placement work on every catalog update.
            val cameraCatalogAffectsGroup = cameraCatalogReflowActive &&
                group.date in cameraCatalogAffectedDates
            // 所有既有格位——照片、合集、日期标题——严格共享同一个 placementSpec。
            // 空闲时传 null，但 animateItem 节点始终存在，不会因临时挂载 modifier 错帧。
            val placementSpec = when {
                collapsingThis -> null
                burstReflowActive -> tween<IntOffset>(
                    durationMillis = BURST_REFLOW_DURATION_MS,
                    easing = FastOutSlowInEasing
                )
                cameraCatalogAffectsGroup -> tween<IntOffset>(
                    durationMillis = CAMERA_CATALOG_REFLOW_DURATION_MS,
                    easing = FastOutSlowInEasing,
                )
                exportReflowActive -> tween<IntOffset>(
                    durationMillis = 280,
                    easing = FastOutSlowInEasing
                )
                else -> null
            }
            // 分组头整行跨列，保持与列表模式一致的分组语义
            item(
                span = { GridItemSpan(maxLineSpan) },
                key = "header_${group.date}",
                contentType = "header"
            ) {
                Column(
                    modifier = Modifier.animateItem(
                        fadeInSpec = if (cameraCatalogAffectsGroup) {
                            tween(CAMERA_CATALOG_ENTER_DURATION_MS, easing = FastOutSlowInEasing)
                        } else {
                            null
                        },
                        placementSpec = placementSpec,
                        fadeOutSpec = if (cameraCatalogAffectsGroup) {
                            tween(CAMERA_CATALOG_EXIT_DURATION_MS, easing = FastOutSlowInEasing)
                        } else {
                            null
                        },
                    )
                ) {
                    Spacer(modifier = Modifier.height(4.dp))
                    GroupHeader(
                        group = group,
                        // 收合动画进行中箭头即刻转向，不等动画结束。
                        collapsed = collapsed || collapsingThis,
                        onToggleCollapse = {
                            // 日期与连拍都在改变同一网格布局，任一收合进行中都忽略再次点击，
                            // 防止两套高度动画同帧竞争。
                            if (collapsing == null && !burstAnimationBusy &&
                                !cameraCatalogReflowActive
                            ) {
                                if (collapsed) {
                                    // 展开：瞬时重排 + 该组格子级联入场。
                                    recentlyExpanded = group.date
                                    collapsedDates[group.date] = false
                                } else {
                                    recentlyExpanded = null
                                    toggleScope.launch {
                                        // 只保留当前可见的格子（+一行缓冲）参与收合动画。
                                        val visible = gridState.layoutInfo.visibleItemsInfo
                                        val headerIndex = visible.firstOrNull {
                                            it.key == "header_${group.date}"
                                        }?.index
                                        // Global lazy indices count each cell once, including spans.
                                        // Inspect the visible window instead of scanning a large day.
                                        val visibleCount = if (headerIndex == null) 0 else {
                                            ((visible.maxOfOrNull { it.index } ?: headerIndex) - headerIndex)
                                                .coerceIn(0, groupItems.size)
                                        }
                                        if (visibleCount == 0) {
                                            collapsedDates[group.date] = true
                                        } else {
                                            collapsing = CollapsingGroup(group.date, visibleCount + columns)
                                            collapseProgress.snapTo(1f)
                                            collapseProgress.animateTo(0f, tween(300, easing = FastOutSlowInEasing))
                                            collapsedDates[group.date] = true
                                            collapsing = null
                                        }
                                    }
                                }
                            }
                        },
                        onTransferGroup = onTransferGroup
                    )
                    // 头到首行的间距（行距已烘焙进格子底部，这里补足到与原 spacedBy 一致）。
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
            // 收起的分组不 emit cell：ThumbnailCell 不 compose → 不触发 GetThumb，
            // 从而"锁起来"的缩略图不加载；展开后 cell 重新 emit 才恢复加载。
            // 收合动画期间保留可见的前 keep 个格子，随 collapseProgress 收合。
            if (!collapsed || collapsingThis) {
                val displayedItems = if (collapsingThis) {
                    groupItems.take(collapsing?.keep ?: 0)
                } else groupItems
                itemsIndexed(
                    displayedItems,
                    key = { _, item -> item.key },
                    contentType = { _, item -> item.reuseContentType }
                ) { index, item ->
                    // 照片与合集必须由完全相同的外层节点拥有尺寸和 placement 动画。
                    // 只有本次操作合集的成员允许淡入/淡出。其他已展开合集即使被重排，
                    // 也只使用与普通照片相同的 placement，不能重新触发透明度动画。
                    val animateBurstMemberAppearance =
                        burstReflowActive &&
                            item is ThumbnailGridItem.Photo &&
                            item.burstId == activeBurstReflowId
                    Box(
                        modifier = Modifier
                            .animateItem(
                                fadeInSpec = if (animateBurstMemberAppearance) {
                                    tween(
                                        BURST_MEMBER_ENTER_DURATION_MS,
                                        easing = FastOutSlowInEasing
                                    )
                                } else if (cameraCatalogAffectsGroup) {
                                    tween(
                                        CAMERA_CATALOG_ENTER_DURATION_MS,
                                        easing = FastOutSlowInEasing,
                                    )
                                } else {
                                    null
                                },
                                placementSpec = placementSpec,
                                fadeOutSpec = if (animateBurstMemberAppearance) {
                                    tween(
                                        BURST_MEMBER_EXIT_DURATION_MS,
                                        easing = FastOutSlowInEasing
                                    )
                                } else if (cameraCatalogAffectsGroup) {
                                    tween(
                                        CAMERA_CATALOG_EXIT_DURATION_MS,
                                        easing = FastOutSlowInEasing,
                                    )
                                } else {
                                    null
                                }
                            )
                            .then(
                                if (collapsingThis) {
                                    Modifier.collapseHeight { collapseProgress.value }
                                } else {
                                    Modifier
                                }
                            )
                            .padding(bottom = 6.dp)
                            .aspectRatio(1f)
                    ) {
                        when (item) {
                            is ThumbnailGridItem.BurstCollection -> {
                                val expanded = item.id in expandedBurstIds
                                BurstCollectionCell(
                                    collectionId = item.id,
                                    files = item.files,
                                    expanded = expanded,
                                    transfersBusy = transfersBusy,
                                    loadEnabled = !collapsingThis,
                                    allowRemoteThumbnails = allowRemoteThumbnails,
                                    cameraViewModel = cameraViewModel,
                                    onTransferGroup = onTransferGroup,
                                    onToggle = { toggleBurstCollection(item.id) },
                                    onPreviewFirst = { rect ->
                                        onPreviewBurst(item.id, item.files, rect)
                                    },
                                    onCoordinatesChanged = { coordinates ->
                                        if (coordinates == null) burstBoundsRegistry.remove(item.id)
                                        else burstBoundsRegistry[item.id] = coordinates
                                    },
                                    returnFocusNonce = returnFocusNonce.takeIf { returnFocusKey == item.key },
                                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = firstBatchAlpha() }
                                )
                            }
                            is ThumbnailGridItem.Photo -> {
                                val file = item.file
                                val transferred = remember(
                                    file,
                                    existingExportIndex,
                                    existingExportRevision,
                                    storageMode,
                                ) {
                                    isTransferredOriginal(
                                        file,
                                        existingExportIndex,
                                        storageMode,
                                    )
                                }
                                ThumbnailCell(
                                    file = file,
                                    task = queuedIndexByHandle[file.handle]
                                        ?.let(tasks::getOrNull)
                                        ?.takeIf { it.file.handle == file.handle },
                                    transferred = transferred,
                                    activeProgressFlow = activeProgressFlow,
                                    themeBorderColor = thumbnailBorderColor,
                                    transfersBusy = transfersBusy,
                                    allowRemoteThumbnail = allowRemoteThumbnails,
                                    loadEnabled = !collapsingThis,
                                    cameraViewModel = cameraViewModel,
                                    onTapFile = onTapFile,
                                    onPreview = onPreview,
                                    tapToPreview = tapToPreview,
                                    cellBoundsRegistry = cellBoundsRegistry,
                                    entryAlpha = firstBatchAlpha,
                                    inBurst = file.handle in burstHandles,
                                    animateBurstBadgeRemoval = cameraCatalogAffectsGroup,
                                    inExpandedBurstCollection =
                                        collapseBurstPhotos &&
                                            item.burstId != null &&
                                            item.burstId in expandedBurstIds,
                                    // 连拍展开不参与缩放；这里只保留原有日期与筛选入场。
                                    reveal =
                                        group.date == recentlyExpanded || filterRevealWindow,
                                    // A few short row steps, not a long per-photo queue: cached
                                    // dates respond immediately even with many visible columns.
                                    revealDelayMs = if (group.date == recentlyExpanded)
                                        ((index / columns.coerceIn(1, 4)).coerceAtMost(4) * 18).toLong()
                                    else (index.coerceAtMost(18) * 15).toLong(),
                                    revealKey = filterRevealTick,
                                    exiting = file.handle in exitingExportHandles,
                                    returnFocusNonce = returnFocusNonce.takeIf { returnFocusKey == item.key },
                                    onExitFinished = onExportExitFinished,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
            }
        }

        if (isLoading) {
            item(span = { GridItemSpan(maxLineSpan) }) { LoadingMoreRow() }
        }
    }
}

@Composable
private fun BurstCollectionCell(
    collectionId: String,
    files: List<NikonCamera.FileInfo>,
    expanded: Boolean,
    transfersBusy: Boolean,
    loadEnabled: Boolean,
    allowRemoteThumbnails: Boolean,
    cameraViewModel: CameraViewModel,
    onTransferGroup: (List<NikonCamera.FileInfo>, Rect?) -> Unit,
    onToggle: () -> Unit,
    onPreviewFirst: (Rect) -> Unit,
    onCoordinatesChanged: (LayoutCoordinates?) -> Unit,
    returnFocusNonce: Int? = null,
    modifier: Modifier = Modifier
) {
    val colors = AppTheme.colors
    val a11y = stringResource(R.string.burst_collection_a11y, files.size)
    val returnFocusPulse = rememberPreviewReturnPulse(collectionId, returnFocusNonce)
    // Store layout references; root bounds are needed only for a click/long press or queue flight.
    val plusCoordinatesRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val collectionCoordinatesRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val latestOnPreviewFirst by rememberUpdatedState(onPreviewFirst)
    val latestOnCoordinatesChanged by rememberUpdatedState(onCoordinatesChanged)
    DisposableEffect(collectionId) {
        // LazyGrid 可复用同 contentType 的组合槽；以真实 id 为 key，复用到下一合集前
        // 先精确清掉旧 id 的坐标，避免普通 HashMap 留下不可见的历史项。
        onDispose { onCoordinatesChanged(null) }
    }
    val chevronRotation = animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "burstCollectionChevron"
    )

    BoxWithConstraints(
        modifier = modifier
            .graphicsLayer {
                val scale = 1f + 0.055f * returnFocusPulse.value
                scaleX = scale
                scaleY = scale
            }
            .onGloballyPositioned {
                collectionCoordinatesRef[0] = it
                latestOnCoordinatesChanged(it)
            }
            .semantics { contentDescription = a11y }
    ) {
        val cellWidth = maxWidth
        // 在保持清晰触点的同时收紧视觉尺寸；极窄格子继续按比例缩小，避免两钮相碰。
        val actionSize = when {
            cellWidth < 78.dp -> 30.dp
            cellWidth < 96.dp -> 34.dp
            cellWidth < 132.dp -> 36.dp
            else -> 40.dp
        }
        val actionInset = if (cellWidth < 96.dp) 3.dp else 7.dp
        // 深色主题下照片透过玻璃底过多时按钮轮廓会发虚；只给合集两钮补一层很淡的
        // 圆形暗底，保留玻璃高光与描边。浅色主题完全不变。
        val actionBacking = if (colors.background == DarkAppColors.background) {
            Color.Black.copy(alpha = 0.18f)
        } else {
            Color.Transparent
        }
        AnimatedContent(
            targetState = files,
            // Only these three members are rendered in the stack. A deletion outside them should
            // update the count without recomposing an identical old/new photo stack.
            contentKey = { current -> current.take(3).map { it.publishedIdentity() } },
            transitionSpec = {
                fadeIn(tween(CAMERA_CATALOG_ENTER_DURATION_MS)) togetherWith
                    fadeOut(tween(CAMERA_CATALOG_EXIT_DURATION_MS))
            },
            contentAlignment = Alignment.Center,
            label = "burstCollectionFiles",
            modifier = Modifier.fillMaxSize(),
        ) { animatedFiles ->
            Box(modifier = Modifier.fillMaxSize()) {
                val stackFiles = animatedFiles.take(3).reversed()
                stackFiles.forEachIndexed { index, file ->
                    val last = stackFiles.lastIndex
                    val rotation = when (stackFiles.size) {
                        1 -> 0f
                        2 -> if (index == 0) -5f else 3f
                        else -> when (index) {
                            0 -> -6f
                            1 -> 5f
                            else -> 0f
                        }
                    }
                    val x = when {
                        index == last -> 0.dp
                        index % 2 == 0 -> (-4).dp
                        else -> 4.dp
                    }
                    val y = if (index == last) 1.dp else 2.dp
                    BurstStackPhoto(
                        file = file,
                        cameraViewModel = cameraViewModel,
                        transfersBusy = transfersBusy,
                        loadEnabled = loadEnabled,
                        allowRemoteThumbnail = allowRemoteThumbnails,
                        showPlaceholderIcon = index == last,
                        modifier = Modifier
                            .fillMaxSize(0.86f)
                            .align(Alignment.Center)
                            .offset(x = x, y = y)
                            .graphicsLayer { rotationZ = rotation }
                    )
                }
            }
        }

        // 顶层轻暗角保证角标和底部按钮压在任何照片上都清晰，同时不把照片整体压灰。
        Box(
            modifier = Modifier
                .fillMaxSize(0.86f)
                .align(Alignment.Center)
                .offset(y = 1.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.55f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.42f)
                    )
                )
        )

        if (returnFocusNonce != null) {
            Box(
                Modifier.fillMaxSize(0.86f)
                    .align(Alignment.Center)
                    .offset(y = 1.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .previewReturnFlash(returnFocusPulse),
            )
        }

        // 图片区域仅响应长按；普通轻触仍不做任何事。按钮后绘制在更高层，
        // 因而左下入队和右下展开不会被这层手势抢占。
        Box(
            modifier = Modifier
                .fillMaxSize(0.86f)
                .align(Alignment.Center)
                .pointerInput(files.firstOrNull()?.handle) {
                    detectTapGestures(
                        onLongPress = {
                            // 长按只建立“合集 + 成员”的预览快照并直达第一张；底层列表不在
                            // 预览出现前重排，从而不会短暂闪出展开成员或箭头旋转。
                            collectionCoordinatesRef[0].validBoundsInRoot()?.let { bounds ->
                                latestOnPreviewFirst(bounds)
                            }
                        }
                    )
                }
        )

        BurstCollectionBadge(
            count = files.size,
            iconSize = 13.dp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = 9.dp, y = 9.dp)
        )

        // 用户指定的位置：左下整组入队，右下展开/收起。按钮直接复用全局 GlassButton；
        // 只有在 4 列极窄格子下按比例缩小，避免两颗触点互相覆盖。
        GlassButton(
            onClick = { onTransferGroup(files, plusCoordinatesRef[0].validBoundsInRoot()) },
            enabled = files.isNotEmpty(),
            shape = CircleShape,
            contentPadding = PaddingValues(0.dp),
            showSheen = false,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset(x = actionInset, y = -actionInset)
                .size(actionSize)
                .drawBehind { drawCircle(actionBacking) }
                .onGloballyPositioned { plusCoordinatesRef[0] = it }
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(R.string.cd_transfer_group),
                    tint = colors.accentBlue,
                    modifier = Modifier.size(actionSize * 0.54f)
                )
            }
        }

        GlassButton(
            onClick = onToggle,
            shape = CircleShape,
            contentPadding = PaddingValues(0.dp),
            showSheen = false,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = -actionInset, y = -actionInset)
                .size(actionSize)
                .drawBehind { drawCircle(actionBacking) }
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = stringResource(
                        if (expanded) R.string.cd_collapse else R.string.cd_expand
                    ),
                    tint = colors.accentBlue,
                    modifier = Modifier
                        .size(actionSize * 0.58f)
                        .graphicsLayer { rotationZ = chevronRotation.value }
                )
            }
        }
    }
}

@Composable
private fun rememberPreviewReturnPulse(key: Any, nonce: Int?): State<Float> {
    val pulse = remember(key, nonce) { Animatable(0f) }
    if (nonce != null) {
        LaunchedEffect(pulse) {
            repeat(2) {
                pulse.animateTo(1f, tween(110, easing = FastOutSlowInEasing))
                pulse.animateTo(0f, tween(155, easing = FastOutSlowInEasing))
                delay(35)
            }
        }
    }
    return pulse.asState()
}

private fun Modifier.previewReturnFlash(pulse: State<Float>): Modifier =
    graphicsLayer { alpha = pulse.value * 0.11f }.background(Color.White)

@Composable
internal fun BurstStackPhoto(
    file: NikonCamera.FileInfo,
    cameraViewModel: CameraViewModel,
    transfersBusy: Boolean,
    loadEnabled: Boolean = true,
    allowRemoteThumbnail: Boolean = true,
    showPlaceholderIcon: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = AppTheme.colors
    val skin = LocalButtonTexturePalette.current?.skin ?: SkinPreset.FROSTED_GLASS
    val dark = colors.background.luminance() < 0.5f
    val borderColor = remember(skin, dark) {
        stackedThumbnailThemeBorderColor(skin, dark)
    }
    val thumbnail = rememberThumbnailImagePresentation(
        handle = file.handle,
        transfersBusy = transfersBusy,
        loadEnabled = loadEnabled,
        allowRemote = allowRemoteThumbnail,
        cachedThumbnail = { cameraViewModel.cachedThumbnail(file.handle) },
        loadThumbnail = { allowRemote -> cameraViewModel.loadThumbnail(file, allowRemote) },
        thumbnailReadyEvents = cameraViewModel.thumbnailReadyEvents,
    )
    val cornerRadius = 10.dp
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .background(colors.thumbPlaceholder, shape)
            .border(THUMBNAIL_THEME_BORDER_WIDTH, borderColor, shape)
    ) {
        if (showPlaceholderIcon && thumbnail.showPlaceholder.value) {
            Icon(
                imageVector = if (file.extension == ".mov" || file.extension == ".mp4") {
                    Icons.Default.Movie
                } else {
                    Icons.Default.Image
                },
                contentDescription = null,
                tint = colors.onSurfaceVariant.copy(alpha = 0.38f),
                modifier = Modifier
                    .size(28.dp)
                    .align(Alignment.Center)
            )
        }
        thumbnail.image.value?.let { image ->
            BurstStackImage(
                image = image,
                cornerRadius = cornerRadius,
                opacity = thumbnail.alpha,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThumbnailCell(
    file: NikonCamera.FileInfo,
    task: TransferTask?,
    transferred: Boolean,
    activeProgressFlow: StateFlow<ActiveTransferProgress?>,
    themeBorderColor: Color,
    transfersBusy: Boolean,
    allowRemoteThumbnail: Boolean,
    cameraViewModel: CameraViewModel,
    onTapFile: (NikonCamera.FileInfo) -> Unit,
    onPreview: (NikonCamera.FileInfo, Rect) -> Unit,
    tapToPreview: Boolean,
    cellBoundsRegistry: VisibleItemBoundsRegistry<Int>,
    modifier: Modifier = Modifier,
    entryAlpha: () -> Float = { 1f },
    loadEnabled: Boolean = true,
    inBurst: Boolean = false,
    animateBurstBadgeRemoval: Boolean = false,
    inExpandedBurstCollection: Boolean = false,
    reveal: Boolean = false,
    revealDelayMs: Long = 0L,
    // 变化即重播入场动画（筛选确定时存量格子也要重播）；平时保持不变。
    revealKey: Any? = null,
    exiting: Boolean = false,
    returnFocusNonce: Int? = null,
    onExitFinished: (Int) -> Unit = {}
) {
    // Preview emits its one-shot feedback in onPreview, never while a press is pending.
    val longPressFeedback = if (tapToPreview) com.ztransfer.ui.util.rememberLongPressFeedback() else null
    val previewInteractions = remember { MutableInteractionSource() }
    val colors = AppTheme.colors
    // 展开/筛选入场：本组刚被展开或筛选刚确定时淡入+轻微放大、按 revealDelayMs 级联错峰；
    // 平时（滚动进入）revealProgress 初始即 1，直接全显、零开销。
    val revealProgress = remember(revealKey) { Animatable(if (reveal) 0f else 1f) }
    LaunchedEffect(revealKey) {
        if (revealProgress.value < 1f) {
            delay(revealDelayMs)
            revealProgress.animateTo(1f, tween(220))
        }
    }
    // 仅当前完成传输的格子缩小淡出。动画结束后父层才把它加入过滤集合，
    // 因而 LazyGrid 有完整的旧、 新位置可用于其余条目的补位动画。
    val exitProgress = remember(file.handle) { Animatable(1f) }
    val returnFocusPulse = rememberPreviewReturnPulse(file.handle, returnFocusNonce)
    val latestOnExitFinished by rememberUpdatedState(onExitFinished)
    LaunchedEffect(exiting) {
        if (exiting) {
            exitProgress.snapTo(1f)
            exitProgress.animateTo(0f, tween(200, easing = FastOutSlowInEasing))
            latestOnExitFinished(file.handle)
        } else if (exitProgress.value != 1f) {
            exitProgress.snapTo(1f)
        }
    }
    // 传输中仍允许取图，远程请求排到分块间隙；大图打开后只读本地缓存，不再向相机
    // 发 GetThumb。正在收起的日期也不再启动取图；展开或关闭大图后缺图格子自动恢复。
    val thumbnail = rememberThumbnailImagePresentation(
        handle = file.handle,
        transfersBusy = transfersBusy,
        loadEnabled = loadEnabled,
        allowRemote = allowRemoteThumbnail,
        cachedThumbnail = { cameraViewModel.cachedThumbnail(file.handle) },
        loadThumbnail = { allowRemote -> cameraViewModel.loadThumbnail(file, allowRemote) },
        thumbnailReadyEvents = cameraViewModel.thumbnailReadyEvents,
    )
    DisposableEffect(file.handle, cellBoundsRegistry) {
        onDispose {
            cellBoundsRegistry.remove(file.handle)
        }
    }
    val thumbnailShape = RoundedCornerShape(8.dp)
    val thumbnailBorderWidth = if (inExpandedBurstCollection) 1.dp else THUMBNAIL_THEME_BORDER_WIDTH
    val thumbnailBorderColor = if (inExpandedBurstCollection) {
        colors.accentOrange.copy(alpha = 0.92f)
    } else {
        themeBorderColor
    }
    Box(
        modifier = modifier
            .graphicsLayer {
                // 动画与圆角共用一个图层，避免每个缩略图再嵌套一层 clip 图层。
                shape = thumbnailShape
                clip = true
                val revealP = revealProgress.value
                val exitP = exitProgress.value
                alpha = entryAlpha() * (if (reveal) revealP else 1f) * exitP
                // 只有明确处于日期/筛选 reveal 窗口的格子才允许缩放；普通网格重排
                // 永远保持 1x，避免连拍展开让无关照片整体“缩一下再弹回”。
                val revealScale = if (reveal) 0.94f + 0.06f * revealP else 1f
                val exitScale = 0.82f + 0.18f * exitP
                val s = revealScale * exitScale
                val returnScale = 1f + 0.055f * returnFocusPulse.value
                scaleX = s * returnScale
                scaleY = s * returnScale
            }
            .background(colors.thumbPlaceholder)
            .border(
                width = thumbnailBorderWidth,
                color = thumbnailBorderColor,
                shape = thumbnailShape,
            )
            .onGloballyPositioned {
                // Bounds are resolved and validated at use, never cached at an old scroll position.
                cellBoundsRegistry[file.handle] = it
            }
            // 只在这里交换两个既有动作的手势入口；传输校验、入队和预览逻辑保持单一来源。
            .combinedClickable(
                interactionSource = longPressFeedback?.interactions ?: previewInteractions,
                indication = androidx.compose.foundation.LocalIndication.current,
                enabled = !exiting,
                onClick = {
                    if (tapToPreview) {
                        cellBoundsRegistry[file.handle]?.let { onPreview(file, it) }
                    } else onTapFile(file)
                },
                onLongClick = {
                    if (tapToPreview) {
                        longPressFeedback?.trigger { onTapFile(file) }
                    } else {
                        cellBoundsRegistry[file.handle]?.let { onPreview(file, it) }
                    }
                }
            )
    ) {
        if (thumbnail.showPlaceholder.value) {
            // 占位：类型角标底色
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = when (file.extension) {
                        ".mov", ".mp4" -> Icons.Default.Movie
                        else -> Icons.Default.Image
                    },
                    contentDescription = null,
                    tint = colors.onSurfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        thumbnail.image.value?.let { image ->
            Image(
                bitmap = image,
                contentDescription = file.fileName,
                // 黑边已在解码时按实际黑条精确裁除（CameraViewModel.cropLetterbox），
                // Crop 填满格子即为刚好，无需再放大遮边。
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(
                    if (thumbnail.needsFadeLayer) Modifier.graphicsLayer { alpha = thumbnail.alpha.value }
                    else Modifier
                )
            )
        }

        // 左上角类型角标
        Surface(
            shape = RoundedCornerShape(bottomEnd = 6.dp),
            color = when (file.extension) {
                ".jpg" -> colors.accentBlue.copy(alpha = 0.85f)
                ".nef" -> colors.accentPurple.copy(alpha = 0.85f)
                // 视频统一橙色（MOV/MP4 同族）；MP4 原本落到灰底、灰字太不起眼。
                ".mov", ".mp4" -> colors.accentOrange.copy(alpha = 0.85f)
                else -> colors.surfaceVariant.copy(alpha = 0.85f)
            },
            modifier = Modifier.align(Alignment.TopStart)
        ) {
            Text(
                text = file.extension.uppercase().removePrefix("."),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
                fontWeight = FontWeight.Medium,
                color = if (file.extension in TYPE_BADGE_COLORED_EXTS) colors.onAccent else colors.onSurfaceVariant
            )
        }

        // 右上角连拍角标：与左上角类型标签同族的角贴(实色底 + 白色内容),
        // 青绿是连拍的专属色(蓝/紫/橙已被类型占用,绿是传输状态色)。
        // 叠帧图标 + 三条渐短的速度线("嗖"地扫过的拖尾),不用文字也一眼读出
        // "这一串是按住快门快速扫出来的"。算法见 computeBurstGroups。
        // 普通照片不常驻一套 AnimatedVisibility；只有连拍成员和本次受影响组保留，
        // 既能让展开后的幸存照片平滑退掉连拍角标，也不给全列表增加空动画节点。
        if (inBurst || animateBurstBadgeRemoval) {
            AnimatedVisibility(
                visible = inBurst,
                enter = fadeIn(tween(CAMERA_CATALOG_ENTER_DURATION_MS)) + scaleIn(
                    animationSpec = tween(CAMERA_CATALOG_ENTER_DURATION_MS),
                    initialScale = 0.82f,
                ),
                exit = fadeOut(tween(CAMERA_CATALOG_EXIT_DURATION_MS)) + scaleOut(
                    animationSpec = tween(CAMERA_CATALOG_EXIT_DURATION_MS),
                    targetScale = 0.82f,
                ),
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                Surface(
                    shape = RoundedCornerShape(bottomStart = 6.dp),
                    color = BurstBadgeColor.copy(alpha = 0.85f),
                ) {
                    // 叠帧图标 + 三条渐短速度线；与筛选面板的连拍胶囊共用 BurstGlyph，保证一致。
                    BurstGlyph(
                        tint = colors.onAccent,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }
        }

        // 左下角保护角标（机内 🔑 选片标记）：黄底深色钥匙,像一枚金钥匙,标注
        // "这张被机内选中/保护"。四角分工:左上类型、右上连拍、左下保护、右下传输状态。
        if (file.isProtected) {
            Surface(
                shape = RoundedCornerShape(topEnd = 6.dp),
                color = ProtectBadgeColor.copy(alpha = 0.9f),
                modifier = Modifier.align(Alignment.BottomStart)
            ) {
                Icon(
                    Icons.Default.Key,
                    contentDescription = stringResource(R.string.filter_protected),
                    tint = Color.Black.copy(alpha = 0.75f),
                    modifier = Modifier
                        .padding(3.dp)
                        .size(11.dp)
                )
            }
        }

        // 只有尚在队列流程中的任务显示遮罩和状态角标；COMPLETED 已经是“目录中存在”，
        // 与历史扫描结果统一交给下方玻璃绿勾，不再保留另一套半透明完成样式。
        val overlayTask = task?.takeIf { showsQueueStatusOverlay(it.status) }
        // lastTask 保留最后一次的任务，退场动画期间角标仍有内容可渲染。
        var lastTask by remember(file.handle) { mutableStateOf(overlayTask) }
        if (overlayTask != null) {
            LaunchedEffect(overlayTask) { lastTask = overlayTask }
        }
        AnimatedVisibility(
            visible = overlayTask != null,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.matchParentSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background.copy(alpha = 0.35f))
            ) {
                (overlayTask ?: lastTask)?.let { t ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                    ) {
                        TransferStatusIndicator(
                            task = t,
                            activeProgressFlow = activeProgressFlow,
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = transferred && overlayTask == null,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
        ) {
            TransferredIndicator()
        }
        if (returnFocusNonce != null) {
            // 只给目标格子挂一层短命亮度脉冲；alpha 在图层阶段读取，不逐帧重组网格。
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .previewReturnFlash(returnFocusPulse)
            )
        }
    }
}

/** 已完成任务与目录扫描结果统一使用已传输徽标，其余状态仍属于队列过程。 */
internal fun showsQueueStatusOverlay(status: TransferStatus): Boolean =
    when (status) {
        TransferStatus.COMPLETED -> false
        TransferStatus.WAITING,
        TransferStatus.TRANSFERING,
        TransferStatus.FAILED,
        TransferStatus.CANCELLED -> true
    }

@Composable
internal fun TransferredIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    val colors = AppTheme.colors
    val fillBase = colors.glassSurface
    val fillHeavy = colors.glassSurfaceHeavy
    val green = colors.statusConnected
    val sheenBrush = remember(green) {
        Brush.verticalGradient(
            listOf(green.copy(alpha = 0.30f), green.copy(alpha = 0.12f)),
        )
    }
    // 已传输是状态徽标而不是可点击按钮：全部用矢量 drawCircle 抗锯齿绘制，
    // 不走 GlassSurface 的 graphicsLayer(clip = true) 硬轮廓裁切，避免小圆在嵌套图层与 1dp 描边叠加时产生毛边。
    Box(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val strokePx = 1.dp.toPx()
                val circleRadius = (this.size.minDimension / 2f - strokePx * 0.5f).coerceAtLeast(0f)
                val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = strokePx)
                val borderColor = green.copy(alpha = 0.72f)
                onDrawBehind {
                    drawCircle(color = fillBase, radius = circleRadius)
                    drawCircle(brush = sheenBrush, radius = circleRadius)
                    drawCircle(color = fillHeavy, radius = circleRadius)
                    drawCircle(color = borderColor, radius = circleRadius, style = stroke)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Default.Check,
            contentDescription = null,
            tint = green,
            modifier = Modifier.size(size * 0.60f),
        )
    }
}

/** 经典 USB 三叉标：箭头、圆点和方形分别作为三条分支端点。 */
@Composable
internal fun ClassicUsbIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    val description = stringResource(R.string.connection_usb)
    Canvas(modifier = modifier.semantics { contentDescription = description }) {
        val unit = size.minDimension
        val stroke = unit * 0.11f
        val centerX = size.width * 0.5f
        val junctionY = size.height * 0.62f

        drawLine(
            color = tint,
            start = Offset(centerX, size.height * 0.84f),
            end = Offset(centerX, size.height * 0.22f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(centerX, junctionY),
            end = Offset(size.width * 0.25f, size.height * 0.48f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(centerX, size.height * 0.52f),
            end = Offset(size.width * 0.76f, size.height * 0.38f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.76f, size.height * 0.38f),
            end = Offset(size.width * 0.76f, size.height * 0.25f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )

        val arrow = Path().apply {
            moveTo(centerX, size.height * 0.08f)
            lineTo(size.width * 0.36f, size.height * 0.27f)
            lineTo(size.width * 0.64f, size.height * 0.27f)
            close()
        }
        drawPath(arrow, tint)
        drawCircle(
            color = tint,
            radius = unit * 0.09f,
            center = Offset(size.width * 0.22f, size.height * 0.46f)
        )
        drawRect(
            color = tint,
            topLeft = Offset(size.width * 0.68f, size.height * 0.10f),
            size = androidx.compose.ui.geometry.Size(unit * 0.16f, unit * 0.16f)
        )
    }
}

@Composable
private fun LoadingMoreRow() {
    val colors = AppTheme.colors
    val loadingDescription = stringResource(R.string.loading_more)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp).semantics { contentDescription = loadingDescription },
            color = colors.accentBlue,
            strokeWidth = 2.dp
        )
    }
}

private fun formatDateHeader(date: String): String {
    if (date.length < 8 || date == UNKNOWN_DATE_KEY) return date
    return "${date.substring(0, 4)}-${date.substring(4, 6)}-${date.substring(6, 8)}"
}

/**
 * null 表示全部可用卡槽都选中；非 null 表示只选中了该卡槽。
 * 相机最多有两个卡槽，因此这两个状态即可完整表达“默认多选 / 筛选时单选”。
 */
internal fun isStorageSlotSelected(selectedSlot: Int?, slot: Int): Boolean =
    selectedSlot == null || selectedSlot == slot

/** 只有当前相机明确存在至少两个卡槽时，卡槽筛选才有可表达的意义。 */
internal fun storageFilterSlots(availableSlots: Collection<Int>): List<Int> =
    availableSlots.distinct().sorted().takeIf { it.size > 1 }.orEmpty()

/** 扫描完成后将单卡、无卡或无效选择归回“全部”；扫描途中不根据暂缺数据误清。 */
internal fun normalizeStorageSlotFilter(
    selectedSlot: Int?,
    availableSlots: List<Int>,
    hasCompletedFileScan: Boolean,
): Int? {
    if (selectedSlot == null || !hasCompletedFileScan) return selectedSlot
    return selectedSlot.takeIf { availableSlots.size > 1 && it in availableSlots }
}

internal fun toggleStorageSlotSelection(
    selectedSlot: Int?,
    toggledSlot: Int,
    availableSlots: List<Int>,
): Int? {
    val slots = availableSlots.distinct()
    if (toggledSlot !in slots) return selectedSlot
    return when {
        selectedSlot == null -> slots.singleOrNull { it != toggledSlot }
        selectedSlot == toggledSlot -> selectedSlot // 至少保留一张卡，不能筛成空集
        else -> null // 补选另一张卡，恢复默认的“全部卡槽”状态
    }
}

/** 大图打开时，底层照片网格只能读本地缓存，不能继续向相机取缩略图。 */
internal fun allowGridRemoteThumbnails(previewOpen: Boolean): Boolean = !previewOpen

/**
 * 类型/标记/日期筛选浮层。主面板保持紧凑；日期页上下展示两组可独立选择的日期拨轮，
 * 编辑期间只改草稿，完成时才一次提交，避免滚动波轮时反复重排列表与后台请求。
 * 类型语义：勾"全部"= 不过滤（未来出现的新类型也放行）；点具体类型自动脱离"全部"；
 * 全不选或凑齐全部现有类型时自动归位"全部"（不允许空集）。
 * 面板随开合重建，每次打开都从当前设置初始化。
 */
@Composable
private fun FilterOverlay(
    anchorBounds: Rect?,
    availableExts: List<String>,
    current: PhotoFilterCriteria,
    ratingProgress: PhotoRatingScan,
    storageSlots: List<Int>,
    showProtectionFilter: Boolean,
    hapticsEnabled: Boolean,
    onChange: (PhotoFilterCriteria, Boolean) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = AppTheme.colors
    val clipboard = LocalClipboardManager.current
    val density = LocalDensity.current
    val haptics = rememberHaptics(hapticsEnabled)
    var showRatingTip by remember { mutableStateOf(false) }
    var ratingTipAnchor by remember { mutableStateOf<Rect?>(null) }
    var editingDate by remember { mutableStateOf(false) }
    val metrics = LocalAdaptiveLayoutMetrics.current
    val anchor = anchorBounds?.takeUnless { it.isEmpty }
    val buttonBottom = anchor?.let { with(density) { it.bottom.toDp() } }
        ?: metrics.topBarTopPadding(6.dp) + AppToolbarButtonHeight
    val panelTop = maxOf(buttonBottom + 8.dp, metrics.displaySafeTop)
    val panelInsets = landscapeControlInsets().union(WindowInsets.navigationControls.only(WindowInsetsSides.Bottom))
    val panelAlignment = if (metrics.isLandscape && anchor != null) {
        // Place the button near the left edge of the glass, inside the existing safe margins.
        val leftInset = panelInsets.getLeft(density, LocalLayoutDirection.current)
        val offset = with(density) {
            anchor.left.roundToInt() - leftInset - FILTER_PANEL_SCREEN_MARGIN.roundToPx()
        }
        Alignment { size, space, _ ->
            IntOffset(offset.coerceIn(0, (space.width - size.width).coerceAtLeast(0)), 0)
        }
    } else Alignment.TopCenter

    // 外部“一键清除”发生时同步丢弃面板草稿，不能让旧日期范围继续存活。
    var working by remember(current) { mutableStateOf(current) }

    val otherLabel = stringResource(R.string.filter_other)
    fun extLabel(ext: String) = ext.removePrefix(".").uppercase().ifEmpty { otherLabel }
    fun commit(next: PhotoFilterCriteria) {
        if (next == working) return
        // Compare against the current draft, including rapid taps before recomposition.
        // Enabling data collection alone must never replay the grid's reveal animation.
        // Loading-range changes only affect the background rating scan. They must not be
        // treated as a visible grid-filter change, otherwise the whole thumbnail grid plays
        // its reveal/reflow animation while the user merely turns the range wheel.
        val changesList = working.copy(
            ratingEnabled = next.ratingEnabled,
            ratingDays = next.ratingDays,
        ) != next
        working = next
        onChange(next, changesList)
    }
    fun toggle(ext: String) {
        val cur = working.extensions ?: availableExts.toSet()
        val next = if (ext in cur) cur - ext else cur + ext
        val normalized = when {
            next.isEmpty() -> null                       // 全不选无意义，归位"全部"
            next.containsAll(availableExts) -> null      // 凑齐全部现有类型 = 全部
            else -> next
        }
        commit(working.copy(extensions = normalized))
    }

    AnchorPopup(
        anchorBounds = anchorBounds,
        onDismiss = onDismiss,
        panelAlignment = panelAlignment,
        panelModifier = Modifier
            .windowInsetsPadding(panelInsets)
            .padding(horizontal = FILTER_PANEL_SCREEN_MARGIN)
            .padding(top = panelTop, bottom = 12.dp)
            .widthIn(max = FILTER_PANEL_MAX_WIDTH)
            .fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        dim = false,
    ) { _ ->
        AnimatedContent(
            targetState = editingDate,
            transitionSpec = {
                fadeIn(tween(150)) togetherWith fadeOut(tween(100)) using SizeTransform(clip = false)
            },
            label = "filterDateEditor",
        ) { showDateEditor ->
            // 每一页保留独立的滚动状态；矮屏下日期页也不能超出可用高度。
            val pageModifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
            if (showDateEditor) {
                DateRangeEditor(
                    current = working.dateRange,
                    hapticsEnabled = hapticsEnabled,
                    onBack = { editingDate = false },
                    onApply = { range ->
                        commit(working.copy(dateRange = range))
                        editingDate = false
                    },
                    modifier = pageModifier,
                )
            } else {
                Column(
                    modifier = pageModifier.padding(FILTER_PANEL_CONTENT_PADDING),
                ) {
                    // ---- 类型：全部 + 各扩展名，短标签最多五列，保持原有多选语义 ----
                    val typeChips: List<Triple<String, Boolean, () -> Unit>> = buildList {
                        add(Triple(stringResource(R.string.filter_all), working.extensions == null) {
                            if (working.extensions != null) {
                                commit(working.copy(extensions = null))
                            }
                        })
                        (availableExts + working.extensions.orEmpty()).distinct().sorted().forEach { ext ->
                            add(Triple(extLabel(ext), working.extensions?.contains(ext) ?: true) { toggle(ext) })
                        }
                    }
                    val typeColumnCount = minOf(5, typeChips.size.coerceAtLeast(1))
                    Column(verticalArrangement = Arrangement.spacedBy(FILTER_CONTROL_GAP)) {
                        typeChips.chunked(typeColumnCount).forEach { rowChips ->
                            Row(horizontalArrangement = Arrangement.spacedBy(FILTER_CONTROL_GAP)) {
                                rowChips.forEach { (label, selected, onClick) ->
                                    key(label) {
                                        AnimatedVisibility(
                                            visible = true,
                                            enter = fadeIn(tween(180)) + expandHorizontally(expandFrom = Alignment.Start),
                                            exit = fadeOut(tween(120)) + shrinkHorizontally(shrinkTowards = Alignment.Start),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            FilterChip(label, selected, onClick, Modifier.fillMaxWidth())
                                        }
                                    }
                                }
                                repeat(typeColumnCount - rowChips.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    FilterSectionDivider()

                    // ---- 标记：保护 / 连拍 / 未传输（独立开关，与日期和类型叠加）----
                    Row(horizontalArrangement = Arrangement.spacedBy(FILTER_CONTROL_GAP)) {
                        if (showProtectionFilter) {
                            FilterChip(
                                label = stringResource(R.string.filter_protected),
                                selected = working.protectedOnly,
                                onClick = {
                                    commit(working.copy(protectedOnly = !working.protectedOnly))
                                },
                                modifier = Modifier.weight(1f),
                                icon = Icons.Default.Key
                            )
                        }
                        FilterChip(
                            label = stringResource(R.string.burst_label),
                            selected = working.burstOnly,
                            onClick = {
                                commit(working.copy(burstOnly = !working.burstOnly))
                            },
                            modifier = Modifier.weight(1f),
                            leading = { tint -> BurstGlyph(tint = tint) }
                        )
                        FilterChip(
                            label = stringResource(R.string.filter_untransferred),
                            selected = working.untransferredOnly,
                            onClick = {
                                commit(working.copy(untransferredOnly = !working.untransferredOnly))
                            },
                            modifier = Modifier.weight(1f),
                            leading = { tint -> UntransferredGlyph(tint = tint) },
                        )
                    }

                    if (storageSlots.isNotEmpty()) {
                        FilterSectionDivider()

                        Row(horizontalArrangement = Arrangement.spacedBy(FILTER_CONTROL_GAP)) {
                            storageSlots.forEach { slot ->
                                FilterChip(
                                    label = stringResource(R.string.filter_storage_slot, slot),
                                    selected = isStorageSlotSelected(working.storageSlot, slot),
                                    onClick = {
                                        commit(
                                            working.copy(
                                                storageSlot = toggleStorageSlotSelection(
                                                    selectedSlot = working.storageSlot,
                                                    toggledSlot = slot,
                                                    availableSlots = storageSlots,
                                                )
                                            )
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (storageSlots.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }

                    FilterSectionDivider()

                    val ratingAlpha = if (working.ratingEnabled && ratingProgress.loading) {
                        val ratingPulse = rememberInfiniteTransition(label = "ratingFilterPulse")
                        ratingPulse.animateFloat(
                            initialValue = 0.72f,
                            targetValue = 1f,
                            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
                            label = "ratingFilterAlpha",
                        ).value
                    } else 1f
                    val ratingAccent = when {
                        !working.ratingEnabled -> colors.accentBlue
                        ratingProgress.waitingForRange -> colors.accentYellow
                        ratingProgress.loading -> colors.accentBlue
                        else -> colors.statusConnected
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(FILTER_CONTROL_GAP),
                    ) {
                        FilterChip(
                            label = when {
                                !working.ratingEnabled -> stringResource(R.string.filter_rating_off)
                                ratingProgress.waitingForRange -> "0/${ratingProgress.total}"
                                ratingProgress.loading -> "${ratingProgress.completed.coerceAtMost(ratingProgress.total)}/${ratingProgress.total}"
                                else -> stringResource(R.string.filter_rating_on)
                            },
                            selected = working.ratingEnabled,
                            onClick = {
                                commit(working.copy(
                                    ratingEnabled = !working.ratingEnabled,
                                    rating = if (working.ratingEnabled) null else working.rating,
                                ))
                            },
                            modifier = Modifier
                                .weight(1f)
                                .graphicsLayer {
                                    alpha = if (working.ratingEnabled && ratingProgress.loading) ratingAlpha else 1f
                                },
                            accentColor = ratingAccent,
                            cornerLabel = stringResource(R.string.filter_rating_enabled),
                            onLongClick = if (working.ratingEnabled) {
                                { clipboard.setText(AnnotatedString(RatingDiagnostics.snapshot())) }
                            } else null,
                        )
                        // Keep both states in one fixed slot. Crossfade overlays the old and
                        // new controls instead of letting Row remeasure and push neighbors.
                        Box(
                            // Keep the five stars at a fixed compact width. A weighted slot can
                            // become narrower on small screens and clip the last star.
                            modifier = Modifier
                                .width(FILTER_RATING_CONTROLS_WIDTH)
                                .height(FILTER_COMPACT_CONTROL_HEIGHT),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Crossfade(
                                targetState = working.ratingEnabled,
                                animationSpec = tween(180),
                                modifier = Modifier.fillMaxSize(),
                                label = "ratingControlsFade",
                            ) { enabled ->
                                if (!enabled) {
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        val rangeOptions = listOf(1, 3, 5, 0)
                                        val rangeLabels = mapOf(
                                            0 to stringResource(R.string.filter_rating_range_all),
                                            1 to stringResource(R.string.filter_rating_range_days, 1),
                                            3 to stringResource(R.string.filter_rating_range_days, 3),
                                            5 to stringResource(R.string.filter_rating_range_days, 5),
                                        )
                                        ReleaseCommitWheel(
                                            options = rangeOptions,
                                            selected = working.ratingDays.takeIf { it in rangeOptions }
                                                ?: PhotoFilterCriteria.DEFAULT_RATING_DAYS,
                                            optionLabel = { days -> rangeLabels[days]
                                                ?: rangeLabels.getValue(PhotoFilterCriteria.DEFAULT_RATING_DAYS) },
                                            onValueCommitted = { days -> commit(working.copy(ratingDays = days)) },
                                            onDetent = haptics::tick,
                                            label = stringResource(R.string.filter_rating_range_label),
                                            wheelHeight = FILTER_COMPACT_CONTROL_HEIGHT,
                                            optionFontSize = 12.sp,
                                            optionFontWeight = FontWeight.Medium,
                                            cornerRadius = 10.dp,
                                            showDragHint = false,
                                            // 与星级行右缘对齐，范围拨轮占满灯泡左侧余量。
                                            modifier = Modifier.weight(1f),
                                        )
                                        TipLightbulbButton(
                                            onClick = { showRatingTip = true },
                                            contentDescription = stringResource(R.string.filter_rating_help_title),
                                            modifier = Modifier
                                                .size(FILTER_COMPACT_CONTROL_HEIGHT)
                                                .onGloballyPositioned { ratingTipAnchor = it.boundsInRoot() },
                                        )
                                    }
                                } else {
                                    val feedback = com.ztransfer.ui.util.rememberHaptics(hapticsEnabled)
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        for (star in 1..5) {
                                            FavoriteToggleButton(
                                                favorite = star <= (working.rating ?: 0),
                                                enabled = true,
                                                compact = true,
                                                compactSize = 30.dp,
                                                description = stringResource(R.string.filter_rating_stars, star),
                                                onClick = {
                                                    feedback.tick()
                                                    commit(working.copy(
                                                        ratingEnabled = true,
                                                        rating = if (working.rating == star) null else star,
                                                    ))
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    FilterSectionDivider()

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(FILTER_CONTROL_GAP),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            label = compactDateRangeLabel(working.dateRange)
                                ?: stringResource(R.string.filter_date),
                            selected = working.dateRange != null,
                            onClick = { editingDate = true },
                            modifier = Modifier.weight(1f),
                            icon = Icons.Default.DateRange,
                        )
                        if (working.dateRange != null) {
                            FilterClearButton(
                                onClick = { commit(working.copy(dateRange = null)) },
                            )
                        }
                    }

                    FilterSectionDivider()

                    FilterChip(
                        label = stringResource(R.string.reset_filters),
                        selected = false,
                        onClick = {
                            working = PhotoFilterCriteria.Default
                            // Reset all persisted conditions, including hidden STA protection.
                            // Normal edits preserve that preference; an explicit reset must not.
                            onReset()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Default.Refresh,
                    )
                }
            }
        }
    }
    if (showRatingTip) {
        val ratingTipTop = ratingTipAnchor?.let {
            with(density) { it.bottom.toDp() } + 8.dp
        } ?: 64.dp
        AnchorPopup(
            anchorBounds = ratingTipAnchor,
            onDismiss = { showRatingTip = false },
            panelModifier = Modifier
                .padding(start = 18.dp, end = 18.dp, top = ratingTipTop, bottom = 18.dp)
                .widthIn(min = 220.dp, max = 260.dp),
            panelAlignment = Alignment.TopEnd,
            shape = RoundedCornerShape(16.dp),
            dim = false,
        ) { _ ->
            TipBubbleContent(
                title = stringResource(R.string.filter_rating_help_title),
                items = listOf(TipBubbleItem(stringResource(R.string.filter_rating_help_description))),
                bulleted = true,
            )
        }
    }
}

@Composable
private fun FilterSectionDivider() {
    val colors = AppTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 13.dp, horizontal = 2.dp)
            .height(1.dp)
            .background(colors.glassPanelBorder),
    )
}

@Composable
private fun FilterClearButton(onClick: () -> Unit) {
    val colors = AppTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        color = colors.surfaceVariant,
        modifier = Modifier.size(FILTER_COMPACT_CONTROL_HEIGHT),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.clear),
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun DateRangeEditor(
    current: PhotoDateRange?,
    hapticsEnabled: Boolean,
    onBack: () -> Unit,
    onApply: (PhotoDateRange?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val haptics = rememberHaptics(hapticsEnabled)
    // 每次进入日期页时读取手机当地的今天；已有范围照常保留。
    // 编辑期间只保留草稿，重组或照片加载不能重置用户已经拨动的日期。
    val today = remember { LocalDate.now() }
    // 已有范围按照片列表习惯呈现较新日期在上；编辑时不交换、不联动两个日期。
    var upperDate by remember { mutableStateOf(current?.endInclusive ?: today) }
    var lowerDate by remember { mutableStateOf(current?.start ?: today) }

    val minYear = minOf(1990, upperDate.year, lowerDate.year)
    val maxYear = maxOf(today.year + 1, upperDate.year, lowerDate.year)
    val years = remember(minYear, maxYear) { (minYear..maxYear).toList() }

    Column(
        modifier = modifier.padding(FILTER_PANEL_CONTENT_PADDING),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(FILTER_COMPACT_CONTROL_HEIGHT)) {
                Icon(
                    Icons.Default.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = colors.onBackground,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                stringResource(R.string.date_range),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.onBackground,
            )
        }

        DateEndpointWheels(
            date = upperDate,
            years = years,
            onDateChanged = { upperDate = it },
            onDetent = haptics::tick,
        )

        DateEndpointWheels(
            date = lowerDate,
            years = years,
            onDateChanged = { lowerDate = it },
            onDetent = haptics::tick,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(FILTER_CONTROL_GAP)) {
            GlassButton(
                onClick = { onApply(null) },
                modifier = Modifier.weight(1f).height(40.dp),
                shape = RoundedCornerShape(11.dp),
                panel = true,
            ) {
                Text(stringResource(R.string.clear), color = colors.onSurfaceVariant)
            }
            GlassButton(
                onClick = { onApply(PhotoDateRange.between(upperDate, lowerDate)) },
                modifier = Modifier.weight(1f).height(40.dp),
                shape = RoundedCornerShape(11.dp),
                active = true,
                activeColor = colors.accentBlue,
            ) {
                Text(
                    stringResource(R.string.done),
                    color = colors.onBackground,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun DateEndpointWheels(
    date: LocalDate,
    years: List<Int>,
    onDateChanged: (LocalDate) -> Unit,
    onDetent: () -> Unit,
) {
    val months = remember { (1..12).toList() }
    val days = remember(date.year, date.monthValue) {
        (1..YearMonth.of(date.year, date.monthValue).lengthOfMonth()).toList()
    }
    Row(horizontalArrangement = Arrangement.spacedBy(FILTER_CONTROL_GAP)) {
        ReleaseCommitWheel(
            options = years,
            selected = date.year,
            optionLabel = Int::toString,
            onValueCommitted = { onDateChanged(date.withClampedDate(year = it)) },
            onDetent = onDetent,
            label = stringResource(R.string.date_year),
            wheelHeight = DATE_FILTER_WHEEL_HEIGHT,
            modifier = Modifier.weight(1.3f),
        )
        ReleaseCommitWheel(
            options = months,
            selected = date.monthValue,
            optionLabel = { it.toString().padStart(2, '0') },
            onValueCommitted = { onDateChanged(date.withClampedDate(month = it)) },
            onDetent = onDetent,
            label = stringResource(R.string.date_month),
            wheelHeight = DATE_FILTER_WHEEL_HEIGHT,
            modifier = Modifier.weight(1f),
        )
        ReleaseCommitWheel(
            options = days,
            selected = date.dayOfMonth,
            optionLabel = { it.toString().padStart(2, '0') },
            onValueCommitted = { onDateChanged(date.withClampedDate(day = it)) },
            onDetent = onDetent,
            label = stringResource(R.string.date_day),
            wheelHeight = DATE_FILTER_WHEEL_HEIGHT,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun LocalDate.withClampedDate(
    year: Int = this.year,
    month: Int = this.monthValue,
    day: Int = this.dayOfMonth,
): LocalDate {
    val clampedDay = day.coerceAtMost(YearMonth.of(year, month).lengthOfMonth())
    return LocalDate.of(year, month, clampedDay)
}

/**
 * 筛选与边框信息共用的紧凑选择项：复用拨轮材质，仅点击，选中颜色平滑过渡。
 */
@Composable
internal fun FilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    leading: (@Composable (Color) -> Unit)? = null,
    accentColor: Color? = null,
    cornerLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = AppTheme.colors
    val activeColor = accentColor ?: colors.accentBlue
    val tint by animateColorAsState(
        targetValue = if (selected) activeColor else colors.onSurfaceVariant,
        animationSpec = tween(180),
        label = "compactChoiceTint",
    )
    ReleaseCommitWheel(
        options = listOf(label),
        selected = label,
        optionLabel = { it },
        onValueCommitted = {},
        onActivated = onClick,
        onLongClick = onLongClick,
        wheelHeight = 34.dp,
        label = cornerLabel,
        cornerRadius = 10.dp,
        optionFontSize = 12.sp,
        optionFontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        optionTextColor = tint,
        accentColor = activeColor,
        emphasized = selected,
        showEmphasisBorder = true,
        showDragHint = false,
        centerIcon = if (leading != null || icon != null) {
            { color ->
                if (leading != null) leading(color)
                else if (icon != null) Icon(icon, contentDescription = null,
                    tint = color, modifier = Modifier.size(14.dp))
            }
        } else null,
        modifier = modifier,
    )
}

/**
 * 连拍标志：叠帧图标 + 三条渐短速度线（缩略图右上角标与筛选面板连拍胶囊共用，一处定义两处一致）。
 * [tint] 决定图标与速度线颜色（角标用白、胶囊用内容色）。
 */
@Composable
internal fun BurstGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
    iconSize: Dp = 11.dp
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(iconSize * 0.18f)
    ) {
        Icon(
            Icons.Default.BurstMode,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
        // 三条渐短的速度线（拖尾越短越靠下）：细、压低到与图标齐高。
        Column(
            verticalArrangement = Arrangement.spacedBy(iconSize * 0.11f),
            horizontalAlignment = Alignment.Start
        ) {
            listOf(0.64f, 0.45f, 0.27f).forEach { ratio ->
                Box(
                    modifier = Modifier
                        .width(iconSize * ratio)
                        .height(iconSize * 0.09f)
                        .clip(CircleShape)
                        .background(tint)
                )
            }
        }
    }
}

/** “未传”标志：向下箭头落入接收槽，表达照片仍等待传入手机。 */
@Composable
private fun UntransferredGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
    iconSize: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(iconSize)) {
        val stroke = size.minDimension * 0.11f
        val centerX = size.width * 0.5f
        val arrowTipY = size.height * 0.58f
        drawLine(
            color = tint,
            start = Offset(centerX, size.height * 0.12f),
            end = Offset(centerX, arrowTipY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.31f, size.height * 0.40f),
            end = Offset(centerX, arrowTipY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.69f, size.height * 0.40f),
            end = Offset(centerX, arrowTipY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.18f, size.height * 0.67f),
            end = Offset(size.width * 0.18f, size.height * 0.84f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.18f, size.height * 0.84f),
            end = Offset(size.width * 0.82f, size.height * 0.84f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.82f, size.height * 0.84f),
            end = Offset(size.width * 0.82f, size.height * 0.67f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

/** 合集数量角标：列表与预览严格共用，仅通过 [iconSize] 等比缩放。 */
@Composable
internal fun BurstCollectionBadge(
    count: Int,
    modifier: Modifier = Modifier,
    iconSize: Dp = 13.dp
) {
    val colors = AppTheme.colors
    Surface(
        shape = RoundedCornerShape(iconSize * 0.69f),
        color = BurstBadgeColor.copy(alpha = 0.9f),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = iconSize * 0.46f,
                vertical = iconSize * 0.23f
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(iconSize * 0.31f)
        ) {
            BurstGlyph(tint = colors.onAccent, iconSize = iconSize)
            AnimatedContent(
                targetState = count,
                transitionSpec = {
                    (slideInVertically { it / 2 } + fadeIn(tween(140)))
                        .togetherWith(slideOutVertically { -it / 2 } + fadeOut(tween(100)))
                        .using(SizeTransform(clip = true, sizeAnimationSpec = { _, _ -> snap() }))
                },
                label = "burstCollectionCount",
            ) { animatedCount ->
                Text(
                    text = stringResource(R.string.burst_collection_count, animatedCount),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = (iconSize.value * 0.69f).sp,
                        fontFeatureSettings = "tnum"
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onAccent
                )
            }
        }
    }
}

/**
 * 缩略图右下角传输状态角标:统一的暗色圆片承载各状态图形——圆片给图形提供
 * 恒定的对比度,不再让裸图标的可读性赌照片内容的深浅(旧版即是如此,观感过时)。
 * 等待=时钟、传输中=【确定型】进度环(与队列卡片同一进度语义,不再放空转圈)、
 * 完成=绿钩、失败=红色感叹、取消=灰叉;状态切换交叉淡化不硬切。
 * 与左下保护角标同底色,四角的"状态类"标识(左下/右下)共享一种安静的暗片语言,
 * 与"分类类"的彩色角贴(左上类型/右上连拍)分层。
 */
@Composable
internal fun TransferStatusIndicator(
    task: TransferTask,
    activeProgressFlow: StateFlow<ActiveTransferProgress?>,
) {
    val colors = AppTheme.colors
    Box(
        modifier = Modifier
            .size(22.dp)
            .background(Color.Black.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Crossfade(targetState = task.status, animationSpec = tween(200), label = "cellStatus") { st ->
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                if (st == TransferStatus.TRANSFERING) {
                    // 只有唯一的活动格子订阅高频进度；其余可见缩略图不会因此重组。
                    val liveProgress by activeProgressFlow.collectAsStateWithLifecycle()
                    val progress = liveProgress
                        ?.takeIf { it.taskId == task.taskId }
                        ?.fraction
                        ?: task.progress
                    // 传输中在列表用确定型进度环（卡片那侧改用下载字形，见 statusGlyph 说明）。
                    // 平滑追值：进度环随进度缓缓扫过，而非一段段硬跳。
                    val animatedProgress = rememberSmoothTransferProgress(
                        targetProgress = progress,
                        resetKey = task.taskId,
                    )
                    CircularProgressIndicator(
                        progress = animatedProgress.value,
                        modifier = Modifier.size(15.dp),
                        color = colors.accentBlue,
                        trackColor = Color.White.copy(alpha = 0.25f),
                        strokeWidth = 2.dp,
                        strokeCap = StrokeCap.Round
                    )
                } else {
                    // 其余状态：字形 + 语义色取自共用的 statusGlyph（与传输页卡片统一）。
                    // 黑圆片提供恒定对比，裸符号直接落在片上、语义色照旧读得清。
                    val (icon, tint) = statusGlyph(st)
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

/** 打包幕的单个"灵魂":从 [bounds](格子原位原尺寸)浮起被吸向 + 按钮;[thumb] = 该格缩略图。 */
private data class PackSoul(val bounds: Rect, val thumb: ImageBitmap?)

/**
 * 一次"入队吸入"动画的参数([id] 供 key 复用隔离),整组与单张共用:
 * [from] = 起飞点根坐标 bounds(整组 = + 按钮,兼灵魂汇聚点;单张 = 该格子);
 * [packs] = 打包幕的各"灵魂"(整组时为该组可见缩略图;单张恒空 = 跳过打包幕);
 * [count] = 承载的文件数——飞行期间从胶囊计数里"押扣"这么多,落袋才释放,
 * 数字在包裹到达那一刻才跳上去(实际传输在点击瞬间已开始,押扣只是显示层);
 * count==1 时摞退化为不倾斜的单卡;
 * [topThumb] = 顶卡缩略图(整组取本次传输顺序第一张;内存缓存引用,null 回退纯色+图标)。
 */
private data class QueueFlight(
    val id: Long,
    val from: Rect,
    val packs: List<PackSoul>,
    val count: Int,
    val topThumb: ImageBitmap?,
    val holdsQueueCount: Boolean = true,
)

// 打包幕最多放飞的缩略图残影数(超出按均匀间隔抽样,视觉密度足够又不糊成一团)。
private const val MAX_PACK_GHOSTS = 8

// 连拍角标专属色(青绿):蓝/紫/橙被类型标签占用、绿是传输状态色,须与两族都区分;
// 实色 0.85 底上配白色内容,深浅主题通用(与金徽标同为"单值双主题"的少数例外)。
// internal:预览大图的左上角连拍角标(PhotoPreview)与此同色。
internal val BurstBadgeColor = Color(0xFF26A69A)

// 保护角标底色(琥珀黄):机内选片/保护标记,黄底配深色钥匙如一枚金钥匙,
// 与彩色分类角贴分层。单值双主题(深浅通用)。
internal val ProtectBadgeColor = Color(0xFFFFC107)

// "吸入"节奏:前段缓(残影凝聚成形、离巢慢),后段陡(加速俯冲进胶囊)——
// 到达时带着冲量,与胶囊的"接住"弹跳在动量上衔接。
internal val QueueFlightEasing = CubicBezierEasing(0.5f, 0f, 0.8f, 0.35f)

/** 列表、单张预览与合集预览共用的入队弧线；只接收像素参数，不持有任何 Compose 状态。 */
internal fun queueFlightBezierPoint(
    progress: Float,
    start: Offset,
    end: Offset,
    liftBasePx: Float,
    maxLiftPx: Float,
    minApexYPx: Float,
    maxBowPx: Float,
    bowFadeDistancePx: Float,
): Offset {
    val t = progress.coerceIn(0f, 1f)
    val dx = abs(end.x - start.x)
    val lift = (0.35f * dx + liftBasePx).coerceAtMost(maxLiftPx)
    val controlY = maxOf(
        minOf(start.y, end.y) - lift,
        (4f * minApexYPx - start.y - end.y) / 2f,
    )
    val bow = maxBowPx * (1f - (dx / bowFadeDistancePx).coerceAtMost(1f))
    val controlX = (start.x + end.x) / 2f - bow
    val remaining = 1f - t
    return Offset(
        x = remaining * remaining * start.x +
            2f * remaining * t * controlX + t * t * end.x,
        y = remaining * remaining * start.y +
            2f * remaining * t * controlY + t * t * end.y,
    )
}

/**
 * "打包 → 吸入"两幕连播:
 * 第一幕(~420ms,吸取灵魂):每张可见照片的半透明本体(原位原尺寸、真实缩略图)
 * 先浮起"出窍",再被 + 按钮平方加速吸走、骤缩、吸入即灭,按传输顺序错峰鱼贯;
 * 组收起时没有可见格子,自动跳过本幕。
 * 第二幕(~560ms):三张错位叠放的卡片摞在 + 按钮处凝聚成形(恰接第一幕收尾),
 * 沿二次贝塞尔弧线加速飞向 [target] 右缘的队列胶囊落点,途中收拢缩小、临近终点
 * 淡出;播完 [onDone] 移除自身并触发胶囊"接住"弹跳。
 * 弧线对任意起点自适应:弧高随行程缩放并钳制峰值不飞出屏幕顶(组头可滚到贴着状态栏);
 * 组头 + 按钮与胶囊几乎同在屏幕右缘竖线上,水平行程越小控制点越向左偏,
 * 把近乎竖直的路径弯成一道向内的弧,避免直上直下的呆板。
 * [target] 是胶囊的承载容器(右缘与胶囊右缘钉死重合,不随胶囊宽度动画抖动),
 * 落点取其右缘内侧即胶囊身上。逐帧只写 graphicsLayer,零重组/重布局。
 */
@Composable
private fun QueueFlightGhost(flight: QueueFlight, target: Rect?, onDone: () -> Unit) {
    val colors = AppTheme.colors
    val pack = remember { Animatable(0f) }
    val progress = remember { Animatable(0f) }
    val currentOnDone by rememberUpdatedState(onDone)
    LaunchedEffect(Unit) {
        // 兜底:落点未知(理论上只在首帧布局前存在)就不播——立即收尾释放押扣,
        // 不让残影按退化坐标乱飞。
        if (target == null) {
            currentOnDone()
            return@LaunchedEffect
        }
        // 打包幕总时间线用线性——各灵魂的错峰窗口均匀推进,吸走的加速感
        // 由窗口内的平方曲线提供(见下),不叠加两层缓动。
        if (flight.packs.isNotEmpty()) {
            pack.animateTo(1f, tween(420, easing = LinearEasing))
        }
        progress.animateTo(1f, tween(560, easing = QueueFlightEasing))
        currentOnDone()
    }

    // ---------- 第一幕:吸取灵魂。每张可见照片的半透明本体(原位原尺寸、真实缩略图)
    // 先从格子里浮起(上移 + 微放大 + 淡入 = 出窍),再被 + 按钮平方加速吸走,
    // 途中骤缩,吸入瞬间消失。按传输顺序错峰,鱼贯归巢。----------
    val n = flight.packs.size
    val density = LocalDensity.current
    flight.packs.forEachIndexed { i, soul ->
        Box(
            modifier = Modifier
                .size(with(density) { soul.bounds.width.toDp() })
                .graphicsLayer {
                    // 错峰窗口:第 i 张在总进度 [i·step, i·step+span] 内走完自己的行程,
                    // 首尾两张恰好铺满 0..1;只有一个灵魂时窗口铺满全程,
                    // 避免"吸完等半拍才起摞"的空档。
                    // 错峰预算 28%:间隔短、重叠多——一波带着次序的同吸,而非逐张排队。
                    val step = if (n <= 1) 0f else 0.28f / (n - 1)
                    val span = if (n <= 1) 1f else 0.72f
                    val t = ((pack.value - i * step) / span).coerceIn(0f, 1f)
                    if (t <= 0f || t >= 1f) {
                        alpha = 0f
                        return@graphicsLayer
                    }
                    // 出窍(前 30% 窗口):原位上浮 10dp、放大到 1.06、淡入到 0.75;
                    // 吸走(后 70%):suck 取平方 = 起步慢、越来越快的吸力。
                    val rise = (t / 0.3f).coerceAtMost(1f)
                    val suckLinear = ((t - 0.3f) / 0.7f).coerceIn(0f, 1f)
                    val suck = suckLinear * suckLinear
                    val sx = soul.bounds.center.x
                    val sy = soul.bounds.center.y - 10.dp.toPx() * rise
                    val ex = flight.from.center.x
                    val ey = flight.from.center.y
                    translationX = sx + (ex - sx) * suck - size.width / 2f
                    translationY = sy + (ey - sy) * suck - size.height / 2f
                    val s = (1f + 0.06f * rise) * (1f - 0.85f * suck)
                    scaleX = s
                    scaleY = s
                    // 半透明的"魂体":出窍时淡入,被吸走途中再轻微变淡,吸入即灭(t=1 归零)。
                    alpha = 0.75f * rise * (1f - 0.3f * suck)
                }
                .clip(RoundedCornerShape(8.dp))
                .background(colors.accentBlue.copy(alpha = 0.4f))
        ) {
            soul.thumb?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    // ---------- 第二幕:卡片摞吸入(打包完成后成形起飞)。----------
    Box(
        modifier = Modifier
            .size(44.dp)
            .graphicsLayer {
                val t = progress.value
                val sx = flight.from.center.x
                val sy = flight.from.center.y
                // 落点：胶囊容器右缘向内 28dp、垂直居中（即常驻胶囊身上）。
                val ex = (target?.right ?: sx) - 28.dp.toPx()
                val ey = target?.center?.y ?: sy
                // 弧高随行程自适应；短横程额外向左弯，且峰值不会飞出状态栏。
                val point = queueFlightBezierPoint(
                    progress = t,
                    start = Offset(sx, sy),
                    end = Offset(ex, ey),
                    liftBasePx = 36.dp.toPx(),
                    maxLiftPx = 90.dp.toPx(),
                    minApexYPx = 12.dp.toPx(),
                    maxBowPx = 52.dp.toPx(),
                    bowFadeDistancePx = 160.dp.toPx(),
                )
                translationX = point.x - size.width / 2f
                translationY = point.y - size.height / 2f
                // 出场"凝聚"微弹(0.7→1,占前 12% 行程,配合缓起的 easing 约有 200ms 成形感),
                // 随后一路收拢缩小。淡出窗口必须极窄(最后 6% 行程):它按路径参数走,
                // 长路径(从屏幕下方点单张)上稍宽的窗口就意味着残影在离胶囊几百像素的
                // 半空消失,看起来像"飞去了错误的位置";6% 配合加速曲线只有最后 ~25ms,
                // 肉眼可见地贴到胶囊上才灭,消失时机恰接胶囊弹跳。
                val appear = (t / 0.12f).coerceAtMost(1f)
                val s = (0.7f + 0.3f * appear) * (1f - 0.62f * t)
                scaleX = s
                scaleY = s
                alpha = appear * (if (t > 0.94f) (1f - t) / 0.06f else 1f)
            }
    ) {
        // 整组(count>1)= 三张错位叠影读作"一摞照片";单张(count==1)只有顶卡一张,
        // 正着飞、不倾斜——"这张照片"本人飞过去。顶卡放缩略图(整组取本次传输顺序
        // 第一张;白描边像相纸),未缓存时回退实色+图标。
        val layers = if (flight.count > 1) 3 else 1
        repeat(layers) { i ->
            val top = i == layers - 1
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        if (layers > 1) {
                            rotationZ = (i - 1) * 9f
                            translationX = (i - 1) * 3.dp.toPx()
                            translationY = (1 - i) * 2.dp.toPx()
                        }
                    }
                    .clip(RoundedCornerShape(9.dp))
                    .background(
                        if (top && flight.topThumb == null) colors.accentBlue
                        else colors.accentBlue.copy(alpha = 0.35f)
                    )
                    .then(
                        if (top && flight.topThumb != null) {
                            Modifier.border(
                                1.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(9.dp)
                            )
                        } else Modifier
                    )
            ) {
                if (top && flight.topThumb != null) {
                    Image(
                        bitmap = flight.topThumb,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        if (flight.topThumb == null) {
            Icon(
                Icons.Default.Photo,
                contentDescription = null,
                tint = colors.onAccent,
                modifier = Modifier
                    .size(20.dp)
                    .align(Alignment.Center)
            )
        }
    }
}

/**
 * 连拍检测：
 * 同扩展名内按「拍摄日期 + 文件编号」排序，"编号连续 且 相邻拍摄间隔为 0..1 秒"的
 * 连续段长度 ≥3 视为一组连拍。分组 id 取扩展名、日期、最早文件编号与 handle；
 * 连拍末尾继续增加新照片时保持稳定，展开状态不会因为新照片到达而无故丢失。
 * 不依赖 ObjectInfo.SequenceNumber（机型可能恒填 0），只用文件名编号 + 秒级时间戳,
 * 对 RAW+JPG 双格式连拍两条轨各自成组。O(n log n)，仅在文件列表变化时重算。
 * 已知边界：编号 9999 回卷、跨零点的连拍会被切成两段——都只影响标记完整性，可接受。
 */
internal fun computeBurstGroups(files: List<NikonCamera.FileInfo>): List<BurstPhotoGroup> {
    if (files.size < 3) return emptyList()

    class Shot(
        val file: NikonCamera.FileInfo,
        val num: Int,
        val daySec: Int,
        val date: String
    )

    val result = ArrayList<BurstPhotoGroup>()
    files.groupBy { it.extension }.forEach { (extension, group) ->
        val shots = group.mapNotNull { f ->
            // 时间：PTP DateTime "YYYYMMDDThhmmss…"，取日期串 + 当日秒数。
            val d = f.captureDate ?: return@mapNotNull null
            if (d.length < 15 || !d.substring(9, 15).all { it.isDigit() }) return@mapNotNull null
            val daySec = d.substring(9, 11).toInt() * 3600 +
                    d.substring(11, 13).toInt() * 60 + d.substring(13, 15).toInt()
            // 编号：文件名主干末尾的数字段（"DSC_1234" → 1234）；无编号不参与。
            val dot = f.fileName.lastIndexOf('.')
            val stem = if (dot < 0) f.fileName else f.fileName.substring(0, dot)
            val digits = stem.takeLastWhile { it.isDigit() }
            if (digits.isEmpty() || digits.length > 9) return@mapNotNull null
            Shot(f, digits.toInt(), daySec, d.substring(0, 8))
        }.sortedWith(compareBy({ it.date }, { it.num }))

        var runStart = 0
        for (i in 1..shots.size) {
            val timeGap = if (i < shots.size) {
                shots[i].daySec - shots[i - 1].daySec
            } else {
                Int.MAX_VALUE
            }
            val broke = i == shots.size ||
                    shots[i].date != shots[i - 1].date ||
                    shots[i].num != shots[i - 1].num + 1 ||
                    timeGap !in 0..1
            if (broke) {
                if (i - runStart >= 3) {
                    val first = shots[runStart]
                    result += BurstPhotoGroup(
                        // handle 保证双卡/同名序列也不会撞 key；最早帧不变时，末尾续拍仍稳定。
                        id = "${extension}_${first.date}_${first.num}_${first.file.handle}",
                        files = shots.subList(runStart, i).map { it.file }
                    )
                }
                runStart = i
            }
        }
    }
    return result
}
