package com.ztransfer.ui.screen

import com.ztransfer.ui.util.navigationControls
import com.ztransfer.ui.util.HorizontalPagerEdges
import com.ztransfer.ui.util.landscapeControlInsets
import com.ztransfer.ui.util.landscapeLeftCutout
import com.ztransfer.ui.util.layoutStatusBarInsets
import com.ztransfer.ui.util.landscapeSideInsets
import com.ztransfer.ui.util.navigationControlsPadding
import com.ztransfer.ui.util.AppDialog
import com.ztransfer.ui.util.ProvideWindowDisplayGeometry
import com.ztransfer.ui.util.windowControlDisplayInsets
import com.ztransfer.ui.util.windowRoundedCornerInsets
import com.ztransfer.util.HistogramMode

import kotlinx.coroutines.CancellationException
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material3.IconButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BurstMode
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.unit.dp
import com.ztransfer.R
import com.ztransfer.protocol.PreviewPhotoDeleteResult
import com.ztransfer.protocol.PreviewDeleteTarget
import com.ztransfer.protocol.NikonCamera
import com.ztransfer.protocol.PtpConstants
import com.ztransfer.ui.theme.*
import com.ztransfer.ui.util.formatFileSize
import com.ztransfer.ui.util.Haptics
import com.ztransfer.ui.util.rememberHaptics
import com.ztransfer.ui.util.LocalHapticsEnabled
import com.ztransfer.viewmodel.CameraViewModel
import com.ztransfer.viewmodel.CameraState
import com.ztransfer.viewmodel.PhotoExif
import com.ztransfer.viewmodel.ActiveTransferProgress
import com.ztransfer.viewmodel.TransferTask
import com.ztransfer.viewmodel.TransferViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

// 视频扩展名：无高清封面，预览走"压暗缩略图 + 视频占位"分支。
// 注意与 CameraViewModel.VIDEO_EXTENSIONS（封面黑边兜底）保持同步。
private val VIDEO_EXTENSIONS = setOf(".mov", ".mp4")
private const val PREVIEW_DEFERRED_LOAD_DELAY_MS = 340L
private const val PREVIEW_ROTATION_DURATION_MS = 220
private const val FHD_REVEAL_DURATION_MS = 300L
private const val FHD_REVEAL_FRAME_MS = 16L
private const val FOUR_GIB_BYTES = 4L * 1024L * 1024L * 1024L
private const val PREVIEW_QUEUE_SWIPE_TRIGGER_DP = 96f
private const val PREVIEW_QUEUE_DIRECTION_RATIO = 1.15f
private const val PREVIEW_QUEUE_FLIGHT_DURATION_MS = 560
private const val PREVIEW_QUEUE_GHOST_PREROLL_MS = 32L
// 消散动画整体放慢（原 740ms），翻页起点按同一比例后移，节奏保持不变。
private const val PREVIEW_DELETE_SHRED_MS = 1_100
private const val PREVIEW_DELETE_PAGE_START_MS = 680L
private const val KEY_PREVIEW_DELETE_WARNING_VIEWED = "preview_delete_warning_viewed"
private const val PREVIEW_DELETE_FAILED_FLASH_MS = 900L
private const val PREVIEW_QUEUE_ANIMATION_TIMEOUT_MS = 1_000L
private val BurstPreviewButtonSize = 48.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberPhotoPreviewFlingBehavior(pagerState: PagerState): TargetedFlingBehavior {
    val maxDragPx = with(LocalDensity.current) { 80.dp.toPx() }
    val snapThreshold by remember(pagerState, maxDragPx) {
        derivedStateOf {
            val layout = pagerState.layoutInfo
            photoPreviewSnapThreshold(layout.pageSize + layout.pageSpacing, maxDragPx)
        }
    }
    return PagerDefaults.flingBehavior(state = pagerState, snapPositionalThreshold = snapThreshold)
}

private data class PreviewPhotoActions(
    val photo: PhotoPreviewItem.Photo,
    val canCollapseBurst: Boolean,
)

private data class PreviewEffectsRequest(
    val file: NikonCamera.FileInfo,
    val rotationQuarterTurns: Int,
)

/** The pager needs connectivity and camera labels, not catalog or signal-strength updates. */
private data class PreviewCameraUiState(
    val isConnectedToCamera: Boolean,
    val cameraManufacturer: String?,
    val cameraModel: String?,
)

private fun CameraState.toPreviewCameraUiState() = PreviewCameraUiState(
    isConnectedToCamera = isConnectedToCamera,
    cameraManufacturer = cameraManufacturer,
    cameraModel = cameraModel,
)

internal fun showPreviewPhotoEffects(
    enabled: Boolean,
    isReview: Boolean,
    file: NikonCamera.FileInfo?,
): Boolean = enabled && !isReview && file?.extension in setOf(".jpg", ".jpeg")

internal enum class PreviewQueueDragDirection { UNDECIDED, UPWARD, REJECTED }

/**
 * 默认缩放下只接管意图明确的上滑。横向或向下移动尽早放行，避免与翻页竞争；
 * 斜向尚未形成稳定方向时继续观察，不在触摸斜率的临界点突然抢手势。
 */
internal fun previewQueueDragDirection(
    totalDrag: Offset,
    touchSlop: Float,
): PreviewQueueDragDirection {
    if (totalDrag.getDistance() < touchSlop) return PreviewQueueDragDirection.UNDECIDED
    if (totalDrag.y >= 0f || abs(totalDrag.x) > -totalDrag.y) {
        return PreviewQueueDragDirection.REJECTED
    }
    return if (-totalDrag.y >= abs(totalDrag.x) * PREVIEW_QUEUE_DIRECTION_RATIO) {
        PreviewQueueDragDirection.UPWARD
    } else {
        PreviewQueueDragDirection.UNDECIDED
    }
}

/** 手指越过触发线后增加阻尼，既保持跟手，也避免照片被拖出过远。 */
internal fun previewQueueVisualOffset(upwardDistance: Float, triggerDistance: Float): Float {
    if (triggerDistance <= 0f) return 0f
    val distance = upwardDistance.coerceAtLeast(0f)
    val resisted = min(distance, triggerDistance) +
        max(0f, distance - triggerDistance) * 0.22f
    return -min(resisted, triggerDistance * 1.24f)
}

/** PTP DateTime（YYYYMMDDThhmmss…）转为预览页使用的稳定本地格式。 */
/**
 * 预览只展示文件编号与扩展名（"DSC_1234.JPG" → "1234.JPG"）。前缀随相机设置/色彩空间变化，
 * STA 直连拿不到真名时还是本地拼出的 "DSC_"，不具区分意义；编号规则与列表按编号筛选一致。
 */
internal fun previewDisplayFileName(fileName: String): String {
    val dot = fileName.lastIndexOf('.')
    val stem = if (dot > 0) fileName.substring(0, dot) else fileName
    val digits = stem.takeLastWhile { it.isDigit() }
    return if (digits.isEmpty()) fileName else digits + fileName.substring(stem.length)
}

internal fun formatPreviewCaptureDate(raw: String?): String? {
    if (raw == null || raw.length < 8 || !raw.take(8).all(Char::isDigit)) return null
    val year = raw.substring(0, 4).toInt()
    val month = raw.substring(4, 6).toInt()
    val day = raw.substring(6, 8).toInt()
    runCatching { java.time.LocalDate.of(year, month, day) }.getOrNull() ?: return null
    val date = "%04d-%02d-%02d".format(year, month, day)
    if (raw.length < 15 || raw[8] != 'T' || !raw.substring(9, 15).all(Char::isDigit)) {
        return date
    }
    val hour = raw.substring(9, 11).toInt()
    val minute = raw.substring(11, 13).toInt()
    val second = raw.substring(13, 15).toInt()
    runCatching { java.time.LocalTime.of(hour, minute, second) }.getOrNull() ?: return date
    return "$date %02d:%02d:%02d".format(hour, minute, second)
}

internal fun videoPreviewMetadata(
    fileSize: Long,
    captureDate: String?,
    overFourGbLabel: String,
): String = listOfNotNull(
    when {
        fileSize == PtpConstants.SIZE_UNKNOWN || fileSize > FOUR_GIB_BYTES -> overFourGbLabel
        fileSize > 0L -> formatFileSize(fileSize)
        else -> null
    },
    formatPreviewCaptureDate(captureDate),
).joinToString("  ·  ")

/** 预览分页模型与列表展示模型同构：合集是独立页面，不伪装成其中某张照片。 */
internal sealed interface PhotoPreviewItem {
    val key: Any

    data class Photo(
        val file: NikonCamera.FileInfo,
        val burstId: String? = null,
        val pairedFormatLabel: String? = null,
        val reviewKey: Int? = null,
        val backupCardSlots: List<Int> = emptyList(),
    ) : PhotoPreviewItem {
        override val key: Any = reviewKey ?: file.handle
    }

    data class BurstCollection(
        val id: String,
        val files: List<NikonCamera.FileInfo>
    ) : PhotoPreviewItem {
        override val key: Any = "preview_burst_$id"
    }
}

internal data class PreviewPhotoRemoval(
    val items: List<PhotoPreviewItem>,
    val nextOriginalPage: Int?,
)

private data class PreviewShred(
    val file: NikonCamera.FileInfo,
    val source: PreviewShredSource?,
    val closesPreview: Boolean,
)

internal fun removePreviewPhoto(items: List<PhotoPreviewItem>, deletedPage: Int): PreviewPhotoRemoval {
    val deleted = items[deletedPage] as PhotoPreviewItem.Photo
    var leftPage: Int? = null
    var rightPage: Int? = null
    val remaining = items.mapIndexedNotNull { index, item ->
        val retained = when (item) {
            is PhotoPreviewItem.Photo -> item.takeUnless { it.key == deleted.key }
            is PhotoPreviewItem.BurstCollection -> {
                if (item.id != deleted.burstId) item
                else {
                    val members = item.files.filterNot { it.handle == deleted.file.handle }
                    // Deletion is available on expanded members. A lone survivor is already a photo page.
                    if (members.size >= 2) item.copy(files = members) else null
                }
            }
        }
        if (retained != null) {
            if (index < deletedPage) leftPage = index
            else if (rightPage == null) rightPage = index
        }
        retained
    }
    return PreviewPhotoRemoval(remaining, rightPage ?: leftPage)
}

internal fun isPreviewBurstExpanded(
    items: List<PhotoPreviewItem>,
    collectionPage: Int,
    burstId: String
): Boolean =
    (items.getOrNull(collectionPage + 1) as? PhotoPreviewItem.Photo)?.burstId == burstId

internal fun expandPreviewBurst(
    items: List<PhotoPreviewItem>,
    collectionPage: Int,
    collection: PhotoPreviewItem.BurstCollection
): List<PhotoPreviewItem> {
    if (isPreviewBurstExpanded(items, collectionPage, collection.id)) return items
    val members = collection.files.map { file ->
        PhotoPreviewItem.Photo(file = file, burstId = collection.id)
    }
    return buildList(items.size + members.size) {
        addAll(items.take(collectionPage + 1))
        addAll(members)
        addAll(items.drop(collectionPage + 1))
    }
}

internal fun collapsePreviewBurst(
    items: List<PhotoPreviewItem>,
    burstId: String
): List<PhotoPreviewItem> =
    items.filterNot { it is PhotoPreviewItem.Photo && it.burstId == burstId }

/** 当前页必须是合集之后的真实成员；成员数量和所在序号不会影响返回的合集页。 */
internal fun previewBurstCollectionPage(
    items: List<PhotoPreviewItem>,
    memberPage: Int,
): Int? {
    val burstId = (items.getOrNull(memberPage) as? PhotoPreviewItem.Photo)?.burstId
        ?: return null
    val collectionPage = items.indexOfFirst {
        it is PhotoPreviewItem.BurstCollection && it.id == burstId
    }
    return collectionPage.takeIf { it in 0 until memberPage }
}

/**
 * 大图期间默认禁止远程缩略图；只有当前页 FHD 已确认不可用且 EXIF 已收尾时才兜底。
 */
internal fun allowPreviewRemoteThumbnailFallback(
    isCurrent: Boolean,
    fhdUnavailable: Boolean,
    exifFinished: Boolean,
): Boolean = isCurrent && fhdUnavailable && exifFinished

/**
 * 全屏预览层：普通页显示缓存缩略图的**未裁切**（Fit）完整画面；折叠连拍在分页中
 * 保持为一个合集页，只有用户主动展开才把成员插入其后。
 * 所有照片统一读取相机 FHD，相邻页预取在传输期间暂停。
 * 整体从被长按格子 [anchorRect] 的位置缩放展开，关闭时反向缩回（从哪来回哪去）。
 * 不读取已传照片的本地原图；FHD 不可用时回退缩略图。
 * 本层在深浅两种主题下都保持黑底沉浸式（照片查看器惯例，黑底最衬照片），
 * 因此内部直接用深色常量而非主题 token——这是有意的，不参与深浅切换。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun PhotoPreviewOverlay(
    items: List<PhotoPreviewItem>,
    initialIndex: Int,
    anchorRect: Rect?,
    cameraViewModel: CameraViewModel,
    hapticsEnabled: Boolean,
    transfersBusy: Boolean,
    // Review reuses viewing gestures/loading, but exposes no queue or crop actions.
    review: PhotoReviewOptions? = null,
    photoEffectsViewModel: TransferViewModel? = null,
    photoEffectsEnabled: Boolean = false,
    // 全局持久化方向：0..3 个逆时针 90°。只用作本次 overlay 初始值；
    // overlay 内部保留不取模的连续角度，保证 270°→0° 时仍是向左短转 90°。
    initialRotationQuarterTurns: Int = 0,
    // 由传输 ViewModel 持久化；所有连接方式和后续预览共用同一个档位。
    histogramMode: HistogramMode = HistogramMode.OFF,
    // 连拍成员 handle 集(列表页的检测结果):预览左上角展示连拍角标用;空集即不展示。
    burstHandles: Set<Int> = emptySet(),
    // 复用列表的任务索引与完成判定，预览不维护第二套传输状态。
    queueTaskFor: (NikonCamera.FileInfo) -> TransferTask? = { null },
    isTransferred: (NikonCamera.FileInfo) -> Boolean = { false },
    activeProgressFlow: StateFlow<ActiveTransferProgress?>,
    // A partly visible thumbnail still keeps its full Crop geometry; clip only its visible part.
    anchorVisibleRect: Rect? = anchorRect,
    // 根坐标中的真实队列胶囊承载区；预览残影使用它计算与列表一致的弧线落点。
    queueTargetBounds: Rect? = null,
    onQueueFlightStarted: (Int) -> Unit = {},
    onQueueFlightFinished: (Int) -> Unit = {},
    onQueueFlightsCancelled: (Int) -> Unit = {},
    onQueueFlightCaught: () -> Unit = {},
    // 把当前预览文件加入传输队列（父层只负责目录/连接校验与入队；动画留在本层）。
    onTransfer: (NikonCamera.FileInfo) -> Boolean = { false },
    onCropTransfer: (NikonCamera.FileInfo, com.ztransfer.crop.JpegCropSelection) -> Boolean = { _, _ -> false },
    // 合集页整组入队；动画在本层复用当前合集叠片，不借用被遮住的列表坐标。
    onTransferBurst: (List<NikonCamera.FileInfo>) -> Boolean = { false },
    // 预览内主动展开/收起合集时同步底层列表，关闭预览后两处状态一致。
    onBurstExpandedChange: (String, Boolean) -> Unit = { _, _ -> },
    // 每次旋转后回传归一化方向，父层写入全局偏好。
    onRotationChanged: (Int) -> Unit = {},
    onHistogramModeChanged: (HistogramMode) -> Unit = {},
    // 关闭前让底层列表把当前照片或合集移到可见位置，并返回格子的最新坐标。
    prepareDismissTarget: suspend (PhotoPreviewItem) -> PreviewReturnTarget? = { null },
    onDismiss: (PreviewReturnTarget?) -> Unit,
    deleteTargets: ((NikonCamera.FileInfo) -> List<PreviewDeleteTarget>)? = null,
    deletePhotoBlockReason: ((List<PreviewDeleteTarget>) -> PreviewDeleteBlock?)? = null,
    onDeleteBlocked: ((NikonCamera.FileInfo, String) -> Unit)? = null,
    onDeletePhoto: ((List<PreviewDeleteTarget>, () -> String?, (List<PreviewPhotoDeleteResult>) -> Unit) -> Unit)? = null,
) {

    // The overlay method only wires this session. Folding the layers back into
    // PhotoPreviewOverlay pushes a Boolean past ART register 255 and preview crashes.
    val runtime = remember {
        PhotoPreviewRuntime(
            initialItems = items,
            initialIndex = initialIndex,
            anchorRect = anchorRect,
            anchorVisibleRect = anchorVisibleRect,
            cameraViewModel = cameraViewModel,
            initialReview = review,
            initialRotationQuarterTurns = initialRotationQuarterTurns,
        )
    }
    runtime.bind(
        review = review,
        sourceItems = items,
        transfersBusy = transfersBusy,
        histogramMode = histogramMode,
        onTransfer = onTransfer,
        onCropTransfer = onCropTransfer,
        onTransferBurst = onTransferBurst,
        onBurstExpandedChange = onBurstExpandedChange,
        prepareDismissTarget = prepareDismissTarget,
        onDismiss = onDismiss,
        deleteTargets = deleteTargets,
        deletePhotoBlockReason = deletePhotoBlockReason,
        onDeleteBlocked = onDeleteBlocked,
        onDeletePhoto = onDeletePhoto,
        queueTargetBounds = queueTargetBounds,
        onQueueFlightStarted = onQueueFlightStarted,
        onQueueFlightFinished = onQueueFlightFinished,
        onQueueFlightsCancelled = onQueueFlightsCancelled,
        onQueueFlightCaught = onQueueFlightCaught,
    )
    runtime.syncKeys()
    runtime.BindScope(hapticsEnabled)
    runtime.BindPreferences()
    runtime.CollectCamera()
    runtime.Effects()
    runtime.Stage(
        photoEffectsViewModel = photoEffectsViewModel,
        photoEffectsEnabled = photoEffectsEnabled,
        burstHandles = burstHandles,
        queueTaskFor = queueTaskFor,
        isTransferred = isTransferred,
        activeProgressFlow = activeProgressFlow,
        histogramMode = histogramMode,
        onHistogramModeChanged = onHistogramModeChanged,
        onRotationChanged = onRotationChanged,
    )
}


/**
 * Preview state lives on this object so [PhotoPreviewOverlay] does not become one
 * Dalvik method. ART rejects that method once a Boolean lands in register 256 or
 * above and the process dies with VerifyError the moment preview opens. Two earlier
 * extractions (toolbar, then review retry) only stayed under the limit until the
 * next feature. Keep every layer below in its own method.
 */
