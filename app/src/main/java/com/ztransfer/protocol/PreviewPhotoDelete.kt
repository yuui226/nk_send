package com.ztransfer.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal enum class PreviewPhotoDeleteResult {
    Busy, Changed, Rejected, Deleted, Unconfirmed, TransportLost, UnconfirmedTransportLost,
}

/** Longest wait for an in-flight preview read before a delete gives up as busy. */
internal const val PREVIEW_DELETE_MAX_WAIT_MS = 4_000L

private val deletablePhotoExtensions = setOf(".jpg", ".png", ".nef", ".heif", ".heic", ".tiff")

private fun canonicalDeleteExtension(extension: String): String = when (extension) {
    ".jpeg" -> ".jpg"
    ".tif" -> ".tiff"
    ".heic", ".hif" -> ".heif"
    else -> extension
}

private const val PTP_FORMAT_UNDEFINED = 0x3000
private const val PTP_FORMAT_UNDEFINED_IMAGE = 0x3800

/**
 * Nikon ObjectInfo can report NEF as Undefined (Z5 II) or Undefined Image (Z 30 over USB).
 * HEIF has no generic table entry; 0x3808 is the STA direct code from [staDirectDeleteFormatCode].
 */
private fun deleteFormatMatchesExtension(format: Int, extension: String): Boolean = when (extension) {
    ".nef" -> format == PTP_FORMAT_UNDEFINED || format == PTP_FORMAT_UNDEFINED_IMAGE ||
        PtpConstants.getExt(format) == ".nef"
    ".heif" -> format == PTP_FORMAT_UNDEFINED || format == 0x3808
    else -> canonicalDeleteExtension(PtpConstants.getExt(format)) == extension
}

internal fun previewPhotoDeleteTargetIssue(file: NikonCamera.FileInfo): String? {
    val stamp = file.photoObjectStamp ?: return "missing-object-stamp"
    val storage = file.storageIds.singleOrNull() ?: return "storage-count=${file.storageIds.size}"
    val extension = canonicalDeleteExtension(file.extension)
    return when {
        file.handle == 0 || file.handle == -1 -> "invalid-handle"
        storage == 0 || storage == -1 -> "invalid-storage"
        stamp.storageId != null && stamp.storageId != storage -> "stamp-storage-mismatch"
        file.size !in 1L until PtpConstants.SIZE_UNKNOWN -> "invalid-size"
        file.fileName.isBlank() -> "missing-filename"
        file.captureDate.isNullOrBlank() -> "missing-capture-date"
        extension !in deletablePhotoExtensions -> "unsupported-extension"
        stamp.format != null && !deleteFormatMatchesExtension(stamp.format, extension) -> "format-extension-mismatch"
        else -> null
    }
}

private fun samePreviewPhotoDeleteTarget(
    expected: NikonCamera.FileInfo,
    published: NikonCamera.FileInfo,
): Boolean = expected.handle == published.handle && expected.copy(isProtected = published.isProtected) == published

internal fun matchesPublishedPreviewPhotoDeleteTarget(
    expected: NikonCamera.FileInfo,
    published: NikonCamera.FileInfo,
): Boolean = samePreviewPhotoDeleteTarget(expected, published) ||
    published.backupCopies.any { samePreviewPhotoDeleteTarget(expected, it) }

/** Bind the preview to one real object. An unresolved card selection stays ineligible for deletion. */
internal fun previewBackupCopy(
    published: NikonCamera.FileInfo,
    selectedStorageIds: Set<Int>?,
): NikonCamera.FileInfo {
    if (published.backupCopies.isEmpty()) return published
    val copy = if (selectedStorageIds == null) {
        published.backupCopies.singleOrNull { it.handle == published.handle }
    } else {
        published.backupCopies.singleOrNull { file ->
            file.storageIds.singleOrNull()?.let(selectedStorageIds::contains) == true
        }
    }
    return copy ?: published
}

internal fun staDirectDeleteFormatCode(extension: String): Int? = when (canonicalDeleteExtension(extension)) {
    ".jpg" -> 0x3801
    ".tiff" -> 0x3802
    ".png" -> 0x3804
    ".heif" -> 0x3808
    ".nef" -> 0xB101
    else -> null
}

