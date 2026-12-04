package com.ztransfer.ui.screen

import com.ztransfer.ui.util.navigationControls
import com.ztransfer.ui.util.landscapeCutoutInsets
import com.ztransfer.ui.util.navigationControlsPadding
import com.ztransfer.ui.util.AppDialog
import com.ztransfer.effects.effectivePhotoEffectModules
import com.ztransfer.effects.PhotoEffectModule
import com.ztransfer.effects.showsPhotoEffect


import com.ztransfer.frame.supportsBackdropControls

import com.ztransfer.viewmodel.AutoTransferMode
import com.ztransfer.viewmodel.TransferStorageMode
import com.ztransfer.viewmodel.PhotoLoadingRange

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.content.Intent
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ztransfer.AppLocale
import com.ztransfer.BuildConfig
import com.ztransfer.R
import com.ztransfer.effects.FavoriteFrameWatermarkEffect
import com.ztransfer.effects.FavoritePhotoFilter
import com.ztransfer.effects.orderWithFavorites
import com.ztransfer.frame.PhotoFrameExporter
import com.ztransfer.frame.PhotoFrameMetadata
import com.ztransfer.frame.PhotoFrameBrandStyle
import com.ztransfer.frame.nextBrandStyle
import com.ztransfer.frame.MIN_PHOTO_FRAME_WIDTH_PERCENT
import com.ztransfer.frame.MAX_PHOTO_FRAME_WIDTH_PERCENT
import com.ztransfer.frame.PHOTO_FRAME_WIDTH_STEP
import com.ztransfer.frame.PhotoFrameMetadataSettings
import com.ztransfer.frame.PhotoFramePreset
import com.ztransfer.frame.PhotoFrameWatermark
import com.ztransfer.frame.PhotoFrameWatermarkColor
import com.ztransfer.frame.PhotoFrameWatermarkContent
import com.ztransfer.frame.PhotoFrameWatermarkEffect
import com.ztransfer.frame.PhotoFrameWatermarkFont
import com.ztransfer.frame.PhotoFrameWatermarkPosition
import com.ztransfer.frame.DEFAULT_PHOTO_FRAME_WATERMARK_TEXT
import com.ztransfer.frame.MAX_PHOTO_FRAME_WATERMARK_OPACITY_PERCENT
import com.ztransfer.frame.MAX_PHOTO_FRAME_WATERMARK_SIZE_PERCENT
import com.ztransfer.frame.MIN_PHOTO_FRAME_WATERMARK_OPACITY_PERCENT
import com.ztransfer.frame.MIN_PHOTO_FRAME_WATERMARK_SIZE_PERCENT
import com.ztransfer.frame.PHOTO_FRAME_DATE_PATTERNS
import com.ztransfer.frame.PHOTO_FRAME_TIME_PATTERNS
import com.ztransfer.frame.limitPhotoFrameWatermarkText
import com.ztransfer.frame.isPhotoPlacement
import com.ztransfer.frame.normalizeCaptureDateTime
import com.ztransfer.frame.defaultPhotoFrameMetadataSettings
import com.ztransfer.frame.photoFrameDatePatternExample
import com.ztransfer.frame.photoFrameTimePatternExample
import com.ztransfer.frame.resolvedPhotoFrameMetadataSettings
import com.ztransfer.frame.usesUniformPhotoFrameBorder
import com.ztransfer.grain.PhotoGrainSettings
import com.ztransfer.grain.PhotoGrainStyle
import com.ztransfer.grain.photoGrainSeed
import com.ztransfer.filter.PhotoFilterPreset
import com.ztransfer.filter.BuiltInPhotoFilters
import com.ztransfer.filter.PhotoFilterCategory
import com.ztransfer.filter.orderForCategory
import com.ztransfer.filter.PhotoFilterRenderer
import com.ztransfer.filter.photoFilterCatalogKey
import com.ztransfer.filter.PhotoFilterSelection
import com.ztransfer.filter.LutAdjustments
import com.ztransfer.effects.photoFilterAdjustmentsFor
import com.ztransfer.filter.normalizePhotoFilterIntensity
import com.ztransfer.filter.DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT
import com.ztransfer.license.LicenseManager
import com.ztransfer.protocol.CameraConnectionType
import com.ztransfer.update.AppUpdateManager
import com.ztransfer.ui.theme.*
import com.ztransfer.ui.util.PROGRESSIVE_HOLD_HAPTIC_DURATION_MS
import com.ztransfer.ui.util.rememberHaptics
import com.ztransfer.ui.util.LocalHapticsEnabled
import com.ztransfer.util.formatDegreesMinutesCoordinates
import com.ztransfer.util.formatDegreesMinutesLatitude
import com.ztransfer.util.formatDegreesMinutesLongitude
import com.ztransfer.viewmodel.TransferViewModel
import com.ztransfer.gps.GpsStatus
import com.ztransfer.gps.GpsDiagnostics
import com.ztransfer.gps.GpsPlaceLookupState
import com.ztransfer.gps.GpsPlaceLookupStatus
import com.ztransfer.gps.GpsUpdateFrequency
import com.ztransfer.gps.GpsViewModel
import com.ztransfer.gps.canSyncNow
import com.ztransfer.viewmodel.PhotoExif
import com.ztransfer.viewmodel.effectivePhotoFrameWatermark
import com.ztransfer.viewmodel.freeEditionPhotoFrameWatermark
import com.ztransfer.viewmodel.photoFrameWatermark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// 客服/购买 QQ 号（用户使用场景多为连着相机 Wi-Fi 无外网，只能靠复制号码离线联系）。
internal const val QQ_NUMBER = "953000922"
// 定价不在这里了:由服务端下发(LicenseManager.pricing),改价改服务器的 pricing.json 即可,
// 不用发版。兜底常量见 LicenseManager.FALLBACK_PRICE_FEN。

private enum class SettingsPage { MAIN, EFFECTS }

internal fun transferDirectoryNeedsAttention(
    requested: Boolean,
    isDirectorySet: Boolean,
): Boolean = requested && !isDirectorySet

/**
 * 轻量设置面板（全屏覆盖层，非系统 Dialog），从顶栏设置按钮变形弹出、关闭缩回按钮
 * （见 [AnchorPopup]）。内容按功能分为四块玻璃分区卡片：传输目录 / 照片列表 / 通用 / 界面，
 * 每块内部用细分隔线切分子项——区域清晰、留白克制，替代旧版一长条竖列。
 */