@OptIn(ExperimentalFoundationApi::class)
private class PhotoPreviewRuntime(
    initialItems: List<PhotoPreviewItem>,
    val initialIndex: Int,
    anchorRect: Rect?,
    anchorVisibleRect: Rect?,
    val cameraViewModel: CameraViewModel,
    initialReview: PhotoReviewOptions?,
    initialRotationQuarterTurns: Int,
) {
    var sourceItems by mutableStateOf(initialItems)
    var previewItems by mutableStateOf(initialItems)
    var appliedFollowRevision by mutableStateOf(initialReview?.followRevision ?: 0)
    var followingLatest by mutableStateOf(false)
    var pendingFollowHandle by mutableStateOf<Int?>(null)
    val followVisibility = Animatable(1f)
    var followIncoming by mutableStateOf(false)
    var review by mutableStateOf(initialReview)
    val latestReview get() = review
    val reviewTap = PreviewReviewTapGuard()
    var fhdRetry by androidx.compose.runtime.mutableIntStateOf(0)
    val pagerState = PagerState(initialIndex, 0f) { previewItems.size }
    val pagingSettled by derivedStateOf {
        !pagerState.isScrollInProgress && abs(pagerState.currentPageOffsetFraction) < .01f
    }
    val currentItem get() = previewItems.getOrNull(pagerState.currentPage)
    val currentFile get() = (currentItem as? PhotoPreviewItem.Photo)?.file
    val currentHandle get() = currentFile?.handle
    val latestCurrentItem get() = currentItem
    var deleteControlExpanded by mutableStateOf(false)
    val deletePullDistancePx = androidx.compose.runtime.mutableFloatStateOf(0f)
    var armedDeleteTargets by mutableStateOf<List<PreviewDeleteTarget>?>(null)
    var effectsRequest by mutableStateOf<PreviewEffectsRequest?>(null)
    var effectsButtonBounds by mutableStateOf<Rect?>(null)
    var cropFile by mutableStateOf<NikonCamera.FileInfo?>(null)
    var cropPreview by mutableStateOf<com.ztransfer.crop.CropPreview?>(null)
    var cropFailed by mutableStateOf(false)
    var cropFailure by mutableStateOf<com.ztransfer.crop.CropPreparationException?>(null)
    var cropRetry by androidx.compose.runtime.mutableIntStateOf(0)
    var deletingPhoto by mutableStateOf(false)
    var deleteFailedHandle by mutableStateOf<Int?>(null)
    var deleteFailedRevision by androidx.compose.runtime.mutableIntStateOf(0)
    var shreddingPhoto by mutableStateOf<PreviewShred?>(null)
    val shredProgress = Animatable(0f)
    lateinit var context: Context
    var deleteHintText by mutableStateOf("")
    var deleteHintDurationMs by androidx.compose.runtime.mutableLongStateOf(2_400L)
    var deleteHintCentered by mutableStateOf(false)
    var deleteHintVisible by mutableStateOf(false)
    var deleteHintRevision by mutableStateOf(0)
    lateinit var previewScope: CoroutineScope
    var cameraState by mutableStateOf(cameraViewModel.state.value.toPreviewCameraUiState())
    var transfersBusy by mutableStateOf(false)
    val currentTransfersBusy get() = transfersBusy
    var overlayBounds by mutableStateOf<Rect?>(null)
    val openingAnchorRect = anchorRect
    val openingAnchorClip = anchorVisibleRect ?: anchorRect
    val openingFile = (initialItems.getOrNull(initialIndex) as? PhotoPreviewItem.Photo)?.file
    val openingThumbnail = openingFile?.let { cameraViewModel.cachedThumbnail(it.handle) }
    val needsOpeningPlacement get() = review == null && openingAnchorRect != null &&
        openingThumbnail != null && openingFile?.extension !in VIDEO_EXTENSIONS
    var openingPlacement by mutableStateOf<PreviewImagePlacement?>(null)
    var closingPlacement by mutableStateOf<PreviewImagePlacement?>(null)
    val openingReady get() = !needsOpeningPlacement || openingPlacement != null
    val anchorClipPath = Path()
    val anchorClipMatrix = Matrix()
    var collapseAnchorRect by mutableStateOf(openingAnchorRect)
    var collapseAnchorClip by mutableStateOf(openingAnchorClip)
    val progress = Animatable(0f)
    var closing by mutableStateOf(false)
    var burstTransitionBusy by mutableStateOf(false)
    var deferredLoadsEnabled by mutableStateOf(initialReview != null)
    val highResolutionBitmaps = androidx.compose.runtime.mutableStateMapOf<Int, ImageBitmap>()
    val fhdHistograms = androidx.compose.runtime.mutableStateMapOf<Int, LuminanceHistogram>()
    val fhdOrientations = androidx.compose.runtime.mutableStateMapOf<Int, Int>()
    val highResolutionLoading = androidx.compose.runtime.mutableStateMapOf<Int, Boolean>()
    val fhdUnavailable = androidx.compose.runtime.mutableStateMapOf<Int, Boolean>()
    val displayedBitmaps = androidx.compose.runtime.mutableStateMapOf<Int, ImageBitmap>()
    var displayedAngle by mutableStateOf<State<Float>?>(null)
    val exifData = androidx.compose.runtime.mutableStateMapOf<Int, PhotoExif?>()
    val exifLoading = androidx.compose.runtime.mutableStateMapOf<Int, Boolean>()
    val exifFinished = androidx.compose.runtime.mutableStateMapOf<Int, Boolean>()
    var rotationDegrees by androidx.compose.runtime.mutableFloatStateOf(
        -90f * Math.floorMod(initialRotationQuarterTurns, 4),
    )
    lateinit var orientationPreferences: SharedPreferences
    private var preferencesBound = false
    var deleteWarningShown by mutableStateOf(false)
    var albumAutoOrientation by mutableStateOf(false)
    var albumOrientationHintVisible by mutableStateOf(false)
    val autoOrientationEnabled get() = review?.followPhotoOrientation ?: albumAutoOrientation
    var cropRestoring by mutableStateOf(false)
    var autoCropRotation by mutableStateOf<Float?>(null)
    var previewViewport by mutableStateOf(PreviewViewportState())
    var previewPlacement by mutableStateOf<PreviewImagePlacement?>(null)
    var readDisplayedPlacement by mutableStateOf<(() -> PreviewImagePlacement?)?>(null)
    var cropPlacement by mutableStateOf<PreviewImagePlacement?>(null)
    val cropLayoutProgress = Animatable(0f)
    var cropInitialScale by androidx.compose.runtime.mutableFloatStateOf(1f)
    var cropInitialOffset by mutableStateOf(Offset.Zero)
    var cropGeometry by mutableStateOf<CropEditorGeometry?>(null)
    var cropConfirming by mutableStateOf(false)
    lateinit var haptics: Haptics
    var reportedZoomed by mutableStateOf(false)
    val currentZoomed by derivedStateOf {
        if (currentItem is PhotoPreviewItem.Photo) previewViewport.scale.floatValue > 1.01f
        else reportedZoomed
    }
    var queueGestureActive by mutableStateOf(false)
    var queueAnimating by mutableStateOf(false)
    var queueOffsetY by androidx.compose.runtime.mutableFloatStateOf(0f)
    var queueFlightProgress by androidx.compose.runtime.mutableFloatStateOf(0f)
    var queueFlightBitmap by mutableStateOf<ImageBitmap?>(null)
    var queueFlightCrop by mutableStateOf<CropQueueVisual?>(null)
    var queueFlightBurstFiles by mutableStateOf<List<NikonCamera.FileInfo>?>(null)
    var queueFlightRotation by androidx.compose.runtime.mutableFloatStateOf(0f)
    var queueFlightSourcePlacement by mutableStateOf<PreviewImagePlacement?>(null)
    var queueFlightTarget by mutableStateOf<Rect?>(null)
    var queueMotionJob by mutableStateOf<Job?>(null)
    val burstStackMotion = Animatable(0f)
    val burstPagerScale = Animatable(1f)
    val burstPagerAlpha = Animatable(1f)
    val burstPagerSlide = Animatable(0f)
    var animatedBurstId by mutableStateOf<String?>(null)
    var histogramMode by mutableStateOf(HistogramMode.OFF)
    val histogramVisible get() = histogramMode != HistogramMode.OFF
    var deletePullThresholdPx = 0f
    var queueSwipeTriggerPx = 0f
    var queueThrowApexPx = 0f
    var onTransfer: (NikonCamera.FileInfo) -> Boolean = { false }
    var onCropTransfer: (NikonCamera.FileInfo, com.ztransfer.crop.JpegCropSelection) -> Boolean = { _, _ -> false }
    var onTransferBurst: (List<NikonCamera.FileInfo>) -> Boolean = { false }
    var onBurstExpandedChange: (String, Boolean) -> Unit = { _, _ -> }
    var prepareDismissTarget: suspend (PhotoPreviewItem) -> PreviewReturnTarget? = { null }
    var onDismiss: (PreviewReturnTarget?) -> Unit = {}
    var deleteTargets: ((NikonCamera.FileInfo) -> List<PreviewDeleteTarget>)? = null
    var deletePhotoBlockReason: ((List<PreviewDeleteTarget>) -> PreviewDeleteBlock?)? = null
    var onDeleteBlocked: ((NikonCamera.FileInfo, String) -> Unit)? = null
    var onDeletePhoto: ((List<PreviewDeleteTarget>, () -> String?, (List<PreviewPhotoDeleteResult>) -> Unit) -> Unit)? = null
    var queueTargetBounds: Rect? = null
    var onQueueFlightStarted: (Int) -> Unit = {}
    var onQueueFlightFinished: (Int) -> Unit = {}
    var onQueueFlightsCancelled: (Int) -> Unit = {}
    var onQueueFlightCaught: () -> Unit = {}
    val currentOnTransfer get() = onTransfer
    val currentOnTransferBurst get() = onTransferBurst
    val currentQueueTargetBounds get() = queueTargetBounds
    val currentOnQueueFlightStarted get() = onQueueFlightStarted
    val currentOnQueueFlightFinished get() = onQueueFlightFinished
    val currentOnQueueFlightsCancelled get() = onQueueFlightsCancelled
    val currentOnQueueFlightCaught get() = onQueueFlightCaught
    val latestPrepareDismissTarget get() = prepareDismissTarget
    val latestOnDismiss get() = onDismiss
    val hasDeleteControl get() = review == null && onDeletePhoto != null && deletePhotoBlockReason != null
    val previewToolsEnabled get() = !followingLatest && !closing && effectsRequest == null && cropFile == null &&
        !cropRestoring && cropLayoutProgress.value == 0f
    val previewGesturesEnabled get() = previewToolsEnabled && !deletingPhoto
    private var viewportBound = false
    private var viewportHandle: Int? = null
    private var deleteFileBound = false
    private var boundDeleteFile: NikonCamera.FileInfo? = null
    private var boundCropPreview: com.ztransfer.crop.CropPreview? = null

    fun bind(
        review: PhotoReviewOptions?,
        sourceItems: List<PhotoPreviewItem>,
        transfersBusy: Boolean,
        histogramMode: HistogramMode,
        onTransfer: (NikonCamera.FileInfo) -> Boolean,
        onCropTransfer: (NikonCamera.FileInfo, com.ztransfer.crop.JpegCropSelection) -> Boolean,
        onTransferBurst: (List<NikonCamera.FileInfo>) -> Boolean,
        onBurstExpandedChange: (String, Boolean) -> Unit,
        prepareDismissTarget: suspend (PhotoPreviewItem) -> PreviewReturnTarget?,
        onDismiss: (PreviewReturnTarget?) -> Unit,
        deleteTargets: ((NikonCamera.FileInfo) -> List<PreviewDeleteTarget>)?,
        deletePhotoBlockReason: ((List<PreviewDeleteTarget>) -> PreviewDeleteBlock?)?,
        onDeleteBlocked: ((NikonCamera.FileInfo, String) -> Unit)?,
        onDeletePhoto: ((List<PreviewDeleteTarget>, () -> String?, (List<PreviewPhotoDeleteResult>) -> Unit) -> Unit)?,
        queueTargetBounds: Rect?,
        onQueueFlightStarted: (Int) -> Unit,
        onQueueFlightFinished: (Int) -> Unit,
        onQueueFlightsCancelled: (Int) -> Unit,
        onQueueFlightCaught: () -> Unit,
    ) {
        this.review = review
        this.sourceItems = sourceItems
        this.transfersBusy = transfersBusy
        this.histogramMode = histogramMode
        this.onTransfer = onTransfer
        this.onCropTransfer = onCropTransfer
        this.onTransferBurst = onTransferBurst
        this.onBurstExpandedChange = onBurstExpandedChange
        this.prepareDismissTarget = prepareDismissTarget
        this.onDismiss = onDismiss
        this.deleteTargets = deleteTargets
        this.deletePhotoBlockReason = deletePhotoBlockReason
        this.onDeleteBlocked = onDeleteBlocked
        this.onDeletePhoto = onDeletePhoto
        this.queueTargetBounds = queueTargetBounds
        this.onQueueFlightStarted = onQueueFlightStarted
        this.onQueueFlightFinished = onQueueFlightFinished
        this.onQueueFlightsCancelled = onQueueFlightsCancelled
        this.onQueueFlightCaught = onQueueFlightCaught
    }

    fun bindPreferences(context: Context) {
        this.context = context
        if (preferencesBound) return
        preferencesBound = true
        orientationPreferences = context.getSharedPreferences("ztransfer", Context.MODE_PRIVATE)
        deleteWarningShown = orientationPreferences.getBoolean(KEY_PREVIEW_DELETE_WARNING_VIEWED, false)
        albumAutoOrientation = review == null &&
            orientationPreferences.getBoolean("album_preview_match_orientation", false)
    }

    fun syncKeys() {
        val handle = currentHandle
        if (!viewportBound || viewportHandle != handle) {
            viewportBound = true
            viewportHandle = handle
            previewViewport = PreviewViewportState()
            previewPlacement = null
            readDisplayedPlacement = null
            displayedAngle = null
        }
        val file = currentFile
        if (!deleteFileBound || boundDeleteFile != file) {
            deleteFileBound = true
            boundDeleteFile = file
            deletePullDistancePx.floatValue = 0f
            armedDeleteTargets = null
        }
        val prepared = cropPreview
        if (boundCropPreview != prepared) {
            boundCropPreview = prepared
            cropGeometry = prepared?.let { CropEditorGeometry(it.source) }
            cropConfirming = false
        }
    }

    fun showDeleteHint(message: String, durationMs: Long = 2_400L, centered: Boolean = false) {
        deleteHintText = message
        deleteHintDurationMs = durationMs
        deleteHintCentered = centered
        deleteHintVisible = true
        deleteHintRevision++
    }
    fun showDeleteHint(message: Int, durationMs: Long = 2_400L, centered: Boolean = false) =
        showDeleteHint(context.getString(message), durationMs, centered)

    fun showsDeleteControl(file: NikonCamera.FileInfo): Boolean =
        hasDeleteControl && file.extension !in VIDEO_EXTENSIONS

    fun updateAlbumAutoOrientation(enabled: Boolean) {
        albumAutoOrientation = enabled
        albumOrientationHintVisible = enabled
        orientationPreferences.edit().putBoolean("album_preview_match_orientation", enabled).apply()
    }

    fun followsPhotoOrientation(file: NikonCamera.FileInfo): Boolean =
        autoOrientationEnabled && file.extension !in VIDEO_EXTENSIONS

    fun resolvedPhotoRotation(file: NikonCamera.FileInfo): Float? {
        val image = highResolutionBitmaps[file.handle]
            ?: displayedBitmaps[file.handle]
            ?: cameraViewModel.cachedThumbnail(file.handle)
            ?: return null
        return com.ztransfer.crop.reviewDisplayRotationDegrees(
            sourceOrientation = exifData[file.handle]?.orientation,
            embeddedOrientation = fhdOrientations[file.handle],
            width = image.width,
            height = image.height,
        )
    }

    fun photoRotationDegrees(file: NikonCamera.FileInfo): Float {
        // 视频只展示封面缩略图，不参与手动旋转，始终按缩略图原方向显示。
        if (file.extension in VIDEO_EXTENSIONS) return 0f
        if (cropFile?.handle == file.handle || (cropRestoring && currentHandle == file.handle)) {
            autoCropRotation?.let { return it }
        }
        if (!followsPhotoOrientation(file)) return rotationDegrees
        // Until the photo's orientation is resolved, show the bitmap in its decoded direction.
        return resolvedPhotoRotation(file) ?: 0f
    }

    /** Photo angle is final, or both EXIF and preview loads have finished without one. */
    fun reviewOrientationReady(file: NikonCamera.FileInfo): Boolean {
        val handle = file.handle
        val exifDone = exifFinished[handle] == true
        if (!com.ztransfer.crop.reviewOrientationSettled(fhdOrientations[handle], exifDone)) return false
        if (resolvedPhotoRotation(file) != null) return true
        val previewDone = fhdUnavailable[handle] == true || highResolutionBitmaps[handle] != null
        return exifDone && previewDone
    }

    fun closeCrop() {
        if (cropFile == null || cropRestoring) return
        val viewport = previewViewport
        val restoreScale = cropInitialScale
        val restoreOffset = cropInitialOffset
        val startScale = viewport.scale.floatValue
        val startOffset = viewport.offset.value
        cropRestoring = true
        cropFile = null
        previewScope.launch {
            try {
                // Input recovery has a bounded lifetime, independent of the fade's frame clock.
                withTimeoutOrNull(600) {
                    if (startScale != restoreScale || startOffset != restoreOffset) {
                        Animatable(0f).animateTo(1f, tween(220)) {
                            viewport.scale.floatValue = startScale + (restoreScale-startScale)*value
                            viewport.offset.value = androidx.compose.ui.geometry.lerp(startOffset, restoreOffset, value)
                        }
                    } else delay(220)
                }
            } finally {
                viewport.scale.floatValue = restoreScale
                viewport.offset.value = restoreOffset
                autoCropRotation = null
                cropRestoring = false
            }
        }
    }

    fun startClose() {
        if (effectsRequest == null) {
            if (cropFile != null) closeCrop()
            else if (!burstTransitionBusy && !cropRestoring && !closing && !deletingPhoto) {
                val file = currentFile
                closingPlacement = (readDisplayedPlacement?.invoke() ?: previewPlacement)
                    .takeIf { file != null && file.extension !in VIDEO_EXTENSIONS }
                closing = true
            }
        }
    }

    fun animateDeletedPhoto(file: NikonCamera.FileInfo) {
        val originalItems = previewItems
        val deletedPage = originalItems.indexOfFirst { (it as? PhotoPreviewItem.Photo)?.file == file }
        if (deletedPage < 0) {
            armedDeleteTargets = null
            deletingPhoto = false
            deleteControlExpanded = false
            return
        }
        val removal = removePreviewPhoto(originalItems, deletedPage)
        val next = removal.nextOriginalPage
        val bitmap = displayedBitmaps[file.handle]
        val placement = readDisplayedPlacement?.invoke()
        val source = if (bitmap != null && placement != null && !placement.image.isEmpty) {
            val landscape = placement.image.width >= placement.image.height
            PreviewShredSource(bitmap, placement, previewDissolveFlakes(landscape, Random.Default))
        } else null
        haptics.shredDelete()
        previewScope.launch {
            try {
                shredProgress.snapTo(0f)
                shreddingPhoto = PreviewShred(file, source, closesPreview = next == null)
                coroutineScope {
                    launch {
                        shredProgress.animateTo(
                            1f, tween(PREVIEW_DELETE_SHRED_MS, easing = androidx.compose.animation.core.LinearEasing),
                        )
                    }
                    if (next != null) {
                        delay(PREVIEW_DELETE_PAGE_START_MS)
                        pagerState.animateScrollToPage(next, animationSpec = Motion.workspaceProgress)
                    }
                }
            } finally {
                // The camera has already removed this photo. Commit even if the pager animation is interrupted.
                if (next == null) {
                    latestOnDismiss(null)
                } else {
                    val nextKey = originalItems[next].key
                    previewItems = removal.items
                    pagerState.requestScrollToPage(removal.items.indexOfFirst { it.key == nextKey })
                }
                shreddingPhoto = null
                deletingPhoto = false
                armedDeleteTargets = null
            }
        }
    }
    fun copyPreviewCacheForSurvivingBackup(fromHandle: Int, toHandle: Int) {
        if (fromHandle == toHandle) return
        displayedBitmaps[fromHandle]?.let { if (toHandle !in displayedBitmaps) displayedBitmaps[toHandle] = it }
        highResolutionBitmaps[fromHandle]?.let {
            if (toHandle !in highResolutionBitmaps) highResolutionBitmaps[toHandle] = it
        }
        fhdHistograms[fromHandle]?.let { if (toHandle !in fhdHistograms) fhdHistograms[toHandle] = it }
        fhdOrientations[fromHandle]?.let { if (toHandle !in fhdOrientations) fhdOrientations[toHandle] = it }
        fhdUnavailable[fromHandle]?.let { if (toHandle !in fhdUnavailable) fhdUnavailable[toHandle] = it }
        if (fromHandle in exifData && toHandle !in exifData) exifData[toHandle] = exifData[fromHandle]
        exifFinished[fromHandle]?.let { if (toHandle !in exifFinished) exifFinished[toHandle] = it }
    }
    fun showDeleteResults(
        file: NikonCamera.FileInfo,
        targets: List<PreviewDeleteTarget>,
        results: List<PreviewPhotoDeleteResult>,
    ) {
        when (val outcome = resolvePreviewDeleteOutcome(file, targets, results)) {
            PreviewDeleteOutcome.AllDeleted -> animateDeletedPhoto(file)
            is PreviewDeleteOutcome.DismissWithHint -> {
                armedDeleteTargets = null
                deletingPhoto = false
                haptics.failure()
                latestOnDismiss(null)
            }
            is PreviewDeleteOutcome.KeepOpen -> {
                armedDeleteTargets = null
                deletingPhoto = false
                // 原图仍在且文字已随确认收回，回到缩起避免“已展开但看不到文字”。
                deleteControlExpanded = false
                haptics.failure()
                outcome.survivingCopy?.let { surviving ->
                    copyPreviewCacheForSurvivingBackup(file.handle, surviving.handle)
                    previewItems = previewItems.map { item ->
                        when (item) {
                            is PhotoPreviewItem.Photo -> if (item.file == file) item.copy(file = surviving) else item
                            is PhotoPreviewItem.BurstCollection ->
                                if (file in item.files) item.copy(files = item.files.map { if (it == file) surviving else it })
                                else item
                        }
                    }
                    pagerState.requestScrollToPage(pagerState.currentPage)
                }
                deleteFailedHandle = (outcome.survivingCopy ?: file).handle
                deleteFailedRevision++
                showDeleteHint(formatPreviewDeleteHint(context, outcome.messageRes, outcome.copyStatuses))
            }
        }
    }

    fun settleQueuePhoto() {
        queueMotionJob?.cancel()
        val start = queueOffsetY
        if (abs(start) < 0.5f) {
            queueOffsetY = 0f
            return
        }
        queueMotionJob = previewScope.launch {
            Animatable(start).animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = 0.82f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            ) { queueOffsetY = value }
        }
    }

    fun startPreviewQueueFlight(
        bitmap: ImageBitmap?,
        rotation: Float,
        burstFiles: List<NikonCamera.FileInfo>? = null,
        cropVisual: CropQueueVisual? = null,
        enqueue: () -> Boolean,
    ): Boolean {
        if (review != null || closing) return false
        // One flight owns the pager animation. Further manual adds go straight to the queue.
        if (queueAnimating) return cropVisual == null && enqueue()
        // 父层先完成目录/连接校验并确认真实入队；被拒绝时不抬图、不放残影、
        // 不触发胶囊接收，避免视觉反馈与实际队列相矛盾。
        if (!enqueue()) return false
        val heldCount = burstFiles?.size ?: 1
        currentOnQueueFlightStarted(heldCount)
        queueMotionJob?.cancel()
        queueGestureActive = false
        queueAnimating = true
        queueFlightProgress = 0f
        queueFlightRotation = rotation
        queueFlightSourcePlacement = readDisplayedPlacement?.invoke() ?: previewPlacement
        queueFlightTarget = currentQueueTargetBounds
        queueFlightBitmap = bitmap
        queueFlightCrop = cropVisual
        queueFlightBurstFiles = burstFiles

        queueMotionJob = previewScope.launch {
            var reachedFlightEnd = false
            try {
                // 极少数设备的 Compose 帧钟可能暂停；超时只兜底复位视觉状态，
                // 入队已在上方同步提交，绝不会因动画未返回而锁死后续操作。
                withTimeoutOrNull(PREVIEW_QUEUE_ANIMATION_TIMEOUT_MS) {
                    coroutineScope {
                        if(cropVisual==null) launch {
                            val riseDuration = if (queueOffsetY < -1f) 105 else 155
                            Animatable(queueOffsetY).animateTo(
                                targetValue = -queueThrowApexPx,
                                animationSpec = tween(riseDuration, easing = FastOutSlowInEasing),
                            ) { queueOffsetY = value }
                            Animatable(queueOffsetY).animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = 0.78f,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                            ) { queueOffsetY = value }
                        }
                        launch {
                            if ((queueFlightBitmap != null || queueFlightBurstFiles != null) &&
                                queueFlightTarget != null
                            ) {
                                delay(PREVIEW_QUEUE_GHOST_PREROLL_MS)
                                Animatable(0f).animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(
                                        PREVIEW_QUEUE_FLIGHT_DURATION_MS,
                                        easing = QueueFlightEasing,
                                    ),
                                ) { queueFlightProgress = value }
                            }
                            // 与列表 QueueFlightGhost 同一时机：残影真正抵达后才让胶囊接住。
                            currentOnQueueFlightCaught()
                            reachedFlightEnd = true
                        }
                    }
                }
            } finally {
                queueOffsetY = 0f
                queueFlightProgress = 0f
                queueFlightBitmap = null
                queueFlightSourcePlacement = null
                queueFlightCrop = null
                queueFlightBurstFiles = null
                queueFlightTarget = null
                queueAnimating = false
                queueMotionJob = null
                if (reachedFlightEnd) currentOnQueueFlightFinished(heldCount)
                else currentOnQueueFlightsCancelled(heldCount)
            }
        }
        return true
    }

    fun enqueueFromPreview(file: NikonCamera.FileInfo) {
        // FHD 已经在屏幕上时直接复用；否则复用打开预览所用的缓存缩略图。
        // 先挂载 alpha=0 的影子并预留两帧，再开始飞行，避免首次绘制纹理闪现。
        val displayedBitmap = displayedBitmaps[file.handle]
        val bitmap = displayedBitmap ?: highResolutionBitmaps[file.handle]
            ?: cameraViewModel.cachedThumbnail(file.handle)
        val angle = displayedAngle?.value?.takeIf { displayedBitmap != null } ?: photoRotationDegrees(file)
        startPreviewQueueFlight(bitmap, angle) {
            currentOnTransfer(file)
        }
    }

    fun enqueueBurstFromPreview(collection: PhotoPreviewItem.BurstCollection) {
        if (collection.files.isEmpty()) return
        startPreviewQueueFlight(
            bitmap = null,
            rotation = 0f,
            burstFiles = collection.files,
        ) {
            currentOnTransferBurst(collection.files)
        }
    }

    val expandPreviewBurstCollection: (PhotoPreviewItem.BurstCollection) -> Unit =
        expand@{ collection ->
            if (closing || burstTransitionBusy || collection.files.isEmpty()) return@expand
            val page = pagerState.currentPage
            if (previewItems.getOrNull(page) != collection) return@expand
            val alreadyExpanded = isPreviewBurstExpanded(previewItems, page, collection.id)
            burstTransitionBusy = true
            animatedBurstId = collection.id
            haptics.tick()
            previewScope.launch {
                try {
                    // 这个按钮永远只表示“展开并进入第一张”，不根据 expanded 改图标或语义。
                    // 用户滑回已展开的合集页再次点击时，只回到第一张，不重复更新列表模型。
                    burstStackMotion.snapTo(0f)
                    if (!alreadyExpanded) {
                        previewItems = expandPreviewBurst(previewItems, page, collection)
                        onBurstExpandedChange(collection.id, true)
                        withFrameNanos { }
                    }
                    coroutineScope {
                        launch {
                            burstStackMotion.animateTo(
                                1f,
                                tween(165, easing = FastOutSlowInEasing),
                            )
                        }
                        launch {
                            delay(24)
                            pagerState.animateScrollToPage(
                                page = page + 1,
                                animationSpec = tween(205, easing = FastOutSlowInEasing),
                            )
                        }
                    }
                } finally {
                    burstStackMotion.snapTo(0f)
                    burstPagerScale.snapTo(1f)
                    burstPagerAlpha.snapTo(1f)
                    burstPagerSlide.snapTo(0f)
                    animatedBurstId = null
                    burstTransitionBusy = false
                }
            }
        }

    val collapsePreviewBurstMember: (String) -> Unit = collapseMember@{ burstId ->
        if (closing || burstTransitionBusy || queueAnimating || queueGestureActive ||
            queueMotionJob?.isActive == true
        ) {
            return@collapseMember
        }
        val memberPage = pagerState.currentPage
        val member = previewItems.getOrNull(memberPage) as? PhotoPreviewItem.Photo
            ?: return@collapseMember
        if (member.burstId != burstId) return@collapseMember
        val collectionPage = previewBurstCollectionPage(previewItems, memberPage)
            ?: return@collapseMember

        burstTransitionBusy = true
        animatedBurstId = burstId
        haptics.tick()
        previewScope.launch {
            try {
                // 无论当前是第几张，都模拟一次标准的“返回上一页”：成员向右离场，
                // 合集从左侧进入。在不可见的交接帧定位合集，避免横穿几十张成员。
                burstStackMotion.snapTo(1f)
                coroutineScope {
                    launch {
                        burstPagerScale.animateTo(
                            0.985f,
                            tween(120, easing = FastOutSlowInEasing),
                        )
                    }
                    launch {
                        burstPagerAlpha.animateTo(
                            0f,
                            tween(120, easing = FastOutSlowInEasing),
                        )
                    }
                    launch {
                        burstPagerSlide.animateTo(
                            0.22f,
                            tween(120, easing = FastOutSlowInEasing),
                        )
                    }
                }
                pagerState.scrollToPage(collectionPage)

                // 当前页已经稳定落在合集上，此时原子移除成员不会改变用户正在看的页面。
                previewItems = collapsePreviewBurst(previewItems, burstId)
                onBurstExpandedChange(burstId, false)
                burstPagerSlide.snapTo(-0.22f)
                withFrameNanos { }
                coroutineScope {
                    launch {
                        burstStackMotion.animateTo(
                            0f,
                            spring(
                                dampingRatio = 0.7f,
                                stiffness = Spring.StiffnessHigh,
                            ),
                        )
                    }
                    launch {
                        burstPagerScale.animateTo(
                            1f,
                            spring(
                                dampingRatio = 0.68f,
                                stiffness = Spring.StiffnessHigh,
                            ),
                        )
                    }
                    launch {
                        burstPagerAlpha.animateTo(
                            1f,
                            tween(150, easing = FastOutSlowInEasing),
                        )
                    }
                    launch {
                        burstPagerSlide.animateTo(
                            0f,
                            tween(165, easing = FastOutSlowInEasing),
                        )
                    }
                }
            } finally {
                burstStackMotion.snapTo(0f)
                burstPagerScale.snapTo(1f)
                burstPagerAlpha.snapTo(1f)
                burstPagerSlide.snapTo(0f)
                animatedBurstId = null
                burstTransitionBusy = false
            }
        }
    }

    suspend fun loadHighResolutionPage(
        page: Int,
        awaitExisting: Boolean = false,
        allowCameraRequest: Boolean,
        targetFile: NikonCamera.FileInfo? = (previewItems.getOrNull(page) as? PhotoPreviewItem.Photo)?.file,
    ): Boolean {
        val file = targetFile ?: return false
        val h = file.handle
        if (file.extension in VIDEO_EXTENSIONS) {
            fhdUnavailable[h] = true
            return false
        }
        if (h in highResolutionBitmaps) return false
        if (highResolutionLoading.containsKey(h)) {
            if (!awaitExisting) return false
            while (highResolutionLoading.containsKey(h)) delay(16)
            if (h in highResolutionBitmaps) return false
        }
        // 离线时保留已有缓存，不把临时断线记成相机不支持 FHD。
        if (!allowCameraRequest) return false
        fhdUnavailable.remove(h)
        highResolutionLoading[h] = true
        try {
            var histogram: LuminanceHistogram? = null
            var previewOrientation: Int? = null
            val decodeHistogram = latestReview == null || histogramVisible
            val onJpeg: (ByteArray) -> Unit = { bytes ->
                previewOrientation = com.ztransfer.crop.parseJpegCropOrientation(bytes)
                if (decodeHistogram) histogram = previewHistogramFromJpeg(bytes)
            }
            val reviewLoader = latestReview
            val res = (if (reviewLoader != null) reviewLoader.loadPreview(file, onJpeg)
                else cameraViewModel.loadFhdPreview(file, onJpeg)) ?: run {
                fhdUnavailable[h] = true
                return false
            }
            previewOrientation?.let { fhdOrientations[h] = it }
            histogram?.let { fhdHistograms[h] = it }
            highResolutionBitmaps[h] = res
            fhdUnavailable.remove(h)
            return true
        } finally {
            highResolutionLoading.remove(h)
        }
    }

    // 当前页和自动方向的邻页共用 EXIF 缓存与进行中的读取。
    suspend fun loadExifFile(file: NikonCamera.FileInfo) {
        val h = file.handle
        while (exifLoading.containsKey(h)) delay(16)
        // The previous page's prefetch may have been cancelled while this page was waiting.
        if (exifFinished[h] == true || h in exifData) return
        exifFinished.remove(h)
        exifLoading[h] = true
        try {
            exifData[h] = cameraViewModel.loadExif(file)
            exifFinished[h] = true
        } finally {
            exifLoading.remove(h)
        }
    }

    suspend fun loadExifPage(page: Int) {
        val file = (previewItems.getOrNull(page) as? PhotoPreviewItem.Photo)?.file ?: return
        loadExifFile(file)
    }

    fun finalShredFade(): Float = if (shreddingPhoto?.closesPreview == true) {
        ((1f - shredProgress.value) / .28f).coerceIn(0f, 1f)
    } else 1f
}