internal fun staDirectPrefixMatches(expectedPrefix: ByteArray?, freshPrefix: ByteArray): Boolean {
    if (expectedPrefix == null) return false
    val compareBytes = minOf(expectedPrefix.size, freshPrefix.size, 4096)
    if (compareBytes < 256) return false
    for (i in 0 until compareBytes) {
        if (expectedPrefix[i] != freshPrefix[i]) return false
    }
    return true
}

internal fun parseCompactCaptureEpochSeconds(value: String): Long? {
    if (value.length < 15 || value[8] != 'T') return null
    val year = value.substring(0, 4).toIntOrNull() ?: return null
    val month = value.substring(4, 6).toIntOrNull() ?: return null
    val day = value.substring(6, 8).toIntOrNull() ?: return null
    val hour = value.substring(9, 11).toIntOrNull() ?: return null
    val minute = value.substring(11, 13).toIntOrNull() ?: return null
    val second = value.substring(13, 15).toIntOrNull() ?: return null
    return runCatching {
        java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply {
            isLenient = false
            clear()
            set(year, month - 1, day, hour, minute, second)
        }.timeInMillis / 1000L
    }.getOrNull()
}

/**
 * 双卡备份写入 FAT32 时可能跨过 2 秒时间戳边界；在文件名与精确字节大小一致的前提下，
 * 允许两张卡的 captureDate 存在 4 秒以内的写入偏差。
 */
internal const val DUAL_CARD_BACKUP_DATE_TOLERANCE_SECONDS = 4L

internal fun dualCardBackupDatesMatch(first: String?, second: String?): Boolean {
    if (first == second) return true
    if (first.isNullOrBlank() || second.isNullOrBlank()) return false
    val firstSeconds = parseCompactCaptureEpochSeconds(first) ?: return false
    val secondSeconds = parseCompactCaptureEpochSeconds(second) ?: return false
    return kotlin.math.abs(firstSeconds - secondSeconds) <= DUAL_CARD_BACKUP_DATE_TOLERANCE_SECONDS
}

internal fun isDualCardBackupCopy(first: NikonCamera.FileInfo, second: NikonCamera.FileInfo): Boolean =
    first.fileName == second.fileName &&
        first.size == second.size &&
        dualCardBackupDatesMatch(first.captureDate, second.captureDate)

/**
 * Nikon's 0x9434 index reports FAT32 file timestamps (2-second granularity / write finish),
 * which can differ from EXIF DateTimeOriginal by a few seconds.
 */
internal fun staDirectCaptureDateMatches(
    expectedDate: String?,
    freshExifDate: String?,
    fromMetadataIndex: Boolean,
): Boolean {
    if (expectedDate.isNullOrBlank() || freshExifDate.isNullOrBlank()) return false
    if (expectedDate == freshExifDate) return true
    if (!fromMetadataIndex) return false
    val expectedSeconds = parseCompactCaptureEpochSeconds(expectedDate) ?: return false
    val freshSeconds = parseCompactCaptureEpochSeconds(freshExifDate) ?: return false
    return kotlin.math.abs(expectedSeconds - freshSeconds) <= 10L
}

