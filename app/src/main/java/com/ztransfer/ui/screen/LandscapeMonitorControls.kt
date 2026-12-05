package com.ztransfer.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.rememberTextMeasurer

internal val MonitorToolLabelStyle = TextStyle(
    fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Medium,
    textAlign = TextAlign.Center,
)

/** Layout only: all camera actions and tool preference mutations remain in RemoteScreen. */
@Composable
internal fun LandscapeMonitorControls(
    layout: LandscapeMonitorLayout,
    tools: List<RemoteTool>,
    onPanelChange: () -> Unit,
    dockButton: @Composable (Boolean, () -> Unit, Modifier) -> Unit,
    headerStatus: @Composable () -> Unit,
    rotateButton: @Composable () -> Unit,
    backButton: @Composable (Boolean) -> Unit,
    dispButton: @Composable () -> Unit,
    shutter: @Composable (Float) -> Unit,
    reviewButton: @Composable () -> Unit = {},
    parameter: @Composable (Int, Modifier) -> Unit,
    tool: @Composable (RemoteTool, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dockOpen by remember { mutableStateOf(false) }
    // A window/ratio change can detach a menu's old tool anchor. Close that menu before reuse.
    LaunchedEffect(layout) { onPanelChange() }
    fun close() {
        onPanelChange()
        dockOpen = false
    }
    BackHandler(dockOpen) { close() }
    // One signed progress: controls fade to zero before Dock gains any opacity.
    // Reversing cancels only the current animation, retaining its exact visual progress.
    val panelProgress = remember { Animatable(-1f) }
    LaunchedEffect(dockOpen) {
        panelProgress.animateTo(if (dockOpen) 1f else -1f,
            tween(280, easing = FastOutSlowInEasing))
    }
    val dockSlot: @Composable () -> Unit = {
        dockButton(dockOpen, {
            onPanelChange()
            dockOpen = !dockOpen
        }, Modifier)
    }
    val header: @Composable () -> Unit = {
        // The caller supplies real bounds wide enough for all navigation hit targets.
        Box(Modifier.fillMaxWidth().height(MonitorRailHeaderHeight.dp), contentAlignment = Alignment.CenterEnd) {
            Row(Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically) {
                dockSlot()
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { headerStatus() }
                // Keep the countdown's center fixed while the back button fades out.
                Box(Modifier.width(GlassNavigationButtonWidth), contentAlignment = Alignment.Center) {
                    MonitorDockLayer(panelProgress, dock = false, dockOpen = dockOpen) {
                        backButton(!dockOpen)
                    }
                }
            }
        }
    }
    val content: @Composable () -> Unit = {
        MonitorDockLayer(panelProgress, dock = false, dockOpen = dockOpen, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(layout.parameterGap.dp, Alignment.CenterVertically)) {
                (0..3).toList().chunked(layout.columns).forEach { indices ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        indices.forEach { parameter(it, Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    val dockContent: @Composable () -> Unit = {
        val dockScroll = rememberScrollState()
        MonitorDockLayer(panelProgress, dock = true, dockOpen = dockOpen, modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
                val density = LocalDensity.current
                val measurer = rememberTextMeasurer()
                val names = tools.map { stringResource(it.title) }
                val widthPx = with(density) { maxWidth.roundToPx() }
                val gapPx = with(density) { 8.dp.roundToPx() }
                val minCellPx = with(density) { 56.dp.roundToPx() }
                // Resolve wrapping before the shared reveal animation; never resize from onTextLayout.
                val measurements = remember(names, widthPx, density.density, density.fontScale, layout.bottomControls, measurer) {
                    val wordWidth = names.flatMap { it.split(' ', '-') }.maxOfOrNull { word ->
                        // Keep English words intact; CJK names may wrap between characters.
                        if (word.any { it in 'A'..'Z' || it in 'a'..'z' })
                            measurer.measure(word, MonitorToolLabelStyle, softWrap = false).size.width else 0
                    } ?: 0
                    val maxColumns = if (layout.bottomControls)
                        ((widthPx + gapPx) / (maxOf(minCellPx, wordWidth) + gapPx))
                            .coerceIn(1, tools.size.coerceAtLeast(1))
                    else 3
                    val minColumns = tools.count { it.fixed }.coerceAtLeast(1)
                    val columns = (maxColumns.coerceAtLeast(minColumns) downTo minColumns).first { count ->
                        val cell = ((widthPx - gapPx * (count - 1)) / count).coerceAtLeast(1)
                        count == minColumns || (cell >= maxOf(minCellPx, wordWidth) && names.all { name ->
                            !measurer.measure(name, MonitorToolLabelStyle, maxLines = 2,
                                constraints = Constraints(maxWidth = cell)).hasVisualOverflow
                        })
                    }
                    val cell = ((widthPx - gapPx * (columns - 1)) / columns).coerceAtLeast(1)
                    val lines = names.map { name ->
                        measurer.measure(name, MonitorToolLabelStyle, maxLines = 2,
                            constraints = Constraints(maxWidth = cell)).lineCount.coerceIn(1, 2)
                    }
                    columns to lines
                }
                val columns = measurements.first
                val rows = monitorToolRows(tools, columns)
                val linesByTool = tools.zip(measurements.second).toMap()
                Column(Modifier.fillMaxSize().verticalScrollEdgeFade(dockScroll)
                    .verticalScroll(dockScroll).padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rows.forEach { row ->
                        val lines = row.filterNotNull().maxOfOrNull { linesByTool.getValue(it) } ?: 1
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { entry ->
                                if (entry == null) Spacer(Modifier.weight(1f))
                                else key(entry) {
                                    Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { tool(entry, lines) }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
    val captureSlot: @Composable (Float) -> Unit = { diameter ->
        BoxWithConstraints(Modifier.size(diameter.dp), contentAlignment = Alignment.Center) {
            val fittedDiameter = minOf(maxWidth, maxHeight)
            MonitorDockLayer(panelProgress, dock = false, dockOpen = dockOpen) { shutter(fittedDiameter.value) }
        }
    }
    val dispSlot: @Composable () -> Unit = {
        Box(Modifier.size(MonitorFooterControlSize.dp), contentAlignment = Alignment.Center) {
            MonitorDockLayer(panelProgress, dock = false, dockOpen = dockOpen) { dispButton() }
        }
    }
    val rotationSlot: @Composable () -> Unit = {
        Box(Modifier.size(MonitorFooterControlSize.dp), contentAlignment = Alignment.Center) {
            MonitorDockLayer(panelProgress, dock = false, dockOpen = dockOpen) { rotateButton() }
        }
    }
    val captureCluster: @Composable () -> Unit = {
        Box(Modifier.fillMaxWidth().height(layout.footerHeight.dp)) {
            Column(
                Modifier.align(Alignment.BottomStart).width(MonitorFooterAuxiliaryWidth.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (layout.photoReview) {
                    Box(Modifier.size(LandscapeReviewButtonWidth.dp, LandscapeReviewButtonHeight.dp),
                        contentAlignment = Alignment.Center) {
                        MonitorDockLayer(panelProgress, dock = false, dockOpen = dockOpen, content = reviewButton)
                    }
                    Spacer(Modifier.height(MonitorPhotoCaptureClearance.dp))
                }
                dispSlot()
                Spacer(Modifier.height(MonitorFooterControlGap.dp))
                rotationSlot()
            }
            if (layout.photoReview) {
                Box(
                    Modifier.matchParentSize().padding(
                        start = MonitorPhotoShutterStartInset.dp,
                        end = MonitorPhotoShutterEndInset.dp,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    captureSlot(layout.shutterSize)
                }
            } else {
                Box(Modifier.align(Alignment.BottomEnd)) { captureSlot(layout.shutterSize) }
            }
        }
    }
    val headerAndGap = (MonitorRailHeaderHeight + MonitorRailSectionGap).dp
    if (layout.bottomControls) {
        Box(modifier) {
            Row(Modifier.fillMaxSize().padding(top = headerAndGap),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).fillMaxHeight()) { content() }
                Box(Modifier.width(layout.footerWidth.dp).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                    captureCluster()
                }
            }
            Box(Modifier.fillMaxSize().padding(top = headerAndGap)) { dockContent() }
            header()
        }
    } else {
        Box(modifier) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(MonitorRailSectionGap.dp)) {
                header()
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                captureCluster()
            }
            // Dock owns all space below navigation, including the capture footer.
            Box(Modifier.fillMaxSize().padding(top = headerAndGap)) { dockContent() }
        }
    }
}

/** Fixed orientation controls occupy the right end of the drawer's first row too. */
internal fun monitorToolRows(tools: List<RemoteTool>, columns: Int): List<List<RemoteTool?>> {
    if (tools.isEmpty()) return emptyList()
    val pinned = RemoteTool.pinned.filter { it in tools }
    val regular = tools.filterNot { it.fixed }
    val count = columns.coerceAtLeast(pinned.size).coerceAtLeast(1)
    val firstCapacity = count - pinned.size
    val firstRow = regular.take(firstCapacity) +
        List((firstCapacity - regular.size).coerceAtLeast(0)) { null } + pinned
    return listOf(firstRow) + regular.drop(firstCapacity).chunked(count)
}

private fun Modifier.blockMonitorPanelInput() = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        }
    }
}

/** The wheels stay composed behind the dock, retaining their current positions. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun MonitorDockLayer(
    progress: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    dock: Boolean,
    dockOpen: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val visible by remember(progress, dock) {
        derivedStateOf { if (dock) progress.value > 0f else progress.value < 0f }
    }
    if (dock && !visible) return

    val input = if (!visible || dock != dockOpen) {
        Modifier.clearAndSetSemantics { invisibleToUser() }.blockMonitorPanelInput()
    } else Modifier
    val travel = with(LocalDensity.current) { 4.dp.toPx() }
    Box(
        modifier.then(input).graphicsLayer {
            val visibility = (if (dock) progress.value else -progress.value).coerceIn(0f, 1f)
            alpha = visibility
            translationY = if (dock) (1f - visibility) * travel else 0f
        },
    ) { content() }
}
