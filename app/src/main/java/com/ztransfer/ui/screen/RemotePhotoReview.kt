package com.ztransfer.ui.screen

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import com.ztransfer.R
import com.ztransfer.protocol.NikonCamera
import com.ztransfer.protocol.labEndLiveView
import com.ztransfer.ui.theme.AppTheme
import com.ztransfer.ui.theme.Motion
import com.ztransfer.ui.theme.LocalButtonTexturePalette
import com.ztransfer.ui.theme.SkinPreset
import com.ztransfer.ui.util.navigationControls
import com.ztransfer.ui.util.navigationControlsPadding
import com.ztransfer.ui.util.portraitSystemBarInsets
import com.ztransfer.ui.util.windowControlDisplayInsets
import com.ztransfer.viewmodel.CameraViewModel
import com.ztransfer.viewmodel.RemoteReviewCatalog
import com.ztransfer.viewmodel.TransferViewModel
import com.ztransfer.viewmodel.awaitRemoteReviewCatalog
import com.ztransfer.viewmodel.loadRemoteReviewOpening
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class PhotoReviewOptions(
    val loadPreview: suspend (NikonCamera.FileInfo, (ByteArray) -> Unit) -> ImageBitmap?,
    val loadMore: () -> Unit = {},
    val loadMoreFailed: Boolean = false,
    val landscape: Boolean = false,
    val horizontalCenterOffset: Dp = 0.dp,
    val followLatest: Boolean = false,
    val followRevision: Int = 0,
    val onFollowLatestChanged: (Boolean) -> Unit = {},
    val followPhotoOrientation: Boolean = false,
    val onFollowPhotoOrientationChanged: (Boolean) -> Unit = {},
)

/** Native review uses the preview's window. Software rotation maps system bars to the new axes. */
@Composable
internal fun RemoteReviewSurface(
    rotation: Int,
    modifier: Modifier = Modifier,
    onTapOutside: () -> Unit = {},
    content: @Composable BoxScope.(Dp) -> Unit,
) {
    val safe = if (rotation != 0) {
        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
            .union(portraitSystemBarInsets(isLandscape = false))
            .union(WindowInsets.navigationControls)
            .union(windowControlDisplayInsets())
    } else null
    val rotatedInsets = if (safe != null) {
        val density = LocalDensity.current
        val left = with(density) { safe.getLeft(this, LayoutDirection.Ltr).toDp() }
        val top = with(density) { safe.getTop(this).toDp() }
        val right = with(density) { safe.getRight(this, LayoutDirection.Ltr).toDp() }
        val bottom = with(density) { safe.getBottom(this).toDp() }
        if (rotation == 1) {
            PaddingValues.Absolute(left = top, top = right, right = bottom, bottom = left)
        } else {
            PaddingValues.Absolute(left = bottom, top = left, right = top, bottom = right)
        }
    } else PaddingValues.Absolute()
    val contentInsets = if (safe != null) Modifier.padding(rotatedInsets).consumeWindowInsets(safe) else Modifier
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val lightStatus = controller?.isAppearanceLightStatusBars
        val lightNavigation = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
        onDispose {
            lightStatus?.let { controller?.isAppearanceLightStatusBars = it }
            lightNavigation?.let { controller?.isAppearanceLightNavigationBars = it }
        }
    }
    Box(modifier.fillMaxSize().background(Color.Black)) {
        // Block monitor controls underneath, including the cutout/navigation margins.
        Box(Modifier.fillMaxSize().clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTapOutside,
        ))
        val windowMetrics = LocalAdaptiveLayoutMetrics.current
        BoxWithConstraints(Modifier.fillMaxSize().then(contentInsets)) {
            val metrics = if (rotation == 0) windowMetrics else {
                AdaptiveLayoutMetrics(width = maxWidth, height = maxHeight, isLandscape = true)
            }
            CompositionLocalProvider(LocalAdaptiveLayoutMetrics provides metrics) {
                content(rotatedInsets.horizontalCenterOffset())
            }
        }
    }
}