@Composable
private fun PhotoPreviewRuntime.BindScope(hapticsEnabled: Boolean) {
    previewScope = rememberCoroutineScope()
    haptics = rememberHaptics(hapticsEnabled)
}

@Composable
private fun PhotoPreviewRuntime.BindPreferences() {
    bindPreferences(LocalContext.current)
}

@Composable
private fun PhotoPreviewRuntime.CollectCamera() {
    val state by remember(cameraViewModel) {
        cameraViewModel.state.map(CameraState::toPreviewCameraUiState).distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = cameraViewModel.state.value.toPreviewCameraUiState(),
    )
    cameraState = state
}

@Composable
private fun PhotoPreviewRuntime.Effects() {
    val review = review
    LaunchedEffect(deleteFailedRevision) {
        if (deleteFailedHandle != null) {
            delay(PREVIEW_DELETE_FAILED_FLASH_MS)
            deleteFailedHandle = null
        }
    }

    LaunchedEffect(deleteHintRevision) {
        if (deleteHintVisible) {
            delay(deleteHintDurationMs)
            deleteHintVisible = false
        }
    }

    LaunchedEffect(overlayBounds != null) {
        if (overlayBounds == null || deferredLoadsEnabled) return@LaunchedEffect
        // Start with the actual opening layout, not its earlier initial composition. Give the
        // final animation frame a bounded grace period; a stalled frame clock cannot block FHD.
        delay(PREVIEW_DEFERRED_LOAD_DELAY_MS)
        withTimeoutOrNull(120L) {
            androidx.compose.runtime.snapshotFlow { progress.value >= 1f }.first { it }
        }
        if (!closing) deferredLoadsEnabled = true
    }

    LaunchedEffect(overlayBounds, openingReady, closing) {
        if (!closing && openingReady && overlayBounds != null && progress.value < 1f) {
            progress.animateTo(1f, Motion.overlayExpand)
        }
    }
    LaunchedEffect(closing) {
        if (closing) {
            if (latestReview != null) {
                // Monitor review owns a full-screen black surface outside this overlay.
                // Let that host fade everything together instead of fading into its black
                // backdrop first and then abruptly revealing live view.
                latestOnDismiss(null)
                return@LaunchedEffect
            }
            // 长列表的远距离预定位发生在不透明预览层之后；随后才向最新格子坐标缩回，
            // 因此既不会暴露 LazyGrid 的长距离跳段，也不会飞回已经失效的旧格位。
            val returnTarget = latestCurrentItem?.let { latestPrepareDismissTarget(it) }
            collapseAnchorRect = returnTarget?.bounds?.image
            collapseAnchorClip = returnTarget?.bounds?.visible
            progress.animateTo(0f, Motion.overlayCollapse)
            latestOnDismiss(returnTarget)
        }
    }

    LaunchedEffect(albumOrientationHintVisible) {
        if (albumOrientationHintVisible) {
            delay(1800)
            albumOrientationHintVisible = false
        }
    }

    LaunchedEffect(cropFile != null) {
        val target = if (cropFile != null) 1f else 0f
        val viewport = previewViewport
        val entryScale = viewport.scale.floatValue
        val entryOffset = viewport.offset.value
        withTimeoutOrNull(600) {
            cropLayoutProgress.animateTo(target, tween(220)) {
                if (target == 1f) {
                    viewport.scale.floatValue = entryScale + (1f-entryScale)*value
                    viewport.offset.value = entryOffset * (1f-value)
                }
            }
        }
        if (target == 1f) {
            viewport.scale.floatValue = 1f
            viewport.offset.value = Offset.Zero
        }
        cropLayoutProgress.snapTo(target)
    }

    LaunchedEffect(cropFile,cropRetry,cropFile?.handle?.let(highResolutionBitmaps::get),cropFile?.handle?.let(fhdUnavailable::get),cameraState.isConnectedToCamera) {
        val file=cropFile
        if(file==null) {
            delay(220)
            cropPreview=null;cropFailed=false;cropFailure=null
        } else {
            if (cropPreview != null) return@LaunchedEffect
            cropFailed=false;cropFailure=null
            try {
                // Await the existing FHD request instead of starting a second download.
                val bitmap=highResolutionBitmaps[file.handle]
                if(bitmap==null) {
                    if(!cameraState.isConnectedToCamera) {
                        cropFailed=true
                        cropFailure=com.ztransfer.crop.CropPreparationException(
                            com.ztransfer.crop.CropPreparationException.Reason.CONNECTION)
                    } else if(fhdUnavailable[file.handle]==true) {
                        cropFailed=true
                        cropFailure=com.ztransfer.crop.CropPreparationException(
                            com.ztransfer.crop.CropPreparationException.Reason.PREVIEW_READ)
                    }
                } else {
                    val cropRotation = autoCropRotation ?: rotationDegrees
                    val prepared=cameraViewModel.prepareCrop(file,bitmap,fhdOrientations[file.handle],cropRotation)
                    val canonicalRotation=com.ztransfer.crop.previewDegreesForExifOrientation(
                        prepared.canonicalOrientation,
                    ) ?: throw com.ztransfer.crop.CropPreparationException(
                        // Mirrored EXIF needs a reflection, not a guessed rotation.
                        com.ztransfer.crop.CropPreparationException.Reason.ORIENTATION,
                    )
                    val delta=((canonicalRotation-cropRotation+540f)%360f+360f)%360f-180f
                    val correctedRotation=cropRotation+delta
                    if (delta!=0f) {
                        // Keep the corrected direction on exit, including cancellation during rotation.
                        // Rotation resets zoom/pan, so this becomes the return viewport as well.
                        cropInitialScale=1f
                        cropInitialOffset=Offset.Zero
                        if (autoCropRotation != null) autoCropRotation = correctedRotation
                        else rotationDegrees = correctedRotation
                        // Reuse the current FHD texture and its existing rotation animation.
                        delay(240)
                    }
                    val correctedPlacement=kotlinx.coroutines.withTimeout(1500) {
                        androidx.compose.runtime.snapshotFlow { previewPlacement }.first {
                            it!=null && it.rotation==correctedRotation && it.layoutProgress == 1f
                        }!!
                    }
                    cropPlacement = correctedPlacement.copy(image = correctedPlacement.baseImage)
                    val swaps=prepared.canonicalOrientation>=5
                    cropPreview=prepared.copy(
                        source=com.ztransfer.crop.JpegCropSource(
                            if(swaps) prepared.content.height else prepared.content.width,
                            if(swaps) prepared.content.width else prepared.content.height,1,1,1),
                        displayOrientation=prepared.canonicalOrientation)

                }
            } catch(cancelled:CancellationException) { throw cancelled }
            catch(failure:com.ztransfer.crop.CropPreparationException) {cropFailure=failure;cropFailed=true}
            catch(_:Exception) {cropFailed=true}
            catch(_:OutOfMemoryError) {cropFailed=true}
        }
    }

    LaunchedEffect(currentItem?.key) {
        // 翻页时绝不把上一张尚未结束的拖动/影子带到新页。
        queueMotionJob?.cancel()
        queueOffsetY = 0f
        queueFlightProgress = 0f
        queueFlightBitmap = null
        queueFlightCrop = null
        queueFlightBurstFiles = null
        queueFlightTarget = null
        queueGestureActive = false
        queueAnimating = false
    }

    DisposableEffect(cameraViewModel, review != null) {
        // The monitor already owns the lease from before its first catalog request.
        val activity = if (review == null) cameraViewModel.acquirePreviewActivity() else null
        onDispose { activity?.close() }
    }

    LaunchedEffect(sourceItems, review?.followRevision, review?.followLatest, review?.followPhotoOrientation) {
        if (review == null) return@LaunchedEffect
        val follow = review.followRevision != appliedFollowRevision
        try {
            if (follow && review.followLatest) {
                val target = (sourceItems.firstOrNull() as? PhotoPreviewItem.Photo)?.file
                    ?: return@LaunchedEffect
                pendingFollowHandle = target.handle
                // Retry this capture even if the catalog does not change again. A newer
                // capture or turning NEW off cancels this effect.
                while (highResolutionBitmaps[target.handle] == null &&
                    cameraViewModel.cachedThumbnail(target.handle) == null
                ) {
                    cameraViewModel.withInteractivePreviewPriority {
                        loadHighResolutionPage(0, awaitExisting = true,
                            allowCameraRequest = cameraState.isConnectedToCamera, targetFile = target)
                        if (highResolutionBitmaps[target.handle] == null &&
                            cameraState.isConnectedToCamera
                        ) {
                            cameraViewModel.loadThumbnail(target)
                        }
                    }
                    if (highResolutionBitmaps[target.handle] == null &&
                        cameraViewModel.cachedThumbnail(target.handle) == null
                    ) delay(1500)
                }
                if (review.followPhotoOrientation && !com.ztransfer.crop.reviewOrientationSettled(
                        fhdOrientations[target.handle], exifFinished[target.handle] == true,
                    )
                ) {
                    cameraViewModel.withInteractivePreviewPriority { loadExifFile(target) }
                }
                followIncoming = false
                followingLatest = true
                reviewTap.cancel()
                pagerState.stopScroll(androidx.compose.foundation.MutatePriority.PreventUserInput)
                followVisibility.animateTo(0f, tween(100, easing = FastOutSlowInEasing))
            }
            previewItems = sourceItems
            if (followingLatest) {
                // A short fade/slide has constant duration even when browsing hundreds of photos.
                pagerState.scrollToPage(0)
                appliedFollowRevision = review.followRevision
                followIncoming = true
                followVisibility.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
            }
            appliedFollowRevision = review.followRevision
        } finally {
            pendingFollowHandle = null
            followingLatest = false
            if (followVisibility.value != 1f) {
                withContext(NonCancellable) { followVisibility.snapTo(1f) }
            }
        }
    }

    LaunchedEffect(previewItems, pagerState.currentPage, currentHandle) {
        val cp = pagerState.currentPage
        val keep = (cp - 2).coerceAtLeast(0)..(cp + 2).coerceAtMost(previewItems.lastIndex)
        val keepH = keep.mapNotNull { page ->
            (previewItems.getOrNull(page) as? PhotoPreviewItem.Photo)?.file?.handle
        }.toSet() + listOfNotNull(pendingFollowHandle)
        highResolutionBitmaps.keys
            .filter { it !in keepH }
            .forEach { highResolutionBitmaps.remove(it) }
        fhdHistograms.keys.filter { it !in keepH }.forEach { fhdHistograms.remove(it) }
        fhdOrientations.keys.filter { it !in keepH }.forEach { fhdOrientations.remove(it) }
        displayedBitmaps.keys.filter { it !in keepH }.forEach { displayedBitmaps.remove(it) }
        fhdUnavailable.keys.filter { it !in keepH }.forEach { fhdUnavailable.remove(it) }
        exifData.keys.filter { it !in keepH }.forEach { exifData.remove(it) }
        exifFinished.keys.filter { it !in keepH }.forEach { exifFinished.remove(it) }
    }

    LaunchedEffect(
        previewItems,
        pagerState.currentPage,
        currentHandle,
        cameraState.isConnectedToCamera,
        deferredLoadsEnabled,
        fhdRetry,
    ) {
        if (!deferredLoadsEnabled) return@LaunchedEffect
        val cp = pagerState.currentPage
        if (cameraState.isConnectedToCamera) {
            cameraViewModel.withInteractivePreviewPriority {
                if (loadHighResolutionPage(cp, awaitExisting = true, allowCameraRequest = true)) {
                    haptics.tick()
                }
                loadExifPage(cp)
            }
        }
        if (review != null && cp >= previewItems.size - 3) latestReview?.loadMore?.invoke()
        if (!cameraState.isConnectedToCamera) return@LaunchedEffect

        val neighbors = listOf(cp - 1, cp + 1).filter { it in previewItems.indices }
        // Listen after loading the current page. Changes in transfer activity or orientation
        // settings can start another prefetch pass without cancelling an in-flight camera read.
        androidx.compose.runtime.snapshotFlow {
            val followOrientation = latestReview?.followPhotoOrientation ?: albumAutoOrientation
            if (currentTransfersBusy) null else followOrientation
        }.collect { followOrientation ->
            if (followOrientation == null) return@collect
            for (page in neighbors) {
                if (currentTransfersBusy) break
                val file = (previewItems.getOrNull(page) as? PhotoPreviewItem.Photo)?.file ?: continue
                loadHighResolutionPage(page, allowCameraRequest = true, targetFile = file)
                val stillFollowingOrientation = latestReview?.followPhotoOrientation ?: albumAutoOrientation
                if (!followOrientation || !stillFollowingOrientation || currentTransfersBusy ||
                    file.extension in VIDEO_EXTENSIONS
                ) continue

                val handle = file.handle
                // The preview JPEG's explicit tag is enough. Only read the source header
                // when that tag is missing or ambiguous, as on some already-oriented previews.
                if (!com.ztransfer.crop.reviewOrientationSettled(
                        fhdOrientations[handle], exifFinished[handle] == true,
                    )
                ) loadExifFile(file)
            }
        }
    }

}


