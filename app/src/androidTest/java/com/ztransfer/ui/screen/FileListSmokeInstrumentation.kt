package com.ztransfer.ui.screen

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.LruCache
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.ztransfer.MainActivity
import com.ztransfer.R
import com.ztransfer.protocol.CameraEndpointOverride
import com.ztransfer.protocol.NikonCamera
import com.ztransfer.ui.theme.ThemeMode
import com.ztransfer.ui.theme.ZTransferTheme
import com.ztransfer.viewmodel.CameraState
import com.ztransfer.viewmodel.CameraViewModel
import com.ztransfer.viewmodel.TransferState
import com.ztransfer.viewmodel.TransferTask
import com.ztransfer.viewmodel.TransferViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File

/** Actual album screen on an emulator, using isolated preferences/cache and synthetic photos. */
class FileListSmokeInstrumentation : Instrumentation() {
    private var checkPreviewDelete = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        checkPreviewDelete = arguments?.getString("previewDelete") == "true"
        start()
    }

    override fun onStart() {
        val report = Bundle()
        val store = ViewModelStore()
        var activity: MainActivity? = null
        var outcome = Activity.RESULT_CANCELED
        try {
            check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk", ignoreCase = true)) {
                "This smoke test is emulator-only"
            }
            check((targetContext.getSystemService(Context.USB_SERVICE) as UsbManager).deviceList.isEmpty()) {
                "Disconnect USB devices before running the synthetic catalog test"
            }
            val monitor = addMonitor(MainActivity::class.java.name, null, false)
            targetContext.startActivity(Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            activity = checkNotNull(waitForMonitorWithTimeout(monitor, 10_000)) as MainActivity
            removeMonitor(monitor)
            val host = checkNotNull(activity)
            val isolated = SmokeApplication(host.application)
            if (checkPreviewDelete) {
                check(CameraEndpointOverride.enableSimulator(isolated)) { "Debug simulator unavailable" }
                val provider = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(isolated))
                lateinit var camera: CameraViewModel
                lateinit var transfer: TransferViewModel
                runOnMainSync {
                    camera = provider[CameraViewModel::class.java]
                    transfer = provider[TransferViewModel::class.java]
                    camera.connectDebugSimulator()
                }
                await("Simulator camera catalog did not finish", timeoutMs = 20_000) {
                    camera.state.value.hasCompletedFileScan && camera.getCamera()?.isPreviewDeleteTestSimulator() == true
                }
                runOnMainSync {
                    host.setContent {
                        ZTransferTheme(themeMode = ThemeMode.LIGHT) {
                            FileListScreen(
                                camera, transfer, queueTargetBounds = null,
                                onQueueFlightStarted = {}, onQueueFlightFinished = {},
                                onQueueFlightsCancelled = {}, onQueueFlightCaught = {},
                                onPreviewVisibilityChanged = {}, backHandlerEnabled = true,
                                onRequestExitConfirmation = {}, onNavigateToRemote = {},
                            )
                        }
                    }
                }
                verifyPreviewDelete(host, camera, transfer)
                report.putString("result", "PASS: reversible delete pull, transfer veto and next-photo selection")
                outcome = Activity.RESULT_OK
                return
            }
            // This flag only pauses this isolated VM's AP discovery; no GPS service is started.
            isolated.getSharedPreferences("nikon_gps", Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", true).commit()
            isolated.getSharedPreferences("ztransfer", Context.MODE_PRIVATE).edit()
                .putBoolean("remote_entry_intro_v2_used", true).commit()
            lateinit var camera: CameraViewModel
            lateinit var transfer: TransferViewModel
            lateinit var state: MutableStateFlow<CameraState>
            val photos = (1..6).map { index -> NikonCamera.FileInfo(
                handle = 880_000 + index,
                size = 1_024L,
                fileName = "SMOKE_${index.toString().padStart(4, '0')}.JPG",
                captureDate = "20261028T1200${(index * 3).toString().padStart(2, '0')}",
            ) }
            runOnMainSync {
                val provider = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(isolated))
                camera = provider[CameraViewModel::class.java]
                transfer = provider[TransferViewModel::class.java]
                check(camera.getCamera() == null)
                @Suppress("UNCHECKED_CAST")
                val injectedState = CameraViewModel::class.java.getDeclaredField("_state")
                    .apply { isAccessible = true }.get(camera) as MutableStateFlow<CameraState>
                state = injectedState
                @Suppress("UNCHECKED_CAST")
                val cache = CameraViewModel::class.java.getDeclaredField("thumbnailCache")
                    .apply { isAccessible = true }.get(camera) as LruCache<Int, ImageBitmap>
                photos.forEachIndexed { index, file ->
                    cache.put(file.handle, Bitmap.createBitmap(120, 80, Bitmap.Config.RGB_565)
                        .apply { eraseColor(0xff407040.toInt() + index * 0x080808) }.asImageBitmap())
                }
                @Suppress("UNCHECKED_CAST")
                val transferState = TransferViewModel::class.java.getDeclaredField("_state")
                    .apply { isAccessible = true }.get(transfer) as MutableStateFlow<TransferState>
                transferState.value = TransferState(thumbnailColumns = 3, hapticsEnabled = false,
                    collapseBurstPhotos = false, photoEffectsEnabled = false)
                state.value = state.value.copy(files = photos, isConnectedToCamera = true,
                    isLoadingFiles = false, hasCompletedFileScan = true)
                host.setContent {
                    ZTransferTheme(themeMode = ThemeMode.LIGHT) {
                        FileListScreen(camera, transfer,
                            queueTargetBounds = null,
                            onQueueFlightStarted = {}, onQueueFlightFinished = {},
                            onQueueFlightsCancelled = {}, onQueueFlightCaught = {},
                            onPreviewVisibilityChanged = {}, backHandlerEnabled = true,
                            onRequestExitConfirmation = {}, onNavigateToRemote = {})
                    }
                }
            }
            val day = "2026-10-28"
            await("Initial photos missing") { node(photos.first().fileName) != null && node(day) != null }
            screenshot("file-list-initial.png")
            repeat(2) {
                clickLabel(day)
                await("Date did not collapse") { node(day) != null && node(photos.first().fileName) == null }
                SystemClock.sleep(350)
                clickLabel(day)
                await("Date did not expand") { node(photos.first().fileName) != null }
                SystemClock.sleep(350)
            }
            runOnMainSync { state.value = state.value.copy(files = emptyList()) }
            await("Deleted photos/header remained after catalog exit") { node(day) == null && node(photos.first().fileName) == null }
            SystemClock.sleep(400)
            runOnMainSync { state.value = state.value.copy(files = listOf(photos.first())) }
            await("First photo on empty card did not return") { node(day) != null && node(photos.first().fileName) != null }
            SystemClock.sleep(400)
            clickLabel(day)
            await("Catalog animation left date input locked") { node(photos.first().fileName) == null }
            SystemClock.sleep(350)
            clickLabel(day)
            await("Restored date did not expand") { node(photos.first().fileName) != null }

            clickLabel(host.getString(R.string.cd_filter_type))
            await("Filter panel did not open") { node(host.getString(R.string.filter_untransferred)) != null }
            screenshot("file-list-filter.png")
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            await("Filter panel did not close") { node(host.getString(R.string.filter_untransferred)) == null }
            SystemClock.sleep(300)
            // The existing ZMark entry has no label. Resolve the actual top-left clickable node,
            // rather than adding a production test tag or assuming a device-specific coordinate.
            val dateTop = bounds(checkNotNull(node(day))).top
            val settingsEntry = allNodes().filter { it.isVisibleToUser && it.isClickable }
                .filter { bounds(it).bottom <= dateTop && !bounds(it).isEmpty }
                .minByOrNull { bounds(it).left }
            checkNotNull(settingsEntry) { "Missing top-left settings entry" }
                .performAction(AccessibilityNodeInfo.ACTION_CLICK)
            await("Settings panel did not open") { node(host.getString(R.string.settings)) != null }
            screenshot("file-list-settings.png")
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            await("Settings panel did not close") { node(host.getString(R.string.settings)) == null }
            check(transfer.state.value.tasks.isEmpty()) { "Smoke interaction unexpectedly queued a photo" }
            check(camera.getCamera() == null) { "Smoke test connected a real camera" }
            screenshot("file-list-restored.png")
            report.putString("result", "PASS: real album fold/unfold, empty-card recovery, filter and settings")
            outcome = Activity.RESULT_OK
        } catch (error: Throwable) {
            report.putString("error", error.stackTraceToString())
        } finally {
            runOnMainSync { activity?.setContent { }; store.clear(); activity?.finish() }
            finish(outcome, report)
        }
    }

    private fun verifyPreviewDelete(host: MainActivity, camera: CameraViewModel, transfer: TransferViewModel) {
        val session = checkNotNull(camera.getCamera())
        check(session.isPreviewDeleteTestSimulator()) { "Deletion checks require the in-process camera only" }
        // Album browsing is newest first. These two adjacent simulator photos are unprotected.
        val a = camera.state.value.files.single { it.fileName.startsWith("ZSIM_0004.") }
        val b = camera.state.value.files.single { it.fileName.startsWith("ZSIM_0003.") }
        check(session.previewPhotoDeleteIssue(a) == null && session.previewPhotoDeleteIssue(b) == null)
        val delete = host.getString(R.string.preview_delete_camera_photo)
        val confirm = host.getString(R.string.preview_delete_pull)
        val release = host.getString(R.string.preview_delete_release)
        val histogram = host.getString(R.string.cd_preview_histogram)
        @Suppress("UNCHECKED_CAST")
        val queue = TransferViewModel::class.java.getDeclaredField("_state")
            .apply { isAccessible = true }.get(transfer) as MutableStateFlow<TransferState>
        @Suppress("UNCHECKED_CAST")
        val catalog = CameraViewModel::class.java.getDeclaredField("_state")
            .apply { isAccessible = true }.get(camera) as MutableStateFlow<CameraState>
        val savedQueue = queue.value
        val savedCatalog = catalog.value
        fun handles(): Set<Int> = runBlocking {
            withTimeout(5_000) {
                val response = session.getObjectHandlesWithStatus(-1)
                check(response.successful)
                response.handles.toSet()
            }
        }
        fun openPhoto(file: NikonCamera.FileInfo) {
            await("Missing photo ${file.fileName}") { node(file.fileName) != null }
            val box = bounds(checkNotNull(node(file.fileName)))
            tapAt(box, pressMillis = 650)
            await("Photo preview did not open") { node(histogram) != null }
            await("Delete did not become available for ${file.fileName}") {
                node(delete)?.isEnabled == true
            }
        }
        fun enterConfirmation() {
            tapAt(bounds(checkNotNull(node(delete))))
            await("Delete pill did not expand") { node(confirm) != null }
        }
        fun pullDelete(
            vararg stops: Float,
            cancel: Boolean = false,
            box: Rect = bounds(checkNotNull(node(delete))),
            whileHeld: (Float) -> Unit = {},
        ) {
            val x = box.exactCenterX()
            val y = box.exactCenterY()
            val threshold = PREVIEW_DELETE_PULL_THRESHOLD_DP * host.resources.displayMetrics.density
            val downTime = SystemClock.uptimeMillis()
            sendTouch(MotionEvent.ACTION_DOWN, downTime, x, y)
            var offset = 0f
            for (stop in stops) {
                val target = stop * threshold
                for (step in 1..12) {
                    sendTouch(MotionEvent.ACTION_MOVE, downTime, x, y + offset + (target - offset) * step / 12f)
                    SystemClock.sleep(16)
                }
                offset = target
                whileHeld(stop)
            }
            sendTouch(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, downTime, x, y + offset)
        }
        fun awaitReleaseState(reached: Boolean) {
            if (Build.VERSION.SDK_INT >= 30) {
                await("Pull threshold state did not follow the gesture") {
                    (node(delete)?.stateDescription?.toString() == release) == reached
                }
            }
        }
        val before = handles()
        check(a.handle in before && b.handle in before)
        try {
            // Both cards have been discovered, but only the currently published photos are loaded.
            runOnMainSync {
                catalog.value = catalog.value.copy(
                    storageIds = (savedCatalog.storageIds + 0x20001).distinct(),
                    hasCompletedFileScan = false,
                    isLoadingFiles = true,
                )
            }
            openPhoto(a)
            val collapsedBounds = bounds(checkNotNull(node(delete)))
            tapAt(collapsedBounds)
            pullDelete(1.15f, .45f, box = collapsedBounds) { awaitReleaseState(it >= 1f) }
            check(handles() == before) { "Reversing an immediate pull deleted a photo" }
            swipePreview(forward = true)
            await("Delete did not stay expanded when paging to B") {
                node(b.fileName) != null && node(confirm) != null && node(delete)?.isEnabled == true
            }
            check(handles() == before) { "Paging sent a delete command" }
            swipePreview(forward = false)
            await("Could not return to A") { node(a.fileName) != null && node(delete)?.isEnabled == true }
            tapAt(bounds(checkNotNull(node(delete))))
            await("Second tap did not collapse delete") { node(confirm) == null }
            runOnMainSync { queue.value = savedQueue.copy(isTransferring = true) }
            await("Active transfer did not block delete") { node(delete)?.isEnabled == false }
            tapAt(bounds(checkNotNull(node(delete))))
            await("Missing transfer block explanation") {
                node(host.getString(R.string.preview_delete_transfer_active)) != null
            }
            check(handles() == before) { "A delete ran while transfer was active" }
            runOnMainSync { queue.value = savedQueue.copy(tasks = listOf(TransferTask(a))) }
            await("Waiting source was allowed to delete") { node(delete)?.isEnabled == false }
            tapAt(bounds(checkNotNull(node(delete))))
            await("Missing queued photo explanation") {
                node(host.getString(R.string.preview_delete_queued)) != null
            }
            check(handles() == before) { "A waiting photo was deleted" }
            runOnMainSync { queue.value = savedQueue }
            await("Delete did not re-enable after removing the waiting task") { node(delete)?.isEnabled == true }
            enterConfirmation()
            pullDelete(1.15f, cancel = true) {
                awaitReleaseState(true)
            }
            check(handles() == before) { "Cancelling the gesture deleted a photo" }
            pullDelete(1.15f) {
                awaitReleaseState(true)
                check(camera.state.value.files.any { it.handle == a.handle }) { "Delete fired before release" }
            }
            await("Successful deletion did not select the following photo") {
                node(histogram) != null && node(b.fileName) != null && node(delete)?.isEnabled == true &&
                    node(a.fileName) == null && node(confirm) != null
            }
            await("Deleted A still in the catalog") { camera.state.value.files.none { it.handle == a.handle } }
            check(handles() == before - a.handle) { "Unexpected simulator objects changed" }
            check(camera.state.value.files.any { it.handle == b.handle })
        } finally {
            runOnMainSync {
                queue.value = savedQueue
                catalog.value = catalog.value.copy(
                    storageIds = savedCatalog.storageIds,
                    hasCompletedFileScan = savedCatalog.hasCompletedFileScan,
                    isLoadingFiles = savedCatalog.isLoadingFiles,
                )
            }
        }
    }

    private fun tapAt(bounds: Rect, pressMillis: Long = 30) {
        val down = SystemClock.uptimeMillis()
        sendTouch(MotionEvent.ACTION_DOWN, down, bounds.exactCenterX(), bounds.exactCenterY())
        SystemClock.sleep(pressMillis)
        sendTouch(MotionEvent.ACTION_UP, down, bounds.exactCenterX(), bounds.exactCenterY())
    }

    private fun swipePreview(forward: Boolean) {
        val screen = checkNotNull(uiAutomation.takeScreenshot())
        val width = screen.width
        val y = screen.height * .55f
        screen.recycle()
        val down = SystemClock.uptimeMillis()
        for (step in 0..18) {
            val fraction = step / 18f
            val action = when (step) {
                0 -> MotionEvent.ACTION_DOWN
                18 -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val x = width * if (forward) .8f - .6f * fraction else .2f + .6f * fraction
            sendTouch(action, down, x, y)
            SystemClock.sleep(16)
        }
    }

    private fun sendTouch(action: Int, down: Long, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        try { sendPointerSync(event) } finally { event.recycle() }
    }

    private fun allNodes(): List<AccessibilityNodeInfo> {
        if (Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
        val result = ArrayList<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null) return
            result += node
            for (index in 0 until node.childCount) visit(node.getChild(index))
        }
        visit(uiAutomation.rootInActiveWindow)
        return result
    }

    private fun node(label: String): AccessibilityNodeInfo? = allNodes().firstOrNull {
        it.isVisibleToUser && (it.text?.toString()?.lines()?.contains(label) == true ||
            it.contentDescription?.toString() == label)
    }

    private fun clickLabel(label: String) {
        await("Missing action $label") { node(label) != null }
        var action = checkNotNull(node(label))
        while (!action.isClickable) action = checkNotNull(action.parent) { "$label has no clickable ancestor" }
        check(action.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "$label rejected click" }
    }

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

    private fun await(message: String, timeoutMs: Long = 8_000, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            SystemClock.sleep(40)
        }
        check(predicate()) { message }
    }

    private fun screenshot(name: String) {
        val bitmap = checkNotNull(uiAutomation.takeScreenshot())
        File(targetContext.filesDir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private class SmokeApplication(base: Context) : Application() {
        init { attachBaseContext(base) }
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            super.getSharedPreferences("file_list_smoke_$name", mode)
        override fun getCacheDir(): File = File(super.getCacheDir(), "file-list-smoke").apply { mkdirs() }
    }
}
