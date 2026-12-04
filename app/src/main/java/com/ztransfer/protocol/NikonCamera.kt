package com.ztransfer.protocol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.MediaMetadataRetriever
import android.net.Network
import android.os.SystemClock
import androidx.exifinterface.media.ExifInterface
import com.ztransfer.BuildConfig
import com.ztransfer.R
import com.ztransfer.diagnostics.FileOrderProbe
import com.ztransfer.diagnostics.PhotoGenerationProbe
import com.ztransfer.diagnostics.RatingDiagnostics
import com.ztransfer.diagnostics.ThumbnailDiagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CompletableDeferred
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun normalizedCameraIdentifier(value: String?): String? {
    val normalized = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
    when (normalized.lowercase()) {
        "unknown", "none", "null", "n/a" -> return null
    }
    // 全 0（可夹分隔符）是部分设备在没有真实序列号时使用的占位值。
    return normalized.takeIf { text ->
        text.any { character -> character.isLetter() || (character.isDigit() && character != '0') }
    }
}

/** Maximum JPEG prefix retained while a fresh file is streamed to disk for EXIF parsing. */
private const val EXIF_HEADER_CAPTURE_BYTES = 256 * 1024

/**
 * Formats camera metadata numbers with Android's format locale.  The pre-shared Android
 * implementation used String.format for fallback names and dates; keeping the locale explicit
 * preserves that behavior even when the process default locale is changed by another layer.
 */
private fun formatCameraMetadataDecimalForAndroid(value: Int, width: Int): String =
    formatAndroidCameraMetadataDecimal(value, width, Locale.getDefault(Locale.Category.FORMAT))

internal fun formatAndroidCameraMetadataDecimal(value: Int, width: Int, locale: Locale): String =
    String.format(locale, "%0${width}d", value)

/** 写入本地文件失败（非相机连接错误），用于区分"掉线"与"磁盘/存储"问题。 */
class OutputWriteException(message: String, cause: Throwable) : Exception(message, cause)

/** PTP/IP 已响应但相机明确拒绝初始化；区别于普通网络不可达。 */
class CameraRefusedException(message: String) : Exception(message)

/**
 * 多卡流式归并时选择下一条。每张卡自己的 head 已经是该卡当前最新文件；跨卡只比较
 * ObjectInfo 拍摄时间。日期缺失的 head 优先弹出，避免它挡住同卡后续所有正常文件。
 * 时间相同保持卡槽输入顺序稳定，不再拿不透明的 handle 数值打破平局。
 */
internal fun selectNewestFileHeadIndex(
    heads: List<NikonCamera.FileInfo?>,
): Int? {
    var selected = -1
    heads.forEachIndexed { index, candidate ->
        if (candidate == null) return@forEachIndexed
        if (selected < 0) {
            selected = index
            return@forEachIndexed
        }
        val selectedFile = heads[selected] ?: return@forEachIndexed
        val candidateDate = candidate.captureDate
        val selectedDate = selectedFile.captureDate
        val candidateIsNewer = when {
            candidateDate == null && selectedDate != null -> true
            candidateDate != null && selectedDate == null -> false
            candidateDate == null -> false
            else -> candidateDate > checkNotNull(selectedDate)
        }
        if (candidateIsNewer) selected = index
    }
    return selected.takeIf { it >= 0 }
}

/**
 * 备份模式的另一张卡副本此时已作为 head 读到，必须随本批一起发布：批次边界后打开预览
 * 会取消扫描，若把它留到下一批，预览期间这张照片只剩单卡归属，卡号标签和删除目标都会缺一张。
 * 返回被一并取出的 head 数量。
 */
internal fun takeBackupCopyHeads(
    output: MutableList<NikonCamera.FileInfo>,
    heads: MutableList<NikonCamera.FileInfo?>,
): Int {
    var taken = 0
    heads.indices.forEach { index ->
        val head = heads[index] ?: return@forEach
        if (output.any { isDualCardBackupCopy(it, head) }) {
            output += head
            heads[index] = null
            taken++
        }
    }
    return taken
}

internal data class ParsedObjectCacheIdentity(
    val fileName: String,
    val captureDate: String?,
    val complete: Boolean,
)

private fun hasUtf16NullTerminator(data: ByteArray, offset: Int, codeUnits: Int): Boolean {
    if (codeUnits <= 0 || codeUnits > (data.size - offset) / 2) return false
    val terminatorOffset = offset + codeUnits * 2 - 2
    return data[terminatorOffset] == 0.toByte() && data[terminatorOffset + 1] == 0.toByte()
}

/** 只解析参与磁盘缓存身份的 ObjectInfo 字段；载荷不完整时保留 UI 兜底值但禁止缓存清理。 */
internal fun parseObjectCacheIdentity(
    handle: Int,
    extension: String,
    data: ByteArray,
    formatPaddedDecimal: (value: Int, width: Int) -> String = ::formatCameraMetadataDecimalForAndroid,
): ParsedObjectCacheIdentity {
    val fallbackName = "DSC_${formatPaddedDecimal(handle and 0xFFFF, 4)}$extension"
    if (data.size < 53) return ParsedObjectCacheIdentity(fallbackName, null, false)

    val nameLen = data[52].toInt() and 0xFF
    val nameFieldComplete = hasUtf16NullTerminator(data, 53, nameLen)
    val decodedFileName = if (nameFieldComplete) {
        String(data, 53, nameLen * 2, Charsets.UTF_16LE).trimEnd('\u0000')
    } else null
    val fileName = decodedFileName?.takeIf(String::isNotEmpty) ?: fallbackName
    if (!nameFieldComplete || decodedFileName.isNullOrEmpty()) {
        return ParsedObjectCacheIdentity(fileName, null, false)
    }

    val dateOffset = 53 + nameLen * 2
    if (data.size <= dateOffset) return ParsedObjectCacheIdentity(fileName, null, false)
    val dateLen = data[dateOffset].toInt() and 0xFF
    if (dateLen == 0) return ParsedObjectCacheIdentity(fileName, null, true)
    if (dateLen > (data.size - dateOffset - 1) / 2) {
        return ParsedObjectCacheIdentity(fileName, null, false)
    }
    if (!hasUtf16NullTerminator(data, dateOffset + 1, dateLen)) {
        return ParsedObjectCacheIdentity(fileName, null, false)
    }
    val date = String(
        data,
        dateOffset + 1,
        dateLen * 2,
        Charsets.UTF_16LE,
    ).trimEnd('\u0000').takeIf { it.length >= 8 }
    return ParsedObjectCacheIdentity(fileName, date, date != null)
}

/**
 * 续传无法进行：已有半成品，但本次下载走不了分块路径（相机不支持 GetPartialObjectEx，
 * 或 >4GB 文件拿不到真实大小无法对齐）。全量 GetObject 只能从 0 开始、会写坏已定位到
 * 续传偏移的输出流，故绝不静默降级——抛此异常让调用方删掉半成品、从头重下。
 */
class ResumeUnavailableException : Exception()

/**
 * FHD 能力判断只区分协议明确不支持与可恢复失败。相机忙、handle 失效、空数据以及厂商
 * 临时错误都不能被升级成整场会话不支持，否则后台预取的一次失败会毒化后续大图预览。
 */
internal enum class FhdResponseDisposition {
    SUCCESS,
    TRANSIENT_FAILURE,
    UNSUPPORTED,
}

internal fun classifyFhdResponse(
    responseCode: Int,
    hasPayload: Boolean,
): FhdResponseDisposition = when {
    responseCode == PtpConstants.RESPONSE_OK && hasPayload -> FhdResponseDisposition.SUCCESS
    responseCode == PtpConstants.OPERATION_NOT_SUPPORTED -> FhdResponseDisposition.UNSUPPORTED
    else -> FhdResponseDisposition.TRANSIENT_FAILURE
}

internal fun updateFhdSupport(
    current: Boolean?,
    disposition: FhdResponseDisposition,
): Boolean? = when (disposition) {
    FhdResponseDisposition.SUCCESS -> true
    FhdResponseDisposition.UNSUPPORTED -> if (current == true) true else false
    FhdResponseDisposition.TRANSIENT_FAILURE -> current
}

/** Camera operations are serialized at complete PTP transaction boundaries. */
internal enum class CameraRequestKind(val priority: Int) {
    INTERACTIVE(0),
    PREVIEW(1),
    TRANSFER(2),
    // Once the three-date boundary is ready, rating reads must get the next camera slot;
    // local thumbnail hits never enter this queue and remote thumbnail work waits behind them.
    RATING(3),
    VISIBLE_THUMBNAIL(4),
    BACKGROUND_THUMBNAIL(5),
    IDLE(6),
    /** Fallback GetEvent polling; legacy interactive ordering outside a rating phase. */
    EVENT_POLL(0),
}

internal data class CameraSchedulerSnapshot(
    val queued: Int,
    val activeKind: CameraRequestKind?,
    val activeOwner: String,
    val interactiveReservations: Int,
    val activeDownloads: Int,
)

/**
 * One FIFO priority queue for the camera command channel.  A queue item represents one
 * complete protocol transaction; it is never interrupted after admission.  The old helper
 * methods below are compatibility adapters and all new callers should use
 * [withCameraTransaction] directly.
 */
internal class CameraIoGate(
    val mutex: Mutex = Mutex(),
) {
    private class TransactionMarker(
        val scheduler: CameraIoGate,
    ) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<TransactionMarker>
    }

    private class Ticket(
        val sequence: Long,
        val kind: CameraRequestKind,
        val owner: String,
        val allowDuringShutdown: Boolean = false,
        val ready: CompletableDeferred<Unit> = CompletableDeferred(),
    )

    private val state = Mutex()
    private val pending = ArrayList<Ticket>()
    private var sequence = 0L
    private var activeTicket: Ticket? = null
    private var interactiveReservations = 0
    private var activeDownloadCount = 0
    /** Once shutdown starts, no new business request may enter this camera session. */
    private var shuttingDown = false
    private var shutdownReason = "camera session closed"
    /** Number of active rating phases; low-priority work is screened while this is nonzero. */
    private var ratingPhaseCount = 0
    private val ratingPhaseActive: Boolean get() = ratingPhaseCount > 0
    @Volatile private var activeOwner: String = "none"
    @Volatile private var activeKind: CameraRequestKind? = null

    fun currentOwner(): String = activeOwner
    fun currentKind(): CameraRequestKind? = activeKind

    suspend fun snapshot(): CameraSchedulerSnapshot = state.withLock {
        CameraSchedulerSnapshot(
            queued = pending.size,
            activeKind = activeKind,
            activeOwner = activeOwner,
            interactiveReservations = interactiveReservations,
            activeDownloads = activeDownloadCount,
        )
    }

    /**
     * Drop requests that have not entered the protocol yet. An old camera session must not let
     * queued background work run after its sockets are closed; the currently active transaction
     * is deliberately left alone so its operation-specific cleanup can finish first.
     */
    suspend fun beginShutdown(reason: String = "camera session closed") =
        withContext(NonCancellable) {
            state.withLock {
                shuttingDown = true
                shutdownReason = reason
                val queued = pending.toList()
                pending.clear()
                queued.forEach { ticket ->
                    ticket.ready.cancel(CancellationException(reason))
                }
                if (activeTicket == null) pumpLocked()
            }
        }

    /** Compatibility name for tests/older callers; shutdown is now also a submission barrier. */
    suspend fun cancelQueuedTransactions(reason: String = "camera session closed") =
        beginShutdown(reason)

    /** Prefer rating over remote thumbnail work without reserving or holding the channel. */
    suspend fun beginRatingPhase() {
        state.withLock {
            ratingPhaseCount++
            if (activeTicket == null) pumpLocked()
        }
    }

    suspend fun endRatingPhase() = withContext(NonCancellable) {
        state.withLock {
            ratingPhaseCount = (ratingPhaseCount - 1).coerceAtLeast(0)
            if (activeTicket == null) pumpLocked()
        }
    }

    /** Execute exactly one non-preemptible camera transaction. */
    suspend fun <T> withCameraTransaction(
        kind: CameraRequestKind,
        owner: String = kind.name,
        block: suspend () -> T,
    ): T = withCameraTransaction(kind, owner, false, block)

    suspend fun <T> withCameraTransaction(
        kind: CameraRequestKind,
        owner: String,
        allowDuringShutdown: Boolean,
        block: suspend () -> T,
    ): T {
        check(coroutineContext[TransactionMarker]?.scheduler !== this) {
            "Nested camera transaction is not allowed: $owner"
        }
        val ticket = state.withLock {
            if (shuttingDown && !allowDuringShutdown) {
                throw CancellationException(shutdownReason)
            }
            Ticket(sequence++, kind, owner, allowDuringShutdown)
        }
        var acquired = false
        return try {
            acquire(ticket)
            acquired = true
            withContext(TransactionMarker(this)) { block() }
        } finally {
            if (acquired) release(ticket)
        }
    }

    /** A destructive request either takes the idle channel now or submits nothing. */
    suspend fun <T : Any> tryIdleCameraTransaction(owner: String, block: suspend () -> T): T? {
        check(coroutineContext[TransactionMarker]?.scheduler !== this)
        coroutineContext.ensureActive()
        if (!state.tryLock()) return null
        val ticket = try {
            if (shuttingDown || activeTicket != null || pending.isNotEmpty() ||
                activeDownloadCount > 0 || interactiveReservations > 0 || ratingPhaseActive ||
                !mutex.tryLock()
            ) return null
            Ticket(sequence++, CameraRequestKind.INTERACTIVE, owner).also {
                activeTicket = it
                activeOwner = it.owner
                activeKind = it.kind
            }
        } finally {
            state.unlock()
        }
        return try {
            withContext(TransactionMarker(this)) { block() }
        } finally {
            release(ticket)
        }
    }

    /**
     * A destructive request that may wait up to [maxWaitMs] for the in-flight transaction (e.g. a
     * preview FHD/EXIF read) and then runs ahead of queued lower-priority work. Returns null without
     * submitting when a full download is active, the session is closing, or no slot arrives in time.
     * The block must revalidate its target, since camera state may change while it waits.
     */
    suspend fun <T : Any> tryPriorityCameraTransaction(
        owner: String,
        maxWaitMs: Long,
        block: suspend () -> T,
    ): T? {
        check(coroutineContext[TransactionMarker]?.scheduler !== this)
        coroutineContext.ensureActive()
        val ticket = state.withLock {
            if (shuttingDown || activeDownloadCount > 0) return null
            Ticket(sequence++, CameraRequestKind.INTERACTIVE, owner)
        }
        withTimeoutOrNull(maxWaitMs) { acquire(ticket) } ?: return null
        return try {
            // A full download may have started while this request waited in the queue.
            if (state.withLock { activeDownloadCount > 0 }) null
            else withContext(TransactionMarker(this)) { block() }
        } finally {
            release(ticket)
        }
    }

    /** Legacy reservation adapter. It reserves priority without holding the channel. */
    suspend fun <T> withInteractivePriority(block: suspend () -> T): T {
        state.withLock { interactiveReservations++ }
        try {
            return block()
        } finally {
            withContext(NonCancellable) {
                state.withLock {
                    interactiveReservations = (interactiveReservations - 1).coerceAtLeast(0)
                    if (activeTicket == null) pumpLocked()
                }
            }
        }
    }

    suspend fun <T> withInteractive(block: suspend () -> T): T =
        withInteractiveTagged("INTERACTIVE", block)

    suspend fun <T> withInteractiveTagged(owner: String, block: suspend () -> T): T =
        withCameraTransaction(CameraRequestKind.INTERACTIVE, owner, block)

    suspend fun <T> withPreviewTransaction(owner: String = "PREVIEW", block: suspend () -> T): T =
        withCameraTransaction(CameraRequestKind.PREVIEW, owner, block)

    suspend fun <T> withTransferSlice(block: suspend () -> T): T =
        withCameraTransaction(CameraRequestKind.TRANSFER, "TRANSFER", block)

    suspend fun <T> withVisibleThumbnail(block: suspend () -> T): T =
        withCameraTransaction(CameraRequestKind.VISIBLE_THUMBNAIL, "VISIBLE_THUMBNAIL", block)

    suspend fun <T> withRatingTransaction(owner: String = "RATING", block: suspend () -> T): T =
        withCameraTransaction(CameraRequestKind.RATING, owner, block)

    suspend fun <T> withBackgroundThumbnail(block: suspend () -> T): T =
        withCameraTransaction(CameraRequestKind.BACKGROUND_THUMBNAIL, "BACKGROUND_THUMBNAIL", block)

    suspend fun <T> withDownloadActivity(block: suspend () -> T): T {
        state.withLock {
            activeDownloadCount++
            if (activeTicket == null) pumpLocked()
        }
        try {
            return block()
        } finally {
            withContext(NonCancellable) {
                state.withLock {
                    activeDownloadCount = (activeDownloadCount - 1).coerceAtLeast(0)
                    if (activeTicket == null) pumpLocked()
                }
            }
        }
    }

    suspend fun <T> withIdleCommand(skippedValue: T, block: suspend () -> T): T {
        if (snapshot().activeDownloads > 0) return skippedValue
        return withCameraTransaction(CameraRequestKind.IDLE, "IDLE") {
            // Recheck after admission: a full download may have started while this command waited.
            if (state.withLock { activeDownloadCount > 0 }) skippedValue else block()
        }
    }

    private fun eligibleLocked(ticket: Ticket): Boolean {
        if (activeDownloadCount > 0 && ticket.kind == CameraRequestKind.IDLE) return false
        // Compatibility reservation blocks low-priority work until its nested interactive/preview
        // transactions finish. The new scheduler path does not need this reservation.
        if (interactiveReservations > 0 && ticket.kind.priority > CameraRequestKind.PREVIEW.priority) {
            return false
        }
        // During a rating pass, do not let a low-priority request start in the tiny gap between
        // two rating files. Priority sorting only orders tickets that are already queued; this
        // admission rule keeps directory/thumbnail/event work from taking that gap while still
        // allowing interactive, preview, and transfer transactions to proceed.
        if (ratingPhaseActive && (
                ticket.kind == CameraRequestKind.VISIBLE_THUMBNAIL ||
                    ticket.kind == CameraRequestKind.BACKGROUND_THUMBNAIL ||
                    ticket.kind == CameraRequestKind.IDLE ||
                    ticket.kind == CameraRequestKind.EVENT_POLL
            )
        ) {
            return false
        }
        return true
    }

    private fun effectivePriority(ticket: Ticket): Int = when {
        ratingPhaseActive && ticket.kind == CameraRequestKind.EVENT_POLL ->
            CameraRequestKind.IDLE.priority
        !ratingPhaseActive && ticket.kind == CameraRequestKind.EVENT_POLL ->
            CameraRequestKind.TRANSFER.priority
        else -> ticket.kind.priority
    }

    private fun nextTicketLocked(): Ticket? = pending
        .asSequence()
        .filter(::eligibleLocked)
        .minWithOrNull(compareBy<Ticket> { effectivePriority(it) }.thenBy { it.sequence })

    /** state mutex must be held. Marks the selected ticket active before resuming it. */
    private fun pumpLocked() {
        if (activeTicket != null) return
        while (true) {
            val ticket = nextTicketLocked() ?: return
            pending.remove(ticket)
            activeTicket = ticket
            activeOwner = ticket.owner
            activeKind = ticket.kind
            if (ticket.ready.complete(Unit)) return
            // A waiter was cancelled after selection; do not leave a phantom active ticket.
            activeTicket = null
            activeOwner = "none"
            activeKind = null
        }
    }

    private suspend fun acquire(ticket: Ticket) {
        state.withLock {
            // Shutdown may start after ticket creation but before queue admission.
            if (shuttingDown && !ticket.allowDuringShutdown) {
                throw CancellationException(shutdownReason)
            }
            pending += ticket
            pumpLocked()
        }
        try {
            ticket.ready.await()
            // Only the selected ticket can enter the protocol mutex.
            mutex.lock()
        } catch (cancelled: CancellationException) {
            cancel(ticket)
            throw cancelled
        }
    }

    private suspend fun cancel(ticket: Ticket) = withContext(NonCancellable) {
        state.withLock {
            if (pending.remove(ticket)) {
                pumpLocked()
            } else if (activeTicket === ticket) {
                activeTicket = null
                activeOwner = "none"
                activeKind = null
                pumpLocked()
            }
        }
    }

    private suspend fun release(ticket: Ticket) = withContext(NonCancellable) {
        // `mutex` is owned by this transaction after acquire returned. Unlock before handing the
        // scheduler permit to another ticket so the next transaction cannot suspend forever.
        mutex.unlock()
        state.withLock {
            if (activeTicket === ticket) {
                activeTicket = null
                activeOwner = "none"
                activeKind = null
                pumpLocked()
            }
        }
    }
}

internal fun shouldUsePartialObjectDownload(
    partialObjectSupported: Boolean?,
    effectiveSize: Long,
    resumeOffset: Long = 0L,
    isUsbConnection: Boolean = false,
    preferHighThroughput: Boolean = false,
    forcePartial: Boolean = false,
    videoTransfer: Boolean = true,
): Boolean = (videoTransfer || forcePartial) && partialObjectSupported != false &&
    effectiveSize > 0L && effectiveSize != PtpConstants.SIZE_UNKNOWN &&
    (
        forcePartial ||
            !(isUsbConnection || preferHighThroughput) ||
            resumeOffset > 0L ||
            effectiveSize > NikonCamera.HIGH_THROUGHPUT_FULL_OBJECT_THRESHOLD
        )

internal fun downloadChunkSize(
    effectiveSize: Long,
    isUsbConnection: Boolean = false,
    preferHighThroughput: Boolean = false,
    videoTransfer: Boolean = true,
): Long =
    if (!videoTransfer) effectiveSize
    else if (isUsbConnection || preferHighThroughput) {
        NikonCamera.HIGH_THROUGHPUT_CHUNK_SIZE
    } else if (effectiveSize > NikonCamera.LARGE_FILE_THRESHOLD) {
        NikonCamera.LARGE_FILE_CHUNK_SIZE
    } else {
        NikonCamera.CHUNK_SIZE
    }

internal fun endToEndBytesPerSecond(
    transferredBytes: Long,
    elapsedMs: Long,
): Long {
    if (transferredBytes <= 0L || elapsedMs <= 0L) return 0L
    return (transferredBytes.toDouble() * 1_000.0 / elapsedMs.toDouble())
        .toLong()
        .coerceAtLeast(0L)
}

internal fun transferredBytesThisAttempt(downloaded: Long, resumeOffset: Long): Long =
    (downloaded - resumeOffset).coerceAtLeast(0L)

/** In-memory evidence from this pairing attempt; never reconstructed from album access. */
internal data class StaPairingConfirmation(
    val responderGuid: String,
    // In-memory only: set after decoding a valid frame, never from an album or command ACK.
    val remotePermissionVerified: Boolean = false,
    // Monotonic and in-memory only. Connection teardown counts toward the restart interval.
    val resultAcknowledgedAtMs: Long = 0L,
)

internal class PairingCompletedException(
    val confirmation: StaPairingConfirmation,
    val isRecovery: Boolean = false,
) : Exception("Nikon pairing exchange acknowledged; same-camera verification required")

/** Remote permission was proved, but the probe's session must be replaced before browsing. */
internal class StaPairingCleanupException(
    val confirmation: StaPairingConfirmation,
    cause: Throwable,
) : java.io.IOException("Nikon pairing verified; session cleanup failed", cause)

/** An accepted command alone must not let the first pairing fall through to photo browsing. */
internal class StaPairingConfirmationMissingException(cause: Throwable? = null) :
    java.io.IOException("Nikon pairing confirmation was not received", cause)

/** Preserve a STA response code for UI guidance without changing the protocol failure path. */
internal class StaResponseException(val responseCode: Int, message: String) :
    java.io.IOException(message)

/** The post-pairing session still lacks the capabilities required to confirm it. */
internal class PairingNotConfirmedException(
    cause: Throwable? = null,
    val remoteRequestAttempted: Boolean = false,
    val pairingOnly: Boolean = false,
) :
    Exception("Nikon pairing was not confirmed by the camera", cause)

internal class UnexpectedStaResponderException(actualResponderGuid: String?) :
    Exception("Unexpected Nikon STA responder: $actualResponderGuid")

internal const val PTPIP_IDENTITY_PREFERENCES = "ptpip_identity"
/** Reset and final pairing writes must be atomic with respect to each other. */
internal val staPairingStateLock = Any()
internal const val STA_PAIRING_MARKER_PREFIX = "sta_paired_"
/** Verified marker; new pairings require both album access and a valid remote frame. */
internal const val STA_PAIRING_VERIFIED_MARKER_PREFIX = "sta_pairing_verified_v2_"

/**
 * Old releases wrote the pairing marker as soon as the camera acknowledged the pairing command.
 * Such a marker is useful as a route hint, but it must be revalidated once before it becomes
 * trusted by the current connection flow.
 */
internal fun shouldVerifyStaPairingMarker(
    hasAnyMarker: Boolean,
    hasTrustedMarker: Boolean,
): Boolean = hasAnyMarker && !hasTrustedMarker

internal fun isStaPairingOnlyOperationSet(operations: Set<Int>): Boolean = operations == setOf(
    PtpConstants.GET_DEVICE_INFO,
    PtpConstants.OPEN_SESSION,
    PtpConstants.CLOSE_SESSION,
    PtpConstants.NK_PAIRING_QUERY,
    PtpConstants.NK_PAIRING_RESULT,
)

internal fun shouldForceStaProfilePairing(
    storageResponse: Int,
    forceProfilePairing: Boolean,
    allowPairing: Boolean,
    protocolPairingMarkerExists: Boolean,
): Boolean = storageResponse == PtpConstants.RESPONSE_OK &&
    forceProfilePairing && allowPairing &&
    !protocolPairingMarkerExists

internal fun isExpectedStaResponder(
    expectedResponderGuid: String?,
    actualResponderGuid: String?,
): Boolean = expectedResponderGuid == null || expectedResponderGuid == actualResponderGuid

private fun cameraBaseFileName(value: String): String? {
    val baseName = value.substringAfterLast('/').substringAfterLast('\\').trim()
    return baseName.takeIf { name ->
        name.isNotEmpty() &&
            name.length <= 255 &&
            name.none { it.code < 0x20 || it == ':' }
    }
}

/** PTP/IP Event payload: u16 code + u32 transactionId + optional u32 parameters. */
internal fun parsePtpIpEvent(payload: ByteArray?): Pair<Int, Long>? {
    if (payload == null || payload.size < 6) return null
    val code = (payload[0].toInt() and 0xFF) or
        ((payload[1].toInt() and 0xFF) shl 8)
    val firstParameter = if (payload.size >= 10) {
        var value = 0L
        repeat(4) { index ->
            value = value or ((payload[6 + index].toLong() and 0xFF) shl (index * 8))
        }
        value
    } else {
        0L
    }
    return code to firstParameter
}

/** Decodes a standalone PTP string and rejects truncated or unsafe filename values. */
internal fun parsePtpObjectFileName(data: ByteArray, offset: Int = 0): Pair<String, Int>? {
    if (offset !in data.indices) return null
    val codeUnits = data[offset].toInt() and 0xFF
    if (codeUnits <= 1) return null
    val byteCount = codeUnits * 2
    val valueOffset = offset + 1
    if (valueOffset + byteCount > data.size) return null
    if (!hasUtf16NullTerminator(data, valueOffset, codeUnits)) return null
    val decoded = String(data, valueOffset, byteCount, Charsets.UTF_16LE).trimEnd('\u0000')
    val fileName = cameraBaseFileName(decoded) ?: return null
    return fileName to (valueOffset + byteCount)
}

internal data class EmbeddedCameraFileName(
    val offset: Int,
    val value: String,
    val encoding: String,
)

private val CAMERA_MEDIA_EXTENSIONS = setOf("jpg", "jpeg", "nef", "mov", "mp4")

private fun isPlausibleCameraFileName(value: String): Boolean {
    val dot = value.lastIndexOf('.')
    if (dot !in 1 until value.lastIndex) return false
    val stem = value.substring(0, dot)
    val extension = value.substring(dot + 1).lowercase()
    return extension in CAMERA_MEDIA_EXTENSIONS &&
        stem.length in 2..32 &&
        stem.any(Char::isDigit) &&
        stem.all { it.isLetterOrDigit() || it == '_' || it == '-' }
}

/** Finds filename-shaped PTP strings or plain ASCII fields in Nikon metadata/file headers. */
internal fun findEmbeddedCameraFileNames(
    data: ByteArray,
    includePtpStrings: Boolean = true,
): List<EmbeddedCameraFileName> {
    val results = LinkedHashMap<String, EmbeddedCameraFileName>()
    if (includePtpStrings) {
        data.indices.forEach { offset ->
            val declaredLength = data[offset].toInt() and 0xFF
            if (declaredLength !in 6..40) return@forEach
            parsePtpObjectFileName(data, offset)?.first
                ?.takeIf(::isPlausibleCameraFileName)
                ?.let { name ->
                    results.putIfAbsent(
                        "$offset:$name",
                        EmbeddedCameraFileName(offset, name, "ptp-string"),
                    )
                }
        }
    }

    fun isStemByte(value: Int): Boolean =
        value in 'A'.code..'Z'.code ||
            value in 'a'.code..'z'.code ||
            value in '0'.code..'9'.code ||
            value == '_'.code || value == '-'.code

    var dot = 2
    while (dot + 4 <= data.size) {
        if (data[dot] != '.'.code.toByte()) {
            dot++
            continue
        }
        var end = dot + 1
        while (end < data.size && end - dot <= 5 && isStemByte(data[end].toInt() and 0xFF)) end++
        var start = dot - 1
        while (start >= 0 && dot - start <= 32 && isStemByte(data[start].toInt() and 0xFF)) start--
        start++
        if (start < dot && end > dot + 1) {
            val candidate = data.copyOfRange(start, end).toString(Charsets.US_ASCII)
            if (isPlausibleCameraFileName(candidate)) {
                results.putIfAbsent(
                    "$start:$candidate",
                    EmbeddedCameraFileName(start, candidate, "ascii"),
                )
            }
        }
        dot++
    }
    return results.values.toList()
}

/** Parses GetObjectPropList queried specifically for ObjectFileName (0xDC07). */
internal fun parseObjectFileNamePropertyList(data: ByteArray): Map<Int, String> {
    fun int32Le(offset: Int): Int =
        (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)

    fun uint16Le(offset: Int): Int =
        (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8)

    if (data.size < 4) return emptyMap()
    val count = int32Le(0).toLong() and 0xFFFFFFFFL
    if (count > (data.size - 4) / 9L) return emptyMap()
    val names = LinkedHashMap<Int, String>(count.toInt().coerceAtMost(4096))
    var offset = 4
    repeat(count.toInt()) {
        if (offset + 8 > data.size) return emptyMap()
        val handle = int32Le(offset)
        val propertyCode = uint16Le(offset + 4)
        val dataType = uint16Le(offset + 6)
        offset += 8
        if (propertyCode != PtpConstants.OBJECT_PROP_OBJECT_FILE_NAME || dataType != 0xFFFF) {
            return emptyMap()
        }
        val parsed = parsePtpObjectFileName(data, offset) ?: return emptyMap()
        names[handle] = parsed.first
        offset = parsed.second
    }
    return names
}

internal fun hasUsableStaAlbumStorage(response: Int, storageIds: List<Int>): Boolean =
    response == PtpConstants.RESPONSE_OK && storageIds.isNotEmpty()

/** STA-only initiator identities. The album identity never replaces the paired computer identity. */
internal enum class StaInitiatorIdentity {
    PAIRED_COMPUTER,
    ALBUM_EXPLORER,
}

/** File type fallback for paired STA sessions where Nikon denies ObjectInfo. */
internal fun staDirectObjectExtension(header: ByteArray): String = when {
    header.size >= 2 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() -> ".jpg"
    header.size >= 4 &&
        ((header[0] == 'I'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 0x2A.toByte() && header[3] == 0.toByte()) ||
            (header[0] == 'M'.code.toByte() && header[1] == 'M'.code.toByte() &&
                header[2] == 0.toByte() && header[3] == 0x2A.toByte())) -> ".nef"
    header.size >= 12 && header.copyOfRange(4, 8).contentEquals("ftyp".toByteArray()) -> {
        val brand = header.copyOfRange(8, 12).toString(Charsets.US_ASCII)
        if (brand == "qt  ") ".mov" else ".mp4"
    }
    else -> ".bin"
}

/** Converts EXIF `yyyy:MM:dd HH:mm:ss` into the PTP date form used by the existing UI. */
internal fun staDirectCaptureDate(exifDate: String?): String? {
    val digits = exifDate?.filter(Char::isDigit) ?: return null
    if (digits.length < 14) return null
    return digits.take(8) + "T" + digits.substring(8, 14)
}

/**
 * Builds a complete minimal JPEG containing only SOI + the EXIF APP1 segment + EOI.
 * Nikon's APP1 can be a few bytes larger than 64 KiB once JPEG framing is included, while the
 * original-file prefix is intentionally truncated. Feeding this envelope to ExifInterface avoids
 * making it parse an incomplete image scan.
 */
private fun jpegExifSegmentRange(header: ByteArray): IntRange? {
    if (header.size < 10 || header[0] != 0xFF.toByte() || header[1] != 0xD8.toByte()) return null
    var offset = 2
    while (offset + 4 <= header.size) {
        val markerStart = offset
        if (header[offset] != 0xFF.toByte()) return null
        while (offset < header.size && header[offset] == 0xFF.toByte()) offset++
        if (offset >= header.size) return null
        val marker = header[offset].toInt() and 0xFF
        offset++
        if (marker == 0xD9 || marker == 0xDA) return null
        if (marker == 0x01 || marker in 0xD0..0xD7) continue
        if (offset + 2 > header.size) return null
        val segmentLength =
            ((header[offset].toInt() and 0xFF) shl 8) or (header[offset + 1].toInt() and 0xFF)
        if (segmentLength < 2) return null
        val segmentEnd = offset + segmentLength
        if (segmentEnd > header.size) return null
        val payloadOffset = offset + 2
        val isExif = marker == 0xE1 && payloadOffset + 6 <= segmentEnd &&
            header[payloadOffset] == 'E'.code.toByte() &&
            header[payloadOffset + 1] == 'x'.code.toByte() &&
            header[payloadOffset + 2] == 'i'.code.toByte() &&
            header[payloadOffset + 3] == 'f'.code.toByte() &&
            header[payloadOffset + 4] == 0.toByte() &&
            header[payloadOffset + 5] == 0.toByte()
        if (isExif) {
            return markerStart until segmentEnd
        }
        offset = segmentEnd
    }
    return null
}