internal fun previewPhotoDeleteIdentityIssue(
    expected: NikonCamera.FileInfo,
    fresh: NikonCamera.FileInfo?,
): String? {
    if (fresh == null) return "no-photo"
    previewPhotoDeleteTargetIssue(expected)?.let { return "expected-$it" }
    previewPhotoDeleteTargetIssue(fresh)?.let { return "fresh-$it" }
    val expectedStamp = checkNotNull(expected.photoObjectStamp)
    val freshStamp = checkNotNull(fresh.photoObjectStamp)
    val freshStorage = fresh.storageIds.single()
    val expectedStorage = expected.storageIds.single()
    // Some STA catalogs enumerate an aggregate ID; fresh metadata supplies the concrete store.
    val matchesStorage = expectedStorage == freshStorage ||
        (expectedStamp.storageId == null && expectedStorage and 0xffff == 0 &&
            freshStorage and -0x10000 == expectedStorage)
    val directVerified = freshStamp.directContentVerified &&
        expectedStamp.storageId == null && expectedStamp.parentHandle == null && expectedStamp.format == null
    return when {
        !directVerified &&
            (freshStamp.storageId == null || freshStamp.parentHandle == null || freshStamp.format == null) ->
            "incomplete-fresh-stamp"
        directVerified && freshStamp.format == null -> "incomplete-fresh-stamp"
        expectedStamp.session != freshStamp.session -> "camera-session-changed"
        expectedStamp.epoch != freshStamp.epoch -> "catalog-epoch-changed"
        expectedStamp.parentHandle != null && expectedStamp.parentHandle != freshStamp.parentHandle -> "parent-mismatch"
        expectedStamp.format != null && expectedStamp.format != freshStamp.format -> "format-mismatch"
        !matchesStorage -> "storage-mismatch"
        expected.handle != fresh.handle -> "handle-mismatch"
        expected.fileName != fresh.fileName -> "filename-mismatch"
        expected.size != fresh.size -> "size-mismatch"
        expected.captureDate != fresh.captureDate -> "capture-date-mismatch"
        else -> null
    }
}

/** Accept only the one requested STA MTP property, on the one requested object. */
internal fun readSingleStaDeleteProperty(
    data: ByteArray?,
    handle: Int,
    property: Int,
): ByteArray? {
    if (data == null || data.size < 13) return null
    val input = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    if (input.int != 1 || input.int != handle || (input.short.toInt() and 0xffff) != property) return null
    val expectedType = when (property) {
        PtpConstants.OBJECT_PROP_OBJECT_FORMAT -> 0x0004
        PtpConstants.OBJECT_PROP_STORAGE_ID, PtpConstants.OBJECT_PROP_PARENT_OBJECT -> 0x0006
        PtpConstants.OBJECT_PROP_OBJECT_SIZE -> 0x0008
        PtpConstants.OBJECT_PROP_OBJECT_FILE_NAME, PtpConstants.OBJECT_PROP_DATE_CREATED -> 0xffff
        else -> return null
    }
    if ((input.short.toInt() and 0xffff) != expectedType) return null
    return data.copyOfRange(input.position(), data.size)
}

private fun readStaDeleteText(data: ByteArray): String? =
    parsePtpObjectFileName(data)?.takeIf { it.second == data.size }?.first

/** Nikon STA may deny ObjectInfo even though individual MTP identity properties are readable. */
internal fun readStaPreviewDeleteIdentity(
    handle: Int,
    session: String,
    epoch: Long,
    trace: (String) -> Unit = {},
    readProperty: (Int) -> Pair<Int, ByteArray?>,
): NikonCamera.ObjectInfoResult {
    val unverifiable = NikonCamera.ObjectInfoResult(null, false)
    fun field(property: Int, width: Int): ByteBuffer? {
        val (response, data) = readProperty(property)
        if (response == PtpConstants.RESPONSE_OK && data?.size != width) {
            trace("property 0x${property.toString(16)} invalid length expected=$width")
        }
        return data?.takeIf { response == PtpConstants.RESPONSE_OK && it.size == width }
            ?.let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN) }
    }
    val (nameResponse, nameBytes) = readProperty(PtpConstants.OBJECT_PROP_OBJECT_FILE_NAME)
    val name = nameBytes.takeIf { nameResponse == PtpConstants.RESPONSE_OK }
        ?.let(::readStaDeleteText) ?: return unverifiable
    val storage = field(PtpConstants.OBJECT_PROP_STORAGE_ID, 4)?.int ?: return unverifiable
    val format = field(PtpConstants.OBJECT_PROP_OBJECT_FORMAT, 2)?.short?.toInt()?.and(0xffff) ?: return unverifiable
    val parent = field(PtpConstants.OBJECT_PROP_PARENT_OBJECT, 4)?.int ?: return unverifiable
    val size = field(PtpConstants.OBJECT_PROP_OBJECT_SIZE, 8)?.long ?: return unverifiable
    val (dateResponse, dateBytes) = readProperty(PtpConstants.OBJECT_PROP_DATE_CREATED)
    val date = dateBytes.takeIf { dateResponse == PtpConstants.RESPONSE_OK }
        ?.let(::readStaDeleteText) ?: return unverifiable
    return NikonCamera.ObjectInfoResult(
        NikonCamera.FileInfo(
            handle = handle,
            size = size,
            fileName = name,
            captureDate = date,
            storageIds = setOf(storage),
            photoObjectStamp = NikonCamera.PhotoObjectStamp(session, epoch, storage, parent, format),
        ),
        successful = true,
        responseCode = PtpConstants.RESPONSE_OK,
    )
}

