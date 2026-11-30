package com.ztransfer.ui.screen

import com.ztransfer.R
import com.ztransfer.protocol.NikonCamera
import com.ztransfer.protocol.PreviewDeleteTarget
import com.ztransfer.protocol.PreviewPhotoDeleteResult
import com.ztransfer.protocol.PtpConstants
import com.ztransfer.viewmodel.TransferStatus
import com.ztransfer.viewmodel.TransferTask
import com.ztransfer.viewmodel.mergeStorageMembership
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoPreviewItemsTest {
    private fun file(number: Int) = NikonCamera.FileInfo(
        handle = number,
        size = 1_000L,
        fileName = "DSC_${number.toString().padStart(4, '0')}.JPG",
        captureDate = "20260724T1200${number.toString().takeLast(2)}"
    )

    @Test
    fun confirmedRemovalSelectsTheRightHandPageThenFallsBackToTheLeft() {
        val first = PhotoPreviewItem.Photo(file(1))
        val deleted = PhotoPreviewItem.Photo(file(2))
        val next = PhotoPreviewItem.Photo(file(3))
        val items = listOf(first, deleted, next)

        assertEquals(PreviewPhotoRemoval(listOf(first, next), 2), removePreviewPhoto(items, 1))
        assertEquals(PreviewPhotoRemoval(listOf(first, deleted), 1), removePreviewPhoto(items, 2))
        assertEquals(PreviewPhotoRemoval(emptyList(), null), removePreviewPhoto(listOf(first), 0))
    }

    @Test
    fun confirmedRemovalDropsTheMemberFromItsBurstCover() {
        val deleted = file(1)
        val other = file(2)
        val last = file(3)
        val collection = PhotoPreviewItem.BurstCollection("burst-a", listOf(deleted, other, last))
        val member = PhotoPreviewItem.Photo(deleted, burstId = collection.id)
        val next = PhotoPreviewItem.Photo(other, burstId = collection.id)
        val lastMember = PhotoPreviewItem.Photo(last, burstId = collection.id)

        assertEquals(
            PreviewPhotoRemoval(listOf(collection.copy(files = listOf(other, last)), next, lastMember), 2),
            removePreviewPhoto(listOf(collection, member, next, lastMember), 1),
        )
        assertEquals(
            PreviewPhotoRemoval(listOf(next), 2),
            removePreviewPhoto(listOf(collection.copy(files = listOf(deleted, other)), member, next), 1),
        )
        val following = PhotoPreviewItem.Photo(file(4))
        assertEquals(
            PreviewPhotoRemoval(listOf(following), 2),
            removePreviewPhoto(listOf(collection.copy(files = listOf(deleted)), member, following), 1),
        )
        assertEquals(
            PreviewPhotoRemoval(emptyList(), null),
            removePreviewPhoto(listOf(collection.copy(files = listOf(deleted)), member), 1),
        )
    }

    @Test
    fun expansionInsertsMembersImmediatelyAfterPersistentCollectionPage() {
        val collection = PhotoPreviewItem.BurstCollection(
            id = "burst-a",
            files = listOf(file(2), file(3), file(4))
        )
        val initial = listOf(
            PhotoPreviewItem.Photo(file(1)),
            collection,
            PhotoPreviewItem.Photo(file(5))
        )

        val expanded = expandPreviewBurst(initial, 1, collection)

        assertEquals(6, expanded.size)
        assertSame(collection, expanded[1])
        assertEquals(listOf(2, 3, 4), expanded.subList(2, 5).map {
            (it as PhotoPreviewItem.Photo).file.handle
        })
        assertTrue(isPreviewBurstExpanded(expanded, 1, collection.id))
    }

    @Test
    fun expansionIsIdempotentAndCollapseOnlyRemovesTargetMembers() {
        val first = PhotoPreviewItem.BurstCollection("burst-a", listOf(file(2), file(3), file(4)))
        val second = PhotoPreviewItem.BurstCollection("burst-b", listOf(file(7), file(8), file(9)))
        val base = listOf(
            PhotoPreviewItem.Photo(file(1)),
            first,
            second,
            PhotoPreviewItem.Photo(file(10))
        )
        val firstExpanded = expandPreviewBurst(base, 1, first)
        val secondPage = firstExpanded.indexOf(second)
        val bothExpanded = expandPreviewBurst(firstExpanded, secondPage, second)

        assertSame(firstExpanded, expandPreviewBurst(firstExpanded, 1, first))

        val collapsed = collapsePreviewBurst(bothExpanded, first.id)
        assertTrue(collapsed.none {
            it is PhotoPreviewItem.Photo && it.burstId == first.id
        })
        assertEquals(3, collapsed.count {
            it is PhotoPreviewItem.Photo && it.burstId == second.id
        })
    }

    @Test
    fun everyMemberInSmallAndLargeBurstsReturnsToTheSameCollectionPage() {
        listOf(3, 100).forEach { memberCount ->
            val collection = PhotoPreviewItem.BurstCollection(
                id = "burst-$memberCount",
                files = (1..memberCount).map(::file),
            )
            val collectionPage = 1
            val expanded = expandPreviewBurst(
                items = listOf(PhotoPreviewItem.Photo(file(500)), collection),
                collectionPage = collectionPage,
                collection = collection,
            )
            val memberPages = listOf(
                collectionPage + 1,
                collectionPage + 1 + memberCount / 2,
                collectionPage + memberCount,
            )

            memberPages.forEach { memberPage ->
                assertEquals(
                    collectionPage,
                    previewBurstCollectionPage(expanded, memberPage),
                )
            }
            assertEquals(null, previewBurstCollectionPage(expanded, collectionPage))

            val collapsed = collapsePreviewBurst(expanded, collection.id)
            assertEquals(2, collapsed.size)
            assertSame(collection, collapsed[collectionPage])
        }
    }

    @Test
    fun videoMetadataUsesObjectInfoSizeAndCaptureTime() {
        assertEquals(
            "1.5 MB  ·  2026-07-24 12:34:56",
            videoPreviewMetadata(
                fileSize = 1572864L,
                captureDate = "20260724T123456",
                overFourGbLabel = "Over 4 GB",
            ),
        )
    }

    @Test
    fun unknownObjectInfoSizeIsShownAsOverFourGbWithoutAnotherQuery() {
        assertEquals(
            "Over 4 GB  ·  2026-07-24",
            videoPreviewMetadata(
                fileSize = PtpConstants.SIZE_UNKNOWN,
                captureDate = "20260724",
                overFourGbLabel = "Over 4 GB",
            ),
        )
        assertEquals(
            "Over 4 GB",
            videoPreviewMetadata(
                fileSize = 5L * 1024L * 1024L * 1024L,
                captureDate = null,
                overFourGbLabel = "Over 4 GB",
            ),
        )
    }

    @Test
    fun malformedCaptureTimeFallsBackToTheValidDate() {
        assertEquals("2026-07-24", formatPreviewCaptureDate("20260724T996099"))
        assertEquals(null, formatPreviewCaptureDate("20261340T120000"))
    }

    @Test
    fun previewNameKeepsOnlyTheFileNumberAndExtension() {
        assertEquals("1234.JPG", previewDisplayFileName("DSC_1234.JPG"))
        assertEquals("0042.NEF", previewDisplayFileName("_DSC0042.NEF"))
        assertEquals("0007.MOV", previewDisplayFileName("ZZZ_0007.MOV"))
        assertEquals("1234", previewDisplayFileName("DSC_1234"))
        assertEquals("NOTE.TXT", previewDisplayFileName("NOTE.TXT"))
    }

    @Test
    fun dualCardDeleteOutcomesHandleBusyTransportLossAndSurvivingCopy() {
        val copy1 = file(15).copy(storageIds = setOf(0x10001))
        val copy2 = copy1.copy(handle = 27, storageIds = setOf(0x20001))
        val targets = listOf(PreviewDeleteTarget(copy1, 1), PreviewDeleteTarget(copy2, 2))

        assertEquals(
            PreviewDeleteOutcome.AllDeleted,
            resolvePreviewDeleteOutcome(copy1, targets, listOf(PreviewPhotoDeleteResult.Deleted, PreviewPhotoDeleteResult.Deleted)),
        )
        assertEquals(
            PreviewDeleteOutcome.KeepOpen(messageRes = R.string.preview_delete_busy),
            resolvePreviewDeleteOutcome(copy1, targets, listOf(PreviewPhotoDeleteResult.Busy, PreviewPhotoDeleteResult.Busy)),
        )
        assertEquals(
            PreviewDeleteOutcome.KeepOpen(messageRes = R.string.preview_delete_failed),
            resolvePreviewDeleteOutcome(copy1, targets, listOf(PreviewPhotoDeleteResult.TransportLost, PreviewPhotoDeleteResult.Changed)),
        )
        assertEquals(
            PreviewDeleteOutcome.DismissWithHint(
                copyStatuses = listOf(1 to R.string.preview_delete_copy_deleted, 2 to R.string.preview_delete_copy_unknown),
            ),
            resolvePreviewDeleteOutcome(
                copy1,
                targets,
                listOf(PreviewPhotoDeleteResult.Deleted, PreviewPhotoDeleteResult.UnconfirmedTransportLost),
            ),
        )
        assertEquals(
            PreviewDeleteOutcome.KeepOpen(
                survivingCopy = copy2,
                copyStatuses = listOf(1 to R.string.preview_delete_copy_deleted, 2 to R.string.preview_delete_copy_failed),
            ),
            resolvePreviewDeleteOutcome(
                copy1,
                targets,
                listOf(PreviewPhotoDeleteResult.Deleted, PreviewPhotoDeleteResult.Rejected),
            ),
        )
        assertEquals(
            PreviewDeleteOutcome.KeepOpen(
                survivingCopy = null,
                copyStatuses = listOf(1 to R.string.preview_delete_copy_failed, 2 to R.string.preview_delete_copy_deleted),
            ),
            resolvePreviewDeleteOutcome(
                copy1,
                targets,
                listOf(PreviewPhotoDeleteResult.Rejected, PreviewPhotoDeleteResult.Deleted),
            ),
        )
    }

    @Test
    fun secondaryBackupCopyResolvesCanonicalRowAndLatestQueueTask() {
        val copy1 = file(15).copy(storageIds = setOf(0x10001))
        val copy2 = copy1.copy(handle = 27, storageIds = setOf(0x20001))
        val merged = mergeStorageMembership(copy1, copy2)
        val solo = file(30).copy(storageIds = setOf(0x10001))

        assertTrue(buildBackupRowByHandle(listOf(solo)).isEmpty())
        val map = buildBackupRowByHandle(listOf(merged, solo))
        assertEquals(merged, map[copy2.handle])
        assertNull(map[copy1.handle])

        val gridTask = TransferTask(merged, status = TransferStatus.WAITING)
        val tasks = listOf(gridTask)
        val taskIndex = buildLatestTaskIndexByHandle(tasks)
        assertEquals(gridTask, latestQueueTaskForPreviewFile(copy2, map, taskIndex, tasks))
        assertEquals(gridTask, latestQueueTaskForPreviewFile(copy1, map, taskIndex, tasks))

        val laterCopyTask = TransferTask(copy2, status = TransferStatus.COMPLETED)
        val twoTasks = listOf(gridTask, laterCopyTask)
        assertEquals(
            laterCopyTask,
            latestQueueTaskForPreviewFile(copy2, map, buildLatestTaskIndexByHandle(twoTasks), twoTasks),
        )
    }
}