internal fun jpegExifEnvelope(header: ByteArray): ByteArray? {
    val segment = jpegExifSegmentRange(header) ?: return null
    val segmentBytes = segment.last - segment.first + 1
    return ByteArray(2 + segmentBytes + 2).also { envelope ->
        envelope[0] = 0xFF.toByte()
        envelope[1] = 0xD8.toByte()
        header.copyInto(
            envelope,
            destinationOffset = 2,
            startIndex = segment.first,
            endIndex = segment.last + 1,
        )
        envelope[envelope.lastIndex - 1] = 0xFF.toByte()
        envelope[envelope.lastIndex] = 0xD9.toByte()
    }
}

internal fun needsStaDirectJpegHeaderExpansion(
    prefix: ByteArray,
    maximumHeaderBytes: Int,
): Boolean = prefix.size < maximumHeaderBytes && jpegExifSegmentRange(prefix) == null

/** Bounded JPEG marker audit used to decide whether an independent MPF preview really exists. */
internal fun jpegContainerDiagnostics(bytes: ByteArray): String {
    if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) {
        return "not-jpeg"
    }
    val segments = ArrayList<String>(8)
    var offset = 2
    while (offset + 1 < bytes.size && segments.size < 12) {
        while (offset < bytes.size && bytes[offset] == 0xFF.toByte()) offset++
        if (offset >= bytes.size) break
        val marker = bytes[offset].toInt() and 0xFF
        offset++
        if (marker == 0xD9) {
            segments += "EOI"
            break
        }
        if (marker == 0xDA) {
            segments += "SOS"
            break
        }
        if (marker == 0x01 || marker in 0xD0..0xD7) continue
        if (offset + 2 > bytes.size) {
            segments += "0x%02X:truncated".format(marker)
            break
        }
        val segmentLength = ((bytes[offset].toInt() and 0xFF) shl 8) or
            (bytes[offset + 1].toInt() and 0xFF)
        if (segmentLength < 2 || offset.toLong() + segmentLength > bytes.size.toLong()) {
            segments += "0x%02X:%d/incomplete".format(marker, segmentLength)
            break
        }
        val payloadOffset = offset + 2
        val payloadLength = segmentLength - 2
        val name = when (marker) {
            in 0xE0..0xEF -> "APP${marker - 0xE0}"
            0xDB -> "DQT"
            in 0xC0..0xCF -> "SOF/0x%02X".format(marker)
            else -> "0x%02X".format(marker)
        }
        val signature = when {
            marker == 0xE1 && payloadLength >= 6 &&
                bytes.copyOfRange(payloadOffset, payloadOffset + 6).contentEquals(
                    byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(),
                        'f'.code.toByte(), 0, 0),
                ) -> "Exif"
            marker == 0xE2 && payloadLength >= 4 &&
                bytes.copyOfRange(payloadOffset, payloadOffset + 4).contentEquals(
                    byteArrayOf('M'.code.toByte(), 'P'.code.toByte(), 'F'.code.toByte(), 0),
                ) -> "MPF"
            else -> null
        }
        segments += "$name:$segmentLength${signature?.let { "/$it" }.orEmpty()}"
        offset += segmentLength
    }
    return segments.joinToString(",").ifEmpty { "empty" }
}

internal data class JpegMpfPreviewReference(
    val offset: Long,
    val length: Int,
    val imageType: Int,
)

/**
 * Parses the MP Index IFD in a JPEG APP2 `MPF\0` segment. MP image offsets are relative to the
 * TIFF byte-order field at the start of the MP header; only independently stored large-thumbnail
 * JPEGs are returned. The primary image at offset 0 is deliberately excluded.
 */
internal fun parseJpegMpfPreviews(
    bytes: ByteArray,
    objectSize: Long = Long.MAX_VALUE,
): List<JpegMpfPreviewReference> {
    data class MpfSegment(val tiffBase: Int, val end: Int)

    fun findMpfSegment(): MpfSegment? {
        if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return null
        var offset = 2
        while (offset + 1 < bytes.size) {
            while (offset < bytes.size && bytes[offset] == 0xFF.toByte()) offset++
            if (offset >= bytes.size) return null
            val marker = bytes[offset].toInt() and 0xFF
            offset++
            if (marker == 0xD9 || marker == 0xDA) return null
            if (marker == 0x01 || marker in 0xD0..0xD7) continue
            if (offset + 2 > bytes.size) return null
            val segmentLength = ((bytes[offset].toInt() and 0xFF) shl 8) or
                (bytes[offset + 1].toInt() and 0xFF)
            if (segmentLength < 2 || offset.toLong() + segmentLength > bytes.size.toLong()) {
                return null
            }
            val payload = offset + 2
            if (marker == 0xE2 && segmentLength >= 14 &&
                bytes[payload] == 'M'.code.toByte() &&
                bytes[payload + 1] == 'P'.code.toByte() &&
                bytes[payload + 2] == 'F'.code.toByte() &&
                bytes[payload + 3] == 0.toByte()
            ) {
                return MpfSegment(tiffBase = payload + 4, end = offset + segmentLength)
            }
            offset += segmentLength
        }
        return null
    }

    val segment = findMpfSegment() ?: return emptyList()
    val littleEndian = when {
        bytes[segment.tiffBase] == 'I'.code.toByte() &&
            bytes[segment.tiffBase + 1] == 'I'.code.toByte() -> true
        bytes[segment.tiffBase] == 'M'.code.toByte() &&
            bytes[segment.tiffBase + 1] == 'M'.code.toByte() -> false
        else -> return emptyList()
    }

    fun u16(offset: Int): Int? {
        if (offset < segment.tiffBase || offset + 2 > segment.end) return null
        val a = bytes[offset].toInt() and 0xFF
        val b = bytes[offset + 1].toInt() and 0xFF
        return if (littleEndian) a or (b shl 8) else (a shl 8) or b
    }

    fun u32(offset: Int): Long? {
        if (offset < segment.tiffBase || offset + 4 > segment.end) return null
        var value = 0L
        if (littleEndian) {
            repeat(4) { index ->
                value = value or ((bytes[offset + index].toLong() and 0xFF) shl (index * 8))
            }
        } else {
            repeat(4) { index ->
                value = (value shl 8) or (bytes[offset + index].toLong() and 0xFF)
            }
        }
        return value
    }

    if (u16(segment.tiffBase + 2) != 42) return emptyList()
    val ifdOffset = u32(segment.tiffBase + 4) ?: return emptyList()
    val ifdStartLong = segment.tiffBase.toLong() + ifdOffset
    if (ifdStartLong !in segment.tiffBase.toLong() until segment.end.toLong()) return emptyList()
    val ifdStart = ifdStartLong.toInt()
    val entryCount = u16(ifdStart) ?: return emptyList()
    if (entryCount > 64 || ifdStart.toLong() + 2L + entryCount.toLong() * 12L > segment.end) {
        return emptyList()
    }

    var declaredImageCount: Int? = null
    var mpEntryOffset: Int? = null
    var mpEntryBytes = 0
    repeat(entryCount) { index ->
        val entry = ifdStart + 2 + index * 12
        val tag = u16(entry) ?: return@repeat
        val type = u16(entry + 2) ?: return@repeat
        val count = u32(entry + 4) ?: return@repeat
        when (tag) {
            0xB001 -> if (type == 4 && count == 1L) {
                declaredImageCount = u32(entry + 8)?.toInt()
            }
            0xB002 -> if (type == 7 && count in 16L..(16L * 64L) && count % 16L == 0L) {
                val relative = u32(entry + 8) ?: return@repeat
                val absolute = segment.tiffBase.toLong() + relative
                if (absolute >= segment.tiffBase && absolute + count <= segment.end) {
                    mpEntryOffset = absolute.toInt()
                    mpEntryBytes = count.toInt()
                }
            }
        }
    }

    val entriesStart = mpEntryOffset ?: return emptyList()
    val availableCount = mpEntryBytes / 16
    val imageCount = minOf(declaredImageCount ?: availableCount, availableCount, 64)
    val previews = ArrayList<JpegMpfPreviewReference>(imageCount)
    repeat(imageCount) { index ->
        val entry = entriesStart + index * 16
        val attributes = u32(entry) ?: return@repeat
        val length = u32(entry + 4) ?: return@repeat
        val relativeOffset = u32(entry + 8) ?: return@repeat
        val imageFormat = (attributes ushr 24) and 0x07
        val imageType = (attributes and 0x00FFFFFF).toInt()
        val absoluteOffset = segment.tiffBase.toLong() + relativeOffset
        if (imageFormat == 0L && imageType in 0x010001..0x010005 &&
            relativeOffset > 0L &&
            length in 4L..STA_DIRECT_MAX_EMBEDDED_PREVIEW_BYTES.toLong() &&
            absoluteOffset > 0L && absoluteOffset + length <= objectSize
        ) {
            previews += JpegMpfPreviewReference(
                offset = absoluteOffset,
                length = length.toInt(),
                imageType = imageType,
            )
        }
    }
    return previews.distinct().sortedWith(
        compareBy<JpegMpfPreviewReference> {
            when (it.imageType) {
                0x010002 -> 0 // exact FHD
                0x010003 -> 1 // 4K if FHD is absent
                0x010001 -> 2 // VGA is still better than the EXIF thumbnail
                else -> 3
            }
        }.thenBy(JpegMpfPreviewReference::length),
    )
}

internal data class NikonMakerFileInfo(
    val directoryNumber: Int,
    val fileNumber: Int,
)

internal data class NikonFileNumberAnchor(
    val handleSequence: Int,
    val directoryNumber: Int,
    val fileNumber: Int,
)

/**
 * Nikon's paired-STA handles retain the camera's monotonically increasing 24-bit file sequence;
 * the high byte only identifies JPG/RAW/video. A MakerNote FileInfo record therefore anchors the
 * exact DCF number for neighbouring objects, including MP4 files that carry no EXIF MakerNote.
 */
internal fun deriveNikonMakerFileInfo(
    anchor: NikonFileNumberAnchor,
    handle: Int,
): NikonMakerFileInfo? {
    val sequence = handle and 0x00FFFFFF
    val delta = sequence.toLong() - anchor.handleSequence.toLong()
    val absoluteFileNumber = anchor.fileNumber.toLong() + delta
    val directoryDelta = Math.floorDiv(absoluteFileNumber, 10_000L)
    val fileNumber = Math.floorMod(absoluteFileNumber, 10_000L).toInt()
    val directoryNumber = anchor.directoryNumber.toLong() + directoryDelta
    return NikonMakerFileInfo(directoryNumber.toInt(), fileNumber).takeIf {
        directoryNumber in 99L..999L
    }
}

internal fun nikonDefaultCameraFileName(
    fileInfo: NikonMakerFileInfo,
    extension: String,
    formatPaddedDecimal: (value: Int, width: Int) -> String = ::formatCameraMetadataDecimalForAndroid,
): String? {
    val normalizedExtension = extension.removePrefix(".").uppercase()
    if (normalizedExtension.lowercase() !in CAMERA_MEDIA_EXTENSIONS) return null
    return "DSC_${formatPaddedDecimal(fileInfo.fileNumber, 4)}.$normalizedExtension"
}

/**
 * Nikon 0x9434 的 Z 系列对象索引记录。载荷为 u32 version、u32 count，随后每项 16 字节：
 * handle、4 字节保留值、0/秒/分/时/日/月/年(u16 LE)。只接受完整且有效的记录，未知固件
 * 布局直接返回空表，让调用方安全回退到逐对象文件头解析。
 */
internal fun parseNikonObjectsMetadataCaptureDates(
    data: ByteArray?,
    formatPaddedDecimal: (value: Int, width: Int) -> String = ::formatCameraMetadataDecimalForAndroid,
): Map<Int, String> {
    if (data == null || data.size < 8) return emptyMap()
    fun u32(offset: Int): Int =
        (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)

    val version = u32(0)
    val count = u32(4)
    if (version != 100 || count <= 0 || count > (data.size - 8) / 16 ||
        8L + count * 16L != data.size.toLong()
    ) {
        return emptyMap()
    }
    val result = LinkedHashMap<Int, String>(count)
    repeat(count) { index ->
        val offset = 8 + index * 16
        val handle = u32(offset)
        val second = data[offset + 9].toInt() and 0xFF
        val minute = data[offset + 10].toInt() and 0xFF
        val hour = data[offset + 11].toInt() and 0xFF
        val day = data[offset + 12].toInt() and 0xFF
        val month = data[offset + 13].toInt() and 0xFF
        val year = (data[offset + 14].toInt() and 0xFF) or
            ((data[offset + 15].toInt() and 0xFF) shl 8)
        if (handle != 0 && year in 1990..2200 && month in 1..12 && day in 1..31 &&
            hour in 0..23 && minute in 0..59 && second in 0..60
        ) {
            result[handle] = buildString(15) {
                append(formatPaddedDecimal(year, 4))
                append(formatPaddedDecimal(month, 2))
                append(formatPaddedDecimal(day, 2))
                append('T')
                append(formatPaddedDecimal(hour, 2))
                append(formatPaddedDecimal(minute, 2))
                append(formatPaddedDecimal(second, 2))
            }
        }
    }
    return result
}

/** Z30 配对 STA 的 handle 高字节是媒体种类；未知值必须回退读文件头，不能猜格式。 */
internal fun staDirectExtensionFromHandle(handle: Int): String? = when (handle ushr 24 and 0xFF) {
    0x29 -> ".jpg"
    0x09 -> ".nef"
    0x61 -> ".mp4"
    else -> null
}

/**
 * Reads Nikon MakerNote tag 0x00B8 (FileInfo) from a bounded JPEG/NEF prefix.
 * FileInfo contains the DCF directory and four-digit file number even when paired STA denies
 * ObjectInfo. It intentionally does not guess the camera-configurable three-character prefix.
 */
internal fun nikonMakerFileInfo(bytes: ByteArray): NikonMakerFileInfo? {
    fun tiffStart(): Int? {
        if (bytes.size >= 8 &&
            ((bytes[0] == 'I'.code.toByte() && bytes[1] == 'I'.code.toByte()) ||
                (bytes[0] == 'M'.code.toByte() && bytes[1] == 'M'.code.toByte()))
        ) {
            return 0
        }
        if (bytes.size < 12 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return null
        var offset = 2
        while (offset + 4 <= bytes.size) {
            if (bytes[offset] != 0xFF.toByte()) return null
            while (offset < bytes.size && bytes[offset] == 0xFF.toByte()) offset++
            if (offset >= bytes.size) return null
            val marker = bytes[offset].toInt() and 0xFF
            offset++
            if (marker == 0xD9 || marker == 0xDA) return null
            if (marker == 0x01 || marker in 0xD0..0xD7) continue
            if (offset + 2 > bytes.size) return null
            val length = ((bytes[offset].toInt() and 0xFF) shl 8) or
                (bytes[offset + 1].toInt() and 0xFF)
            if (length < 2 || offset + length > bytes.size) return null
            val payload = offset + 2
            if (marker == 0xE1 && payload + 14 <= offset + length &&
                bytes.copyOfRange(payload, payload + 6).contentEquals(
                    byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(),
                        'f'.code.toByte(), 0, 0),
                )
            ) {
                return payload + 6
            }
            offset += length
        }
        return null
    }

    data class Entry(val type: Int, val count: Long, val value: Long, val inlineOffset: Int)

    fun byteOrder(base: Int): Boolean? = when {
        base + 8 > bytes.size -> null
        bytes[base] == 'I'.code.toByte() && bytes[base + 1] == 'I'.code.toByte() -> true
        bytes[base] == 'M'.code.toByte() && bytes[base + 1] == 'M'.code.toByte() -> false
        else -> null
    }

    fun u16(offset: Int, littleEndian: Boolean): Int? {
        if (offset < 0 || offset + 2 > bytes.size) return null
        val a = bytes[offset].toInt() and 0xFF
        val b = bytes[offset + 1].toInt() and 0xFF
        return if (littleEndian) a or (b shl 8) else (a shl 8) or b
    }

    fun u32(offset: Int, littleEndian: Boolean): Long? {
        if (offset < 0 || offset + 4 > bytes.size) return null
        var value = 0L
        if (littleEndian) {
            repeat(4) { index ->
                value = value or ((bytes[offset + index].toLong() and 0xFF) shl (index * 8))
            }
        } else {
            repeat(4) { index ->
                value = (value shl 8) or (bytes[offset + index].toLong() and 0xFF)
            }
        }
        return value
    }

    fun findEntry(ifdOffset: Int, littleEndian: Boolean, tag: Int): Entry? {
        if (ifdOffset < 0 || ifdOffset.toLong() + 2L > bytes.size.toLong()) return null
        val count = u16(ifdOffset, littleEndian) ?: return null
        val entriesEnd = ifdOffset.toLong() + 2L + count.toLong() * 12L + 4L
        if (count > 512 || entriesEnd > bytes.size.toLong()) return null
        repeat(count) { index ->
            val entry = ifdOffset + 2 + index * 12
            if (u16(entry, littleEndian) == tag) {
                return Entry(
                    type = u16(entry + 2, littleEndian) ?: return null,
                    count = u32(entry + 4, littleEndian) ?: return null,
                    value = u32(entry + 8, littleEndian) ?: return null,
                    inlineOffset = entry + 8,
                )
            }
        }
        return null
    }

    fun entryDataOffset(base: Int, entry: Entry, requiredBytes: Int): Int? {
        if (requiredBytes < 0) return null
        val unitSize = when (entry.type) {
            1, 2, 7 -> 1
            3 -> 2
            4, 9 -> 4
            5, 10 -> 8
            else -> return null
        }
        if (entry.count <= 0 || entry.count > Int.MAX_VALUE.toLong() / unitSize) return null
        val declaredBytes = entry.count * unitSize
        if (declaredBytes < requiredBytes.toLong()) return null
        val offset = if (declaredBytes <= 4) {
            entry.inlineOffset
        } else {
            val absolute = base.toLong() + entry.value
            absolute.takeIf { it in 0L..Int.MAX_VALUE.toLong() }?.toInt() ?: return null
        }
        return offset.takeIf {
            it >= 0 && it.toLong() + requiredBytes.toLong() <= bytes.size.toLong()
        }
    }

    fun relativeOffset(base: Int, relative: Long): Int? {
        val absolute = base.toLong() + relative
        return absolute.takeIf { it in 0L until bytes.size.toLong() }?.toInt()
    }

    val outerBase = tiffStart() ?: return null
    val outerLittle = byteOrder(outerBase) ?: return null
    if (u16(outerBase + 2, outerLittle) != 42) return null
    val ifd0 = relativeOffset(outerBase, u32(outerBase + 4, outerLittle) ?: return null)
        ?: return null
    val exifPointer = findEntry(ifd0, outerLittle, 0x8769) ?: return null
    if (exifPointer.type != 4 || exifPointer.count != 1L) return null
    val exifIfd = relativeOffset(outerBase, exifPointer.value) ?: return null
    val makerEntry = findEntry(exifIfd, outerLittle, 0x927C) ?: return null
    val makerOffset = entryDataOffset(outerBase, makerEntry, requiredBytes = 18) ?: return null
    if (bytes[makerOffset] != 'N'.code.toByte() ||
        bytes[makerOffset + 1] != 'i'.code.toByte() ||
        bytes[makerOffset + 2] != 'k'.code.toByte() ||
        bytes[makerOffset + 3] != 'o'.code.toByte() ||
        bytes[makerOffset + 4] != 'n'.code.toByte() ||
        bytes[makerOffset + 5] != 0.toByte()
    ) {
        return null
    }

    val makerBase = makerOffset + 10
    val makerLittle = byteOrder(makerBase) ?: return null
    if (u16(makerBase + 2, makerLittle) != 42) return null
    val makerIfd = relativeOffset(makerBase, u32(makerBase + 4, makerLittle) ?: return null)
        ?: return null
    val fileInfoEntry = findEntry(makerIfd, makerLittle, 0x00B8) ?: return null
    val fileInfo = entryDataOffset(makerBase, fileInfoEntry, requiredBytes = 10) ?: return null

    fun candidate(littleEndian: Boolean): NikonMakerFileInfo? {
        val directory = u16(fileInfo + 6, littleEndian) ?: return null
        val file = u16(fileInfo + 8, littleEndian) ?: return null
        return NikonMakerFileInfo(directory, file).takeIf {
            it.directoryNumber in 99..999 && it.fileNumber in 0..9999
        }
    }
    val little = candidate(true)
    val big = candidate(false)
    return when {
        little != null && big == null -> little
        big != null && little == null -> big
        makerLittle -> little ?: big
        else -> big ?: little
    }
}

/** Reads QuickTime/MP4 `mvhd.creation_time` (seconds since 1904-01-01, big-endian). */
internal fun staDirectVideoCaptureDate(bytes: ByteArray): String? {
    var index = 0
    while (index + 12 <= bytes.size) {
        if (bytes[index] == 'm'.code.toByte() &&
            bytes[index + 1] == 'v'.code.toByte() &&
            bytes[index + 2] == 'h'.code.toByte() &&
            bytes[index + 3] == 'd'.code.toByte()
        ) {
            val version = bytes[index + 4].toInt() and 0xFF
            val creationOffset = index + 8
            val byteCount = if (version == 0) 4 else if (version == 1) 8 else return null
            if (creationOffset + byteCount > bytes.size) return null
            var secondsSince1904 = 0L
            repeat(byteCount) { offset ->
                secondsSince1904 = (secondsSince1904 shl 8) or
                    (bytes[creationOffset + offset].toLong() and 0xFF)
            }
            val unixSeconds = secondsSince1904 - QUICKTIME_EPOCH_OFFSET_SECONDS
            if (unixSeconds <= 0L) return null
            return runCatching {
                STA_DIRECT_DATE_FORMATTER.format(Instant.ofEpochSecond(unixSeconds))
            }.getOrNull()
        }
        index++
    }
    return null
}

internal data class NefPreviewReference(val offset: Long, val length: Int)

internal data class StaDirectRawThumbnailProbePlan(
    val initialBytes: Int,
    val maximumBytes: Int,
)

internal fun staDirectRawThumbnailProbePlan(
    availableBytes: Long,
    previousThumbnailBytes: Int,
): StaDirectRawThumbnailProbePlan? {
    if (availableBytes <= 0L) return null
    val previous = previousThumbnailBytes.coerceAtLeast(0).toLong()
    val maximum = minOf(
        availableBytes,
        maxOf(192L * 1024, previous + 64L * 1024),
        Int.MAX_VALUE.toLong(),
    ).toInt()
    val initial = minOf(
        maximum.toLong(),
        maxOf(128L * 1024, previous + 16L * 1024),
    ).toInt()
    return StaDirectRawThumbnailProbePlan(initial, maximum)
}

/** Returns the exact range of the largest complete JPEG embedded in a bounded RAW prefix. */
internal fun largestEmbeddedJpegRange(
    bytes: ByteArray,
    validLength: Int = bytes.size,
): NefPreviewReference? {
    val limit = validLength.coerceIn(0, bytes.size)
    var bestStart = -1
    var bestEnd = -1
    var index = 0
    while (index + 1 < limit) {
        if (bytes[index] == 0xFF.toByte() && bytes[index + 1] == 0xD8.toByte()) {
            val end = completeEmbeddedJpegEnd(bytes, index, limit)
            if (end != null) {
                if (end - index > bestEnd - bestStart) {
                    bestStart = index
                    bestEnd = end
                }
                index = end
                continue
            }
            index += 2
            continue
        }
        index++
    }
    return if (bestStart >= 0) {
        NefPreviewReference(bestStart.toLong(), bestEnd - bestStart)
    } else {
        null
    }
}

/** Validate JPEG framing without decoding pixels or mistaking opaque RAW/APP bytes for images. */
private fun completeEmbeddedJpegEnd(bytes: ByteArray, start: Int, limit: Int): Int? {
    var index = start + 2
    var frameComponents = 0
    var hasScan = false
    var inScan = false
    while (index < limit) {
        if (inScan) {
            while (index < limit && bytes[index] != 0xFF.toByte()) index++
        } else if (bytes[index] != 0xFF.toByte()) {
            return null
        }
        while (index < limit && bytes[index] == 0xFF.toByte()) index++
        if (index >= limit) return null
        val marker = bytes[index++].toInt() and 0xFF
        if (inScan && (marker == 0x00 || marker in 0xD0..0xD7 || marker == 0x01)) {
            continue // Byte stuffing, restart markers and arithmetic-coding TEM carry no length.
        }
        if (marker == 0xD9) return index.takeIf { hasScan }
        if (marker == 0xD8 || marker == 0x00 || marker in 0xD0..0xD7) return null
        if (marker == 0x01) continue
        if (marker !in 0xC0..0xFE || index + 2 > limit) return null
        val length = ((bytes[index].toInt() and 0xFF) shl 8) or
            (bytes[index + 1].toInt() and 0xFF)
        if (length < 2 || length > limit - index) return null

        val isFrame = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
        if (isFrame) {
            if (length < 8) return null
            val width = ((bytes[index + 5].toInt() and 0xFF) shl 8) or
                (bytes[index + 6].toInt() and 0xFF)
            frameComponents = bytes[index + 7].toInt() and 0xFF
            if (width == 0 || frameComponents == 0 || length != 8 + 3 * frameComponents) return null
        }
        if (marker == 0xDA) {
            if (frameComponents == 0 || length < 6) return null
            val scanComponents = bytes[index + 2].toInt() and 0xFF
            if (scanComponents !in 1..frameComponents || length != 6 + 2 * scanComponents) return null
            hasScan = true
            inScan = true
        } else if (marker != 0xDC) {
            // DNL may supply the image height during a scan; other segments end the current scan.
            inScan = false
        }
        index += length
    }
    return null
}

/** Returns the largest complete JPEG embedded in a bounded RAW prefix. */
internal fun largestEmbeddedJpeg(bytes: ByteArray): ByteArray? =
    largestEmbeddedJpegRange(bytes)?.let { range ->
        bytes.copyOfRange(range.offset.toInt(), range.offset.toInt() + range.length)
    }

internal data class NefHeaderMetadata(
    val captureDate: String?,
    val previews: List<NefPreviewReference>,
)

/** Parses the bounded TIFF directory tree and returns exact embedded-JPEG ranges. */
internal fun parseNefHeaderMetadata(
    bytes: ByteArray,
    validLength: Int = bytes.size,
): NefHeaderMetadata {
    val limit = validLength.coerceIn(0, bytes.size)
    if (limit < 8) return NefHeaderMetadata(null, emptyList())
    val littleEndian = when {
        bytes[0] == 'I'.code.toByte() && bytes[1] == 'I'.code.toByte() -> true
        bytes[0] == 'M'.code.toByte() && bytes[1] == 'M'.code.toByte() -> false
        else -> return NefHeaderMetadata(null, emptyList())
    }

    fun u16(offset: Int): Int? {
        if (offset < 0 || offset + 2 > limit) return null
        val first = bytes[offset].toInt() and 0xFF
        val second = bytes[offset + 1].toInt() and 0xFF
        return if (littleEndian) first or (second shl 8) else (first shl 8) or second
    }
    fun u32(offset: Int): Long? {
        if (offset < 0 || offset + 4 > limit) return null
        var value = 0L
        if (littleEndian) {
            repeat(4) { index ->
                value = value or ((bytes[offset + index].toLong() and 0xFF) shl (index * 8))
            }
        } else {
            repeat(4) { index ->
                value = (value shl 8) or (bytes[offset + index].toLong() and 0xFF)
            }
        }
        return value
    }
    if (u16(2) != 42) return NefHeaderMetadata(null, emptyList())

    val previews = ArrayList<NefPreviewReference>()
    val visited = HashSet<Int>()
    var bestDate: Pair<Int, String>? = null

    fun typeSize(type: Int): Int = when (type) {
        1, 2, 7 -> 1
        3 -> 2
        4, 9 -> 4
        5, 10 -> 8
        else -> 0
    }

    fun valueOffset(entryOffset: Int, type: Int, count: Long): Int? {
        val unit = typeSize(type)
        if (unit == 0 || count <= 0 || count > Int.MAX_VALUE / unit) return null
        val byteCount = count.toInt() * unit
        return if (byteCount <= 4) entryOffset + 8 else u32(entryOffset + 8)?.toInt()
    }

    fun numericValues(entryOffset: Int, type: Int, count: Long): List<Long> {
        if (type != 3 && type != 4) return emptyList()
        val start = valueOffset(entryOffset, type, count) ?: return emptyList()
        val step = if (type == 3) 2 else 4
        if (count > 64 || start < 0 || start + count * step > limit) return emptyList()
        return (0 until count.toInt()).mapNotNull { index ->
            if (type == 3) u16(start + index * step)?.toLong() else u32(start + index * step)
        }
    }

    fun asciiValue(entryOffset: Int, type: Int, count: Long): String? {
        if (type != 2 || count <= 1 || count > 128) return null
        val start = valueOffset(entryOffset, type, count) ?: return null
        val length = count.toInt()
        if (start < 0 || start + length > limit) return null
        return bytes.copyOfRange(start, start + length)
            .toString(Charsets.US_ASCII)
            .trimEnd('\u0000', ' ')
            .takeIf(String::isNotBlank)
    }

    fun parseIfd(ifdOffset: Int, depth: Int) {
        if (depth > 8 || ifdOffset < 8 || !visited.add(ifdOffset)) return
        val count = u16(ifdOffset) ?: return
        if (count > 512) return
        val entriesStart = ifdOffset + 2
        if (entriesStart + count * 12 + 4 > limit) return

        var jpegOffsets = emptyList<Long>()
        var jpegLengths = emptyList<Long>()
        var stripOffsets = emptyList<Long>()
        var stripLengths = emptyList<Long>()
        var compression: Long? = null
        val childIfds = ArrayList<Int>()

        repeat(count) { index ->
            val entry = entriesStart + index * 12
            val tag = u16(entry) ?: return@repeat
            val type = u16(entry + 2) ?: return@repeat
            val valueCount = u32(entry + 4) ?: return@repeat
            val values = numericValues(entry, type, valueCount)
            when (tag) {
                0x0103 -> compression = values.firstOrNull()
                0x0111 -> stripOffsets = values
                0x0117 -> stripLengths = values
                0x014A, 0x8769 -> values.mapTo(childIfds) { it.toInt() }
                0x0201 -> jpegOffsets = values
                0x0202 -> jpegLengths = values
                0x0132, 0x9003, 0x9004 -> {
                    val priority = when (tag) {
                        0x9003 -> 3
                        0x9004 -> 2
                        else -> 1
                    }
                    asciiValue(entry, type, valueCount)?.let { raw ->
                        staDirectCaptureDate(raw)?.let { date ->
                            if (bestDate == null || priority > checkNotNull(bestDate).first) {
                                bestDate = priority to date
                            }
                        }
                    }
                }
            }
        }

        fun addRanges(offsets: List<Long>, lengths: List<Long>) {
            offsets.zip(lengths).forEach { (offset, length) ->
                if (offset > 0L && length in 4..STA_DIRECT_MAX_EMBEDDED_PREVIEW_BYTES.toLong()) {
                    previews += NefPreviewReference(offset, length.toInt())
                }
            }
        }
        addRanges(jpegOffsets, jpegLengths)
        if (compression == 6L) addRanges(stripOffsets, stripLengths)

        val nextIfdOffset = u32(entriesStart + count * 12)?.toInt() ?: 0
        if (nextIfdOffset > 0) childIfds += nextIfdOffset
        childIfds.forEach { child -> parseIfd(child, depth + 1) }
    }

    parseIfd(u32(4)?.toInt() ?: return NefHeaderMetadata(null, emptyList()), 0)
    return NefHeaderMetadata(
        captureDate = bestDate?.second,
        previews = previews.distinct().sortedByDescending(NefPreviewReference::length),
    )
}

private const val QUICKTIME_EPOCH_OFFSET_SECONDS = 2_082_844_800L
private const val STA_DIRECT_MAX_EMBEDDED_PREVIEW_BYTES = 16 * 1024 * 1024
private val STA_DIRECT_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss").withZone(ZoneId.systemDefault())

class NikonCamera(private val context: Context) {
    private var cmdSocket: Socket? = null
    private var evtSocket: Socket? = null
    private var cmdInput: java.io.InputStream? = null
    private var evtInput: java.io.InputStream? = null
    private var cmdOutput: OutputStream? = null
    private var usbPtp: UsbPtpConnection? = null
    private var connectedUsbManager: UsbManager? = null
    private var connectedUsbDevice: UsbDevice? = null
    /** STA does not expose a reliable ProtectionStatus; keep the generic parser from consuming it. */
    @Volatile private var staSession = false
    private var tid = 0
    private val cmdReader = PacketReader(context)
    private val evtReader = PacketReader(context)
    private var evtThread: Thread? = null
    private val ptpIpEventChannel = Channel<Pair<Int, Long>>(capacity = 64)
    internal val ptpIpEvents: Flow<Pair<Int, Long>> = ptpIpEventChannel.receiveAsFlow()
    private val staDiagnosticLines = StaConnectionTrace()
    internal val staDiagnosticReport: String
        get() = staDiagnosticLines.report()
    @Volatile internal var staAlbumAccessValidated = false
        private set
    @Volatile internal var staStorageProbeReached = false
        private set
    private var staEmptyObjectListObserved = false
    private var staObjectHandlesObserved = false
    /** ObjectInfo/GetThumb are denied, but size and partial original reads were verified. */
    @Volatile internal var staDirectObjectReadValidated = false
        private set
    private val staDirectMetadataDiagnostics = java.util.concurrent.ConcurrentHashMap<String, String>()
    internal val staDirectMetadataDiagnosticReports: List<String>
        get() = staDirectMetadataDiagnostics.toSortedMap().values.toList()
    // Encoded thumbnail bytes use a bounded LRU rather than a one-shot handoff. A visible cell can
    // be cancelled after camera IO but before disk write/decode; retaining recent bytes lets its
    // replacement finish locally instead of downloading the same RAW preview again.
    private val staDirectThumbnails = LinkedHashMap<Int, ByteArray>(16, 0.75f, true)
    private var staDirectThumbnailBytes = 0
    private val staDirectNoThumbnail = HashSet<Int>()
    private val staDirectFiles = HashMap<Int, FileInfo>()
    private val staDirectJpegMpfPreviews = HashMap<Int, List<JpegMpfPreviewReference>>()
    private val staDirectJpegThumbnailChecked = HashSet<Int>()
    private val staDirectRawPreviews = HashMap<Int, List<NefPreviewReference>>()
    // Same-camera NEFs usually place their grid JPEG at a stable offset. This session-only hint is
    // always JPEG-validated and falls back to the full prefix parser on the first mismatch.
    private var staDirectRawThumbnailHint: NefPreviewReference? = null
    // A scan-only thumbnail is not proof that the RAW's largest preview was found. Keep indexed
    // IFD references separate so full-screen preview never mistakes the first small JPEG for FHD.
    private val staDirectRawIndexedPreviews = HashSet<Int>()
    private val staDirectOriginalFileNames = HashMap<Int, String>()
    private val staDirectCaptureDates = HashMap<Int, String>()
    // Only small decoded ratings are retained; encoded photo prefixes have their separate budget.
    private val photoRatings = java.util.Collections.synchronizedMap(LinkedHashMap<Int, Int>())
    private val photoRatingOrigins = java.util.Collections.synchronizedMap(LinkedHashMap<Int, String>())
    /** Explicit STA protection-header probe baselines; never consumed by the real filter. */
    private val protectionHeaderProbeBaselines = HashMap<Int, ByteArray>()
    internal val photoRatingGeneration = MutableStateFlow(0)