internal data class PreviewDeleteTarget(val file: NikonCamera.FileInfo, val slot: Int?)

/** The same targets drive the label and the destructive command. */
internal fun previewDeleteTargets(
    file: NikonCamera.FileInfo,
    published: NikonCamera.FileInfo,
    selectedSlot: Int?,
    storageBySlot: Map<Int, Set<Int>>,
): List<PreviewDeleteTarget> {
    if (!matchesPublishedPreviewPhotoDeleteTarget(file, published)) return emptyList()
    val backups = published.backupCopies
    val copies = if (selectedSlot == null && backups.isNotEmpty()) {
        if (backups.size != 2 || backups[0].handle == backups[1].handle ||
            backups.none { samePreviewPhotoDeleteTarget(file, it) } || backups.any {
                it.fileName != file.fileName || it.size != file.size ||
                    !dualCardBackupDatesMatch(it.captureDate, file.captureDate)
            }
        ) return emptyList()
        backups
    } else listOf(file)

    val showSlots = storageBySlot.size > 1
    val targets = copies.map { copy ->
        val storage = copy.storageIds.singleOrNull() ?: return emptyList()
        // Browse filters may assign fallback numbers; only use reported slots for deletion.
        val slot = PtpConstants.reportedStorageSlot(storage)?.takeIf { storage in storageBySlot[it].orEmpty() }
        if ((selectedSlot != null && slot != selectedSlot) || (showSlots && slot == null)) {
            return emptyList()
        }
        PreviewDeleteTarget(copy, slot.takeIf { showSlots })
    }
    if (targets.size == 2 && (!showSlots || targets[0].slot == targets[1].slot)) {
        return emptyList()
    }
    return targets.sortedBy { it.slot }
}

internal fun previewPhotoDeleteResultForResponse(responseCode: Int): PreviewPhotoDeleteResult = when (responseCode) {
    PtpConstants.RESPONSE_OK -> PreviewPhotoDeleteResult.Deleted
    PtpConstants.DEVICE_BUSY -> PreviewPhotoDeleteResult.Busy
    else -> PreviewPhotoDeleteResult.Rejected
}

/** Revalidate each file immediately before its command, under one camera transaction. */
internal fun verifyAndDeletePreviewObjects(
    files: List<NikonCamera.FileInfo>,
    stillCurrent: () -> Boolean,
    readObject: (Int) -> NikonCamera.ObjectInfoResult,
    deleteObject: (Int) -> Int,
    onTransportFailure: (Int, Exception) -> PreviewPhotoDeleteResult,
    trace: (String) -> Unit = {},
): List<PreviewPhotoDeleteResult> {
    val results = MutableList(files.size) { PreviewPhotoDeleteResult.Changed }
    if (files.map { it.handle }.distinct().size != files.size) return results

    for ((index, file) in files.withIndex()) {
        val issue = previewPhotoDeleteTargetIssue(file)
        if (issue != null) {
            trace("blocked: $issue")
            break
        }
        if (!stillCurrent()) break
        try {
            trace("preflight read")
            val fresh = readObject(file.handle)
            if (!fresh.successful) {
                trace("blocked: preflight metadata unavailable")
                break
            }
            val mismatch = previewPhotoDeleteIdentityIssue(file, fresh.file)
            if (mismatch != null) {
                trace("blocked: identity $mismatch")
                break
            }
            if (!stillCurrent()) break
            val response = deleteObject(file.handle)
            results[index] = previewPhotoDeleteResultForResponse(response)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            results[index] = onTransportFailure(files[index].handle, error)
            return results
        }
    }
    return results
}
