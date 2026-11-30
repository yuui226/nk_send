package com.ztransfer.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.ztransfer.protocol.NikonCamera
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val CAMERA_CATALOG_REFLOW_DURATION_MS = 280
internal const val CAMERA_CATALOG_ENTER_DURATION_MS = 180
internal const val CAMERA_CATALOG_EXIT_DURATION_MS = 160

@Stable
internal class PhotoCatalogPresentation(initialFiles: List<NikonCamera.FileInfo>) {
    var files by mutableStateOf(initialFiles)
        internal set
    var motionActive by mutableStateOf(false)
        internal set
    var affectedDates by mutableStateOf<Set<String>>(emptySet())
        internal set
}

private data class CatalogInput(
    val files: List<NikonCamera.FileInfo>,
    val connected: Boolean,
    val ready: Boolean,
    val removalRevision: Long,
)

/** A short UI snapshot only: authoritative camera data and transfer bookkeeping never wait. */
@Composable
internal fun rememberPhotoCatalogPresentation(
    files: List<NikonCamera.FileInfo>,
    connected: Boolean,
    catalogReady: Boolean,
    removalRevision: Long,
): PhotoCatalogPresentation {
    val presentation = remember { PhotoCatalogPresentation(files) }
    val latest by rememberUpdatedState(CatalogInput(files, connected, catalogReady, removalRevision))
    LaunchedEffect(presentation) {
        var previousReady = false
        var scanRevision = 0L
        var appliedRemoval = latest.removalRevision
        var removalMotion = false
        var endJob: Job? = null
        fun resetMotion() {
            endJob?.cancel()
            endJob = null
            removalMotion = false
            presentation.motionActive = false
            presentation.affectedDates = emptySet()
        }
        try {
            // Conflate pending snapshots, without canceling an in-flight preparation window.
            // Fast burst publications must not postpone visible updates indefinitely.
            snapshotFlow { latest }.onEach { input ->
                // Preserve a brief scan/disconnect boundary even when pending file snapshots
                // are conflated. A new ready snapshot must establish a fresh baseline.
                if (!input.ready) {
                    previousReady = false
                    scanRevision++
                }
            }.conflate().collect { input ->
                val newest = latest
                // A confirmed removal can arrive as the preview closes and the scan resumes.
                // It belongs to the normal catalog animation even across that scan boundary.
                val confirmedRemoval = newest.connected && newest.removalRevision > appliedRemoval
                val target = if (confirmedRemoval || input.removalRevision < appliedRemoval) newest else input
                appliedRemoval = target.removalRevision
                if (!newest.connected || (!confirmedRemoval && (!target.ready || !newest.ready))) {
                    previousReady = false
                    if (!newest.connected || !removalMotion) resetMotion()
                    presentation.files = newest.files
                    return@collect
                }
                val animateChanges = previousReady || confirmedRemoval
                val inputRevision = scanRevision
                previousReady = target.ready
                val previous = presentation.files
                val changes = if (animateChanges && previous !== target.files) {
                    withContext(Dispatchers.Default) {
                        val delta = publishedCameraChanges(previous, target.files)
                        if (confirmedRemoval && !target.ready) delta.removedDates else delta.affectedDates
                    }
                } else emptySet()
                if (changes.isNotEmpty()) {
                    endJob?.cancel()
                    endJob = null
                    presentation.affectedDates = presentation.affectedDates + changes
                    presentation.motionActive = true
                    // LazyGrid subcomposes during measurement. Let the old stable keys observe
                    // their animation specs for a complete frame before changing the model.
                    withFrameNanos { }
                    withFrameNanos { }
                    if (!latest.connected || (!confirmedRemoval && (!latest.ready || inputRevision != scanRevision))) {
                        previousReady = false
                        resetMotion()
                        presentation.files = latest.files
                        return@collect
                    }
                    presentation.files = target.files
                    removalMotion = removalMotion || confirmedRemoval
                    endJob = launch {
                        delay((CAMERA_CATALOG_REFLOW_DURATION_MS + 48).toLong())
                        presentation.motionActive = false
                        presentation.affectedDates = emptySet()
                        removalMotion = false
                        endJob = null
                    }
                } else {
                    presentation.files = target.files
                    // Keep an existing exit animation alive for metadata-only updates.
                    if (endJob == null) resetMotion()
                }
            }
        } finally {
            endJob?.cancel()
        }
    }
    return presentation
}
