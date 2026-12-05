package com.ztransfer.ui.screen

import android.content.Intent
import android.content.res.Configuration
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.scaleIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ztransfer.ui.util.navigationControls
import com.ztransfer.ui.util.landscapeControlInsets
import com.ztransfer.ui.util.portraitSystemBarInsets
import com.ztransfer.ui.util.windowControlDisplayInsets
import com.ztransfer.ui.util.navigationControlsPadding
import com.ztransfer.ui.util.AppDialog
import com.ztransfer.R
import com.ztransfer.gps.NikonGpsService
import com.ztransfer.gps.GpsViewModel
import com.ztransfer.license.LicenseManager
import com.ztransfer.protocol.CameraConnectionType
import com.ztransfer.ui.theme.*
import com.ztransfer.ui.util.rememberHaptics
import com.ztransfer.viewmodel.CameraState
import com.ztransfer.viewmodel.CameraViewModel
import com.ztransfer.viewmodel.StaConnectionStatus
import com.ztransfer.viewmodel.TransferViewModel
import com.ztransfer.viewmodel.WirelessMode
import com.ztransfer.viewmodel.WifiConnectionStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlin.math.cos
import kotlin.math.sin

/** 连接页只观察自身会展示的字段，照片扫描批次不再打断成功动画。 */
internal data class HomeConnectionUiState(
    val isConnectedToCamera: Boolean,
    val connectionType: CameraConnectionType?,
    val wirelessMode: WirelessMode,
    val isStaConnection: Boolean,
    val staConnectionStatus: StaConnectionStatus,
    val staPromptCameraOk: Boolean,
    val staConnectionError: String?,
    val usbConnectionError: String?,
    val wifiConnectionStatus: WifiConnectionStatus,
)

internal fun CameraState.toHomeConnectionUiState(): HomeConnectionUiState =
    HomeConnectionUiState(
        isConnectedToCamera = isConnectedToCamera,
        connectionType = connectionType,
        wirelessMode = wirelessMode,
        isStaConnection = isStaConnection,
        staConnectionStatus = staConnectionStatus,
        staPromptCameraOk = staPromptCameraOk,
        staConnectionError = staConnectionError,
        usbConnectionError = usbConnectionError,
        wifiConnectionStatus = wifiConnectionStatus,
    )

internal enum class ConnectionHapticOutcome {
    NONE,
    USB_SUCCESS,
    AP_SUCCESS,
    STA_SUCCESS,
    USB_FAILURE,
    AP_FAILURE,
    STA_FAILURE;

    val isFailure: Boolean
        get() = this == USB_FAILURE || this == AP_FAILURE || this == STA_FAILURE
}

/**
 * 把同一轮连接中可能变化多次的详细状态折叠为一个结果事件，避免重组或错误细分切换时重复震动。
 */
internal fun HomeConnectionUiState.connectionHapticOutcome(): ConnectionHapticOutcome = when {
    isConnectedToCamera && connectionType == CameraConnectionType.USB ->
        ConnectionHapticOutcome.USB_SUCCESS
    isConnectedToCamera && connectionType == CameraConnectionType.WIFI && isStaConnection ->
        ConnectionHapticOutcome.STA_SUCCESS
    isConnectedToCamera && connectionType == CameraConnectionType.WIFI ->
        ConnectionHapticOutcome.AP_SUCCESS
    connectionType == CameraConnectionType.USB && usbConnectionError != null ->
        ConnectionHapticOutcome.USB_FAILURE
    wirelessMode == WirelessMode.STA && staConnectionStatus == StaConnectionStatus.FAILED ->
        ConnectionHapticOutcome.STA_FAILURE
    wirelessMode == WirelessMode.AP && connectionType != CameraConnectionType.USB &&
        wifiConnectionStatus in AP_FAILURE_STATUSES -> ConnectionHapticOutcome.AP_FAILURE
    else -> ConnectionHapticOutcome.NONE
}

internal fun shouldShowSubscriptionExpiryNotice(isPro: Boolean, daysLeft: Int): Boolean =
    isPro && daysLeft in 0..SUB_ALERT_DAYS

/**
 * 连接（引导）页：展示连接状态与引导。左上角 "Z传" 玻璃按钮为设置入口，
 * 与照片列表页完全一致（同一 GlassButton + SettingsOverlay，点击从按钮变形展开设置面板）。
 * 连接成功后自动跳到文件列表，且用户不会再返回本页。
 * 高级版购买、激活与续费入口统一收进设置面板，连接页本身只承担相机连接引导。
 */
