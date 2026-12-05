package com.ztransfer.viewmodel

import com.ztransfer.protocol.NikonCamera
import com.ztransfer.protocol.PtpConstants
import com.ztransfer.protocol.isDualCardBackupCopy
import com.ztransfer.protocol.parseCompactCaptureEpochSeconds
import com.ztransfer.protocol.selectNewestFileHeadIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

private val REVIEW_PHOTO_EXTENSIONS = setOf(".jpg", ".jpeg", ".nef", ".nrw", ".tif", ".tiff", ".heif", ".hif", ".heic")

private val REVIEW_RENDERED_EXTENSIONS = setOf(".jpg", ".jpeg", ".tif", ".tiff", ".heif", ".hif", ".heic")
private val REVIEW_RAW_EXTENSIONS = setOf(".nef", ".nrw")

// A RAW can finish writing long after its JPEG/HEIF. Reused file numbers live in another folder.
private const val REVIEW_CAPTURE_SKEW_SECONDS = 120L

private fun reviewStem(file: NikonCamera.FileInfo) =
    file.fileName.substringBeforeLast('.').lowercase(Locale.ROOT)

// Nikon stores the format in the high byte and the file number in the low 24 bits, so the
// JPEG and NEF of one shot share that number even when a derived name does not.
private fun reviewHandleIdentity(file: NikonCamera.FileInfo): Int? =
    (file.handle and 0x00FFFFFF).takeIf { file.handle ushr 24 != 0 }

private fun sameReviewCapture(first: NikonCamera.FileInfo, second: NikonCamera.FileInfo): Boolean {
    if (reviewStem(first) == reviewStem(second)) return true
    val firstIdentity = reviewHandleIdentity(first)
    val secondIdentity = reviewHandleIdentity(second)
    return firstIdentity != null && firstIdentity == secondIdentity &&
        (first.handle ushr 24) != (second.handle ushr 24)
}

// PTP, EXIF, and the STA file index can describe one capture with different precision or write time.
private fun reviewCaptureDate(file: NikonCamera.FileInfo): String? =
    file.captureDate?.trim()?.takeIf { it.isNotEmpty() }?.take(15)

private fun reviewCaptureDate(files: List<NikonCamera.FileInfo>): String? =
    files.mapNotNull(::reviewCaptureDate).maxByOrNull { it.length }

private fun reviewDatesCompatible(first: String?, second: String?): Boolean {
    if (first == null || second == null || first == second ||
        first.startsWith(second) || second.startsWith(first)
    ) return true
    val firstSeconds = parseCompactCaptureEpochSeconds(first) ?: return false
    val secondSeconds = parseCompactCaptureEpochSeconds(second) ?: return false
    return kotlin.math.abs(firstSeconds - secondSeconds) <= REVIEW_CAPTURE_SKEW_SECONDS
}

private fun reviewFormatTag(extension: String): String =
    when (val tag = extension.removePrefix(".").uppercase(Locale.ROOT)) {
        "JPEG" -> "JPG"
        "TIFF" -> "TIF"
        else -> tag
    }

private fun reviewCompanions(first: NikonCamera.FileInfo, second: NikonCamera.FileInfo): Boolean {
    if (!sameReviewCapture(first, second)) return false
    val firstDate = reviewCaptureDate(first)
    val secondDate = reviewCaptureDate(second)
    if (!reviewDatesCompatible(firstDate, secondDate)) return false
    return (first.extension in REVIEW_RENDERED_EXTENSIONS && second.extension in REVIEW_RAW_EXTENSIONS) ||
        (first.extension in REVIEW_RAW_EXTENSIONS && second.extension in REVIEW_RENDERED_EXTENSIONS)
}

/** One page retains its source formats, prefers a rendered file for FHD, and keeps its first object's key. */
internal data class RemoteReviewPhoto(val files: List<NikonCamera.FileInfo>) {
    val key: Int get() = files.first().handle
    val file: NikonCamera.FileInfo get() =
        files.firstOrNull { it.extension in REVIEW_RENDERED_EXTENSIONS } ?: files.first()
    val pairedRawExtension: String? get() = if (file.extension in REVIEW_RENDERED_EXTENSIONS)
        files.firstOrNull { it.extension in REVIEW_RAW_EXTENSIONS }?.extension else null
    val pairedFormatLabel: String? get() = pairedRawExtension?.let { raw ->
        "${reviewFormatTag(file.extension)}+${reviewFormatTag(raw)}"
    }
    val backupCardSlots: List<Int>
        get() {
            if (files.size == 1 && files.first().backupCopies.isEmpty()) return emptyList()
            val copiesBySlot = files.flatMap { it.backupCopies.ifEmpty { listOf(it) } }.groupBy { copy ->
                copy.storageIds.mapNotNull(PtpConstants::reportedStorageSlot).distinct().singleOrNull()
            }
            val cardTwo = copiesBySlot[2].orEmpty()
            val hasBackup = copiesBySlot[1].orEmpty().any { first ->
                cardTwo.any { second -> first.handle != second.handle && isDualCardBackupCopy(first, second) }
            }
            return if (hasBackup) listOf(1, 2) else emptyList()
        }
    val captureDate: String? get() = reviewCaptureDate(files)