    internal fun cachedPhotoRating(handle: Int): Int? = photoRatings[handle]
    internal fun cachedPhotoRatingOrigin(handle: Int): String? = photoRatingOrigins[handle]

    internal fun invalidatePhotoRatings() {
        synchronized(photoRatings) {
            photoRatings.clear()
            photoRatingOrigins.clear()
            photoRatingGeneration.value += 1
        }
    }

    private fun capturePhotoRating(handle: Int, bytes: ByteArray, validLength: Int = bytes.size, origin: String = "header") {
        val generation = photoRatingGeneration.value
        val length = minOf(validLength, bytes.size, 262144)
        if (length < 8) return
        val prefix = if (length == bytes.size) bytes else bytes.copyOf(length)
        val rating = parsePhotoRating(prefix) ?: parseNikonVideoRating(prefix) ?: return
        rememberPhotoRating(handle, rating, generation, origin)
    }

    private fun rememberPhotoRating(handle: Int, rating: Int, generation: Int, origin: String = "header") {
        synchronized(photoRatings) {
            if (generation != photoRatingGeneration.value) return
            photoRatings[handle] = rating
            photoRatingOrigins[handle] = origin
            while (photoRatings.size > 8192) photoRatings.remove(photoRatings.keys.first())
        }
    }

    // Capability failures belong to a connection and media kind, never to another camera/mode.
    private class RatingReadDeferred : Exception("Camera busy; rating scan deferred")
    private val ratingUnsupportedExtensions = HashSet<String>()
    private var ratingOperationUnsupported = false

    private fun resetRatingCapabilityState() {
        ratingUnsupportedExtensions.clear()
        ratingOperationUnsupported = false
        ratingNikonHeaderUnsupported = false
        ratingStandardHeaderUnsupported = false
    }

    internal suspend fun readObjectRating(file: FileInfo): Int? = ioGate.withRatingTransaction("RATING") {
        withContext(Dispatchers.IO) {
            if (ratingOperationUnsupported || file.extension in ratingUnsupportedExtensions) return@withContext null
            if (!sessionOpen) throw RatingReadDeferred()
            val generation = photoRatingGeneration.value
            try {
                // AP bodies may implement this without advertising it in DeviceInfo.
                sendCmd(PtpConstants.GET_OBJECT_PROP_VALUE, file.handle, 0xDC8A)
                val (response, bytes) = recvRespWithPayload()
                if (generation != photoRatingGeneration.value) return@withContext null
                when (response) {
                    0x2001 -> bytes?.let(::parseNikonObjectRating)?.also { rememberPhotoRating(file.handle, it, generation, "object-read") }
                    0x2005 -> { ratingOperationUnsupported = true; null }
                    0xA80A, 0xA801 -> { ratingUnsupportedExtensions += file.extension; null }
                    0x2019 -> throw RatingReadDeferred()
                    // Denied and object errors do not prove persistent lack of support.
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is RatingReadDeferred) closeQuietly()
                // Stop the scan after a transport failure, rather than retrying every file.
                throw e
            }
        }
    }

    /**
     * AP/USB rating read used by the list scan. JPEG remains an object-property read. A RAW
     * object-property miss is remembered for this connection after the first probe, because the
     * camera has already demonstrated that 0xDC8A is not implemented for that extension; the
     * current and subsequent NEF/NRW files then use their own header rating directly.
     */
    internal suspend fun readObjectOrRawHeaderRating(file: FileInfo): Int? {
        val isRaw = file.extension.equals(".NEF", true) || file.extension.equals(".NRW", true)
        if (!isRaw) return readObjectRating(file)
        if (file.extension in ratingUnsupportedExtensions) {
            return readPhotoRatingHeader(file)
        }
        val objectValue = readObjectRating(file)
        if (objectValue != null) return objectValue
        // A null RAW object read is enough to stop probing this extension repeatedly. The header
        // path is the verified Nikon RAW fallback and also resolves the first file immediately.
        ratingUnsupportedExtensions += file.extension
        return readPhotoRatingHeader(file)
    }

    private var ratingNikonHeaderUnsupported = false
    private var ratingStandardHeaderUnsupported = false

    /** At most 256KiB total; extend the prefix rather than download its first half twice. */
    internal suspend fun readPhotoRatingHeader(file: FileInfo): Int? {
        val requestedAt = SystemClock.elapsedRealtime()
        return ioGate.withRatingTransaction("RATING") {
            readPhotoRatingHeaderInternal(file, SystemClock.elapsedRealtime() - requestedAt)
        }
    }

    /** One-shot diagnostic for AP/USB RAW rating support; deliberately probes one RAW only. */
    internal suspend fun probeRawRating(file: FileInfo) {
        RatingDiagnostics.note(
            "raw probe mode=${if (connectionType == CameraConnectionType.USB) "USB" else "WIFI"} " +
                "file=${file.fileName} handle=0x%08X".format(file.handle),
        )
        val objectValue = runCatching { readObjectRating(file) }
            .onFailure { RatingDiagnostics.note("object error=${it.javaClass.simpleName}") }
            .getOrNull()
        RatingDiagnostics.note("object property=0xDC8A result=${objectValue ?: "unsupported-or-unknown"}")
        val headerValue = runCatching { readPhotoRatingHeader(file) }
            .onFailure { RatingDiagnostics.note("header error=${it.javaClass.simpleName}") }
            .getOrNull()
        RatingDiagnostics.note("header result=${headerValue ?: "unknown"}")
        RatingDiagnostics.note("raw probe complete")
    }

    /**
     * Explicit, read-only experiment for STA protection metadata.
     *
     * ProtectionStatus is normally an ObjectInfo field, not a photo metadata field.  The direct
     * STA path cannot obtain ObjectInfo, so this probe only compares the actual bounded file
     * prefix before/after the user changes protection on the camera.  It deliberately does not
     * populate FileInfo.isProtected or the rating map: a byte difference is only a candidate
     * until it is confirmed across repeated protect/unprotect changes.
     */
    internal suspend fun probeProtectionHeaders(files: List<FileInfo>) {
        RatingDiagnostics.note(
            "protection header probe mode=STA files=${files.size.coerceAtMost(4)} " +
                "cap=${256 * 1024}B objectProtection=not-read",
        )
        if (!staDirectObjectReadValidated) {
            RatingDiagnostics.note("protection header probe unavailable=sta-direct-not-validated")
            return
        }
        val candidates = files.asSequence()
            .filter { it.extension in setOf(".jpg", ".jpeg", ".nef", ".nrw", ".mov", ".mp4") }
            .distinctBy { it.handle }
            .take(4)
            .toList()
        if (candidates.isEmpty()) {
            RatingDiagnostics.note("protection header probe no-supported-files")
            return
        }
        ioGate.withRatingTransaction("RATING") {
            withContext(Dispatchers.IO) {
                candidates.forEach { file ->
                    val requested = minOf(file.size.coerceAtLeast(1L), 256L * 1024L).toInt()
                    val startedAt = SystemClock.elapsedRealtime()
                    val bytes = runCatching {
                        if (!sessionOpen) null else readStaDirectPartialInternal(file.handle, 0L, requested)
                    }.getOrElse { error ->
                        RatingDiagnostics.note(
                            "protection file=${file.fileName} handle=0x%08X error=%s".format(
                                file.handle,
                                error.javaClass.simpleName,
                            ),
                        )
                        null
                    }
                    if (bytes == null || bytes.isEmpty()) {
                        RatingDiagnostics.note(
                            "protection file=${file.fileName} handle=0x%08X bytes=0 result=read-failed "
                                .format(file.handle) +
                                "elapsed=${SystemClock.elapsedRealtime() - startedAt}ms",
                        )
                        return@forEach
                    }
                    val rating = parsePhotoRating(bytes) ?: parseNikonVideoRating(bytes, file.size)
                    val digest = MessageDigest.getInstance("SHA-256")
                        .digest(bytes)
                        .joinToString("") { "%02x".format(it) }
                    val previous = protectionHeaderProbeBaselines[file.handle]
                    if (previous == null) {
                        protectionHeaderProbeBaselines[file.handle] = bytes.copyOf()
                        val linePrefix = "protection file=${file.fileName} handle=0x%08X bytes=${bytes.size} "
                            .format(file.handle)
                        RatingDiagnostics.note(
                            linePrefix + "rating=${rating ?: "unknown"} sha256=$digest baseline=saved " +
                                "elapsed=${SystemClock.elapsedRealtime() - startedAt}ms",
                        )
                    } else {
                        val changed = minOf(previous.size, bytes.size).let { length ->
                            buildList {
                                for (index in 0 until length) {
                                    if (previous[index] != bytes[index]) {
                                        add("@$index:%02X->%02X".format(previous[index], bytes[index]))
                                        if (size >= 12) break
                                    }
                                }
                            }
                        }
                        val changedCount = minOf(previous.size, bytes.size).let { length ->
                            var count = 0
                            for (index in 0 until length) {
                                if (previous[index] != bytes[index]) count++
                            }
                            count + if (previous.size != bytes.size) 1 else 0
                        }
                        val linePrefix = "protection file=${file.fileName} handle=0x%08X bytes=${bytes.size} "
                            .format(file.handle)
                        RatingDiagnostics.note(
                            linePrefix + "rating=${rating ?: "unknown"} sha256=$digest " +
                                if (changedCount == 0) {
                                    "diff=none"
                                } else {
                                    "diffCount=$changedCount candidates=${changed.joinToString(",")} " +
                                        "candidateOnly=true"
                                } +
                                " elapsed=${SystemClock.elapsedRealtime() - startedAt}ms",
                        )
                    }
                }
            }
        }
        RatingDiagnostics.note(
            "protection header probe complete; differences are candidates only, " +
                "repeat after changing the camera protection state",
        )
    }

    /**
     * One-shot STA probe for the standard MTP ProtectionStatus property (0xDC03).
     *
     * This is diagnostic only: it records the response and raw payload without changing
     * FileInfo.isProtected or the normal filter state. Some Nikon STA sessions deny ObjectInfo
     * but still expose individual object properties, so this path must be tested separately from
     * the file-header experiment above.
     */
    internal suspend fun probeProtectionProperties(files: List<FileInfo>) {
        val advertised = cachedDeviceInfo?.operations
            ?.contains(PtpConstants.GET_OBJECT_PROP_VALUE) == true
        RatingDiagnostics.note(
            "protection property probe mode=STA prop=0xDC03 " +
                "op=0x9803 advertised=$advertised files=${files.size.coerceAtMost(4)}",
        )
        if (!sessionOpen) {
            RatingDiagnostics.note("protection property probe unavailable=session-closed")
            return
        }
        val candidates = files.asSequence()
            .filter { it.extension in setOf(".jpg", ".jpeg", ".nef", ".nrw", ".mov", ".mp4") }
            .distinctBy { it.handle }
            .take(4)
            .toList()
        if (candidates.isEmpty()) {
            RatingDiagnostics.note("protection property probe no-supported-files")
            return
        }
        ioGate.withRatingTransaction("RATING") {
            withContext(Dispatchers.IO) {
                candidates.forEach { file ->
                    val (response, data) = runCatching {
                        sendCmd(
                            PtpConstants.GET_OBJECT_PROP_VALUE,
                            file.handle,
                            PtpConstants.OBJECT_PROP_PROTECTION_STATUS,
                        )
                        recvRespWithPayload()
                    }.getOrElse { error ->
                        RatingDiagnostics.note(
                            "protection property file=${file.fileName} " +
                                "handle=0x%08X error=%s".format(file.handle, error.javaClass.simpleName),
                        )
                        return@forEach
                    }
                    val payload = data ?: ByteArray(0)
                    val raw = payload.take(32).joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
                    val value = if (payload.size >= 2) {
                        ((payload[0].toInt() and 0xFF) or
                            ((payload[1].toInt() and 0xFF) shl 8)).toString()
                    } else {
                        "unknown"
                    }
                    RatingDiagnostics.note(
                        "protection property file=${file.fileName} " +
                            "handle=0x%08X resp=${hexResponse(response)} bytes=${data?.size ?: 0} "
                                .format(file.handle) +
                            "value=$value raw=${raw.ifEmpty { "none" }}",
                    )
                }
            }
        }
        RatingDiagnostics.note("protection property probe complete")
    }

    private suspend fun readPhotoRatingHeaderInternal(file: FileInfo, gateWaitMs: Long): Int? {
        val probeStartedAt = SystemClock.elapsedRealtime()
        // The tested Z30 JPEGs parse successfully with a 100 KiB prefix.
        // This is a measured prefix size, not a fixed rating-field offset.
        val ratingChunkBytes = 100 * 1024
        val ratingExtensionBytes = 8 * 1024
        val generation = photoRatingGeneration.value
        var readCommandMs = 0L
        var readChunks = 0
        suspend fun chunk(offset: Int, count: Int): ByteArray? {
            // The caller holds the gate across this bounded prefix probe.
            return withContext(Dispatchers.IO) {
                var commandStarted: Long
                if (!sessionOpen || generation != photoRatingGeneration.value) return@withContext null
                try {
                    commandStarted = SystemClock.elapsedRealtime()
                    if (!ratingNikonHeaderUnsupported) {
                        sendCmd(PtpConstants.NK_GET_PARTIAL_OBJECT_EX, file.handle, offset, 0, count, 0)
                        val (response, bytes) = recvRespWithPayload()
                        if (response == PtpConstants.RESPONSE_OK) {
                            readCommandMs += SystemClock.elapsedRealtime() - commandStarted
                            readChunks++
                            return@withContext bytes
                        }
                        if (response == 0x2019) throw RatingReadDeferred()
                        if (response != 0x2005) return@withContext null
                        ratingNikonHeaderUnsupported = true
                    }
                    if (ratingStandardHeaderUnsupported) return@withContext null
                    sendCmd(0x101B, file.handle, offset, count)
                    val (response, bytes) = recvRespWithPayload()
                    if (response == 0x2019) throw RatingReadDeferred()
                    if (response == 0x2005) ratingStandardHeaderUnsupported = true
                    bytes?.takeIf { response == PtpConstants.RESPONSE_OK }?.also {
                        readCommandMs += SystemClock.elapsedRealtime() - commandStarted
                        readChunks++
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e !is RatingReadDeferred) closeQuietly()
                    throw e
                }
            }
        }
        val first = chunk(0, ratingChunkBytes) ?: return null
        if (first.size > ratingChunkBytes) return null
        var parseMs = 0L
        suspend fun parse(bytes: ByteArray): Int? = withContext(Dispatchers.Default) {
            val startedAt = SystemClock.elapsedRealtime()
            try { parsePhotoRating(bytes) }
            finally { parseMs += SystemClock.elapsedRealtime() - startedAt }
        }
        var rating = parse(first)
        var parsedBytes = first
        while (rating == null && parsedBytes.size < 262144) {
            val count = minOf(ratingExtensionBytes, 262144 - parsedBytes.size)
            val tail = chunk(parsedBytes.size, count) ?: break
            if (tail.isEmpty() || tail.size > count) break
            parsedBytes += tail
            rating = parse(parsedBytes)
        }
        RatingDiagnostics.detail(
                "read file=${file.fileName} bytes=${parsedBytes.size} chunks=$readChunks " +
                "gate=${gateWaitMs}ms command=${readCommandMs}ms " +
                "parse=${parseMs}ms " +
                "other=${(SystemClock.elapsedRealtime() - probeStartedAt - readCommandMs - parseMs).coerceAtLeast(0)}ms " +
                "result=${rating ?: "unknown"}",
        )
        if (generation != photoRatingGeneration.value) return null
        rating?.let { rememberPhotoRating(file.handle, it, generation, "rating-header") }
        return rating
    }

    internal suspend fun readVideoRating(file: FileInfo): Int? = withContext(Dispatchers.Default) {
        val generation = photoRatingGeneration.value
        val startedAt = SystemClock.elapsedRealtime()
        // Use the verified structural locator. It reads only the required MP4 regions
        // (normally the moov/NCTG field), never the video payload.
        val rating = readNikonVideoRating(file.size) { offset, count ->
            ioGate.withRatingTransaction("RATING") {
                withContext(Dispatchers.IO) {
                    if (!sessionOpen) throw RatingReadDeferred()
                    if (generation != photoRatingGeneration.value) return@withContext null
                    try {
                        if (!ratingNikonHeaderUnsupported) {
                            sendCmd(PtpConstants.NK_GET_PARTIAL_OBJECT_EX, file.handle, offset.toInt(), (offset ushr 32).toInt(), count, 0)
                            val (response, bytes) = recvRespWithPayload()
                            if (response == PtpConstants.RESPONSE_OK) return@withContext bytes
                            if (response == 0x2019) throw RatingReadDeferred()
                            if (response != 0x2005) return@withContext null
                            ratingNikonHeaderUnsupported = true
                        }
                        if (ratingStandardHeaderUnsupported || offset > 0xffffffffL) return@withContext null
                        sendCmd(0x101B, file.handle, offset.toInt(), count)
                        val (response, bytes) = recvRespWithPayload()
                        if (response == 0x2019) throw RatingReadDeferred()
                        if (response == 0x2005) ratingStandardHeaderUnsupported = true
                        bytes?.takeIf { response == PtpConstants.RESPONSE_OK }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        if (e !is RatingReadDeferred) closeQuietly()
                        throw e
                    }
                }
            }
        }
        if (generation != photoRatingGeneration.value) return@withContext null
        RatingDiagnostics.detail(
            "read video=${file.fileName} elapsed=${SystemClock.elapsedRealtime() - startedAt}ms " +
                "result=${rating ?: "unknown"}",
        )
        rating?.let { rememberPhotoRating(file.handle, it, generation, "rating-video") }
        rating
    }

    // Recent photo prefixes: bounded independently of the small rating cache.
    private val staDirectRecentHeaders = LinkedHashMap<Int, ByteArray>(4, 0.75f, true)
    private var staDirectFileNumberAnchor: NikonFileNumberAnchor? = null
    // A dual-card body may maintain independent object-handle sequences per slot. A single anchor
    // inferred from card 1 must never be used to fabricate card 2's filename.
    private val staDirectFileNumberAnchorsByStorage = HashMap<Int, NikonFileNumberAnchor>()
    private val staDirectEmbeddedFileNameAvailable = HashMap<String, Boolean>()
    private var staDirectFileNameListAttempted = false
    private var staDirectFileNameValueSupported: Boolean? = null
    private var staDirectObjectsMetadataAttempted = false
    // All protocol callers enter through ioGate's transaction queue. Keeping the mutex private
    // prevents a new feature from bypassing request priority and cancellation handling.
    private val ioGate = CameraIoGate()
    /** Shared transaction entry for protocol extensions; keeps business code off the raw mutex. */
    internal suspend fun <T> withCameraTransaction(
        kind: CameraRequestKind,
        owner: String = kind.name,
        block: suspend () -> T,
    ): T = ioGate.withCameraTransaction(kind, owner, block)

    internal suspend fun <T> withCameraTransaction(
        kind: CameraRequestKind,
        owner: String,
        allowDuringShutdown: Boolean,
        block: suspend () -> T,
    ): T = ioGate.withCameraTransaction(kind, owner, allowDuringShutdown, block)

    internal suspend fun beginRatingPhase() = ioGate.beginRatingPhase()
    internal suspend fun endRatingPhase() = ioGate.endRatingPhase()

    /** Lightweight diagnostic snapshot; does not enqueue or touch the camera socket. */
    internal suspend fun cameraSchedulerSnapshot(): CameraSchedulerSnapshot = ioGate.snapshot()
    // 一次自动对焦由多条独立 PTP 事务组成。对焦流程和普通遥控命令仍须严格串行；
    // Live View 取帧也以短的 INTERACTIVE 事务进入同一调度器，不会绕过命令通道。
    internal val focusMutex = Mutex()
    // 会话是否已 OpenSession 成功；用于决定 close() 是否需要发送 CloseSession，
    // 避免在握手中途失败时空等 CloseSession 响应（最长可达 soTimeout）。
    @Volatile private var sessionOpen = false
    // Nikon GetPartialObjectEx (0x9431) 支持探测：null=未探测, true=支持, false=不支持。
    // 仅首块明确返回 Operation_Not_Supported 时置 false 并回退全量；瞬时错误不熔断。
    // 标准 PTP 0x101B 在 Nikon 机身上不被识别，须用此专有操作码。
    @Volatile private var partialObjectSupported: Boolean? = null
    // FHD 预览(0x920F)支持探测：null=未知, true=支持, false=明确不支持。
    // 只有标准 Operation_Not_Supported 才能整会话熔断；DeviceBusy 等暂态响应不得污染
    // 能力状态。一次成功后保持 true，避免后续单个 handle 的异常推翻已验证能力。
    // 每次 connect 新建 NikonCamera 实例，故换相机自动重新探测。仅在相机事务内访问。
    @Volatile private var fhdSupported: Boolean? = null
    // Paired STA uses an independent, read-only preview capability probe. Keeping these separate
    // ensures the established AP FHD latch and request behavior remain byte-for-byte unchanged.
    private var staFhdPictureSupported: Boolean? = null
    private var staLargeThumbSupported: Boolean? = null
    // STA 握手会用 GetStorageIDs 验证已经进入浏览能力集；把结果交给首次文件扫描消费，
    // 避免紧接着重复同一条命令触发部分固件的状态异常。
    private var prefetchedStorageIds: List<Int>? = null
    private data class PrefetchedStaObjectHandles(
        val queryStorageId: Int,
        val handles: List<Int>,
    )
    // Album validation already enumerates every handle. Single-storage sessions can hand that
    // exact result to the first catalog scan instead of immediately repeating GetObjectHandles.
    private var prefetchedStaObjectHandles: PrefetchedStaObjectHandles? = null
    // 遥控监看的取帧操作码：首次取帧从 DeviceInfo 解析并缓存。
    // 新机优先 0x9428（带 Display Information Data），不支持时回退 0x9203。
    // 每次连接都会新建 NikonCamera，因此不会把上一台机身的判断带进新会话。
    @Volatile internal var liveViewImageOperation: Int? = null
    // StartLiveView 后最后一次 DeviceReady 轮询完成的时刻。USB 监看用它补足机身
    // 传感器/编码器的启动预热窗口；即使页面先读取参数再接管已开启的 LV，也只等待
    // 尚未覆盖的那部分时间，不会重复写死一整段延迟。
    @Volatile internal var liveViewReadyAtElapsedMs = 0L
    // Nikon 主体追踪操作码（StartTracking/EndTracking）的会话级能力与生命周期。
    // null=尚未实际尝试，false=明确返回 Operation_Not_Supported；瞬时错误不熔断。
    // 两个字段只在 focusMutex 内读写；实际 Start/End 命令再按 focusMutex -> 相机事务串行。
    internal var subjectTrackingSupported: Boolean? = null
    internal var subjectTrackingActive = false
    // 增强取帧偶发空/坏帧不能等同于“不支持”；连续两次才降级，成功即清零。
    // 仅在相机事务内访问。
    internal var liveViewEnhancedFailureCount = 0
    // 远程录像兼容模式的成对记账放在连接对象上，而不是 Compose 页面里：
    // 横竖屏重建或离开后重进监看页时仍能正确停止录像并恢复相机状态；
    // 断线会创建新的 NikonCamera，自然不会把旧连接的记账带过去。
    internal val remoteMovieApplicationState = RemoteMovieApplicationState()
    internal var remoteMovieApplicationPropSet: Boolean
        get() = remoteMovieApplicationState.propertySet
        set(value) { remoteMovieApplicationState.propertySet = value }
    internal var remoteMovieApplicationOpSet: Boolean
        get() = remoteMovieApplicationState.operationSet
        set(value) { remoteMovieApplicationState.operationSet = value }
    // USB 录像期间持有的尼康完整远控模式（0x90C2）。开录前设 1，停录回待机时
    // 成对清 0；放在连接对象上可跨横竖屏重建记账，断线换实例则自然清空。
    @Volatile internal var remoteControlModeSet = false
    // 调试窗手动持有的 PC 控制模式；普通 USB 录像恢复不能提前释放它。
    // 仅当前连接有效，退监看时与 remoteControlModeSet 一起清理。
    @Volatile internal var remoteDiagnosticControlModeSet = false
    /** Identity reported by PTP DeviceInfo for the current camera session. */
    @Volatile var deviceManufacturer: String? = null
        private set
    @Volatile var deviceModel: String? = null
        private set
    @Volatile internal var cachedDeviceInfo: LabDeviceInfo? = null
        private set
    /** Discovered with read-only commands; never persisted across camera connections. */
    @Volatile internal var pictureControlProtocol: NikonPictureControlProtocol? = null
    @Volatile private var responderGuid: String? = null
    @Volatile private var usbDeviceSerial: String? = null
    /** Stable PTP/IP body identity returned by InitCommandAck; available before DeviceInfo. */
    internal val staResponderGuid: String?
        get() = responderGuid
    /** True only after this installation has confirmed the body is usable after pairing. */
    internal val staPairingConfirmed: Boolean
        get() = pairingVerifiedForSession ||
            (!pairingRequiredForSession && hasTrustedStaPairing())
    // A pairing result response only acknowledges the command. This session flag is set after
    // the reconnect has passed the normal browsing capability checks; it is intentionally reset
    // for every new NikonCamera instance.
    @Volatile private var pairingVerifiedForSession = false
    @Volatile private var pairingRequiredForSession = false
    // Scoped to connectSta, including its failure cleanup. Normal AP/USB/transfers are unchanged.
    private var staHandshakeInProgress = false
    /**
     * 跨连接稳定的机身身份，用于隔离缩略图磁盘缓存。有效的 PTP DeviceInfo 序列号
     * 可统一同一机身的 Wi-Fi/USB 缓存；缺失或为占位值时再用当前链路的物理标识兜底。
     */
    val thumbnailCacheIdentity: String
        get() {
            val manufacturer = deviceManufacturer.orEmpty().trim()
            val model = deviceModel.orEmpty().trim()
            val transportId = if (usbPtp != null) usbDeviceSerial else responderGuid
            val physicalId = normalizedCameraIdentifier(cachedDeviceInfo?.serial)
                ?: normalizedCameraIdentifier(transportId)
                // 极少数机身不报告任何序列身份；仍维持按型号隔离，不退回全局混存。
                ?: "unknown-device"
            return "$manufacturer\u0000$model\u0000$physicalId"
        }
    internal val metadataSessionIdentity = java.util.UUID.randomUUID().toString()

    /** Unlike thumbnails, metadata must never treat two unidentified bodies as the same source. */
    internal val photoMetadataIdentity: String
        get() = scopedPhotoMetadataIdentity(thumbnailCacheIdentity, metadataSessionIdentity)

    val connectionType: CameraConnectionType
        get() = if (usbPtp != null) CameraConnectionType.USB else CameraConnectionType.WIFI

    internal fun cacheDeviceInfo(data: ByteArray): LabDeviceInfo =
        parseDeviceInfo(data).also { info ->
            pictureControlProtocol = null
            cachedDeviceInfo = info
            deviceManufacturer = info.manufacturer.trim().takeIf(String::isNotEmpty)
            deviceModel = info.model.trim().takeIf(String::isNotEmpty)
            log {
                "PREVIEW_DELETE capability available=${supportsPreviewPhotoDeletion()} " +
                    "advertised=${PtpConstants.DELETE_OBJECT in info.operations} transport=$connectionType sta=$staSession"
            }
        }

    companion object {
        const val TAG = "ZTransfer"
        // 命令/事件通道的常规读超时。
        const val SO_TIMEOUT_MS = 60_000
        private const val STA_HANDSHAKE_TIMEOUT_MS = 5_000
        private const val STA_HANDLE_LIST_TIMEOUT_MS = 30_000
        private const val USB_CONNECT_TIMEOUT_MS = 5_000
        // 仅给 Android USB Host 释放接口留一个调度窗口。真机验证表明更长的固定等待
        // 不会改善首次取帧，反而让页面看起来冻结。
        internal const val USB_REMOTE_REOPEN_SETTLE_MS = 100L
        // TCP 连接超时：本地热点正常握手 <300ms；缩短它让"相机侧 PTP 服务还没就绪"的
        // 失败尝试更快结束、更快进入下一轮重试。
        const val CONNECT_TIMEOUT_MS = 3_000
        private const val NIKON_COMPATIBILITY_INIT = 0x941C
        private const val NIKON_CHANGE_APPLICATION_MODE = 0x9435
        private const val STA_SAMPLE_BYTES = 64 * 1024
        internal const val STA_DIRECT_CATALOG_HEADER_BYTES = 128 * 1024
        internal const val STA_DIRECT_JPEG_THUMBNAIL_PREFIX_BYTES = 68 * 1024
        private const val STA_DIRECT_VIDEO_TAIL_BYTES = 256 * 1024
        private const val STA_DIRECT_VIDEO_THUMBNAIL_PREFIX_BYTES = 8 * 1024 * 1024
        private const val STA_DIRECT_RECENT_PREFIX_BYTES = 512 * 1024
        private const val STA_DIRECT_RECENT_PREFIX_COUNT = 4
        private const val STA_DIRECT_THUMBNAIL_CACHE_BYTES = 4 * 1024 * 1024
        private const val STA_DIRECT_RAW_FHD_MIN_BYTES = 512 * 1024
        private const val STA_DIRECT_RAW_FHD_MIN_LONG_EDGE = 1_600
        private val STA_DIRECT_RAW_PROBE_PREFIX_BYTES = intArrayOf(
            240 * 1024,
            256 * 1024,
            512 * 1024,
            1024 * 1024,
            2 * 1024 * 1024,
            4 * 1024 * 1024,
            8 * 1024 * 1024,
            16 * 1024 * 1024,
        )
        // 取消下载的排空安全阀：已向相机发送 Cancel 包后，在途数据只剩 ≈TCP 窗口的数 MB，
        // 排空应秒级完成；若累计排空超过该预算仍没等到响应包，说明机型不支持 Cancel、
        // 还在发整个文件——此时才断开由心跳/看护自动重连（断开会让相机侧会话挂起甚至
        // 关 Wi-Fi，重连可达数十秒，"停止后重试卡很久"，所以只作为兜底而非首选）。
        const val CANCEL_DRAIN_BUDGET = 32L * 1024 * 1024
        // 排空期间的读超时：部分机型收到 Cancel 停发数据后并不回 CMD_RESPONSE，按常规
        // 60s 超时会占用相机事务通道白等一分钟——重试的首个下载全程被挡住，表现为
        // "停止后重试卡半天没速度"。静默 3s 即认定连接不可用，断开走自动重连。
        const val CANCEL_DRAIN_TIMEOUT_MS = 3_000
        // Wi-Fi 浏览模式的已知大小文件优先走 GetPartialObjectEx，以便在块间让路；USB 以及
        // 用户停留传输页时的无线传输，普通新文件走 GetObject，续传/大文件走 64MB 分块。
        // 每块仍是独立 PTP 事务，块间释放相机通道供当前 FHD / EXIF 使用。
        // 也是断点续传的检查点粒度；旧版本留下的 64MB 对齐半成品仍天然兼容。
        // internal: TransferViewModel 引用此值做续传偏移对齐。
        const val CHUNK_SIZE = 4L * 1024 * 1024
        const val HIGH_THROUGHPUT_FULL_OBJECT_THRESHOLD = 128L * 1024 * 1024
        /** USB and the visible transfer screen avoid repeated camera-side PartialObject setup. */
        const val HIGH_THROUGHPUT_CHUNK_SIZE = 64L * 1024 * 1024
        const val LARGE_FILE_THRESHOLD = 512L * 1024 * 1024
        const val LARGE_FILE_CHUNK_SIZE = 32L * 1024 * 1024
        private const val FHD_DEVICE_BUSY_RETRIES = 2
        private const val FHD_DEVICE_BUSY_RETRY_DELAY_MS = 160L
    }

    /** 仅 debug 构建输出协议日志，避免 release 包泄露 handle/size 并拖慢热路径。 */
    private inline fun log(message: () -> String) {
        if (BuildConfig.DEBUG) android.util.Log.d(TAG, message())
    }

    private fun nextTid(): Int {
        tid++
        return tid
    }

