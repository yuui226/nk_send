package com.ztransfer.viewmodel

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.exifinterface.media.ExifInterface
import com.ztransfer.diagnostics.FileOrderProbe
import com.ztransfer.diagnostics.PhotoGenerationProbe
import com.ztransfer.diagnostics.PreviewPhotoDeleteDiagnostics
import com.ztransfer.diagnostics.StaConnectionDiagnostics
import com.ztransfer.diagnostics.ThumbnailDiagnostics
import com.ztransfer.protocol.PreviewPhotoDeleteResult
import com.ztransfer.protocol.matchesPublishedPreviewPhotoDeleteTarget
import com.ztransfer.protocol.CameraConnectionType
import com.ztransfer.protocol.CameraEndpointOverride
import com.ztransfer.protocol.CameraRefusedException
import com.ztransfer.protocol.Lab
import com.ztransfer.protocol.NikonCamera
import com.ztransfer.protocol.PairingCompletedException
import com.ztransfer.protocol.PairingNotConfirmedException
import com.ztransfer.protocol.StaPairingConfirmation
import com.ztransfer.protocol.StaPairingCleanupException
import com.ztransfer.protocol.StaPairingConfirmationMissingException
import com.ztransfer.protocol.StaResponseException
import com.ztransfer.protocol.PTPIP_IDENTITY_PREFERENCES
import com.ztransfer.protocol.PtpConstants
import com.ztransfer.protocol.PtpIpCandidate
import com.ztransfer.protocol.PtpIpDiscovery
import com.ztransfer.protocol.StaInitiatorIdentity
import com.ztransfer.protocol.UnexpectedStaResponderException
import com.ztransfer.protocol.UsbPtpConnection
import com.ztransfer.protocol.rcPollEvents
import com.ztransfer.service.CameraSessionService
import com.ztransfer.util.applyExifOrientation
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.IOException
import java.net.BindException
import java.net.ConnectException
import java.net.InetAddress
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.roundToInt

enum class WifiConnectionStatus {
    IDLE,
    PROBING,
    NOT_FOUND,
    REFUSED,
    FAILED,
    RECONNECTING
}

enum class StaConnectionStatus {
    IDLE,
    DISCOVERING,
    PAIRING,
    CONNECTING,
    FAILED,
}

enum class WirelessMode {
    AP,
    STA,
}

private enum class StaCandidateConnectionResult {
    CONNECTED,
    REJECTED,
    UNEXPECTED_CAMERA,
}

internal fun restoredWirelessMode(value: String?): WirelessMode =
    runCatching { WirelessMode.valueOf(value.orEmpty()) }.getOrDefault(WirelessMode.STA)

internal fun classifyWifiConnectionFailure(error: Throwable): WifiConnectionStatus = when (error) {
    is CameraRefusedException -> WifiConnectionStatus.REFUSED
    is ConnectException,
    is NoRouteToHostException,
    is SocketTimeoutException -> WifiConnectionStatus.NOT_FOUND
    else -> WifiConnectionStatus.FAILED
}

/** A saved STA profile can become reachable slightly before Nikon's PTP/IP service is ready. */
internal fun isTransientStaServiceReadinessFailure(error: Throwable?): Boolean =
    error is SocketTimeoutException ||
        error is ConnectException ||
        (error is IOException && error.message?.startsWith("STA album access unavailable") == true)

/** A timed-out pairing exchange may already have been applied; it is not a service-ready retry. */
internal fun isFailedStaPairingExchange(
    exchangeStarted: Boolean,
    failure: Throwable?,
): Boolean = exchangeStarted && failure !is PairingCompletedException

/** A STA-specific suggestion, not a global translation of PTP TransactionCancelled. */
internal fun staFailureMessageResource(error: Throwable?, candidateKnown: Boolean): Int? {
    // Pairing recovery wraps the original rejection. Keep the actionable hint through that wrap.
    if (generateSequence(error) { it.cause }.take(8).any {
            it is StaResponseException && it.responseCode == 0x201F
        }
    ) return com.ztransfer.R.string.sta_camera_check_photos
    return when (error) {
        is StaPairingConfirmationMissingException -> com.ztransfer.R.string.sta_pairing_incomplete
        is CameraRefusedException -> if (candidateKnown) {
            com.ztransfer.R.string.sta_camera_refused_retrying
        } else {
            com.ztransfer.R.string.sta_camera_refused_repair
        }
        else -> null
    }
}

/** STA reconnection is selected only for an established STA-origin Wi-Fi session. */
internal fun shouldReconnectUsingSta(
    connectionType: CameraConnectionType?,
    wirelessMode: WirelessMode,
): Boolean = connectionType == CameraConnectionType.WIFI && wirelessMode == WirelessMode.STA

/** Keeps an already-started STA discovery alive through Nikon's service restart or reconnect. */
internal fun shouldKeepStaDiscoveryAlive(
    reconnectRequested: Boolean,
    hasReusableProfile: Boolean,
    failure: Throwable? = null,
): Boolean = failure !is StaPairingConfirmationMissingException &&
    (reconnectRequested || hasReusableProfile)

/** A reconnect request that overlaps the tail of the previous scan must be retried, not dropped. */
internal fun shouldScheduleStaDiscoveryRetry(
    reconnectRequested: Boolean,
    discoveryInProgress: Boolean,
): Boolean = reconnectRequested && discoveryInProgress

/** Album access alone is not proof that Nikon finished the computer-profile pairing. */
internal fun canActivateStaSession(
    albumAccessValidated: Boolean,
    pairingConfirmed: Boolean,
): Boolean = albumAccessValidated && pairingConfirmed

/** A failed computer pairing cannot escape through album access; a stale album route may recover. */
internal fun shouldBlockStaAlbumFallback(
    preferredIdentity: StaInitiatorIdentity,
    pairingFlowStarted: Boolean,
): Boolean = preferredIdentity == StaInitiatorIdentity.PAIRED_COMPUTER && pairingFlowStarted

/** A valid frame can survive one cleanup reconnect, but never change the confirmed camera. */
internal fun canRecoverStaPairingCleanup(
    identity: StaInitiatorIdentity,
    previousConfirmation: StaPairingConfirmation?,
    confirmation: StaPairingConfirmation,
    recoveryUsed: Boolean,
): Boolean = identity == StaInitiatorIdentity.PAIRED_COMPUTER && !recoveryUsed &&
    confirmation.remotePermissionVerified && previousConfirmation != null &&
    previousConfirmation.responderGuid == confirmation.responderGuid

/** The same repair budget covers a refused monitor request and an explicit pairing-only body. */
internal fun canRetryUnconfirmedStaPairing(
    confirmation: StaPairingConfirmation?,
    recoveryUsed: Boolean,
    failure: PairingNotConfirmedException,
): Boolean = !recoveryUsed && confirmation?.remotePermissionVerified != true &&
    (failure.remoteRequestAttempted || failure.pairingOnly)

/** Reuse the healthy pairing-only connection only while this body's one repair is still available. */
internal fun canUseInlineStaPairingRecovery(
    identity: StaInitiatorIdentity,
    confirmation: StaPairingConfirmation?,
    recoveryUsed: Boolean,
): Boolean = identity == StaInitiatorIdentity.PAIRED_COMPUTER && !recoveryUsed &&
    confirmation != null && !confirmation.remotePermissionVerified

/** A failed read does not justify another pairing exchange or discarding the pending receipt. */
internal fun canRetryStaPairingReadFailure(
    failure: PairingNotConfirmedException,
    readinessRetryUsed: Boolean,
): Boolean = !readinessRetryUsed && !failure.remoteRequestAttempted && !failure.pairingOnly

/** Connection cleanup time is part of the camera restart interval, not an extra wait before it. */
internal fun remainingStaPairingRestartDelay(
    resultAcknowledgedAtMs: Long,
    nowMs: Long,
    restartDelayMs: Long,
): Long = if (resultAcknowledgedAtMs <= 0L) restartDelayMs else {
    (restartDelayMs - (nowMs - resultAcknowledgedAtMs).coerceAtLeast(0L))
        .coerceIn(0L, restartDelayMs)
}

/**
 * The return window starts when the pairing command is acknowledged. Service restart and the
 * time the user needs to confirm the camera are both inside that same window.
 */
internal fun staPairingReturnDeadlineMs(
    resultAcknowledgedAtMs: Long,
    nowMs: Long,
    windowMs: Long,
): Long = (if (resultAcknowledgedAtMs > 0L) resultAcknowledgedAtMs else nowMs) + windowMs

/** The camera is unreachable or has dropped the link. A protocol refusal is not a disconnect. */
internal fun isStaCameraTemporarilyOffline(error: Throwable?): Boolean {
    if (error == null ||
        error is StaResponseException ||
        error is CameraRefusedException ||
        error is UnexpectedStaResponderException ||
        error is PairingCompletedException ||
        error is StaPairingConfirmationMissingException ||
        error is StaPairingCleanupException ||
        (error is PairingNotConfirmedException && (error.pairingOnly || error.remoteRequestAttempted))
    ) return false
    return generateSequence(error) { it.cause }.take(8).any {
        (it is SocketException && it !is BindException) || it is SocketTimeoutException || it is EOFException
    }
}

/**
 * After a successful pairing command, keep that receipt and retry the same camera until the
 * return deadline. A dropped link must not start another pairing exchange.
 */
internal fun shouldRetryStaPairingReturn(
    confirmation: StaPairingConfirmation?,
    exchangeStarted: Boolean,
    failure: Throwable?,
    nowMs: Long,
    deadlineMs: Long,
): Boolean = confirmation != null &&
    !exchangeStarted &&
    deadlineMs > nowMs &&
    isStaCameraTemporarilyOffline(failure)

internal fun restoredStaInitiatorIdentity(value: String?): StaInitiatorIdentity =
    runCatching { StaInitiatorIdentity.valueOf(value.orEmpty()) }
        .getOrDefault(StaInitiatorIdentity.PAIRED_COMPUTER)

/** AP keeps the proven slot filter; STA also accepts Nikon's non-zero aggregate storage IDs. */
internal fun usableStorageIds(rawIds: List<Int>, isStaConnection: Boolean): List<Int> = rawIds
    .filter { storageId ->
        if (isStaConnection) storageId != 0 && storageId != -1
        else storageId and 0xFFFF != 0
    }
    .distinct()
    .sorted()

/** Paired Nikon STA exposes its aggregate store through wildcard object enumeration. */
internal fun objectHandleQueryStorageId(storageId: Int, isStaConnection: Boolean): Int =
    if (isStaConnection && storageId and 0xFFFF == 0) -1 else storageId

private val EFFECT_PREVIEW_VIDEO_EXTENSIONS = setOf(".mov", ".mp4")
internal val NIKON_RAW_EXTENSIONS = setOf(".nef", ".nrw")
internal val TIFF_EXTENSIONS = setOf(".tif", ".tiff")
private val LARGE_EXIF_HEADER_EXTENSIONS = NIKON_RAW_EXTENSIONS + TIFF_EXTENSIONS
private val AUTO_TRANSFER_MEDIA_EXTENSIONS = PtpConstants.FORMAT_EXT.values.toSet() + ".jpeg"

/** 未知 PTP 对象(.bin 等)仍显示在列表，但不会被“照片/视频自动传输”误收。 */
internal fun isAutoTransferMedia(file: NikonCamera.FileInfo): Boolean =
    file.extension in AUTO_TRANSFER_MEDIA_EXTENSIONS

/** Selects the newest still image deterministically; video covers must never become effect demos. */
internal fun latestEffectPreviewFile(files: List<NikonCamera.FileInfo>): NikonCamera.FileInfo? =
    files.asSequence()
        .filter { it.extension !in EFFECT_PREVIEW_VIDEO_EXTENSIONS }
        .maxWithOrNull(compareBy<NikonCamera.FileInfo>({ it.captureDate.orEmpty() }, { it.handle }))

private fun NikonCamera.FileInfo.logicalBucketKey(): String =
    "$fileName|$size"

internal fun isSameLogicalPhoto(
    first: NikonCamera.FileInfo,
    second: NikonCamera.FileInfo,
): Boolean = com.ztransfer.protocol.isDualCardBackupCopy(first, second)

internal data class CameraHandleDelta(
    val added: Set<Int>,
    val removed: Set<Int>,
)

/** 两个完整且成功的 GetObjectHandles 快照之间的权威差量。 */
internal fun cameraHandleDelta(
    knownHandles: Set<Int>,
    currentHandles: Set<Int>,
): CameraHandleDelta = CameraHandleDelta(
    added = currentHandles - knownHandles,
    removed = knownHandles - currentHandles,
)

/** 双卡备份文件仍只显示一份，但保留它在两张卡上的完整归属。 */
internal fun mergeStorageMembership(
    existing: NikonCamera.FileInfo,
    duplicate: NikonCamera.FileInfo,
): NikonCamera.FileInfo {
    if (duplicate.storageIds.all { it in existing.storageIds }) return existing
    val copies = if (existing.handle == duplicate.handle) existing.backupCopies else
        (existing.backupCopies.ifEmpty { listOf(existing) } +
            duplicate.backupCopies.ifEmpty { listOf(duplicate) }).distinctBy { it.handle }
    return existing.copy(storageIds = existing.storageIds + duplicate.storageIds, backupCopies = copies)
}

/**
 * Rebuilds only already-published rows after a handle catalog shrinks. Raw aliases are retained for
 * the camera session so deleting one half of a dual-card backup switches to the surviving handle
 * instead of removing the logical photo. Display order is preserved.
 */
internal fun reconcilePublishedCameraFiles(
    publishedFiles: List<NikonCamera.FileInfo>,
    currentHandles: Set<Int>,
    indexedFilesByHandle: Map<Int, NikonCamera.FileInfo>,
): List<NikonCamera.FileInfo> {
    val aliasesByBucket = LinkedHashMap<String, MutableList<NikonCamera.FileInfo>>()
    indexedFilesByHandle.forEach { (handle, file) ->
        if (handle in currentHandles) {
            aliasesByBucket.getOrPut(file.logicalBucketKey()) { ArrayList(1) } += file
        }
    }
    return publishedFiles.mapNotNull { published ->
        val aliases = aliasesByBucket[published.logicalBucketKey()]
            ?.filter { isSameLogicalPhoto(published, it) }
        if (aliases.isNullOrEmpty()) {
            published.takeIf { it.handle in currentHandles }
        } else {
            val primary = aliases.firstOrNull { it.handle == published.handle } ?: aliases.first()
            aliases.asSequence()
                .filterNot { it.handle == primary.handle }
                .fold(primary, ::mergeStorageMembership)
        }
    }
}

/**
 * PTP StorageID 高 16 位是物理存储、低 16 位是其逻辑分区。优先据此识别卡槽；
 * 对少数非标准编号，按稳定排序补进尚未占用的卡 1/2。
 */
internal fun storageIdsBySlot(storageIds: List<Int>): Map<Int, Set<Int>> {
    val result = sortedMapOf<Int, MutableSet<Int>>()
    val unassignedGroups = linkedMapOf<Int, MutableSet<Int>>()
    storageIds.distinct().sorted().forEach { storageId ->
        val physical = storageId ushr 16
        val slot = PtpConstants.reportedStorageSlot(storageId)
        if (slot != null) {
            result.getOrPut(slot) { linkedSetOf() } += storageId
        } else {
            val groupKey = if (physical == 0) storageId else physical
            unassignedGroups.getOrPut(groupKey) { linkedSetOf() } += storageId
        }
    }
    unassignedGroups.values.forEach { ids ->
        val freeSlot = (1..2).firstOrNull { it !in result } ?: return@forEach
        result[freeSlot] = ids
    }
    return result.mapValues { it.value.toSet() }
}

/** 日期范围只改变优先级，不改变最终全量填充集合。范围完成后自然接回全局新→旧。 */
internal fun prioritizedThumbnailFiles(
    files: List<NikonCamera.FileInfo>,
    range: PhotoDateRange?,
): List<NikonCamera.FileInfo> {
    // Kotlin 的排序稳定：同一拍摄时间保留文件枚举时的相机自然顺序，让 JPG/RAW 配对
    // 继续相邻。不能再用 handle 打破平局，其高位在 Nikon 上含格式特征。
    val ordered = files.sortedByDescending { it.captureDate.orEmpty() }
    if (range == null) return ordered
    val prioritized = ArrayList<NikonCamera.FileInfo>(ordered.size)
    val remaining = ArrayList<NikonCamera.FileInfo>(ordered.size)
    ordered.forEach { file ->
        if (range.containsCaptureDate(file.captureDate)) prioritized += file else remaining += file
    }
    prioritized.addAll(remaining)
    return prioritized
}

/** 单个 PTP StorageID 内由新到旧的 handle 顺序；顺序来自相机原始数组的反序。 */
internal data class StorageHandleOrder(
    val storageId: Int,
    val newestFirstHandles: List<Int>,
)

/**
 * Nikon 返回的单卡 handle 数组在实机上是旧到新，并且天然把同次拍摄的 JPG/RAW、视频
 * 按拍摄顺序交错排列。只反转每张卡，不能再按 handle 数值排序：handle 高位含格式特征，
 * 数值排序会把 MP4/JPG/RAW 拆成大块。跨卡重复 handle 仍按第一张卡出现的位置保留一次。
 */
internal fun newestFirstHandleOrders(
    rawHandlesByStorage: List<Pair<Int, List<Int>>>,
): List<StorageHandleOrder> {
    val seen = HashSet<Int>()
    return rawHandlesByStorage.map { (storageId, rawHandles) ->
        StorageHandleOrder(
            storageId = storageId,
            newestFirstHandles = rawHandles.asReversed().filter { seen.add(it) },
        )
    }
}

private const val HANDLE_RUN_MAX_STEP = 0x4000L
private const val MAX_HANDLE_RUNS_PER_CARD = 64

/**
 * Nikon 多目录卡（实测 Z5 II）按目录 ID 分段返回 handle：段内旧到新，但目录 ID 与拍摄时间无关，
 * 整卡反转会先读到旧目录。去掉最高字节的格式/卡槽标记后，同目录相邻文件只差文件编号（低 14 位），
 * 跨目录会越过整个编号区间。拆段后交给按真实拍摄时间的归并，最新照片与另一张卡的备份副本
 * 才会就近读到。分段异常多说明不是这种编号，保持一段，避免首屏前先读大量分段首项。
 */
internal fun splitNewestFirstHandleRuns(newestFirst: List<Int>): List<List<Int>> {
    if (newestFirst.size < 2) return listOf(newestFirst)
    val runs = ArrayList<List<Int>>()
    var start = 0
    for (index in 1 until newestFirst.size) {
        val step = (newestFirst[index - 1] and 0x00FFFFFF).toLong() - (newestFirst[index] and 0x00FFFFFF)
        if (step !in 0L until HANDLE_RUN_MAX_STEP) {
            runs += newestFirst.subList(start, index)
            start = index
            if (runs.size >= MAX_HANDLE_RUNS_PER_CARD) return listOf(newestFirst)
        }
    }
    runs += newestFirst.subList(start, newestFirst.size)
    return runs
}

/**
 * STA direct browsing cannot ask ObjectInfo for an object's StorageID. Derive the membership from
 * the per-storage GetObjectHandles responses, but only expose the card filter when those responses
 * are unambiguous. A handle returned for two physical slots means the camera ignored/aliased the
 * storage selector; treating every such object as belonging to both cards would be misleading.
 */
internal data class StaDirectStorageLayout(
    val storageIdsByHandle: Map<Int, Set<Int>>,
    val filterStorageIds: List<Int>,
    val crossSlotOverlapCount: Int,
)

internal fun analyzeStaDirectStorageLayout(
    rawHandlesByStorage: List<Pair<Int, List<Int>>>,
): StaDirectStorageLayout {
    val storageIds = rawHandlesByStorage.map { it.first }.distinct().sorted()
    val slotByStorageId = buildMap {
        storageIdsBySlot(storageIds).forEach { (slot, ids) ->
            ids.forEach { storageId -> put(storageId, slot) }
        }
    }
    val observedStorageIds = LinkedHashMap<Int, MutableSet<Int>>()
    rawHandlesByStorage.forEach { (storageId, handles) ->
        handles.forEach { handle ->
            observedStorageIds.getOrPut(handle) { linkedSetOf() } += storageId
        }
    }
    val crossSlotOverlapCount = observedStorageIds.values.count { memberships ->
        memberships.mapNotNull(slotByStorageId::get).distinct().size > 1
    }
    val reliable = crossSlotOverlapCount == 0
    return StaDirectStorageLayout(
        storageIdsByHandle = if (reliable) {
            observedStorageIds.mapValues { (_, ids) -> ids.toSet() }
        } else {
            emptyMap()
        },
        filterStorageIds = if (reliable) storageIds else emptyList(),
        crossSlotOverlapCount = crossSlotOverlapCount,
    )
}

/**
 * 一次相机会话内的整卡枚举快照。大图预览只暂停 ObjectInfo 阶段，关闭后可直接复用
 * 已经取得的每卡 handles；相机会话一旦更换，handle 不再可信，必须重新枚举。
 */
internal data class FileScanHandleSnapshot(
    val sessionToken: Any,
    val storageIds: List<Int>,
    val handleOrders: List<StorageHandleOrder>,
    val handleQueriesSucceeded: Boolean = true,
    /** Only STA direct scans populate this; AP/USB continue to trust ObjectInfo StorageID. */
    val staDirectStorageIdsByHandle: Map<Int, Set<Int>> = emptyMap(),
    /** May be empty when a paired camera returns an ambiguous aggregate catalog for both slots. */
    val filterStorageIds: List<Int> = storageIds,
) {
    // 备份模式下第二张卡的副本会合并进第一条，状态列表不再保留它自己的 handle；单靠
    // existingHandles 无法知道它已读过。快照额外记住真正发布过的 handle，FHD 恢复时
    // 才不会重复读取这些已合并副本。
    private val processedHandles = HashSet<Int>()

    fun belongsTo(sessionToken: Any): Boolean = this.sessionToken === sessionToken

    val totalHandleCount: Int
        get() = handleOrders.sumOf { it.newestFirstHandles.size }

    fun markProcessed(handles: Collection<Int>) {
        synchronized(processedHandles) { processedHandles.addAll(handles) }
    }

    fun remainingAfter(existingHandles: Set<Int>): List<StorageHandleOrder> {
        val skipped = synchronized(processedHandles) {
            HashSet<Int>(existingHandles.size + processedHandles.size).apply {
                addAll(existingHandles)
                addAll(processedHandles)
            }
        }
        return handleOrders.map { order ->
            order.copy(
                newestFirstHandles = order.newestFirstHandles.filterNot { it in skipped }
            )
        }
    }
}

data class CameraState(
    /** 网关特征只表示“值得探测”，不能作为已经连上相机的依据。 */
    val isWifiCandidate: Boolean = false,
    val isConnectedToCamera: Boolean = false,
    val isConnecting: Boolean = false,
    val connectionType: CameraConnectionType? = null,
    /** Persisted user choice for wireless discovery; unknown/legacy preferences fall back to AP. */
    val wirelessMode: WirelessMode = WirelessMode.STA,
    /** True when the active/most recent Wi-Fi session was reached through STA discovery. */
    val isStaConnection: Boolean = false,
    /** Display/retry fallback after process recreation; never evidence of an active transport. */
    val rememberedConnectionMode: CameraConnectionMode? = null,
    val staConnectionStatus: StaConnectionStatus = StaConnectionStatus.IDLE,
    /**
     * Button-only reminder after the pairing result is acknowledged. Some bodies wait for OK
     * once they show pairing success; others do not. This never changes the pairing flow.
     */
    val staPromptCameraOk: Boolean = false,
    val staDiscoveryProgress: String? = null,
    val staConnectionError: String? = null,
    /** PTP DeviceInfo identity for the active session; null when the camera did not report it. */
    val cameraManufacturer: String? = null,
    val cameraModel: String? = null,
    val usbConnectionError: String? = null,
    val wifiConnectionStatus: WifiConnectionStatus = WifiConnectionStatus.IDLE,
    val files: List<NikonCamera.FileInfo> = emptyList(),
    val fileRemovalRevision: Long = 0,
    /** 当前相机已插卡的 PTP StorageID；卡槽映射由 [storageIdsBySlot] 统一解释。 */
    val storageIds: List<Int> = emptyList(),
    val isLoadingFiles: Boolean = false,
    /** 本轮文件枚举是否完整成功；异常/暂停不能被误认为“范围内确实无照片”。 */
    val hasCompletedFileScan: Boolean = false,
    /** Latest camera still, quietly prefetched at FHD for the frame/filter settings demos. */
    val effectPreviewBitmap: Bitmap? = null,
    val effectPreviewFileKey: String? = null,
    val effectPreviewFileName: String? = null,
    /** EXIF belonging to [effectPreviewFileKey], published atomically with the FHD bitmap. */
    val effectPreviewExif: PhotoExif? = null,
    // 当前候选 Wi-Fi 的信号强度（dBm，典型 -30 强 ~ -90 弱）；无候选链路时为 null。
    val wifiRssi: Int? = null
)

/**
 * 从相机文件头（JPEG EXIF）解析的照片参数。所有字段均可为 null——解析不到时静默缺省。
 */
data class PhotoExif(
    val aperture: String?,       // "f/2.8"
    val shutterSpeed: String?,   // "1/250"
    val iso: String?,            // "400"
    val focalLength: String?,    // "50mm"
    val dateTime: String? = null,
    val lensModel: String? = null,
    /** Non-zero exposure compensation intent recorded by the camera, e.g. "+0.7 EV". */
    val exposureCompensation: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeMeters: Double? = null,
    val address: String? = null,
    val orientation: Int? = null,
)

internal fun formatExposureCompensation(value: Float?): String? {
    val ev = value?.takeIf { it.isFinite() } ?: return null
    if (kotlin.math.abs(ev) < 0.05f) return null
    return if (ev > 0f) {
        String.format(java.util.Locale.ROOT, "+%.1f EV", ev)
    } else {
        String.format(java.util.Locale.ROOT, "%.1f EV", ev)
    }
}

data class NewCameraMedia(
    val camera: NikonCamera,
    val files: List<NikonCamera.FileInfo>,
)