@Composable
fun HomeScreen(
    viewModel: CameraViewModel,
    transferViewModel: TransferViewModel,
    onConnectionCelebrationFinished: () -> Unit,
    onOpenLocalPhotoEffects: () -> Unit,
    localPhotoEffectsEnabled: Boolean = true,
    showNotificationHint: Boolean = false,
) {
    val state by remember(viewModel) {
        viewModel.state
            .map(CameraState::toHomeConnectionUiState)
            .distinctUntilChanged()
    }.collectAsState(initial = viewModel.state.value.toHomeConnectionUiState())
    val transferState by transferViewModel.state.collectAsState()
    val gpsViewModel: GpsViewModel = viewModel()
    val gpsState by gpsViewModel.state.collectAsState()
    val haptics = rememberHaptics(transferState.hapticsEnabled)
    val currentHaptics by rememberUpdatedState(haptics)
    val context = LocalContext.current
    // 连接成功时高级版专属的金色粒子彩蛋依赖它；购买入口已经统一移入设置面板。
    val isPro by LicenseManager.isPro.collectAsState()
    // Debug 模拟入口长按时只覆盖本次连接动画，不改变真实许可证状态。
    // Release 源集不显示该入口，因此此值在正式版始终为 false。
    var debugPremiumAnimationRequested by remember { mutableStateOf(false) }
    val playPremiumConnectionCelebration = isPro || debugPremiumAnimationRequested
    // 当前设备的通行证过期且续签联不上网 → 顶部提示连网续期(连上重开自动续签)。
    val renewalNeeded by LicenseManager.renewalNeeded.collectAsState()
    // 右上角临期提示打开续费弹窗（剩余天数 + 续费价，再进付款）。
    var showRenewInfo by remember { mutableStateOf(false) }
    // 只在购买/续费真正成功后递增；打开或取消续费窗不会改变临期标签。
    var licenseRefreshNonce by remember { mutableStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }
    // 双 Z 标按钮在根坐标系中的边界：设置面板贴其下缘展开（下拉弹窗），并以其中心为动画原点。
    var zAnchor by remember { mutableStateOf<Rect?>(null) }
    // 按钮跟随 Wi-Fi 卡片呼吸缩放。这里只用非 Snapshot 容器记录实时坐标，点击时再冻结
    // 给弹窗，避免每帧坐标变化触发整个连接页重组，也避免展开途中锚点继续漂移。
    val liveTipsButtonBounds = remember { LayoutBoundsHolder() }
    var tipsPopupAnchor by remember { mutableStateOf<Rect?>(null) }
    var gpsHelpPopupAnchor by remember { mutableStateOf<Rect?>(null) }
    var connectionNotice by remember { mutableIntStateOf(R.string.gps_diagnostics_copied) }
    var connectionNoticeSequence by remember { mutableIntStateOf(0) }
    fun showConnectionNotice(message: Int) {
        connectionNotice = message
        connectionNoticeSequence++
    }
    val clipboard = LocalClipboardManager.current
    val copyConnectionError: (String) -> Unit = { text ->
        clipboard.setText(AnnotatedString(text))
        showConnectionNotice(R.string.connection_error_copied)
    }
    LaunchedEffect(connectionNoticeSequence) {
        if (connectionNoticeSequence > 0) {
            delay(2_400)
            connectionNoticeSequence = 0
        }
    }
    var showStaResetDialog by remember { mutableStateOf(false) }

    val colors = AppTheme.colors
    val buttonSkin = LocalButtonTexturePalette.current?.skin ?: SkinPreset.FROSTED_GLASS
    val darkTheme = colors.background.luminance() < 0.5f
    val wifiSettingsTextColor = wifiSettingsButtonTextColor(
        skin = buttonSkin,
        dark = darkTheme,
        defaultColor = colors.accentBlue,
    )
    val staConnectTextColor = materialButtonForegroundColor(
        skin = buttonSkin,
        dark = darkTheme,
        defaultColor = colors.onBackground,
    )
    val staResetIconColor = if (buttonSkin == SkinPreset.WOOD) {
        colors.onBackground
    } else {
        colors.accentOrange
    }
    val connected = state.isConnectedToCamera
    val gpsBlockedByAp = connected &&
        state.connectionType == CameraConnectionType.WIFI &&
        !state.isStaConnection
    LaunchedEffect(gpsBlockedByAp) {
        NikonGpsService.setApModeBlocked(context, gpsBlockedByAp)
    }
    // GPS 与相机热点共用 Wi‑Fi：开启期间暂停 AP 的后台扫描/自动连接，关闭后由
    // CameraViewModel 复用原有 watcher 自动恢复，不改变用户选择的连接模式。
    LaunchedEffect(gpsState.enabled) {
        viewModel.setGpsConnectionPaused(gpsState.enabled)
    }
    val usbError = state.usbConnectionError
    val connectionHapticOutcome = state.connectionHapticOutcome()
    var previousHapticOutcome by remember { mutableStateOf(connectionHapticOutcome) }
    LaunchedEffect(connectionHapticOutcome) {
        if (
            connectionHapticOutcome != previousHapticOutcome &&
            connectionHapticOutcome.isFailure
        ) {
            currentHaptics.failure()
        }
        previousHapticOutcome = connectionHapticOutcome
    }
    // 起飞与成功光效共用一条约 120fps 的单调时钟。照片扫描仍在连接建立后立即并行
    // 启动，但动画不再同时运行 60fps Animatable 和另一条 16ms Canvas 更新循环。
    var celebrate by remember { mutableStateOf(false) }
    val celebrationElapsedMs = remember { mutableLongStateOf(0L) }
    val selectionSceneProgress = remember(celebrationElapsedMs) {
        { connectionHeroProgress(celebrationElapsedMs.longValue) }
    }
    val successEffectProgress = remember(celebrationElapsedMs) {
        { connectionSuccessProgress(celebrationElapsedMs.longValue) }
    }
    val currentOnCelebrationFinished by rememberUpdatedState(onConnectionCelebrationFinished)
    LaunchedEffect(connected) {
        if (!connected) {
            celebrate = false
            celebrationElapsedMs.longValue = 0L
            return@LaunchedEffect
        }

        celebrate = false
        celebrationElapsedMs.longValue = 0L
        val startedAtMs = SystemClock.uptimeMillis()
        var nextFrameAtMs = startedAtMs
        var successVisualStarted = false
        while (isActive) {
            val nowMs = SystemClock.uptimeMillis()
            val elapsedMs = (nowMs - startedAtMs)
                .coerceAtMost(CONNECTION_CELEBRATION_TOTAL_MS)
            celebrationElapsedMs.longValue = elapsedMs
            if (!successVisualStarted && elapsedMs >= CONNECT_CELEBRATE_DELAY_MS) {
                successVisualStarted = true
                celebrate = true
                currentHaptics.success()
            }
            if (elapsedMs >= CONNECTION_CELEBRATION_TOTAL_MS) break

            nextFrameAtMs += CONNECTION_CELEBRATION_FRAME_MS
            if (nextFrameAtMs <= nowMs) {
                val skippedFrames =
                    (nowMs - nextFrameAtMs) / CONNECTION_CELEBRATION_FRAME_MS + 1L
                nextFrameAtMs += skippedFrames * CONNECTION_CELEBRATION_FRAME_MS
            }
            delay((nextFrameAtMs - SystemClock.uptimeMillis()).coerceAtLeast(1L))
        }
        if (isActive) {
            currentOnCelebrationFinished()
            debugPremiumAnimationRequested = false
        }
    }
    // 用户不需要点卡片作出强选择：App 观察真实链路，先识别到哪种传输就点亮哪张卡片。
    val selectedConnection = homeSelectedConnection(
        connected = connected,
        connectionType = state.connectionType
    )
    // 快速成功/失败不显示中间态，避免连接页在启动时闪一下“正在识别”。
    var showWifiProbing by remember { mutableStateOf(false) }
    LaunchedEffect(state.wifiConnectionStatus, state.connectionType) {
        showWifiProbing = false
        if (
            shouldShowWifiConnectionFeedback(state.connectionType) &&
            state.wifiConnectionStatus == WifiConnectionStatus.PROBING
        ) {
            delay(WIFI_PROBING_FEEDBACK_DELAY_MS)
            showWifiProbing = true
        }
    }
    // USB 一经识别，本次会话的连接反馈就只属于有线卡片。即使网络回调还有一帧
    // 迟到状态，也不能让 Wi-Fi 提示在卡片退场动画中闪现。
    val wifiFeedback = if (
        !shouldShowCameraHotspotFeedback(
            connectionType = state.connectionType,
            isStaConnection = state.isStaConnection,
            staStatus = state.staConnectionStatus,
            wirelessMode = state.wirelessMode,
        )
    ) null else when (state.wifiConnectionStatus) {
        WifiConnectionStatus.PROBING -> if (showWifiProbing) {
            ConnectionCardFeedback(
                title = stringResource(R.string.wifi_identifying_camera),
                body = null,
                accent = colors.accentBlue,
                busy = true
            )
        } else {
            null
        }
        WifiConnectionStatus.NOT_FOUND -> ConnectionCardFeedback(
            title = stringResource(R.string.wifi_camera_not_found),
            body = stringResource(R.string.wifi_connect_camera),
            accent = colors.accentOrange,
            copyable = true,
        )
        WifiConnectionStatus.REFUSED -> ConnectionCardFeedback(
            title = stringResource(R.string.wifi_camera_refused),
            body = stringResource(R.string.wifi_check_camera_connection),
            accent = colors.accentOrange,
            copyable = true,
        )
        WifiConnectionStatus.FAILED -> ConnectionCardFeedback(
            title = stringResource(R.string.wifi_camera_connection_failed),
            body = stringResource(R.string.wifi_restart_camera),
            accent = colors.accentOrange,
            copyable = true,
        )
        WifiConnectionStatus.RECONNECTING -> ConnectionCardFeedback(
            title = stringResource(R.string.wifi_connection_interrupted),
            body = stringResource(R.string.wifi_reconnecting),
            accent = colors.accentOrange,
            busy = true
        )
        WifiConnectionStatus.IDLE -> null
    }
    val staBusy = state.staConnectionStatus == StaConnectionStatus.DISCOVERING ||
        state.staConnectionStatus == StaConnectionStatus.PAIRING ||
        state.staConnectionStatus == StaConnectionStatus.CONNECTING
    val staConnected = state.isConnectedToCamera && state.isStaConnection
    val staConnectButtonHighlighted = !gpsState.enabled && (staBusy || staConnected)
    val staConnectButtonBreath = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(staConnectButtonHighlighted) {
        if (!staConnectButtonHighlighted) {
            staConnectButtonBreath.floatValue = 0f
            return@LaunchedEffect
        }
        val startedAtMs = SystemClock.uptimeMillis()
        var nextFrameAtMs = startedAtMs
        while (isActive) {
            val nowMs = SystemClock.uptimeMillis()
            staConnectButtonBreath.floatValue = staButtonBreathProgress(
                nowMs - startedAtMs,
            )
            nextFrameAtMs += STA_BUTTON_BREATH_FRAME_MS
            if (nextFrameAtMs <= nowMs) {
                val skippedFrames =
                    (nowMs - nextFrameAtMs) / STA_BUTTON_BREATH_FRAME_MS + 1L
                nextFrameAtMs += skippedFrames * STA_BUTTON_BREATH_FRAME_MS
            }
            delay((nextFrameAtMs - SystemClock.uptimeMillis()).coerceAtLeast(1L))
        }
    }
    val staButtonPalette = remember(
        buttonSkin,
        darkTheme,
        colors.accentBlue,
        colors.statusConnected,
    ) {
        staConnectButtonPalette(
            skin = buttonSkin,
            dark = darkTheme,
            defaultConnecting = colors.accentBlue,
            defaultConnected = colors.statusConnected,
        )
    }
    val staConnectButtonAccent by animateColorAsState(
        targetValue = if (staConnected) {
            staButtonPalette.connected
        } else {
            staButtonPalette.connecting
        },
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "staConnectButtonAccent",
    )
    val staConnectButtonState = staConnectButtonState(
        connected = staConnected,
        status = state.staConnectionStatus,
        promptCameraOk = state.staPromptCameraOk,
    )
    val staConnectButtonLabels = StaConnectButtonState.entries.map { buttonState ->
        stringResource(buttonState.labelRes)
    }
    val cardTypography = MaterialTheme.typography
    val staConnectButtonTextStyle = cardTypography.labelLarge.copy(
        fontWeight = FontWeight.SemiBold,
    )
    val connectionDensity = LocalDensity.current
    val connectionBodyLineHeight = cardTypography.bodySmall.lineHeight
    val textLineScale = with(connectionDensity) {
        connectionBodyLineHeight.toDp() / connectionBodyLineHeight.value.dp
    }
    val staConnectLabelHeight = with(connectionDensity) { staConnectButtonTextStyle.lineHeight.toDp() }
    val staConnectButtonHeight = maxOf(42.dp, staConnectLabelHeight + 16.dp)
    val wifiSettingsLabelHeight = with(connectionDensity) { cardTypography.labelSmall.lineHeight.toDp() }
    val wifiSettingsButtonHeight = maxOf(AppToolbarButtonHeight, wifiSettingsLabelHeight + 12.dp)
    val staFeedback = if (
        state.wirelessMode == WirelessMode.STA &&
        state.staConnectionStatus == StaConnectionStatus.FAILED
    ) {
        ConnectionCardFeedback(
            title = stringResource(R.string.connection_failed_short),
            body = state.staConnectionError ?: stringResource(R.string.sta_camera_not_found),
            accent = colors.statusError,
            copyable = true,
        )
    } else null
    LaunchedEffect(
        state.staConnectionStatus,
        state.staConnectionError,
        state.isConnectedToCamera,
        state.isStaConnection,
    ) {
        if (state.wirelessMode == WirelessMode.STA &&
            state.staConnectionStatus == StaConnectionStatus.FAILED
        ) {
            transferViewModel.resetStaConnectionHelpViewed()
        } else if (state.wirelessMode == WirelessMode.STA &&
            state.isConnectedToCamera &&
            state.isStaConnection
        ) {
            transferViewModel.markStaConnectionHelpViewed()
        }
    }
    // 识别传输方式后立即停止提示动画；具体动画在卡片图层内运行，避免每帧重组整个页面。
    val connectionAttentionActive = selectedConnection == null && !gpsState.enabled
    val gpsBlocksConnection = gpsState.enabled
    fun showGpsConnectionBlockedHint() {
        Toast.makeText(context, R.string.gps_close_before_connect, Toast.LENGTH_SHORT).show()
    }
    val soonDays = if (isPro) {
        val subExp = remember(isPro, licenseRefreshNonce) {
            LicenseManager.subExpiresAtSec()
        }
        if (subExp > 0L) subDaysLeft(subExp) else -1
    } else -1
    val renewalNotice: Pair<String, Boolean>? = when {   // (文案, 点了能不能续费)
        renewalNeeded -> stringResource(R.string.renewal_needed) to false
        shouldShowSubscriptionExpiryNotice(isPro, soonDays) ->
            pluralStringResource(R.plurals.sub_expiring_soon, soonDays, soonDays) to true
        else -> null
    }
    val configuration = LocalConfiguration.current
    val landscape = LocalAdaptiveLayoutMetrics.current.isLandscape
    val layoutOrientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
    val homeSideInsets = landscapeControlInsets(layoutOrientation)
    val connectionInsets = if (landscape) {
        homeSideInsets.union(windowControlDisplayInsets().only(WindowInsetsSides.Top))
    } else {
        portraitSystemBarInsets(isLandscape = false)
    }
    Box(modifier = Modifier.fillMaxSize()) {
        // ---------- 连接内容区：顶部功能按钮仍由下面原有顶栏独立覆盖，本区只负责双卡 ----------
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(connectionInsets),
        ) {
            val metrics = LocalAdaptiveLayoutMetrics.current
            val navigationBottom = WindowInsets.navigationControls.asPaddingValues().calculateBottomPadding()
            val isEnglish = configuration.locales[0].language == "en"
            val cardSpacing = 12.dp
            val horizontalPadding = when {
                landscape -> 0.dp
                maxWidth < 360.dp -> 14.dp
                else -> 20.dp
            }
            val regularRowWidth = minOf(maxWidth - horizontalPadding * 2, metrics.connectionCardsMaxWidth)
            val regularCardHeight = connectionCardHeight(
                maxHeight, (regularRowWidth - cardSpacing) / 2, maxHeight, compactLandscape = false,
                textLineScale = textLineScale,
            )
            // 只有横屏且短边/可用高度不足（手机横屏、矮分屏）时，才把照片效果按钮移到右下角；
            // 平板横屏等短边 >= 500dp 且纵向空间充裕的窗口，保持常规居中双卡 + 底部横向按钮。
            val sideEffectsEntry = metrics.isLandscape &&
                (metrics.isCompactHeightLandscape ||
                    maxHeight - navigationBottom < regularCardHeight + 56.dp + 62.dp + 16.dp)
            val sideEffectsButtonWidth = if (isEnglish) 60.dp else 44.dp
            val sideEffectsButtonEndPadding = if (landscape) 0.dp else 16.dp
            val sideEffectsButtonBottomPadding = 14.dp
            val landscapeCardsMaxWidth = 480.dp
            // 宽屏手机横屏下，居中卡片左右均不与左上设置按钮或右下照片效果按钮重叠，
            // 可彻底释放顶部与底部空间给连接卡片与 GPS。
            val cardsClearCornerControls = sideEffectsEntry &&
                (maxWidth - landscapeCardsMaxWidth) / 2f >= sideEffectsButtonWidth + 32.dp
            val sideEntrySpace = if (sideEffectsEntry && !cardsClearCornerControls) {
                sideEffectsButtonWidth + sideEffectsButtonEndPadding + 12.dp
            } else {
                0.dp
            }
            val toolbarHeight = when {
                cardsClearCornerControls -> 10.dp
                sideEffectsEntry -> 44.dp + metrics.landscapeTopMargin
                else -> 56.dp + metrics.landscapeTopMargin
            }
            val bottomReserved = if (sideEffectsEntry) {
                maxOf(10.dp, navigationBottom)
            } else {
                62.dp + navigationBottom
            }
            val contentEnd = sideEntrySpace.takeIf { it > 0.dp } ?: horizontalPadding
            val maxCardsWidth = if (sideEffectsEntry) landscapeCardsMaxWidth else metrics.connectionCardsMaxWidth
            val rowWidth = minOf(maxWidth - horizontalPadding - contentEnd, maxCardsWidth)
            val availableCardHeight = maxHeight - toolbarHeight - bottomReserved
            val gpsSpacing = 10.dp
            // The GPS control is a standalone wheel (no extra card frame/padding).
            // Reserve its exact collapsed height so USB + GPS matches the Wi-Fi card.
            val gpsCollapsedHeight = 50.dp
            val cardHeight = connectionCardHeight(
                maxHeight, (rowWidth - cardSpacing) / 2, availableCardHeight, compactLandscape = sideEffectsEntry,
                textLineScale = textLineScale,
            )
            val usbCardHeight = (cardHeight - gpsSpacing - gpsCollapsedHeight).coerceAtLeast(0.dp)
            // Keep one proportional rule for every screen size; the available room itself
            // naturally shrinks on compact displays, so a separate compact branch is unnecessary.
            val spacerWeight = 0.28f
            val spacerRoom = (maxHeight - toolbarHeight - cardHeight - bottomReserved).coerceAtLeast(0.dp)
            val topSpacerHeight = if (sideEffectsEntry) {
                spacerRoom * 0.5f
            } else {
                spacerRoom * (spacerWeight / (spacerWeight + 1f))
            }
            // Lift the complete connection scene while leaving the bottom workspace entry in
            // place. Derive the lift from the same proportional spacer as the cards, so the
            // expanded GPS detail gets a little more lower breathing room without hard-coded
            // large/small-screen offsets.
            val connectionSceneLift = if (sideEffectsEntry) 0.dp else topSpacerHeight * 0.06f

            // The hint ends above the cards and takes no space in the connection layout.
            Box(
                modifier = Modifier.fillMaxWidth().height(toolbarHeight + topSpacerHeight - connectionSceneLift)
                    .padding(horizontal = horizontalPadding, vertical = 8.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                AnimatedVisibility(
                    visible = showNotificationHint,
                    enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.96f, animationSpec = tween(200)),
                    exit = fadeOut(tween(260)),
                ) {
                    GlassHintSurface {
                        Text(
                            text = stringResource(R.string.notification_permission_first_launch_hint),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = horizontalPadding,
                        end = contentEnd,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 给原有顶栏留空间；确认模式后卡片退场，仅模式图标飞向屏幕上方。
                Spacer(Modifier.height(toolbarHeight))
                // Keep the cards' top edge fixed when GPS details expand downward.
                Spacer(Modifier.height(topSpacerHeight))

                Row(
                    modifier = Modifier
                        .widthIn(max = maxCardsWidth)
                        .fillMaxWidth()
                        .offset(y = -connectionSceneLift)
                        .heightIn(min = cardHeight),
                    horizontalArrangement = Arrangement.spacedBy(cardSpacing)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = cardHeight)
                            .zIndex(if (selectedConnection == CameraConnectionType.WIFI) 0f else 2f),
                    ) {
                        ConnectionMethodCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(usbCardHeight),
                            modeIcon = { tint, iconModifier ->
                                ClassicUsbIcon(tint = tint, modifier = iconModifier)
                            },
                            title = stringResource(R.string.connection_usb),
                            accent = colors.accentOrange,
                            materialSeed = USB_CARD_BADGE_TEXTURE_SEED,
                            steps = listOf(
                                stringResource(R.string.usb_step_power),
                                stringResource(R.string.usb_step_cable)
                            ),
                            selected = selectedConnection == CameraConnectionType.USB,
                            success = celebrate && selectedConnection == CameraConnectionType.USB,
                            attentionActive = connectionAttentionActive,
                            attentionPhaseOffset = 0f,
                            selectionSceneProgress = selectionSceneProgress,
                            successEffectProgress = successEffectProgress,
                            error = usbError?.takeIf {
                                selectedConnection == CameraConnectionType.USB
                            },
                            onCopyError = copyConnectionError,
                            goldBurst = playPremiumConnectionCelebration,
                            dimmed = gpsBlocksConnection,
                            onCardClick = if (gpsBlocksConnection) ::showGpsConnectionBlockedHint else null,
                        )
                        Spacer(Modifier.height(gpsSpacing))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    // GPS is part of the left connection scene; leave with the
                                    // cards on successful hand-off instead of lingering under
                                    // the outgoing hero animation.
                                    val exitProgress = if (selectedConnection != null) {
                                        selectionSceneProgress().coerceIn(0f, 1f)
                                    } else {
                                        0f
                                    }
                                    alpha = 1f - exitProgress
                                    translationY = exitProgress * 8.dp.toPx()
                                    val scale = 1f - exitProgress * 0.03f
                                    scaleX = scale
                                    scaleY = scale
                                },
                        ) {
                            GpsConnectionControl(
                                hapticsEnabled = transferState.hapticsEnabled,
                                onDiagnosticsCopied = { showConnectionNotice(R.string.gps_diagnostics_copied) },
                                modifier = Modifier.fillMaxWidth(),
                                onHelpRequested = { gpsHelpPopupAnchor = it },
                            )
                        }
                    }

                    ConnectionMethodCard(
                        modifier = Modifier
                            .weight(1f)
                            .height(cardHeight),
                        modeIcon = { tint, iconModifier ->
                            Icon(
                                imageVector = Icons.Default.Wifi,
                                contentDescription = null,
                                tint = tint,
                                modifier = iconModifier
                            )
                        },
                        title = stringResource(R.string.connection_wifi),
                        accent = colors.accentBlue,
                        materialSeed = WIFI_CARD_BADGE_TEXTURE_SEED,
                        steps = when (state.wirelessMode) {
                            WirelessMode.AP -> listOf(
                                stringResource(R.string.step_camera_wifi),
                                stringResource(R.string.step_phone_wifi),
                            )
                            WirelessMode.STA -> listOf(
                                stringResource(R.string.sta_step_phone_hotspot),
                                stringResource(R.string.sta_step_connect_camera),
                            )
                        },
                        modeSelector = {
                            WifiModeTabs(
                                selectedMode = state.wirelessMode,
                                enabled = !connected &&
                                    state.connectionType != CameraConnectionType.USB &&
                                    !gpsBlocksConnection,
                                onSelectAp = {
                                    tipsPopupAnchor = null
                                    viewModel.selectApMode()
                                },
                                onSelectSta = {
                                    tipsPopupAnchor = null
                                    viewModel.selectStaMode()
                                },
                            )
                        },
                        selected = selectedConnection == CameraConnectionType.WIFI,
                        success = celebrate && selectedConnection == CameraConnectionType.WIFI,
                        attentionActive = connectionAttentionActive,
                        attentionPhaseOffset = 0.5f,
                        selectionSceneProgress = selectionSceneProgress,
                        successEffectProgress = successEffectProgress,
                        goldBurst = playPremiumConnectionCelebration,
                        dimmed = gpsBlocksConnection,
                        onCardClick = if (gpsBlocksConnection) ::showGpsConnectionBlockedHint else null,
                        feedback = if (state.wirelessMode == WirelessMode.AP) {
                            wifiFeedback
                        } else {
                            staFeedback
                        },
                        feedbackFollowsModeSelector = true,
                        onCopyError = copyConnectionError,
                        footer = {
                            if (state.wirelessMode == WirelessMode.AP) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TipLightbulbButton(
                                        onClick = {
                                            transferViewModel.markApConnectionHelpViewed()
                                            tipsPopupAnchor = liveTipsButtonBounds.value
                                        },
                                        contentDescription = stringResource(R.string.tip_title),
                                        attention = !transferState.apConnectionHelpViewed,
                                        modifier = Modifier
                                            .size(36.dp)
                                            .onGloballyPositioned {
                                                liveTipsButtonBounds.value = it.boundsInRoot()
                                            },
                                    )
                                    GlassButton(
                                        onClick = {
                                            try {
                                                context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                                            } catch (_: Exception) {}
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        enabled = !gpsBlocksConnection,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        textureSeed = WIFI_SETTINGS_BUTTON_TEXTURE_SEED,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(wifiSettingsButtonHeight)
                                    ) {
                                        Text(
                                            stringResource(R.string.open_wifi_settings),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = wifiSettingsTextColor,
                                            maxLines = 1,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TipLightbulbButton(
                                        onClick = {
                                            transferViewModel.markStaConnectionHelpViewed()
                                            tipsPopupAnchor = liveTipsButtonBounds.value
                                        },
                                        contentDescription = stringResource(R.string.tip_sta_title),
                                        attention = !transferState.staConnectionHelpViewed,
                                        modifier = Modifier
                                            .size(34.dp)
                                            .onGloballyPositioned {
                                                liveTipsButtonBounds.value = it.boundsInRoot()
                                            },
                                    )
                                    GlassButton(
                                        onClick = { showStaResetDialog = true },
                                        enabled = !connected && !gpsBlocksConnection,
                                        shape = RoundedCornerShape(11.dp),
                                        contentPadding = PaddingValues(8.dp),
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.LinkOff,
                                            contentDescription = stringResource(
                                                R.string.sta_reset_pairing,
                                            ),
                                            tint = staResetIconColor,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    GlassButton(
                                        onClick = {
                                            viewModel.cancelStaDiscovery()
                                            openHotspotSettings(context)
                                        },
                                        enabled = !connected && !gpsBlocksConnection,
                                        shape = RoundedCornerShape(11.dp),
                                        contentPadding = PaddingValues(8.dp),
                                        modifier = Modifier
                                            .size(34.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Settings,
                                            contentDescription = stringResource(
                                                R.string.sta_hotspot_settings_short,
                                            ),
                                            tint = colors.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                GlassButton(
                                    onClick = {
                                        if (staBusy) {
                                            viewModel.cancelStaDiscovery()
                                        } else {
                                            haptics.tick()
                                            viewModel.discoverStaCamera()
                                        }
                                    },
                                    enabled = !connected && !gpsBlocksConnection,
                                    disabledAlpha = if (staConnected) 1f else 0.45f,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(0.dp),
                                    textureSeed = WIFI_SETTINGS_BUTTON_TEXTURE_SEED,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(staConnectButtonHeight),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .drawBehind {
                                                if (staConnectButtonHighlighted) {
                                                    // Read the clock-backed state in the drawing
                                                    // phase so breathing redraws only this button,
                                                    // rather than recomposing the connection page.
                                                    val breath = staConnectButtonBreath.floatValue
                                                    val radius = 14.dp.toPx()
                                                    val fillAlpha = with(staButtonPalette) {
                                                        restFillAlpha +
                                                            (peakFillAlpha - restFillAlpha) * breath
                                                    }
                                                    val edgeAlpha = with(staButtonPalette) {
                                                        restEdgeAlpha +
                                                            (peakEdgeAlpha - restEdgeAlpha) * breath
                                                    }
                                                    val edgeWidth = with(staButtonPalette) {
                                                        restEdgeWidthDp +
                                                            (peakEdgeWidthDp - restEdgeWidthDp) * breath
                                                    }
                                                    val glowAlpha = edgeAlpha *
                                                        (0.16f + breath * 0.12f)
                                                    val glowWidth = 4.5f + breath * 3f
                                                    drawRoundRect(
                                                        color = staConnectButtonAccent.copy(
                                                            alpha = fillAlpha,
                                                        ),
                                                        cornerRadius = CornerRadius(radius, radius),
                                                    )
                                                    drawRoundRect(
                                                        color = staConnectButtonAccent.copy(
                                                            alpha = glowAlpha,
                                                        ),
                                                        cornerRadius = CornerRadius(radius, radius),
                                                        style = Stroke(
                                                            width = glowWidth.dp.toPx(),
                                                        ),
                                                    )
                                                    drawRoundRect(
                                                        color = staConnectButtonAccent.copy(
                                                            alpha = edgeAlpha,
                                                        ),
                                                        cornerRadius = CornerRadius(radius, radius),
                                                        style = Stroke(
                                                            width = edgeWidth.dp.toPx(),
                                                        ),
                                                    )
                                                }
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        AnimatedContent(
                                            targetState = staConnectButtonState,
                                            transitionSpec = {
                                                // Connection progresses down the enum, so the old
                                                // label rolls out above and the next detent rises
                                                // from below. Cancellation/failure reverses the
                                                // motion back to the idle action.
                                                buttonStateTextTransition(
                                                    forward = targetState.ordinal >= initialState.ordinal,
                                                )
                                            },
                                            contentAlignment = Alignment.Center,
                                            label = "staConnectButtonText",
                                            modifier = Modifier
                                                .align(Alignment.Center)
                                                .fillMaxWidth(),
                                        ) { buttonState ->
                                            Text(
                                                text = staConnectButtonLabels[buttonState.ordinal],
                                                style = staConnectButtonTextStyle,
                                                color = staConnectTextColor,
                                                maxLines = 1,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    )
                }

                if (!sideEffectsEntry) {
                    Spacer(Modifier.weight(1f))

                    // 工作台在空间关系上位于连接页下方，入口贴近屏幕底部提示下滑方向。
                    GlassButton(
                        onClick = onOpenLocalPhotoEffects,
                        enabled = localPhotoEffectsEnabled,
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                        modifier = Modifier.height(44.dp),
                    ) {
                        Icon(
                            Icons.Default.PhotoFilter,
                            contentDescription = null,
                            tint = colors.accentBlue,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.local_photo_effects_entry),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onBackground,
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.height(18.dp + navigationBottom))
                }
            }

            if (sideEffectsEntry) {
                val photoEffectsLabel = stringResource(R.string.local_photo_effects_entry)
                val verticalCjkLabel = remember(photoEffectsLabel) {
                    if (photoEffectsLabel.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }) {
                        photoEffectsLabel.toCharArray().joinToString("\n")
                    } else {
                        null
                    }
                }
                GlassButton(
                    onClick = onOpenLocalPhotoEffects,
                    enabled = localPhotoEffectsEnabled,
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .windowInsetsPadding(WindowInsets.navigationControls.only(WindowInsetsSides.Bottom))
                        .padding(
                            end = sideEffectsButtonEndPadding,
                            bottom = sideEffectsButtonBottomPadding,
                        )
                        .width(sideEffectsButtonWidth),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            Icons.Default.PhotoFilter,
                            contentDescription = null,
                            tint = colors.accentBlue,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = verticalCjkLabel ?: photoEffectsLabel,
                            style = MaterialTheme.typography.labelMedium,
                            lineHeight = if (verticalCjkLabel != null) 15.sp else 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onBackground,
                            textAlign = TextAlign.Center,
                            maxLines = if (verticalCjkLabel != null) 6 else 3,
                        )
                        Spacer(Modifier.height(5.dp))
                        Icon(
                            Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        // ---------- 左上角 "Z传" 设置入口；右上角只保留必要的订阅续期提示。
        // 高级版购买、激活、已激活状态和常驻续费入口全部统一放进设置面板。 ----------
        val fireworks = rememberFireworksState()
        val topBarMetrics = LocalAdaptiveLayoutMetrics.current
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(homeSideInsets)
                .padding(
                    start = topBarMetrics.contentSideGutter,
                    end = topBarMetrics.contentSideGutter,
                    top = topBarMetrics.topBarTopPadding(6.dp),
                    bottom = 6.dp,
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassButton(
                onClick = { showSettings = true },
                shape = RoundedCornerShape(22.dp),
                // 与文件列表页的双 Z 标按钮完全同规格（顶栏统一 36dp 高，见彼处注释）。
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                // 钛合金主题使用品牌黄填充钢印；其余主题仍保留 ZMark 原本的前景色。
                materialContentColor = colors.accentYellow,
                modifier = Modifier
                    .height(AppToolbarButtonHeight)
                    .onGloballyPositioned { zAnchor = it.boundsInRoot() }
            ) {
                // 双 Z 标（原"Z传"文本，换成自绘的尼康 Z 系列标志更简洁）。
                ZMark(modifier = Modifier.height(20.dp))
            }
            DebugSimulatorButton(
                onClick = {
                    debugPremiumAnimationRequested = false
                    viewModel.connectDebugSimulator()
                },
                onLongClick = {
                    debugPremiumAnimationRequested = true
                    viewModel.connectDebugSimulator()
                },
            )
            Spacer(modifier = Modifier.weight(1f))
            renewalNotice?.let { (noticeText, renewable) ->
                RenewalNoticeTag(
                    text = noticeText,
                    renewable = renewable,
                    onClick = { showRenewInfo = true },
                )
            }
        }
        if (showRenewInfo) {
            RenewDialog(
                onDismiss = { showRenewInfo = false },
                onCelebrate = {
                    licenseRefreshNonce++
                    fireworks.launchCelebration()
                },
                onHoldCameraWifi = { viewModel.holdCameraWifi(it) }
            )
        }
        // 临期标签继续进入原有续费确认弹窗；设置页中的常驻续费入口保持独立。
        // ---------- 设置面板：从 "Z传" 按钮位置变形展开 ----------
        if (showSettings) {
            SettingsOverlay(
                viewModel = transferViewModel,
                showPhotoEffectsEntry = false,
                anchorBounds = zAnchor,
                onDismiss = { showSettings = false },
                onPlayFireworks = { fireworks.launch() },
                onCelebrateFireworks = { fireworks.launchCelebration() },
                onLicenseUpdated = { licenseRefreshNonce++ },
                onHoldCameraWifi = { viewModel.holdCameraWifi(it) },
                cameraConnectionType = state.connectionType,
                cameraConnected = connected,
                cameraIsStaMode = state.isStaConnection,
            )
        }

        // ---------- 小技巧气泡：从 tips 按钮变形弹出的毛玻璃内容框 ----------
        tipsPopupAnchor?.let { frozenAnchor ->
            TipsBubble(
                anchorBounds = frozenAnchor,
                wirelessMode = state.wirelessMode,
                onDismiss = { tipsPopupAnchor = null },
            )
        }
        gpsHelpPopupAnchor?.let { frozenAnchor ->
            GpsHelpBubble(
                anchorBounds = frozenAnchor,
                onDismiss = { gpsHelpPopupAnchor = null },
            )
        }
        AnimatedVisibility(
            visible = connectionNoticeSequence > 0,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationControlsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
        ) {
            BottomGlassHint(text = stringResource(connectionNotice))
        }

        if (showStaResetDialog) {
            ResetStaPairingDialog(
                pairedCameraCount = viewModel.pairedStaCameraCount(),
                pairedCameraModels = viewModel.pairedStaCameraModels(),
                onConfirm = {
                    showStaResetDialog = false
                    viewModel.resetStaPairing()
                },
                onDismiss = { showStaResetDialog = false },
            )
        }

        // ---------- 高级版烟花彩蛋：放在最上层（含设置面板之上），不拦截触摸，播完自行移除 ----------
        FireworksOverlay(
            state = fireworks,
            hapticsEnabled = transferState.hapticsEnabled,
        )
    }
}

private const val CONNECTION_ATTENTION_MS = 2_400
private const val WIFI_PROBING_FEEDBACK_DELAY_MS = 350L
private const val USB_CARD_BADGE_TEXTURE_SEED = 0x554253
private const val WIFI_CARD_BADGE_TEXTURE_SEED = 0x57494649

internal fun openHotspotSettings(context: android.content.Context) {
    val candidates = listOf(
        // AOSP's hotspot detail action deliberately uses the Settings package namespace
        // ("com.android.settings"), not the public "android.settings" namespace.  The old
        // spelling did not resolve on stock-compatible ROMs, so the code always fell through
        // to the broader tethering page and made the user tap "Personal hotspot" once more.
        Intent("com.android.settings.WIFI_TETHER_SETTINGS"),
        // Some OEMs remove the action filter but retain the stock exported activity.
        Intent().setClassName(
            "com.android.settings",
            "com.android.settings.Settings\$WifiTetherSettingsActivity",
        ),
        // Keep the non-standard spelling as an OEM compatibility fallback only.
        Intent("android.settings.WIFI_TETHER_SETTINGS"),
        Intent("android.settings.TETHER_SETTINGS"),
        Intent(Settings.ACTION_WIRELESS_SETTINGS),
    )
    // A resolvable OEM activity can still reject a third-party launch. Try the next candidate
    // instead of selecting once and silently doing nothing after SecurityException.
    candidates.firstOrNull { candidate ->
        candidate.resolveActivity(context.packageManager) != null &&
            runCatching { context.startActivity(candidate) }.isSuccess
    }
}

/**
 * 物理链路只是候选证据。无线模式必须等真实相机会话建立后才能进入 hero 场景；
 * 有线部分保留既有的“检测到设备即选中”交互。
 */
internal fun homeSelectedConnection(
    connected: Boolean,
    connectionType: CameraConnectionType?
): CameraConnectionType? = when {
    connectionType == CameraConnectionType.USB -> CameraConnectionType.USB
    connected && connectionType == CameraConnectionType.WIFI -> CameraConnectionType.WIFI
    else -> null
}

internal fun shouldShowWifiConnectionFeedback(
    connectionType: CameraConnectionType?
): Boolean = connectionType != CameraConnectionType.USB

internal fun shouldShowCameraHotspotFeedback(
    connectionType: CameraConnectionType?,
    isStaConnection: Boolean = false,
    staStatus: StaConnectionStatus = StaConnectionStatus.IDLE,
    wirelessMode: WirelessMode = WirelessMode.AP,
): Boolean = shouldShowWifiConnectionFeedback(connectionType) &&
    wirelessMode == WirelessMode.AP && !isStaConnection &&
    staStatus == StaConnectionStatus.IDLE

private data class ConnectionCardFeedback(
    val title: String,
    val body: String?,
    val accent: Color,
    val busy: Boolean = false,
    val copyable: Boolean = false,
)

internal enum class StaConnectButtonState(val labelRes: Int) {
    IDLE(R.string.sta_connect_action),
    SEARCHING(R.string.sta_status_searching),
    PAIRING(R.string.sta_status_pairing),
    PRESS_OK(R.string.sta_status_press_ok),
    CONNECTING(R.string.sta_status_connecting),
    CONNECTED(R.string.sta_status_connected),
}

/** Label only. Pairing status stays unchanged; the OK reminder appears after the result ACK. */
internal fun staConnectButtonState(
    connected: Boolean,
    status: StaConnectionStatus,
    promptCameraOk: Boolean,
): StaConnectButtonState = when {
    connected -> StaConnectButtonState.CONNECTED
    status == StaConnectionStatus.DISCOVERING -> StaConnectButtonState.SEARCHING
    status == StaConnectionStatus.PAIRING && promptCameraOk -> StaConnectButtonState.PRESS_OK
    status == StaConnectionStatus.PAIRING -> StaConnectButtonState.PAIRING
    status == StaConnectionStatus.CONNECTING -> StaConnectButtonState.CONNECTING
    else -> StaConnectButtonState.IDLE
}

@Composable
private fun WifiModeTabs(
    selectedMode: WirelessMode,
    enabled: Boolean,
    onSelectAp: () -> Unit,
    onSelectSta: () -> Unit,
) {
    val colors = AppTheme.colors
    val containerShape = remember { RoundedCornerShape(10.dp) }
    val labelHeight = with(LocalDensity.current) { MaterialTheme.typography.labelSmall.lineHeight.toDp() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(maxOf(30.dp, labelHeight + 12.dp))
            .clip(containerShape)
            .background(colors.onBackground.copy(alpha = 0.055f))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf(
            WirelessMode.STA to onSelectSta,
            WirelessMode.AP to onSelectAp,
        ).forEach { (mode, onClick) ->
            val selected = selectedMode == mode
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (selected) colors.accentBlue.copy(alpha = 0.16f)
                        else Color.Transparent,
                    )
                    .clickable(enabled = enabled && !selected, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = mode.name,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) colors.accentBlue else colors.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * 每轮只有一个峰值：缓入吸气、柔和呼气、短暂停顿；另一张卡错开半拍。
 * 五次平滑插值让起止速度都归零，避免线性缩放的机械感和峰值处的顿挫。
 */
private fun connectionAttention(phase: Float): Float {
    fun smootherStep(value: Float): Float {
        val x = value.coerceIn(0f, 1f)
        return x * x * x * (x * (x * 6f - 15f) + 10f)
    }
    return when {
        phase < 0.38f -> smootherStep(phase / 0.38f)
        phase < 0.82f -> 1f - smootherStep((phase - 0.38f) / 0.44f)
        else -> 0f
    }
}

@Composable
private fun ConnectionMethodCard(
    modifier: Modifier,
    modeIcon: @Composable (Color, Modifier) -> Unit,
    title: String,
    accent: Color,
    materialSeed: Int,
    steps: List<String>,
    modeSelector: (@Composable () -> Unit)? = null,
    selected: Boolean,
    success: Boolean,
    attentionActive: Boolean,
    attentionPhaseOffset: Float,
    selectionSceneProgress: () -> Float,
    successEffectProgress: () -> Float,
    error: String? = null,
    goldBurst: Boolean = false,
    feedback: ConnectionCardFeedback? = null,
    feedbackFollowsModeSelector: Boolean = false,
    onCopyError: (String) -> Unit,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    dimmed: Boolean = false,
    onCardClick: (() -> Unit)? = null,
) {
    val colors = AppTheme.colors
    val shape = remember { RoundedCornerShape(24.dp) }
    val badgeShape = remember { RoundedCornerShape(13.dp) }
    val view = LocalView.current
    // 这是连接页最基本的状态提示，不再依赖 Compose 的动画帧时钟。若某些 Android 16
    // 设备上该时钟停滞，InfiniteTransition 会始终留在首帧。用单调系统时间按约 120fps
    // 的固定时间表更新，只在未选定连接方式的短暂页面存活期运行。
    var attentionPhase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(attentionActive, attentionPhaseOffset) {
        if (!attentionActive) {
            return@LaunchedEffect
        }
        val startedAtMs = SystemClock.uptimeMillis()
        var nextFrameAtMs = startedAtMs
        while (isActive) {
            val nowMs = SystemClock.uptimeMillis()
            val elapsed = nowMs - startedAtMs
            attentionPhase = (
                (elapsed % CONNECTION_ATTENTION_MS).toFloat() / CONNECTION_ATTENTION_MS +
                    attentionPhaseOffset
                ).mod(1f)
            nextFrameAtMs += CONNECTION_ATTENTION_FRAME_MS
            if (nextFrameAtMs <= nowMs) {
                val skippedFrames =
                    (nowMs - nextFrameAtMs) / CONNECTION_ATTENTION_FRAME_MS + 1L
                nextFrameAtMs += skippedFrames * CONNECTION_ATTENTION_FRAME_MS
            }
            delay((nextFrameAtMs - SystemClock.uptimeMillis()).coerceAtLeast(1L))
        }
    }
    var iconCenterInRoot by remember { mutableStateOf<Offset?>(null) }
    var cardPressed by remember { mutableStateOf(false) }
    var pressDirection by remember { mutableStateOf(0f) }
    var footerHeightPx by remember { mutableIntStateOf(0) }
    val pressDeformation by animateFloatAsState(
        targetValue = if (cardPressed && !success) 1f else 0f,
        animationSpec = if (cardPressed && !success) {
            tween(70)
        } else {
            spring(dampingRatio = 0.42f, stiffness = 500f)
        },
        label = "connectionCardPress"
    )
    val probeProgress = animateFloatAsState(
        targetValue = if (feedback?.busy == true && !selected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 420f),
        label = "connectionProbeLift"
    )
    // 状态切换时让呼吸与卡片淡化一起收束，避免 GPS 开关导致两张卡瞬间跳回静态样式。
    val attentionIntensity by animateFloatAsState(
        targetValue = if (attentionActive) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "connectionAttentionIntensity",
    )
    val cardDimProgress by animateFloatAsState(
        targetValue = if (dimmed) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "connectionCardDimProgress",
    )

    fun eased(value: Float): Float {
        val x = value.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }
    // 场景进度只在图层阶段求值，避免动画状态把整张卡片带入逐帧重组。
    fun cardExitProgress(): Float {
        val scene = eased(selectionSceneProgress())
        // 失败时让胜出卡恢复，继续承载错误信息；正常流程中两张卡一起退场。
        return if (selected && error != null) 0f else scene
    }
    fun heroProgress(): Float = if (selected && error == null) {
        eased(selectionSceneProgress())
    } else {
        0f
    }
    // 用真实屏幕坐标定位飞出终点：横向严格居中，纵向落在屏幕上三分之一处。
    val targetCenterX = view.width / 2f
    val targetCenterY = view.height / 3f
    val heroTravelX = iconCenterInRoot?.let { targetCenterX - it.x } ?: 0f
    val heroTravelY = iconCenterInRoot?.let { targetCenterY - it.y } ?: 0f

    Box(
        modifier = modifier
            .zIndex(if (selected) 3f else 0f)
            // 呼吸和按压放在共同父层：玻璃卡、文字、按钮、模式图标始终同步形变。
            .graphicsLayer {
                val attention = connectionAttention(attentionPhase) * attentionIntensity
                val breathingScale = 1f + attention * 0.04f
                val deformation = pressDeformation
                scaleX = breathingScale * (1f + deformation * 0.012f)
                scaleY = breathingScale * (1f - deformation * 0.024f)
                rotationZ = pressDirection * deformation * 1.15f
                translationX = pressDirection * deformation * 1.5.dp.toPx()
            }
    ) {
        ConnectionCardSurface(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (onCardClick != null) {
                        Modifier.clickable(onClick = onCardClick)
                    } else {
                        Modifier
                    },
                )
                .graphicsLayer {
                    val exitProgress = cardExitProgress()
                    val exitScale = 1f - exitProgress * 0.045f
                    scaleX = exitScale
                    scaleY = exitScale
                    translationY = exitProgress * 8.dp.toPx()
                    alpha = 1f - exitProgress
                },
            shape = shape,
            tint = when {
                error != null -> colors.statusError.copy(alpha = 0.055f)
                feedback != null && !feedback.busy ->
                    feedback.accent.copy(alpha = 0.045f)
                attentionActive -> accent.copy(alpha = 0.018f)
                else -> Color.Transparent
            }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .connectionCardMaterialFrame(shape),
            ) {
                // 空白区负责卡片形变；前景按钮拥有独立手势，不与卡片反馈竞争。
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(success, footerHeightPx) {
                            if (success) return@pointerInput
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val footerTop = size.height - footerHeightPx - 16.dp.toPx()
                                if (footerHeightPx > 0 && down.position.y >= footerTop) {
                                    return@awaitEachGesture
                                }
                                pressDirection = if (size.width == 0) 0f else {
                                    ((down.position.x / size.width) * 2f - 1f)
                                        .coerceIn(-1f, 1f)
                                }
                                cardPressed = true
                                var pressed = true
                                while (pressed) {
                                    val event = awaitPointerEvent(PointerEventPass.Final)
                                    pressed = event.changes.any {
                                        it.id == down.id && it.pressed
                                    }
                                }
                                cardPressed = false
                            }
                        }
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp, vertical = 16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // 图标由下方独立图层绘制，这里只保留原始排版占位。
                        Spacer(Modifier.size(42.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.height(if (modeSelector == null) 20.dp else 10.dp))
                    modeSelector?.let {
                        it()
                        Spacer(Modifier.height(12.dp))
                    }
                    if (feedbackFollowsModeSelector && footer != null) {
                        // 状态切换只在正文槽内淡变，按钮始终占用独立的底部空间。
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .clipToBounds(),
                        ) {
                            AnimatedContent(
                                targetState = feedback,
                                transitionSpec = {
                                    fadeIn(
                                        tween(
                                            durationMillis = 220,
                                            delayMillis = 50,
                                            easing = LinearOutSlowInEasing,
                                        ),
                                    ) togetherWith fadeOut(
                                        tween(
                                            durationMillis = 130,
                                            easing = FastOutLinearInEasing,
                                        ),
                                    )
                                },
                                contentAlignment = Alignment.TopStart,
                                label = "wifiConnectionCardStatus",
                                // Fill the reserved slot so AnimatedContent never animates its
                                // own measured height while the two text layouts cross-fade.
                                modifier = Modifier.fillMaxSize(),
                            ) { animatedFeedback ->
                                if (animatedFeedback == null) {
                                    ConnectionSteps(steps, accent)
                                } else {
                                    ConnectionCardFeedbackContent(
                                        feedback = animatedFeedback,
                                        verticalPadding = 5.dp,
                                        onCopyError = onCopyError,
                                    )
                                }
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { footerHeightPx = it.height },
                            content = footer,
                        )
                    } else {
                        if (error == null) {
                            ConnectionSteps(steps, accent)
                        }

                        AnimatedContent(
                            targetState = feedback,
                            transitionSpec = {
                                when {
                                    initialState == null && targetState != null ->
                                        (
                                            fadeIn(
                                                animationSpec = tween(
                                                    durationMillis = 220,
                                                    delayMillis = 35,
                                                    easing = FastOutSlowInEasing
                                                )
                                            ) + slideInVertically(
                                                animationSpec = tween(
                                                    durationMillis = 260,
                                                    easing = FastOutSlowInEasing
                                                ),
                                                initialOffsetY = { it / 4 }
                                            )
                                        ) togetherWith fadeOut(tween(90))

                                    initialState != null && targetState == null ->
                                        fadeIn(tween(90)) togetherWith (
                                            fadeOut(tween(150)) + slideOutVertically(
                                                animationSpec = tween(
                                                    durationMillis = 180,
                                                    easing = FastOutSlowInEasing
                                                ),
                                                targetOffsetY = { it / 8 }
                                            )
                                        )

                                    else ->
                                        fadeIn(
                                            tween(
                                                durationMillis = 180,
                                                easing = FastOutSlowInEasing
                                            )
                                        ) togetherWith fadeOut(tween(120))
                                }
                            },
                            label = "connectionCardFeedback"
                        ) { animatedFeedback ->
                            if (animatedFeedback != null) {
                                ConnectionCardFeedbackContent(
                                    feedback = animatedFeedback,
                                    topSpacing = 12.dp,
                                    onCopyError = onCopyError,
                                )
                            }
                        }

                        if (error != null) {
                            ConnectionCardFeedbackContent(
                                feedback = ConnectionCardFeedback(
                                    title = stringResource(R.string.connection_failed_short),
                                    body = error,
                                    accent = colors.statusError,
                                    copyable = true,
                                ),
                                onCopyError = onCopyError,
                            )
                        }

                        Spacer(Modifier.weight(1f))
                        if (footer != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onSizeChanged { footerHeightPx = it.height },
                                content = footer,
                            )
                        }
                    }
                }

            }
        }

        // 42dp 飞行容器保持原本卡片内的精确位置；成功效果用 requiredSize 从该中心
        // 向外溢出，不让 220dp 动画画布及负偏移参与卡片布局。
        Box(
            modifier = Modifier
                .offset(x = 14.dp, y = 16.dp)
                .size(42.dp)
                .zIndex(4f)
                .onGloballyPositioned { coordinates ->
                    if (!selected || iconCenterInRoot == null) {
                        iconCenterInRoot = coordinates.boundsInRoot().center
                    }
                }
                .graphicsLayer {
                    val heroSceneProgress = heroProgress()
                    translationX = heroTravelX * heroSceneProgress
                    translationY = heroTravelY * heroSceneProgress -
                        kotlin.math.sin(heroSceneProgress * Math.PI.toFloat()) * 10.dp.toPx() -
                        probeProgress.value * 5.dp.toPx()
                }
        ) {
            val badgeAccent = if (success) colors.statusConnected else accent
            ConnectionModeBadge(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val heroSceneProgress = heroProgress()
                        val exitProgress = cardExitProgress()
                        val heroScale = (1f + heroSceneProgress * 1.12f) *
                            (1f + probeProgress.value * 0.04f)
                        scaleX = heroScale
                        scaleY = heroScale
                        alpha = if (selected) 1f else 1f - exitProgress
                    },
                shape = badgeShape,
                accentColor = badgeAccent,
                contentColor = accent,
                success = success,
                attentionActive = attentionActive,
                probeProgress = probeProgress,
                textureSeed = materialSeed,
                modeIcon = modeIcon,
            )

            ConnectionSuccessOverlay(
                success = success,
                goldBurst = goldBurst,
                progress = successEffectProgress,
                modifier = Modifier
                    .align(Alignment.Center)
                    .requiredSize(220.dp)
                    // 免费版双脉冲压到飞行图标后方；高级版保持原有前景光效层级。
                    .zIndex(if (goldBurst) 1f else -1f)
            )
        }

        // Do not dim the whole card with graphicsLayer alpha: that creates a rectangular
        // offscreen layer around the rounded card and some GPUs expose its four corners. A
        // shape-drawn scrim keeps the disabled cue inside the card while leaving its shadow
        // and rounded silhouette untouched.
        Box(
            modifier = Modifier
                .matchParentSize()
                .zIndex(5f)
                .background(
                    color = colors.background.copy(alpha = 0.28f * cardDimProgress),
                    shape = shape,
                ),
        )
    }
}

@Composable
private fun ConnectionCardFeedbackContent(
    feedback: ConnectionCardFeedback,
    onCopyError: (String) -> Unit,
    topSpacing: Dp = 0.dp,
    verticalPadding: Dp = 7.dp,
) {
    val colors = AppTheme.colors
    val scroll = remember(feedback) { ScrollState(0) }
    val copyLabel = stringResource(R.string.connection_copy_error)
    val errorInteraction = if (feedback.copyable) {
        Modifier.clickable(onClickLabel = copyLabel) {
            onCopyError(listOfNotNull(feedback.title, feedback.body).joinToString("\n"))
        }
    } else Modifier
    val scrollableError = if (feedback.copyable) {
        Modifier.drawWithContent {
            drawContent()
            val maximum = scroll.maxValue
            if (maximum > 0 && maximum != Int.MAX_VALUE && size.height > 0f) {
                val markWidth = 2.dp.toPx()
                val margin = 3.dp.toPx()
                val trackHeight = (size.height - 2f * margin).coerceAtLeast(0f)
                val markHeight = (trackHeight * size.height / (size.height + maximum))
                    .coerceIn(minOf(14.dp.toPx(), trackHeight), trackHeight)
                val markTop = margin + (trackHeight - markHeight) * scroll.value.toFloat() / maximum
                drawRoundRect(
                    color = feedback.accent.copy(alpha = .65f),
                    topLeft = Offset(size.width - markWidth - margin, markTop),
                    size = Size(markWidth, markHeight),
                    cornerRadius = CornerRadius(markWidth / 2f),
                )
            }
        }.verticalScroll(scroll)
    } else Modifier
    Column(
        modifier = Modifier.fillMaxWidth().then(scrollableError),
        horizontalAlignment = Alignment.Start,
    ) {
        if (topSpacing > 0.dp) {
            Spacer(Modifier.height(topSpacing))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(feedback.accent.copy(alpha = 0.10f))
                .then(errorInteraction)
                .padding(
                    horizontal = 9.dp,
                    vertical = verticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (feedback.busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = feedback.accent,
                    strokeWidth = 1.5.dp,
                )
                Spacer(Modifier.width(7.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = feedback.title,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = feedback.accent,
                        modifier = Modifier.weight(1f),
                        maxLines = if (feedback.copyable) Int.MAX_VALUE else 2,
                        overflow = if (feedback.copyable) TextOverflow.Clip else TextOverflow.Ellipsis,
                    )
                    if (feedback.copyable) {
                        Icon(Icons.Default.ContentCopy, null, tint = feedback.accent, modifier = Modifier.size(13.dp))
                    }
                }
                feedback.body?.let { body ->
                    Text(
                        text = body,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = if (feedback.copyable) Int.MAX_VALUE else 3,
                        overflow = if (feedback.copyable) TextOverflow.Clip else TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 连接页右上角的轻量订阅标签；仅临期状态可点击进入原有续费确认流程。 */
@Composable
private fun RenewalNoticeTag(
    text: String,
    renewable: Boolean,
    onClick: () -> Unit,
) {
    val colors = AppTheme.colors
    val shape = RoundedCornerShape(7.dp)
    Row(
        modifier = Modifier
            .widthIn(max = 240.dp)
            .height(26.dp)
            .clip(shape)
            .then(if (renewable) Modifier.clickable(onClick = onClick) else Modifier)
            .background(colors.accentOrange.copy(alpha = 0.12f), shape)
            .border(1.dp, colors.accentOrange.copy(alpha = 0.28f), shape)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.accentOrange,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 探测抬升只重组 42dp 图标底座，不再把整张连接卡拖进动画热路径。 */
@Composable
private fun ConnectionModeBadge(
    modifier: Modifier,
    shape: RoundedCornerShape,
    accentColor: Color,
    contentColor: Color,
    success: Boolean,
    attentionActive: Boolean,
    probeProgress: State<Float>,
    textureSeed: Int,
    modeIcon: @Composable (Color, Modifier) -> Unit,
) {
    val probe = probeProgress.value
    SkinMaterialBadge(
        modifier = modifier,
        shape = shape,
        accentColor = accentColor,
        contentColor = contentColor,
        emphasis = if (success) {
            1f
        } else {
            (if (attentionActive) 0.18f else 0.08f) + probe * 0.48f
        },
        textureSeed = textureSeed,
    ) { badgeContentColor ->
        modeIcon(
            badgeContentColor,
            Modifier
                .size(22.dp)
                .align(Alignment.Center)
        )
    }
}

@Composable
private fun ConnectionSteps(steps: List<String>, accent: Color) {
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        steps.forEachIndexed { index, text -> ConnectionStep(index + 1, text, accent) }
    }
}

@Composable
private fun ConnectionStep(index: Int, text: String, accent: Color) {
    val colors = AppTheme.colors
    val labelHeight = with(LocalDensity.current) { MaterialTheme.typography.labelSmall.lineHeight.toDp() }
    Row(
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .size(maxOf(21.dp, labelHeight + 5.dp))
                .alignByBaseline()
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = index.toString(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = accent
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = colors.onSurfaceVariant,
            modifier = Modifier
                .weight(1f)
                .alignByBaseline()
        )
    }
}

@Composable
private fun ConnectionSuccessOverlay(
    success: Boolean,
    goldBurst: Boolean,
    progress: () -> Float,
    modifier: Modifier = Modifier
) {
    val colors = AppTheme.colors
    if (!success) return

    Canvas(modifier = modifier) {
        val p = progress()
        if (!goldBurst) {
            drawFreeSuccessPulses(
                progress = p,
                color = colors.statusConnected,
            )
            return@Canvas
        }

        // Every premium layer reaches transparency before the scene hands off.
        if (p <= 0f || p >= 1f) return@Canvas
        val reveal = (p * 5f).coerceAtMost(1f)
        val fade = premiumConnectionEffectFade(p)
        drawPremiumSuccessEffect(p)

        repeat(2) { index ->
            val ringProgress = ((p - index * 0.14f) / 0.72f).coerceIn(0f, 1f)
            val ringScale = 0.72f + ringProgress * 1.72f
            drawCircle(
                color = colors.statusConnected.copy(
                    alpha = (1f - ringProgress) * 0.62f * reveal * fade,
                ),
                radius = (41.dp.toPx() - 0.75.dp.toPx()) * ringScale,
                style = Stroke(width = 1.5.dp.toPx() * ringScale),
            )
        }

        repeat(10) { index ->
            val angle = (index * 36f + if (index % 2 == 0) 7f else -5f) *
                (Math.PI.toFloat() / 180f)
            val distance = (48 + (index % 3) * 11).dp.toPx() * p
            drawCircle(
                color = (if (index % 2 == 0) {
                    Color(0xFFFFE082)
                } else {
                    Color(0xFFF0A93B)
                }).copy(alpha = reveal * (1f - p) * fade),
                radius = (if (index % 3 == 0) 3.dp else 2.dp).toPx(),
                center = Offset(
                    center.x + cos(angle) * distance,
                    center.y + sin(angle) * distance,
                ),
            )
        }

        // Expand outwards as the confirmation fades; never contract into a persistent badge.
        val coreScale = 0.82f + p * 0.28f
        val coreAlpha = (1f - p) * fade
        val coreRadius = 39.dp.toPx() * coreScale
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(colors.statusConnected.copy(alpha = 0.08f * coreAlpha * reveal), Color.Transparent),
                center = center, radius = coreRadius,
            ),
            radius = coreRadius,
        )
        drawCircle(
            color = colors.statusConnected.copy(alpha = 0.70f * coreAlpha * reveal),
            radius = (39.dp.toPx() - 0.75.dp.toPx()) * coreScale,
            style = Stroke(width = 1.5.dp.toPx() * coreScale),
        )
    }
}

/** 免费版成功反馈：从模式图标外缘依次发出两圈波纹，各自扩散后彻底消失。 */
private fun DrawScope.drawFreeSuccessPulses(progress: Float, color: Color) {
    val p = progress.coerceIn(0f, 1f)
    val startRadius = 42.dp.toPx()
    val endRadius = 102.dp.toPx()

    repeat(2) { index ->
        val ringProgress = freeConnectionPulseProgress(p, index)
        val visibility = freeConnectionPulseVisibility(ringProgress)
        if (visibility <= 0f) return@repeat

        val radius = startRadius + (endRadius - startRadius) * ringProgress
        val strength = if (index == 0) 1f else 0.84f
        // 每圈都由同半径的柔光与细环组成；柔光不单独移动，因此视觉上仍是两圈脉冲。
        drawCircle(
            color = color.copy(alpha = 0.12f * visibility * strength),
            radius = radius,
            style = Stroke(width = (5.2f - 2.2f * ringProgress).dp.toPx()),
        )
        drawCircle(
            color = color.copy(alpha = 0.68f * visibility * strength),
            radius = radius,
            style = Stroke(width = (1.9f - 0.8f * ringProgress).dp.toPx()),
        )
    }
}

private const val FREE_CONNECTION_PULSE_STAGGER = 0.14f
private const val FREE_CONNECTION_PULSE_SPAN = 0.82f

private const val STA_BUTTON_BREATH_DURATION_MS = 1_800L
private const val STA_BUTTON_BREATH_FRAME_MS = 8L

internal fun staButtonBreathProgress(elapsedMs: Long): Float {
    val phase = (
        elapsedMs.coerceAtLeast(0L) % STA_BUTTON_BREATH_DURATION_MS
    ).toFloat() / STA_BUTTON_BREATH_DURATION_MS
    return 0.5f - 0.5f * cos(phase * 2f * Math.PI.toFloat())
}

internal fun freeConnectionPulseProgress(progress: Float, index: Int): Float =
    (
        (progress.coerceIn(0f, 1f) - index.coerceIn(0, 1) * FREE_CONNECTION_PULSE_STAGGER) /
            FREE_CONNECTION_PULSE_SPAN
        ).coerceIn(0f, 1f)

internal fun freeConnectionPulseVisibility(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    if (p <= 0f || p >= 1f) return 0f
    val appear = (p / 0.10f).coerceIn(0f, 1f)
    return appear * (1f - p)
}

@Composable
private fun ResetStaPairingDialog(
    pairedCameraCount: Int,
    pairedCameraModels: List<String>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = AppTheme.colors
    val pairedCameraSummary = buildList {
        add(stringResource(R.string.sta_paired_camera_count, pairedCameraCount))
        addAll(pairedCameraModels)
    }.joinToString(" · ")
    AppDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = colors.glassSurfaceHeavy,
            border = BorderStroke(1.dp, colors.glassPanelBorder),
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = stringResource(R.string.sta_reset_pairing_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBackground,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.accentBlue.copy(alpha = 0.10f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoCamera,
                        contentDescription = null,
                        tint = colors.accentBlue,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = pairedCameraSummary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onBackground,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.sta_reset_pairing_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.align(Alignment.End),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = stringResource(R.string.cancel),
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = onConfirm,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.statusError),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(stringResource(R.string.sta_reset_pairing))
                    }
                }
            }
        }
    }
}

/**
 * 高级版专属成功层：暖金能量晕、旋转断续光环和星芒从同一模式图标中心展开。
 * 免费版不进入该分支，原有绿色双脉冲的外观和节奏保持不变。
 */
private fun DrawScope.drawPremiumSuccessEffect(progress: Float) {
    val gold = Color(0xFFFFD66B)
    val warmGold = Color(0xFFF0A93B)
    val p = progress.coerceIn(0f, 1f)
    val appear = (p / 0.16f).coerceIn(0f, 1f)
    val fade = premiumConnectionEffectFade(p)
    val visibility = appear * fade
    val center = this.center

    // 短促的暖金光晕先托起图标，不形成持续的大色块。
    val haloPulse = sin((p.coerceAtMost(0.72f) / 0.72f) * Math.PI.toFloat())
        .coerceAtLeast(0f)
    val innerRadius = size.minDimension * (0.16f + p * 0.16f)
    val outerRadius = size.minDimension * (0.24f + p * 0.12f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(gold.copy(alpha = 0.12f * haloPulse * fade), Color.Transparent),
            center = center, radius = innerRadius,
        ),
        radius = innerRadius,
        center = center
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(warmGold.copy(alpha = 0.07f * haloPulse * fade), Color.Transparent),
            center = center, radius = outerRadius,
        ),
        radius = outerRadius,
        center = center
    )

    // 三段旋转断续光环，比免费版完整绿色圆环更精致，也不会抢模式图标。
    rotate(degrees = -32f + p * 118f, pivot = center) {
        val orbitRadius = size.minDimension * (0.22f + p * 0.10f)
        val orbitTopLeft = Offset(center.x - orbitRadius, center.y - orbitRadius)
        val orbitSize = androidx.compose.ui.geometry.Size(orbitRadius * 2f, orbitRadius * 2f)
        repeat(3) { index ->
            drawArc(
                color = if (index == 1) gold.copy(alpha = 0.92f * visibility)
                else warmGold.copy(alpha = 0.72f * visibility),
                startAngle = index * 120f + 8f,
                sweepAngle = 54f,
                useCenter = false,
                topLeft = orbitTopLeft,
                size = orbitSize,
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }

    // 六枚星芒沿轻微旋转的轨迹展开；长短交错，让高级版具有可辨识的“签名”。
    repeat(6) { index ->
        val phase = ((p - index * 0.025f) / 0.78f).coerceIn(0f, 1f)
        val angle = index * 60f * (Math.PI.toFloat() / 180f) + phase * 0.28f
        val distance = size.minDimension * (0.19f + phase * 0.25f)
        val sparkleCenter = Offset(
            center.x + cos(angle) * distance,
            center.y + sin(angle) * distance
        )
        val sparkleFade = (phase * 5f).coerceAtMost(1f) * (1f - phase)
        val longArm = (if (index % 2 == 0) 7.dp else 5.dp).toPx() *
            (0.7f + sparkleFade * 0.6f)
        val shortArm = longArm * 0.42f
        val sparkleColor = if (index % 2 == 0) gold else Color.White
        val alpha = sparkleFade * 0.95f * fade
        drawLine(
            sparkleColor.copy(alpha = alpha),
            Offset(sparkleCenter.x, sparkleCenter.y - longArm),
            Offset(sparkleCenter.x, sparkleCenter.y + longArm),
            strokeWidth = 1.5.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            sparkleColor.copy(alpha = alpha),
            Offset(sparkleCenter.x - shortArm, sparkleCenter.y),
            Offset(sparkleCenter.x + shortArm, sparkleCenter.y),
            strokeWidth = 1.5.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

/** Smoothly settle every premium light layer to zero, without a minimum-opacity tail. */
internal fun premiumConnectionEffectFade(progress: Float): Float {
    val tail = ((progress - 0.62f) / 0.38f).coerceIn(0f, 1f)
    return 1f - tail * tail * (3f - 2f * tail)
}

internal fun connectionHeroProgress(elapsedMs: Long): Float =
    (elapsedMs.toFloat() / CONNECTION_HERO_DURATION_MS).coerceIn(0f, 1f)

internal fun connectionSuccessProgress(elapsedMs: Long): Float {
    val linearProgress = (
        (elapsedMs - CONNECT_CELEBRATE_DELAY_MS).toFloat() / CONNECTION_SUCCESS_DURATION_MS
        ).coerceIn(0f, 1f)
    return FastOutSlowInEasing.transform(linearProgress)
}

// 连接成功后的入场节奏：同一条约 120fps 时钟先驱动图标起飞，随后在图标中心播放
// 成功光效；完成后直接通知 MainScreen 跳转。相册扫描不等待这条时间线。
const val CONNECT_CELEBRATE_DELAY_MS = 500L
private val AP_FAILURE_STATUSES = setOf(
    WifiConnectionStatus.NOT_FOUND,
    WifiConnectionStatus.REFUSED,
    WifiConnectionStatus.FAILED,
)
private const val CONNECTION_ATTENTION_FRAME_MS = 8L
private const val CONNECTION_HERO_DURATION_MS = 620L
private const val CONNECTION_SUCCESS_DURATION_MS = 760L
private const val CONNECTION_CELEBRATION_TOTAL_MS =
    CONNECT_CELEBRATE_DELAY_MS + CONNECTION_SUCCESS_DURATION_MS
private const val CONNECTION_CELEBRATION_FRAME_MS = 8L
private const val WIFI_SETTINGS_BUTTON_TEXTURE_SEED = 0x1457A102

/** 布局热路径专用的非观察容器；更新坐标不触发 Compose 重组。 */
private class LayoutBoundsHolder(var value: Rect? = null)

/** 连接页 AP/STA 指引气泡；复用全局 [AnchorPopup]，内容全部走多语言资源。 */
@Composable
private fun TipsBubble(
    anchorBounds: Rect?,
    wirelessMode: WirelessMode,
    onDismiss: () -> Unit,
) {
    val colors = AppTheme.colors
    val density = LocalDensity.current
    val resources = LocalContext.current.resources
    val metrics = LocalAdaptiveLayoutMetrics.current
    val isSta = wirelessMode == WirelessMode.STA
    val portraitSta = isSta && !metrics.isLandscape
    val anchoredPanelTop = anchorBounds?.let {
        with(density) { it.bottom.toDp() } + 24.dp
    } ?: 156.dp
    val panelTop = if (isSta) metrics.topBarTopPadding() else anchoredPanelTop
    val panelAlignment = if (portraitSta) {
        val preferredOffset = with(density) { (anchoredPanelTop - 144.dp - panelTop).roundToPx() }
        Alignment { size, space, _ ->
            // Keep the anchor-relative placement when the guide fits, and shift it up as needed.
            IntOffset(0, preferredOffset.coerceIn(0, (space.height - size.height).coerceAtLeast(0)))
        }
    } else {
        Alignment.TopStart
    }
    val title = stringResource(
        if (isSta) R.string.tip_sta_title else R.string.tip_title,
    )
    val subtitle = if (isSta) stringResource(R.string.tip_sta_no_mobile_data) else null
    val quickEnableTip = TipBubbleItem(
        label = stringResource(R.string.tip_sta_quick_start),
        labelColor = colors.accentOrange,
        text = resources.getText(R.string.tip_sta_quick_enable),
        emphasized = true,
    )
    val items = if (!isSta) {
        listOf(quickEnableTip)
    } else {
        listOf(
            StaFirstConnectionTip(),
            quickEnableTip,
            TipBubbleItem(
                label = stringResource(R.string.tip_sta_reset_title),
                labelColor = colors.accentOrange,
                text = resources.getText(R.string.tip_sta_reset_message),
                emphasized = true,
                inlineIcon = TipBubbleInlineIcon(
                    icon = Icons.Default.LinkOff,
                    description = stringResource(R.string.sta_reset_pairing),
                    tint = colors.accentOrange,
                ),
            ),
        )
    }
    AnchorPopup(
        // A rotation reflows the STA guide but leaves the tapped button's bounds frozen.
        anchorBounds = if (isSta) null else anchorBounds,
        onDismiss = onDismiss,
        panelModifier = Modifier
            .windowInsetsPadding(landscapeControlInsets())
            .padding(start = 20.dp, end = 20.dp, top = panelTop, bottom = if (portraitSta) 8.dp else 0.dp)
            .navigationControlsPadding()
            .fillMaxWidth(),
        panelAlignment = panelAlignment,
        shape = RoundedCornerShape(18.dp),
        dim = false,
        gentleMotion = isSta,
    ) { _ ->
        TipBubbleContent(
            title = title,
            items = items,
            subtitle = subtitle,
            modifier = if (isSta) Modifier.fillMaxWidth().verticalScroll(rememberScrollState()) else Modifier,
        )
    }
}

@Composable
private fun StaFirstConnectionTip(): TipBubbleItem {
    val colors = AppTheme.colors
    val resources = LocalContext.current.resources
    val phone = Icons.Default.PhoneAndroid
    val camera = Icons.Default.PhotoCamera
    val steps = listOf(
        R.string.tip_sta_step_hotspot to phone,
        R.string.tip_sta_step_camera_profile to camera,
        R.string.tip_sta_step_camera_network to camera,
        R.string.tip_sta_step_camera_pairing to camera,
        R.string.tip_sta_step_app_connect to phone,
        R.string.tip_sta_step_camera_confirm to camera,
    ).mapIndexed { index, (text, device) ->
        TipBubbleItem(
            text = resources.getText(text),
            inlineIcon = TipBubbleInlineIcon(
                icon = device,
                description = resources.getString(
                    if (device == phone) R.string.gps_phone_label else R.string.gps_camera_label,
                ),
                stepNumber = index + 1,
            ),
        )
    }
    return steps.first().copy(
        label = stringResource(R.string.tip_sta_first_connection),
        labelColor = colors.accentOrange,
        emphasized = true,
        questionExplanation = stringResource(R.string.tip_sta_hotspot_help),
        questionSuffix = stringResource(R.string.tip_sta_network_alternative),
        followingSteps = steps.drop(1),
    )
}

/** GPS 后台保活提示气泡；由 GPS 说明卡右上角的灯泡按钮触发。 */
@Composable
private fun GpsHelpBubble(
    anchorBounds: Rect?,
    onDismiss: () -> Unit,
) {
    val colors = AppTheme.colors
    val density = LocalDensity.current
    val panelTop = anchorBounds?.let {
        with(density) { it.bottom.toDp() } + 8.dp
    } ?: 96.dp
    AnchorPopup(
        anchorBounds = anchorBounds,
        onDismiss = onDismiss,
        panelModifier = Modifier
            .windowInsetsPadding(landscapeControlInsets())
            .padding(start = 18.dp, end = 18.dp, top = panelTop)
            .widthIn(max = 244.dp),
        panelAlignment = Alignment.TopEnd,
        shape = RoundedCornerShape(18.dp),
        dim = false,
    ) { _ ->
        TipBubbleContent(
            title = stringResource(R.string.gps_detail_description),
            items = listOf(
                TipBubbleItem(
                    label = stringResource(R.string.gps_help_intro),
                    labelColor = colors.accentOrange,
                    text = "${stringResource(R.string.gps_help_battery)}\n" +
                        stringResource(R.string.gps_help_multitask),
                    emphasized = true,
                ),
                TipBubbleItem(
                    text = stringResource(R.string.gps_help_accuracy_note),
                ),
            ),
        )
    }
}