@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhotoPreviewRuntime.Pager(
    swipeEdges: HorizontalPagerEdges,
    portraitImageBottom: Dp,
    previewImageTop: Dp?,
    previewTopInset: Dp,
    imageClearance: PreviewImageClearance,
    landscapeCropInsets: WindowInsets?,
    fullCanvasLandscape: Boolean,
    queueSwipeTriggerPx: Float,
) {
    val review = review
    fun previewInfoBottom(file: NikonCamera.FileInfo): Dp = when {
        file.extension in VIDEO_EXTENSIONS -> previewTopInset + 70.dp
        // The FHD viewport keeps its clearance when the delete button moves within the header area.
        showsDeleteControl(file) -> previewTopInset + PreviewInfoTitleHeight + PreviewActionButtonSize +
            AppContentGutter + PREVIEW_INFO_HEADER_TOP * 2
        else -> previewTopInset + PREVIEW_INFO_HEADER_TOP + PreviewInfoTitleHeight + AppContentGutter
    }
    // 图片翻页器：整体从被长按格子的位置缩放展开。相邻页预载一页，快速翻页不用等图。
    HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = 1,
        key = { page -> previewItems.getOrNull(page)?.key ?: "missing_preview_page_$page" },
        contentPadding = swipeEdges.contentPadding(),
        flingBehavior = rememberPhotoPreviewFlingBehavior(pagerState),
        userScrollEnabled = previewItems.size > 1 && previewGesturesEnabled && !currentZoomed &&
            !queueGestureActive && !queueAnimating && !burstTransitionBusy,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val ob = overlayBounds
                val ar = if (closing) collapseAnchorRect else openingAnchorRect
                val queueLift =
                    (-queueOffsetY / queueSwipeTriggerPx).coerceIn(0f, 1.24f)
                val queueScale = 1f - min(queueLift, 1f) * 0.055f
                val queueAlpha = 1f - min(queueLift, 1f) * 0.07f
                var baseScale = 1f
                var baseAlpha = progress.value
                var baseTranslation = Offset.Zero
                transformOrigin = TransformOrigin.Center
                rotationZ = 0f
                // 打开阶段只认最初格子；关闭阶段已经重新定位并测得当前照片的新坐标，
                // 因此翻页后也能缩回正在看的那张，而不是退回旧格位或只做无方向淡出。
                val shrinkToAnchor = if (closing) ar != null
                    else pagerState.currentPage == initialIndex
                if (shrinkToAnchor && ob != null && ar != null && ob.width > 0f && ob.height > 0f) {
                    val placement = if (closing) closingPlacement else openingPlacement
                    if (placement != null) {
                        val frame = previewAnchorFrame(ar.translate(-ob.topLeft), placement.image,
                            progress.value, placement.rotation,
                            ((if (closing) collapseAnchorClip else openingAnchorClip) ?: ar).translate(-ob.topLeft))
                        transformOrigin = TransformOrigin(0f, 0f)
                        baseScale = frame.scale
                        baseTranslation = frame.translation
                        rotationZ = frame.rotation
                    } else {
                        // Collections/videos retain their existing whole-page transition.
                        transformOrigin = TransformOrigin(
                            (ar.center.x - ob.left) / ob.width,
                            (ar.center.y - ob.top) / ob.height
                        )
                        val startScale = (ar.width / ob.width).coerceIn(0.05f, 1f)
                        baseScale = startScale + (1f - startScale) * progress.value
                    }
                    // 打开首帧就绘制已缓存的源缩略图，避免 overlay 已挂载但动画尚未
                    // 前进时整块图片透明、短暂透出照片列表。关闭时仍随缩回过程淡出，
                    // 与底层原格子自然交接。
                    baseAlpha = if (closing) {
                        (progress.value * 1.6f).coerceAtMost(1f)
                    } else {
                        if (openingReady) 1f else 0f
                    }
                }
                if (queueLift > 0f || burstPagerScale.value != 1f) {
                    transformOrigin = TransformOrigin.Center
                }
                scaleX = baseScale * queueScale * burstPagerScale.value
                scaleY = baseScale * queueScale * burstPagerScale.value
                // Navigate toward the newest photo on the left: old exits right, new enters left.
                translationX = baseTranslation.x + size.width * burstPagerSlide.value +
                    36.dp.toPx() * (1f - followVisibility.value) * (if (followIncoming) -1f else 1f)
                translationY = baseTranslation.y + queueOffsetY
                alpha = baseAlpha * queueAlpha * burstPagerAlpha.value * followVisibility.value
            }
            .drawWithContent {
                val ob = overlayBounds
                val ar = if (closing) collapseAnchorRect else openingAnchorRect
                val placement = if (closing) closingPlacement else openingPlacement
                val p = progress.value
                if (p < 1f && ob != null && ar != null && placement != null &&
                    (closing || pagerState.currentPage == initialIndex)) {
                    val frame = previewAnchorFrame(ar.translate(-ob.topLeft), placement.image, p, placement.rotation,
                        ((if (closing) collapseAnchorClip else openingAnchorClip) ?: ar).translate(-ob.topLeft))
                    val radius = 8.dp.toPx() * (1f - p) / frame.scale
                    anchorClipPath.reset()
                    anchorClipPath.addRoundRect(RoundRect(frame.clip, CornerRadius(radius)))
                    if (frame.clipRotation != 0f) {
                        anchorClipMatrix.reset()
                        anchorClipMatrix.translate(placement.image.center.x, placement.image.center.y)
                        anchorClipMatrix.rotateZ(frame.clipRotation)
                        anchorClipMatrix.translate(-placement.image.center.x, -placement.image.center.y)
                        anchorClipPath.transform(anchorClipMatrix)
                    }
                    clipPath(anchorClipPath) { this@drawWithContent.drawContent() }
                } else drawContent()
            }
            .then(swipeEdges.viewportExpansion()),
    ) { page ->
        val pageVisibility = if (swipeEdges.expanded) Modifier.graphicsLayer {
            alpha = if (page == pagerState.settledPage || pagerState.isScrollInProgress) 1f else 0f
        } else Modifier
        val pageIsInteractive = !swipeEdges.expanded || page == pagerState.currentPage
        when (val item = previewItems.getOrNull(page)) {
            null -> Unit
            is PhotoPreviewItem.Photo -> {
                val file = item.file
                val shred = shreddingPhoto?.takeIf { it.file == file }
                val pageModifier = if (shred != null) {
                    remember(shred) {
                        val source = shred.source
                        if (source != null) Modifier.shredDeletedPreview(source) { shredProgress.value }
                        else Modifier.graphicsLayer { alpha = 1f - shredProgress.value }
                    }
                } else Modifier
                PreviewPage(
                    file = file,
                    cameraViewModel = cameraViewModel,
                    fhdBitmap = highResolutionBitmaps[file.handle],
                    initialThumbnail = openingThumbnail.takeIf { file.handle == openingFile?.handle },
                    imageTop = previewImageTop,
                    infoBottom = previewInfoBottom(file),
                    imageClearance = if (file.extension in VIDEO_EXTENSIONS) {
                        imageClearance.copy(restingTop = null, left = 0.dp, bottom = 0.dp, insetLandscapeVideo = fullCanvasLandscape)
                    } else imageClearance,
                    modifier = pageVisibility.then(pageModifier).padding(bottom = portraitImageBottom),
                    tapWhenZoomed = review != null,
                    cropProgress = cropLayoutProgress.value,
                    landscapeCropInsets = landscapeCropInsets,
                    isLoadingFhd = highResolutionLoading.containsKey(file.handle),
                    showLoadingSpinner = review == null,
                    allowRemoteThumbnailFallback = allowPreviewRemoteThumbnailFallback(
                        isCurrent = page == pagerState.currentPage,
                        fhdUnavailable = fhdUnavailable[file.handle] == true,
                        exifFinished = exifFinished[file.handle] == true,
                    ),
                    loadEnabled = deferredLoadsEnabled,
                    rotationDegrees = photoRotationDegrees(file),
                    // Album pages can already be visible when metadata arrives.
                    // Their angle changes use the same animation as manual rotation.
                    animateRotation = review == null || !followsPhotoOrientation(file),
                    // Review waits for the final angle. Album opening needs its cached
                    // thumbnail immediately to measure the transition from the grid.
                    holdForOrientation = review != null && followsPhotoOrientation(file) &&
                        file.extension !in VIDEO_EXTENSIONS &&
                        !reviewOrientationReady(file),
                    snapPreviewUpgrade = review != null && followsPhotoOrientation(file),
                    separateThumbnailTransform = review == null,
                    followThumbnailOrientation = review == null && followsPhotoOrientation(file) &&
                        autoCropRotation == null,
                    thumbnailOrientationHint = exifData[file.handle]?.orientation ?: fhdOrientations[file.handle],
                    isCurrent = page == pagerState.currentPage,
                    interactive = previewGesturesEnabled && pageIsInteractive,
                    viewportState = if(page==pagerState.currentPage) previewViewport else null,
                    onPlacementChanged = {
                        if (page == pagerState.currentPage) {
                            previewPlacement = it
                            if (needsOpeningPlacement && file.handle == openingFile?.handle &&
                                openingPlacement == null) openingPlacement = it
                        }
                    },
                    onDisplayedPlacementAvailable = { readPlacement ->
                        if (page == pagerState.currentPage) readDisplayedPlacement = readPlacement
                    },
                    onDisplayedTextureChanged = { bitmap, angle ->
                        if (bitmap == null) displayedBitmaps.remove(file.handle)
                        else displayedBitmaps[file.handle] = bitmap
                        displayedAngle = angle
                    },
                    onZoomedChange = { reportedZoomed = it },
                    onTap = {
                        if (review == null || (reviewTap.allowed && !pagerState.isScrollInProgress &&
                                abs(pagerState.currentPageOffsetFraction) < .01f)) startClose()
                    }
                )
            }
            is PhotoPreviewItem.BurstCollection -> {
                BurstCollectionPreviewPage(
                    collection = item,
                    cameraViewModel = cameraViewModel,
                    loadEnabled = deferredLoadsEnabled,
                    isCurrent = page == pagerState.currentPage,
                    landscape = fullCanvasLandscape,
                    onZoomedChange = { reportedZoomed = it },
                    modifier = pageVisibility,
                    stackMotionProgress = {
                        if (animatedBurstId == item.id) burstStackMotion.value else 0f
                    },
                    onTap = { if (pageIsInteractive) startClose() },
                )
            }
        }
    }
}