class CameraViewModel(application: Application) : AndroidViewModel(application) {
    private val connectionPreferences = application.getSharedPreferences(
        CONNECTION_PREFERENCES,
        Context.MODE_PRIVATE,
    )
    private val staProfileStore = StaCameraProfileStore(
        preferences = connectionPreferences,
        pairingPreferences = application.getSharedPreferences(
            PTPIP_IDENTITY_PREFERENCES,
            Context.MODE_PRIVATE,
        ),
    )
    private val _state = MutableStateFlow(
        CameraState(
            wirelessMode = restoredWirelessMode(
                connectionPreferences.getString(WIRELESS_MODE_PREFERENCE, null),
            ),
            rememberedConnectionMode = restoredConnectionMode(
                connectionPreferences.getString(CONNECTION_MODE_PREFERENCE, null),
            ),
        ),
    )
    val state: StateFlow<CameraState> = _state.asStateFlow()
    private val _recentThumbnailReady = MutableStateFlow(false)
    val recentThumbnailReady: StateFlow<Boolean> = _recentThumbnailReady.asStateFlow()
    // Number of newest actual shooting dates whose thumbnail boundary is complete.
    private val _recentThumbnailReadyDays = MutableStateFlow(0)
    val recentThumbnailReadyDays: StateFlow<Int> = _recentThumbnailReadyDays.asStateFlow()
    private val _thumbnailReadyEvents = MutableSharedFlow<Int>(
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    /** Successful cache publication only; visible missing cells can reload locally without polling. */
    val thumbnailReadyEvents: SharedFlow<Int> = _thumbnailReadyEvents.asSharedFlow()
    private val _newMediaFiles = MutableSharedFlow<NewCameraMedia>(
        extraBufferCapacity = 32,
    )
    /** 本次连接建立可靠基线之后，明确确认由相机新增的照片或视频。 */
    val newMediaFiles: SharedFlow<NewCameraMedia> = _newMediaFiles.asSharedFlow()
    private val _staReconnectRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** User feedback event for the shared STA signal button; automatic retries do not emit it. */
    val staReconnectRequests: SharedFlow<Unit> = _staReconnectRequests.asSharedFlow()

    @Volatile private var camera: NikonCamera? = null
    private var keepaliveJob: Job? = null
    private var watcherJob: Job? = null
    private var eventPollJob: Job? = null
    private data class PendingNewCameraObject(
        var attempts: Int = 0,
        var nextAttemptAtMs: Long,
    )
    private var pendingNewObjectCamera: NikonCamera? = null
    private val pendingNewObjectHandles = LinkedHashMap<Int, PendingNewCameraObject>()
    private val pendingNewObjectWake = Channel<Unit>(Channel.CONFLATED)
    private val handleCatalogWake = Channel<Unit>(Channel.CONFLATED)
    private var handleCatalogRequestedCamera: NikonCamera? = null
    private var handleCatalogStorageCamera: NikonCamera? = null
    private var handleCatalogStorageIds: List<Int> = emptyList()
    private var lastHandleCatalogCheckAtMs = 0L
    private var fileLoadJob: Job? = null
    // 首次连接的整卡 ObjectInfo 枚举可能跨越数秒。进入监看时取消并记住尚未完成，
    // 退出后从已发布的文件继续，避免 GetObjectInfo 与 Live View 取帧争抢相机事务调度器。
    private var fileLoadPending = false
    // ObjectInfo 开始前已经取得的 StorageID + handles 快照。大图预览短暂停顿后，同一
    // NikonCamera 实例可直接继续剩余 handles，不重复向相机请求整卡 handle 列表。
    private var fileScanHandleSnapshot: FileScanHandleSnapshot? = null
    // 每次 loadFiles 都递增；旧扫描即使在阻塞 IO 返回后才观察到取消，也不能覆盖新扫描状态。
    private var fileLoadGeneration = 0L
    // 本次连接已经见过的原始 PTP handles。首次完整 GetObjectHandles 后建立，之后滚动
    // 更新；绑定 NikonCamera 实例，断线重连后旧 handle 不参与任何比较。
    private var knownHandlesCamera: NikonCamera? = null
    private val knownHandles = HashSet<Int>()
    // Contains every successfully decoded raw handle, including the hidden second copy in backup
    // mode. It is session-bound and lets a deletion switch aliases without re-reading metadata.
    private val indexedCameraFiles = LinkedHashMap<Int, NikonCamera.FileInfo>()
    // Maps a secondary backup copy handle to the published primary handle that owns its thumbnail.
    private val backupThumbnailPrimaryByHandle = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    private fun recordBackupThumbnailAliases(file: NikonCamera.FileInfo) {
        if (file.backupCopies.isEmpty()) return
        file.backupCopies.forEach { copy ->
            if (copy.handle != file.handle) backupThumbnailPrimaryByHandle[copy.handle] = file.handle
        }
    }

    private fun rebuildBackupThumbnailAliases(files: List<NikonCamera.FileInfo>) {
        backupThumbnailPrimaryByHandle.clear()
        files.forEach(::recordBackupThumbnailAliases)
    }
    private var usbPermissionJob: Job? = null
    private var usbConnectJob: Job? = null
    private var staDiscoveryJob: Job? = null
    private var staReconnectJob: Job? = null
    private var staReconnectAttempt = 0
    private var staConnectingCamera: NikonCamera? = null
    private var staDiscoveryGeneration = 0L
    private var staLastFailureMessage: String? = null
    private var wirelessModeGeneration = 0L
    private var apConnectingCamera: NikonCamera? = null
    private var wirelessCleanupJob: Job? = null
    private var pendingUsbPermissionDeviceId: Int? = null
    private var usbConnectFailures = 0
    private var usbRetryPaused = false
    @Volatile private var connectionDiscoveryPaused = false
    /** GPS 与相机热点共用 Wi‑Fi 射频；开启 GPS 时只暂停 AP 的自动发现/连接。 */
    @Volatile private var gpsConnectionPaused = application
        .getSharedPreferences("nikon_gps", Context.MODE_PRIVATE)
        .getBoolean("enabled", false)
    private val usbManager = application.getSystemService(Context.USB_SERVICE) as UsbManager
    private var attachedUsbDevice: UsbDevice? = null
    private var activeUsbDeviceId: Int? = null

    // 缩略图内存缓存：按位图字节数限容（约 1/8 可用内存），超限自动淘汰。
    private val thumbnailCache = object : LruCache<Int, ImageBitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt().coerceAtLeast(4 * 1024)
    ) {
        override fun sizeOf(key: Int, value: ImageBitmap): Int = value.width * value.height * 4 / 1024
    }
    // "确认无缩略图/解码失败"的负缓存：滚动回来不再对同一文件重发无谓的 GetThumb。
    // IO 瞬时失败（掉线等）不入内。仅主线程访问（loadThumbnail 及其 async 均跑在主调度器）。
    private val noThumbHandles = HashSet<Int>()
    // 进行中的缩略图请求：格子与长按预览并发请求同一张时共享同一次取图+解码；
    // 最后一个等待者取消时连带取消底层请求，保留"滚出屏幕即剪枝"的行为。仅主线程访问。
    private class InflightThumb(val deferred: Deferred<ImageBitmap?>) { var waiters = 0 }
    private val inflightThumbs = HashMap<Int, InflightThumb>()
    // 后台落盘先于可见格发起时也要共享请求；否则二者会在 remoteThumbGate 两侧各取一次。
    // value 只负责把字节落盘，不解码入内存，完成后由主线程清理。
    private val inflightPrefetches = HashMap<Int, CompletableDeferred<Boolean>>()
    // PTP 命令通道本身严格串行；若整屏可见格子都提前排进统一事务调度器，
    // 后来的交互型 FHD 会被十几个 GetThumb 挡住。这里只允许一个远程缩略图进入
    // PTP 等待队列，其余在外层等待；不降低相机吞吐，却给 FHD 留出插队机会。
    private val remoteThumbGate = Semaphore(1)
    // EXIF 缓存：键为【稳定身份】(文件名+大小+拍摄时间)，与磁盘缩略图缓存同口径——
    // 不用会话级 handle 作键，因 handle 跨会话/换卡会复用，否则重连后同一 handle 会把
    // EXIF 参数缓存。null value = 已尝试但失败（负缓存）。
    private val exifCache = HashMap<String, PhotoExif?>()

    /** EXIF 缓存键：与缩略图磁盘缓存同一稳定身份，跨会话/重连命中同一张照片。 */
    private fun exifKey(file: NikonCamera.FileInfo): String =
        "${file.fileName}_${file.size}_${file.captureDate ?: "0"}"

    // 用于连接清理等需在 viewModelScope 取消后仍完成的一次性 IO。
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // 缩略图按机身稳定身份分目录保存，无容量上限；当前相机完整扫描成功后才同步清理。
    private val thumbnailDiskCache = ThumbnailDiskCache(File(application.cacheDir, "thumbs"))
    private var activeThumbnailDiskCache: ThumbnailDiskCache.CameraCache? = null
    // Retained across a disconnect with the active cache so preserved STA grid items keep using
    // their handle+size keys even while camera == null. Replaced atomically for every new session.
    private var activeThumbnailDiskCacheUsesStaKeys = false
    // 每次成功切入一个相机会话递增，阻止旧会话迟到的磁盘解码结果污染 handle 级内存缓存。
    private var thumbnailCacheSessionGeneration = 0L
    private var staScanThumbnailDiskHits = 0
    private var staScanThumbnailDiskMisses = 0
    private var reportedStaMetadataCamera: NikonCamera? = null
    private val reportedStaMetadataDiagnostics = HashSet<String>()
    // 本轮发生真实写入失败（含磁盘满）后停止后台落盘；换相机/重连时重新尝试。
    private var thumbnailDiskWritesBlocked = false
    private val thumbnailFillQueue = ThumbnailFillQueue()
    private val thumbnailFillWake = Channel<Unit>(Channel.CONFLATED)
    private val newObjectThumbnailRetries = NewObjectThumbnailRetries()
    private var newObjectThumbnailRetryJob: Job? = null
    private var newObjectThumbnailRetryAtMs: Long? = null

    private fun clearNewObjectThumbnailRetries() {
        newObjectThumbnailRetryJob?.cancel()
        newObjectThumbnailRetryJob = null
        newObjectThumbnailRetryAtMs = null
        newObjectThumbnailRetries.clear()
    }

    private fun retryFailedThumbnails() {
        val now = SystemClock.elapsedRealtime()
        thumbnailFillQueue.retryFailed { newObjectThumbnailRetries.canAttempt(it.handle, now) }
    }

    /** One timer for the session; delays never hold the camera gate or delay other thumbnails. */
    private fun scheduleNewObjectThumbnailRetryWake() {
        val next = newObjectThumbnailRetries.nextRetryAtMs()
        if (next == newObjectThumbnailRetryAtMs && newObjectThumbnailRetryJob?.isActive == true) return
        newObjectThumbnailRetryJob?.cancel()
        newObjectThumbnailRetryJob = null
        newObjectThumbnailRetryAtMs = next
        if (next == null) return
        val expectedCamera = camera
        val expectedGeneration = thumbnailCacheSessionGeneration
        newObjectThumbnailRetryJob = viewModelScope.launch {
            delay((next - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
            newObjectThumbnailRetryJob = null
            newObjectThumbnailRetryAtMs = null
            if (camera !== expectedCamera || thumbnailCacheSessionGeneration != expectedGeneration) return@launch
            if (newObjectThumbnailRetries.takeDue(SystemClock.elapsedRealtime()).isNotEmpty()) {
                retryFailedThumbnails()
                thumbnailFillWake.trySend(Unit)
            }
            scheduleNewObjectThumbnailRetryWake()
        }
    }

    private fun deferNewObjectThumbnail(
        file: NikonCamera.FileInfo,
        expectedCamera: NikonCamera?,
        expectedGeneration: Long,
    ): Boolean {
        if (expectedCamera == null || camera !== expectedCamera ||
            thumbnailCacheSessionGeneration != expectedGeneration
        ) return false
        val retryAt = newObjectThumbnailRetries.failed(file.handle, SystemClock.elapsedRealtime()) ?: return false
        noThumbHandles.remove(file.handle)
        thumbnailFillQueue.markFailed(file)
        scheduleNewObjectThumbnailRetryWake()
        thumbnailDiagnostic(file) { "new object retry in ${(retryAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L)}ms" }
        return true
    }

    private fun publishThumbnailReady(handle: Int) {
        val removedDeadline = newObjectThumbnailRetries.remove(handle)
        noThumbHandles.remove(handle)
        thumbnailFillQueue.markSettled(handle)
        if (removedDeadline) scheduleNewObjectThumbnailRetryWake()
        _thumbnailReadyEvents.tryEmit(handle)
    }

    private suspend fun activateThumbnailDiskCache(cam: NikonCamera) {
        if (camera !== cam) return
        if (ThumbnailDiagnostics.enabled) {
            ThumbnailDiagnostics.beginSession(
                "model=${cam.deviceModel} transport=${cam.connectionType} " +
                    "staDirect=${cam.staDirectObjectReadValidated}",
            )
        }
        // handle 只在单次相机会话内唯一。先切断旧会话缓存和共乘请求，再进行磁盘 IO，
        // 避免打开目录的短暂窗口里把新相机 handle 写入旧相机目录。
        inflightThumbs.values.forEach { it.deferred.cancel() }
        inflightThumbs.clear()
        inflightPrefetches.values.forEach { it.cancel() }
        inflightPrefetches.clear()
        clearNewObjectThumbnailRetries()
        thumbnailCacheSessionGeneration++
        thumbnailFillQueue.reset()
        activeThumbnailDiskCache = null
        activeThumbnailDiskCacheUsesStaKeys = false
        val opened = withContext(Dispatchers.IO) {
            thumbnailDiskCache.openCamera(cam.thumbnailCacheIdentity)
        }
        if (camera === cam) {
            activeThumbnailDiskCache = opened
            activeThumbnailDiskCacheUsesStaKeys = cam.staDirectObjectReadValidated
            thumbnailDiskWritesBlocked = false
            if (cam.staDirectObjectReadValidated && reportedStaMetadataCamera !== cam) {
                reportedStaMetadataCamera = cam
                reportedStaMetadataDiagnostics.clear()
            }
            if (cam.staDirectObjectReadValidated && PhotoGenerationProbe.enabled) {
                PhotoGenerationProbe.note(
                    "STA-CACHE",
                    "open directory=${opened.directory.name} entries=${opened.cachedNames().size}",
                )
            }
        }
    }
    private val connectivityManager = application.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    // Discovery stays cold until STA is actually searched. Restoring the selected tab only reads
    // the small connection preference and does not initialize NSD or LAN scanning.
    private val ptpIpDiscovery by lazy(LazyThreadSafetyMode.NONE) {
        PtpIpDiscovery(application.applicationContext)
    }
    @Suppress("DEPRECATION")
    private val wifiManager = application.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    // 会话级 WifiLock：只要连着相机就持有——阻止 Wi-Fi 进省电打盹（打盹的客户端容易被
    // 相机热点踢掉，也是浏览时"容易断"的主要来源）。与 TransferService 传输期的锁互补：
    // 那把只覆盖传输窗口，这把覆盖整个会话；持锁期间用户本就在用相机，功耗可接受。
    private val sessionWifiLock: WifiManager.WifiLock = wifiManager.createWifiLock(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        },
        "ZTransfer:session"
    ).apply { setReferenceCounted(false) }

    private fun acquireSessionWifiLock() {
        try {
            if (!sessionWifiLock.isHeld) sessionWifiLock.acquire()
        } catch (_: Exception) {}
    }

    private fun releaseSessionWifiLock() {
        try {
            if (sessionWifiLock.isHeld) sessionWifiLock.release()
        } catch (_: Exception) {}
    }

    // 当前 Wi-Fi 的 Network 对象：socket 必须绑定到它建连——相机热点没有互联网，
    // 系统常把默认网络留在蜂窝上，不绑定的话连接请求会进蜂窝路由黑洞干等超时。
    @Volatile
    private var wifiNetwork: Network? = null

    // LinkProperties 直接认出的"已在相机网段"：网关随 DHCP 完成即刻由系统推送，
    // 比轮询 dhcpInfo（自身还滞后于 DHCP）早 1~2 秒。与 dhcpInfo 判定取或使用。
    @Volatile
    private var linkSaysCameraWifi = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            wifiNetwork = network
            onWifiChanged()
        }

