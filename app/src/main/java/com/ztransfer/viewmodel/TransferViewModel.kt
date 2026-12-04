package com.ztransfer.viewmodel


import com.ztransfer.effects.effectivePhotoEffectModules
import com.ztransfer.effects.PhotoEffectModule
import com.ztransfer.effects.ALL_PHOTO_EFFECT_MODULES
import com.ztransfer.effects.restorePhotoEffectModules
import com.ztransfer.effects.showsPhotoEffect
import com.ztransfer.grain.PhotoGrainSettings
import com.ztransfer.grain.PhotoGrainStyle
import com.ztransfer.grain.PhotoGrainPreferences
import com.ztransfer.grain.normalizedPhotoGrainIntensities

import com.ztransfer.util.HistogramMode

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ztransfer.AppLocale
import com.ztransfer.BuildConfig
import com.ztransfer.R
import com.ztransfer.diagnostics.PhotoGenerationProbe
import com.ztransfer.diagnostics.TransferFingerprint
import com.ztransfer.diagnostics.FingerprintResult
import com.ztransfer.effects.FAVORITE_FRAME_EFFECTS_PREFERENCE_KEY
import com.ztransfer.effects.FAVORITE_PHOTO_FILTERS_PREFERENCE_KEY
import com.ztransfer.effects.PHOTO_FILTER_INTENSITIES_PREFERENCE_KEY
import com.ztransfer.effects.PHOTO_FILTER_ADJUSTMENTS_PREFERENCE_KEY
import com.ztransfer.effects.PHOTO_FILTER_APPLIED_ADJUSTMENTS_PREFERENCE_KEY
import com.ztransfer.effects.decodePhotoFilterAdjustments
import com.ztransfer.effects.encodePhotoFilterAdjustments
import com.ztransfer.effects.photoFilterAdjustmentsFor
import com.ztransfer.effects.FavoriteFrameWatermarkEffect
import com.ztransfer.effects.FavoritePhotoFilter
import com.ztransfer.effects.decodeFavoriteFrameEffects
import com.ztransfer.effects.restoreSharedPhotoFilterFavorites
import com.ztransfer.effects.decodePhotoFilterIntensities
import com.ztransfer.effects.encodeFavoriteFrameEffects
import com.ztransfer.effects.encodeFavoritePhotoFilters
import com.ztransfer.effects.encodePhotoFilterIntensities
import com.ztransfer.frame.requiresCameraMetadata
import com.ztransfer.frame.boundedForQueue
import com.ztransfer.frame.PhotoFrameDestination
import com.ztransfer.frame.FramePlace
import com.ztransfer.frame.PhotoFrameExporter
import com.ztransfer.frame.PhotoFrameLocationResolver
import com.ztransfer.frame.PhotoFrameMetadata
import com.ztransfer.frame.PhotoFrameMetadataSettings
import com.ztransfer.frame.PhotoFramePreset
import com.ztransfer.frame.PhotoFrameWatermark
import com.ztransfer.frame.PhotoFrameWatermarkColor
import com.ztransfer.frame.PhotoFrameWatermarkContent
import com.ztransfer.frame.PhotoFrameWatermarkEffect
import com.ztransfer.frame.PhotoFrameWatermarkFont
import com.ztransfer.frame.PhotoFrameWatermarkPosition
import com.ztransfer.frame.DEFAULT_PHOTO_FRAME_WATERMARK_OPACITY_PERCENT
import com.ztransfer.frame.DEFAULT_PHOTO_FRAME_WATERMARK_SIZE_PERCENT
import com.ztransfer.frame.PHOTO_FRAME_OUTPUT_DIRECTORY
import com.ztransfer.frame.PHOTO_FRAME_PART_PREFIX
import com.ztransfer.frame.hasFrameFor
import com.ztransfer.frame.withAllowedFramePlace
import com.ztransfer.frame.isCurrentPhotoFrameTempName
import com.ztransfer.frame.isPhotoFrameOutputName
import com.ztransfer.frame.isShortPhotoFrameOutputName
import com.ztransfer.frame.isPhotoPlacement
import com.ztransfer.frame.isSupportedPhotoFrameSourceExtension
import com.ztransfer.frame.migratedPhotoFrameWatermarkSizePercent
import com.ztransfer.frame.normalizePhotoFrameWatermarkOpacityPercent
import com.ztransfer.frame.normalizePhotoFrameWatermarkSizePercent
import com.ztransfer.frame.importPhotoFrameWatermarkImage as storePhotoFrameWatermarkImage
import com.ztransfer.frame.photoFrameWatermarkImageFile
import com.ztransfer.frame.validPhotoFrameWatermarkImageHash
import com.ztransfer.frame.decodePhotoFrameMetadataSettings
import com.ztransfer.frame.defaultPhotoFrameMetadataSettings
import com.ztransfer.frame.encodePhotoFrameMetadataSettings
import com.ztransfer.frame.normalizePhotoFrameMetadataSettings
import com.ztransfer.frame.resolvedPhotoFrameMetadataSettings
import com.ztransfer.filter.PhotoFilterPreset
import com.ztransfer.filter.BuiltInPhotoFilters
import com.ztransfer.filter.Np3PhotoFilterParameters
import com.ztransfer.filter.ClassicNp3PhotoFilterParameters
import com.ztransfer.filter.PhotoNp3RecipeKind
import com.ztransfer.filter.photoNp3RecipeKind
import com.ztransfer.filter.PhotoNp3Store
import com.ztransfer.filter.PhotoFilterSelection
import com.ztransfer.filter.LutAdjustments
import com.ztransfer.filter.DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT
import com.ztransfer.filter.isCustomPhotoFilterCatalogKey
import com.ztransfer.filter.normalizePhotoFilterIntensity
import com.ztransfer.filter.photoFilterCatalogKey
import com.ztransfer.license.LicenseManager
import com.ztransfer.protocol.PreviewPhotoDeleteResult
import com.ztransfer.protocol.supportsVideoResume
import com.ztransfer.protocol.CameraConnectionType
import com.ztransfer.protocol.NikonCamera
import com.ztransfer.protocol.PtpConstants
import com.ztransfer.protocol.ResumeUnavailableException
import com.ztransfer.protocol.endToEndBytesPerSecond
import com.ztransfer.service.TransferService
import com.ztransfer.storage.HarmonyStorageCompatibility
import com.ztransfer.storage.fingerprintHarmonyPublication
import com.ztransfer.storage.readExistingOriginalDocument
import com.ztransfer.ui.theme.SkinPreset
import com.ztransfer.ui.theme.ThemeMode
import com.ztransfer.ui.screen.LocalPhotoEffectsPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.Locale
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.io.File

enum class TransferStatus {
    WAITING, TRANSFERING, COMPLETED, FAILED, CANCELLED
}

private val transferTaskIds = AtomicLong(0L)
private val cropSessionName = "crop-${java.util.UUID.randomUUID()}"
private const val PHOTO_FRAME_WATERMARK_SIZE_SCALE_VERSION = 2
private const val PHOTO_FRAME_WATERMARK_SIZE_SCALE_VERSION_KEY =
    "photo_frame_watermark_size_scale_version"
private const val PHOTO_FRAME_METADATA_SETTINGS_KEY = "photo_frame_metadata_settings_v1"
private const val DEFAULT_DEFER_TRANSFER_START = true
internal const val PHOTO_FRAME_EXPORT_PARALLELISM = 1
private val COPY_SUFFIX_REGEX = Regex(""" \(\d+\)(?=\.[^.]*$|$)""")
private val IDENTITY_TOKEN_UNSAFE_CHARS = Regex("[^A-Za-z0-9.]")

internal fun exportedOriginalBaseName(name: String): String = name.replace(COPY_SUFFIX_REGEX, "")

private val CAMERA_FILE_NUMBER_SUFFIX = Regex("""([0-9]+)\.([a-z0-9]+)$""")

private fun sameFingerprint(a: FingerprintResult, b: FingerprintResult): Boolean =
    a.bytes == b.bytes && a.sha256 == b.sha256

private class HarmonyIntegrityException(message: String) : Exception(message)

/** AP 的真实前缀与 STA 的推导前缀可能不同；目录与大小仍由调用方独立校验。 */
private fun directoryLookupKey(name: String): String {
    val baseName = exportedOriginalBaseName(name).lowercase(Locale.ROOT)
    val suffix = CAMERA_FILE_NUMBER_SUFFIX.find(baseName)
    return if (suffix != null) "number:${suffix.value}" else "name:$baseName"
}

internal data class IndexedExistingFile<T>(
    val displayName: String,
    val size: Long,
    val value: T,
)

/** 纯内存双索引，可用非 Android 值类型做单元测试。 */
internal class ExistingFileNameIndex<T> {
    private val lock = Any()
    private val byDisplayName = HashMap<String, IndexedExistingFile<T>>()
    private val byBaseName = HashMap<String, MutableList<IndexedExistingFile<T>>>()
    private val occupiedNames = HashSet<String>()
    private val reservations = HashSet<String>()

    fun add(displayName: String, size: Long, value: T) = synchronized(lock) {
        val entry = IndexedExistingFile(displayName, size, value)
        occupiedNames.add(displayName.lowercase(Locale.ROOT))
        byDisplayName.put(displayName, entry)?.let { previous ->
            byBaseName[directoryLookupKey(previous.displayName)]?.removeAll {
                it.displayName == previous.displayName
            }
        }
        byBaseName.getOrPut(directoryLookupKey(displayName)) { ArrayList(1) }.add(entry)
    }

    fun containsDisplayName(displayName: String): Boolean = synchronized(lock) {
        val key = displayName.lowercase(Locale.ROOT)
        key in occupiedNames || key in reservations
    }

    fun reserveDisplayName(preferred: String, suffix: (String, Int) -> String): String = synchronized(lock) {
        var candidate = preferred
        var number = 1
        while (candidate.lowercase(Locale.ROOT) in occupiedNames || candidate.lowercase(Locale.ROOT) in reservations) {
            candidate = suffix(preferred, number++)
        }
        reservations.add(candidate.lowercase(Locale.ROOT))
        candidate
    }

    fun releaseDisplayName(name: String) = synchronized(lock) {
        reservations.remove(name.lowercase(Locale.ROOT))
    }

    fun find(fileName: String, fileSize: Long): IndexedExistingFile<T>? = synchronized(lock) {
        fun sizeMatches(localSize: Long): Boolean =
            localSize < 0L || fileSize == PtpConstants.SIZE_UNKNOWN || localSize == fileSize

        byDisplayName[fileName]?.takeIf { sizeMatches(it.size) }
            ?: byBaseName[directoryLookupKey(fileName)]?.firstOrNull { sizeMatches(it.size) }
    }

    /** Remove only the observed version; another publication may have replaced this name. */
    fun remove(entry: IndexedExistingFile<T>): Boolean = synchronized(lock) {
        if (byDisplayName[entry.displayName] != entry) return@synchronized false
        byDisplayName.remove(entry.displayName)
        val key = directoryLookupKey(entry.displayName)
        byBaseName[key]?.let { bucket ->
            bucket.removeAll { it == entry }
            if (bucket.isEmpty()) byBaseName.remove(key)
        }
        if (byBaseName[key].orEmpty().none { it.displayName.equals(entry.displayName, ignoreCase = true) }) {
            occupiedNames.remove(entry.displayName.lowercase(Locale.ROOT))
        }
        true
    }

    /** Validation is outside the lock and only happens on a candidate hit, never for new files. */
    fun findVerified(
        fileName: String,
        fileSize: Long,
        verify: (IndexedExistingFile<T>) -> IndexedExistingFile<T>?,
        onInvalidated: (IndexedExistingFile<T>) -> Unit,
    ): IndexedExistingFile<T>? {
        while (true) {
            val candidate = find(fileName, fileSize) ?: return null
            val verified = verify(candidate)
            if (verified == candidate) return candidate
            val invalidated = synchronized(lock) {
                if (!remove(candidate)) return@synchronized false
                // A renamed/edited document still occupies its actual filename. Retain it so
                // normal collision handling protects that file when a fresh original is saved.
                verified?.let { add(it.displayName, it.size, it.value) }
                true
            }
            if (invalidated) onInvalidated(candidate)
        }
    }

    fun entries(): List<IndexedExistingFile<T>> = synchronized(lock) {
        byDisplayName.values.toList()
    }
}

/** A published lossless crop survives effect-generation failures and explicit retries. */
data class SavedCropOutput(val uri: Uri, val parent: Uri, val name: String)

/** Published source retained by the task; generation retries do not depend on camera presence. */
data class SavedOriginalOutput(val uri: String, val tree: String, val parent: String, val name: String)


data class TransferTask(
    val file: NikonCamera.FileInfo,
    /** 队列任务的进程内唯一标识；同一相机文件可以按不同装饰配置创建多个独立任务。 */
    val taskId: Long = transferTaskIds.incrementAndGet(),
    /** 入队时锁定的边框样式；null 表示该任务不生成边框/水印派生图。 */
    val framePreset: PhotoFramePreset? = null,
    /** false 表示保留原照片画布，仅叠加画面内水印。 */
    val frameBorderRequested: Boolean = true,
    /** 入队时锁定当前边框的信息显隐与日期时间格式。 */
    val frameMetadataSettings: PhotoFrameMetadataSettings? = null,
    /** 与预设同时快照，避免排队期间修改设置改变已入队任务的输出。 */
    val frameWatermarkRequested: PhotoFrameWatermark = PhotoFrameWatermark(),
    /** 入队时锁定的滤镜；与边框互相独立，null 表示原片不做颜色处理。 */
    val photoFilterRequested: PhotoFilterSelection? = null,
    /** 非空时原图写入传输根目录下的目标分类文件夹，效果图再写入其 ZTFrames 子目录。 */
    val destinationFolderName: String? = null,
    val status: TransferStatus = TransferStatus.WAITING,
    val progress: Float = 0f,
    val speed: Long = 0,
    val downloaded: Long = 0,
    val error: String? = null,
    val skipped: Boolean = false,  // 目标目录已存在同名文件而跳过
    // 单文件下载速度（MB/s），完成后填入，显示在卡片上。
    val downloadMBps: Float = 0f,
    // 本次传输耗时（毫秒），完成后填入并显示在卡片上；跳过/未传的为 null。
    val elapsedMs: Long? = null,
    // 原片已成功落盘后的派生步骤；失败不改变 COMPLETED，原片始终保留。
    val isGeneratingFrame: Boolean = false,
    /** Busy while checking existing output, but not yet admitted to the visible generation queue. */
    val frameGenerationPendingCheck: Boolean = false,
    /** 实际取得处理名额后的单调时钟起点；排队时为空。 */
    val frameGenerationStartedAtElapsedMs: Long? = null,
    /** 实际生成至保存结束的耗时，不包含排队等待。 */
    val frameGenerationElapsedMs: Long? = null,
    val frameGenerationAccumulatedMs: Long = 0L,
    /** 本次因效果已存在或总开关关闭而跳过生成；与原片查重跳过相互独立。 */
    val frameGenerationSkipped: Boolean = false,
    val cropRecipe: com.ztransfer.crop.JpegCropSelection? = null,
    val cropEffectsSkipped: Boolean = false,
    val savedCropOutput: SavedCropOutput? = null,
    val savedOriginalOutput: SavedOriginalOutput? = null,
    val frameGenerationError: String? = null,
    val sourceMetadataSnapshot: PhotoFrameMetadata? = null,
    val sourceMetadataPrepared: Boolean = false,
    val metadataCameraIdentity: String? = null,
    val metadataCameraSession: String? = null,
    /** 入队时固定颗粒强度；之后调参或隐藏模块不会更改这个任务。 */
    val photoGrainRequested: PhotoGrainSettings = PhotoGrainSettings.OFF,
)

internal val TransferTask.hasPhotoEffects: Boolean
    get() = framePreset != null || photoFilterRequested != null || photoGrainRequested.isEnabled

/** Preflight retains removal/service protection without advertising work that may be skipped. */
internal val TransferTask.isQueuedForFrameGeneration: Boolean
    get() = isGeneratingFrame && !frameGenerationPendingCheck

internal fun TransferTask.needsPhotoGeneration(effectsEnabled: Boolean): Boolean =
    cropRecipe != null || (effectsEnabled && hasPhotoEffects)

/** Only proves missing output for display admission; exact recipe matching stays in the worker. */
internal fun canConfirmPhotoGeneration(
    sourceName: String,
    knownOutputNames: Set<String>?,
    sameSourceInProgress: Boolean,
    cropRequested: Boolean,
    hasSavedCrop: Boolean,
): Boolean {
    // A new crop is real work even when its following effects are disabled. Reused crops
    // must check against their saved output name, so leave those to the existing worker path.
    if (cropRequested) return !hasSavedCrop
    if (sameSourceInProgress || knownOutputNames == null) return false
    val prefix = java.io.File(sourceName).nameWithoutExtension + "_"
    return knownOutputNames.none { it.startsWith(prefix, ignoreCase = true) }
}

/** Pending work retains its busy state but has no running stopwatch. */
internal fun TransferTask.queueFrameGeneration(pendingCheck: Boolean = false): TransferTask = copy(
    frameGenerationError = null,
    frameGenerationSkipped = false,
    isGeneratingFrame = true,
    frameGenerationPendingCheck = pendingCheck,
    frameGenerationStartedAtElapsedMs = null,
    frameGenerationElapsedMs = null,
    frameGenerationAccumulatedMs = 0L,
)

internal fun TransferTask.startFrameGeneration(nowElapsedMs: Long): TransferTask = copy(
    frameGenerationError = null,
    frameGenerationSkipped = false,
    isGeneratingFrame = true,
    frameGenerationPendingCheck = false,
    frameGenerationStartedAtElapsedMs = nowElapsedMs,
    frameGenerationElapsedMs = null,
)

/** Preserve the queued recipe so future tasks and explicit retries still use their snapshot. */
internal fun TransferTask.skipFrameGeneration(): TransferTask = copy(
    frameGenerationError = null,
    frameGenerationSkipped = hasPhotoEffects,
    isGeneratingFrame = false,
    frameGenerationPendingCheck = false,
    frameGenerationStartedAtElapsedMs = null,
    frameGenerationElapsedMs = null,
)

internal fun TransferTask.pauseFrameGeneration(nowElapsedMs: Long): TransferTask = copy(
    frameGenerationAccumulatedMs = frameGenerationAccumulatedMs +
        (frameGenerationStartedAtElapsedMs?.let { (nowElapsedMs - it).coerceAtLeast(0L) } ?: 0L),
    frameGenerationStartedAtElapsedMs = null,
)

internal fun TransferTask.finishFrameGeneration(nowElapsedMs: Long): TransferTask {
    if (!isGeneratingFrame) return this
    val elapsed = frameGenerationStartedAtElapsedMs?.let { startedAt ->
        frameGenerationAccumulatedMs + (nowElapsedMs - startedAt).coerceAtLeast(0L)
    } ?: frameGenerationAccumulatedMs.takeIf { it > 0L }
    return copy(
        isGeneratingFrame = false,
        frameGenerationPendingCheck = false,
        frameGenerationStartedAtElapsedMs = null,
        frameGenerationElapsedMs = elapsed,
    )
}

/**
 * 当前导出目录中已落盘原片的 O(1) 查询索引，根层与各日期目录独立分桶。内容原地增量更新；[TransferState]
 * 通过 [TransferState.existingExportRevision] 发布一次轻量版本变化，避免每完成一张
 * 都复制整个索引。
 */
class ExportedOriginalIndex internal constructor() {
    private val filesByDestination =
        ConcurrentHashMap<String, ConcurrentHashMap<String, ConcurrentHashMap<Long, String>>>()

    internal fun add(
        fileName: String,
        size: Long,
        destinationFolderName: String? = null,
        uriString: String? = null,
    ): Boolean {
        val destinationKey = exportDestinationKey(destinationFolderName)
        val fileKey = directoryLookupKey(fileName)
        val filesBySize = filesByDestination
            .computeIfAbsent(destinationKey) { ConcurrentHashMap() }
            .computeIfAbsent(fileKey) { ConcurrentHashMap() }
        if (uriString == null) return filesBySize.putIfAbsent(size, NO_LOCAL_URI) == null

        var changed = false
        filesBySize.compute(size) { _, existingUri ->
            if (existingUri != uriString) changed = true
            uriString
        }
        return changed
    }

    internal fun addAll(
        entries: Sequence<IndexedExistingFile<Uri>>,
        destinationFolderName: String? = null,
    ): Boolean {
        var changed = false
        entries.forEach { entry ->
            if (
                add(
                    fileName = entry.displayName,
                    size = entry.size,
                    destinationFolderName = destinationFolderName,
                    uriString = entry.value.toString(),
                )
            ) {
                changed = true
            }
        }
        return changed
    }

    internal fun contains(
        file: NikonCamera.FileInfo,
        destinationFolderName: String? = null,
    ): Boolean {
        val filesBySize = filesByDestination[exportDestinationKey(destinationFolderName)]
            ?.get(directoryLookupKey(file.fileName))
            ?: return false
        return if (file.size == PtpConstants.SIZE_UNKNOWN) filesBySize.isNotEmpty()
        else filesBySize.keys.any { it < 0L || it == file.size }
    }

    internal fun remove(
        fileName: String,
        size: Long,
        destinationFolderName: String? = null,
        uriString: String,
    ): Boolean = filesByDestination[exportDestinationKey(destinationFolderName)]
        ?.get(directoryLookupKey(fileName))
        ?.remove(size, uriString) == true

    private fun exportDestinationKey(destinationFolderName: String?): String =
        destinationFolderName?.lowercase(Locale.ROOT) ?: ROOT_EXPORT_DESTINATION

    private companion object {
        const val ROOT_EXPORT_DESTINATION = "\u0000root"
        const val NO_LOCAL_URI = ""
    }
}

/**
 * 唯一活动下载的高频状态。它与低频 [TransferState.tasks] 分离：协议层每 100–200ms 更新时
 * 只替换这个常量大小对象，不再复制整个任务列表，也不会令订阅设置/筛选的页面失效。
 */
data class ActiveTransferProgress(
    val taskId: Long,
    val fraction: Float = 0f,
    val downloaded: Long = 0L,
    /** 每 600ms 发布的显示速度；首个有效样本与完成统计立即发布，0 表示尚未得到有效速度。 */
    val bytesPerSecond: Long = 0L,
    /** 跨文件短间隙保留的最近有效速度，供顶部队列胶囊稳定显示。 */
    val retainedBytesPerSecond: Long = 0L,
)

/** Complete the display snapshot even when a fast download finished before its first speed sample. */
internal fun ActiveTransferProgress?.withCompletedDownload(
    completedTaskId: Long,
    downloaded: Long,
    bytesPerSecond: Long,
): ActiveTransferProgress? = if (this?.taskId == completedTaskId) {
    copy(
        fraction = 1f,
        downloaded = downloaded,
        bytesPerSecond = bytesPerSecond,
        retainedBytesPerSecond = retainLastValidTransferSpeed(retainedBytesPerSecond, bytesPerSecond),
    )
} else this

internal fun TransferTask.withActiveProgress(
    active: ActiveTransferProgress?,
): TransferTask = if (active?.taskId == taskId && status == TransferStatus.TRANSFERING) {
    copy(
        progress = active.fraction,
        downloaded = active.downloaded,
        speed = active.bytesPerSecond,
    )
} else {
    this
}

/** 仅负责低频队列调度；任务历史继续留在 TransferState 供 UI 展示。 */
internal class PendingTransferQueue {
    private val lock = Any()
    private val tasks = LinkedHashMap<Long, TransferTask>()
    private val withdrawnClaimedTaskIds = HashSet<Long>()

    fun addAll(newTasks: Collection<TransferTask>) = synchronized(lock) {
        newTasks.forEach { tasks[it.taskId] = it }
    }

    fun takeFirst(): TransferTask? = synchronized(lock) {
        val iterator = tasks.entries.iterator()
        if (!iterator.hasNext()) return@synchronized null
        iterator.next().also { iterator.remove() }.value
    }

    /** 队列内任务直接移除；已经被调度器取走但尚在预检查的任务留下撤回标记。 */
    fun withdraw(taskIds: Collection<Long>) = synchronized(lock) {
        taskIds.forEach { taskId ->
            if (tasks.remove(taskId) == null) withdrawnClaimedTaskIds += taskId
        }
    }

    fun consumeWithdrawal(taskId: Long): Boolean = synchronized(lock) {
        withdrawnClaimedTaskIds.remove(taskId)
    }

    fun clear() = synchronized(lock) {
        tasks.clear()
        withdrawnClaimedTaskIds.clear()
    }
}

internal val TransferTask.canRetry: Boolean
    get() = !isGeneratingFrame && (status == TransferStatus.FAILED ||
        status == TransferStatus.CANCELLED || frameGenerationError != null)

internal fun TransferTask.newAttempt(): TransferTask {
    if (frameGenerationError != null && savedOriginalOutput != null) return copy(
        taskId = transferTaskIds.incrementAndGet(),
        status = TransferStatus.COMPLETED,
        error = null,
        cropEffectsSkipped = false,
        skipped = false,
    ).queueFrameGeneration(pendingCheck = true)
    return copy(
        taskId = transferTaskIds.incrementAndGet(),
        status = TransferStatus.WAITING,
        progress = 0f,
        speed = 0L,
        downloaded = 0L,
        error = null,
        skipped = false,
        cropEffectsSkipped = false,
        frameGenerationSkipped = false,
        downloadMBps = 0f,
        elapsedMs = null,
        isGeneratingFrame = false,
        frameGenerationPendingCheck = false,
        frameGenerationStartedAtElapsedMs = null,
        frameGenerationElapsedMs = null,
        frameGenerationError = null,
        frameGenerationAccumulatedMs = 0L,
    )
}

internal fun retryableTransferTaskIds(
    tasks: List<TransferTask>,
    excludedTaskIds: Set<Long>,
): Set<Long> = tasks.asSequence()
    .filter { task ->
        task.taskId !in excludedTaskIds &&
            task.canRetry
    }
    .mapTo(HashSet()) { it.taskId }

/** Capture only this clear action's targets; active downloads and admitted effects stay owned. */
internal fun clearQueueTargetIds(tasks: List<TransferTask>): Set<Long> = tasks.asSequence()
    .filter { it.status != TransferStatus.TRANSFERING && !it.isGeneratingFrame }
    .mapTo(HashSet()) { it.taskId }

