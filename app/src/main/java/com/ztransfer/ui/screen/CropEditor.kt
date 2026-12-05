package com.ztransfer.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.ztransfer.R
import com.ztransfer.crop.*
import com.ztransfer.ui.theme.AppTheme

private val BasicCropRatios = listOf(CropRatio.FREE, CropRatio.ORIGINAL, CropRatio.SQUARE)
private val LandscapeCropRatios = listOf(
    CropRatio.THREE_TWO, CropRatio.FOUR_THREE, CropRatio.FIVE_FOUR, CropRatio.SIXTEEN_NINE, CropRatio.TWO_ONE,
)
private val PortraitCropRatios = listOf(
    CropRatio.TWO_THREE, CropRatio.THREE_FOUR, CropRatio.FOUR_FIVE, CropRatio.NINE_SIXTEEN, CropRatio.ONE_TWO,
)

/** Editing controls draw over the preview's existing image texture. */
@Composable
internal fun CropEditor(
    preview: CropPreview?,
    failed: Boolean,
    active: Boolean,
    geometry: CropEditorGeometry?,
    confirming: Boolean,
    failure: CropPreparationException?,
    bottomClearance: Dp,
    landscapeInsets: WindowInsets?,
    placement: PreviewImagePlacement?,
    onImageChanged: (Rect) -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    onFeedback: () -> Unit,
) {
    BackHandler(enabled = active && !confirming, onBack = onCancel)
    var showPreparing by remember { mutableStateOf(false) }
    LaunchedEffect(preview, failed, active) {
        showPreparing = false
        if (active && preview == null && !failed) {
            kotlinx.coroutines.delay(400)
            showPreparing = true
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val direction = LocalLayoutDirection.current
        val viewport = IntSize(constraints.maxWidth, constraints.maxHeight)
        val landscape = landscapeInsets?.let { landscapeCropLayout(viewport, it, density, direction) }
        val photoOrigin = landscape?.photo?.topLeft ?: Offset.Zero
        val onLocalImageChanged: (Rect) -> Unit = { image -> onImageChanged(image.translate(photoOrigin)) }
        val editPlacement = placement?.takeIf { it.cropViewport == landscape?.photo && it.viewport.width == viewport.width.toFloat() }
        val editViewport = editPlacement?.let { it.cropViewport?.size ?: it.viewport }
        val canEdit = active && !confirming && geometry != null && editPlacement != null

        if (active && preview != null && geometry != null && editPlacement != null && editViewport != null) {
            SideEffect {
                val image = editPlacement.content(preview).translate(-photoOrigin)
                if (geometry.updatePlacement(editViewport, image)) onLocalImageChanged(geometry.image)
            }
        }
        Box(
            modifier = landscape?.photo?.let { area -> Modifier.align(AbsoluteAlignment.TopLeft).cropArea(area, density) }
                ?: Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            if (preview != null && geometry != null && editPlacement != null) {
                CropGuide(geometry, canEdit, onLocalImageChanged)
            } else if (showPreparing || failed) {
                CropPreparationMessage(failed, failure, active, onRetry, onFeedback)
            }
        }

        val selectRatio: (CropRatio) -> Unit = { ratio ->
            if (canEdit && geometry != null) {
                onFeedback()
                geometry.select(ratio)
                onLocalImageChanged(geometry.image)
            }
        }
        val cancel: () -> Unit = { onFeedback(); onCancel() }
        if (landscape != null) {
            LandscapeCropControls(
                ratio = geometry?.ratio,
                enabled = canEdit,
                canCancel = active && !confirming,
                canConfirm = canEdit && geometry?.hasCrop == true,
                onSelect = selectRatio,
                onCancel = cancel,
                onConfirm = onConfirm,
                modifier = Modifier.align(AbsoluteAlignment.TopLeft).cropArea(landscape.tools, density),
            )
        } else {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = bottomClearance),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                CropRatioRow(LandscapeCropRatios, geometry?.ratio, canEdit, onSelect = selectRatio)
                CropRatioRow(PortraitCropRatios, geometry?.ratio, canEdit, onSelect = selectRatio)
                Row(
                    Modifier.fillMaxWidth().height(PreviewActionButtonSize),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppContentGutter),
                ) {
                    CropRatioRow(BasicCropRatios, geometry?.ratio, canEdit, Modifier.weight(1f), onSelect = selectRatio)
                    CropActionButton(confirm = false, enabled = active && !confirming, onClick = cancel)
                    // Portrait keeps its shared queue/confirmation slot in the preview toolbar.
                    Spacer(Modifier.size(PreviewActionButtonSize))
                }
            }
        }
    }
}