/** One captured state object keeps the monitor's already large Compose method small. */
@Stable
internal class RemotePhotoReviewState {
    private data class RecentCapture(val camera: NikonCamera, val handle: Int, val receivedAt: Long)

    val frames = RemoteReviewFrameGate()
    var camera by mutableStateOf<NikonCamera?>(null)
        private set
    val active get() = camera != null
    private val modeChange = Mutex()
    private var restartRequired = false
    var generation = 0L
        private set
    private var recentCapture: RecentCapture? = null
    var openingCaptureHandle: Int? = null
        private set

    fun recordCardCapture(camera: NikonCamera, handle: Int) {
        if (handle == 0 || handle == -1) return
        recentCapture = RecentCapture(camera, handle, SystemClock.elapsedRealtime())
    }

    fun confirmOpeningCapture(camera: NikonCamera, handle: Int) {
        val capture = recentCapture ?: return
        if (capture.camera === camera && capture.handle == handle) recentCapture = null
    }

    fun open(camera: NikonCamera) {
        if (active) return
        frames.pause()
        generation++
        openingCaptureHandle = recentCapture?.takeIf {
            it.camera === camera && SystemClock.elapsedRealtime() - it.receivedAt <= 10_000L
        }?.handle
        this.camera = camera
    }

    suspend fun stopLiveViewForCompatibility(expected: NikonCamera): Boolean = modeChange.withLock {
        if (camera !== expected || restartRequired) return@withLock false
        // Even a failed/ambiguous EndLiveView needs a fresh LV session on close.
        restartRequired = true
        withContext(NonCancellable) { runCatching { expected.labEndLiveView() } }
        true
    }

    suspend fun close(expectedGeneration: Long, resumeLiveView: (NikonCamera) -> Unit) = modeChange.withLock {
        if (generation != expectedGeneration) return@withLock
        val previous = camera
        if (restartRequired && previous != null) resumeLiveView(previous)
        restartRequired = false
        camera = null
        frames.resume()
    }

    fun dispose() { camera = null; frames.resume() }
}

@Composable
internal fun RemoteReviewButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    dimWhenDisabled: Boolean = true,
) {
    val label = stringResource(R.string.remote_review)
    // Camera-control skins keep a black keycap even in light mode.
    val color = if (LocalButtonTexturePalette.current?.skin == SkinPreset.CAMERA_CONTROLS) {
        Color(0xFFD5D8DA)
    } else {
        AppTheme.colors.onBackground.copy(alpha = 0.9f)
    }
    GlassButton(
        onClick = onClick,
        enabled = enabled,
        disabledAlpha = if (dimWhenDisabled) 0.45f else 1f,
        raised = true,
        enforceMinimumTouchTarget = large,
        materialContentColor = color,
        modifier = modifier.size(width = if (large) 48.dp else LandscapeReviewButtonWidth.dp,
            height = if (large) 56.dp else LandscapeReviewButtonHeight.dp)
            .semantics { contentDescription = label },
        shape = RoundedCornerShape(if (large) 14.dp else 12.dp),
        contentPadding = PaddingValues(0.dp),
    ) {
        // One coordinate system keeps the compact and portrait icons proportional.
        val mountain = remember {
            Path().apply {
                moveTo(5.5f, 21f)
                lineTo(10.5f, 15.5f)
                lineTo(18.5f, 21f)
            }
        }
        val stroke = remember { Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round) }
        Canvas(Modifier.size(width = if (large) 24.dp else 21.dp,
            height = if (large) 28.dp else 24.5.dp)) {
            scale(size.width / 24f, size.height / 28f, pivot = Offset.Zero) {
                drawRoundRect(color, Offset(2f, 1f), Size(20f, 26f), CornerRadius(3.5f), style = stroke)
                drawCircle(color, 1.8f, Offset(16f, 8f))
                drawPath(mountain, color, style = stroke)
            }
        }
    }
}