/** A later enqueue or a task that already started must not be withdrawn by an old UI snapshot. */
internal fun withdrawQueueTargets(tasks: List<TransferTask>, waitingTaskIds: Set<Long>): List<TransferTask> =
    tasks.map { task ->
        if (task.taskId in waitingTaskIds && task.status == TransferStatus.WAITING && !task.isGeneratingFrame) {
            task.copy(status = TransferStatus.CANCELLED, speed = 0L)
        } else task
    }

/** Recheck ownership after the UI exit: retried WAITING and newly busy targets remain protected. */
internal fun removeQueueTargets(tasks: List<TransferTask>, targetIds: Set<Long>): List<TransferTask> =
    tasks.filterNot { task ->
        task.taskId in targetIds && task.status != TransferStatus.TRANSFERING &&
            task.status != TransferStatus.WAITING && !task.isGeneratingFrame
    }

private fun NikonCamera.FileInfo.autoTransferIdentity(): String =
    "$fileName|$size|$captureDate"

enum class TransferStorageMode { UNIFIED, BY_DAY, BY_TYPE }

/** 缩略图加载范围：按最新的实际拍摄日计数，0 表示全部。 */
enum class PhotoLoadingRange(val days: Int) { ONE(1), THREE(3), FIVE(5), TEN(10), ALL(0) }

internal fun blocksPreviewCameraDelete(
    file: NikonCamera.FileInfo,
    isTransferring: Boolean,
    tasks: List<TransferTask>,
): Boolean = isTransferring || tasks.any { task ->
        task.file.handle == file.handle && (
            task.status != TransferStatus.COMPLETED ||
                (task.isGeneratingFrame && !task.sourceMetadataPrepared)
            )
    }

data class TransferState(
    val tasks: List<TransferTask> = emptyList(),
    /** 仅在任务增删或替换时递增；纯状态变化不会让照片页重建 handle -> 列表下标索引。 */
    val taskStructureRevision: Long = 0L,
    val isTransferring: Boolean = false,
    /** True after the user asks the running queue to stop at the next task boundary. */
    val pauseAfterCurrent: Boolean = false,
    val transferDirUri: String? = null,
    /** 根层及各日期目录内的完整文件索引，用于按当前保存方式标记已传照片。 */
    val existingExportIndex: ExportedOriginalIndex = ExportedOriginalIndex(),
    /** [existingExportIndex] 原地更新后的发布版本，只负责触发订阅者重新读取索引。 */
    val existingExportRevision: Long = 0L,
    val thumbnailColumns: Int = 3,
    // 连拍合集显示（默认关闭，保持旧版照片网格原样）：开启后列表把每段已识别的连拍
    // 收成一个可展开的虚拟卡位；原始文件集合、筛选和传输语义均不改变。
    val collapseBurstPhotos: Boolean = false,
    // 照片网格手势：默认保持轻触传输、长按预览；开启后只交换两个触发入口。
    val tapToPreview: Boolean = false,
    // 允许横屏（默认开启）：开启后跟随设备方向自由横竖屏；关闭后锁定竖屏，不影响监看横屏。
    val allowLandscape: Boolean = true,
    // 触感反馈开关：默认开启，用户关闭后持久化，下次启动保持。
    val hapticsEnabled: Boolean = true,
    // 屏幕常亮（默认开启）：应用在前台时不熄屏——熄屏后系统会冻结进程/让 Wi-Fi 打盹，
    // 相机连接容易断；代价是手机一直亮屏。
    val keepScreenOn: Boolean = true,
    // 每个说明入口分别记录是否真正点击过；仅清除应用数据或卸载后恢复未读引导。
    val mainSettingsHelpViewed: Boolean = false,
    val monitorHelpViewed: Boolean = false,
    val photoEffectsHelpViewed: Boolean = false,
    val apConnectionHelpViewed: Boolean = false,
    val staConnectionHelpViewed: Boolean = false,
    val localPhotoEffectsHelpViewed: Boolean = false,
    // 连接期间确认新增的照片和视频自动入队；默认关闭以保持旧版行为。
    val autoTransferMode: AutoTransferMode = AutoTransferMode.OFF,
    // 待传模式默认开启：空闲时入队只保留 WAITING，由传输页的开始按钮显式放行。
    val deferTransferStart: Boolean = DEFAULT_DEFER_TRANSFER_START,
    // 原图可按拍摄日或文件类型写入子目录，派生效果图位于对应目录的 ZTFrames 中。
    val storageMode: TransferStorageMode = TransferStorageMode.UNIFIED,
    // 主题模式：默认跟随系统深浅色，可在设置里固定深色/浅色。
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    // UI 皮肤预设（毛玻璃/经典等），全局配色与纹理风格。
    val skinPreset: SkinPreset = SkinPreset.FROSTED_GLASS,
    // 照片类型筛选（归一化扩展名，如 ".jpg"）：null = 全部（不过滤，新类型也放行）。
    // 持久化跨会话生效；设备上没有所选类型时列表自然为空，不做特殊处理。
    val filterExtensions: Set<String>? = null,
    // 只看机内"保护"(🔑)标记过的照片（机内选片工作流）。持久化。
    val filterProtectedOnly: Boolean = false,
    val filterRatingEnabled: Boolean = false,
    val filterRating: Int? = null,
    // 评级读取范围：1/3/5 个实际拍摄日；0 = 全部。默认五日。
    val filterRatingDays: Int = PhotoFilterCriteria.DEFAULT_RATING_DAYS,
    /** 照片列表后台缩略图加载范围；默认全部，保持旧版本行为。 */
    val photoLoadingRange: PhotoLoadingRange = PhotoLoadingRange.ALL,
    // 只看连拍照片（检测算法见 FileListScreen.computeBurstGroups）。持久化。
    val filterBurstOnly: Boolean = false,
    // 只看导出目录中尚未存在的照片。与缩略图已传对号共用同一份索引。持久化。
    val filterUntransferredOnly: Boolean = false,
    // 只看指定卡槽（1/2）。null = 两张卡全部显示。仅当前进程生效；下次启动恢复全部卡槽。
    val filterStorageSlot: Int? = null,
    // 相机拍摄日期范围（含首尾两天）。null = 不按日期筛选。持久化。
    val filterDateRange: PhotoDateRange? = null,
    // 预览大图的全局逆时针旋转方向（0..3 个 90°）。跨照片、跨会话持久化。
    val previewRotationQuarterTurns: Int = 0,
    // 照片预览直方图的可见状态。跨照片、跨预览会话与 App 重启持久化。
    val previewHistogramMode: HistogramMode = HistogramMode.OFF,
    // 开启后：受支持的原图落盘成功，再派生一张保留原片细节的边框/水印效果图。
    val transferPhotoEffectModules: Int = ALL_PHOTO_EFFECT_MODULES,
    val photoEffectsEnabled: Boolean = true,
    val photoGrain: PhotoGrainSettings = PhotoGrainSettings.OFF,
    val photoGrainIntensities: Map<PhotoGrainStyle, Int> = normalizedPhotoGrainIntensities(),
    val photoFrameEnabled: Boolean = false,
    // 总开关开启时，边框与水印可以独立组合；false 允许只在原照片上叠水印。
    val photoFrameBorderEnabled: Boolean = true,
    // 启用边框时采用的默认样式。派生图只另存新文件，永不覆盖原片。
    val photoFramePreset: PhotoFramePreset = PhotoFramePreset.MIST,
    val photoFrameMetadataSettings: Map<PhotoFramePreset, PhotoFrameMetadataSettings> = emptyMap(),
    // 自定义水印。免费版渲染时强制使用默认值；高级版可关闭和调整，并记住选择。
    val photoFrameWatermarkEnabled: Boolean = true,
    val photoFrameWatermarkContent: PhotoFrameWatermarkContent = PhotoFrameWatermarkContent.TEXT,
    val photoFrameWatermarkText: String = "ZTransfer",
    val photoFrameWatermarkImageHash: String? = null,
    val photoFrameWatermarkFont: PhotoFrameWatermarkFont = PhotoFrameWatermarkFont.CALLIGRAPHY,
    val photoFrameWatermarkSizePercent: Int = DEFAULT_PHOTO_FRAME_WATERMARK_SIZE_PERCENT,
    val photoFrameWatermarkPosition: PhotoFrameWatermarkPosition = PhotoFrameWatermarkPosition.AUTO,
    val photoFrameWatermarkColor: PhotoFrameWatermarkColor = PhotoFrameWatermarkColor.ADAPTIVE,
    val photoFrameWatermarkOpacityPercent: Int = DEFAULT_PHOTO_FRAME_WATERMARK_OPACITY_PERCENT,
    val photoFrameWatermarkEffect: PhotoFrameWatermarkEffect = PhotoFrameWatermarkEffect.AUTO,
    val photoFilters: List<PhotoFilterPreset> = emptyList(),
    val favoritePhotoFilters: List<FavoritePhotoFilter> = emptyList(),
    val favoriteFrameEffects: List<FavoriteFrameWatermarkEffect> = emptyList(),
    val photoFilterEnabled: Boolean = false,
    val photoLut: PhotoFilterSelection? = null,
    val selectedPhotoFilterId: String? = null,
    val photoFilterIntensityPercent: Int = DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT,
    val transferPhotoFilterIntensities: Map<String, Int> = emptyMap(),
    // Applied recipe stays independent of the per-filter detents being edited in a draft.
    val photoFilterAdjustments: LutAdjustments = LutAdjustments(),
    val transferPhotoFilterAdjustments: Map<String, LutAdjustments> = emptyMap(),
    // 应用内语言：BCP-47 标签（"en"/"zh-Hans"/"zh-Hant"）或 AppLocale.SYSTEM（跟随系统）。
    val appLanguage: String = AppLocale.SYSTEM
)

/**
 * A running queue may keep accepting work unless a pause boundary has been requested. When idle,
 * the persisted deferred-start preference controls whether the first queued item starts itself.
 */
internal fun shouldRunQueueAfterEnqueue(
    deferTransferStart: Boolean,
    isTransferring: Boolean,
    pauseAfterCurrent: Boolean,
): Boolean = !pauseAfterCurrent && (isTransferring || !deferTransferStart)

/** A local existing-file recheck is still part of the claimed task, not the next queue item. */
internal fun shouldPauseBeforeNextTransfer(
    pauseAfterCurrent: Boolean,
    isRecheckingCurrentTask: Boolean,
): Boolean = pauseAfterCurrent && !isRecheckingCurrentTask

/**
 * Publishes a task list whose identity, order, or size changed and invalidates UI indexes derived
 * from that structure. Status/progress-only element replacements must continue to use [copy].
 */
internal fun TransferState.withTaskStructure(tasks: List<TransferTask>): TransferState = copy(
    tasks = tasks,
    taskStructureRevision = taskStructureRevision + 1L,
)

internal fun retainLastValidTransferSpeed(previous: Long, sample: Long): Long =
    if (sample > 0L) sample else previous.coerceAtLeast(0L)

/** 文件页所有筛选条件的原子快照，避免筛选项增加后依赖位置参数传递。 */
data class PhotoFilterCriteria(
    val extensions: Set<String>? = null,
    val protectedOnly: Boolean = false,
    val ratingEnabled: Boolean = false,
    val rating: Int? = null,
    val ratingDays: Int = DEFAULT_RATING_DAYS,
    val burstOnly: Boolean = false,
    val untransferredOnly: Boolean = false,
    val storageSlot: Int? = null,
    val dateRange: PhotoDateRange? = null,
) {
    companion object {
        const val DEFAULT_RATING_DAYS = 5
        val Default = PhotoFilterCriteria()
    }
}

internal fun normalizeThumbnailColumns(columns: Int): Int = columns.coerceIn(2, 4)

/** 迁移旧尺寸刻度；旧 50% 及以上保持视觉大小，低于 50% 的值归入新的最小档。 */
internal fun restoredPhotoFrameWatermarkSizePercent(
    persisted: Any?,
    content: PhotoFrameWatermarkContent,
    usesLegacyScale: Boolean = false,
): Int {
    if (persisted == null) return DEFAULT_PHOTO_FRAME_WATERMARK_SIZE_PERCENT
    val isLegacyNamedValue = persisted is String && persisted.toIntOrNull() == null
    val rawPercent = when (persisted) {
        is Number -> persisted.toInt()
        is String -> persisted.toIntOrNull() ?: when (persisted) {
            "SMALL" -> if (content == PhotoFrameWatermarkContent.IMAGE) 47 else 58
            "MEDIUM" -> if (content == PhotoFrameWatermarkContent.IMAGE) 69 else 75
            "LARGE" -> 100
            else -> 75
        }
        else -> DEFAULT_PHOTO_FRAME_WATERMARK_SIZE_PERCENT
    }
    return if (usesLegacyScale || isLegacyNamedValue) {
        migratedPhotoFrameWatermarkSizePercent(rawPercent)
    } else {
        normalizePhotoFrameWatermarkSizePercent(rawPercent)
    }
}

/** 兼容旧版 SUBTLE/STANDARD/STRONG 字符串；新版本直接持久化百分比。 */
internal fun restoredPhotoFrameWatermarkOpacityPercent(persisted: Any?): Int {
    val rawPercent = when (persisted) {
        is Number -> persisted.toInt()
        is String -> persisted.toIntOrNull() ?: when (persisted) {
            "SUBTLE" -> 40
            "STANDARD" -> 72
            "STRONG" -> 100
            else -> DEFAULT_PHOTO_FRAME_WATERMARK_OPACITY_PERCENT
        }
        else -> DEFAULT_PHOTO_FRAME_WATERMARK_OPACITY_PERCENT
    }
    return normalizePhotoFrameWatermarkOpacityPercent(rawPercent)
}

/** Compatibility view for existing callers; new code uses [storageMode]. */
val TransferState.organizeTransfersByDate: Boolean
    get() = storageMode == TransferStorageMode.BY_DAY

internal val TransferState.photoFrameWatermark: PhotoFrameWatermark
    get() = PhotoFrameWatermark(
        enabled = photoFrameWatermarkEnabled,
        content = photoFrameWatermarkContent,
        text = photoFrameWatermarkText,
        imageHash = photoFrameWatermarkImageHash,
        font = photoFrameWatermarkFont,
        sizePercent = photoFrameWatermarkSizePercent,
        position = photoFrameWatermarkPosition,
        color = photoFrameWatermarkColor,
        opacityPercent = photoFrameWatermarkOpacityPercent,
        effect = photoFrameWatermarkEffect,
    )

private const val FREE_PHOTO_FRAME_WATERMARK_SIZE_PERCENT =
    DEFAULT_PHOTO_FRAME_WATERMARK_SIZE_PERCENT
private const val FREE_PHOTO_FRAME_WATERMARK_OPACITY_PERCENT = 80

/** 免费版固定品牌水印；与高级版的默认偏好分开，避免产品水印调整覆盖用户设置。 */
internal fun freeEditionPhotoFrameWatermark(): PhotoFrameWatermark = PhotoFrameWatermark(
    sizePercent = FREE_PHOTO_FRAME_WATERMARK_SIZE_PERCENT,
    opacityPercent = FREE_PHOTO_FRAME_WATERMARK_OPACITY_PERCENT,
)

internal val TransferState.photoFilterSelection: PhotoFilterSelection?
    get() {
        photoLut?.let { return it }
        if (!photoFilterEnabled) return null
        val preset = photoFilters.firstOrNull { it.id == selectedPhotoFilterId } ?: return null
        return PhotoFilterSelection(preset, photoFilterIntensityPercent, photoFilterAdjustments)
    }

/** 免费版固定使用默认水印；高级版完整采用用户设置。预览和真正导出必须共用该入口。 */
internal fun effectivePhotoFrameWatermark(
    isPro: Boolean,
    preference: PhotoFrameWatermark,
    borderEnabled: Boolean = true,
): PhotoFrameWatermark {
    val permitted = if (isPro) preference else freeEditionPhotoFrameWatermark()
    val imageHash = validPhotoFrameWatermarkImageHash(permitted.imageHash)
    val content = if (
        permitted.content == PhotoFrameWatermarkContent.IMAGE && imageHash != null
    ) {
        PhotoFrameWatermarkContent.IMAGE
    } else {
        PhotoFrameWatermarkContent.TEXT
    }
    return permitted.copy(
        content = content,
        text = permitted.displayText,
        imageHash = imageHash,
        sizePercent = normalizePhotoFrameWatermarkSizePercent(permitted.sizePercent),
        opacityPercent = normalizePhotoFrameWatermarkOpacityPercent(permitted.opacityPercent),
        position = if ((!borderEnabled || content == PhotoFrameWatermarkContent.IMAGE) &&
            !permitted.position.isPhotoPlacement()
        ) {
            PhotoFrameWatermarkPosition.PHOTO_BOTTOM_CENTER
        } else {
            permitted.position
        },
    )
}

/** Normalizes persisted watermark values without replacing a temporarily unavailable position. */
internal fun normalizedPhotoFrameWatermarkPreference(
    preference: PhotoFrameWatermark,
    borderEnabled: Boolean,
): PhotoFrameWatermark = effectivePhotoFrameWatermark(
    isPro = true,
    preference = preference,
    borderEnabled = borderEnabled,
).copy(position = preference.position)

/** 只允许 JPG/JPEG/PNG 派生效果图；视频、RAW 和未知类型始终保持原样传输。 */
internal fun shouldGeneratePhotoFrame(enabled: Boolean, extension: String): Boolean =
    enabled && isSupportedPhotoFrameSourceExtension(extension)

private val TRANSFER_CAPTURE_DATE_FORMATTER =
    DateTimeFormatter.BASIC_ISO_DATE.withResolverStyle(ResolverStyle.STRICT)