@Composable
private fun PhotoPreviewRuntime.Chrome(
    statusBarInsets: WindowInsets,
    portraitImageBottom: Dp,
    headerLayout: PreviewHeaderLayout,
    cropUiAlpha: Float,
    fullCanvasLandscape: Boolean,
    metadataLayout: PreviewMetadataLayout,
    displayLayout: PreviewDisplayLayout,
    deletePullThresholdPx: Float,
    photoEffectsViewModel: TransferViewModel?,
    burstHandles: Set<Int>,
    queueTaskFor: (NikonCamera.FileInfo) -> TransferTask?,
    isTransferred: (NikonCamera.FileInfo) -> Boolean,
    activeProgressFlow: StateFlow<ActiveTransferProgress?>,
    histogramMode: HistogramMode,
) {
    Box(Modifier.fillMaxSize()) {
    val review = review
    val currentItem = currentItem
    val currentFile = currentFile
    val currentHandle = currentHandle
    val availableDeleteTargets = remember(currentFile, deleteTargets) {
        currentFile?.takeUnless { it.extension in VIDEO_EXTENSIONS }?.let { deleteTargets?.invoke(it) }.orEmpty()
    }
    val displayedDeleteTargets = armedDeleteTargets ?: availableDeleteTargets
    val histogramVisible = histogramMode != HistogramMode.OFF
    val histogramSource = currentHandle?.let { displayedBitmaps[it] }
    val fhdHistogram = currentHandle?.let { fhdHistograms[it] }
    val previewHistogram by produceState<LuminanceHistogram?>(
        initialValue = null,
        histogramVisible,
        currentHandle,
        histogramSource,
        fhdHistogram,
    ) {
        value = null
        val file = currentFile
        if (histogramVisible && histogramSource != null && file != null && file.extension !in VIDEO_EXTENSIONS) {
            value = fhdHistogram ?: withContext(Dispatchers.Default) {
                calculateLuminanceHistogram(histogramSource.asAndroidBitmap(), includeRgb = true)
            }
        }
    }
    // 入队影子与主图使用同一份已解码纹理。它在 alpha=0 时预挂载两帧，随后按
    // 列表 QueueFlightGhost 的同款二次贝塞尔弧线加速吸入真实胶囊；主图同时回位，
    // 因此没有消失后闪回的断帧，也不会出现直线飞行的机械感。
    queueFlightBitmap?.takeIf {queueFlightCrop==null}?.let { bitmap ->
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .padding(bottom = portraitImageBottom)
                .fillMaxSize()
                .graphicsLayer {
                    val p = queueFlightProgress.coerceIn(0f, 1f)
                    val viewportWidth = size.width
                    val viewportHeight = size.height
                    val rawAspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
                    val viewportAspect = viewportWidth / viewportHeight.coerceAtLeast(1f)
                    val baseWidth = if (rawAspect > viewportAspect) {
                        viewportWidth
                    } else {
                        viewportHeight * rawAspect
                    }
                    val baseHeight = if (rawAspect > viewportAspect) {
                        viewportWidth / rawAspect
                    } else {
                        viewportHeight
                    }
                    val angle = Math.toRadians(queueFlightRotation.toDouble())
                    val rotatedWidth =
                        baseWidth * abs(cos(angle)).toFloat() +
                            baseHeight * abs(sin(angle)).toFloat()
                    val rotatedHeight =
                        baseWidth * abs(sin(angle)).toFloat() +
                            baseHeight * abs(cos(angle)).toFloat()
                    val rotationFit = if (rotatedWidth > 0f && rotatedHeight > 0f) {
                        min(viewportWidth / rotatedWidth, viewportHeight / rotatedHeight)
                    } else {
                        1f
                    }
                    val breathingRoom = if (rawAspect > 1f) {
                        1f - 0.08f * abs(sin(angle)).toFloat()
                    } else {
                        1f
                    }
                    val rootBounds = overlayBounds
                    val targetBounds = queueFlightTarget
                    val sx = queueFlightSourcePlacement?.image?.center?.x ?: (viewportWidth / 2f)
                    val sy = queueFlightSourcePlacement?.image?.center?.y ?: (viewportHeight / 2f)
                    // 与列表残影完全相同的胶囊落点：承载区右缘向内 28dp、垂直居中。
                    val ex = if (rootBounds != null && targetBounds != null) {
                        targetBounds.right - rootBounds.left - 28.dp.toPx()
                    } else sx
                    val ey = if (rootBounds != null && targetBounds != null) {
                        targetBounds.center.y - rootBounds.top
                    } else sy
                    val flightCenter = queueFlightBezierPoint(
                        progress = p,
                        start = Offset(sx, sy),
                        end = Offset(ex, ey),
                        liftBasePx = 36.dp.toPx(),
                        maxLiftPx = 90.dp.toPx(),
                        minApexYPx = 12.dp.toPx(),
                        maxBowPx = 52.dp.toPx(),
                        bowFadeDistancePx = 160.dp.toPx(),
                    )

                    val appear = (p / 0.12f).coerceAtMost(1f)
                    // 起飞时仍能认出当前照片，抵达时收拢到胶囊内部的小卡片尺度。
                    val startScale = (queueFlightSourcePlacement?.image?.width?.div(rotatedWidth.coerceAtLeast(1f))
                        ?: (rotationFit * breathingRoom)) * 0.82f
                    val endScale = 18.dp.toPx() /
                        max(rotatedWidth, rotatedHeight).coerceAtLeast(1f)
                    val flightScale = startScale + (endScale - startScale) * p
                    val arc = sin(Math.PI * p).toFloat()

                    transformOrigin = TransformOrigin.Center
                    scaleX = flightScale
                    scaleY = flightScale
                    translationX = flightCenter.x - sx
                    translationY = flightCenter.y - viewportHeight / 2f
                    rotationZ = queueFlightRotation + 2.2f * arc
                    // 和列表一致，只在最后 6% 贴着胶囊消失；接收回弹紧随其后。
                    alpha = appear *
                        (if (p > 0.94f) (1f - p) / 0.06f else 1f) *
                        0.82f * progress.value
                },
        )
    }
    queueFlightBurstFiles?.let { files ->
        PreviewBurstQueueFlightGhost(
            files = files,
            cameraViewModel = cameraViewModel,
            flightProgress = { queueFlightProgress },
            targetBounds = queueFlightTarget,
            overlayBounds = overlayBounds,
            overlayAlpha = { progress.value },
            landscape = fullCanvasLandscape,
        )
    }

    MetadataFooter(metadataLayout, displayLayout, previewHistogram.takeIf { histogramVisible }, histogramMode, cropUiAlpha)

    PreviewFileInformation(
        photo = currentItem as? PhotoPreviewItem.Photo,
        titleHeight = headerLayout.titleHeight,
        deleteTargets = displayedDeleteTargets,
        deletePullProgress = { previewDeletePullProgress(deletePullDistancePx.floatValue, deletePullThresholdPx) },
        burstHandles = burstHandles,
        queueTaskFor = queueTaskFor,
        isTransferred = isTransferred,
        activeProgressFlow = activeProgressFlow,
        contentAlpha = { (1f - abs(pagerState.currentPageOffsetFraction) * 2f).coerceIn(0f, 1f) },
        modifier = Modifier.align(AbsoluteAlignment.TopLeft)
            .windowInsetsPadding(displayLayout.headerInsets)
            .absolutePadding(
                left = displayLayout.infoGutter,
                top = headerLayout.top,
                right = rememberPreviewHeaderEndPadding(review != null, photoEffectsViewModel),
            )
            .graphicsLayer {
                translationX = (overlayBounds?.width ?: 0f) * burstPagerSlide.value
                alpha = progress.value * burstPagerAlpha.value * (1f - cropUiAlpha) * finalShredFade()
            },
    )

    // 顶部极细进度条：当前页正在取 FHD 高清版时显示（"正在加载高清"的低调提示，
    // 取代旧的突兀底部小转圈）。随展开动画淡入，取到即消失。
    val curLoadingFhd = currentFile?.let {
        highResolutionLoading.containsKey(it.handle)
    } == true
    if (curLoadingFhd) {
        LinearProgressIndicator(
            color = AccentBlue.copy(alpha = 0.9f),
            trackColor = Color.Transparent,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(statusBarInsets)
                .height(2.dp)
                .graphicsLayer {
                    translationX = (overlayBounds?.width ?: 0f) * burstPagerSlide.value
                    alpha = progress.value * burstPagerAlpha.value * (1f-cropUiAlpha)
                }
        )
    }

    val isCurrentShredding = currentFile != null && shreddingPhoto?.file == currentFile
    val deletePhoto = onDeletePhoto
    if (currentFile != null &&
        showsDeleteControl(currentFile) && deletePhoto != null
    ) {
        val file = currentFile
        val windowInfo = LocalWindowInfo.current
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        val latestBlockReason by rememberUpdatedState(deletePhotoBlockReason)
        val blockReason = deletePhotoBlockReason?.invoke(displayedDeleteTargets)
        fun isCurrentTarget(): Boolean =
            !closing && cropFile == null && !cropRestoring && !burstTransitionBusy &&
                effectsRequest == null && cropLayoutProgress.value == 0f &&
                !queueAnimating && !queueGestureActive && pagingSettled && progress.value >= 1f &&
                displayedBitmaps.containsKey(file.handle) &&
                (previewItems.getOrNull(pagerState.currentPage) as? PhotoPreviewItem.Photo)?.file == file
        fun selectionIssue(): String? = when {
            !isCurrentTarget() -> "preview-selection-changed"
            !windowInfo.isWindowFocused -> "preview-window-unfocused"
            !lifecycle.currentStateFlow.value.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ->
                "preview-not-resumed"
            else -> null
        }
        val deleteVisualState = when {
            isCurrentShredding -> PreviewDeleteVisualState.SUCCEEDED
            deletingPhoto && shreddingPhoto == null -> PreviewDeleteVisualState.DELETING
            deleteFailedHandle == file.handle -> PreviewDeleteVisualState.FAILED
            else -> PreviewDeleteVisualState.IDLE
        }
        val eligible = !deletingPhoto && shreddingPhoto == null &&
            displayedDeleteTargets.isNotEmpty() && blockReason == null && isCurrentTarget()
        key(file.handle) {
            PreviewDeleteControl(
                file = file,
                pullDistancePx = deletePullDistancePx,
                thresholdPx = deletePullThresholdPx,
                isExpanded = { deleteControlExpanded },
                eligible = eligible,
                visualState = deleteVisualState,
                blockedReason = blockReason?.message.takeIf { deleteVisualState == PreviewDeleteVisualState.IDLE },
                onBlockedTap = { reason ->
                    if (pagingSettled && !closing) {
                        onDeleteBlocked?.invoke(file, reason)
                        blockReason?.let {
                            haptics.failure()
                            showDeleteHint(it.message)
                        }
                    }
                },
                blockedDetail = blockReason?.detail ?: if (!eligible) {
                    if (!displayedBitmaps.containsKey(file.handle)) "preview-image-not-ready" else "preview-transition-active"
                } else null,
                onToggleFeedback = haptics::tick,
                onPullThreshold = haptics::deleteThreshold,
                onPullDisarm = haptics::tick,
                onExpandedChange = { expanded ->
                    deleteControlExpanded = expanded
                    if (!deletingPhoto) armedDeleteTargets = availableDeleteTargets.takeIf { expanded }
                    if (expanded && !deleteWarningShown) {
                        deleteWarningShown = true
                        orientationPreferences.edit()
                            .putBoolean(KEY_PREVIEW_DELETE_WARNING_VIEWED, true)
                            .apply()
                        showDeleteHint(
                            R.string.preview_delete_first_warning,
                            durationMs = 5_200L,
                            centered = true,
                        )
                    }
                },
                canConfirm = {
                    val targets = armedDeleteTargets ?: availableDeleteTargets
                    !deletingPhoto && targets.isNotEmpty() && isCurrentTarget() && latestBlockReason?.invoke(targets) == null
                },
                onConfirmed = { confirmed ->
                    val targets = armedDeleteTargets.orEmpty()
                    if (confirmed == file && targets.isNotEmpty()) {
                        deletingPhoto = true
                        deletePhoto(targets, ::selectionIssue) { results ->
                            showDeleteResults(confirmed, targets, results)
                        }
                    } else {
                        deleteControlExpanded = false
                        onDeleteBlocked?.invoke(file, "confirmation-no-longer-current")
                    }
                },
                onPullStarted = {
                    if (armedDeleteTargets == null) armedDeleteTargets = availableDeleteTargets
                },
                // 信息区高度固定，删除按钮从打开预览起就停在其下方，不随 EXIF 加载移动。
                modifier = Modifier.align(AbsoluteAlignment.TopLeft)
                    .windowInsetsPadding(displayLayout.headerInsets)
                    .absolutePadding(
                        left = displayLayout.infoGutter,
                        top = headerLayout.deleteTop,
                    )
                    .graphicsLayer {
                        val swipe = (1f - abs(pagerState.currentPageOffsetFraction) * 2f).coerceIn(0f, 1f)
                        alpha = progress.value * swipe * burstPagerAlpha.value * (1f - cropUiAlpha) * finalShredFade()
                        translationX = (overlayBounds?.width ?: 0f) * burstPagerSlide.value
                    },
            )
        }
    }
    PreviewHint(
        visible = deleteHintVisible && !closing,
        message = deleteHintText,
        maxLines = 3,
        modifier = if (deleteHintCentered) {
            Modifier.align(Alignment.Center).padding(horizontal = 24.dp)
        } else {
            Modifier.align(Alignment.BottomCenter).navigationControlsPadding()
                .padding(horizontal = 16.dp).padding(bottom = 88.dp)
        },
    )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhotoPreviewRuntime.Tools(
    fullCanvasLandscape: Boolean,
    landscapeCropInsets: WindowInsets?,
    photoEffectsViewModel: TransferViewModel?,
    photoEffectsEnabled: Boolean,
    histogramMode: HistogramMode,
    onHistogramModeChanged: (HistogramMode) -> Unit,
    onRotationChanged: (Int) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
    val review = review
    val currentItem = currentItem
    val currentFile = currentFile
    val currentHandle = currentHandle
    val editing = cropFile != null
    val metrics = LocalAdaptiveLayoutMetrics.current
    val albumLandscape = review == null && metrics.isLandscape
    // Match the queue pill's horizontal edge and keep the gesture area clear at the bottom.
    val bottomToolbarInsets = if (fullCanvasLandscape) {
        landscapeControlInsets().union(
            WindowInsets.navigationBarsIgnoringVisibility
                .union(windowControlDisplayInsets()).only(WindowInsetsSides.Bottom),
        )
    } else {
        WindowInsets.navigationControls
    }
    val actionEndPadding = if (fullCanvasLandscape) metrics.contentSideGutter else 20.dp
    val bottomToolbarPadding = if (fullCanvasLandscape) 0.dp else PortraitPreviewControlsBottom
    val bottomToolbarPosition = Modifier.align(Alignment.BottomEnd)
        .windowInsetsPadding(bottomToolbarInsets)
        .padding(end = actionEndPadding)
    // Membership only changes with the pager model/current page. Do not scan a large
    // preview snapshot again for zoom, animation, EXIF or queue-state recompositions.
    val photoActions = remember(previewItems, pagerState.currentPage) {
        (currentItem as? PhotoPreviewItem.Photo)?.let { photo ->
            PreviewPhotoActions(photo, previewBurstCollectionPage(previewItems, pagerState.currentPage) != null)
        }
    }
    val rotationEnabled = !burstTransitionBusy
    val setAutoOrientation: (Boolean) -> Unit =
        review?.onFollowPhotoOrientationChanged ?: ::updateAlbumAutoOrientation
    val rotatePhoto: () -> Unit = {
        val activeFile = resolvePreviewRotationFile(previewItems, pagerState.targetPage, currentFile)
        if (previewToolsEnabled && rotationEnabled && activeFile != null &&
            activeFile.extension !in VIDEO_EXTENSIONS
        ) {
            val step = computeManualPreviewRotation(
                displayedDegrees = photoRotationDegrees(activeFile),
                autoOrientationEnabled = autoOrientationEnabled,
            )
            if (step.disableAutoOrientation) setAutoOrientation(false)
            rotationDegrees = step.nextDegrees
            onRotationChanged(step.quarterTurns)
        }
    }
    val previewToolsAnimating by remember {
        derivedStateOf {
            progress.value < 0.999f ||
                burstPagerAlpha.value < 0.999f ||
                abs(burstPagerSlide.value) > 0.0001f ||
                shreddingPhoto?.closesPreview == true
        }
    }
    val toolsMotion = if (previewToolsAnimating) {
        Modifier.graphicsLayer {
            translationX = (overlayBounds?.width ?: 0f) * burstPagerSlide.value
            alpha = progress.value * burstPagerAlpha.value * finalShredFade()
        }
    } else Modifier
    val enqueuePhoto: () -> Unit = {
        if (photoActions != null && previewToolsEnabled && pagingSettled && !deletingPhoto) {
            currentFile?.let { enqueueFromPreview(it) }
        }
    }
    val queueButton: (@Composable (Dp) -> Unit)? = if (review == null) {
        { buttonSize ->
            PreviewQueueActionButton(
                enabled = previewToolsEnabled && !burstTransitionBusy,
                confirm = false,
                buttonSize = buttonSize,
                onClick = enqueuePhoto,
            )
        }
    } else null
    // Crop mode replaces the regular toolbar using the same visibility transition as paging.
    PreviewPhotoTools(
        photoActions = photoActions.takeUnless { editing },
        currentHandle = currentHandle,
        threeRows = albumLandscape,
        queueButton = queueButton,
        burstTransitionInProgress = burstTransitionBusy,
        inputsEnabled = previewToolsEnabled && !closing && (pagingSettled || deletingPhoto),
        inputLocked = deletingPhoto,
        editEnabled = !burstTransitionBusy && !queueAnimating && !queueGestureActive,
        collapseEnabled = !queueAnimating && !queueGestureActive && queueMotionJob?.isActive != true,
        rotationEnabled = rotationEnabled && (review != null || previewToolsEnabled),
        effectsAvailable = photoEffectsViewModel != null,
        effectsEnabled = photoEffectsEnabled,
        reviewOptions = review,
        autoOrientationEnabled = autoOrientationEnabled,
        onAutoOrientationChanged = { enabled ->
            if (previewToolsEnabled) setAutoOrientation(enabled)
        },
        histogramMode = histogramMode,
        modifier = bottomToolbarPosition.padding(bottom = bottomToolbarPadding).then(toolsMotion),
        onCollapseBurst = collapsePreviewBurstMember,
        onEffectsAnchorChanged = { effectsButtonBounds = it },
        onOpenEffects = { file ->
            haptics.tick()
            effectsRequest = PreviewEffectsRequest(
                file, Math.floorMod((-photoRotationDegrees(file) / 90f).roundToInt(), 4),
            )
        },
        onOpenCrop = { file ->
            haptics.tick()
            autoCropRotation = photoRotationDegrees(file).takeIf { albumAutoOrientation }
            cropPlacement = previewPlacement
            cropInitialScale = previewViewport.scale.floatValue
            cropInitialOffset = previewViewport.offset.value
            cropPreview = null; cropFailed = false; cropFile = file
        },
        onHistogramModeChanged = onHistogramModeChanged,
        onRotate = rotatePhoto,
    )
    PreviewBurstTools(
        collection = (currentItem as? PhotoPreviewItem.BurstCollection).takeUnless { editing },
        landscape = albumLandscape,
        burstTransitionBusy = burstTransitionBusy,
        queueEnabled = { cropFile == null && !cropRestoring && !burstTransitionBusy },
        onEnqueue = ::enqueueBurstFromPreview,
        onExpand = expandPreviewBurstCollection,
        motionModifier = Modifier.graphicsLayer {
            translationX = (overlayBounds?.width ?: 0f) * burstPagerSlide.value
            alpha = progress.value * burstPagerAlpha.value
        },
    )
    val sideCropEditing = editing && landscapeCropInsets != null
    val editorPlacement = previewPlacement?.takeIf {
        editing && it.layoutProgress == 1f && it.rotation == cropPlacement?.rotation
    }?.let { it.copy(image = it.baseImage) } ?: cropPlacement
    val confirmCrop: () -> Unit = confirm@{
        val file = cropFile ?: return@confirm
        val prepared = cropPreview ?: return@confirm
        val placement = editorPlacement?.takeIf { (it.cropViewport != null) == sideCropEditing } ?: return@confirm
        val geometry = cropGeometry?.takeIf { it.hasCrop && !cropConfirming } ?: return@confirm
        haptics.tick()
        val displayed = geometry.selection(prepared.originalOrientation)
        val frame = geometry.frame.translate(placement.cropViewport?.topLeft ?: Offset.Zero)
        val visual = CropQueueVisual(prepared.image, prepared.rawSelection(displayed), frame, placement.rotation)
        cropConfirming = true
        val accepted = startPreviewQueueFlight(visual.bitmap, visual.rotation, cropVisual = visual) {
            onCropTransfer(file, prepared.canonicalSelection(displayed))
        }
        if (accepted) closeCrop() else cropConfirming = false
    }
    PreviewToolVisibility(visible = editing, label = "previewCropEditor") {
        CropEditor(
            preview = cropPreview, failed = cropFailed, failure = cropFailure,
            active = cropFile != null,
            geometry = cropGeometry,
            confirming = cropConfirming,
            landscapeInsets = landscapeCropInsets,
            placement = editorPlacement,
            onImageChanged = { rect ->
                val initial = editorPlacement
                val prepared = cropPreview
                if (cropFile != null && initial != null && prepared != null) {
                    val content = initial.content(prepared)
                    previewViewport.scale.floatValue = rect.width / content.width
                    previewViewport.offset.value = rect.center - content.center
                }
            },
            bottomClearance = with(androidx.compose.ui.platform.LocalDensity.current) {
                WindowInsets.navigationControls.getBottom(this).toDp() + PreviewPortraitToolbarBottom
            },
            onRetry = {
                cropRetry++
                cropFile?.let { file ->
                    if(highResolutionBitmaps[file.handle]==null) previewScope.launch {
                        fhdUnavailable.remove(file.handle)
                        loadHighResolutionPage(pagerState.currentPage,awaitExisting=true,allowCameraRequest=true)
                    }
                }
            },
            onCancel = { closeCrop() },
            onConfirm = confirmCrop,
            onFeedback = { haptics.tick() },
        )
    }
    // Portrait puts crop confirmation in the queue's slot. Landscape has both actions in its crop panel.
    if (review == null && !fullCanvasLandscape) {
        val canConfirmCrop = editing && editorPlacement?.cropViewport == null &&
            cropGeometry?.hasCrop == true && !cropConfirming
        PreviewToolVisibility(
            visible = editing,
            label = "previewPortraitCropConfirm",
            modifier = bottomToolbarPosition.padding(bottom = PreviewPortraitToolbarBottom).then(toolsMotion),
        ) {
            PreviewQueueActionButton(
                enabled = canConfirmCrop,
                confirm = true,
                onClick = confirmCrop,
            )
        }
    }

    if (review == null) {
        PreviewHint(
            visible = albumOrientationHintVisible && cropFile == null && !closing,
            message = R.string.remote_review_match_orientation_on,
            modifier = Modifier.align(Alignment.BottomCenter).navigationControlsPadding()
                .padding(horizontal = 16.dp).padding(bottom = 88.dp),
        )
    }

    queueFlightCrop?.let { visual ->
        CropQueueFlightGhost(visual,queueFlightProgress,queueFlightTarget,overlayBounds)
    }
    val request = effectsRequest
    if (request != null && photoEffectsViewModel != null) {
        PreviewEffectsEditor(
            viewModel = photoEffectsViewModel,
            request = request,
            source = highResolutionBitmaps[request.file.handle] ?: displayedBitmaps[request.file.handle],
            exif = exifData[request.file.handle],
            camera = cameraState,
            anchor = effectsButtonBounds,
            onDismiss = { effectsRequest = null },
        )
    }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun PhotoPreviewRuntime.Stage(
    photoEffectsViewModel: TransferViewModel?,
    photoEffectsEnabled: Boolean,
    burstHandles: Set<Int>,
    queueTaskFor: (NikonCamera.FileInfo) -> TransferTask?,
    isTransferred: (NikonCamera.FileInfo) -> Boolean,
    activeProgressFlow: StateFlow<ActiveTransferProgress?>,
    histogramMode: HistogramMode,
    onHistogramModeChanged: (HistogramMode) -> Unit,
    onRotationChanged: (Int) -> Unit,
) {
    val review = review
    val metrics = LocalAdaptiveLayoutMetrics.current
    val fullCanvasLandscape = (review?.landscape == true) || metrics.isLandscape
    val statusBarInsets = layoutStatusBarInsets(fullCanvasLandscape)
    val portraitImageBottom = if (!fullCanvasLandscape) {
        portraitPreviewBottomPadding(
            WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding(),
        )
    } else 0.dp
    val headerLayout = previewHeaderLayout(fullCanvasLandscape, review == null, metrics)
    val previewTopInset = metrics.topBarTopPadding(0.dp)
    val previewImageTop = if (fullCanvasLandscape) null else with(LocalDensity.current) {
        val ob = overlayBounds
        val target = queueTargetBounds
        if (ob != null && target != null && target.center.y < ob.center.y)
            (target.bottom - ob.top).coerceAtLeast(0f).toDp() + 20.dp
        else previewTopInset + 62.dp
    }
    val metadataLayout = previewMetadataLayout(metrics.width)
    val displayLayout = previewDisplayLayout(fullCanvasLandscape, metrics, headerLayout, metadataLayout, hasDeleteControl)
    val photoSideInsets = displayLayout.photoSides
    val footerPadding = displayLayout.metadataInsets.exclude(photoSideInsets).asPaddingValues()
    val imageClearance = if (fullCanvasLandscape) {
        PreviewImageClearance(
            left = footerPadding.calculateLeftPadding(LayoutDirection.Ltr) + metadataLayout.width + displayLayout.infoGutter * 2,
            bottom = footerPadding.calculateBottomPadding() + metadataLayout.bottomClearance(displayLayout.metadataBottomPadding),
            centerOffset = photoSideInsets.asPaddingValues().horizontalCenterOffset() + (review?.horizontalCenterOffset ?: 0.dp),
        )
    } else {
        val toolClearance = PreviewPortraitToolbarBottom + PreviewActionButtonSize * 2 + PreviewToolGap + AppContentGutter
        val metadataClearance = metadataLayout.bottomClearance(PreviewPortraitToolbarBottom, photoGap = 2.dp)
        val clearance = footerPadding.calculateBottomPadding() + maxOf(toolClearance, metadataClearance)
        PreviewImageClearance(
            bottom = (clearance - portraitImageBottom).coerceAtLeast(0.dp),
            restingTop = headerLayout.photoTop.takeIf { hasDeleteControl },
        )
    }
    val landscapeCropInsets = if (fullCanvasLandscape && review == null) {
        windowControlDisplayInsets().union(WindowInsets.navigationControls).exclude(photoSideInsets)
    } else null
    val swipeEdges = if (previewItems.size > 1) {
        val direction = LocalLayoutDirection.current
        val density = LocalDensity.current
        HorizontalPagerEdges(
            left = photoSideInsets.getLeft(density, direction),
            right = photoSideInsets.getRight(density, direction),
        )
    } else {
        HorizontalPagerEdges()
    }
    with(LocalDensity.current) {
        deletePullThresholdPx = PREVIEW_DELETE_PULL_THRESHOLD_DP.dp.toPx()
        queueSwipeTriggerPx = PREVIEW_QUEUE_SWIPE_TRIGGER_DP.dp.toPx()
        queueThrowApexPx = 132.dp.toPx()
    }
    val cropUiAlpha by animateFloatAsState(
        if (cropFile != null) 1f else 0f,
        tween(PREVIEW_TOOL_FADE_MS),
        label = "cropTools",
    )
    BackHandler(enabled = !closing && effectsRequest == null) { startClose() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(Color.Black, alpha = (if (review != null) 1f else 0.90f) * progress.value * finalShredFade())
            }
            .windowInsetsPadding(photoSideInsets)
            .then(if (swipeEdges.expanded) Modifier else Modifier.clipToBounds())
            .onGloballyPositioned { overlayBounds = it.boundsInRoot() }
            .pointerInput(review != null) {
                if (review == null) return@pointerInput
                // Observe before the pager/image recognizers. A page replacement while dragging
                // must not turn the end of that drag into a tap on the incoming image.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    reviewTap.begin(down.position)
                    var interrupted = followingLatest
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        interrupted = interrupted || followingLatest
                        if (interrupted) {
                            reviewTap.cancel()
                            event.changes.forEach { it.consume() }
                        } else reviewTap.observe(event.changes.map { it.position }, viewConfiguration.touchSlop)
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(currentHandle, currentZoomed, queueAnimating, closing, previewGesturesEnabled, review != null) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val file = currentFile
                    val canSwipeToQueue =
                        review == null && file != null && previewGesturesEnabled && !currentZoomed && !queueAnimating && !closing &&
                            progress.value >= 0.99f && !pagerState.isScrollInProgress &&
                            abs(pagerState.currentPageOffsetFraction) < 0.01f

                    // The preview is already the top hit-test surface. Do not consume events
                    // owned by pinch/pan/pager when this recognizer cannot start a queue drag.
                    if (!canSwipeToQueue) return@awaitEachGesture
                    val queueFile = requireNotNull(file)

                    queueMotionJob?.cancel()
                    queueOffsetY = 0f
                    var totalDrag = Offset.Zero
                    var direction = PreviewQueueDragDirection.UNDECIDED
                    try {
                        do {
                            val event = awaitPointerEvent()
                            val pressedCount = event.changes.count { it.pressed }
                            val change = event.changes.firstOrNull { it.id == down.id }

                            if (pressedCount > 1 || currentZoomed) {
                                if (direction != PreviewQueueDragDirection.REJECTED) {
                                    direction = PreviewQueueDragDirection.REJECTED
                                    queueGestureActive = false
                                    if (queueOffsetY != 0f) settleQueuePhoto()
                                }
                            } else if (change != null && direction != PreviewQueueDragDirection.REJECTED) {
                                totalDrag += change.position - change.previousPosition
                                if (direction == PreviewQueueDragDirection.UNDECIDED) {
                                    direction = if (change.isConsumed) {
                                        PreviewQueueDragDirection.REJECTED
                                    } else {
                                        previewQueueDragDirection(totalDrag, touchSlop)
                                    }
                                    if (direction == PreviewQueueDragDirection.UPWARD) {
                                        queueGestureActive = true
                                    }
                                }
                                if (direction == PreviewQueueDragDirection.UPWARD) {
                                    change.consume()
                                    queueOffsetY = previewQueueVisualOffset(
                                        upwardDistance = -totalDrag.y,
                                        triggerDistance = queueSwipeTriggerPx,
                                    )
                                }
                            }
                        } while (event.changes.any { it.pressed })

                        if (direction == PreviewQueueDragDirection.UPWARD) {
                            queueGestureActive = false
                            if (-totalDrag.y >= queueSwipeTriggerPx) {
                                enqueueFromPreview(queueFile)
                            } else {
                                settleQueuePhoto()
                            }
                        }
                    } finally {
                        // Key changes, cancellation and a rejected enqueue must all release paging.
                        queueGestureActive = false
                        if (!queueAnimating && queueOffsetY != 0f && queueMotionJob?.isActive != true) settleQueuePhoto()
                    }
                }
            }

    ) {
        Pager(
            swipeEdges = swipeEdges,
            portraitImageBottom = portraitImageBottom,
            previewImageTop = previewImageTop,
            previewTopInset = previewTopInset,
            imageClearance = imageClearance,
            landscapeCropInsets = landscapeCropInsets,
            fullCanvasLandscape = fullCanvasLandscape,
            queueSwipeTriggerPx = queueSwipeTriggerPx,
        )
        Chrome(
            statusBarInsets = statusBarInsets,
            portraitImageBottom = portraitImageBottom,
            headerLayout = headerLayout,
            cropUiAlpha = cropUiAlpha,
            fullCanvasLandscape = fullCanvasLandscape,
            metadataLayout = metadataLayout,
            displayLayout = displayLayout,
            deletePullThresholdPx = deletePullThresholdPx,
            photoEffectsViewModel = photoEffectsViewModel,
            burstHandles = burstHandles,
            queueTaskFor = queueTaskFor,
            isTransferred = isTransferred,
            activeProgressFlow = activeProgressFlow,
            histogramMode = histogramMode,
        )
        Tools(
            fullCanvasLandscape = fullCanvasLandscape,
            landscapeCropInsets = landscapeCropInsets,
            photoEffectsViewModel = photoEffectsViewModel,
            photoEffectsEnabled = photoEffectsEnabled,
            histogramMode = histogramMode,
            onHistogramModeChanged = onHistogramModeChanged,
            onRotationChanged = onRotationChanged,
        )
    }
}

@Composable
private fun PreviewQueueActionButton(
    enabled: Boolean,
    confirm: Boolean,
    buttonSize: Dp = PreviewActionButtonSize,
    onClick: () -> Unit,
) {
    GlassButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(buttonSize),
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
        showOutline = false,
        enforceMinimumTouchTarget = false,
    ) {
        Icon(
            if (confirm) Icons.Default.Check else Icons.Default.Add,
            stringResource(if (confirm) R.string.crop_confirm else R.string.cd_transfer),
            tint = AppTheme.colors.accentBlue.copy(alpha = if (enabled) 1f else .35f),
            modifier = Modifier.size(buttonSize / 2f),
        )
    }
}

@Composable
private fun BoxScope.PreviewBurstTools(
    collection: PhotoPreviewItem.BurstCollection?,
    landscape: Boolean,
    burstTransitionBusy: Boolean,
    queueEnabled: () -> Boolean,
    onEnqueue: (PhotoPreviewItem.BurstCollection) -> Unit,
    onExpand: (PhotoPreviewItem.BurstCollection) -> Unit,
    motionModifier: Modifier,
) {
    var retainedCollection by remember { mutableStateOf(collection) }
    SideEffect { if (collection != null) retainedCollection = collection }
    PreviewToolVisibility(
        visible = collection != null,
        label = "previewBurstTools",
        instantExit = burstTransitionBusy,
        modifier = if (landscape) Modifier.matchParentSize().then(motionModifier)
        else Modifier.align(Alignment.BottomCenter).navigationControlsPadding().padding(bottom = 112.dp)
            .then(motionModifier),
    ) {
        val displayed = collection ?: retainedCollection.takeUnless { burstTransitionBusy }
        if (displayed != null) {
            val active = collection?.id == displayed.id
            val buttons: @Composable (Modifier) -> Unit = { modifier ->
                Row(
                    modifier = modifier,
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TransferQueueButton(
                        onClick = { if (active && queueEnabled()) onEnqueue(displayed) },
                        buttonSize = BurstPreviewButtonSize,
                    )
                    BurstCollectionExpandButton(onClick = { if (active) onExpand(displayed) })
                }
            }
            if (landscape) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val layout = measuredLandscapeBurstPreviewLayout()
                    buttons(Modifier.align(Alignment.TopCenter).offset(y = layout.toolsTop.dp))
                }
            } else {
                buttons(Modifier)
            }
        }
    }
}

@Composable
private fun PreviewEffectsEditor(
    viewModel: TransferViewModel,
    request: PreviewEffectsRequest,
    source: ImageBitmap?,
    exif: PhotoExif?,
    camera: PreviewCameraUiState,
    anchor: Rect?,
    onDismiss: () -> Unit,
) {
    PreviewEffectsDialog {
        SettingsOverlay(
            viewModel = viewModel,
            effectsOnly = true,
            effectPreviewSource = source?.asAndroidBitmap(),
            effectPreviewSourceName = request.file.fileName,
            effectPreviewInitialRotationQuarterTurns = request.rotationQuarterTurns,
            effectPreviewExif = exif,
            effectPreviewCameraManufacturer = camera.cameraManufacturer,
            effectPreviewCameraModel = camera.cameraModel,
            anchorBounds = anchor,
            onDismiss = onDismiss,
        )
    }
}

private data class PreviewImageClearance(
    val bottom: Dp = 0.dp,
    val left: Dp = 0.dp,
    val centerOffset: Dp = 0.dp,
    val restingTop: Dp? = null,
    val insetLandscapeVideo: Boolean = false,
)

internal fun PaddingValues.horizontalCenterOffset(): Dp =
    (calculateRightPadding(LayoutDirection.Ltr) - calculateLeftPadding(LayoutDirection.Ltr)) / 2

private data class PreviewHeaderLayout(val top: Dp, val titleHeight: Dp) {
    val deleteTop get() = top + titleHeight + PreviewDeleteGap
    val photoTop get() = deleteTop + PreviewDeleteControlHeight + PreviewDeleteGap
}

@Composable
private fun PhotoPreviewRuntime.previewHeaderLayout(
    landscape: Boolean,
    album: Boolean,
    metrics: AdaptiveLayoutMetrics,
): PreviewHeaderLayout {
    val fallbackTop = metrics.topBarTopPadding(PREVIEW_INFO_HEADER_TOP)
    if (landscape || !album) return PreviewHeaderLayout(fallbackTop, PreviewInfoTitleHeight)
    val density = LocalDensity.current
    val overlay = overlayBounds
    val queue = queueTargetBounds
    val top = if (overlay != null && queue != null && queue.center.y < overlay.center.y) {
        with(density) { (queue.top - overlay.top).coerceAtLeast(0f).toDp() }
    } else fallbackTop
    val titleHeight = with(density) { 18.sp.toDp().coerceAtLeast(PreviewInfoDetailLineHeight) }
    return PreviewHeaderLayout(top, titleHeight)
}

private data class PreviewDisplayLayout(
    val photoSides: WindowInsets,
    val headerInsets: WindowInsets,
    val metadataInsets: WindowInsets,
    val infoGutter: Dp,
    val metadataBottomPadding: Dp,
)

@Composable
private fun previewDisplayLayout(
    landscape: Boolean,
    metrics: AdaptiveLayoutMetrics,
    header: PreviewHeaderLayout,
    metadata: PreviewMetadataLayout,
    hasDelete: Boolean,
): PreviewDisplayLayout {
    val photoSides = landscapeSideInsets()
    val systemEdges = WindowInsets.navigationControls.union(windowControlDisplayInsets())
    val gutter = if (landscape) LandscapeContentGutter else AppContentGutter
    val metadataBottomPadding = if (landscape) gutter else PortraitPreviewControlsBottom
    val cutout = if (landscape) landscapeLeftCutout()?.bounds else null
    if (cutout == null) return PreviewDisplayLayout(
        photoSides = photoSides,
        headerInsets = if (landscape) systemEdges.only(WindowInsetsSides.Left) else WindowInsets(0, 0, 0, 0),
        metadataInsets = if (landscape) systemEdges.only(WindowInsetsSides.Left + WindowInsetsSides.Bottom)
            else systemEdges.only(WindowInsetsSides.Left).union(WindowInsets.navigationControls.only(WindowInsetsSides.Bottom)),
        infoGutter = gutter,
        metadataBottomPadding = metadataBottomPadding,
    )

    // The photo viewport reaches the edge. Only the blocks that overlap the camera hole need its full inset.
    val navigationEdges = WindowInsets.navigationControls.union(WindowInsets.waterfall)
    val roundedLeft = navigationEdges.union(windowRoundedCornerInsets()).only(WindowInsetsSides.Left)
    val bottom = systemEdges.only(WindowInsetsSides.Bottom)
    val density = LocalDensity.current
    fun leftInset(top: Dp, bottom: Dp): WindowInsets = with(density) {
        if (previewOcclusionIntersectsBand(top.roundToPx(), bottom.roundToPx(), cutout.top, cutout.bottom)) {
            roundedLeft.union(WindowInsets(cutout.right, 0, 0, 0))
        } else roundedLeft
    }
    val headerBottom = if (hasDelete) header.deleteTop + PreviewActionButtonSize
        else header.top + header.titleHeight + PreviewInfoDetailLineHeight
    val footerBottom = metrics.height - with(density) { bottom.getBottom(this).toDp() }
    val footerTop = footerBottom - metadata.bottomClearance(metadataBottomPadding)
    return PreviewDisplayLayout(
        photoSides = photoSides.only(WindowInsetsSides.Right).union(navigationEdges.only(WindowInsetsSides.Left)),
        headerInsets = leftInset(header.top, headerBottom),
        metadataInsets = leftInset(footerTop, footerBottom).union(bottom),
        infoGutter = gutter,
        metadataBottomPadding = metadataBottomPadding,
    )
}