    fun displayFile(openingHandle: Int?): NikonCamera.FileInfo =
        files.firstOrNull { it.handle == openingHandle } ?: file

    fun canPair(file: NikonCamera.FileInfo): Boolean {
        val date = reviewCaptureDate(file)
        if (!reviewDatesCompatible(captureDate, date)) return false
        // With no timestamp, merge only complementary formats, never two same-name renders/RAWs.
        val family = when (file.extension) {
            in REVIEW_RENDERED_EXTENSIONS -> REVIEW_RENDERED_EXTENSIONS
            in REVIEW_RAW_EXTENSIONS -> REVIEW_RAW_EXTENSIONS
            else -> return false
        }
        return files.none { it.extension in family } && files.any { reviewCompanions(it, file) }
    }
}

/** Append-only page positions: a later companion enriches its existing page, never inserts a duplicate. */
private class ReviewPhotos {
    private val photos = mutableListOf<RemoteReviewPhoto>()
    private val indicesByStem = mutableMapOf<String, MutableList<Int>>()
    private val indicesByIdentity = mutableMapOf<Int, MutableList<Int>>()
    private val handles = hashSetOf<Int>()
    val size: Int get() = photos.size
    fun snapshot(): List<RemoteReviewPhoto> = photos.toList()

    private fun remember(index: Int, file: NikonCamera.FileInfo) {
        indicesByStem.getOrPut(reviewStem(file)) { mutableListOf() }.let { indices ->
            if (index !in indices) indices += index
        }
        val identity = reviewHandleIdentity(file) ?: return
        indicesByIdentity.getOrPut(identity) { mutableListOf() }.let { indices ->
            if (index !in indices) indices += index
        }
    }

    fun addAll(files: List<NikonCamera.FileInfo>) {
        for (file in files) {
            if (file.extension !in REVIEW_PHOTO_EXTENSIONS || !handles.add(file.handle)) continue
            val stemIndices = indicesByStem[reviewStem(file)].orEmpty()
            val identityIndices = reviewHandleIdentity(file)?.let(indicesByIdentity::get).orEmpty()
            val date = reviewCaptureDate(file)
            // Same filename merges across write skew. A different derived name still joins
            // when Nikon's format-coded handle identifies the same file number.
            val dated = if (date == null) emptyList() else stemIndices.filter { index ->
                val existing = photos[index].captureDate
                existing != null && reviewDatesCompatible(existing, date)
            }
            val target = if (dated.isNotEmpty()) dated.singleOrNull()
                else (stemIndices + identityIndices).distinct().filter { photos[it].canPair(file) }.singleOrNull()
            if (target == null) {
                remember(photos.size, file)
                photos += RemoteReviewPhoto(listOf(file))
            } else {
                photos[target] = photos[target].copy(files = photos[target].files + file)
                remember(target, file)
            }
        }
    }
}

internal fun reviewPhotos(files: List<NikonCamera.FileInfo>): List<RemoteReviewPhoto> =
    ReviewPhotos().apply { addAll(files) }.snapshot()

/**
 * Handles are frozen at open. Metadata is read a page at a time, independently of album filters.
 * Merge newest-first directory runs by capture time. Finish a whole timestamp group before
 * publishing it, so a RAW on card 1 cannot appear before its JPEG on card 2 has been considered.
 */