@Composable
internal fun RemotePhotoReview(
    state: RemotePhotoReviewState,
    cameraViewModel: CameraViewModel,
    transferViewModel: TransferViewModel,
    rotation: Int,
    onClose: () -> Unit,
    landscapeLayout: Boolean = rotation != 0,
) {
    val camera = state.camera ?: return
    key(camera) {
        // Pause album prefetch before resolving the newest object, including the loading state.
        DisposableEffect(cameraViewModel) {
            val activity = cameraViewModel.acquirePreviewActivity()
            onDispose { activity.close() }
        }
        val context = androidx.compose.ui.platform.LocalContext.current
        val preferences = remember(context) { context.getSharedPreferences("ztransfer", android.content.Context.MODE_PRIVATE) }
        var followLatest by remember { mutableStateOf(preferences.getBoolean("remote_review_follow_latest", false)) }
        var followPhotoOrientation by remember {
            mutableStateOf(preferences.getBoolean("remote_review_match_orientation", false))
        }
        var followRevision by remember { mutableIntStateOf(0) }
        var hintVisible by remember { mutableStateOf(false) }
        var hintMessage by remember { mutableIntStateOf(R.string.remote_review_follow_on) }
        var hintRevision by remember { mutableIntStateOf(0) }
        LaunchedEffect(hintRevision) {
            if (hintVisible) { delay(1800); hintVisible = false }
        }

        val scope = rememberCoroutineScope()
        val opacity = remember { Animatable(1f) }
        var closing by remember { mutableStateOf(false) }
        val latestOnClose by rememberUpdatedState(onClose)
        val requestClose: () -> Unit = { closing = true }
        LaunchedEffect(closing) {
            if (closing) {
                // Fade the backdrop, image and controls as one layer. Keep frame reads and
                // rotation paused until the retained monitor frame has been fully revealed.
                opacity.animateTo(0f, Motion.overlayCollapse)
                latestOnClose()
            }
        }
        // Also consume repeated Back presses during the fade and while the catalog loads.
        BackHandler { requestClose() }
        val transfer by transferViewModel.state.collectAsState()
        val reviewFileCache = remember { mutableMapOf<Int, NikonCamera.FileInfo>() }
        var catalog by remember { mutableStateOf<RemoteReviewCatalog?>(null) }
        var items by remember { mutableStateOf<List<PhotoPreviewItem>>(emptyList()) }
        var fastOpeningFile by remember { mutableStateOf<NikonCamera.FileInfo?>(null) }
        var loading by remember { mutableStateOf(true) }
        var failed by remember { mutableStateOf(false) }
        var retry by remember { mutableIntStateOf(0) }
        fun previewItems(files: List<com.ztransfer.viewmodel.RemoteReviewPhoto>): List<PhotoPreviewItem> {
            val existingKeys = buildMap {
                for (item in items.filterIsInstance<PhotoPreviewItem.Photo>()) {
                    val key = item.reviewKey ?: item.file.handle
                    put(key, key)
                    put(item.file.handle, key)
                }
            }
            val photosByHandle = files.associateBy { it.file.handle }
            val datedFiles = files.map { photo ->
                val file = photo.file
                val captureDate = photo.captureDate
                // Preserve full timestamps when the preferred file already has the date.
                if (captureDate != null && (file.captureDate?.length ?: 0) < captureDate.length) {
                    file.copy(captureDate = captureDate)
                } else file
            }
            return groupFilesByDate(datedFiles).flatMap { group -> group.files }.map { file ->
                val photo = photosByHandle.getValue(file.handle)
                // The visible opening image is already loaded. Keep its handle when its paired
                // RAW/JPEG or backup is discovered so the pager does not download it again.
                PhotoPreviewItem.Photo(
                    file = photo.displayFile(fastOpeningFile?.handle),
                    pairedFormatLabel = photo.pairedFormatLabel,
                    reviewKey = photo.files.firstNotNullOfOrNull { existingKeys[it.handle] } ?: photo.key,
                    backupCardSlots = photo.backupCardSlots,
                )
            }
        }

        fun stillCurrent() = state.camera === camera && cameraViewModel.getCamera() === camera
        suspend fun readCatalog(captureHandle: Int?): RemoteReviewCatalog {
            if (closing || !stillCurrent()) throw CancellationException("Review closed")
            return cameraViewModel.openRemoteReviewCatalog(camera, reviewFileCache, captureHandle)
        }

        suspend fun loadFirst() {
            loading = true
            failed = false
            try {
                state.frames.awaitIdle()
                val captureHandle = state.openingCaptureHandle
                if (captureHandle == null) delay(200)
                suspend fun read(): Boolean {
                    val opening = loadRemoteReviewOpening(
                        openingCaptureHandle = captureHandle,
                        readCapture = { handle ->
                            if (closing || !stillCurrent()) throw CancellationException("Review closed")
                            camera.readReviewCaptureFile(handle)?.also { reviewFileCache[handle] = it }
                        },
                        readCatalog = { readCatalog(captureHandle) },
                    ) ?: return false
                    if (closing || !stillCurrent()) return false
                    catalog = opening.catalog
                    val files = opening.photos
                    if (opening.catalog == null) fastOpeningFile = files.single().file
                    items = previewItems(files)
                    if (captureHandle != null && opening.catalog != null) {
                        state.confirmOpeningCapture(camera, captureHandle)
                    }
                    return true
                }
                var ready = try { read() } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) {
                    if (!stillCurrent() || !state.stopLiveViewForCompatibility(camera)) throw error
                    delay(200)
                    read()
                }
                // Some bodies return an empty or delayed catalog while Live View is active.
                if ((!ready || items.isEmpty()) && !closing && stillCurrent() && state.stopLiveViewForCompatibility(camera)) {
                    delay(200)
                    ready = read()
                }
                if (!ready && !closing && stillCurrent()) failed = true
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
            finally { loading = false }
        }

        val loadMore: () -> Unit = {
            val previous = catalog
            if (!loading && !closing && items.isNotEmpty() && previous?.hasMore != false && stillCurrent()) {
                loading = true
                failed = false
                scope.launch {
                    try {
                        val captureHandle = state.openingCaptureHandle
                        val snapshot = previous ?: awaitRemoteReviewCatalog(captureHandle) { readCatalog(captureHandle) }
                        if (snapshot == null) {
                            failed = true
                            return@launch
                        }
                        // Open paging as soon as a neighbor is known after the first FHD.
                        val files = snapshot.loadNextPage(pageSize = if (items.size == 1) 2 else 12)
                        if (stillCurrent() && !closing && catalog === previous) {
                            catalog = snapshot
                            items = previewItems(files)
                            if (captureHandle != null) state.confirmOpeningCapture(camera, captureHandle)
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { failed = true }
                    finally { loading = false }
                }
            }
        }
        LaunchedEffect(retry) { loadFirst() }
        LaunchedEffect(retry) {
            while (stillCurrent()) {
                delay(1500)
                val previous = catalog ?: continue
                if (loading || closing) continue
                try {
                    val fresh = cameraViewModel.openRemoteReviewCatalog(camera, reviewFileCache)
                    if (loading || closing || !stillCurrent() || fresh.handles == previous.handles) continue
                    for (removed in previous.handles - fresh.handles) reviewFileCache.remove(removed)
                    val added = fresh.handles - previous.handles
                    val refreshed = fresh.loadNextPage(pageSize = maxOf(12, items.size + added.size))
                    if (loading || closing || !stillCurrent() || catalog !== previous) continue
                    val next = previewItems(refreshed)
                    val newestHandle = (next.firstOrNull() as? PhotoPreviewItem.Photo)?.file?.handle
                    val newest = refreshed.firstOrNull { photo -> photo.files.any { it.handle == newestHandle } }
                    val newCapture = newest != null && newest.files.all { it.handle in added }
                    if (followLatest && newCapture && next.firstOrNull()?.key != items.firstOrNull()?.key) {
                        followRevision++
                    }
                    catalog = fresh
                    items = next
                    failed = false
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* A busy camera is retried on the next poll. */ }
            }
        }

        RemoteReviewSurface(
            rotation = rotation,
            modifier = Modifier.graphicsLayer { alpha = opacity.value },
            onTapOutside = requestClose,
        ) { horizontalCenterOffset ->
            if (items.isNotEmpty()) {
                PhotoPreviewOverlay(
                    items = items, initialIndex = 0, anchorRect = null,
                    cameraViewModel = cameraViewModel,
                    hapticsEnabled = transfer.hapticsEnabled, transfersBusy = transfer.isTransferring,
                    activeProgressFlow = transferViewModel.activeTransferProgress,
                    initialRotationQuarterTurns = transfer.previewRotationQuarterTurns,
                    histogramMode = transfer.previewHistogramMode,
                    onRotationChanged = transferViewModel::setPreviewRotationQuarterTurns,
                    onHistogramModeChanged = transferViewModel::setPreviewHistogramMode,
                    review = PhotoReviewOptions(
                        loadPreview = { file, onJpeg ->
                            if (!stillCurrent()) throw CancellationException("Review camera changed")
                            var image = cameraViewModel.loadFhdPreview(file, onJpeg)
                            if (image == null && stillCurrent() && state.stopLiveViewForCompatibility(camera)) {
                                delay(200)
                                if (stillCurrent()) image = cameraViewModel.loadFhdPreview(file, onJpeg)
                            }
                            image
                        },
                        loadMore = loadMore, loadMoreFailed = failed,
                        landscape = landscapeLayout,
                        horizontalCenterOffset = horizontalCenterOffset,
                        followLatest = followLatest, followRevision = followRevision,
                        onFollowLatestChanged = { enabled ->
                            followLatest = enabled
                            hintMessage = R.string.remote_review_follow_on
                            hintVisible = enabled
                            hintRevision++
                            preferences.edit().putBoolean("remote_review_follow_latest", enabled).apply()
                        },
                        followPhotoOrientation = followPhotoOrientation,
                        onFollowPhotoOrientationChanged = { enabled ->
                            followPhotoOrientation = enabled
                            if (enabled) {
                                hintMessage = R.string.remote_review_match_orientation_on
                                hintVisible = true
                                hintRevision++
                            } else if (hintMessage == R.string.remote_review_match_orientation_on) {
                                hintVisible = false
                            }
                            preferences.edit().putBoolean("remote_review_match_orientation", enabled).apply()
                        },
                    ),
                    onDismiss = { requestClose() },
                )
            } else {
                if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp),
                    color = Color.White, strokeWidth = 2.dp)
                else if (failed) TextButton(onClick = { retry++ }, modifier = Modifier.align(Alignment.Center)) {
                    Text(stringResource(R.string.remote_review_retry), color = Color.White)
                } else Text(stringResource(R.string.remote_review_empty),
                    modifier = Modifier.align(Alignment.Center), color = Color.White)
            }

            PreviewHint(
                visible = hintVisible,
                message = hintMessage,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .then(if (rotation == 0) Modifier.navigationControlsPadding() else Modifier)
                    .padding(horizontal = 16.dp).padding(bottom = if (landscapeLayout) 64.dp else 88.dp),
            )
        }
    }
}

