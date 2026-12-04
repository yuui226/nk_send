package com.ztransfer.ui.screen

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ztransfer.R
import com.ztransfer.filter.PhotoFilterSelection
import com.ztransfer.frame.PhotoFrameExporter
import com.ztransfer.frame.PhotoFrameMetadata
import com.ztransfer.ui.theme.AppTheme
import com.ztransfer.ui.util.HorizontalPagerEdges
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class LocalPhotoPreview(
    val bitmap: Bitmap,
    val metadata: PhotoFrameMetadata,
    val sourceName: String,
)

@Composable
internal fun LocalPhotoPreviewPager(
    photos: List<Uri>,
    effects: LocalPhotoBatchEffects,
    prefetchFilters: List<PhotoFilterSelection>,
    generating: Boolean,
    onChoose: () -> Unit,
    onOpen: (Bitmap, Rect, () -> Bitmap?) -> Unit,
    onPageChanged: (Int) -> Unit = {},
    debugBrand: String? = null,
    constrainToAvailableHeight: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val viewportShape = Modifier.aspectRatio(4f / 3f)
    val viewport = if (constrainToAvailableHeight) {
        viewportShape
    } else {
        Modifier.fillMaxWidth().then(viewportShape)
    }
    val expandWhilePaging = constrainToAvailableHeight && photos.size > 1
    var photoLeftInRoot by remember { mutableIntStateOf(0) }
    Box(
        modifier = if (constrainToAvailableHeight) modifier.fillMaxSize() else modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        if (photos.isEmpty()) {
            Surface(
                onClick = onChoose,
                enabled = !generating,
                shape = RoundedCornerShape(12.dp),
                color = colors.onBackground.copy(alpha = 0.035f),
                border = BorderStroke(1.dp, colors.glassPanelBorder),
                modifier = viewport,
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        stringResource(R.string.local_photo_choose_short),
                        color = colors.accentBlue,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(
                        stringResource(R.string.local_photo_multi_select),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        } else {
            // A new selection starts on page one; no map of decoded images grows with the selection.
            key(photos) {
                val pager = rememberPagerState { photos.size }
                val pagerEdges = HorizontalPagerEdges(left = if (expandWhilePaging) photoLeftInRoot else 0)
                Box(
                    modifier = if (expandWhilePaging) viewport.onGloballyPositioned {
                        // Includes system insets, column margins and centering of the 4:3 frame.
                        photoLeftInRoot = it.positionInRoot().x.roundToInt().coerceAtLeast(0)
                    } else viewport,
                    propagateMinConstraints = true,
                ) {
                    HorizontalPager(
                        userScrollEnabled = photos.size > 1,
                        state = pager,
                        key = { photos[it].toString() },
                        beyondViewportPageCount = 0,
                        pageSpacing = 12.dp,
                        contentPadding = pagerEdges.contentPadding(),
                        flingBehavior = rememberPhotoPreviewFlingBehavior(pager),
                        modifier = Modifier.fillMaxSize().then(pagerEdges.viewportExpansion()),
                    ) { index ->
                        LocalPhotoPreviewPage(
                            uri = photos[index],
                            onOpen = { bitmap, bounds, comparison ->
                                if (index == pager.currentPage) onOpen(bitmap, bounds, comparison)
                            },
                            debugBrand = debugBrand,
                            effects = effects,
                            prefetchFilters = if (index == pager.settledPage && !generating) {
                                prefetchFilters
                            } else {
                                emptyList()
                            },
                            constrainToAvailableHeight = constrainToAvailableHeight,
                            modifier = if (pagerEdges.expanded) Modifier.graphicsLayer {
                                alpha = if (index == pager.settledPage || pager.isScrollInProgress) 1f else 0f
                            } else Modifier,
                        )
                    }
                }
                LaunchedEffect(pager.currentPage) { onPageChanged(pager.currentPage) }
            }
        }
    }
}

@Composable
private fun LocalPhotoPreviewPage(
    uri: Uri,
    onOpen: (Bitmap, Rect, () -> Bitmap?) -> Unit,
    debugBrand: String?,
    effects: LocalPhotoBatchEffects,
    prefetchFilters: List<PhotoFilterSelection>,
    constrainToAvailableHeight: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val preview by produceState<Result<LocalPhotoPreview>?>(null, uri) {
        value = try {
            Result.success(withContext(Dispatchers.IO) {
                val sourceName = PhotoFrameExporter.readPreviewSourceName(context, context.contentResolver, uri)
                val metadata = PhotoFrameExporter.readPreviewMetadata(context.contentResolver, uri)
                val bitmap = PhotoFrameExporter.decodePreview(context.contentResolver, uri, maxEdge = 1_280)
                    ?: error("Cannot decode selected photo")
                LocalPhotoPreview(bitmap, metadata, sourceName)
            })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        } catch (error: OutOfMemoryError) {
            Result.failure(error)
        }
    }
    val loaded = preview?.getOrNull()
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            loaded != null -> PhotoEffectsRenderedPreview(
                source = loaded.bitmap,
                sourceName = loaded.sourceName,
                resetOnSourceChange = true,
                metadata = if (com.ztransfer.BuildConfig.DEBUG && debugBrand != null) {
                    loaded.metadata.copy(make = debugBrand, model = "Model")
                } else loaded.metadata,
                sourceRotationQuarterTurns = 0,
                requestedRotationQuarterTurns = 0,
                // A stable viewport prevents vertical jumps while paging portrait/landscape photos.
                requestedPortrait = false,
                onRotate = null,
                borderEnabled = effects.borderEnabled,
                preset = effects.preset,
                metadataSettings = if (com.ztransfer.BuildConfig.DEBUG && debugBrand != null) {
                    effects.metadataSettings.copy(showBrand = true,
                        brandStyle = com.ztransfer.frame.PhotoFrameBrandStyle.LOGO)
                } else effects.metadataSettings,
                previewPlaceholders = true,
                watermark = effects.watermark,
                filter = effects.filter,
                grain = effects.grain,
                prefetchFilters = prefetchFilters,
                onOpen = onOpen,
                constrainToAvailableHeight = constrainToAvailableHeight,
            )
            preview == null -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else -> Text(stringResource(R.string.local_photo_preview_failed),
                color = AppTheme.colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}