private data class PreviewMetadataLayout(val width: Dp, val lineHeight: Dp) {
    val detailHeight get() = lineHeight * 2
    fun bottomClearance(bottomPadding: Dp, photoGap: Dp = bottomPadding) =
        detailHeight + PreviewHistogramHeight + PreviewToolGap + bottomPadding + photoGap
}

@Composable
private fun previewMetadataLayout(windowWidth: Dp): PreviewMetadataLayout = with(LocalDensity.current) {
    PreviewMetadataLayout(
        width = (12.sp.toDp() * 11).coerceIn(132.dp, 200.dp)
            .coerceAtMost((windowWidth * .42f).coerceAtLeast(1.dp)),
        lineHeight = 18.sp.toDp().coerceAtLeast(PreviewInfoDetailLineHeight),
    )
}

@Composable
private fun PhotoPreviewRuntime.MetadataFooter(
    layout: PreviewMetadataLayout,
    displayLayout: PreviewDisplayLayout,
    histogram: LuminanceHistogram?,
    mode: HistogramMode,
    cropUiAlpha: Float,
) {
    Box(Modifier.fillMaxSize()) {
        val file = currentFile?.takeUnless { it.extension in VIDEO_EXTENSIONS } ?: return@Box
        Column(
            modifier = Modifier.align(AbsoluteAlignment.BottomLeft)
                .windowInsetsPadding(displayLayout.metadataInsets)
                .absolutePadding(left = displayLayout.infoGutter, bottom = displayLayout.metadataBottomPadding)
                .width(layout.width)
                .graphicsLayer {
                    val swipe = (1f - abs(pagerState.currentPageOffsetFraction) * 2f).coerceIn(0f, 1f)
                    translationX = (overlayBounds?.width ?: 0f) * burstPagerSlide.value
                    alpha = progress.value * swipe * burstPagerAlpha.value * (1f - cropUiAlpha) * finalShredFade()
                },
            verticalArrangement = Arrangement.spacedBy(PreviewToolGap),
        ) {
            review?.let { options ->
                PreviewReviewControls(
                    connected = cameraState.isConnectedToCamera,
                    retryHandle = file.handle.takeIf { fhdUnavailable[it] == true },
                    retryLoadMore = options.loadMoreFailed && pagerState.currentPage == previewItems.lastIndex,
                    onRetryFhd = { handle ->
                        fhdUnavailable.remove(handle)
                        fhdRetry++
                    },
                    onRetryLoadMore = { latestReview?.loadMore?.invoke() },
                )
            }
            if (histogram != null) SelectablePreviewHistogram(histogram, mode)
            key(file.handle) {
                PreviewExifDetails(file, exifData[file.handle], exifFinished[file.handle] == true, layout)
            }
        }
    }
}

@Composable
private fun PreviewReviewControls(
    connected: Boolean,
    retryHandle: Int?,
    retryLoadMore: Boolean,
    onRetryFhd: (Int) -> Unit,
    onRetryLoadMore: () -> Unit,
) {
    if (connected && retryHandle == null && !retryLoadMore) return
    androidx.compose.material3.TextButton(
        onClick = {
            retryHandle?.let(onRetryFhd)
            if (retryLoadMore) onRetryLoadMore()
        },
        enabled = connected,
        contentPadding = PaddingValues(0.dp),
    ) {
        val label = if (connected) R.string.remote_review_retry else R.string.remote_review_disconnected
        Text(stringResource(label), color = Color.White)
    }
}

private fun isPreviewQueueControlsExpanded(state: com.ztransfer.viewmodel.TransferState): Boolean =
    state.isTransferring ||
        summarizeQueuePillTasks(state.tasks).let {
            it.downloadRemaining > 0 || it.generationRemaining > 0
        }

@Composable
private fun rememberPreviewHeaderEndPadding(
    isReview: Boolean,
    transferViewModel: TransferViewModel?,
): Dp {
    val liveExpanded = if (transferViewModel != null) {
        val initialExpanded = remember(transferViewModel) {
            isPreviewQueueControlsExpanded(transferViewModel.state.value)
        }
        val expandedFlow = remember(transferViewModel) {
            transferViewModel.state
                .map(::isPreviewQueueControlsExpanded)
                .distinctUntilChanged()
        }
        val expanded by expandedFlow.collectAsStateWithLifecycle(initialValue = initialExpanded)
        expanded
    } else {
        false
    }
    var reserveExpandedQueueSpace by remember { mutableStateOf(liveExpanded) }
    LaunchedEffect(liveExpanded) {
        if (liveExpanded) {
            reserveExpandedQueueSpace = true
        } else if (reserveExpandedQueueSpace) {
            // 等待右上队列胶囊 "Done" 态收起为图标后再放宽顶栏宽度，避免短暂重叠。
            delay(2000)
            reserveExpandedQueueSpace = false
        }
    }
    val endPadding by animateDpAsState(
        targetValue = when {
            isReview -> AppContentGutter
            reserveExpandedQueueSpace -> 184.dp
            else -> 64.dp
        },
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "previewHeaderEndPadding",
    )
    return endPadding
}

private val CardSlot1BadgeColor = Color(0xFF1E88E5)
private val CardSlot2BadgeColor = Color(0xFFEF6C00)
private val CardSlotsPairBadgeColor = Color(0xFF5C6BC0)

private fun cardSlotBadgeColor(slot: Int): Color = when (slot) {
    1 -> CardSlot1BadgeColor
    2 -> CardSlot2BadgeColor
    else -> CardSlotsPairBadgeColor
}

/** 顶栏文件名与右侧标签同一行排布；字号与标签尺寸固定，放不下时只截断文件名。 */
@Composable
private fun PreviewHeaderTitleAndBadges(
    title: String,
    titleColor: Color,
    modifier: Modifier = Modifier,
    titleStyle: TextStyle = MaterialTheme.typography.labelLarge,
    badges: (@Composable () -> Unit)? = null,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            text = title,
            style = titleStyle.copy(color = titleColor),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (badges != null) {
            Spacer(Modifier.width(6.dp))
            badges()
        }
    }
}

private val PREVIEW_INFO_HEADER_TOP = 6.dp
private val PreviewInfoTitleHeight = 36.dp
private val PreviewDeleteGap = 7.dp
private val PreviewInfoDetailLineHeight = 18.dp
// 删除按钮用偏方的圆角，和满屏的大圆角按钮拉开区分。
internal val PREVIEW_INFO_CORNER = 10.dp
private val PreviewInfoTextShadow = Shadow(color = Color.Black.copy(alpha = 0.35f), blurRadius = 6f)

private sealed interface PreviewInfoDetail {
    data object Loading : PreviewInfoDetail
    data class Exif(val rows: List<List<String?>>) : PreviewInfoDetail
    data class File(val text: String) : PreviewInfoDetail
}

@Composable
private fun PreviewExifDetails(
    file: NikonCamera.FileInfo,
    exif: PhotoExif?,
    exifReady: Boolean,
    layout: PreviewMetadataLayout,
) {
    val rows = remember(exif) {
        exif?.let { listOf(listOf(it.aperture, it.shutterSpeed), listOf(it.iso, it.focalLength)) }
    }
    val detail = when {
        !exifReady -> PreviewInfoDetail.Loading
        rows != null && rows.any { row -> row.any { !it.isNullOrBlank() } } -> PreviewInfoDetail.Exif(rows)
        else -> PreviewInfoDetail.File(
            videoPreviewMetadata(file.size, file.captureDate, stringResource(R.string.video_size_over_4gb)),
        )
    }
    androidx.compose.animation.Crossfade(
        targetState = detail,
        modifier = Modifier.fillMaxWidth().height(layout.detailHeight),
        animationSpec = tween(200),
        label = "previewExifDetail",
    ) { state ->
        when (state) {
            PreviewInfoDetail.Loading -> PreviewInfoDetailSkeleton(layout.lineHeight)
            is PreviewInfoDetail.Exif -> Column {
                state.rows.forEach { row ->
                    Row(
                        Modifier.fillMaxWidth().height(layout.lineHeight),
                        horizontalArrangement = Arrangement.spacedBy(PreviewToolGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        row.forEach { value ->
                            PreviewMetadataText(value.orEmpty(), Modifier.weight(1f))
                        }
                    }
                }
            }
            is PreviewInfoDetail.File -> PreviewMetadataText(state.text, maxLines = 2)
        }
    }
}

@Composable
private fun PreviewFileInformation(
    photo: PhotoPreviewItem.Photo?,
    titleHeight: Dp,
    deleteTargets: List<PreviewDeleteTarget>,
    deletePullProgress: () -> Float,
    burstHandles: Set<Int>,
    queueTaskFor: (NikonCamera.FileInfo) -> TransferTask?,
    isTransferred: (NikonCamera.FileInfo) -> Boolean,
    activeProgressFlow: StateFlow<ActiveTransferProgress?>,
    contentAlpha: () -> Float,
    modifier: Modifier,
) {
    if (photo == null) return
    val file = photo.file
    val showVideo = file.extension in VIDEO_EXTENSIONS
    val showBurst = photo.burstId != null || file.handle in burstHandles
    val formatPair = photo.pairedFormatLabel
    val cardSlots = photo.backupCardSlots.ifEmpty { deleteTargets.mapNotNull { it.slot } }
    val badges: (@Composable () -> Unit)? =
        if (formatPair != null || cardSlots.isNotEmpty() || showVideo || showBurst || file.isProtected) {
            {
                PreviewPhotoBadges(
                    formatPair = formatPair,
                    cardSlots = cardSlots,
                    showVideo = showVideo,
                    showBurst = showBurst,
                    isProtected = file.isProtected,
                    dualCardDeleteTint = deletePullProgress.takeIf { deleteTargets.size == 2 && cardSlots.size == 2 },
                    deleteAlertColor = AppTheme.colors.statusError,
                    compact = true,
                )
            }
        } else null
    val task = queueTaskFor(file)?.takeIf { showsQueueStatusOverlay(it.status) }
    val transferStatus: (@Composable () -> Unit)? = when {
        task != null -> { { TransferStatusIndicator(task = task, activeProgressFlow = activeProgressFlow) } }
        isTransferred(file) -> { { TransferredIndicator(size = 20.dp) } }
        else -> null
    }
    PreviewInfoHeader(
        title = previewDisplayFileName(file.fileName),
        titleHeight = titleHeight,
        badges = badges,
        transferStatus = transferStatus,
        videoDetail = if (showVideo) {
            videoPreviewMetadata(file.size, file.captureDate, stringResource(R.string.video_size_over_4gb))
        } else null,
        contentAlpha = contentAlpha,
        modifier = modifier,
    )
}

@Composable
private fun PreviewInfoHeader(
    title: String,
    titleHeight: Dp,
    badges: (@Composable () -> Unit)?,
    transferStatus: (@Composable () -> Unit)?,
    videoDetail: String?,
    contentAlpha: () -> Float,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.graphicsLayer { alpha = contentAlpha() }) {
        Row(Modifier.height(titleHeight), verticalAlignment = Alignment.CenterVertically) {
            PreviewHeaderTitleAndBadges(
                title = title,
                titleColor = Color.White.copy(alpha = 0.94f),
                titleStyle = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    shadow = PreviewInfoTextShadow,
                ),
                badges = badges,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (transferStatus != null) {
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(minOf(20.dp, titleHeight)), contentAlignment = Alignment.Center) { transferStatus() }
            }
        }
        if (videoDetail != null) {
            Box(Modifier.height(PreviewInfoDetailLineHeight), contentAlignment = Alignment.CenterStart) {
                PreviewMetadataText(videoDetail)
            }
        }
    }
}