        override fun onLost(network: Network) {
            if (wifiNetwork == network) {
                wifiNetwork = null
                linkSaysCameraWifi = false
            }
            onWifiChanged()
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            wifiNetwork = network
            onWifiChanged()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            wifiNetwork = network
            linkSaysCameraWifi = linkProperties.routes.any {
                it.gateway?.hostAddress == PtpConstants.CAMERA_IP
            }
            onWifiChanged()
        }
    }

    private val usbPermissionIntent: PendingIntent by lazy {
        PendingIntent.getBroadcast(
            getApplication(),
            0,
            Intent(ACTION_USB_PERMISSION).setPackage(getApplication<Application>().packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    // hasPermission() is the source of truth. Some ROMs omit one of the result
                    // extras, so fall back to the attached PTP device instead of leaving the UI
                    // indefinitely in the attached/connecting presentation.
                    val device = intent.usbDeviceExtra()
                        ?: usbManager.deviceList.values.firstOrNull {
                            UsbPtpConnection.findPtpInterface(it) != null
                        }
                        ?: return
                    if (usbManager.hasPermission(device)) {
                        usbPermissionJob?.cancel()
                        usbPermissionJob = null
                        onUsbDeviceAvailable(device)
                    } else if (intent.hasExtra(UsbManager.EXTRA_PERMISSION_GRANTED) &&
                        !intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    ) {
                        usbPermissionJob?.cancel()
                        usbPermissionJob = null
                        onUsbPermissionUnavailable(device)
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED ->
                    intent.usbDeviceExtra()?.let(::onUsbDeviceAvailable)
                UsbManager.ACTION_USB_DEVICE_DETACHED ->
                    intent.usbDeviceExtra()?.let(::onUsbDeviceDetached)
            }
        }
    }
    private var usbReceiverRegistered = false

    @Suppress("DEPRECATION")
    private fun Intent.usbDeviceExtra(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

    private fun registerUsbReceiver() {
        if (usbReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getApplication<Application>().registerReceiver(
                usbReceiver,
                filter,
                // USB attach/detach and permission completion originate outside this process.
                // The receiver still validates the device class and hasPermission() before use.
                Context.RECEIVER_EXPORTED
            )
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            getApplication<Application>().registerReceiver(usbReceiver, filter)
        }
        usbReceiverRegistered = true
    }

    private fun scanAttachedUsbCamera() {
        usbManager.deviceList.values
            .firstOrNull { UsbPtpConnection.findPtpInterface(it) != null }
            ?.let(::onUsbDeviceAvailable)
    }

    private fun onUsbDeviceAvailable(device: UsbDevice) {
        if (connectionDiscoveryPaused) return
        // Wi-Fi 会话期间忽略 USB 插拔；连接页识别到 PTP 设备后，本次会话锁定为 USB。
        if (_state.value.connectionType == CameraConnectionType.WIFI &&
            _state.value.isConnectedToCamera
        ) return
        if (UsbPtpConnection.findPtpInterface(device) == null) return
        suspendWirelessDiscoveryForUsb()
        val isNewAttachment = attachedUsbDevice?.deviceId != device.deviceId
        if (isNewAttachment) {
            usbConnectFailures = 0
            usbRetryPaused = false
        }
        attachedUsbDevice = device
        _state.update {
            it.copy(
                connectionType = CameraConnectionType.USB,
                usbConnectionError = null,
                isWifiCandidate = false,
                wifiRssi = null,
                wifiConnectionStatus = WifiConnectionStatus.IDLE
            )
        }
        // 模式选定即释放 Wi-Fi 请求；授权等待和失败状态也不能继续占用手机网络。
        releaseWifiNetworkRequest()
        if (usbRetryPaused) return
        if (!usbManager.hasPermission(device)) {
            requestUsbPermission(device)
            return
        }
        usbPermissionJob?.cancel()
        usbPermissionJob = null
        if (pendingUsbPermissionDeviceId == device.deviceId) {
            pendingUsbPermissionDeviceId = null
        }
        connectUsbDevice(device)
    }

    private fun requestUsbPermission(device: UsbDevice) {
        if (connectionDiscoveryPaused) return
        if (pendingUsbPermissionDeviceId == device.deviceId) return
        pendingUsbPermissionDeviceId = device.deviceId
        _state.update {
            it.copy(
                isConnecting = true,
                usbConnectionError = null
            )
        }
        log { "USB_PERMISSION request device=${device.deviceName}" }
        val requested = runCatching {
            usbManager.requestPermission(device, usbPermissionIntent)
        }.onFailure {
            onUsbPermissionUnavailable(device)
        }.isSuccess
        if (!requested) return

        usbPermissionJob?.cancel()
        usbPermissionJob = viewModelScope.launch {
            // 部分 ROM 不可靠地回送授权广播；轮询系统权限状态仅作兜底。
            repeat((USB_PERMISSION_TIMEOUT_MS / USB_PERMISSION_POLL_MS).toInt()) {
                delay(USB_PERMISSION_POLL_MS)
                if (attachedUsbDevice?.deviceId != device.deviceId) return@launch
                if (usbManager.hasPermission(device)) {
                    pendingUsbPermissionDeviceId = null
                    usbPermissionJob = null
                    connectUsbDevice(device)
                    return@launch
                }
            }
            if (attachedUsbDevice?.deviceId == device.deviceId) {
                log { "USB_PERMISSION timeout device=${device.deviceName}" }
                onUsbPermissionUnavailable(device)
            }
        }
    }

    private fun connectUsbDevice(device: UsbDevice) {
        if (connectionDiscoveryPaused) return
        if (_state.value.connectionType == CameraConnectionType.WIFI) return
        if (!usbManager.hasPermission(device)) return
        if (usbRetryPaused) return
        if (_state.value.connectionType == CameraConnectionType.USB &&
            _state.value.isConnectedToCamera && activeUsbDeviceId == device.deviceId
        ) return
        if (usbConnectJob?.isActive == true) return

        usbConnectJob = viewModelScope.launch {
            try {
                if (connectionDiscoveryPaused) return@launch
                _state.update {
                    it.copy(
                        isConnecting = true,
                        usbConnectionError = null,
                        cameraManufacturer = null,
                        cameraModel = null,
                    )
                }
                keepaliveJob?.cancel()
                eventPollJob?.cancel()
                val previous = camera
                camera = null
                fileLoadJob?.cancel()
                previous?.close()
                releaseSessionWifiLock()
                CameraSessionService.stop(getApplication())

                val localizedContext = com.ztransfer.AppLocale.wrap(getApplication())
                val cam = NikonCamera(localizedContext)
                log { "USB_CONNECT begin device=${device.deviceName}" }
                cam.connectUsb(usbManager, device).fold(
                    onSuccess = {
                        if (connectionDiscoveryPaused ||
                            attachedUsbDevice?.deviceId != device.deviceId
                        ) {
                            // OpenSession 完成前设备已变化，旧结果不可再发布。
                            cam.close()
                            val replacementAttached =
                                !connectionDiscoveryPaused && attachedUsbDevice != null
                            _state.update {
                                it.copy(
                                    isConnectedToCamera = false,
                                    isConnecting = replacementAttached
                                )
                            }
                            if (replacementAttached) scheduleUsbReconnect()
                        } else {
                            usbConnectFailures = 0
                            camera = cam
                            activateThumbnailDiskCache(cam)
                            activeUsbDeviceId = device.deviceId
                            rememberConnectionMode(CameraConnectionMode.USB)
                            _state.update {
                                it.copy(
                                    isConnectedToCamera = true,
                                    isConnecting = false,
                                    connectionType = CameraConnectionType.USB,
                                    cameraManufacturer = cam.deviceManufacturer,
                                    cameraModel = cam.deviceModel,
                                    usbConnectionError = null,
                                    wifiRssi = null
                                )
                            }
                            // connectedDevice 前台保活只覆盖无线 PTP 会话。有线连接由物理 USB
                            // 链路维持，不额外常驻“相机已连接”通知。
                            CameraSessionService.stop(getApplication())
                            startKeepalive()
                            loadFiles()
                            startEventPolling()
                        }
                    },
                    onFailure = { error -> handleUsbConnectFailure(device, error) }
                )
            } finally {
                usbConnectJob = null
            }
        }
    }

    private fun handleUsbConnectFailure(device: UsbDevice, error: Throwable) {
        if (connectionDiscoveryPaused) {
            activeUsbDeviceId = null
            _state.update {
                it.copy(
                    isConnectedToCamera = false,
                    isConnecting = false,
                    usbConnectionError = null,
                )
            }
            return
        }
        log { "USB_CONNECT retry: ${error.javaClass.simpleName}: ${error.message}" }
        activeUsbDeviceId = null

        // 拔线导致的 I/O 失败不计入重试，也不能把断开态重新覆盖成“连接中”。
        if (attachedUsbDevice?.deviceId != device.deviceId) {
            val replacementAttached = attachedUsbDevice != null
            _state.update {
                it.copy(
                    isConnectedToCamera = false,
                    isConnecting = replacementAttached,
                    usbConnectionError = null
                )
            }
            if (replacementAttached) scheduleUsbReconnect()
            return
        }

        usbConnectFailures++
        if (usbConnectFailures < USB_CONNECT_MAX_ATTEMPTS) {
            _state.update {
                it.copy(
                    isConnectedToCamera = false,
                    isConnecting = true,
                    usbConnectionError = null
                )
            }
            scheduleUsbReconnect()
            return
        }

        log { "USB_CONNECT paused; waiting for cable reattach" }
        CameraSessionService.stop(getApplication())
        usbRetryPaused = true
        val localized = com.ztransfer.AppLocale.wrap(getApplication())
        _state.update {
            it.copy(
                isConnecting = false,
                usbConnectionError = error.message
                    ?: localized.getString(com.ztransfer.R.string.usb_unknown_error)
            )
        }
        // 线仍物理连接时无法再次获得 attach 事件；暂停并等待实际重新插线，不回退 Wi-Fi。
    }

    private fun scheduleUsbReconnect() {
        viewModelScope.launch {
            delay(RETRY_INTERVAL_MS)
            if (!connectionDiscoveryPaused) attachedUsbDevice?.let(::connectUsbDevice)
        }
    }

    private fun onUsbPermissionUnavailable(device: UsbDevice) {
        if (connectionDiscoveryPaused) return
        usbPermissionJob?.cancel()
        usbPermissionJob = null
        if (pendingUsbPermissionDeviceId == device.deviceId) {
            pendingUsbPermissionDeviceId = null
        }
        usbRetryPaused = true
        CameraSessionService.stop(getApplication())
        _state.update {
            it.copy(
                isConnecting = false,
                usbConnectionError = com.ztransfer.AppLocale.wrap(getApplication()).getString(
                    com.ztransfer.R.string.usb_permission_required
                )
            )
        }
    }

    private fun onUsbDeviceDetached(device: UsbDevice) {
        if (_state.value.connectionType == CameraConnectionType.WIFI &&
            _state.value.isConnectedToCamera
        ) return
        val wasPending = pendingUsbPermissionDeviceId == device.deviceId
        val wasAttached = attachedUsbDevice?.deviceId == device.deviceId
        val wasActive = activeUsbDeviceId == device.deviceId
        if (!wasPending && !wasAttached && !wasActive) return

        if (wasPending) {
            usbPermissionJob?.cancel()
            usbPermissionJob = null
            pendingUsbPermissionDeviceId = null
        }
        if (wasAttached && !wasActive) {
            // The cable can be removed while OpenSession is still running. Cancel that owner
            // so its stale result cannot overwrite the disconnected USB state.
            usbConnectJob?.cancel()
            usbConnectJob = null
        }
        if (wasAttached) attachedUsbDevice = null
        usbRetryPaused = false
        usbConnectFailures = 0
        _state.update {
            it.copy(
                isConnecting = false,
                usbConnectionError = null,
            )
        }
        if (!wasActive) {
            // USB only borrowed the connection page while permission/OpenSession was pending.
            // Release that selection; AP may resume its watcher, while STA remains click-to-scan.
            _state.update {
                it.copy(
                    connectionType = if (it.connectionType == CameraConnectionType.USB) {
                        null
                    } else {
                        it.connectionType
                    },
                )
            }
            resumeApDiscovery()
            return
        }

        activeUsbDeviceId = null
        CameraSessionService.stop(getApplication())
        keepaliveJob?.cancel()
        eventPollJob?.cancel()
        fileLoadJob?.cancel()
        val cam = camera
        camera = null
        _state.update {
            it.copy(
                isConnectedToCamera = false,
                isConnecting = false,
                connectionType = CameraConnectionType.USB,
            )
        }
        cleanupScope.launch { cam?.close() }
    }

    private suspend fun reconnectSelectedTransport() {
        if (connectionDiscoveryPaused) return
        when (_state.value.connectionType) {
            CameraConnectionType.USB -> {
                val usb = attachedUsbDevice
                if (usb != null && usbManager.hasPermission(usb)) connectUsbDevice(usb)
            }
            CameraConnectionType.WIFI -> {
                val reconnectUsingSta = shouldReconnectUsingSta(
                    _state.value.connectionType,
                    _state.value.wirelessMode,
                )
                if (reconnectUsingSta) startStaDiscovery(reconnect = true) else connectToCameraWithRetry()
            }
            null -> {
                val usb = attachedUsbDevice
                if (usb != null && usbManager.hasPermission(usb)) {
                    connectUsbDevice(usb)
                } else {
                    when (_state.value.wirelessMode) {
                        WirelessMode.AP -> connectToCameraWithRetry()
                        WirelessMode.STA -> startStaDiscovery(reconnect = true)
                    }
                }
            }
        }
    }

    // "是否有任务在传输"（含等待中）——后台缩略图填充的开关之一，由 UI 层喂入
    //（TransferViewModel 与本 VM 相互独立，经 MainScreen 桥接）。
    private val transfersBusyFlow = MutableStateFlow(false)
    private val thumbnailPriorityRangeFlow = MutableStateFlow<PhotoDateRange?>(null)
    private val thumbnailLoadingDaysFlow = MutableStateFlow(0)
    val appliedPhotoLoadingDays: StateFlow<Int> = thumbnailLoadingDaysFlow.asStateFlow()
    /** Set when the initial catalog stopped at the selected newest-day boundary. */
    private var photoRangeScanStopped = false

    fun setTransfersBusy(busy: Boolean) {
        transfersBusyFlow.value = busy
    }

    fun setThumbnailPriorityRange(range: PhotoDateRange?) {
        thumbnailPriorityRangeFlow.value = range
    }

    /** Limits background thumbnail work to the newest actual shooting days. */
    fun setThumbnailLoadingDays(days: Int) {
        val previous = thumbnailLoadingDaysFlow.value
        val normalized = PhotoLoadingRange.entries.firstOrNull { it.days == days }?.days
            ?: PhotoLoadingRange.ALL.days
        thumbnailLoadingDaysFlow.value = normalized
        thumbnailFillQueue.updateLoadingRange(newestCaptureDaysRange(state.value.files, normalized))
        thumbnailFillWake.trySend(Unit)
        // A previous bounded scan keeps its unprocessed handles in the session snapshot. When
        // the user widens the range, resume that snapshot instead of enumerating the camera again.
        val widened = previous != 0 && (normalized == 0 || normalized > previous)
        if (normalized != previous && widened && photoRangeScanStopped &&
            state.value.isConnectedToCamera && state.value.hasCompletedFileScan
        ) {
            val snapshot = fileScanHandleSnapshot
            if (snapshot != null) {
                loadFiles(
                    preserveExisting = true,
                    resumeSnapshot = snapshot,
                )
            } else {
                // A deletion/catalog-sync can invalidate the partial snapshot. Re-enumerate
                // handles while preserving the visible files instead of losing the old tail.
                loadFiles(preserveExisting = true, detectNewHandles = true)
            }
        }
    }

    // 遥控页活跃期间同样完全停止填充：监看取帧是连续流量，填充的 GetThumb 会与
    // 参数加载/取帧争抢相机事务调度器（表现为进页要等半天、帧率骤降）。与"传输中停止"
    // 同一哲学——前台交互独占通道；退出遥控页自动恢复。
    private val remoteActiveFlow = MutableStateFlow(false)
    private val remoteActivity = RemoteActivityTracker(::setRemoteActive)

    /** Screen and camera-session cleanup own separate holds; only the last release resumes IO. */
    internal fun acquireRemoteActivity(): java.io.Closeable = remoteActivity.acquire()

    private fun isFileScanPaused(): Boolean =
        remoteActiveFlow.value || fhdActiveFlow.value

    private fun setRemoteActive(active: Boolean) {
        val wasActive = remoteActiveFlow.value
        remoteActiveFlow.value = active
        if (active) {
            if (fileLoadJob?.isActive == true) {
                log { "FILE_SCAN pause for remote loaded=${_state.value.files.size}" }
            }
            fileLoadJob?.cancel()
        } else if (wasActive) {
            if (_state.value.isConnectedToCamera) {
                log { "FILE_SCAN refresh after remote loaded=${_state.value.files.size}" }
                // 监看期间完全不处理文件事件；退出后用连接级 knownHandles 一次性补差。
                // FHD may already be open: loadFiles records pending and invalidates the stale
                // snapshot without sending commands until that preview also releases the camera.
                loadFiles(preserveExisting = true, detectNewHandles = true)
            }
        }
    }

    // FHD 长按预览活跃期间暂停后台缩略图填充：FHD 取图比缩略图慢得多（1-3s vs 100ms），
    // 持续填充的 GetThumb 排队会把 FHD 请求憋在 相机事务调度器 队列后面、用户感知加载慢。
    // 与 remoteActive 同机制——前台交互独占通道；退出预览自动恢复。
    private val fhdActiveFlow = MutableStateFlow(false)
    private val previewActivity = RemoteActivityTracker(::setFhdActive)

    internal fun acquirePreviewActivity(): java.io.Closeable = previewActivity.acquire()

    // Separate from interactive FHD preview: while this one-shot request runs, the thumbnail
    // sweep yields the PTP channel, but opening/closing the full-screen preview cannot clobber it.
    private val effectPreviewActiveFlow = MutableStateFlow(false)
    private val effectPreviewDemandedFlow = MutableStateFlow(false)
    private var effectPreviewAttemptKey: String? = null
    private var effectPreviewLoadingKey: String? = null

    private fun setFhdActive(active: Boolean) {
        val wasActive = fhdActiveFlow.value
        fhdActiveFlow.value = active
        if (active) {
            if (fileLoadJob?.isActive == true) {
                log { "FILE_SCAN pause for FHD loaded=${_state.value.files.size}" }
            }
            // streamFileInfo 在每条 ObjectInfo 前检查取消；若当前事务已开始，只让这一条收尾。
            fileLoadJob?.cancel()
        } else if (wasActive && fileLoadPending && _state.value.isConnectedToCamera &&
            !remoteActiveFlow.value
        ) {
            val cam = camera
            val snapshot = cam?.let { current ->
                fileScanHandleSnapshot?.takeIf { it.belongsTo(current) }
            }
            if (snapshot != null) {
                log {
                    "FILE_SCAN resume after FHD from handle snapshot " +
                        "loaded=${_state.value.files.size} handles=${snapshot.totalHandleCount}"
                }
                loadFiles(preserveExisting = true, resumeSnapshot = snapshot)
            } else {
                // 监看退页或重连可能使快照失效；重新枚举并补差，保留已显示的列表。
                log { "FILE_SCAN resume after FHD with fresh handles" }
                loadFiles(preserveExisting = true, detectNewHandles = true)
            }
        }
    }

    /**
     * 用户即将打开照片效果页：先同步发布内存中的真实缩略图，再让同一张照片的 FHD
     * 预取跳过后台静置等待。它仍然服从传输和监看的高优先级，不会抢占这些前台任务。
     */
    fun requestEffectPreview() {
        // 设置弹窗可能早于首批文件出现；先记住需求，文件出现后自动继续。
        effectPreviewDemandedFlow.value = true
        val latest = latestEffectPreviewFile(_state.value.files) ?: return
        val key = effectPreviewKey(latest)
        if (_state.value.effectPreviewFileKey != key) {
            thumbnailCache.get(latest.handle)?.asAndroidBitmap()?.let { thumbnail ->
                _state.update {
                    it.copy(
                        effectPreviewBitmap = thumbnail,
                        // 缩略图只是立即可见的真实占位；null 保证后续仍会升级为 FHD。
                        effectPreviewFileKey = null,
                        effectPreviewFileName = latest.fileName,
                        effectPreviewExif = null,
                    )
                }
            }
        }
    }

    init {
        viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            state.collect { current ->
                com.ztransfer.frame.PhotoFrameLocationResolver.apBlocked.value =
                    current.connectionType != CameraConnectionType.USB && current.wirelessMode == WirelessMode.AP
            }
        }
        registerUsbReceiver()
        scanAttachedUsbCamera()
        if (!gpsConnectionPaused &&
            _state.value.connectionType != CameraConnectionType.USB &&
            _state.value.wirelessMode == WirelessMode.AP
        ) {
            registerNetworkCallback()
            startConnectionWatcher()
        }
        // 启动时只清理超过 90 天未连接的相机目录和遗留临时文件，不设容量上限。
        viewModelScope.launch(Dispatchers.IO) {
            val result = thumbnailDiskCache.cleanupExpiredCameraCaches()
            log {
                "THUMB_CACHE startup-clean expiredCameras=${result.expiredCameraDirectories} " +
                    "temp=${result.staleTemporaryFiles} legacy=${result.expiredLegacyFiles}"
            }
        }
        startThumbnailFill()
        startEffectPreviewPrefetch()
        startNewObjectResolver()
        // STA 的首次检测只由“连接相机”按钮对应的 discoverStaCamera() 触发。
    }

    /**
     * 后台缩略图填充：与连接同生共死，【不依赖任何页面】——用户停在队列页/设置里
     * 照常推进。文件扫描期间，每批文件自己的缩略图由扫描流水线负责；完整列表完成后，
     * 本任务再按拍摄时间从新到旧补漏和重试。这样不会有两套后台任务争抢相机通道。
     * 传输、监看、交互式 FHD 和效果预览仍会立即取消填充并独占通道。
     */
    private fun startThumbnailFill() {
        // 日期范围变化只重排尚未处理的队列。当前 GetThumb 完成后再采用新顺序。
        viewModelScope.launch {
            thumbnailPriorityRangeFlow.collect { range ->
                thumbnailFillQueue.updatePriorityRange(range)
                retryFailedThumbnails()
                thumbnailFillWake.trySend(Unit)
            }
        }
        viewModelScope.launch {
            val foregroundBlocked = combine(
                transfersBusyFlow,
                remoteActiveFlow,
                fhdActiveFlow,
                effectPreviewActiveFlow,
            ) { busy, remote, fhd, effectPreview -> busy || remote || fhd || effectPreview }
            combine(
                foregroundBlocked,
                state.map { it.isConnectedToCamera to it.hasCompletedFileScan }
                    .distinctUntilChanged(),
            ) { blocked, connectionAndScan -> blocked to connectionAndScan }
                .collectLatest { (blocked, connectionAndScan) ->
                val (connected, scanComplete) = connectionAndScan
                if (!connected) clearNewObjectThumbnailRetries()
                if (blocked || !connected || !scanComplete) return@collectLatest
                val expectedCacheGeneration = thumbnailCacheSessionGeneration
                val expectedQueueRevision = thumbnailFillQueue.revision
                thumbnailFillQueue.seed(
                    state.value.files,
                    thumbnailPriorityRangeFlow.value,
                    newestCaptureDaysRange(state.value.files, thumbnailLoadingDaysFlow.value),
                )
                retryFailedThumbnails()
                log { "THUMB_FILL resume pending=${thumbnailFillQueue.pendingCount}" }
                var loaded = 0
                while (currentCoroutineContext().isActive) {
                    val file = thumbnailFillQueue.poll()
                    if (file == null) {
                        thumbnailFillWake.receive()
                        retryFailedThumbnails()
                        continue
                    }
                    if (thumbnailDiskWritesBlocked) {
                        thumbnailFillQueue.returnToFront(file, expectedQueueRevision)
                        log { "THUMB_FILL stop: disk writes unavailable, loaded=$loaded" }
                        return@collectLatest
                    }
                    if (!state.value.isConnectedToCamera ||
                        thumbnailCacheSessionGeneration != expectedCacheGeneration
                    ) {
                        return@collectLatest
                    }
                    try {
                        if (prefetchThumbnail(file)) {
                            thumbnailFillQueue.markSettled(file.handle)
                            loaded++
                        } else {
                            thumbnailFillQueue.markFailed(file)
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        // 前台任务只暂停队列；同一相机会话恢复后从当前照片继续。
                        if (thumbnailCacheSessionGeneration == expectedCacheGeneration) {
                            thumbnailFillQueue.returnToFront(file, expectedQueueRevision)
                        }
                        throw e
                    } catch (e: Exception) {
                        // 单张瞬时失败等待下一次真实唤醒再试，绝不在空闲循环中原地重试。
                        thumbnailFillQueue.markFailed(file)
                        log { "THUMB_FILL item failed handle=${file.handle}: $e" }
                    }
                }
            }
        }
    }

    /**
     * 首次打开设置弹窗后，按需获取最新照片的一张 FHD 和 EXIF，供边框/滤镜页直接展示。
     * 连接和文件扫描阶段不会自行启动；如果设置打开得早于首批文件，则需求会保留到
     * latestStillFlow 首次有值。传输、遥控和交互式 FHD 活跃时继续等待，不争抢通道。
     */
    private fun startEffectPreviewPrefetch() {
        viewModelScope.launch {
            // 文件从新到旧发布，第一批通常已经包含最新照片。只观察候选身份而不是整个
            // files 列表，后续枚举批次就不会反复取消同一张照片的静置等待和 FHD 请求。
            val latestStillFlow = state
                // 电量、连接和预览状态变化时文件未变，无需重新遍历整份照片目录。
                .map { it.files }
                .distinctUntilChanged()
                .map(::latestEffectPreviewFile)
                .distinctUntilChanged { previous, next ->
                    previous?.let(::effectPreviewKey) == next?.let(::effectPreviewKey)
                }
            combine(
                latestStillFlow,
                transfersBusyFlow,
                remoteActiveFlow,
                fhdActiveFlow,
                effectPreviewDemandedFlow,
            ) { latest, busy, remote, fhd, demanded ->
                Quint(latest, busy, remote, fhd, demanded)
            }.collectLatest { (latest, busy, remote, fhd, demanded) ->
                latest ?: return@collectLatest
                if (!demanded || busy || remote || fhd) return@collectLatest
                val key = effectPreviewKey(latest)
                if (_state.value.effectPreviewFileKey == key || effectPreviewAttemptKey == key) {
                    effectPreviewDemandedFlow.value = false
                    return@collectLatest
                }

                if (transfersBusyFlow.value || remoteActiveFlow.value || fhdActiveFlow.value ||
                    !_state.value.isConnectedToCamera ||
                    effectPreviewKey(
                        latestEffectPreviewFile(_state.value.files) ?: return@collectLatest
                    ) != key
                ) {
                    return@collectLatest
                }

                effectPreviewActiveFlow.value = true
                effectPreviewLoadingKey = key
                try {
                    val bitmap = loadFhdBitmap(
                        latest,
                        Bitmap.Config.ARGB_8888,
                        honorExifOrientation = true,
                        maxLongEdge = EFFECT_PREVIEW_SOURCE_EDGE,
                        retryDeviceBusy = true,
                    )
                    if (bitmap == null) {
                        // A real unsupported/null response is one completed attempt.
                        effectPreviewAttemptKey = key
                        effectPreviewDemandedFlow.value = false
                        return@collectLatest
                    }
                    // Fetch EXIF only after the FHD succeeds. If a foreground task cancels this
                    // step, do not latch the attempt: the same photo can retry when IO is idle.
                    // Keep camera-header prefetch local; place lookup is opt-in during rendering.
                    val exif = loadExif(latest)
                    effectPreviewAttemptKey = key
                    if (_state.value.isConnectedToCamera &&
                        effectPreviewKey(
                            latestEffectPreviewFile(_state.value.files) ?: return@collectLatest
                        ) == key
                    ) {
                        _state.update {
                            it.copy(
                                effectPreviewBitmap = bitmap,
                                effectPreviewFileKey = key,
                                effectPreviewFileName = latest.fileName,
                                effectPreviewExif = exif,
                            )
                        }
                        log {
                            "EFFECT_PREVIEW ready handle=${latest.handle} " +
                                "${bitmap.width}x${bitmap.height}"
                        }
                    }
                    // 先原子发布 FHD + EXIF，再结束需求；否则 collectLatest 可能先取消本块。
                    effectPreviewDemandedFlow.value = false
                } finally {
                    effectPreviewLoadingKey = null
                    effectPreviewActiveFlow.value = false
                }
            }
        }
    }

    private fun effectPreviewKey(file: NikonCamera.FileInfo): String =
        "${file.handle}|${file.fileName}|${file.size}|${file.captureDate.orEmpty()}"

    /** Temporarily disables every automatic camera-discovery entry point. */
    fun setConnectionDiscoveryPaused(paused: Boolean) {
        if (connectionDiscoveryPaused == paused) return
        connectionDiscoveryPaused = paused
        if (paused) {
            if (staDiscoveryJob?.isActive == true || staReconnectJob?.isActive == true) {
                cancelStaDiscoveryInternal()
            }
            watcherJob?.cancel()
            watcherJob = null
            wirelessModeGeneration++
            apConnectingCamera?.let(::closePendingWirelessCamera)
            apConnectingCamera = null
            usbPermissionJob?.cancel()
            usbPermissionJob = null
            pendingUsbPermissionDeviceId = null
            if (!_state.value.isConnectedToCamera) {
                _state.update { it.copy(isConnecting = false) }
                if (wifiHeld) releaseWifiNetworkRequest()
            }
            log { "CONNECTION_DISCOVERY paused for local photo workspace" }
            return
        }

        if (_state.value.connectionType != CameraConnectionType.USB &&
            _state.value.wirelessMode == WirelessMode.AP
        ) {
            registerNetworkCallback()
            startConnectionWatcher()
        }
        if (!_state.value.isConnectedToCamera) {
            scanAttachedUsbCamera()
            if (_state.value.connectionType != CameraConnectionType.USB &&
                _state.value.wirelessMode == WirelessMode.AP
            ) onWifiChanged()
            if (_state.value.connectionType != CameraConnectionType.USB &&
                _state.value.wirelessMode == WirelessMode.STA &&
                _state.value.isStaConnection
            ) startStaDiscovery(reconnect = true)
        }
        log { "CONNECTION_DISCOVERY resumed after local photo workspace" }
    }

    /** GPS 开启期间暂停 AP 热点的自动扫描/握手，关闭后复用原有发现链路恢复。 */
    fun setGpsConnectionPaused(paused: Boolean) {
        if (gpsConnectionPaused == paused) return
        gpsConnectionPaused = paused
        if (paused) {
            if (_state.value.wirelessMode == WirelessMode.AP) {
                watcherJob?.cancel()
                watcherJob = null
                wirelessModeGeneration++
                apConnectingCamera?.let(::closePendingWirelessCamera)
                apConnectingCamera = null
                if (!_state.value.isConnectedToCamera) {
                    _state.update { it.copy(isConnecting = false) }
                    if (wifiHeld) releaseWifiNetworkRequest()
                }
            }
            log { "AP_DISCOVERY paused for GPS" }
        } else {
            if (_state.value.wirelessMode == WirelessMode.AP &&
                !_state.value.isConnectedToCamera
            ) {
                resumeApDiscovery()
            }
            log { "AP_DISCOVERY resumed after GPS" }
        }
    }

    /**
     * 连接看护：只要未连上相机，就周期性检测手机是否进入候选网段，一旦命中就立即发起连接。
     * 作为系统网络回调的兜底——部分机型回调触发晚或不稳定（DHCP 时序），此循环保证"手机一进
     * 相机 Wi-Fi 就连上"。isNikonWifi() 仅读本地 DHCP 网关，开销极小；网关命中仅表示值得
     * 探测，真正身份仍以 PTP/IP 握手为准，避免把同为 192.168.1.1 的普通路由器当成相机。
     */
    private fun suspendWirelessDiscoveryForUsb() {
        wirelessModeGeneration++
        watcherJob?.cancel()
        watcherJob = null
        apConnectingCamera?.let(::closePendingWirelessCamera)
        apConnectingCamera = null
        if (staDiscoveryJob?.isActive == true || staReconnectJob?.isActive == true) {
            cancelStaDiscoveryInternal()
        }
    }

    private fun resumeApDiscovery() {
        if (connectionDiscoveryPaused || gpsConnectionPaused || purchaseHold || _state.value.isConnectedToCamera ||
            _state.value.connectionType == CameraConnectionType.USB ||
            _state.value.wirelessMode != WirelessMode.AP
        ) return
        registerNetworkCallback()
        startConnectionWatcher()
        onWifiChanged()
    }

    private fun closePendingWirelessCamera(candidate: NikonCamera) {
        val previousCleanup = wirelessCleanupJob
        wirelessCleanupJob = cleanupScope.launch {
            previousCleanup?.join()
            candidate.close()
        }
    }

    private fun abortPendingStaCamera(candidate: NikonCamera) {
        val previousCleanup = wirelessCleanupJob
        wirelessCleanupJob = cleanupScope.launch {
            // A blocked handshake does not own the normal request gate yet. Close its transport
            // directly instead of sending CloseSession concurrently with its pending response.
            candidate.abortStaConnectionAttempt()
            previousCleanup?.join()
        }
    }

    private fun startConnectionWatcher() {
        if (connectionDiscoveryPaused || gpsConnectionPaused || _state.value.wirelessMode != WirelessMode.AP) {
            watcherJob?.cancel()
            watcherJob = null
            return
        }
        if (watcherJob?.isActive == true) return
        watcherJob = viewModelScope.launch {
            while (isActive) {
                if (connectionDiscoveryPaused || gpsConnectionPaused) break
                if (_state.value.wirelessMode != WirelessMode.AP) break
                if (_state.value.connectionType == CameraConnectionType.USB) {
                    delay(WATCH_INTERVAL_MS)
                    continue
                }
                // dhcpInfo/connectionInfo 是 Binder IPC，放 IO 线程，不在主线程高频抖动。
                val (onNikonWifi, rssi) = withContext(Dispatchers.IO) {
                    val loopback = CameraEndpointOverride.hostOrNull() != null
                    val on = loopback || linkSaysCameraWifi || isNikonWifi()
                    on to (if (on && !loopback) readRssi() else null)
                }
                // 顺带纠正 Wi-Fi 状态与信号强度，避免回调漏报导致 UI 显示滞后。
                if (_state.value.isWifiCandidate != onNikonWifi || _state.value.wifiRssi != rssi) {
                    updateWifiCandidate(onNikonWifi, rssi)
                }
                // 同 onWifiChanged：只负责"在相机 Wi-Fi 上就连上"，绝不主动断开，避免误断打断传输。
                // 购买挂起期间(purchaseHold)不重连:此时是我们自己主动断的，接回去热点就关不掉了。
                if (onNikonWifi && !gpsConnectionPaused && !purchaseHold &&
                    !_state.value.isConnectedToCamera && !_state.value.isConnecting
                ) {
                    connectToCameraWithRetry()
                }
                delay(WATCH_INTERVAL_MS)
            }
        }
    }

    private var wifiHeld = false

    private fun registerNetworkCallback() {
        if (connectionDiscoveryPaused || gpsConnectionPaused) return
        if (_state.value.connectionType == CameraConnectionType.USB) return
        if (_state.value.wirelessMode != WirelessMode.AP) return
        // Debug 内置相机使用进程内回环端点，不依赖 Wi-Fi；Release 实现恒返回 null。
        if (CameraEndpointOverride.hostOrNull() != null) return
        if (wifiHeld) return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        // requestNetwork 而非被动 registerNetworkCallback：向系统声明"本应用需要 Wi-Fi"。
        // 相机热点无互联网，部分厂商系统会把它自动切走/压后；存在活跃请求时系统会保持
        // 连接，且 LinkProperties 等回调推送更及时。个别 ROM 抛异常则退回纯监听。
        try {
            connectivityManager.requestNetwork(request, networkCallback)
        } catch (_: Exception) {
            connectivityManager.registerNetworkCallback(request, networkCallback)
        }
        wifiHeld = true
    }

    private fun releaseWifiNetworkRequest() {
        if (wifiHeld) {
            runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
            wifiHeld = false
        }
        wifiNetwork = null
        linkSaysCameraWifi = false
        _state.update {
            it.copy(
                isWifiCandidate = false,
                wifiRssi = null,
                wifiConnectionStatus = WifiConnectionStatus.IDLE
            )
        }
    }

    // 购买挂起:为 true 期间禁止一切自动重连(watcher / onWifiChanged / 重试循环)。
    // 只松开 requestNetwork 不够——心跳仍连着相机,相机不会关热点,手机也切不走;
    // 且 watcher 只要看到还在相机网段就会立刻把刚断开的会话连回去。
    @Volatile private var purchaseHold = false

    /**
     * 购买期间临时断开相机([hold]=false),买完再握回来([hold]=true)。
     *
     * 付款要外网(下单、微信付款都走默认网络),而相机热点没有外网。松手要做三件事,缺一不可:
     * 1. 挂起自动重连(purchaseHold)——否则 watcher 下一拍就把连接接回去;
     * 2. 主动关闭 PTP 会话(发 CloseSession + 关 socket)——相机看到客户端断开才会关掉
     *    自己的 Wi-Fi 热点;光撤 requestNetwork,socket 连着、心跳还在,热点永远不关;
     * 3. 撤销 requestNetwork 占用——系统才会把默认网络从没外网的热点切回蜂窝。
     *    顺序上先发 CloseSession 再撤占用(CloseSession 本身要走相机 Wi-Fi 才送得到)。
     * 买完重新握住:恢复占用、放开重连,watcher/onWifiChanged 沿既有路径自动接管。
     */
    fun holdCameraWifi(hold: Boolean) {
        if (_state.value.connectionType == CameraConnectionType.USB) {
            // USB/PTP does not occupy the phone's default network; keep it connected while paying.
            purchaseHold = false
            return
        }
        if (_state.value.wirelessMode == WirelessMode.STA) {
            // STA uses a phone hotspot or shared LAN and does not reserve the camera's no-internet
            // SoftAP network. Keep the PTP session alive; payment/update traffic can use the
            // system's validated default network independently.
            purchaseHold = false
            return
        }
        purchaseHold = !hold
        if (hold) {
            registerNetworkCallback()
            return
        }
        CameraSessionService.stop(getApplication())
        keepaliveJob?.cancel()
        eventPollJob?.cancel()
        releaseSessionWifiLock()
        fileLoadJob?.cancel()
        val cam = camera
        camera = null
        _state.update {
            it.copy(
                isConnectedToCamera = false,
                isConnecting = false,
                wifiConnectionStatus = WifiConnectionStatus.IDLE
            )
        }
        viewModelScope.launch {
            cam?.close()   // 先发 CloseSession(需相机网络在),再松开对该网络的占用
            // 弹窗若在 close 完成前已关闭(hold 已握回),占用保持不动,避免撤掉刚握回的回调。
            if (purchaseHold && wifiHeld) {
                runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
                wifiHeld = false
                // 注销后系统不再推送 onLost,主动清掉链路缓存——否则残留"仍在相机网段"
                // 的旧值,买完握回后重试循环会绑着已死的 Network 空转到用户真正回连为止。
                wifiNetwork = null
                linkSaysCameraWifi = false
            }
        }
    }

    private fun onWifiChanged() {
        if (connectionDiscoveryPaused || gpsConnectionPaused) return
        if (_state.value.wirelessMode != WirelessMode.AP) return
        if (_state.value.connectionType == CameraConnectionType.USB) return
        viewModelScope.launch {
            if (connectionDiscoveryPaused || gpsConnectionPaused) return@launch
            if (_state.value.wirelessMode != WirelessMode.AP) return@launch
            val loopback = CameraEndpointOverride.hostOrNull() != null
            val onNikonWifi = loopback || linkSaysCameraWifi || checkNikonWifi()
            val rssi = if (onNikonWifi && !loopback) {
                withContext(Dispatchers.IO) { readRssi() }
            } else {
                null
            }
            if (_state.value.wirelessMode != WirelessMode.AP) return@launch
            updateWifiCandidate(onNikonWifi, rssi)

            // 只在"已在相机 Wi-Fi 但尚未连上相机"时发起连接。
            // 绝不因 isNikonWifi()==false 主动断开：该判断依赖 dhcpInfo 网关，运行中可能瞬时误报，
            // 一旦在传输途中误断会不断打断并重传文件，速度暴跌。真正掉线由下载失败/心跳自然发现。
            // 购买挂起期间(purchaseHold)不重连,理由见 startConnectionWatcher。
            if (onNikonWifi && !purchaseHold && !_state.value.isConnectedToCamera && !_state.value.isConnecting) {
                connectToCameraWithRetry()
            }
        }
    }

    /** Debug 入口主动开启进程内模拟相机；Release 源集返回 false，因此不会改变正式连接流程。 */
    fun connectDebugSimulator() {
        selectApMode()
        viewModelScope.launch {
            if (connectionDiscoveryPaused || gpsConnectionPaused) return@launch
            if (_state.value.wirelessMode != WirelessMode.AP) return@launch
            if (_state.value.isConnectedToCamera || _state.value.isConnecting) return@launch
            val enabled = withContext(Dispatchers.IO) {
                CameraEndpointOverride.enableSimulator(getApplication())
            }
            if (!enabled || _state.value.isConnectedToCamera || _state.value.isConnecting) return@launch
            updateWifiCandidate(candidate = true, rssi = null)
            connectToCameraWithRetry()
        }
    }

    /** Selects the legacy camera-hosted hotspot path and resumes only its discovery machinery. */
    fun selectApMode() {
        val current = _state.value
        if (current.isConnectedToCamera || current.connectionType == CameraConnectionType.USB) return
        com.ztransfer.frame.PhotoFrameLocationResolver.apBlocked.value = true
        persistWirelessMode(WirelessMode.AP)
        if (current.wirelessMode == WirelessMode.AP) {
            resumeApDiscovery()
            return
        }

        cancelStaDiscoveryInternal()
        wirelessModeGeneration++
        _state.update {
            it.copy(
                wirelessMode = WirelessMode.AP,
                isStaConnection = false,
                isConnecting = false,
                connectionType = null,
                staConnectionStatus = StaConnectionStatus.IDLE,
                staPromptCameraOk = false,
                staDiscoveryProgress = null,
                staConnectionError = null,
                wifiConnectionStatus = WifiConnectionStatus.IDLE,
            )
        }
        resumeApDiscovery()
    }

    /** Selects STA/LAN without starting a scan; used before sending the user to hotspot settings. */
    fun selectStaMode() {
        val current = _state.value
        if (current.isConnectedToCamera || current.connectionType == CameraConnectionType.USB) return
        persistWirelessMode(WirelessMode.STA)
        if (current.wirelessMode == WirelessMode.STA) return

        wirelessModeGeneration++
        watcherJob?.cancel()
        watcherJob = null
        apConnectingCamera?.let(::closePendingWirelessCamera)
        apConnectingCamera = null
        if (wifiHeld) releaseWifiNetworkRequest()
        _state.update {
            it.copy(
                wirelessMode = WirelessMode.STA,
                isConnecting = false,
                connectionType = null,
                isWifiCandidate = false,
                wifiRssi = null,
                wifiConnectionStatus = WifiConnectionStatus.IDLE,
                staConnectionStatus = StaConnectionStatus.IDLE,
                staPromptCameraOk = false,
                staDiscoveryProgress = null,
                staConnectionError = null,
            )
        }
    }

    private fun rememberConnectionMode(mode: CameraConnectionMode) {
        connectionPreferences.edit().putString(CONNECTION_MODE_PREFERENCE, mode.name).apply()
        _state.update { it.copy(rememberedConnectionMode = mode) }
    }

    private fun persistWirelessMode(mode: WirelessMode) {
        // An explicit selection supersedes a previous session, including a restored USB session.
        rememberConnectionMode(if (mode == WirelessMode.STA) CameraConnectionMode.STA else CameraConnectionMode.AP)
        connectionPreferences.edit()
            .putString(WIRELESS_MODE_PREFERENCE, mode.name)
            .apply()
    }

    private fun hasReusableStaProfile(): Boolean = staProfileStore.hasAnyReusableProfile()

    private fun rememberStaCameraProfile(
        camera: NikonCamera,
        ip: String,
        identity: StaInitiatorIdentity = StaInitiatorIdentity.PAIRED_COMPUTER,
    ) {
        staProfileStore.rememberConnection(
            responderGuid = camera.staResponderGuid,
            ip = ip,
            identity = identity,
            deviceModel = camera.deviceModel,
        )
    }

    /** Starts the explicit STA/LAN camera search shown by the Wi-Fi card's STA tab. */
    fun discoverStaCamera() {
        staReconnectAttempt = 0
        staReconnectJob?.cancel()
        staReconnectJob = null
        startStaDiscovery(reconnect = false)
    }

    /** Clears this installation's shared STA identity so every camera can be paired from scratch. */
    fun resetStaPairing() {
        if (_state.value.isConnectedToCamera) return
        cancelStaDiscoveryInternal()
        staReconnectAttempt = 0
        staLastFailureMessage = null
        staProfileStore.resetPairing()
    }

    fun pairedStaCameraCount(): Int = staProfileStore.pairedCameraCount()

    fun pairedStaCameraModels(): List<String> = staProfileStore.pairedCameraModels()

    /** Retries a disconnected STA session now without duplicating an active discovery. */
    fun retryStaConnection() {
        val current = _state.value
        if (connectionDiscoveryPaused || purchaseHold ||
            !current.canRetryStaConnection
        ) return

        // The shared signal button exists on the files, queue and monitor pages. A retry may
        // already be active; still acknowledge the tap, but never start a duplicate discovery.
        _staReconnectRequests.tryEmit(Unit)
        if (staDiscoveryJob?.isActive == true) return

        staReconnectJob?.cancel()
        staReconnectJob = null
        staReconnectAttempt = 0
        startStaDiscovery(reconnect = true)
    }

    private fun startStaDiscovery(reconnect: Boolean) {
        if (connectionDiscoveryPaused || purchaseHold) return
        if (_state.value.isConnectedToCamera ||
            _state.value.connectionType == CameraConnectionType.USB
        ) return
        selectStaMode()
        if (_state.value.wirelessMode != WirelessMode.STA) return
        val discoveryInProgress = staDiscoveryJob?.isActive == true
        if (discoveryInProgress) {
            // A freshly activated session can lose transport before the discovery coroutine reaches
            // its finally block. The old code silently discarded that reconnect request because the
            // previous job was technically still active, leaving STA disconnected indefinitely.
            if (shouldScheduleStaDiscoveryRetry(reconnect, discoveryInProgress)) {
                log { "STA_DISCOVERY reconnect deferred until active discovery exits" }
                scheduleStaReconnect()
            }
            return
        }

        val generation = ++staDiscoveryGeneration
        val diagnosticSession = StaConnectionDiagnostics.begin()
        StaConnectionDiagnostics.note(diagnosticSession, "discovery start reconnect=$reconnect")
        staLastFailureMessage = null
        // STA uses the phone's tether/LAN interface, not Android's client Wi-Fi Network. Keeping
        // the camera-hotspot request active can make some ROMs switch routes during the scan.
        if (wifiHeld) releaseWifiNetworkRequest()
        _state.update {
            it.copy(
                isConnecting = true,
                staConnectionStatus = StaConnectionStatus.DISCOVERING,
                staPromptCameraOk = false,
                staDiscoveryProgress = null,
                staConnectionError = null,
                wifiConnectionStatus = WifiConnectionStatus.IDLE,
            )
        }
        staDiscoveryJob = viewModelScope.launch {
            var diagnosticOutcome = "cancelled"
            try {
                wirelessCleanupJob?.join()
                StaConnectionDiagnostics.note(diagnosticSession, "previous transport cleanup complete")
                if (generation != staDiscoveryGeneration ||
                    _state.value.wirelessMode != WirelessMode.STA
                ) return@launch
                val lastIp = staProfileStore.lastUsedIp()
                val expectedResponderGuid = staProfileStore.mostRecentlyUsedResponderGuid()
                var deferredCandidate: PtpIpCandidate? = null
                val found = ptpIpDiscovery.discover(
                    lastIp = lastIp,
                    onProgress = { ip ->
                        if (generation == staDiscoveryGeneration) {
                            _state.update { current ->
                                // Discovery progress cannot downgrade an active camera handshake.
                                if (current.staConnectionStatus == StaConnectionStatus.PAIRING) current
                                else current.copy(
                                    staConnectionStatus = StaConnectionStatus.DISCOVERING,
                                    staPromptCameraOk = false,
                                    staDiscoveryProgress = ip,
                                )
                            }
                        }
                    },
                    tryCandidate = { candidate ->
                        when (
                            tryConnectStaCandidate(
                                ip = candidate.ip,
                                localAddress = candidate.localAddress,
                                expectedResponderGuid = expectedResponderGuid,
                                generation = generation,
                                diagnosticSession = diagnosticSession,
                            )
                        ) {
                            StaCandidateConnectionResult.CONNECTED -> true
                            StaCandidateConnectionResult.UNEXPECTED_CAMERA -> {
                                if (deferredCandidate == null) deferredCandidate = candidate
                                false
                            }
                            StaCandidateConnectionResult.REJECTED -> false
                        }
                    },
                )
                if (generation != staDiscoveryGeneration) return@launch
                val deferredConnected = if (
                    found == null &&
                    deferredCandidate != null &&
                    !_state.value.isConnectedToCamera &&
                    _state.value.connectionType != CameraConnectionType.USB &&
                    _state.value.wirelessMode == WirelessMode.STA
                ) {
                    val candidate = checkNotNull(deferredCandidate)
                    tryConnectStaCandidate(
                        ip = candidate.ip,
                        localAddress = candidate.localAddress,
                        expectedResponderGuid = null,
                        generation = generation,
                        diagnosticSession = diagnosticSession,
                    ) == StaCandidateConnectionResult.CONNECTED
                } else {
                    false
                }
                if (found == null && !deferredConnected && !_state.value.isConnectedToCamera) {
                    val localized = com.ztransfer.AppLocale.wrap(getApplication())
                    _state.update {
                        it.copy(
                            isConnecting = false,
                            staConnectionStatus = StaConnectionStatus.FAILED,
                            staPromptCameraOk = false,
                            staDiscoveryProgress = null,
                            staConnectionError = staLastFailureMessage
                                ?: localized.getString(com.ztransfer.R.string.sta_camera_not_found),
                        )
                    }
                    if (shouldKeepStaDiscoveryAlive(reconnect, hasReusableStaProfile())) {
                        scheduleStaReconnect()
                    }
                }
                diagnosticOutcome = if (_state.value.isConnectedToCamera) "connected" else "not_found"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                diagnosticOutcome = "failed:${error.javaClass.simpleName}"
                if (generation == staDiscoveryGeneration &&
                    _state.value.wirelessMode == WirelessMode.STA
                ) {
                    if (error is StaPairingConfirmationMissingException) {
                        // An overlapping reconnect request may already have queued a deferred
                        // discovery. Stop it too; confirmation failure requires an explicit retry.
                        staReconnectJob?.cancel()
                        staReconnectJob = null
                    }
                    val localized = com.ztransfer.AppLocale.wrap(getApplication())
                    _state.update {
                        it.copy(
                            isConnecting = false,
                            staConnectionStatus = StaConnectionStatus.FAILED,
                            staPromptCameraOk = false,
                            staDiscoveryProgress = null,
                            staConnectionError = staFailureMessageResource(error, candidateKnown = false)
                                ?.let { localized.getString(it) }
                                ?: error.message ?: localized.getString(com.ztransfer.R.string.sta_camera_not_found),
                        )
                    }
                    if (shouldKeepStaDiscoveryAlive(reconnect, hasReusableStaProfile(), failure = error)) {
                        scheduleStaReconnect()
                    }
                }
            } finally {
                StaConnectionDiagnostics.finish(diagnosticSession, diagnosticOutcome)
                if (generation == staDiscoveryGeneration) {
                    staDiscoveryJob = null
                    staConnectingCamera = null
                    if (!_state.value.isConnectedToCamera &&
                        _state.value.staConnectionStatus != StaConnectionStatus.FAILED
                    ) {
                        _state.update {
                            it.copy(
                                isConnecting = false,
                                staConnectionStatus = StaConnectionStatus.IDLE,
                                staPromptCameraOk = false,
                                staDiscoveryProgress = null,
                            )
                        }
                    }
                }
            }
        }
    }

    /** Cancels a manual STA scan without changing an already established camera session. */
    fun cancelStaDiscovery() = cancelStaDiscoveryInternal()

    private fun cancelStaDiscoveryInternal() {
        if (_state.value.isConnectedToCamera) return
        staReconnectJob?.cancel()
        staReconnectJob = null
        staDiscoveryGeneration++
        staDiscoveryJob?.cancel()
        staDiscoveryJob = null
        staConnectingCamera?.let(::abortPendingStaCamera)
        staConnectingCamera = null
        _state.update {
            it.copy(
                isConnecting = false,
                staConnectionStatus = StaConnectionStatus.IDLE,
                staPromptCameraOk = false,
                staDiscoveryProgress = null,
                staConnectionError = null,
            )
        }
    }

    private suspend fun tryConnectStaCandidate(
        ip: String,
        localAddress: InetAddress?,
        expectedResponderGuid: String?,
        generation: Long,
        diagnosticSession: Long,
    ): StaCandidateConnectionResult {
        if (generation != staDiscoveryGeneration || purchaseHold ||
            _state.value.connectionType == CameraConnectionType.USB ||
            _state.value.wirelessMode != WirelessMode.STA ||
            _state.value.isConnectedToCamera
        ) return StaCandidateConnectionResult.REJECTED

        val localizedContext = com.ztransfer.AppLocale.wrap(getApplication())
        val preferredIdentity = staProfileStore.preferredIdentityFor(ip)
        var candidateKnown = staProfileStore.isKnownCandidate(ip)
        var pairedReachedStorageProbe = false
        // Once computer pairing begins, album access must not bypass its confirmation. A legacy
        // album route can still recover through the authoritative computer identity below.
        var pairingFlowStarted = false
        var pairingConfirmation: StaPairingConfirmation? = null
        var confirmedResponderGuid: String? = null

        suspend fun waitForStaService(reason: String, durationMs: Long) {
            val started = SystemClock.elapsedRealtime()
            StaConnectionDiagnostics.note(diagnosticSession, "wait start reason=$reason plannedMs=$durationMs")
            try {
                delay(durationMs)
            } finally {
                StaConnectionDiagnostics.note(
                    diagnosticSession,
                    "wait end reason=$reason actualMs=${SystemClock.elapsedRealtime() - started}",
                )
            }
        }

        suspend fun tryIdentity(
            identity: StaInitiatorIdentity,
            alternate: Boolean,
        ): StaCandidateConnectionResult {
            val pairedComputer = identity == StaInitiatorIdentity.PAIRED_COMPUTER
            var pairingReconnectUsed = false
            var pairingRecoveryUsed = false
            var pairingCleanupRecoveryUsed = false
            var readinessRetryUsed = false
            var pairingReturnDeadlineMs = 0L
            while (true) {
                if (generation != staDiscoveryGeneration || purchaseHold ||
                    _state.value.connectionType == CameraConnectionType.USB ||
                    _state.value.wirelessMode != WirelessMode.STA ||
                    _state.value.isConnectedToCamera
                ) return StaCandidateConnectionResult.REJECTED
                val candidateCamera = NikonCamera(localizedContext)
                var pairingExchangeStarted = false
                staConnectingCamera = candidateCamera
                StaConnectionDiagnostics.note(
                    diagnosticSession,
                    "candidate start identity=${identity.name} alternate=$alternate verify=${pairingConfirmation != null} " +
                        "remoteVerified=${pairingConfirmation?.remotePermissionVerified == true}",
                )
                val result = candidateCamera.connectSta(
                    ip = ip,
                    localAddress = localAddress,
                    identity = identity,
                    // A receipt belongs to this exact body, even if DHCP reuses its IP during
                    // the camera service restart or the one bounded pairing recovery.
                    expectedResponderGuid = confirmedResponderGuid ?: expectedResponderGuid,
                    allowPairing = pairedComputer && pairingConfirmation?.remotePermissionVerified != true,
                    exploreAlbumAccess = true,
                    forceProfilePairing = pairedComputer,
                    pairingConfirmation = pairingConfirmation.takeIf { pairedComputer },
                    allowInlinePairingRecovery = canUseInlineStaPairingRecovery(
                        identity, pairingConfirmation, pairingRecoveryUsed,
                    ),
                    onConnectingStarted = {
                        publishStaConnectingStarted(generation, ip)
                    },
                    onPairingStarted = {
                        pairingExchangeStarted = true
                        if (pairedComputer) pairingFlowStarted = true
                        publishStaPairingStarted(generation, ip)
                    },
                )
                if (generation != staDiscoveryGeneration || purchaseHold ||
                    _state.value.connectionType == CameraConnectionType.USB ||
                    _state.value.wirelessMode != WirelessMode.STA ||
                    _state.value.isConnectedToCamera
                ) {
                    candidateCamera.close()
                    return StaCandidateConnectionResult.REJECTED
                }
                val route = when {
                    alternate -> "alternate-${identity.name.lowercase()}"
                    !pairedComputer && readinessRetryUsed -> "saved-album-ready-retry"
                    !pairedComputer -> "saved-album"
                    readinessRetryUsed -> "paired-ready-retry"
                    else -> "paired"
                }
                recordStaDiagnostic(diagnosticSession, ip, route, candidateCamera)
                pairedReachedStorageProbe = pairedReachedStorageProbe ||
                    candidateCamera.staStorageProbeReached
                candidateCamera.staResponderGuid?.let { responderGuid ->
                    candidateKnown = staProfileStore.isKnownCandidate(
                        ip = ip,
                        responderGuid = responderGuid,
                    )
                }
                if (result.isSuccess) {
                    if (!canActivateStaSession(
                            albumAccessValidated = candidateCamera.staAlbumAccessValidated,
                            pairingConfirmed = candidateCamera.staPairingConfirmed,
                        )
                    ) {
                        staLastFailureMessage = localizedContext.getString(
                            com.ztransfer.R.string.sta_camera_refused_repair,
                        )
                        staConnectingCamera = null
                        candidateCamera.close()
                        // A stale saved album route may still try the authoritative computer
                        // identity, but a computer session cannot fall back around this gate.
                        if (pairedComputer) {
                            throw StaPairingConfirmationMissingException(PairingNotConfirmedException())
                        }
                        return StaCandidateConnectionResult.REJECTED
                    }
                    StaConnectionDiagnostics.note(diagnosticSession, "permission verified; activating album")
                    activateStaCamera(candidateCamera, ip, identity)
                    StaConnectionDiagnostics.note(diagnosticSession, "album activation complete")
                    return StaCandidateConnectionResult.CONNECTED
                }
                val error = result.exceptionOrNull()
                staConnectingCamera = null
                candidateCamera.close()
                if (error is UnexpectedStaResponderException) {
                    // Do not retry a different camera without the GUID guard after receiving
                    // a confirmation for the first body at this address.
                    if (confirmedResponderGuid != null) throw StaPairingConfirmationMissingException(error)
                    return StaCandidateConnectionResult.UNEXPECTED_CAMERA
                }
                // Keep the authoritative computer-route error when a secondary album identity
                // is refused. The paired-computer alternate supersedes a stale album-route error.
                if (!alternate || pairedComputer || staLastFailureMessage == null) {
                    staLastFailureMessage = staFailureMessage(localizedContext, error, candidateKnown)
                }
                when {
                    error is StaPairingConfirmationMissingException -> {
                        pairingFlowStarted = true
                        staLastFailureMessage = staFailureMessage(localizedContext, error, candidateKnown)
                        // Stop this discovery and its automatic retries, not just this identity.
                        // The user may still be confirming this body; do not pair another camera
                        // or resend pairing merely because a reusable route hint exists.
                        throw error
                    }
                    isFailedStaPairingExchange(pairingExchangeStarted, error) -> {
                        // Do not let Query/Result timeout reach the ordinary readiness retry and
                        // repeat an exchange whose result is unknown, including an inline repair.
                        throw StaPairingConfirmationMissingException(error)
                    }
                    error is PairingCompletedException -> {
                        pairingFlowStarted = true
                        if (!pairedComputer || pairingConfirmation?.remotePermissionVerified == true ||
                            (confirmedResponderGuid != null &&
                                confirmedResponderGuid != error.confirmation.responderGuid)
                        ) {
                            throw StaPairingConfirmationMissingException(error)
                        }
                        if (error.isRecovery) {
                            if (!canUseInlineStaPairingRecovery(identity, pairingConfirmation, pairingRecoveryUsed)) {
                                throw StaPairingConfirmationMissingException(error)
                            }
                            // An inline repair and a later frame-failure repair are alternatives,
                            // never two separate chances to send pairing again.
                            pairingRecoveryUsed = true
                        } else if (pairingReconnectUsed) {
                            throw StaPairingConfirmationMissingException(error)
                        }
                        pairingReconnectUsed = true
                        pairingConfirmation = error.confirmation
                        confirmedResponderGuid = error.confirmation.responderGuid
                        // Some bodies stay offline until the user presses OK after they join the
                        // network. Later attempts reuse this receipt until the return window ends.
                        pairingReturnDeadlineMs = staPairingReturnDeadlineMs(
                            error.confirmation.resultAcknowledgedAtMs,
                            SystemClock.elapsedRealtime(),
                            STA_PAIRING_RETURN_WINDOW_MS,
                        )
                        rememberStaCameraProfile(candidateCamera, ip, StaInitiatorIdentity.PAIRED_COMPUTER)
                        staLastFailureMessage = null
                        // The result ACK is already on the camera. Keep pairing status, and only
                        // change the button so bodies that still need OK get a harmless reminder.
                        publishStaCameraOkPrompt(generation)
                        waitForStaService(
                            if (error.isRecovery) "post_inline_pairing_restart" else "post_pairing_restart",
                            remainingStaPairingRestartDelay(
                                error.confirmation.resultAcknowledgedAtMs,
                                SystemClock.elapsedRealtime(),
                                STA_PAIRING_RECONNECT_DELAY_MS,
                            ),
                        )
                    }
                    error is StaPairingCleanupException -> {
                        pairingFlowStarted = true
                        if (!canRecoverStaPairingCleanup(
                                identity, pairingConfirmation, error.confirmation, pairingCleanupRecoveryUsed,
                            )
                        ) {
                            StaConnectionDiagnostics.note(diagnosticSession, "live-view cleanup recovery rejected; stopping without new pairing")
                            throw StaPairingConfirmationMissingException(error)
                        }
                        pairingCleanupRecoveryUsed = true
                        pairingConfirmation = error.confirmation
                        confirmedResponderGuid = error.confirmation.responderGuid
                        staLastFailureMessage = null
                        StaConnectionDiagnostics.note(diagnosticSession, "remote permission verified; reconnecting once after live-view cleanup failure")
                        waitForStaService("pairing_cleanup_recovery", STA_SERVICE_READY_RETRY_DELAY_MS)
                    }
                    shouldRetryStaPairingReturn(
                        confirmation = pairingConfirmation,
                        exchangeStarted = pairingExchangeStarted,
                        failure = error,
                        nowMs = SystemClock.elapsedRealtime(),
                        deadlineMs = pairingReturnDeadlineMs,
                    ) -> {
                        val remainingMs = (pairingReturnDeadlineMs - SystemClock.elapsedRealtime())
                            .coerceAtLeast(0L)
                        val delayMs = minOf(STA_PAIRING_RETURN_RETRY_DELAY_MS, remainingMs)
                        StaConnectionDiagnostics.note(
                            diagnosticSession,
                            "camera offline after pairing; keeping receipt remainingMs=$remainingMs " +
                                "delayMs=$delayMs error=${error?.javaClass?.simpleName}",
                        )
                        staLastFailureMessage = null
                        waitForStaService("pairing_return", delayMs)
                    }
                    error is PairingNotConfirmedException -> {
                        if (pairedComputer) {
                            pairingFlowStarted = true
                            // Legacy-marker repair may not have a receipt yet. Its next connection
                            // must still target the body that reported the failure.
                            confirmedResponderGuid = confirmedResponderGuid ?: candidateCamera.staResponderGuid
                        }
                        // Keep the existing single recovery, discarding the old receipt but
                        // retaining its camera GUID. Another failure must never try album access.
                        if (canRetryUnconfirmedStaPairing(pairingConfirmation, pairingRecoveryUsed, error)) {
                            pairingRecoveryUsed = true
                            pairingReconnectUsed = false
                            pairingConfirmation = null
                            staLastFailureMessage = null
                            waitForStaService("pairing_recovery", STA_PAIRING_RECONNECT_DELAY_MS)
                        } else if (canRetryStaPairingReadFailure(error, readinessRetryUsed) &&
                            (!alternate || pairingConfirmation != null)
                        ) {
                            readinessRetryUsed = true
                            staLastFailureMessage = null
                            StaConnectionDiagnostics.note(diagnosticSession, "pairing verification read failed; preserving receipt for one service retry")
                            waitForStaService("pairing_verification_read_retry", STA_SERVICE_READY_RETRY_DELAY_MS)
                        } else {
                            if (pairingConfirmation?.remotePermissionVerified == true) {
                                StaConnectionDiagnostics.note(diagnosticSession, "remote-verified session could not recover; stopping without new pairing")
                                throw StaPairingConfirmationMissingException(error)
                            }
                            // A legacy album identity may still use its paired-computer route.
                            if (!shouldBlockStaAlbumFallback(identity, pairingFlowStarted)) {
                                return StaCandidateConnectionResult.REJECTED
                            }
                            // Exhausted the one pairing recovery. Stop the entire discovery,
                            // including saved-profile auto retries, rather than looping forever.
                            throw StaPairingConfirmationMissingException(error)
                        }
                    }
                    isTransientStaServiceReadinessFailure(error) && !readinessRetryUsed &&
                        (!alternate || pairingConfirmation != null) -> {
                        // Preserve the preferred route's startup retry. A newly confirmed
                        // alternate computer route gets the same bounded post-pairing retry.
                        readinessRetryUsed = true
                        staLastFailureMessage = null
                        waitForStaService("service_ready_retry", STA_SERVICE_READY_RETRY_DELAY_MS)
                    }
                    else -> {
                        // A failed recovery handshake (including Query/Result rejection) must
                        // not restart indefinitely through saved-profile auto discovery either.
                        if (pairedComputer && pairingFlowStarted) {
                            throw StaPairingConfirmationMissingException(error)
                        }
                        return StaCandidateConnectionResult.REJECTED
                    }
                }
            }
        }

        val preferredResult = tryIdentity(preferredIdentity, alternate = false)
        if (preferredResult != StaCandidateConnectionResult.REJECTED) return preferredResult
        if (shouldBlockStaAlbumFallback(preferredIdentity, pairingFlowStarted)) {
            return StaCandidateConnectionResult.REJECTED
        }

        // Preserve existing paired routes' compatibility retry, including legacy album routes
        // whose validation failed. The alternate computer identity must use the complete bounded
        // confirmation/reconnect flow; it cannot inherit trust from that failed album attempt.
        val alternateIdentity = when (preferredIdentity) {
            StaInitiatorIdentity.PAIRED_COMPUTER -> StaInitiatorIdentity.ALBUM_EXPLORER
            StaInitiatorIdentity.ALBUM_EXPLORER -> StaInitiatorIdentity.PAIRED_COMPUTER
        }
        val alternateMayBelongToMovedCamera =
            staProfileStore.hasReusableProfileUsing(alternateIdentity)
        if ((pairedReachedStorageProbe || candidateKnown || alternateMayBelongToMovedCamera) &&
            generation == staDiscoveryGeneration &&
            _state.value.wirelessMode == WirelessMode.STA
        ) {
            waitForStaService("alternate_identity", STA_EXPLORER_RECONNECT_DELAY_MS)
            return tryIdentity(alternateIdentity, alternate = true)
        }

        // A monitor-only PTP profile is not a successful photo-browser connection. Activating it
        // used to play the connected transition and then publish a completed empty album. Leave
        // discovery in the failed/retry path instead; a later attempt can still obtain the full
        // paired album session once the camera service is ready.
        return StaCandidateConnectionResult.REJECTED
    }

    private fun publishStaConnectingStarted(generation: Long, ip: String) {
        _state.update { current ->
            if (generation != staDiscoveryGeneration ||
                purchaseHold ||
                current.wirelessMode != WirelessMode.STA ||
                current.connectionType == CameraConnectionType.USB ||
                current.isConnectedToCamera ||
                // A pairing ACK is not completion. Stay on the pairing status through reconnect,
                // remote permission verification and recovery, so the OK reminder is not replaced
                // by "connecting". Activation, failure, or cancellation ends it.
                current.staConnectionStatus == StaConnectionStatus.PAIRING
            ) {
                current
            } else {
                current.copy(
                    isConnecting = true,
                    staConnectionStatus = StaConnectionStatus.CONNECTING,
                    staPromptCameraOk = false,
                    staDiscoveryProgress = ip,
                    staConnectionError = null,
                )
            }
        }
    }

    private fun publishStaCameraOkPrompt(generation: Long) {
        _state.update { current ->
            if (generation != staDiscoveryGeneration ||
                purchaseHold ||
                current.wirelessMode != WirelessMode.STA ||
                current.connectionType == CameraConnectionType.USB ||
                current.isConnectedToCamera ||
                current.staConnectionStatus != StaConnectionStatus.PAIRING
            ) {
                current
            } else {
                current.copy(staPromptCameraOk = true)
            }
        }
    }

    private fun publishStaPairingStarted(generation: Long, ip: String) {
        _state.update { current ->
            if (generation != staDiscoveryGeneration ||
                purchaseHold ||
                current.wirelessMode != WirelessMode.STA ||
                current.connectionType == CameraConnectionType.USB ||
                current.isConnectedToCamera
            ) {
                current
            } else {
                current.copy(
                    isConnecting = true,
                    staConnectionStatus = StaConnectionStatus.PAIRING,
                    staPromptCameraOk = false,
                    staDiscoveryProgress = ip,
                    staConnectionError = null,
                )
            }
        }
    }

    private fun staFailureMessage(
        context: Context,
        error: Throwable?,
        candidateKnown: Boolean,
    ): String? = staFailureMessageResource(error, candidateKnown)?.let { context.getString(it) }
        ?: error?.let { it.message ?: it.javaClass.simpleName }

    private fun recordStaDiagnostic(
        diagnosticSession: Long,
        ip: String,
        route: String,
        candidateCamera: NikonCamera,
    ) {
        if (!StaConnectionDiagnostics.enabled) return
        StaConnectionDiagnostics.attempt(diagnosticSession, "$ip / $route", candidateCamera.staDiagnosticReport)
    }

    private suspend fun activateStaCamera(
        candidateCamera: NikonCamera,
        ip: String,
        identity: StaInitiatorIdentity,
    ) {
        check(
            canActivateStaSession(
                albumAccessValidated = candidateCamera.staAlbumAccessValidated,
                pairingConfirmed = candidateCamera.staPairingConfirmed,
            ),
        ) {
            "STA camera must validate album access and pairing before activation"
        }
        staConnectingCamera = null
        staReconnectAttempt = 0
        camera = candidateCamera
        acquireSessionWifiLock()
        rememberStaCameraProfile(candidateCamera, ip, identity)
        rememberConnectionMode(CameraConnectionMode.STA)
        _state.update {
            it.copy(
                isConnectedToCamera = true,
                isConnecting = false,
                connectionType = CameraConnectionType.WIFI,
                isStaConnection = true,
                cameraManufacturer = candidateCamera.deviceManufacturer,
                cameraModel = candidateCamera.deviceModel,
                wifiConnectionStatus = WifiConnectionStatus.IDLE,
                staConnectionStatus = StaConnectionStatus.IDLE,
                staPromptCameraOk = false,
                staDiscoveryProgress = null,
                staConnectionError = null,
                // A new connection starts with a fresh catalog, even during recovery. Publish
                // the empty catalog and loading state together before suspending for cache IO,
                // so neither old photos nor a false "no photos" state flash before the scan.
                isLoadingFiles = true,
                hasCompletedFileScan = false,
                files = emptyList(),
                storageIds = emptyList(),
                effectPreviewBitmap = null,
                effectPreviewFileKey = null,
                effectPreviewFileName = null,
                effectPreviewExif = null,
            )
        }
        backupThumbnailPrimaryByHandle.clear()
        CameraSessionService.start(getApplication())
        startKeepalive()
        try {
            activateThumbnailDiskCache(candidateCamera)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Thumbnail persistence is an optimization, not a prerequisite for browsing.
            log { "STA thumbnail cache unavailable: ${error.javaClass.simpleName}" }
        }
        if (camera !== candidateCamera || !_state.value.isConnectedToCamera) return
        loadFiles()
        startEventPolling()
    }

    private fun scheduleStaReconnect() {
        if (connectionDiscoveryPaused || purchaseHold ||
            _state.value.wirelessMode != WirelessMode.STA ||
            _state.value.isConnectedToCamera ||
            _state.value.connectionType == CameraConnectionType.USB
        ) return
        staReconnectJob?.cancel()
        val delayMs = STA_RECONNECT_DELAYS_MS[
            staReconnectAttempt.coerceAtMost(STA_RECONNECT_DELAYS_MS.lastIndex)
        ]
        staReconnectAttempt++
        staReconnectJob = viewModelScope.launch {
            delay(delayMs)
            staReconnectJob = null
            startStaDiscovery(reconnect = true)
        }
    }

    /**
     * 更新“疑似相机网络”证据。运行中的真实会话不因 DHCP 的瞬时误报被降级；
     * 未连接时一旦候选特征消失，连接页立即回到无选择的初始状态。
     */
    private fun updateWifiCandidate(candidate: Boolean, rssi: Int?) {
        _state.update { current ->
            val keepConnectionStatus =
                current.isConnectedToCamera &&
                        current.connectionType == CameraConnectionType.WIFI
            current.copy(
                isWifiCandidate = candidate,
                wifiRssi = rssi,
                wifiConnectionStatus = if (!candidate && !keepConnectionStatus) {
                    WifiConnectionStatus.IDLE
                } else {
                    current.wifiConnectionStatus
                }
            )
        }
    }

    /** [isNikonWifi] 的挂起版本：Binder 调用移到 IO 线程执行。 */
    private suspend fun checkNikonWifi(): Boolean = withContext(Dispatchers.IO) { isNikonWifi() }

    /** 读取当前 Wi-Fi 连接的信号强度（dBm）。取不到返回 null。仅在 IO 线程调用。 */
    @Suppress("DEPRECATION")
    private fun readRssi(): Int? {
        return try {
            val rssi = wifiManager.connectionInfo?.rssi ?: return null
            // 未关联/无效时部分机型返回 -127 之类的哨兵值，过滤掉。
            if (rssi == -127 || rssi >= 0) null else rssi
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun isNikonWifi(): Boolean {
        try {
            val dhcp = wifiManager.dhcpInfo ?: return false
            val gw = dhcp.gateway
            val ip = "${gw and 0xFF}.${(gw shr 8) and 0xFF}.${(gw shr 16) and 0xFF}.${(gw shr 24) and 0xFF}"
            return ip == PtpConstants.CAMERA_IP
        } catch (_: Exception) {
            return false
        }
    }

    /**
     * 持续尝试连接相机：只要还在候选网段就后台重试，直到连上为止。
     * 第一次失败后 UI 结束“识别中”并给出简短原因；重试本身保持静默。
     * 一旦离开候选网段则退出循环，由网络回调在重新连上 Wi-Fi 后再次触发。
     */
    private suspend fun connectToCameraWithRetry() {
        if (connectionDiscoveryPaused || gpsConnectionPaused || purchaseHold ||
            _state.value.wirelessMode != WirelessMode.AP ||
            _state.value.connectionType == CameraConnectionType.USB ||
            _state.value.isConnecting || _state.value.isConnectedToCamera
        ) return
        val modeGeneration = wirelessModeGeneration
        wirelessCleanupJob?.join()
        if (gpsConnectionPaused || modeGeneration != wirelessModeGeneration ||
            _state.value.wirelessMode != WirelessMode.AP ||
            _state.value.connectionType == CameraConnectionType.USB ||
            _state.value.isConnectedToCamera
        ) return
        _state.update {
            it.copy(
                isConnecting = true,
                cameraManufacturer = null,
                cameraModel = null,
                wifiConnectionStatus = if (
                    it.wifiConnectionStatus == WifiConnectionStatus.RECONNECTING
                ) {
                    WifiConnectionStatus.RECONNECTING
                } else {
                    WifiConnectionStatus.PROBING
                }
            )
        }

        // purchaseHold 也随轮检查:重试循环可能在购买挂起前就已在跑,得让它当轮退出。
        var failedAttempts = 0
        while (!connectionDiscoveryPaused && !gpsConnectionPaused && !purchaseHold &&
            modeGeneration == wirelessModeGeneration &&
            _state.value.wirelessMode == WirelessMode.AP &&
            _state.value.connectionType != CameraConnectionType.USB &&
            (CameraEndpointOverride.hostOrNull() != null ||
                linkSaysCameraWifi || checkNikonWifi()) &&
            !_state.value.isConnectedToCamera
        ) {
            // 语言可在不重建 Activity 的情况下切换；每轮创建相机协议上下文，确保新产生的
            // 错误文案使用当前语言。连接重试频率很低，这个配置包装不在性能热路径上。
            val localizedContext = com.ztransfer.AppLocale.wrap(getApplication())
            val cam = NikonCamera(localizedContext)
            apConnectingCamera = cam
            var connected = false
            var failure: Throwable? = null
            val overrideHost = CameraEndpointOverride.hostOrNull()
            val connectResult = try {
                cam.connect(
                    ip = overrideHost ?: PtpConstants.CAMERA_IP,
                    // Debug 内置相机走进程内回环；绑定 Wi-Fi Network 会错误地绕开该端点。
                    network = if (overrideHost == null) wifiNetwork else null
                )
            } catch (cancelled: CancellationException) {
                if (apConnectingCamera === cam) apConnectingCamera = null
                cam.close()
                throw cancelled
            }
            connectResult.fold(
                onSuccess = {
                    // USB 可能在 Wi-Fi 握手期间接入；此时不发布短暂的 Wi-Fi 成功态，
                    // 先释放刚建立的会话，再由循环出口切换到 USB。
                    if (connectionDiscoveryPaused || gpsConnectionPaused || purchaseHold ||
                        modeGeneration != wirelessModeGeneration ||
                        _state.value.wirelessMode != WirelessMode.AP ||
                        _state.value.connectionType == CameraConnectionType.USB ||
                        _state.value.isConnectedToCamera
                    ) {
                        cam.close()
                    } else {
                        apConnectingCamera = null
                        camera = cam
                        activateThumbnailDiskCache(cam)
                        acquireSessionWifiLock()   // 会话保活：连着就不让 Wi-Fi 打盹
                        rememberConnectionMode(CameraConnectionMode.AP)
                        _state.update {
                            it.copy(
                                isConnectedToCamera = true,
                                isConnecting = false,
                                connectionType = CameraConnectionType.WIFI,
                                wirelessMode = WirelessMode.AP,
                                isStaConnection = false,
                                cameraManufacturer = cam.deviceManufacturer,
                                cameraModel = cam.deviceModel,
                                wifiConnectionStatus = WifiConnectionStatus.IDLE
                            )
                        }
                        CameraSessionService.start(getApplication())
                        startKeepalive()
                        loadFiles()
                        startEventPolling()
                        connected = true
                    }
                },
                onFailure = { error ->
                    failure = error
                    cam.close()
                }
            )
            if (apConnectingCamera === cam) apConnectingCamera = null
            if (connected) {
                // 握手期间购买挂起被置起(connect 要几秒,窗口真实存在):
                // 立即拆掉刚建立的会话,不给相机热点续命。
                if (purchaseHold) holdCameraWifi(false)
                return
            }

            if (connectionDiscoveryPaused || gpsConnectionPaused || modeGeneration != wirelessModeGeneration ||
                _state.value.wirelessMode != WirelessMode.AP
            ) break

            // 一次真实握手失败后结束可见的“识别中”，但保留原有后台自动重试。
            // 候选网络可能只是使用 192.168.1.1 的普通路由器，绝不能继续呈现成功场景。
            val stillCandidate = CameraEndpointOverride.hostOrNull() != null ||
                linkSaysCameraWifi || checkNikonWifi()
            if (!stillCandidate) break
            failure?.let { error ->
                failedAttempts++
                _state.update { current ->
                    if (current.wifiConnectionStatus == WifiConnectionStatus.RECONNECTING) {
                        current
                    } else {
                        current.copy(wifiConnectionStatus = classifyWifiConnectionFailure(error))
                    }
                }
            }
            val retryDelay = if (
                _state.value.wifiConnectionStatus == WifiConnectionStatus.RECONNECTING ||
                failedAttempts <= 1
            ) {
                RETRY_INTERVAL_MS
            } else {
                WIFI_BACKGROUND_RETRY_INTERVAL_MS
            }
            delay(retryDelay)
        }

        // 已离开相机 Wi-Fi（或已连上）；清除“连接中”状态，等待下次网络变化再触发。
        if (!gpsConnectionPaused && modeGeneration == wirelessModeGeneration &&
            _state.value.wirelessMode == WirelessMode.AP
        ) {
            _state.update {
                it.copy(
                    isConnecting = false,
                    wifiConnectionStatus = if (
                        it.isConnectedToCamera ||
                        it.isWifiCandidate
                    ) {
                        it.wifiConnectionStatus
                    } else {
                        WifiConnectionStatus.IDLE
                    }
                )
            }
        }
        if (camera == null) CameraSessionService.stop(getApplication())
        if (_state.value.connectionType == CameraConnectionType.USB) {
            attachedUsbDevice?.let(::connectUsbDevice)
        }
    }

    /**
     * 周期性心跳：空闲时每 [KEEPALIVE_INTERVAL_MS] 探测一次相机，及时发现掉线并更新状态。
     * keepalive() 与普通命令互斥；若协议下载正在进行（包括分块之间的短暂空窗），本轮
     * 直接视为连接活跃并跳过主动命令。下载数据本身已证明连接有效，不能再让心跳插队。
     */
    private fun startKeepalive() {
        keepaliveJob?.cancel()
        keepaliveJob = viewModelScope.launch {
            var consecutiveFailures = 0
            while (isActive) {
                delay(KEEPALIVE_INTERVAL_MS)
                val cam = camera ?: break
                if (cam.keepalive()) {
                    consecutiveFailures = 0
                    continue
                }
                consecutiveFailures++
                log {
                    "KEEPALIVE failed count=$consecutiveFailures/$KEEPALIVE_FAILURE_LIMIT " +
                        "sta=${_state.value.wirelessMode == WirelessMode.STA}"
                }
                if (consecutiveFailures >= KEEPALIVE_FAILURE_LIMIT) {
                    // Keep the current camera reference intact until the centralized handler claims
                    // it. Clearing it here first would trip that handler's stale-session guard.
                    onCameraTransportLost(cam)
                    break
                }
                // A single failed probe is commonly caused by the phone briefly dozing or by a
                // route handoff while the app is backgrounded. Give the existing socket one more
                // chance before tearing down the session and starting discovery again.
                delay(KEEPALIVE_RETRY_DELAY_MS)
            }
        }
    }

    /**
     * PTP/IP 独立事件通道负责低延迟通知，周期命令轮询继续作为 USB、旧机型及丢包兜底。
     * 两条来源都只登记 ObjectAdded/ObjectRemoved，不在事件读取现场执行元数据命令。
     * 删除事件与 10 秒低频兜底共用轻量 handle 目录核对；所有命令仍为前台任务让路。
     */
    private fun startEventPolling() {
        eventPollJob?.cancel()
        val cam = camera ?: return
        eventPollJob = viewModelScope.launch {
            val socketEvents = if (cam.staAlbumAccessValidated) {
                launch {
                    cam.ptpIpEvents.collect { event ->
                        handleCameraObjectEvent(cam, event)
                    }
                }
            } else null
            try {
                while (isActive && camera === cam) {
                    withTimeoutOrNull(EVENT_POLL_INTERVAL_MS) {
                        handleCatalogWake.receive()
                    }
                    if (!_state.value.isConnectedToCamera || camera !== cam) break
                    if (_state.value.isLoadingFiles) continue
                    if (transfersBusyFlow.value || remoteActiveFlow.value || fhdActiveFlow.value ||
                        effectPreviewActiveFlow.value
                    ) {
                        continue
                    }
                    val now = SystemClock.elapsedRealtime()
                    val catalogRequested = handleCatalogRequestedCamera === cam
                    val catalogDue = now - lastHandleCatalogCheckAtMs >=
                        HANDLE_CATALOG_SYNC_INTERVAL_MS
                    if (_state.value.hasCompletedFileScan && (catalogRequested || catalogDue)) {
                        // Consume this request before suspension. A second event arriving during the
                        // query writes a fresh request and therefore cannot be accidentally cleared.
                        if (catalogRequested) handleCatalogRequestedCamera = null
                        lastHandleCatalogCheckAtMs = now
                        val synced = syncCameraHandleCatalog(cam)
                        if (catalogRequested && !synced) {
                            // Keep event-driven deletion responsive after a transient DeviceBusy or
                            // incomplete response. Do not wake immediately: the normal two-second
                            // loop is the retry backoff and still yields to every foreground task.
                            if (camera === cam) handleCatalogRequestedCamera = cam
                            log { "HANDLE_CATALOG event sync unavailable; retry queued" }
                        }
                        if (camera !== cam || !_state.value.isConnectedToCamera) break
                    }
                    val events = runCatching { cam.rcPollEvents(background = true) }.getOrDefault(emptyList())
                    events.forEach { event -> handleCameraObjectEvent(cam, event) }
                }
            } finally {
                socketEvents?.cancel()
            }
        }
    }

    private fun handleCameraObjectEvent(cam: NikonCamera, event: Pair<Int, Long>) {
        when (event.first) {
            0x4004, 0x4005 -> cam.invalidatePhotoDeleteTargets() // StoreAdded, StoreRemoved
            Lab.EVT_OBJECT_ADDED -> enqueueNewCameraObject(cam, event.second.toInt())
            Lab.EVT_OBJECT_REMOVED -> {
                val handle = event.second.toInt()
                if (!cam.isPreviewDeleteInFlight(handle)) requestHandleCatalogSync(cam, handle)
            }
            PtpConstants.EVENT_OBJECT_INFO_CHANGED,
            PtpConstants.EVENT_MTP_OBJECT_PROP_CHANGED -> {
                // Keep the rating snapshot stable for this connection. Nikon emits the same
                // object/property events for unrelated metadata changes, and the event payload
                // does not contain a reliable rating value. A new connection starts a fresh
                // snapshot through loadFiles(); do not cancel and restart the active scan here.
            }
        }
    }

    private fun requestHandleCatalogSync(cam: NikonCamera, removedHandle: Int) {
        if (camera !== cam) return
        // A photo may be deleted immediately after its add event, before metadata resolution has
        // published it into the authoritative baseline. Drop that pending work at once.
        pendingNewObjectHandles.remove(removedHandle)
        // PTP/IP Event and Nikon GetEventEx may report the same deletion. Once the first catalog
        // sync removed this handle from the baseline, the duplicate must not trigger another query.
        if (removedHandle != 0 && removedHandle != -1 && knownHandlesCamera === cam &&
            removedHandle !in knownHandles
        ) {
            return
        }
        // A paused FHD scan snapshot contains the pre-deletion handle set and must not be resumed.
        fileScanHandleSnapshot = null
        handleCatalogRequestedCamera = cam
        handleCatalogWake.trySend(Unit)
    }

    /** Reads only GetObjectHandles payloads; no ObjectInfo, thumbnail, EXIF or image data. */
    private suspend fun syncCameraHandleCatalog(cam: NikonCamera): Boolean {
        if (camera !== cam || knownHandlesCamera !== cam || handleCatalogStorageCamera !== cam) {
            return false
        }
        val storageIds = handleCatalogStorageIds
        if (storageIds.isEmpty()) return knownHandles.isEmpty()
        val currentHandles = LinkedHashSet<Int>()
        val queryStorageIds = storageIds.asSequence()
            .map { storageId ->
                objectHandleQueryStorageId(
                    storageId = storageId,
                    isStaConnection = cam.staAlbumAccessValidated,
                )
            }
            .distinct()
        for (queryStorageId in queryStorageIds) {
            val result = cam.getObjectHandlesWithStatus(queryStorageId)
            if (!result.successful) return false
            currentHandles += result.handles
        }
        if (camera !== cam || knownHandlesCamera !== cam) return false
        applyIdleHandleCatalog(cam, currentHandles)
        return true
    }

    private fun applyIdleHandleCatalog(cam: NikonCamera, currentHandles: Set<Int>) {
        if (camera !== cam || knownHandlesCamera !== cam) return
        val delta = cameraHandleDelta(knownHandles, currentHandles)
        if (delta.removed.isNotEmpty()) {
            removeMissingCameraHandles(delta.removed, currentHandles)
            knownHandles.removeAll(delta.removed)
            log {
                "HANDLE_CATALOG removed=${delta.removed.size} visible=${_state.value.files.size}"
            }
        }
        // Do not add unresolved handles to knownHandles yet: the resolver owns that transition.
        // This also lets a temporarily incomplete object retry on the next low-frequency catalog.
        delta.added.forEach { handle -> enqueueNewCameraObject(cam, handle) }
    }

    private fun removeMissingCameraHandles(
        removedHandles: Set<Int>,
        currentHandles: Set<Int>,
    ): List<NikonCamera.FileInfo> {
        val previousFiles = _state.value.files
        removedHandles.forEach { handle ->
            newObjectThumbnailRetries.remove(handle)
            indexedCameraFiles.remove(handle)
            noThumbHandles.remove(handle)
            inflightThumbs.remove(handle)?.deferred?.cancel()
            inflightPrefetches.remove(handle)?.cancel()
            pendingNewObjectHandles.remove(handle)
        }
        scheduleNewObjectThumbnailRetryWake()
        thumbnailFillQueue.removeHandles(removedHandles)
        val reconciled = reconcilePublishedCameraFiles(
            publishedFiles = previousFiles,
            currentHandles = currentHandles,
            indexedFilesByHandle = indexedCameraFiles,
        )
        previousFiles.forEach { previous ->
            if (previous.handle in removedHandles && previous.backupCopies.isNotEmpty()) {
                val survivor = previous.backupCopies.firstOrNull {
                    it.handle !in removedHandles && it.handle in currentHandles
                }
                if (survivor != null && thumbnailCache.get(survivor.handle) == null) {
                    thumbnailCache.get(previous.handle)?.let {
                        thumbnailCache.put(survivor.handle, it)
                        publishThumbnailReady(survivor.handle)
                    }
                }
            }
        }
        removedHandles.forEach { thumbnailCache.remove(it) }
        rebuildBackupThumbnailAliases(reconciled)
        _state.update { current ->
            if (reconciled == current.files) current else current.copy(
                files = reconciled,
                fileRemovalRevision = current.fileRemovalRevision + 1,
            )
        }
        return reconciled
    }

    /**
     * 所有实时新增来源的唯一入口。初始扫描/监看/FHD 期间只记住 handle，恢复空闲后
     * 再解析；因此不会丢事件，也不会与正在发布的完整列表互相覆盖。
     */
    fun onCameraObjectAdded(handle: Int) {
        val cam = camera ?: return
        enqueueNewCameraObject(cam, handle)
    }

    private fun enqueueNewCameraObject(cam: NikonCamera, handle: Int) {
        if (camera !== cam || handle == 0 || handle == -1) return
        val hasKnownBaseline = knownHandlesCamera === cam
        if (hasKnownBaseline && handle in knownHandles) return
        if (_state.value.files.any { it.handle == handle }) return
        if (pendingNewObjectCamera !== cam) {
            pendingNewObjectHandles.clear()
            pendingNewObjectCamera = cam
        }
        pendingNewObjectHandles.putIfAbsent(
            handle,
            PendingNewCameraObject(
                nextAttemptAtMs = SystemClock.elapsedRealtime() + NEW_OBJECT_COALESCE_MS,
            ),
        )
        pendingNewObjectWake.trySend(Unit)
    }

    private fun startNewObjectResolver() {
        // 页面级独占任务结束、或完整扫描建立基线后，唤醒此前只记录未读取的 handle。
        viewModelScope.launch {
            combine(
                remoteActiveFlow,
                fhdActiveFlow,
                state.map { it.isLoadingFiles || !it.isConnectedToCamera }.distinctUntilChanged(),
            ) { remote, fhd, unavailable -> remote || fhd || unavailable }
                .distinctUntilChanged()
                .collect { pendingNewObjectWake.trySend(Unit) }
        }

        viewModelScope.launch {
            while (isActive) {
                pendingNewObjectWake.receive()
                while (isActive) {
                    val cam = pendingNewObjectCamera
                    if (cam == null || camera !== cam) {
                        pendingNewObjectHandles.clear()
                        pendingNewObjectCamera = null
                        break
                    }
                    // A completed batch needs no full-album handle set just to discover that
                    // nothing is pending. Keep the post-deduplication check below as well.
                    if (pendingNewObjectHandles.isEmpty()) {
                        pendingNewObjectCamera = null
                        break
                    }

                    val visibleHandles = _state.value.files.asSequence()
                        .mapTo(HashSet()) { it.handle }
                    val hasKnownBaseline = knownHandlesCamera === cam
                    pendingNewObjectHandles.keys.removeAll { handle ->
                        handle in visibleHandles || (hasKnownBaseline && handle in knownHandles)
                    }
                    if (pendingNewObjectHandles.isEmpty()) {
                        pendingNewObjectCamera = null
                        break
                    }
                    if (remoteActiveFlow.value || fhdActiveFlow.value ||
                        _state.value.isLoadingFiles || !_state.value.isConnectedToCamera
                    ) {
                        break
                    }

                    val now = SystemClock.elapsedRealtime()
                    val ready = pendingNewObjectHandles.entries
                        .asSequence()
                        .filter { it.value.nextAttemptAtMs <= now }
                        .take(NEW_OBJECT_RESOLVE_BATCH_SIZE)
                        .map { it.key to it.value.attempts }
                        .toList()
                    if (ready.isEmpty()) {
                        val waitMs = pendingNewObjectHandles.values
                            .minOf { it.nextAttemptAtMs }
                            .minus(now)
                            .coerceAtLeast(1L)
                        withTimeoutOrNull(waitMs) { pendingNewObjectWake.receive() }
                        continue
                    }

                    // GetObjectsMetaData 是紧凑索引。连拍的首批 handle 共用一次刷新；
                    // 不支持或暂时失败时，单文件解析仍自动回退到已有的 128 KiB 头读取。
                    if (cam.staDirectObjectReadValidated && ready.any { it.second == 0 }) {
                        try {
                            cam.refreshStaDirectObjectsMetadata(_state.value.storageIds)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // 单文件解析仍有成熟的头部读取回退，交给下方有界重试处理。
                        }
                    }

                    for ((handle, _) in ready) {
                        if (camera !== cam || remoteActiveFlow.value || fhdActiveFlow.value ||
                            _state.value.isLoadingFiles
                        ) {
                            break
                        }
                        if ((knownHandlesCamera === cam && handle in knownHandles) ||
                            _state.value.files.any { it.handle == handle }
                        ) {
                            pendingNewObjectHandles.remove(handle)
                            continue
                        }

                        val info = resolveNewCameraObject(cam, handle)
                        if (camera !== cam) break
                        // 完整扫描可能在协议请求等待期间启动；让它先建立权威快照，避免
                        // 此处刚插入的新对象随后又被扫描中的旧批次覆盖。
                        if (remoteActiveFlow.value || fhdActiveFlow.value ||
                            _state.value.isLoadingFiles
                        ) {
                            break
                        }
                        if (info != null) {
                            // ObjectRemoved may have arrived while metadata was in flight. In that
                            // case requestHandleCatalogSync already withdrew this pending entry;
                            // never publish the late result back into the visible album.
                            if (pendingNewObjectHandles.remove(handle) != null) {
                                publishNewCameraObject(cam, handle, info)
                            }
                            continue
                        }

                        val pending = pendingNewObjectHandles[handle] ?: continue
                        pending.attempts++
                        if (pending.attempts >= NEW_OBJECT_RESOLVE_MAX_ATTEMPTS) {
                            pendingNewObjectHandles.remove(handle)
                            log { "NEW_OBJECT give up handle=0x%08X".format(handle) }
                        } else {
                            pending.nextAttemptAtMs = SystemClock.elapsedRealtime() +
                                NEW_OBJECT_RESOLVE_BACKOFF_MS[pending.attempts - 1]
                        }
                    }
                }
            }
        }
    }

    private suspend fun resolveNewCameraObject(
        cam: NikonCamera,
        handle: Int,
    ): NikonCamera.FileInfo? = try {
        var result: NikonCamera.FileInfo? = null
        if (cam.staDirectObjectReadValidated) {
            val currentStorageIds = _state.value.storageIds
            val memberships = resolveStaDirectStorageMembership(
                cam = cam,
                handle = handle,
                storageIds = currentStorageIds,
            )
            val onBatch: suspend (List<NikonCamera.FileInfo>, Int, Int) -> Unit =
                { batch, _, _ ->
                    result = batch.firstOrNull()?.let { file ->
                        if (memberships.isEmpty()) file else file.copy(storageIds = memberships)
                    }
                }
            val storageId = memberships.singleOrNull()
            if (storageId != null) {
                cam.streamStaDirectMergedFileInfo(
                    newestFirstHandlesByStorage = listOf(storageId to listOf(handle)),
                    storageIds = currentStorageIds,
                    batchSize = 1,
                    onBatch = onBatch,
                )
            } else {
                cam.streamStaDirectFileInfo(
                    handles = listOf(handle),
                    storageIds = currentStorageIds,
                    batchSize = 1,
                    onBatch = onBatch,
                )
            }
        } else {
            cam.streamFileInfo(
                handles = listOf(handle),
                batchSize = 1,
                onBatch = { batch, _, _ -> result = batch.firstOrNull() },
            )
        }
        result
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun publishNewCameraObject(
        cam: NikonCamera,
        handle: Int,
        info: NikonCamera.FileInfo,
    ) {
        if (camera !== cam) return
        val hasKnownBaseline = knownHandlesCamera === cam
        indexedCameraFiles[handle] = info
        val previousState = _state.getAndUpdate { state ->
            val duplicateIndex = state.files.indexOfFirst {
                it.handle == handle || isSameLogicalPhoto(it, info)
            }
            if (duplicateIndex < 0) {
                state.copy(files = listOf(info) + state.files)
            } else {
                val existing = state.files[duplicateIndex]
                val merged = mergeStorageMembership(existing, info)
                if (merged === existing) state else {
                    recordBackupThumbnailAliases(merged)
                    state.copy(
                        files = state.files.toMutableList().apply { this[duplicateIndex] = merged },
                    )
                }
            }
        }
        val added = previousState.files.none {
            it.handle == handle || isSameLogicalPhoto(it, info)
        }
        if (knownHandlesCamera === cam) knownHandles += handle
        if (added && hasKnownBaseline && knownHandlesCamera === cam) {
            // ObjectInfo can become readable before the just-written JPEG's GetThumb is ready.
            // Register before the first suspension/auto-transfer so a transient miss is not permanent.
            newObjectThumbnailRetries.register(handle)
            noThumbHandles.remove(handle)
            if (isAutoTransferMedia(info)) {
                _newMediaFiles.emit(NewCameraMedia(cam, listOf(info)))
            }
            thumbnailFillQueue.enqueueNew(info)
            thumbnailFillWake.trySend(Unit)
        }
    }

    /** Resolve a newly announced direct-STA object without adding any AP/USB polling work. */
    private suspend fun resolveStaDirectStorageMembership(
        cam: NikonCamera,
        handle: Int,
        storageIds: List<Int>,
    ): Set<Int> {
        if (storageIds.isEmpty()) return emptySet()
        if (storageIds.size == 1) return setOf(storageIds.single())
        val rawHandlesByStorage = ArrayList<Pair<Int, List<Int>>>(storageIds.size)
        for (storageId in storageIds) {
            val queryStorageId = objectHandleQueryStorageId(storageId, isStaConnection = true)
            val result = cam.getObjectHandlesWithStatus(queryStorageId)
            if (!result.successful) return emptySet()
            rawHandlesByStorage += storageId to result.handles
        }
        val layout = analyzeStaDirectStorageLayout(rawHandlesByStorage)
        return layout.storageIdsByHandle[handle].orEmpty()
    }

    private fun loadFiles(
        preserveExisting: Boolean = false,
        resumeSnapshot: FileScanHandleSnapshot? = null,
        detectNewHandles: Boolean = false,
    ) {
        val cam = camera ?: return
        // Handles and their dates belong to one PTP session. Only same-session refreshes
        // can reuse them; a reconnect must start a fresh shooting-day scan.
        val preserveCatalog = preserveExisting && knownHandlesCamera === cam
        val reusableSnapshot = resumeSnapshot?.takeIf { preserveCatalog && it.belongsTo(cam) }
        _recentThumbnailReady.value = false
        _recentThumbnailReadyDays.value = 0
        if (!preserveCatalog) cam.invalidatePhotoRatings()
        val diskCacheForScan = activeThumbnailDiskCache
        photoRangeScanStopped = false
        if (cam.staDirectObjectReadValidated && !preserveCatalog) {
            staScanThumbnailDiskHits = 0
            staScanThumbnailDiskMisses = 0
        }
        val generation = ++fileLoadGeneration
        fileLoadJob?.cancel()
        thumbnailFillQueue.beginScan()
        fileLoadPending = true
        // 没有显式传入同会话恢复快照，就代表本轮要重新读取 handles；旧快照不能在
        // 新一轮枚举尚未完成时被后续暂停误复用。
        if (reusableSnapshot == null) fileScanHandleSnapshot = null
        if (!preserveCatalog) {
            clearNewObjectThumbnailRetries()
            knownHandlesCamera = null
            knownHandles.clear()
            indexedCameraFiles.clear()
            backupThumbnailPrimaryByHandle.clear()
            handleCatalogStorageCamera = null
            handleCatalogStorageIds = emptyList()
            handleCatalogRequestedCamera = null
            lastHandleCatalogCheckAtMs = 0L
            thumbnailCache.evictAll()   // 新会话/新列表，旧缩略图作废
            noThumbHandles.clear()      // handle 跨会话可能复用，负缓存一并作废
            effectPreviewAttemptKey = null
            effectPreviewDemandedFlow.value = false
            effectPreviewLoadingKey = null
        }
        _state.update {
            it.copy(
                isLoadingFiles = !isFileScanPaused(),
                hasCompletedFileScan = false,
                files = if (preserveCatalog) it.files else emptyList(),
                storageIds = if (preserveCatalog) it.storageIds else emptyList(),
                effectPreviewBitmap = if (preserveCatalog) it.effectPreviewBitmap else null,
                effectPreviewFileKey = if (preserveCatalog) it.effectPreviewFileKey else null,
                effectPreviewFileName = if (preserveCatalog) it.effectPreviewFileName else null,
                effectPreviewExif = if (preserveCatalog) it.effectPreviewExif else null,
            )
        }
        // 监看和交互式大图都先于列表枚举：保留待加载标记，不向相机事务调度器排队。
        if (isFileScanPaused()) return

        if (FileOrderProbe.enabled) {
            if (reusableSnapshot == null) {
                FileOrderProbe.beginScan(
                    "fresh preserveExisting=$preserveCatalog existing=${_state.value.files.size}"
                )
            } else {
                FileOrderProbe.addNote(
                    "resume existing handle snapshot; loaded=${_state.value.files.size}"
                )
            }
        }

        log {
            "FILE_SCAN start preserve=$preserveCatalog snapshot=${reusableSnapshot != null} " +
                "existing=${_state.value.files.size} days=${thumbnailLoadingDaysFlow.value}"
        }
        val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var staScanRequiresReconnect = false
            try {
                // Failed monitor cleanup must not turn Nikon's application-mode no-card
                // response into a deletion of the last known album.
                check(!cam.remoteControlModeSet && !cam.remoteMovieApplicationPropSet &&
                    !cam.remoteMovieApplicationOpSet) { "Camera remote mode release is unconfirmed" }
                var existingFiles =
                    if (preserveCatalog && camera === cam) _state.value.files else emptyList()
                var existingHandles = existingFiles.asSequence().map { it.handle }.toHashSet()
                var newHandlesToReport: Set<Int> = emptySet()
                val scanDiscoveredMedia = ArrayList<NikonCamera.FileInfo>()
                val storageIds: List<Int>
                val remainingHandleOrders: List<StorageHandleOrder>
                val activeSnapshot: FileScanHandleSnapshot
                if (reusableSnapshot != null) {
                    // 大图预览只是同会话短暂停顿：StorageID/handles 已在开局取得，直接继续。
                    storageIds = reusableSnapshot.storageIds
                    remainingHandleOrders = reusableSnapshot.remainingAfter(existingHandles)
                    activeSnapshot = reusableSnapshot
                } else {
                    // 双卡机型（Z5 II / Z6 III 等）：枚举【所有】存储卡的对象并合并，单卡机型
                    // 行为不变。PTP StorageID 低 16 位为逻辑存储号，0 表示卡槽无卡，跳过。
                    // Protocol routing belongs to the active camera session, not historical UI
                    // state: isStaConnection intentionally survives a disconnect for reconnect UI.
                    val staScan = cam.staAlbumAccessValidated
                    var storageAttempts = 1
                    var storageResult = cam.getStorageIdsWithStatus()
                    while (!storageResult.successful &&
                        storageResult.responseCode == PtpConstants.DEVICE_BUSY &&
                        storageAttempts < 3
                    ) {
                        delay(FILE_SCAN_RETRY_DELAY_MS)
                        storageAttempts++
                        storageResult = cam.getStorageIdsWithStatus()
                    }
                    if (!storageResult.successful) {
                        staScanRequiresReconnect = staScan
                        throw IOException(
                            "GetStorageIDs failed: " +
                                (storageResult.error ?: storageResult.responseCode?.let {
                                    "response=0x%04X".format(it)
                                } ?: "unknown"),
                        )
                    }
                    val rawStorageIds = storageResult.storageIds
                    storageIds = usableStorageIds(rawStorageIds, staScan)
                    if (fileLoadGeneration != generation || camera !== cam) return@launch
                    if (FileOrderProbe.enabled) FileOrderProbe.recordStorageIds(storageIds)
                    if (PhotoGenerationProbe.enabled && staScan) {
                        PhotoGenerationProbe.note(
                            "STA-SCAN",
                            "StorageIDs attempts=$storageAttempts raw=" +
                                rawStorageIds.joinToString(",") { "0x%08X".format(it) } +
                                " usable=" +
                                storageIds.joinToString(",") { "0x%08X".format(it) },
                        )
                    }
                    // ObjectInfo supplies authoritative membership on the standard path. STA direct
                    // must first compare the per-storage handle sets; exposing both slots before
                    // that check can create a filter which hides every object on aggregate cameras.
                    _state.update {
                        it.copy(
                            storageIds = if (cam.staDirectObjectReadValidated) emptyList()
                            else storageIds,
                        )
                    }
                    if (storageIds.isEmpty()) {
                        fileScanHandleSnapshot = null
                        fileLoadPending = false
                        if (knownHandlesCamera === cam && knownHandles.isNotEmpty()) {
                            existingFiles = removeMissingCameraHandles(
                                removedHandles = HashSet(knownHandles),
                                currentHandles = emptySet(),
                            )
                        }
                        knownHandlesCamera = cam
                        knownHandles.clear()
                        handleCatalogStorageCamera = cam
                        handleCatalogStorageIds = emptyList()
                        lastHandleCatalogCheckAtMs = SystemClock.elapsedRealtime()
                        _state.update {
                            it.copy(
                                files = existingFiles,
                                isLoadingFiles = false,
                                hasCompletedFileScan = true,
                            )
                        }
                        if (FileOrderProbe.enabled) {
                            FileOrderProbe.finishScan("complete: no usable storage")
                        }
                        return@launch
                    }

                    val handleResultsByStorage = storageIds.map { storageId ->
                        val startedAtMs = if (FileOrderProbe.enabled) {
                            SystemClock.elapsedRealtime()
                        } else {
                            0L
                        }
                        val queryStorageId = objectHandleQueryStorageId(storageId, staScan)
                        var attempts = 1
                        var result = cam.getObjectHandlesWithStatus(queryStorageId)
                        // Cameras can remain briefly busy after recording or a mode transition.
                        // Retry only DeviceBusy, on every transport, before publishing a catalog.
                        while (!result.successful &&
                            result.responseCode == PtpConstants.DEVICE_BUSY && attempts < 3
                        ) {
                            delay(FILE_SCAN_RETRY_DELAY_MS)
                            attempts++
                            result = cam.getObjectHandlesWithStatus(queryStorageId)
                        }
                        if (PhotoGenerationProbe.enabled && staScan) {
                            val response = result.responseCode?.let { "0x%04X".format(it) }
                                ?: "<transport-error>"
                            val sample = result.handles.take(12).joinToString(",") {
                                "0x%08X".format(it)
                            }
                            PhotoGenerationProbe.note(
                                "STA-SCAN",
                                ("GetObjectHandles storage=0x%08X query=0x%08X " +
                                    "response=%s success=%s source=%s " +
                                    "attempts=%d payloadBytes=%d count=%d sample=[%s] error=%s").format(
                                        storageId,
                                        queryStorageId,
                                        response,
                                        result.successful,
                                        if (result.fromPrefetch) "validation" else "command",
                                        attempts,
                                        result.payloadBytes,
                                        result.handles.size,
                                        sample,
                                        result.error.orEmpty(),
                                    ),
                            )
                        }
                        if (FileOrderProbe.enabled) {
                            FileOrderProbe.recordRawHandles(
                                storageId = storageId,
                                handles = result.handles,
                                elapsedMs = SystemClock.elapsedRealtime() - startedAtMs,
                            )
                        }
                        if (!result.successful) {
                            staScanRequiresReconnect = staScan
                            throw IOException(
                                "GetObjectHandles failed for 0x%08X: %s".format(
                                    storageId,
                                    result.error ?: result.responseCode?.let {
                                        "response=0x%04X".format(it)
                                    } ?: "unknown",
                                ),
                            )
                        }
                        storageId to result
                    }
                    val handleQueriesSucceeded = handleResultsByStorage.all { it.second.successful }
                    val rawHandlesByStorage = handleResultsByStorage.map { (storageId, result) ->
                        storageId to result.handles
                    }
                    val staDirectStorageLayout = if (cam.staDirectObjectReadValidated) {
                        analyzeStaDirectStorageLayout(rawHandlesByStorage)
                    } else {
                        null
                    }
                    if (PhotoGenerationProbe.enabled && staScan && staDirectStorageLayout != null) {
                        val membershipCount = staDirectStorageLayout.storageIdsByHandle.size
                        PhotoGenerationProbe.note(
                            "STA-SCAN",
                            "storage membership mapped=$membershipCount " +
                                "crossSlotOverlap=${staDirectStorageLayout.crossSlotOverlapCount} " +
                                "filterStorageIds=" +
                                staDirectStorageLayout.filterStorageIds.joinToString(",") {
                                    "0x%08X".format(it)
                                }.ifEmpty { "<disabled>" },
                        )
                    }
                    if (fileLoadGeneration != generation || camera !== cam) return@launch
                    if (handleQueriesSucceeded) {
                        val currentHandles = rawHandlesByStorage
                            .flatMapTo(HashSet()) { it.second.asIterable() }
                        val hadKnownBaseline = knownHandlesCamera === cam
                        val delta = if (hadKnownBaseline) {
                            cameraHandleDelta(knownHandles, currentHandles)
                        } else {
                            CameraHandleDelta(emptySet(), emptySet())
                        }
                        if (detectNewHandles && hadKnownBaseline) {
                            newHandlesToReport = delta.added
                        }
                        if (delta.removed.isNotEmpty()) {
                            existingFiles = removeMissingCameraHandles(
                                removedHandles = delta.removed,
                                currentHandles = currentHandles,
                            )
                            existingHandles = existingFiles.asSequence()
                                .mapTo(HashSet()) { it.handle }
                            log { "FILE_SCAN removed handles=${delta.removed.size}" }
                        }
                        // 无论本轮是否允许报告差量，成功取得的完整列表都是下一轮基准。
                        knownHandlesCamera = cam
                        knownHandles.clear()
                        knownHandles.addAll(currentHandles)
                        handleCatalogStorageCamera = cam
                        handleCatalogStorageIds = storageIds
                        lastHandleCatalogCheckAtMs = SystemClock.elapsedRealtime()
                    }
                    val handleOrders = newestFirstHandleOrders(rawHandlesByStorage)
                    if (fileLoadGeneration != generation || camera !== cam) return@launch
                    if (handleOrders.all { it.newestFirstHandles.isEmpty() }) {
                        fileScanHandleSnapshot = null
                        fileLoadPending = false
                        _state.update { it.copy(isLoadingFiles = false, hasCompletedFileScan = true) }
                        if (handleQueriesSucceeded && diskCacheForScan != null) {
                            reconcileThumbnailCache(
                                diskCacheForScan,
                                emptyList(),
                                cam.staDirectObjectReadValidated,
                            )
                        } else {
                            log { "THUMB_CACHE reconcile skipped: handle query failed" }
                        }
                        if (FileOrderProbe.enabled) FileOrderProbe.finishScan("complete: no handles")
                        return@launch
                    }

                    // 每张卡只反转相机的自然顺序。单卡可直接流式读取；双卡稍后用每卡
                    // 当前 head 的真实拍摄时间归并，不能把不透明 handle 做全局数值排序。
                    activeSnapshot = FileScanHandleSnapshot(
                        sessionToken = cam,
                        storageIds = storageIds,
                        handleOrders = handleOrders,
                        handleQueriesSucceeded = handleQueriesSucceeded,
                        staDirectStorageIdsByHandle =
                            staDirectStorageLayout?.storageIdsByHandle.orEmpty(),
                        filterStorageIds = staDirectStorageLayout?.filterStorageIds ?: storageIds,
                    )
                    fileScanHandleSnapshot = activeSnapshot
                    if (FileOrderProbe.enabled) {
                        val nonEmptyOrders = handleOrders.filter {
                            it.newestFirstHandles.isNotEmpty()
                        }
                        if (nonEmptyOrders.size == 1) {
                            FileOrderProbe.recordScheduledHandles(
                                nonEmptyOrders.single().newestFirstHandles
                            )
                        } else {
                            FileOrderProbe.recordScheduledHandles(emptyList())
                            FileOrderProbe.addNote(
                                "dual-card schedule is resolved incrementally by captureDate"
                            )
                        }
                    }
                    remainingHandleOrders = activeSnapshot.remainingAfter(existingHandles)
                }

                if (fileLoadGeneration != generation || camera !== cam) return@launch
                _state.update { it.copy(storageIds = activeSnapshot.filterStorageIds) }
                val nonEmptyRemainingOrders = remainingHandleOrders.filter {
                    it.newestFirstHandles.isNotEmpty()
                }
                val remainingHandleCount = nonEmptyRemainingOrders.sumOf {
                    it.newestFirstHandles.size
                }
                if (remainingHandleCount == 0) {
                    val completedDates = _state.value.files.asSequence()
                        .mapNotNull { it.captureDate?.take(8) }
                        .distinct()
                        .count()
                    if (completedDates > 0) {
                        _recentThumbnailReadyDays.value = maxOf(
                            _recentThumbnailReadyDays.value,
                            completedDates,
                        )
                        _recentThumbnailReady.value = true
                    }
                    if (fileScanHandleSnapshot === activeSnapshot) fileScanHandleSnapshot = null
                    fileLoadPending = false
                    _state.update { it.copy(isLoadingFiles = false, hasCompletedFileScan = true) }
                    if (activeSnapshot.handleQueriesSucceeded && diskCacheForScan != null) {
                        reconcileThumbnailCache(
                            diskCacheForScan,
                            existingFiles,
                            cam.staDirectObjectReadValidated,
                        )
                    }
                    if (FileOrderProbe.enabled) {
                        FileOrderProbe.finishScan("complete: nothing remaining")
                    }
                    return@launch
                }

                val allFiles = existingFiles.toMutableList()
                var publishedFiles = BatchPublishedList.from(existingFiles)
                // 备份模式下同一张照片在两张卡各有一份（handle 不同）：按 名称+精确大小+拍摄时间(±4s容差)
                // 去重，列表只显示一份；溢出/RAW+JPG 分卡等模式互不相同，不受影响。
                val indicesByBucket = HashMap<String, MutableList<Int>>(
                    existingFiles.size + remainingHandleCount
                )
                existingFiles.forEachIndexed { index, file ->
                    indicesByBucket.getOrPut(file.logicalBucketKey()) { ArrayList(1) } += index
                }

                val dynamicDualCardSchedule = activeSnapshot.handleOrders.count {
                    it.newestFirstHandles.isNotEmpty()
                } > 1
                val scanBatchPolicy = CachedThumbnailBatchPolicy()
                var stopAtPhotoRange = false
                val nextScanBatchSize: () -> Int = {
                    // Foreground work may start after the preceding batch has completed.
                    if (transfersBusyFlow.value || remoteActiveFlow.value || fhdActiveFlow.value ||
                        effectPreviewActiveFlow.value
                    ) scanBatchPolicy.complete(0, false)
                    scanBatchPolicy.size
                }
                val publishBatch: suspend (List<NikonCamera.FileInfo>, Int, Int) -> Unit =
                    { rawBatch, loaded, total ->
                    val batch = if (cam.staDirectObjectReadValidated &&
                        activeSnapshot.staDirectStorageIdsByHandle.isNotEmpty()
                    ) {
                        rawBatch.map { file ->
                            val memberships = activeSnapshot.staDirectStorageIdsByHandle[file.handle]
                                .orEmpty()
                            if (memberships.isEmpty() || memberships == file.storageIds) file
                            else file.copy(storageIds = memberships)
                        }
                    } else {
                        rawBatch
                    }
                    val publishedSizeBeforeBatch = publishedFiles.size
                    val configuredDays = thumbnailLoadingDaysFlow.value
                    val currentRange = newestCaptureDaysRange(
                        (publishedFiles.asSequence() + batch.asSequence()).asIterable(),
                        configuredDays,
                    )
                    val rangeBoundaryReached = crossedPhotoLoadingRange(currentRange, batch)
                    val acceptedBatch = if (rangeBoundaryReached && currentRange != null) {
                        batch.filter { file ->
                            file.captureDate == null || currentRange.containsCaptureDate(file.captureDate)
                        }
                    } else {
                        batch
                    }
                    val additions = ArrayList<NikonCamera.FileInfo>(acceptedBatch.size)
                    val replacements = HashMap<Int, NikonCamera.FileInfo>()
                    acceptedBatch.forEach { file ->
                        val bucket = indicesByBucket.getOrPut(file.logicalBucketKey()) { ArrayList(1) }
                        val existingIndex = bucket.firstOrNull { isSameLogicalPhoto(allFiles[it], file) }
                        if (existingIndex == null) {
                            bucket += allFiles.size
                            allFiles += file
                            additions += file
                        } else {
                            val existing = allFiles[existingIndex]
                            val merged = mergeStorageMembership(
                                existing,
                                file,
                            )
                            if (merged !== existing) {
                                allFiles[existingIndex] = merged
                                if (existingIndex < publishedSizeBeforeBatch) {
                                    replacements[existingIndex] = merged
                                } else {
                                    // 双卡的同一照片可能同时出现在当前批次：它尚未发布，
                                    // 直接更新本批新增项，不能把它当作旧快照下标。
                                    additions[existingIndex - publishedSizeBeforeBatch] = merged
                                }
                            }
                        }
                    }
                    publishedFiles = publishedFiles.withBatch(replacements, additions)
                    val snapshot: List<NikonCamera.FileInfo> = publishedFiles
                    // onBatch may run on the protocol IO dispatcher. Validate and publish on Main
                    // as one non-suspending section: otherwise a replacement connection could
                    // slip between the stale-session check and these session-global writes.
                    val accepted = withContext(Dispatchers.Main.immediate) {
                        if (fileLoadGeneration != generation || camera !== cam) {
                            false
                        } else {
                            // A cancelled batch is not resumable until its rows are actually
                            // published. Keep the snapshot marker in this same accepted section.
                            activeSnapshot.markProcessed(acceptedBatch.map { it.handle })
                            acceptedBatch.forEach { file -> indexedCameraFiles[file.handle] = file }
                            replacements.values.forEach(::recordBackupThumbnailAliases)
                            additions.forEach(::recordBackupThumbnailAliases)
                            _state.update {
                                it.copy(files = snapshot, isLoadingFiles = loaded < total)
                            }
                            true
                        }
                    }
                    if (accepted) {
                        if (FileOrderProbe.enabled && dynamicDualCardSchedule) {
                            FileOrderProbe.appendScheduledHandles(acceptedBatch.map { it.handle })
                        }
                        if (PhotoGenerationProbe.enabled && cam.staDirectObjectReadValidated) {
                            cam.staDirectMetadataDiagnosticReports.forEach { diagnostic ->
                                if (reportedStaMetadataCamera === cam &&
                                    reportedStaMetadataDiagnostics.add(diagnostic)
                                ) {
                                    PhotoGenerationProbe.note("STA-SCAN", diagnostic)
                                }
                            }
                        }
                        if (newHandlesToReport.isNotEmpty() && additions.isNotEmpty()) {
                            scanDiscoveredMedia += additions.filter { file ->
                                file.handle in newHandlesToReport && isAutoTransferMedia(file)
                            }
                        }
                        // The photo loading range is a request boundary, not merely a UI filter.
                        // Do not enqueue out-of-range additions during the initial catalog scan;
                        // otherwise the grid hides them but the camera still streams every
                        // thumbnail in the background.
                        val thumbnailRange = newestCaptureDaysRange(
                            snapshot,
                            thumbnailLoadingDaysFlow.value,
                        )
                        val thumbnailBatch = additions.filter { file ->
                            thumbnailRange == null ||
                                file.captureDate == null ||
                                thumbnailRange.containsCaptureDate(file.captureDate)
                        }
                        val allCached = prefetchPublishedFileBatch(
                            // 双卡备份模式下，原始 batch 可能包含不会单独显示的重复副本；
                            // 只为本批真正加入列表的逻辑照片获取一次缩略图。
                            batch = thumbnailBatch,
                            expectedCamera = cam,
                            expectedGeneration = generation,
                        )
                        // Keep the first out-of-range date as the boundary evidence. Passing only
                        // the filtered thumbnail batch would hide that evidence and leave rating
                        // waiting even though the selected photo days are complete.
                        updateRecentThumbnailReady(snapshot, batch, loaded, total)
                        scanBatchPolicy.complete(additions.size, allCached)
                        stopAtPhotoRange = rangeBoundaryReached
                    } else {
                        scanBatchPolicy.complete(0, false)
                    }
                }
                if (PhotoGenerationProbe.enabled && cam.staDirectObjectReadValidated) {
                    PhotoGenerationProbe.note(
                        "STA-SCAN",
                        "direct catalog started handles=$remainingHandleCount " +
                            "index=GetObjectsMetaData fallbackHeaderBytes=" +
                            NikonCamera.STA_DIRECT_CATALOG_HEADER_BYTES,
                    )
                }
                val allObjectInfoSucceeded = if (cam.staDirectObjectReadValidated) {
                    cam.streamStaDirectMergedFileInfo(
                        newestFirstHandlesByStorage = nonEmptyRemainingOrders.map { order ->
                            order.storageId to order.newestFirstHandles
                        },
                        storageIds = storageIds,
                        batchSize = FILE_THUMBNAIL_PIPELINE_BATCH_SIZE,
                        nextBatchSize = nextScanBatchSize,
                        onBatch = publishBatch,
                        stopAfterBatch = { stopAtPhotoRange },
                    )
                } else {
                    val handleRuns = nonEmptyRemainingOrders.flatMap {
                        splitNewestFirstHandleRuns(it.newestFirstHandles)
                    }
                    if (com.ztransfer.BuildConfig.DEBUG) {
                        PreviewPhotoDeleteDiagnostics.note(
                            "scan runs=${handleRuns.size} heads=" +
                                handleRuns.take(12).joinToString(",") { "0x%08X".format(it.first()) },
                        )
                    }
                    if (handleRuns.size == 1) {
                        cam.streamFileInfo(
                            handles = handleRuns.single(),
                            batchSize = FILE_THUMBNAIL_PIPELINE_BATCH_SIZE,
                            fastFirstBatch = true,
                            nextBatchSize = nextScanBatchSize,
                            onBatch = publishBatch,
                            stopAfterBatch = { stopAtPhotoRange },
                        )
                    } else {
                        cam.streamMergedFileInfo(
                            newestFirstHandlesByStorage = handleRuns,
                            batchSize = FILE_THUMBNAIL_PIPELINE_BATCH_SIZE,
                            fastFirstBatch = true,
                            nextBatchSize = nextScanBatchSize,
                            onBatch = publishBatch,
                            stopAfterBatch = { stopAtPhotoRange },
                        )
                    }
                }

                if (PhotoGenerationProbe.enabled && cam.staAlbumAccessValidated) {
                    PhotoGenerationProbe.note(
                        "STA-SCAN",
                        "metadata complete mode=" +
                            (if (cam.staDirectObjectReadValidated) "direct" else "object-info") +
                            " success=$allObjectInfoSucceeded " +
                            "requested=$remainingHandleCount files=${allFiles.size}",
                    )
                    if (cam.staDirectObjectReadValidated) {
                        PhotoGenerationProbe.note(
                            "STA-CACHE",
                            "scan thumbnail diskHits=$staScanThumbnailDiskHits " +
                                "diskMisses=$staScanThumbnailDiskMisses " +
                                "entries=${diskCacheForScan?.cachedNames()?.size ?: 0}",
                        )
                    }
                }

                if (fileLoadGeneration != generation || camera !== cam) return@launch
                if (stopAtPhotoRange) {
                    // Keep the handle snapshot and its unprocessed tail for a later range
                    // expansion. The currently selected days are a complete, usable list.
                    photoRangeScanStopped = true
                    val boundedDates = _state.value.files.asSequence()
                        .mapNotNull { it.captureDate?.take(8) }
                        .distinct()
                        .count()
                    _recentThumbnailReadyDays.value = maxOf(
                        _recentThumbnailReadyDays.value,
                        boundedDates,
                    )
                    _recentThumbnailReady.value = true
                    fileLoadPending = false
                    _state.update { it.copy(isLoadingFiles = false, hasCompletedFileScan = true) }
                    log { "FILE_SCAN bounded at ${thumbnailLoadingDaysFlow.value} shooting days files=${allFiles.size}" }
                    return@launch
                }
                photoRangeScanStopped = false
                if (fileScanHandleSnapshot === activeSnapshot) fileScanHandleSnapshot = null
                fileLoadPending = false
                log { "FILE_SCAN done files=${allFiles.size}" }
                _state.update { it.copy(isLoadingFiles = false, hasCompletedFileScan = true) }
                if (scanDiscoveredMedia.isNotEmpty()) {
                    _newMediaFiles.emit(NewCameraMedia(cam, scanDiscoveredMedia))
                }
                if (activeSnapshot.handleQueriesSucceeded && allObjectInfoSucceeded &&
                    diskCacheForScan != null
                ) {
                    reconcileThumbnailCache(
                        diskCacheForScan,
                        allFiles,
                        cam.staDirectObjectReadValidated,
                    )
                } else if (!activeSnapshot.handleQueriesSucceeded || !allObjectInfoSucceeded) {
                    // 任一 ObjectInfo 没有明确返回时都不能据此判定照片已从卡中删除。
                    log { "THUMB_CACHE reconcile skipped: incomplete handle/ObjectInfo responses" }
                }
                if (FileOrderProbe.enabled) {
                    FileOrderProbe.finishScan("complete: files=${allFiles.size}")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 进入监看/大图的正常抢占：保留已加载部分与 pending。大图同会话复用 handles；
                // 监看退出仍重新获取 handles，以包含监看期间新增的照片。
                if (FileOrderProbe.enabled) FileOrderProbe.finishScan("paused/cancelled")
                throw e
            } catch (e: Exception) {
                // 扫描中断：保留已发布部分；STA 目录入口连续失败时立即重建会话。
                log { "FILE_SCAN failed: ${e.javaClass.simpleName}: ${e.message.orEmpty()}" }
                if (fileLoadGeneration == generation && camera === cam) {
                    fileScanHandleSnapshot = null
                    fileLoadPending = false
                    _state.update { it.copy(isLoadingFiles = false) }
                    // Three response-level retries already cover a brief DeviceBusy. Continuing
                    // to poll the same rejected STA session would be an unbounded battery/network
                    // loop; reconnect so Nikon can publish a fresh capability set.
                    if (staScanRequiresReconnect) onCameraTransportLost(cam)
                }
                if (FileOrderProbe.enabled) {
                    FileOrderProbe.finishScan(
                        "failed: ${e.javaClass.simpleName}: ${e.message.orEmpty()}"
                    )
                }
            } finally {
                // 新会话可能已启动了下一轮加载；旧任务的迟到 finally 不得把新任务的
                // loading 状态清掉。
                if (fileLoadJob === coroutineContext[Job]) {
                    fileLoadJob = null
                    _state.update { it.copy(isLoadingFiles = false) }
                }
            }
        }
        fileLoadJob = job
        job.start()
    }

    /**
     * Rating passes start after the completed thumbnail batch crosses the selected
     * shooting-date boundary. Local cache hits still run through this same fast path;
     * they never enter the camera gate.
     */
    private fun updateRecentThumbnailReady(
        published: List<NikonCamera.FileInfo>,
        completedBatch: List<NikonCamera.FileInfo>,
        loaded: Int,
        total: Int,
    ) {
        if (published.isEmpty()) return
        val dates = published.asSequence().mapNotNull { it.captureDate?.take(8) }
            .distinct().toList()
        // A card may contain fewer than three shooting days. Once the authoritative list and
        // its final thumbnail batch are complete, that shorter range is already definitive.
        if (loaded >= total && dates.isNotEmpty()) {
            _recentThumbnailReadyDays.value = maxOf(_recentThumbnailReadyDays.value, dates.size)
            _recentThumbnailReady.value = true
            return
        }
        var readyDays = _recentThumbnailReadyDays.value
        dates.forEachIndexed { index, date ->
            if (completedBatch.any { it.captureDate?.take(8)?.let { d -> d < date } == true }) {
                readyDays = maxOf(readyDays, index + 1)
            }
        }
        _recentThumbnailReadyDays.value = readyDays
        val requiredDays = thumbnailLoadingDaysFlow.value.takeIf { it > 0 } ?: 3
        if (readyDays >= requiredDays) _recentThumbnailReady.value = true
    }

    internal fun onPreviewPhotoDeleteResult(
        cam: NikonCamera,
        files: List<NikonCamera.FileInfo>,
        results: List<PreviewPhotoDeleteResult>,
    ) {
        if (camera !== cam) return
        val publishedFiles = _state.value.files
        val removed = files.zip(results).mapNotNullTo(HashSet()) { (file, result) ->
            if (result != PreviewPhotoDeleteResult.Deleted) return@mapNotNullTo null
            val row = publishedFiles.firstOrNull { published ->
                published.handle == file.handle || published.backupCopies.any { it.handle == file.handle }
            }
            file.handle.takeIf { row == null || matchesPublishedPreviewPhotoDeleteTarget(file, row) }
        }
        if (removed.isNotEmpty()) {
            // Reuse the original scan and skip only handles the camera confirmed absent.
            fileScanHandleSnapshot?.takeIf { it.belongsTo(cam) }?.markProcessed(removed)
            if (knownHandlesCamera === cam && knownHandles.containsAll(removed)) {
                applyIdleHandleCatalog(cam, knownHandles - removed)
            } else {
                val remaining = if (knownHandlesCamera === cam) knownHandles.toMutableSet() else HashSet()
                remaining.addAll(indexedCameraFiles.keys)
                publishedFiles.forEach { remaining += it.handle }
                remaining.removeAll(removed)
                removeMissingCameraHandles(removed, remaining)
                if (knownHandlesCamera === cam) knownHandles.removeAll(removed)
            }
        }
        if (results.any { it == PreviewPhotoDeleteResult.TransportLost ||
                it == PreviewPhotoDeleteResult.UnconfirmedTransportLost
            }) onCameraTransportLost(cam)
    }

    fun getCamera(): NikonCamera? = camera

    /**
     * 前台交互已确认命令通道不可再复用（例如读到半包时超时）。
     * 只接受当前实例的报告，避免旧会话的迟到异常拆掉已经重连好的新会话。
     */
    fun onCameraTransportLost(failedCamera: NikonCamera) {
        if (camera !== failedCamera) return
        fileLoadJob?.cancel()
        camera = null
        keepaliveJob?.cancel()
        eventPollJob?.cancel()
        if (failedCamera.connectionType == CameraConnectionType.WIFI) releaseSessionWifiLock()
        _state.update {
            it.copy(
                isConnectedToCamera = false,
                isConnecting = false,
                wifiConnectionStatus = if (
                    failedCamera.connectionType == CameraConnectionType.WIFI
                ) {
                    WifiConnectionStatus.RECONNECTING
                } else {
                    it.wifiConnectionStatus
                }
            )
        }
        viewModelScope.launch {
            failedCamera.close()
            reconnectSelectedTransport()
        }
    }

    /** 内存缓存的同步只读引用（未缓存返回 null,绝不发起取图）。仅主线程,与缓存同约束。 */
    fun cachedThumbnail(handle: Int): ImageBitmap? =
        thumbnailCache.get(handle)
            ?: backupThumbnailPrimaryByHandle[handle]?.let(thumbnailCache::get)

    /**
     * 加载指定文件的缩略图（用于可见格子/预览/队列小图）。三级查找：
     * 内存 LRU → 磁盘缓存（毫秒级解码）→ 相机 GetThumb（取到即落盘 + 入内存）。
     * 确认无缩略图的负缓存直接返回 null。同 handle 的并发请求共享同一次取图。
     * 磁盘键是"文件名+大小+拍摄时间"的稳定身份，与会话级 handle 无关——断线重连
     * 后不必重新向相机拉图。相机未连接时磁盘命中仍可显示。
     * [allowRemote] 为 false 时只走内存/磁盘路径；用于大图打开期间暂停底层网格的
     * GetThumb，关闭后调用方以 true 重试即可恢复。
     *
     * 传输进行中也允许请求：离开传输页时，无线普通文件每 4MB、超过 512MB 每 32MB 让路；
     * USB 与传输页内的无线高吞吐模式，大文件/续传每 64MB 让路，普通文件 GetObject 需等当前文件。
     */
    suspend fun loadThumbnail(
        file: NikonCamera.FileInfo,
        allowRemote: Boolean = true,
    ): ImageBitmap? {
        val handle = file.handle
        cachedThumbnail(handle)?.let { return it }
        if (handle in noThumbHandles) {
            thumbnailDiagnostic(file) { "visible skipped: negative-cache hit" }
            return null
        }
        // 大图预览期间，底层照片网格仍可读取手机上的磁盘缓存，但不能再向相机发
        // GetThumb。关闭大图后调用方会用 allowRemote=true 重新进入；当前大图仅在
        // FHD 不可用时显式放开远程缩略图作为兜底。
        loadThumbnailFromDisk(file)?.let { return it }
        if (!allowRemote) return null
        // 后台可能先一步开始同一 handle 的落盘请求；等它结束后直接从磁盘解码，
        // 不在 remoteThumbGate 后面再排一条重复 GetThumb。
        inflightPrefetches[handle]?.let { prefetch ->
            try {
                prefetch.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 自己被取消（格子滚出屏幕）要传播；若只是旧后台顺序被日期/列表更新取消，
                // 当前可见格仍应接手正常加载。
                if (!currentCoroutineContext().isActive) throw e
            } catch (_: Exception) {
                // 瞬时失败不负缓存，继续走正常可见格加载路径重试。
            }
            thumbnailCache.get(handle)?.let { return it }
            if (handle in noThumbHandles) {
                thumbnailDiagnostic(file) { "visible skipped: prefetch negative-cache hit" }
                return null
            }
            loadThumbnailFromDisk(file)?.let { return it }
        }
        if (!newObjectThumbnailRetries.canAttempt(handle, SystemClock.elapsedRealtime())) return null
        // 复用进行中的请求（跳过已被取消但尚未从表中清理的条目）。
        val entry = inflightThumbs[handle]?.takeIf { !it.deferred.isCancelled }
            ?: InflightThumb(viewModelScope.async { fetchAndDecodeThumb(file) })
                .also { inflightThumbs[handle] = it }
        return awaitInflightThumbnail(handle, entry)
    }

    private suspend fun awaitInflightThumbnail(handle: Int, entry: InflightThumb): ImageBitmap? {
        entry.waiters++
        try {
            return entry.deferred.await()   // 调用方被取消时在此抛出并传播，不能吞掉
        } finally {
            entry.waiters--
            if (entry.waiters == 0) {
                // 最后一个等待者离开：请求仍未完成说明所有调用方都已取消（滚出屏幕），
                // 连带取消底层请求，别让排队的 GetThumb 挤占后续可见格子的加载。
                if (!entry.deferred.isCompleted) entry.deferred.cancel()
                if (inflightThumbs[handle] === entry) inflightThumbs.remove(handle)
            }
        }
    }

    /**
     * 后台填充专用：确保缩略图字节已在【磁盘】缓存——不解码、不写内存 LRU。
     * 返回 true 表示已可用（内存/磁盘/确认无图）。
     *
     * 为什么不复用 [loadThumbnail]：内存 LRU 只装得下几百张解码位图，全量扫描若逐张
     * 解码入内存，扫到后面会把前面（以及视口附近）的全部挤出去——扫描白跑，还破坏
     * 可见区缓存。落盘不占堆内存，几千张也只有几十 MB；格子滚到时从磁盘毫秒级解码。
     */
    suspend fun prefetchThumbnail(file: NikonCamera.FileInfo, onCacheHit: () -> Unit = {}): Boolean {
        val handle = file.handle
        if (handle in noThumbHandles) return true
        val expectedCamera = camera ?: return false
        val expectedCacheGeneration = thumbnailCacheSessionGeneration
        val diskCache = activeThumbnailDiskCache ?: return false
        val cacheFileName = thumbnailDiskCacheFileName(file)
        val cached = withContext(Dispatchers.IO) {
            diskCache.findCachedFile(
                cacheFileName,
                legacyThumbnailDiskCacheFileName(file),
                alternateThumbnailDiskCacheFileName(file),
            )
        }
        if (expectedCamera.staDirectObjectReadValidated) {
            if (cached != null) staScanThumbnailDiskHits++ else staScanThumbnailDiskMisses++
        }
        if (cached != null) {
            onCacheHit()
            if (camera === expectedCamera && thumbnailCacheSessionGeneration == expectedCacheGeneration) {
                publishThumbnailReady(handle)
            }
            return true
        }
        if (!newObjectThumbnailRetries.canAttempt(handle, SystemClock.elapsedRealtime())) return false
        // 所有格式都随当前批次取图；STA 的 NEF/视频同样走有界读取，不跳过或假报完成。
        if (thumbnailDiskWritesBlocked) return false
        // 可见格子正在取同一张：共乘同一次请求（结果会自动落盘）。作为共同等待者，
        // 即使格子滚出屏幕取消了自己的等待，本次共乘也会把请求保活到完成——
        // 用户来回翻动导致的“格子请求发出又取消”绝不会让这张图两头落空。
        inflightThumbs[handle]?.takeIf { !it.deferred.isCancelled }?.let { entry ->
            // 直接加入已知请求；重走 loadThumbnail 的磁盘入口，会在该请求刚落盘、
            // 尚未解码完时并发解码同一张图，并重复准备纹理与发布 ready 通知。
            return awaitInflightThumbnail(handle, entry) != null || handle in noThumbHandles
        }
        inflightPrefetches[handle]?.let { return it.await() }
        val completion = CompletableDeferred<Boolean>()
        inflightPrefetches[handle] = completion
        return try {
            val result = fetchThumbnailToDisk(
                expectedCamera,
                expectedCacheGeneration,
                file,
                diskCache,
                cacheFileName,
            )
            completion.complete(result)
            result
        } catch (e: Throwable) {
            if (e !is CancellationException) {
                deferNewObjectThumbnail(file, expectedCamera, expectedCacheGeneration)
                thumbnailDiagnostic(file, failure = true) {
                    "background failed ${e.javaClass.simpleName}: ${e.message}"
                }
            }
            completion.completeExceptionally(e)
            throw e
        } finally {
            if (inflightPrefetches[handle] === completion) inflightPrefetches.remove(handle)
        }
    }

    /**
     * 冷缓存文件扫描流水线：一批 ObjectInfo 发布后，在释放相机锁的窗口内依次缓存同批
     * 缩略图，完成后才读取下一批。切回 Main 保证缩略图共享表仍只在单线程访问；实际
     * PTP 和磁盘 IO 会由各自实现切到 IO 调度器，不会阻塞界面线程。
     */
    private suspend fun prefetchPublishedFileBatch(
        batch: List<NikonCamera.FileInfo>,
        expectedCamera: NikonCamera,
        expectedGeneration: Long,
    ): Boolean = withContext(Dispatchers.Main.immediate) {
        var allCached = batch.isNotEmpty()
        val allowedRange = newestCaptureDaysRange(
            state.value.files.asSequence().plus(batch.asSequence()).asIterable(),
            thumbnailLoadingDaysFlow.value,
        )
        for (file in batch) {
            // The scan still publishes the complete ObjectInfo catalog, but thumbnail requests
            // outside the selected newest shooting-day boundary are deferred entirely.
            if (allowedRange != null && file.captureDate != null &&
                !allowedRange.containsCaptureDate(file.captureDate)
            ) {
                continue
            }
            if (camera !== expectedCamera || fileLoadGeneration != expectedGeneration ||
                !state.value.isConnectedToCamera
            ) {
                return@withContext false
            }
            // 用户前台任务优先；本批未完成项会在完整扫描后的补漏阶段重试。
            if (transfersBusyFlow.value || remoteActiveFlow.value || fhdActiveFlow.value ||
                effectPreviewActiveFlow.value
            ) {
                return@withContext false
            }
            try {
                var hit = false
                val cached = prefetchThumbnail(file) { hit = true }
                allCached = allCached && hit
                if (cached) thumbnailFillQueue.markSettled(file.handle)
                if (!cached && thumbnailDiskWritesBlocked) return@withContext false
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                allCached = false
                // 单张瞬时失败不阻塞后续文件信息；完整扫描结束后还会统一补漏。
                log { "THUMB_PIPELINE item failed handle=${file.handle}: $e" }
            }
        }
        allCached
    }

    private suspend fun fetchThumbnailToDisk(
        expectedCamera: NikonCamera,
        expectedCacheGeneration: Long,
        file: NikonCamera.FileInfo,
        diskCache: ThumbnailDiskCache.CameraCache,
        cacheFileName: String,
    ): Boolean {
        val handle = file.handle
        val bytes = remoteThumbGate.withPermit {
            if (camera !== expectedCamera) return@withPermit null
            thumbnailDiagnostic(file) { "request background" }
            if (FileOrderProbe.enabled) {
                getRemoteThumbnailProbed(expectedCamera, file, "background")
            } else {
                expectedCamera.getThumbnail(
                    handle, visible = false, file = file,
                    retryNewObject = newObjectThumbnailRetries.isRetry(handle),
                )
            }
        }   // 瞬时失败会抛出，由扫描循环按单张失败处理
        if (camera !== expectedCamera ||
            thumbnailCacheSessionGeneration != expectedCacheGeneration
        ) return false
        if (bytes == null || bytes.isEmpty()) {
            if (deferNewObjectThumbnail(file, expectedCamera, expectedCacheGeneration)) return false
            // 与可见格子的取图规则一致：STA RAW/视频的有界探测可能只是暂未取到，
            // 不能写入“确认无图”缓存或标记完成；保留后续补漏/可见加载的重试机会。
            if (expectedCamera.staDirectObjectReadValidated && file.extension != ".jpg") {
                thumbnailDiagnostic(file, failure = true) {
                    "background empty bytes=${bytes?.size ?: 0} negativeCache=false"
                }
                return false
            }
            noThumbHandles.add(handle)
            thumbnailDiagnostic(file, failure = true) {
                "background empty bytes=${bytes?.size ?: 0} negativeCache=true"
            }
            return true
        }
        val written = withContext(Dispatchers.IO) { diskCache.write(cacheFileName, bytes) }
        thumbnailDiagnostic(file, failure = !written) {
            "background bytes=${bytes.size} diskWrite=$written"
        }
        if (!written && camera === expectedCamera &&
            thumbnailCacheSessionGeneration == expectedCacheGeneration &&
            activeThumbnailDiskCache === diskCache
        ) {
            thumbnailDiskWritesBlocked = true
            log { "THUMB_CACHE write failed; stop background fill for this connection" }
        }
        if (written && camera === expectedCamera &&
            thumbnailCacheSessionGeneration == expectedCacheGeneration &&
            activeThumbnailDiskCache === diskCache
        ) publishThumbnailReady(handle)
        return written
    }

    /** 仅包裹现有 GetThumb 事务记录实际进相机通道的顺序；Debug 不增加任何相机请求。 */
    private suspend fun getRemoteThumbnailProbed(
        cam: NikonCamera,
        file: NikonCamera.FileInfo,
        lane: String,
    ): ByteArray? {
        val handle = file.handle
        val sequence = if (FileOrderProbe.enabled) {
            FileOrderProbe.beginThumbnail(handle, lane)
        } else {
            -1
        }
        return try {
            val bytes = cam.getThumbnail(
                handle, visible = lane == "visible", file = file,
                retryNewObject = newObjectThumbnailRetries.isRetry(handle),
            )
            if (FileOrderProbe.enabled) {
                FileOrderProbe.finishThumbnail(
                    sequence = sequence,
                    outcome = if (bytes == null || bytes.isEmpty()) "no-thumbnail" else "ok",
                    byteCount = bytes?.size,
                )
            }
            bytes
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (FileOrderProbe.enabled) {
                FileOrderProbe.finishThumbnail(sequence, "cancelled", null)
            }
            throw e
        } catch (e: Exception) {
            if (FileOrderProbe.enabled) {
                FileOrderProbe.finishThumbnail(
                    sequence,
                    "error:${e.javaClass.simpleName}",
                    null,
                )
            }
            throw e
        }
    }

    /**
     * 裁掉缩略图里烘焙的黑边：相机把 3:2（照片）/16:9（视频）画面塞进 4:3 缩略图，
     * 上下（竖构图时罕见地左右）带黑条。从四边向内逐行/列扫描，一条线上 ≥97% 采样点
     * 近黑即算黑边；黑边必须两侧成对且近似对称（letterbox 的特征），否则视为画面自身的
     * 暗部，不裁。扫描越过 [BAR_MAX_FRACTION] 上限（整图偏暗，如夜景）也不裁。
     * 检出后每侧多裁 1px，吃掉 JPEG 在黑边交界处的灰色过渡线，边缘干净"刚刚好"。
     * 仅在解码时执行一次（后台线程），结果入缓存，滚动与传输热路径零开销。
     */
    private fun cropLetterbox(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 16 || h < 16) return src
        val buf = IntArray(maxOf(w, h))

        // 横线（y 行）或竖线（x 列）是否几乎全为近黑像素。隔点采样，量级仅几千次整数比较。
        fun lineIsBlack(index: Int, horizontal: Boolean): Boolean {
            val n = if (horizontal) w else h
            if (horizontal) src.getPixels(buf, 0, w, 0, index, w, 1)
            else src.getPixels(buf, 0, 1, index, 0, 1, h)
            var dark = 0
            var total = 0
            var i = 0
            while (i < n) {
                val p = buf[i]
                if ((p ushr 16 and 0xFF) < BAR_BLACK_MAX &&
                    (p ushr 8 and 0xFF) < BAR_BLACK_MAX &&
                    (p and 0xFF) < BAR_BLACK_MAX
                ) dark++
                total++
                i += 2
            }
            return dark * 100 >= total * 97
        }

        // 从两端向内数黑线；不成对/不对称/越过上限均按"无黑边"处理，成对时各 +1px 裁掉过渡线。
        fun scanPair(size: Int, isBlack: (Int) -> Boolean): Pair<Int, Int> {
            val limit = (size * BAR_MAX_FRACTION).toInt()
            var a = 0
            while (a < limit && isBlack(a)) a++
            var b = 0
            while (b < limit && isBlack(size - 1 - b)) b++
            return if (a == 0 || b == 0 || a >= limit || b >= limit || kotlin.math.abs(a - b) > 3) 0 to 0
            else a + 1 to b + 1
        }

        val (top, bottom) = scanPair(h) { y -> lineIsBlack(y, horizontal = true) }
        val (left, right) = scanPair(w) { x -> lineIsBlack(x, horizontal = false) }
        if (top == 0 && left == 0) return src
        return Bitmap.createBitmap(src, left, top, w - left - right, h - top - bottom)
    }

    /**
     * 视频封面黑边兜底：[cropLetterbox] 的逐行严判（97% 近黑、两侧对称、15% 上限）对视频
     * 缩略图容易失手——16:9 塞 4:3 的黑边本就贴着 12.5%/侧的上限，画面暗部与黑边粘连或
     * 噪声稍大就整体放弃。视频画面固定 16:9：若裁后仍明显高于 16:9，量一下"裁到 16:9 会
     * 去掉的上下带"的**平均亮度**，确实近黑才居中裁掉——刚好裁到内容边缘，不多裁（多裁
     * 内容放大就糊）。均值判据比逐行判据宽容（几个噪点拉不动均值），又不会误裁真实暗景
     * （画面均值远高于黑条）。每侧多裁 1px 吃掉交界灰线，与 [cropLetterbox] 同规。
     */
    private fun cropVideoBars(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 16 || h < 16) return src
        val cut = (h - w * 9 / 16) / 2
        if (cut < 2 || h - (cut + 1) * 2 < 8) return src   // 已接近 16:9 或图太小，无带可裁
        val buf = IntArray(w)
        fun bandIsDark(y0: Int, y1: Int): Boolean {
            var sum = 0L
            var cnt = 0
            var y = y0
            while (y < y1) {
                src.getPixels(buf, 0, w, 0, y, w, 1)
                var x = 0
                while (x < w) {
                    val p = buf[x]
                    sum += maxOf(p ushr 16 and 0xFF, p ushr 8 and 0xFF, p and 0xFF)
                    cnt++
                    x += 2
                }
                y += 2
            }
            return cnt > 0 && sum < cnt.toLong() * BAR_AVG_MAX
        }
        if (!bandIsDark(0, cut) || !bandIsDark(h - cut, h)) return src
        return Bitmap.createBitmap(src, 0, cut + 1, w, h - (cut + 1) * 2)
    }

    private suspend fun loadThumbnailFromDisk(file: NikonCamera.FileInfo): ImageBitmap? {
        val diskCache = activeThumbnailDiskCache ?: return null
        val expectedCacheGeneration = thumbnailCacheSessionGeneration
        val cacheFileName = thumbnailDiskCacheFileName(file)
        val cached = withContext(Dispatchers.IO) {
            diskCache.findCachedFile(
                cacheFileName,
                legacyThumbnailDiskCacheFileName(file),
                alternateThumbnailDiskCacheFileName(file),
            )?.let { disk ->
                // Keep file lookup and stat in one IO visit. Retain a failed stat with its file
                // so the existing cancellation/error handling below can clean the right cache.
                disk to runCatching {
                    if (disk.isFile) runCatching { disk.length() }.getOrDefault(0L) else 0L
                }
            }
        } ?: return null
        if (thumbnailCacheSessionGeneration != expectedCacheGeneration) return null
        val disk = cached.first
        return try {
            val encodedSize = cached.second.getOrThrow()
            if (encodedSize <= 0L) {
                withContext(Dispatchers.IO) { diskCache.remove(cacheFileName, disk) }
                thumbnailDiagnostic(file, failure = true) { "disk empty; bad cache removed" }
                return null
            }
            decodeThumbnailFile(
                file = file,
                encodedSize = encodedSize,
                diskCache = diskCache,
                cacheFileName = cacheFileName,
                disk = disk,
                expectedCacheGeneration = expectedCacheGeneration,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // 本地坏缓存不能让格子的加载协程失败；删掉后，允许远程的调用会正常重取。
            withContext(Dispatchers.IO) { diskCache.remove(cacheFileName, disk) }
            thumbnailDiagnostic(file, failure = true) {
                "disk failed ${e.javaClass.simpleName}: ${e.message}; bad cache removed"
            }
            log { "THUMB disk decode failed handle=${file.handle}: ${e.javaClass.simpleName}" }
            null
        }
    }

    private suspend fun fetchAndDecodeThumb(file: NikonCamera.FileInfo): ImageBitmap? {
        val handle = file.handle
        val expectedCamera = camera
        val expectedCacheGeneration = thumbnailCacheSessionGeneration
        return try {
            // 创建共享远程请求前已经查过一次磁盘；排队期间后台可能刚好写入，再查一次
            // 可避免一条重复的 GetThumb。
            loadThumbnailFromDisk(file)?.let { return it }
            if (expectedCamera == null ||
                !newObjectThumbnailRetries.canAttempt(handle, SystemClock.elapsedRealtime())
            ) return null
            val diskCache = activeThumbnailDiskCache
            val cacheFileName = thumbnailDiskCacheFileName(file)
            val bytes = remoteThumbGate.withPermit {
                if (camera !== expectedCamera) return@withPermit null
                thumbnailDiagnostic(file) { "request visible" }
                if (FileOrderProbe.enabled) {
                    getRemoteThumbnailProbed(expectedCamera, file, "visible")
                } else {
                    expectedCamera.getThumbnail(
                        handle, visible = true, file = file,
                        retryNewObject = newObjectThumbnailRetries.isRetry(handle),
                    )
                }
            }
            if (camera !== expectedCamera ||
                thumbnailCacheSessionGeneration != expectedCacheGeneration
            ) return null
            if (bytes == null || bytes.isEmpty()) {
                if (deferNewObjectThumbnail(file, expectedCamera, expectedCacheGeneration)) return null
                // Direct STA RAW/video only performed a bounded fallback probe. Null is not the
                // camera's authoritative NoThumbnail response, so a later visible retry remains valid.
                if (!(expectedCamera.staDirectObjectReadValidated && file.extension != ".jpg")) {
                    noThumbHandles.add(handle)
                }
                thumbnailDiagnostic(file, failure = true) {
                    "visible empty bytes=${bytes?.size ?: 0} negativeCache=${handle in noThumbHandles}"
                }
                log { "THUMB no-thumb handle=$handle (resp non-OK / empty)" }
                return null
            }
            val writableCache = if (!thumbnailDiskWritesBlocked) diskCache else null
            val written = writableCache != null && withContext(Dispatchers.IO) {
                writableCache.write(cacheFileName, bytes)
            }
            if (writableCache != null && !written && camera === expectedCamera &&
                thumbnailCacheSessionGeneration == expectedCacheGeneration &&
                activeThumbnailDiskCache === writableCache
            ) {
                thumbnailDiskWritesBlocked = true
                thumbnailDiagnostic(file, failure = true) { "visible disk write failed bytes=${bytes.size}" }
                log { "THUMB_CACHE visible write failed; background fill stopped" }
            }
            decodeThumbnail(
                file = file,
                data = bytes,
                diskCache = diskCache,
                cacheFileName = cacheFileName,
                disk = diskCache?.targetFile(cacheFileName),
                fromDisk = false,
                expectedCacheGeneration = expectedCacheGeneration,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // IO 瞬时失败（掉线等）：不负缓存，重连后仍可加载
            deferNewObjectThumbnail(file, expectedCamera, expectedCacheGeneration)
            thumbnailDiagnostic(file, failure = true) {
                "visible failed ${e.javaClass.simpleName}: ${e.message}"
            }
            log { "THUMB fetch failed handle=$handle: ${e.javaClass.simpleName}: ${e.message}" }
            null
        }
    }

    private suspend fun decodeThumbnail(
        file: NikonCamera.FileInfo,
        data: ByteArray,
        diskCache: ThumbnailDiskCache.CameraCache?,
        cacheFileName: String,
        disk: File?,
        fromDisk: Boolean,
        expectedCacheGeneration: Long,
    ): ImageBitmap? {
        val image = withContext(Dispatchers.Default) {
            // 解码后裁除黑边再缓存，列表、队列和预览共用同一份图片。
            postProcessThumbnail(file, BitmapFactory.decodeByteArray(data, 0, data.size))
        }
        if (image == null) {
            thumbnailDiagnostic(file, failure = true) {
                "remote decode null bytes=${data.size} head=" +
                    data.take(12).joinToString("") { "%02X".format(it.toInt() and 0xff) }
            }
        }
        return publishDecodedThumbnail(
            file = file,
            image = image,
            encodedSize = data.size.toLong(),
            diskCache = diskCache,
            cacheFileName = cacheFileName,
            disk = disk,
            fromDisk = fromDisk,
            expectedCacheGeneration = expectedCacheGeneration,
        )
    }

    private suspend fun decodeThumbnailFile(
        file: NikonCamera.FileInfo,
        encodedSize: Long,
        diskCache: ThumbnailDiskCache.CameraCache,
        cacheFileName: String,
        disk: File,
        expectedCacheGeneration: Long,
    ): ImageBitmap? {
        val image = withContext(Dispatchers.Default) {
            // 直接从缓存文件解码，避免分配完整 JPEG ByteArray。
            postProcessThumbnail(file, BitmapFactory.decodeFile(disk.absolutePath))
        }
        return publishDecodedThumbnail(
            file = file,
            image = image,
            encodedSize = encodedSize,
            diskCache = diskCache,
            cacheFileName = cacheFileName,
            disk = disk,
            fromDisk = true,
            expectedCacheGeneration = expectedCacheGeneration,
        )
    }

    private suspend fun publishDecodedThumbnail(
        file: NikonCamera.FileInfo,
        image: ImageBitmap?,
        encodedSize: Long,
        diskCache: ThumbnailDiskCache.CameraCache?,
        cacheFileName: String,
        disk: File?,
        fromDisk: Boolean,
        expectedCacheGeneration: Long,
    ): ImageBitmap? {
        if (image == null) {
            // 解码失败：删掉磁盘上的坏文件。磁盘来源不负缓存（下次直接找相机重取）；
            // 相机新鲜字节都解不了才视为确认无图。
            if (diskCache != null) {
                withContext(Dispatchers.IO) { diskCache.remove(cacheFileName, disk) }
            }
            if (!fromDisk &&
                thumbnailCacheSessionGeneration == expectedCacheGeneration &&
                !deferNewObjectThumbnail(file, camera, expectedCacheGeneration) &&
                !(camera?.staDirectObjectReadValidated == true && file.extension != ".jpg")
            ) {
                noThumbHandles.add(file.handle)
            }
            thumbnailDiagnostic(file, failure = true) {
                "decode failed source=${if (fromDisk) "disk" else "remote"} bytes=$encodedSize " +
                    "negativeCache=${file.handle in noThumbHandles} cacheRemoval=${diskCache != null}"
            }
            log {
                "THUMB decode failed handle=${file.handle} bytes=$encodedSize fromDisk=$fromDisk"
            }
            return null
        }
        if (thumbnailCacheSessionGeneration != expectedCacheGeneration) return null
        thumbnailCache.put(file.handle, image)
        publishThumbnailReady(file.handle)
        thumbnailDiagnostic(file) {
            "decoded source=${if (fromDisk) "disk" else "remote"} bytes=$encodedSize " +
                "image=${image.width}x${image.height}"
        }
        return image
    }

    private fun postProcessThumbnail(
        file: NikonCamera.FileInfo,
        decoded: Bitmap?,
    ): ImageBitmap? = decoded
        ?.let { cropLetterbox(it) }
        ?.let { if (file.extension in VIDEO_EXTENSIONS) cropVideoBars(it) else it }
        // 在后台请求纹理准备，减少新缩略图进入视口时首次绘制的上传开销。
        ?.also { it.prepareToDraw() }
        ?.asImageBitmap()

    /** Crop reuses the visible FHD. Only a missing EXIF orientation may need a small metadata read. */
    internal suspend fun prepareCrop(file: NikonCamera.FileInfo, image: ImageBitmap,
        previewOrientation: Int? = null, rotation: Float = 0f): com.ztransfer.crop.CropPreview {
        val cached = exifCache[exifKey(file)]?.orientation
        val orientation = cached ?: run {
            val cam = camera ?: throw com.ztransfer.crop.CropPreparationException(
                com.ztransfer.crop.CropPreparationException.Reason.CONNECTION)
            val bytes = cam.readExifHeader(file.handle, retryDeviceBusy = true)
                ?: throw com.ztransfer.crop.CropPreparationException(com.ztransfer.crop.CropPreparationException.Reason.ORIENTATION)
            com.ztransfer.crop.parseJpegCropOrientation(bytes)
                ?: throw com.ztransfer.crop.CropPreparationException(com.ztransfer.crop.CropPreparationException.Reason.ORIENTATION)
        }
        return withContext(Dispatchers.Default) {
            // The displayed bitmap is borrowed from the preview cache; never recycle it here.
            com.ztransfer.crop.prepareCropPreview(image.asAndroidBitmap(), orientation, previewOrientation, rotation)
        }
    }

    /** A private, unfiltered review snapshot. It never publishes into or clears the album. */
    internal suspend fun openRemoteReviewCatalog(
        expectedCamera: NikonCamera,
        reviewFileCache: MutableMap<Int, NikonCamera.FileInfo>,
        openingCaptureHandle: Int? = null,
    ): RemoteReviewCatalog {
        fun checkCamera() {
            if (camera !== expectedCamera || !_state.value.isConnectedToCamera) {
                throw CancellationException("Review camera changed")
            }
        }
        checkCamera()
        val sta = _state.value.isStaConnection
        var storage = expectedCamera.getStorageIdsWithStatus(usePrefetched = false)
        repeat(2) {
            if (!storage.successful && storage.responseCode == PtpConstants.DEVICE_BUSY) {
                delay(250)
                checkCamera()
                storage = expectedCamera.getStorageIdsWithStatus(usePrefetched = false)
            }
        }
        if (!storage.successful) throw IOException("Review storage: ${storage.responseCode}")
        val storageIds = usableStorageIds(storage.storageIds, sta)
        val handles = storageIds.map { storageId ->
            val query = objectHandleQueryStorageId(storageId, sta)
            var result = expectedCamera.getObjectHandlesWithStatus(query, usePrefetched = false)
            repeat(2) {
                if (!result.successful && result.responseCode == PtpConstants.DEVICE_BUSY) {
                    delay(250)
                    checkCamera()
                    result = expectedCamera.getObjectHandlesWithStatus(query, usePrefetched = false)
                }
            }
            if (!result.successful) throw IOException("Review handles: ${result.responseCode}")
            storageId to result.handles
        }
        checkCamera()
        suspend fun readReviewFile(handle: Int): NikonCamera.FileInfo? {
            checkCamera()
            reviewFileCache[handle]?.let { return it }
            if (handle != openingCaptureHandle) indexedCameraFiles[handle]?.let { return it }
            var file: NikonCamera.FileInfo? = null
            var succeeded = false
            repeat(3) { attempt ->
                if (!succeeded) {
                    if (attempt > 0) delay(250)
                    checkCamera()
                    succeeded = if (expectedCamera.staDirectObjectReadValidated) {
                        expectedCamera.streamStaDirectFileInfo(listOf(handle), storageIds, batchSize = 1,
                            onBatch = { batch, _, _ -> file = batch.firstOrNull() })
                    } else {
                        expectedCamera.streamFileInfo(listOf(handle), batchSize = 1,
                            onBatch = { batch, _, _ -> file = batch.firstOrNull() })
                    }
                }
            }
            checkCamera()
            if (!succeeded) throw IOException("Review ObjectInfo: $handle")
            file?.let { reviewFileCache[handle] = it }
            return file
        }
        return RemoteReviewCatalog.fromStorageHandles(handles, openingCaptureHandle, ::readReviewFile)
    }

    /**
     * 长按预览专用：加载 FHD (1920×1080) 预览图。直接从相机拉 FHD JPEG 并解码。
     * 任何环节失败均返回 null，调用方静默回退到缩略图。
     *
     * 大图打开后，底层网格会改为仅查本地缓存，并取消自己尚未完成的远程等待；大图页
     * 也先走本地缩略图，只有 FHD 确认不可用且 EXIF 已完成时才远程取一张兜底。因此这里
     * 不需要全局清理 inflightThumbs，避免误伤仍有合法等待者的共享请求。
     *
     * 不复用设置页的效果演示图：该图会按 EXIF 校正方向，而全屏预览保留相机返回
     * 的像素方向，继续由既有手动旋转功能负责。
     * 调用方应先通过 [acquirePreviewActivity] 暂停后台缩略图填充，再调用本方法。
     */
    suspend fun loadFhdPreview(
        file: NikonCamera.FileInfo,
        onPreviewJpeg: ((ByteArray) -> Unit)? = null,
    ): ImageBitmap? {
        return loadFhdBitmap(
            file,
            Bitmap.Config.RGB_565,
            honorExifOrientation = false,
            retryDeviceBusy = true,
            onPreviewJpeg = onPreviewJpeg,
        )?.asImageBitmap()
    }

    /** 当前照片的 FHD 与 EXIF 共用一次优先窗口，避免传输块插入两者之间。 */
    suspend fun <T> withInteractivePreviewPriority(block: suspend () -> T): T {
        val cam = camera
        return if (cam != null) cam.withInteractivePreviewPriority(block) else block()
    }

    private suspend fun loadFhdBitmap(
        file: NikonCamera.FileInfo,
        config: Bitmap.Config,
        honorExifOrientation: Boolean,
        retryDeviceBusy: Boolean,
        maxLongEdge: Int = MAX_FHD_PREVIEW_EDGE,
        onPreviewJpeg: ((ByteArray) -> Unit)? = null,
    ): Bitmap? {
        val cam = camera ?: return null
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val bytes = try {
            // STA probes camera-generated FHD/LargeThumb data only. It never substitutes a full
            // original-object download. AP retains its established 0x920F path unchanged.
            if (cam.staDirectObjectReadValidated) {
                cam.getStaFhdPicture(file.handle, retryDeviceBusy = retryDeviceBusy)
            } else {
                cam.getFhdPicture(file.handle, retryDeviceBusy = retryDeviceBusy)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: run {
            log { "FHD failed handle=${file.handle} total=${android.os.SystemClock.elapsedRealtime() - startedAt}ms" }
            return null
        }
        val receivedAt = android.os.SystemClock.elapsedRealtime()

        return withContext(Dispatchers.Default) {
            try {
                // Analyse the same response before display decoding; never retain JPEG bytes.
                onPreviewJpeg?.invoke(bytes)
                // FHD 预览图是相机直出的 1920×1080 JPEG，非缩略图，不做黑边裁切。
                // 交互式长按使用 RGB_565 控制内存；设置演示图使用 ARGB_8888，确保连续
                // 调色计算不会先被 565 量化。两者共用同一条可靠的取图/解码路径。
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sampleSize = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >=
                    maxLongEdge
                ) {
                    sampleSize *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = config
                    inSampleSize = sampleSize
                }
                val orientation = if (honorExifOrientation) {
                    runCatching {
                        ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL,
                        )
                    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                } else {
                    ExifInterface.ORIENTATION_NORMAL
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.let { decoded ->
                    if (honorExifOrientation) applyExifOrientation(decoded, orientation) else decoded
                }?.let { displayBitmap ->
                    val longEdge = maxOf(displayBitmap.width, displayBitmap.height)
                    if (longEdge <= maxLongEdge) {
                        displayBitmap
                    } else {
                        val scale = maxLongEdge.toFloat() / longEdge
                        val scaled = Bitmap.createScaledBitmap(
                            displayBitmap,
                            (displayBitmap.width * scale).roundToInt().coerceAtLeast(1),
                            (displayBitmap.height * scale).roundToInt().coerceAtLeast(1),
                            true,
                        )
                        if (scaled !== displayBitmap) displayBitmap.recycle()
                        scaled
                    }
                }.also { bitmap ->
                    log {
                        "FHD ready handle=${file.handle} bytes=${bytes.size} " +
                            "effectOrientation=$honorExifOrientation/$orientation " +
                            "output=${bitmap?.width}x${bitmap?.height} " +
                            "queue+network=${receivedAt - startedAt}ms " +
                            "decode=${android.os.SystemClock.elapsedRealtime() - receivedAt}ms"
                    }
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * 加载文件的 EXIF 元数据（光圈/快门/ISO/曝光补偿/焦距）。先从 [exifCache] 命中，
     * 未命中时通过 [NikonCamera.readExifHeader] 下载文件头 128KB，再用
     * [androidx.exifinterface.media.ExifInterface] 解析标准标签 + Nikon MakerNote。
     * 任何环节失败返回 null——EXIF 是纯体验增强，静默失败。
     */
    suspend fun loadExif(file: NikonCamera.FileInfo): PhotoExif? {
        val key = exifKey(file)
        // containsKey 区分"未尝试"与"已尝试但为 null（负缓存）"——?.let 无法区分。
        if (key in exifCache) return exifCache[key].also { metadata ->
            if (com.ztransfer.diagnostics.PhotoLocationDiagnostics.enabled) {
                com.ztransfer.diagnostics.PhotoLocationDiagnostics.record(file.fileName, "preview-exif",
                    "cached=true parsed=${metadata != null} gps=${com.ztransfer.frame.validFrameCoordinates(metadata?.latitude, metadata?.longitude)}")
            }
        }
        // 非图片格式（视频、音频等）不包含 JPEG EXIF，直接负缓存避免浪费 PTP 请求。
        val ext = file.extension
        if (ext !in EXIF_SUPPORTED_EXTENSIONS) {
            exifCache[key] = null
            return null
        }
        val cam = camera ?: return null
        // 读取用会话级 handle（当下有效）；缓存键用稳定身份。
        // NEF/NRW 与 TIFF 的嵌套 IFD 可能位于较高偏移处，用更大 header 确保覆盖。
        val maxSize = if (ext in LARGE_EXIF_HEADER_EXTENSIONS) 2048 * 1024 else 128 * 1024
        val bytes = cam.readExifHeader(file.handle, maxSize) ?: run {
            exifCache[key] = null
            if (com.ztransfer.diagnostics.PhotoLocationDiagnostics.enabled) {
                com.ztransfer.diagnostics.PhotoLocationDiagnostics.record(file.fileName, "preview-exif", "header=unavailable")
            }
            return null
        }
        val metadata = parseExif(bytes)
        exifCache[key] = metadata
        if (com.ztransfer.diagnostics.PhotoLocationDiagnostics.enabled) {
            com.ztransfer.diagnostics.PhotoLocationDiagnostics.record(file.fileName, "preview-exif",
                "headerBytes=${bytes.size} parsed=${metadata != null} gps=${com.ztransfer.frame.validFrameCoordinates(metadata?.latitude, metadata?.longitude)}")
        }
        return metadata
    }

    /**
     * 解析 ExifInterface RATIONAL/SRATIONAL 属性值（"num/denom" → Float）。
     * SHORT/LONG 等整数类型直接解析为 Float。null 或格式异常返回 null。
     */
    private fun parseRational(raw: String?): Float? {
        if (raw == null) return null
        val slash = raw.indexOf('/')
        return if (slash > 0) {
            val num = raw.substring(0, slash).toFloatOrNull() ?: return null
            val den = raw.substring(slash + 1).toFloatOrNull() ?: return null
            if (den == 0f) null else num / den
        } else {
            raw.toFloatOrNull()
        }
    }

    /**
     * 解析文件头字节中的 EXIF 数据。
     *
     * ExifInterface(InputStream) 文档明确仅支持 JPEG；对于 TIFF 派生格式
     * （NEF/NRW 等 Nikon RAW）流式构造在不同 Android 版本上行为不一致——
     * 部分版本静默返回空壳（不抛异常），导致回退路径永远不被触发。
     * 因此改为主**动检测 magic bytes**，TIFF 直接走临时文件 + ExifInterface(File)。
     */
    private suspend fun parseExif(headerBytes: ByteArray): PhotoExif? =
        withContext(Dispatchers.Default) {
            try {
                val exif = if (headerBytes.size >= 2
                    && headerBytes[0] == 0xFF.toByte() && headerBytes[1] == 0xD8.toByte()
                ) {
                    // JPEG → 流式构造是官方推荐路径
                    ExifInterface(ByteArrayInputStream(headerBytes))
                } else if (headerBytes.size >= 2
                    && ((headerBytes[0] == 'I'.code.toByte() && headerBytes[1] == 'I'.code.toByte())
                        || (headerBytes[0] == 'M'.code.toByte() && headerBytes[1] == 'M'.code.toByte()))
                ) {
                    // TIFF/NEF/NRW → 必须经文件路径构造；临时文件用完即删
                    val cacheDir = getApplication<android.app.Application>().cacheDir
                    val tmp = java.io.File.createTempFile("exif_", ".tif", cacheDir)
                    try {
                        tmp.writeBytes(headerBytes)
                        ExifInterface(tmp)
                    } finally {
                        tmp.delete()
                    }
                } else {
                    return@withContext null
                }
                parseExifImpl(exif)
            } catch (_: Exception) {
                null
            }
        }

    /** 从已构造的 [exif] 中提取标准 EXIF 参数。 */
    private fun parseExifImpl(exif: ExifInterface): PhotoExif? {
        // 光圈：优先 TAG_F_NUMBER（0x829D，直接的 f 值 RATIONAL，多数尼康机身填这个）；
        // 缺失时回退 TAG_APERTURE_VALUE（APEX 编码，f = 2^(apex/2)）。两者都试以免漏显。
        val fNumber = parseRational(exif.getAttribute(ExifInterface.TAG_F_NUMBER))
            ?: parseRational(exif.getAttribute(ExifInterface.TAG_APERTURE_VALUE))
                ?.let { apex -> Math.pow(2.0, apex.toDouble() / 2.0).toFloat() }
        val aperture = fNumber?.let { f -> if (f % 1f < 0.05f) "f/%.0f".format(f) else "f/%.1f".format(f) }

        // 快门：TAG_EXPOSURE_TIME 直接返回秒数 RATIONAL（如 "1/250"）
        val exposureTime = parseRational(exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME))
        val shutter = exposureTime?.let { sec ->
            if (sec >= 1f) "%.1fs".format(sec) else "1/%.0f".format(1f / sec)
        }

        // ISO：SHORT 整数
        val isoRaw = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
        val iso = if (isoRaw != null) "ISO$isoRaw" else null

        // Exposure compensation is the photographer's metering intent and cannot be inferred from
        // the final aperture/shutter/ISO values. Keep the common 0 EV case out of the preview bar.
        val exposureCompensation = formatExposureCompensation(
            parseRational(exif.getAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE)),
        )

        // 焦距：RATIONAL mm
        val focal = parseRational(exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH))
            ?.let { "%.0fmm".format(it) }
        val lensModel = exif.getAttribute(ExifInterface.TAG_LENS_MODEL)
            ?.trim()
            ?.takeIf(String::isNotEmpty)

        // 图像尺寸：SHORT/LONG 整数
        val dateTime = sequenceOf(
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_DATETIME,
        ).mapNotNull(exif::getAttribute)
            .firstOrNull { it.isNotBlank() }

        val coordinates = exif.latLong
        val latitude = (coordinates?.getOrNull(0)
            ?.takeIf { it.isFinite() && it != 0.0 && it in -90.0..90.0 }
            ?: parseGpsCoordinate(
                exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE),
                exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE_REF),
            ))?.takeIf { it.isFinite() && it in -90.0..90.0 }
        val longitude = (coordinates?.getOrNull(1)
            ?.takeIf { it.isFinite() && it != 0.0 && it in -180.0..180.0 }
            ?: parseGpsCoordinate(
                exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE),
                exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF),
            ))?.takeIf { it.isFinite() && it in -180.0..180.0 }
        val validCoordinates = latitude != null && longitude != null
        val altitude = exif.getAltitude(Double.NaN)
            .takeIf { it.isFinite() && it != 0.0 }

        return PhotoExif(
            aperture = aperture,
            shutterSpeed = shutter,
            iso = iso,
            focalLength = focal,
            dateTime = dateTime,
            lensModel = lensModel,
            exposureCompensation = exposureCompensation,
            latitude = latitude.takeIf { validCoordinates },
            longitude = longitude.takeIf { validCoordinates },
            altitudeMeters = altitude,
            orientation = exif.getAttribute(ExifInterface.TAG_ORIENTATION)?.toIntOrNull()?.takeIf { it in 1..8 },
        )
    }

    private fun parseGpsCoordinate(value: String?, reference: String?): Double? {
        val parts = value
            ?.trim()
            ?.removePrefix("[")
            ?.removeSuffix("]")
            ?.split(Regex("[,;\\s]+"))
            ?.map { it.trim().trim('"', '\'') }
            ?.filter(String::isNotEmpty)
            ?: return null
        val absolute = when {
            parts.size == 1 -> parseRational(parts[0])?.toDouble() ?: return null
            parts.size >= 3 -> {
                val degrees = parseRational(parts[0])?.toDouble() ?: return null
                val minutes = parseRational(parts[1])?.toDouble() ?: return null
                val seconds = parseRational(parts[2])?.toDouble() ?: return null
                degrees + minutes / 60.0 + seconds / 3600.0
            }
            else -> return null
        }
        return if (reference.equals("S", ignoreCase = true) ||
            reference.equals("W", ignoreCase = true)
        ) -absolute else absolute
    }

    private fun thumbnailDiskCacheFileName(
        file: NikonCamera.FileInfo,
        useStaKeys: Boolean = activeThumbnailDiskCacheUsesStaKeys,
    ): String =
        if (useStaKeys) {
            if (file.extension == ".jpg") staJpegThumbnailCacheFileName(file.handle, file.size)
            else staThumbnailCacheFileName(file.handle, file.size)
        } else {
            thumbnailCacheFileName(file.fileName, file.size, file.captureDate)
        }

    private fun alternateThumbnailDiskCacheFileName(
        file: NikonCamera.FileInfo,
        useStaKeys: Boolean = activeThumbnailDiskCacheUsesStaKeys,
    ): String? =
        if (useStaKeys && file.extension != ".jpg") {
            thumbnailCacheFileName(file.fileName, file.size, file.captureDate)
        } else {
            null
        }

    private fun legacyThumbnailDiskCacheFileName(file: NikonCamera.FileInfo): String? =
        if (activeThumbnailDiskCacheUsesStaKeys && file.extension == ".jpg") null
        else legacyThumbnailCacheFileName(file.fileName, file.size, file.captureDate)

    private suspend fun reconcileThumbnailCache(
        diskCache: ThumbnailDiskCache.CameraCache,
        files: List<NikonCamera.FileInfo>,
        useStaKeys: Boolean,
    ) {
        withContext(Dispatchers.IO) {
            val validCacheNames = files.mapTo(HashSet(files.size)) {
                thumbnailDiskCacheFileName(it, useStaKeys)
            }
            val removed = diskCache.reconcile(validCacheNames)
            log { "THUMB_CACHE reconcile removed=$removed active=${validCacheNames.size}" }
        }
    }

    private inline fun thumbnailDiagnostic(
        file: NikonCamera.FileInfo,
        failure: Boolean = false,
        message: () -> String,
    ) {
        if (ThumbnailDiagnostics.enabled) {
            ThumbnailDiagnostics.note(
                "file=${file.fileName} handle=0x${file.handle.toUInt().toString(16)} " +
                    "size=${file.size} ${message()}",
                failure = failure,
            )
        }
    }

    /** 仅 debug 构建输出缩略图链路日志（与协议层同 TAG，logcat 过滤 ZTransfer 即可）。 */
    private inline fun log(message: () -> String) {
        if (com.ztransfer.BuildConfig.DEBUG) {
            android.util.Log.d("ZTransfer", message())
        }
    }

    override fun onCleared() {
        clearNewObjectThumbnailRetries()
        com.ztransfer.frame.PhotoFrameLocationResolver.apBlocked.value = true
        super.onCleared()
        CameraSessionService.stop(getApplication())
        releaseSessionWifiLock()
        keepaliveJob?.cancel()
        watcherJob?.cancel()
        usbPermissionJob?.cancel()
        staDiscoveryJob?.cancel()
        staReconnectJob?.cancel()
        staConnectingCamera?.let(::abortPendingStaCamera)
        apConnectingCamera?.let { cleanupScope.launch { it.close() } }
        if (wifiHeld) releaseWifiNetworkRequest()
        if (usbReceiverRegistered) {
            runCatching { getApplication<Application>().unregisterReceiver(usbReceiver) }
            usbReceiverRegistered = false
        }
        val cam = camera
        camera = null
        // onCleared 时 viewModelScope 已取消，用独立作用域完成 socket 清理（close 内部为 NonCancellable）。
        cam?.let { cleanupScope.launch { it.close() } }
    }

    private companion object {
        const val ACTION_USB_PERMISSION = "com.ztransfer.USB_PERMISSION"
        const val USB_PERMISSION_TIMEOUT_MS = 20_000L
        const val USB_PERMISSION_POLL_MS = 100L
        const val USB_CONNECT_MAX_ATTEMPTS = 3
        const val KEEPALIVE_INTERVAL_MS = 10_000L
        private const val KEEPALIVE_FAILURE_LIMIT = 2
        private const val KEEPALIVE_RETRY_DELAY_MS = 1_000L
        // STA 正常走事件通道；2 秒轮询只承担丢包、旧机型和 USB/AP 的原有兜底职责。
        private const val EVENT_POLL_INTERVAL_MS = 2_000L
        private const val HANDLE_CATALOG_SYNC_INTERVAL_MS = 10_000L
        private const val NEW_OBJECT_COALESCE_MS = 90L
        private const val NEW_OBJECT_RESOLVE_BATCH_SIZE = 16
        private const val NEW_OBJECT_RESOLVE_MAX_ATTEMPTS = 5
        private val NEW_OBJECT_RESOLVE_BACKOFF_MS = longArrayOf(180L, 360L, 720L, 1_400L)
        // 连接失败重试间隔：相机刚开热点时 PTP 服务可能晚于 Wi-Fi 就绪，快节奏重试
        // 让"差一步"的场景少等一秒；连续失败后降频，避免普通路由器恰好使用同网关时
        // 每秒空连。看护轮询只读本地 DHCP，保持 1 秒用于及时发现真正的网络切换。
        const val RETRY_INTERVAL_MS = 1_000L
        const val WIFI_BACKGROUND_RETRY_INTERVAL_MS = 3_000L
        const val WATCH_INTERVAL_MS = 1_000L
        const val STA_PAIRING_RECONNECT_DELAY_MS = 6_600L
        // Covers camera restart plus the on-body OK some cameras require before they return.
        const val STA_PAIRING_RETURN_WINDOW_MS = 60_000L
        const val STA_PAIRING_RETURN_RETRY_DELAY_MS = 1_200L
        const val STA_SERVICE_READY_RETRY_DELAY_MS = 1_200L
        const val STA_EXPLORER_RECONNECT_DELAY_MS = 900L
        const val FILE_SCAN_RETRY_DELAY_MS = 750L
        val STA_RECONNECT_DELAYS_MS = longArrayOf(3_000L, 8_000L, 15_000L, 30_000L)
        private const val CONNECTION_PREFERENCES = "sta_connection"
        private const val WIRELESS_MODE_PREFERENCE = "wireless_mode"
        private const val CONNECTION_MODE_PREFERENCE = "last_connection_mode"
        internal const val FILE_THUMBNAIL_PIPELINE_BATCH_SIZE = 12
        const val EFFECT_PREVIEW_SOURCE_EDGE = 1_920
        const val MAX_FHD_PREVIEW_EDGE = 1_920
        // 黑边判定：近黑像素的通道上限（JPEG 压缩后黑条并非纯黑，留噪声余量）；
        // 黑边占边长的上限——3:2 塞 4:3 为 5.6%、16:9 为 12.5%，超过 15% 视为画面本身偏暗。
        const val BAR_BLACK_MAX = 32
        const val BAR_MAX_FRACTION = 0.15f
        // 视频封面黑边兜底（cropVideoBars）：待裁带平均亮度上限。比 BAR_BLACK_MAX 略宽
        //（均值统计天然抗噪），但仍远低于正常画面暗部的均值。
        const val BAR_AVG_MAX = 40
        // 视频扩展名：封面黑边兜底裁切按 16:9 画面处理。
        // 注意与 PhotoPreview.kt 顶部的 VIDEO_EXTENSIONS（预览占位分支）保持同步。
        val VIDEO_EXTENSIONS = EFFECT_PREVIEW_VIDEO_EXTENSIONS
        // EXIF 解析支持的图片扩展名——视频/音频等格式不会有 EXIF 头。
        val EXIF_SUPPORTED_EXTENSIONS = setOf(".jpg", ".jpeg", ".nef", ".tif", ".tiff", ".nrw")
    }

    private data class Quint<A, B, C, D, E>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E,
    )
}