    suspend fun connect(
        ip: String = PtpConstants.CAMERA_IP,
        network: Network? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            staSession = false
            if (FileOrderProbe.enabled) FileOrderProbe.beginConnection("PTP/IP")
            // 经 Wi-Fi Network 的 socketFactory 建 socket：相机热点没有互联网，系统验证失败后
            // 常把【默认网络】切回蜂窝数据——普通 Socket() 走默认路由，连 192.168.1.1 的包进蜂窝
            // 黑洞，每次尝试烧满连接超时，直到系统把默认网切回 Wi-Fi 才能成功（用户感知
            // "连上 Wi-Fi 后还要干等一阵"）。绑定到 Wi-Fi 网络后首次尝试即可达。
            fun newSocket(): Socket = network?.socketFactory?.createSocket() ?: Socket()
            cmdSocket = newSocket().apply {
                tcpNoDelay = true
                soTimeout = SO_TIMEOUT_MS
                // 显式加大接收缓冲，撑起 TCP 接收窗口（4MB 远大于本地 Wi-Fi 所需，不会成为瓶颈；
                // 在延迟稍高时也能避免小窗口拖慢吞吐）。必须在 connect 前设置才对窗口缩放生效。
                receiveBufferSize = 4 * 1024 * 1024
                connect(InetSocketAddress(ip, PtpConstants.PTP_PORT), CONNECT_TIMEOUT_MS)
            }
            // 用 BufferedInputStream 批量化 socket 读：每包 8 字节头 + 小数据段本会产生大量 read 系统调用，
            // 缓冲后合并为大块读，减少系统调用开销（大数据段仍会直读进目标缓冲，无额外拷贝）。
            cmdInput = java.io.BufferedInputStream(cmdSocket!!.getInputStream(), 64 * 1024)
            cmdOutput = cmdSocket!!.getOutputStream()

            cmdOutput!!.write(makeInitReq())
            cmdOutput!!.flush()

            val ack = cmdReader.readPacket(cmdInput!!)
            if (ack.type != PtpConstants.INIT_CMD_ACK) {
                // INIT_FAIL = 相机主动拒绝（如未配对/连接数已满），与协议错乱区分开提示。
                return@withContext Result.failure(
                    if (ack.type == PtpConstants.INIT_FAIL) CameraRefusedException(
                        context.getString(R.string.error_camera_refused)
                    )
                    else Exception(context.getString(R.string.error_handshake_bad_ack))
                )
            }

            val payload = ack.payload ?: return@withContext Result.failure(Exception(context.getString(R.string.error_handshake_empty)))
            val sessionId = payload.getIntLE(0)
            if (payload.size >= 20) {
                responderGuid = payload.copyOfRange(4, 20)
                    .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
            }

            evtSocket = newSocket().apply {
                soTimeout = SO_TIMEOUT_MS
                connect(InetSocketAddress(ip, PtpConstants.PTP_PORT), CONNECT_TIMEOUT_MS)
            }
            evtInput = evtSocket!!.getInputStream()

            val evtInit = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(12)
                putInt(PtpConstants.INIT_EVT_REQ)
                putInt(sessionId)
            }.array()
            evtSocket!!.getOutputStream().write(evtInit)
            evtSocket!!.getOutputStream().flush()

            val evtAck = evtReader.readPacket(evtInput!!)
            if (evtAck.type != PtpConstants.INIT_EVT_ACK) {
                return@withContext Result.failure(Exception(context.getString(R.string.error_event_handshake)))
            }

            sendCmd(PtpConstants.OPEN_SESSION, sessionId)
            val resp = recvResp()
            // 0x201E Session Already Open：App 异常退出后相机侧旧会话可能未清，
            // 视为会话已就绪继续使用，否则会陷入"反复重连直到相机自己超时"的循环。
            if (resp != PtpConstants.RESPONSE_OK && resp != PtpConstants.SESSION_ALREADY_OPEN) {
                return@withContext Result.failure(Exception(context.getString(R.string.error_open_session, PtpConstants.translateResponse(context, resp))))
            }
            sessionOpen = true
            resetRatingCapabilityState()

            // Read the identity once while establishing the session so every camera-backed UI can
            // use the real body model without inserting a later command into thumbnail/transfer IO.
            try {
                sendCmd(PtpConstants.GET_DEVICE_INFO)
                val (deviceInfoResp, deviceInfoData) = recvRespWithPayload()
                if (deviceInfoResp == PtpConstants.RESPONSE_OK && deviceInfoData != null) {
                    val info = cacheDeviceInfo(deviceInfoData)
                    if (FileOrderProbe.enabled) {
                        FileOrderProbe.recordCapabilities(
                            manufacturer = info.manufacturer,
                            model = info.model,
                            deviceVersion = info.deviceVersion,
                            operations = info.operations,
                        )
                    }
                } else if (FileOrderProbe.enabled) {
                    FileOrderProbe.recordCapabilityFailure(
                        "response=0x${deviceInfoResp.toString(16)} data=${deviceInfoData?.size ?: 0}B"
                    )
                }
            } catch (e: Exception) {
                if (FileOrderProbe.enabled) {
                    FileOrderProbe.recordCapabilityFailure(
                        "${e.javaClass.simpleName}: ${e.message.orEmpty()}"
                    )
                }
            }

            startEvtThread()