@Composable
private fun PreviewMetadataText(text: String, modifier: Modifier = Modifier, maxLines: Int = 1) {
    BasicText(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = Color.White.copy(alpha = 0.72f),
            shadow = PreviewInfoTextShadow,
        ),
        maxLines = maxLines,
        softWrap = maxLines > 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** EXIF 读取中的占位：几段对应参数长短的淡色短条，缓慢呼吸而不扫光。 */
@Composable
private fun PreviewInfoDetailSkeleton(lineHeight: Dp) {
    val breathing = rememberInfiniteTransition(label = "previewInfoSkeleton")
    val alpha by breathing.animateFloat(
        initialValue = 0.10f,
        targetValue = 0.22f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "previewInfoSkeletonAlpha",
    )
    Column {
        repeat(2) {
            Row(Modifier.fillMaxWidth().height(lineHeight), verticalAlignment = Alignment.CenterVertically) {
                repeat(2) {
                    Box(Modifier.weight(1f)) {
                        Box(Modifier.size(width = 30.dp, height = 8.dp)
                            .graphicsLayer { this.alpha = alpha }
                            .background(Color.White, RoundedCornerShape(4.dp)))
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewHeaderBadge(
    text: String,
    containerColor: Color,
    modifier: Modifier = Modifier,
    border: BorderStroke? = null,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    iconTint: Color = Color.White,
    animatedContainerColor: (() -> Color)? = null,
    compact: Boolean = false,
) {
    // 紧凑版嵌在信息卡里：小圆角与卡片大圆角形成层次，尺寸让位给文件名。
    val cornerRadius = if (compact) 4.dp else 7.dp
    val shape = RoundedCornerShape(cornerRadius)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 3.dp),
        modifier = modifier
            .drawBehind {
                val radius = cornerRadius.toPx()
                drawRoundRect(
                    color = animatedContainerColor?.invoke() ?: containerColor,
                    cornerRadius = CornerRadius(radius, radius),
                )
            }
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
            .padding(horizontal = if (compact) 5.dp else 6.dp, vertical = if (compact) 2.dp else 3.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(if (compact) 11.dp else 12.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = if (compact) 10.sp else 11.sp,
                lineHeight = if (compact) 12.sp else 14.sp,
            ),
            fontWeight = FontWeight.Medium,
            color = Color.White,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun PreviewPhotoBadges(
    formatPair: String?,
    cardSlots: List<Int>,
    showVideo: Boolean,
    showBurst: Boolean,
    isProtected: Boolean,
    dualCardDeleteTint: (() -> Float)?,
    deleteAlertColor: Color,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    // 卡片内的标签略降饱和，读作嵌入材质的彩色标记而不是贴上去的色块。
    val fillAlpha = if (compact) 0.72f else 0.85f
    Row(
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier,
    ) {
        if (formatPair != null) {
            PreviewHeaderBadge(
                text = formatPair,
                containerColor = AppTheme.colors.accentBlue.copy(alpha = fillAlpha),
                compact = compact,
            )
        }
        if (cardSlots.size == 2) {
            val baseColor = CardSlotsPairBadgeColor.copy(alpha = fillAlpha)
            val alertColor = deleteAlertColor.copy(alpha = 0.92f)
            PreviewHeaderBadge(
                text = stringResource(R.string.preview_storage_slots_pair, cardSlots[0], cardSlots[1]),
                containerColor = baseColor,
                animatedContainerColor = dualCardDeleteTint?.let { readProgress ->
                    { lerp(baseColor, alertColor, readProgress()) }
                },
                compact = compact,
            )
        } else {
            cardSlots.forEach { slot ->
                PreviewHeaderBadge(
                    text = stringResource(R.string.preview_storage_slot, slot),
                    containerColor = cardSlotBadgeColor(slot).copy(alpha = fillAlpha),
                    compact = compact,
                )
            }
        }
        if (showVideo) {
            PreviewHeaderBadge(
                text = stringResource(R.string.auto_transfer_video),
                containerColor = AppTheme.colors.accentOrange.copy(alpha = fillAlpha),
                icon = Icons.Default.Videocam,
                compact = compact,
            )
        }
        if (showBurst) {
            PreviewHeaderBadge(
                text = stringResource(R.string.burst_label),
                containerColor = BurstBadgeColor.copy(alpha = fillAlpha),
                icon = Icons.Default.BurstMode,
                compact = compact,
            )
        }
        if (isProtected) {
            // 黑底胶囊在黑幕/暗部照片上需要细描边定界(列表页衬在照片上无此问题)。
            // 钥匙 + "保护"文字，与旁边的连拍/卡槽标签共用同一套胶囊规格。
            PreviewHeaderBadge(
                text = stringResource(R.string.filter_protected),
                containerColor = Color.Black.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                icon = Icons.Default.Key,
                iconTint = Color.White.copy(alpha = 0.9f),
                compact = compact,
            )
        }
    }
}

/** Swallows touches before child buttons see them, without changing how they look. */
private fun Modifier.blockPointerInput(blocked: Boolean): Modifier =
    if (!blocked) this else pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }

/** Keep tool composition separate from the large preview state/gesture method for ART verification. */
@Composable
private fun PreviewPhotoTools(
    photoActions: PreviewPhotoActions?,
    currentHandle: Int?,
    threeRows: Boolean,
    queueButton: (@Composable (Dp) -> Unit)?,
    burstTransitionInProgress: Boolean,
    inputsEnabled: Boolean,
    inputLocked: Boolean,
    editEnabled: Boolean,
    collapseEnabled: Boolean,
    rotationEnabled: Boolean,
    effectsAvailable: Boolean,
    effectsEnabled: Boolean,
    reviewOptions: PhotoReviewOptions?,
    autoOrientationEnabled: Boolean,
    onAutoOrientationChanged: (Boolean) -> Unit,
    histogramMode: HistogramMode,
    modifier: Modifier,
    onCollapseBurst: (String) -> Unit,
    onEffectsAnchorChanged: (Rect) -> Unit,
    onOpenEffects: (NikonCamera.FileInfo) -> Unit,
    onOpenCrop: (NikonCamera.FileInfo) -> Unit,
    onHistogramModeChanged: (HistogramMode) -> Unit,
    onRotate: () -> Unit,
) {
    // 普通翻页保留工具到淡出结束；主动归组已由外层图层完成退场，
    // 在不可见的交接帧直接移除，避免合集淡入时把旧工具再次带出来。
    var retainedPhotoActions by remember { mutableStateOf(photoActions) }
    SideEffect { if (photoActions != null) retainedPhotoActions = photoActions }
    PreviewToolVisibility(
        visible = photoActions != null,
        label = "previewPhotoTools",
        modifier = modifier.blockPointerInput(inputLocked),
        instantExit = burstTransitionInProgress,
    ) {
        (photoActions ?: retainedPhotoActions.takeUnless { burstTransitionInProgress })?.let { actions ->
            val item = actions.photo
            val current = item.file
            // 淡出的旧页工具只供显示，不能触发上一张照片的编辑或传输。
            val actionInputsEnabled = inputsEnabled && currentHandle == current.handle
            val actionInputsAllowed = actionInputsEnabled && !inputLocked
            val isReview = reviewOptions != null
            val showEffectsButton = effectsAvailable && showPreviewPhotoEffects(
                effectsEnabled, isReview, current,
            )
            val showCropButton = !isReview && current.extension in setOf(".jpg", ".jpeg")
            val showImageTools = current.extension !in VIDEO_EXTENSIONS
            BoxWithConstraints {
                val columnCount = when {
                    isReview -> 2
                    threeRows -> if (actions.canCollapseBurst) 3 else 2
                    actions.canCollapseBurst -> 4
                    else -> 3
                }
                val actionGap = ((maxWidth - PreviewActionButtonSize * columnCount) / (columnCount - 1))
                    .coerceIn(4.dp, PreviewToolGap)
                val heightLimit = if (threeRows) (maxHeight - actionGap * 2) / 3 else PreviewActionButtonSize
                val actionSize = ((maxWidth - actionGap * (columnCount - 1)) / columnCount)
                    .coerceIn(0.dp, heightLimit.coerceIn(0.dp, PreviewActionButtonSize))
                val collapse: @Composable () -> Unit = {
                    BurstMemberCollapseButton(
                        buttonSize = actionSize,
                        onClick = {
                            if (actionInputsAllowed && collapseEnabled) item.burstId?.let(onCollapseBurst)
                        },
                    )
                }
                val effects: @Composable () -> Unit = {
                    GlassButton(
                        onClick = {
                            if (showEffectsButton && actionInputsAllowed && editEnabled) onOpenEffects(current)
                        },
                        modifier = Modifier.size(actionSize)
                            .onGloballyPositioned { onEffectsAnchorChanged(it.boundsInRoot()) },
                        shape = CircleShape,
                        contentPadding = PaddingValues(0.dp),
                        showOutline = false,
                        enforceMinimumTouchTarget = false,
                    ) {
                        Icon(Icons.Default.AutoAwesome, stringResource(R.string.photo_effects_open_editor),
                            tint = AppTheme.colors.accentOrange, modifier = Modifier.size(20.dp))
                    }
                }
                val crop: @Composable () -> Unit = {
                    GlassButton(
                        onClick = {
                            if (showCropButton && actionInputsAllowed && editEnabled) onOpenCrop(current)
                        },
                        modifier = Modifier.size(actionSize),
                        shape = CircleShape,
                        contentPadding = PaddingValues(0.dp),
                        showOutline = false,
                        enforceMinimumTouchTarget = false,
                    ) {
                        Icon(Icons.Default.Crop, stringResource(R.string.crop_title),
                            tint = AppTheme.colors.accentBlue, modifier = Modifier.size(20.dp))
                    }
                }
                val histogram: @Composable () -> Unit = {
                    PreviewHistogramButton(
                        buttonSize = actionSize,
                        mode = histogramMode,
                        onClick = { if (actionInputsAllowed) onHistogramModeChanged(histogramMode.next()) },
                    )
                }
                val autoRotation: @Composable () -> Unit = {
                    PreviewAutoOrientationButton(
                        checked = autoOrientationEnabled,
                        onCheckedChange = {
                            if (!inputLocked && (isReview || actionInputsEnabled)) onAutoOrientationChanged(it)
                        },
                        buttonSize = actionSize,
                    )
                }
                val rotation: @Composable () -> Unit = {
                    PreviewRotationButton(
                        buttonSize = actionSize,
                        enabled = rotationEnabled,
                        onClick = { if (!inputLocked) onRotate() },
                    )
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(actionGap)) {
                    PreviewPhotoToolRow(actionSize, actionGap) {
                        if (reviewOptions != null) {
                            if (showImageTools) {
                                RemoteReviewFollowButton(reviewOptions, buttonSize = actionSize)
                                histogram()
                            }
                        } else {
                            PreviewPhotoToolSlot(showCropButton, "previewCropButton", actionSize, crop)
                            PreviewPhotoToolSlot(showEffectsButton, "previewEffectsButton", actionSize, effects)
                            if (!threeRows) PreviewPhotoToolSlot(showImageTools, "previewRotationButton", actionSize, rotation)
                        }
                    }
                    if (threeRows) {
                        PreviewPhotoToolRow(actionSize, actionGap) {
                            PreviewPhotoToolSlot(showImageTools, "previewHistogramButton", actionSize, histogram)
                            PreviewPhotoToolSlot(showImageTools, "previewRotationButton", actionSize, rotation)
                        }
                    }
                    PreviewPhotoToolRow(actionSize, actionGap) {
                        if (reviewOptions != null) {
                            if (showImageTools) {
                                autoRotation()
                                rotation()
                            }
                        } else {
                            if (actions.canCollapseBurst) collapse()
                            if (!threeRows) {
                                PreviewPhotoToolSlot(showImageTools, "previewHistogramButton", actionSize, histogram)
                            }
                            PreviewPhotoToolSlot(showImageTools, "previewAutoRotationButton", actionSize, autoRotation)
                            queueButton?.invoke(actionSize)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewPhotoToolRow(
    buttonSize: Dp,
    gap: Dp,
    content: @Composable RowScope.() -> Unit,
) {
    Row(Modifier.height(buttonSize), horizontalArrangement = Arrangement.spacedBy(gap), content = content)
}

/** Leave the column in place when the current photo does not support this action. */
@Composable
private fun PreviewPhotoToolSlot(visible: Boolean, label: String, buttonSize: Dp, content: @Composable () -> Unit) {
    Box(Modifier.size(buttonSize)) {
        PreviewToolVisibility(visible = visible, label = label, content = content)
    }
}

/** 独立窗口覆盖根层队列控件，效果窗及其成片大图共用同一层级。 */
@Composable
private fun PreviewEffectsDialog(content: @Composable () -> Unit) {
    val hostView = LocalView.current
    val hostContext = LocalContext.current
    val hostConfiguration = LocalConfiguration.current
    AppDialog(
        // 所有返回/点外侧关闭仍由内部弹层处理，等原有收起动画结束才销毁窗口。
        onDismissRequest = {},
        properties = DialogProperties(
            // 1.7.x 的 false 分支按 screenHeightDp 测量，会漏掉旧系统的系统栏区域。
            // 保留窗口原生测量，再显式铺满，让遮罩及动画锚点与宿主根坐标一致。
            usePlatformDefaultWidth = true,
            decorFitsSystemWindows = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        val view = LocalView.current
        val window = (view.parent as DialogWindowProvider).window
        DisposableEffect(window) {
            window.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
            )
            // 遮罩和动画统一交给 AnchorPopup，避免系统再叠一层暗色或退场动画。
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setWindowAnimations(0)
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            onDispose { }
        }
        SideEffect {
            hostView.context.findActivity()?.window?.let { hostWindow ->
                val hostController = WindowCompat.getInsetsController(hostWindow, hostView)
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = hostController.isAppearanceLightStatusBars
                    isAppearanceLightNavigationBars = hostController.isAppearanceLightNavigationBars
                }
            }
        }
        // Dialog 默认从 View.context 重建资源上下文；延续应用内即时切换的语言，
        // 其余 Local（窗口、焦点、返回分发等）仍使用 Dialog 自己的实例。
        CompositionLocalProvider(
            LocalContext provides hostContext,
            LocalConfiguration provides hostConfiguration,
        ) {
            ProvideWindowDisplayGeometry {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    // Use this window's constraints and insets, which can arrive later than the activity's.
                    val metrics = adaptiveLayoutMetrics(
                        windowWidth = maxWidth,
                        windowHeight = maxHeight,
                        contentInsets = photoEffectsDialogInsets(maxWidth > maxHeight),
                    )
                    CompositionLocalProvider(LocalAdaptiveLayoutMetrics provides metrics) { content() }
                }
            }
        }
    }
}

/**
 * 单张内存位图的大图预览。与照片列表预览共用缩放、平移、双击和旋转内核，但刻意不创建分页器，
 * 因而横向手势只可能用于放大后的平移，不存在翻到其他图片的路径。
 */
@Composable
internal fun SinglePhotoPreviewOverlay(
    bitmap: ImageBitmap,
    comparisonBitmap: ImageBitmap? = null,
    anchorRect: Rect?,
    onDismiss: () -> Unit,
) {
    var comparing by remember(bitmap) { mutableStateOf(false) }
    var overlayBounds by remember { mutableStateOf<Rect?>(null) }
    val progress = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    var rotationDegrees by remember(bitmap) { mutableFloatStateOf(0f) }

    val overlayMeasured = overlayBounds?.isEmpty == false
    LaunchedEffect(overlayMeasured, closing) {
        if (!closing && overlayMeasured && progress.value < 1f) {
            progress.animateTo(1f, Motion.overlayExpand)
        }
    }
    LaunchedEffect(closing) {
        if (closing) {
            progress.animateTo(0f, Motion.overlayCollapse)
            onDismiss()
        }
    }
    val startClose: () -> Unit = {
        if (!closing) closing = true
    }
    // Keep consuming back while collapsing; do not pop the workbench underneath.
    BackHandler { startClose() }
    val sideInsets = landscapeSideInsets()
    val centerOffset = sideInsets.asPaddingValues().horizontalCenterOffset()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind { drawRect(Color.Black, alpha = 0.90f * progress.value) }
            .windowInsetsPadding(sideInsets)
            .clipToBounds()
            .onGloballyPositioned { overlayBounds = it.boundsInRoot() }
            // 阻断未被大图手势处理的拖动，避免事件穿透到设置页滚动容器。
            .pointerInput(Unit) { detectDragGestures { change, _ -> change.consume() } },
    ) {
        // A resized window gets a fresh fit and no pan from the previous viewport.
        val viewportKey = remember(bitmap, constraints.maxWidth, constraints.maxHeight) { Any() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val bounds = overlayBounds
                    val anchor = anchorRect
                    if (bounds != null && !bounds.isEmpty && anchor != null && !anchor.isEmpty) {
                        transformOrigin = TransformOrigin(
                            (anchor.center.x - bounds.left) / bounds.width,
                            (anchor.center.y - bounds.top) / bounds.height,
                        )
                        val startScale = (anchor.width / bounds.width).coerceIn(0.05f, 1f)
                        val scale = startScale + (1f - startScale) * progress.value
                        scaleX = scale
                        scaleY = scale
                        alpha = if (closing) {
                            (progress.value * 1.6f).coerceAtMost(1f)
                        } else {
                            1f
                        }
                    } else {
                        scaleX = 1f
                        scaleY = 1f
                        alpha = progress.value
                    }
                },
        ) {
            ZoomablePreviewViewport(
                imageSize = IntSize(bitmap.width, bitmap.height),
                imageClearance = PreviewImageClearance(centerOffset = centerOffset),
                stateKey = viewportKey,
                rotationDegrees = rotationDegrees,
                isCurrent = true,
                zoomEnabled = true,
                onZoomedChange = {},
                onTap = startClose,
                comparisonEnabled = comparisonBitmap != null && !closing,
                onComparisonChange = { comparing = it },
            ) { imageTransform, _ ->
                Image(
                    bitmap = if (comparing) comparisonBitmap ?: bitmap else bitmap,
                    contentDescription = stringResource(R.string.photo_effects),
                    contentScale = ContentScale.Fit,
                    modifier = imageTransform,
                )
            }
        }

        val singleMetrics = LocalAdaptiveLayoutMetrics.current
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationControlsPadding()
                .padding(end = 20.dp, bottom = if (singleMetrics.isCompactHeightLandscape) 14.dp else 32.dp)
                .graphicsLayer { alpha = progress.value },
        ) {
            PreviewRotationButton(onClick = {
                rotationDegrees -= 90f
            })
        }
    }
}

@Composable
private fun BurstCollectionPreviewPage(
    collection: PhotoPreviewItem.BurstCollection,
    cameraViewModel: CameraViewModel,
    loadEnabled: Boolean,
    isCurrent: Boolean,
    landscape: Boolean,
    onZoomedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    stackMotionProgress: () -> Float = { 0f },
    onTap: () -> Unit
) {
    val a11y = stringResource(R.string.burst_collection_a11y, collection.files.size)
    val latestOnTap by rememberUpdatedState(onTap)
    LaunchedEffect(isCurrent) {
        if (isCurrent) onZoomedChange(false)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .semantics { contentDescription = a11y }
            .pointerInput(collection.id) {
                detectTapGestures(onTap = { latestOnTap() })
            },
        contentAlignment = Alignment.Center
    ) {
        val layout = if (landscape) measuredLandscapeBurstPreviewLayout() else null
        val stackSize = layout?.stackSize?.dp ?: minOf(maxWidth * 0.72f, maxHeight * 0.46f, 360.dp)
        BurstCollectionStack(
            files = collection.files,
            cameraViewModel = cameraViewModel,
            loadEnabled = loadEnabled,
            stackSize = stackSize,
            stackMotionProgress = stackMotionProgress,
            modifier = Modifier.size(stackSize).then(
                if (layout != null) Modifier.align(Alignment.TopCenter).offset(y = layout.stackTop.dp) else Modifier,
            ),
        )
    }
}

@Composable
private fun BoxWithConstraintsScope.measuredLandscapeBurstPreviewLayout(): LandscapeBurstPreviewLayout {
    val metrics = LocalAdaptiveLayoutMetrics.current
    val bottomInset = WindowInsets.navigationControls.union(windowControlDisplayInsets())
        .asPaddingValues().calculateBottomPadding()
    return landscapeBurstPreviewLayout(
        width = (maxWidth - metrics.contentSideGutter * 2).value,
        height = maxHeight.value,
        topInset = (metrics.topBarTopPadding(6.dp) + AppToolbarButtonHeight + AppContentGutter / 2).value,
        bottomInset = (bottomInset + AppContentGutter).value,
        toolsHeight = BurstPreviewButtonSize.value,
        gap = AppContentGutter.value,
    )
}

/**
 * 合集预览与入队残影共用的叠片本体。残影只读已有缩略图缓存，绝不为了短动画新增相机请求。
 */
@Composable
private fun BurstCollectionStack(
    files: List<NikonCamera.FileInfo>,
    cameraViewModel: CameraViewModel,
    loadEnabled: Boolean,
    stackSize: Dp,
    stackMotionProgress: () -> Float = { 0f },
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        val stackFiles = files.take(3).reversed()
        val stackInset = stackSize * 0.07f + 6.dp
        val stackSpreadPx = with(LocalDensity.current) { 6.dp.toPx() }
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
                index % 2 == 0 -> (-12).dp
                else -> 12.dp
            }
            val spreadDirection = when {
                index == last -> 0f
                index % 2 == 0 -> -1f
                else -> 1f
            }
            BurstStackPhoto(
                file = file,
                cameraViewModel = cameraViewModel,
                transfersBusy = false,
                loadEnabled = loadEnabled,
                showPlaceholderIcon = index == last,
                modifier = Modifier
                    .fillMaxSize(0.86f)
                    .align(Alignment.Center)
                    .offset(x = x, y = if (index == last) 2.dp else 5.dp)
                    .graphicsLayer {
                        val motion = stackMotionProgress().coerceIn(0f, 1f)
                        rotationZ = rotation
                        translationX = spreadDirection * stackSpreadPx * motion
                        val motionScale = 1f + 0.012f * motion
                        scaleX = motionScale
                        scaleY = motionScale
                    }
            )
        }

        BurstCollectionBadge(
            count = files.size,
            iconSize = 16.dp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = stackInset, y = stackInset)
        )
    }
}

/** 当前合集叠片沿单张预览完全相同的弧线收进队列胶囊。 */
@Composable
private fun PreviewBurstQueueFlightGhost(
    files: List<NikonCamera.FileInfo>,
    cameraViewModel: CameraViewModel,
    flightProgress: () -> Float,
    targetBounds: Rect?,
    overlayBounds: Rect?,
    overlayAlpha: () -> Float,
    landscape: Boolean,
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val layout = if (landscape) measuredLandscapeBurstPreviewLayout() else null
        val stackSize = layout?.stackSize?.dp ?: minOf(maxWidth * 0.72f, maxHeight * 0.46f, 360.dp)
        val viewportWidth = constraints.maxWidth.toFloat()
        val viewportHeight = constraints.maxHeight.toFloat()
        BurstCollectionStack(
            files = files,
            cameraViewModel = cameraViewModel,
            // 影子必须只复用页面已经拿到的缓存，不能为 560ms 的反馈另启网络读取。
            loadEnabled = false,
            stackSize = stackSize,
            modifier = Modifier
                .size(stackSize)
                .then(if (layout != null) Modifier.align(Alignment.TopCenter).offset(y = layout.stackTop.dp) else Modifier)
                .graphicsLayer {
                    val p = flightProgress().coerceIn(0f, 1f)
                    val sx = viewportWidth / 2f
                    val sy = layout?.stackCenterY?.dp?.toPx() ?: viewportHeight / 2f
                    val ex = if (overlayBounds != null && targetBounds != null) {
                        targetBounds.right - overlayBounds.left - 28.dp.toPx()
                    } else sx
                    val ey = if (overlayBounds != null && targetBounds != null) {
                        targetBounds.center.y - overlayBounds.top
                    } else sy
                    val flightCenter = queueFlightBezierPoint(
                        progress = p,
                        start = Offset(sx, sy),
                        end = Offset(ex, ey),
                        liftBasePx = 36.dp.toPx(),
                        maxLiftPx = 90.dp.toPx(),
                        minApexYPx = 12.dp.toPx(),
                        maxBowPx = 52.dp.toPx(),
                        bowFadeDistancePx = 160.dp.toPx(),
                    )
                    val appear = (p / 0.12f).coerceAtMost(1f)
                    val startScale = 0.82f
                    val endScale = 18.dp.toPx() / size.maxDimension.coerceAtLeast(1f)
                    val flightScale = startScale + (endScale - startScale) * p

                    transformOrigin = TransformOrigin.Center
                    scaleX = flightScale
                    scaleY = flightScale
                    translationX = flightCenter.x - sx
                    translationY = flightCenter.y - sy
                    rotationZ = 2.2f * sin(Math.PI * p).toFloat()
                    alpha = appear *
                        (if (p > 0.94f) (1f - p) / 0.06f else 1f) *
                        0.86f * overlayAlpha()
                },
        )
    }
}

@Composable
private fun BurstCollectionExpandButton(onClick: () -> Unit) =
    BurstCollectionNavigationButton(
        expand = true,
        onClick = onClick,
        buttonSize = BurstPreviewButtonSize,
    )

/** 成员页专属的“回到并收起合集”按钮，放在旋转按钮上方。 */
@Composable
private fun BurstMemberCollapseButton(
    onClick: () -> Unit,
    buttonSize: Dp = 44.dp,
) = BurstCollectionNavigationButton(
    expand = false,
    onClick = onClick,
    buttonSize = buttonSize,
)

/** 展开与缩起使用固定的右/左折角；按钮本身不跟随合集状态变形。 */
@Composable
private fun BurstCollectionNavigationButton(
    expand: Boolean,
    onClick: () -> Unit,
    buttonSize: Dp = 44.dp,
) {
    val colors = AppTheme.colors
    val description = stringResource(if (expand) R.string.cd_expand else R.string.cd_collapse)
    GlassButton(
        onClick = onClick,
        modifier = Modifier.size(buttonSize),
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
        showOutline = false,
        enforceMinimumTouchTarget = false,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (expand) {
                    Icons.Default.ChevronRight
                } else {
                    Icons.Default.ChevronLeft
                },
                contentDescription = null,
                tint = colors.accentBlue,
                modifier = Modifier.size(25.dp),
            )
        }
    }
}

private const val PREVIEW_TOOL_FADE_MS = 180
private val PreviewToolGap = 8.dp
private val PortraitPreviewControlsBottom = 26.dp

/** 预览底部按钮共用的显隐过渡：统一时长与曲线，避免翻页或切模式时各按钮错拍淡出。 */
@Composable
private fun PreviewToolVisibility(
    visible: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    instantExit: Boolean = false,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(PREVIEW_TOOL_FADE_MS)),
        exit = if (instantExit) ExitTransition.None else fadeOut(tween(PREVIEW_TOOL_FADE_MS)),
        label = label,
        modifier = modifier,
    ) {
        content()
    }
}

@Composable
private fun PreviewHistogramButton(
    mode: HistogramMode,
    onClick: () -> Unit,
    buttonSize: Dp = 44.dp,
) {
    val colors = AppTheme.colors
    val description = stringResource(R.string.cd_preview_histogram)
    val active = mode != HistogramMode.OFF
    GlassButton(
        onClick = onClick,
        modifier = Modifier.size(buttonSize),
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
        active = active,
        activeColor = colors.accentYellow,
        activeOutline = true,
        showOutline = false,
        enforceMinimumTouchTarget = false,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = description
                },
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides if (active) colors.accentYellow else colors.accentBlue) {
                HistogramMark(Modifier.size(20.dp), rgb = mode == HistogramMode.RGB)
            }
        }
    }
}

/**
 * 预览页"加入传输队列"按钮：使用全局统一的玻璃圆钮。
 * 始终允许再次加入；任务执行时检查原片与当前任务对应的边框文件是否存在。
 */
@Composable
private fun TransferQueueButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 44.dp
) {
    val colors = AppTheme.colors
    GlassButton(
        onClick = onClick,
        modifier = modifier.size(buttonSize),
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
        showOutline = false,
        enforceMinimumTouchTarget = false,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = stringResource(R.string.cd_transfer),
                tint = colors.accentBlue,
                modifier = Modifier.size(buttonSize * 0.5f)
            )
        }
    }
}

// 预览至少允许 4x，并根据实际预览像素保证可查看到 1:1。
private const val MAX_ZOOM = 4f
private const val DOUBLE_TAP_ZOOM = 2.5f

@Composable
private fun PreviewPage(
    file: NikonCamera.FileInfo,
    cameraViewModel: CameraViewModel,
    fhdBitmap: ImageBitmap?,
    initialThumbnail: ImageBitmap? = null,
    imageTop: androidx.compose.ui.unit.Dp? = null,
    infoBottom: Dp = 0.dp,
    imageClearance: PreviewImageClearance,
    modifier: Modifier = Modifier,
    tapWhenZoomed: Boolean = false,
    cropProgress: Float = 0f,
    landscapeCropInsets: WindowInsets? = null,
    isLoadingFhd: Boolean,
    showLoadingSpinner: Boolean = true,
    allowRemoteThumbnailFallback: Boolean,
    loadEnabled: Boolean,
    rotationDegrees: Float,
    animateRotation: Boolean = true,
    holdForOrientation: Boolean = false,
    snapPreviewUpgrade: Boolean = false,
    separateThumbnailTransform: Boolean = false,
    followThumbnailOrientation: Boolean = false,
    thumbnailOrientationHint: Int? = null,
    isCurrent: Boolean,
    interactive: Boolean = true,
    viewportState: PreviewViewportState? = null,
    onPlacementChanged: (PreviewImagePlacement) -> Unit = {},
    onDisplayedPlacementAvailable: (() -> PreviewImagePlacement?) -> Unit,
    onDisplayedTextureChanged: (ImageBitmap?, State<Float>) -> Unit,
    onZoomedChange: (Boolean) -> Unit,
    onTap: () -> Unit
) {
    // 预览通常由一个已经显示缩略图的可见格子打开。同步复用同一份内存缓存，确保
    // overlay 第一帧就有画面；缓存未命中时才异步走磁盘/相机兜底。
    var thumbnail by remember(file.handle) {
        mutableStateOf(initialThumbnail ?: cameraViewModel.cachedThumbnail(file.handle))
    }
    // 取过仍为 null → 该文件确实没有缩略图（如部分视频）。
    var noThumb by remember(file.handle) { mutableStateOf(false) }
    LaunchedEffect(file.handle, loadEnabled, allowRemoteThumbnailFallback) {
        if (loadEnabled && thumbnail == null && !noThumb) {
            val t = cameraViewModel.loadThumbnail(
                file = file,
                allowRemote = allowRemoteThumbnailFallback,
            )
            if (t != null) thumbnail = t
            else if (allowRemoteThumbnailFallback) noThumb = true
        }
    }

    val displayBitmap = fhdBitmap ?: thumbnail
    val visibleBitmap = if (holdForOrientation) null else displayBitmap
    // Review can reveal the sharp frame as soon as its angle is ready. Album pages
    // retain the thumbnail under the FHD fade so the texture cannot hard-cut mid-rotation.
    val snapToPhoto = snapPreviewUpgrade && fhdBitmap != null
    val isVideo = file.extension in VIDEO_EXTENSIONS
    val thumbnailSize = thumbnail?.takeIf { separateThumbnailTransform }?.let {
        IntSize(it.width, it.height)
    }
    val thumbnailRotation = thumbnailSize?.takeIf { followThumbnailOrientation }?.let {
        com.ztransfer.crop.reviewDisplayRotationDegrees(
            sourceOrientation = thumbnailOrientationHint,
            embeddedOrientation = null,
            width = it.width,
            height = it.height,
        ) ?: 0f
    }
    val rotation = rememberPreviewRotation(file.handle, rotationDegrees, animateRotation)
    val thumbnailTarget = thumbnailRotation ?: rotationDegrees
    val thumbnailAngle = if (thumbnailSize != null) {
        rememberPreviewRotation(file.handle, thumbnailTarget, animateRotation)
    } else null
    val latestRotationTarget by rememberUpdatedState(rotationDegrees)
    val latestThumbnailTarget by rememberUpdatedState(thumbnailTarget)
    val latestThumbnailAngle by rememberUpdatedState(thumbnailAngle)
    // FHD 到位后覆盖在缩略图上淡入。缩略图在过渡完成前始终保持不透明，避免两张图
    // 的有效画面边界略有差异时交叉淡出露出背景，视觉上只发生一次连续的“变清晰”。
    var fhdAlpha by remember(file.handle) { mutableFloatStateOf(0f) }
    LaunchedEffect(fhdBitmap) {
        if (fhdBitmap != null) {
            if (thumbnail == null) {
                fhdAlpha = 1f
            } else {
                // FHD 是否可见不能依赖 Compose 动画帧时钟：部分设备上该时钟可能不推进，
                // Animatable 会一直停在 0，造成 FHD 已加载却始终被透明隐藏。
                fhdAlpha = 0f
                if (separateThumbnailTransform) {
                    // Wait for the angles actually being drawn, including interrupted turns.
                    awaitPreviewRotationForReveal(
                        imageAngle = { rotation.value },
                        imageTarget = { latestRotationTarget },
                        thumbnailAngle = { latestThumbnailAngle?.value },
                        thumbnailTarget = { latestThumbnailTarget },
                    )
                }
                val startedAt = SystemClock.uptimeMillis()
                while (isActive) {
                    val elapsed = SystemClock.uptimeMillis() - startedAt
                    val linearProgress =
                        (elapsed.toFloat() / FHD_REVEAL_DURATION_MS).coerceIn(0f, 1f)
                    fhdAlpha = FastOutSlowInEasing.transform(linearProgress)
                    if (linearProgress >= 1f) break
                    delay(FHD_REVEAL_FRAME_MS)
                }
            }
        } else {
            fhdAlpha = 0f
        }
    }

    val effectiveFhdAlpha = if (thumbnail == null || snapToPhoto) 1f else fhdAlpha
    val foregroundIsFhd = fhdBitmap != null && effectiveFhdAlpha >= .5f
    val renderedBitmap = if (foregroundIsFhd) fhdBitmap else thumbnail
    val renderedAngle = if (foregroundIsFhd) rotation else thumbnailAngle ?: rotation
    LaunchedEffect(renderedBitmap, renderedAngle, holdForOrientation, isCurrent) {
        if (isCurrent) {
            onDisplayedTextureChanged(renderedBitmap.takeUnless { holdForOrientation }, renderedAngle)
        }
    }

    ZoomablePreviewViewport(
        modifier = modifier,
        imageTop = imageTop,
        infoBottom = infoBottom,
        imageClearance = imageClearance,
        cropProgress = cropProgress,
        landscapeCropInsets = landscapeCropInsets,
        imageSize = visibleBitmap?.let { IntSize(it.width, it.height) },
        stateKey = file.handle,
        externalState = viewportState,
        onPlacementChanged = onPlacementChanged,
        rotationDegrees = rotationDegrees,
        displayAngle = rotation,
        alternateImageSize = thumbnailSize,
        alternateDisplayAngle = thumbnailAngle,
        preferAlternatePlacement = !foregroundIsFhd,
        onDisplayedPlacementAvailable = onDisplayedPlacementAvailable,
        isCurrent = isCurrent,
        zoomEnabled = interactive && isCurrent && !isVideo && displayBitmap != null,
        tapWhenZoomed = tapWhenZoomed,
        onZoomedChange = onZoomedChange,
        onTap = { if(interactive) onTap() },
    ) { imageTransform, thumbnailTransform ->
        val thumb = thumbnail  // 本地变量，delegate 属性无法被编译器 smart cast
        val anyLoading = isLoadingFhd || (!noThumb && thumbnail == null)
        when {
            holdForOrientation -> Unit
            visibleBitmap != null -> {
                // Keep each texture in its own coordinate space. A camera may already
                // have rotated its thumbnail while leaving the FHD pixels unrotated.
                if (!snapToPhoto && thumb != null && (fhdBitmap == null || effectiveFhdAlpha < 1f)) {
                    Image(
                        bitmap = thumb,
                        contentDescription = file.fileName.takeIf { fhdBitmap == null },
                        contentScale = ContentScale.Fit,
                        modifier = thumbnailTransform ?: imageTransform,
                    )
                }
                if (fhdBitmap != null) {
                    Image(
                        bitmap = fhdBitmap,
                        contentDescription = file.fileName,
                        contentScale = ContentScale.Fit,
                        modifier = imageTransform,
                        alpha = effectiveFhdAlpha,
                    )
                }
                if (isVideo) {
                    PreviewVideoBadge(extension = file.extension)
                }
            }
            anyLoading -> if (showLoadingSpinner) CircularProgressIndicator(color = AccentBlue, modifier = Modifier.size(32.dp))
            isVideo -> PreviewVideoBadge(extension = file.extension)
            noThumb -> Text(stringResource(R.string.no_preview), color = DarkOnSurfaceVariant)
            else -> if (showLoadingSpinner) CircularProgressIndicator(color = AccentBlue, modifier = Modifier.size(32.dp))
        }
    }
}