@Composable
fun SettingsOverlay(
    viewModel: TransferViewModel,
    showPhotoEffectsEntry: Boolean = true,
    effectPreviewSource: Bitmap? = null,
    effectPreviewSourceName: String = "",
    effectPreviewCameraManufacturer: String? = null,
    effectPreviewCameraModel: String? = null,
    effectPreviewExif: PhotoExif? = null,
    requestTransferDirectoryAttention: Boolean = false,
    onEffectPreviewRequested: () -> Unit = {},
    anchorBounds: Rect?,
    onDismiss: () -> Unit,
    // 已解锁时右上角徽标点击的回调（放烟花彩蛋）；由承载页提供其页面级 FireworksState。
    onPlayFireworks: () -> Unit = {},
    // 高级版解锁/续费成功时的连放庆祝烟花回调。
    onCelebrateFireworks: () -> Unit = onPlayFireworks,
    // 购买或续费成功后通知承载页刷新授权派生信息（例如连接页的临期标签）。
    onLicenseUpdated: () -> Unit = {},
    // 购买期间临时松开对相机 Wi-Fi 的占用（相机热点没外网，付款联不上）；由承载页接到 CameraViewModel。
    onHoldCameraWifi: (Boolean) -> Unit = {},
    cameraConnectionType: CameraConnectionType? = null,
    cameraConnected: Boolean = false,
    cameraIsStaMode: Boolean = false,
    // FHD 入口直接编辑全局效果；关闭后由承载的大图接续，不经过设置首页。
    effectsOnly: Boolean = false,
    effectPreviewInitialRotationQuarterTurns: Int = 0,
) {
    val state by viewModel.state.collectAsState()
    // 弹窗一出现就开始准备效果演示图；ViewModel 会按照片身份去重，重复打开不重复读取。
    LaunchedEffect(Unit) { onEffectPreviewRequested() }
    val colors = AppTheme.colors
    val isPro by LicenseManager.isPro.collectAsState()
    val haptics = rememberHaptics(state.hapticsEnabled)
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val effectPreviewMetadata = remember(
        effectPreviewCameraManufacturer,
        effectPreviewCameraModel,
        effectPreviewExif,
    ) {
        cameraEffectPreviewMetadata(
            manufacturer = effectPreviewCameraManufacturer,
            model = effectPreviewCameraModel,
            exif = effectPreviewExif,
        )
    }
    // 弹窗打开后锁定入口位置。按钮风格切换会让外部 GlassButton 更换实现并重新测量；
    // 若继续跟踪实时 anchor，面板会在用户眼前上下跳动，关闭动画的归宿也会漂移。
    val openingAnchorBounds = remember { anchorBounds }

    val directoryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        // 持久化授权在 setTransferDirUri 内统一处理，这里不重复申请。
        uri?.let { viewModel.setTransferDirUri(it) }
    }

    // try/catch 内不能调用 composable，回退文案先在组合期取出。
    val dirSetFallback = stringResource(R.string.dir_set)
    val dirText: String? = state.transferDirUri?.let { dir ->
        try {
            val uri = android.net.Uri.parse(dir)
            val docId = DocumentsContract.getTreeDocumentId(uri)
            if (docId.startsWith("primary:")) "/sdcard/${docId.removePrefix("primary:")}" else docId
        } catch (e: Exception) {
            dirSetFallback
        }
    }
    val directoryAttentionActive = transferDirectoryNeedsAttention(
        requested = requestTransferDirectoryAttention,
        isDirectorySet = dirText != null,
    )
    val directoryAttentionProgress = remember { Animatable(0f) }
    LaunchedEffect(directoryAttentionActive) {
        if (!directoryAttentionActive) {
            directoryAttentionProgress.snapTo(0f)
            return@LaunchedEffect
        }
        directoryAttentionProgress.snapTo(0.25f)
        repeat(2) {
            directoryAttentionProgress.animateTo(
                1f,
                tween(180, easing = FastOutSlowInEasing),
            )
            directoryAttentionProgress.animateTo(
                0.32f,
                tween(280, easing = FastOutSlowInEasing),
            )
        }
        directoryAttentionProgress.animateTo(
            0.55f,
            tween(220, easing = FastOutSlowInEasing),
        )
    }

    // 设置页顶部的"解锁高级版"徽标打开介绍对话框（免费/高级版对比 + 解锁按钮复制 QQ 号）。
    var showPro by remember { mutableStateOf(false) }
    // Debug 专用：长按"解锁高级版"（或已解锁时的"高级版"徽标）仅预览成功弹窗与庆祝动画，不改动授权状态。
    var showDebugPurchasePreview by remember { mutableStateOf(false) }
    // 订阅制高级版的续费入口与高级版徽标统一放在设置页顶部；永久版没有到期日，不显示。
    var showRenewInfo by remember { mutableStateOf(false) }
    val subscriptionExpiresAt = remember(isPro, showRenewInfo) {
        if (isPro) LicenseManager.subExpiresAtSec() else 0L
    }
    // 页脚"我要换机"打开的对话框（取激活码 + 换机后果告知）。
    var showSwitchDevice by remember { mutableStateOf(false) }
    var settingsPage by remember {
        mutableStateOf(if (effectsOnly) SettingsPage.EFFECTS else SettingsPage.MAIN)
    }
    var showMainSettingsInfo by remember { mutableStateOf(false) }
    var mainSettingsInfoAnchorBounds by remember { mutableStateOf<Rect?>(null) }
    var showPhotoEffectsInfo by remember { mutableStateOf(false) }
    var photoEffectsInfoAnchorBounds by remember { mutableStateOf<Rect?>(null) }
    val visibleModules = effectivePhotoEffectModules(state.transferPhotoEffectModules, isPro)
    var showModuleMenu by remember { mutableStateOf(false) }
    var moduleMenuAnchor by remember { mutableStateOf<Rect?>(null) }
    var expandedEffectsPreview by remember {
        mutableStateOf<ExpandedEffectsPreview?>(null)
    }
    var watermarkImageImporting by remember { mutableStateOf(false) }
    var frameDraftDecorationEnabled by remember { mutableStateOf(state.photoFrameEnabled) }
    var frameDraftBorderEnabled by remember {
        mutableStateOf(state.photoFrameEnabled && state.photoFrameBorderEnabled)
    }
    var frameDraftPreset by remember { mutableStateOf(state.photoFramePreset) }
    var watermarkDraft by remember {
        mutableStateOf(state.photoFrameWatermark.copy(
            enabled = state.photoFrameEnabled && state.photoFrameWatermark.enabled,
            text = state.photoFrameWatermark.displayText,
        ))
    }
    var filterDraftId by remember {
        mutableStateOf(state.selectedPhotoFilterId ?: state.photoFilters.firstOrNull()?.id)
    }
    var filterDraftEnabled by remember { mutableStateOf(state.photoFilterEnabled) }
    var grainDraft by remember { mutableStateOf(state.photoGrain.normalized()) }
    var filterDraftIntensity by remember {
        mutableIntStateOf(state.photoFilterIntensityPercent)
    }
    var filterDraftAdjustments by remember { mutableStateOf(state.photoFilterAdjustments) }
    val photoLutDraft = rememberPhotoLutDraft("transfer", state.photoLut) { filterDraftEnabled = false }
    val photoNp3Draft = rememberPhotoNp3Draft(
        "transfer", state.photoFilters.firstOrNull { it.id == filterDraftId },
        onSelected = { preset, explicit ->
            viewModel.registerPhotoFilter(preset)
            filterDraftId = preset.id
            filterDraftIntensity = photoFilterCatalogKey(preset.id)
                ?.let(viewModel.state.value.transferPhotoFilterIntensities::get)
                ?: DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT
            filterDraftAdjustments = photoFilterAdjustmentsFor(
                preset.id, viewModel.state.value.transferPhotoFilterAdjustments,
            )
            // Refresh may update a saved recipe while it is switched off or a LUT is active.
            if (explicit) {
                photoLutDraft.off()
                filterDraftEnabled = true
            }
        },
        onUnavailable = {
            filterDraftEnabled = false
            filterDraftId = null
            filterDraftIntensity = DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT
            filterDraftAdjustments = LutAdjustments()
        },
    )
    LaunchedEffect(filterDraftEnabled, visibleModules, photoLutDraft.selection) {
        if (!filterDraftEnabled || !visibleModules.showsPhotoEffect(PhotoEffectModule.FILTER) || photoLutDraft.selection != null) {
            photoNp3Draft.cancelPending()
        }
    }
    fun applyModuleVisibility(mask: Int) {
        if (!mask.showsPhotoEffect(PhotoEffectModule.FILTER)) {
            photoNp3Draft.cancelPending()
            filterDraftEnabled = false
        }
        if (!mask.showsPhotoEffect(PhotoEffectModule.GRAIN)) grainDraft = grainDraft.copy(enabled = false)
        if (!mask.showsPhotoEffect(PhotoEffectModule.LUT)) photoLutDraft.off()
        if (!mask.showsPhotoEffect(PhotoEffectModule.FRAME)) frameDraftBorderEnabled = false
        if (!mask.showsPhotoEffect(PhotoEffectModule.WATERMARK)) watermarkDraft = watermarkDraft.copy(enabled = false)
        frameDraftDecorationEnabled = frameDraftDecorationEnabled && (frameDraftBorderEnabled || (isPro && watermarkDraft.enabled))
    }
    LaunchedEffect(visibleModules, state.transferPhotoEffectModules) {
        applyModuleVisibility(visibleModules)
        if (state.transferPhotoEffectModules != visibleModules) {
            viewModel.setTransferPhotoEffectModules(visibleModules)
        }
    }

    // 真实相机图始终直接复用，不能在主设置页主动清空，否则进入效果页的第一帧会无谓闪空。
    // 兜底图延迟生成：给内存缩略图和按需 FHD 足够时间，绝大多数已连接场景不会看见假图。
    var generatedEffectPreviewFallback by remember { mutableStateOf<Bitmap?>(null) }
    var effectPreviewFallbackVisible by remember { mutableStateOf(false) }
    LaunchedEffect(settingsPage, effectPreviewSource, effectsOnly) {
        effectPreviewFallbackVisible = false
        if (effectsOnly || settingsPage != SettingsPage.EFFECTS || effectPreviewSource != null) return@LaunchedEffect
        delay(PHOTO_EFFECTS_FALLBACK_GRACE_MS)
        if (generatedEffectPreviewFallback == null) {
            generatedEffectPreviewFallback = withContext(Dispatchers.Default) {
                createPhotoFramePreviewSource()
            }
        }
        effectPreviewFallbackVisible = true
    }
    val effectPreviewBase = effectPreviewSource
        ?: generatedEffectPreviewFallback.takeIf { effectPreviewFallbackVisible }
    // 缩略图升级为 FHD 或兜底切换为真实图时保留用户刚做的旋转，不让源升级重置界面。
    var effectPreviewRotationQuarterTurns by remember {
        mutableIntStateOf(Math.floorMod(effectPreviewInitialRotationQuarterTurns, 4))
    }
    // 保留当前可见帧，等新照片或旋转结果在后台准备好后再一次性交给 AnimatedContent。
    // 不使用 keyed produceState 的 initialValue，避免每次旋转都先短暂跳回 0°。
    var rotatedEffectPreviewSource by remember {
        mutableStateOf(effectPreviewBase?.takeIf { effectPreviewRotationQuarterTurns == 0 }
            ?.let { RotatedPreviewSource(it, 0) })
    }
    LaunchedEffect(effectPreviewBase, effectPreviewRotationQuarterTurns) {
        val source = effectPreviewBase ?: run {
            rotatedEffectPreviewSource = null
            return@LaunchedEffect
        }
        val requestedQuarterTurns = effectPreviewRotationQuarterTurns
        if (Math.floorMod(requestedQuarterTurns, 4) == 0) {
            rotatedEffectPreviewSource = RotatedPreviewSource(source, requestedQuarterTurns)
            return@LaunchedEffect
        }
        val rotatedBitmap = withContext(Dispatchers.Default) {
            rotatePreviewBitmap(source, requestedQuarterTurns)
        }
        rotatedEffectPreviewSource = RotatedPreviewSource(rotatedBitmap, requestedQuarterTurns)
    }
    val rotateEffectPreview = {
        effectPreviewRotationQuarterTurns = (effectPreviewRotationQuarterTurns + 1) % 4
    }
    val mainSettingsScroll = rememberScrollState()
    val photoEffectsEditorScroll = rememberScrollState()
    LaunchedEffect(settingsPage) {
        showMainSettingsInfo = false
        showPhotoEffectsInfo = false
        if (settingsPage == SettingsPage.EFFECTS) {
            photoEffectsEditorScroll.scrollTo(0)
        }
    }
    fun commitPhotoFrameDraft() {
        focusManager.clearFocus()
        keyboardController?.hide()
        if (frameDraftDecorationEnabled) {
            viewModel.setPhotoFrameConfiguration(
                borderEnabled = frameDraftBorderEnabled,
                preset = frameDraftPreset,
                watermark = watermarkDraft.takeIf { isPro },
            )
        } else {
            viewModel.setPhotoFrameEnabled(false)
        }
    }
    fun commitPhotoFilterDraft() {
        viewModel.setPhotoFilterConfiguration(
            selectedId = filterDraftId,
            intensityPercent = filterDraftIntensity,
            enabled = filterDraftEnabled && filterDraftId != null,
            lut = photoLutDraft.selection,
            lutUri = photoLutDraft.selectedUri?.toString(),
            np3Uri = photoNp3Draft.sourceFor(filterDraftId),
            adjustments = filterDraftAdjustments,
        )
    }
    fun commitPhotoEffectsDraft() {
        viewModel.setPhotoGrain(grainDraft)
        commitPhotoFilterDraft()
        commitPhotoFrameDraft()
    }

    // 页脚底部玻璃提示（反馈复制确认 / 隐藏入口的恢复免费版确认共用）；
    // 文案与可见性分开存，消失动画期间仍有文字可渲染；nonce 保证连续触发重启计时。
    val clipboard = LocalClipboardManager.current
    var footerHintText by remember { mutableStateOf("") }
    var footerHintVisible by remember { mutableStateOf(false) }
    var footerHintNonce by remember { mutableIntStateOf(0) }
    fun showFooterHint(text: String) {
        footerHintText = text
        footerHintVisible = true
        footerHintNonce++
    }
    LaunchedEffect(footerHintNonce) {
        if (footerHintVisible) {
            delay(if (footerHintText.contains('\n')) 3600 else 1800)
            footerHintVisible = false
        }
    }
    val watermarkImageImportFailed = stringResource(R.string.photo_frame_image_import_failed)
    val watermarkFavoriteImageMissing =
        stringResource(R.string.photo_effect_favorite_image_missing)
    val watermarkProOnlyHint = stringResource(R.string.photo_frame_watermark_pro_only)
    val watermarkImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        watermarkImageImporting = true
        viewModel.importPhotoFrameWatermarkImage(uri) { result ->
            watermarkImageImporting = false
            result.fold(
                onSuccess = { imageHash ->
                    val updatedWatermark = watermarkDraft.copy(
                        content = PhotoFrameWatermarkContent.IMAGE,
                        imageHash = imageHash,
                    )
                    watermarkDraft = updatedWatermark
                    // 图片选择完成即保存配置；即使用户随后直接杀掉应用，私有副本仍会被选中。
                    viewModel.setPhotoFrameConfiguration(
                        frameDraftBorderEnabled,
                        frameDraftPreset,
                        updatedWatermark,
                    )
                    if (frameDraftBorderEnabled) {
                        viewModel.updateFavoriteFrameEffect(
                            frameDraftPreset,
                            updatedWatermark,
                        )
                    }
                },
                onFailure = { showFooterHint(watermarkImageImportFailed) },
            )
        }
    }

    // 面板顶边贴按钮下缘 + 8dp；按钮尚未测量时按顶栏下方近似定位。
    val density = LocalDensity.current
    val metrics = LocalAdaptiveLayoutMetrics.current
    val sideBySideEffects = settingsPage == SettingsPage.EFFECTS && metrics.usesSideBySideEffectsLayout
    val settingsPanelMaxWidth = if (sideBySideEffects) {
        metrics.settingsEffectsSideBySideMaxWidth
    } else {
        metrics.settingsMainMaxWidth
    }
    val panelTop = if (openingAnchorBounds != null) {
        with(density) { openingAnchorBounds.bottom.toDp() } + 8.dp
    } else 76.dp + metrics.landscapeTopMargin
    val safePanelTop = maxOf(panelTop, metrics.displayCutoutTop)
    val navigationBottomInsets = WindowInsets.navigationControls.only(WindowInsetsSides.Bottom)
    val navigationSideInsets = WindowInsets.navigationControls.only(WindowInsetsSides.Horizontal)
    val landscapeEffectsWindow = effectsOnly && metrics.isLandscape
    val effectsTopPadding = metrics.topBarTopPadding(8.dp, includeDisplayCutout = !landscapeEffectsWindow)
    val contentTopPadding = if (landscapeEffectsWindow) effectsTopPadding else 0.dp
    val contentTopInset = if (landscapeEffectsWindow) {
        WindowInsets.displayCutout.only(WindowInsetsSides.Top)
    } else {
        WindowInsets(0, 0, 0, 0)
    }
    val scrollInsets = contentTopInset.union(navigationBottomInsets)
    val panelInsets = when {
        landscapeEffectsWindow -> navigationSideInsets.union(
            WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        )
        sideBySideEffects -> navigationSideInsets.union(
            WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        )
        // 设置首页的导航区放在面板外，只限制可用高度，避免把玻璃面板撑高。
        settingsPage == SettingsPage.MAIN -> navigationSideInsets.union(landscapeCutoutInsets())
            .union(navigationBottomInsets)
        else -> navigationSideInsets.union(landscapeCutoutInsets())
    }

    AnchorPopup(
        anchorBounds = openingAnchorBounds,
        onClosing = photoNp3Draft::cancelPending,
        onDismiss = {
            if (settingsPage == SettingsPage.EFFECTS) commitPhotoEffectsDraft()
            onDismiss()
        },
        gentleMotion = effectsOnly,
        panelAlignment = when {
            effectsOnly -> Alignment.Center
            metrics.width > settingsPanelMaxWidth || sideBySideEffects -> Alignment.TopCenter
            else -> Alignment.TopStart
        },
        panelModifier = if (effectsOnly) Modifier
            .windowInsetsPadding(panelInsets)
            .padding(
                start = 12.dp, end = 12.dp, bottom = 8.dp,
                top = if (landscapeEffectsWindow) 0.dp else effectsTopPadding,
            )
            .widthIn(max = settingsPanelMaxWidth)
            .fillMaxSize()
        else Modifier
            .windowInsetsPadding(panelInsets)
            .padding(start = 12.dp, end = 12.dp, top = safePanelTop, bottom = if (sideBySideEffects) 8.dp else 0.dp)
            .widthIn(max = settingsPanelMaxWidth)
            .fillMaxWidth()
            .then(if (sideBySideEffects) Modifier.fillMaxHeight() else Modifier),
        overlayContent = {
            if (showMainSettingsInfo) {
                MainSettingsInfoBubble(
                    anchorBounds = mainSettingsInfoAnchorBounds,
                    onDismiss = { showMainSettingsInfo = false },
                    showPhotoEffects = showPhotoEffectsEntry,
                    isPro = isPro,
                    showRenewal = isPro && subscriptionExpiresAt > 0L,
                )
            }
            if (showModuleMenu) {
                PhotoEffectModuleMenu(visibleModules, moduleMenuAnchor,
                    isPro = isPro,
                    onChange = { mask ->
                        applyModuleVisibility(mask)
                        viewModel.setTransferPhotoEffectModules(mask)
                        commitPhotoEffectsDraft()
                    },
                    onDismiss = { showModuleMenu = false },
                    hapticsEnabled = state.hapticsEnabled,
                )
            }
            if (showPhotoEffectsInfo) {
                PhotoEffectsInfoBubble(
                    anchorBounds = photoEffectsInfoAnchorBounds,
                    onDismiss = { showPhotoEffectsInfo = false },
                    description = stringResource(R.string.photo_effects_info_description),
                    gestureHint = stringResource(R.string.photo_effects_gesture_hint),
                )
            }
            // 底部玻璃提示（与列表页提示条同款视觉）：文案由触发方传入。
            AnimatedVisibility(
                visible = footerHintVisible,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationControlsPadding()
                    .padding(bottom = 28.dp)
            ) {
                GlassHintSurface(
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Text(
                        text = footerHintText,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onBackground,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                }
            }
        }
    ) { close ->
        BackHandler(
            enabled = settingsPage != SettingsPage.MAIN && expandedEffectsPreview == null
        ) {
            photoNp3Draft.cancelPending()
            if (effectsOnly) close()
            else {
                if (settingsPage == SettingsPage.EFFECTS) commitPhotoEffectsDraft()
                settingsPage = SettingsPage.MAIN
            }
        }
        // Detail navigation is a short directional push, not another popup opening.
        val pageTravel = with(density) { 24.dp.roundToPx() }
        AnimatedContent(
            targetState = settingsPage,
            transitionSpec = {
                val enteringEditor = targetState != SettingsPage.MAIN
                val direction = if (enteringEditor) 1 else -1
                val enter = slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) {
                    direction * pageTravel
                }
                val exit = slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) {
                    -direction * pageTravel
                }
                (enter + fadeIn(tween(180, delayMillis = 40)))
                    .togetherWith(exit + fadeOut(tween(100)))
                    .apply { targetContentZIndex = if (enteringEditor) 1f else 0f }
                    .using(
                        SizeTransform(
                            clip = true,
                            sizeAnimationSpec = { _, _ -> tween(240, easing = FastOutSlowInEasing) },
                        )
                    )
            },
            contentAlignment = Alignment.TopCenter,
            label = "settingsDetailPage",
            modifier = if (effectsOnly || sideBySideEffects) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
        ) { page ->
            val pageSideBySide = page == SettingsPage.EFFECTS && metrics.usesSideBySideEffectsLayout
            val contentPadding = if (pageSideBySide) 12.dp else 16.dp
            Column(
                modifier = Modifier
                    .then(if (pageSideBySide) Modifier.fillMaxSize() else Modifier)
                    .clearFocusOnBackgroundTap(page != SettingsPage.MAIN) {
                        focusManager.clearFocus()
                    }
                    .then(
                        if (pageSideBySide) Modifier
                        else Modifier.verticalScroll(
                            when (page) {
                                SettingsPage.MAIN -> mainSettingsScroll
                                SettingsPage.EFFECTS -> photoEffectsEditorScroll
                            }
                        ).then(
                            if (page == SettingsPage.MAIN) Modifier else Modifier
                                .windowInsetsPadding(scrollInsets)
                                .padding(top = contentTopPadding),
                        )
                    )
                    // 照片效果页整体压一层轻遮罩，让成片边缘与玻璃弹窗背景分离；
                    // 遮罩位于所有内容下方，不给预览图增加舞台、外框或内边距。
                    .background(
                        when {
                            page != SettingsPage.EFFECTS -> Color.Transparent
                            colors.background.luminance() < 0.5f ->
                                Color.White.copy(alpha = 0.07f)
                            else -> Color.Black.copy(alpha = 0.13f)
                        }
                    )
                    .padding(
                        start = contentPadding, end = contentPadding, bottom = contentPadding,
                        top = if (pageSideBySide) 0.dp else contentPadding,
                    )
            ) {
            val effectsHeaderRow: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassBackButton(
                        onClick = {
                            focusManager.clearFocus()
                            photoNp3Draft.cancelPending()
                            if (effectsOnly) close()
                            else {
                                commitPhotoEffectsDraft()
                                settingsPage = SettingsPage.MAIN
                            }
                        },
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        stringResource(R.string.photo_effects_editor_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    PhotoEffectModuleButton(
                        onClick = { showModuleMenu = true },
                        modifier = Modifier.size(28.dp).onGloballyPositioned { moduleMenuAnchor = it.boundsInRoot() },
                    )
                    Spacer(Modifier.width(8.dp))
                    TipLightbulbButton(
                        onClick = {
                            viewModel.markPhotoEffectsHelpViewed()
                            showPhotoEffectsInfo = true
                        },
                        contentDescription = stringResource(R.string.photo_effects_info_title),
                        attention = !state.photoEffectsHelpViewed,
                        modifier = Modifier
                            .size(28.dp)
                            .onGloballyPositioned {
                                photoEffectsInfoAnchorBounds = it.boundsInRoot()
                            },
                    )
                }
            }
            // ---------- 标题栏：主设置与竖屏效果页在顶部展示；横屏效果页挪进右侧滚动列 ----------
            if (page == SettingsPage.MAIN) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.settings),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.onBackground
                    )
                    Spacer(Modifier.width(8.dp))
                    TipLightbulbButton(
                        onClick = {
                            viewModel.markMainSettingsHelpViewed()
                            showMainSettingsInfo = true
                        },
                        contentDescription = stringResource(R.string.settings_help_title),
                        attention = !state.mainSettingsHelpViewed,
                        modifier = Modifier
                            .size(30.dp)
                            .onGloballyPositioned {
                                mainSettingsInfoAnchorBounds = it.boundsInRoot()
                            },
                    )
                    Spacer(Modifier.weight(1f))
                    // 未解锁：金徽标"解锁高级版"，点击开介绍弹窗。
                    // 已解锁：金徽标改显"高级版"，点击不弹窗，放烟花彩蛋。
                    if (isPro) {
                        if (subscriptionExpiresAt > 0L) {
                            GlassButton(
                                onClick = { showRenewInfo = true },
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(
                                    horizontal = 12.dp,
                                    vertical = 0.dp,
                                ),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text(
                                    stringResource(R.string.renew_action),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.accentBlue,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        ProBadgeButton(
                            label = stringResource(R.string.pro_label),
                            onClick = onPlayFireworks,
                            onLongClick = if (BuildConfig.DEBUG) {
                                { showDebugPurchasePreview = true }
                            } else {
                                null
                            },
                        )
                    } else {
                        ProBadgeButton(
                            label = stringResource(R.string.unlock_pro),
                            onClick = { showPro = true },
                            onLongClick = if (BuildConfig.DEBUG) {
                                { showDebugPurchasePreview = true }
                            } else {
                                null
                            },
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    IconButton(onClick = close, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cd_close), tint = colors.onSurfaceVariant)
                    }
                }
            } else if (!pageSideBySide) {
                effectsHeaderRow()
            }

            if (page == SettingsPage.EFFECTS) {
                if (!pageSideBySide) {
                    Spacer(Modifier.height(14.dp))
                }
                val previewFilter = photoLutDraft.selection ?: state.photoFilters
                    .firstOrNull { it.id == filterDraftId }
                    ?.takeIf { filterDraftEnabled }
                    ?.let { PhotoFilterSelection(it, filterDraftIntensity, filterDraftAdjustments) }
                val previewFilterPrefetch = remember(
                    state.photoFilters,
                    state.favoritePhotoFilters,
                    state.transferPhotoFilterIntensities,
                    state.transferPhotoFilterAdjustments,
                    filterDraftId,
                    filterDraftEnabled,
                    photoLutDraft.selection,
                ) {
                    nextPhotoFilterSelections(
                        filters = state.photoFilters,
                        favoriteCatalogKeys = state.favoritePhotoFilters.map { it.catalogKey },
                        rememberedIntensities = state.transferPhotoFilterIntensities,
                        rememberedAdjustments = state.transferPhotoFilterAdjustments,
                        selectedId = filterDraftId,
                        enabled = filterDraftEnabled && photoLutDraft.selection == null,
                    )
                }
                val editorWatermark = when {
                    !frameDraftDecorationEnabled -> PhotoFrameWatermark(enabled = false)
                    isPro -> watermarkDraft.withEditorPlacementConstraints(
                        borderEnabled = frameDraftDecorationEnabled && frameDraftBorderEnabled,
                    )
                    // 免费版真实导出固定使用默认水印；预览必须走同一规则。
                    else -> freeEditionPhotoFrameWatermark()
                }
                // 文本框每次按键只更新编辑草稿；FHD 预览在短暂停顿后取最新文本，避免为必然
                // 被下一次按键淘汰的中间字符串反复合成。displayText 归一化也跳过空白等价配置。
                val requestedRenderWatermark = if (
                    editorWatermark.content == PhotoFrameWatermarkContent.TEXT
                ) {
                    editorWatermark.copy(text = editorWatermark.displayText)
                } else {
                    editorWatermark
                }
                var renderWatermark by remember {
                    mutableStateOf(requestedRenderWatermark)
                }
                LaunchedEffect(requestedRenderWatermark) {
                    val previous = renderWatermark
                    val changesTextOnly = previous.text != requestedRenderWatermark.text &&
                        previous.copy(text = requestedRenderWatermark.text) == requestedRenderWatermark
                    if (changesTextOnly) delay(PHOTO_EFFECTS_TEXT_PREVIEW_DELAY_MS)
                    renderWatermark = requestedRenderWatermark
                }
                val currentRotatedPreview by rememberUpdatedState(rotatedEffectPreviewSource)
                val currentPreviewSourceName by rememberUpdatedState(effectPreviewSourceName)
                val currentPreviewMetadata by rememberUpdatedState(effectPreviewMetadata)
                val currentPreviewFilter by rememberUpdatedState(previewFilter)
                val currentPreviewFilterPrefetch by rememberUpdatedState(previewFilterPrefetch)
                val currentVisibleModules by rememberUpdatedState(visibleModules)
                val currentEditorWatermark by rememberUpdatedState(editorWatermark)
                val effectsPreviewSlot = remember {
                    movableContentOf<Boolean> { constrainHeight ->
                        AnimatedContent(
                            // 只为“等待图片 → 有图片”做进场动画。旋转、缩略图升级 FHD、
                            // 兜底切真实图都必须复用同一个渲染组件，让旧成片保持到新成片就绪。
                            targetState = currentRotatedPreview != null,
                            transitionSpec = {
                                (fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith
                                    fadeOut(tween(140, easing = LinearEasing))).using(
                                    SizeTransform(
                                        clip = false,
                                        sizeAnimationSpec = { _, _ ->
                                            tween(240, easing = FastOutSlowInEasing)
                                        },
                                    )
                                )
                            },
                            contentAlignment = Alignment.Center,
                            label = "photoEffectsPreviewSource",
                            modifier = if (constrainHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
                        ) { hasPreview ->
                            if (hasPreview) {
                                val previewSource = currentRotatedPreview
                                if (previewSource != null) {
                                    PhotoEffectsRenderedPreview(
                                        source = previewSource.bitmap,
                                        sourceName = currentPreviewSourceName,
                                        grain = grainDraft,
                                        metadata = currentPreviewMetadata,
                                        sourceRotationQuarterTurns = previewSource.quarterTurns,
                                        requestedRotationQuarterTurns = effectPreviewRotationQuarterTurns,
                                        // previewSource 已经完成物理旋转，直接看当前宽高；不能再按
                                        // quarterTurns 交换一次，否则 90°/270° 会把横竖方向算反。
                                        requestedPortrait = previewSource.bitmap.height >
                                            previewSource.bitmap.width,
                                        onRotate = rotateEffectPreview,
                                        borderEnabled = frameDraftDecorationEnabled && frameDraftBorderEnabled,
                                        preset = frameDraftPreset,
                                        metadataSettings = resolvedPhotoFrameMetadataSettings(
                                            state.photoFrameMetadataSettings,
                                            frameDraftPreset,
                                        ),
                                        watermark = renderWatermark,
                                        filter = currentPreviewFilter,
                                        prefetchFilters = currentPreviewFilterPrefetch,
                                        onOpen = { bitmap, anchorRect, comparison ->
                                            focusManager.clearFocus()
                                            keyboardController?.hide()
                                            expandedEffectsPreview =
                                                ExpandedEffectsPreview(bitmap, anchorRect, comparison)
                                        },
                                        constrainToAvailableHeight = constrainHeight,
                                    )
                                } else {
                                    PhotoEffectsPreviewLoadingPlaceholder()
                                }
                            } else {
                                PhotoEffectsPreviewLoadingPlaceholder()
                            }
                        }
                    }
                }
                val effectsControlsSlot = remember {
                    movableContentOf {
                        PhotoColorEffectGroup(visible = currentVisibleModules.showsPhotoEffect(PhotoEffectModule.FILTER) && photoLutDraft.selection == null) {
                            PhotoFilterEditor(
                                np3 = photoNp3Draft,
                                active = settingsPage == SettingsPage.EFFECTS &&
                                    currentVisibleModules.showsPhotoEffect(PhotoEffectModule.FILTER) && photoLutDraft.selection == null,
                                filters = state.photoFilters,
                                favoriteFilters = state.favoritePhotoFilters,
                                rememberedIntensities = state.transferPhotoFilterIntensities,
                                selectedId = filterDraftId,
                                enabled = filterDraftEnabled && photoLutDraft.selection == null,
                                intensityPercent = filterDraftIntensity,
                                adjustments = filterDraftAdjustments,
                                onDisabled = { filterDraftEnabled = false },
                                onSelected = {
                                    photoLutDraft.off()
                                    filterDraftId = it
                                    filterDraftIntensity = photoFilterCatalogKey(it)
                                        ?.let(viewModel.state.value.transferPhotoFilterIntensities::get)
                                        ?: DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT
                                    filterDraftAdjustments = photoFilterAdjustmentsFor(
                                        it, viewModel.state.value.transferPhotoFilterAdjustments,
                                    )
                                    filterDraftEnabled = true
                                },
                                onIntensityChanged = { filterId, intensity ->
                                    filterDraftIntensity = intensity
                                    viewModel.rememberTransferPhotoFilterIntensity(filterId, intensity)
                                },
                                onAdjustmentsChanged = { filterId, adjustments ->
                                    if (filterId == filterDraftId) filterDraftAdjustments = adjustments
                                    viewModel.rememberTransferPhotoFilterAdjustments(filterId, adjustments)
                                },
                                onFavoriteToggled = viewModel::toggleFavoritePhotoFilter,
                                hapticsEnabled = state.hapticsEnabled,
                            )
                        }
                        PhotoColorEffectGroup(
                            visible = currentVisibleModules.showsPhotoEffect(PhotoEffectModule.LUT) && (!(filterDraftEnabled && state.photoFilters.any { it.id == filterDraftId }) || photoLutDraft.selection != null),
                        ) {
                            PhotoLutEditor(photoLutDraft, state.hapticsEnabled)
                        }
                        PhotoColorEffectGroup(visible = currentVisibleModules.showsPhotoEffect(PhotoEffectModule.GRAIN)) {
                            PhotoGrainEditor(
                                settings = grainDraft,
                                onStyleSelected = { style ->
                                    grainDraft = grainDraft.selectStyle(style, viewModel.state.value.photoGrainIntensities)
                                },
                                onIntensityChanged = { style, intensity ->
                                    val next = grainDraft.changeIntensity(style, intensity)
                                    if (next != grainDraft) {
                                        grainDraft = next
                                        viewModel.rememberPhotoGrainIntensity(next.style, next.intensityPercent)
                                    }
                                },
                                hapticsEnabled = state.hapticsEnabled,
                            )
                        }
                        PhotoFrameWatermarkEditor(
                            showFrame = currentVisibleModules.showsPhotoEffect(PhotoEffectModule.FRAME),
                            showWatermark = currentVisibleModules.showsPhotoEffect(PhotoEffectModule.WATERMARK),
                            favoriteEffects = state.favoriteFrameEffects,
                            borderEnabled = frameDraftDecorationEnabled && frameDraftBorderEnabled,
                            preset = frameDraftPreset,
                            metadataSettings = resolvedPhotoFrameMetadataSettings(
                                state.photoFrameMetadataSettings,
                                frameDraftPreset,
                            ),
                            // 高级版编辑器必须保留正在输入的原始草稿（包括暂时为空）；若在这里
                            // 经过 effectivePhotoFrameWatermark，空值会在每次重组时立刻变回默认值，
                            // 用户就无法真正清空后重新输入。预览渲染自身仍会使用 displayText。
                            watermark = currentEditorWatermark,
                            watermarkContentSource = watermarkDraft,
                            isPro = isPro,
                            hapticsEnabled = state.hapticsEnabled,
                            onBorderEnabledChanged = { enabled ->
                                frameDraftBorderEnabled = enabled
                                frameDraftDecorationEnabled = enabled || (isPro && watermarkDraft.enabled)
                            },
                            onPresetChanged = { selected ->
                                frameDraftPreset = selected
                                state.favoriteFrameEffects.firstOrNull { it.framePreset == selected }?.let { favorite ->
                                    viewModel.setPhotoFrameMetadataSettings(selected,
                                        resolvedPhotoFrameMetadataSettings(state.photoFrameMetadataSettings, selected)
                                            .copy(widthPercent = favorite.frameWidthPercent, backgroundBlurPercent = favorite.backgroundBlurPercent, backgroundMaskPercent = favorite.backgroundMaskPercent))
                                }
                            },
                            onMetadataSettingsChanged = { updated ->
                                viewModel.setPhotoFrameMetadataSettings(frameDraftPreset, updated)
                            },
                            onWatermarkChanged = { updated ->
                                if (isPro) {
                                    watermarkDraft = mergeWatermarkEditKeepingPreferredPosition(
                                        preferred = watermarkDraft,
                                        edited = updated,
                                    )
                                    frameDraftDecorationEnabled = frameDraftBorderEnabled || updated.enabled
                                }
                            },
                            onFavoriteWatermarkApplied = { favoriteWatermark ->
                                if (isPro) {
                                    watermarkDraft = favoriteWatermark.copy(enabled = favoriteWatermark.enabled && currentVisibleModules.showsPhotoEffect(PhotoEffectModule.WATERMARK))
                                    frameDraftDecorationEnabled =
                                        frameDraftBorderEnabled || watermarkDraft.enabled
                                }
                            },
                            onWatermarkPositionChanged = { position ->
                                if (isPro) watermarkDraft = watermarkDraft.copy(position = position)
                            },
                            onWatermarkTextCommitted = { text ->
                                if (isPro) {
                                    val updated = watermarkDraft.copy(text = text)
                                    watermarkDraft = updated
                                    viewModel.setPhotoFrameConfiguration(
                                        frameDraftDecorationEnabled && frameDraftBorderEnabled,
                                        frameDraftPreset,
                                        updated,
                                    )
                                }
                            },
                            imageImporting = watermarkImageImporting,
                            onFavoriteToggled = viewModel::toggleFavoriteFrameEffect,
                            onFavoriteUpdated = viewModel::updateFavoriteFrameEffect,
                            onFavoriteImageMissing = {
                                showFooterHint(watermarkFavoriteImageMissing)
                            },
                            onProRequired = { showFooterHint(watermarkProOnlyHint) },
                            onImageRequested = {
                                if (!watermarkImageImporting && isPro) {
                                    watermarkImagePicker.launch(
                                        PickVisualMediaRequest(
                                            ActivityResultContracts.PickVisualMedia.ImageOnly
                                        )
                                    )
                                }
                            },
                        )
                    }
                }
                if (pageSideBySide) {
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val gap = 12.dp
                        val minRightWidth = 272.dp
                        val maxLeftForRight = (maxWidth - gap - minRightWidth).coerceAtLeast(240.dp)
                        val leftWidth = (maxWidth * 0.56f).coerceAtMost(maxLeftForRight).coerceAtMost(600.dp)
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(leftWidth)
                                    .fillMaxHeight()
                                    .windowInsetsPadding(contentTopInset)
                                    .padding(top = contentTopPadding + contentPadding),
                                contentAlignment = Alignment.Center,
                            ) {
                                effectsPreviewSlot(true)
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .verticalScroll(photoEffectsEditorScroll)
                                    .windowInsetsPadding(scrollInsets)
                                    .padding(top = contentTopPadding + contentPadding),
                            ) {
                                effectsHeaderRow()
                                Spacer(Modifier.height(10.dp))
                                effectsControlsSlot()
                            }
                        }
                    }
                } else {
                    effectsPreviewSlot(false)
                    Spacer(Modifier.height(10.dp))
                    effectsControlsSlot()
                }
            } else {
            if (BuildConfig.DEBUG && showDebugPurchasePreview) {
                PurchaseSuccessPreviewDialog(
                    onCelebrate = {
                        showDebugPurchasePreview = false
                        onCelebrateFireworks()
                    },
                )
            }
            if (showPro) {
                ProDialog(
                    onDismiss = { showPro = false },
                    onCelebrate = {
                        onLicenseUpdated()
                        onCelebrateFireworks()
                    },
                    onHoldCameraWifi = onHoldCameraWifi,
                    connectionType = cameraConnectionType,
                    cameraConnected = cameraConnected,
                    isStaConnection = cameraIsStaMode,
                    renew = false
                )
            }
            if (showRenewInfo) {
                RenewDialog(
                    onDismiss = { showRenewInfo = false },
                    onCelebrate = {
                        onLicenseUpdated()
                        onCelebrateFireworks()
                    },
                    onHoldCameraWifi = onHoldCameraWifi,
                )
            }
            Spacer(Modifier.height(14.dp))

            // ---------- 传输目录：标题、单行路径与更改按钮并排；未设置时保留橙色强调 ----------
            SettingsCard(
                modifier = Modifier.graphicsLayer {
                    val scale = 1f + directoryAttentionProgress.value * 0.008f
                    scaleX = scale
                    scaleY = scale
                },
                borderColor = if (dirText == null) {
                    colors.accentOrange.copy(alpha = 0.8f)
                } else {
                    colors.glassPanelBorder
                },
                attentionColor = colors.accentOrange.takeIf { directoryAttentionActive },
                attentionProgress = directoryAttentionProgress.value,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.LocationOn,
                        contentDescription = null,
                        tint = if (dirText != null) colors.statusConnected else colors.accentOrange,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        SectionLabel(stringResource(R.string.transfer_directory))
                        Text(
                            text = dirText ?: stringResource(
                                if (directoryAttentionActive) {
                                    R.string.dir_please_set
                                } else {
                                    R.string.dir_not_set
                                }
                            ),
                            style = if (directoryAttentionActive) {
                                MaterialTheme.typography.labelLarge
                            } else {
                                MaterialTheme.typography.bodySmall
                            },
                            fontWeight = if (directoryAttentionActive) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                            color = if (dirText != null) colors.onSurfaceVariant else colors.accentOrange,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    GlassButton(
                        onClick = { directoryPicker.launch(null) },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.height(30.dp)
                    ) {
                        Text(
                            stringResource(if (dirText != null) R.string.change_directory else R.string.choose_directory),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onBackground
                        )
                    }
                }

                CardDivider()

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    StorageModeWheel(
                        mode = state.storageMode,
                        onModeChanged = viewModel::setStorageMode,
                        hapticsEnabled = state.hapticsEnabled,
                        enabled = state.transferDirUri != null,
                        modifier = Modifier.weight(1f),
                    )
                    AutoTransferSettingsWheel(
                        mode = state.autoTransferMode,
                        onModeChanged = viewModel::setAutoTransferMode,
                        hapticsEnabled = state.hapticsEnabled,
                        enabled = state.transferDirUri != null,
                        modifier = Modifier.weight(1f),
                    )
                    BooleanSettingsWheel(
                        label = stringResource(R.string.defer_transfer_start),
                        checked = state.deferTransferStart,
                        onCheckedChange = viewModel::setDeferTransferStart,
                        hapticsEnabled = state.hapticsEnabled,
                        enabled = state.transferDirUri != null,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Spacer(Modifier.height(8.dp))

            // ---------- 照片列表：布局和操作方式 ----------
            val photoInteractionChoices = listOf(
                false to stringResource(R.string.tap_transfer_hold_preview),
                true to stringResource(R.string.tap_preview_hold_transfer),
            )
            SettingsCard {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ReleaseCommitWheel(
                        options = PHOTO_COLUMN_OPTIONS,
                        selected = state.thumbnailColumns,
                        optionLabel = { it.toString() },
                        onValueCommitted = viewModel::setThumbnailColumns,
                        onDetent = haptics::tick,
                        label = stringResource(R.string.columns),
                        modifier = Modifier.weight(1f),
                    )
                    BooleanSettingsWheel(
                        label = stringResource(R.string.collapse_burst_photos),
                        checked = state.collapseBurstPhotos,
                        onCheckedChange = viewModel::setCollapseBurstPhotos,
                        hapticsEnabled = state.hapticsEnabled,
                        modifier = Modifier.weight(1f),
                    )
                }

                CardDivider()

                val selectedPhotoInteraction = photoInteractionChoices.first { it.first == state.tapToPreview }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ReleaseCommitWheel(
                        options = photoInteractionChoices,
                        selected = selectedPhotoInteraction,
                        optionLabel = { (_, label) -> label },
                        onValueCommitted = { (tapToPreview, _) -> viewModel.setTapToPreview(tapToPreview) },
                        onDetent = haptics::tick,
                        label = stringResource(R.string.photo_interaction),
                        optionRowHeight = 32.dp,
                        optionMaxLines = 2,
                        modifier = Modifier.weight(1.35f),
                    )
                    val loadingRangeLabels = PhotoLoadingRange.entries.associateWith { range ->
                        if (range == PhotoLoadingRange.ALL) stringResource(R.string.filter_rating_range_all)
                        else stringResource(R.string.filter_rating_range_days, range.days)
                    }
                    ReleaseCommitWheel(
                        options = PhotoLoadingRange.entries,
                        selected = state.photoLoadingRange,
                        optionLabel = loadingRangeLabels::getValue,
                        onValueCommitted = viewModel::setPhotoLoadingRange,
                        onDetent = haptics::tick,
                        label = stringResource(R.string.photo_loading_range),
                        optionRowHeight = 32.dp,
                        modifier = Modifier.weight(0.65f),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            if (showPhotoEffectsEntry) {
            // ---------- 照片效果：主页面只展示当前状态，所有开关与参数统一在二级页设置 ----------
            val selectedPhotoFilter = state.photoFilters.firstOrNull {
                it.id == state.selectedPhotoFilterId
            }
            val frameChoices = listOf(
                PhotoFramePreset.MIST to stringResource(R.string.photo_frame_mist),
                PhotoFramePreset.CINEMA to stringResource(R.string.photo_frame_cinema),
                PhotoFramePreset.MINIMAL to stringResource(R.string.photo_frame_minimal),
                PhotoFramePreset.FROSTED to stringResource(R.string.photo_frame_frosted),
                PhotoFramePreset.PLAQUE to stringResource(R.string.photo_frame_plaque),
                PhotoFramePreset.IMMERSIVE to stringResource(R.string.photo_frame_immersive),
                PhotoFramePreset.BRAND_INSET to
                    stringResource(R.string.photo_frame_brand_inset),
                PhotoFramePreset.BRAND_GALLERY to
                    stringResource(R.string.photo_frame_brand_gallery),
                PhotoFramePreset.CLASSIC_SIGNATURE to
                    stringResource(R.string.photo_frame_classic_signature),
                PhotoFramePreset.GALLERY_MAT to
                    stringResource(R.string.photo_frame_gallery_mat),
                PhotoFramePreset.COLOR_ARCHIVE to
                    stringResource(R.string.photo_frame_color_archive),
                PhotoFramePreset.FILM_GALLERY to
                    stringResource(R.string.photo_frame_film_gallery),
                PhotoFramePreset.FILM_EDGE to
                    stringResource(R.string.photo_frame_film_edge),
                PhotoFramePreset.FILM_NEGATIVE to
                    stringResource(R.string.photo_frame_film_negative),
                PhotoFramePreset.PARAMETER_POSTER to
                    stringResource(R.string.photo_frame_parameter_poster),
            )
            val selectedFrameChoice = frameChoices.first { it.first == state.photoFramePreset }
            val visibleWatermark = if (state.photoFrameEnabled) {
                effectivePhotoFrameWatermark(
                    isPro,
                    state.photoFrameWatermark,
                    borderEnabled = state.photoFrameBorderEnabled,
                )
            } else {
                PhotoFrameWatermark(enabled = false)
            }
            val watermarkSummary = if (visibleWatermark.enabled) {
                if (visibleWatermark.content == PhotoFrameWatermarkContent.IMAGE) {
                    stringResource(R.string.photo_frame_image_watermark)
                } else {
                    visibleWatermark.displayText
                }
            } else {
                stringResource(R.string.photo_frame_no_watermark)
            }
            val filterSummaryLines = state.photoLut?.let {
                listOf(it.preset.name, stringResource(R.string.photo_filter_intensity_summary, it.normalizedIntensityPercent))
            } ?: selectedPhotoFilter
                ?.takeIf { state.photoFilterEnabled }
                ?.let {
                    listOf(
                        photoEffectFilterDisplayName(it),
                        stringResource(
                            R.string.photo_filter_intensity_summary,
                            state.photoFilterIntensityPercent,
                        ),
                    )
                }
                ?: listOf(stringResource(R.string.photo_filter_off_option))
            val frameSummary = if (state.photoFrameEnabled && state.photoFrameBorderEnabled) {
                selectedFrameChoice.second
            } else {
                stringResource(R.string.photo_frame_off)
            }
            val decorationSummaryLines = listOf(
                stringResource(R.string.photo_frame_summary_line, frameSummary),
                stringResource(R.string.photo_watermark_summary_line, watermarkSummary),
            )
            val openEffectsEditor = {
                filterDraftId = state.selectedPhotoFilterId
                    ?: state.photoFilters.firstOrNull()?.id
                filterDraftIntensity = state.photoFilterIntensityPercent
                filterDraftAdjustments = state.photoFilterAdjustments
                filterDraftEnabled = state.photoFilterEnabled
                grainDraft = state.photoGrain.normalized()
                photoLutDraft.reset(state.photoLut, photoLutDraft.store.uri("transfer"))
                photoNp3Draft.resetSelection(
                    state.photoFilters.firstOrNull { it.id == filterDraftId },
                    photoNp3Draft.store.uri("transfer"),
                )
                frameDraftDecorationEnabled = state.photoFrameEnabled
                // 编辑草稿使用各子项的配置，不受照片效果总开关影响。
                frameDraftBorderEnabled = state.photoFrameEnabled && state.photoFrameBorderEnabled
                frameDraftPreset = state.photoFramePreset
                watermarkDraft = state.photoFrameWatermark.copy(
                    enabled = state.photoFrameEnabled && state.photoFrameWatermark.enabled,
                    text = state.photoFrameWatermark.displayText,
                )
                onEffectPreviewRequested()
                settingsPage = SettingsPage.EFFECTS
            }
            SettingsCard(
                borderColor = colors.accentOrange.copy(
                    alpha = if (state.photoEffectsEnabled && (state.photoFilterEnabled || state.photoLut != null || state.photoFrameEnabled || state.photoGrain.isEnabled)) 0.56f
                    else 0.30f
                ),
                pressAccentColor = colors.accentOrange,
                onClick = openEffectsEditor,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel(
                        stringResource(R.string.photo_effects),
                        color = colors.accentOrange,
                        modifier = Modifier.weight(1f),
                    )
                    PhotoEffectsMasterSwitch(
                        checked = state.photoEffectsEnabled,
                        onCheckedChange = { enabled ->
                            haptics.tick()
                            viewModel.setPhotoEffectsEnabled(enabled)
                        },
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = stringResource(R.string.photo_effects_open_editor),
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                CardDivider()
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                ) {
                    PhotoEffectSummaryItem(
                        label = if (state.photoLut != null) "LUT" else stringResource(R.string.photo_filter),
                        valueLines = if (state.photoGrain.isEnabled) filterSummaryLines +
                            stringResource(R.string.photo_grain_intensity_summary,
                                photoGrainStyleLabel(state.photoGrain.style), state.photoGrain.normalized().intensityPercent)
                        else filterSummaryLines,
                        accentColor = if (state.photoLut != null)
                            androidx.compose.ui.graphics.lerp(colors.statusConnected, colors.accentBlue, .35f)
                        else colors.accentBlue,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    PhotoEffectSummaryItem(
                        label = stringResource(R.string.photo_frame_and_watermark_short),
                        valueLines = decorationSummaryLines,
                        accentColor = colors.accentBlue,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            }

            // ---------- 明暗、语言、按钮材质：同款拨轮，全部只在松手后提交 ----------
            val themeChoices = ThemeMode.entries.map { mode ->
                mode to stringResource(
                    when (mode) {
                        ThemeMode.SYSTEM -> R.string.theme_system
                        ThemeMode.DARK -> R.string.theme_dark
                        ThemeMode.LIGHT -> R.string.theme_light
                    }
                )
            }
            val selectedTheme = themeChoices.first { it.first == state.themeMode }
            val languages = listOf(
                AppLocale.SYSTEM to stringResource(R.string.language_system),
                "en" to "English",
                "zh-Hans" to "简体中文",
                "zh-Hant" to "繁體中文",
            )
            val selectedLanguage = languages.firstOrNull { it.first == state.appLanguage }
                ?: languages.first()
            val skinChoices = ButtonSkinDisplayOrder.map { skin ->
                skin to stringResource(skin.displayNameResId)
            }
            val selectedSkin = skinChoices.first { it.first == state.skinPreset }
            SettingsCard {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ReleaseCommitWheel(
                        options = themeChoices,
                        selected = selectedTheme,
                        optionLabel = { it.second },
                        onValueCommitted = { viewModel.setThemeMode(it.first) },
                        onDetent = haptics::tick,
                        label = stringResource(R.string.light_dark_mode),
                        wheelHeight = COMPACT_SETTINGS_WHEEL_HEIGHT,
                        optionRowHeight = COMPACT_SETTINGS_WHEEL_ROW_HEIGHT,
                        optionFontSize = COMPACT_SETTINGS_WHEEL_FONT_SIZE,
                        modifier = Modifier.weight(APPEARANCE_COMPACT_WHEEL_WEIGHT),
                    )
                    ReleaseCommitWheel(
                        options = languages,
                        selected = selectedLanguage,
                        optionLabel = { it.second },
                        onValueCommitted = { language ->
                            if (language.first != state.appLanguage) {
                                viewModel.setAppLanguage(language.first)
                                close()
                            }
                        },
                        onDetent = haptics::tick,
                        label = stringResource(R.string.language),
                        labelBadge = stringResource(R.string.language),
                        labelIconContent = { color, size -> LanguageGlobeMark(color, size) },
                        wheelHeight = COMPACT_SETTINGS_WHEEL_HEIGHT,
                        optionRowHeight = COMPACT_SETTINGS_WHEEL_ROW_HEIGHT,
                        optionFontSize = COMPACT_SETTINGS_WHEEL_FONT_SIZE,
                        modifier = Modifier.weight(APPEARANCE_COMPACT_WHEEL_WEIGHT),
                    )
                    ReleaseCommitWheel(
                        options = skinChoices,
                        selected = selectedSkin,
                        optionLabel = { it.second },
                        onValueCommitted = { viewModel.setSkinPreset(it.first) },
                        onDetent = haptics::tick,
                        label = stringResource(R.string.button_style),
                        wheelHeight = COMPACT_SETTINGS_WHEEL_HEIGHT,
                        optionRowHeight = COMPACT_SETTINGS_WHEEL_ROW_HEIGHT,
                        optionFontSize = COMPACT_SETTINGS_WHEEL_FONT_SIZE,
                        modifier = Modifier.weight(BUTTON_STYLE_WHEEL_WEIGHT),
                    )
                }

                CardDivider()

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    BooleanSettingsWheel(
                        label = stringResource(R.string.allow_landscape),
                        checked = state.allowLandscape,
                        onCheckedChange = viewModel::setAllowLandscape,
                        hapticsEnabled = state.hapticsEnabled,
                        compact = true,
                        modifier = Modifier.weight(1f),
                    )
                    BooleanSettingsWheel(
                        label = stringResource(R.string.haptic_feedback),
                        checked = state.hapticsEnabled,
                        onCheckedChange = viewModel::setHapticsEnabled,
                        hapticsEnabled = state.hapticsEnabled,
                        isHapticsPreference = true,
                        compact = true,
                        modifier = Modifier.weight(1f),
                    )
                    BooleanSettingsWheel(
                        label = stringResource(R.string.keep_screen_on),
                        checked = state.keepScreenOn,
                        onCheckedChange = viewModel::setKeepScreenOn,
                        hapticsEnabled = state.hapticsEnabled,
                        compact = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // ---------- 页脚：左侧版本号，右侧毛玻璃"反馈"按钮（点击复制 QQ 号）----------
            // 版本号兼作隐蔽调试入口：已解锁时 1.5s 内连点 7 次恢复免费版（只清本地
            // 通行证，重新输入激活码即恢复）——发版前自测免费限制用。无水波纹、
            // 无任何视觉暗示，成功才弹底部确认。
            var versionTaps by remember { mutableIntStateOf(0) }
            var lastVersionTapAt by remember { mutableLongStateOf(0L) }
            val revertedHint = stringResource(R.string.revert_free)
            val qqCopiedHint = stringResource(R.string.feedback_qq_copied, QQ_NUMBER)
            // 手动检查会绕过自动检查间隔和“忽略此版本”。有新版直接显示更新弹窗；
            // 无新版或检查失败才在页脚显示短提示。
            var checkingUpdate by remember { mutableStateOf(false) }
            val updateScope = rememberCoroutineScope()
            val latestHint = stringResource(R.string.update_latest)
            val disconnectCameraHint = stringResource(R.string.update_disconnect_camera_wifi)
            Row(verticalAlignment = Alignment.CenterVertically) {
                VersionPlaque(
                    text = stringResource(R.string.version_label, BuildConfig.VERSION_NAME),
                    onClick = {
                        val now = System.currentTimeMillis()
                        versionTaps = if (now - lastVersionTapAt < 1500) versionTaps + 1 else 1
                        lastVersionTapAt = now
                        if (versionTaps >= 7 && isPro) {
                            versionTaps = 0
                            LicenseManager.revertToFree()
                            showFooterHint(revertedHint)
                        }
                    },
                )
                Spacer(Modifier.weight(1f))
                GlassButton(
                    onClick = {
                        if (!checkingUpdate) {
                            checkingUpdate = true
                            updateScope.launch {
                                try {
                                    when (AppUpdateManager.check(force = true)) {
                                        is LicenseManager.UpdateResult.Available -> Unit
                                        LicenseManager.UpdateResult.UpToDate -> showFooterHint(latestHint)
                                        LicenseManager.UpdateResult.Unreachable -> {
                                            if (AppUpdateManager.cameraApConnected) {
                                                showFooterHint(disconnectCameraHint)
                                            }
                                        }
                                    }
                                } finally {
                                    checkingUpdate = false
                                }
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier.height(28.dp)
                ) {
                    Text(
                        stringResource(if (checkingUpdate) R.string.checking_update else R.string.check_update),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onBackground
                    )
                }
                Spacer(Modifier.width(8.dp))
                // 高级版专属"我要换机":与"反馈"并列在页脚——都是不常用的出口动作,
                // 一年用一次的东西不该占正文位置。取码与换机后果都在弹窗里说。
                if (isPro) {
                    GlassButton(
                        onClick = { showSwitchDevice = true },
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Text(
                            stringResource(R.string.settings_view_code),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onBackground
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
                GlassButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(QQ_NUMBER))
                        showFooterHint(qqCopiedHint)
                    },
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier.height(28.dp)
                ) {
                    Text(
                        stringResource(R.string.feedback),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onBackground
                    )
                }
            }
            if (showSwitchDevice) {
                SwitchDeviceDialog(onDismiss = { showSwitchDevice = false })
            }
            }
        }
        }
    }
    expandedEffectsPreview?.let { preview ->
        // asImageBitmap() 每次调用都会创建包装对象；若直接在参数里调用，设置页动画或
        // 高清源升级引发重组时会改变 ZoomablePreviewViewport 的 stateKey，把用户正在
        // 进行的双指缩放重置为 1x。按底层 Bitmap 身份固定包装对象，缩放状态才稳定。
        val previewImage = remember(preview.bitmap) { preview.bitmap.asImageBitmap() }
        SinglePhotoPreviewOverlay(
            bitmap = previewImage,
            comparisonBitmap = preview.comparison()?.let { remember(it) { it.asImageBitmap() } },
            title = stringResource(R.string.photo_effects),
            anchorRect = preview.anchorRect,
            onDismiss = { expandedEffectsPreview = null },
        )
    }
}

internal data class ExpandedEffectsPreview(
    val bitmap: Bitmap,
    val anchorRect: Rect,
    val comparison: () -> Bitmap?,
)

@Composable
internal fun PhotoEffectsInfoBubble(
    anchorBounds: Rect?,
    onDismiss: () -> Unit,
    description: String,
    gestureHint: String,
    extraHints: List<String> = emptyList(),
    parentTopInset: Dp = 0.dp,
) {
    val sections = listOf(
        TipBubbleSection(stringResource(R.string.photo_effects_help_use),
            (listOf(description) + extraHints).filter(String::isNotBlank).map { TipBubbleItem(it) } +
                TipBubbleItem(gestureHint, label = stringResource(R.string.help_preview_label))),
        TipBubbleSection(stringResource(R.string.photo_effects_help_color), listOf(
            settingsHelpItem(R.string.photo_effect_module_filter, R.string.photo_effects_help_filters),
            settingsHelpItem(R.string.lut_folder, R.string.photo_lut_help),
            settingsHelpItem(R.string.photo_lut_settings, R.string.photo_effects_help_lut_settings),
            settingsHelpItem(R.string.photo_grain, R.string.photo_grain_hint),
        )),
        TipBubbleSection(stringResource(R.string.photo_effects_help_decoration), listOf(
            settingsHelpItem(R.string.photo_frame_style_short, R.string.photo_effects_help_frame),
            settingsHelpItem(R.string.photo_frame_watermark_short, R.string.photo_effects_help_watermark),
        )),
        TipBubbleSection(stringResource(R.string.photo_effects_help_shortcuts), listOf(
            settingsHelpItem(R.string.photo_effect_modules, R.string.photo_effects_help_modules),
            settingsHelpItem(R.string.help_favorites_label, R.string.photo_effects_help_favorites),
            settingsHelpItem(R.string.help_wheels_label, R.string.photo_effects_wheel_hint),
        )),
    )
    TipGuideBubble(
        anchorBounds = anchorBounds,
        onDismiss = onDismiss,
        title = stringResource(R.string.photo_effects_info_title),
        sections = sections,
        parentTopInset = parentTopInset,
    )
}

@Composable
private fun MainSettingsInfoBubble(
    anchorBounds: Rect?,
    onDismiss: () -> Unit,
    showPhotoEffects: Boolean,
    isPro: Boolean,
    showRenewal: Boolean,
) {
    val sections = buildList {
        add(TipBubbleSection(stringResource(R.string.settings_help_transfer), listOf(
            TipBubbleItem(text = stringResource(R.string.settings_help_camera_settings_faster)),
            settingsHelpItem(R.string.transfer_directory, R.string.settings_help_directory),
            settingsHelpItem(R.string.storage_mode, R.string.storage_mode_summary),
            settingsHelpItem(R.string.auto_transfer_new_media, R.string.auto_transfer_new_media_summary),
            settingsHelpItem(R.string.defer_transfer_start, R.string.defer_transfer_start_summary),
        )))
        add(TipBubbleSection(stringResource(R.string.settings_help_photos), listOf(
            settingsHelpItem(R.string.columns, R.string.settings_help_columns),
            settingsHelpItem(R.string.collapse_burst_photos, R.string.collapse_burst_photos_summary),
            settingsHelpItem(R.string.photo_interaction, R.string.settings_help_interaction),
            settingsHelpItem(R.string.photo_loading_range, R.string.settings_help_loading_range),
        )))
        if (showPhotoEffects) add(TipBubbleSection(stringResource(R.string.settings_help_effects), listOf(
            settingsHelpItem(R.string.settings_help_effects_switch, R.string.settings_help_effects_master),
            settingsHelpItem(R.string.photo_effects_open_editor, R.string.settings_help_effects_editor),
        )))
        add(TipBubbleSection(stringResource(R.string.settings_help_appearance), listOf(
            settingsHelpItem(R.string.light_dark_mode, R.string.settings_help_theme),
            settingsHelpItem(R.string.language, R.string.settings_help_language),
            settingsHelpItem(R.string.button_style, R.string.settings_help_skin),
            settingsHelpItem(R.string.allow_landscape, R.string.settings_help_allow_landscape),
            settingsHelpItem(R.string.haptic_feedback, R.string.settings_help_haptics),
            settingsHelpItem(R.string.keep_screen_on, R.string.settings_help_screen),
        )))
        add(TipBubbleSection(stringResource(R.string.settings_help_more), buildList {
            if (!isPro) add(settingsHelpItem(R.string.unlock_pro, R.string.settings_help_pro))
            if (showRenewal) add(settingsHelpItem(R.string.renew_action, R.string.settings_help_renew))
            add(settingsHelpItem(R.string.check_update, R.string.settings_help_update))
            if (isPro) add(settingsHelpItem(R.string.settings_view_code, R.string.settings_help_switch_device))
            add(settingsHelpItem(R.string.feedback, R.string.settings_help_feedback))
        }))
    }
    TipGuideBubble(
        anchorBounds = anchorBounds,
        onDismiss = onDismiss,
        panelAlignment = Alignment.TopStart,
        title = stringResource(R.string.settings_help_title),
        sections = sections,
        introduction = stringResource(R.string.settings_help_wheels),
    )
}

@Composable
private fun settingsHelpItem(labelRes: Int, textRes: Int) = TipBubbleItem(
    text = stringResource(textRes), label = stringResource(labelRes),
)

@Composable
private fun PhotoEffectSummaryItem(
    label: String,
    valueLines: List<String>,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(accentColor.copy(alpha = 0.07f))
            .border(1.dp, accentColor.copy(alpha = 0.18f), shape)
            .padding(horizontal = 9.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = accentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        valueLines.forEachIndexed { index, value ->
            if (index > 0) Spacer(Modifier.height(1.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun nextPhotoFilterSelections(
    filters: List<PhotoFilterPreset>,
    favoriteCatalogKeys: List<String>,
    rememberedIntensities: Map<String, Int>,
    selectedId: String?,
    enabled: Boolean,
    count: Int = PHOTO_EFFECTS_FORWARD_PREFETCH_COUNT,
    rememberedAdjustments: Map<String, LutAdjustments> = emptyMap(),
): List<PhotoFilterSelection> {
    if (!enabled || selectedId == null || count <= 0) return emptyList()
    val ordered = orderWithFavorites(
        items = filters,
        favoriteKeys = favoriteCatalogKeys,
        keyOf = { filter -> photoFilterCatalogKey(filter.id) ?: filter.id },
    )
    val selectedIndex = ordered.indexOfFirst { it.id == selectedId }
    if (selectedIndex < 0 || selectedIndex == ordered.lastIndex) return emptyList()
    return ordered.asSequence()
        .drop(selectedIndex + 1)
        .take(count)
        .map { preset ->
            val catalogKey = photoFilterCatalogKey(preset.id) ?: preset.id
            PhotoFilterSelection(
                preset = preset,
                intensityPercent = rememberedIntensities[catalogKey]
                    ?: DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT,
                lutAdjustments = photoFilterAdjustmentsFor(preset.id, rememberedAdjustments),
            )
        }
        .toList()
}

internal data class PhotoEffectFavoriteButtonPalette(
    val inactiveIcon: Color,
    val activeIcon: Color,
    val activeMaterial: Color,
)

internal fun photoEffectFavoriteButtonPalette(
    skin: SkinPreset,
    dark: Boolean,
    defaultInactiveIcon: Color,
    defaultActive: Color,
): PhotoEffectFavoriteButtonPalette = when (skin) {
    SkinPreset.FROSTED_GLASS -> PhotoEffectFavoriteButtonPalette(
        inactiveIcon = defaultInactiveIcon,
        activeIcon = defaultActive,
        activeMaterial = defaultActive,
    )

    SkinPreset.TITANIUM -> PhotoEffectFavoriteButtonPalette(
        inactiveIcon = if (dark) Color(0xFFE4ECEF) else Color(0xFF344149),
        activeIcon = if (dark) Color(0xFFFFE9C7) else Color(0xFF5A2800),
        activeMaterial = defaultActive,
    )

    SkinPreset.WOOD -> PhotoEffectFavoriteButtonPalette(
        inactiveIcon = if (dark) Color(0xFFF1D6A7) else Color(0xFF472A18),
        activeIcon = if (dark) Color(0xFFFFF0C7) else Color(0xFF4A210D),
        activeMaterial = defaultActive,
    )

    SkinPreset.CAMERA_CONTROLS -> PhotoEffectFavoriteButtonPalette(
        inactiveIcon = Color(0xFFD5D8DA),
        activeIcon = Color(0xFFFFE2A3),
        activeMaterial = defaultActive,
    )
}

@Composable
internal fun FavoriteToggleButton(
    favorite: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    description: String? = null,
    compact: Boolean = false,
    compactSize: Dp = 28.dp,
    readOnly: Boolean = false,
) {
    val palette = rememberPhotoEffectFavoriteButtonPalette()
    val markColor by animateColorAsState(
        targetValue = if (favorite) palette.activeIcon else palette.inactiveIcon,
        animationSpec = tween(180),
        label = "photoEffectFavoriteColor",
    )
    GlassButton(
        onClick = onClick,
        enabled = enabled && !readOnly,
        disabledAlpha = if (enabled) 1f else 0.45f,
        active = favorite,
        activeColor = palette.activeMaterial,
        activeOutline = true,
        // 钛合金凹刻与相机键帽丝印会重绘内容；显式传入同一动画色，确保实体材质
        // 与毛玻璃、木纹主题拥有一致的收藏过渡，同时保持各自合适的对比度。
        materialContentColor = markColor,
        shape = RoundedCornerShape(if (compact) 10.dp else 13.dp),
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.size(if (compact) compactSize else PHOTO_EFFECTS_CONTROL_HEIGHT),
    ) {
        AnimatedContent(
            targetState = favorite,
            transitionSpec = {
                (scaleIn(tween(190), initialScale = 0.55f) + fadeIn(tween(150))) togetherWith
                    (scaleOut(tween(130), targetScale = 0.72f) + fadeOut(tween(110)))
            },
            label = "photoEffectFavorite",
        ) { selected ->
            Icon(
                imageVector = if (selected) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                contentDescription = description ?: stringResource(
                    if (selected) R.string.photo_effect_favorite_remove
                    else R.string.photo_effect_favorite_add,
                ),
                tint = markColor,
                modifier = Modifier.size(if (compact) (compactSize - 10.dp).coerceAtLeast(16.dp) else 22.dp),
            )
        }
    }
}

@Composable
internal fun rememberPhotoEffectFavoriteButtonPalette(): PhotoEffectFavoriteButtonPalette {
    val colors = AppTheme.colors
    val buttonSkin = LocalButtonTexturePalette.current?.skin ?: SkinPreset.FROSTED_GLASS
    val buttonDark = colors.background.luminance() < 0.5f
    return remember(
        buttonSkin,
        buttonDark,
        colors.onSurfaceVariant,
        colors.accentOrange,
    ) {
        photoEffectFavoriteButtonPalette(
            skin = buttonSkin,
            dark = buttonDark,
            defaultInactiveIcon = colors.onSurfaceVariant,
            defaultActive = colors.accentOrange,
        )
    }
}

/** Draws a bitmap without distortion while its fitted bounds rotate inside a resizing viewport. */
@Composable
private fun FittedRotatingBitmap(
    image: ImageBitmap,
    rotationDegrees: Float,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    val accessibleModifier = if (description == null) {
        modifier
    } else {
        modifier.semantics { contentDescription = description }
    }
    androidx.compose.foundation.Canvas(accessibleModifier) {
        if (size.width <= 0f || size.height <= 0f || image.width <= 0 || image.height <= 0) {
            return@Canvas
        }
        val radians = Math.toRadians(rotationDegrees.toDouble())
        val cosine = abs(cos(radians)).toFloat()
        val sine = abs(sin(radians)).toFloat()
        val rotatedWidth = image.width * cosine + image.height * sine
        val rotatedHeight = image.width * sine + image.height * cosine
        val scale = minOf(size.width / rotatedWidth, size.height / rotatedHeight)
        val drawWidth = (image.width * scale).roundToInt().coerceAtLeast(1)
        val drawHeight = (image.height * scale).roundToInt().coerceAtLeast(1)
        val destinationOffset = IntOffset(
            x = ((size.width - drawWidth) / 2f).roundToInt(),
            y = ((size.height - drawHeight) / 2f).roundToInt(),
        )
        rotate(degrees = rotationDegrees, pivot = center) {
            drawImage(
                image = image,
                dstOffset = destinationOffset,
                dstSize = IntSize(drawWidth, drawHeight),
            )
        }
    }
}

@Composable
internal fun photoEffectFilterDisplayName(filter: PhotoFilterPreset): String =
    BuiltInPhotoFilters.nameResId(filter.id)?.let { stringResource(it) } ?: filter.name

@Composable
internal fun PhotoFrameWatermarkEditor(
    showFrame: Boolean = true,
    showWatermark: Boolean = true,
    favoriteEffects: List<FavoriteFrameWatermarkEffect>,
    borderEnabled: Boolean,
    preset: PhotoFramePreset,
    metadataSettings: PhotoFrameMetadataSettings,
    showLocationFields: Boolean = true,
    watermark: PhotoFrameWatermark,
    watermarkContentSource: PhotoFrameWatermark = watermark,
    isPro: Boolean,
    hapticsEnabled: Boolean,
    onBorderEnabledChanged: (Boolean) -> Unit,
    onPresetChanged: (PhotoFramePreset) -> Unit,
    onMetadataSettingsChanged: (PhotoFrameMetadataSettings) -> Unit,
    onWatermarkChanged: (PhotoFrameWatermark) -> Unit,
    onFavoriteWatermarkApplied: (PhotoFrameWatermark) -> Unit,
    onWatermarkPositionChanged: (PhotoFrameWatermarkPosition) -> Unit,
    onWatermarkTextCommitted: (String) -> Unit,
    imageImporting: Boolean,
    onFavoriteToggled: (PhotoFramePreset, PhotoFrameWatermark) -> Unit,
    onFavoriteUpdated: (PhotoFramePreset, PhotoFrameWatermark) -> Unit,
    onFavoriteImageMissing: () -> Unit,
    onProRequired: () -> Unit,
    onImageRequested: () -> Unit,
    debugBrandLabel: String? = null,
    onCycleDebugBrand: (() -> Unit)? = null,
) {
    val colors = AppTheme.colors
    val frameAccent = colors.accentOrange
    val watermarkAccent = colors.accentPurple
    val favoritePalette = rememberPhotoEffectFavoriteButtonPalette()
    val haptics = rememberHaptics(hapticsEnabled)
    val focusManager = LocalFocusManager.current
    val proLockInteractionSource = remember { MutableInteractionSource() }
    var metadataSettingsExpanded by remember { mutableStateOf(false) }
    var watermarkSettingsExpanded by remember { mutableStateOf(false) }
    val frameChoicesInCatalogOrder = listOf(
        PhotoFramePreset.MIST to stringResource(R.string.photo_frame_mist),
        PhotoFramePreset.CINEMA to stringResource(R.string.photo_frame_cinema),
        PhotoFramePreset.MINIMAL to stringResource(R.string.photo_frame_minimal),
        PhotoFramePreset.FROSTED to stringResource(R.string.photo_frame_frosted),
        PhotoFramePreset.PLAQUE to stringResource(R.string.photo_frame_plaque),
        PhotoFramePreset.IMMERSIVE to stringResource(R.string.photo_frame_immersive),
        PhotoFramePreset.BRAND_INSET to stringResource(R.string.photo_frame_brand_inset),
        PhotoFramePreset.BRAND_GALLERY to stringResource(R.string.photo_frame_brand_gallery),
        PhotoFramePreset.CLASSIC_SIGNATURE to
            stringResource(R.string.photo_frame_classic_signature),
        PhotoFramePreset.GALLERY_MAT to stringResource(R.string.photo_frame_gallery_mat),
        PhotoFramePreset.COLOR_ARCHIVE to stringResource(R.string.photo_frame_color_archive),
        PhotoFramePreset.FILM_GALLERY to stringResource(R.string.photo_frame_film_gallery),
        PhotoFramePreset.FILM_EDGE to stringResource(R.string.photo_frame_film_edge),
        PhotoFramePreset.FILM_NEGATIVE to stringResource(R.string.photo_frame_film_negative),
        PhotoFramePreset.PARAMETER_POSTER to stringResource(R.string.photo_frame_parameter_poster),
    )
    val frameLabels = frameChoicesInCatalogOrder.toMap()
    val favoriteByPreset = favoriteEffects.associateBy { it.framePreset }
    val orderedFramePresets = orderWithFavorites(
        items = frameChoicesInCatalogOrder.map { it.first },
        favoriteKeys = favoriteEffects.map { it.framePreset },
        keyOf = { it },
    )
    val frameOffLabel = stringResource(R.string.photo_frame_off)
    val frameOptionPresets: List<PhotoFramePreset?> =
        listOf(null) + orderedFramePresets
    val fontChoices = listOf(
        PhotoFrameWatermarkFont.SIGNATURE to stringResource(R.string.photo_frame_font_signature),
        PhotoFrameWatermarkFont.ELEGANT to stringResource(R.string.photo_frame_font_elegant),
        PhotoFrameWatermarkFont.CALLIGRAPHY to stringResource(R.string.photo_frame_font_calligraphy),
        PhotoFrameWatermarkFont.SIMPLE to stringResource(R.string.photo_frame_font_simple),
        PhotoFrameWatermarkFont.BOLD to stringResource(R.string.photo_frame_font_bold),
    )
    val sizeChoices = remember {
        (MAX_PHOTO_FRAME_WATERMARK_SIZE_PERCENT downTo
            MIN_PHOTO_FRAME_WATERMARK_SIZE_PERCENT)
            .map { percent -> percent to "$percent%" }
    }
    val positionChoices = listOf(
        PhotoFrameWatermarkPosition.AUTO to stringResource(R.string.photo_frame_position_auto),
        PhotoFrameWatermarkPosition.LEFT to stringResource(R.string.photo_frame_position_left),
        PhotoFrameWatermarkPosition.CENTER to stringResource(R.string.photo_frame_position_center),
        PhotoFrameWatermarkPosition.RIGHT to stringResource(R.string.photo_frame_position_right),
        PhotoFrameWatermarkPosition.PHOTO_TOP_LEFT to stringResource(R.string.photo_frame_position_photo_top_left),
        PhotoFrameWatermarkPosition.PHOTO_TOP_CENTER to stringResource(R.string.photo_frame_position_photo_top_center),
        PhotoFrameWatermarkPosition.PHOTO_TOP_RIGHT to stringResource(R.string.photo_frame_position_photo_top_right),
        PhotoFrameWatermarkPosition.PHOTO_CENTER to stringResource(R.string.photo_frame_position_photo_center),
        PhotoFrameWatermarkPosition.PHOTO_BOTTOM_LEFT to stringResource(R.string.photo_frame_position_photo_bottom_left),
        PhotoFrameWatermarkPosition.PHOTO_BOTTOM_CENTER to stringResource(R.string.photo_frame_position_photo_bottom_center),
        PhotoFrameWatermarkPosition.PHOTO_BOTTOM_RIGHT to stringResource(R.string.photo_frame_position_photo_bottom_right),
    )
    val photoPositionChoices = positionChoices.filter { it.first.isPhotoPlacement() }
    val textPositionChoices = if (borderEnabled) positionChoices else photoPositionChoices
    val contentChoices = listOf(
        PhotoFrameWatermarkContent.TEXT to stringResource(R.string.photo_frame_content_text),
        PhotoFrameWatermarkContent.IMAGE to stringResource(R.string.photo_frame_content_image),
    )
    val colorChoices = listOf(
        PhotoFrameWatermarkColor.ADAPTIVE to stringResource(R.string.photo_frame_color_adaptive),
        PhotoFrameWatermarkColor.WHITE to stringResource(R.string.photo_frame_color_white),
        PhotoFrameWatermarkColor.BLACK to stringResource(R.string.photo_frame_color_black),
        PhotoFrameWatermarkColor.GOLD to stringResource(R.string.photo_frame_color_gold),
        PhotoFrameWatermarkColor.MIST_BLUE to stringResource(R.string.photo_frame_color_mist_blue),
        PhotoFrameWatermarkColor.ROSE_GOLD to stringResource(R.string.photo_frame_color_rose_gold),
    )
    val opacityChoices = remember {
        (MAX_PHOTO_FRAME_WATERMARK_OPACITY_PERCENT downTo
            MIN_PHOTO_FRAME_WATERMARK_OPACITY_PERCENT)
            .map { percent -> percent to "$percent%" }
    }
    val effectChoices = listOf(
        PhotoFrameWatermarkEffect.AUTO to stringResource(R.string.photo_frame_effect_auto),
        PhotoFrameWatermarkEffect.NONE to stringResource(R.string.photo_frame_effect_none),
        PhotoFrameWatermarkEffect.SHADOW to stringResource(R.string.photo_frame_effect_shadow),
        PhotoFrameWatermarkEffect.OUTLINE to stringResource(R.string.photo_frame_effect_outline),
    )
    val watermarkEnabledChoices = listOf(
        false to stringResource(R.string.photo_frame_off),
        true to stringResource(R.string.photo_frame_on),
    )

    LaunchedEffect(borderEnabled) {
        if (!borderEnabled) metadataSettingsExpanded = false
    }
    LaunchedEffect(watermark.enabled) {
        if (!watermark.enabled) watermarkSettingsExpanded = false
    }
    BackHandler(enabled = metadataSettingsExpanded) {
        metadataSettingsExpanded = false
    }
    BackHandler(enabled = watermarkSettingsExpanded) {
        watermarkSettingsExpanded = false
    }

    fun commitWatermarkChange(updated: PhotoFrameWatermark) {
        onWatermarkChanged(updated)
        if (borderEnabled && preset in favoriteByPreset) {
            onFavoriteUpdated(preset, updated)
        }
    }

    fun commitWatermarkPosition(position: PhotoFrameWatermarkPosition) {
        onWatermarkPositionChanged(position)
        if (borderEnabled && preset in favoriteByPreset) {
            onFavoriteUpdated(preset, watermark.copy(position = position))
        }
    }

    PhotoColorEffectGroup(showFrame || showWatermark, spacing = 0.dp) {
        SettingsCard(
            borderColor = frameAccent.copy(alpha = 0.24f),
            tintColor = frameAccent,
        ) {
            PhotoColorEffectGroup(showFrame, spacing = 0.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReleaseCommitWheel(
                        options = frameOptionPresets,
                        selected = preset.takeIf { borderEnabled },
                        optionLabel = { framePreset ->
                            if (framePreset == null) {
                                frameOffLabel
                            } else {
                                checkNotNull(frameLabels[framePreset])
                            }
                        },
                        favoriteOption = { framePreset ->
                            framePreset != null && framePreset in favoriteByPreset
                        },
                        favoriteIconColor = favoritePalette.activeIcon,
                        onValueCommitted = { selectedPreset ->
                            focusManager.clearFocus()
                            if (selectedPreset == null) {
                                onBorderEnabledChanged(false)
                            } else {
                                val favorite = favoriteByPreset[selectedPreset]
                                val favoriteWatermark = favorite?.takeIf { showWatermark }?.applyTo(
                                    current = watermark,
                                    contentSource = watermarkContentSource,
                                )
                                if (showWatermark && favorite != null && favoriteWatermark == null) {
                                    onFavoriteImageMissing()
                                    return@ReleaseCommitWheel
                                }
                                onPresetChanged(selectedPreset)
                                favoriteWatermark?.let(onFavoriteWatermarkApplied)
                                onBorderEnabledChanged(true)
                            }
                        },
                        onDetent = haptics::tick,
                        label = stringResource(R.string.photo_frame_style_short),
                        wheelHeight = PHOTO_EFFECTS_CONTROL_HEIGHT,
                        accentColor = frameAccent,
                        modifier = Modifier.weight(PHOTO_EFFECTS_PRIMARY_WHEEL_WEIGHT),
                    )
                    // Metadata controls describe the frame configuration, not the fields currently
                    // present in one EXIF payload. They therefore stay available while EXIF is loading.
                    val metadataLabel = stringResource(R.string.photo_frame_metadata_button)
                    ReleaseCommitWheel(
                        options = listOf(Unit),
                        selected = Unit,
                        optionLabel = { metadataLabel },
                        onValueCommitted = {},
                        onActivated = {
                            haptics.tick()
                            metadataSettingsExpanded = !metadataSettingsExpanded
                        },
                        enabled = borderEnabled,
                        wheelHeight = PHOTO_EFFECTS_CONTROL_HEIGHT,
                        showDragHint = false,
                        accentColor = frameAccent,
                        emphasized = metadataSettingsExpanded,
                        modifier = Modifier.weight(PHOTO_EFFECTS_SECONDARY_WHEEL_WEIGHT),
                    )
                    FavoriteToggleButton(
                        favorite = borderEnabled && preset in favoriteByPreset,
                        enabled = borderEnabled,
                        onClick = {
                            haptics.tick()
                            onFavoriteToggled(preset, watermark)
                        },
                    )
                }

                PhotoColorEffectGroup(
                    visible = borderEnabled && metadataSettingsExpanded,
                    spacing = 0.dp,
                ) {
                    PhotoFrameMetadataInlineSettings(
                        preset = preset,
                        settings = metadataSettings,
                        showLocationFields = showLocationFields,
                        onSettingsChanged = onMetadataSettingsChanged,
                        onDetent = haptics::tick,
                        debugBrandLabel = debugBrandLabel,
                        onCycleDebugBrand = onCycleDebugBrand,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

            }
            PhotoColorEffectGroup(showWatermark, spacing = 0.dp) {
                PhotoColorEffectGroup(showFrame, spacing = 0.dp) {
                    Spacer(Modifier.height(8.dp))
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(watermarkAccent.copy(alpha = 0.055f))
                        .border(
                            1.dp,
                            watermarkAccent.copy(alpha = 0.18f),
                            RoundedCornerShape(12.dp),
                        )
                        .padding(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            ReleaseCommitWheel(
                                options = watermarkEnabledChoices,
                                selected = watermarkEnabledChoices.first { it.first == watermark.enabled },
                                optionLabel = { it.second },
                                onValueCommitted = {
                                    focusManager.clearFocus()
                                    commitWatermarkChange(watermark.copy(enabled = it.first))
                                },
                                onDetent = haptics::tick,
                                label = stringResource(R.string.photo_frame_watermark_short),
                                enabled = isPro,
                                wheelHeight = PHOTO_EFFECTS_CONTROL_HEIGHT,
                                accentColor = watermarkAccent,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (!isPro) {
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .clip(RoundedCornerShape(13.dp))
                                        .clickable(
                                            interactionSource = proLockInteractionSource,
                                            indication = null,
                                            onClick = onProRequired,
                                        ),
                                )
                            }
                        }
                        val watermarkSettingsLabel =
                            stringResource(R.string.photo_frame_watermark_settings_button)
                        ReleaseCommitWheel(
                            options = listOf(Unit),
                            selected = Unit,
                            optionLabel = { watermarkSettingsLabel },
                            onValueCommitted = {},
                            onActivated = {
                                haptics.tick()
                                watermarkSettingsExpanded = !watermarkSettingsExpanded
                            },
                            enabled = watermark.enabled,
                            wheelHeight = PHOTO_EFFECTS_CONTROL_HEIGHT,
                            showDragHint = false,
                            accentColor = watermarkAccent,
                            emphasized = watermarkSettingsExpanded,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    PhotoColorEffectGroup(
                        visible = watermark.enabled && watermarkSettingsExpanded,
                        spacing = 0.dp,
                    ) {
                        Column(
                            modifier = Modifier
                                .clickable(
                                    enabled = !isPro,
                                    interactionSource = proLockInteractionSource,
                                    indication = null,
                                    onClick = onProRequired,
                                )
                                .padding(top = 10.dp),
                        ) {
                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                val contentWheelWidth = (maxWidth - 8.dp) / 3f
                                val editorWidth = maxWidth - contentWheelWidth - 8.dp
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ReleaseCommitWheel(
                                        options = contentChoices,
                                        selected = contentChoices.first { it.first == watermark.content },
                                        optionLabel = { it.second },
                                        onValueCommitted = { choice ->
                                            focusManager.clearFocus()
                                            when (choice.first) {
                                                PhotoFrameWatermarkContent.TEXT -> commitWatermarkChange(
                                                    watermark.copy(content = PhotoFrameWatermarkContent.TEXT)
                                                )
                                                PhotoFrameWatermarkContent.IMAGE -> {
                                                    if (watermark.imageHash == null) {
                                                        onImageRequested()
                                                    } else {
                                                        commitWatermarkChange(
                                                            watermark.copy(
                                                                content = PhotoFrameWatermarkContent.IMAGE,
                                                            )
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                        onDetent = haptics::tick,
                                        label = stringResource(R.string.photo_frame_watermark_content),
                                        enabled = isPro && !imageImporting,
                                        wheelHeight = 34.dp,
                                        cornerRadius = 10.dp,
                                        optionFontSize = 12.sp,
                                        optionFontWeight = FontWeight.Medium,
                                        accentColor = watermarkAccent,
                                        modifier = Modifier.width(contentWheelWidth),
                                    )
                                    if (watermark.content == PhotoFrameWatermarkContent.TEXT) {
                                        WatermarkTextField(
                                            value = watermark.text,
                                            enabled = isPro,
                                            onValueChange = { value ->
                                                onWatermarkChanged(
                                                    watermark.copy(
                                                        text = limitPhotoFrameWatermarkText(value)
                                                    )
                                                )
                                            },
                                            onEditingFinished = onWatermarkTextCommitted,
                                            modifier = Modifier.width(editorWidth),
                                        )
                                    } else {
                                        val replaceLabel = stringResource(R.string.photo_frame_replace_image)
                                        ReleaseCommitWheel(
                                            options = listOf(replaceLabel),
                                            selected = replaceLabel,
                                            optionLabel = { it },
                                            onValueCommitted = {},
                                            onActivated = onImageRequested,
                                            enabled = isPro && !imageImporting,
                                            wheelHeight = 34.dp,
                                            cornerRadius = 10.dp,
                                            optionFontSize = 12.sp,
                                            optionFontWeight = FontWeight.Medium,
                                            showDragHint = false,
                                            accentColor = watermarkAccent,
                                            centerIcon = if (imageImporting) {
                                                { tint -> CircularProgressIndicator(
                                                        color = tint, strokeWidth = 1.5.dp,
                                                        modifier = Modifier.size(12.dp),
                                                    ) }
                                            } else null,
                                            modifier = Modifier.width(editorWidth),
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                val availableWidth = maxWidth - 16.dp
                                val nameWheelWidth = availableWidth * 0.42f
                                val valueWheelWidth = availableWidth * 0.29f
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (watermark.content == PhotoFrameWatermarkContent.TEXT) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            ReleaseCommitWheel(
                                                options = fontChoices,
                                                selected = fontChoices.first { it.first == watermark.font },
                                                optionLabel = { it.second },
                                                onValueCommitted = {
                                                    focusManager.clearFocus()
                                                    commitWatermarkChange(watermark.copy(font = it.first))
                                                },
                                                onDetent = haptics::tick,
                                                label = stringResource(R.string.photo_frame_watermark_font),
                                                enabled = isPro,
                                                wheelHeight = 34.dp,
                                                cornerRadius = 10.dp,
                                                optionFontSize = 12.sp,
                                                optionFontWeight = FontWeight.Medium,
                                                accentColor = watermarkAccent,
                                                modifier = Modifier.width(nameWheelWidth),
                                            )
                                            ReleaseCommitWheel(
                                                options = sizeChoices,
                                                selected = sizeChoices.first { it.first == watermark.sizePercent },
                                                optionLabel = { it.second },
                                                onValueCommitted = {
                                                    focusManager.clearFocus()
                                                    commitWatermarkChange(watermark.copy(sizePercent = it.first))
                                                },
                                                onDetent = haptics::tick,
                                                label = stringResource(R.string.photo_frame_watermark_size),
                                                enabled = isPro,
                                                wheelHeight = 34.dp,
                                                cornerRadius = 10.dp,
                                                optionFontSize = 12.sp,
                                                optionFontWeight = FontWeight.Medium,
                                                accentColor = watermarkAccent,
                                                modifier = Modifier.width(valueWheelWidth),
                                            )
                                            ReleaseCommitWheel(
                                                options = opacityChoices,
                                                selected = opacityChoices.first {
                                                    it.first == watermark.opacityPercent
                                                },
                                                optionLabel = { it.second },
                                                onValueCommitted = {
                                                    focusManager.clearFocus()
                                                    commitWatermarkChange(
                                                        watermark.copy(opacityPercent = it.first)
                                                    )
                                                },
                                                onDetent = haptics::tick,
                                                label = stringResource(R.string.photo_frame_watermark_opacity),
                                                enabled = isPro,
                                                wheelHeight = 34.dp,
                                                cornerRadius = 10.dp,
                                                optionFontSize = 12.sp,
                                                optionFontWeight = FontWeight.Medium,
                                                accentColor = watermarkAccent,
                                                modifier = Modifier.width(valueWheelWidth),
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            ReleaseCommitWheel(
                                                options = textPositionChoices,
                                                selected = textPositionChoices.firstOrNull {
                                                    it.first == watermark.position
                                                } ?: photoPositionChoices.last(),
                                                optionLabel = { it.second },
                                                onValueCommitted = {
                                                    focusManager.clearFocus()
                                                    commitWatermarkPosition(it.first)
                                                },
                                                onDetent = haptics::tick,
                                                label = stringResource(R.string.photo_frame_watermark_position),
                                                enabled = isPro,
                                                wheelHeight = 34.dp,
                                                cornerRadius = 10.dp,
                                                optionFontSize = 12.sp,
                                                optionFontWeight = FontWeight.Medium,
                                                accentColor = watermarkAccent,
                                                modifier = Modifier.width(nameWheelWidth),
                                            )
                                            ReleaseCommitWheel(
                                                options = colorChoices,
                                                selected = colorChoices.first { it.first == watermark.color },
                                                optionLabel = { it.second },
                                                onValueCommitted = {
                                                    focusManager.clearFocus()
                                                    commitWatermarkChange(watermark.copy(color = it.first))
                                                },
                                                onDetent = haptics::tick,
                                                label = stringResource(R.string.photo_frame_watermark_color),
                                                enabled = isPro,
                                                wheelHeight = 34.dp,
                                                cornerRadius = 10.dp,
                                                optionFontSize = 12.sp,
                                                optionFontWeight = FontWeight.Medium,
                                                accentColor = watermarkAccent,
                                                modifier = Modifier.width(valueWheelWidth),
                                            )
                                            ReleaseCommitWheel(
                                                options = effectChoices,
                                                selected = effectChoices.first { it.first == watermark.effect },
                                                optionLabel = { it.second },
                                                onValueCommitted = {
                                                    focusManager.clearFocus()
                                                    commitWatermarkChange(watermark.copy(effect = it.first))
                                                },
                                                onDetent = haptics::tick,
                                                label = stringResource(R.string.photo_frame_watermark_effect),
                                                enabled = isPro,
                                                wheelHeight = 34.dp,
                                                cornerRadius = 10.dp,
                                                optionFontSize = 12.sp,
                                                optionFontWeight = FontWeight.Medium,
                                                accentColor = watermarkAccent,
                                                modifier = Modifier.width(valueWheelWidth),
                                            )
                                        }
                                    } else {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            ReleaseCommitWheel(
                                                options = sizeChoices,
                                                selected = sizeChoices.first {
                                                    it.first == watermark.sizePercent
                                                },
                                                optionLabel = { it.second },
                                                onValueCommitted = {
                                                    commitWatermarkChange(
                                                        watermark.copy(sizePercent = it.first)
                                                    )
                                                },
                                                onDetent = haptics::tick,
                                                label = stringResource(R.string.photo_frame_watermark_size),
                                                enabled = isPro,
                                                wheelHeight = 34.dp,
                                                cornerRadius = 10.dp,
                                                optionFontSize = 12.sp,
                                                optionFontWeight = FontWeight.Medium,
                                                accentColor = watermarkAccent,
                                                modifier = Modifier.width(valueWheelWidth),
                                            )
                                            ReleaseCommitWheel(
                                                options = opacityChoices,
                                                selected = opacityChoices.first {
                                                    it.first == watermark.opacityPercent
                                                },
                                                optionLabel = { it.second },
                                                onValueCommitted = {
                                                    commitWatermarkChange(
                                                        watermark.copy(opacityPercent = it.first)
                                                    )
                                                },
                                                onDetent = haptics::tick,
                                                label = stringResource(R.string.photo_frame_watermark_opacity),
                                                enabled = isPro,
                                                wheelHeight = 34.dp,
                                                cornerRadius = 10.dp,
                                                optionFontSize = 12.sp,
                                                optionFontWeight = FontWeight.Medium,
                                                accentColor = watermarkAccent,
                                                modifier = Modifier.width(valueWheelWidth),
                                            )
                                            ReleaseCommitWheel(
                                                options = photoPositionChoices,
                                                selected = photoPositionChoices.first {
                                                    it.first == watermark.position
                                                },
                                                optionLabel = { it.second },
                                                onValueCommitted = {
                                                    commitWatermarkPosition(it.first)
                                                },
                                                onDetent = haptics::tick,
                                                label = stringResource(R.string.photo_frame_watermark_position),
                                                enabled = isPro,
                                                wheelHeight = 34.dp,
                                                cornerRadius = 10.dp,
                                                optionFontSize = 12.sp,
                                                optionFontWeight = FontWeight.Medium,
                                                accentColor = watermarkAccent,
                                                modifier = Modifier.width(nameWheelWidth),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun PhotoFrameMetadataInlineSettings(
    preset: PhotoFramePreset,
    settings: PhotoFrameMetadataSettings,
    showLocationFields: Boolean,
    onSettingsChanged: (PhotoFrameMetadataSettings) -> Unit,
    onDetent: () -> Unit,
    modifier: Modifier = Modifier,
    debugBrandLabel: String? = null,
    onCycleDebugBrand: (() -> Unit)? = null,
) {
    val colors = AppTheme.colors
    val datePatterns = PHOTO_FRAME_DATE_PATTERNS
    val timePatterns = PHOTO_FRAME_TIME_PATTERNS
    val bringIntoViewRequester = remember { BringIntoViewRequester() }

    LaunchedEffect(Unit) {
        delay(180)
        bringIntoViewRequester.bringIntoView()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .bringIntoViewRequester(bringIntoViewRequester)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.glassSurface.copy(alpha = 0.58f))
            .border(1.dp, colors.glassPanelBorder, RoundedCornerShape(12.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PhotoColorEffectGroup(
            visible = preset != PhotoFramePreset.IMMERSIVE,
            spacing = 0.dp,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ReleaseCommitWheel(
                    options = remember { (MAX_PHOTO_FRAME_WIDTH_PERCENT downTo MIN_PHOTO_FRAME_WIDTH_PERCENT step PHOTO_FRAME_WIDTH_STEP).toList() },
                    selected = settings.widthPercent,
                    optionLabel = { "$it%" },
                    onValueCommitted = { onSettingsChanged(settings.copy(widthPercent = it)) },
                    onDetent = onDetent,
                    enabled = preset != PhotoFramePreset.IMMERSIVE,
                    label = stringResource(R.string.photo_frame_width),
                    wheelHeight = 34.dp,
                    cornerRadius = 10.dp,
                    optionFontSize = 12.sp,
                    optionFontWeight = FontWeight.Medium,
                    accentColor = colors.accentOrange,
                    modifier = Modifier.fillMaxWidth(),
                )
                PhotoColorEffectGroup(
                    visible = preset.supportsBackdropControls(),
                    spacing = 0.dp,
                ) {
                    // Switching presets discards any unfinished gesture belonging to the old settings.
                    key(preset) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val levels = remember { (200 downTo 0 step 10).toList() }
                            ReleaseCommitWheel(options = levels, selected = settings.backgroundBlurPercent,
                                optionLabel = { "$it%" }, label = stringResource(R.string.photo_frame_background_blur),
                                onValueCommitted = { onSettingsChanged(settings.copy(backgroundBlurPercent = it)) },
                                onDetent = onDetent, enabled = preset.supportsBackdropControls(),
                                wheelHeight = 34.dp, cornerRadius = 10.dp,
                                optionFontSize = 12.sp, optionFontWeight = FontWeight.Medium,
                                accentColor = colors.accentOrange, modifier = Modifier.weight(1f))
                            ReleaseCommitWheel(options = levels, selected = settings.backgroundMaskPercent,
                                optionLabel = { "$it%" }, label = stringResource(R.string.photo_frame_background_mask),
                                onValueCommitted = { onSettingsChanged(settings.copy(backgroundMaskPercent = it)) },
                                onDetent = onDetent, enabled = preset.supportsBackdropControls(),
                                wheelHeight = 34.dp, cornerRadius = 10.dp,
                                optionFontSize = 12.sp, optionFontWeight = FontWeight.Medium,
                                accentColor = colors.accentOrange, modifier = Modifier.weight(1f))
                        }
                    }
                }
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)
                        .height(1.dp).background(colors.glassPanelBorder)
                )
            }
        }
        if (com.ztransfer.BuildConfig.DEBUG && debugBrandLabel != null && onCycleDebugBrand != null) {
            FilterChip(
                label = debugBrandLabel,
                selected = true,
                onClick = { onDetent(); onCycleDebugBrand() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        val choices = listOfNotNull(
            Triple(R.string.photo_frame_metadata_brand, settings.showBrand) {
                settings.nextBrandStyle()
            },
            Triple(R.string.photo_frame_metadata_model, settings.showModel) {
                settings.copy(showModel = !settings.showModel)
            },
            Triple(R.string.photo_frame_metadata_lens_model, settings.showLensModel) {
                settings.copy(showLensModel = !settings.showLensModel)
            },
            Triple(R.string.photo_frame_metadata_focal_length, settings.showFocalLength) {
                settings.copy(showFocalLength = !settings.showFocalLength)
            },
            Triple(R.string.photo_frame_metadata_exposure, settings.showExposure) {
                settings.copy(showExposure = !settings.showExposure)
            },
            Triple(R.string.photo_frame_metadata_coordinates, settings.showCoordinates) {
                settings.copy(showCoordinates = !settings.showCoordinates)
            }.takeIf { showLocationFields },
            Triple(R.string.photo_frame_metadata_altitude, settings.showAltitude) {
                settings.copy(showAltitude = !settings.showAltitude)
            }.takeIf { showLocationFields },
            Triple(R.string.photo_frame_metadata_city, settings.showCity) {
                settings.copy(showCity = !settings.showCity)
            }.takeIf { showLocationFields },
            Triple(R.string.photo_frame_metadata_region, settings.showRegion) {
                settings.copy(showRegion = !settings.showRegion)
            }.takeIf { showLocationFields },
        )
        choices.chunked(3).forEach { rowChoices ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowChoices.forEach { (label, selected, update) ->
                    val title = if (label == R.string.photo_frame_metadata_brand && selected) {
                        stringResource(if (settings.brandStyle == PhotoFrameBrandStyle.LOGO) R.string.photo_frame_metadata_brand_logo else R.string.photo_frame_metadata_brand_text)
                    } else stringResource(label)
                    FilterChip(
                        label = title,
                        selected = selected,
                        onClick = { onDetent(); onSettingsChanged(update()) },
                        accentColor = colors.accentOrange,
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(3 - rowChoices.size) { Spacer(Modifier.weight(1f)) }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            MetadataFormatWheel(
                title = stringResource(R.string.photo_frame_metadata_date_format),
                enabled = settings.showDate,
                patterns = datePatterns,
                selectedPattern = settings.datePattern,
                example = ::photoFrameDatePatternExample,
                onDisabled = { onSettingsChanged(settings.copy(showDate = false)) },
                onPatternSelected = {
                    onSettingsChanged(settings.copy(showDate = true, datePattern = it))
                },
                onDetent = onDetent,
                modifier = Modifier.weight(1f),
            )
            MetadataFormatWheel(
                title = stringResource(R.string.photo_frame_metadata_time_format),
                enabled = settings.showTime,
                patterns = timePatterns,
                selectedPattern = settings.timePattern,
                example = ::photoFrameTimePatternExample,
                onDisabled = { onSettingsChanged(settings.copy(showTime = false)) },
                onPatternSelected = {
                    onSettingsChanged(settings.copy(showTime = true, timePattern = it))
                },
                onDetent = onDetent,
                modifier = Modifier.weight(1f),
            )
        }

    }
}

@Composable
private fun MetadataFormatWheel(
    title: String,
    enabled: Boolean,
    patterns: List<String>,
    selectedPattern: String,
    example: (String) -> String,
    onDisabled: () -> Unit,
    onPatternSelected: (String) -> Unit,
    onDetent: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val accent = colors.accentOrange
    val offLabel = stringResource(R.string.photo_frame_off)
    val options: List<String?> = listOf(null) + patterns
    val selected = when {
        !enabled -> options.first()
        else -> selectedPattern.takeIf { it in patterns } ?: options[1]
    }

    ReleaseCommitWheel(
        options = options,
        selected = selected,
        optionLabel = { pattern -> pattern?.let(example) ?: offLabel },
        onValueCommitted = { pattern ->
            if (pattern == null) onDisabled() else onPatternSelected(pattern)
        },
        onDetent = onDetent,
        label = title,
        wheelHeight = 34.dp,
        cornerRadius = 10.dp,
        optionFontSize = 12.sp,
        optionFontWeight = FontWeight.Medium,
        accentColor = accent,
        modifier = modifier,
    )
}

/**
 * 只监听没有被输入框、按钮或滚动消费的轻点；因此点空白可收起键盘，点输入框本身不会
 * 被父层抢走焦点，拖动页面也不会误触发。
 */
internal fun Modifier.clearFocusOnBackgroundTap(
    enabled: Boolean,
    clearFocus: () -> Unit,
): Modifier = pointerInput(enabled) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = true)
        if (waitForUpOrCancellation() != null) clearFocus()
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun WatermarkTextField(
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    onEditingFinished: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val focusManager = LocalFocusManager.current
    val contentAlpha = if (enabled) 1f else 0.52f
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    var wasFocused by remember { mutableStateOf(false) }
    var fieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = value,
                selection = TextRange(value.length),
            )
        )
    }
    LaunchedEffect(value) {
        if (value != fieldValue.text) {
            fieldValue = TextFieldValue(value, TextRange(value.length))
        }
    }
    LaunchedEffect(focused) {
        if (focused) {
            // 等 BasicTextField 处理完本次点按，再把首次进入编辑的光标放到末尾。
            withFrameNanos { }
            fieldValue = fieldValue.copy(selection = TextRange(fieldValue.text.length))
            delay(180)
            bringIntoViewRequester.bringIntoView()
        }
    }
    val textStyle = MaterialTheme.typography.bodyMedium.copy(
        color = colors.onBackground.copy(alpha = contentAlpha),
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.Center,
    )
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier.height(34.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = fieldValue,
            onValueChange = { updated ->
                val limited = limitPhotoFrameWatermarkText(updated.text)
                fieldValue = updated.copy(
                    text = limited,
                    selection = TextRange(
                        updated.selection.start.coerceIn(0, limited.length),
                        updated.selection.end.coerceIn(0, limited.length),
                    ),
                )
                onValueChange(limited)
            },
            enabled = enabled,
            singleLine = true,
            textStyle = textStyle,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            interactionSource = interactionSource,
            decorationBox = { innerField ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { innerField() }
            },
            modifier = Modifier
                .bringIntoViewRequester(bringIntoViewRequester)
                .onFocusChanged { state ->
                    if (state.isFocused) {
                        wasFocused = true
                    } else if (wasFocused) {
                        wasFocused = false
                        val committed = fieldValue.text.ifBlank {
                            DEFAULT_PHOTO_FRAME_WATERMARK_TEXT
                        }
                        if (committed != fieldValue.text) {
                            fieldValue = TextFieldValue(
                                committed,
                                TextRange(committed.length),
                            )
                            onValueChange(committed)
                        }
                        onEditingFinished(committed)
                    }
                }
                .fillMaxSize()
                .clip(shape)
                .background(colors.glassSurface.copy(alpha = colors.glassSurface.alpha * contentAlpha))
                .border(
                    width = if (focused) 1.5.dp else 1.dp,
                    color = if (focused) colors.accentBlue
                        else colors.glassPanelBorder.copy(alpha = contentAlpha),
                    shape = shape,
                )
                .padding(horizontal = 10.dp),
        )
    }
}

@Composable
private fun PhotoEffectsPreviewLoadingPlaceholder() {
    val colors = AppTheme.colors
    val pulse = rememberInfiniteTransition(label = "photoEffectsPreviewLoading")
    val highlightAlpha by pulse.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.62f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "photoEffectsPreviewLoadingAlpha",
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(PHOTO_EFFECTS_PREVIEW_LANDSCAPE_ASPECT_RATIO)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.glassSurface.copy(alpha = highlightAlpha)),
    ) {
        CircularProgressIndicator(
            color = colors.accentBlue.copy(alpha = 0.76f),
            strokeWidth = 2.dp,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
internal fun PhotoEffectsRenderedPreview(
    source: Bitmap,
    sourceName: String = "",
    grain: PhotoGrainSettings = PhotoGrainSettings.OFF,
    resetOnSourceChange: Boolean = false,
    metadata: PhotoFrameMetadata = EMPTY_PHOTO_EFFECTS_PREVIEW_METADATA,
    sourceRotationQuarterTurns: Int,
    requestedRotationQuarterTurns: Int,
    requestedPortrait: Boolean,
    onRotate: (() -> Unit)?,
    borderEnabled: Boolean,
    preset: PhotoFramePreset,
    metadataSettings: PhotoFrameMetadataSettings = defaultPhotoFrameMetadataSettings(preset),
    previewPlaceholders: Boolean = true,
    watermark: PhotoFrameWatermark,
    filter: PhotoFilterSelection? = null,
    prefetchFilters: List<PhotoFilterSelection> = emptyList(),
    onOpen: ((Bitmap, Rect, () -> Bitmap?) -> Unit)?,
    constrainToAvailableHeight: Boolean = false,
) {
    val comparisonHaptics = rememberHaptics(LocalHapticsEnabled.current)
    val colors = AppTheme.colors
    val context = LocalContext.current
    val placeLookupAllowed by remember(context) {
        com.ztransfer.frame.PhotoFrameLocationResolver.availability(context)
    }.collectAsState(initial = false)

    // 相机缩略图升级为 FHD 时保留旧效果帧；本地工作台换照片则按源重置，避免串图。
    // 所有入口都等待完整成片，不能先显示未经处理的 FHD，再跳成当前效果。
    val sourceRenderIdentity: Any = if (resetOnSourceChange) source else Unit
    val rendered = remember(sourceRenderIdentity) {
        mutableStateOf<RenderedPhotoEffectsPreview?>(null)
    }
    var previewFailed by remember(sourceRenderIdentity) { mutableStateOf(false) }
    var previewBounds by remember { mutableStateOf<Rect?>(null) }
    var showUnfiltered by remember(source) { mutableStateOf(false) }
    val requestedFrameLayout = remember(borderEnabled, preset, metadataSettings, watermark) {
        PhotoEffectsPreviewFrameLayout.from(
            borderEnabled = borderEnabled,
            preset = preset,
            metadataSettings = metadataSettings,
            watermark = watermark,
        )
    }
    val normalizedGrain = grain.normalized()
    val grainSeed = remember(sourceName) { photoGrainSeed(sourceName) }
    val hasColorEffects = filter != null || normalizedGrain.isEnabled
    val currentFilterKey = PhotoEffectsPreviewCacheKey.from(filter)
    val currentRenderKey = PhotoEffectsPreviewCacheKey.from(filter, normalizedGrain, grainSeed)
    val previewCaches = remember(
        source,
        metadata,
        sourceRotationQuarterTurns,
        borderEnabled,
        preset,
        metadataSettings,
        placeLookupAllowed.takeIf { metadataSettings.showCity || metadataSettings.showRegion },
        previewPlaceholders,
        watermark,
    ) {
        BoundedAccessCache<PhotoEffectsPreviewCacheKey, PhotoEffectsPreviewCache<Bitmap>>(
            maxEntries = PHOTO_EFFECTS_RECENT_PREVIEW_CACHE_SIZE,
            createValue = { _: PhotoEffectsPreviewCacheKey ->
                PhotoEffectsPreviewCache<Bitmap>(photoEffectsPreviewRenderMutex)
            },
            closeValue = { it.close() },
        )
    }
    DisposableEffect(previewCaches) {
        onDispose { previewCaches.close() }
    }
    val currentPreviewCache = remember(previewCaches, currentRenderKey) {
        previewCaches.getOrCreate(currentRenderKey)
    }
    val previewDemand = remember(previewCaches) { PhotoEffectsPreviewDemand() }
    // 对比图不含滤镜和颗粒，保留相同边框水印；调节颜色效果时不重复合成。
    val comparisonCache = if (!hasColorEffects) {
        null
    } else remember(
        source,
        metadata,
        sourceRotationQuarterTurns,
        borderEnabled,
        preset,
        metadataSettings,
        placeLookupAllowed.takeIf { metadataSettings.showCity || metadataSettings.showRegion },
        previewPlaceholders,
        watermark,
    ) { PhotoEffectsPreviewCache<Bitmap>(photoEffectsPreviewRenderMutex) }
    DisposableEffect(comparisonCache) {
        onDispose { comparisonCache?.close() }
    }
    // 滤镜计算只与原图、方向和滤镜参数有关，不应随水印大小、位置或效果一起失效。
    val filteredSourceCache = if (filter == null) {
        null
    } else remember(source, sourceRotationQuarterTurns, currentFilterKey) {
        PhotoEffectsPreviewCache<Bitmap>(photoEffectsPreviewRenderMutex)
    }
    DisposableEffect(filteredSourceCache) {
        onDispose { filteredSourceCache?.close() }
    }
    suspend fun filteredSource(selection: PhotoFilterSelection?): Bitmap {
        if (selection == null) return source
        return checkNotNull(filteredSourceCache).getOrRender(
            serializeWithOtherPreviews = false,
        ) { isCancelled ->
            PhotoFilterRenderer.render(source, selection, isCancelled)
        }
    }
    suspend fun renderPreview(
        selection: PhotoFilterSelection?,
        useCurrentFilteredSource: Boolean,
        includeGrain: Boolean = true,
    ): Bitmap {
        val appliedGrain = if (includeGrain) normalizedGrain else PhotoGrainSettings.OFF
        val selectionKey = PhotoEffectsPreviewCacheKey.from(selection, appliedGrain, grainSeed)
        val isComparison = !includeGrain && selection == null && hasColorEffects
        val outputCache = if (isComparison) {
            checkNotNull(comparisonCache)
        } else {
            previewCaches.getOrCreate(selectionKey)
        }
        return outputCache.getOrRender(
            isObsolete = { !isComparison && !previewDemand.isRequested(selectionKey) },
        ) { isCancelled ->
            // Current filter input is cached independently of grain/frame/watermark. The exporter
            // applies grain only to photo pixels, retaining a clean backdrop and color palette.
            val input = if (useCurrentFilteredSource) {
                filteredSource(selection)
            } else {
                selection?.let { PhotoFilterRenderer.render(source, it, isCancelled) } ?: source
            }
            var output: Bitmap? = null
            try {
                if (isCancelled()) throw CancellationException("Preview render superseded")
                output = PhotoFrameExporter.renderPreview(
                    context = context,
                    source = input,
                    metadata = if (borderEnabled) com.ztransfer.frame.PhotoFrameLocationResolver.resolve(
                        context, metadata, metadataSettings,
                        trace = if (com.ztransfer.diagnostics.PhotoLocationDiagnostics.enabled) { detail ->
                            com.ztransfer.diagnostics.PhotoLocationDiagnostics.record(sourceName, "preview", detail)
                        } else null,
                    ) else metadata,
                    preset = preset,
                    watermark = watermark,
                    borderEnabled = borderEnabled,
                    metadataSettings = metadataSettings,
                    longEdge = PHOTO_EFFECTS_PREVIEW_RENDER_LONG_EDGE,
                    filter = null,
                    previewPlaceholders = previewPlaceholders,
                    grain = appliedGrain,
                    grainSeed = grainSeed,
                    backdropSource = source,
                    isCancelled = isCancelled,
                )
                checkNotNull(output)
            } finally {
                // Current/cache/displayed inputs stay alive. Only an unretained prefetch bitmap
                // belongs to this operation; output may itself alias that input when effects are off.
                if (shouldRecyclePrefetchInput(
                    useCurrentFilteredSource = useCurrentFilteredSource,
                    inputIsSource = input === source,
                    outputIsInput = output === input,
                )) input.recycle()
            }
        }
    }

    LaunchedEffect(currentPreviewCache, filter, normalizedGrain, grainSeed, prefetchFilters) {
        previewDemand.replaceRequested(
            buildSet {
                add(currentRenderKey)
                prefetchFilters.forEach {
                    add(PhotoEffectsPreviewCacheKey.from(it, normalizedGrain, grainSeed))
                }
            },
        )
        try {
            previewFailed = false
            val output = renderPreview(filter, useCurrentFilteredSource = true)
            ensureActive()
            rendered.value = RenderedPhotoEffectsPreview(
                bitmap = output,
                rotationQuarterTurns = sourceRotationQuarterTurns,
                frameLayout = requestedFrameLayout,
            )

            // Current output always wins. Only after it is visible do we fill the next two wheel
            // positions in order; a jump elsewhere makes obsolete pixel loops stop promptly.
            // This child runs alongside the comparison delay so prefetch does not add its own
            // duration in front of the existing long-press comparison work.
            val prefetchJob = launch {
                try {
                    // Grain adjustments invalidate all neighbor outputs. Wait briefly so another
                    // wheel commit cancels this work before refiltering two unrelated presets.
                    // The selected preview is already visible; grain-off prefetch stays unchanged.
                    if (normalizedGrain.isEnabled && prefetchFilters.isNotEmpty()) {
                        delay(PHOTO_GRAIN_PREFETCH_DELAY_MS)
                    }
                    prefetchFilters.forEach { nextFilter ->
                        ensureActive()
                        renderPreview(nextFilter, useCurrentFilteredSource = false)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (outOfMemory: OutOfMemoryError) {
                    recordPhotoFramePreviewFailure(context, outOfMemory)
                } catch (error: Exception) {
                    recordPhotoFramePreviewFailure(context, error)
                }
            }

            // 对比图跳过滤镜与颗粒，继续使用相同边框、水印、尺寸和元数据。
            // 仅启用颗粒时也能长按对比；无效果的基线由所有颜色调整共用。
            if (hasColorEffects) {
                try {
                    // 主预览优先显示；继续调参时该延时会被取消，旧对比图不会抢占下一次渲染。
                    delay(PHOTO_EFFECTS_COMPARISON_DELAY_MS)
                    val comparison = renderPreview(null, useCurrentFilteredSource = false, includeGrain = false)
                    ensureActive()
                    rendered.value = RenderedPhotoEffectsPreview(
                        bitmap = output,
                        unfilteredBitmap = comparison,
                        rotationQuarterTurns = sourceRotationQuarterTurns,
                        frameLayout = requestedFrameLayout,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (outOfMemory: OutOfMemoryError) {
                    recordPhotoFramePreviewFailure(context, outOfMemory)
                } catch (error: Exception) {
                    recordPhotoFramePreviewFailure(context, error)
                }
            }
            prefetchJob.join()
            // 不主动 recycle 上一张已交给 Compose 的位图。部分设备的渲染线程可能仍在
            // 使用上一帧纹理；解除状态引用后交给运行时回收更安全。
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (outOfMemory: OutOfMemoryError) {
            previewFailed = true
            recordPhotoFramePreviewFailure(context, outOfMemory)
        } catch (error: Exception) {
            previewFailed = true
            recordPhotoFramePreviewFailure(context, error)
        }
    }
    val sourceImage = remember(source) { source.asImageBitmap() }
    val targetViewportAspectRatio = if (requestedPortrait) {
        PHOTO_EFFECTS_PREVIEW_PORTRAIT_ASPECT_RATIO
    } else {
        PHOTO_EFFECTS_PREVIEW_LANDSCAPE_ASPECT_RATIO
    }
    val viewportAspectRatio by animateFloatAsState(
        targetValue = targetViewportAspectRatio,
        animationSpec = Motion.overlayExpand,
        label = "photoFramePreviewAspectRatio",
    )
    // 首张完整效果帧就绪前显示加载状态；后续调参继续保留上一张完整成片。
    // 本地工作台按新照片重置，相机的高清源升级不重置。
    val replacementVisibility = remember(sourceRenderIdentity) { Animatable(1f) }
    var visibleFrame by remember(sourceRenderIdentity) {
        mutableStateOf<RenderedPhotoEffectsPreview?>(null)
    }
    var outgoingFrame by remember(sourceRenderIdentity) {
        mutableStateOf<RenderedPhotoEffectsPreview?>(null)
    }
    val frameTransition = remember(sourceRenderIdentity) {
        Animatable(0f)
    }
    val previewForGesture = visibleFrame
    val boundsForGesture = previewBounds
    val latestOnRotate by rememberUpdatedState(onRotate)
    val latestOnOpen by rememberUpdatedState(onOpen)
    val requestedCanvas by rememberUpdatedState(
        PhotoEffectsPreviewCanvas(requestedRotationQuarterTurns, requestedFrameLayout),
    )
    LaunchedEffect(sourceRenderIdentity) {
        // 一帧的过渡必须完整结束；EXIF 补齐、FHD 升级及连续调参只替换待显示帧。
        // 同时拥有图片渐入和画布淡出，避免多个 animateTo 互相取消后终止收帧任务。
        snapshotFlow {
            PhotoEffectsPreviewTransitionTarget(rendered.value, requestedCanvas, previewFailed)
        }.collectPhotoEffectsPreviewTransitions { target ->
            val current = visibleFrame
            val transition = planPhotoEffectsPreviewTransition(
                current = current,
                next = target.frame,
                requestedCanvas = requestedCanvas,
                canvasOf = { it.canvas },
                sameImage = { previous, next -> previous.bitmap === next.bitmap },
            )
            val next = transition.frame
            when (transition.change) {
                PhotoEffectsPreviewChange.INITIAL -> {
                    visibleFrame = next
                    outgoingFrame = null
                    frameTransition.snapTo(0f)
                    withFrameNanos { }
                    frameTransition.animateTo(
                        1f,
                        tween(durationMillis = 220, easing = FastOutSlowInEasing),
                    )
                }
                PhotoEffectsPreviewChange.UPDATE -> {
                    // 对比图只补齐数据，不打断渐入或再播放一次动画。
                    visibleFrame = next
                }
                PhotoEffectsPreviewChange.REPLACE_CANVAS -> {
                    // 方向或边框变化先完整淡出，再换入新画布，避免不同比例直接叠加。
                    replacementVisibility.animateTo(
                        0f,
                        tween(durationMillis = 110, easing = LinearEasing),
                    )
                    outgoingFrame = null
                    visibleFrame = next
                    frameTransition.snapTo(1f)
                }
                PhotoEffectsPreviewChange.CROSSFADE -> {
                    outgoingFrame = current
                    visibleFrame = next
                    frameTransition.snapTo(0f)
                    withFrameNanos { }
                    frameTransition.animateTo(
                        1f,
                        tween(durationMillis = 220, easing = FastOutSlowInEasing),
                    )
                    outgoingFrame = null
                }
                PhotoEffectsPreviewChange.KEEP -> Unit
            }
            // 过渡期间请求方向可能又发生变化：按最新请求决定显隐，不把过时画布淡入。
            val displayed = visibleFrame ?: return@collectPhotoEffectsPreviewTransitions
            val shouldBeVisible = photoEffectsPreviewCanvasVisible(
                displayed.canvas, requestedCanvas, previewFailed,
            )
            val visibility = if (shouldBeVisible) 1f else 0f
            if (replacementVisibility.value != visibility) {
                if (shouldBeVisible) withFrameNanos { }
                replacementVisibility.animateTo(
                    visibility,
                    if (shouldBeVisible) tween(190, easing = FastOutSlowInEasing)
                    else tween(110, easing = LinearEasing),
                )
            }
        }
    }
    val previewBoxContent: @Composable (Modifier) -> Unit = { aspectModifier ->
        Box(
            contentAlignment = Alignment.Center,
            modifier = aspectModifier
                .onGloballyPositioned { previewBounds = it.boundsInRoot() }
                .pointerInput(previewForGesture, boundsForGesture, onRotate != null, comparisonHaptics) {
                    if (previewForGesture == null || boundsForGesture == null) return@pointerInput
                    detectTapGestures(
                        onPress = {
                            try {
                                tryAwaitRelease()
                            } finally {
                                showUnfiltered = false
                            }
                        },
                        onTap = {
                            latestOnOpen?.invoke(previewForGesture.bitmap, boundsForGesture) {
                                visibleFrame?.takeIf { it.bitmap === previewForGesture.bitmap }
                                    ?.unfilteredBitmap ?: previewForGesture.unfilteredBitmap
                            }
                        },
                        onDoubleTap = if (onRotate != null) ({ latestOnRotate?.invoke() }) else null,
                        onLongPress = {
                            if (previewForGesture.unfilteredBitmap != null) {
                                showUnfiltered = true
                                comparisonHaptics.longPress()
                            }
                        },
                    )
                },
        ) {
            if (visibleFrame == null && previewFailed) {
                FittedRotatingBitmap(
                    image = sourceImage,
                    rotationDegrees = 0f,
                    description = stringResource(R.string.photo_frame_preview),
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (visibleFrame == null && !previewFailed) {
                CircularProgressIndicator(
                    color = colors.accentBlue.copy(alpha = 0.76f),
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(22.dp),
                )
            }
            visibleFrame?.let { frame ->
                outgoingFrame?.let { outgoing ->
                    PhotoEffectsPreviewLayer(
                        frame = outgoing,
                        showUnfiltered = showUnfiltered,
                        // 旧帧保持不透明作为底层，新帧只负责渐入；总画面始终不透底，
                        // 避免普通双向淡化在中点产生一次明显的亮度闪烁。
                        alpha = replacementVisibility.value,
                        description = null,
                    )
                }
                PhotoEffectsPreviewLayer(
                    frame = frame,
                    showUnfiltered = showUnfiltered,
                    alpha = replacementVisibility.value * frameTransition.value,
                    description = stringResource(R.string.photo_frame_preview),
                )
            }
            if (previewFailed) {
                Surface(
                    color = colors.glassSurfaceHeavy,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    Text(
                        text = stringResource(R.string.photo_frame_preview_unavailable),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
    if (constrainToAvailableHeight) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val aspectModifier = if (maxHeight > 0.dp && maxWidth / maxHeight > viewportAspectRatio) {
                Modifier.fillMaxHeight().aspectRatio(viewportAspectRatio, matchHeightConstraintsFirst = true)
            } else {
                Modifier.fillMaxWidth().aspectRatio(viewportAspectRatio)
            }
            previewBoxContent(aspectModifier)
        }
    } else {
        Column {
            // 不包设置卡片：省下描边和 12dp 内边距，把整块可用宽高留给真实成片预览。
            // 横图和竖图各用稳定视口；边框成片在内部 Fit，完整呈现对应方向的留白与铭牌。
            previewBoxContent(Modifier.fillMaxWidth().aspectRatio(viewportAspectRatio))
        }
    }
}

@Composable
private fun PhotoEffectsPreviewLayer(
    frame: RenderedPhotoEffectsPreview,
    showUnfiltered: Boolean,
    alpha: Float,
    description: String?,
) {
    val displayedBitmap = if (showUnfiltered) {
        frame.unfilteredBitmap ?: frame.bitmap
    } else {
        frame.bitmap
    }
    val imageBitmap = remember(displayedBitmap) { displayedBitmap.asImageBitmap() }
    FittedRotatingBitmap(
        image = imageBitmap,
        rotationDegrees = 0f,
        description = description,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha },
    )
}

private const val PHOTO_EFFECTS_PREVIEW_LANDSCAPE_ASPECT_RATIO = 4f / 3f
private const val PHOTO_EFFECTS_PREVIEW_PORTRAIT_ASPECT_RATIO = 3f / 4f
internal val PHOTO_EFFECTS_CONTROL_HEIGHT = 50.dp
// 顶部两行共用 4:3 栅格：名称类波轮更舒展，数值/开关波轮更紧凑，收藏方钮保持对齐。
internal const val PHOTO_COLOR_NAME_WEIGHT = 3f
internal const val PHOTO_COLOR_INTENSITY_WEIGHT = 2f
private const val PHOTO_EFFECTS_PRIMARY_WHEEL_WEIGHT = 4f
private const val PHOTO_EFFECTS_SECONDARY_WHEEL_WEIGHT = 3f
// 与相机 FHD 预览源保持一致，避免高密度屏幕或放大查看时出现二次缩放模糊。
private const val PHOTO_EFFECTS_PREVIEW_RENDER_LONG_EDGE = 1_920
private const val PHOTO_EFFECTS_RECENT_PREVIEW_CACHE_SIZE = 3
private const val PHOTO_EFFECTS_FORWARD_PREFETCH_COUNT = 2
private const val PHOTO_EFFECTS_COMPARISON_DELAY_MS = 500L
private const val PHOTO_GRAIN_PREFETCH_DELAY_MS = 600L
private const val PHOTO_EFFECTS_TEXT_PREVIEW_DELAY_MS = 140L
private const val PHOTO_EFFECTS_FALLBACK_GRACE_MS = 2_200L
// 边框合成无法在 Canvas 绘制途中取消；全局串行可防止旧 FHD 成片并发拖慢最新预览。
private val photoEffectsPreviewRenderMutex = Mutex()

private fun rotatePreviewBitmap(source: Bitmap, quarterTurns: Int): Bitmap {
    val normalized = Math.floorMod(quarterTurns, 4)
    if (normalized == 0) return source
    val matrix = Matrix().apply { setRotate(-90f * normalized) }
    return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
}

private data class RenderedPhotoEffectsPreview(
    val bitmap: Bitmap,
    val unfilteredBitmap: Bitmap? = null,
    val rotationQuarterTurns: Int,
    val frameLayout: PhotoEffectsPreviewFrameLayout,
) {
    val canvas: PhotoEffectsPreviewCanvas
        get() = PhotoEffectsPreviewCanvas(rotationQuarterTurns, frameLayout)
}

private data class PhotoEffectsPreviewCanvas(
    val rotationQuarterTurns: Int,
    val frameLayout: PhotoEffectsPreviewFrameLayout,
)

private data class PhotoEffectsPreviewTransitionTarget(
    val frame: RenderedPhotoEffectsPreview?,
    val canvas: PhotoEffectsPreviewCanvas,
    val failed: Boolean,
)

internal enum class PhotoEffectsPreviewChange { KEEP, INITIAL, UPDATE, CROSSFADE, REPLACE_CANVAS }

internal data class PhotoEffectsPreviewTransition<F>(
    val frame: F?,
    val change: PhotoEffectsPreviewChange,
)

/** An outdated rotation/frame result must not replace the canvas requested most recently. */
internal fun <F : Any, C> planPhotoEffectsPreviewTransition(
    current: F?,
    next: F?,
    requestedCanvas: C,
    canvasOf: (F) -> C,
    sameImage: (F, F) -> Boolean,
): PhotoEffectsPreviewTransition<F> {
    val accepted = next?.takeIf { canvasOf(it) == requestedCanvas }
    val change = when {
        accepted == null -> PhotoEffectsPreviewChange.KEEP
        current == null -> PhotoEffectsPreviewChange.INITIAL
        sameImage(current, accepted) -> PhotoEffectsPreviewChange.UPDATE
        canvasOf(current) != canvasOf(accepted) -> PhotoEffectsPreviewChange.REPLACE_CANVAS
        else -> PhotoEffectsPreviewChange.CROSSFADE
    }
    return PhotoEffectsPreviewTransition(accepted ?: current, change)
}

internal fun <C> photoEffectsPreviewCanvasVisible(
    displayedCanvas: C,
    requestedCanvas: C,
    failed: Boolean,
): Boolean = failed || displayedCanvas == requestedCanvas

/** Finish the visible transition and retain only the newest pending result, never collectLatest. */
internal suspend fun <T> Flow<T>.collectPhotoEffectsPreviewTransitions(transition: suspend (T) -> Unit) {
    conflate().collect { transition(it) }
}

/**
 * Removing/restoring the information band changes the canvas even within one preset. Never
 * crossfade those two fitted images: the old band's uncovered strip would linger underneath.
 * Other parameter changes retain their usual transition; hidden border drafts are ignored.
 */
internal data class PhotoEffectsPreviewFrameLayout(
    val preset: PhotoFramePreset?,
    val uniformBorder: Boolean,
) {
    companion object {
        fun from(
            borderEnabled: Boolean,
            preset: PhotoFramePreset,
            metadataSettings: PhotoFrameMetadataSettings,
            watermark: PhotoFrameWatermark,
        ): PhotoEffectsPreviewFrameLayout = PhotoEffectsPreviewFrameLayout(
            preset = preset.takeIf { borderEnabled },
            uniformBorder = borderEnabled && usesUniformPhotoFrameBorder(preset, metadataSettings, watermark),
        )
    }
}

internal data class PhotoEffectsPreviewCacheKey(
    val filterId: String?,
    val intensityPercent: Int,
    val contrast: Int,
    val saturation: Int,
    val highlights: Int,
    val shadows: Int,
    val grainIntensityPercent: Int = 0,
    val grainSeed: Int = 0,
    val grainStyle: PhotoGrainStyle? = null,
) {
    companion object {
        fun from(
            selection: PhotoFilterSelection?,
            grain: PhotoGrainSettings = PhotoGrainSettings.OFF,
            seed: Int = 0,
        ): PhotoEffectsPreviewCacheKey {
            val normalizedGrain = grain.normalized()
            val filterKey = selection?.let {
                PhotoEffectsPreviewCacheKey(
                    filterId = it.preset.id,
                    intensityPercent = it.normalizedIntensityPercent,
                    contrast = it.lutAdjustments.contrast,
                    saturation = it.lutAdjustments.saturation,
                    highlights = it.lutAdjustments.highlights,
                    shadows = it.lutAdjustments.shadows,
                )
            } ?: PhotoEffectsPreviewCacheKey(null, 0, 0, 0, 0, 0)
            return filterKey.copy(
                grainIntensityPercent = if (normalizedGrain.isEnabled) normalizedGrain.intensityPercent else 0,
                grainSeed = if (normalizedGrain.isEnabled) seed else 0,
                grainStyle = normalizedGrain.style.takeIf { normalizedGrain.isEnabled },
            )
        }
    }
}

/** The selected filter and its two forward neighbors are the only valid filter pixel work. */
private class PhotoEffectsPreviewDemand {
    @Volatile
    private var requested: Set<PhotoEffectsPreviewCacheKey> = emptySet()

    fun replaceRequested(keys: Set<PhotoEffectsPreviewCacheKey>) {
        requested = keys
    }

    fun isRequested(key: PhotoEffectsPreviewCacheKey): Boolean = key in requested
}

internal fun shouldRecyclePrefetchInput(
    useCurrentFilteredSource: Boolean,
    inputIsSource: Boolean,
    outputIsInput: Boolean,
): Boolean = !useCurrentFilteredSource && !inputIsSource && !outputIsInput

private data class RotatedPreviewSource(
    val bitmap: Bitmap,
    val quarterTurns: Int,
)

private val EMPTY_PHOTO_EFFECTS_PREVIEW_METADATA = PhotoFrameMetadata(
    make = null,
    model = null,
    aperture = null,
    shutter = null,
    iso = null,
    focalLength = null,
    lensModel = null,
    dateTime = null,
)

internal fun cameraEffectPreviewMetadata(
    manufacturer: String?,
    model: String?,
    exif: PhotoExif? = null,
): PhotoFrameMetadata = PhotoFrameMetadata(
    make = manufacturer?.trim()?.takeIf(String::isNotEmpty),
    model = model?.trim()?.takeIf(String::isNotEmpty),
    aperture = exif?.aperture?.trim()?.takeIf(String::isNotEmpty),
    shutter = exif?.shutterSpeed?.trim()?.takeIf(String::isNotEmpty),
    iso = exif?.iso?.trim()?.takeIf(String::isNotEmpty),
    focalLength = exif?.focalLength?.trim()?.takeIf(String::isNotEmpty),
    lensModel = exif?.lensModel?.trim()?.takeIf(String::isNotEmpty),
    dateTime = normalizeCaptureDateTime(exif?.dateTime),
    latitude = exif?.latitude,
    longitude = exif?.longitude,
    altitudeMeters = exif?.altitudeMeters,
    address = exif?.address,
)

private fun createPhotoFramePreviewSource(): Bitmap {
    val bitmap = Bitmap.createBitmap(
        PHOTO_EFFECTS_PREVIEW_RENDER_LONG_EDGE,
        PHOTO_EFFECTS_PREVIEW_RENDER_LONG_EDGE * 2 / 3,
        Bitmap.Config.ARGB_8888,
    )
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = LinearGradient(
        0f,
        0f,
        bitmap.width.toFloat(),
        bitmap.height.toFloat(),
        intArrayOf(
            android.graphics.Color.rgb(111, 169, 181),
            android.graphics.Color.rgb(214, 192, 151),
        ),
        null,
        Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), paint)
    paint.shader = null
    paint.color = android.graphics.Color.rgb(47, 85, 94)
    canvas.rotate(-24f, bitmap.width * 0.5f, bitmap.height * 0.5f)
    canvas.drawRect(-80f, 215f, 820f, 330f, paint)
    canvas.rotate(24f, bitmap.width * 0.5f, bitmap.height * 0.5f)
    paint.color = android.graphics.Color.rgb(244, 193, 91)
    canvas.drawCircle(bitmap.width * 0.72f, bitmap.height * 0.24f, 42f, paint)
    return bitmap
}

/**
 * 设置页布尔波轮统一入口：档位真正改变时才触发轻触反馈。
 *
 * 触感反馈波轮本身始终允许播放这一次确认反馈，这样从关闭切到开启时，
 * 用户能够立即知道设置已经生效；其余布尔波轮严格受全局触感偏好控制。
 */
@Composable
internal fun BooleanSettingsWheel(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    hapticsEnabled: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isHapticsPreference: Boolean = false,
    compact: Boolean = false,
) {
    val colors = AppTheme.colors
    val wheelHaptics = rememberHaptics(hapticsEnabled || isHapticsPreference)
    val offLabel = stringResource(R.string.setting_off)
    val onLabel = stringResource(R.string.setting_on)
    ReleaseCommitWheel(
        options = BOOLEAN_SETTINGS_OPTIONS,
        selected = checked,
        optionLabel = { value -> if (value) onLabel else offLabel },
        onValueCommitted = onCheckedChange,
        onDetent = wheelHaptics::tick,
        label = label,
        accentColor = if (checked) colors.accentBlue else colors.statusWaiting,
        labelTextColor = if (checked) null else colors.onBackground,
        emphasized = checked,
        wheelHeight = if (compact) {
            COMPACT_SETTINGS_WHEEL_HEIGHT
        } else {
            BOOLEAN_SETTINGS_WHEEL_HEIGHT
        },
        optionRowHeight = if (compact) COMPACT_SETTINGS_WHEEL_ROW_HEIGHT else 18.dp,
        optionFontSize = if (compact) COMPACT_SETTINGS_WHEEL_FONT_SIZE else 14.sp,
        modifier = modifier,
        enabled = enabled,
    )
}

@Composable
private fun StorageModeWheel(
    mode: TransferStorageMode,
    onModeChanged: (TransferStorageMode) -> Unit,
    hapticsEnabled: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val haptics = rememberHaptics(hapticsEnabled)
    val labels = mapOf(
        TransferStorageMode.UNIFIED to stringResource(R.string.storage_mode_unified),
        TransferStorageMode.BY_DAY to stringResource(R.string.storage_mode_by_day),
        TransferStorageMode.BY_TYPE to stringResource(R.string.storage_mode_by_type),
    )
    ReleaseCommitWheel(
        options = TransferStorageMode.entries.toList(), selected = mode,
        optionLabel = { labels.getValue(it) }, onValueCommitted = onModeChanged,
        onDetent = haptics::tick, label = stringResource(R.string.storage_mode),
        accentColor = if (mode == TransferStorageMode.UNIFIED) colors.statusWaiting else colors.accentBlue,
        labelTextColor = if (mode == TransferStorageMode.UNIFIED) colors.onBackground else null,
        emphasized = mode != TransferStorageMode.UNIFIED,
        wheelHeight = BOOLEAN_SETTINGS_WHEEL_HEIGHT, optionRowHeight = 18.dp,
        optionFontSize = 14.sp, modifier = modifier, enabled = enabled,
    )
}

@Composable
private fun AutoTransferSettingsWheel(
    mode: AutoTransferMode,
    onModeChanged: (AutoTransferMode) -> Unit,
    hapticsEnabled: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val haptics = rememberHaptics(hapticsEnabled)
    val labels = mapOf(AutoTransferMode.OFF to stringResource(R.string.setting_off),
        AutoTransferMode.ALL to stringResource(R.string.filter_all),
        AutoTransferMode.JPG to "JPG", AutoTransferMode.RAW to "RAW",
        AutoTransferMode.VIDEO to stringResource(R.string.auto_transfer_video))
    ReleaseCommitWheel(options = AutoTransferMode.entries.toList(), selected = mode,
        optionLabel = { labels.getValue(it) }, onValueCommitted = onModeChanged,
        onDetent = haptics::tick, label = stringResource(R.string.auto_transfer_new_media),
        accentColor = if (mode == AutoTransferMode.OFF) colors.statusWaiting else colors.accentBlue,
        labelTextColor = if (mode == AutoTransferMode.OFF) colors.onBackground else null,
        emphasized = mode != AutoTransferMode.OFF, wheelHeight = BOOLEAN_SETTINGS_WHEEL_HEIGHT,
        optionRowHeight = 18.dp, optionFontSize = 14.sp, modifier = modifier, enabled = enabled)
}

private val BOOLEAN_SETTINGS_OPTIONS = listOf(false, true)
private val BOOLEAN_SETTINGS_WHEEL_HEIGHT = 50.dp
internal val COMPACT_SETTINGS_WHEEL_HEIGHT = 42.dp
internal val COMPACT_SETTINGS_WHEEL_ROW_HEIGHT = 16.dp
internal val COMPACT_SETTINGS_WHEEL_FONT_SIZE = 13.sp
private const val APPEARANCE_COMPACT_WHEEL_WEIGHT = 3f
private const val BUTTON_STYLE_WHEEL_WEIGHT = 4f
private val PHOTO_COLUMN_OPTIONS = listOf(2, 3, 4)

internal enum class GpsStatusButtonState {
    OFF,
    SEARCHING,
    CONNECTING,
    PAIRING,
    CAMERA_CONFIRM,
    ENABLED,
    NEEDS_CAMERA,
    AP_UNAVAILABLE,
    ERROR,
}

internal fun gpsStatusButtonState(
    enabled: Boolean,
    status: GpsStatus,
): GpsStatusButtonState = if (!enabled) {
    GpsStatusButtonState.OFF
} else {
    when (status) {
        GpsStatus.OFF -> GpsStatusButtonState.OFF
        GpsStatus.STARTING, GpsStatus.SEARCHING -> GpsStatusButtonState.SEARCHING
        GpsStatus.CONNECTING -> GpsStatusButtonState.CONNECTING
        GpsStatus.PAIRING -> GpsStatusButtonState.PAIRING
        GpsStatus.CAMERA_CONFIRM -> GpsStatusButtonState.CAMERA_CONFIRM
        GpsStatus.PAIRING_SUCCESS,
        GpsStatus.CONNECTED,
        GpsStatus.WRITING,
        GpsStatus.WAITING_FIX,
        GpsStatus.READY -> GpsStatusButtonState.ENABLED
        GpsStatus.NEEDS_CAMERA -> GpsStatusButtonState.NEEDS_CAMERA
        GpsStatus.AP_UNAVAILABLE -> GpsStatusButtonState.AP_UNAVAILABLE
        GpsStatus.ERROR -> GpsStatusButtonState.ERROR
    }
}

/** Once the camera session exists, a deliberate hold is required to turn GPS off. */
internal fun gpsStatusRequiresHoldToDisable(
    enabled: Boolean,
    status: GpsStatus,
): Boolean = gpsStatusButtonState(enabled, status) == GpsStatusButtonState.ENABLED

/** Timing starts only after the LE camera session is established, never while connecting. */
internal fun gpsTimingControlsVisible(
    enabled: Boolean,
    status: GpsStatus,
): Boolean = gpsStatusRequiresHoldToDisable(enabled, status)

private enum class GpsLeadingControlMode {
    CLEAR_PAIRING,
    HIDDEN,
    LAST_UPDATED,
}

private enum class GpsUpdateControlMode {
    FREQUENCY,
    HIDDEN,
    COUNTDOWN,
}

/** Keep overflow UI mounted and above neighbouring cards until its exit transition completes. */
internal fun gpsAnimatedLayerActive(
    currentState: Boolean,
    targetState: Boolean,
): Boolean = currentState || targetState

/** Missing altitude is presented as 0 m without changing its unknown internal state. */
internal fun gpsDisplayedAltitudeMeters(altitudeMeters: Double?): Int =
    com.ztransfer.gps.cameraAltitudeForWrite(altitudeMeters).toInt()

/** Whole seconds until the next scheduled GEO write, rounded up for a stable countdown. */
internal fun gpsNextUpdateRemainingSeconds(
    lastUpdatedAtMs: Long?,
    intervalMillis: Long,
    nowMs: Long,
): Long? {
    if (lastUpdatedAtMs == null) return null
    val elapsedMillis = (nowMs - lastUpdatedAtMs).coerceAtLeast(0L)
    val remainingMillis = (intervalMillis - elapsedMillis).coerceAtLeast(0L)
    return (remainingMillis + 999L) / 1_000L
}

internal fun gpsCountdownText(remainingSeconds: Long): String {
    val normalized = remainingSeconds.coerceAtLeast(0L)
    return "${normalized / 60}:${(normalized % 60).toString().padStart(2, '0')}"
}

internal enum class GpsDetailPrimaryContent {
    OFF_GUIDE,
    CONNECTION_STEPS,
    LOCATION,
    STABLE_STATUS,
}

private data class GpsDetailPrimaryPresentation(
    val content: GpsDetailPrimaryContent,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeMeters: Double? = null,
)

private val GPS_SESSION_PRESENTATION_STATUSES = setOf(
    GpsStatus.PAIRING_SUCCESS,
    GpsStatus.CONNECTED,
    GpsStatus.WRITING,
    GpsStatus.WAITING_FIX,
    GpsStatus.READY,
)

private val GPS_PRE_SESSION_GUIDE_STATUSES = setOf(
    GpsStatus.OFF,
    GpsStatus.STARTING,
    GpsStatus.SEARCHING,
    GpsStatus.NEEDS_CAMERA,
    GpsStatus.CONNECTING,
    GpsStatus.PAIRING,
    GpsStatus.CAMERA_CONFIRM,
    GpsStatus.ERROR,
)

internal fun gpsSessionPresentationEstablished(
    status: GpsStatus,
    hasCoordinates: Boolean,
): Boolean = hasCoordinates || status in GPS_SESSION_PRESENTATION_STATUSES

internal fun shouldShowGpsConnectionSteps(
    status: GpsStatus,
    sessionEstablished: Boolean,
): Boolean = !sessionEstablished && status in GPS_PRE_SESSION_GUIDE_STATUSES

internal fun gpsDetailPrimaryContent(
    enabled: Boolean,
    hasCoordinates: Boolean,
    showConnectionSteps: Boolean,
): GpsDetailPrimaryContent = when {
    !enabled -> GpsDetailPrimaryContent.OFF_GUIDE
    hasCoordinates -> GpsDetailPrimaryContent.LOCATION
    showConnectionSteps -> GpsDetailPrimaryContent.CONNECTION_STEPS
    else -> GpsDetailPrimaryContent.STABLE_STATUS
}

internal fun gpsPlaceBubblePresentation(
    latitude: Double,
    longitude: Double,
    lookupState: GpsPlaceLookupState,
): GpsPlaceLookupState = if (
    lookupState.latitude == latitude && lookupState.longitude == longitude
) {
    lookupState
} else {
    GpsPlaceLookupState(
        latitude = latitude,
        longitude = longitude,
        status = GpsPlaceLookupStatus.LOADING,
    )
}

// Match the connection page's 24 dp card silhouette, then step down consistently for nested
// surfaces and controls instead of mixing several near-identical small radii.
private val GPS_PANEL_SHAPE = RoundedCornerShape(24.dp)
// On the target layout the left connection column is about 155dp wide; 250dp keeps the
// expanded detail panel close to the golden-ratio proportion without returning to the old width.
private val GPS_DETAIL_PANEL_WIDTH = 250.dp
// Only widen this panel's animation inlet; other genie popups retain their logo-sized opening.
private val GPS_DETAIL_ANIMATION_MOUTH_WIDTH = 80.dp
private val GPS_PLACE_BUBBLE_SHAPE = RoundedCornerShape(20.dp)
private val GPS_DETAIL_ITEM_SHAPE = RoundedCornerShape(16.dp)
private val GPS_ACTION_BUTTON_SHAPE = RoundedCornerShape(14.dp)
private val GPS_HEADER_CORNER_RADIUS = 20.dp
private val GPS_VALUE_FONT_SIZE = 15.sp
private val GPS_VALUE_LINE_HEIGHT = 19.sp
private const val GPS_PLACE_BUBBLE_SUCCESS_MS = 2_200L
private const val GPS_PLACE_BUBBLE_ERROR_MS = 1_800L
private const val GPS_PLACE_BUBBLE_EXIT_MS = 220L
private const val GPS_PLACE_BUBBLE_TIMEOUT_MS = 8_000L

@Composable
private fun rememberGpsEntryAmbientAlpha(
    active: Boolean,
    breathing: Boolean,
    error: Boolean,
): State<Float> {
    val restingAlpha = when {
        error -> 0f
        active -> 0.105f
        else -> 0.070f
    }
    return rememberAmbientBreathingAlpha(
        breathing = breathing,
        restingAlpha = restingAlpha,
        minAlpha = if (active) 0.075f else 0.050f,
        maxAlpha = if (active) 0.160f else 0.145f,
        durationMillis = if (active) 2_400 else 2_800,
        label = "gpsEntryBreathing",
    )
}

@Composable
private fun GpsResetPairingDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = AppTheme.colors
    AppDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = GPS_PANEL_SHAPE,
            color = colors.glassSurfaceHeavy,
            border = BorderStroke(1.dp, colors.glassPanelBorder),
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = stringResource(R.string.gps_clear_pairing_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBackground,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(GPS_DETAIL_ITEM_SHAPE)
                        .background(colors.accentBlue.copy(alpha = 0.10f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Bluetooth,
                        contentDescription = null,
                        tint = colors.accentBlue,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = stringResource(R.string.gps_paired_device_status),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onBackground,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.gps_clear_pairing_message),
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
                        Text(stringResource(R.string.cancel), color = colors.onSurfaceVariant)
                    }
                    Button(
                        onClick = onConfirm,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.statusError),
                        shape = GPS_ACTION_BUTTON_SHAPE,
                    ) {
                        Text(stringResource(R.string.gps_clear_pairing))
                    }
                }
            }
        }
    }
}

/**
 * Places the detail layer at the parent's exact left origin without letting its measured
 * height push neighbouring connection cards. The child is measured unbounded, so x=0 is
 * always the same x as the GPS wheel above it.
 */
@Composable
private fun GpsDetailOverflowLayer(
    opensAbove: Boolean = false,
    anchorHeightPx: Int = 0,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val childConstraints = constraints.copy(
            minWidth = 0,
            maxWidth = Constraints.Infinity,
            minHeight = 0,
            maxHeight = Constraints.Infinity,
        )
        val placeable = measurables.firstOrNull()?.measure(childConstraints)
        layout(constraints.maxWidth, constraints.minHeight) {
            if (placeable != null) {
                val y = if (opensAbove) -(anchorHeightPx + placeable.height) else 0
                placeable.placeRelative(0, y)
            }
        }
    }
}

/** Compact GPS control shared by the connection page; settings no longer owns this entry. */
@Composable
internal fun GpsConnectionControl(
    hapticsEnabled: Boolean,
    modifier: Modifier = Modifier,
    onHelpRequested: (Rect?) -> Unit = {},
) {
    val gpsViewModel: GpsViewModel = viewModel()
    val gpsState by gpsViewModel.state.collectAsState()
    val gpsUpdateFrequency by gpsViewModel.updateFrequency.collectAsState()
    val gpsConnectionHelpViewed by gpsViewModel.connectionHelpViewed.collectAsState()
    val placeLookupState by gpsViewModel.placeLookupState.collectAsState()
    val haptics = rememberHaptics(hapticsEnabled)
    val hasGpsPairing = gpsViewModel.hasPairedDevice()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val colors = AppTheme.colors
    var showReset by remember { mutableStateOf(false) }
    var placeBubbleCoordinates by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var placeBubbleRequestId by remember { mutableIntStateOf(0) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val metrics = LocalAdaptiveLayoutMetrics.current
    val opensAbove = metrics.isCompactHeightLandscape
    var lastOpensAbove by remember { mutableStateOf(opensAbove) }
    LaunchedEffect(opensAbove) {
        if (opensAbove != lastOpensAbove) {
            lastOpensAbove = opensAbove
            if (expanded) expanded = false
        }
    }
    val detailVisibility = rememberGenieVisibility(expanded)
    val detailLayoutActive = detailVisibility.mounted.value
    var detailAnchor by remember { mutableStateOf<Rect?>(null) }
    var hintText by remember { mutableStateOf<String?>(null) }
    val permissionHint = stringResource(R.string.gps_permission_required)
    val logCopiedHint = stringResource(R.string.code_copied)
    val bluetoothHint = stringResource(R.string.gps_bluetooth_required)
    var gpsHelpAnchorBounds by remember { mutableStateOf<Rect?>(null) }
    val gpsLabel = stringResource(R.string.gps_auto_write)
    fun showHint(text: String) { hintText = text }
    val bluetoothEnableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter?.isEnabled == true) gpsViewModel.setEnabled(true) else showHint(bluetoothHint)
    }
    val locationSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        // The camera-side BLE session may still be healthy. The service will retain it and only
        // recreate the phone location subscription when that is sufficient.
        gpsViewModel.retry()
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val locationGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val bluetoothGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
        if (locationGranted && bluetoothGranted) {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter?.isEnabled == true) gpsViewModel.setEnabled(true)
            else bluetoothEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else showHint(permissionHint)
    }
    fun enableGps() {
        val permissions = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter?.isEnabled == true) gpsViewModel.setEnabled(true)
            else bluetoothEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }
        else permissionLauncher.launch(missing.toTypedArray())
    }
    LaunchedEffect(hintText) {
        if (hintText != null) {
            delay(1800)
            hintText = null
        }
    }
    LaunchedEffect(expanded) {
        if (!expanded) onHelpRequested(null)
    }
    val buttonState = gpsStatusButtonState(gpsState.enabled, gpsState.status)
    val gpsEntryError = buttonState == GpsStatusButtonState.AP_UNAVAILABLE ||
        buttonState == GpsStatusButtonState.ERROR
    val gpsEntryAccent = if (gpsEntryError) colors.statusError else colors.accentBlue
    val gpsEntryAmbientAlpha = rememberGpsEntryAmbientAlpha(
        active = gpsState.enabled,
        breathing = !expanded && !gpsEntryError,
        error = gpsEntryError,
    )
    val statusAccent = when (buttonState) {
        GpsStatusButtonState.OFF -> colors.statusWaiting
        GpsStatusButtonState.ENABLED -> colors.statusConnected
        GpsStatusButtonState.AP_UNAVAILABLE, GpsStatusButtonState.ERROR -> colors.statusError
        else -> colors.accentBlue
    }
    // Pairing and frequency are configuration actions. Once the GPS switch starts a
    // connection attempt, keep both controls locked until the user turns it off again.
    val gpsConfigurationEnabled = !gpsState.enabled
    val latitude = gpsState.latitude
    val longitude = gpsState.longitude
    val hasCoordinates = latitude != null && longitude != null
    val currentSessionEvidence = gpsSessionPresentationEstablished(
        status = gpsState.status,
        hasCoordinates = hasCoordinates,
    )
    var sessionEstablished by remember(gpsState.enabled) {
        mutableStateOf(gpsState.enabled && currentSessionEvidence)
    }
    val stableSessionEstablished = sessionEstablished || currentSessionEvidence
    LaunchedEffect(gpsState.enabled, currentSessionEvidence) {
        if (gpsState.enabled && currentSessionEvidence) sessionEstablished = true
    }
    val showGpsSteps = shouldShowGpsConnectionSteps(
        status = gpsState.status,
        sessionEstablished = stableSessionEstablished,
    )
    val detailPrimaryContent = gpsDetailPrimaryContent(
        enabled = gpsState.enabled,
        hasCoordinates = hasCoordinates,
        showConnectionSteps = showGpsSteps,
    )
    val updatedAt = remember(gpsState.lastSentAtMs) {
        gpsState.lastSentAtMs?.let { timestamp ->
            java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).apply {
                timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai")
            }.format(java.util.Date(timestamp))
        }
    }
    val detailPrimaryPresentation = GpsDetailPrimaryPresentation(
        content = detailPrimaryContent,
        latitude = latitude,
        longitude = longitude,
        altitudeMeters = gpsState.altitudeMeters,
    )
    val placeBubbleState = placeBubbleCoordinates?.let { (bubbleLatitude, bubbleLongitude) ->
        gpsPlaceBubblePresentation(
            latitude = bubbleLatitude,
            longitude = bubbleLongitude,
            lookupState = placeLookupState,
        )
    }
    LaunchedEffect(placeBubbleRequestId, placeBubbleState) {
        if (placeBubbleRequestId == 0) return@LaunchedEffect
        val requestedCoordinates = placeBubbleCoordinates ?: return@LaunchedEffect
        val lookup = placeBubbleState ?: return@LaunchedEffect
        val requestId = placeBubbleRequestId
        when (lookup.status) {
            GpsPlaceLookupStatus.SUCCESS -> {
                val coordinateText = formatDegreesMinutesCoordinates(
                    requestedCoordinates.first,
                    requestedCoordinates.second,
                )
                clipboard.setText(
                    AnnotatedString(
                        listOfNotNull(lookup.placeName, coordinateText).joinToString("\n")
                    )
                )
                delay(GPS_PLACE_BUBBLE_SUCCESS_MS)
                if (placeBubbleRequestId == requestId) placeBubbleCoordinates = null
            }
            GpsPlaceLookupStatus.ERROR -> {
                delay(GPS_PLACE_BUBBLE_ERROR_MS)
                if (placeBubbleRequestId == requestId) placeBubbleCoordinates = null
            }
            GpsPlaceLookupStatus.IDLE,
            GpsPlaceLookupStatus.LOADING -> Unit
        }
    }
    LaunchedEffect(placeBubbleRequestId) {
        if (placeBubbleRequestId == 0) return@LaunchedEffect
        val requestId = placeBubbleRequestId
        delay(GPS_PLACE_BUBBLE_TIMEOUT_MS)
        if (placeBubbleRequestId == requestId) placeBubbleCoordinates = null
    }
    LaunchedEffect(gpsState.enabled, expanded, hasCoordinates) {
        if (!gpsState.enabled || !expanded || !hasCoordinates) placeBubbleCoordinates = null
    }
    fun toggleGps() {
        when {
            !gpsState.enabled -> enableGps()
            gpsState.status == GpsStatus.ERROR && gpsState.message?.contains("蓝牙") == true ->
                bluetoothEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            gpsState.status == GpsStatus.ERROR && gpsState.message?.contains("定位权限") == true ->
                enableGps()
            gpsState.status == GpsStatus.ERROR && gpsState.message?.contains("手机定位") == true ->
                locationSettingsLauncher.launch(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            gpsState.status == GpsStatus.ERROR -> gpsViewModel.retry()
            gpsState.status == GpsStatus.AP_UNAVAILABLE -> Unit
            else -> gpsViewModel.setEnabled(false)
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            // The expanded panel intentionally extends over the adjacent Wi‑Fi card.
            // Retain its stacking order during exit or the Wi-Fi card hides the reverse animation.
            .zIndex(if (detailLayoutActive) 2f else 0f),
    ) {
        ReleaseCommitWheel(
            options = listOf(false, true),
            selected = expanded,
            optionLabel = { gpsLabel },
            onValueCommitted = { nextExpanded ->
                if (nextExpanded != expanded) {
                    haptics.tick()
                    expanded = nextExpanded
                }
            },
            wheelHeight = PHOTO_EFFECTS_CONTROL_HEIGHT,
            cornerRadius = GPS_HEADER_CORNER_RADIUS,
            optionFontSize = MaterialTheme.typography.titleMedium.fontSize,
            optionTextStyle = MaterialTheme.typography.titleMedium,
            optionFontWeight = FontWeight.Bold,
            showDragHint = false,
            accentColor = statusAccent,
            emphasized = expanded || buttonState != GpsStatusButtonState.OFF,
            showEmphasisBorder = false,
            ambientEffectColor = gpsEntryAccent,
            ambientEffectAlpha = gpsEntryAmbientAlpha,
            modifier = Modifier.fillMaxWidth().onGloballyPositioned { detailAnchor=it.boundsInRoot() },
            onLongClick = {
                clipboard.setText(AnnotatedString(GpsDiagnostics.snapshot()))
                showHint(logCopiedHint)
            },
        )
        val density = LocalDensity.current
        val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val maxAboveHeight = detailAnchor?.let { anchor ->
            val anchorTopDp = with(density) { anchor.top.toDp() }
            (anchorTopDp - statusBarTopDp - metrics.landscapeTopMargin - 14.dp).coerceAtLeast(120.dp)
        } ?: (metrics.height * 0.55f).coerceAtLeast(120.dp)
        GpsDetailOverflowLayer(
            opensAbove = opensAbove,
            anchorHeightPx = detailAnchor?.height?.roundToInt() ?: 0,
            modifier = Modifier.fillMaxWidth(),
        ) {
            GenieInlinePanel(
                detailVisibility,
                anchor = { detailAnchor },
                modifier = Modifier
                    .requiredWidth(GPS_DETAIL_PANEL_WIDTH)
                    .padding(top = if (opensAbove) 0.dp else 6.dp, bottom = if (opensAbove) 6.dp else 0.dp),
                mouthWidth = GPS_DETAIL_ANIMATION_MOUTH_WIDTH,
                tiltEnabled = false,
            ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (opensAbove) Modifier.heightIn(max = maxAboveHeight) else Modifier),
                shape = GPS_PANEL_SHAPE,
                color = if (opensAbove) colors.surface else colors.glassSurface,
                border = BorderStroke(1.dp, colors.glassPanelBorder),
                shadowElevation = if (opensAbove) 10.dp else 0.dp,
            ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (opensAbove) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            ) {
                AnimatedContent(
                    targetState = detailPrimaryPresentation,
                    // Turning GPS on moves from the off guide to the same connection guide.
                    // Keep both states on one animation key so the panel itself does not flash
                    // or replay its copy; only the controls below are allowed to transition.
                    contentKey = {
                        when (it.content) {
                            GpsDetailPrimaryContent.OFF_GUIDE,
                            GpsDetailPrimaryContent.CONNECTION_STEPS ->
                                GpsDetailPrimaryContent.CONNECTION_STEPS
                            else -> it.content
                        }
                    },
                    transitionSpec = { panelContentSizeTransition() },
                    contentAlignment = Alignment.TopStart,
                    label = "gpsDetailPrimaryContent",
                    modifier = Modifier.fillMaxWidth(),
                ) { presentation ->
                    when (presentation.content) {
                        GpsDetailPrimaryContent.OFF_GUIDE,
                        GpsDetailPrimaryContent.CONNECTION_STEPS -> GpsConnectionGuide(
                            hasGpsPairing = hasGpsPairing,
                            showHelpButton = !gpsState.enabled,
                            helpAttention = !gpsConnectionHelpViewed,
                            onHelpClick = {
                                gpsViewModel.markConnectionHelpViewed()
                                onHelpRequested(gpsHelpAnchorBounds)
                            },
                            onHelpPositioned = { gpsHelpAnchorBounds = it.boundsInRoot() },
                        )
                        GpsDetailPrimaryContent.LOCATION -> {
                            val displayLatitude = presentation.latitude
                            val displayLongitude = presentation.longitude
                            if (displayLatitude != null && displayLongitude != null) {
                                val coordinates = formatDegreesMinutesCoordinates(
                                    displayLatitude,
                                    displayLongitude,
                                )
                                val latitudeText = formatDegreesMinutesLatitude(
                                    displayLatitude,
                                )
                                val longitudeText = formatDegreesMinutesLongitude(
                                    displayLongitude,
                                )
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp),
                                ) {
                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        fun copyCoordinates() {
                                            clipboard.setText(AnnotatedString(coordinates))
                                            placeBubbleCoordinates =
                                                displayLatitude to displayLongitude
                                            placeBubbleRequestId += 1
                                            gpsViewModel.lookupPlaceName(
                                                displayLatitude,
                                                displayLongitude,
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            GpsCoordinateValueSurface(
                                                value = latitudeText,
                                                tintColor = colors.accentBlue,
                                                onClick = { copyCoordinates() },
                                                modifier = Modifier.weight(1f),
                                            )
                                            GpsCoordinateValueSurface(
                                                value = longitudeText,
                                                tintColor = colors.accentOrange,
                                                onClick = { copyCoordinates() },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        GpsPlaceLookupBubble(
                                            expanded = placeBubbleCoordinates != null &&
                                                detailPrimaryContent ==
                                                GpsDetailPrimaryContent.LOCATION,
                                            state = placeBubbleState ?: GpsPlaceLookupState(),
                                            onDismiss = { placeBubbleCoordinates = null },
                                        )
                                    }
                                    GpsDetailItemSurface(
                                        modifier = Modifier.padding(top = 6.dp),
                                        tintColor = colors.statusConnected,
                                    ) {
                                        Text(
                                            text = stringResource(
                                                R.string.gps_altitude_value,
                                                // Presentation fallback only; the service still
                                                // distinguishes missing altitude from a real 0 m.
                                                gpsDisplayedAltitudeMeters(
                                                    presentation.altitudeMeters,
                                                ),
                                            ),
                                            fontSize = GPS_VALUE_FONT_SIZE,
                                            lineHeight = GPS_VALUE_LINE_HEIGHT,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.onBackground,
                                        )
                                    }
                                }
                            } else {
                                Spacer(Modifier.height(0.dp))
                            }
                        }
                        GpsDetailPrimaryContent.STABLE_STATUS -> Spacer(Modifier.height(0.dp))
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val timingControlsVisible = gpsTimingControlsVisible(
                        enabled = gpsState.enabled,
                        status = gpsState.status,
                    )
                    AnimatedContent(
                        targetState = when {
                            !gpsState.enabled -> GpsLeadingControlMode.CLEAR_PAIRING
                            timingControlsVisible -> GpsLeadingControlMode.LAST_UPDATED
                            else -> GpsLeadingControlMode.HIDDEN
                        },
                        transitionSpec = {
                            (fadeIn(tween(180, delayMillis = 25)) +
                                scaleIn(initialScale = 0.96f, animationSpec = tween(180)))
                                .togetherWith(
                                    fadeOut(tween(120)) +
                                        scaleOut(targetScale = 0.98f, animationSpec = tween(130))
                                )
                        },
                        contentAlignment = Alignment.Center,
                        label = "gpsLeadingControl",
                        modifier = Modifier
                            .weight(if (gpsState.enabled) 0.82f else 0.60f)
                            .height(COMPACT_SETTINGS_WHEEL_HEIGHT),
                    ) { controlMode ->
                        when (controlMode) {
                            GpsLeadingControlMode.LAST_UPDATED -> GpsLastUpdatedWheel(
                                updatedAt = updatedAt,
                                modifier = Modifier.fillMaxSize(),
                            )
                            GpsLeadingControlMode.CLEAR_PAIRING -> {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    GlassButton(
                                        onClick = { showReset = true },
                                        enabled = gpsConfigurationEnabled &&
                                            hasGpsPairing,
                                        shape = GPS_ACTION_BUTTON_SHAPE,
                                        contentPadding = PaddingValues(0.dp),
                                        modifier = Modifier.size(42.dp),
                                    ) {
                                        Icon(
                                            Icons.Default.LinkOff,
                                            stringResource(R.string.gps_clear_pairing),
                                            tint = colors.onSurfaceVariant,
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                }
                            }
                            GpsLeadingControlMode.HIDDEN -> Spacer(Modifier.fillMaxSize())
                        }
                    }
                    GpsUpdateFrequencyWheel(
                        selected = gpsUpdateFrequency,
                        onValueCommitted = gpsViewModel::setUpdateFrequency,
                        onDetent = haptics::tick,
                        onSyncNow = gpsViewModel::syncNow,
                        canSyncNow = gpsState.canSyncNow,
                        enabled = gpsConfigurationEnabled,
                        emphasized = !gpsConfigurationEnabled,
                        showFrequency = !gpsState.enabled,
                        showCountdown = timingControlsVisible,
                        lastUpdatedAtMs = gpsState.lastSentAtMs,
                        status = gpsState.status,
                        modifier = Modifier.weight(if (gpsState.enabled) 0.86f else 1.08f),
                    )
                    GpsStatusButton(
                        status = gpsState.status,
                        enabled = gpsState.enabled,
                        modifier = Modifier.weight(1.18f),
                        onClick = {
                            haptics.tick()
                            toggleGps()
                        },
                        onHoldStart = haptics::startProgressiveHold,
                        onHoldCancel = haptics::cancelProgressiveHold,
                        onHoldComplete = {
                            haptics.completeProgressiveHold()
                            toggleGps()
                        },
                    )
                }
            }
            }
            }
        }
        hintText?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = colors.accentBlue,
                modifier = Modifier.align(Alignment.End).padding(top = 5.dp),
            )
        }
    }
    if (showReset) {
        GpsResetPairingDialog(
            onConfirm = { showReset = false; gpsViewModel.clearPairing() },
            onDismiss = { showReset = false },
        )
    }
}

@Composable
private fun GpsPlaceLookupBubble(
    expanded: Boolean,
    state: GpsPlaceLookupState,
    onDismiss: () -> Unit,
) {
    val colors = AppTheme.colors
    val bubbleShape = GPS_PLACE_BUBBLE_SHAPE
    var retainedState by remember { mutableStateOf(state) }
    SideEffect {
        if (expanded) retainedState = state
    }
    // Keep the last real address through the exit animation. Clearing the lookup owner must not
    // replace it with an idle/default frame while the bubble is visibly folding away.
    val displayedState = if (expanded) state else retainedState
    val bubbleVisibility = rememberGenieVisibility(expanded)
    val density=LocalDensity.current
    var bubbleHostBounds by remember { mutableStateOf<Rect?>(null) }
    if (bubbleVisibility.mounted.value) {
        Popup(
            alignment = Alignment.BottomCenter,
            onDismissRequest = onDismiss,
            properties = PopupProperties(focusable = false),
        ) {
            Column(Modifier.onGloballyPositioned { bubbleHostBounds=it.boundsInRoot() }) {
            GenieInlinePanel(bubbleVisibility,anchor={
                bubbleHostBounds?.let { bounds ->
                    val h=with(density) { COMPACT_SETTINGS_WHEEL_HEIGHT.toPx() }
                    Rect(bounds.center.x-h/2,bounds.bottom-h,bounds.center.x+h/2,bounds.bottom)
                }
            }) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 270.dp)
                        .clip(bubbleShape)
                        .background(colors.glassSurfaceHeavy)
                        .border(1.dp, colors.glassPanelBorder, bubbleShape),
                ) {
                    AnimatedContent(
                        targetState = displayedState,
                        transitionSpec = {
                            (fadeIn(tween(170, delayMillis = 45)) togetherWith
                                fadeOut(tween(110)))
                                .using(
                                    SizeTransform(
                                        clip = false,
                                        sizeAnimationSpec = { _, _ ->
                                            tween(220, easing = FastOutSlowInEasing)
                                        },
                                    )
                                )
                        },
                        contentAlignment = Alignment.TopStart,
                        label = "gpsPlaceBubbleContent",
                        modifier = Modifier.widthIn(max = 270.dp),
                    ) { lookup ->
                        Column(
                            modifier = Modifier
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                        ) {
                            when (lookup.status) {
                                GpsPlaceLookupStatus.IDLE,
                                GpsPlaceLookupStatus.LOADING -> Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(19.dp),
                                        strokeWidth = 2.25.dp,
                                        color = colors.accentBlue,
                                    )
                                    Text(
                                        text = stringResource(R.string.gps_place_loading),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                                GpsPlaceLookupStatus.SUCCESS -> {
                                    Text(
                                        text = lookup.placeName.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.onBackground,
                                        softWrap = true,
                                        maxLines = 8,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 242.dp),
                                    )
                                }
                                GpsPlaceLookupStatus.ERROR -> {
                                    Text(
                                        text = stringResource(R.string.gps_place_unavailable),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.onSurfaceVariant,
                                        softWrap = true,
                                        modifier = Modifier.widthIn(max = 242.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.align(Alignment.CenterHorizontally).width(COMPACT_SETTINGS_WHEEL_HEIGHT).height(COMPACT_SETTINGS_WHEEL_HEIGHT+8.dp)
                .clickable(interactionSource=remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication=null,onClick=onDismiss))
            }
        }
    }
}

@Composable
private fun GpsConnectionGuide(
    hasGpsPairing: Boolean,
    showHelpButton: Boolean,
    helpAttention: Boolean,
    onHelpClick: () -> Unit,
    onHelpPositioned: (androidx.compose.ui.layout.LayoutCoordinates) -> Unit,
    modifier: Modifier = Modifier,
) {
    val helpAlpha by animateFloatAsState(
        targetValue = if (showHelpButton) 1f else 0f,
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "gpsHelpButtonAlpha",
    )
    val helpScale by animateFloatAsState(
        targetValue = if (showHelpButton) 1f else 0.92f,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "gpsHelpButtonScale",
    )
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
        ) {
            GpsConnectionSteps(
                hasGpsPairing = hasGpsPairing,
            )
            TipLightbulbButton(
                onClick = { if (showHelpButton) onHelpClick() },
                contentDescription = stringResource(R.string.gps_auto_write),
                attention = helpAttention && showHelpButton,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(30.dp)
                    .graphicsLayer {
                        alpha = helpAlpha
                        scaleX = helpScale
                        scaleY = helpScale
                    }
                    .onGloballyPositioned(onHelpPositioned),
            )
        }
    }
}

@Composable
private fun GpsConnectionSteps(
    hasGpsPairing: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        // The help button occupies only the top preparation area. Do not reserve its width for
        // the pairing instruction below; that card sits lower and can use the full panel width.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 36.dp),
        ) {
            GpsPreparationRow(
                icon = Icons.Default.PhoneAndroid,
                title = stringResource(R.string.gps_phone_label),
                detail = stringResource(R.string.gps_phone_ready),
            )
            Spacer(Modifier.height(10.dp))
            GpsPreparationRow(
                icon = Icons.Default.PhotoCamera,
                title = stringResource(R.string.gps_camera_label),
                detail = stringResource(R.string.gps_camera_ready),
                status = stringResource(R.string.gps_paired_badge).takeIf {
                    hasGpsPairing
                },
            )
        }
        if (!hasGpsPairing) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                shape = GPS_DETAIL_ITEM_SHAPE,
                color = colors.accentBlue.copy(alpha = 0.065f),
                border = BorderStroke(1.dp, colors.accentBlue.copy(alpha = 0.20f)),
            ) {
                Column(modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.gps_first_pairing_label),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.accentBlue,
                        )
                        Text(
                            text = stringResource(R.string.gps_first_pairing_path),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                lineHeight = 13.sp,
                            ),
                            color = colors.onBackground,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GpsPreparationRow(
    icon: ImageVector,
    title: String,
    detail: String,
    status: String? = null,
) {
    val colors = AppTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.accentBlue.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accentBlue,
                modifier = Modifier.size(17.dp),
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurfaceVariant,
                )
                status?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.accentBlue,
                        modifier = Modifier
                            .padding(start = 5.dp)
                            .clip(RoundedCornerShape(50))
                            .background(colors.accentBlue.copy(alpha = 0.08f))
                            .border(
                                width = 1.dp,
                                color = colors.accentBlue.copy(alpha = 0.18f),
                                shape = RoundedCornerShape(50),
                            )
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = colors.onBackground,
            )
        }
    }
}

/** 单个经纬度框，点击后保持坐标显示并触发复制与地点解析。 */
@Composable
private fun GpsCoordinateValueSurface(
    value: String,
    tintColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val coordinateStyle = LocalTextStyle.current.copy(
        fontSize = GPS_VALUE_FONT_SIZE,
        lineHeight = GPS_VALUE_LINE_HEIGHT,
        fontWeight = FontWeight.SemiBold,
    )
    GpsDetailItemSurface(
        modifier = modifier,
        onClick = onClick,
        horizontalPadding = 8.dp,
        tintColor = tintColor,
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val textWidth = textMeasurer.measure(
                text = value,
                style = coordinateStyle,
                softWrap = false,
                maxLines = 1,
            ).size.width
            val availableWidth = with(density) { maxWidth.toPx() }
            val fontScale = if (textWidth > 0) (availableWidth / textWidth).coerceAtMost(1f) else 1f
            Text(
                text = value,
                style = coordinateStyle,
                fontSize = GPS_VALUE_FONT_SIZE * fontScale,
                lineHeight = GPS_VALUE_LINE_HEIGHT,
                fontWeight = FontWeight.SemiBold,
                color = colors.onBackground,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 坐标与海拔共用同一套容器，避免可点击状态改变静止时的底色、描边或圆角。 */
@Composable
private fun GpsDetailItemSurface(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    horizontalPadding: Dp = 14.dp,
    tintColor: Color? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = AppTheme.colors
    val dark = colors.background.luminance() < 0.5f
    val surfaceColor = tintColor?.copy(alpha = if (dark) 0.10f else 0.065f)
        ?: colors.onBackground.copy(alpha = 0.05f)
    val borderColor = tintColor?.copy(alpha = if (dark) 0.28f else 0.20f)
        ?: colors.glassPanelBorder
    val rowContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .height(COMPACT_SETTINGS_WHEEL_HEIGHT)
                .padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
    if (onClick == null) {
        Surface(
            modifier = modifier,
            shape = GPS_DETAIL_ITEM_SHAPE,
            color = surfaceColor,
            border = BorderStroke(1.dp, borderColor),
            content = rowContent,
        )
    } else {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = GPS_DETAIL_ITEM_SHAPE,
            color = surfaceColor,
            border = BorderStroke(1.dp, borderColor),
            content = rowContent,
        )
    }
}

@Composable
private fun GpsLastUpdatedWheel(
    updatedAt: String?,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val displayText = updatedAt ?: "--:--:--"
    ReleaseCommitWheel(
        options = listOf(displayText),
        selected = displayText,
        optionLabel = { it },
        onValueCommitted = {},
        label = null,
        wheelHeight = COMPACT_SETTINGS_WHEEL_HEIGHT,
        cornerRadius = 14.dp,
        optionRowHeight = COMPACT_SETTINGS_WHEEL_ROW_HEIGHT,
        optionFontSize = COMPACT_SETTINGS_WHEEL_FONT_SIZE,
        showDragHint = false,
        accentColor = colors.accentBlue,
        enabled = true,
        readOnly = true,
        emphasized = updatedAt != null,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun GpsUpdateFrequencyWheel(
    selected: GpsUpdateFrequency,
    onValueCommitted: (GpsUpdateFrequency) -> Unit,
    onDetent: () -> Unit,
    onSyncNow: () -> Unit,
    canSyncNow: Boolean,
    emphasized: Boolean,
    showFrequency: Boolean,
    showCountdown: Boolean,
    lastUpdatedAtMs: Long?,
    status: GpsStatus,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val frequencyLabels = mapOf(
        GpsUpdateFrequency.THIRTY_SECONDS to stringResource(R.string.gps_frequency_30_seconds),
        GpsUpdateFrequency.ONE_MINUTE to stringResource(R.string.gps_frequency_1_minute),
        GpsUpdateFrequency.TWO_MINUTES to stringResource(R.string.gps_frequency_2_minutes),
        GpsUpdateFrequency.FIVE_MINUTES to stringResource(R.string.gps_frequency_5_minutes),
    )
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(showCountdown, lastUpdatedAtMs, selected) {
        if (!showCountdown) return@LaunchedEffect
        while (isActive) {
            nowMs = System.currentTimeMillis()
            delay((1_000L - nowMs % 1_000L).coerceAtLeast(50L))
        }
    }
    val updateBurst = remember { Animatable(0f) }
    var updateBurstId by remember { mutableIntStateOf(0) }
    LaunchedEffect(status == GpsStatus.WRITING) {
        if (status == GpsStatus.WRITING) updateBurstId += 1
    }
    // 写入可能几十毫秒内结束。用独立事件播放完整光效，避免随 WRITING 消失而被取消。
    LaunchedEffect(updateBurstId) {
        if (updateBurstId == 0) return@LaunchedEffect
        updateBurst.snapTo(0f)
        updateBurst.animateTo(
            targetValue = 1f,
            animationSpec = tween(85, easing = FastOutSlowInEasing),
        )
        updateBurst.animateTo(
            targetValue = 0f,
            animationSpec = tween(360, easing = FastOutSlowInEasing),
        )
    }
    val controlMode = when {
        showCountdown -> GpsUpdateControlMode.COUNTDOWN
        showFrequency -> GpsUpdateControlMode.FREQUENCY
        else -> GpsUpdateControlMode.HIDDEN
    }
    AnimatedContent(
        targetState = controlMode,
        transitionSpec = {
            (fadeIn(tween(180, delayMillis = 25)) +
                scaleIn(initialScale = 0.98f, animationSpec = tween(180)))
                .togetherWith(
                    fadeOut(tween(120)) +
                        scaleOut(targetScale = 0.99f, animationSpec = tween(130))
                )
        },
        contentAlignment = Alignment.Center,
        label = "gpsUpdateControlMode",
        modifier = modifier
            .fillMaxWidth()
            .height(COMPACT_SETTINGS_WHEEL_HEIGHT),
    ) { mode ->
        when (mode) {
            GpsUpdateControlMode.COUNTDOWN -> {
            val remainingSeconds = gpsNextUpdateRemainingSeconds(
                lastUpdatedAtMs = lastUpdatedAtMs,
                intervalMillis = selected.intervalMillis,
                nowMs = nowMs,
            )
            val countdownText = when {
                remainingSeconds == null -> "--:--"
                else -> gpsCountdownText(remainingSeconds)
            }
            val syncNowLabel = stringResource(R.string.gps_sync_now)
            ReleaseCommitWheel(
                options = listOf(countdownText),
                selected = countdownText,
                optionLabel = { it },
                onValueCommitted = {},
                onActivated = onSyncNow,
                label = null,
                wheelHeight = COMPACT_SETTINGS_WHEEL_HEIGHT,
                cornerRadius = 14.dp,
                optionRowHeight = COMPACT_SETTINGS_WHEEL_ROW_HEIGHT,
                optionFontSize = COMPACT_SETTINGS_WHEEL_FONT_SIZE,
                showDragHint = false,
                accentColor = colors.statusConnected,
                enabled = true,
                readOnly = !canSyncNow || !showCountdown,
                emphasized = true,
                burstProgress = updateBurst.value,
                modifier = Modifier.fillMaxSize().semantics {
                    role = Role.Button
                    contentDescription = syncNowLabel
                },
            )
            }
            GpsUpdateControlMode.FREQUENCY -> {
                ReleaseCommitWheel(
                    options = GPS_UPDATE_FREQUENCY_OPTIONS,
                    selected = selected,
                    optionLabel = { frequency -> frequencyLabels.getValue(frequency) },
                    onValueCommitted = onValueCommitted,
                    onDetent = onDetent,
                    label = stringResource(R.string.gps_update_frequency_label),
                    wheelHeight = COMPACT_SETTINGS_WHEEL_HEIGHT,
                    cornerRadius = 14.dp,
                    optionRowHeight = COMPACT_SETTINGS_WHEEL_ROW_HEIGHT,
                    optionFontSize = COMPACT_SETTINGS_WHEEL_FONT_SIZE,
                    showDragHint = true,
                    accentColor = colors.accentBlue,
                    enabled = enabled,
                    emphasized = emphasized,
                    showEmphasisBorder = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            GpsUpdateControlMode.HIDDEN -> Spacer(Modifier.fillMaxSize())
        }
    }
}

private val GPS_UPDATE_FREQUENCY_OPTIONS = GpsUpdateFrequency.values().toList()

@Composable
private fun GpsStatusButton(
    status: GpsStatus,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldCancel: () -> Unit,
    onHoldComplete: () -> Unit,
) {
    val colors = AppTheme.colors
    val buttonState = gpsStatusButtonState(enabled, status)
    val requiresHold = gpsStatusRequiresHoldToDisable(enabled, status)
    val holdToDisableLabel = stringResource(R.string.gps_hold_to_disable)
    val latestOnHoldStart by rememberUpdatedState(onHoldStart)
    val latestOnHoldCancel by rememberUpdatedState(onHoldCancel)
    val latestOnHoldComplete by rememberUpdatedState(onHoldComplete)
    val holdAnimationScope = rememberCoroutineScope()
    var holdPressed by remember { mutableStateOf(false) }
    LaunchedEffect(requiresHold) {
        if (!requiresHold) holdPressed = false
    }
    val holdGlowProgress by animateFloatAsState(
        targetValue = if (holdPressed) 1f else 0f,
        animationSpec = tween(if (holdPressed) 90 else 170, easing = FastOutSlowInEasing),
        label = "gpsHoldGlow",
    )
    // 状态只由文案表达；按钮材质不再叠加连接色，避免各主题出现绿色或彩色光圈。
    // GPS remains on the app's semantic foreground color; it does not inherit material-skin
    // foreground overrides used by the other themed controls.
    val foreground = colors.onBackground
    val buttonShape = GPS_ACTION_BUTTON_SHAPE
    val buttonModifier = modifier
        .fillMaxWidth()
        .height(COMPACT_SETTINGS_WHEEL_HEIGHT)
    Box(modifier = buttonModifier) {
        GlassButton(
            onClick = onClick,
            enabled = !requiresHold,
            disabledAlpha = 1f,
            shape = buttonShape,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.matchParentSize(),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        color = foreground.copy(alpha = 0.055f * holdGlowProgress),
                        shape = buttonShape,
                    ),
            ) {
                AnimatedContent(
                    targetState = buttonState,
                    transitionSpec = {
                        val direction = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                        (slideInVertically(
                            animationSpec = tween(220, easing = FastOutSlowInEasing),
                            initialOffsetY = { height -> height * direction },
                        ) + fadeIn(tween(150, delayMillis = 35))) togetherWith
                            (slideOutVertically(
                                animationSpec = tween(190, easing = FastOutSlowInEasing),
                                targetOffsetY = { height -> -height * direction },
                            ) + fadeOut(tween(120)))
                    },
                    label = "gpsStatusButtonText",
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentSize(Alignment.Center),
                ) { state ->
                    val label = when (state) {
                        GpsStatusButtonState.OFF -> stringResource(R.string.gps_enable)
                        GpsStatusButtonState.SEARCHING -> stringResource(R.string.gps_searching)
                        GpsStatusButtonState.CONNECTING -> stringResource(R.string.gps_connecting)
                        GpsStatusButtonState.PAIRING -> stringResource(R.string.gps_pairing)
                        GpsStatusButtonState.CAMERA_CONFIRM ->
                            stringResource(R.string.gps_camera_confirm)
                        GpsStatusButtonState.ENABLED -> holdToDisableLabel
                        GpsStatusButtonState.NEEDS_CAMERA -> stringResource(R.string.gps_need_camera)
                        GpsStatusButtonState.AP_UNAVAILABLE ->
                            stringResource(R.string.gps_ap_unavailable)
                        GpsStatusButtonState.ERROR -> stringResource(R.string.gps_retry)
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = foreground,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        if (requiresHold) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(buttonShape)
                    .semantics {
                        role = Role.Button
                        contentDescription = holdToDisableLabel
                        onLongClick(label = holdToDisableLabel) {
                            latestOnHoldComplete()
                            true
                        }
                    }
                    .pointerInput(requiresHold) {
                        detectTapGestures(
                            onPress = {
                                holdPressed = true
                                latestOnHoldStart()
                                var completed = false
                                val holdJob = holdAnimationScope.launch {
                                    delay(PROGRESSIVE_HOLD_HAPTIC_DURATION_MS.toLong())
                                    completed = true
                                    holdPressed = false
                                    latestOnHoldComplete()
                                }
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    holdJob.cancel()
                                    if (!completed) {
                                        latestOnHoldCancel()
                                        holdPressed = false
                                    }
                                }
                            },
                        )
                    },
            )
        }
    }
}

/**
 * 设置分区卡片：面板内的一块玻璃子容器——极淡的内嵌底色 + 细描边圆角，
 * 把相关设置聚成一个视觉区域。[borderColor] 可覆盖描边（如目录未设时橙色强调）。
 */
@Composable
internal fun SettingsCard(
    modifier: Modifier = Modifier,
    borderColor: Color = AppTheme.colors.glassPanelBorder,
    tintColor: Color? = null,
    pressAccentColor: Color? = null,
    attentionColor: Color? = null,
    attentionProgress: Float = 0f,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val enhancedPress = pressAccentColor != null
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && enabled && onClick != null) {
            if (enhancedPress) 0.982f else 0.992f
        } else {
            1f
        },
        animationSpec = if (pressed) tween(80) else Motion.bouncy(),
        label = "settingsCardPress",
    )
    val pressProgress by animateFloatAsState(
        targetValue = if (pressed && enabled && onClick != null && enhancedPress) 1f else 0f,
        animationSpec = if (pressed) tween(90) else Motion.bouncy(),
        label = "settingsCardPressHighlight",
    )
    val normalizedAttention = attentionProgress.coerceIn(0f, 1f)
    val effectiveBorderColor = when {
        pressAccentColor != null && pressProgress > 0f -> pressAccentColor.copy(
            alpha = 0.52f + 0.30f * pressProgress,
        )
        attentionColor != null -> attentionColor.copy(
            alpha = 0.72f + 0.26f * normalizedAttention,
        )
        else -> borderColor
    }
    val effectiveBorderWidth = when {
        pressProgress > 0f -> 1f + 0.45f * pressProgress
        attentionColor != null -> 1.25f + 0.75f * normalizedAttention
        else -> 1f
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        enabled = enabled,
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                }
            )
            // onBackground 极低透明度：深色主题下是白色微提亮、浅色下是黑色微压暗，两套都成立。
            .background(AppTheme.colors.onBackground.copy(alpha = 0.04f))
            .then(
                tintColor?.let { accent ->
                    Modifier.background(accent.copy(alpha = 0.040f))
                } ?: Modifier
            )
            .then(
                attentionColor?.let { accent ->
                    Modifier.background(
                        accent.copy(alpha = 0.055f + 0.075f * normalizedAttention)
                    )
                } ?: Modifier
            )
            .then(
                pressAccentColor?.let { accent ->
                    Modifier.background(accent.copy(alpha = 0.10f * pressProgress))
                } ?: Modifier
            )
            .border(
                width = effectiveBorderWidth.dp,
                color = effectiveBorderColor,
                shape = shape,
            )
            .padding(12.dp),
        content = content
    )
}

/** 卡片内子项之间的细分隔线（上下留呼吸间距）。 */
@Composable
private fun CardDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .height(1.dp)
            .background(AppTheme.colors.glassPanelBorder)
    )
}

/**
 * 页脚版本铭牌。点击区域仍完整承载原来的七连击调试入口，只改变视觉，不改变页脚布局。
 */
@Composable
private fun VersionPlaque(
    text: String,
    onClick: () -> Unit,
) {
    val colors = AppTheme.colors
    val shape = RoundedCornerShape(7.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        colors.onBackground.copy(alpha = 0.10f),
                        colors.onBackground.copy(alpha = 0.035f),
                    )
                )
            )
            .border(1.dp, colors.glassPanelBorder, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Box(
            Modifier
                .size(3.dp)
                .background(colors.onSurfaceVariant.copy(alpha = 0.42f), RoundedCornerShape(50))
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = colors.onSurfaceVariant.copy(alpha = 0.82f),
            maxLines = 1,
        )
        Box(
            Modifier
                .size(3.dp)
                .background(colors.onSurfaceVariant.copy(alpha = 0.42f), RoundedCornerShape(50))
        )
    }
}

/**
 * 金色闪亮胶囊按钮（购买入口专用）：金渐变 + 缓慢周期性扫过的高光，
 * 刻意比周围的玻璃元素更亮眼。入口处 [label] 用"解锁高级版"/"高级版"，
 * ProDialog 内的购买主按钮用 [big]=true 的大号形态（配 fillMaxWidth 使用，内容居中）。
 * 金色在深浅两套主题下都成立，文字/图标用深棕保证对比度。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ProBadgeButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    big: Boolean = false,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
) {
    // 高光带相位：-1（完全在按钮左侧外）扫到 +2（完全出右侧），尾段停顿让闪光有呼吸感。
    val sheen = rememberInfiniteTransition(label = "proSheen")
    val sheenX by sheen.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "proSheenX"
    )
    val badgeShape = RoundedCornerShape(if (big) 16.dp else 14.dp)
    val surfaceModifier = modifier
        .then(if (big) Modifier.heightIn(min = 48.dp) else Modifier.height(28.dp))
        .clip(badgeShape)
        .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
    val content: @Composable () -> Unit = {
        Box(
            // big（定宽定高）需铺满 Surface 让内容居中；小号保持包裹内容，别撑满屏宽。
            modifier = (if (big) Modifier.fillMaxSize() else Modifier)
                .then(
                    if (onLongClick != null) {
                        Modifier.combinedClickable(
                            enabled = enabled,
                            onClick = onClick,
                            onLongClick = onLongClick,
                        )
                    } else {
                        Modifier
                    }
                )
                .background(
                    Brush.verticalGradient(listOf(Color(0xFFFFE082), Color(0xFFF0A93B)))
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer { translationX = size.width * sheenX }
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color.Transparent,
                                Color(0xFFFFE5A0).copy(alpha = 0.65f),
                                Color.Transparent,
                            )
                        )
                    )
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (big) 6.dp else 4.dp),
                modifier = Modifier
                    .then(if (big) Modifier else Modifier.fillMaxHeight())
                    .padding(horizontal = 12.dp, vertical = if (big) 10.dp else 0.dp)
            ) {
                Icon(
                    Icons.Default.WorkspacePremium,
                    contentDescription = null,
                    tint = Color(0xFF5D4023),
                    modifier = Modifier.size(if (big) 19.dp else 15.dp)
                )
                Text(
                    label,
                    style = if (big) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF4A3216),
                    textAlign = TextAlign.Center,
                    maxLines = if (big) 2 else 1,
                )
            }
        }
    }
    if (onLongClick != null) {
        Surface(
            shape = badgeShape,
            color = Color.Transparent,
            shadowElevation = 4.dp,
            modifier = surfaceModifier,
            content = content,
        )
    } else {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = badgeShape,
            color = Color.Transparent,
            shadowElevation = 4.dp,
            modifier = surfaceModifier,
            content = content,
        )
    }
}

/** Compact switch: a quiet track and sliding thumb, with the effects section's orange accent. */
@Composable
private fun PhotoEffectsMasterSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = AppTheme.colors
    val label = stringResource(R.string.photo_effects)
    val dark = colors.background.luminance() < 0.5f
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val position = animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "photoEffectsSwitchPosition",
    )
    val press = animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(100),
        label = "photoEffectsSwitchPress",
    )
    val offTrack = lerp(colors.surfaceVariant, colors.onSurfaceVariant, if (dark) 0.22f else 0.12f)
    val onTrack = lerp(colors.accentOrange, colors.surface, if (dark) 0.16f else 0f)
    val thumbColor = if (dark) Color(0xFFF4F5F7) else Color.White

    androidx.compose.foundation.Canvas(
        modifier = Modifier
            .size(width = 56.dp, height = 32.dp)
            .semantics { contentDescription = label }
            // Standard toggle semantics retain keyboard/TalkBack support and cancel when
            // the settings page takes over a scroll gesture. Only the parent owns persistence.
            .toggleable(
                value = checked,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
    ) {
        val progress = position.value
        val trackSize = Size(48.dp.toPx(), 28.dp.toPx())
        val trackOrigin = Offset((size.width - trackSize.width) / 2f, (size.height - trackSize.height) / 2f)
        val trackRadius = CornerRadius(trackSize.height / 2f)
        if (focused) {
            val gap = 1.5.dp.toPx()
            drawRoundRect(
                color = colors.accentOrange.copy(alpha = 0.65f),
                topLeft = trackOrigin - Offset(gap, gap),
                size = Size(trackSize.width + gap * 2f, trackSize.height + gap * 2f),
                cornerRadius = CornerRadius(trackRadius.x + gap),
                style = Stroke(1.dp.toPx()),
            )
        }
        drawRoundRect(lerp(offTrack, onTrack, progress), trackOrigin, trackSize, trackRadius)
        drawRoundRect(
            color = colors.onBackground.copy(alpha = 0.10f * (1f - progress)),
            topLeft = trackOrigin,
            size = trackSize,
            cornerRadius = trackRadius,
            style = Stroke(0.75.dp.toPx()),
        )
        val inset = 3.dp.toPx()
        val thumbSize = Size((22f + 2f * press.value).dp.toPx(), 22.dp.toPx())
        val thumbOrigin = trackOrigin + Offset(
            inset + (trackSize.width - inset * 2f - thumbSize.width) * progress,
            inset,
        )
        val thumbRadius = CornerRadius(thumbSize.height / 2f)
        drawRoundRect(
            color = Color.Black.copy(alpha = if (dark) 0.18f else 0.10f),
            topLeft = thumbOrigin + Offset(0f, 0.75.dp.toPx()),
            size = thumbSize,
            cornerRadius = thumbRadius,
        )
        drawRoundRect(thumbColor, thumbOrigin, thumbSize, thumbRadius)
    }
}

@Composable
private fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = AppTheme.colors.onBackground,
) {
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = color,
    )
}