            Result.success(Unit)
        } catch (e: Exception) {
            close()
            Result.failure(e)
        }
    }

    /**
     * Explicit STA-only connection entry. This is intentionally separate from [connect] so the
     * established camera-hotspot handshake remains byte-for-byte and control-flow unchanged.
     */
    internal suspend fun connectSta(
        ip: String,
        localAddress: InetAddress? = null,
        identity: StaInitiatorIdentity = StaInitiatorIdentity.PAIRED_COMPUTER,
        expectedResponderGuid: String? = null,
        allowPairing: Boolean = true,
        exploreAlbumAccess: Boolean = false,
        forceProfilePairing: Boolean = false,
        pairingConfirmation: StaPairingConfirmation? = null,
        allowInlinePairingRecovery: Boolean = false,
        onConnectingStarted: (() -> Unit)? = null,
        onPairingStarted: (() -> Unit)? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        staHandshakeInProgress = true
        try {
            staSession = true
            staAlbumAccessValidated = false
            pairingVerifiedForSession = false
            pairingRequiredForSession = false
            responderGuid = null
            staStorageProbeReached = false
            staEmptyObjectListObserved = false
            staObjectHandlesObserved = false
            staDirectObjectReadValidated = false
            staFhdPictureSupported = null
            staLargeThumbSupported = null
            staDirectMetadataDiagnostics.clear()
            staDirectThumbnails.clear()
            staDirectThumbnailBytes = 0
            staDirectNoThumbnail.clear()
            staDirectFiles.clear()
            staDirectJpegMpfPreviews.clear()
            staDirectJpegThumbnailChecked.clear()
            staDirectRawPreviews.clear()
            staDirectRawThumbnailHint = null
            staDirectRawIndexedPreviews.clear()
            staDirectOriginalFileNames.clear()
            staDirectCaptureDates.clear()
            staDirectRecentHeaders.clear()
            staDirectFileNumberAnchor = null
            staDirectFileNumberAnchorsByStorage.clear()
            staDirectEmbeddedFileNameAvailable.clear()
            staDirectFileNameListAttempted = false
            staDirectFileNameValueSupported = null
            staDirectObjectsMetadataAttempted = false
            prefetchedStaObjectHandles = null
            staDiagnosticLines.clear()
            staDiagnosticLines += "identity=${identity.name}"
            if (FileOrderProbe.enabled) FileOrderProbe.beginConnection("PTP/IP STA")
            fun newSocket(): Socket = Socket().apply {
                // Discovery has already proved this interface can reach the candidate. Preserve
                // that route for the real handshake instead of letting Android choose another
                // private/VPN/cellular interface between the port probe and InitCommand.
                if (localAddress != null) bind(InetSocketAddress(localAddress, 0))
            }

            cmdSocket = newSocket().apply {
                tcpNoDelay = true
                soTimeout = STA_HANDSHAKE_TIMEOUT_MS
                receiveBufferSize = 4 * 1024 * 1024
            }
            // Publish the socket before blocking connect, so cancelling the candidate can
            // interrupt it as well. A cancellation before publication is caught here.
            coroutineContext.ensureActive()
            cmdSocket!!.connect(InetSocketAddress(ip, PtpConstants.PTP_PORT), CONNECT_TIMEOUT_MS)
            staDiagnosticLines += "CommandSocket=connected"
            cmdInput = java.io.BufferedInputStream(cmdSocket!!.getInputStream(), 64 * 1024)
            cmdOutput = cmdSocket!!.getOutputStream()
            cmdOutput!!.write(makeStaInitReq(identity))
            cmdOutput!!.flush()

            val commandAck = withStaHandshakeReadDeadline(cmdInput!!, cmdSocket!!) {
                cmdReader.readPacket(it)
            }
            staDiagnosticLines += "InitCommandAck=type${commandAck.type}"
            if (commandAck.type != PtpConstants.INIT_CMD_ACK) {
                return@withContext Result.failure(
                    if (commandAck.type == PtpConstants.INIT_FAIL) CameraRefusedException(
                        context.getString(R.string.error_camera_refused)
                    ) else Exception(context.getString(R.string.error_handshake_bad_ack))
                )
            }
            val payload = commandAck.payload
            if (payload == null || payload.size < 20) {
                throw java.io.IOException(context.getString(R.string.error_handshake_empty))
            }
            val connectionNumber = payload.getIntLE(0)
            responderGuid = payload.copyOfRange(4, 20)
                .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
            if (!isExpectedStaResponder(expectedResponderGuid, responderGuid) ||
                !isExpectedStaResponder(pairingConfirmation?.responderGuid, responderGuid)
            ) {
                staDiagnosticLines +=
                    "responder=UNEXPECTED expected=$expectedResponderGuid " +
                        "paired=${pairingConfirmation?.responderGuid} actual=$responderGuid"
                throw UnexpectedStaResponderException(responderGuid)
            }
            if (pairingConfirmation != null && identity != StaInitiatorIdentity.PAIRED_COMPUTER) {
                throw PairingNotConfirmedException()
            }
            val effectiveVerifyPairingCompletion = pairingConfirmation != null ||
                shouldVerifyStaPairingMarker(
                    hasAnyMarker = hasCompletedStaPairing(),
                    hasTrustedMarker = hasTrustedStaPairing(),
                )
            staDiagnosticLines +=
                "pairing confirmation=${pairingConfirmation != null} verify=$effectiveVerifyPairingCompletion"
            evtSocket = newSocket().apply {
                soTimeout = STA_HANDSHAKE_TIMEOUT_MS
            }
            coroutineContext.ensureActive()
            evtSocket!!.connect(InetSocketAddress(ip, PtpConstants.PTP_PORT), CONNECT_TIMEOUT_MS)
            staDiagnosticLines += "EventSocket=connected"
            evtInput = evtSocket!!.getInputStream()
            val eventInit = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(12)
                putInt(PtpConstants.INIT_EVT_REQ)
                putInt(connectionNumber)
            }.array()
            evtSocket!!.getOutputStream().write(eventInit)
            evtSocket!!.getOutputStream().flush()
            val eventAck = withStaHandshakeReadDeadline(evtInput!!, evtSocket!!) {
                evtReader.readPacket(it)
            }
            staDiagnosticLines += "InitEventAck=type${eventAck.type}"
            if (eventAck.type != PtpConstants.INIT_EVT_ACK) {
                return@withContext Result.failure(
                    Exception(context.getString(R.string.error_event_handshake))
                )
            }

            // Nikon PC/STA traces always open PTP session 1 from transaction 0; the Init ACK value
            // above is only the Event socket's connection number.
            tid = -1
            sendCmd(PtpConstants.OPEN_SESSION, 1)
            val openResponse = recvResp()
            staDiagnosticLines += "OpenSession=${hexResponse(openResponse)}"
            if (openResponse != PtpConstants.RESPONSE_OK &&
                openResponse != PtpConstants.SESSION_ALREADY_OPEN
            ) {
                return@withContext Result.failure(
                    StaResponseException(
                        openResponse,
                        context.getString(
                            R.string.error_open_session,
                            PtpConstants.translateResponse(context, openResponse),
                        )
                    )
                )
            }
            sessionOpen = true
            resetRatingCapabilityState()
            // Release inlines this to false; experimental sessions exist only in src/debug.
            if (runStaProbeSession()) return@withContext Result.success(Unit)
            initializeStaBrowsingSession(
                allowPairing = allowPairing,
                exploreAlbumAccess = exploreAlbumAccess,
                forceProfilePairing = forceProfilePairing,
                verifyPairingCompletion = effectiveVerifyPairingCompletion,
                cleanupConfirmation = pairingConfirmation?.takeIf { it.remotePermissionVerified },
                onConnectingStarted = onConnectingStarted,
                onPairingStarted = onPairingStarted,
                allowInlinePairingRecovery = allowInlinePairingRecovery && allowPairing &&
                    identity == StaInitiatorIdentity.PAIRED_COMPUTER &&
                    pairingConfirmation != null && !pairingConfirmation.remotePermissionVerified,
            )
            // Only a freshly completed pairing must prove remote permission with a real frame.
            // Existing trusted profiles and legacy-marker migration keep their established flow.
            if (pairingConfirmation != null && !pairingConfirmation.remotePermissionVerified) {
                verifyStaPairingLiveView { staDiagnosticLines += it }
            } else if (pairingConfirmation?.remotePermissionVerified == true) {
                staDiagnosticLines += "pairing live-view=VERIFIED_IN_PREVIOUS_SESSION same-camera cleanup recovery"
            }
            confirmPairingIfNeeded(effectiveVerifyPairingCompletion)
            cmdSocket?.soTimeout = SO_TIMEOUT_MS
            evtSocket?.soTimeout = SO_TIMEOUT_MS
            startEvtThread()
            Result.success(Unit)
        } catch (error: CancellationException) {
            staAlbumAccessValidated = false
            closeQuietly()
            throw error
        } catch (error: Exception) {
            staAlbumAccessValidated = false
            staDiagnosticLines +=
                "error=${error.javaClass.simpleName}:${error.message.orEmpty()}"
            if (error is PairingCompletedException) {
                // ACK is not pairing proof. Release this temporary transport immediately;
                // the same camera must still pass album and actual-frame verification.
                onConnectingStarted?.invoke()
                staDiagnosticLines += "pairing exchange complete; reconnect pending"
            }
            if (isStaProbeSessionActive() || error is PairingCompletedException) {
                abortStaConnectionAttempt()
            } else close()
            Result.failure(error)
        } finally {
            staHandshakeInProgress = false
            staDiagnosticLines += "connection=END"
        }
    }

    /** Opens a raw PTP session over an Android USB Host connection. */
    suspend fun connectUsb(
        manager: UsbManager,
        device: UsbDevice
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            staSession = false
            usbDeviceSerial = runCatching { device.serialNumber }
                .getOrNull()
                ?.trim()
                ?.takeIf(String::isNotEmpty)
            if (FileOrderProbe.enabled) FileOrderProbe.beginConnection("USB")
            log { "USB_CONNECT open device=${device.deviceName}" }
            tid = -1
            val transport = UsbPtpConnection.open(manager, device).getOrThrow()
            usbPtp = transport
            transport.readTimeoutMs = USB_CONNECT_TIMEOUT_MS

            // Android 原生 MTP host 会先以 transaction 0 打开会话，
            // 再从 transaction 1 开始读取 DeviceInfo 并执行后续操作。
            log { "USB_CONNECT open-session" }
            sendCmd(PtpConstants.OPEN_SESSION, 1)
            val resp = recvResp()
            log { "USB_CONNECT open-session response=0x${resp.toString(16)}" }
            if (resp != PtpConstants.RESPONSE_OK && resp != PtpConstants.SESSION_ALREADY_OPEN) {
                throw Exception(
                    context.getString(
                        R.string.error_open_session,
                        PtpConstants.translateResponse(context, resp)
                    )
                )
            }
            sessionOpen = true
            resetRatingCapabilityState()

            log { "USB_CONNECT device-info" }
            sendCmd(PtpConstants.GET_DEVICE_INFO)
            val (deviceInfoResp, deviceInfoData) = recvRespWithPayload()
            log { "USB_CONNECT device-info response=0x${deviceInfoResp.toString(16)}" }
            if (deviceInfoResp != PtpConstants.RESPONSE_OK) {
                throw Exception(
                    context.getString(
                        R.string.error_read_device_info,
                        PtpConstants.translateResponse(context, deviceInfoResp)
                    )
                )
            }
            if (deviceInfoData != null) {
                runCatching { cacheDeviceInfo(deviceInfoData) }
                    .onSuccess { info ->
                        if (FileOrderProbe.enabled) {
                            FileOrderProbe.recordCapabilities(
                                manufacturer = info.manufacturer,
                                model = info.model,
                                deviceVersion = info.deviceVersion,
                                operations = info.operations,
                            )
                        }
                    }
                    .onFailure { error ->
                        if (FileOrderProbe.enabled) {
                            FileOrderProbe.recordCapabilityFailure(
                                "${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                            )
                        }
                    }
            } else if (FileOrderProbe.enabled) {
                FileOrderProbe.recordCapabilityFailure("response OK but payload is empty")
            }

            transport.readTimeoutMs = SO_TIMEOUT_MS
            connectedUsbManager = manager
            connectedUsbDevice = device
            log { "USB_CONNECT ready" }
            Result.success(Unit)
        } catch (e: Exception) {
            log { "USB_CONNECT failed: ${e.javaClass.simpleName}: ${e.message}" }
            close()
            Result.failure(e)
        }
    }

    /**
     * Replaces the media-browsing PTP session with a fresh USB remote-control session.
     *
     * Nikon's USB tethering path requires a newly opened session and drains GetEventEx once
     * before entering control mode. DeviceInfo remains cached from the physical connection so
     * switching from browsing to remote control does not query it a second time.
     */
    internal suspend fun refreshUsbRemoteSession(): String =
        withCameraTransaction(CameraRequestKind.INTERACTIVE, "USB_REMOTE_SESSION") {
            withContext(Dispatchers.IO) {
                val manager = connectedUsbManager
                    ?: throw IllegalStateException("USB manager unavailable")
                val device = connectedUsbDevice
                    ?: throw IllegalStateException("USB device unavailable")

                if (sessionOpen) {
                    runCatching {
                        sendCmd(PtpConstants.CLOSE_SESSION)
                        recvResp()
                    }
                    sessionOpen = false
                }
                runCatching { usbPtp?.close() }
                usbPtp = null
                val settleStartedAt = SystemClock.elapsedRealtime()
                val reopenSettleMs = USB_REMOTE_REOPEN_SETTLE_MS
                log { "USB_REMOTE settling before fresh session ${reopenSettleMs}ms" }
                kotlinx.coroutines.delay(reopenSettleMs)

                var openResponse = -1
                repeat(2) { attempt ->
                    val transport = UsbPtpConnection.open(manager, device).getOrThrow()
                    usbPtp = transport
                    transport.readTimeoutMs = USB_CONNECT_TIMEOUT_MS
                    // The verified Nikon remote trace starts its fresh session at transaction 1.
                    tid = 0

                    sendCmd(PtpConstants.OPEN_SESSION, 1)
                    openResponse = recvResp()
                    if (openResponse == PtpConstants.SESSION_ALREADY_OPEN) {
                        runCatching {
                            sendCmd(PtpConstants.CLOSE_SESSION)
                            recvResp()
                        }
                        runCatching { transport.close() }
                        usbPtp = null
                        if (attempt == 0) {
                            kotlinx.coroutines.delay(USB_REMOTE_REOPEN_SETTLE_MS)
                        }
                    } else {
                        if (openResponse != PtpConstants.RESPONSE_OK) {
                            throw IllegalStateException(
                                "OpenSession response=0x%04X".format(openResponse)
                            )
                        }
                        sessionOpen = true
                        resetRatingCapabilityState()

                        sendCmd(0x941C) // Nikon GetEventEx: drain stale events after OpenSession.
                        val drainResponse = recvRespWithPayload().first

                        liveViewImageOperation =
                            if (cachedDeviceInfo?.operations?.contains(0x9428) == true) {
                                0x9428
                            } else {
                                0x9203
                            }
                        val eventReaderStarted = transport.startEventReader()

                        transport.readTimeoutMs = SO_TIMEOUT_MS
                        remoteControlModeSet = false
                        remoteDiagnosticControlModeSet = false
                        remoteMovieApplicationPropSet = false
                        remoteMovieApplicationOpSet = false
                        return@withContext buildString {
                            append("session=0x%04X".format(openResponse))
                            append(" drain=0x%04X".format(drainResponse))
                            append(" info=cached")
                            append(" irq=").append(if (eventReaderStarted) "Y" else "N")
                            append(" settle=").append(reopenSettleMs).append("/")
                                .append(SystemClock.elapsedRealtime() - settleStartedAt)
                                .append("ms")
                        }
                    }
                }

                throw IllegalStateException(
                    "Fresh OpenSession response=0x%04X".format(openResponse)
                )
            }
        }

    private fun startEvtThread() {
        val socket = evtSocket ?: return
        val input = evtInput ?: return
        evtThread = Thread {
            try {
                // 事件通道长时间无事件是常态：握手后取消读超时，阻塞等待即可。
                //（之前沿用 60s 超时会让本线程在空闲后静默退出，之后事件通道无人读、
                // PING 无人应答，长时间挂机可能被相机判定失联。）
                socket.soTimeout = 0
                val output = socket.getOutputStream()
                while (true) {
                    val packet = evtReader.readPacket(input)
                    when (packet.type) {
                        // 部分机型在事件通道发 PING 保活，必须在本通道应答。
                        PtpConstants.PING -> sendPong(output)
                        // 不在事件线程执行任何相机命令；只投递轻量事件，命令通道仍由
                        // CameraViewModel 按前台优先级统一调度。缓冲满时命令轮询仍会兜底。
                        PtpConstants.EVENT -> if (staAlbumAccessValidated) {
                            parsePtpIpEvent(packet.payload)?.let(ptpIpEventChannel::trySend)
                        }
                    }
                }
            } catch (_: Exception) {
                // socket 关闭/连接断开：线程自然结束。掉线由命令通道的心跳发现并触发重连。
            }
        }.apply {
            isDaemon = true
            name = "PTP-EvtThread"
            start()
        }
    }

    internal data class StorageIdsResult(
        val storageIds: List<Int>,
        val successful: Boolean,
        val responseCode: Int?,
        val payloadBytes: Int,
        val error: String? = null,
    )

    /** All transports preserve status; an IO/response failure must not become an empty card. */
    internal suspend fun getStorageIdsWithStatus(usePrefetched: Boolean = true): StorageIdsResult = withCameraTransaction(
        CameraRequestKind.BACKGROUND_THUMBNAIL,
        "GET_STORAGE_IDS",
    ) {
        withContext(Dispatchers.IO) {
            prefetchedStorageIds?.takeIf { usePrefetched }?.let { storageIds ->
                prefetchedStorageIds = null
                return@withContext StorageIdsResult(
                    storageIds = storageIds,
                    successful = true,
                    responseCode = PtpConstants.RESPONSE_OK,
                    payloadBytes = 4 + storageIds.size * 4,
                )
            }
            prefetchedStorageIds = null
            try {
                sendCmd(PtpConstants.GET_STORAGE_IDS)
                val (response, data) = recvRespWithPayload()
                parseCameraStorageIdsResponse(response, data)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                StorageIdsResult(
                    storageIds = emptyList(),
                    successful = false,
                    responseCode = null,
                    payloadBytes = 0,
                    error = "${error.javaClass.simpleName}:${error.message.orEmpty()}",
                )
            }
        }
    }

    suspend fun keepalive(): Boolean = ioGate.withIdleCommand(skippedValue = true) {
        withContext(Dispatchers.IO) {
            try {
                sendCmd(PtpConstants.GET_STORAGE_IDS)
                // 能收到【任何】响应就证明链路活着；非 OK（如相机忙碌时的 DeviceBusy）
                // 不代表断线——按响应码判死会把健康连接误杀掉重连，相机侧反而可能
                // 因此挂会话/关热点。只有 IO 异常（socket 死）才算失联。
                recvResp()
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    internal data class ObjectHandlesResult(
        val handles: List<Int>,
        val successful: Boolean,
        val responseCode: Int?,
        val payloadBytes: Int,
        val error: String? = null,
        val fromPrefetch: Boolean = false,
    )

    internal suspend fun getObjectHandlesWithStatus(
        storageId: Int = -1,
        usePrefetched: Boolean = true,
    ): ObjectHandlesResult = withCameraTransaction(
        CameraRequestKind.BACKGROUND_THUMBNAIL,
        "GET_OBJECT_HANDLES",
    ) {
        withContext(Dispatchers.IO) {
            prefetchedStaObjectHandles?.takeIf { usePrefetched && it.queryStorageId == storageId }?.let { cached ->
                prefetchedStaObjectHandles = null
                return@withContext ObjectHandlesResult(
                    handles = cached.handles,
                    successful = true,
                    responseCode = PtpConstants.RESPONSE_OK,
                    payloadBytes = 4 + cached.handles.size * 4,
                    fromPrefetch = true,
                )
            }
            prefetchedStaObjectHandles = null
            try {
                sendCmd(PtpConstants.GET_OBJECT_HANDLES, storageId, -1, 0)
                val (respCode, data) = recvRespWithPayload()
                if (respCode != PtpConstants.RESPONSE_OK || data == null || data.size < 4) {
                    return@withContext ObjectHandlesResult(
                        handles = emptyList(),
                        successful = false,
                        responseCode = respCode,
                        payloadBytes = data?.size ?: 0,
                    )
                }
                val count = data.getIntLE(0)
                // 先用除法校验，避免损坏载荷里的 count 在 count * 4 时整型溢出。
                if (count < 0 || count > (data.size - 4) / 4) {
                    return@withContext ObjectHandlesResult(
                        handles = emptyList(),
                        successful = false,
                        responseCode = respCode,
                        payloadBytes = data.size,
                        error = "malformed-count=$count",
                    )
                }
                ObjectHandlesResult(
                    handles = (0 until count).map { data.getIntLE(4 + it * 4) },
                    successful = true,
                    responseCode = respCode,
                    payloadBytes = data.size,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ObjectHandlesResult(
                    handles = emptyList(),
                    successful = false,
                    responseCode = null,
                    payloadBytes = 0,
                    error = "${error.javaClass.simpleName}:${error.message.orEmpty()}",
                )
            }
        }
    }

    data class PhotoObjectStamp internal constructor(
        val session: String,
        val epoch: Long,
        val storageId: Int?,
        val parentHandle: Int?,
        val format: Int?,
        val directContentVerified: Boolean = false,
    )

    private val photoDeleteEpoch = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var submittedPreviewDeleteHandles: Set<Int> = emptySet()

    internal fun invalidatePhotoDeleteTargets() {
        photoDeleteEpoch.incrementAndGet()
    }

    private fun previewPhotoDeleteCapabilityIssue(): String? = when {
        !sessionOpen -> "camera-session-closed"
        staSession && !staAlbumAccessValidated -> "sta-album-access-unverified"
        cachedDeviceInfo?.operations?.contains(PtpConstants.DELETE_OBJECT) != true -> "delete-operation-not-advertised"
        else -> null
    }

    private fun supportsPreviewPhotoDeletion(): Boolean = previewPhotoDeleteCapabilityIssue() == null

    /** Destructive instrumentation must only use the in-process loopback camera. */
    internal fun isPreviewDeleteTestSimulator(): Boolean =
        supportsPreviewPhotoDeletion() && CameraEndpointOverride.hostOrNull() != null &&
            cmdSocket?.inetAddress?.isLoopbackAddress == true &&
            cachedDeviceInfo?.let { it.model == "Z SIM" && it.serial == "ZSIM0001" } == true

    internal fun isPreviewDeleteInFlight(handle: Int): Boolean = handle in submittedPreviewDeleteHandles

    internal fun finishPreviewDelete() {
        submittedPreviewDeleteHandles = emptySet()
    }

    internal fun previewPhotoDeleteIssue(file: FileInfo): String? = previewPhotoDeleteCapabilityIssue() ?: when {
        file.photoObjectStamp == null -> "missing-object-stamp"
        file.photoObjectStamp.session != metadataSessionIdentity -> "camera-session-changed"
        file.photoObjectStamp.epoch != photoDeleteEpoch.get() -> "catalog-epoch-changed"
        else -> previewPhotoDeleteTargetIssue(file)
    }

    internal fun previewPhotoDeleteContext(): String {
        val mode = if (connectionType == CameraConnectionType.USB) "USB" else if (staSession) "STA" else "AP"
        return "mode=$mode model=${cachedDeviceInfo?.model ?: "unknown"} " +
            "deleteAdvertised=${cachedDeviceInfo?.operations?.contains(PtpConstants.DELETE_OBJECT) == true}"
    }

    internal suspend fun deletePreviewPhotos(
        files: List<FileInfo>,
        trace: (String) -> Unit,
        stillCurrent: () -> Boolean,
    ): List<PreviewPhotoDeleteResult> {
        fun canProceed(): Boolean {
            val issue = files.firstNotNullOfOrNull(::previewPhotoDeleteIssue)
            if (issue != null) trace("blocked: $issue")
            return issue == null && stillCurrent()
        }
        if (!canProceed()) return List(files.size) { PreviewPhotoDeleteResult.Changed }
        // Preview FHD/EXIF reads for the shown photo may still be running; wait for that one
        // transaction instead of failing as busy. Identity and selection are rechecked inside.
        return ioGate.tryPriorityCameraTransaction("PREVIEW_PHOTO_DELETE", PREVIEW_DELETE_MAX_WAIT_MS) {
            withContext(Dispatchers.IO) {
                trace("camera transaction acquired")
                val request = coroutineContext[Job]
                withContext(NonCancellable) operation@{
                    val timeout = try {
                        setCommandReadTimeout(5_000)
                    } catch (error: java.io.IOException) {
                        trace("transport error=${error.javaClass.simpleName} deleteSendStarted=false")
                        abortProtocolTransport()
                        return@operation List(files.size) { PreviewPhotoDeleteResult.TransportLost }
                    }
                    try {
                        val expectedByHandle = files.associateBy { it.handle }
                        verifyAndDeletePreviewObjects(
                            files = files,
                            stillCurrent = {
                                if (request?.isActive != true) trace("blocked: request-cancelled")
                                request?.isActive == true && canProceed()
                            },
                            readObject = { handle ->
                                if (staSession && staDirectObjectReadValidated) {
                                    readStaDirectPreviewDeleteIdentity(
                                        expected = expectedByHandle.getValue(handle),
                                        trace = trace,
                                    )
                                } else {
                                    val info = readPreviewDeleteObjectInfo(handle, trace)
                                    if (staSession && !info.successful &&
                                        info.responseCode != PtpConstants.INVALID_OBJECT_HANDLE
                                    ) {
                                        readStaPreviewDeleteIdentity(handle, metadataSessionIdentity, photoDeleteEpoch.get(), trace) {
                                            readStaPreviewDeleteProperty(handle, it, trace)
                                        }
                                    } else {
                                        info
                                    }
                                }
                            },
                            deleteObject = { handle ->
                                submittedPreviewDeleteHandles = submittedPreviewDeleteHandles + handle
                                trace("DeleteObject (0x100B) send started")
                                sendCmd(PtpConstants.DELETE_OBJECT, handle, 0)
                                val (response, payload) = recvRespWithPayload(strictTransaction = true)
                                trace("DeleteObject response=${hexResponse(response)}")
                                if (payload != null) throw java.io.IOException("Unexpected DeleteObject payload")
                                response
                            },
                            onTransportFailure = { handle, error ->
                                val sent = isPreviewDeleteInFlight(handle)
                                trace("transport error=${error.javaClass.simpleName} deleteSendStarted=$sent")
                                abortProtocolTransport()
                                if (sent) PreviewPhotoDeleteResult.UnconfirmedTransportLost
                                else PreviewPhotoDeleteResult.TransportLost
                            },
                            trace = trace,
                        )
                    } finally {
                        runCatching { restoreCommandReadTimeout(timeout) }
                            .onFailure { trace("restore timeout failed=${it.javaClass.simpleName}") }
                    }
                }
            }
        } ?: run {
            trace("blocked: camera transaction busy owner=${ioGate.currentOwner()}")
            List(files.size) { PreviewPhotoDeleteResult.Busy }
        }
    }

    /**
     * Nikon STA direct sessions deny both GetObjectInfo (0x1008) and GetObjectPropValue (0x9803).
     * Re-read the live object size and file header directly from the camera to verify identity
     * without trusting cached bytes.
     */
    private fun readStaDirectPreviewDeleteIdentity(
        expected: FileInfo,
        trace: (String) -> Unit,
    ): ObjectInfoResult {
        val handle = expected.handle
        val epoch = photoDeleteEpoch.get()
        sendCmd(PtpConstants.NK_GET_OBJECT_SIZE, handle)
        val (sizeResp, sizeData) = recvRespWithPayload(strictTransaction = true)
        trace("GetObjectSize (0x9421) response=${hexResponse(sizeResp)} bytes=${sizeData?.size ?: 0}")
        if (sizeResp != PtpConstants.RESPONSE_OK && sizeData != null) {
            throw java.io.IOException("Unexpected GetObjectSize error payload")
        }
        if (sizeResp != PtpConstants.RESPONSE_OK || sizeData == null || sizeData.size != 8) {
            return ObjectInfoResult(null, false, sizeResp)
        }
        val size = sizeData.getLongLE(0)
        if (size <= 0L) return ObjectInfoResult(null, false, sizeResp)
        if (size != expected.size) {
            return ObjectInfoResult(
                file = expected.copy(
                    size = size,
                    photoObjectStamp = PhotoObjectStamp(
                        session = metadataSessionIdentity,
                        epoch = epoch,
                        storageId = expected.storageIds.singleOrNull(),
                        parentHandle = null,
                        format = staDirectDeleteFormatCode(expected.extension),
                        directContentVerified = true,
                    ),
                ),
                successful = true,
                responseCode = sizeResp,
            )
        }

        val expectedFormat = staDirectDeleteFormatCode(expected.extension)
        val cachedPrefix = staDirectRecentHeaders[handle]
        if (cachedPrefix != null && cachedPrefix.size >= 256) {
            val probeBytes = minOf(size, 4096L, cachedPrefix.size.toLong()).toInt()
            val freshPrefix = readStaDirectPartialStrict(handle, probeBytes, trace)
                ?: return ObjectInfoResult(null, false)
            val detectedExtension = staDirectObjectExtension(freshPrefix)
            val freshFormat = staDirectDeleteFormatCode(detectedExtension)
            val prefixMatched = staDirectPrefixMatches(cachedPrefix, freshPrefix)
            trace(
                "sta-direct preflight prefixMatch=$prefixMatched bytes=${freshPrefix.size} " +
                    "ext=$detectedExtension format=${freshFormat?.let(::hexResponse)}",
            )
            if (!prefixMatched || freshFormat == null) {
                return ObjectInfoResult(null, false)
            }
            val verifiedName = if (expectedFormat == freshFormat) expected.fileName else "MISMATCH$detectedExtension"
            return ObjectInfoResult(
                file = FileInfo(
                    handle = handle,
                    size = size,
                    fileName = verifiedName,
                    captureDate = expected.captureDate,
                    storageIds = expected.storageIds,
                    photoObjectStamp = PhotoObjectStamp(
                        session = metadataSessionIdentity,
                        epoch = epoch,
                        storageId = expected.storageIds.singleOrNull(),
                        parentHandle = null,
                        format = freshFormat,
                        directContentVerified = true,
                    ),
                ),
                successful = true,
                responseCode = PtpConstants.RESPONSE_OK,
            )
        }

        val initialBytes = minOf(size, STA_DIRECT_JPEG_THUMBNAIL_PREFIX_BYTES.toLong()).toInt()
        var header = readStaDirectPartialStrict(handle, initialBytes, trace)
            ?: return ObjectInfoResult(null, false)
        val detectedExtension = staDirectObjectExtension(header)
        var freshDate = parseStaDirectDeleteCaptureDate(header, detectedExtension)
        if (freshDate == null && detectedExtension == ".nef") {
            val expandedBytes = minOf(size, STA_DIRECT_CATALOG_HEADER_BYTES.toLong()).toInt()
            if (expandedBytes > header.size) {
                header = readStaDirectPartialStrict(handle, expandedBytes, trace)
                    ?: return ObjectInfoResult(null, false)
                freshDate = parseStaDirectDeleteCaptureDate(header, detectedExtension)
            }
        }
        val freshFormat = staDirectDeleteFormatCode(detectedExtension)
        val fromIndex = staDirectCaptureDates[handle] == expected.captureDate
        val dateMatched = staDirectCaptureDateMatches(expected.captureDate, freshDate, fromIndex)
        trace(
            "sta-direct preflight ext=$detectedExtension expectedDate=${expected.captureDate} " +
                "freshDate=${freshDate ?: "<none>"} dateMatch=$dateMatched fromIndex=$fromIndex " +
                "headerBytes=${header.size} format=${freshFormat?.let(::hexResponse)}",
        )
        if (freshFormat == null || freshDate.isNullOrBlank()) {
            return ObjectInfoResult(null, false)
        }
        val verifiedName = if (expectedFormat == freshFormat) expected.fileName else "MISMATCH$detectedExtension"
        return ObjectInfoResult(
            file = FileInfo(
                handle = handle,
                size = size,
                fileName = verifiedName,
                captureDate = if (dateMatched) expected.captureDate else freshDate,
                storageIds = expected.storageIds,
                photoObjectStamp = PhotoObjectStamp(
                    session = metadataSessionIdentity,
                    epoch = epoch,
                    storageId = expected.storageIds.singleOrNull(),
                    parentHandle = null,
                    format = freshFormat,
                    directContentVerified = true,
                ),
            ),
            successful = true,
            responseCode = PtpConstants.RESPONSE_OK,
        )
    }

    private fun readStaDirectPartialStrict(
        handle: Int,
        maxSize: Int,
        trace: (String) -> Unit,
    ): ByteArray? {
        if (maxSize <= 0) return null
        sendCmd(PtpConstants.NK_GET_PARTIAL_OBJECT_EX, handle, 0, 0, maxSize, 0)
        val (response, data) = recvRespWithPayload(strictTransaction = true)
        trace("GetPartialObjectEx (0x9431) response=${hexResponse(response)} bytes=${data?.size ?: 0}")
        if (response != PtpConstants.RESPONSE_OK && data != null) {
            throw java.io.IOException("Unexpected GetPartialObjectEx error payload")
        }
        return data?.takeIf { response == PtpConstants.RESPONSE_OK && it.isNotEmpty() }
    }

    private fun parseStaDirectDeleteCaptureDate(header: ByteArray, extension: String): String? = when (extension) {
        ".jpg" -> parseStaDirectExif(jpegExifEnvelope(header) ?: header, isRaw = false).captureDate
        ".nef" -> parseNefHeaderMetadata(header).captureDate
            ?: parseStaDirectExif(header, isRaw = true).captureDate
        else -> parseStaDirectExif(header, isRaw = false).captureDate
    }

    private fun staPreviewDeleteCatalogStamp(epoch: Long): PhotoObjectStamp? =
        if (supportsPreviewPhotoDeletion()) PhotoObjectStamp(metadataSessionIdentity, epoch, null, null, null)
        else null

    private fun readPreviewDeleteObjectInfo(handle: Int, trace: (String) -> Unit): ObjectInfoResult {
        val info = getObjectInfoInternal(handle, strict = true)
        trace(
            "GetObjectInfo (0x1008) response=${info.responseCode?.let(::hexResponse)} " +
                "decoded=${info.successful} hasPhoto=${info.file != null}",
        )
        return info
    }

    private fun readStaPreviewDeleteProperty(
        handle: Int,
        property: Int,
        trace: (String) -> Unit,
    ): Pair<Int, ByteArray?> {
        sendCmd(PtpConstants.GET_OBJECT_PROP_VALUE, handle, property)
        val (response, data) = recvRespWithPayload(strictTransaction = true)
        trace(
            "GetObjectPropValue (0x9803) property=${hexResponse(property)} " +
                "response=${hexResponse(response)} bytes=${data?.size ?: 0}",
        )
        if (response != PtpConstants.RESPONSE_OK &&
            response != PtpConstants.INVALID_OBJECT_HANDLE &&
            cachedDeviceInfo?.operations?.contains(PtpConstants.GET_OBJECT_PROP_LIST) == true
        ) {
            sendCmd(PtpConstants.GET_OBJECT_PROP_LIST, handle, 0, property, 0, 0)
            val (listResponse, payload) = recvRespWithPayload(strictTransaction = true)
            val value = if (listResponse == PtpConstants.RESPONSE_OK) {
                readSingleStaDeleteProperty(payload, handle, property)
            } else payload
            trace(
                "GetObjectPropList (0x9805) property=${hexResponse(property)} " +
                    "response=${hexResponse(listResponse)} bytes=${payload?.size ?: 0} decoded=${value != null}",
            )
            return listResponse to value
        }
        return response to data
    }

    data class FileInfo(
        val handle: Int,
        val size: Long,
        val fileName: String,
        /** PTP DateTime 完整串（YYYYMMDDThhmmss…，至少 8 位日期）；分组取前 8 位，组内按完整串排序。 */
        val captureDate: String?,
        /** 机内"保护"(🔑)标记（ObjectInfo ProtectionStatus ≠ 0）。摄影师机内选片的常用手段。 */
        val isProtected: Boolean = false,
        /** 文件所在的 PTP StorageID；备份模式去重后可能同时属于两张卡。 */
        val storageIds: Set<Int> = emptySet(),
        val photoObjectStamp: PhotoObjectStamp? = null,
        /** 只在双卡备份合并行保留每份副本的原始记录。 */
        val backupCopies: List<FileInfo> = emptyList(),
    ) {
        /** 归一化扩展名：小写且带前导点（如 ".jpg"）；无扩展名返回 ""。UI 按此比较颜色/图标。 */
        val extension: String = fileName.lastIndexOf('.').let { dot ->
            if (dot < 0) "" else fileName.substring(dot).lowercase()
        }
    }

    /**
     * 通过 PTP GetThumb 获取缩略图 JPEG 字节。JPG 缺图时补读有界 EXIF 内嵌缩略图；
     * 无可用缩略图或对象不存在时返回 null。刚新增对象由调用方有界重试后才负缓存；
     * 其它非 OK 响应（如设备忙）与 IO 失败一律抛出——那是瞬时状态，负缓存会把
     * 恰好赶上相机忙碌时段的整批缩略图永久打成"无图"。与其它命令共用相机事务调度器。
     */
    suspend fun getThumbnail(
        handle: Int,
        visible: Boolean = false,
        file: FileInfo? = null,
        retryNewObject: Boolean = false,
    ): ByteArray? {
        val read: suspend () -> ByteArray? = {
            withContext(Dispatchers.IO) {
            if (staDirectObjectReadValidated) {
                if (retryNewObject) {
                    // A freshly created object can expose an incomplete header first. Only this
                    // explicit bounded retry discards its old prefix; other photos keep their cache.
                    staDirectRecentHeaders.remove(handle)
                    staDirectNoThumbnail.remove(handle)
                    staDirectJpegThumbnailChecked.remove(handle)
                    staDirectJpegMpfPreviews.remove(handle)
                }
                if ((staDirectFiles[handle]?.extension ?: staDirectExtensionFromHandle(handle)) == ".jpg") {
                    val thumbnail = readStaDirectJpegThumbnailInternal(handle)
                    if (ThumbnailDiagnostics.enabled) {
                        ThumbnailDiagnostics.note(
                            "camera handle=0x%08X path=sta-direct-jpg bytes=%d".format(handle, thumbnail?.size ?: 0),
                            failure = thumbnail == null || thumbnail.isEmpty(),
                        )
                    }
                    return@withContext thumbnail
                }
                staDirectThumbnails[handle]?.let { bytes ->
                    if (ThumbnailDiagnostics.enabled) {
                        ThumbnailDiagnostics.note(
                            "camera handle=0x%08X path=sta-direct-cache bytes=%d".format(handle, bytes.size),
                        )
                    }
                    return@withContext bytes
                }
                if (handle in staDirectNoThumbnail) {
                    if (ThumbnailDiagnostics.enabled) {
                        ThumbnailDiagnostics.note(
                            "camera handle=0x%08X path=sta-direct-negative-cache bytes=0".format(handle),
                            failure = true,
                        )
                    }
                    return@withContext null
                }
                val file = staDirectFiles[handle]
                val thumbnail = when (file?.extension) {
                    ".nef" -> readStaDirectRawThumbnailInternal(file)
                    ".mov", ".mp4" -> {
                        // Z30 通常把视频封面放在最前 128 KiB。先走与旧目录扫描相同的
                        // 小探针，只有确实没有封面时才扩大到有界 8 MiB 视频解析。
                        val headerResult = readStaDirectObjectHeaderInternal(handle)
                        cacheStaDirectObjectHeader(handle, headerResult)
                        headerResult.thumbnail ?: readStaDirectVideoThumbnailInternal(file)
                    }
                    else -> readStaDirectObjectHeaderInternal(handle).let { result ->
                        cacheStaDirectObjectHeader(handle, result)
                        result.thumbnail
                    }
                }
                if (ThumbnailDiagnostics.enabled) {
                    ThumbnailDiagnostics.note(
                        "camera handle=0x%08X path=sta-direct type=%s bytes=%d".format(
                            handle, file?.extension ?: "unknown", thumbnail?.size ?: 0,
                        ),
                        failure = thumbnail == null || thumbnail.isEmpty(),
                    )
                }
                thumbnail?.let { bytes ->
                    rememberStaDirectThumbnail(handle, bytes)
                    return@withContext bytes
                }
                // RAW/video parsers negative-cache only a completed deterministic miss. Do not
                // blanket-cache null here: short reads and rejected commands must remain retryable.
                if (file == null || file.extension == ".jpg") {
                    staDirectNoThumbnail += handle
                }
                return@withContext null
            }
            sendCmd(PtpConstants.GET_THUMB, handle)
            val (respCode, data) = recvRespWithPayload()
            if (ThumbnailDiagnostics.enabled) {
                ThumbnailDiagnostics.note(
                    "camera handle=0x%08X path=ptp op=0x100A response=0x%04X bytes=%d magic=%s".format(
                        handle, respCode, data?.size ?: 0,
                        data?.take(12)?.joinToString("") { "%02X".format(it.toInt() and 0xFF) } ?: "none",
                    ),
                    failure = respCode != PtpConstants.RESPONSE_OK || data == null || data.isEmpty(),
                )
            }
            val thumbnail = when (respCode) {
                PtpConstants.RESPONSE_OK -> data
                PtpConstants.NO_THUMBNAIL_PRESENT,
                PtpConstants.INVALID_OBJECT_HANDLE -> null
                else -> throw Exception("GetThumb: ${PtpConstants.translateResponse(context, respCode)}")
            }
            val fallbackBytes = jpegThumbnailFallbackHeaderBytes(
                respCode, thumbnail?.isNotEmpty() == true, file?.takeIf { it.handle == handle },
            )
            if (fallbackBytes == 0) return@withContext thumbnail
            // Some newly captured JPEGs report NoThumbnail even though their EXIF holds one.
            // Keep the same thumbnail request lane and parse only a bounded header. Never fetch
            // the full JPEG or FHD preview merely to fill a grid cell.
            val header = readStaDirectPartialInternal(handle, 0L, fallbackBytes)
            val embedded = header?.takeIf { it.isNotEmpty() }?.let {
                parseStaDirectExif(jpegExifEnvelope(it) ?: it, isRaw = false).thumbnail
            }
            if (ThumbnailDiagnostics.enabled) {
                ThumbnailDiagnostics.note(
                    "camera handle=0x%08X path=ptp-jpg-exif headerBytes=%d thumbnailBytes=%d".format(
                        handle, header?.size ?: 0, embedded?.size ?: 0,
                    ),
                    failure = embedded == null || embedded.isEmpty(),
                )
            }
            embedded ?: thumbnail
            }
        }
        return try {
            if (visible) ioGate.withVisibleThumbnail(read)
            else ioGate.withBackgroundThumbnail(read)
        } catch (error: Exception) {
            if (ThumbnailDiagnostics.enabled) {
                ThumbnailDiagnostics.note(
                    "camera handle=0x%08X path=%s error=%s message=%s".format(
                        handle, if (staDirectObjectReadValidated) "sta-direct" else "ptp",
                        error.javaClass.simpleName, error.message.orEmpty(),
                    ),
                    failure = error !is CancellationException,
                )
            }
            throw error
        }
    }

    /**
     * 获取 FHD (1920×1080) 预览图 JPEG 字节。与 [getThumbnail] 共用相机事务调度器串行化。
     * 仅相机明确返回“不支持”时才记住该会话无 FHD 能力；忙、对象异常和空数据都按临时失败处理。
     * 临时失败返回 null，调用方静默回退到缩略图，不影响后续照片再次尝试。
     */
    suspend fun getFhdPicture(
        handle: Int,
        retryDeviceBusy: Boolean = true,
    ): ByteArray? = ioGate.withPreviewTransaction("FHD_PREVIEW") {
        withContext(Dispatchers.IO) {
            val startedAt = android.os.SystemClock.elapsedRealtime()
            // 已判定不支持：直接返回，免去每页一次注定失败的往返（预览秒回退缩略图）。
            if (fhdSupported == false) return@withContext null
            try {
                var busyRetriesRemaining = if (retryDeviceBusy) FHD_DEVICE_BUSY_RETRIES else 0
                var result: ByteArray? = null
                requestLoop@ while (true) {
                    sendCmd(PtpConstants.NK_GET_FHD_PICTURE, handle)
                    val (respCode, data) = recvRespWithPayload()
                    val disposition = classifyFhdResponse(respCode, data?.isNotEmpty() == true)
                    fhdSupported = updateFhdSupport(fhdSupported, disposition)
                    when (disposition) {
                        FhdResponseDisposition.SUCCESS -> {
                            val payload = checkNotNull(data)
                            log {
                                "GetFhdPicture handle=$handle bytes=${payload.size} " +
                                    "network=${android.os.SystemClock.elapsedRealtime() - startedAt}ms"
                            }
                            result = payload
                            break@requestLoop
                        }
                        FhdResponseDisposition.UNSUPPORTED -> {
                            // 已经成功过的会话不因单个对象的异常响应推翻能力；未知状态下收到
                            // 标准不支持才熔断。
                            log {
                                "GetFhdPicture unsupported (resp=0x${respCode.toString(16)}), " +
                                    "latched=${fhdSupported == false}"
                            }
                            break@requestLoop
                        }
                        FhdResponseDisposition.TRANSIENT_FAILURE -> {
                            if (respCode == PtpConstants.DEVICE_BUSY && busyRetriesRemaining > 0) {
                                busyRetriesRemaining--
                                log {
                                    "GetFhdPicture busy handle=$handle, retrying " +
                                        "remaining=$busyRetriesRemaining"
                                }
                                delay(FHD_DEVICE_BUSY_RETRY_DELAY_MS)
                                continue
                            }
                            log {
                                "GetFhdPicture transient handle=$handle " +
                                    "resp=0x${respCode.toString(16)} bytes=${data?.size ?: 0}"
                            }
                            break@requestLoop
                        }
                    }
                }
                result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 未完整收完响应的连接不可再复用，否则下一条命令可能读到本事务残包。
                log { "GetFhdPicture transport failed: ${e.javaClass.simpleName}: ${e.message}" }
                closeQuietly()
                null
            }
        }
    }

    /**
     * Paired-STA preview. Prefer the camera-generated FHD/LargeThumb operation when the current
     * profile permits it; paired-computer profiles that deny those operations fall back to the
     * exact independent JPEG range described by the object's MPF index. No path reads the original
     * primary JPEG stream.
     */
    suspend fun getStaFhdPicture(
        handle: Int,
        retryDeviceBusy: Boolean = true,
    ): ByteArray? = ioGate.withPreviewTransaction("STA_FHD_PREVIEW") {
        withContext(Dispatchers.IO) {
            if (!staDirectObjectReadValidated) return@withContext null
            val advertisedOperations = cachedDeviceInfo?.operations.orEmpty()
            val candidates = listOf(
                PtpConstants.NK_GET_FHD_PICTURE to "GetFhdPicture",
                PtpConstants.NK_GET_LARGE_THUMB to "GetLargeThumb",
            )
            try {
                suspend fun requestCameraPreview(): ByteArray? {
                    for ((operation, operationName) in candidates) {
                        val advertised = operation in advertisedOperations
                        val knownSupport = when (operation) {
                            PtpConstants.NK_GET_FHD_PICTURE -> staFhdPictureSupported
                            else -> staLargeThumbSupported
                        }
                        // GetLargeThumb is a fallback only when the current camera declares it. The
                        // historical 0x920F path is still probed once because Nikon bodies do not
                        // consistently include every private operation in DeviceInfo.
                        if (knownSupport == false ||
                            (operation == PtpConstants.NK_GET_LARGE_THUMB && !advertised)
                        ) {
                            continue
                        }

                        var busyRetriesRemaining = if (retryDeviceBusy) FHD_DEVICE_BUSY_RETRIES else 0
                        while (true) {
                            val startedAt = SystemClock.elapsedRealtime()
                            sendCmd(operation, handle)
                            val (response, data) = recvRespWithPayload()
                            val payload = data?.takeIf {
                                response == PtpConstants.RESPONSE_OK && it.isNotEmpty()
                            }
                            val bounds = payload?.let { bytes ->
                                BitmapFactory.Options().also { options ->
                                    options.inJustDecodeBounds = true
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                                }
                            }
                            val isJpeg = payload?.let {
                                it.size >= 2 && it[0] == 0xFF.toByte() && it[1] == 0xD8.toByte()
                            } ?: false
                            val validPreview = payload?.takeIf {
                                isJpeg && (bounds?.outWidth ?: 0) > 0 &&
                                    (bounds?.outHeight ?: 0) > 0
                            }
                            if (PhotoGenerationProbe.enabled) {
                                PhotoGenerationProbe.note(
                                    "STA-PREVIEW",
                                    ("camera:%s handle=0x%08X opcode=0x%04X advertised=%s " +
                                        "response=0x%04X bytes=%d jpeg=%s dimensions=%dx%d " +
                                        "networkMs=%d").format(
                                        operationName,
                                        handle,
                                        operation,
                                        advertised,
                                        response,
                                        data?.size ?: 0,
                                        isJpeg,
                                        bounds?.outWidth ?: 0,
                                        bounds?.outHeight ?: 0,
                                        SystemClock.elapsedRealtime() - startedAt,
                                    ),
                                )
                            }
                            if (validPreview != null) {
                                if (operation == PtpConstants.NK_GET_FHD_PICTURE) {
                                    staFhdPictureSupported = true
                                } else {
                                    staLargeThumbSupported = true
                                }
                                return validPreview
                            }
                            if (response == PtpConstants.DEVICE_BUSY && busyRetriesRemaining > 0) {
                                busyRetriesRemaining--
                                delay(FHD_DEVICE_BUSY_RETRY_DELAY_MS)
                                continue
                            }
                            if (response == PtpConstants.OPERATION_NOT_SUPPORTED || response == 0x200F) {
                                if (operation == PtpConstants.NK_GET_FHD_PICTURE) {
                                    staFhdPictureSupported = false
                                } else {
                                    staLargeThumbSupported = false
                                }
                            }
                            break
                        }
                    }
                    return null
                }

                requestCameraPreview() ?: when (val file = staDirectFiles[handle]) {
                    null -> null
                    else -> when (file.extension) {
                        ".jpg" -> readStaDirectJpegMpfPreviewInternal(handle)
                        ".nef" -> readStaDirectRawPreviewInternal(file)
                        else -> null
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (PhotoGenerationProbe.enabled) {
                    PhotoGenerationProbe.note(
                        "STA-PREVIEW",
                        "preview handle=0x%08X error=%s:%s".format(
                            handle,
                            e.javaClass.simpleName,
                            e.message.orEmpty(),
                        ),
                    )
                }
                // A transport failure can leave a partial PTP/IP data phase behind.
                closeQuietly()
                null
            }
        }
    }

    /**
     * 下载文件头若干字节用于 EXIF 解析。通过 [NK_GET_PARTIAL_OBJECT_EX] 从偏移 0 读取
     * [maxSize] 字节（默认 128KB，足以覆盖绝大多数 JPEG 的 EXIF 段）；与相机事务调度器串行化。任何失败返回 null——EXIF 是纯体验增强，不应为失败产生视觉噪音。
     */
    suspend fun readExifHeader(handle: Int, maxSize: Int = 128 * 1024, bypassCache: Boolean = false,
        retryDeviceBusy: Boolean = false, background: Boolean = false,
        expectedFile: FileInfo? = null): ByteArray? {
        val read: suspend () -> ByteArray? = {
            withContext(Dispatchers.IO) {
                try {
                    if (expectedFile != null) {
                        val current = staDirectFiles[handle] ?: getObjectInfoInternal(handle).takeIf { it.successful }?.file
                        if (!samePhotoMetadataSource(expectedFile, current)) return@withContext null
                    }
                    if (staDirectObjectReadValidated && !bypassCache) {
                        staDirectRecentHeaders[handle]?.takeIf { !background || it.size >= maxSize }?.let { cached ->
                            return@withContext if (cached.size <= maxSize) {
                                cached
                            } else {
                                cached.copyOf(maxSize)
                            }
                        }
                    }
                    var retries = if (retryDeviceBusy) FHD_DEVICE_BUSY_RETRIES else 0
                    var result: ByteArray? = null
                    while (true) {
                        sendCmd(PtpConstants.NK_GET_PARTIAL_OBJECT_EX, handle, 0, 0, maxSize, 0)
                        val (respCode, data) = recvRespWithPayload()
                        if (respCode == PtpConstants.RESPONSE_OK && data != null && data.isNotEmpty()) {
                            result = data
                            break
                        }
                        log { "ReadExifHeader handle=$handle resp=0x${respCode.toString(16)} len=${data?.size ?: 0}" }
                        if (respCode != PtpConstants.DEVICE_BUSY || retries-- <= 0) break
                        delay(FHD_DEVICE_BUSY_RETRY_DELAY_MS)
                    }
                    result
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log { "ReadExifHeader transport failed: ${e.javaClass.simpleName}: ${e.message}" }
                    closeQuietly()
                    null
                }
            }
        }

        // Background metadata uses the low-priority thumbnail lane; the current preview uses the
        // dedicated PREVIEW lane so a pending rating scan cannot outrank the visible image.
        return if (background) {
            ioGate.withBackgroundThumbnail(read)
        } else {
            ioGate.withPreviewTransaction("PREVIEW_EXIF", read)
        }
    }

    /**
     * 为当前大图的 FHD + EXIF 组合保留交互优先级，但不持续占用相机事务：两项之间的
     * 手机解码仍可并行进行，只是不允许原片传输抢先开始下一块。
     */
    internal suspend fun <T> withInteractivePreviewPriority(block: suspend () -> T): T =
        ioGate.withInteractivePriority(block)

    /** Resolves the shutter's card handle without first enumerating the card. */
    internal suspend fun readReviewCaptureFile(handle: Int): FileInfo? = withContext(Dispatchers.IO) {
        repeat(2) { attempt ->
            val result = ioGate.withPreviewTransaction("REVIEW_CAPTURE_INFO") {
                if (staDirectObjectReadValidated) {
                    val header = readStaDirectIndexedObjectInternal(handle)
                    cacheStaDirectObjectHeader(handle, header)
                    ObjectInfoResult(header.file, header.successful)
                } else {
                    getObjectInfoInternal(handle)
                }
            }
            if (result.successful) return@withContext result.file
            if (attempt == 0) delay(100)
        }
        null
    }

    suspend fun streamFileInfo(
        handles: List<Int>,
        batchSize: Int = 20,
        fastFirstBatch: Boolean = false,
        nextBatchSize: (() -> Int)? = null,
        onBatch: suspend (List<FileInfo>, Int, Int) -> Unit,
        stopAfterBatch: () -> Boolean = { false },
    ): Boolean = withContext(Dispatchers.IO) {
        val loadContext = coroutineContext
        val total = handles.size
        var loaded = 0
        var allObjectInfoSucceeded = true
        require(batchSize > 0)
        var cursor = 0
        while (cursor < total) {
            val count = fileScanBatchSize(cursor, if (allObjectInfoSucceeded) nextBatchSize?.invoke() ?: batchSize else batchSize, fastFirstBatch)
            val end = cursor + minOf(count, total - cursor)
            val batch = handles.subList(cursor, end)
            cursor = end
            val probeStartedAtMs = if (FileOrderProbe.enabled) SystemClock.elapsedRealtime() else 0L
            // 保持旧版边界：每批 ObjectInfo 共用一个低优先级事务，批间释放相机通道。
            // 评级、监看和缩略图仍可在批间让路，不改变原有列表发布和顺序。
            // IO 异常（掉线/读超时）直接向上抛给调用方终止扫描：逐个 handle 硬试会让
            // 每个都等满 60s 读超时、扫描假死数十分钟；单文件 PTP 级失败在
            // getObjectInfoInternal 内已按 null 跳过，不会走到这里。
            val files = ioGate.withBackgroundThumbnail {
                batch.mapNotNull { handle ->
                    loadContext.ensureActive()
                    val result = getObjectInfoInternal(handle)
                    if (!result.successful) allObjectInfoSucceeded = false
                    result.file
                }
            }
            if (FileOrderProbe.enabled) {
                FileOrderProbe.recordObjectInfoBatch(
                    requestedHandles = batch,
                    files = files,
                    elapsedMs = SystemClock.elapsedRealtime() - probeStartedAtMs,
                )
            }
            loaded += files.size
            if (files.isNotEmpty()) {
                onBatch(files, loaded, total)
                if (stopAfterBatch()) break
            }
        }
        allObjectInfoSucceeded
    }

    /**
     * Paired Z30 fallback: ObjectInfo is AccessDenied, while GetObjectSize and
     * GetPartialObjectEx remain available. Build a progressive catalog from those two operations.
     * This method is never selected unless the STA handshake verified that exact capability pair.
     */
    suspend fun streamStaDirectFileInfo(
        handles: List<Int>,
        storageIds: List<Int> = emptyList(),
        batchSize: Int = 12,
        onBatch: suspend (List<FileInfo>, Int, Int) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        check(staDirectObjectReadValidated) { "STA direct object reads were not validated" }
        require(batchSize > 0) { "batchSize must be positive" }
        val loadContext = coroutineContext
        val total = handles.size
        var processed = 0
        var allSucceeded = true
        ioGate.withBackgroundThumbnail {
            loadStaDirectOriginalFileNamesInternal()
            loadStaDirectObjectsMetadataInternal(storageIds)
            ensureStaDirectFileNumberAnchorsInternal(
                listOf((storageIds.singleOrNull() ?: -1) to handles),
            )
        }
        var nextHandleIndex = 0
        while (nextHandleIndex < total) {
            // Direct STA needs a 128 KiB header read per object. Publishing the first item
            // immediately avoids holding an empty screen until a full 12-object batch completes;
            // after the first four items we return to the normal batch size to limit UI churn.
            val currentBatchSize = when {
                nextHandleIndex == 0 -> 1
                nextHandleIndex < 4 -> minOf(3, batchSize)
                else -> batchSize
            }
            val batchEnd = minOf(nextHandleIndex + currentBatchSize, total)
            val batch = handles.subList(nextHandleIndex, batchEnd)
            val files = ioGate.withBackgroundThumbnail {
                batch.mapNotNull { handle ->
                    loadContext.ensureActive()
                    val result = readStaDirectIndexedObjectInternal(
                        handle = handle,
                        storageId = storageIds.singleOrNull(),
                    )
                    if (!result.successful) allSucceeded = false
                    cacheStaDirectObjectHeader(handle, result)
                    result.file
                }
            }
            processed += batch.size
            if (files.isNotEmpty()) onBatch(files, processed, total)
            nextHandleIndex = batchEnd
        }
        allSucceeded
    }

    /**
     * STA-direct counterpart of [streamMergedFileInfo]. ObjectInfo is unavailable in this mode, so
     * each card keeps its own filename anchor and the already indexed capture date decides which
     * head is published next. The first publication still uses the small 1 -> 3 -> batch ramp to
     * preserve the proven STA first-screen behaviour.
     */
    suspend fun streamStaDirectMergedFileInfo(
        newestFirstHandlesByStorage: List<Pair<Int, List<Int>>>,
        storageIds: List<Int> = newestFirstHandlesByStorage.map { it.first },
        batchSize: Int = 12,
        nextBatchSize: (() -> Int)? = null,
        onBatch: suspend (List<FileInfo>, Int, Int) -> Unit,
        stopAfterBatch: () -> Boolean = { false },
    ): Boolean = withContext(Dispatchers.IO) {
        check(staDirectObjectReadValidated) { "STA direct object reads were not validated" }
        require(batchSize > 0) { "batchSize must be positive" }
        val groups = newestFirstHandlesByStorage.filter { it.second.isNotEmpty() }
        if (groups.isEmpty()) return@withContext true

        val loadContext = coroutineContext
        ioGate.withBackgroundThumbnail {
            loadStaDirectOriginalFileNamesInternal()
            loadStaDirectObjectsMetadataInternal(storageIds)
            groups.forEach { group ->
                ensureStaDirectFileNumberAnchorsInternal(listOf(group))
            }
        }

        val total = groups.sumOf { it.second.size }
        val cursors = IntArray(groups.size)
        val heads = MutableList<FileInfo?>(groups.size) { null }
        var completed = 0
        var allSucceeded = true

        while (completed < total) {
            val currentBatchSize = when {
                completed == 0 -> 1
                completed < 4 -> minOf(3, batchSize)
                else -> (if (allSucceeded) nextBatchSize?.invoke() ?: batchSize else batchSize).coerceAtLeast(1)
            }
            var requestedHandles = 0
            val completedBeforeBatch = completed
            val requestBudget = maxOf(groups.size, currentBatchSize + groups.size - 1)
            val output = ioGate.withBackgroundThumbnail { buildList {
                    while (size < currentBatchSize && completed < total) {
                        groups.indices.forEach { groupIndex ->
                            if (heads[groupIndex] != null) return@forEach
                            val (storageId, handles) = groups[groupIndex]
                            while (cursors[groupIndex] < handles.size) {
                                if (requestedHandles >= requestBudget) return@forEach
                                loadContext.ensureActive()
                                val handle = handles[cursors[groupIndex]++]
                                requestedHandles++
                                val result = readStaDirectIndexedObjectInternal(handle, storageId)
                                cacheStaDirectObjectHeader(handle, result)
                                if (!result.successful) allSucceeded = false
                                val file = result.file
                                if (file == null) {
                                    completed++
                                } else {
                                    heads[groupIndex] = file
                                    break
                                }
                            }
                        }

                        val hasUnresolvedGroup = groups.indices.any { groupIndex ->
                            heads[groupIndex] == null &&
                                cursors[groupIndex] < groups[groupIndex].second.size
                        }
                        if (hasUnresolvedGroup) break

                        val selected = selectNewestFileHeadIndex(heads) ?: break
                        add(checkNotNull(heads[selected]))
                        heads[selected] = null
                        completed++
                    }
                    completed += takeBackupCopyHeads(this, heads)
            } }
            if (output.isNotEmpty()) {
                onBatch(output, completed, total)
                if (stopAfterBatch()) break
            } else if (completed == completedBeforeBatch && requestedHandles == 0) {
                error("Merged STA direct scan made no progress")
            }
        }
        allSucceeded
    }

    /** Must be called inside a camera transaction. One tiny index replaces one 128 KiB date probe/item. */
    private fun loadStaDirectObjectsMetadataInternal(
        storageIds: List<Int>,
        forceRefresh: Boolean = false,
    ) {
        if (staDirectObjectsMetadataAttempted && !forceRefresh) return
        staDirectObjectsMetadataAttempted = true
        val advertised = cachedDeviceInfo?.operations
            ?.contains(PtpConstants.NK_GET_OBJECTS_METADATA) == true
        if (!advertised) {
            staDirectMetadataDiagnostics.putIfAbsent(
                "objects-metadata",
                "direct GetObjectsMetaData advertised=false response=<skipped> mapped=0",
            )
            return
        }

        val queries = storageIds.filter { it != 0 && it != -1 }.distinct().ifEmpty { listOf(-1) }
        val reports = ArrayList<String>(queries.size)
        queries.forEach { storageId ->
            sendCmd(PtpConstants.NK_GET_OBJECTS_METADATA, storageId, 0, 0)
            val (response, data) = recvRespWithPayload()
            val dates = if (response == PtpConstants.RESPONSE_OK) {
                parseNikonObjectsMetadataCaptureDates(data)
            } else emptyMap()
            staDirectCaptureDates.putAll(dates)
            reports += "0x%08X:%s/%dB/%d".format(
                storageId,
                hexResponse(response),
                data?.size ?: 0,
                dates.size,
            )
        }
        staDirectMetadataDiagnostics["objects-metadata"] =
            "direct GetObjectsMetaData advertised=true queries=[${reports.joinToString(",")}] " +
            "mapped=${staDirectCaptureDates.size}"
    }

    /** Refreshes only the compact STA catalog index; unsupported bodies keep the header fallback. */
    internal suspend fun refreshStaDirectObjectsMetadata(storageIds: List<Int>) =
        withContext(Dispatchers.IO) {
            if (!staDirectObjectReadValidated) return@withContext
            withCameraTransaction(CameraRequestKind.BACKGROUND_THUMBNAIL, "STA_DIRECT_METADATA_REFRESH") {
                loadStaDirectObjectsMetadataInternal(storageIds, forceRefresh = true)
            }
        }

    /**
     * One real JPEG/NEF MakerNote anchors Nikon's monotonically increasing file number. This is the
     * only unconditional 128 KiB catalog read; all other headers become thumbnail/preview cache misses.
     */
    private fun ensureStaDirectFileNumberAnchorsInternal(
        newestFirstHandlesByStorage: List<Pair<Int, List<Int>>>,
    ) {
        newestFirstHandlesByStorage.forEach { (storageId, handles) ->
            if (storageId != -1 && storageId in staDirectFileNumberAnchorsByStorage) {
                return@forEach
            }
            val anchorHandle = handles.firstOrNull { handle ->
                staDirectExtensionFromHandle(handle) == ".jpg" ||
                    staDirectExtensionFromHandle(handle) == ".nef"
            } ?: return@forEach
            val result = readStaDirectObjectHeaderInternal(anchorHandle)
            cacheStaDirectObjectHeader(anchorHandle, result)
            val makerFileInfo = staDirectRecentHeaders[anchorHandle]?.let(::nikonMakerFileInfo)
                ?: return@forEach
            val anchor = NikonFileNumberAnchor(
                handleSequence = anchorHandle and 0x00FFFFFF,
                directoryNumber = makerFileInfo.directoryNumber,
                fileNumber = makerFileInfo.fileNumber,
            )
            staDirectFileNumberAnchor = anchor
            if (storageId != -1) staDirectFileNumberAnchorsByStorage[storageId] = anchor
        }
    }

    /** Fast warm-cache catalog path; any uncertain field falls back to the proven header parser. */
    private fun readStaDirectIndexedObjectInternal(
        handle: Int,
        storageId: Int? = null,
    ): StaDirectObjectHeader {
        staDirectFiles[handle]?.let { cached ->
            return StaDirectObjectHeader(
                file = cached,
                thumbnail = staDirectThumbnails[handle],
                successful = true,
                thumbnailChecked = handle in staDirectThumbnails || handle in staDirectNoThumbnail,
            )
        }
        val epoch = photoDeleteEpoch.get()
        val extension = staDirectExtensionFromHandle(handle)
            ?: return readStaDirectObjectHeaderInternal(handle)
        val captureDate = staDirectCaptureDates[handle]
            ?: return readStaDirectObjectHeaderInternal(handle)
        val size = getObjectSizeInternal(handle)
            ?: return StaDirectObjectHeader(null, null, false)
        val fileNumberAnchor = storageId?.let(staDirectFileNumberAnchorsByStorage::get)
            ?: staDirectFileNumberAnchor.takeIf { storageId == null }
        val fileName = staDirectOriginalFileNames[handle]
            ?: fileNumberAnchor
                ?.let { deriveNikonMakerFileInfo(it, handle) }
                ?.let { nikonDefaultCameraFileName(it, extension) }
            ?: return readStaDirectObjectHeaderInternal(
                handle = handle,
                preferredFileNumberAnchor = fileNumberAnchor,
                allowSessionFileNumberAnchor = storageId == null,
            )
        return StaDirectObjectHeader(
            file = FileInfo(
                handle = handle,
                size = size,
                fileName = fileName,
                captureDate = captureDate,
                photoObjectStamp = staPreviewDeleteCatalogStamp(epoch),
            ),
            thumbnail = null,
            successful = true,
            thumbnailChecked = false,
        )
    }

    private fun cacheStaDirectObjectHeader(handle: Int, result: StaDirectObjectHeader) {
        result.file?.let { file ->
            staDirectFiles[handle] = file
            // A later EXIF/FHD header read must not replace the enhanced grid JPEG with its tiny EXIF image.
            if (handle !in staDirectJpegThumbnailChecked || handle !in staDirectThumbnails) {
                result.thumbnail?.let { bytes -> rememberStaDirectThumbnail(handle, bytes) }
            }
            // RAW/video bounded probes are lazy and non-authoritative. JPEG's parsed EXIF envelope is
            // authoritative, so a missing thumbnail can retain the existing session negative cache.
            if (result.thumbnailChecked && result.thumbnail == null && file.extension == ".jpg") {
                staDirectNoThumbnail += handle
            }
        }
    }

    /** Keeps recent encoded thumbnails under a strict byte budget; STA PTP IO serializes access. */
    private fun rememberStaDirectThumbnail(handle: Int, bytes: ByteArray) {
        if (bytes.size > STA_DIRECT_THUMBNAIL_CACHE_BYTES) {
            staDirectJpegThumbnailChecked.remove(handle)
            staDirectThumbnails.remove(handle)?.let { previous ->
                staDirectThumbnailBytes -= previous.size
            }
            return
        }
        val previous = staDirectThumbnails.put(handle, bytes)
        staDirectThumbnailBytes += bytes.size - (previous?.size ?: 0)
        while (staDirectThumbnailBytes > STA_DIRECT_THUMBNAIL_CACHE_BYTES &&
            staDirectThumbnails.size > 1
        ) {
            val eldest = staDirectThumbnails.entries.iterator().next()
            staDirectThumbnailBytes -= eldest.value.size
            staDirectJpegThumbnailChecked.remove(eldest.key)
            staDirectThumbnails.remove(eldest.key)
        }
    }

    /** Retains only the useful beginning of a recent STA object; larger prefixes never grow the cap. */
    private fun rememberStaDirectPrefix(handle: Int, bytes: ByteArray, validLength: Int = bytes.size) {
        val retainedLength = minOf(validLength, bytes.size, STA_DIRECT_RECENT_PREFIX_BYTES)
        if (retainedLength <= 0) return
        val existing = staDirectRecentHeaders[handle]
        if (existing != null && existing.size >= retainedLength) return
        staDirectRecentHeaders[handle] = if (retainedLength == bytes.size) {
            bytes
        } else {
            bytes.copyOf(retainedLength)
        }
        while (staDirectRecentHeaders.size > STA_DIRECT_RECENT_PREFIX_COUNT) {
            staDirectRecentHeaders.remove(staDirectRecentHeaders.keys.first())
        }
    }

    private data class StaDirectObjectHeader(
        val file: FileInfo?,
        val thumbnail: ByteArray?,
        val successful: Boolean,
        val thumbnailChecked: Boolean = true,
    )

    /** Must be called inside a camera transaction. Prefer exact standard MTP names when advertised. */
    private fun loadStaDirectOriginalFileNamesInternal() {
        if (staDirectFileNameListAttempted) return
        staDirectFileNameListAttempted = true
        val operations = cachedDeviceInfo?.operations.orEmpty()
        val propertyListAdvertised = PtpConstants.GET_OBJECT_PROP_LIST in operations
        var propertyResponse: Int? = null
        var propertyData: ByteArray? = null
        var propertyNames: Map<Int, String> = emptyMap()
        if (propertyListAdvertised) {
            sendCmd(
                PtpConstants.GET_OBJECT_PROP_LIST,
                -1,
                0,
                PtpConstants.OBJECT_PROP_OBJECT_FILE_NAME,
                0,
                0,
            )
            val result = recvRespWithPayload()
            propertyResponse = result.first
            propertyData = result.second
            if (propertyResponse == PtpConstants.RESPONSE_OK && propertyData != null) {
                propertyNames = parseObjectFileNamePropertyList(propertyData)
                staDirectOriginalFileNames.putAll(propertyNames)
            }
        }
        staDirectMetadataDiagnostics.putIfAbsent(
            "filename-list",
            ("direct filename GetObjectPropList advertised=%s response=%s " +
                "payloadBytes=%d names=%d sample=%s").format(
                    propertyListAdvertised,
                    propertyResponse?.let(::hexResponse) ?: "<skipped>",
                    propertyData?.size ?: 0,
                    propertyNames.size,
                    propertyNames.entries.take(4).joinToString(",") {
                        "0x%08X:%s".format(it.key, it.value)
                    }.ifEmpty { "<none>" },
                ),
        )
    }

    /** Must be called inside a camera transaction. Used only when the one-shot list missed a handle. */
    private fun readStaDirectOriginalFileNameInternal(handle: Int): String? {
        staDirectOriginalFileNames[handle]?.let { return it }
        if (staDirectFileNameValueSupported == false) return null
        val advertised = cachedDeviceInfo?.operations
            ?.contains(PtpConstants.GET_OBJECT_PROP_VALUE) == true
        if (!advertised) {
            staDirectFileNameValueSupported = false
            staDirectMetadataDiagnostics.putIfAbsent(
                "filename-value",
                "direct filename GetObjectPropValue advertised=false response=<skipped> name=<none>",
            )
            return null
        }
        sendCmd(
            PtpConstants.GET_OBJECT_PROP_VALUE,
            handle,
            PtpConstants.OBJECT_PROP_OBJECT_FILE_NAME,
        )
        val (response, data) = recvRespWithPayload()
        val fileName = if (response == PtpConstants.RESPONSE_OK && data != null) {
            parsePtpObjectFileName(data)?.first
        } else {
            null
        }
        staDirectFileNameValueSupported = fileName != null
        fileName?.let { staDirectOriginalFileNames[handle] = it }
        staDirectMetadataDiagnostics.putIfAbsent(
            "filename-value",
            ("direct filename GetObjectPropValue advertised=%s handle=0x%08X " +
                "response=%s payloadBytes=%d name=%s").format(
                    advertised,
                    handle,
                    hexResponse(response),
                    data?.size ?: 0,
                    fileName ?: "<none>",
                ),
        )
        return fileName
    }

    /** Must be called inside a camera transaction. */
    private fun readStaDirectObjectHeaderInternal(
        handle: Int,
        preferredFileNumberAnchor: NikonFileNumberAnchor? = null,
        allowSessionFileNumberAnchor: Boolean = true,
        requireJpegPreviewIndex: Boolean = false,
    ): StaDirectObjectHeader {
        val epoch = photoDeleteEpoch.get()
        val protocolFileName = readStaDirectOriginalFileNameInternal(handle)
        val size = staDirectFiles[handle]?.size?.takeIf { it > 0L }
            ?: getObjectSizeInternal(handle)
            ?: return StaDirectObjectHeader(null, null, false)
        val maximumHeaderBytes = minOf(size, STA_DIRECT_CATALOG_HEADER_BYTES.toLong()).toInt()
        val useShortJpegPrefix = !requireJpegPreviewIndex &&
            staDirectExtensionFromHandle(handle) == ".jpg" &&
            maximumHeaderBytes > STA_DIRECT_JPEG_THUMBNAIL_PREFIX_BYTES
        val initialRequestBytes = if (useShortJpegPrefix) {
            STA_DIRECT_JPEG_THUMBNAIL_PREFIX_BYTES
        } else {
            maximumHeaderBytes
        }
        val initialHeader = readStaDirectPrefixInternal(handle, initialRequestBytes)
            ?: return StaDirectObjectHeader(null, null, false)
        rememberStaDirectPrefix(handle, initialHeader)
        val header = if (useShortJpegPrefix &&
            needsStaDirectJpegHeaderExpansion(initialHeader, maximumHeaderBytes)
        ) {
            readStaDirectPrefixInternal(handle, maximumHeaderBytes)
                ?: return StaDirectObjectHeader(null, null, false)
        } else {
            initialHeader
        }
        if (header.isEmpty()) {
            return StaDirectObjectHeader(null, null, false)
        }
        rememberStaDirectPrefix(handle, header)

        val detectedExtension = staDirectObjectExtension(header)
        val embeddedNames = if (
            protocolFileName == null && staDirectEmbeddedFileNameAvailable[detectedExtension] != false
        ) {
            findEmbeddedCameraFileNames(header, includePtpStrings = false)
        } else {
            emptyList()
        }
        val embeddedFileName = embeddedNames.firstOrNull { candidate ->
            candidate.value.substringAfterLast('.', missingDelimiterValue = "")
                .equals(detectedExtension.removePrefix("."), ignoreCase = true)
        }?.value
        if (protocolFileName == null && detectedExtension !in staDirectEmbeddedFileNameAvailable) {
            staDirectEmbeddedFileNameAvailable[detectedExtension] = embeddedFileName != null
        }
        val makerFileInfo = if (detectedExtension == ".jpg" || detectedExtension == ".nef") {
            nikonMakerFileInfo(header)
        } else {
            null
        }
        if (makerFileInfo != null) {
            staDirectFileNumberAnchor = NikonFileNumberAnchor(
                handleSequence = handle and 0x00FFFFFF,
                directoryNumber = makerFileInfo.directoryNumber,
                fileNumber = makerFileInfo.fileNumber,
            )
        }
        val derivedFileInfo = makerFileInfo ?: preferredFileNumberAnchor
            ?.let { anchor -> deriveNikonMakerFileInfo(anchor, handle) }
            ?: staDirectFileNumberAnchor.takeIf { allowSessionFileNumberAnchor }?.let { anchor ->
            deriveNikonMakerFileInfo(anchor, handle)
        }
        val derivedFileName = derivedFileInfo?.let { fileInfo ->
            nikonDefaultCameraFileName(fileInfo, detectedExtension)
        }
        val originalFileName = protocolFileName ?: embeddedFileName ?: derivedFileName
        originalFileName?.let { staDirectOriginalFileNames[handle] = it }
        if (protocolFileName == null) {
            staDirectMetadataDiagnostics.putIfAbsent(
                "filename-header-$detectedExtension",
                ("direct filename header type=%s handle=0x%08X candidates=%s selected=%s " +
                    "number=%s source=%s").format(
                    detectedExtension,
                    handle,
                    embeddedNames.take(6).joinToString(",") {
                        "${it.offset}:${it.value}/${it.encoding}"
                    }.ifEmpty { "<none>" },
                    originalFileName ?: "<none>",
                    derivedFileInfo?.let {
                        "%03d/%04d".format(it.directoryNumber, it.fileNumber)
                    } ?: "<none>",
                    when {
                        embeddedFileName != null -> "embedded"
                        makerFileInfo != null -> "maker-note"
                        derivedFileName != null -> "handle-sequence"
                        else -> "fallback"
                    },
                ),
            )
        }
        val originalExtension = originalFileName
            ?.substringAfterLast('.', missingDelimiterValue = "")
            ?.takeIf(String::isNotEmpty)
            ?.let { ".$it".lowercase() }
        val extension = if (detectedExtension == ".bin" && originalExtension != null) {
            originalExtension
        } else {
            detectedExtension
        }
        var captureDate: String? = staDirectCaptureDates[handle]
        var thumbnail: ByteArray? = null
        when (extension) {
            ".jpg" -> {
                val envelope = jpegExifEnvelope(header)
                val mpfPreviews = parseJpegMpfPreviews(header, size)
                if (mpfPreviews.isNotEmpty()) staDirectJpegMpfPreviews[handle] = mpfPreviews
                val exifResult = parseStaDirectExif(envelope ?: header, isRaw = false)
                captureDate = exifResult.captureDate ?: captureDate
                thumbnail = exifResult.thumbnail
                val diagnostic =
                    ("direct JPEG handle=0x%08X header=%dB envelope=%dB container=%s mpf=%s " +
                        "fileInfo=%s date=%s thumbnail=%dB error=%s").format(
                        handle,
                        header.size,
                        envelope?.size ?: 0,
                        jpegContainerDiagnostics(header),
                        mpfPreviews.joinToString(",") {
                            "type=0x%06X/range=%d+%d".format(
                                it.imageType,
                                it.offset,
                                it.length,
                            )
                        }.ifEmpty { "<none>" },
                        makerFileInfo?.let {
                            "%03d/%04d".format(it.directoryNumber, it.fileNumber)
                        } ?: "<none>",
                        captureDate ?: "<none>",
                        thumbnail?.size ?: 0,
                        exifResult.error ?: "<none>",
                    )
                if (requireJpegPreviewIndex) {
                    // Replace the earlier short-prefix report once preview opens and completes MPF.
                    staDirectMetadataDiagnostics["jpeg"] = diagnostic
                } else {
                    staDirectMetadataDiagnostics.putIfAbsent("jpeg", diagnostic)
                }
            }
            ".nef" -> {
                val rawMetadata = parseNefHeaderMetadata(header)
                staDirectRawPreviews[handle] = rawMetadata.previews
                if (rawMetadata.previews.isNotEmpty()) staDirectRawIndexedPreviews += handle
                val exifResult = parseStaDirectExif(header, isRaw = true)
                captureDate = rawMetadata.captureDate ?: exifResult.captureDate ?: captureDate
                thumbnail = rawMetadata.previews.firstOrNull { reference ->
                    reference.offset + reference.length <= header.size
                }?.let { reference ->
                    header.copyOfRange(
                        reference.offset.toInt(),
                        reference.offset.toInt() + reference.length,
                    )
                } ?: largestEmbeddedJpeg(header) ?: exifResult.thumbnail
                staDirectMetadataDiagnostics.putIfAbsent(
                    "raw",
                    ("direct RAW handle=0x%08X header=%dB refs=%s requiredPrefix=%s " +
                        "fileInfo=%s date=%s thumbnail=%dB error=%s").format(
                        handle,
                        header.size,
                        rawMetadata.previews.take(4).joinToString(",") {
                            "${it.offset}+${it.length}"
                        }.ifEmpty { "<none>" },
                        rawMetadata.previews.firstOrNull()?.let {
                            (it.offset + it.length).toString()
                        } ?: "<none>",
                        makerFileInfo?.let {
                            "%03d/%04d".format(it.directoryNumber, it.fileNumber)
                        } ?: "<none>",
                        captureDate ?: "<none>",
                        thumbnail?.size ?: 0,
                        exifResult.error ?: "<none>",
                    ),
                )
            }
            ".mov", ".mp4" -> {
                captureDate = staDirectVideoCaptureDate(header) ?: captureDate
                var tailBytes = 0
                if (captureDate == null && size > header.size) {
                    val requestSize = minOf(size, STA_DIRECT_VIDEO_TAIL_BYTES.toLong()).toInt()
                    val tail = readStaDirectPartialInternal(
                        handle = handle,
                        offset = (size - requestSize).coerceAtLeast(0L),
                        maxSize = requestSize,
                    )
                    tailBytes = tail?.size ?: 0
                    captureDate = tail?.let(::staDirectVideoCaptureDate)
                }
                thumbnail = largestEmbeddedJpeg(header)
                staDirectMetadataDiagnostics.putIfAbsent(
                    "video",
                    ("direct VIDEO handle=0x%08X header=%dB tail=%dB date=%s thumbnail=%dB").format(
                        handle,
                        header.size,
                        tailBytes,
                        captureDate ?: "<none>",
                        thumbnail?.size ?: 0,
                    ),
                )
            }
        }
        val dateStem = captureDate?.filter(Char::isDigit)?.take(14)
        val fileName = originalFileName?.takeIf { original ->
            original.substringAfterLast('.', missingDelimiterValue = "")
                .equals(extension.removePrefix("."), ignoreCase = true)
        } ?: buildString {
            append("ZTransfer_")
            if (!dateStem.isNullOrEmpty()) append(dateStem).append('_')
            append("%08X".format(handle))
            append(extension)
        }
        return StaDirectObjectHeader(
            file = FileInfo(
                handle = handle,
                size = size,
                fileName = fileName,
                captureDate = captureDate,
                photoObjectStamp = staPreviewDeleteCatalogStamp(epoch),
            ),
            thumbnail = thumbnail,
            successful = true,
        )
    }

    /** Reuses a retained session prefix and asks the camera only for the still-missing suffix. */
    private fun readStaDirectPrefixInternal(handle: Int, targetBytes: Int): ByteArray? {
        if (targetBytes <= 0) return null
        val retained = staDirectRecentHeaders[handle]
        if (retained != null && retained.size >= targetBytes) return retained
        val offset = retained?.size ?: 0
        val missing = targetBytes - offset
        val chunk = readStaDirectPartialInternal(handle, offset.toLong(), missing) ?: return null
        return if (retained == null) chunk else retained + chunk
    }

    private data class StaDirectExifResult(
        val captureDate: String?,
        val thumbnail: ByteArray?,
        val error: String?,
    )

    private fun parseStaDirectExif(bytes: ByteArray, isRaw: Boolean): StaDirectExifResult {
        var temp: File? = null
        return try {
            val exif = if (isRaw) {
                File.createTempFile("sta_direct_", ".nef", context.cacheDir).also {
                    temp = it
                    it.writeBytes(bytes)
                }.let(::ExifInterface)
            } else {
                ExifInterface(ByteArrayInputStream(bytes))
            }
            val captureDate = staDirectCaptureDate(
                sequenceOf(
                    ExifInterface.TAG_DATETIME_ORIGINAL,
                    ExifInterface.TAG_DATETIME_DIGITIZED,
                    ExifInterface.TAG_DATETIME,
                ).mapNotNull(exif::getAttribute).firstOrNull(String::isNotBlank),
            )
            StaDirectExifResult(
                captureDate = captureDate,
                // A bounded RAW prefix may advertise a thumbnail outside the available bytes.
                // An empty EXIF result must not mask the later bounded preview read.
                thumbnail = if (exif.hasThumbnail()) {
                    exif.thumbnailBytes?.takeIf { it.isNotEmpty() }
                } else {
                    null
                },
                error = null,
            )
        } catch (error: Exception) {
            StaDirectExifResult(null, null, error.javaClass.simpleName)
        } finally {
            temp?.delete()
        }
    }

    /** Must be called inside a camera transaction. */
    private fun readStaDirectPartialInternal(
        handle: Int,
        offset: Long,
        maxSize: Int,
        thumbnailDiagnostic: Boolean = false,
    ): ByteArray? {
        if (maxSize <= 0) return null
        sendCmd(
            PtpConstants.NK_GET_PARTIAL_OBJECT_EX,
            handle,
            (offset and 0xFFFFFFFFL).toInt(),
            (offset ushr 32).toInt(),
            maxSize,
            0,
        )
        val (response, data) = recvRespWithPayload()
        if (ThumbnailDiagnostics.enabled && thumbnailDiagnostic &&
            (response != PtpConstants.RESPONSE_OK || (data?.size ?: 0) != maxSize)
        ) {
            ThumbnailDiagnostics.note(
                "camera handle=0x%08X path=sta-direct-partial range=%d+%d response=0x%04X bytes=%d".format(
                    handle, offset, maxSize, response, data?.size ?: 0,
                ),
                failure = response != PtpConstants.RESPONSE_OK || data == null || data.isEmpty(),
            )
        }
        return data?.takeIf { response == PtpConstants.RESPONSE_OK && it.isNotEmpty() }
    }

    /** Must be called inside a camera transaction; reads only an MPF-indexed secondary JPEG. */
    private fun readStaDirectJpegMpfPreviewInternal(handle: Int): ByteArray? {
        if (staDirectJpegMpfPreviews[handle].isNullOrEmpty()) {
            cacheStaDirectObjectHeader(
                handle,
                readStaDirectObjectHeaderInternal(handle, requireJpegPreviewIndex = true),
            )
        }
        val references = staDirectJpegMpfPreviews[handle].orEmpty()
        if (references.isEmpty()) {
            if (PhotoGenerationProbe.enabled) {
                PhotoGenerationProbe.note(
                    "STA-PREVIEW",
                    "MPF handle=0x%08X candidates=<none>".format(handle),
                )
            }
            return null
        }

        for (reference in references) {
            val startedAt = SystemClock.elapsedRealtime()
            val bytes = readStaDirectPartialInternal(
                handle = handle,
                offset = reference.offset,
                maxSize = reference.length,
            )
            val isCompleteJpeg = bytes?.let {
                it.size == reference.length && it.size >= 4 &&
                    it[0] == 0xFF.toByte() && it[1] == 0xD8.toByte() &&
                    it[it.lastIndex - 1] == 0xFF.toByte() && it[it.lastIndex] == 0xD9.toByte()
            } ?: false
            val bounds = bytes?.takeIf { isCompleteJpeg }?.let { jpeg ->
                BitmapFactory.Options().also { options ->
                    options.inJustDecodeBounds = true
                    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
                }
            }
            val validPreview = bytes?.takeIf {
                isCompleteJpeg && (bounds?.outWidth ?: 0) > 0 && (bounds?.outHeight ?: 0) > 0
            }
            if (PhotoGenerationProbe.enabled) {
                PhotoGenerationProbe.note(
                    "STA-PREVIEW",
                    ("MPF handle=0x%08X type=0x%06X range=%d+%d bytes=%d jpeg=%s " +
                        "dimensions=%dx%d networkMs=%d").format(
                        handle,
                        reference.imageType,
                        reference.offset,
                        reference.length,
                        bytes?.size ?: 0,
                        isCompleteJpeg,
                        bounds?.outWidth ?: 0,
                        bounds?.outHeight ?: 0,
                        SystemClock.elapsedRealtime() - startedAt,
                    ),
                )
            }
            if (validPreview != null) return validPreview
        }
        return null
    }

    /** One bounded MPF preview per JPG; absence/oversize/invalid JPEG keeps the EXIF thumbnail. */
    private fun readStaDirectJpegThumbnailInternal(handle: Int): ByteArray? {
        val cached = staDirectThumbnails[handle]
        if (handle in staDirectJpegThumbnailChecked && cached != null) return cached
        val startedAt = SystemClock.elapsedRealtime()
        // Complete only the 128 KiB header/index, not the primary JPEG image stream.
        val header = readStaDirectObjectHeaderInternal(handle, requireJpegPreviewIndex = true)
        cacheStaDirectObjectHeader(handle, header)
        val fallback = header.thumbnail ?: cached
        val fallbackEdge = jpegThumbnailLongEdge(fallback)
        val reference = if (fallbackEdge < STA_JPEG_THUMBNAIL_EDGE) {
            selectStaJpegThumbnailPreview(staDirectJpegMpfPreviews[handle].orEmpty())
        } else null
        var readBytes = 0
        var reason = if (fallbackEdge >= STA_JPEG_THUMBNAIL_EDGE) "already-large" else "no-bounded-preview"
        val enhanced = reference?.let {
            val bytes = readStaDirectPartialInternal(handle, it.offset, it.length)
            readBytes = bytes?.size ?: 0
            if (bytes == null || bytes.size != it.length) {
                reason = "preview-read-incomplete"
                null
            } else {
                try {
                    createStaJpegThumbnail(bytes, fallbackEdge).also { result ->
                        reason = if (result != null) "enhanced" else "invalid-or-not-larger"
                    }
                } catch (error: Exception) {
                    reason = "decode-${error.javaClass.simpleName}"
                    null
                }
            }
        }
        val result = enhanced ?: fallback
        if (result != null) {
            rememberStaDirectThumbnail(handle, result)
            staDirectJpegThumbnailChecked += handle
            staDirectNoThumbnail.remove(handle)
        }
        if (PhotoGenerationProbe.enabled) {
            PhotoGenerationProbe.note(
                "STA-THUMB",
                "JPG handle=0x%08X source=%s reason=%s originalEdge=%d outputEdge=%d previewBytes=%d totalMs=%d".format(
                    handle, if (enhanced != null) "mpf" else "exif", reason, fallbackEdge,
                    jpegThumbnailLongEdge(result), readBytes, SystemClock.elapsedRealtime() - startedAt,
                ),
            )
        }
        return result
    }

    /** Must be called inside a camera transaction; used by visible cells and sequential batch loading. */
    private fun readStaDirectRawThumbnailInternal(file: FileInfo): ByteArray? {
        fun readReference(reference: NefPreviewReference, source: String): ByteArray? {
            val bytes = readStaDirectPartialInternal(
                handle = file.handle,
                offset = reference.offset,
                maxSize = reference.length,
                thumbnailDiagnostic = true,
            )
            val result = bytes?.takeIf { candidate ->
                candidate.size >= 2 &&
                    candidate[0] == 0xFF.toByte() &&
                    candidate[1] == 0xD8.toByte()
            }
            if (ThumbnailDiagnostics.enabled) {
                val hasEoi = bytes != null && bytes.size >= 2 &&
                    bytes[bytes.lastIndex - 1] == 0xFF.toByte() && bytes.last() == 0xD9.toByte()
                ThumbnailDiagnostics.note(
                    "camera handle=0x%08X path=sta-direct-raw source=%s range=%d+%d bytes=%d soi=%s eoi=%s".format(
                        file.handle, source, reference.offset, reference.length, bytes?.size ?: 0,
                        result != null, hasEoi,
                    ),
                    // A padded reference or a short read can still contain a decodable JPEG.
                    failure = result == null,
                )
            }
            return result
        }

        // Parser order is largest-first for full-screen preview; the grid should transfer the
        // smallest available embedded JPEG to minimize camera IO and decode work.
        staDirectRawPreviews[file.handle]?.lastOrNull()?.let { reference ->
            val cachedResult = readReference(reference, "cached-index")
            if (PhotoGenerationProbe.enabled) {
                PhotoGenerationProbe.note(
                    "STA-THUMB",
                    "RAW handle=0x%08X source=cached range=%d+%d requiredPrefix=%d thumbnail=%dB"
                        .format(
                            file.handle,
                            reference.offset,
                            reference.length,
                            reference.offset + reference.length,
                            cachedResult?.size ?: 0,
                        ),
                )
            }
            return cachedResult
        }

        // After one NEF establishes the embedded grid-JPEG offset, later files from the same
        // camera/session can skip the unused TIFF prefix. The bounded margin absorbs normal JPEG
        // size variation; a missing SOI/EOI simply falls through to the proven prefix parser.
        staDirectRawThumbnailHint?.let { hint ->
            val available = file.size - hint.offset
            val plan = if (hint.offset >= 0L) {
                staDirectRawThumbnailProbePlan(available, hint.length)
            } else {
                null
            }
            if (plan != null) {
                var chunk = readStaDirectPartialInternal(
                    handle = file.handle,
                    offset = hint.offset,
                    maxSize = plan.initialBytes,
                    thumbnailDiagnostic = true,
                )
                val probeSteps = ArrayList<Int>(2)
                if (chunk != null) probeSteps += chunk.size
                var localReference = chunk?.let(::largestEmbeddedJpegRange)
                if (chunk != null && localReference == null &&
                    chunk.size < plan.maximumBytes
                ) {
                    val tail = readStaDirectPartialInternal(
                        handle = file.handle,
                        offset = hint.offset + chunk.size,
                        maxSize = plan.maximumBytes - chunk.size,
                        thumbnailDiagnostic = true,
                    )
                    if (tail != null) {
                        chunk += tail
                        probeSteps += chunk.size
                        localReference = largestEmbeddedJpegRange(chunk)
                    }
                }
                if (chunk != null && localReference != null) {
                    val result = chunk.copyOfRange(
                        localReference.offset.toInt(),
                        localReference.offset.toInt() + localReference.length,
                    )
                    val absoluteReference = NefPreviewReference(
                        offset = hint.offset + localReference.offset,
                        length = localReference.length,
                    )
                    staDirectRawThumbnailHint = absoluteReference
                    staDirectRawPreviews[file.handle] = listOf(absoluteReference)
                    if (ThumbnailDiagnostics.enabled) {
                        ThumbnailDiagnostics.note(
                            "camera handle=0x%08X path=sta-direct-raw source=hint range=%d+%d probeSteps=%s bytes=%d".format(
                                file.handle, absoluteReference.offset, absoluteReference.length,
                                probeSteps.joinToString(","), result.size,
                            ),
                        )
                    }
                    if (PhotoGenerationProbe.enabled) {
                        PhotoGenerationProbe.note(
                            "STA-THUMB",
                            ("RAW handle=0x%08X source=hint probeSteps=%s range=%d+%d " +
                                "thumbnail=%dB").format(
                                file.handle,
                                probeSteps.joinToString(","),
                                absoluteReference.offset,
                                    absoluteReference.length,
                                    result.size,
                                ),
                        )
                    }
                    return result
                }
                if (ThumbnailDiagnostics.enabled) {
                    ThumbnailDiagnostics.note(
                        "camera handle=0x%08X path=sta-direct-raw source=hint range=%d+%d probeSteps=%s result=not-found fallback=prefix".format(
                            file.handle, hint.offset, hint.length, probeSteps.joinToString(","),
                        ),
                    )
                }
            }
        }

        val maximumProbeBytes = minOf(
            file.size,
            STA_DIRECT_RAW_PROBE_PREFIX_BYTES.last().toLong(),
        ).toInt()
        if (maximumProbeBytes <= 0) {
            if (ThumbnailDiagnostics.enabled) {
                ThumbnailDiagnostics.note(
                    "camera handle=0x%08X path=sta-direct-raw source=prefix fileBytes=%d result=empty-file".format(
                        file.handle, file.size,
                    ),
                    failure = true,
                )
            }
            return null
        }

        // Allocate only the current step. Most Z30 NEFs expose the preview index inside 256 KiB;
        // reserving the full 16 MiB cap for every visible cell causes avoidable GC pauses.
        val cachedPrefix = staDirectRecentHeaders[file.handle]
        val reusedPrefixBytes = minOf(cachedPrefix?.size ?: 0, maximumProbeBytes)
        var accumulated = ByteArray(
            maxOf(
                minOf(STA_DIRECT_RAW_PROBE_PREFIX_BYTES.first(), maximumProbeBytes),
                reusedPrefixBytes,
            ),
        )
        cachedPrefix?.copyInto(accumulated, endIndex = reusedPrefixBytes)
        var loadedBytes = reusedPrefixBytes
        val probeSteps = ArrayList<Int>()
        var discoveredReference: NefPreviewReference? = null
        var discoveredReferences: List<NefPreviewReference> = emptyList()
        var previewReferenceFound = false
        var source = "none"
        var result: ByteArray? = null

        for (configuredTarget in STA_DIRECT_RAW_PROBE_PREFIX_BYTES) {
            val target = minOf(configuredTarget, maximumProbeBytes)
            if (accumulated.size < target) accumulated = accumulated.copyOf(target)
            val missing = target - loadedBytes
            if (missing > 0) {
                val chunk = readStaDirectPartialInternal(
                    handle = file.handle,
                    offset = loadedBytes.toLong(),
                    maxSize = missing,
                    thumbnailDiagnostic = true,
                ) ?: break
                val accepted = minOf(chunk.size, maximumProbeBytes - loadedBytes)
                chunk.copyInto(
                    destination = accumulated,
                    destinationOffset = loadedBytes,
                    endIndex = accepted,
                )
                loadedBytes += accepted
            }
            rememberStaDirectPrefix(file.handle, accumulated, loadedBytes)

            probeSteps += loadedBytes

            val indexedReferences = parseNefHeaderMetadata(
                bytes = accumulated,
                validLength = loadedBytes,
            ).previews
            val indexedReference = indexedReferences.lastOrNull()
            if (indexedReference != null) {
                previewReferenceFound = true
                val indexedResult = readReference(indexedReference, "ifd")
                if (indexedResult != null) {
                    discoveredReference = indexedReference
                    discoveredReferences = indexedReferences
                    source = "ifd"
                    result = indexedResult
                    break
                }
            }

            val scannedReference = largestEmbeddedJpegRange(accumulated, loadedBytes)
            if (scannedReference != null) {
                previewReferenceFound = true
                discoveredReference = scannedReference
                discoveredReferences = listOf(scannedReference)
                source = "scan"
                result = accumulated.copyOfRange(
                    scannedReference.offset.toInt(),
                    scannedReference.offset.toInt() + scannedReference.length,
                )
                break
            }
            if (loadedBytes >= maximumProbeBytes || loadedBytes < target) break
        }

        if (discoveredReferences.isNotEmpty()) {
            staDirectRawPreviews[file.handle] = discoveredReferences
            if (source == "ifd") staDirectRawIndexedPreviews += file.handle
        }
        if (result != null && discoveredReference != null) {
            staDirectRawThumbnailHint = discoveredReference
        }
        // Repeating the exact same fully-read bounded prefix cannot reveal a different preview.
        // Cache only that deterministic miss; a short read, rejected command, or referenced JPEG
        // fetch failure remains retryable so transient transport trouble never becomes "no thumb".
        if (result == null && !previewReferenceFound && loadedBytes >= maximumProbeBytes) {
            staDirectNoThumbnail += file.handle
        }
        if (ThumbnailDiagnostics.enabled) {
            ThumbnailDiagnostics.note(
                "camera handle=0x%08X path=sta-direct-raw source=%s probeSteps=%s limit=%d referenced=%s range=%s bytes=%d negativeCache=%s".format(
                    file.handle, source, probeSteps.joinToString(","), maximumProbeBytes,
                    previewReferenceFound,
                    discoveredReference?.let { "${it.offset}+${it.length}" } ?: "none",
                    result?.size ?: 0, file.handle in staDirectNoThumbnail,
                ),
                failure = result == null,
            )
        }
        if (PhotoGenerationProbe.enabled) {
            val reference = discoveredReference
            PhotoGenerationProbe.note(
                "STA-THUMB",
                ("RAW handle=0x%08X source=%s probeSteps=%s candidates=%s range=%s " +
                    "requiredPrefix=%s thumbnail=%dB").format(
                        file.handle,
                        source,
                        probeSteps.joinToString(","),
                        discoveredReferences.take(4).joinToString(",") {
                            "${it.offset}+${it.length}"
                        }.ifEmpty { "<none>" },
                        reference?.let { "${it.offset}+${it.length}" } ?: "<none>",
                        reference?.let { (it.offset + it.length).toString() } ?: "<none>",
                        result?.size ?: 0,
                    ),
            )
        }
        return result
    }

    /** Must be called inside a camera transaction; selects the smallest indexed RAW preview that is FHD. */
    private fun readStaDirectRawPreviewInternal(file: FileInfo): ByteArray? {
        fun readReference(reference: NefPreviewReference): ByteArray? =
            readStaDirectPartialInternal(
                handle = file.handle,
                offset = reference.offset,
                maxSize = reference.length,
            )?.takeIf { bytes ->
                bytes.size == reference.length &&
                    bytes.size >= 4 &&
                    bytes[0] == 0xFF.toByte() &&
                    bytes[1] == 0xD8.toByte() &&
                    bytes[bytes.lastIndex - 1] == 0xFF.toByte() &&
                    bytes[bytes.lastIndex] == 0xD9.toByte()
            }

        fun readIndexedPreview(
            references: List<NefPreviewReference>,
            source: String,
            probeSteps: List<Int> = emptyList(),
        ): ByteArray? {
            if (references.isEmpty()) return null
            // Nikon NEFs commonly index both an approximately 1620x1080 display JPEG and a much
            // larger embedded JPEG. Length order alone used to select the largest one, making the
            // Z30 transfer 2-3 MiB even though the smaller entry already satisfies FHD preview.
            // Try plausible display previews from smallest to largest, validate their dimensions,
            // and only advance when the candidate is genuinely below the preview requirement.
            val ordered = references.distinct().sortedBy(NefPreviewReference::length)
            val plausible = ordered.filter { it.length >= STA_DIRECT_RAW_FHD_MIN_BYTES }
                .ifEmpty { ordered }
            var largestValid: ByteArray? = null
            var largestDimensions = 0 to 0
            val startedAt = SystemClock.elapsedRealtime()
            for (reference in plausible) {
                val bytes = readReference(reference) ?: continue
                val bounds = BitmapFactory.Options().also { options ->
                    options.inJustDecodeBounds = true
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue
                largestValid = bytes
                largestDimensions = bounds.outWidth to bounds.outHeight
                val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
                if (longEdge >= STA_DIRECT_RAW_FHD_MIN_LONG_EDGE) {
                    if (PhotoGenerationProbe.enabled) {
                        PhotoGenerationProbe.note(
                            "STA-PREVIEW",
                            ("RAW handle=0x%08X source=%s probeSteps=%s candidates=%s " +
                                "selected=%d+%d dimensions=%dx%d bytes=%d networkMs=%d").format(
                                    file.handle,
                                    source,
                                    probeSteps.joinToString(",").ifEmpty { "<cached>" },
                                    references.take(4).joinToString(",") {
                                        "${it.offset}+${it.length}"
                                    },
                                    reference.offset,
                                    reference.length,
                                    bounds.outWidth,
                                    bounds.outHeight,
                                    bytes.size,
                                    SystemClock.elapsedRealtime() - startedAt,
                                ),
                        )
                    }
                    return bytes
                }
            }
            val fallback = largestValid ?: return null
            if (PhotoGenerationProbe.enabled) {
                PhotoGenerationProbe.note(
                    "STA-PREVIEW",
                    ("RAW handle=0x%08X source=%s candidates=%s fallbackDimensions=%dx%d " +
                        "bytes=%d networkMs=%d").format(
                            file.handle,
                            source,
                            references.take(4).joinToString(",") {
                                "${it.offset}+${it.length}"
                            },
                            largestDimensions.first,
                            largestDimensions.second,
                            fallback.size,
                            SystemClock.elapsedRealtime() - startedAt,
                        ),
                )
            }
            return fallback
        }

        // References parsed from the TIFF IFD describe all embedded previews and are sorted
        // largest-first. A grid scan may cache only the first small JPEG, so it is intentionally
        // not trusted here unless it was backed by the IFD index.
        if (file.handle in staDirectRawIndexedPreviews) {
            staDirectRawPreviews[file.handle]?.let { references ->
                readIndexedPreview(references, "indexed-cache")?.let { return it }
            }
        }

        val maximumProbeBytes = minOf(
            file.size,
            STA_DIRECT_RAW_PROBE_PREFIX_BYTES.last().toLong(),
        ).toInt()
        if (maximumProbeBytes <= 0) return null

        val cachedPrefix = staDirectRecentHeaders[file.handle]
        val reusedPrefixBytes = minOf(cachedPrefix?.size ?: 0, maximumProbeBytes)
        var accumulated = ByteArray(
            maxOf(
                minOf(STA_DIRECT_RAW_PROBE_PREFIX_BYTES.first(), maximumProbeBytes),
                reusedPrefixBytes,
            ),
        )
        cachedPrefix?.copyInto(accumulated, endIndex = reusedPrefixBytes)
        var loadedBytes = reusedPrefixBytes
        val probeSteps = ArrayList<Int>()
        var bestScanned: NefPreviewReference? = null

        for (configuredTarget in STA_DIRECT_RAW_PROBE_PREFIX_BYTES) {
            val target = minOf(configuredTarget, maximumProbeBytes)
            if (accumulated.size < target) accumulated = accumulated.copyOf(target)
            val missing = target - loadedBytes
            if (missing > 0) {
                val chunk = readStaDirectPartialInternal(
                    handle = file.handle,
                    offset = loadedBytes.toLong(),
                    maxSize = missing,
                ) ?: break
                val accepted = minOf(chunk.size, maximumProbeBytes - loadedBytes)
                chunk.copyInto(accumulated, destinationOffset = loadedBytes, endIndex = accepted)
                loadedBytes += accepted
            }
            rememberStaDirectPrefix(file.handle, accumulated, loadedBytes)
            probeSteps += loadedBytes

            val indexed = parseNefHeaderMetadata(accumulated, loadedBytes).previews
            if (indexed.isNotEmpty()) {
                staDirectRawPreviews[file.handle] = indexed
                staDirectRawIndexedPreviews += file.handle
                readIndexedPreview(indexed, "ifd", probeSteps)?.let { return it }
            }

            largestEmbeddedJpegRange(accumulated, loadedBytes)?.let { candidate ->
                val previous = bestScanned
                if (previous == null || candidate.length > previous.length) {
                    bestScanned = candidate
                }
            }
            if (loadedBytes >= maximumProbeBytes || loadedBytes < target) break
        }

        val reference = bestScanned ?: return null
        val end = reference.offset + reference.length
        if (end > loadedBytes) return null
        val result = accumulated.copyOfRange(reference.offset.toInt(), end.toInt())
        if (PhotoGenerationProbe.enabled) {
            PhotoGenerationProbe.note(
                "STA-PREVIEW",
                "RAW handle=0x%08X source=scan probeSteps=%s range=%d+%d bytes=%d".format(
                    file.handle,
                    probeSteps.joinToString(","),
                    reference.offset,
                    reference.length,
                    result.size,
                ),
            )
        }
        return result
    }

    /** Must be called inside a camera transaction; never reads the full video. */
    private fun readStaDirectVideoThumbnailInternal(file: FileInfo): ByteArray? {
        val requestSize = minOf(
            file.size,
            STA_DIRECT_VIDEO_THUMBNAIL_PREFIX_BYTES.toLong(),
        ).toInt()
        val bytes = readStaDirectPartialInternal(file.handle, 0L, requestSize) ?: return null
        val embedded = largestEmbeddedJpeg(bytes)
        val result = embedded ?: extractVideoFrame(bytes, file.extension)
        // The same bounded prefix and decoder would produce the same miss on every recomposition.
        // A null partial read returned above and remains retryable; only a completed probe is cached.
        if (result == null && bytes.size == requestSize) staDirectNoThumbnail += file.handle
        if (PhotoGenerationProbe.enabled) {
            PhotoGenerationProbe.note(
                "STA-THUMB",
                "VIDEO handle=0x%08X prefix=%dB embedded=%dB thumbnail=%dB".format(
                    file.handle,
                    bytes.size,
                    embedded?.size ?: 0,
                    result?.size ?: 0,
                ),
            )
        }
        return result
    }

    private fun extractVideoFrame(bytes: ByteArray, extension: String): ByteArray? {
        val temp = File.createTempFile("sta_video_", extension, context.cacheDir)
        val retriever = MediaMetadataRetriever()
        return try {
            temp.writeBytes(bytes)
            retriever.setDataSource(temp.absolutePath)
            val bitmap = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            try {
                ByteArrayOutputStream().use { output ->
                    if (bitmap.compress(Bitmap.CompressFormat.JPEG, 86, output)) {
                        output.toByteArray()
                    } else {
                        null
                    }
                }
            } finally {
                bitmap.recycle()
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
            temp.delete()
        }
    }

    /**
     * 双卡 ObjectInfo 流式归并。每组 handle 已按各自卡内的新到旧排列；这里只为每张卡
     * 保留一个已读取的 head，用其真实 captureDate 选择全机下一条。因此不会先扫完一张卡，
     * 也不需要把全部 ObjectInfo 读完才显示。每个 handle 仍只请求一次，批次之间释放相机
     * 通道，保持原有列表发布和让路边界。
     */
    suspend fun streamMergedFileInfo(
        newestFirstHandlesByStorage: List<List<Int>>,
        batchSize: Int = 20,
        fastFirstBatch: Boolean = false,
        nextBatchSize: (() -> Int)? = null,
        onBatch: suspend (List<FileInfo>, Int, Int) -> Unit,
        stopAfterBatch: () -> Boolean = { false },
    ): Boolean = withContext(Dispatchers.IO) {
        require(batchSize > 0) { "batchSize must be positive" }
        val groups = newestFirstHandlesByStorage.filter { it.isNotEmpty() }
        if (groups.isEmpty()) return@withContext true

        val loadContext = coroutineContext
        val total = groups.sumOf { it.size }
        val cursors = IntArray(groups.size)
        val heads = MutableList<FileInfo?>(groups.size) { null }
        var completed = 0
        var allObjectInfoSucceeded = true

        while (completed < total) {
            val currentBatchSize = fileScanBatchSize(completed,
                if (allObjectInfoSucceeded) nextBatchSize?.invoke() ?: batchSize else batchSize, fastFirstBatch)
            // 首张也必须先取得各卡的 head，才能保持跨卡时间顺序。
            val requestBudget = if (fastFirstBatch && completed < 4)
                maxOf(groups.size, currentBatchSize + groups.size - 1) else currentBatchSize
            val requestedHandles = ArrayList<Int>(currentBatchSize)
            val observedFiles = ArrayList<FileInfo>(currentBatchSize)
            val probeStartedAtMs = if (FileOrderProbe.enabled) SystemClock.elapsedRealtime() else 0L
            val completedBeforeBatch = completed

            var objectInfoRequests = 0
            val output = ioGate.withBackgroundThumbnail { buildList {
                while (size < currentBatchSize && completed < total) {
                    groups.indices.forEach { groupIndex ->
                        if (heads[groupIndex] != null) return@forEach
                        val handles = groups[groupIndex]
                        while (cursors[groupIndex] < handles.size) {
                            if (objectInfoRequests >= requestBudget) return@forEach
                            loadContext.ensureActive()
                            val handle = handles[cursors[groupIndex]++]
                            objectInfoRequests++
                            requestedHandles += handle
                            val result = getObjectInfoInternal(handle)
                            val file = result.file
                            if (!result.successful) allObjectInfoSucceeded = false
                            if (file == null) {
                                completed++
                            } else {
                                observedFiles += file
                                heads[groupIndex] = file
                                break
                            }
                        }
                    }

                    // 还有一张卡的下一个文件尚未读到时，不能拿其它卡的旧 head 先输出，
                    // 否则跨卡顺序失去依据。请求预算用完就先释放锁，下批补齐 head。
                    val hasUnresolvedGroup = groups.indices.any { groupIndex ->
                        heads[groupIndex] == null &&
                            cursors[groupIndex] < groups[groupIndex].size
                    }
                    if (hasUnresolvedGroup) break

                    val selected = selectNewestFileHeadIndex(heads) ?: break
                    add(checkNotNull(heads[selected]))
                    heads[selected] = null
                    completed++
                }
                completed += takeBackupCopyHeads(this, heads)
            } }

            if (FileOrderProbe.enabled && requestedHandles.isNotEmpty()) {
                FileOrderProbe.recordObjectInfoBatch(
                    requestedHandles = requestedHandles,
                    files = observedFiles,
                    elapsedMs = SystemClock.elapsedRealtime() - probeStartedAtMs,
                )
            }
            if (output.isNotEmpty()) {
                onBatch(output, completed, total)
                if (stopAfterBatch()) break
            } else if (completed == completedBeforeBatch && requestedHandles.isEmpty()) {
                error("Merged ObjectInfo scan made no progress")
            }
        }
        allObjectInfoSucceeded
    }

    internal data class ObjectInfoResult(
        val file: FileInfo?,
        /** false 只表示 PTP/载荷失败；成功返回的文件夹等非媒体对象仍为 true。 */
        val successful: Boolean,
        val responseCode: Int? = null,
    )

    internal fun getObjectInfoInternal(handle: Int, strict: Boolean = false): ObjectInfoResult {
        val epoch = photoDeleteEpoch.get()
        sendCmd(PtpConstants.GET_OBJECT_INFO, handle)
        val (respCode, data) = recvRespWithPayload(strictTransaction = strict)
        if (strict && respCode != PtpConstants.RESPONSE_OK && data != null) {
            throw java.io.IOException("Unexpected GetObjectInfo error payload")
        }
        if (respCode != PtpConstants.RESPONSE_OK || data == null || data.size < 53) {
            return ObjectInfoResult(null, false, respCode)
        }

        val storageId = data.getIntLE(0)
        val format = data.getUShortLE(4)
        // 关联对象（0x3001 = 文件夹）不是文件，一律不收录：常见机型的全量枚举可能不含它，
        // 但换卡/目录滚动时相机新建文件夹会带 ObjectAdded 事件，实时新增路径必须拦住，
        // 否则列表会冒出一个 0 字节的"100NIKON"条目。
        if (format == 0x3001) return ObjectInfoResult(null, true)
        // PTP ObjectInfo 的大小字段是 32 位无符号；>4GB 的对象（长视频）相机报 0xFFFFFFFF（未知）。
        val size = data.getIntLE(8).toLong() and 0xFFFFFFFFL
        val ext = PtpConstants.getExt(format)

        val cacheIdentity = parseObjectCacheIdentity(handle, ext, data)

        // AP/USB 的 ProtectionStatus(偏移 6,u16) 与文件同载荷,解析零额外流量；STA 跳过。
        //（ObjectInfo 里还有两组刻意不用的字段:SequenceNumber(48)——机型可能恒填 0、
        // 语义不统一,连拍检测走"文件编号 + 秒级时间戳"的自有算法(computeBurstHandles);
        // ImagePixWidth/Height(26/30)——竖拍存的也是传感器原生横向像素,方向只在
        // EXIF Orientation 里且依赖机内"自动旋转图像"设置,判不出构图。）
        // Nikon STA does not provide a trustworthy protection field. The direct STA path
        // normally avoids ObjectInfo entirely, but this guard also covers capability fallbacks
        // and metadata validation without affecting AP/USB behavior.
        val isProtected = !staSession && data.getUShortLE(6) != 0

        return ObjectInfoResult(
            file = FileInfo(
                handle = handle,
                size = size,
                fileName = cacheIdentity.fileName,
                captureDate = cacheIdentity.captureDate,
                isProtected = isProtected,
                storageIds = if (storageId == 0 || storageId == -1) emptySet() else setOf(storageId),
                photoObjectStamp = if (cacheIdentity.complete && supportsPreviewPhotoDeletion()) {
                    PhotoObjectStamp(metadataSessionIdentity, epoch, storageId, data.getIntLE(38), format)
                } else null,
            ),
            successful = cacheIdentity.complete,
            responseCode = respCode,
        )
    }

    data class DownloadProgress(
        val downloaded: Long,
        val total: Long,
        val bytesPerSecond: Long,
    )

    /** 查询 >4GB 文件的真实大小；仅由下载事务在相机通道保护内调用。 */
    private fun getObjectSizeInternal(handle: Int): Long? {
        sendCmd(PtpConstants.NK_GET_OBJECT_SIZE, handle)
        val (respCode, data) = recvRespWithPayload()
        if (respCode != PtpConstants.RESPONSE_OK || data == null || data.size < 8) {
            log { "GetObjectSize failed: resp=0x${respCode.toString(16)}" }
            return null
        }
        val size = data.getLongLE(0)
        log { "GetObjectSize handle=$handle size=$size" }
        return if (size > 0) size else null
    }

    /** 单文件下载完成后的统计；速度由保存层按同一端到端时间范围计算。 */
    data class DownloadStats(
        val bytes: Long,
        /** 本次实际从相机读取的字节数，不包含续传前已经存在的部分。 */
        val transferredBytes: Long,
        /** 本文件进入协议下载流程的单调时钟时间戳（包含块间让路时间）。 */
        val startedAtElapsedMs: Long,
        /** Fresh downloads retain a bounded JPEG prefix so export can parse camera EXIF directly. */
        val headerPrefix: ByteArray? = null,
    )

    /**
     * 下载文件到 [output]。[totalSize] 为 ObjectInfo 中的文件大小（0/SIZE_UNKNOWN=未知）；
     * [resumeOffset] 非零时从该偏移续传（调用方须已把 output 定位到该偏移）。
     * [preferHighThroughputAtStart] 在首个文件数据命令前仅取值一次，之后页面切换不会改变当前文件。
     * [captureHeader] 在新文件传输时保留有限的文件头，供效果图导出复用；不会额外发起相机请求。
     * [onBytesReceived] 在每段数据写入 [output] 前同步观察收到的字节；观察器异常会终止本文件。
     *
     * 照片不续传：AP/USB 用 GetObject，STA 用一次 GetPartialObjectEx 请求整个范围；
     * 两者都使用固定缓冲的 pump 流式写盘，不将整张照片放进内存。
     * 只有 [videoTransfer] 使用循环分块及 [resumeOffset]，块间可供交互命令插入。
     * 视频请求续传却无法分块时返回 [ResumeUnavailableException]，不得向已定位的流写入全量文件。
     */
    suspend fun downloadToFile(
        handle: Int,
        output: OutputStream,
        onProgress: ((DownloadProgress) -> Unit)? = null,
        resumeOffset: Long = 0L,
        totalSize: Long = 0L,
        preferHighThroughputAtStart: () -> Boolean = { false },
        captureHeader: Boolean = false,
        videoTransfer: Boolean = false,
        onBytesReceived: ((ByteArray, Int, Int) -> Unit)? = null,
    ): Result<DownloadStats> = ioGate.withDownloadActivity {
        withContext(Dispatchers.IO) {
            val scope = this
            if (!videoTransfer && resumeOffset != 0L) return@withContext Result.failure(ResumeUnavailableException())
            var totalDownloaded = resumeOffset
            // Only photos capture metadata; they always start at zero. Videos never allocate it.
            val headerCapture = if (captureHeader && !videoTransfer) {
                ByteArrayOutputStream(EXIF_HEADER_CAPTURE_BYTES)
            } else {
                null
            }
            // 从任务真正进入协议层开始计时；相机准备、分块事务、写入，以及分块之间为
            // FHD / EXIF 让路的时间都属于用户实际等待时间，实时速度必须使用这条时间线。
            val startTime = android.os.SystemClock.elapsedRealtime()
            var lastProgressTime = startTime
            // USB files can finish between two UI samples. This only publishes already-read
            // byte counters more often; it does not add PTP requests or change chunk sizes.
            val progressIntervalMs = if (connectionType == CameraConnectionType.USB) 100L else 200L

            fun buildStats(): DownloadStats {
                return DownloadStats(
                    bytes = totalDownloaded,
                    transferredBytes = transferredBytesThisAttempt(totalDownloaded, resumeOffset),
                    startedAtElapsedMs = startTime,
                    headerPrefix = headerCapture?.toByteArray()?.takeIf { it.isNotEmpty() },
                )
            }

            fun progressSnapshot(total: Long, now: Long) =
                DownloadProgress(
                    downloaded = totalDownloaded,
                    total = total,
                    bytesPerSecond = endToEndBytesPerSecond(
                        transferredBytes = transferredBytesThisAttempt(totalDownloaded, resumeOffset),
                        elapsedMs = now - startTime,
                    ),
                )

            fun emitProgress(total: Long, force: Boolean = false) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (force || now - lastProgressTime >= progressIntervalMs) {
                    onProgress?.invoke(progressSnapshot(total, now))
                    lastProgressTime = now
                }
            }
            fun writeChunk(bytes: ByteArray, offset: Int, count: Int) {
                onBytesReceived?.invoke(bytes, offset, count)
                try {
                    output.write(bytes, offset, count)
                } catch (e: java.io.IOException) {
                    throw OutputWriteException(
                        context.getString(R.string.error_write_file, e.message),
                        e,
                    )
                }
                headerCapture?.let { capture ->
                    val remaining = EXIF_HEADER_CAPTURE_BYTES - capture.size()
                    if (remaining > 0) {
                        capture.write(bytes, offset, minOf(count, remaining))
                    }
                }
            }
            fun incomplete(got: Long, want: Long) =
                Result.failure<DownloadStats>(Exception(context.getString(R.string.error_incomplete_data, got, want)))
            fun failed(respCode: Int) =
                Result.failure<DownloadStats>(Exception(
                    context.getString(R.string.error_transfer_failed_reason, PtpConstants.translateResponse(context, respCode))))

            // 读取一个完整的 PTP 数据相位（直到并【消费掉】CMD_RESPONSE），data 段经 output 写出。
            // 返回 (响应码, 本相位写出的字节数, START_DATA 声明的长度或 -1)。
            // 循环到 CMD_RESPONSE 为止——END_DATA 只当作最后一个 data 包，响应包必被读走，
            // 不再遗留污染下一事务。本地写盘失败抛 OutputWriteException（由外层归为单文件失败）。
            fun pump(progressTotalHint: Long): Triple<Int, Long, Long> {
                usbPtp?.let { usb ->
                    val total = if (progressTotalHint > 0) progressTotalHint else 0L
                    val result = usb.receiveDataTo(
                        expectedTransactionId = tid,
                        onDataStart = { emitProgress(total, force = true) },
                    ) { bytes, offset, count ->
                        scope.ensureActive()
                        writeChunk(bytes, offset, count)
                        totalDownloaded += count
                        emitProgress(total)
                    }
                    return Triple(result.responseCode, result.written, result.expected)
                }

                var expected = -1L
                var written = 0L
                while (true) {
                    scope.ensureActive()
                    val packet = cmdReader.readPacketRaw(cmdInput!!)
                    val buf = packet.buffer
                    val len = packet.payloadLen
                    when (packet.type) {
                        PtpConstants.CMD_RESPONSE ->
                            return Triple(if (len >= 2) buf.getUShortLE(0) else 0, written, expected)
                        PtpConstants.START_DATA_PACKET -> {
                            expected = when {
                                len >= 12 -> buf.getLongLE(4)
                                len >= 8 -> buf.getIntLE(4).toLong() and 0xFFFFFFFFL
                                else -> 0L
                            }
                            val total = if (progressTotalHint > 0) progressTotalHint else expected
                            emitProgress(total, force = true)
                        }
                        PtpConstants.DATA_PACKET, PtpConstants.END_DATA_PACKET -> {
                            if (len > 4) {
                                writeChunk(buf, 4, len - 4)
                                written += len - 4
                                totalDownloaded += len - 4
                                val total = if (progressTotalHint > 0) progressTotalHint else expected
                                emitProgress(total)
                            }
                        }
                        PtpConstants.PING -> sendPong(cmdOutput)
                    }
                }
            }

            // 事务异常共用：发 Cancel 请求相机停发 → 收紧超时排空在途数据 → 保住连接或兜底断开。
            suspend fun abortActiveTransaction() {
                if (usbPtp != null) {
                    // An aborted transaction may stop in the middle of a single USB data container.
                    // The next 12 bytes are therefore not guaranteed to be a container header;
                    // closing is the only safe way to avoid reusing a desynchronised PTP stream.
                    closeQuietly()
                    return
                }
                try {
                    withContext(NonCancellable) {
                        sendCancel()
                        cmdSocket?.soTimeout = CANCEL_DRAIN_TIMEOUT_MS
                        if (drainCmdResponse(CANCEL_DRAIN_BUDGET)) {
                            cmdSocket?.soTimeout = SO_TIMEOUT_MS
                        } else {
                            log { "DL_ABORT drain budget exceeded, closing" }
                            closeQuietly()
                        }
                    }
                } catch (_: Exception) {
                    closeQuietly()
                }
            }

            // 一个完整下载事务的安全边界。任何异常若发生在数据相位内，都必须仍持有
            // 通道锁完成 Cancel/排空；否则下一条 FHD/EXIF 可能读到上一事务遗留的数据包。
            suspend fun <T> transferTransaction(block: suspend () -> T): T =
                ioGate.withTransferSlice {
                    try {
                        block()
                    } catch (e: Exception) {
                        abortActiveTransaction()
                        throw e
                    }
                }

            try {
                // 对 >4GB 文件（ObjectInfo 报 SIZE_UNKNOWN）用 GetObjectSize 取真实 64 位大小。
                var effectiveSize = totalSize
                if (totalSize == PtpConstants.SIZE_UNKNOWN || totalSize <= 0L) {
                    transferTransaction { getObjectSizeInternal(handle) }?.takeIf { it > 0 }?.let {
                        effectiveSize = it
                        log { "DL_SIZE resolved: $totalSize -> $it via GetObjectSize" }
                    }
                }
                val sizeKnown = effectiveSize > 0L && effectiveSize != PtpConstants.SIZE_UNKNOWN
                val preferHighThroughput = preferHighThroughputAtStart()
                // 浏览时 Wi-Fi 保持小分块让路；USB 及传输页可见时的 Wi-Fi 使用高吞吐策略。
                // 此处已经冻结本文件快照，页面切换不会中途换道。
                val usePartial = shouldUsePartialObjectDownload(
                    partialObjectSupported = partialObjectSupported,
                    effectiveSize = effectiveSize,
                    resumeOffset = resumeOffset,
                    isUsbConnection = usbPtp != null,
                    preferHighThroughput = preferHighThroughput,
                    forcePartial = staDirectObjectReadValidated,
                    videoTransfer = videoTransfer,
                )

                fun noteStaDownload(message: String) {
                    if (staDirectObjectReadValidated && PhotoGenerationProbe.enabled) {
                        PhotoGenerationProbe.note("STA-DL", message)
                    }
                }
                noteStaDownload(
                    "begin handle=0x%08X size=%d resume=%d partial=%s throughput=%s".format(
                        handle,
                        effectiveSize,
                        resumeOffset,
                        usePartial,
                        preferHighThroughput,
                    ),
                )

                // 请求了续传却走不了分块：全量只能从 0 填，会写坏已定位的流。拒绝，让调用方重下。
                if (resumeOffset > 0 && !usePartial) {
                    return@withContext Result.failure(ResumeUnavailableException())
                }

                if (usePartial) {
                    // ===== 分块路径 =====
                    var offset = resumeOffset
                    var first = true
                    var fellBack = false
                    val chunkSize = downloadChunkSize(
                        effectiveSize = effectiveSize,
                        isUsbConnection = usbPtp != null,
                        preferHighThroughput = preferHighThroughput,
                        videoTransfer = videoTransfer,
                    )
                    if (!videoTransfer && effectiveSize > Int.MAX_VALUE) {
                        return@withContext Result.failure(java.io.IOException("Photo exceeds single-request size limit"))
                    }
                    while (offset < effectiveSize) {
                        scope.ensureActive()
                        val reqSize = minOf(chunkSize, effectiveSize - offset).toInt()
                        log { "DL_CHUNK offset=$offset size=$reqSize" }
                        val (resp, got, chunkExpected) = transferTransaction {
                            sendCmd(PtpConstants.NK_GET_PARTIAL_OBJECT_EX, handle,
                                (offset and 0xFFFFFFFFL).toInt(),
                                (offset ushr 32).toInt(), reqSize, 0)
                            pump(effectiveSize)
                        }
                        log { "DL_CHUNK_RESP resp=0x${resp.toString(16)} got=$got" }

                        if (resp != PtpConstants.RESPONSE_OK) {
                            noteStaDownload(
                                "partial failed handle=0x%08X offset=%d response=0x%04X got=%d".format(
                                    handle,
                                    offset,
                                    resp,
                                    got,
                                ),
                            )
                            // 只有相机明确表示不支持操作码，且流仍在 0，才能安全回退全量。
                            // 设备忙等瞬时错误直接失败，绝不把当前文件降级成不可插队的整传。
                            if (first && got == 0L && resumeOffset == 0L &&
                                resp == PtpConstants.OPERATION_NOT_SUPPORTED
                            ) {
                                partialObjectSupported = false
                                fellBack = true
                                log { "DL_PARTIAL unsupported, full fallback" }
                                break
                            }
                            return@withContext failed(resp)
                        }
                        partialObjectSupported = true
                        // 逐块校验：声明长度与实收不符 = 短读，立即失败（不吞不跳）。
                        if (chunkExpected > 0 && got != chunkExpected) return@withContext incomplete(got, chunkExpected)
                        // OK 但零字节：相机不再推进，避免死循环。
                        if (got == 0L) return@withContext incomplete(totalDownloaded, effectiveSize)
                        // 按【实收字节】推进，而非请求量——短读也不会跳过未收到的区间。
                        offset += got
                        if (!videoTransfer && offset != effectiveSize) return@withContext incomplete(offset, effectiveSize)
                        first = false
                    }
                    if (!fellBack) {
                        // 全文件完整性：分块模式的最终防线（此前只有逐块校验）。
                        if (totalDownloaded != effectiveSize) return@withContext incomplete(totalDownloaded, effectiveSize)
                        noteStaDownload(
                            "complete handle=0x%08X bytes=%d".format(handle, totalDownloaded),
                        )
                        return@withContext Result.success(buildStats())
                    }
                    // fellBack：resumeOffset 必为 0，totalDownloaded 仍为 0，落入下方全量路径。
                }

                // ===== 全量路径（仅 resumeOffset==0：全新下载 或 分块不支持回退）=====
                val (resp, _, expected) = transferTransaction {
                    sendCmd(PtpConstants.GET_OBJECT, handle)
                    pump(if (sizeKnown) effectiveSize else 0L)
                }
                log { "DL_FULL resp=0x${resp.toString(16)} total=$totalDownloaded" }
                noteStaDownload(
                    "unexpected full-object handle=0x%08X response=0x%04X bytes=%d".format(
                        handle,
                        resp,
                        totalDownloaded,
                    ),
                )
                if (resp != PtpConstants.RESPONSE_OK) return@withContext failed(resp)
                // Also check ObjectInfo/GetObjectSize: a short data phase can declare its own
                // short length correctly. Unknown sizes remain valid for streaming transfers.
                mismatchedFullObjectSize(totalDownloaded, expected, effectiveSize)?.let {
                    return@withContext incomplete(totalDownloaded, it)
                }
                Result.success(buildStats())
            } catch (e: CancellationException) {
                // 数据相位内的取消已由 transferTransaction 在持锁状态排空；块间取消没有
                // 在途协议数据，直接传播即可。
                throw e
            } catch (e: Exception) {
                if (staDirectObjectReadValidated && PhotoGenerationProbe.enabled) {
                    PhotoGenerationProbe.note(
                        "STA-DL",
                        "exception handle=0x%08X type=%s message=%s".format(
                            handle,
                            e.javaClass.simpleName,
                            e.message.orEmpty(),
                        ),
                    )
                }
                Result.failure(e)
            }
        }
    }

    /**
     * 关闭会话与连接。为 suspend 并纳入相机事务调度器 + IO 线程：
     * - 避免在主线程发起 socket 写导致 NetworkOnMainThreadException；
     * - 与进行中的命令/下载互斥，消除并发读写同一 socket 的竞态；
     * - 用 NonCancellable 保证即使调用方作用域已取消也能完成清理。
     */
    suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        // Close the submission gate before enqueueing the close command. An admitted transaction
        // remains the only business operation allowed to finish; its own transfer/command cleanup
        // keeps the PTP stream aligned before this close transaction takes the next slot.
        ioGate.beginShutdown()
        withCameraTransaction(
            CameraRequestKind.INTERACTIVE,
            "CLOSE_SESSION",
            true,
        ) {
            // 仅在会话确实打开时才发送 CloseSession，否则握手中途失败时会空等响应。
            if (sessionOpen) {
                try {
                    sendCmd(PtpConstants.CLOSE_SESSION)
                    recvResp()
                } catch (_: Exception) {}
            }
            closeQuietly()
        }
    }

    /**
     * Cancels an unpublished STA candidate without competing with its handshake reader.
     * Initial pairing runs before the normal transaction gate owns the command channel, so
     * sending CloseSession here could read the same PacketReader from two threads at once.
     */
    internal suspend fun abortStaConnectionAttempt() = withContext(NonCancellable + Dispatchers.IO) {
        ioGate.beginShutdown("STA connection attempt cancelled")
        closeQuietly()
    }

    private fun closeQuietly() {
        sessionOpen = false
        invalidatePhotoDeleteTargets()
        pictureControlProtocol = null
        try { usbPtp?.close() } catch (_: Exception) {}
        usbPtp = null
        connectedUsbManager = null
        connectedUsbDevice = null
        try { cmdInput?.close() } catch (_: Exception) {}
        try { cmdSocket?.close() } catch (_: Exception) {}
        try { evtInput?.close() } catch (_: Exception) {}
        try { evtSocket?.close() } catch (_: Exception) {}
        evtThread?.interrupt()
        evtThread = null
        ptpIpEventChannel.close()
    }

    /**
     * 临时修改命令通道读超时，返回原值。只允许在相机事务中调用的
     * 协议序列使用，避免其它事务观察到临时超时值。
     */
    internal fun setCommandReadTimeout(timeoutMs: Int): Int {
        usbPtp?.let {
            val previous = it.readTimeoutMs
            it.readTimeoutMs = timeoutMs.coerceAtLeast(1)
            return previous
        }
        val socket = cmdSocket ?: throw java.io.EOFException(context.getString(R.string.connection_lost))
        val previous = socket.soTimeout
        socket.soTimeout = timeoutMs.coerceAtLeast(1)
        return previous
    }

    /** 恢复 [setCommandReadTimeout] 保存的超时；连接已关闭时由调用方忽略异常。 */
    internal fun restoreCommandReadTimeout(timeoutMs: Int) {
        usbPtp?.let {
            it.readTimeoutMs = timeoutMs.coerceAtLeast(1)
            return
        }
        cmdSocket?.soTimeout = timeoutMs
    }

    /**
     * 命令包读取超时后不得继续复用该 PTP/IP 流：PacketReader 可能已读了
     * 半个包，迟到响应也会被下一事务误认。调用方必须处于相机事务中。
     */
    internal fun abortProtocolTransport() {
        closeQuietly()
    }

    /**
     * Keeps the Nikon PC/STA ordering. Storage access alone does not prove pairing: the camera
     * can expose photos while its new-profile wizard is still waiting for the host.
     */
    internal suspend fun initializeStaBrowsingSession(
        allowPairing: Boolean,
        exploreAlbumAccess: Boolean,
        forceProfilePairing: Boolean,
        verifyPairingCompletion: Boolean,
        cleanupConfirmation: StaPairingConfirmation?,
        onConnectingStarted: (() -> Unit)?,
        onPairingStarted: (() -> Unit)?,
        allowInlinePairingRecovery: Boolean = false,
    ) {
        coroutineContext.ensureActive()
        sendCmd(NIKON_COMPATIBILITY_INIT)
        val (compatibilityResponse, _) = recvRespWithPayload()
        staDiagnosticLines += "GetEventEx(0x941C)=${hexResponse(compatibilityResponse)}"
        if (compatibilityResponse != PtpConstants.RESPONSE_OK) {
            throw StaResponseException(
                compatibilityResponse,
                "Nikon STA initialization failed: 0x${compatibilityResponse.toString(16)}",
            )
        }

        // Some bodies restrict album reads while Live View is active. Finish only our own
        // failed probe cleanup, after Nikon's compatibility init and before probing storage.
        if (cleanupConfirmation != null) {
            finishStaPairingLiveViewCleanup(cleanupConfirmation) { staDiagnosticLines += it }
        }

        sendCmd(PtpConstants.GET_STORAGE_IDS)
        val (storageResponse, storageData) = recvRespWithPayload()
        staStorageProbeReached = true
        val initialStorageIds = parseUInt32Array(storageData)
        staDiagnosticLines +=
            "GetStorageIDs=${hexResponse(storageResponse)} ids=${formatStorageIds(initialStorageIds)}"
        val pairingMarker = hasCompletedStaPairing()
        val trustedPairingMarker = hasTrustedStaPairing()
        staDiagnosticLines +=
            "pairing marker=$pairingMarker trusted=$trustedPairingMarker " +
                "force=$forceProfilePairing verify=$verifyPairingCompletion"
        if (shouldForceStaProfilePairing(
                storageResponse = storageResponse,
                forceProfilePairing = forceProfilePairing,
                allowPairing = allowPairing,
                protocolPairingMarkerExists = pairingMarker,
            ) && !verifyPairingCompletion
        ) {
            // Z30 exposes full storage temporarily while the computer profile wizard is still
            // waiting for host pairing. Finish that one-time pairing first; otherwise the camera
            // never saves/completes the reusable profile and this apparent album success only
            // tests the pre-pairing loophole again.
            staDiagnosticLines += "state=FORCED_PROFILE_PAIRING"
            pairingRequiredForSession = true
            onPairingStarted?.invoke()
            throw PairingCompletedException(completeInitialPairing())
        }
        // A pairing reconnect must not take the StorageIDs shortcut. DeviceInfo is already part
        // of the normal STA exploration below. Its exact pairing-only operation set is an
        // explicit negative indication; an ordinary capability list is not pairing success.
        if (verifyPairingCompletion &&
            hasUsableStaAlbumStorage(storageResponse, initialStorageIds) &&
            !exploreAlbumAccess
        ) {
            staDiagnosticLines += "state=PAIRING_VERIFICATION_REQUIRES_ALBUM_PROBE"
            throw PairingNotConfirmedException()
        }
        // A paired WTU session may expose a real StorageID while GetObjectHandles still contains
        // only the upload queue. During exploration, StorageIDs alone are therefore not proof of
        // full-card browsing; continue through handle and application-mode probes.
        if (hasUsableStaAlbumStorage(storageResponse, initialStorageIds) &&
            !exploreAlbumAccess
        ) {
            onConnectingStarted?.invoke()
            prefetchedStorageIds = initialStorageIds
            staAlbumAccessValidated = true
            staDiagnosticLines += "result=FULL_ALBUM_BASELINE"
            return
        }

        sendCmd(PtpConstants.GET_DEVICE_INFO)
        val (deviceInfoResponse, deviceInfoData) = recvRespWithPayload()
        val operations = if (
            deviceInfoResponse == PtpConstants.RESPONSE_OK && deviceInfoData != null
        ) {
            runCatching { cacheDeviceInfo(deviceInfoData).operations }.getOrDefault(emptySet())
        } else {
            emptySet()
        }
        staDiagnosticLines +=
            "GetDeviceInfo=${hexResponse(deviceInfoResponse)} operations=${operations.size} " +
                "model=${cachedDeviceInfo?.model.orEmpty()} firmware=${cachedDeviceInfo?.deviceVersion.orEmpty()}"
        if (verifyPairingCompletion &&
            (deviceInfoResponse != PtpConstants.RESPONSE_OK ||
                deviceInfoData == null || operations.isEmpty())
        ) {
            // A failed read is not evidence that an existing pairing was revoked. Keep the
            // stored identity/markers; this attempt still cannot activate an album session.
            staDiagnosticLines += "state=PAIRING_NOT_CONFIRMED reason=device-info-unavailable"
            throw PairingNotConfirmedException(
                if (deviceInfoResponse != PtpConstants.RESPONSE_OK) StaResponseException(
                    deviceInfoResponse,
                    "Nikon STA device info failed: 0x${deviceInfoResponse.toString(16)}",
                ) else null,
            )
        }
        if (isStaPairingOnlyOperationSet(operations)) {
            pairingRequiredForSession = true
            if (allowPairing || verifyPairingCompletion) {
                // Explicit pairing-only capability invalidates stale trust even when it was
                // previously v2. Otherwise recovery could reuse it and skip the fresh frame gate.
                coroutineContext.ensureActive()
                invalidateStaPairingMarkers()
            }
            if (verifyPairingCompletion) {
                staDiagnosticLines += "state=PAIRING_NOT_CONFIRMED"
                if (allowInlinePairingRecovery) {
                    // Z30 closes its network if StartLiveView is sent while this explicit
                    // pairing-only state is active. Repair on the still-healthy connection.
                    staDiagnosticLines += "pairing recovery=INLINE no monitor request before exchange"
                    onPairingStarted?.invoke()
                    throw PairingCompletedException(completeInitialPairing(), isRecovery = true)
                }
                throw PairingNotConfirmedException(pairingOnly = true)
            }
            if (allowPairing) {
                staDiagnosticLines += "state=PAIRING_REQUIRED"
                onPairingStarted?.invoke()
                throw PairingCompletedException(completeInitialPairing())
            }
        }
        // No explicit pairing-only restriction was found. This is only progress reporting;
        // fresh pairing still needs a real remote frame before activation or persistence.
        onConnectingStarted?.invoke()

        // Some paired/newer Nikon bodies expose application-mode switching. Probe it only on the
        // explicit STA compatibility path; AP and the normal successful STA album path never execute
        // these commands. A failed probe restores mode 0 before the transport is closed.
        if (exploreAlbumAccess) {
            if (hasUsableStaAlbumStorage(storageResponse, initialStorageIds) &&
                validateStaObjectAccess("baseline", initialStorageIds)
            ) {
                prefetchedStorageIds = initialStorageIds
                staAlbumAccessValidated = true
                staDiagnosticLines += if (staDirectObjectReadValidated) {
                    "result=FULL_ALBUM_DIRECT_OBJECT_READ"
                } else {
                    "result=FULL_ALBUM_OBJECTINFO_VALIDATED"
                }
                return
            }

            sendCmd(NIKON_CHANGE_APPLICATION_MODE, 1)
            val applicationModeResponse = recvResp()
            staDiagnosticLines +=
                "ChangeApplicationMode(1)=${hexResponse(applicationModeResponse)}"
            if (applicationModeResponse == PtpConstants.RESPONSE_OK) {
                sendCmd(NIKON_COMPATIBILITY_INIT)
                val (modeCompatibilityResponse, _) = recvRespWithPayload()
                staDiagnosticLines +=
                    "mode:GetEventEx=${hexResponse(modeCompatibilityResponse)}"

                sendCmd(PtpConstants.GET_STORAGE_IDS)
                val (modeStorageResponse, modeStorageData) = recvRespWithPayload()
                val modeStorageIds = parseUInt32Array(modeStorageData)
                staDiagnosticLines +=
                    "mode:GetStorageIDs=${hexResponse(modeStorageResponse)} " +
                        "ids=${formatStorageIds(modeStorageIds)}"
                if (hasUsableStaAlbumStorage(modeStorageResponse, modeStorageIds) &&
                    validateStaObjectAccess("application-mode", modeStorageIds)
                ) {
                    prefetchedStorageIds = modeStorageIds
                    staAlbumAccessValidated = true
                    staDiagnosticLines += "result=FULL_ALBUM_APPLICATION_MODE"
                    return
                }

                // Best-effort rollback: this probe must not leave the camera in remote mode when
                // it did not unlock album access.
                runCatching {
                    sendCmd(NIKON_CHANGE_APPLICATION_MODE, 0)
                    val rollbackResponse = recvResp()
                    staDiagnosticLines +=
                        "ChangeApplicationMode(0)=${hexResponse(rollbackResponse)}"
                }
            }
        }
        staDiagnosticLines += "result=FULL_ALBUM_UNAVAILABLE"
        throw StaResponseException(
            storageResponse,
            if (staEmptyObjectListObserved && !staObjectHandlesObserved) {
                context.getString(R.string.sta_camera_no_media)
            } else {
                "STA album access unavailable (${hexResponse(storageResponse)})"
            },
        )
    }

    /** Validates full-card browsing with bounded samples; one AccessDenied rejects the route. */
    private fun validateStaObjectAccess(label: String, storageIds: List<Int>): Boolean {
        sendCmd(PtpConstants.GET_OBJECT_HANDLES, -1, -1, 0)
        // A full-card handle list can arrive over several seconds on a slow link. Preserve the
        // normal idle timeout while allowing useful data to progress within a bounded total.
        val (handlesResponse, handlesData) = recvRespWithPayload(handshakeTimeoutMs = STA_HANDLE_LIST_TIMEOUT_MS)
        val handles = parseUInt32Array(handlesData)
        staObjectHandlesObserved = staObjectHandlesObserved || handles.isNotEmpty()
        staEmptyObjectListObserved = staEmptyObjectListObserved ||
            (handlesResponse == PtpConstants.RESPONSE_OK &&
                handlesData?.size == 4 && handlesData.getIntLE(0) == 0)
        staDiagnosticLines +=
            "$label:GetObjectHandles(*)=${hexResponse(handlesResponse)} count=${handles.size}"
        if (handlesResponse != PtpConstants.RESPONSE_OK || handles.isEmpty()) return false

        val sampleIndexes = listOf(0, handles.lastIndex / 2, handles.lastIndex).distinct()
        val responses = ArrayList<String>(sampleIndexes.size)
        var allAccessible = true
        for (index in sampleIndexes) {
            val handle = handles[index]
            sendCmd(PtpConstants.GET_OBJECT_INFO, handle)
            val (response, data) = recvRespWithPayload()
            val accessible = response == PtpConstants.RESPONSE_OK && (data?.size ?: 0) >= 53
            if (!accessible) allAccessible = false
            responses += "0x%08X:%s/%dB".format(
                handle,
                hexResponse(response),
                data?.size ?: 0,
            )
            // One failed sample already rejects this metadata route. Other samples cannot
            // change that result; go straight to the same bounded direct-read fallback.
            if (!accessible) break
        }
        staDiagnosticLines += "$label:GetObjectInfo samples=[${responses.joinToString(",")}]"
        if (!allAccessible) {
            // Metadata can be denied while size/partial reads remain available. Both must
            // succeed. GetThumb was diagnostic-only and never contributed to this decision.
            val handle = handles.first()
            sendCmd(PtpConstants.NK_GET_OBJECT_SIZE, handle)
            val (sizeResponse, sizeData) = recvRespWithPayload()
            staDiagnosticLines += "$label:GetObjectSize=${hexResponse(sizeResponse)} bytes=${sizeData?.size ?: 0}"
            val directSize = if (sizeResponse == PtpConstants.RESPONSE_OK &&
                sizeData != null && sizeData.size >= 8
            ) sizeData.getLongLE(0) else 0L
            // Partial bytes cannot validate this route without a usable size. The caller still
            // performs its existing application-mode fallback after this negative result.
            if (directSize <= 0L) return false

            sendCmd(PtpConstants.NK_GET_PARTIAL_OBJECT_EX, handle, 0, 0, STA_SAMPLE_BYTES, 0)
            val (partialResponse, partialData) = recvRespWithPayload()

            val head = partialData?.take(4)?.joinToString("") {
                "%02X".format(it.toInt() and 0xFF)
            }.orEmpty()
            staDiagnosticLines +=
                ("$label:direct-read handle=0x%08X " +
                    "size=%s/%dB partial=%s/%dB head=%s").format(
                        handle,
                        hexResponse(sizeResponse),
                        sizeData?.size ?: 0,
                        hexResponse(partialResponse),
                        partialData?.size ?: 0,
                        head,
                    )
            val directAccessible = partialResponse == PtpConstants.RESPONSE_OK &&
                partialData != null && partialData.isNotEmpty()
            if (directAccessible) {
                staDirectObjectReadValidated = true
                rememberValidatedStaObjectHandles(storageIds, handles)
                staDiagnosticLines += "$label:access=DIRECT_OBJECT_READ"
                return true
            }
        }
        if (allAccessible) rememberValidatedStaObjectHandles(storageIds, handles)
        return allAccessible
    }

    private fun rememberValidatedStaObjectHandles(storageIds: List<Int>, handles: List<Int>) {
        val usable = storageIds.filter { it != 0 && it != -1 }
        if (usable.size != 1) return
        val storageId = usable.single()
        val queryStorageId = if (storageId and 0xFFFF == 0) -1 else storageId
        prefetchedStaObjectHandles = PrefetchedStaObjectHandles(queryStorageId, handles)
    }

    /** ACK completes only the exchange; same-camera album and actual-frame checks prove access. */
    private suspend fun completeInitialPairing(): StaPairingConfirmation {
        coroutineContext.ensureActive()
        val cameraGuid = responderGuid ?: throw StaPairingConfirmationMissingException()
        try {
            sendCmd(PtpConstants.NK_PAIRING_QUERY)
            val (queryResponse, queryData) = recvRespWithPayload()
            staDiagnosticLines +=
                "pairing query=${hexResponse(queryResponse)} bytes=${queryData?.size ?: 0}"
            if (queryResponse != PtpConstants.RESPONSE_OK) {
                throw StaResponseException(
                    queryResponse,
                    "Nikon pairing query failed: 0x${queryResponse.toString(16)}",
                )
            }

            coroutineContext.ensureActive()
            sendCmd(PtpConstants.NK_PAIRING_RESULT, PtpConstants.RESPONSE_OK)
            val resultResponse = recvResp()
            val acknowledgedAt = SystemClock.elapsedRealtime()
            staDiagnosticLines += "pairing result=${hexResponse(resultResponse)}"
            if (resultResponse != PtpConstants.RESPONSE_OK) {
                throw StaResponseException(
                    resultResponse,
                    "Nikon pairing result failed: 0x${resultResponse.toString(16)}",
                )
            }
            coroutineContext.ensureActive()
            staDiagnosticLines += "pairing exchange=ACKNOWLEDGED atMs=$acknowledgedAt; same-camera verification required"
            // The caller throws PairingCompletedException, which closes only the sockets.
            // No stale-event drain, 0x4008 gate or CloseSession while Nikon restarts its service.
            return StaPairingConfirmation(cameraGuid, resultAcknowledgedAtMs = acknowledgedAt)
        } catch (error: Exception) {
            // A rejected or partially received exchange must not send another command on this
            // unpublished session. In particular, no CloseSession after an EOF/partial packet.
            abortProtocolTransport()
            throw error
        }
    }

    private suspend fun confirmPairingIfNeeded(verifyPairingCompletion: Boolean) {
        if (!verifyPairingCompletion) return
        val connectionContext = coroutineContext
        synchronized(staPairingStateLock) {
            // Check inside the reset lock: cancellation may happen while waiting for it.
            connectionContext.ensureActive()
            markStaPairingCompleted()
            pairingVerifiedForSession = true
        }
        staDiagnosticLines += "pairing=CONFIRMED_AFTER_RECONNECT"
    }

    /**
     * Only an explicit pairing-only capability set invalidates an existing marker. A temporary
     * read failure must preserve it. Clearing both generations in that explicit case allows the
     * bounded recovery to complete the normal pairing handshake.
     */
    private suspend fun invalidateStaPairingMarkers() {
        val cameraGuid = responderGuid ?: return
        val connectionContext = coroutineContext
        synchronized(staPairingStateLock) {
            connectionContext.ensureActive()
            context.applicationContext.getSharedPreferences(
                PTPIP_IDENTITY_PREFERENCES,
                Context.MODE_PRIVATE,
            )
                .edit()
                .remove("$STA_PAIRING_MARKER_PREFIX$cameraGuid")
                .remove("$STA_PAIRING_VERIFIED_MARKER_PREFIX$cameraGuid")
                .commit()
        }
        staDiagnosticLines += "pairing markers invalidated"
    }

    private fun persistentInitiatorId(preferenceKey: String = "initiator_id"): ByteArray {
        val preferences = context.applicationContext.getSharedPreferences(
            PTPIP_IDENTITY_PREFERENCES,
            Context.MODE_PRIVATE,
        )
        var id = preferences.getString(preferenceKey, null)
        if (id == null || !id.matches(Regex("[0-9a-f]{16}"))) {
            id = ByteArray(8)
                .also { java.security.SecureRandom().nextBytes(it) }
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            preferences.edit().putString(preferenceKey, id).commit()
        }
        return id.toByteArray(Charsets.US_ASCII)
    }

    private fun hasCompletedStaPairing(): Boolean = responderGuid?.let { cameraGuid ->
        val preferences = context.applicationContext.getSharedPreferences(
            PTPIP_IDENTITY_PREFERENCES,
            Context.MODE_PRIVATE,
        )
        preferences.getBoolean("$STA_PAIRING_MARKER_PREFIX$cameraGuid", false) ||
            preferences.getBoolean("$STA_PAIRING_VERIFIED_MARKER_PREFIX$cameraGuid", false)
    } ?: false

    private fun hasTrustedStaPairing(): Boolean = responderGuid?.let { cameraGuid ->
        context.applicationContext.getSharedPreferences(
            PTPIP_IDENTITY_PREFERENCES,
            Context.MODE_PRIVATE,
        ).getBoolean("$STA_PAIRING_VERIFIED_MARKER_PREFIX$cameraGuid", false)
    } ?: false

    private fun markStaPairingCompleted() {
        val cameraGuid = responderGuid ?: return
        context.applicationContext.getSharedPreferences(
            PTPIP_IDENTITY_PREFERENCES,
            Context.MODE_PRIVATE,
        )
            .edit()
            .putBoolean("$STA_PAIRING_MARKER_PREFIX$cameraGuid", true)
            .putBoolean("$STA_PAIRING_VERIFIED_MARKER_PREFIX$cameraGuid", true)
            .commit()
    }

    private fun hexResponse(response: Int): String =
        "0x%04X".format(response and 0xFFFF)

    private fun formatStorageIds(ids: List<Int>): String =
        "${ids.size}[${ids.joinToString(",") { "0x%08X".format(it) }}]"

    /** Safely parses a PTP AUINT32 without trusting a malformed count field. */
    private fun parseUInt32Array(data: ByteArray?): List<Int> {
        if (data == null || data.size < 4) return emptyList()
        val count = data.getIntLE(0)
        if (count < 0 || count > (data.size - 4) / 4) return emptyList()
        return List(count) { index -> data.getIntLE(4 + index * 4) }
    }

    /** Existing camera-hotspot InitCommandRequest; keep byte-for-byte behavior unchanged. */
    private fun makeInitReq(): ByteArray {
        val hostname = "NikonPTP"
        val nameBytes = hostname.toByteArray(Charsets.UTF_16LE) + byteArrayOf(0, 0)
        val guid = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val length = 8 + 16 + nameBytes.size + 2
        val pkt = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(length)
            putInt(PtpConstants.INIT_CMD_REQ)
            put(guid)
            put(nameBytes)
            putShort(1)
        }.array()
        return pkt
    }

    /** Nikon PC/STA mode needs a stable initiator and the standard 32-bit protocol version. */
    private fun makeStaInitReq(identity: StaInitiatorIdentity): ByteArray {
        val nameBytes = "ZTransfer".toByteArray(Charsets.UTF_16LE) + byteArrayOf(0, 0)
        val guid = persistentInitiatorId(
            when (identity) {
                StaInitiatorIdentity.PAIRED_COMPUTER -> "initiator_id"
                StaInitiatorIdentity.ALBUM_EXPLORER -> "sta_album_explorer_id"
            },
        )
        val length = 8 + 16 + nameBytes.size + 4
        val pkt = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(length)
            putInt(PtpConstants.INIT_CMD_REQ)
            put(guid)
            put(nameBytes)
            putInt(0x00010000)
        }.array()
        return pkt
    }

    internal fun sendCmd(code: Int, vararg params: Int) {
        if (code == PtpConstants.OPEN_SESSION || code == PtpConstants.CLOSE_SESSION) invalidatePhotoDeleteTargets()
        usbPtp?.let { usb ->
            usb.sendCommand(code, nextTid(), params)
            return
        }
        val paramCount = params.size.coerceAtMost(5)
        val pkt = ByteBuffer.allocate(18 + paramCount * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(18 + paramCount * 4)
            putInt(PtpConstants.CMD_REQUEST)
            putInt(1)
            putShort(code.toShort())
            putInt(nextTid())
            for (i in 0 until paramCount) {
                putInt(params[i])
            }
        }.array()
        cmdOutput?.write(pkt)
        cmdOutput?.flush()
    }

    /**
     * 带 data-out 数据阶段的命令（如 SetDevicePropValue）：CMD_REQUEST(dataPhase=2)
     * + Start-Data + End-Data（小载荷一包发完）。仅遥控实验（RemoteLab.kt）使用，
     * 正式传输路径没有 data-out 场景。
     */
    internal fun sendCmdWithData(code: Int, data: ByteArray, vararg params: Int) {
        val t = nextTid()
        usbPtp?.let { usb ->
            usb.sendCommand(code, t, params)
            usb.sendData(code, t, data)
            return
        }
        val paramCount = params.size.coerceAtMost(5)
        val pkt = ByteBuffer.allocate(18 + paramCount * 4 + 20 + 12 + data.size)
            .order(ByteOrder.LITTLE_ENDIAN).apply {
                // CMD_REQUEST，dataPhaseInfo=2（本事务带 data-out 阶段）
                putInt(18 + paramCount * 4)
                putInt(PtpConstants.CMD_REQUEST)
                putInt(2)
                putShort(code.toShort())
                putInt(t)
                for (i in 0 until paramCount) putInt(params[i])
                // Start-Data：TID + 总长（64 位）
                putInt(20)
                putInt(PtpConstants.START_DATA_PACKET)
                putInt(t)
                putLong(data.size.toLong())
                // End-Data：TID + 数据
                putInt(12 + data.size)
                putInt(PtpConstants.END_DATA_PACKET)
                putInt(t)
                put(data)
            }.array()
        cmdOutput?.write(pkt)
        cmdOutput?.flush()
    }

    /** 应答 PING。命令通道传 [cmdOutput]，事件通道传其自身输出流（各自独立，无并发冲突）。 */
    private fun sendPong(output: OutputStream?) {
        val pong = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(8)
            putInt(PtpConstants.PONG)
        }.array()
        output?.write(pong)
        output?.flush()
    }

    /** A heartbeat or slow packet fragment cannot renew a STA handshake response's budget. */
    private inline fun <T> withStaHandshakeReadDeadline(
        input: java.io.InputStream,
        socket: Socket,
        timeoutMs: Int = socket.soTimeout.coerceAtLeast(1),
        idleTimeoutMs: Int = timeoutMs,
        receive: (java.io.InputStream) -> T,
    ): T {
        if (!staHandshakeInProgress) return receive(input)
        val originalTimeout = socket.soTimeout
        val bounded = StaHandshakeDeadlineInput(input, timeoutMs,
            setReadTimeout = { socket.soTimeout = minOf(it, idleTimeoutMs.coerceAtLeast(1)) })
        try {
            return receive(bounded)
        } finally {
            runCatching { socket.soTimeout = originalTimeout }
        }
    }

    private inline fun <T> withStaResponseDeadline(
        handshakeTimeoutMs: Int? = null,
        receive: (java.io.InputStream) -> T,
    ): T {
        val input = cmdInput ?: throw java.io.EOFException("Command channel closed")
        if (!staHandshakeInProgress) return receive(input)
        val socket = cmdSocket ?: throw java.io.EOFException("Command channel closed")
        try {
            val idleTimeoutMs = socket.soTimeout.coerceAtLeast(1)
            return withStaHandshakeReadDeadline(
                input,
                socket,
                timeoutMs = handshakeTimeoutMs ?: idleTimeoutMs,
                idleTimeoutMs = idleTimeoutMs,
                receive = receive,
            )
        } catch (error: java.net.SocketTimeoutException) {
            staDiagnosticLines += "handshake response timed out; aborting transport"
            // A timeout may have consumed half a packet. Do not issue CloseSession on that stream.
            abortProtocolTransport()
            throw error
        }
    }

    /** 等待并返回响应码。中途丢弃的数据包（如 keepalive 的 GetStorageIds 数据段）用 raw 读，不逐包分配。 */
    private fun recvResp(): Int {
        usbPtp?.let { return it.receiveResponse(tid) }
        return withStaResponseDeadline { recvResp(it) }
    }

    private fun recvResp(input: java.io.InputStream): Int {
        while (true) {
            val packet = cmdReader.readPacketRaw(input)
            when (packet.type) {
                PtpConstants.CMD_RESPONSE ->
                    return if (packet.payloadLen >= 2) packet.buffer.getUShortLE(0) else 0
                PtpConstants.PING -> sendPong(cmdOutput)
            }
        }
    }

    internal fun recvRespWithPayload(
        handshakeTimeoutMs: Int? = null,
        strictTransaction: Boolean = false,
    ): Pair<Int, ByteArray?> {
        usbPtp?.let { return it.receiveResponseWithPayload(tid) }
        return withStaResponseDeadline(handshakeTimeoutMs) { recvRespWithPayload(it, tid.takeIf { strictTransaction }) }
    }

    private fun recvRespWithPayload(input: java.io.InputStream, expectedTid: Int? = null): Pair<Int, ByteArray?> {
        // 用 ByteArrayOutputStream 累积多包数据，避免 responseData + data 的 O(n²) 复制。
        var buffer: java.io.ByteArrayOutputStream? = null
        while (true) {
            val packet = cmdReader.readPacket(input)
            when (packet.type) {
                PtpConstants.CMD_RESPONSE -> {
                    val data = packet.payload
                    if (expectedTid != null && (data == null || data.size < 6 || data.getIntLE(2) != expectedTid)) {
                        throw java.io.IOException("Mismatched PTP response transaction")
                    }
                    val respCode = data?.getUShortLE(0) ?: 0
                    return respCode to buffer?.toByteArray()
                }
                PtpConstants.DATA_PACKET, PtpConstants.END_DATA_PACKET -> {
                    val p = packet.payload
                    if (expectedTid != null && (p == null || p.size < 4 || p.getIntLE(0) != expectedTid)) {
                        throw java.io.IOException("Mismatched PTP data transaction")
                    }
                    if (p != null && p.size > 4) {
                        val out = buffer ?: java.io.ByteArrayOutputStream().also { buffer = it }
                        out.write(p, 4, p.size - 4)
                    }
                }
                PtpConstants.PING -> sendPong(cmdOutput)
            }
        }
    }

    private fun drainCmdResponse() {
        // 读取并丢弃直到本次传输的 CMD_RESPONSE。成功路径此时只剩 CMD_RESPONSE；
        // 用 raw 读避免逐包分配。
        while (true) {
            val packet = cmdReader.readPacketRaw(cmdInput!!)
            if (packet.type == PtpConstants.CMD_RESPONSE) return
            if (packet.type == PtpConstants.PING) sendPong(cmdOutput)
        }
    }

    /**
     * 带预算的排空（取消路径专用）：读取并丢弃直到 CMD_RESPONSE，返回 true；
     * 累计排空超过 [maxBytes] 仍没等到响应（机型不理会 Cancel、还在发整个文件）返回 false。
     */
    private fun drainCmdResponse(maxBytes: Long): Boolean {
        var drained = 0L
        while (drained <= maxBytes) {
            val packet = cmdReader.readPacketRaw(cmdInput!!)
            when (packet.type) {
                PtpConstants.CMD_RESPONSE -> return true
                PtpConstants.PING -> sendPong(cmdOutput)
                else -> drained += packet.payloadLen
            }
        }
        return false
    }

    /** PTP/IP Cancel 包：请求相机中止当前事务（[tid] 为最后发出的事务号）的数据阶段。 */
    private fun sendCancel() {
        val pkt = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(12)
            putInt(PtpConstants.CANCEL)
            putInt(tid)
        }.array()
        cmdOutput?.write(pkt)
        cmdOutput?.flush()
    }

    /** 读取小端无符号 16 位，返回 0..65535，避免高位错误码 (0xAxxx) 被符号扩展。 */
    private fun ByteArray.getUShortLE(offset: Int): Int {
        return (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun ByteArray.getIntLE(offset: Int): Int {
        return (this[offset].toInt() and 0xFF) or
                ((this[offset + 1].toInt() and 0xFF) shl 8) or
                ((this[offset + 2].toInt() and 0xFF) shl 16) or
                ((this[offset + 3].toInt() and 0xFF) shl 24)
    }

    private fun ByteArray.getLongLE(offset: Int): Long {
        return (getIntLE(offset).toLong() and 0xFFFFFFFFL) or (getIntLE(offset + 4).toLong() shl 32)
    }
}