@Composable
private fun PreviewVideoBadge(extension: String) {
    val format = extension.removePrefix(".").uppercase(java.util.Locale.ROOT)
    val label = if (format.isNotEmpty()) {
        "${stringResource(R.string.auto_transfer_video)} · $format"
    } else {
        stringResource(R.string.auto_transfer_video)
    }
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color.Black.copy(alpha = 0.58f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Videocam,
                contentDescription = null,
                tint = AppTheme.colors.accentOrange,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
        }
    }
}

private data class PreviewRenderGeometry(
    val size: androidx.compose.ui.geometry.Size,
    val scale: Float,
    val baseCenter: Offset,
)

internal data class PreviewManualRotationResult(
    val nextDegrees: Float,
    val quarterTurns: Int,
    val disableAutoOrientation: Boolean,
)

/**
 * Pick the photo a manual rotation starts from without waiting for pager settling.
 * During a swipe/fling, targetPage already identifies the incoming photo.
 */
internal fun resolvePreviewRotationFile(
    items: List<PhotoPreviewItem>,
    targetPage: Int,
    currentFile: NikonCamera.FileInfo?,
): NikonCamera.FileInfo? =
    (items.getOrNull(targetPage) as? PhotoPreviewItem.Photo)?.file ?: currentFile

internal fun computeManualPreviewRotation(
    displayedDegrees: Float,
    autoOrientationEnabled: Boolean,
): PreviewManualRotationResult {
    val nextDegrees = displayedDegrees - 90f
    return PreviewManualRotationResult(
        nextDegrees = nextDegrees,
        quarterTurns = Math.floorMod((-nextDegrees / 90f).roundToInt(), 4),
        disableAutoOrientation = autoOrientationEnabled,
    )
}

private fun previewAnglesMatch(rendered: Float, target: Float): Boolean =
    abs(com.ztransfer.crop.nearestRotationDegrees(rendered, target) - rendered) < .1f

internal suspend fun awaitPreviewRotationForReveal(
    imageAngle: () -> Float,
    imageTarget: () -> Float,
    thumbnailAngle: () -> Float?,
    thumbnailTarget: () -> Float,
) {
    androidx.compose.runtime.snapshotFlow {
        val thumbAngle = thumbnailAngle()
        previewAnglesMatch(imageAngle(), imageTarget()) &&
            (thumbAngle == null || previewAnglesMatch(thumbAngle, thumbnailTarget()))
    }.first { it }
}

internal suspend fun Animatable<Float, androidx.compose.animation.core.AnimationVector1D>.turnPreviewTo(
    target: Float,
) {
    animateTo(
        com.ztransfer.crop.nearestRotationDegrees(value, target),
        tween(PREVIEW_ROTATION_DURATION_MS),
    )
}

@Composable
private fun rememberPreviewRotation(stateKey: Any, target: Float, animated: Boolean): State<Float> {
    val rotation = remember(stateKey) { Animatable(target) }
    LaunchedEffect(rotation, target, animated) {
        if (animated) {
            rotation.turnPreviewTo(target)
        } else {
            rotation.snapTo(target)
        }
    }
    val immediateRotation = rememberUpdatedState(target)
    return if (animated) rotation.asState() else immediateRotation
}

/**
 * 照片大图共用的纯位图交互内核。调用方负责提供图像内容与加载状态；本层只管理缩放、平移、
 * 双击、旋转适配和点击关闭，因此列表预览与其他单图预览不会逐渐产生两套手势行为。
 */
@Composable
private fun ZoomablePreviewViewport(
    imageSize: IntSize?,
    stateKey: Any,
    modifier: Modifier = Modifier,
    imageTop: androidx.compose.ui.unit.Dp? = null,
    infoBottom: Dp = 0.dp,
    imageClearance: PreviewImageClearance = PreviewImageClearance(),
    cropProgress: Float = 0f,
    landscapeCropInsets: WindowInsets? = null,
    externalState: PreviewViewportState? = null,
    onPlacementChanged: (PreviewImagePlacement) -> Unit = {},
    rotationDegrees: Float,
    isCurrent: Boolean,
    zoomEnabled: Boolean,
    onZoomedChange: (Boolean) -> Unit,
    onTap: () -> Unit,
    tapWhenZoomed: Boolean = false,
    comparisonEnabled: Boolean = false,
    onComparisonChange: (Boolean) -> Unit = {},
    displayAngle: State<Float>? = null,
    alternateImageSize: IntSize? = null,
    alternateDisplayAngle: State<Float>? = null,
    preferAlternatePlacement: Boolean = false,
    onDisplayedPlacementAvailable: ((() -> PreviewImagePlacement?) -> Unit)? = null,
    content: @Composable BoxScope.(Modifier, Modifier?) -> Unit,
) {
    val rotation = displayAngle ?: rememberPreviewRotation(stateKey, rotationDegrees, animated = true)
    val comparisonHaptics = if (comparisonEnabled) rememberHaptics(LocalHapticsEnabled.current) else null
    val latestOnComparisonChange by rememberUpdatedState(onComparisonChange)
    val localState=remember(stateKey) { PreviewViewportState() }
    val viewportState=externalState ?: localState
    var scale by viewportState.scale
    var offset by viewportState.offset
    var zoomAnimJob by remember(stateKey) { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val zoomed = scale > 1.01f

    LaunchedEffect(isCurrent) {
        if (!isCurrent) {
            zoomAnimJob?.cancel()
            scale = 1f
            offset = Offset.Zero
        }
    }
    LaunchedEffect(viewportState, zoomEnabled) {
        if (!zoomEnabled) zoomAnimJob?.cancel()
    }
    DisposableEffect(viewportState) {
        onDispose { zoomAnimJob?.cancel() }
    }
    LaunchedEffect(viewportState, isCurrent, zoomed) {
        if (isCurrent) onZoomedChange(zoomed)
    }
    LaunchedEffect(rotationDegrees) {
        zoomAnimJob?.cancel()
        scale = 1f
        offset = Offset.Zero
    }

    // Resolve fitting and insets from this layout's real constraints on the first frame.
    // onSizeChanged would draw once with zero-size geometry, then visibly correct the photo.
    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val rawAspect = imageSize?.takeIf { it.width > 0 && it.height > 0 }?.let {
            it.width.toFloat() / it.height.toFloat()
        }
        val quarterTurn = ((rotationDegrees / 90f).roundToInt() % 2) != 0
        val imageAspect = rawAspect?.let { if (quarterTurn) 1f / it else it }
        val viewportSize = IntSize(constraints.maxWidth, constraints.maxHeight)
        val viewportW = viewportSize.width.toFloat()
        val viewportH = viewportSize.height.toFloat()
        val baseImageW: Float
        val baseImageH: Float
        if (rawAspect != null && viewportW > 0f && viewportH > 0f) {
            val viewportAspect = viewportW / viewportH
            baseImageW = if (rawAspect > viewportAspect) viewportW else viewportH * rawAspect
            baseImageH = if (rawAspect > viewportAspect) viewportW / rawAspect else viewportH
        } else {
            baseImageW = 0f
            baseImageH = 0f
        }
        val targetRotationRadians = Math.toRadians(rotationDegrees.toDouble())
        val targetAbsCos = abs(cos(targetRotationRadians)).toFloat()
        val targetAbsSin = abs(sin(targetRotationRadians)).toFloat()
        val targetBoundsWidth = baseImageW * targetAbsCos + baseImageH * targetAbsSin
        val targetBoundsHeight = baseImageW * targetAbsSin + baseImageH * targetAbsCos
        val density = LocalDensity.current
        val direction = LocalLayoutDirection.current
        val sideCropArea = landscapeCropInsets?.takeIf { cropProgress > 0f }?.let {
            landscapeCropLayout(viewportSize, it, density, direction).photo
        }
        val viewport = Size(viewportW, viewportH)
        val normalTopPx = with(density) { infoBottom.toPx() }
        val restingTopPx = with(density) { imageClearance.restingTop?.toPx() }
        val normalBottomClearancePx = with(density) { imageClearance.bottom.toPx() }
        val leftClearancePx = with(density) { imageClearance.left.toPx() }
        val centerOffsetPx = with(density) { imageClearance.centerOffset.toPx() }
        val edgeInsetPx = if (imageClearance.insetLandscapeVideo) {
            minOf(viewport.minDimension * .075f, with(density) { 40.dp.toPx() })
        } else 0f
        // Three crop rows are 128dp; the normal action row already reserves 44dp.
        val cropExtraPx = with(density) { 84.dp.toPx() }
        val sideGutterPx = with(density) { AppContentGutter.roundToPx() }
        val portraitCropInsetPx = with(density) { 16.dp.toPx() }
        fun fittedWidth(portraitWeight: Float): Float {
            val inset = if (imageTop != null) sideGutterPx * 2 + portraitCropInsetPx * portraitWeight * cropProgress else 0f
            return (viewportW - inset).coerceAtLeast(1f)
        }
        val targetPortraitWeight = if ((imageAspect ?: 1f) < 1f) 1f else 0f
        val targetLandscapeWeight = if ((imageAspect ?: 0f) > 1f) 1f else 0f
        val fittedViewportWidth = fittedWidth(targetPortraitWeight)
        val targetRotationFit = if (
            targetBoundsWidth > 0f && targetBoundsHeight > 0f && viewportW > 0f && viewportH > 0f
        ) {
            min(fittedViewportWidth / targetBoundsWidth, viewportH / targetBoundsHeight)
        } else {
            1f
        }
        val targetBreathingRoom = 1f
        fun layoutFor(
            width: Float,
            height: Float,
            portraitWeight: Float = targetPortraitWeight,
            landscapeWeight: Float = targetLandscapeWeight,
        ): PreviewPhotoLayout {
            val top = imageTop
            if (top == null) {
                val image = Size(width, height)
                val preview = landscapePreviewPhotoLayout(
                    viewport, image, leftClearancePx, normalBottomClearancePx, centerOffsetPx, edgeInsetPx,
                )
                return if (sideCropArea == null) preview
                else landscapeCropPhotoLayout(viewport, image, sideCropArea, cropProgress, preview)
            }
            val cropTopPx = with(density) { (top + 60.dp * landscapeWeight).toPx() }
            val layout = previewPhotoLayout(
                viewportH, height, normalTopPx, cropTopPx, cropExtraPx, cropProgress,
                cropTopAlignment = 1f - .5f * landscapeWeight,
                normalExtraBottom = normalBottomClearancePx,
                restingTop = restingTopPx,
                restingTopWeight = portraitWeight,
            )
            val liftWeight = if (restingTopPx != null) landscapeWeight else portraitWeight
            val lift = minOf(
                with(density) { 12.dp.toPx() } * (1f - cropProgress) * liftWeight,
                (layout.centerY - height * layout.scale / 2f - normalTopPx).coerceAtLeast(0f),
            )
            return layout.copy(centerY = layout.centerY - lift)
        }
        val photoLayout = layoutFor(targetBoundsWidth * targetRotationFit, targetBoundsHeight * targetRotationFit)
        val topFit = photoLayout.scale
        val baseCenter = Offset(photoLayout.centerX ?: viewportW / 2f, photoLayout.centerY)
        val placementScale=scale
        val placementOffset=offset
        androidx.compose.runtime.SideEffect {
            if(viewportW>0f && viewportH>0f && targetBoundsWidth>0f && targetBoundsHeight>0f) {
                val baseWidth = targetBoundsWidth * targetRotationFit * targetBreathingRoom * topFit
                val baseHeight = targetBoundsHeight * targetRotationFit * targetBreathingRoom * topFit
                val center=baseCenter+placementOffset
                val halfSize = Offset(baseWidth / 2f, baseHeight / 2f)
                val scaledHalf = halfSize * placementScale
                onPlacementChanged(
                    PreviewImagePlacement(
                        image = Rect(center - scaledHalf, center + scaledHalf),
                        viewport = viewport,
                        rotation = rotationDegrees,
                        baseCenter = baseCenter,
                        layoutProgress = cropProgress,
                        baseImage = Rect(baseCenter - halfSize, baseCenter + halfSize),
                        cropViewport = sideCropArea,
                    )
                )
            }
        }
        val oneToOneZoom = imageSize?.takeIf {
            it.width > 0 && it.height > 0 && baseImageW > 0f && baseImageH > 0f
        }?.let {
            max(it.width / baseImageW, it.height / baseImageH) /
                (targetRotationFit * targetBreathingRoom * topFit).coerceAtLeast(0.01f)
        } ?: 1f
        val maximumZoom = max(MAX_ZOOM, oneToOneZoom)

        fun clampOffset(
            targetScale: Float,
            targetOffset: Offset,
            displayWidth: Float,
            displayHeight: Float,
            containerWidth: Float,
            containerHeight: Float,
        ): Offset {
            return clampPreviewPan(targetScale, targetOffset, Size(displayWidth, displayHeight),
                Size(containerWidth, containerHeight), baseCenter)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (sideCropArea == null) Modifier else Modifier.drawWithContent {
                    val clip = androidx.compose.ui.geometry.lerp(Rect(Offset.Zero, size), sideCropArea, cropProgress)
                    clipRect(clip.left, clip.top, clip.right, clip.bottom) { this@drawWithContent.drawContent() }
                })
                // 单指且处于 1x 时不消费，让列表分页器接管；单图预览的根层会统一阻断穿透。
                .pointerInput(viewportState, imageAspect, zoomEnabled, maximumZoom, baseCenter, viewportSize) {
                    val aspect = imageAspect
                    if (!zoomEnabled || aspect == null) return@pointerInput
                    val containerWidth = size.width.toFloat()
                    val containerHeight = size.height.toFloat()
                    val displayWidth = targetBoundsWidth * targetRotationFit * targetBreathingRoom * topFit
                    val displayHeight = targetBoundsHeight * targetRotationFit * targetBreathingRoom * topFit
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        zoomAnimJob?.cancel()
                        do {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.count { it.pressed }
                            if (pressed >= 2 || scale > 1.01f) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                if (zoomChange != 1f || panChange != Offset.Zero) {
                                    val newScale = (scale * zoomChange).coerceIn(1f, maximumZoom)
                                    val centroid = event.calculateCentroid(useCurrent = true)
                                    val centerDelta = centroid - baseCenter
                                    offset = clampOffset(
                                        newScale,
                                        previewPinchOffset(offset, centerDelta, newScale / scale, panChange),
                                        displayWidth,
                                        displayHeight,
                                        containerWidth,
                                        containerHeight,
                                    )
                                    scale = newScale
                                    event.changes.forEach { change ->
                                        if (change.pressed) change.consume()
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(viewportState, imageAspect, zoomEnabled, baseCenter, viewportSize, maximumZoom, comparisonEnabled, comparisonHaptics) {
                    val containerWidth = size.width.toFloat()
                    val containerHeight = size.height.toFloat()
                    detectTapGestures(
                        onPress = {
                            try {
                                // No press-start feedback: a pending pinch or pan must stay silent.
                                tryAwaitRelease()
                            } finally {
                                latestOnComparisonChange(false)
                            }
                        },
                        onLongPress = if (comparisonEnabled) ({
                            latestOnComparisonChange(true)
                            comparisonHaptics?.longPress()
                        }) else null,
                        onTap = { if (scale <= 1.01f || tapWhenZoomed) onTap() },
                        onDoubleTap = { tap ->
                            val aspect = imageAspect
                            if (!zoomEnabled || aspect == null) return@detectTapGestures
                            val displayWidth = targetBoundsWidth * targetRotationFit * targetBreathingRoom * topFit
                            val displayHeight = targetBoundsHeight * targetRotationFit * targetBreathingRoom * topFit
                            val targetScale = if (scale > 1.01f) 1f else DOUBLE_TAP_ZOOM
                            val startScale = scale
                            val startOffset = offset
                            val targetOffset = if (targetScale == 1f) {
                                Offset.Zero
                            } else {
                                clampOffset(
                                    targetScale,
                                    (tap - baseCenter) * (1f - targetScale),
                                    displayWidth,
                                    displayHeight,
                                    containerWidth,
                                    containerHeight,
                                )
                            }
                            zoomAnimJob?.cancel()
                            zoomAnimJob = scope.launch {
                                Animatable(0f).animateTo(1f, tween(240)) {
                                    scale = startScale + (targetScale - startScale) * value
                                    offset = androidx.compose.ui.geometry.lerp(
                                        startOffset,
                                        targetOffset,
                                        value,
                                    )
                                }
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            fun renderGeometry(aspect: Float?, angle: Float): PreviewRenderGeometry? {
                if (aspect == null || viewportW <= 0f || viewportH <= 0f) return null
                val imageWidth = min(viewportW, viewportH * aspect)
                val imageHeight = min(viewportH, viewportW / aspect)
                val radians = Math.toRadians(angle.toDouble())
                val absCos = abs(cos(radians)).toFloat()
                val absSin = abs(sin(radians)).toFloat()
                val boundsWidth = imageWidth * absCos + imageHeight * absSin
                val boundsHeight = imageWidth * absSin + imageHeight * absCos
                val quarterTurnWeight = absSin * absSin
                val portraitWeight = when {
                    aspect == 1f -> 0f
                    aspect < 1f -> 1f - quarterTurnWeight
                    else -> quarterTurnWeight
                }
                val landscapeWeight = if (aspect == 1f) 0f else 1f - portraitWeight
                val fit = min(fittedWidth(portraitWeight) / boundsWidth, viewportH / boundsHeight)
                val layout = layoutFor(boundsWidth * fit, boundsHeight * fit, portraitWeight, landscapeWeight)
                val drawScale = scale * fit * layout.scale
                return PreviewRenderGeometry(
                    size = androidx.compose.ui.geometry.Size(boundsWidth * drawScale, boundsHeight * drawScale),
                    scale = drawScale,
                    baseCenter = Offset(layout.centerX ?: viewportW / 2f, layout.centerY),
                )
            }
            fun readPlacement(aspect: Float?, angle: Float): PreviewImagePlacement? {
                val geometry = renderGeometry(aspect, angle) ?: return null
                val center = geometry.baseCenter + offset
                val halfWidth = geometry.size.width / 2f
                val halfHeight = geometry.size.height / 2f
                return PreviewImagePlacement(
                    Rect(center.x - halfWidth, center.y - halfHeight, center.x + halfWidth, center.y + halfHeight),
                    androidx.compose.ui.geometry.Size(viewportW, viewportH), angle, geometry.baseCenter, cropProgress,
                )
            }
            fun imageTransform(aspect: Float?, angleState: State<Float>): Modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val angle = angleState.value
                    val geometry = renderGeometry(aspect, angle)
                    if (geometry != null) {
                        scaleX = geometry.scale
                        scaleY = scaleX
                        translationX = offset.x + geometry.baseCenter.x - viewportW / 2f
                        translationY = offset.y + geometry.baseCenter.y - viewportH / 2f
                        rotationZ = angle
                    } else {
                        scaleX = 1f
                        scaleY = 1f
                        translationX = 0f
                        translationY = 0f
                        rotationZ = 0f
                    }
                }
            val alternateAspect = alternateImageSize?.takeIf { it.width > 0 && it.height > 0 }?.let {
                it.width.toFloat() / it.height.toFloat()
            }
            if (isCurrent && onDisplayedPlacementAvailable != null) {
                SideEffect {
                    onDisplayedPlacementAvailable {
                        if (preferAlternatePlacement && alternateAspect != null && alternateDisplayAngle != null) {
                            readPlacement(alternateAspect, alternateDisplayAngle.value)
                        } else {
                            readPlacement(rawAspect, rotation.value)
                        }
                    }
                }
            }
            content(
                imageTransform(rawAspect, rotation),
                if (alternateAspect != null && alternateDisplayAngle != null) {
                    imageTransform(alternateAspect, alternateDisplayAngle)
                } else null,
            )
        }
    }
}