internal class RemoteReviewCatalog(
    private val handleRuns: List<List<Int>>,
    private val readFile: suspend (Int) -> NikonCamera.FileInfo?,
) {
    val handles: Set<Int> = handleRuns.flatten().toSet()
    private val mutex = Mutex()
    private val cursors = IntArray(handleRuns.size)
    private val heads = MutableList<NikonCamera.FileInfo?>(handleRuns.size) { null }
    private val published = ReviewPhotos()
    private val pendingGroup = mutableListOf<NikonCamera.FileInfo>()
    var hasMore: Boolean = true
        private set

    companion object {
        fun fromStorageHandles(
            rawHandlesByStorage: List<Pair<Int, List<Int>>>,
            openingCaptureHandle: Int? = null,
            readFile: suspend (Int) -> NikonCamera.FileInfo?,
        ): RemoteReviewCatalog {
            // Match the album scan: camera directory IDs do not determine shooting order.
            val runs = newestFirstHandleOrders(rawHandlesByStorage).flatMap { order ->
                splitNewestFirstHandleRuns(order.newestFirstHandles)
            }
            // Give a confirmed capture its own head so an equal timestamp cannot hide it
            // behind older objects. It still competes with all other heads by capture date.
            val openingRuns = if (openingCaptureHandle != null && runs.any { openingCaptureHandle in it }) {
                listOf(listOf(openingCaptureHandle)) + runs.map { run -> run.filterNot { it == openingCaptureHandle } }
            } else {
                runs
            }
            // Some STA bodies omit StorageID in file metadata. Only use enumeration
            // to fill it in when the same handle was not returned for both slots.
            val enumeratedStorageIds by lazy {
                analyzeStaDirectStorageLayout(rawHandlesByStorage).storageIdsByHandle
            }
            return RemoteReviewCatalog(openingRuns) { handle ->
                val file = readFile(handle)
                if (file == null || file.storageIds.isNotEmpty() || rawHandlesByStorage.size <= 1) {
                    file
                } else {
                    val storageIds = enumeratedStorageIds[handle].orEmpty()
                    if (storageIds.isEmpty()) file else file.copy(storageIds = storageIds)
                }
            }
        }
    }

    private fun pendingCompanion(file: NikonCamera.FileInfo): Boolean {
        val date = reviewCaptureDate(pendingGroup)
        val nextDate = reviewCaptureDate(file)
        return reviewDatesCompatible(date, nextDate) &&
            pendingGroup.any { reviewCompanions(it, file) }
    }

    private suspend fun peek(): Pair<Int, NikonCamera.FileInfo>? {
        for (slot in handleRuns.indices) {
            val handles = handleRuns[slot]
            while (heads[slot] == null && cursors[slot] < handles.size) {
                // Advance only after a successful response; a cancelled/failed read remains retryable.
                val file = readFile(handles[cursors[slot]])
                cursors[slot]++
                heads[slot] = file
            }
        }
        // A missing timestamp on one card must not postpone the other half past this page.
        val partner = heads.indexOfFirst { head -> head != null && pendingCompanion(head) }
        val slot = partner.takeIf { it >= 0 } ?: selectNewestFileHeadIndex(heads) ?: return null
        return slot to checkNotNull(heads[slot])
    }

    suspend fun loadNextPage(pageSize: Int = 12): List<RemoteReviewPhoto> = mutex.withLock {
        require(pageSize > 0)
        val target = published.size + pageSize
        while (hasMore && published.size < target) {
            while (true) {
                val next = peek()
                val date = reviewCaptureDate(pendingGroup)
                val sameGroup = next != null && (pendingGroup.isEmpty() ||
                    (date != null && date == reviewCaptureDate(next.second)) || pendingCompanion(next.second))
                if (!sameGroup) {
                    published.addAll(pendingGroup)
                    pendingGroup.clear()
                    if (next == null) hasMore = false
                    break
                }
                val (slot, file) = checkNotNull(next)
                pendingGroup += file
                heads[slot] = null
            }
        }
        published.snapshot()
    }
}

/** Keep the opening page unpublished until a recent capture is visible in a fresh camera catalog. */
internal suspend fun awaitRemoteReviewCatalog(
    openingCaptureHandle: Int?,
    retryDelayMs: Long = 250,
    readCatalog: suspend () -> RemoteReviewCatalog,
): RemoteReviewCatalog? {
    repeat(5) { attempt ->
        if (attempt != 0) delay(retryDelayMs)
        val catalog = readCatalog()
        if (openingCaptureHandle == null || openingCaptureHandle in catalog.handles) return catalog
    }
    return null
}

internal data class RemoteReviewOpening(
    val catalog: RemoteReviewCatalog?,
    val photos: List<RemoteReviewPhoto>,
)

internal suspend fun loadRemoteReviewOpening(
    openingCaptureHandle: Int?,
    readCapture: suspend (Int) -> NikonCamera.FileInfo?,
    readCatalog: suspend () -> RemoteReviewCatalog,
): RemoteReviewOpening? {
    if (openingCaptureHandle != null) {
        val capture = try {
            readCapture(openingCaptureHandle)?.takeIf { it.extension in REVIEW_PHOTO_EXTENSIONS }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (capture != null) return RemoteReviewOpening(null, listOf(RemoteReviewPhoto(listOf(capture))))
    }
    val catalog = awaitRemoteReviewCatalog(openingCaptureHandle, readCatalog = readCatalog) ?: return null
    return RemoteReviewOpening(catalog, catalog.loadNextPage(pageSize = 1))
}
