package com.ztransfer.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileScanHandleSnapshotTest {
    @Test
    fun sameSessionReusesOriginalOrderAndSkipsPublishedHandles() {
        val session = Any()
        val snapshot = FileScanHandleSnapshot(
            sessionToken = session,
            storageIds = listOf(0x00010001, 0x00020001),
            handleOrders = listOf(
                StorageHandleOrder(0x00010001, listOf(105, 103, 101)),
                StorageHandleOrder(0x00020001, listOf(104, 102)),
            ),
        )

        assertTrue(snapshot.belongsTo(session))
        assertEquals(
            listOf(
                StorageHandleOrder(0x00010001, listOf(101)),
                StorageHandleOrder(0x00020001, listOf(104, 102)),
            ),
            snapshot.remainingAfter(setOf(105, 103)),
        )
        assertEquals(5, snapshot.totalHandleCount)
    }

    @Test
    fun equalButDifferentSessionCannotReuseHandles() {
        val oldSession = String(charArrayOf('c', 'a', 'm'))
        val newSession = String(charArrayOf('c', 'a', 'm'))
        val snapshot = FileScanHandleSnapshot(
            sessionToken = oldSession,
            storageIds = listOf(0x00010001),
            handleOrders = listOf(StorageHandleOrder(0x00010001, listOf(3, 2, 1))),
        )

        assertEquals(oldSession, newSession)
        assertFalse(snapshot.belongsTo(newSession))
    }

    @Test
    fun cameraOrderIsReversedPerCardWithoutNumericResort() {
        val jpgOld = 0x29195C4B
        val rawOld = 0x09195C4B
        val movie = 0x61195C4C
        val jpgNew = 0x29195C4D
        val rawNew = 0x09195C4D

        assertEquals(
            listOf(
                StorageHandleOrder(
                    storageId = 0x00010001,
                    newestFirstHandles = listOf(rawNew, jpgNew, movie, rawOld, jpgOld),
                )
            ),
            newestFirstHandleOrders(
                listOf(
                    0x00010001 to listOf(jpgOld, rawOld, movie, jpgNew, rawNew)
                )
            ),
        )
    }

    @Test
    fun z5IIDirectoriesBecomeSeparateNewestFirstRuns() {
        // Real Z5 II card 2: directory 558 holds Dec 1 shots, directory 668 holds Nov 9 shots,
        // yet the camera lists 558 before 668.
        val dir558 = listOf(0x0A8B8AAF, 0x2A8B8AAF, 0x0A8B8AB0, 0x2A8B8AB0, 0x0A8B8AB1, 0x2A8B8AB1)
        val dir668 = listOf(0x2AA705AC, 0x2AA705AD, 0x2AA705AE)
        val newestFirst = newestFirstHandleOrders(listOf(0x00020001 to dir558 + dir668))
            .single().newestFirstHandles

        assertEquals(
            listOf(dir668.asReversed(), dir558.asReversed()),
            splitNewestFirstHandleRuns(newestFirst),
        )
    }

    @Test
    fun interleavedFormatsAndMoviesStayInOneRun() {
        val handles = listOf(0x09195C4D, 0x29195C4D, 0x61195C4C, 0x09195C4B, 0x29195C4B)
        assertEquals(listOf(handles), splitNewestFirstHandleRuns(handles))
    }

    @Test
    fun unrecognizedHandleLayoutFallsBackToOneRun() {
        val scattered = List(200) { index -> if (index % 2 == 0) index * 0x10000 else 0x7000000 - index }
        assertEquals(listOf(scattered), splitNewestFirstHandleRuns(scattered))
    }

    @Test
    fun duplicateHandleAcrossCardsIsKeptOnlyInFirstCardOrder() {
        assertEquals(
            listOf(
                StorageHandleOrder(1, listOf(3, 2, 1)),
                StorageHandleOrder(2, listOf(5, 4)),
            ),
            newestFirstHandleOrders(
                listOf(
                    1 to listOf(1, 2, 3),
                    2 to listOf(2, 4, 5),
                )
            ),
        )
    }

    @Test
    fun resumeAlsoSkipsProcessedBackupHandleThatWasMergedOutOfVisibleFiles() {
        val snapshot = FileScanHandleSnapshot(
            sessionToken = Any(),
            storageIds = listOf(1, 2),
            handleOrders = listOf(
                StorageHandleOrder(1, listOf(11, 10)),
                StorageHandleOrder(2, listOf(21, 20)),
            ),
        )
        snapshot.markProcessed(listOf(11, 21))

        assertEquals(
            listOf(
                StorageHandleOrder(1, listOf(10)),
                StorageHandleOrder(2, listOf(20)),
            ),
            snapshot.remainingAfter(existingHandles = setOf(11)),
        )
    }
}