@Composable
internal fun PreviewHint(visible: Boolean, message: Int, modifier: Modifier = Modifier) =
    PreviewHint(visible, stringResource(message), modifier)

@Composable
internal fun PreviewHint(visible: Boolean, message: String, modifier: Modifier = Modifier, maxLines: Int = 1) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.fadeOut(),
        modifier = modifier,
    ) {
        GlassHintSurface {
            Text(
                message,
                Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                maxLines = maxLines,
                color = AppTheme.colors.onBackground,
                style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
internal fun RemoteReviewFollowButton(options: PhotoReviewOptions, buttonSize: androidx.compose.ui.unit.Dp = 44.dp) {
    val label = stringResource(R.string.remote_review_follow)
    val activeColor = AppTheme.colors.accentYellow
    val color = if (options.followLatest) activeColor else AppTheme.colors.accentBlue
    Box(Modifier.size(buttonSize)) {
        GlassButton(
            onClick = {
                val enabled = !options.followLatest
                options.onFollowLatestChanged(enabled)
            },
            modifier = Modifier.fillMaxSize().semantics {
                contentDescription = label
                role = androidx.compose.ui.semantics.Role.Switch
                toggleableState = androidx.compose.ui.state.ToggleableState(options.followLatest)
            },
            shape = androidx.compose.foundation.shape.CircleShape,
            contentPadding = PaddingValues(0.dp),
            active = options.followLatest,
            activeColor = activeColor,
            activeOutline = true,
            showOutline = false,
            enforceMinimumTouchTarget = false,
        ) {
            Text(
                text = "NEW",
                color = color,
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                maxLines = 1,
            )
        }

    }
}

@Composable
internal fun PreviewAutoOrientationButton(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    buttonSize: androidx.compose.ui.unit.Dp = 44.dp,
) {
    val label = stringResource(R.string.remote_review_match_orientation)
    val activeColor = AppTheme.colors.accentYellow
    val color = if (checked) activeColor else AppTheme.colors.accentBlue
    Box(Modifier.size(buttonSize)) {
        GlassButton(
            onClick = {
                onCheckedChange(!checked)
            },
            modifier = Modifier.fillMaxSize().semantics {
                contentDescription = label
                role = androidx.compose.ui.semantics.Role.Switch
                toggleableState = androidx.compose.ui.state.ToggleableState(checked)
            },
            shape = androidx.compose.foundation.shape.CircleShape,
            contentPadding = PaddingValues(0.dp),
            active = checked,
            activeColor = activeColor,
            activeOutline = true,
            showOutline = false,
            enforceMinimumTouchTarget = false,
        ) {
            ReviewPhotoOrientationMark(Modifier.size(buttonSize * 0.64f), color)
        }
    }
}

/** Same circular arrow as the rotate button (solid right half, dashed left), with "auto" in the center. */
@Composable
private fun ReviewPhotoOrientationMark(modifier: Modifier, color: Color) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val strokeWidth = size.minDimension * 0.062f
            val radius = size.minDimension * 0.41f
            val center = Offset(size.width / 2f, size.height / 2f)
            val arcTopLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2f, radius * 2f)
            val stroke = Stroke(strokeWidth, cap = StrokeCap.Round)
            // Rotate-left: the solid stroke runs from the arrow at the top down the right side.
            val tipAngle = -90f
            val solidEnd = 78f
            drawArc(color, tipAngle, solidEnd - tipAngle, false, arcTopLeft, arcSize, style = stroke)
            // Round caps eat into the gaps, so shorten each dash by one cap on both ends.
            val capDegrees = Math.toDegrees((strokeWidth / 2f / radius).toDouble()).toFloat()
            val dashedEnd = 222f
            val dashCount = 3
            val period = (dashedEnd - solidEnd) / dashCount
            val gap = 18f
            repeat(dashCount) { index ->
                val dashStart = solidEnd + gap + index * period
                drawArc(
                    color,
                    dashStart + capDegrees,
                    period - gap - capDegrees * 2f,
                    false,
                    arcTopLeft,
                    arcSize,
                    style = stroke,
                )
            }
            val end = Math.toRadians(tipAngle.toDouble())
            val tip = Offset(
                center.x + radius * cos(end).toFloat(),
                center.y + radius * sin(end).toFloat(),
            )
            val direction = Offset(sin(end).toFloat(), -cos(end).toFloat())
            val normal = Offset(-direction.y, direction.x)
            val head = size.minDimension * 0.16f
            val nose = tip + direction * head * 0.72f
            val base = tip - direction * head * 0.22f
            drawPath(
                Path().apply {
                    moveTo(nose.x, nose.y)
                    lineTo(base.x + normal.x * head * 0.78f, base.y + normal.y * head * 0.78f)
                    lineTo(base.x - normal.x * head * 0.78f, base.y - normal.y * head * 0.78f)
                    close()
                },
                color,
            )
        }
        val autoSize = maxWidth.value * 0.29f
        Text(
            text = "auto",
            color = color,
            maxLines = 1,
            style = TextStyle(
                fontWeight = FontWeight.SemiBold,
                fontSize = autoSize.sp,
                lineHeight = autoSize.sp,
                letterSpacing = (-0.2).sp,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
    }
}
