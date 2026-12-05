package com.ztransfer.viewmodel

import com.ztransfer.protocol.NikonCamera
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RemoteReviewCatalogTest {
    private fun file(handle: Int, name: String, second: String? = "03") = NikonCamera.FileInfo(
        handle, 100, name, second?.let { "20261015T1200$it" },
    )

    @Test fun rawJpegAndBackupAreOnePhotoButBurstMembersRemainSeparate() {
        val raw = file(1, "DSC_0002.NEF").copy(storageIds = setOf(0x00010001))
        val jpeg = file(2, "DSC_0002.JPG").copy(storageIds = setOf(0x00010001))
        val backupJpeg = jpeg.copy(handle = 3, storageIds = setOf(0x00020001))
        val backupRaw = raw.copy(handle = 6, storageIds = setOf(0x00020001))
        val burst = file(4, "DSC_0001.JPG")
        val photos = reviewPhotos(listOf(raw, jpeg, backupJpeg, backupRaw, burst, file(5, "MOV_0001.MOV")))
        assertEquals(listOf(jpeg, burst), photos.map { it.file })
        assertEquals(4, photos.first().files.size)
        assertEquals("JPG+NEF", photos.first().pairedFormatLabel)
        assertEquals(listOf(1, 2), photos.first().backupCardSlots)
        assertEquals(emptyList<Int>(), photos.last().backupCardSlots)
    }

    @Test fun singleFormatBackupUsesUnambiguousCardMembershipWhenMetadataOmitsIt() = runBlocking {
        val first = file(1, "DSC_0002.JPG")
        val second = first.copy(handle = 2)
        val photos = mapOf(1 to first, 2 to second)
        val catalog = RemoteReviewCatalog.fromStorageHandles(
            listOf(0x00010001 to listOf(1), 0x00020001 to listOf(2)),
        ) { photos[it] }
        val backup = catalog.loadNextPage(1).single()
        assertNull(backup.pairedFormatLabel)
        assertEquals(listOf(1, 2), backup.backupCardSlots)

        val ambiguous = RemoteReviewCatalog.fromStorageHandles(
            listOf(0x00010001 to listOf(1), 0x00020001 to listOf(1, 2)),
        ) { photos[it] }
        assertTrue(ambiguous.loadNextPage(1).single().backupCardSlots.isEmpty())
    }

    @Test fun missingDatesStillPairUniqueRawAndJpeg() {
        val raw = file(1, "DSC_0001.NEF", null)
        val jpeg = file(2, "dsc_0001.jpg", null)
        for (files in listOf(listOf(raw, jpeg), listOf(jpeg, raw))) {
            val photo = reviewPhotos(files).single()
            assertEquals(jpeg, photo.file)
            assertEquals(".nef", photo.pairedRawExtension)
            assertEquals("JPG+NEF", photo.pairedFormatLabel)
        }
    }

    @Test fun differentCapturesAndAmbiguousNamesAreNotMerged() {
        assertEquals(2, reviewPhotos(listOf(
            file(1, "DSC_0001.NEF").copy(captureDate = "20261015T120003"),
            file(2, "DSC_0001.JPG").copy(captureDate = "20261015T121003"),
        )).size)
        assertEquals(3, reviewPhotos(listOf(file(1, "DSC_0001.NEF", null),
            file(2, "DSC_0001.NEF", null), file(3, "DSC_0001.JPG", null))).size)
        assertEquals(2, reviewPhotos(listOf(file(1, "DSC_0001.JPG", null),
            file(2, "DSC_0001.JPG", null))).size)
    }

    @Test fun sameCaptureMergesWhenWriteTimeOrDerivedNameDiffers() {
        val raw = file(0x0A8B8AAF, "DSC_2735.NEF").copy(captureDate = "20261015T120008")
        val jpeg = file(0x2A8B8AAF, "_DSC2735.JPG").copy(captureDate = "20261015T120003")
        val photo = reviewPhotos(listOf(raw, jpeg)).single()
        assertEquals(jpeg, photo.file)
        assertEquals("JPG+NEF", photo.pairedFormatLabel)

        val heif = file(2, "DSC_0004.HIF").copy(captureDate = "20261015T120010")
        val heifRaw = file(1, "DSC_0004.NEF").copy(captureDate = "20261015T120003")
        val heifPhoto = reviewPhotos(listOf(heifRaw, heif)).single()
        assertEquals(heif, heifPhoto.file)
        assertEquals("HIF+NEF", heifPhoto.pairedFormatLabel)
    }

    @Test fun skewedPairOnSeparateCardsPublishesAsOnePhoto() = runBlocking {
        val raw = file(0x09195C4D, "DSC_0002.NEF").copy(captureDate = "20261015T120008")
        val jpeg = file(0x29195C4D, "DSC_0002.JPG").copy(captureDate = "20261015T120003")
        val files = listOf(raw, jpeg).associateBy { it.handle }
        val catalog = RemoteReviewCatalog(listOf(listOf(raw.handle), listOf(jpeg.handle))) { files[it] }
        val first = catalog.loadNextPage(1).single()
        assertEquals(jpeg, first.file)
        assertEquals("JPG+NEF", first.pairedFormatLabel)
        assertEquals(listOf(raw, jpeg).map { it.handle }.toSet(), first.files.map { it.handle }.toSet())
        assertFalse(catalog.hasMore)
    }

    @Test fun loneFormatsHaveNoPairLabel() {
        val raw = file(1, "DSC_0002.NEF")
        val jpeg = file(2, "DSC_0001.JPG")
        val photos = reviewPhotos(listOf(raw, jpeg))
        assertEquals(listOf(raw, jpeg), photos.map { it.file })
        assertTrue(photos.all { it.pairedFormatLabel == null })
        assertEquals(listOf(raw, jpeg), photos.map { it.displayFile(openingHandle = null) })
    }

    @Test fun timestampPrecisionDoesNotSplitTheSameCapture() {
        val raw = file(1, "DSC_0001.NEF").copy(captureDate = "20261015T120003.120")
        val jpeg = file(2, "DSC_0001.JPG")
        val photo = reviewPhotos(listOf(raw, jpeg)).single()
        assertEquals(jpeg, photo.file)
        assertEquals(".nef", photo.pairedRawExtension)
    }

    @Test fun dateOnlyRawUsesTheMorePreciseJpegDateAndStillMergesItsBackup() {
        val raw = file(1, "DSC_0001.NEF").copy(captureDate = "20261015")
        val jpeg = file(2, "DSC_0001.JPG")
        val photos = reviewPhotos(listOf(raw, jpeg, jpeg.copy(handle = 3),
            file(4, "DSC_0001.NEF").copy(captureDate = "20261015T121003")))
        assertEquals(2, photos.size)
        assertEquals(jpeg, photos.first().file)
        assertEquals(jpeg.captureDate, photos.first().captureDate)
        assertEquals(".nef", photos.first().pairedRawExtension)
    }

    @Test fun dualCardPairIsCompleteBeforeFirstPageIsPublished() = runBlocking {
        val files = listOf(file(1, "DSC_0002.NEF"), file(2, "DSC_0001.NEF", "02"),
            file(3, "DSC_0002.JPG"), file(4, "DSC_0001.JPG", "02")).map {
            it.copy(storageIds = setOf(if (it.handle <= 2) 0x00010001 else 0x00020001))
        }.associateBy { it.handle }
        val catalog = RemoteReviewCatalog(listOf(listOf(1, 2), listOf(3, 4))) { files[it] }
        val first = catalog.loadNextPage(1).single()
        assertEquals(3, first.file.handle)
        assertEquals("JPG+NEF", first.pairedFormatLabel)
        assertTrue(first.backupCardSlots.isEmpty())
        assertTrue(catalog.hasMore)
        assertEquals(listOf(3, 4), catalog.loadNextPage(1).map { it.file.handle })
        assertFalse(catalog.hasMore)
    }

    @Test fun firstPageIncludesNewestPhotoEvenWhenTheCameraListsItsDirectoryFirst() = runBlocking {
        val newest = file(0x2A8B8AB1, "DSC_1001.JPG", "59")
        val history = (0 until 20).map { index ->
            file(0x2AA705AC + index, "DSC_$index.JPG", "%02d".format(index))
        }
        val files = (listOf(newest) + history).associateBy { it.handle }
        val reads = mutableListOf<Int>()
        val catalog = RemoteReviewCatalog.fromStorageHandles(listOf(0x00020001 to files.keys.toList())) {
            reads += it
            files[it]
        }

        val firstPage = catalog.loadNextPage().map { it.file }
        assertEquals(listOf(newest) + history.takeLast(11).asReversed(), firstPage)
        assertTrue(catalog.hasMore)
        assertTrue(reads.size < files.size)
        assertEquals(listOf(newest) + history.asReversed(), catalog.loadNextPage().map { it.file })
    }

    @Test fun openingWaitsForTheCaptureInFreshCatalogWithoutLoadingHistory() = runBlocking {
        val history = file(1, "DSC_0001.JPG")
        val capture = file(2, "DSC_0002.JPG", "04")
        var catalogReads = 0
        val metadataReads = mutableListOf<Int>()
        val catalog = awaitRemoteReviewCatalog(capture.handle, retryDelayMs = 0) {
            catalogReads++
            val handles = if (catalogReads == 1) listOf(history.handle) else listOf(history.handle, capture.handle)
            RemoteReviewCatalog.fromStorageHandles(listOf(1 to handles), capture.handle) { handle ->
                metadataReads += handle
                if (handle == capture.handle) capture else history
            }
        }

        assertEquals(2, catalogReads)
        assertTrue(metadataReads.isEmpty())
        assertEquals(capture, checkNotNull(catalog).loadNextPage().first().file)
    }

    @Test fun missingConfirmedCaptureDoesNotFallBackToHistory() = runBlocking {
        var catalogReads = 0
        val opening = awaitRemoteReviewCatalog(2, retryDelayMs = 0) {
            catalogReads++
            RemoteReviewCatalog(listOf(listOf(1))) { error("Historical metadata should not be requested") }
        }
        assertNull(opening)
        assertTrue(catalogReads > 1)
    }

    @Test fun catalogWithoutRecentCaptureUsesFirstFreshSnapshot() = runBlocking {
        var reads = 0
        val snapshot = RemoteReviewCatalog(listOf(listOf(1))) { file(it, "DSC_0001.JPG") }
        assertSame(snapshot, awaitRemoteReviewCatalog(null, retryDelayMs = 0) { reads++; snapshot })
        assertEquals(1, reads)
    }

    @Test fun aConfirmedCaptureWinsATimestampTieAcrossCards() = runBlocking {
        val history = file(1, "DSC_0001.JPG")
        val capture = file(2, "DSC_0002.JPG")
        val later = file(3, "DSC_0003.JPG", "04")
        val files = listOf(history, capture, later).associateBy { it.handle }
        val catalog = RemoteReviewCatalog.fromStorageHandles(listOf(1 to listOf(1), 2 to listOf(2, 3)), 2) { files[it] }
        assertEquals(listOf(later.handle, capture.handle, history.handle), catalog.loadNextPage().map { it.file.handle })
    }

    @Test fun aReadableCaptureOpensWithoutEnumeratingStorage() = runBlocking {
        val capture = file(2, "DSC_0002.JPG")
        val opening = loadRemoteReviewOpening(capture.handle,
            readCapture = { assertEquals(capture.handle, it); capture },
            readCatalog = { error("A direct capture should open before fetching the catalog") })

        assertNull(checkNotNull(opening).catalog)
        assertEquals(capture, opening.photos.single().file)
    }

    @Test fun fallbackReadsOnlyTheNewestGroupBeforeShowingIt() = runBlocking {
        val files = (1..15).map { file(it, "DSC_$it.JPG", "%02d".format(it)) }.associateBy { it.handle }
        val reads = mutableListOf<Int>()
        val opening = checkNotNull(loadRemoteReviewOpening(15,
            readCapture = { null },
            readCatalog = {
                RemoteReviewCatalog.fromStorageHandles(listOf(1 to files.keys.toList()), 15) {
                    reads += it
                    files[it]
                }
            }))

        assertEquals(listOf(15), opening.photos.map { it.file.handle })
        assertEquals(listOf(15, 14), reads)
        assertTrue(checkNotNull(opening.catalog).hasMore)
    }

    @Test fun pagingDoesNotScanTheEntireCardAndKeepsItsPublishedPrefix() = runBlocking {
        val files = (1..30).map { file(it, "DSC_$it.JPG", "%02d".format(31-it)) }.associateBy { it.handle }
        val reads = mutableListOf<Int>()
        val catalog = RemoteReviewCatalog(listOf((1..30).toList())) { reads += it; files[it] }
        val first = catalog.loadNextPage(3)
        assertEquals(listOf(1, 2, 3), first.map { it.file.handle })
        assertEquals(4, reads.size) // One lookahead establishes the capture group boundary.
        val next = catalog.loadNextPage(3)
        assertEquals(first, next.take(first.size))
        assertEquals(reads.distinct(), reads)
    }

    @Test fun failedMetadataReadCanBeRetriedWithoutLosingAPhoto() = runBlocking {
        var fail = true
        val catalog = RemoteReviewCatalog(listOf(listOf(1, 2))) {
            if (it == 2 && fail) { fail = false; throw IOException("busy") }
            file(it, "DSC_$it.JPG", if (it == 1) "03" else "02")
        }
        try { catalog.loadNextPage(); fail("expected failure") } catch (_: IOException) { }
        assertEquals(listOf(1, 2), catalog.loadNextPage().map { it.file.handle })
    }

    @Test fun skipsFoldersAndVideosIncludingAVideoOnlyCard() = runBlocking {
        val catalog = RemoteReviewCatalog(listOf(listOf(1, 2, 3))) { handle ->
            if (handle == 1) null else file(handle, "MOV_$handle.MP4")
        }
        assertTrue(catalog.loadNextPage().isEmpty())
        assertFalse(catalog.hasMore)
    }

    @Test fun newFilesCannotAlterTheOpenedHandleSnapshot() = runBlocking {
        val handles = listOf(1, 2)
        val files = mutableMapOf(1 to file(1, "DSC_0002.JPG"), 2 to file(2, "DSC_0001.JPG", "02"))
        val catalog = RemoteReviewCatalog(listOf(handles)) { files[it] }
        val first = catalog.loadNextPage(1)
        files[3] = file(3, "DSC_0003.JPG", "04")
        assertEquals(first, catalog.loadNextPage(1).take(1))
        assertEquals(listOf(1, 2), catalog.loadNextPage().map { it.file.handle })
    }

    @Test fun dualCardPairWithMissingDatesIsCompleteBeforePublishing() = runBlocking {
        for (jpegDate in listOf(null, "03")) {
            val files = listOf(file(1, "DSC_0002.NEF", null), file(2, "DSC_0001.NEF", null),
                file(3, "DSC_0002.JPG", jpegDate), file(4, "DSC_0001.JPG", null)).associateBy { it.handle }
            val catalog = RemoteReviewCatalog(listOf(listOf(1, 2), listOf(3, 4))) { files[it] }
            val first = catalog.loadNextPage(1).single()
            assertEquals(3, first.file.handle)
            assertEquals(".nef", first.pairedRawExtension)
            val all = catalog.loadNextPage(1)
            assertEquals(listOf(3, 4), all.map { it.file.handle })
            assertTrue(all.all { it.pairedRawExtension == ".nef" })
        }
    }

    @Test fun lateCompanionUpdatesThePageWithoutChangingItsPositionOrKey() = runBlocking {
        val raw = file(1, "DSC_0002.NEF", null)
        val other = file(2, "DSC_0001.JPG", null)
        val jpeg = file(3, "DSC_0002.JPG", null)
        val files = listOf(raw, other, jpeg).associateBy { it.handle }
        val catalog = RemoteReviewCatalog(listOf(listOf(1, 2, 3))) { files[it] }
        val first = catalog.loadNextPage(1).single()
        assertEquals(raw, first.file)
        assertNull(first.pairedFormatLabel)
        val all = catalog.loadNextPage(3)
        assertEquals(listOf(jpeg, other), all.map { it.file })
        assertEquals(first.key, all.first().key)
        assertEquals("JPG+NEF", all.first().pairedFormatLabel)
        assertEquals(raw, all.first().displayFile(openingHandle = raw.handle))
        assertEquals(jpeg, all.first().displayFile(openingHandle = null))
        assertFalse(catalog.hasMore)
    }

}
