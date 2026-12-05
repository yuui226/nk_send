package com.ztransfer.protocol

import com.ztransfer.viewmodel.TransferStatus
import com.ztransfer.viewmodel.TransferTask
import com.ztransfer.viewmodel.blocksPreviewCameraDelete
import com.ztransfer.viewmodel.mergeStorageMembership
import com.ztransfer.viewmodel.reconcilePublishedCameraFiles
import com.ztransfer.viewmodel.storageIdsBySlot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PreviewPhotoDeleteTest {
    private val storageId = 0x10001
    private val original = NikonCamera.FileInfo(
        15, 50_000, "A.JPG", "20261129T152035",
        storageIds = setOf(storageId),
        photoObjectStamp = NikonCamera.PhotoObjectStamp("session-a", 1, storageId, 10, 0x3801),
    )

    private fun secondCardCopy() = original.copy(
        handle = 27,
        storageIds = setOf(0x20001),
        photoObjectStamp = checkNotNull(original.photoObjectStamp).copy(storageId = 0x20001),
    )

    private fun verifyAndDeleteSinglePreviewObject(
        file: NikonCamera.FileInfo,
        stillCurrent: () -> Boolean,
        readObject: (Int) -> NikonCamera.ObjectInfoResult,
        deleteObject: (Int) -> Int,
        trace: (String) -> Unit = {},
    ): PreviewPhotoDeleteResult = verifyAndDeletePreviewObjects(
        listOf(file), stillCurrent, readObject, deleteObject, { _, error -> throw error }, trace,
    ).single()

    @Test
    fun labelsAndFrozenTargetsFollowTheSelectedCardOrKnownBackupCopies() {
        val second = secondCardCopy()
        val slots = mapOf(1 to original.storageIds, 2 to second.storageIds)
        val merged = mergeStorageMembership(original, second)
        val frozen = previewDeleteTargets(original, original, null, slots)
        assertEquals(listOf(PreviewDeleteTarget(original, 1)), frozen)
        assertEquals(listOf(PreviewDeleteTarget(original, 1), PreviewDeleteTarget(second, 2)),
            previewDeleteTargets(original, merged, null, slots))
        assertEquals(listOf(PreviewDeleteTarget(original, 1)), frozen)
        assertEquals(listOf(PreviewDeleteTarget(second, 2)), previewDeleteTargets(second, merged, 2, slots))
        assertTrue(previewDeleteTargets(original, merged, 2, slots).isEmpty())
        assertEquals(listOf(PreviewDeleteTarget(original, null)),
            previewDeleteTargets(original, original, null, mapOf(1 to original.storageIds)))
    }

    @Test
    fun cardOrderDoesNotFollowTheRepresentativeOrStorageEnumerationOrder() {
        val second = secondCardCopy()
        val slots = storageIdsBySlot(listOf(0x20001, 0x10001))
        val merged = mergeStorageMembership(second, original)

        assertEquals(second, previewBackupCopy(merged, null))
        assertEquals(original, previewBackupCopy(merged, slots.getValue(1)))
        assertEquals(listOf(PreviewDeleteTarget(original, 1)), previewDeleteTargets(original, merged, 1, slots))
        assertEquals(listOf(PreviewDeleteTarget(original, 1), PreviewDeleteTarget(second, 2)),
            previewDeleteTargets(second, merged, null, slots))
    }

    @Test
    fun guessedCardNumbersCannotAuthorizeDeletion() {
        val unknownStorage = 0x30001
        val unknown = secondCardCopy().copy(
            storageIds = setOf(unknownStorage),
            photoObjectStamp = checkNotNull(secondCardCopy().photoObjectStamp).copy(storageId = unknownStorage),
        )
        val merged = mergeStorageMembership(original, unknown)
        val slots = storageIdsBySlot(listOf(storageId, unknownStorage))
        assertEquals(setOf(unknownStorage), slots[2])

        assertTrue(previewDeleteTargets(original, merged, null, slots).isEmpty())
        assertTrue(previewDeleteTargets(unknown, merged, 2, slots).isEmpty())
        assertEquals(listOf(PreviewDeleteTarget(original, 1)), previewDeleteTargets(original, merged, 1, slots))
        assertEquals(listOf(PreviewDeleteTarget(unknown, null)),
            previewDeleteTargets(unknown, unknown, null, storageIdsBySlot(listOf(unknownStorage))))
    }

    @Test
    fun malformedBackupRowsCannotExpandTheDeletionScope() {
        val second = secondCardCopy()
        val slots = storageIdsBySlot(listOf(storageId, 0x20001, 0x10002))
        val merged = mergeStorageMembership(original, second)
        val invalidCopies = listOf(
            listOf(original),
            listOf(original, second.copy(handle = original.handle)),
            listOf(original, second.copy(fileName = "UNRELATED.JPG")),
            listOf(original, second.copy(storageIds = setOf(0x10002))),
            listOf(second, second.copy(handle = 28)),
            listOf(original, second, second.copy(handle = 28)),
        )
        invalidCopies.forEach { copies ->
            assertTrue(previewDeleteTargets(original, merged.copy(backupCopies = copies), null, slots).isEmpty())
        }
    }

    @Test
    fun submitsEachVerifiedDeleteAndReportsEachResponse() {
        val second = secondCardCopy()
        for (secondMatches in listOf(false, true)) {
            val requests = mutableListOf<String>()
            val results = verifyAndDeletePreviewObjects(
                listOf(original, second), { true },
                { handle ->
                    requests += "verify $handle"
                    val fresh = if (handle == original.handle) original
                    else if (secondMatches) second else second.copy(size = second.size + 1)
                    NikonCamera.ObjectInfoResult(fresh, true)
                },
                { handle ->
                    requests += "delete $handle"
                    if (handle == original.handle) PtpConstants.RESPONSE_OK else 0x200D
                },
                { _, error -> throw error },
            )
            if (secondMatches) {
                assertEquals(
                    listOf("verify 15", "delete 15", "verify 27", "delete 27"),
                    requests,
                )
                assertEquals(listOf(PreviewPhotoDeleteResult.Deleted, PreviewPhotoDeleteResult.Rejected), results)
            } else {
                assertEquals(listOf("verify 15", "delete 15", "verify 27"), requests)
                assertEquals(listOf(PreviewPhotoDeleteResult.Deleted, PreviewPhotoDeleteResult.Changed), results)
            }
        }
    }

    @Test
    fun stopsAtSecondCopyWhenItsIdentityChangesAfterTheFirstWasDeleted() {
        val second = secondCardCopy()
        val sent = mutableListOf<Int>()
        val results = verifyAndDeletePreviewObjects(
            listOf(original, second), { true },
            { handle ->
                val fresh = when {
                    handle == original.handle -> original
                    sent.isEmpty() -> second
                    else -> second.copy(fileName = "B.JPG")
                }
                NikonCamera.ObjectInfoResult(fresh, true)
            },
            { sent += it; PtpConstants.RESPONSE_OK },
            { _, error -> throw error },
        )
        assertEquals(listOf(original.handle), sent)
        assertEquals(listOf(PreviewPhotoDeleteResult.Deleted, PreviewPhotoDeleteResult.Changed), results)
    }

    @Test
    fun losingTransportDuringSecondDeletePreservesTheFirstConfirmedDeletion() {
        val second = secondCardCopy()
        val files = mapOf(original.handle to original, second.handle to second)
        val requests = mutableListOf<String>()
        val results = verifyAndDeletePreviewObjects(
            listOf(original, second), { true },
            { NikonCamera.ObjectInfoResult(files.getValue(it), true) },
            { handle ->
                requests += "delete $handle"
                if (handle == second.handle) throw java.io.EOFException()
                PtpConstants.RESPONSE_OK
            },
            { _, _ -> PreviewPhotoDeleteResult.UnconfirmedTransportLost },
        )
        assertEquals(listOf("delete 15", "delete 27"), requests)
        assertEquals(listOf(PreviewPhotoDeleteResult.Deleted, PreviewPhotoDeleteResult.UnconfirmedTransportLost), results)
    }

    @Test
    fun deletesOnlyTheVerifiedHandleOnTheSecondCard() {
        val secondStorage = 0x20001
        val secondCardPhoto = original.copy(
            handle = 27,
            storageIds = setOf(secondStorage),
            photoObjectStamp = checkNotNull(original.photoObjectStamp).copy(storageId = secondStorage),
        )
        val merged = mergeStorageMembership(original, secondCardPhoto)
        assertEquals(original, previewBackupCopy(merged, null))
        val previewed = previewBackupCopy(merged, setOf(secondStorage))
        assertEquals(secondCardPhoto, previewed)
        assertTrue(matchesPublishedPreviewPhotoDeleteTarget(previewed, merged))
        assertFalse(matchesPublishedPreviewPhotoDeleteTarget(previewed.copy(size = 99_999), merged))
        val sent = mutableListOf<Int>()
        val result = verifyAndDeleteSinglePreviewObject(
            previewed, { true },
            { handle ->
                assertEquals(secondCardPhoto.handle, handle)
                NikonCamera.ObjectInfoResult(secondCardPhoto, true)
            },
            { sent += it; PtpConstants.RESPONSE_OK },
            trace = {},
        )
        assertEquals(PreviewPhotoDeleteResult.Deleted, result)
        assertEquals(listOf(secondCardPhoto.handle), sent)
        val copies = mapOf(original.handle to original, secondCardPhoto.handle to secondCardPhoto)
        assertEquals(listOf(original), reconcilePublishedCameraFiles(listOf(merged), setOf(original.handle), copies))
        assertEquals(
            listOf(secondCardPhoto),
            reconcilePublishedCameraFiles(listOf(merged), setOf(secondCardPhoto.handle), copies),
        )
    }

    @Test
    fun mergedCopiesCannotBeSubmittedAsOnePhysicalFile() {
        val merged = original.copy(storageIds = setOf(storageId, 0x20001))
        assertEquals(merged, previewBackupCopy(merged, setOf(0x20001)))
        assertEquals(
            PreviewPhotoDeleteResult.Changed,
            verifyAndDeleteSinglePreviewObject(
                merged, { true },
                { error("An ambiguous target must stop before querying the camera") },
                { error("An ambiguous target must never be deleted") }, trace = {},
            ),
        )
    }

    @Test
    fun refusesChangedIdentityEvenWhenHandleAndNameMatch() {
        val stamp = checkNotNull(original.photoObjectStamp)
        val changed = listOf(
            original.copy(photoObjectStamp = stamp.copy(session = "session-b")),
            original.copy(photoObjectStamp = stamp.copy(epoch = 2)),
            original.copy(photoObjectStamp = stamp.copy(parentHandle = 11)),
            original.copy(fileName = "B.JPG"),
            original.copy(size = 50_001),
            original.copy(captureDate = "20261129T152036"),
            original.copy(storageIds = setOf(storageId, 0x20001)),
            original.copy(photoObjectStamp = null),
        )
        for (replacement in changed) {
            assertEquals(
                PreviewPhotoDeleteResult.Changed,
                verifyAndDeleteSinglePreviewObject(original, { true }, {
                    NikonCamera.ObjectInfoResult(replacement, true)
                }, { error("A changed object must never be deleted") }, trace = {}),
            )
        }
    }

    @Test
    fun neverReadsOrDeletesWildcardHandles() {
        for (handle in listOf(0, -1)) {
            assertEquals(
                PreviewPhotoDeleteResult.Changed,
                verifyAndDeleteSinglePreviewObject(
                    original.copy(handle = handle), { true },
                    { error("Invalid handle must not enter the protocol") },
                    { error("Invalid handle must not be deleted") },
                    trace = {},
                ),
            )
        }
    }

    @Test
    fun aChangedSelectionAfterFreshReadDoesNotSendDelete() {
        var current = true
        val status = verifyAndDeleteSinglePreviewObject(original, { current }, {
            current = false
            NikonCamera.ObjectInfoResult(original, true)
        }, { error("The original confirmation was invalidated") }, trace = {})
        assertEquals(PreviewPhotoDeleteResult.Changed, status)
    }

    @Test
    fun identityMismatchReportsTheFailedFieldBeforeSendingAnyDelete() {
        val trace = mutableListOf<String>()
        val status = verifyAndDeleteSinglePreviewObject(
            original,
            stillCurrent = { true },
            readObject = { NikonCamera.ObjectInfoResult(original.copy(size = original.size + 1), true) },
            deleteObject = { error("A changed photo must not be deleted") },
            trace = { trace.add(it) },
        )
        assertEquals(PreviewPhotoDeleteResult.Changed, status)
        assertEquals(listOf("preflight read", "blocked: identity size-mismatch"), trace)
    }

    @Test
    fun resultMapsDirectlyFromStrictDeleteObjectResponse() {
        for ((responseCode, expected) in listOf(
            PtpConstants.RESPONSE_OK to PreviewPhotoDeleteResult.Deleted,
            PtpConstants.DEVICE_BUSY to PreviewPhotoDeleteResult.Busy,
            0x200D to PreviewPhotoDeleteResult.Rejected,
            0x200F to PreviewPhotoDeleteResult.Rejected,
        )) {
            val requests = mutableListOf<Pair<String, Int>>()
            val result = verifyAndDeleteSinglePreviewObject(original, { true }, { handle ->
                requests += "identity" to handle
                NikonCamera.ObjectInfoResult(original, true)
            }, { handle ->
                requests += "delete" to handle
                responseCode
            }, trace = {})
            assertEquals(expected, result)
            assertEquals(listOf("identity" to 15, "delete" to 15), requests)
        }
    }

    private fun ptpText(value: String): ByteArray =
        byteArrayOf((value.length + 1).toByte()) + (value + "\u0000").toByteArray(Charsets.UTF_16LE)

    private fun littleEndian(size: Int, encode: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(encode).array()

    private fun staProperties(): Map<Int, ByteArray> = mapOf(
        PtpConstants.OBJECT_PROP_OBJECT_FILE_NAME to ptpText(original.fileName),
        PtpConstants.OBJECT_PROP_STORAGE_ID to littleEndian(4) { putInt(storageId) },
        PtpConstants.OBJECT_PROP_PARENT_OBJECT to littleEndian(4) { putInt(10) },
        PtpConstants.OBJECT_PROP_OBJECT_FORMAT to littleEndian(2) { putShort(0x3801) },
        PtpConstants.OBJECT_PROP_OBJECT_SIZE to littleEndian(8) { putLong(original.size) },
        PtpConstants.OBJECT_PROP_DATE_CREATED to ptpText(checkNotNull(original.captureDate)),
    )

    @Test
    fun staPropertyListMustBeScopedToTheSameObjectAndProperty() {
        val format = PtpConstants.OBJECT_PROP_OBJECT_FORMAT
        fun payload(handle: Int, count: Int = 1, valueType: Int = 0x0004): ByteArray =
            littleEndian(14) {
                putInt(count)
                putInt(handle)
                putShort(format.toShort())
                putShort(valueType.toShort())
                putShort(0x3801)
            }

        val exact = readSingleStaDeleteProperty(payload(original.handle), original.handle, format)
        assertTrue(exact?.contentEquals(byteArrayOf(0x01, 0x38)) == true)
        assertNull(readSingleStaDeleteProperty(payload(original.handle + 1), original.handle, format))
        assertNull(readSingleStaDeleteProperty(payload(original.handle, count = 2), original.handle, format))
        assertNull(readSingleStaDeleteProperty(payload(original.handle, valueType = 0x0006), original.handle, format))
    }

    @Test
    fun staFallbackChecksFreshIdentityAndAcceptsItsConcreteStorageOnly() {
        val stamp = checkNotNull(original.photoObjectStamp)
        val direct = original.copy(
            storageIds = setOf(0x10000),
            photoObjectStamp = stamp.copy(storageId = null, parentHandle = null, format = null),
        )
        val properties = staProperties()
        val fresh = readStaPreviewDeleteIdentity(original.handle, stamp.session, stamp.epoch) {
            PtpConstants.RESPONSE_OK to properties.getValue(it)
        }
        assertTrue(fresh.successful)
        assertNull(previewPhotoDeleteIdentityIssue(direct, fresh.file))
        assertEquals("filename-mismatch", previewPhotoDeleteIdentityIssue(direct.copy(fileName = "B.JPG"), fresh.file))
        assertEquals("storage-mismatch", previewPhotoDeleteIdentityIssue(direct.copy(storageIds = setOf(0x20000)), fresh.file))
        assertEquals(
            "expected-storage-count=2",
            previewPhotoDeleteIdentityIssue(direct.copy(storageIds = setOf(0x10000, 0x20000)), fresh.file),
        )
    }

    @Test
    fun cameraOwnsProtectionDecisionAndProtectedPhotoRejectedIsReported() {
        val protectedPhoto = original.copy(isProtected = true)
        val info = NikonCamera.ObjectInfoResult(protectedPhoto, true, PtpConstants.RESPONSE_OK)
        val requests = mutableListOf<Int>()
        val outcome = verifyAndDeleteSinglePreviewObject(
            original, { true }, { info }, { requests += it; 0x200D }, trace = {},
        )
        assertEquals(listOf(original.handle), requests)
        assertEquals(PreviewPhotoDeleteResult.Rejected, outcome)
        assertTrue(matchesPublishedPreviewPhotoDeleteTarget(original, protectedPhoto))
        assertFalse(matchesPublishedPreviewPhotoDeleteTarget(original, protectedPhoto.copy(fileName = "B.JPG")))
    }

    @Test
    fun staDirectPreflightVerifiesLiveContentWithoutWeakeningStandardPath() {
        val stamp = checkNotNull(original.photoObjectStamp)
        val expectedSta = original.copy(
            storageIds = setOf(0x10000),
            photoObjectStamp = stamp.copy(storageId = null, parentHandle = null, format = null),
        )
        val freshSta = expectedSta.copy(
            photoObjectStamp = NikonCamera.PhotoObjectStamp(
                session = stamp.session,
                epoch = stamp.epoch,
                storageId = 0x10000,
                parentHandle = null,
                format = staDirectDeleteFormatCode(".jpg"),
                directContentVerified = true,
            ),
        )
        assertNull(previewPhotoDeleteIdentityIssue(expectedSta, freshSta))
        assertEquals("size-mismatch", previewPhotoDeleteIdentityIssue(expectedSta, freshSta.copy(size = original.size + 1)))
        assertEquals(
            "capture-date-mismatch",
            previewPhotoDeleteIdentityIssue(expectedSta, freshSta.copy(captureDate = "20261129T152036")),
        )
        assertEquals(
            "fresh-format-extension-mismatch",
            previewPhotoDeleteIdentityIssue(
                expectedSta,
                freshSta.copy(photoObjectStamp = freshSta.photoObjectStamp?.copy(format = staDirectDeleteFormatCode(".nef"))),
            ),
        )
        // Standard AP/USB targets still require complete ObjectInfo stamps including parentHandle.
        assertEquals(
            "incomplete-fresh-stamp",
            previewPhotoDeleteIdentityIssue(
                original,
                original.copy(
                    photoObjectStamp = stamp.copy(parentHandle = null, directContentVerified = true),
                ),
            ),
        )

        val samplePrefix = ByteArray(512) { (it * 7).toByte() }
        assertTrue(staDirectPrefixMatches(samplePrefix, samplePrefix.copyOf()))
        assertFalse(staDirectPrefixMatches(samplePrefix, samplePrefix.copyOf().also { it[300] = (it[300] + 1).toByte() }))
        assertFalse(staDirectPrefixMatches(ByteArray(100), ByteArray(100)))

        assertTrue(staDirectCaptureDateMatches("20261118T131026", "20261118T131024", fromMetadataIndex = true))
        assertTrue(staDirectCaptureDateMatches("20261119T000001", "20261118T235959", fromMetadataIndex = true))
        assertFalse(staDirectCaptureDateMatches("20261118T131040", "20261118T131024", fromMetadataIndex = true))
        assertFalse(staDirectCaptureDateMatches("20261118T131026", "20261118T131024", fromMetadataIndex = false))
    }

    @Test
    fun queueBlocksAnActiveTransferAndAllUnfinishedTasksForThisPhoto() {
        val unrelated = TransferTask(original.copy(handle = 16))
        assertTrue(blocksPreviewCameraDelete(original, true, listOf(unrelated)))
        assertFalse(blocksPreviewCameraDelete(original, false, listOf(unrelated)))
        for (status in listOf(TransferStatus.WAITING, TransferStatus.TRANSFERING, TransferStatus.FAILED, TransferStatus.CANCELLED)) {
            assertTrue(blocksPreviewCameraDelete(original, false, listOf(TransferTask(original, status = status))))
        }
        val completed = TransferTask(original, status = TransferStatus.COMPLETED)
        assertFalse(blocksPreviewCameraDelete(original, false, listOf(completed)))
        val generating = completed.copy(isGeneratingFrame = true)
        assertTrue(blocksPreviewCameraDelete(original, false, listOf(generating)))
        assertFalse(blocksPreviewCameraDelete(original, false, listOf(generating.copy(sourceMetadataPrepared = true))))
    }

    @Test(timeout = 5_000)
    fun deleteAdmissionNeverQueuesAndRejectsAnActiveDownloadBetweenSlices() = runBlocking {
        val gate = CameraIoGate()
        val releaseRead = CompletableDeferred<Unit>()
        val read = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withInteractive { releaseRead.await() }
        }
        assertNull(gate.tryIdleCameraTransaction<Unit>("delete") { error("Must not queue or run") })
        assertEquals(0, gate.snapshot().queued)
        releaseRead.complete(Unit)
        read.join()

        gate.withDownloadActivity {
            assertNull(gate.tryIdleCameraTransaction<Unit>("delete") { error("A download is still active") })
        }
        assertEquals("delete", gate.tryIdleCameraTransaction("delete") { gate.currentOwner() })
        assertEquals("none", gate.currentOwner())
    }

    @Test(timeout = 5_000)
    fun priorityDeleteWaitsForTheActiveReadThenRunsAheadOfQueuedPreviews() = runBlocking {
        val gate = CameraIoGate()
        val releaseRead = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val read = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withPreviewTransaction("fhd") { releaseRead.await(); order += "fhd" }
        }
        val queuedPreview = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withPreviewTransaction("exif") { order += "exif" }
        }
        val delete = async(start = CoroutineStart.UNDISPATCHED) {
            gate.tryPriorityCameraTransaction("delete", 2_000) { order += "delete"; true }
        }
        releaseRead.complete(Unit)
        assertEquals(true, delete.await())
        read.join()
        queuedPreview.join()
        assertEquals(listOf("fhd", "delete", "exif"), order)
    }

    @Test(timeout = 5_000)
    fun priorityDeleteGivesUpWithoutLeavingATicketOnTimeoutOrDownload() = runBlocking {
        val gate = CameraIoGate()
        val releaseRead = CompletableDeferred<Unit>()
        val read = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withInteractive { releaseRead.await() }
        }
        assertNull(gate.tryPriorityCameraTransaction<Unit>("delete", 50) { error("Must not run after timeout") })
        assertEquals(0, gate.snapshot().queued)
        releaseRead.complete(Unit)
        read.join()

        gate.withDownloadActivity {
            assertNull(gate.tryPriorityCameraTransaction<Unit>("delete", 1_000) { error("A download is still active") })
        }
        assertEquals("delete", gate.tryPriorityCameraTransaction("delete", 1_000) { gate.currentOwner() })
        assertEquals("none", gate.currentOwner())
    }

    @Test
    fun dualCardBackupDatesAllowSmallFat32ClockSkewButRejectDistantShots() {
        assertTrue(dualCardBackupDatesMatch("20261130T193000", "20261130T193000"))
        assertTrue(dualCardBackupDatesMatch("20261130T193000", "20261130T193002"))
        assertTrue(dualCardBackupDatesMatch("20261130T193058", "20261130T193102"))
        assertFalse(dualCardBackupDatesMatch("20261130T193000", "20261130T193005"))
        assertFalse(dualCardBackupDatesMatch("20261130T193000", "20261201T193000"))
        assertFalse(dualCardBackupDatesMatch("20261130T193000", null))
    }

    @Test
    fun nikonUndefinedFormatIsAcceptedOnlyForNefTargets() {
        val stamp = checkNotNull(original.photoObjectStamp)
        val nef = original.copy(fileName = "A.NEF", photoObjectStamp = stamp.copy(format = 0x3000))
        assertNull(previewPhotoDeleteTargetIssue(nef))
        assertNull(previewPhotoDeleteTargetIssue(nef.copy(photoObjectStamp = stamp.copy(format = 0xB101))))
        assertEquals("format-extension-mismatch",
            previewPhotoDeleteTargetIssue(original.copy(photoObjectStamp = stamp.copy(format = 0x3000))))
        assertEquals("format-extension-mismatch",
            previewPhotoDeleteTargetIssue(nef.copy(photoObjectStamp = stamp.copy(format = 0x3801))))

        val hif = original.copy(fileName = "A.HIF", photoObjectStamp = stamp.copy(format = 0x3000))
        assertNull(previewPhotoDeleteTargetIssue(hif))
        assertNull(previewPhotoDeleteTargetIssue(hif.copy(photoObjectStamp = stamp.copy(format = 0x3808))))
        assertEquals("format-extension-mismatch",
            previewPhotoDeleteTargetIssue(hif.copy(photoObjectStamp = stamp.copy(format = 0x3801))))
    }

    @Test
    fun usbUndefinedImageFormatAcceptsNefOnlyAfterLiveIdentityMatches() {
        val stamp = checkNotNull(original.photoObjectStamp).copy(format = 0x3800)
        val nef = original.copy(fileName = "A.NEF", photoObjectStamp = stamp)
        assertNull(previewPhotoDeleteTargetIssue(nef))
        assertEquals("format-extension-mismatch", previewPhotoDeleteTargetIssue(original.copy(photoObjectStamp = stamp)))

        val result = verifyAndDeleteSinglePreviewObject(
            nef, stillCurrent = { true },
            readObject = { handle ->
                assertEquals(nef.handle, handle)
                NikonCamera.ObjectInfoResult(nef.copy(), true)
            },
            deleteObject = { handle ->
                assertEquals(nef.handle, handle)
                PtpConstants.RESPONSE_OK
            },
        )
        assertEquals(PreviewPhotoDeleteResult.Deleted, result)
        val changed = verifyAndDeleteSinglePreviewObject(
            nef, stillCurrent = { true },
            readObject = { NikonCamera.ObjectInfoResult(nef.copy(fileName = "OTHER.NEF"), true) },
            deleteObject = { error("Must not delete a different file with the same handle and format") },
        )
        assertEquals(PreviewPhotoDeleteResult.Changed, changed)
    }

    @Test
    fun batchBoundaryKeepsBackupCopyWithItsPublishedTwin() {
        val second = secondCardCopy().copy(captureDate = "20261129T152037")
        val other = original.copy(handle = 40, fileName = "B.JPG")
        val output = mutableListOf(second)
        val heads = mutableListOf<NikonCamera.FileInfo?>(original, null)
        assertEquals(1, takeBackupCopyHeads(output, heads))
        assertEquals(listOf(second, original), output)
        assertEquals(listOf<NikonCamera.FileInfo?>(null, null), heads)

        val unrelated = mutableListOf<NikonCamera.FileInfo?>(other, null)
        assertEquals(0, takeBackupCopyHeads(mutableListOf(second), unrelated))
        assertEquals(other, unrelated[0])
    }
}