private fun Modifier.cropArea(area: Rect, density: androidx.compose.ui.unit.Density): Modifier = with(density) {
    absoluteOffset { IntOffset(area.left.toInt(), area.top.toInt()) }
        .size(area.width.toDp(), area.height.toDp())
}

@Composable
private fun CropGuide(geometry: CropEditorGeometry, active: Boolean, onImageChanged: (Rect) -> Unit) {
    var touching by remember { mutableStateOf(false) }
    val gridAlpha by animateFloatAsState(if (touching) .45f else 0f, tween(120), label = "cropGrid")
    val updateImage by rememberUpdatedState(onImageChanged)
    Canvas(
        Modifier.fillMaxSize().clipToBounds()
            .pointerInput(geometry, active) {
                if (!active) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var corner = geometry.cornerAt(down.position, 28.dp.toPx())
                    touching = true
                    try {
                        do {
                            val event = awaitPointerEvent()
                            if (!event.changes.any { it.pressed }) break
                            if (event.changes.count { it.pressed } > 1) corner = null
                            if (corner != null) geometry.dragCorner(corner, event.calculatePan(), 48.dp.toPx())
                            else geometry.transform(event.calculateCentroid(), event.calculatePan(), event.calculateZoom())
                            updateImage(geometry.image)
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        touching = false
                    }
                }
            },
    ) {
        val image = geometry.image
        if (image.width <= 0f) return@Canvas
        clipRect {
            val frame = geometry.frame
            val shade = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(image.intersect(Rect(Offset.Zero, size)))
                addRect(frame)
            }
            drawPath(shade, Color.Black.copy(alpha = .58f))
            drawRect(Color.White.copy(alpha = .85f), frame.topLeft, frame.size, style = Stroke(1.dp.toPx()))
            if (gridAlpha > 0f) for (i in 1..2) {
                val x = frame.left + frame.width * i / 3
                val y = frame.top + frame.height * i / 3
                drawLine(Color.White.copy(alpha = gridAlpha), Offset(x, frame.top), Offset(x, frame.bottom), .65.dp.toPx())
                drawLine(Color.White.copy(alpha = gridAlpha), Offset(frame.left, y), Offset(frame.right, y), .65.dp.toPx())
            }
            val length = 16.dp.toPx()
            listOf(frame.topLeft, Offset(frame.right, frame.top), frame.bottomRight, Offset(frame.left, frame.bottom))
                .forEachIndexed { index, point ->
                    val dx = if (index == 0 || index == 3) length else -length
                    val dy = if (index < 2) length else -length
                    drawLine(Color.White, point, point + Offset(dx, 0f), 3.dp.toPx())
                    drawLine(Color.White, point, point + Offset(0f, dy), 3.dp.toPx())
                }
        }
    }
}