private val DATED_TRANSFER_FOLDER_REGEX = Regex("""ZT\d{4}-\d{2}-\d{2}""")
// Destination names are generated from either the date policy (ZTyyyy-MM-dd) or the file
// extension policy (ZT-JPG/ZT-NEF/ZT-MP4...). Keep the provider-facing guard, but accept both policies
// instead of applying the old date-only assertion to BY_TYPE folders.
private val TRANSFER_FOLDER_NAME_REGEX = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,63}""")

internal fun isValidTransferFolderName(name: String): Boolean =
    TRANSFER_FOLDER_NAME_REGEX.matches(name)

/** PTP 拍摄时间通常为 yyyyMMdd'T'HHmmss；异常或缺失时固定回退到入队当天。 */
internal fun transferDateFolderName(
    captureDate: String?,
    fallbackDate: LocalDate = LocalDate.now(),
): String {
    val parsed = captureDate
        ?.take(8)
        ?.takeIf { it.length == 8 && it.all(Char::isDigit) }
        ?.let { raw -> runCatching { LocalDate.parse(raw, TRANSFER_CAPTURE_DATE_FORMATTER) }.getOrNull() }
    return "ZT${parsed ?: fallbackDate}"
}

internal fun transferDestinationFolderName(
    captureDate: String?,
    storageMode: TransferStorageMode,
    fallbackDate: LocalDate = LocalDate.now(),
): String? {
    return when (storageMode) {
        TransferStorageMode.UNIFIED -> null
        TransferStorageMode.BY_DAY -> transferDateFolderName(captureDate, fallbackDate)
        TransferStorageMode.BY_TYPE -> null // resolved from file extension by the task creator
    }
}


internal fun storageTypeFolderName(fileName: String, mode: TransferStorageMode): String? =
    if (mode == TransferStorageMode.BY_TYPE) {
        "ZT-" + fileName.substringAfterLast('.', "UNKNOWN").trim().uppercase(Locale.ROOT)
            .ifBlank { "UNKNOWN" }
    } else null

/** 相机文件是否已在当前保存目录中落盘；列表对号、筛选和任务模式必须共用该判定。 */
internal fun isTransferredOriginal(
    file: NikonCamera.FileInfo,
    existingExportIndex: ExportedOriginalIndex,
    storageMode: TransferStorageMode,
): Boolean = existingExportIndex.contains(
    file = file,
    destinationFolderName = transferDestinationFolderName(
        captureDate = file.captureDate,
        storageMode = storageMode,
    ) ?: storageTypeFolderName(file.fileName, storageMode),
)

/** 已入队任务使用入队时锁定的目标目录，不受之后的“按天保存”开关变化影响。 */
internal fun isTransferredOriginal(
    file: NikonCamera.FileInfo,
    existingExportIndex: ExportedOriginalIndex,
    destinationFolderName: String?,
): Boolean = existingExportIndex.contains(file, destinationFolderName)

internal fun isTransferredOriginal(
    file: NikonCamera.FileInfo,
    existingExportIndex: ExportedOriginalIndex,
    organizeTransfersByDate: Boolean,
): Boolean = isTransferredOriginal(
    file, existingExportIndex,
    if (organizeTransfersByDate) TransferStorageMode.BY_DAY else TransferStorageMode.UNIFIED,
)

internal fun createQueueTasks(
    files: List<NikonCamera.FileInfo>,
    photoFrameEnabled: Boolean,
    photoFrameBorderEnabled: Boolean = true,
    photoFramePreset: PhotoFramePreset,
    photoFrameWatermark: PhotoFrameWatermark,
    photoFrameMetadataSettings: PhotoFrameMetadataSettings =
        defaultPhotoFrameMetadataSettings(photoFramePreset),
    photoFilter: PhotoFilterSelection? = null,
    organizeTransfersByDate: Boolean,
    queuedDate: LocalDate = LocalDate.now(),
    photoGrain: PhotoGrainSettings = PhotoGrainSettings.OFF,
    photoEffectsEnabled: Boolean = true,
): List<TransferTask> = createQueueTasks(
    files, photoFrameEnabled, photoFrameBorderEnabled, photoFramePreset,
    photoFrameWatermark, photoFrameMetadataSettings, photoFilter,
    if (organizeTransfersByDate) TransferStorageMode.BY_DAY else TransferStorageMode.UNIFIED,
    queuedDate, photoGrain, photoEffectsEnabled,
)

internal fun createQueueTasks(
    files: List<NikonCamera.FileInfo>,
    photoFrameEnabled: Boolean,
    photoFrameBorderEnabled: Boolean = true,
    photoFramePreset: PhotoFramePreset,
    photoFrameWatermark: PhotoFrameWatermark,
    photoFrameMetadataSettings: PhotoFrameMetadataSettings =
        defaultPhotoFrameMetadataSettings(photoFramePreset),
    photoFilter: PhotoFilterSelection? = null,
    storageMode: TransferStorageMode = TransferStorageMode.UNIFIED,
    queuedDate: LocalDate = LocalDate.now(),
    photoGrain: PhotoGrainSettings = PhotoGrainSettings.OFF,
    photoEffectsEnabled: Boolean = true,
): List<TransferTask> = files.asSequence()
    // 同一次批量点击按相机文件去重；不同点击始终创建独立任务。
    .distinctBy { it.handle }
    .map { file ->
        TransferTask(
            file = file,
            // Disabled effects remain in editor preferences, not in a newly queued recipe.
            // This also keeps card labels and later retries consistent if the switch changes.
            framePreset = photoFramePreset.takeIf {
                shouldGeneratePhotoFrame(photoEffectsEnabled && photoFrameEnabled, file.extension)
            },
            frameBorderRequested = photoFrameBorderEnabled,
            frameMetadataSettings = photoFrameMetadataSettings,
            frameWatermarkRequested = photoFrameWatermark,
            photoFilterRequested = photoFilter.takeIf {
                photoEffectsEnabled && isSupportedPhotoFrameSourceExtension(file.extension)
            },
            photoGrainRequested = if (photoEffectsEnabled && isSupportedPhotoFrameSourceExtension(file.extension)) {
                photoGrain.normalized()
            } else PhotoGrainSettings.OFF,
            destinationFolderName = transferDestinationFolderName(
                captureDate = file.captureDate,
                storageMode = storageMode,
                fallbackDate = queuedDate,
            ) ?: storageTypeFolderName(file.fileName, storageMode),
        )
    }
    .toList()

internal const val REMOTE_ENTRY_INTRO_MAX_PLAYS = 20

internal fun isRemoteEntryIntroEligible(playCount: Int, entryUsed: Boolean = false): Boolean =
    !entryUsed && playCount.coerceAtLeast(0) < REMOTE_ENTRY_INTRO_MAX_PLAYS

class TransferViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(TransferState())
    val state: StateFlow<TransferState> = _state.asStateFlow()
    private val _activeTransferProgress = MutableStateFlow<ActiveTransferProgress?>(null)
    val activeTransferProgress: StateFlow<ActiveTransferProgress?> =
        _activeTransferProgress.asStateFlow()
    @Volatile
    private var lastValidTransferSpeed = 0L
    private val pendingTransferQueue = PendingTransferQueue()
    private val directoryIndexLock = Any()
    private val directoryIndexes = HashMap<String, ExistingDirectoryIndex>()
    private val directoryIndexScans = HashMap<String, Deferred<ExistingDirectoryIndex>>()
    private val transferDirectories = ConcurrentHashMap<String, Uri>()

    private var transferJob: Job? = null
    @Volatile
    private var preferHighThroughputTransfers: Boolean = false
    private val prefs = application.getSharedPreferences("ztransfer", Context.MODE_PRIVATE)
    private val photoPresetFolderObservers = ArrayList<AutoCloseable>(2)
    private val photoGrainPreferences = PhotoGrainPreferences(prefs, "photo_grain")
    private val contentResolver = application.contentResolver
    /**
     * 原图品质效果导出使用一个低优先级工作线程，避免多张完整输出画布同时驻留。
     * 生成与相机下载仍独立并行；排队照片不各自创建等待协程。
     */
    private val photoFrameWorkerIds = AtomicInteger(0)
    private val photoFrameDispatcher = Executors.newFixedThreadPool(
        PHOTO_FRAME_EXPORT_PARALLELISM,
    ) { task ->
        Thread(
            {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                task.run()
            },
            "photo-frame-export-${photoFrameWorkerIds.incrementAndGet()}",
        )
    }.asCoroutineDispatcher()
    private val photoGenerationQueue = PhotoGenerationQueue(viewModelScope, photoFrameDispatcher)
    private data class CameraMetadataKey(
        val sourceUri: String,
        val cameraIdentity: String?,
        val handle: Int,
        val size: Long,
        val name: String,
        val captureDate: String?,
    )
    private val photoMetadataDispatcher = Executors.newSingleThreadExecutor { task ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "photo-metadata").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val photoMetadataPreparation = PhotoMetadataPreparation<CameraMetadataKey, PhotoFrameMetadata>(
        viewModelScope,
        photoMetadataDispatcher,
        java.io.File(application.cacheDir, "photo-metadata-headers"),
        ::parseCameraFrameMetadata,
        merge = { previous, next ->
            if (previous == null) next else if (next == null) previous else next.copy(
                make = next.make?.takeIf(String::isNotBlank) ?: previous.make,
                model = next.model?.takeIf(String::isNotBlank) ?: previous.model,
                aperture = next.aperture?.takeIf(String::isNotBlank) ?: previous.aperture,
                shutter = next.shutter?.takeIf(String::isNotBlank) ?: previous.shutter,
                iso = next.iso?.takeIf(String::isNotBlank) ?: previous.iso,
                focalLength = next.focalLength?.takeIf(String::isNotBlank) ?: previous.focalLength,
                lensModel = next.lensModel?.takeIf(String::isNotBlank) ?: previous.lensModel,
                dateTime = next.dateTime?.takeIf(String::isNotBlank) ?: previous.dateTime,
                latitude = next.latitude ?: previous.latitude,
                longitude = next.longitude ?: previous.longitude,
                altitudeMeters = next.altitudeMeters ?: previous.altitudeMeters,
                address = next.address?.takeIf(String::isNotBlank) ?: previous.address,
                city = next.city?.takeIf(String::isNotBlank) ?: previous.city,
                region = next.region?.takeIf(String::isNotBlank) ?: previous.region,
            )
        },
    )
    private val photoPlacePreparation = PhotoGenerationQueue(viewModelScope, photoMetadataDispatcher)
    private val activePhotoFrameExports = AtomicInteger(0)
    private val activeGenerationAdmissions = AtomicInteger(0)
    private val activePhotoMetadataPreparations = AtomicInteger(0)
    // 第一张派生图才创建/扫描专用子目录；同一根目录后续任务复用，避免逐张遍历文件夹。
    private val photoFrameDestinations =
        ConcurrentHashMap<String, PhotoFrameDestination>()

    private fun getOrPreparePhotoFrameDestination(
        treeUri: Uri,
        parentDirectoryUri: Uri,
    ): PhotoFrameDestination {
        val key = "${treeUri}|${parentDirectoryUri}"
        photoFrameDestinations[key]?.let { return it }
        return synchronized(photoFrameDestinations) {
            photoFrameDestinations[key] ?: PhotoFrameExporter.prepareDestination(
                resolver = contentResolver,
                treeUri = treeUri,
                parentDirectoryUri = parentDirectoryUri,
            ).also { photoFrameDestinations[key] = it }
        }
    }

    /** 用户可见文案（错误信息等）统一走字符串资源；经 AppLocale.wrap 与应用内语言一致。 */
    private fun str(resId: Int, vararg args: Any?): String =
        AppLocale.wrap(getApplication()).getString(resId, *args)

    /**
     * 把底层异常翻译成用户可读的三语文案：网络类异常（断联/超时/连接重置——卡片上
     * 曾裸露 "software caused connection abort" 这类系统原文）统一显示"相机连接中断"；
     * 目录失效单独指认；其余保留自带信息（多为我们自己抛出的已本地化业务文案）。
     */
    private fun friendlyError(e: Throwable?): String {
        val msg = e?.message ?: return str(R.string.transfer_failed)
        val connectionLost = e is java.net.SocketException ||
                e is java.net.SocketTimeoutException ||
                e is java.io.EOFException ||
                listOf("connection abort", "connection reset", "broken pipe",
                    "socket", "econn", "etimedout", "network is unreachable")
                    .any { msg.contains(it, ignoreCase = true) }
        return when {
            connectionLost -> str(R.string.error_camera_connection_lost)
            e is java.io.FileNotFoundException -> str(R.string.error_dir_invalid)
            else -> msg
        }
    }

    private companion object {
        const val TAG = "ZTransfer"
        const val HARMONY_PUBLISH_ATTEMPTS = 4
        // 未完成文件的临时名前缀（带前导点，在相册中隐藏）。真正文件名只在下载完整后才出现。
        const val PART_PREFIX = ".nkpart_"
        // 分块大小引用协议层常量，保证断点续传偏移与分块下载粒度的严格一致。
        val RESUME_CHUNK_SIZE: Long get() = NikonCamera.CHUNK_SIZE
        // V2 intentionally starts a fresh, bounded introduction for existing installations.
        // Keep these keys stable in later releases so upgrades do not reset it again.
        const val KEY_REMOTE_ENTRY_INTRO_PLAY_COUNT = "remote_entry_intro_v2_play_count"
        const val KEY_REMOTE_ENTRY_INTRO_USED = "remote_entry_intro_v2_used"
        const val KEY_MAIN_SETTINGS_HELP_VIEWED = "main_settings_help_viewed"
        const val KEY_MONITOR_HELP_VIEWED = "monitor_help_viewed"
        const val KEY_RATING_FIVE_DAY_DEFAULT_MIGRATED = "filter_rating_five_day_default_migrated"
        const val KEY_PHOTO_EFFECTS_HELP_VIEWED = "photo_effects_help_viewed"
        const val KEY_AP_CONNECTION_HELP_VIEWED = "ap_connection_help_viewed"
        const val KEY_STA_CONNECTION_HELP_VIEWED = "sta_connection_help_viewed"
        const val KEY_LOCAL_PHOTO_EFFECTS_HELP_VIEWED = "local_photo_effects_help_viewed"
    }

    /** 半成品文件信息：用于断点续传。[token] = 文件内容身份（大小+拍摄时间），
     *  防止同名不同文件（DSC 编号跨文件夹回卷）续传时张冠李戴、把两份数据拼接成损坏文件。 */
    private data class PartInfo(val uri: Uri, val size: Long, val token: String)

    private data class LocalOriginal(
        val displayName: String,
        val size: Long,
        val uri: Uri,
    )

    /** 精确显示名与归一化原文件名双索引；副本匹配不再逐项遍历整个目录。 */
    private class ExistingDirectoryIndex {
        private val lock = Any()
        private val files = ExistingFileNameIndex<Uri>()
        private val partsByOriginalName = HashMap<String, PartInfo>()

        fun addFile(displayName: String, size: Long, uri: Uri) = files.add(displayName, size, uri)

        fun containsDisplayName(displayName: String): Boolean = files.containsDisplayName(displayName)
        fun reserveDisplayName(name: String, suffix: (String, Int) -> String): String = files.reserveDisplayName(name, suffix)
        fun releaseDisplayName(name: String) = files.releaseDisplayName(name)

        fun containsOriginal(file: NikonCamera.FileInfo): Boolean =
            files.find(file.fileName, file.size) != null

        fun findOriginal(
            file: NikonCamera.FileInfo,
            verify: (IndexedExistingFile<Uri>) -> IndexedExistingFile<Uri>?,
            onInvalidated: (IndexedExistingFile<Uri>) -> Unit,
        ): LocalOriginal? = files
            .findVerified(file.fileName, file.size, verify, onInvalidated)
            ?.let { LocalOriginal(it.displayName, it.size, it.value) }

        fun exportedOriginalEntries(readIdentity: (Uri) -> String?): Sequence<IndexedExistingFile<Uri>> = files.entries()
                .asSequence()
                .filterNot {
                    isPhotoFrameOutputName(it.displayName) ||
                        (isShortPhotoFrameOutputName(it.displayName) &&
                            isPhotoFrameOutputName(it.displayName, readIdentity(it.value))) ||
                        it.displayName.equals(PHOTO_FRAME_OUTPUT_DIRECTORY, ignoreCase = true)
                }
                .map {
                    IndexedExistingFile(
                        displayName = exportedOriginalBaseName(it.displayName),
                        size = it.size,
                        value = it.value,
                    )
                }

        fun addPart(originalName: String, part: PartInfo) = synchronized(lock) {
            partsByOriginalName[originalName] = part
        }

        fun partFor(originalName: String): PartInfo? = synchronized(lock) {
            partsByOriginalName[originalName]
        }

        fun removePart(originalName: String) = synchronized(lock) {
            partsByOriginalName.remove(originalName)
        }
    }

    /**
     * 由导航宿主同步当前页面是否应优先保证无线传输吞吐。该值不持久化，也不修改正在
     * 传输的文件；每张文件在调用协议层前只读取一次。导航在主线程写、协议在 IO 线程读，
     * 因此用 volatile 保证下一张文件能立即看到最新页面策略。
     */
    fun setPreferHighThroughputTransfers(enabled: Boolean) {
        preferHighThroughputTransfers = enabled
    }

    /** 监看入口自解释动画最多跨启动展示二十次，之后不再打扰已经熟悉入口的用户。 */
    internal fun shouldShowRemoteEntryIntro(): Boolean = isRemoteEntryIntroEligible(
        prefs.getInt(KEY_REMOTE_ENTRY_INTRO_PLAY_COUNT, 0),
        prefs.getBoolean(KEY_REMOTE_ENTRY_INTRO_USED, false),
    )

    internal fun markRemoteEntryUsed() {
        prefs.edit().putBoolean(KEY_REMOTE_ENTRY_INTRO_USED, true).apply()
    }

    /** Count once when the reminder starts; no screen-visibility bookkeeping. */
    internal fun recordRemoteEntryIntroPlayed() {
        val playCount = prefs.getInt(KEY_REMOTE_ENTRY_INTRO_PLAY_COUNT, 0).coerceAtLeast(0)
        if (!shouldShowRemoteEntryIntro()) return
        prefs.edit()
            .putInt(KEY_REMOTE_ENTRY_INTRO_PLAY_COUNT, playCount + 1)
            .apply()
    }

    private sealed interface FrameExportOutcome {
        data class Saved(val displayName: String) : FrameExportOutcome
        data class Failed(val error: Throwable) : FrameExportOutcome
        object AlreadyExists : FrameExportOutcome
    }

    /** 文件内容身份令牌：大小+拍摄时间，仅留字母数字与点（内嵌半成品名，不含下划线分隔符）。 */
    private fun identityToken(file: NikonCamera.FileInfo): String =
        "${file.size}.${file.captureDate ?: "0"}".replace(IDENTITY_TOKEN_UNSAFE_CHARS, "")

    /** 半成品文件名 = 前缀 + 身份令牌 + "_" + 原文件名（原名可含下划线，解析按【首个】下划线切分）。 */
    private fun partFileName(file: NikonCamera.FileInfo): String =
        PART_PREFIX + identityToken(file) + "_" + file.fileName

    init {
        viewModelScope.launch(Dispatchers.IO) {
            getApplication<Application>().cacheDir.listFiles()?.filter {
                it.isDirectory && it.name.startsWith("crop-") && it.name != cropSessionName && it.name.length == 41
            }?.forEach { it.deleteRecursively() }
        }
        val dir = prefs.getString("transfer_dir", null)
        val np3Store = PhotoNp3Store(getApplication<Application>())
        // Both editors receive their saved recipe before local preferences validate selected IDs.
        val restoredPhotoFilters = (BuiltInPhotoFilters.all + listOfNotNull(
            np3Store.restore("transfer"), np3Store.restore("local"),
        )).distinctBy { it.id }
        val validPhotoFilterCatalogKeys = restoredPhotoFilters
            .mapNotNull { photoFilterCatalogKey(it.id) }
            .toSet()
        val decodedFavoritePhotoFilters = restoreSharedPhotoFilterFavorites(
            getApplication(), validPhotoFilterCatalogKeys,
        )
        val restoredFavoriteFrameEffects = decodeFavoriteFrameEffects(
            prefs.getString(FAVORITE_FRAME_EFFECTS_PREFERENCE_KEY, null),
        )
        val storedPhotoFilterId = prefs.getString("photo_filter_selected_id", null)
        val restoredPhotoFilterId = storedPhotoFilterId
            ?.takeIf { id -> restoredPhotoFilters.any { it.id == id } }
            ?: restoredPhotoFilters.firstOrNull()?.id
        val restoredPhotoFilterIntensities = buildMap {
            if (prefs.contains("photo_filter_intensity")) {
                restoredPhotoFilterId
                    ?.let(::photoFilterCatalogKey)
                    ?.let { catalogKey ->
                        put(
                            catalogKey,
                            normalizePhotoFilterIntensity(
                                prefs.getInt(
                                    "photo_filter_intensity",
                                    DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT,
                                ),
                            ),
                        )
                    }
            }
            putAll(
                decodePhotoFilterIntensities(
                    prefs.getString(PHOTO_FILTER_INTENSITIES_PREFERENCE_KEY, null),
                    validPhotoFilterCatalogKeys,
                )
            )
        }
        val encodedPhotoFilterIntensities =
            encodePhotoFilterIntensities(restoredPhotoFilterIntensities)
        val adjustmentPreferences = prefs.all
        val restoredPhotoFilterAdjustments = decodePhotoFilterAdjustments(
            adjustmentPreferences[PHOTO_FILTER_ADJUSTMENTS_PREFERENCE_KEY] as? String,
            validPhotoFilterCatalogKeys,
        )
        val restoredAppliedPhotoFilterAdjustments = photoFilterAdjustmentsFor(
            restoredPhotoFilterId,
            decodePhotoFilterAdjustments(
                adjustmentPreferences[PHOTO_FILTER_APPLIED_ADJUSTMENTS_PREFERENCE_KEY] as? String,
                validPhotoFilterCatalogKeys,
            ),
        )
        if (prefs.getString(PHOTO_FILTER_INTENSITIES_PREFERENCE_KEY, null) !=
            encodedPhotoFilterIntensities || prefs.contains("photo_filter_intensity")
        ) {
            prefs.edit()
                .putString(
                    PHOTO_FILTER_INTENSITIES_PREFERENCE_KEY,
                    encodedPhotoFilterIntensities,
                )
                .remove("photo_filter_intensity")
                .apply()
        }
        val storedSkinName = prefs.getString("skin_preset", null)
        val restoredSkinPreset = if (storedSkinName == null) {
            SkinPreset.FROSTED_GLASS
        } else {
            SkinPreset.entries.firstOrNull { it.name == storedSkinName } ?: SkinPreset.TITANIUM
        }
        // 已下线的旧材质或异常值统一迁移到钛合金，并立即写回新枚举名。
        if (storedSkinName != null && storedSkinName != restoredSkinPreset.name) {
            prefs.edit().putString("skin_preset", restoredSkinPreset.name).apply()
        }
        val restoredWatermarkImageHash = validPhotoFrameWatermarkImageHash(
            prefs.getString("photo_frame_watermark_image_hash", null)
        )?.takeIf { hash -> photoFrameWatermarkImageFile(application, hash).isFile }
        val restoredWatermarkContent = runCatching {
            PhotoFrameWatermarkContent.valueOf(
                prefs.getString(
                    "photo_frame_watermark_content",
                    PhotoFrameWatermarkContent.TEXT.name,
                ) ?: PhotoFrameWatermarkContent.TEXT.name,
            )
        }.getOrDefault(PhotoFrameWatermarkContent.TEXT).let { content ->
            if (content == PhotoFrameWatermarkContent.IMAGE && restoredWatermarkImageHash == null) {
                PhotoFrameWatermarkContent.TEXT
            } else {
                content
            }
        }
        val storedPreferences = prefs.all
        val grainIntroduced = prefs.getBoolean("photo_effect_grain_introduced", false)
        val restoredEffectModules = restorePhotoEffectModules(
            prefs.getInt("photo_effect_modules", ALL_PHOTO_EFFECT_MODULES),
            grainIntroduced,
        )
        if (!grainIntroduced) {
            prefs.edit().putInt("photo_effect_modules", restoredEffectModules)
                .putBoolean("photo_effect_grain_introduced", true).apply()
        }
        val restoredPhotoGrain = photoGrainPreferences.load(
            allowEnabled = restoredEffectModules.showsPhotoEffect(PhotoEffectModule.GRAIN),
        )
        // 卡槽筛选只属于当前相机会话。清掉旧版本曾持久化的值，避免升级后继续恢复单卡状态。
        if ("filter_storage_slot" in storedPreferences) {
            prefs.edit().remove("filter_storage_slot").apply()
        }
        val migrateRatingRange = !prefs.getBoolean(KEY_RATING_FIVE_DAY_DEFAULT_MIGRATED, false)
        val restoredRatingDays = prefs.getInt("filter_rating_days", PhotoFilterCriteria.DEFAULT_RATING_DAYS)
            .let { days ->
                if (migrateRatingRange && days == 0) PhotoFilterCriteria.DEFAULT_RATING_DAYS
                else days.takeIf { it in setOf(0, 1, 3, 5) } ?: PhotoFilterCriteria.DEFAULT_RATING_DAYS
            }
        // Only migrate the old "all" choice once; a later explicit selection must survive restarts.
        if (migrateRatingRange) {
            prefs.edit()
                .putInt("filter_rating_days", restoredRatingDays)
                .putBoolean(KEY_RATING_FIVE_DAY_DEFAULT_MIGRATED, true)
                .apply()
        }
        val storedWatermarkSize = storedPreferences["photo_frame_watermark_size"]
        val usesLegacyWatermarkSizeScale = prefs.getInt(
            PHOTO_FRAME_WATERMARK_SIZE_SCALE_VERSION_KEY,
            1,
        ) < PHOTO_FRAME_WATERMARK_SIZE_SCALE_VERSION
        val restoredWatermarkSizePercent = restoredPhotoFrameWatermarkSizePercent(
            storedWatermarkSize,
            restoredWatermarkContent,
            usesLegacyWatermarkSizeScale,
        )
        val storedWatermarkOpacity = storedPreferences["photo_frame_watermark_opacity"]
        val restoredWatermarkOpacityPercent =
            restoredPhotoFrameWatermarkOpacityPercent(storedWatermarkOpacity)
        val sizeNeedsMigration = usesLegacyWatermarkSizeScale ||
            (storedWatermarkSize != null &&
                (storedWatermarkSize !is Number ||
                    storedWatermarkSize.toInt() != restoredWatermarkSizePercent))
        val opacityNeedsMigration = storedWatermarkOpacity != null &&
            (storedWatermarkOpacity !is Number ||
                storedWatermarkOpacity.toInt() != restoredWatermarkOpacityPercent)
        if (sizeNeedsMigration || opacityNeedsMigration) {
            prefs.edit()
                .putInt("photo_frame_watermark_size", restoredWatermarkSizePercent)
                .putInt(
                    PHOTO_FRAME_WATERMARK_SIZE_SCALE_VERSION_KEY,
                    PHOTO_FRAME_WATERMARK_SIZE_SCALE_VERSION,
                )
                .putInt("photo_frame_watermark_opacity", restoredWatermarkOpacityPercent)
                .apply()
        }
        _state.update {
            it.copy(
                transferDirUri = dir,
                thumbnailColumns = normalizeThumbnailColumns(
                    prefs.getInt("thumbnail_columns", 3)
                ),
                collapseBurstPhotos = prefs.getBoolean("collapse_burst_photos", true),
                tapToPreview = prefs.getBoolean("tap_to_preview", false),
                allowLandscape = prefs.getBoolean("allow_landscape", true),
                hapticsEnabled = prefs.getBoolean("haptics_enabled", true),
                keepScreenOn = prefs.getBoolean("keep_screen_on", true),
                mainSettingsHelpViewed = prefs.getBoolean(
                    KEY_MAIN_SETTINGS_HELP_VIEWED,
                    false,
                ),
                monitorHelpViewed = prefs.getBoolean(
                    KEY_MONITOR_HELP_VIEWED,
                    false,
                ),
                photoEffectsHelpViewed = prefs.getBoolean(
                    KEY_PHOTO_EFFECTS_HELP_VIEWED,
                    false,
                ),
                apConnectionHelpViewed = prefs.getBoolean(
                    KEY_AP_CONNECTION_HELP_VIEWED,
                    false,
                ),
                staConnectionHelpViewed = prefs.getBoolean(
                    KEY_STA_CONNECTION_HELP_VIEWED,
                    false,
                ),
                localPhotoEffectsHelpViewed = prefs.getBoolean(
                    KEY_LOCAL_PHOTO_EFFECTS_HELP_VIEWED,
                    false,
                ),
                autoTransferMode = AutoTransferMode.restored(prefs.getString("auto_transfer_mode", null), prefs.getBoolean("auto_transfer_new_media", false)),
                deferTransferStart = prefs.getBoolean("defer_transfer_start", DEFAULT_DEFER_TRANSFER_START),
                storageMode = runCatching { TransferStorageMode.valueOf(prefs.getString("storage_storage_mode", null) ?: if (prefs.getBoolean("organize_transfers_by_date", false)) "BY_DAY" else "UNIFIED") }.getOrDefault(TransferStorageMode.UNIFIED),
                themeMode = prefs.getString("theme_mode", null)
                    ?.let { m -> ThemeMode.entries.firstOrNull { e -> e.name == m } }
                    ?: ThemeMode.SYSTEM,
                skinPreset = restoredSkinPreset,
                // getStringSet 返回的实例不可直接持有（SharedPreferences 约定），拷贝一份。
                filterExtensions = prefs.getStringSet("filter_exts", null)?.toSet()?.takeIf { it.isNotEmpty() },
                filterProtectedOnly = prefs.getBoolean("filter_protected", false),
                // A selected rating is session-only. Requiring a fresh choice after reopening
                // prevents stale camera ratings from silently filtering the next session.
                filterRatingEnabled = false,
                filterRating = null,
                filterRatingDays = restoredRatingDays,
                photoLoadingRange = prefs.getInt("photo_loading_range_days", 0).let { stored ->
                    PhotoLoadingRange.entries.firstOrNull { it.days == stored } ?: PhotoLoadingRange.ALL
                },
                filterBurstOnly = prefs.getBoolean("filter_burst", false),
                filterUntransferredOnly = prefs.getBoolean("filter_untransferred", false),
                filterDateRange = PhotoDateRange.restore(
                    prefs.getString("filter_date_start", null),
                    prefs.getString("filter_date_end", null),
                ),
                previewRotationQuarterTurns = Math.floorMod(
                    prefs.getInt("preview_rotation_quarter_turns", 0), 4
                ),
                previewHistogramMode = HistogramMode.restore(
                    prefs.getString("preview_histogram_mode", null),
                    prefs.getBoolean("preview_histogram_enabled", false),
                ),
                transferPhotoEffectModules = restoredEffectModules,
                photoEffectsEnabled = prefs.getBoolean("photo_effects_enabled", true),
                photoGrain = restoredPhotoGrain.settings,
                photoGrainIntensities = restoredPhotoGrain.intensities,
                photoFrameEnabled = prefs.getBoolean("photo_frame_enabled", false),
                photoFrameBorderEnabled = prefs.getBoolean("photo_frame_border_enabled", true),
                photoFramePreset = runCatching {
                    PhotoFramePreset.valueOf(
                        prefs.getString("photo_frame_preset", PhotoFramePreset.MIST.name)
                            ?: PhotoFramePreset.MIST.name
                    )
                }.getOrDefault(PhotoFramePreset.MIST),
                photoFrameMetadataSettings = decodePhotoFrameMetadataSettings(
                    prefs.getString(PHOTO_FRAME_METADATA_SETTINGS_KEY, null),
                ),
                photoFrameWatermarkEnabled =
                    prefs.getBoolean("photo_frame_branding_enabled", true),
                photoFrameWatermarkContent = restoredWatermarkContent,
                photoFrameWatermarkText =
                    prefs.getString("photo_frame_watermark_text", "ZTransfer") ?: "ZTransfer",
                photoFrameWatermarkImageHash = restoredWatermarkImageHash,
                photoFrameWatermarkFont = runCatching {
                    PhotoFrameWatermarkFont.valueOf(
                        prefs.getString(
                            "photo_frame_watermark_font",
                            PhotoFrameWatermarkFont.CALLIGRAPHY.name,
                        ) ?: PhotoFrameWatermarkFont.CALLIGRAPHY.name,
                    )
                }.getOrDefault(PhotoFrameWatermarkFont.CALLIGRAPHY),
                photoFrameWatermarkSizePercent = restoredWatermarkSizePercent,
                photoFrameWatermarkPosition = runCatching {
                    PhotoFrameWatermarkPosition.valueOf(
                        prefs.getString(
                            "photo_frame_watermark_position",
                            PhotoFrameWatermarkPosition.AUTO.name,
                        ) ?: PhotoFrameWatermarkPosition.AUTO.name,
                    )
                }.getOrDefault(PhotoFrameWatermarkPosition.AUTO),
                photoFrameWatermarkColor = runCatching {
                    PhotoFrameWatermarkColor.valueOf(
                        prefs.getString(
                            "photo_frame_watermark_color",
                            PhotoFrameWatermarkColor.ADAPTIVE.name,
                        ) ?: PhotoFrameWatermarkColor.ADAPTIVE.name,
                    )
                }.getOrDefault(PhotoFrameWatermarkColor.ADAPTIVE),
                photoFrameWatermarkOpacityPercent = restoredWatermarkOpacityPercent,
                photoFrameWatermarkEffect = runCatching {
                    PhotoFrameWatermarkEffect.valueOf(
                        prefs.getString(
                            "photo_frame_watermark_effect",
                            PhotoFrameWatermarkEffect.AUTO.name,
                        ) ?: PhotoFrameWatermarkEffect.AUTO.name,
                    )
                }.getOrDefault(PhotoFrameWatermarkEffect.AUTO),
                photoLut = com.ztransfer.lut.PhotoLutStore(getApplication()).restore("transfer"),
                photoFilters = restoredPhotoFilters,
                favoritePhotoFilters = decodedFavoritePhotoFilters,
                favoriteFrameEffects = restoredFavoriteFrameEffects,
                photoFilterEnabled = storedPhotoFilterId == restoredPhotoFilterId &&
                    prefs.getBoolean("photo_filter_enabled", false),
                selectedPhotoFilterId = restoredPhotoFilterId,
                photoFilterIntensityPercent = restoredPhotoFilterId
                    ?.let(::photoFilterCatalogKey)
                    ?.let(restoredPhotoFilterIntensities::get)
                    ?: DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT,
                transferPhotoFilterIntensities = restoredPhotoFilterIntensities,
                photoFilterAdjustments = restoredAppliedPhotoFilterAdjustments,
                transferPhotoFilterAdjustments = restoredPhotoFilterAdjustments,
                appLanguage = prefs.getString(AppLocale.PREF_KEY, AppLocale.SYSTEM) ?: AppLocale.SYSTEM
            )
        }
        observePhotoPresetFolders(np3Store)
        viewModelScope.launch(Dispatchers.IO) { com.ztransfer.lut.PhotoLutStore(getApplication()).prune() }
        // 开 App 时清扫上次崩溃/被杀留下的半成品（.nkpart_ 临时文件）。
        if (dir != null) {
            val uri = Uri.parse(dir)
            // 构造 ViewModel 时同步登记清扫任务，再交给 IO 执行；用户极快点击传输时
            // 也只会等待这一份扫描，不会抢先建立一个“不清扫半成品”的竞争快照。
            primeDirectoryIndexScan(uri, deleteParts = true)
            viewModelScope.launch(Dispatchers.IO) {
                refreshExistingExportFiles(uri, deleteParts = true)
            }
        }
    }

    /** Directory replacement is synchronous with the editor's successful folder commit. */
    private fun observePhotoPresetFolders(np3Store: PhotoNp3Store) {
        val lutStore = com.ztransfer.lut.PhotoLutStore(getApplication())
        photoPresetFolderObservers += lutStore.observeFolderChanges {
            // The store also tracks directory revisions, including a rapid A → B → A change.
            _state.update { it.copy(photoLut = null) }
        }
        var previousNp3Folder = np3Store.folders.folder
        photoPresetFolderObservers += np3Store.observeFolderChanges {
            val folder = np3Store.folders.folder
            val replaced = previousNp3Folder != null && previousNp3Folder != folder
            previousNp3Folder = folder
            if (replaced) {
                _state.update(::clearTransferPhotoNp3DirectorySettings)
                val cleared = _state.value
                val appliedKey = cleared.selectedPhotoFilterId?.let(::photoFilterCatalogKey)
                prefs.edit().apply {
                    if (cleared.selectedPhotoFilterId == null) remove("photo_filter_selected_id")
                    else putString("photo_filter_selected_id", cleared.selectedPhotoFilterId)
                    putBoolean("photo_filter_enabled", cleared.photoFilterEnabled)
                    remove("photo_filter_intensity")
                    putString(PHOTO_FILTER_INTENSITIES_PREFERENCE_KEY,
                        encodePhotoFilterIntensities(cleared.transferPhotoFilterIntensities))
                    putString(PHOTO_FILTER_ADJUSTMENTS_PREFERENCE_KEY,
                        encodePhotoFilterAdjustments(cleared.transferPhotoFilterAdjustments))
                    putString(PHOTO_FILTER_APPLIED_ADJUSTMENTS_PREFERENCE_KEY,
                        encodePhotoFilterAdjustments(if (appliedKey == null) emptyMap()
                            else mapOf(appliedKey to cleared.photoFilterAdjustments)))
                    putString(FAVORITE_PHOTO_FILTERS_PREFERENCE_KEY,
                        encodeFavoritePhotoFilters(cleared.favoritePhotoFilters))
                }.apply()
                LocalPhotoEffectsPreferences(getApplication()).clearNp3DirectorySettings()
            }
        }
    }

    fun setThumbnailColumns(columns: Int) {
        val c = normalizeThumbnailColumns(columns)
        prefs.edit().putInt("thumbnail_columns", c).apply()
        _state.update { it.copy(thumbnailColumns = c) }
    }

    /**
     * Changing the photo loading boundary invalidates the current rating scan.  Rating selection
     * is deliberately session-only, so the simplest and safest behavior is to close it and make
     * the user explicitly enable it again after changing the boundary.
     */
    fun setPhotoLoadingRange(range: PhotoLoadingRange) {
        if (_state.value.photoLoadingRange == range) return
        prefs.edit().putInt("photo_loading_range_days", range.days).apply()
        _state.update {
            it.copy(
                photoLoadingRange = range,
                filterRatingEnabled = false,
                filterRating = null,
            )
        }
    }

    fun setCollapseBurstPhotos(enabled: Boolean) {
        prefs.edit().putBoolean("collapse_burst_photos", enabled).apply()
        _state.update { it.copy(collapseBurstPhotos = enabled) }
    }

    fun setTapToPreview(enabled: Boolean) {
        prefs.edit().putBoolean("tap_to_preview", enabled).apply()
        _state.update { it.copy(tapToPreview = enabled) }
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString("theme_mode", mode.name).apply()
        _state.update { it.copy(themeMode = mode) }
    }

    fun setSkinPreset(skin: SkinPreset) {
        prefs.edit().putString("skin_preset", skin.name).apply()
        _state.update { it.copy(skinPreset = skin) }
    }

    fun setAllowLandscape(enabled: Boolean) {
        prefs.edit().putBoolean("allow_landscape", enabled).apply()
        _state.update { it.copy(allowLandscape = enabled) }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("haptics_enabled", enabled).apply()
        _state.update { it.copy(hapticsEnabled = enabled) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        prefs.edit().putBoolean("keep_screen_on", enabled).apply()
        _state.update { it.copy(keepScreenOn = enabled) }
    }

    fun markMainSettingsHelpViewed() {
        if (_state.value.mainSettingsHelpViewed) return
        prefs.edit().putBoolean(KEY_MAIN_SETTINGS_HELP_VIEWED, true).apply()
        _state.update { it.copy(mainSettingsHelpViewed = true) }
    }

    fun markMonitorHelpViewed() {
        if (_state.value.monitorHelpViewed) return
        prefs.edit().putBoolean(KEY_MONITOR_HELP_VIEWED, true).apply()
        _state.update { it.copy(monitorHelpViewed = true) }
    }

    fun markPhotoEffectsHelpViewed() {
        if (_state.value.photoEffectsHelpViewed) return
        prefs.edit().putBoolean(KEY_PHOTO_EFFECTS_HELP_VIEWED, true).apply()
        _state.update { it.copy(photoEffectsHelpViewed = true) }
    }

    fun markApConnectionHelpViewed() {
        if (_state.value.apConnectionHelpViewed) return
        prefs.edit().putBoolean(KEY_AP_CONNECTION_HELP_VIEWED, true).apply()
        _state.update { it.copy(apConnectionHelpViewed = true) }
    }

    fun markStaConnectionHelpViewed() {
        if (_state.value.staConnectionHelpViewed) return
        prefs.edit().putBoolean(KEY_STA_CONNECTION_HELP_VIEWED, true).apply()
        _state.update { it.copy(staConnectionHelpViewed = true) }
    }

    /** STA 连接失败时重新提示连接指引。 */
    fun resetStaConnectionHelpViewed() {
        if (!_state.value.staConnectionHelpViewed) return
        prefs.edit().putBoolean(KEY_STA_CONNECTION_HELP_VIEWED, false).apply()
        _state.update { it.copy(staConnectionHelpViewed = false) }
    }

    fun markLocalPhotoEffectsHelpViewed() {
        if (_state.value.localPhotoEffectsHelpViewed) return
        prefs.edit().putBoolean(KEY_LOCAL_PHOTO_EFFECTS_HELP_VIEWED, true).apply()
        _state.update { it.copy(localPhotoEffectsHelpViewed = true) }
    }

    fun setAutoTransferMode(mode: AutoTransferMode) {
        prefs.edit().putString("auto_transfer_mode", mode.name)
            .putBoolean("auto_transfer_new_media", mode != AutoTransferMode.OFF).apply()
        _state.update { it.copy(autoTransferMode = mode) }
    }

    fun setDeferTransferStart(enabled: Boolean) {
        prefs.edit().putBoolean("defer_transfer_start", enabled).apply()
        _state.update { it.copy(deferTransferStart = enabled) }
    }

    fun setStorageMode(mode: TransferStorageMode) {
        prefs.edit().putString("storage_storage_mode", mode.name)
            .putBoolean("organize_transfers_by_date", mode == TransferStorageMode.BY_DAY).apply()
        _state.update { it.copy(storageMode = mode, existingExportRevision = it.existingExportRevision + 1L) }
        // 只扫描新档位自己的目录；不会把其它存放方式纳入已传判定。
        _state.value.transferDirUri?.let { uri ->
            viewModelScope.launch(Dispatchers.IO) { refreshExistingExportFiles(Uri.parse(uri), deleteParts = false) }
        }
    }

    /** 保存预览大图的全局旋转方向；任何照片和下次启动都复用。 */
    fun setPreviewRotationQuarterTurns(turns: Int) {
        val normalized = Math.floorMod(turns, 4)
        prefs.edit().putInt("preview_rotation_quarter_turns", normalized).apply()
        _state.update { it.copy(previewRotationQuarterTurns = normalized) }
    }

    /** 保存照片预览直方图档位；退出预览或重启 App 后继续沿用。 */
    fun setPreviewHistogramMode(mode: HistogramMode) {
        prefs.edit().putString("preview_histogram_mode", mode.name).apply()
        _state.update { it.copy(previewHistogramMode = mode) }
    }

    /** Hiding an editor disables its effect without changing already queued recipes. */
    fun setTransferPhotoEffectModules(mask: Int) {
        val next = effectivePhotoEffectModules(mask, LicenseManager.isPro.value)
        if (next == _state.value.transferPhotoEffectModules) return
        prefs.edit().putInt("photo_effect_modules", next).apply()
        _state.update { it.copy(transferPhotoEffectModules = next) }
        val snapshot = _state.value
        if (!next.showsPhotoEffect(PhotoEffectModule.GRAIN)) {
            // A draft may already have remembered newer detents than the committed recipe.
            // Hiding its editor disables grain without restoring the recipe's older intensity.
            setPhotoGrain(snapshot.photoGrain.copy(
                enabled = false,
                intensityPercent = snapshot.photoGrainIntensities[snapshot.photoGrain.style]
                    ?: snapshot.photoGrain.intensityPercent,
            ))
        }
        // Visibility is only an enable/disable gate. Re-saving the applied recipe here would
        // overwrite newer per-preset controls in an open editor, even for unrelated modules.
        if (snapshot.photoFilterEnabled && !next.showsPhotoEffect(PhotoEffectModule.FILTER)) {
            setPhotoFilterEnabled(false)
        }
        if (!next.showsPhotoEffect(PhotoEffectModule.LUT)) {
            com.ztransfer.lut.PhotoLutStore(getApplication()).save("transfer", null, null)
            _state.update { it.copy(photoLut = null) }
        }
        val border = snapshot.photoFrameBorderEnabled && next.showsPhotoEffect(PhotoEffectModule.FRAME)
        val watermark = snapshot.photoFrameWatermarkEnabled && next.showsPhotoEffect(PhotoEffectModule.WATERMARK)
        val decoration = snapshot.photoFrameEnabled && (border || (LicenseManager.isPro.value && watermark))
        prefs.edit().putBoolean("photo_frame_enabled", decoration)
            .putBoolean("photo_frame_border_enabled", border)
            .putBoolean("photo_frame_branding_enabled", watermark).apply()
        _state.update { it.copy(photoFrameEnabled = decoration, photoFrameBorderEnabled = border,
            photoFrameWatermarkEnabled = watermark) }

    }

    /** A runtime gate, not a destructive edit of the user's saved effect recipe. */
    fun setPhotoEffectsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("photo_effects_enabled", enabled).apply()
        _state.update { it.copy(photoEffectsEnabled = enabled) }
        photoGenerationQueue.reconsider()
    }

    fun setPhotoGrain(settings: PhotoGrainSettings) {
        val snapshot = _state.value
        val normalized = settings.normalized()
        val next = if (snapshot.transferPhotoEffectModules.showsPhotoEffect(PhotoEffectModule.GRAIN)) {
            normalized
        } else normalized.copy(enabled = false)
        val intensities = normalizedPhotoGrainIntensities(snapshot.photoGrainIntensities) +
            (next.style to next.intensityPercent)
        if (snapshot.photoGrain == next && snapshot.photoGrainIntensities == intensities) return
        photoGrainPreferences.save(next, intensities)
        _state.update { it.copy(photoGrain = next, photoGrainIntensities = intensities) }
    }

    /** Remember a draft detent without changing the recipe used by newly queued photos. */
    fun rememberPhotoGrainIntensity(style: PhotoGrainStyle, intensityPercent: Int) {
        val intensity = intensityPercent.coerceIn(0, 100)
        val snapshot = _state.value
        if (snapshot.photoGrainIntensities[style] == intensity) return
        val intensities = normalizedPhotoGrainIntensities(snapshot.photoGrainIntensities) +
            (style to intensity)
        photoGrainPreferences.rememberIntensity(style, intensity)
        _state.update { it.copy(photoGrainIntensities = intensities) }
    }

    fun setPhotoFrameEnabled(enabled: Boolean) {
        val snapshot = _state.value
        val effectiveWatermark = effectivePhotoFrameWatermark(
            isPro = LicenseManager.isPro.value,
            preference = snapshot.photoFrameWatermark,
            borderEnabled = snapshot.photoFrameBorderEnabled,
        )
        val restoreBorder = enabled &&
            !snapshot.photoFrameBorderEnabled && !effectiveWatermark.enabled
        val borderEnabled = if (restoreBorder) true else snapshot.photoFrameBorderEnabled
        prefs.edit()
            .putBoolean("photo_frame_enabled", enabled)
            .putBoolean("photo_frame_border_enabled", borderEnabled)
            .apply()
        _state.update { state ->
            state.copy(
                photoFrameEnabled = enabled,
                photoFrameBorderEnabled = borderEnabled,
            )
        }
    }

    /**
     * 二级页退出时一次提交边框与水印，避免逐字写偏好或让主设置短暂显示半套新配置。
     * 免费版即使绕过 UI 传入水印也会被忽略，只允许更新边框样式。
     */
    fun setPhotoFrameConfiguration(
        borderEnabled: Boolean,
        preset: PhotoFramePreset,
        watermark: PhotoFrameWatermark?,
    ) {
        val normalized = watermark
            ?.takeIf { LicenseManager.isPro.value }
            ?.let { normalizedPhotoFrameWatermarkPreference(it, borderEnabled) }
        val effectiveWatermark = normalized ?: effectivePhotoFrameWatermark(
            isPro = LicenseManager.isPro.value,
            preference = _state.value.photoFrameWatermark,
            borderEnabled = borderEnabled,
        )
        val decorationEnabled = borderEnabled || effectiveWatermark.enabled
        prefs.edit().apply {
            putBoolean("photo_frame_enabled", decorationEnabled)
            putBoolean("photo_frame_border_enabled", borderEnabled)
            putString("photo_frame_preset", preset.name)
            normalized?.let {
                // 沿用旧 key，升级用户原有的水印开关偏好无需迁移。
                putBoolean("photo_frame_branding_enabled", it.enabled)
                putString("photo_frame_watermark_content", it.content.name)
                putString("photo_frame_watermark_text", it.text)
                if (it.imageHash == null) {
                    remove("photo_frame_watermark_image_hash")
                } else {
                    putString("photo_frame_watermark_image_hash", it.imageHash)
                }
                putString("photo_frame_watermark_font", it.font.name)
                putInt("photo_frame_watermark_size", it.sizePercent)
                putInt(
                    PHOTO_FRAME_WATERMARK_SIZE_SCALE_VERSION_KEY,
                    PHOTO_FRAME_WATERMARK_SIZE_SCALE_VERSION,
                )
                putString("photo_frame_watermark_position", it.position.name)
                putString("photo_frame_watermark_color", it.color.name)
                putInt("photo_frame_watermark_opacity", it.opacityPercent)
                putString("photo_frame_watermark_effect", it.effect.name)
            }
        }.apply()
        _state.update {
            it.copy(
                photoFrameEnabled = decorationEnabled,
                photoFrameBorderEnabled = borderEnabled,
                photoFramePreset = preset,
                photoFrameWatermarkEnabled = normalized?.enabled
                    ?: it.photoFrameWatermarkEnabled,
                photoFrameWatermarkContent = normalized?.content
                    ?: it.photoFrameWatermarkContent,
                photoFrameWatermarkText = normalized?.text
                    ?: it.photoFrameWatermarkText,
                photoFrameWatermarkImageHash = if (normalized != null) {
                    normalized.imageHash
                } else {
                    it.photoFrameWatermarkImageHash
                },
                photoFrameWatermarkFont = normalized?.font
                    ?: it.photoFrameWatermarkFont,
                photoFrameWatermarkSizePercent = normalized?.sizePercent
                    ?: it.photoFrameWatermarkSizePercent,
                photoFrameWatermarkPosition = normalized?.position
                    ?: it.photoFrameWatermarkPosition,
                photoFrameWatermarkColor = normalized?.color
                    ?: it.photoFrameWatermarkColor,
                photoFrameWatermarkOpacityPercent = normalized?.opacityPercent
                    ?: it.photoFrameWatermarkOpacityPercent,
                photoFrameWatermarkEffect = normalized?.effect
                    ?: it.photoFrameWatermarkEffect,
            )
        }
    }

    fun setPhotoFilterEnabled(enabled: Boolean) {
        val canEnable = enabled && _state.value.selectedPhotoFilterId != null
        prefs.edit().putBoolean("photo_filter_enabled", canEnable).apply()
        if (canEnable) com.ztransfer.lut.PhotoLutStore(getApplication()).save("transfer", null, null)
        _state.update { it.copy(photoFilterEnabled = canEnable, photoLut = if (canEnable) null else it.photoLut) }
    }

    fun toggleFavoritePhotoFilter(filterId: String) {
        val catalogKey = photoFilterCatalogKey(filterId) ?: return
        if (isCustomPhotoFilterCatalogKey(catalogKey) && _state.value.photoFilters.none { it.id == filterId }) return
        val current = _state.value.favoritePhotoFilters
        val updated = if (current.any { it.catalogKey == catalogKey }) {
            current.filterNot { it.catalogKey == catalogKey }
        } else {
            current + FavoritePhotoFilter(catalogKey)
        }
        persistFavoritePhotoFilters(updated)
    }

    fun rememberTransferPhotoFilterIntensity(filterId: String, intensityPercent: Int) {
        val catalogKey = photoFilterCatalogKey(filterId) ?: return
        if (isCustomPhotoFilterCatalogKey(catalogKey) && _state.value.photoFilters.none { it.id == filterId }) return
        val intensity = normalizePhotoFilterIntensity(intensityPercent)
        val state = _state.value
        val intensities = state.transferPhotoFilterIntensities + (catalogKey to intensity)
        prefs.edit()
            .putString(
                PHOTO_FILTER_INTENSITIES_PREFERENCE_KEY,
                encodePhotoFilterIntensities(intensities),
            )
            .apply()
        _state.update {
            it.copy(transferPhotoFilterIntensities = intensities)
        }
    }

    /** Remember editor detents without changing the committed recipe or any queued task. */
    fun rememberTransferPhotoFilterAdjustments(filterId: String, adjustments: LutAdjustments) {
        val catalogKey = photoFilterCatalogKey(filterId) ?: return
        if (isCustomPhotoFilterCatalogKey(catalogKey) && _state.value.photoFilters.none { it.id == filterId }) return
        val current = _state.value.transferPhotoFilterAdjustments
        if (current[catalogKey] == adjustments) return
        val remembered = current + (catalogKey to adjustments)
        prefs.edit().putString(
            PHOTO_FILTER_ADJUSTMENTS_PREFERENCE_KEY,
            encodePhotoFilterAdjustments(remembered),
        ).apply()
        _state.update { it.copy(transferPhotoFilterAdjustments = remembered) }
    }

    fun toggleFavoriteFrameEffect(
        preset: PhotoFramePreset,
        watermark: PhotoFrameWatermark,
    ) {
        val current = _state.value.favoriteFrameEffects
        val updated = if (current.any { it.framePreset == preset }) {
            current.filterNot { it.framePreset == preset }
        } else {
            current + FavoriteFrameWatermarkEffect.capture(preset, watermark,
                    resolvedPhotoFrameMetadataSettings(_state.value.photoFrameMetadataSettings, preset).widthPercent,
                    resolvedPhotoFrameMetadataSettings(_state.value.photoFrameMetadataSettings, preset).backgroundBlurPercent,
                    resolvedPhotoFrameMetadataSettings(_state.value.photoFrameMetadataSettings, preset).backgroundMaskPercent)
        }
        persistFavoriteFrameEffects(updated)
    }

    fun updateFavoriteFrameEffect(
        preset: PhotoFramePreset,
        watermark: PhotoFrameWatermark,
    ) {
        val current = _state.value.favoriteFrameEffects
        if (current.none { it.framePreset == preset }) return
        val updated = current.map { favorite ->
            if (favorite.framePreset == preset) {
                FavoriteFrameWatermarkEffect.capture(preset, watermark,
                    resolvedPhotoFrameMetadataSettings(_state.value.photoFrameMetadataSettings, preset).widthPercent,
                    resolvedPhotoFrameMetadataSettings(_state.value.photoFrameMetadataSettings, preset).backgroundBlurPercent,
                    resolvedPhotoFrameMetadataSettings(_state.value.photoFrameMetadataSettings, preset).backgroundMaskPercent)
            } else {
                favorite
            }
        }
        persistFavoriteFrameEffects(updated)
    }

    private fun persistFavoritePhotoFilters(favorites: List<FavoritePhotoFilter>) {
        prefs.edit()
            .putString(
                FAVORITE_PHOTO_FILTERS_PREFERENCE_KEY,
                encodeFavoritePhotoFilters(favorites),
            )
            .apply()
        _state.update { it.copy(favoritePhotoFilters = favorites) }
    }

    private fun persistFavoriteFrameEffects(favorites: List<FavoriteFrameWatermarkEffect>) {
        prefs.edit()
            .putString(
                FAVORITE_FRAME_EFFECTS_PREFERENCE_KEY,
                encodeFavoriteFrameEffects(favorites),
            )
            .apply()
        _state.update { it.copy(favoriteFrameEffects = favorites) }
    }

    /** Register a parsed recipe without changing either editor's current selection. */
    fun registerPhotoFilter(preset: PhotoFilterPreset) {
        val canonical = BuiltInPhotoFilters.all.firstOrNull { it.id == preset.id } ?: run {
            val key = photoFilterCatalogKey(preset.id) ?: return
            if (!isCustomPhotoFilterCatalogKey(key)) return
            val parameters = when (photoNp3RecipeKind(preset.id)) {
                PhotoNp3RecipeKind.FLEXIBLE -> {
                    val source = preset.parameters as? Np3PhotoFilterParameters ?: return
                    source.copy(colorBands = source.colorBands.toList(), toneCurve = source.toneCurve?.copyOf())
                }
                PhotoNp3RecipeKind.CLASSIC -> {
                    val source = preset.parameters as? ClassicNp3PhotoFilterParameters ?: return
                    source.copy(toneCurve = source.toneCurve?.copyOf())
                }
                null -> return
            }
            preset.copy(parameters = parameters)
        }
        _state.update { state ->
            if (state.photoFilters.any { it.id == canonical.id }) state
            else state.copy(photoFilters = state.photoFilters + canonical)
        }
    }

    fun setPhotoFilterConfiguration(
        selectedId: String?,
        intensityPercent: Int,
        enabled: Boolean,
        lut: PhotoFilterSelection? = null,
        lutUri: String? = null,
        np3Uri: String? = null,
        adjustments: LutAdjustments? = null,
    ) {
        val current = _state.value
        val selectedPreset = current.photoFilters.firstOrNull { it.id == selectedId }
        val lutStore = com.ztransfer.lut.PhotoLutStore(getApplication())
        val np3Store = PhotoNp3Store(getApplication<Application>())
        // Ignore a delayed outgoing editor instead of restoring an old directory's recipe
        // or replacing a newer valid selection. Stores enforce the same boundary on disk.
        if (!lutStore.isSelectionCurrent("transfer", lut, lutUri)) return
        if (selectedPreset == null &&
            isCustomPhotoFilterCatalogKey(selectedId?.let(::photoFilterCatalogKey).orEmpty())) return
        if (!np3Store.isSelectionCurrent("transfer", selectedPreset, np3Uri)) return
        val validId = selectedPreset?.id
        val intensity = normalizePhotoFilterIntensity(intensityPercent)
        val appliedAdjustments = if (validId == null) LutAdjustments() else adjustments ?:
            if (validId == current.selectedPhotoFilterId) current.photoFilterAdjustments
            else photoFilterAdjustmentsFor(validId, current.transferPhotoFilterAdjustments)
        val active = enabled && validId != null && lut == null
        lutStore.save("transfer", lut, lutUri)
        np3Store.save("transfer", selectedPreset, np3Uri)
        validId?.let { rememberTransferPhotoFilterIntensity(it, intensity) }
        if (adjustments != null) validId?.let { rememberTransferPhotoFilterAdjustments(it, appliedAdjustments) }
        prefs.edit().apply {
            if (validId == null) remove("photo_filter_selected_id")
            else putString("photo_filter_selected_id", validId)
            putBoolean("photo_filter_enabled", active)
            val key = validId?.let(::photoFilterCatalogKey)
            putString(PHOTO_FILTER_APPLIED_ADJUSTMENTS_PREFERENCE_KEY,
                encodePhotoFilterAdjustments(if (key == null) emptyMap() else mapOf(key to appliedAdjustments)))
        }.apply()
        _state.update {
            it.copy(
                selectedPhotoFilterId = validId,
                photoFilterIntensityPercent = intensity,
                photoFilterAdjustments = appliedAdjustments,
                photoFilterEnabled = active,
                photoLut = lut,
            )
        }
    }

    /**
     * 将 Photo Picker 返回的临时 URI 复制为内容寻址的私有文件。调用方只持有摘要，原图随后
     * 被移动、删除或系统回收 URI 权限，都不会影响预览和导出。
     */
    fun importPhotoFrameWatermarkImage(
        sourceUri: Uri,
        onComplete: (Result<String>) -> Unit,
    ) {
        if (!LicenseManager.isPro.value) {
            onComplete(Result.failure(IllegalStateException("Custom watermark requires Pro")))
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                storePhotoFrameWatermarkImage(
                    context = getApplication(),
                    resolver = contentResolver,
                    sourceUri = sourceUri,
                )
            }
            onComplete(result)
        }
    }

    /** 应用内语言；写入状态后由 Compose 根节点原位替换本地化资源。 */
    fun setAppLanguage(tag: String) {
        prefs.edit().putString(AppLocale.PREF_KEY, tag).apply()
        _state.update { it.copy(appLanguage = tag) }
    }

    /** 应用筛选（类型/保护/评级/连拍/未传输/卡槽/日期）；评级选择仅当前会话生效。 */
    fun setFilters(requested: PhotoFilterCriteria) {
        val criteria = requested.copy(
            extensions = requested.extensions?.takeIf { it.isNotEmpty() },
            ratingDays = requested.ratingDays.takeIf { it in setOf(0, 1, 3, 5) }
                ?: PhotoFilterCriteria.DEFAULT_RATING_DAYS,
        )
        prefs.edit().apply {
            if (criteria.extensions == null) remove("filter_exts")
            else putStringSet("filter_exts", criteria.extensions)
            // Rating selection and its loader switch are deliberately not persisted. Clear keys
            // written by older builds so an upgrade cannot restore a stale rating filter.
            remove("filter_rating")
            remove("filter_rating_enabled")
            putInt("filter_rating_days", criteria.ratingDays)
            if (criteria.protectedOnly) putBoolean("filter_protected", true) else remove("filter_protected")
            if (criteria.burstOnly) putBoolean("filter_burst", true) else remove("filter_burst")
            if (criteria.untransferredOnly) putBoolean("filter_untransferred", true)
            else remove("filter_untransferred")
            // 卡槽不跨进程保存；顺手清理旧版本可能遗留的值。
            remove("filter_storage_slot")
            if (criteria.dateRange == null) {
                remove("filter_date_start")
                remove("filter_date_end")
            } else {
                putString("filter_date_start", criteria.dateRange.start.toString())
                putString("filter_date_end", criteria.dateRange.endInclusive.toString())
            }
        }.apply()
        _state.update {
            it.copy(
                filterExtensions = criteria.extensions,
                filterProtectedOnly = criteria.protectedOnly,
                filterRatingEnabled = criteria.ratingEnabled,
                filterRating = criteria.rating?.takeIf { it in 1..5 },
                filterRatingDays = criteria.ratingDays,
                filterBurstOnly = criteria.burstOnly,
                filterUntransferredOnly = criteria.untransferredOnly,
                filterStorageSlot = criteria.storageSlot,
                filterDateRange = criteria.dateRange,
            )
        }
    }

    /** 恢复文件页的整套默认筛选；日期和以后新增的默认项都以同一快照为准。 */
    fun clearFilters() = setFilters(PhotoFilterCriteria.Default)

    fun setTransferDirUri(uri: Uri) {
        contentResolver.takePersistableUriPermission(
            uri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        prefs.edit().putString("transfer_dir", uri.toString()).apply()
        invalidateDirectoryIndexes()
        primeDirectoryIndexScan(uri, deleteParts = false)
        _state.update {
            it.copy(
                transferDirUri = uri.toString(),
                existingExportIndex = ExportedOriginalIndex(),
                existingExportRevision = 0L,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            refreshExistingExportFiles(uri, deleteParts = false)
        }
    }

    /** Stores only non-default per-frame overrides; both effects editors keep separate stores. */
    fun setPhotoFrameMetadataSettings(
        preset: PhotoFramePreset,
        settings: PhotoFrameMetadataSettings?,
    ) {
        val normalized = settings?.let(::normalizePhotoFrameMetadataSettings)
        val current = _state.value.photoFrameMetadataSettings
        val updated = if (
            normalized == null || normalized == defaultPhotoFrameMetadataSettings(preset)
        ) {
            current - preset
        } else {
            current + (preset to normalized)
        }
        if (updated == current) return
        prefs.edit()
            .putString(
                PHOTO_FRAME_METADATA_SETTINGS_KEY,
                encodePhotoFrameMetadataSettings(updated),
            )
            .apply()
        _state.update { it.copy(photoFrameMetadataSettings = updated) }
        val width = normalized?.widthPercent ?: 100
        val favorites = _state.value.favoriteFrameEffects
        if (favorites.any { it.framePreset == preset && (it.frameWidthPercent != width || it.backgroundBlurPercent != (normalized?.backgroundBlurPercent ?: 100) || it.backgroundMaskPercent != (normalized?.backgroundMaskPercent ?: 100)) }) {
            persistFavoriteFrameEffects(favorites.map {
                if (it.framePreset == preset) it.copy(frameWidthPercent = width, backgroundBlurPercent = normalized?.backgroundBlurPercent ?: 100, backgroundMaskPercent = normalized?.backgroundMaskPercent ?: 100) else it
            })
        }
    }

    private fun rootDocumentUri(treeUri: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )

    private fun directoryIndexKey(treeUri: Uri, directoryUri: Uri): String =
        "${treeUri}|${DocumentsContract.getDocumentId(directoryUri)}"

    private fun childDirectories(treeUri: Uri, parentDirectoryUri: Uri): List<Pair<String, Uri>> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getDocumentId(parentDirectoryUri),
        )
        return contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            )
            val idIndex = cursor.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            )
            val mimeIndex = cursor.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            buildList {
                while (cursor.moveToNext()) {
                    if (cursor.getString(mimeIndex) != DocumentsContract.Document.MIME_TYPE_DIR) {
                        continue
                    }
                    val name = cursor.getString(nameIndex) ?: continue
                    val documentId = cursor.getString(idIndex) ?: continue
                    add(name to DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId))
                }
            }
        }.orEmpty()
    }

    private fun getOrCreateTransferDirectory(
        treeUri: Uri,
        rootDirectoryUri: Uri,
        name: String,
    ): Uri {
        require(isValidTransferFolderName(name)) { "Invalid transfer folder name: $name" }
        val key = "${treeUri}|$name"
        transferDirectories[key]?.let { return it }
        return synchronized(transferDirectories) {
            transferDirectories[key] ?: run {
                val existing = childDirectories(treeUri, rootDirectoryUri)
                    .firstOrNull { it.first.equals(name, ignoreCase = true) }
                    ?.second
                val directory = existing ?: DocumentsContract.createDocument(
                    contentResolver,
                    rootDirectoryUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    name,
                ) ?: childDirectories(treeUri, rootDirectoryUri)
                    .firstOrNull { it.first.equals(name, ignoreCase = true) }
                    ?.second
                ?: throw java.io.IOException("Cannot create dated transfer directory")
                transferDirectories[key] = directory
                directory
            }
        }
    }

    private fun primeDirectoryIndexScan(uri: Uri, deleteParts: Boolean) {
        val directoryUri = rootDocumentUri(uri)
        val key = directoryIndexKey(uri, directoryUri)
        synchronized(directoryIndexLock) {
            if (directoryIndexes.containsKey(key) || directoryIndexScans.containsKey(key)) return
            directoryIndexScans[key] = viewModelScope.async(Dispatchers.IO) {
                sweepAndIndexExisting(uri, directoryUri, deleteParts)
            }
        }
    }

    private suspend fun getDirectoryIndex(
        uri: Uri,
        deleteParts: Boolean = false,
    ): ExistingDirectoryIndex = getDirectoryIndex(
        treeUri = uri,
        directoryUri = rootDocumentUri(uri),
        deleteParts = deleteParts,
    )

    private suspend fun getDirectoryIndex(
        treeUri: Uri,
        directoryUri: Uri,
        deleteParts: Boolean = false,
    ): ExistingDirectoryIndex {
        val key = directoryIndexKey(treeUri, directoryUri)
        val scan = synchronized(directoryIndexLock) {
            directoryIndexes[key]?.let { return it }
            directoryIndexScans[key] ?: viewModelScope.async(Dispatchers.IO) {
                sweepAndIndexExisting(treeUri, directoryUri, deleteParts)
            }.also { directoryIndexScans[key] = it }
        }
        return try {
            val scanned = scan.await()
            synchronized(directoryIndexLock) {
                if (directoryIndexScans[key] === scan) {
                    directoryIndexScans.remove(key)
                    directoryIndexes[key] = scanned
                    scanned
                } else {
                    directoryIndexes[key] ?: scanned
                }
            }
        } catch (cancelled: CancellationException) {
            synchronized(directoryIndexLock) {
                if (directoryIndexScans[key] === scan) directoryIndexScans.remove(key)
            }
            throw cancelled
        } catch (error: Exception) {
            synchronized(directoryIndexLock) {
                if (directoryIndexScans[key] === scan) directoryIndexScans.remove(key)
            }
            throw error
        }
    }

    private fun invalidateDirectoryIndexes() = synchronized(directoryIndexLock) {
        directoryIndexes.clear()
        directoryIndexScans.clear()
        transferDirectories.clear()
        photoFrameDestinations.clear()
    }

    private fun invalidateDirectoryIndex(uri: Uri) = synchronized(directoryIndexLock) {
        val prefix = "${uri}|"
        directoryIndexes.keys.removeAll { it.startsWith(prefix) }
        directoryIndexScans.keys.removeAll { it.startsWith(prefix) }
        transferDirectories.keys.removeAll { it.startsWith(prefix) }
        photoFrameDestinations.keys.removeAll { it.startsWith(prefix) }
    }

    private suspend fun refreshExistingExportFiles(
        uri: Uri,
        deleteParts: Boolean,
    ) {
        try {
            val rootDirectoryUri = rootDocumentUri(uri)
            val directoryIndexes = buildList {
                add(null to getDirectoryIndex(uri, deleteParts))
                childDirectories(uri, rootDirectoryUri)
                    .asSequence()
                    .filter { child ->
                        val mode = _state.value.storageMode
                        mode == TransferStorageMode.BY_DAY && DATED_TRANSFER_FOLDER_REGEX.matches(child.first) ||
                            mode == TransferStorageMode.BY_TYPE && !child.first.equals(PHOTO_FRAME_OUTPUT_DIRECTORY, ignoreCase = true)
                    }
                    .forEach { (folderName, directoryUri) ->
                        add(folderName to getDirectoryIndex(uri, directoryUri, deleteParts))
                    }
            }
            val snapshot = _state.value
            if (snapshot.transferDirUri != uri.toString()) return
            var changed = false
            directoryIndexes.forEach { (destinationFolderName, directoryIndex) ->
                if (
                    snapshot.existingExportIndex.addAll(
                        entries = directoryIndex.exportedOriginalEntries { uri ->
                            PhotoFrameExporter.readOutputIdentity(contentResolver, uri)
                        },
                        destinationFolderName = destinationFolderName,
                    )
                ) {
                    changed = true
                }
            }
            if (changed) {
                _state.update { state ->
                    if (
                        state.transferDirUri == uri.toString() &&
                        state.existingExportIndex === snapshot.existingExportIndex
                    ) {
                        state.copy(existingExportRevision = state.existingExportRevision + 1L)
                    } else {
                        state
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 保留扫描期间由已完成传输写入的索引；新目录初始本来就是空映射。
        }
    }

    private fun recordExistingExport(
        uri: Uri,
        destinationFolderName: String?,
        name: String,
        size: Long,
        localUri: Uri,
    ) {
        val snapshot = _state.value
        // 目录选择器在传输期间仍可能被打开；旧目录任务完成后绝不能污染新目录索引。
        if (snapshot.transferDirUri != uri.toString()) return
        if (
            !snapshot.existingExportIndex.add(
                fileName = name,
                size = size,
                destinationFolderName = destinationFolderName,
                uriString = localUri.toString(),
            )
        ) {
            return
        }
        _state.update { state ->
            if (
                state.transferDirUri == uri.toString() &&
                state.existingExportIndex === snapshot.existingExportIndex
            ) {
                state.copy(existingExportRevision = state.existingExportRevision + 1L)
            } else {
                state
            }
        }
    }

    private fun forgetExistingExport(
        treeUri: Uri,
        destinationFolderName: String?,
        entry: IndexedExistingFile<Uri>,
    ) {
        val snapshot = _state.value
        if (snapshot.transferDirUri != treeUri.toString()) return
        if (!snapshot.existingExportIndex.remove(
                fileName = entry.displayName,
                size = entry.size,
                destinationFolderName = destinationFolderName,
                uriString = entry.value.toString(),
            )
        ) return
        _state.update { state ->
            if (state.transferDirUri == treeUri.toString() &&
                state.existingExportIndex === snapshot.existingExportIndex
            ) {
                state.copy(existingExportRevision = state.existingExportRevision + 1L)
            } else state
        }
    }

    private suspend fun findVerifiedOriginal(
        directoryIndex: ExistingDirectoryIndex,
        file: NikonCamera.FileInfo,
        treeUri: Uri,
        destinationFolderName: String?,
    ): LocalOriginal? {
        // A genuinely new download retains the old in-memory fast path: no provider call or
        // dispatcher switch. Only a candidate that would otherwise skip download is checked.
        if (!directoryIndex.containsOriginal(file)) return null
        return withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            directoryIndex.findOriginal(
                file = file,
                verify = { cached ->
                    context.ensureActive()
                    val actual = readExistingOriginalDocument(contentResolver, cached.value)
                    context.ensureActive()
                    actual?.let {
                        cached.copy(
                            displayName = it.displayName?.takeIf(String::isNotBlank) ?: cached.displayName,
                            size = it.size ?: cached.size,
                        )
                    }
                },
                onInvalidated = { stale ->
                    forgetExistingExport(treeUri, destinationFolderName, stale)
                    log { "DL_EXISTING_INVALIDATED file=${stale.displayName}" }
                },
            )
        }
    }

    // Queue entry points and reservations are owned by the main thread. The volatile reservation
    // is also checked immediately before sending the command on the camera IO dispatcher.
    @Volatile private var previewDeleteReservation: Set<Int> = emptySet()
    private var startQueueAfterPreviewDelete: (() -> Unit)? = null

    private fun isPreviewDeleteBlocked(files: List<NikonCamera.FileInfo>): Boolean {
        val state = _state.value
        return files.any { blocksPreviewCameraDelete(it, state.isTransferring, state.tasks) }
    }

    @androidx.annotation.MainThread
    internal fun submitPreviewCameraDelete(
        camera: NikonCamera,
        files: List<NikonCamera.FileInfo>,
        trace: (String) -> Unit,
        holdPreviewActivity: () -> java.io.Closeable,
        stillCurrent: () -> Boolean,
        onResult: (List<PreviewPhotoDeleteResult>) -> Unit,
    ) {
        val blocked = when {
            previewDeleteReservation.isNotEmpty() -> "another-delete-reserved"
            isPreviewDeleteBlocked(files) -> "transfer-active-or-photo-queued"
            transferJob?.isCompleted == false -> "transfer-job-draining"
            else -> null
        }
        if (blocked != null) {
            trace("blocked: $blocked")
            onResult(List(files.size) { PreviewPhotoDeleteResult.Busy })
            return
        }
        val reserved = files.mapTo(HashSet()) { it.handle }
        previewDeleteReservation = reserved
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                // Keep the catalog paused through the result even if the overlay leaves.
                holdPreviewActivity().use {
                    onResult(camera.deletePreviewPhotos(files, trace) {
                        when {
                            previewDeleteReservation !== reserved -> {
                                trace("blocked: delete-reservation-changed")
                                false
                            }
                            isPreviewDeleteBlocked(files) -> {
                                trace("blocked: transfer-active-or-photo-queued")
                                false
                            }
                            else -> stillCurrent()
                        }
                    })
                }
            } finally {
                camera.finishPreviewDelete()
                previewDeleteReservation = emptySet()
                val start = startQueueAfterPreviewDelete
                startQueueAfterPreviewDelete = null
                start?.invoke()
            }
        }
    }

    fun addToQueue(files: List<NikonCamera.FileInfo>, cameraProvider: () -> NikonCamera?,
        cropRecipe: com.ztransfer.crop.JpegCropSelection? = null) {
        require(cropRecipe == null || (files.size == 1 && isJpegPhotoName(files.single().fileName)))
        val snapshot = _state.value
        val dirUri = snapshot.transferDirUri ?: return
        val newTasks = createQueueTasks(
            files = files.filterNot { it.handle in previewDeleteReservation },
            photoFrameEnabled = snapshot.photoFrameEnabled,
            photoFrameBorderEnabled = snapshot.photoFrameBorderEnabled,
            photoFramePreset = snapshot.photoFramePreset,
            photoFrameWatermark = snapshot.photoFrameWatermark,
            photoFrameMetadataSettings = resolvedPhotoFrameMetadataSettings(
                snapshot.photoFrameMetadataSettings,
                snapshot.photoFramePreset,
            ),
            photoFilter = snapshot.photoFilterSelection,
            storageMode = snapshot.storageMode,
            photoGrain = snapshot.photoGrain,
            photoEffectsEnabled = snapshot.photoEffectsEnabled,
        )
        val admittedTasks = if (cropRecipe == null) newTasks else newTasks.map { it.copy(cropRecipe = cropRecipe) }
        if (admittedTasks.isEmpty()) return
        _state.update { state ->
            state.withTaskStructure(state.tasks + admittedTasks)
        }
        pendingTransferQueue.addAll(admittedTasks)
        val queueState = _state.value
        if (
            shouldRunQueueAfterEnqueue(
                deferTransferStart = queueState.deferTransferStart,
                isTransferring = queueState.isTransferring,
                pauseAfterCurrent = queueState.pauseAfterCurrent,
            )
        ) {
            processQueue(dirUri, cameraProvider)
        }
    }

    /** 自动入口不改变手动重复导出的语义，只避免同一次新增事件与现有任务撞车。 */
    fun addNewMediaToQueue(
        files: List<NikonCamera.FileInfo>,
        cameraProvider: () -> NikonCamera?,
    ): List<NikonCamera.FileInfo> {
        val snapshot = _state.value
        if (snapshot.autoTransferMode == AutoTransferMode.OFF || snapshot.transferDirUri == null) return emptyList()
        if (cameraProvider() == null) return emptyList()
        val queued = snapshot.tasks.asSequence().filter { it.cropRecipe == null }
            .mapTo(HashSet()) { it.file.autoTransferIdentity() }
        val candidates = files.asSequence()
            .filter { snapshot.autoTransferMode.accepts(it.fileName) && it.handle !in previewDeleteReservation }
            .distinctBy { it.autoTransferIdentity() }
            .filterNot { it.autoTransferIdentity() in queued }
            .toList()
        if (candidates.isNotEmpty()) addToQueue(candidates, cameraProvider)
        return candidates
    }

    /** Starts every existing WAITING task. This explicit action also releases a manual pause. */
    fun startPendingTransfers(cameraProvider: () -> NikonCamera?) {
        val snapshot = _state.value
        if (snapshot.isTransferring) {
            log { "QUEUE_START_SKIP reason=state-transferring" }
            return
        }
        val dirUri = snapshot.transferDirUri ?: run {
            log { "QUEUE_START_SKIP reason=no-directory" }
            return
        }
        val waiting = snapshot.tasks.count { it.status == TransferStatus.WAITING }
        if (waiting == 0) {
            log { "QUEUE_START_SKIP reason=no-waiting" }
            return
        }
        log { "QUEUE_START waiting=$waiting" }
        _state.update { it.copy(pauseAfterCurrent = false) }
        processQueue(dirUri, cameraProvider)
    }

    /** The active task is never interrupted; the scheduler observes this before claiming the next. */
    fun requestPauseAfterCurrent() {
        _state.update { state ->
            if (state.isTransferring) state.copy(pauseAfterCurrent = true) else state
        }
    }

    private fun processQueue(dirUri: String, cameraProvider: () -> NikonCamera?) {
        if (previewDeleteReservation.isNotEmpty()) {
            startQueueAfterPreviewDelete = {
                if (_state.value.transferDirUri == dirUri &&
                    _state.value.tasks.any { it.status == TransferStatus.WAITING }
                ) processQueue(dirUri, cameraProvider)
            }
            return
        }
        log {
            "QUEUE_REQUEST waiting=${_state.value.tasks.count { it.status == TransferStatus.WAITING }} " +
                "transferring=${_state.value.isTransferring} activeJob=${transferJob?.isActive == true}"
        }
        // 手动暂停是队列总闸门：除“开始”会先显式解除外，重试等任何旁路都不能偷偷恢复队列。
        if (_state.value.pauseAfterCurrent) {
            log { "QUEUE_SKIP reason=paused" }
            return
        }
        if (transferJob?.isActive == true) {
            log { "QUEUE_SKIP reason=active-job" }
            return
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
                val self = coroutineContext[Job]
                var serviceStarted = false
                var stoppedAfterCurrent = false

                try {
                    val prepareStartedAt = android.os.SystemClock.elapsedRealtime()
                    log { "QUEUE_PREP start" }
                    // Keep the rename fallback decision local to this queue. A failed rename in
                    // an earlier queue must not force every later queue through the riskier SAF
                    // copy path forever.
                    var renameBroken = false
                    val uri = Uri.parse(dirUri)
                    val rootDirectoryUri = rootDocumentUri(uri)
                // Huawei Harmony's SAF provider has exhibited intermittent content
                // corruption in the provider copy path.  Keep its compatibility path
                // isolated; every other Android build continues to use the existing
                // resumable SAF flow unchanged.
                val harmonyStorage = harmonyDetection.enabled
                if (harmonyStorage) cleanupHarmonyStaging()

                // 队列启动前先校验传输目录仍然存在且可访问：目录被删除/改名/换存储后，
                // 后续 createDocument 会抛 "Missing file for primary:..." 这类系统原始
                // 错误直接漏到界面上。失效则清掉设置——用户下次点图会被既有引导
                //（未设目录自动弹设置面板）带去重新选择。
                val dirValid = withContext(Dispatchers.IO) {
                    try {
                        contentResolver.query(
                            rootDirectoryUri,
                            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                            null, null, null
                        )?.use { true } ?: false
                    } catch (_: Exception) {
                        false
                    }
                }
                log {
                    "QUEUE_PREP directory=${if (dirValid) "ok" else "invalid"} " +
                        "elapsed=${android.os.SystemClock.elapsedRealtime() - prepareStartedAt}ms"
                }
                if (!dirValid) {
                    pendingTransferQueue.clear()
                    invalidateDirectoryIndex(uri)
                    prefs.edit().remove("transfer_dir").apply()
                    // 文案只取一次：str() 每次都要构建配置上下文，放 map 里会按任务数重复执行
                    //（update 遇 CAS 重试还会整体重跑）。
                    val dirInvalidMsg = str(R.string.error_dir_invalid)
                    _state.update { s ->
                        s.copy(
                            transferDirUri = null,
                            tasks = s.tasks.map {
                                if (it.status == TransferStatus.WAITING) {
                                    it.copy(status = TransferStatus.FAILED, error = dirInvalidMsg)
                                } else it
                            }
                        )
                    }
                    return@launch   // finally 负责复位 isTransferring（前台服务尚未启动）
                }

                // 启动/选目录时已建立索引；这里复用同一单飞结果。正常连续队列不再重复
                // query SAF，后续成功文件和断点文件会增量写回该索引。
                val rootDirectoryIndex = getDirectoryIndex(uri, deleteParts = false)
                if (harmonyStorage) {
                    val abandoned = withContext(Dispatchers.IO) { harmonyPublications.pending() }
                    for (entry in abandoned) discardHarmonyPublication(entry)
                }
                log {
                    "QUEUE_READY harmony=$harmonyStorage method=${harmonyDetection.method} " +
                        "elapsed=${android.os.SystemClock.elapsedRealtime() - prepareStartedAt}ms"
                }
                var taskToRecheck: TransferTask? = null
                while (true) {
                    // Pause is deliberately checked only at task boundaries. The current PTP
                    // object always finishes normally; no Cancel packet or socket teardown is sent.
                    if (
                        shouldPauseBeforeNextTransfer(
                            pauseAfterCurrent = _state.value.pauseAfterCurrent,
                            isRecheckingCurrentTask = taskToRecheck != null,
                        )
                    ) {
                        stoppedAfterCurrent = true
                        break
                    }
                    // 待传队列与历史展示列表分离，取下一项为 O(1)，不会随着已完成历史增长
                    // 反复从列表头扫描。同一 handle 的不同装饰任务仍由 taskId 独立标识。
                    val task = taskToRecheck?.also { taskToRecheck = null }
                        ?: pendingTransferQueue.takeFirst()
                        ?: break
                    val taskId = task.taskId
                    val handle = task.file.handle
                    val destinationDirectoryUri = task.destinationFolderName?.let { folderName ->
                        withContext(Dispatchers.IO) {
                            getOrCreateTransferDirectory(uri, rootDirectoryUri, folderName)
                        }
                    } ?: rootDirectoryUri

                    val directoryIndex = if (destinationDirectoryUri == rootDirectoryUri) {
                        rootDirectoryIndex
                    } else {
                        getDirectoryIndex(uri, destinationDirectoryUri, deleteParts = false)
                    }

                    // 第一查：原片存在就直接引用，不再区分“下载任务/边框任务”。
                    val localOriginal = try {
                        findVerifiedOriginal(directoryIndex, task.file, uri, task.destinationFolderName)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        // A provider outage/permission error is not proof that an original was
                        // deleted. Keep its index entry and fail only this task for explicit retry.
                        if (pendingTransferQueue.consumeWithdrawal(taskId)) continue
                        log { "DL_EXISTING_CHECK_FAIL file=${task.file.fileName} error=${error.javaClass.simpleName}" }
                        updateTask(taskId) {
                            it.copy(status = TransferStatus.FAILED, error = str(R.string.error_open_file), speed = 0)
                        }
                        continue
                    }
                    // Verification may suspend while the task is still WAITING. Honor a clear
                    // or single-card removal before either the skip or fresh-download path.
                    if (pendingTransferQueue.consumeWithdrawal(taskId)) continue
                    if (localOriginal != null) {
                        log { "DL_SKIP existing: ${task.file.fileName}" }
                        recordExistingExport(
                            uri = uri,
                            destinationFolderName = task.destinationFolderName,
                            name = localOriginal.displayName,
                            size = localOriginal.size,
                            localUri = localOriginal.uri,
                        )
                        if (pendingTransferQueue.consumeWithdrawal(taskId)) continue
                        val preset = task.framePreset
                        val filter = task.photoFilterRequested
                        val effectsEnabled = _state.value.photoEffectsEnabled
                        val needsGeneration = task.needsPhotoGeneration(effectsEnabled)
                        updateTask(taskId) {
                            it.copy(
                                status = TransferStatus.COMPLETED,
                                skipped = !needsGeneration,
                                progress = 1f,
                                downloaded = localOriginal.size,
                                savedOriginalOutput = SavedOriginalOutput(localOriginal.uri.toString(), uri.toString(), destinationDirectoryUri.toString(), localOriginal.displayName),
                                speed = 0,
                            ).let { completed ->
                                when {
                                    needsGeneration -> completed.queueFrameGeneration(pendingCheck = true)
                                    !effectsEnabled -> completed.skipFrameGeneration()
                                    else -> completed
                                }
                            }
                        }
                        if (needsGeneration) {
                            // TransferService defers an early stop until startForeground succeeds.
                            // Directory preparation and derivative checks now belong to generation.
                            if (!serviceStarted) {
                                TransferService.start(getApplication(), useWifi = false)
                                serviceStarted = true
                            }
                            handoffPhotoGeneration(taskId) {
                                launchPhotoFrameExport(
                                    taskId = taskId,
                                    treeUri = uri,
                                    destinationParentUri = destinationDirectoryUri,
                                    sourceUri = localOriginal.uri,
                                    sourceName = localOriginal.displayName,
                                    preset = preset ?: PhotoFramePreset.MIST,
                                    borderEnabled = preset != null && task.frameBorderRequested,
                                    metadataSettings = task.frameMetadataSettings
                                        ?: defaultPhotoFrameMetadataSettings(preset ?: PhotoFramePreset.MIST),
                                    watermarkRequested = task.frameWatermarkRequested,
                                    decorationRequested = preset != null,
                                    filterRequested = filter,
                                    grainRequested = task.photoGrainRequested,
                                    skipIfExisting = true,
                                    metadataFile = task.file,
                                    metadataCamera = cameraProvider(),
                                    cropRecipe = task.cropRecipe,
                                    savedCropOutput = task.savedCropOutput,
                                )
                            }
                        }
                        continue
                    }

                    // 免费版每日完成数已达上限：停止发起新传输，在任务卡片上标注原因。
                    // 检查放在"已存在跳过"之后——跳过不占额度，到了上限也照常放行。
                    if (LicenseManager.transferLimitReached()) {
                        updateTask(taskId) {
                            it.copy(
                                status = TransferStatus.FAILED,
                                error = str(R.string.transfer_limit_reached),
                                speed = 0
                            )
                        }
                        continue
                    }

                    // 免费版单文件超限（>400MB，长视频/RAW 连拍段）：同样入队不拦、
                    // 轮到才检，卡片标注引导解锁后跳过，队列继续传后面的。
                    // >4GB 对象的 size 是哨兵值，数值上必然超限，一并拦住。
                    if (LicenseManager.freeSizeLimitExceeded(task.file.size)) {
                        updateTask(taskId) {
                            it.copy(
                                status = TransferStatus.FAILED,
                                error = str(
                                    R.string.transfer_size_limit,
                                    LicenseManager.FREE_MAX_FILE_BYTES / (1024 * 1024)
                                ),
                                speed = 0
                            )
                        }
                        continue
                    }

                    // 每个任务开始时现取相机实例：中途掉线重连后，后续任务用的是新连接，
                    // 而不是队列启动时捕获的旧实例（旧实例 socket 已死，只会全部快速失败）。
                    val camera = cameraProvider()
                    if (camera == null) {
                        log { "QUEUE_CAMERA_NULL file=${task.file.fileName}" }
                        updateTask(taskId) {
                            it.copy(status = TransferStatus.FAILED, error = str(R.string.camera_not_connected), speed = 0)
                        }
                        continue
                    }

                    val videoTransfer = supportsVideoResume(task.file.fileName)
                    // 断点续传：检查是否存在上次传输留下的、【身份令牌匹配】的半成品文件。
                    var resumeOffset = 0L
                    var fileDocUri: Uri? = null
                    val harmonyStageFile = if (harmonyStorage) {
                        harmonyStagingFile(task.taskId, task.file.fileName)
                    } else {
                        null
                    }
                    var harmonyPublication: com.ztransfer.storage.PendingPublicationJournal.Entry? = null
                    val transferFingerprint = if (harmonyStorage) TransferFingerprint() else null
                    if (!harmonyStorage && !videoTransfer) {
                        directoryIndex.partFor(task.file.fileName)?.let { deleteQuietly(it.uri) }
                        directoryIndex.removePart(task.file.fileName)
                    }
                    val partFile = if (harmonyStorage) {
                        // Harmony uses a fresh private staging file for every attempt.
                        // Its SAF .nkpart files are deliberately not resumed or reused.
                        directoryIndex.partFor(task.file.fileName)?.let { deleteQuietly(it.uri) }
                        directoryIndex.removePart(task.file.fileName)
                        null
                    } else {
                        directoryIndex.partFor(task.file.fileName)
                            ?.takeIf { it.token == identityToken(task.file) }
                    }
                    if (partFile != null) {
                        val partSize = partFile.size
                        // task.file.size 对 >4GB 文件是 SIZE_UNKNOWN 哨兵，绝不能拿它当真实大小比较。
                        val sizeKnown = task.file.size > 0 && task.file.size != PtpConstants.SIZE_UNKNOWN
                        if (sizeKnown && partSize == task.file.size) {
                            // 半成品与完整大小严格相等：上次下载完在改名前崩了，直接改名跳过下载。
                            // 仅在大小【已知】时走此捷径——SIZE_UNKNOWN 下 partSize>=哨兵会把
                            // 4.3GB 的截断视频误判为完整，造成静默数据丢失。
                            log { "DL_RESUME_COMPLETE: ${task.file.fileName} partSize=$partSize" }
                            val finalName = task.file.fileName
                            var renamed = renameQuietly(partFile.uri, finalName)
                            if (renamed == null) {
                                // 改名失败：复用已有副本逻辑
                                for (n in 1..99) {
                                    val candidate = suffixedName(finalName, n)
                                    if (directoryIndex.containsDisplayName(candidate)) continue
                                    renamed = renameQuietly(partFile.uri, candidate)
                                    if (renamed != null) break
                                }
                            }
                            if (renamed != null) {
                                val savedName = displayNameOf(renamed) ?: finalName
                                directoryIndex.addFile(savedName, partSize, renamed)
                                directoryIndex.removePart(task.file.fileName)
                                recordExistingExport(
                                    uri = uri,
                                    destinationFolderName = task.destinationFolderName,
                                    name = savedName,
                                    size = partSize,
                                    localUri = renamed,
                                )
                                if (pendingTransferQueue.consumeWithdrawal(taskId)) continue
                                // 回到循环顶部，统一走“原片存在 → 检查边框”的同一条路径。
                                // 使用本地槽立即复查，不能放回队尾改变用户看到的 FIFO 顺序。
                                taskToRecheck = task
                                continue
                            } else {
                                // 改不了，删半成品让正常路径重下
                                deleteQuietly(partFile.uri)
                                directoryIndex.removePart(task.file.fileName)
                            }
                        } else if (partSize >= RESUME_CHUNK_SIZE && (!sizeKnown || partSize < task.file.size)) {
                            // 半成品够大（≥1 块）且未完整：从块边界续传。大小未知(>4GB)也允许——
                            // 由协议层用 GetObjectSize 解析真实大小后做全文件完整性校验。
                            resumeOffset = (partSize / RESUME_CHUNK_SIZE) * RESUME_CHUNK_SIZE
                            fileDocUri = partFile.uri
                            log { "DL_RESUME: ${task.file.fileName} partSize=$partSize resumeOffset=$resumeOffset" }
                        } else {
                            // 不足一个续传块（当前 4MB）或异常半成品，删掉重建。
                            deleteQuietly(partFile.uri)
                            directoryIndex.removePart(task.file.fileName)
                        }
                    }

                    // 断点改名/清理会切到 IO 线程；任务在这期间仍显示 WAITING，用户可以撤回。
                    // 所有这类预处理结束后统一消费撤回标记，绝不能把 CANCELLED 再改回传输中。
                    if (pendingTransferQueue.consumeWithdrawal(taskId)) continue

                    // 完成所有“无需下载即可结束”的检查后，才进入传输态并发布高频进度，
                    // 避免完整断点文件仅改名时出现假进度或前台通知闪动。
                    updateTask(taskId) { it.copy(status = TransferStatus.TRANSFERING) }
                    _activeTransferProgress.value = ActiveTransferProgress(
                        taskId = taskId,
                        retainedBytesPerSecond = lastValidTransferSpeed,
                    )
                    log { "DL_BEGIN: ${task.file.fileName} handle=$handle size=${task.file.size}" }

                    // 首个真正要下载的文件才拉起前台服务（全部命中"已存在"时不必启动，避免通知闪一下）。
                    if (!serviceStarted) {
                        TransferService.start(
                            getApplication(),
                            useWifi = camera.connectionType == CameraConnectionType.WIFI
                        )
                        serviceStarted = true
                    }

                    try {
                        var cameraHeaderPrefix: ByteArray? = null
                        // SAF 的建文件/开流/关闭冲刷都是跨进程 Binder + 磁盘 IO，放 IO 线程，
                        // 不在主线程随每个文件抖一下（状态更新经 StateFlow.update，线程安全）。
                        val result = withContext(Dispatchers.IO) {
                            val speedDisplaySampler = TransferSpeedDisplaySampler()
                            val downloadTo: suspend (java.io.OutputStream) -> Result<NikonCamera.DownloadStats> = { out ->
                                camera.downloadToFile(
                                    handle, out,
                                    onProgress = { progress ->
                                        val speed = progress.bytesPerSecond
                                        val retainedSpeed = retainLastValidTransferSpeed(
                                            previous = lastValidTransferSpeed,
                                            sample = speed,
                                        )
                                        lastValidTransferSpeed = retainedSpeed
                                        val displayedSpeed = speedDisplaySampler.sample(
                                            bytesPerSecond = speed,
                                            nowMs = android.os.SystemClock.elapsedRealtime(),
                                        )
                                        _activeTransferProgress.update { active ->
                                            if (active?.taskId != taskId) return@update active
                                            active.copy(
                                                fraction = if (progress.total > 0) {
                                                    (progress.downloaded.toDouble() / progress.total)
                                                        .toFloat()
                                                        .coerceIn(0f, 1f)
                                                } else {
                                                    0f
                                                },
                                                downloaded = progress.downloaded,
                                                bytesPerSecond = displayedSpeed,
                                                retainedBytesPerSecond = retainLastValidTransferSpeed(
                                                    active.retainedBytesPerSecond,
                                                    displayedSpeed,
                                                ),
                                            )
                                        }
                                    },
                                    videoTransfer = videoTransfer,
                                    resumeOffset = resumeOffset,
                                    totalSize = task.file.size,
                                    // 协议层在首个数据命令前读取一次，随后整张文件固定该策略。
                                    preferHighThroughputAtStart = { preferHighThroughputTransfers },
                                    onBytesReceived = transferFingerprint?.let { fingerprint ->
                                        { bytes, offset, count -> fingerprint.update(bytes, offset, count) }
                                    },
                                    captureHeader = task.framePreset != null &&
                                        task.frameBorderRequested &&
                                        (task.frameMetadataSettings ?: defaultPhotoFrameMetadataSettings(task.framePreset))
                                            .requiresCameraMetadata &&
                                        isJpegPhotoName(task.file.fileName),
                                )
                            }
                            val downloadResult = if (harmonyStorage) {
                                val stage = checkNotNull(harmonyStageFile)
                                stage.parentFile?.mkdirs()
                                if (stage.exists() && !stage.delete()) {
                                    throw Exception(str(R.string.error_open_file))
                                }
                                java.io.BufferedOutputStream(
                                    java.io.FileOutputStream(stage),
                                    1024 * 1024,
                                ).use { out -> downloadTo(out) }
                            } else {
                                if (fileDocUri == null) {
                                    // 新建临时文件
                                    val createdUri = DocumentsContract.createDocument(
                                        contentResolver,
                                        destinationDirectoryUri,
                                        getMimeType(task.file.fileName),
                                        partFileName(task.file)
                                    ) ?: throw Exception(str(R.string.error_create_file))
                                    fileDocUri = createdUri
                                    directoryIndex.addPart(
                                        task.file.fileName,
                                        PartInfo(
                                            uri = createdUri,
                                            size = 0L,
                                            token = identityToken(task.file),
                                        ),
                                    )
                                }

                                // 续传时用 ParcelFileDescriptor "rw" 模式实现 seekable 写入；
                                // 新文件用 openOutputStream（截断写入，行为不变）。
                                val outputStream: java.io.OutputStream
                                if (resumeOffset > 0) {
                                    val pfd = contentResolver.openFileDescriptor(fileDocUri!!, "rw")
                                        ?: throw Exception(str(R.string.error_open_file))
                                    val fos = ParcelFileDescriptor.AutoCloseOutputStream(pfd)
                                    fos.channel.position(resumeOffset)
                                    outputStream = fos
                                } else {
                                    outputStream = contentResolver.openOutputStream(fileDocUri!!)
                                        ?: throw Exception(str(R.string.error_open_file))
                                }
                                java.io.BufferedOutputStream(outputStream, 1024 * 1024).use { out -> downloadTo(out) }
                            }
                            cameraHeaderPrefix = downloadResult.getOrNull()?.headerPrefix
                            downloadResult
                        }
                        // Harmony stage is private to the app until its complete bytes have
                        // been read back and matched with the protocol fingerprint.
                        val createdUri = fileDocUri
                        val receivedResult = transferFingerprint?.finish()
                        val harmonyStageResult = if (harmonyStorage && result.isSuccess) {
                            fingerprintHarmonyFile(checkNotNull(harmonyStageFile))
                        } else {
                            null
                        }
                        val harmonyStageError = if (harmonyStorage && result.isSuccess) {
                            val stats = result.getOrThrow()
                            val received = checkNotNull(receivedResult)
                            when {
                                received.bytes != stats.bytes -> "received=${received.bytes} stats=${stats.bytes}"
                                harmonyStageResult == null -> "stage-read-failed"
                                !sameFingerprint(received, harmonyStageResult) -> "R_vs_T=CONTENT_MISMATCH"
                                else -> null
                            }
                        } else {
                            null
                        }

                        result.fold(
                            onSuccess = { stats ->
                                if (harmonyStageError != null) {
                                    updateTask(taskId) {
                                        it.copy(
                                            status = TransferStatus.FAILED,
                                            error = str(R.string.transfer_temp_source_error),
                                            speed = 0,
                                        )
                                    }
                                    return@fold
                                }
                                PhotoGenerationProbe.note(
                                    category = "FRAME-META",
                                    message = "original download complete bytes=${stats.bytes} " +
                                        "headerBytes=${cameraHeaderPrefix?.size ?: 0}",
                                )
                                // 下载完整 → 把临时名改成真正文件名（相机上报的文件名即为准）。
                                val finalName = directoryIndex.reserveDisplayName(task.file.fileName, ::suffixedName)
                                try {
                                    var savedName = finalName
                                    var originalSaveMode = if (harmonyStorage) {
                                        "harmony_private_copy"
                                    } else if (renameBroken) {
                                        "full_copy"
                                    } else {
                                        "rename"
                                    }
                                    var renamedUri: Uri? = if (harmonyStorage || renameBroken) {
                                        null
                                    } else {
                                        renameQuietly(checkNotNull(createdUri), finalName) {
                                            // Execute before returning across the cancellable dispatcher boundary.
                                            fileDocUri = null
                                        }
                                    }
                                    var saveError: Throwable? = null
                                    var harmonyFinalResult: FingerprintResult? = null
                                    if (harmonyStorage) {
                                        // Field reports show the Harmony provider randomly persists
                                        // wrong bytes for ~2-4% of writes, while the private stage
                                        // stays intact. Republish from the verified stage instead of
                                        // failing the photo and making the user retry.
                                        for (attempt in 1..HARMONY_PUBLISH_ATTEMPTS) {
                                            val copied = copyHarmonyStageAsFallback(
                                                destinationDirectoryUri,
                                                checkNotNull(harmonyStageFile),
                                                finalName,
                                                getMimeType(finalName),
                                                stats.bytes,
                                                onCreated = { harmonyPublication = it },
                                            )
                                            val candidate = copied.getOrNull()
                                            if (candidate == null) {
                                                saveError = copied.exceptionOrNull()
                                                break
                                            }
                                            val finalResult = fingerprintHarmonyUri(candidate)
                                            harmonyFinalResult = finalResult
                                            if (finalResult != null && harmonyStageResult != null &&
                                                sameFingerprint(harmonyStageResult, finalResult)
                                            ) {
                                                saveError = null
                                                renamedUri = candidate
                                                savedName = displayNameOf(candidate) ?: finalName
                                                break
                                            }
                                            val reason = if (finalResult == null) {
                                                "final-read-failed"
                                            } else {
                                                "T_vs_F=CONTENT_MISMATCH"
                                            }
                                            log {
                                                "HARMONY_PUBLISH_VERIFY attempt=$attempt reason=$reason " +
                                                    "provider=${candidate.authority} " +
                                                    "expected=${harmonyStageResult?.bytes}/${harmonyStageResult?.sha256} " +
                                                    "actual=${finalResult?.bytes}/${finalResult?.sha256}"
                                            }
                                            saveError = HarmonyIntegrityException(reason)
                                            if (attempt == HARMONY_PUBLISH_ATTEMPTS) {
                                                // The check below rejects this URI. The task finally
                                                // deletes any publication that was not marked verified.
                                                renamedUri = candidate
                                                break
                                            }
                                            harmonyPublication?.let { discardHarmonyPublication(it) }
                                            harmonyPublication = null
                                        }
                                    } else if (renamedUri == null) {
                                        val copyName = finalName
                                        val copied = copyAsFallback(
                                            destinationDirectoryUri, checkNotNull(createdUri), copyName,
                                            getMimeType(finalName), stats.bytes
                                        )
                                        val copiedUri = copied.getOrNull()
                                        if (copiedUri != null) {
                                            renameBroken = true
                                            originalSaveMode = "full_copy"
                                            deleteQuietly(createdUri)
                                            savedName = displayNameOf(copiedUri) ?: copyName
                                            renamedUri = copiedUri
                                            log { "DL_SAVE via copy fallback: $savedName (rename broken)" }
                                        } else {
                                            saveError = copied.exceptionOrNull()
                                        }
                                    }
                                    if (renamedUri != null) {
                                        if (harmonyStorage &&
                                            (harmonyFinalResult == null ||
                                                harmonyStageResult == null ||
                                                !sameFingerprint(harmonyStageResult, harmonyFinalResult))
                                        ) {
                                            val reason = if (harmonyFinalResult == null) {
                                                "final-read-failed"
                                            } else {
                                                "T_vs_F=CONTENT_MISMATCH"
                                            }
                                            renamedUri = null
                                            saveError = HarmonyIntegrityException(reason)
                                        }
                                    }
                                    if (renamedUri != null) {
                                        // Some providers retain the URI across rename. It is now a
                                        // published original, never a deletable download partial.
                                        fileDocUri = null
                                        if (originalSaveMode == "rename") savedName = displayNameOf(renamedUri) ?: savedName
                                        if (harmonyStorage) {
                                            // A validated marker makes startup cleanup safe even if
                                            // deleting the tiny private journal is interrupted.
                                            withContext(NonCancellable + Dispatchers.IO) {
                                                harmonyPublications.verified(checkNotNull(harmonyPublication))
                                                harmonyPublication = null
                                            }
                                        }
                                        PhotoGenerationProbe.note(
                                            category = "FRAME-META",
                                            message = "original saved mode=$originalSaveMode " +
                                                "name=$savedName bytes=${stats.bytes}",
                                        )
                                        directoryIndex.addFile(savedName, stats.bytes, renamedUri)
                                        directoryIndex.removePart(task.file.fileName)
                                        recordExistingExport(
                                            uri = uri,
                                            destinationFolderName = task.destinationFolderName,
                                            name = savedName,
                                            size = stats.bytes,
                                            localUri = renamedUri,
                                        )
                                        val effectsEnabled = _state.value.photoEffectsEnabled
                                        val framePreset = task.framePreset
                                        val photoFilter = task.photoFilterRequested
                                        val shouldGenerateFrame = task.needsPhotoGeneration(effectsEnabled)
                                        // 起点由协议层在本文件进入下载流程时记录（包含为大图/EXIF
                                        // 让路的块间时间）；这里仍是正式文件已落盘并完成改名/复制后的完成点。
                                        val elapsed = android.os.SystemClock.elapsedRealtime() -
                                            stats.startedAtElapsedMs
                                        val completedBytesPerSecond = endToEndBytesPerSecond(
                                            transferredBytes = stats.transferredBytes,
                                            elapsedMs = elapsed,
                                        )
                                        val endToEndMBps = completedBytesPerSecond / (1024f * 1024f)
                                        // USB 小文件可能在首次速度采样前传完。补齐已落盘文件的
                                        // 真实统计，下一张也能沿用速度；只更新显示，不等待动画。
                                        lastValidTransferSpeed = retainLastValidTransferSpeed(
                                            previous = lastValidTransferSpeed,
                                            sample = completedBytesPerSecond,
                                        )
                                        _activeTransferProgress.update { active ->
                                            active.withCompletedDownload(
                                                completedTaskId = taskId,
                                                downloaded = stats.bytes,
                                                bytesPerSecond = completedBytesPerSecond,
                                            )
                                        }
                                        // 免费额度按"真正传输完成"计数(此处是唯一完成点;
                                        // 跳过/续传改名捷径都不经过这里,不计)。
                                        LicenseManager.recordTransferDone()
                                        updateTask(taskId) {
                                            it.copy(
                                                status = TransferStatus.COMPLETED, progress = 1f,
                                                downloaded = stats.bytes, speed = 0,
                                                savedOriginalOutput = SavedOriginalOutput(renamedUri.toString(), uri.toString(), destinationDirectoryUri.toString(), savedName),
                                                downloadMBps = endToEndMBps,
                                                elapsedMs = elapsed,
                                            ).let { completed ->
                                                if (shouldGenerateFrame) {
                                                    completed.queueFrameGeneration(pendingCheck = true)
                                                } else {
                                                    if (!effectsEnabled) completed.skipFrameGeneration() else completed
                                                }
                                            }
                                        }
                                        if (shouldGenerateFrame) {
                                            // 派生严格发生在正式原片落盘之后。导出器只读取原片并创建
                                            // 新文件；独立低优先级工作池立即接管，传输循环直接处理下一张。
                                            // 无论解码/写入是否失败，都不回滚、不删除原片。
                                            handoffPhotoGeneration(taskId) {
                                                launchPhotoFrameExport(
                                                    taskId = taskId,
                                                    treeUri = uri,
                                                    destinationParentUri = destinationDirectoryUri,
                                                    sourceUri = renamedUri,
                                                    sourceName = savedName,
                                                    preset = framePreset ?: PhotoFramePreset.MIST,
                                                    borderEnabled = framePreset != null &&
                                                        task.frameBorderRequested,
                                                    metadataSettings = task.frameMetadataSettings
                                                        ?: defaultPhotoFrameMetadataSettings(
                                                            framePreset ?: PhotoFramePreset.MIST,
                                                        ),
                                                    watermarkRequested = task.frameWatermarkRequested,
                                                    decorationRequested = framePreset != null,
                                                    filterRequested = photoFilter,
                                                    grainRequested = task.photoGrainRequested,
                                                    skipIfExisting = true,
                                                    metadataFile = task.file,
                                                    metadataCamera = camera,
                                                    capturedHeader = cameraHeaderPrefix,
                                                    cropRecipe = task.cropRecipe,
                                                    savedCropOutput = task.savedCropOutput,
                                                )
                                            }
                                        } else {
                                            Unit
                                        }
                                    } else {
                                        // 改名与复制均失败：删掉临时文件并标记失败——
                                        // 重试时从头下载（改名失败不是传输层问题，续传解决不了）。
                                        if (!harmonyStorage) deleteQuietly(createdUri)
                                        directoryIndex.removePart(task.file.fileName)
                                        val reason = when {
                                            saveError is HarmonyIntegrityException ->
                                                str(R.string.transfer_final_verification_error)
                                            saveError is java.io.FileNotFoundException ->
                                                str(R.string.error_dir_invalid)
                                            saveError?.message != null -> saveError.message
                                            else -> str(R.string.error_rename_copy_refused)
                                        }
                                        updateTask(taskId) {
                                            it.copy(
                                                status = TransferStatus.FAILED,
                                                error = if (saveError is HarmonyIntegrityException) {
                                                    reason
                                                } else {
                                                    str(R.string.error_save_failed, reason)
                                                },
                                                speed = 0,
                                            )
                                        }
                                    }
                                } finally {
                                    directoryIndex.releaseDisplayName(finalName)
                                }
                            },
                            onFailure = { e ->
                                if (harmonyStorage || !videoTransfer || e is ResumeUnavailableException) {
                                    // 照片一律删除半成品；视频无法续传时也从头重试。
                                    deleteQuietly(fileDocUri)
                                    directoryIndex.removePart(task.file.fileName)
                                    updateTask(taskId) {
                                        it.copy(status = TransferStatus.FAILED, error = friendlyError(e), speed = 0)
                                    }
                                } else {
                                    // 普通传输失败：保留半成品，重试时从块边界续传。
                                    // 不删 .nkpart_：断点续传依赖它，交给 App 启动 init 的 sweep 统一清扫。
                                    refreshPartIndexForRetry(
                                        directoryIndex = directoryIndex,
                                        file = task.file,
                                        partUri = fileDocUri,
                                    )
                                    updateTask(taskId) {
                                        it.copy(status = TransferStatus.FAILED, error = friendlyError(e), speed = 0)
                                    }
                                }
                            }
                        )
                    } catch (e: CancellationException) {
                        // 协程取消只发生在 ViewModel 销毁（App 退出）时——界面上的"停止"
                        // 不再取消协程（正在传的文件自然传完，见 beginClearQueue）。
                        // Only videos retain partial files for resume; photos always restart.
                        if (!videoTransfer) {
                            deleteQuietly(fileDocUri)
                            directoryIndex.removePart(task.file.fileName)
                        }
                        throw e
                    } catch (e: Exception) {
                        // 异常保留半成品——不是传输层错误（如目录失效），但半成品仍有价值
                        // 保留可让用户修好设置后重试时续传。
                        if (BuildConfig.DEBUG) {
                            android.util.Log.e(TAG, "DL_FAIL: ${task.file.fileName} - ${e.javaClass.simpleName}: ${e.message}", e)
                        }
                        if (harmonyStorage) {
                            directoryIndex.removePart(task.file.fileName)
                        } else if (videoTransfer) {
                            refreshPartIndexForRetry(
                                directoryIndex = directoryIndex,
                                file = task.file,
                                partUri = fileDocUri,
                            )
                        } else {
                            deleteQuietly(fileDocUri)
                            directoryIndex.removePart(task.file.fileName)
                        }
                        updateTask(taskId) {
                            it.copy(status = TransferStatus.FAILED, error = friendlyError(e), speed = 0)
                        }
                    } finally {
                        harmonyPublication?.let { discardHarmonyPublication(it) }
                        if (harmonyStageFile != null) {
                            withContext(NonCancellable + Dispatchers.IO) {
                                if (harmonyStageFile.exists()) harmonyStageFile.delete()
                            }
                        }
                    }
                }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    pendingTransferQueue.clear()
                    invalidateDirectoryIndex(Uri.parse(dirUri))
                    // 目录 URI 解析、目录扫描等位于单任务 try/catch 之外。任何 provider
                    // 异常都只能让相关卡片失败，不能成为主线程未捕获异常导致 App 闪退。
                    if (BuildConfig.DEBUG) {
                        android.util.Log.e(
                            TAG,
                            "QUEUE_FAIL: ${error.javaClass.simpleName}: ${error.message}",
                            error,
                        )
                    }
                    val message = friendlyError(error)
                    val activeProgress = _activeTransferProgress.value
                    _state.update { state ->
                        state.copy(tasks = state.tasks.map { task ->
                            if (
                                task.status == TransferStatus.WAITING ||
                                task.status == TransferStatus.TRANSFERING
                            ) {
                                task.withActiveProgress(activeProgress).copy(
                                    status = TransferStatus.FAILED,
                                    error = message,
                                    speed = 0,
                                )
                            } else {
                                task
                            }
                        })
                    }
                } finally {
                    // 仅当本协程仍是当前传输 job 时才收尾，避免误停新队列的前台服务/误清传输
                    // 状态（旧队列收尾期间新队列可能已启动并接管 transferJob）。
                    if (transferJob === self) {
                        if (!stoppedAfterCurrent) pendingTransferQueue.clear()
                        _activeTransferProgress.value = null
                        lastValidTransferSpeed = 0L
                        _state.update { state ->
                            state.copy(
                                isTransferring = false,
                                pauseAfterCurrent = if (stoppedAfterCurrent) {
                                    true
                                } else {
                                    false
                                },
                            )
                        }
                        stopTransferServiceIfIdle()
                    }
                }
        }
        transferJob = job
        // Publish the running state before starting the lazy coroutine. Auto-start enqueue and the
        // deferred pill therefore cannot expose a one-frame false paused state.
        _state.update { it.copy(isTransferring = true, pauseAfterCurrent = false) }
        job.start()
    }

    /** Called only by the generation consumer after the original has been safely published. */
    private suspend fun generateCrop(
        taskId: Long,
        sourceUri: Uri,
        sourceName: String,
        treeUri: Uri,
        destinationUri: Uri,
        recipe: com.ztransfer.crop.JpegCropSelection,
        savedCropOutput: SavedCropOutput?,
        metadata: PhotoFrameMetadata?,
    ): SavedCropOutput {
        savedCropOutput?.takeIf { saved ->
            saved.parent == destinationUri && runCatching {
                contentResolver.openInputStream(saved.uri)?.use { it.read() >= 0 } == true
            }.getOrDefault(false)
        }?.let { return it }
        startPhotoFrameWork(taskId)
        val directory = java.io.File(getApplication<Application>().cacheDir,
            "$cropSessionName/${java.util.UUID.randomUUID()}")
        check(directory.mkdirs()) { "Cannot create crop staging directory" }
        try {
            val source = java.io.File(directory, "source.jpg")
            val cropped = java.io.File(directory, "cropped.jpg")
            val context = currentCoroutineContext()
            // Effects already prepare a same-photo camera snapshot. Reuse its coordinates if
            // the saved source's provider does not expose GPS; never overwrite readable GPS.
            val locationFallback = com.ztransfer.util.PhotoCaptureLocation.from(
                metadata?.latitude, metadata?.longitude, metadata?.altitudeMeters,
            )
            com.ztransfer.crop.withCropSource(contentResolver, sourceUri, source) { input ->
                val trace: ((String) -> Unit)? = if (com.ztransfer.diagnostics.PhotoLocationDiagnostics.enabled) { detail ->
                    com.ztransfer.diagnostics.PhotoLocationDiagnostics.record(sourceName, "crop", detail)
                } else null
                com.ztransfer.crop.LosslessJpeg.crop(input, cropped, recipe, locationFallback, trace)
            }
            context.ensureActive()
            val index = getDirectoryIndex(treeUri, destinationUri)
            val preferred = sourceName.substringBeforeLast('.') + "_c.jpg"
            val name = index.reserveDisplayName(preferred, ::suffixedName)
            try {
                // Record a publication crossing the cancellation boundary so retries can reuse it.
                return withContext(NonCancellable) {
                    val uri = publishCroppedJpeg(cropped, destinationUri, name)
                    val savedName = displayNameOf(uri) ?: name
                    index.addFile(savedName, cropped.length(), uri)
                    if (com.ztransfer.diagnostics.PhotoLocationDiagnostics.enabled) {
                        val publishedGps = runCatching {
                            contentResolver.openInputStream(uri)?.use {
                                com.ztransfer.util.PhotoCaptureLocation.read(androidx.exifinterface.media.ExifInterface(it)) != null
                            }
                        }
                        com.ztransfer.diagnostics.PhotoLocationDiagnostics.record(sourceName, "crop-published",
                            "gps=${publishedGps.getOrNull()} readError=${publishedGps.exceptionOrNull()?.javaClass?.simpleName ?: "none"}")
                    }
                    SavedCropOutput(uri, destinationUri, savedName).also { saved ->
                        updateTask(taskId) { it.copy(savedCropOutput = saved) }
                    }
                }
            } finally { index.releaseDisplayName(name) }
        } finally {
            directory.deleteRecursively()
        }
    }

    private suspend fun publishCroppedJpeg(file: java.io.File, parent: Uri, name: String): Uri {
        return com.ztransfer.crop.publishCropOutput(contentResolver, file, parent, name,
            ".nkcrop_${cropSessionName}_${java.util.UUID.randomUUID()}.part")
    }

    /**
     * 单次遍历目标目录：
     * 1) 当 [deleteParts]=true 时删除遗留的半成品（[PART_PREFIX] 开头的临时文件，上次崩溃/被杀留下）；
     *    同时删除旧进程遗留的边框临时文件；当前进程会话的边框任务始终保留；
     * 2) 返回完整文件的 显示名->大小/Uri，用于"已存在则跳过"及已传原片的本地派生；
     * 3) 收集半成品文件信息到 parts 映射（原文件名 -> PartInfo），用于断点续传。
     * 合并清扫与列举，避免两次全目录扫描；正常完成的文件已改真名，不会被误删。
     *
     * @param deleteParts true=清空半成品（App 启动/新队列）, false=保留半成品供续传（队列启动重试）
     * @return 完整文件大小、Uri 与半成品映射的一致快照
     */
    private fun sweepAndIndexExisting(
        treeUri: Uri,
        directoryUri: Uri,
        deleteParts: Boolean = true
    ): ExistingDirectoryIndex {
        val index = ExistingDirectoryIndex()
        // These documents may have the correct size but have never passed a hash check.
        // Keep them out even when the provider refused deletion, including after restart.
        val unverifiedDocuments = if (harmonyDetection.enabled) {
            harmonyPublications.pending().mapTo(HashSet()) {
                val pending = Uri.parse(it.uri)
                pending.authority to DocumentsContract.getDocumentId(pending)
            }
        } else {
            emptySet<Pair<String?, String>>()
        }
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getDocumentId(directoryUri),
        )
        val cursor = contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                ),
                null, null, null
            ) ?: throw java.io.IOException("Directory provider returned no cursor")
        cursor.use { c ->
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                if (nameIdx < 0 || idIdx < 0) {
                    throw java.io.IOException("Directory provider omitted required columns")
                }
                while (c.moveToNext()) {
                        val name = c.getString(nameIdx) ?: continue
                        if ((treeUri.authority to c.getString(idIdx)) in unverifiedDocuments) continue
                        if (
                            mimeIdx >= 0 &&
                            c.getString(mimeIdx) == DocumentsContract.Document.MIME_TYPE_DIR
                        ) {
                            continue
                        }
                        if (name.startsWith(".nkcrop_")) {
                            if (deleteParts && !name.startsWith(".nkcrop_${cropSessionName}_")) {
                                val docId = c.getString(idIdx) ?: continue
                                runCatching { DocumentsContract.deleteDocument(contentResolver,
                                    DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)) }
                            }
                        } else if (name.startsWith(PHOTO_FRAME_PART_PREFIX)) {
                            // 边框派生临时文件不可续传：App 启动时清理；队列运行期间
                            // 只忽略不删除，避免新队列扫描误删仍在后台写入的旧队列任务。
                            if (
                                deleteParts &&
                                !isCurrentPhotoFrameTempName(name)
                            ) {
                                val docId = c.getString(idIdx) ?: continue
                                runCatching {
                                    DocumentsContract.deleteDocument(
                                        contentResolver,
                                        DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                                    )
                                }
                            }
                        } else if (name.startsWith(PART_PREFIX)) {
                            if (deleteParts) {
                                val docId = c.getString(idIdx) ?: continue
                                try {
                                    DocumentsContract.deleteDocument(
                                        contentResolver,
                                        DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                                    )
                                } catch (_: Exception) {}
                            } else {
                                // 续传模式：保留半成品，解析出身份令牌与原文件名（按首个下划线切分）。
                                val docId = c.getString(idIdx) ?: continue
                                val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else 0L
                                val afterPrefix = name.removePrefix(PART_PREFIX)
                                val sep = afterPrefix.indexOf('_')
                                if (sep > 0) {
                                    val token = afterPrefix.substring(0, sep)
                                    val origName = afterPrefix.substring(sep + 1)
                                    if (origName.isNotEmpty()) {
                                        index.addPart(origName, PartInfo(
                                            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                                            size = size, token = token
                                        ))
                                    }
                                }
                                // sep<=0：旧格式/异常半成品名，不记录（App 启动 init sweep 会清掉）。
                            }
                        } else {
                            val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else -1L
                            val docId = c.getString(idIdx)
                            if (docId != null) {
                                index.addFile(
                                    displayName = name,
                                    size = size,
                                    uri = DocumentsContract.buildDocumentUriUsingTree(
                                        treeUri,
                                        docId,
                                    ),
                                )
                            }
                        }
                }
            }
        return index
    }

    /** 失败后只查询这一份半成品的大小并更新缓存；不为一次重试重扫整个目录。 */
    private suspend fun refreshPartIndexForRetry(
        directoryIndex: ExistingDirectoryIndex,
        file: NikonCamera.FileInfo,
        partUri: Uri?,
    ) {
        if (partUri == null) return
        val size = withContext(Dispatchers.IO) {
            try {
                contentResolver.query(
                    partUri,
                    arrayOf(DocumentsContract.Document.COLUMN_SIZE),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else 0L
                }
            } catch (_: Exception) {
                null
            }
        }
        if (size == null) {
            directoryIndex.removePart(file.fileName)
            return
        }
        directoryIndex.addPart(
            file.fileName,
            PartInfo(partUri, size.coerceAtLeast(0L), identityToken(file)),
        )
    }

    /**
     * 删除下载失败/取消留下的半成品文件，忽略删除失败。走 IO 线程（Binder + 磁盘）；
     * NonCancellable 保证取消路径（协程已被 cancel）也能完成清理。
     */
    private suspend fun deleteQuietly(uri: Uri?) {
        if (uri == null) return
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                DocumentsContract.deleteDocument(contentResolver, uri)
            } catch (_: Exception) {}
        }
    }

    /** 改名；失败（如目标名已存在、部分 provider 返回 null）返回 null。走 IO 线程。 */
    private suspend fun renameQuietly(
        uri: Uri,
        newName: String,
        onRenamed: (Uri) -> Unit = {},
    ): Uri? = withContext(Dispatchers.IO) {
        try {
            DocumentsContract.renameDocument(contentResolver, uri, newName)?.also(onRenamed)
        } catch (_: Exception) {
            null
        }
    }

    private fun harmonyStagingFile(taskId: Long, fileName: String): File {
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(
            File(getApplication<Application>().filesDir, "transfer-staging"),
            "$taskId-$safeName.part",
        )
    }

    private val harmonyDetection by lazy { HarmonyStorageCompatibility.detect() }
    private val harmonyPublications by lazy {
        com.ztransfer.storage.PendingPublicationJournal(
            File(getApplication<Application>().filesDir, "transfer-publications"),
        )
    }

    private suspend fun cleanupHarmonyStaging() = withContext(Dispatchers.IO) {
        File(getApplication<Application>().filesDir, "transfer-staging").listFiles()?.forEach { file ->
            if (file.isFile) file.delete()
        }
    }

    private suspend fun discardHarmonyPublication(
        entry: com.ztransfer.storage.PendingPublicationJournal.Entry,
    ) = withContext(NonCancellable + Dispatchers.IO) {
        // Never forget an unverified URI after a failed provider delete. Directory scans
        // exclude it, and a later queue retries this cleanup without downloading anything.
        val deleted = try {
            DocumentsContract.deleteDocument(contentResolver, Uri.parse(entry.uri))
        } catch (_: java.io.FileNotFoundException) {
            true
        } catch (_: Exception) {
            false
        }
        if (deleted) harmonyPublications.removed(entry)
    }

    private suspend fun fingerprintHarmonyFile(file: File): FingerprintResult? =
        withContext(Dispatchers.IO) {
            if (!file.isFile) return@withContext null
            try {
                val fingerprint = TransferFingerprint()
                file.inputStream().buffered(256 * 1024).use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        check(count > 0) { "staging file returned an empty read" }
                        fingerprint.update(buffer, 0, count)
                    }
                }
                fingerprint.finish()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

    private suspend fun fingerprintHarmonyUri(uri: Uri): FingerprintResult? =
        try {
            fingerprintHarmonyPublication(contentResolver, uri) { mode ->
                log { "HARMONY_PUBLISH_READ provider=${uri.authority} mode=$mode" }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log { "HARMONY_PUBLISH_READ failed provider=${uri.authority} error=${error.javaClass.simpleName}" }
            null
        }

    /** Harmony-only publication writer. Each provider write receives a fresh byte array. */
    private suspend fun copyHarmonyStageAsFallback(
        parentDocUri: Uri,
        stageFile: File,
        name: String,
        mime: String,
        expectedBytes: Long,
        onCreated: (com.ztransfer.storage.PendingPublicationJournal.Entry) -> Unit,
    ): Result<Uri> = withContext(Dispatchers.IO) {
        var created: Uri? = null
        var journaled = false
        try {
            created = DocumentsContract.createDocument(contentResolver, parentDocUri, mime, name)
                ?: throw Exception(str(R.string.error_create_file))
            val createdUri = checkNotNull(created)
            // Before this record is durable the document is empty. Do not write a byte
            // on journal failure. After this point outer finally owns cleanup, including
            // cancellation at the IO-to-main dispatcher boundary.
            val entry = harmonyPublications.begin(createdUri.toString())
            onCreated(entry)
            journaled = true
            val copiedBytes = stageFile.inputStream().use { input ->
                val pfd = contentResolver.openFileDescriptor(createdUri, "w")
                    ?: throw Exception(str(R.string.error_open_file))
                ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { output ->
                    val reusableReadBuffer = ByteArray(256 * 1024)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(reusableReadBuffer)
                        if (count < 0) break
                        check(count > 0) { "staging file returned an empty read" }
                        output.write(reusableReadBuffer.copyOf(count))
                        total += count.toLong()
                    }
                    output.flush()
                    // The readback verification must observe persisted bytes, not only
                    // the provider's write-back cache. Pipe-backed descriptors cannot sync.
                    try {
                        output.fd.sync()
                    } catch (_: java.io.SyncFailedException) {
                    }
                    total
                }
            }
            if (copiedBytes != expectedBytes) {
                throw Exception(str(R.string.error_copy_incomplete, copiedBytes, expectedBytes))
            }
            Result.success(createdUri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (!journaled && created != null) deleteQuietly(created)
        }
    }

    /**
     * 鸿蒙回退：把下载完好的临时文件【复制】成名为 [name] 的正式文件（renameDocument
     * 损坏的设备用，见 [renameBroken]）。复制后按 [expectedBytes] 校验字节数，
     * 不完整/失败则删除半成品正式文件并返回 null。
     * 权衡说明：改名是原子操作，复制不是——进程在复制中途被杀会留下残缺真名文件
     *（本地磁盘拷贝很快，窗口极小，且残缺文件因大小不符不会被"已存在跳过"误放行，
     * 重传会以 " (n)" 副本落盘自愈）。仅在改名损坏的设备上承担此取舍。
     * 成功返回正式文件 Uri；临时文件的删除由调用方负责。走 IO 线程。
     */
    private suspend fun copyAsFallback(
        parentDocUri: Uri,
        tempUri: Uri,
        name: String,
        mime: String,
        expectedBytes: Long
    ): Result<Uri> = withContext(Dispatchers.IO) {
        var created: Uri? = null
        try {
            created = DocumentsContract.createDocument(contentResolver, parentDocUri, mime, name)
                ?: return@withContext Result.failure(Exception(str(R.string.error_create_file)))
            val copiedBytes = contentResolver.openInputStream(tempUri)?.use { input ->
                contentResolver.openOutputStream(created)?.use { output ->
                    // Do not pass InputStream.copyTo's reusable buffer directly to a
                    // DocumentsProvider.  Some Huawei providers retain the byte-array
                    // reference while the Binder write is still asynchronous; the next
                    // read then overwrites an earlier chunk and produces same-sized,
                    // reordered/corrupted files.  A fresh array per write keeps the
                    // provider-owned bytes immutable until that write has completed.
                    val reusableReadBuffer = ByteArray(256 * 1024)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(reusableReadBuffer)
                        if (count < 0) break
                        check(count > 0) { "provider returned an empty read" }
                        output.write(reusableReadBuffer.copyOf(count))
                        total += count.toLong()
                    }
                    output.flush()
                    total
                } ?: throw Exception(str(R.string.error_open_file))
            } ?: throw Exception(str(R.string.error_open_file))
            if (copiedBytes != expectedBytes) throw Exception(str(R.string.error_copy_incomplete, copiedBytes, expectedBytes))
            Result.success(created)
        } catch (e: CancellationException) {
            // 取消（App 退出）不吞：清掉半成品后向上传播，维持"取消必须传播"的全局约定。
            created?.let {
                try { DocumentsContract.deleteDocument(contentResolver, it) } catch (_: Exception) {}
            }
            throw e
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                android.util.Log.w(TAG, "copyAsFallback failed: ${e.message}")
            }
            created?.let {
                try { DocumentsContract.deleteDocument(contentResolver, it) } catch (_: Exception) {}
            }
            // 带原因返回：界面把它拼进"保存失败：…"，出错自带诊断信息，免大范围排查。
            Result.failure(e)
        }
    }

    /** 查询 SAF 文档的实际显示名（provider 重名时会静默改名，落盘名≠请求名）。走 IO 线程。 */
    private suspend fun displayNameOf(uri: Uri): String? = withContext(Dispatchers.IO) {
        try {
            contentResolver.query(
                uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (_: Exception) {
            null
        }
    }

    /** 生成重名副本名："DSC_0001.NEF" + 2 -> "DSC_0001 (2).NEF"；无扩展名则直接追加。 */
    private fun suffixedName(name: String, n: Int): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0) "$name ($n)" else "${name.substring(0, dot)} ($n)${name.substring(dot)}"
    }

    /** 从相机读取效果图所需的 JPEG 文件头；失败只影响派生图，不回滚已落盘原片。 */
    private suspend fun readCameraFrameMetadataHeader(
        camera: NikonCamera?,
        handle: Int,
        mode: String,
        maxBytes: Int = 256 * 1024,
        expectedFile: NikonCamera.FileInfo? = null,
    ): ByteArray? {
        PhotoGenerationProbe.note(
            category = "FRAME-META",
            message = "header request mode=$mode handle=$handle maxBytes=$maxBytes " +
                "camera=${camera != null}",
        )
        val header = try {
            camera?.readExifHeader(handle, maxSize = maxBytes, background = true, expectedFile = expectedFile)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            PhotoGenerationProbe.note(
                category = "FRAME-META",
                message = "header error mode=$mode type=${error.javaClass.simpleName}",
            )
            null
        }
        PhotoGenerationProbe.note(
            category = "FRAME-META",
            message = "header result mode=$mode bytes=${header?.size ?: 0}",
        )
        return header
    }

    private fun parseCameraFrameMetadata(header: ByteArray): PreparedPhotoMetadata<PhotoFrameMetadata> {
        val structure = inspectJpegMetadataHeader(header)
        if (structure == JpegMetadataHeader.NO_EXIF) {
            return PreparedPhotoMetadata(null, PreparedPhotoMetadata.State.NO_EXIF)
        }
        if (structure == JpegMetadataHeader.INVALID) {
            return PreparedPhotoMetadata(null, PreparedPhotoMetadata.State.FAILED, "invalid JPEG header")
        }
        val parsed = PhotoFrameExporter.metadataFromExifHeaderResult(null, header)
        return PreparedPhotoMetadata(
            parsed.getOrNull()?.boundedForQueue(),
            when {
                structure == JpegMetadataHeader.INCOMPLETE -> PreparedPhotoMetadata.State.PARTIAL
                parsed.isFailure -> PreparedPhotoMetadata.State.FAILED
                else -> PreparedPhotoMetadata.State.COMPLETE
            },
            parsed.exceptionOrNull()?.javaClass?.simpleName,
        )
    }

    private fun isJpegPhotoName(name: String): Boolean {
        val extension = name.substringAfterLast('.', "")
        return extension.equals("jpg", ignoreCase = true) ||
            extension.equals("jpeg", ignoreCase = true)
    }

    /**
     * 把原片派生移出相机传输协程。单消费者提供有界排队，低线程优先级让相机 IO
     * 优先；任务数单独计数，使最后一张效果图完成前前台服务不会被提前停止。
     */
    /** A derivative admission failure must never escape into the original download loop. */
    private suspend fun handoffPhotoGeneration(taskId: Long, submit: suspend () -> Unit) {
        try {
            submit()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            updateTask(taskId) {
                it.finishFrameGeneration(android.os.SystemClock.elapsedRealtime())
                    .copy(frameGenerationError = friendlyError(error))
            }
        }
    }

    /** Begin only real crop/render work. A crop followed by effects keeps one running stopwatch. */
    private fun startPhotoFrameWork(taskId: Long) {
        updateTask(taskId) { task ->
            if (task.frameGenerationStartedAtElapsedMs == null) {
                task.startFrameGeneration(android.os.SystemClock.elapsedRealtime())
            } else task
        }
    }

    private suspend fun launchPhotoFrameExport(
        taskId: Long,
        treeUri: Uri,
        destinationParentUri: Uri,
        sourceUri: Uri,
        sourceName: String,
        preset: PhotoFramePreset,
        borderEnabled: Boolean,
        metadataSettings: PhotoFrameMetadataSettings,
        watermarkRequested: PhotoFrameWatermark,
        decorationRequested: Boolean = true,
        filterRequested: PhotoFilterSelection? = null,
        skipIfExisting: Boolean = false,
        metadataFile: NikonCamera.FileInfo,
        metadataCamera: NikonCamera?,
        capturedHeader: ByteArray? = null,
        cropRecipe: com.ztransfer.crop.JpegCropSelection? = null,
        savedCropOutput: SavedCropOutput? = null,
        grainRequested: PhotoGrainSettings = PhotoGrainSettings.OFF,
    ) {
        val taskSnapshot = _state.value.tasks.firstOrNull { it.taskId == taskId } ?: return
        if (taskSnapshot.frameGenerationPendingCheck &&
            (cropRecipe != null || (_state.value.photoEffectsEnabled && taskSnapshot.hasPhotoEffects))
        ) {
            val tree = treeUri.toString()
            val parent = destinationParentUri.toString()
            val sourceStem = java.io.File(sourceName).nameWithoutExtension
            val sameSourceInProgress = _state.value.tasks.any { other ->
                other.taskId != taskId && other.isGeneratingFrame &&
                    other.savedOriginalOutput?.let { saved ->
                        saved.tree == tree && saved.parent == parent &&
                            java.io.File(saved.name).nameWithoutExtension.equals(sourceStem, ignoreCase = true)
                    } == true
            }
            // No provider query or identity read on the transfer coroutine. A warm in-memory
            // index can prove that an untouched source has no output; these real waiting jobs
            // remain visible while the worker is busy. Unknown/possibly duplicated jobs wait.
            if (canConfirmPhotoGeneration(
                    sourceName, photoFrameDestinations["${treeUri}|${destinationParentUri}"]?.occupiedNames,
                    sameSourceInProgress, cropRecipe != null, savedCropOutput != null,
                )
            ) updateTask(taskId) { it.copy(frameGenerationPendingCheck = false) }
        }
        val needsMetadata = borderEnabled && metadataSettings.requiresCameraMetadata &&
            isJpegPhotoName(sourceName) && !taskSnapshot.sourceMetadataPrepared
        val needsPlace = borderEnabled && (metadataSettings.showCity || metadataSettings.showRegion)
        val needsPreparation = needsMetadata || needsPlace
        val metadataReady = java.util.concurrent.atomic.AtomicBoolean(!needsPreparation)
        val metadataIdentity = taskSnapshot.metadataCameraIdentity ?: metadataCamera?.photoMetadataIdentity
        val metadataSession = taskSnapshot.metadataCameraSession ?: metadataCamera?.metadataSessionIdentity
        var verifyReconnectedFile = metadataSession != null &&
            metadataSession != metadataCamera?.metadataSessionIdentity
        updateTask(taskId) { it.copy(metadataCameraIdentity = metadataIdentity, metadataCameraSession = metadataSession) }
        val metadataResult = java.util.concurrent.atomic.AtomicReference<PreparedPhotoMetadata<PhotoFrameMetadata>?>(
            taskSnapshot.sourceMetadataSnapshot?.let { PreparedPhotoMetadata(it, PreparedPhotoMetadata.State.COMPLETE) },
        )
        val probeStartedAtMs = if (PhotoGenerationProbe.enabled) {
            android.os.SystemClock.elapsedRealtime()
        } else {
            0L
        }
        val probeSession = if (PhotoGenerationProbe.enabled) {
            PhotoGenerationProbe.begin(
                sourceName = sourceName,
                configuration = buildString {
                    val kind = when (filterRequested?.preset?.parameters) {
                        is com.ztransfer.filter.CubePhotoFilterParameters -> "LUT"
                        null -> "无颜色效果"
                        else -> "滤镜"
                    }
                    append("$kind ${filterRequested?.normalizedIntensityPercent ?: 0}%")
                    append(" grain=${if (grainRequested.isEnabled) grainRequested.normalized().intensityPercent else 0}%")
                    append(" frame=${if (borderEnabled) preset.name else "off"}")
                    append(" meta=${if (!needsMetadata) "ready/none" else if (capturedHeader != null) "captured" else "read"}")
                    filterRequested?.let { append(" name=${it.preset.name}") }
                },
            )
        } else {
            PhotoGenerationProbe.NO_SESSION
        }
        PhotoGenerationProbe.frameNote(
            sessionId = probeSession,
            category = "FRAME-PIPE",
            message = "start source=$sourceName uri=$sourceUri preset=${preset.name} " +
                "border=$borderEnabled fields=${metadataSettings.showCity}/${metadataSettings.showRegion}/" +
                "${metadataSettings.showCoordinates}/${metadataSettings.showAltitude} " +
                "filter=${filterRequested?.preset?.name ?: "none"} " +
                "metadataPreparation=$needsMetadata",
        )
        var probeOutcome = "cancelled"
        var frameExportSaved = false
        var activeCropOutput: SavedCropOutput? = null
        activePhotoFrameExports.incrementAndGet()
        val execute: suspend () -> Unit = execute@ {
            // Recheck at worker entry: metadata reads and dispatcher queues may have suspended
            // since transfer completion. A running export is allowed to finish after this point.
            if (cropRecipe == null && !_state.value.photoEffectsEnabled) {
                probeOutcome = "skipped:effects-disabled"
                updateTask(taskId) { it.skipFrameGeneration() }
                return@execute
            }
            if (!metadataReady.get() && _state.value.photoEffectsEnabled) {
                photoGenerationQueue.deferUntilPrepared()
            }
            if (PhotoGenerationProbe.enabled) {
                PhotoGenerationProbe.stage(
                    sessionId = probeSession,
                    name = "worker_wait",
                    durationMs = android.os.SystemClock.elapsedRealtime() - probeStartedAtMs,
                )
            }
            var effectSourceUri = sourceUri
            var effectSourceName = sourceName
            if (cropRecipe != null) {
                val saved = activeCropOutput ?: generateCrop(taskId, sourceUri, sourceName, treeUri,
                    destinationParentUri, cropRecipe, savedCropOutput, metadataResult.get()?.value)
                    .also { activeCropOutput = it }
                currentCoroutineContext().ensureActive()
                effectSourceUri = saved.uri
                effectSourceName = saved.name
                frameExportSaved = true
                val effectsEnabled = _state.value.photoEffectsEnabled
                val hasEffects = decorationRequested || filterRequested != null || grainRequested.isEnabled
                updateTask(taskId) { it.copy(cropEffectsSkipped = !effectsEnabled && hasEffects) }
                if (!effectsEnabled || !hasEffects) {
                    probeOutcome = "saved:crop"
                    return@execute
                }
                if (!metadataReady.get()) {
                    updateTask(taskId) { it.pauseFrameGeneration(android.os.SystemClock.elapsedRealtime()) }
                    photoGenerationQueue.deferUntilPrepared()
                }
            }
            val destinationKey = "${treeUri}|${destinationParentUri}"
            val outcome = try {
                val destinationWasCached = photoFrameDestinations.containsKey(destinationKey)
                val destinationStartedAtMs = if (PhotoGenerationProbe.enabled) {
                    android.os.SystemClock.elapsedRealtime()
                } else {
                    0L
                }
                val destination = getOrPreparePhotoFrameDestination(
                    treeUri,
                    destinationParentUri,
                )
                if (PhotoGenerationProbe.enabled) {
                    PhotoGenerationProbe.stage(
                        sessionId = probeSession,
                        name = "destination_prepare",
                        durationMs = android.os.SystemClock.elapsedRealtime() - destinationStartedAtMs,
                        detail = "cached=$destinationWasCached",
                    )
                }
                // 在真正轮到渲染时重新判定授权：排队期间若高级版到期，免费版默认
                // 水印立即恢复；查重与导出必须使用同一份生效配置。
                val effectiveBorder = decorationRequested && borderEnabled
                val effectiveWatermark = if (decorationRequested) {
                    effectivePhotoFrameWatermark(
                        isPro = LicenseManager.isPro.value,
                        preference = watermarkRequested,
                        borderEnabled = effectiveBorder,
                    )
                } else {
                    PhotoFrameWatermark(enabled = false)
                }
                val preparedMetadata = metadataResult.get()?.value?.let { metadata ->
                    if (effectiveBorder && (metadataSettings.showCity || metadataSettings.showRegion)) {
                        metadata.withAllowedFramePlace(PhotoFrameLocationResolver.allowed(getApplication()))
                    } else metadata
                }
                if (
                    skipIfExisting &&
                    destination.hasFrameFor(
                        effectSourceName,
                        preset,
                        effectiveWatermark,
                        borderEnabled = effectiveBorder,
                        metadataSettings = metadataSettings,
                        filter = filterRequested,
                        grain = grainRequested,
                        renderedPlace = preparedMetadata?.let { FramePlace(it.city, it.region) },
                    )
                ) {
                    FrameExportOutcome.AlreadyExists
                } else {
                    // The exact same prepared metadata, effective watermark and deduplication
                    // key have now confirmed missing output. Only real work enters the summary.
                    startPhotoFrameWork(taskId)
                    PhotoGenerationProbe.frameNote(
                        sessionId = probeSession,
                        category = "FRAME-EXPORT",
                        message = "begin source=$sourceName " +
                            "fields=${metadataSettings.showCity}/${metadataSettings.showRegion}/" +
                            "${metadataSettings.showCoordinates}/${metadataSettings.showAltitude}",
                    )
                    log {
                        "DERIVATIVE_BEGIN: $sourceName source=$sourceUri " +
                            "fields=${metadataSettings.showCity}/${metadataSettings.showRegion}/" +
                            "${metadataSettings.showCoordinates}/${metadataSettings.showAltitude}"
                    }
                    PhotoFrameExporter.export(
                        context = getApplication(),
                        resolver = contentResolver,
                        destination = destination,
                        sourceUri = effectSourceUri,
                        sourceName = effectSourceName,
                        preset = preset,
                        watermark = effectiveWatermark,
                        borderEnabled = effectiveBorder,
                        metadataSettings = metadataSettings,
                        filter = filterRequested,
                        grain = grainRequested,
                        probeSessionId = probeSession,
                        metadataSnapshot = preparedMetadata,
                        allowLocalMetadataRead = false,
                        placeAlreadyPrepared = true,
                    ).fold(
                        onSuccess = { FrameExportOutcome.Saved(it.displayName) },
                        onFailure = { FrameExportOutcome.Failed(it) },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                FrameExportOutcome.Failed(error)
            }
            probeOutcome = when (outcome) {
                is FrameExportOutcome.Saved -> "saved"
                FrameExportOutcome.AlreadyExists -> "already_exists"
                is FrameExportOutcome.Failed ->
                    "failed:${outcome.error.javaClass.simpleName}"
            }
            frameExportSaved = outcome is FrameExportOutcome.Saved
            when (outcome) {
                is FrameExportOutcome.Saved -> {
                    log { "DERIVATIVE_SAVE: $sourceName -> ${outcome.displayName}" }
                }
                FrameExportOutcome.AlreadyExists -> {
                    PhotoGenerationProbe.frameNote(
                        sessionId = probeSession,
                        category = "FRAME-EXPORT",
                        message = "skipped existing source=$sourceName " +
                            "fields=${metadataSettings.showCity}/${metadataSettings.showRegion}/" +
                            "${metadataSettings.showCoordinates}/${metadataSettings.showAltitude}",
                    )
                    log {
                        "DERIVATIVE_SKIP existing: $sourceName " +
                            "border=$borderEnabled preset=${preset.name} " +
                            "fields=${metadataSettings.showCity}/${metadataSettings.showRegion}/" +
                            "${metadataSettings.showCoordinates}/${metadataSettings.showAltitude}"
                    }
                    updateTask(taskId) { task ->
                        task.skipFrameGeneration().copy(
                            status = TransferStatus.COMPLETED,
                            skipped = true,
                            error = null,
                        )
                    }
                }
                is FrameExportOutcome.Failed -> {
                    // 子目录若被用户在运行期间删除，下一个任务重新查找/创建。
                    photoFrameDestinations.remove(destinationKey)
                    log {
                        "DERIVATIVE_FAILED: $sourceName " +
                            "${outcome.error.javaClass.simpleName}: ${outcome.error.message}"
                    }
                    updateTask(taskId) { it.copy(frameGenerationError = friendlyError(outcome.error)) }
                }
            }
        }
        // 单消费者对排队取消、运行结束各回调一次，计数和 UI 不会泄漏。
        val complete: (Throwable?) -> Unit = { cause ->
            try {
                if (cause != null) {
                    probeOutcome = if (cause is CancellationException) {
                        "cancelled:${cause.javaClass.simpleName}"
                    } else {
                        "aborted:${cause.javaClass.simpleName}"
                    }
                    if (cause !is CancellationException) {
                        updateTask(taskId) { it.copy(frameGenerationError = friendlyError(cause)) }
                    }
                }
                if (PhotoGenerationProbe.enabled) {
                    PhotoGenerationProbe.finish(
                        sessionId = probeSession,
                        outcome = probeOutcome,
                        totalMs = android.os.SystemClock.elapsedRealtime() - probeStartedAtMs,
                    )
                }
                updateTask(taskId) { task ->
                    val finished = task.finishFrameGeneration(
                        android.os.SystemClock.elapsedRealtime(),
                    )
                    if (frameExportSaved) {
                        finished
                    } else {
                        finished.copy(frameGenerationElapsedMs = null)
                    }
                }
            } finally {
                if (activePhotoFrameExports.decrementAndGet() == 0) {
                    stopTransferServiceIfIdle()
                }
            }
        }
        fun finishPreparation(result: PreparedPhotoMetadata<PhotoFrameMetadata>?) {
            if (PhotoGenerationProbe.enabled) PhotoGenerationProbe.stage(probeSession,
                "metadata_prepare", android.os.SystemClock.elapsedRealtime() - probeStartedAtMs)
            metadataResult.set(result)
            metadataReady.set(true)
            photoGenerationQueue.markReady(taskId)
        }
        fun preparePlace(result: PreparedPhotoMetadata<PhotoFrameMetadata>?) {
            val metadata = result?.value
            if (!needsPlace || metadata == null) {
                finishPreparation(result)
                return
            }
            var prepared = metadata
            activePhotoMetadataPreparations.incrementAndGet()
            val completed: (Throwable?) -> Unit = {
                try { finishPreparation(result.copy(value = prepared?.boundedForQueue())) }
                finally {
                    activePhotoMetadataPreparations.decrementAndGet()
                    stopTransferServiceIfIdle()
                }
            }
            val admission = photoPlacePreparation.submit(taskId, execute = {
                if (_state.value.tasks.any { it.taskId == taskId && it.isGeneratingFrame }) {
                    // Every admitted lookup gets its own bounded backend time after queueing.
                    val trace: ((String) -> Unit)? = if (com.ztransfer.diagnostics.PhotoLocationDiagnostics.enabled) { detail ->
                        com.ztransfer.diagnostics.PhotoLocationDiagnostics.record(sourceName, "export", detail)
                    } else null
                    prepared = PhotoFrameLocationResolver.resolve(getApplication(), metadata, metadataSettings, trace)
                }
            }, complete = completed)
            if (admission != PhotoGenerationQueue.Admission.ACCEPTED) completed(null)
        }
        when (photoGenerationQueue.submit(taskId, ready = !needsPreparation,
            runWhilePreparing = { !_state.value.photoEffectsEnabled }, execute = execute, complete = complete)) {
            PhotoGenerationQueue.Admission.ACCEPTED -> if (needsMetadata) {
                val key = CameraMetadataKey(
                    sourceUri.toString(), metadataIdentity,
                    metadataFile.handle, metadataFile.size, metadataFile.fileName,
                    metadataFile.captureDate,
                )
                activePhotoMetadataPreparations.incrementAndGet()
                photoMetadataPreparation.prepare(
                    key = key,
                    header = capturedHeader,
                    readMore = { maxBytes ->
                        // Recheck for each expanded read, not only when the task was admitted.
                        val sourceCamera = metadataCamera?.takeIf {
                            metadataIdentity != null && it.photoMetadataIdentity == metadataIdentity
                        }
                        val readStarted = if (PhotoGenerationProbe.enabled) android.os.SystemClock.elapsedRealtime() else 0L
                        val header = try {
                            readCameraFrameMetadataHeader(sourceCamera, metadataFile.handle,
                                "prepare", maxBytes, expectedFile = metadataFile.takeIf { verifyReconnectedFile })
                        } finally {
                            if (PhotoGenerationProbe.enabled) PhotoGenerationProbe.stage(probeSession,
                                "metadata_fetch", android.os.SystemClock.elapsedRealtime() - readStarted)
                        }
                        // Expanded reads belong to the same preparation and camera transaction stream.
                        if (header != null) verifyReconnectedFile = false
                        header
                    },
                    complete = { result ->
                        try {
                            val retained = result.copy(value = result.value ?: taskSnapshot.sourceMetadataSnapshot)
                            if (com.ztransfer.diagnostics.PhotoLocationDiagnostics.enabled) {
                                com.ztransfer.diagnostics.PhotoLocationDiagnostics.record(sourceName, "camera-header",
                                    "state=${result.state} gps=${com.ztransfer.frame.validFrameCoordinates(retained.value?.latitude, retained.value?.longitude)}")
                            }
                            updateTask(taskId) { it.copy(
                                sourceMetadataSnapshot = retained.value,
                                sourceMetadataPrepared = result.state != PreparedPhotoMetadata.State.FAILED,
                            ) }
                            PhotoGenerationProbe.note("FRAME-META", "prepared state=${result.state} reason=${result.detail}")
                            preparePlace(retained)
                        } finally {
                            activePhotoMetadataPreparations.decrementAndGet()
                            stopTransferServiceIfIdle()
                        }
                    },
                )
            } else if (needsPlace) {
                preparePlace(metadataResult.get())
            }
            PhotoGenerationQueue.Admission.DUPLICATE -> {
                // The existing attempt owns its UI state and completion callback.
                activePhotoFrameExports.decrementAndGet()
            }
            PhotoGenerationQueue.Admission.FULL -> {
                val error = IllegalStateException("Photo generation queue capacity reached")
                updateTask(taskId) {
                    it.copy(frameGenerationError = friendlyError(error))
                }
                complete(error)
            }
            PhotoGenerationQueue.Admission.CLOSED -> complete(
                CancellationException("Photo generation queue closed"),
            )
        }
    }

    private fun stopTransferServiceIfIdle() {
        if (!_state.value.isTransferring && activePhotoFrameExports.get() == 0 && activeGenerationAdmissions.get() == 0 && activePhotoMetadataPreparations.get() == 0) {
            TransferService.stop(getApplication())
        }
    }

    /** 按 taskId 更新单个低频任务状态；活动下载的高频进度在独立 StateFlow 中。 */
    private fun updateTask(taskId: Long, transform: (TransferTask) -> TransferTask) {
        val activeProgress = _activeTransferProgress.value?.takeIf { it.taskId == taskId }
        _state.update { state ->
            val index = state.tasks.indexOfFirst { it.taskId == taskId }
            if (index < 0) return@update state
            val current = state.tasks[index]
            val updated = transform(current.withActiveProgress(activeProgress))
            if (updated == current) return@update state
            val tasks = state.tasks.toMutableList()
            tasks[index] = updated
            state.copy(tasks = tasks)
        }
    }

    private inline fun log(message: () -> String) {
        if (BuildConfig.DEBUG) android.util.Log.d(TAG, message())
    }

    private fun getMimeType(fileName: String): String {
        return when {
            fileName.endsWith(".jpg", true) || fileName.endsWith(".jpeg", true) -> "image/jpeg"
            fileName.endsWith(".png", true) -> "image/png"
            fileName.endsWith(".nef", true) -> "image/x-nikon-nef"
            fileName.endsWith(".mov", true) -> "video/quicktime"
            fileName.endsWith(".mp4", true) -> "video/mp4"
            fileName.endsWith(".avi", true) -> "video/x-msvideo"
            else -> "application/octet-stream"
        }
    }

    /**
     * 固定本次清理范围并撤下其中的等待下载。当前下载和已进入生成队列的任务不受影响，
     * 也不发送 PTP Cancel 或断开相机；当前文件正常传完后，下载协程自行收尾。
     * 返回的 ID 同时用于 UI 移除动画和 [finishClearQueue]，不能在动画后重新扩大范围。
     */
    fun beginClearQueue(): Set<Long> {
        val snapshot = _state.value.tasks
        val targetIds = clearQueueTargetIds(snapshot)
        val waitingTaskIds = snapshot.asSequence()
            .filter { it.taskId in targetIds && it.status == TransferStatus.WAITING }
            .mapTo(HashSet()) { it.taskId }
        pendingTransferQueue.withdraw(waitingTaskIds)
        _state.update { state ->
            state.copy(tasks = withdrawQueueTargets(state.tasks, waitingTaskIds))
        }
        return targetIds
    }

    /** 撤下单个等待中的任务（仅 WAITING→CANCELLED）：移除动画播放期间队列不得开始传它。 */
    fun withdrawTask(taskId: Long) {
        if (_state.value.tasks.none {
                it.taskId == taskId && it.status == TransferStatus.WAITING && !it.isGeneratingFrame
            }
        ) return
        pendingTransferQueue.withdraw(listOf(taskId))
        _state.update { state ->
            state.copy(tasks = withdrawQueueTargets(state.tasks, setOf(taskId)))
        }
    }

    /**
     * 清理本次已选中的终态任务，兼顾屏幕外未参与动画的卡片。
     * 动画期间当前文件可能传完、用户可能加入新任务；它们不在 targetIds 内，始终保留。
     * 与 [removeTask] 同规则：已重试回 WAITING 或开始下载/生成的目标也不得移除。
     */
    fun finishClearQueue(targetIds: Set<Long>) {
        _state.update { state ->
            val kept = removeQueueTargets(state.tasks, targetIds)
            if (kept.size == state.tasks.size) {
                state
            } else {
                state.withTaskStructure(kept)
            }
        }
    }

    /**
     * 把任务卡片从队列移除（移除动画结束后调用），返回是否真的移除了。
     * 拒绝移除 TRANSFERING（正在传输）与 WAITING（动画期间被"重试"重置回等待，
     * 说明用户想要它了），以及正在生成派生图的任务——竞态下调用方把卡片弹回原高即可。
     * 合法移除路径上任务必为 CANCELLED/COMPLETED/FAILED（等待中的在标记时已 withdraw）。
     */
    fun removeTask(taskId: Long): Boolean {
        var removed = false
        _state.update { state ->
            val kept = removeQueueTargets(state.tasks, setOf(taskId))
            removed = kept.size != state.tasks.size
            if (removed) {
                state.withTaskStructure(kept)
            } else {
                state
            }
        }
        return removed
    }

    /**
     * 重试失败/取消的任务：保留入队时锁定的边框与水印配置，只创建新的任务 ID
     * 并重置运行状态。这样用户切换设置后，重试仍然得到入队时选定的派生图。
     */
    fun retryFailed(
        cameraProvider: () -> NikonCamera?,
        excludedTaskIds: Set<Long> = emptySet(),
    ) {
        val snapshot = _state.value
        val dirUri = snapshot.transferDirUri
        val excludedForMissingDirectory = if (dirUri != null) emptySet() else snapshot.tasks
            .filter { it.frameGenerationError == null || it.savedOriginalOutput == null }
            .mapTo(HashSet()) { it.taskId }
        val reservedTaskIds = snapshot.tasks.filter { it.file.handle in previewDeleteReservation }.map { it.taskId }
        val retryIds = retryableTransferTaskIds(
            snapshot.tasks, excludedTaskIds + excludedForMissingDirectory + reservedTaskIds,
        )
        if (retryIds.isEmpty()) return
        val attemptsByOldTaskId = snapshot.tasks.asSequence()
            .filter { it.taskId in retryIds }
            .associate { it.taskId to it.newAttempt() }
        _state.update { state ->
            val updatedTasks = state.tasks.map {
                if (
                    it.taskId in retryIds &&
                    it.canRetry
                ) {
                    attemptsByOldTaskId.getValue(it.taskId)
                } else {
                    it
                }
            }
            if (updatedTasks.indices.any { updatedTasks[it].taskId != state.tasks[it].taskId }) {
                state.withTaskStructure(updatedTasks)
            } else {
                state
            }
        }
        val appliedTaskIds = _state.value.tasks.asSequence().mapTo(HashSet()) { it.taskId }
        val appliedAttempts = attemptsByOldTaskId.values.filter {
            it.taskId in appliedTaskIds
        }
        if (appliedAttempts.isNotEmpty()) {
            dispatchRetryAttempts(appliedAttempts, dirUri, cameraProvider)
        }
    }

    /** 同 [retryFailed]：只重置指定任务，绝不影响同一照片的其它边框任务。 */
    fun retrySingleTask(taskId: Long, cameraProvider: () -> NikonCamera?) {
        val snapshot = _state.value
        val task = snapshot.tasks.firstOrNull { it.taskId == taskId } ?: return
        if (!task.canRetry || task.file.handle in previewDeleteReservation) return
        val dirUri = snapshot.transferDirUri
        if (dirUri == null && (task.frameGenerationError == null || task.savedOriginalOutput == null)) return
        val attempt = task.newAttempt()
        _state.update { state ->
            val updatedTasks = state.tasks.map {
                if (
                    it.taskId == taskId &&
                    it.canRetry
                ) {
                    attempt
                } else {
                    it
                }
            }
            if (updatedTasks.indices.any { updatedTasks[it].taskId != state.tasks[it].taskId }) {
                state.withTaskStructure(updatedTasks)
            } else {
                state
            }
        }
        if (_state.value.tasks.any { it.taskId == attempt.taskId }) {
            dispatchRetryAttempts(listOf(attempt), dirUri, cameraProvider)
        }
    }

    private fun dispatchRetryAttempts(
        attempts: List<TransferTask>,
        dirUri: String?,
        cameraProvider: () -> NikonCamera?,
    ) {
        val (generationOnly, downloads) = attempts.partition {
            it.status == TransferStatus.COMPLETED && it.isGeneratingFrame && it.savedOriginalOutput != null
        }
        if (downloads.isNotEmpty()) {
            pendingTransferQueue.addAll(downloads)
            if (!_state.value.pauseAfterCurrent && dirUri != null) processQueue(dirUri, cameraProvider)
        }
        if (generationOnly.isEmpty()) return
        activeGenerationAdmissions.incrementAndGet()
        TransferService.start(getApplication(), useWifi = _state.value.isTransferring)
        val admission = viewModelScope.launch(Dispatchers.Default) {
            for (task in generationOnly) {
                val source = checkNotNull(task.savedOriginalOutput)
                handoffPhotoGeneration(task.taskId) {
                    launchPhotoFrameExport(
                        taskId = task.taskId,
                        treeUri = Uri.parse(source.tree),
                        destinationParentUri = Uri.parse(source.parent),
                        sourceUri = Uri.parse(source.uri),
                        sourceName = source.name,
                        preset = task.framePreset ?: PhotoFramePreset.MIST,
                        borderEnabled = task.framePreset != null && task.frameBorderRequested,
                        metadataSettings = task.frameMetadataSettings
                            ?: defaultPhotoFrameMetadataSettings(task.framePreset ?: PhotoFramePreset.MIST),
                        watermarkRequested = task.frameWatermarkRequested,
                        decorationRequested = task.framePreset != null,
                        filterRequested = task.photoFilterRequested,
                        grainRequested = task.photoGrainRequested,
                        skipIfExisting = true,
                        metadataFile = task.file,
                        // Supplement only from the same body, never reinterpret a handle on a
                        // different camera connected since this original was downloaded.
                        metadataCamera = cameraProvider()?.takeIf {
                            task.metadataCameraIdentity != null && it.photoMetadataIdentity == task.metadataCameraIdentity
                        },
                        cropRecipe = task.cropRecipe,
                        savedCropOutput = task.savedCropOutput,
                    )
                }
            }
        }
        admission.invokeOnCompletion {
            activeGenerationAdmissions.decrementAndGet()
            stopTransferServiceIfIdle()
        }
    }

    override fun onCleared() {
        photoPresetFolderObservers.forEach(AutoCloseable::close)
        photoPresetFolderObservers.clear()
        super.onCleared()
        transferJob?.cancel()
        pendingTransferQueue.clear()
        invalidateDirectoryIndexes()
        photoMetadataPreparation.close()
        photoPlacePreparation.close()
        photoGenerationQueue.close()
        photoMetadataDispatcher.close()
        photoFrameDispatcher.close()
        // 兜底停止前台服务，防止 VM 销毁后通知残留。
        TransferService.stop(getApplication())
    }
}