@Composable
private fun CropPreparationMessage(
    failed: Boolean, failure: CropPreparationException?, active: Boolean,
    onRetry: () -> Unit, onFeedback: () -> Unit,
) {
    val blue = AppTheme.colors.accentBlue
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (failed) {
            val message = when (failure?.reason) {
                CropPreparationException.Reason.ORIENTATION -> R.string.crop_orientation_failed
                CropPreparationException.Reason.PREVIEW_READ -> R.string.crop_preview_read_failed
                CropPreparationException.Reason.CONNECTION -> R.string.camera_not_connected
                null -> R.string.crop_unavailable
            }
            Text(stringResource(message), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                style = MaterialTheme.typography.bodySmall, color = Color.White)
            IconButton(enabled = active, onClick = { onFeedback(); onRetry() }) {
                Icon(Icons.Default.Refresh, stringResource(R.string.crop_retry), tint = blue)
            }
        } else {
            CircularProgressIndicator(Modifier.size(24.dp), color = blue, strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun LandscapeCropControls(
    ratio: CropRatio?,
    enabled: Boolean,
    canCancel: Boolean,
    canConfirm: Boolean,
    onSelect: (CropRatio) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val columns = if (maxWidth >= 252.dp) 5 else 3
            Column(
                Modifier.fillMaxWidth().align(Alignment.Center).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CropRatioRow(BasicCropRatios, ratio, enabled, onSelect = onSelect)
                for (group in listOf(LandscapeCropRatios, PortraitCropRatios)) {
                    for (row in group.chunked(columns)) {
                        CropRatioRow(row, ratio, enabled, columns = columns, onSelect = onSelect)
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppContentGutter, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CropActionButton(confirm = false, enabled = canCancel, onClick = onCancel)
            CropActionButton(confirm = true, enabled = canConfirm, onClick = onConfirm)
        }
    }
}

@Composable
private fun CropRatioRow(
    ratios: List<CropRatio>, activeRatio: CropRatio?, enabled: Boolean,
    modifier: Modifier = Modifier, columns: Int = ratios.size, onSelect: (CropRatio) -> Unit,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (ratio in ratios) {
            val title = when (ratio) {
                CropRatio.FREE -> stringResource(R.string.crop_free)
                CropRatio.ORIGINAL -> stringResource(R.string.crop_original)
                else -> ratio.title
            }
            CropRatioOption(title, activeRatio == ratio, enabled, Modifier.weight(1f)) { onSelect(ratio) }
        }
        repeat(columns - ratios.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun CropActionButton(confirm: Boolean, enabled: Boolean, onClick: () -> Unit) {
    GlassButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(PreviewActionButtonSize),
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
        showOutline = false,
        enforceMinimumTouchTarget = false,
    ) {
        Icon(
            if (confirm) Icons.Default.Check else Icons.Default.Close,
            stringResource(if (confirm) R.string.crop_confirm else R.string.crop_cancel),
            tint = if (confirm) AppTheme.colors.accentBlue else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun CropRatioOption(title: String, selected: Boolean, enabled: Boolean,
    modifier: Modifier = Modifier, onClick: () -> Unit) {
    val accent = AppTheme.colors.accentBlue
    val background by animateColorAsState(if(selected) accent.copy(alpha=.24f).compositeOver(Color(0xFF20242A).copy(alpha=.42f)) else Color(0xFF292C31).copy(alpha=.46f),
        tween(160),label="cropRatioBackground")
    val foreground by animateColorAsState(if(selected) accent else Color.White.copy(alpha=.85f),
        tween(160),label="cropRatioForeground")
    val outline by animateColorAsState(if(selected) accent.copy(alpha=.85f) else Color.White.copy(alpha=.22f),
        tween(160),label="cropRatioOutline")
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.height(40.dp).padding(vertical=2.dp).clip(shape)
        .background(background,shape)
        .border(1.dp,outline.copy(alpha=if(enabled) outline.alpha else .1f),shape)
        .selectable(selected=selected,enabled=enabled,role=Role.RadioButton,onClick=onClick),
        contentAlignment=Alignment.Center) {
        Text(title,color=foreground.copy(alpha=if(enabled) foreground.alpha else .35f),
            style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Medium,maxLines=1)
    }
}
