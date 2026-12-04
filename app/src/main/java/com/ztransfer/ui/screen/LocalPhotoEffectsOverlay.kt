package com.ztransfer.ui.screen

import com.ztransfer.effects.effectivePhotoEffectModules
import com.ztransfer.effects.PhotoEffectModule
import com.ztransfer.effects.showsPhotoEffect

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ztransfer.R
import com.ztransfer.effects.FavoriteFrameWatermarkEffect
import com.ztransfer.filter.PhotoFilterSelection
import com.ztransfer.effects.photoFilterAdjustmentsFor
import com.ztransfer.filter.photoFilterCatalogKey
import com.ztransfer.filter.DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT
import com.ztransfer.frame.PhotoFrameWatermark
import com.ztransfer.frame.PhotoFrameWatermarkContent
import com.ztransfer.frame.defaultPhotoFrameMetadataSettings
import com.ztransfer.frame.normalizePhotoFrameMetadataSettings
import com.ztransfer.frame.resolvedPhotoFrameMetadataSettings
import com.ztransfer.frame.withoutLocationFields
import com.ztransfer.license.LicenseManager
import com.ztransfer.ui.theme.AppTheme
import com.ztransfer.ui.util.landscapeListInsets
import com.ztransfer.ui.util.LandscapeCutoutEdge
import com.ztransfer.ui.util.landscapeSideCutout
import com.ztransfer.ui.util.navigationControls
import com.ztransfer.viewmodel.TransferViewModel
import com.ztransfer.viewmodel.freeEditionPhotoFrameWatermark
import kotlinx.coroutines.delay

/**
 * Phone photo workbench. One shared effect configuration applies to all selected originals;
 * the batch ViewModel owns generation and pager pages own only their bounded previews.
 */
@Composable
fun LocalPhotoEffectsPage(
    viewModel: TransferViewModel,
    onNavigateUp: () -> Unit,
    active: () -> Boolean = { true },
) {
    val pageActive = active()
    val state by viewModel.state.collectAsState()
    val isPro by LicenseManager.isPro.collectAsState()
    val colors = AppTheme.colors
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val settingsPreferences = remember(context) { LocalPhotoEffectsPreferences(context) }
    val availableFilterIds = state.photoFilters.map { it.id }
    val initialSettings = remember(settingsPreferences, availableFilterIds) {
        settingsPreferences.restore(availableFilterIds)
    }

    val batchModel = androidx.lifecycle.viewmodel.compose.viewModel<LocalPhotoBatchViewModel>()
    val batch by batchModel.state.collectAsState()
    val saving = batch.generating
    var watermarkImageImporting by remember { mutableStateOf(false) }
    var showPhotoEffectsInfo by remember { mutableStateOf(false) }
    var previewPage by remember { mutableIntStateOf(0) }
    var expandedEffectsPreview by remember { mutableStateOf<ExpandedEffectsPreview?>(null) }
    var photoEffectsInfoAnchorBounds by remember { mutableStateOf<Rect?>(null) }
    var localModules by remember(settingsPreferences) { mutableIntStateOf(settingsPreferences.restoreModules()) }
    val visibleModules = effectivePhotoEffectModules(localModules, isPro)
    var showModuleMenu by remember { mutableStateOf(false) }
    var moduleMenuAnchor by remember { mutableStateOf<Rect?>(null) }

    var decorationEnabled by remember { mutableStateOf(initialSettings.decorationEnabled) }
    var borderEnabled by remember { mutableStateOf(initialSettings.borderEnabled) }
    var preset by remember { mutableStateOf(initialSettings.preset) }
    var metadataSettings by remember { mutableStateOf(initialSettings.metadataSettings) }
    // Preview-only: never saved in preferences or passed to the batch exporter.
    val debugBrands = remember {
        listOf("Nikon", "SONY", "FUJIFILM", "Panasonic", "Leica", "DJI", "Apple",
            "SAMSUNG", "HUAWEI", "XIAOMI", "OPPO", "vivo", "HONOR", "OnePlus",
            "Google", "Motorola", "Nokia")
    }
    var debugBrandIndex by remember { mutableIntStateOf(-1) }
    val debugBrand = if (com.ztransfer.BuildConfig.DEBUG) debugBrands.getOrNull(debugBrandIndex) else null

    var watermarkDraft by remember { mutableStateOf(initialSettings.watermark) }
    var filterId by remember { mutableStateOf(initialSettings.filterId) }
    var grain by remember { mutableStateOf(initialSettings.grain) }
    var grainIntensities by remember { mutableStateOf(initialSettings.grainIntensities) }
    val initialLut = remember { com.ztransfer.lut.PhotoLutStore(context).restore("local") }
    var filterEnabled by remember { mutableStateOf(initialSettings.filterEnabled && initialLut == null) }
    var filterIntensity by remember {
        mutableIntStateOf(initialSettings.filterIntensityPercent)
    }
    var filterIntensities by remember { mutableStateOf(initialSettings.filterIntensities) }
    var filterAdjustments by remember { mutableStateOf(initialSettings.filterAdjustments) }
    var favoriteFrameEffects by remember {
        mutableStateOf(initialSettings.favoriteFrameEffects)
    }
    fun currentPhotoEffectsSettings() = LocalPhotoEffectsSettings(
        decorationEnabled = decorationEnabled,
        borderEnabled = borderEnabled,
        preset = preset,
        metadataSettings = metadataSettings,
        watermark = watermarkDraft,
        filterId = filterId,
        filterEnabled = filterEnabled,
        filterIntensityPercent = filterIntensity,
        grain = grain,
        grainIntensities = grainIntensities,
        filterIntensities = filterIntensities,
        filterAdjustments = filterAdjustments,
        favoriteFrameEffects = favoriteFrameEffects,
    )
    val currentSettings = currentPhotoEffectsSettings()
    LaunchedEffect(currentSettings) {
        settingsPreferences.save(currentPhotoEffectsSettings())
    }
    DisposableEffect(settingsPreferences) {
        // A synchronous directory change may clear controls immediately before disposal,
        // before rememberUpdatedState has received another composition.
        onDispose { settingsPreferences.save(currentPhotoEffectsSettings()) }
    }

    var hintText by remember { mutableStateOf("") }
    var hintVisible by remember { mutableStateOf(false) }
    var hintNonce by remember { mutableIntStateOf(0) }
    fun showHint(text: String) {
        hintText = text
        hintVisible = true
        hintNonce++
    }
    LaunchedEffect(hintNonce) {
        if (hintVisible) {
            delay(2_000)
            hintVisible = false
        }
    }

    val watermarkProOnlyText = stringResource(R.string.photo_frame_watermark_pro_only)
    val watermarkImageImportFailedText = stringResource(R.string.photo_frame_image_import_failed)
    val watermarkFavoriteImageMissingText =
        stringResource(R.string.photo_effect_favorite_image_missing)
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { activityResult ->
        if (activityResult.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val data = activityResult.data ?: return@rememberLauncherForActivityResult
        val uris = buildList {
            data.data?.let(::add)
            data.clipData?.let { clip -> for (index in 0 until clip.itemCount) add(clip.getItemAt(index).uri) }
        }.distinct()
        batchModel.select(uris)
    }
    val launchPhotoPicker = {
        photoPicker.launch(
            Intent(Intent.ACTION_PICK).apply {
                setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
                putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        )
    }
    val watermarkImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        watermarkImageImporting = true
        viewModel.importPhotoFrameWatermarkImage(uri) { result ->
            watermarkImageImporting = false
            result.fold(
                onSuccess = { imageHash ->
                    watermarkDraft = watermarkDraft.copy(
                        content = PhotoFrameWatermarkContent.IMAGE,
                        imageHash = imageHash,
                    )
                    decorationEnabled = borderEnabled || watermarkDraft.enabled
                    if (borderEnabled) {
                        viewModel.updateFavoriteFrameEffect(preset, watermarkDraft)
                    }
                },
                onFailure = { showHint(watermarkImageImportFailedText) },
            )
        }
    }

    val photoLutDraft = rememberPhotoLutDraft("local", initialLut) {
        filterEnabled = false
    }
    val photoNp3Draft = rememberPhotoNp3Draft(
        "local", state.photoFilters.firstOrNull { it.id == filterId },
        selectionAllowed = active,
        onSelected = { imported, explicit ->
            viewModel.registerPhotoFilter(imported)
            filterId = imported.id
            filterIntensity = photoFilterCatalogKey(imported.id)?.let(filterIntensities::get)
                ?: DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT
            if (explicit && active()) {
                photoLutDraft.off()
                filterEnabled = true
            }
        },
        onUnavailable = {
            filterEnabled = false
            filterId = null
            filterIntensity = DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT
        },
    )
    DisposableEffect(photoNp3Draft, settingsPreferences) {
        var previousFolder = photoNp3Draft.store.folders.folder
        val observer = photoNp3Draft.store.observeFolderChanges {
            val folder = photoNp3Draft.store.folders.folder
            val replaced = previousFolder != null && previousFolder != folder
            previousFolder = folder
            if (replaced) {
                // The draft's observer closes an external selection. Clear its remembered
                // controls even when this retained pager page currently uses a built-in.
                val cleared = clearLocalPhotoNp3DirectorySettings(currentPhotoEffectsSettings())
                filterId = cleared.filterId
                filterEnabled = cleared.filterEnabled
                filterIntensity = cleared.filterIntensityPercent
                filterIntensities = cleared.filterIntensities
                filterAdjustments = cleared.filterAdjustments
                settingsPreferences.clearNp3DirectorySettings()
            }
        }
        onDispose { observer.close() }
    }
    LaunchedEffect(filterEnabled, visibleModules, photoLutDraft.selection) {
        if (!filterEnabled || !visibleModules.showsPhotoEffect(PhotoEffectModule.FILTER) || photoLutDraft.selection != null) {
            photoNp3Draft.cancelPending()
        }
    }
    LaunchedEffect(pageActive) {
        if (!pageActive) photoNp3Draft.cancelPending()
    }
    val currentNp3Preset = state.photoFilters.firstOrNull { it.id == filterId }
    val currentNp3Uri = photoNp3Draft.sourceFor(filterId)
    fun savePhotoNp3Draft() {
        photoNp3Draft.store.save("local",
            viewModel.state.value.photoFilters.firstOrNull { it.id == filterId },
            photoNp3Draft.sourceFor(filterId))
    }
    LaunchedEffect(currentNp3Preset, currentNp3Uri) {
        savePhotoNp3Draft()
    }
    DisposableEffect(photoNp3Draft) {
        onDispose { savePhotoNp3Draft() }
    }
    fun applyModuleVisibility(mask: Int) {
        if (!mask.showsPhotoEffect(PhotoEffectModule.FILTER)) {
            photoNp3Draft.cancelPending()
            filterEnabled = false
        }
        if (!mask.showsPhotoEffect(PhotoEffectModule.GRAIN)) grain = grain.copy(enabled = false)
        if (!mask.showsPhotoEffect(PhotoEffectModule.LUT)) photoLutDraft.off()
        if (!mask.showsPhotoEffect(PhotoEffectModule.FRAME)) borderEnabled = false
        if (!mask.showsPhotoEffect(PhotoEffectModule.WATERMARK)) watermarkDraft = watermarkDraft.copy(enabled = false)
        decorationEnabled = decorationEnabled && (borderEnabled || (isPro && watermarkDraft.enabled))
    }
    LaunchedEffect(visibleModules, localModules) {
        applyModuleVisibility(visibleModules)
        // Persist the bound pair after a Pro -> free transition, so future saves use
        // the same visibility as the editor and cannot revive a hidden section later.
        if (localModules != visibleModules) {
            settingsPreferences.saveModules(visibleModules)
            localModules = visibleModules
        }
    }
    LaunchedEffect(photoLutDraft.selection, photoLutDraft.selectedUri) {
        photoLutDraft.store.save("local", photoLutDraft.selection, photoLutDraft.selectedUri?.toString())
    }
    DisposableEffect(photoLutDraft) {
        onDispose {
            // Read the draft directly: closing immediately after a detent must save that value too.
            photoLutDraft.store.save("local", photoLutDraft.selection, photoLutDraft.selectedUri?.toString())
        }
    }
    val selectedFilter = photoLutDraft.selection ?: state.photoFilters
        .firstOrNull { it.id == filterId }
        ?.takeIf { filterEnabled }
        ?.let { PhotoFilterSelection(it, filterIntensity, photoFilterAdjustmentsFor(filterId, filterAdjustments)) }
    val editorWatermark = when {
        !decorationEnabled -> PhotoFrameWatermark(enabled = false)
        isPro -> watermarkDraft.withEditorPlacementConstraints(
            borderEnabled = decorationEnabled && borderEnabled,
        )
        else -> freeEditionPhotoFrameWatermark()
    }
    val requestedRenderWatermark = if (
        editorWatermark.content == PhotoFrameWatermarkContent.TEXT
    ) {
        editorWatermark.copy(text = editorWatermark.displayText)
    } else {
        editorWatermark
    }
    var renderWatermark by remember { mutableStateOf(requestedRenderWatermark) }
    LaunchedEffect(requestedRenderWatermark) {
        val previous = renderWatermark
        val changesTextOnly = previous.text != requestedRenderWatermark.text &&
            previous.copy(text = requestedRenderWatermark.text) == requestedRenderWatermark
        if (changesTextOnly) delay(140)
        renderWatermark = requestedRenderWatermark
    }
    val hasEffect = decorationEnabled || selectedFilter != null || grain.isEnabled
    val view = LocalView.current
    DisposableEffect(view, saving) {
        val previous = view.keepScreenOn
        if (saving) view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    val metrics = LocalAdaptiveLayoutMetrics.current
    val sideBySide = metrics.isLandscape
    val pageTopInset = metrics.statusBarTop
    val controlsScrollState = rememberScrollState()
    val previewFilterPrefetch = remember(
        state.photoFilters, state.favoritePhotoFilters, filterIntensities, filterAdjustments,
        filterId, filterEnabled, photoLutDraft.selection,
    ) {
        nextPhotoFilterSelections(
            filters = state.photoFilters,
            favoriteCatalogKeys = state.favoritePhotoFilters.map { it.catalogKey },
            rememberedIntensities = filterIntensities,
            rememberedAdjustments = filterAdjustments,
            selectedId = filterId,
            enabled = filterEnabled && photoLutDraft.selection == null,
        )
    }
    val previewEffects = LocalPhotoBatchEffects(
        preset = preset,
        watermark = renderWatermark,
        borderEnabled = decorationEnabled && borderEnabled,
        metadataSettings = resolvedPhotoFrameMetadataSettings(metadataSettings, preset).withoutLocationFields(),
        filter = selectedFilter,
        grain = grain,
    )
    val currentPreviewEffects by rememberUpdatedState(previewEffects)
    val currentPreviewFilterPrefetch by rememberUpdatedState(previewFilterPrefetch)
    val currentSaving by rememberUpdatedState(saving)
    val currentDebugBrand by rememberUpdatedState(debugBrand)
    val currentHasEffect by rememberUpdatedState(hasEffect)
    val currentRequestedRenderWatermark by rememberUpdatedState(requestedRenderWatermark)
    val currentVisibleModules by rememberUpdatedState(visibleModules)
    val currentPageActive by rememberUpdatedState(pageActive)
    val currentEditorWatermark by rememberUpdatedState(editorWatermark)
    val previewPagerSlot = remember {
        movableContentOf<Boolean, Modifier> { constrainHeight, modifier ->
            LocalPhotoPreviewPager(
                photos = batch.photos,
                effects = currentPreviewEffects,
                prefetchFilters = currentPreviewFilterPrefetch,
                generating = currentSaving,
                onChoose = launchPhotoPicker,
                onOpen = { bitmap, anchorRect, comparison ->
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    expandedEffectsPreview = ExpandedEffectsPreview(bitmap, anchorRect, comparison)
                },
                onPageChanged = { previewPage = it },
                debugBrand = currentDebugBrand,
                constrainToAvailableHeight = constrainHeight,
                modifier = modifier,
            )
        }
    }
    val batchActionSlot = remember {
        movableContentOf {
            LocalPhotoBatchButton(
                batch = batch,
                hasEffect = currentHasEffect,
                onChoose = launchPhotoPicker,
                onGenerate = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    // Capture the latest text, including edits still awaiting preview debounce.
                    batchModel.generate(currentPreviewEffects.copy(watermark = currentRequestedRenderWatermark))
                },
                pageLabel = if (batch.photos.isEmpty()) null else "${previewPage + 1} / ${batch.photos.size}",
            )
            if (batch.failures.isNotEmpty()) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            stringResource(R.string.local_photo_batch_failure_detail,
                                maxOf(batch.progress.failed, batch.failures.size)),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                        batch.failures.forEach { failure ->
                            val stage = stringResource(when (failure.stage) {
                                "save" -> R.string.local_photo_error_save
                                "render" -> R.string.local_photo_error_render
                                else -> R.string.local_photo_error_prepare
                            })
                            val reason = stringResource(when (failure.kind) {
                                "memory" -> R.string.local_photo_error_memory
                                "permission" -> R.string.local_photo_error_permission
                                "missing" -> R.string.local_photo_error_missing
                                "space" -> R.string.local_photo_error_space
                                else -> R.string.local_photo_error_unknown
                            })
                            Text(
                                stringResource(R.string.local_photo_error_item, failure.number, stage) +
                                    "\n" + reason + "\n" + failure.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.statusError,
                            )
                        }
                    }
                }
            }
        }
    }
    val controlsSlot = remember {
        movableContentOf {
            PhotoColorEffectGroup(visible = currentVisibleModules.showsPhotoEffect(PhotoEffectModule.FILTER) && photoLutDraft.selection == null) {
                PhotoFilterEditor(
                    np3 = photoNp3Draft,
                    active = currentPageActive && currentVisibleModules.showsPhotoEffect(PhotoEffectModule.FILTER) &&
                        photoLutDraft.selection == null,
                    filters = state.photoFilters,
                    favoriteFilters = state.favoritePhotoFilters,
                    rememberedIntensities = filterIntensities,
                    selectedId = filterId,
                    enabled = filterEnabled && photoLutDraft.selection == null,
                    intensityPercent = filterIntensity,
                    adjustments = photoFilterAdjustmentsFor(filterId, filterAdjustments),
                    onDisabled = { filterEnabled = false },
                    onSelected = {
                        photoLutDraft.off()
                        filterId = it
                        filterIntensity = photoFilterCatalogKey(it)?.let(filterIntensities::get)
                            ?: DEFAULT_PHOTO_FILTER_INTENSITY_PERCENT
                        filterEnabled = true
                    },
                    onIntensityChanged = { selectedFilterId, intensity ->
                        filterIntensity = intensity
                        val catalogKey = photoFilterCatalogKey(selectedFilterId)
                            ?: selectedFilterId
                        filterIntensities = filterIntensities + (catalogKey to intensity)
                    },
                    onAdjustmentsChanged = { selectedFilterId, adjustments ->
                        val catalogKey = photoFilterCatalogKey(selectedFilterId) ?: selectedFilterId
                        filterAdjustments = filterAdjustments + (catalogKey to adjustments)
                    },
                    onFavoriteToggled = viewModel::toggleFavoritePhotoFilter,
                    hapticsEnabled = state.hapticsEnabled,
                )
            }
            PhotoColorEffectGroup(
                visible = currentVisibleModules.showsPhotoEffect(PhotoEffectModule.LUT) && (!(filterEnabled && state.photoFilters.any { it.id == filterId }) || photoLutDraft.selection != null),
            ) {
                PhotoLutEditor(photoLutDraft, state.hapticsEnabled)
            }
            PhotoColorEffectGroup(visible = currentVisibleModules.showsPhotoEffect(PhotoEffectModule.GRAIN)) {
                PhotoGrainEditor(
                    settings = grain,
                    onStyleSelected = { style ->
                        grain = grain.selectStyle(style, grainIntensities)
                    },
                    onIntensityChanged = { style, intensity ->
                        val next = grain.changeIntensity(style, intensity)
                        if (next != grain) {
                            grain = next
                            grainIntensities = grainIntensities + (next.style to next.intensityPercent)
                        }
                    },
                    hapticsEnabled = state.hapticsEnabled,
                )
            }
            PhotoFrameWatermarkEditor(
                showFrame = currentVisibleModules.showsPhotoEffect(PhotoEffectModule.FRAME),
                showWatermark = currentVisibleModules.showsPhotoEffect(PhotoEffectModule.WATERMARK),
                favoriteEffects = favoriteFrameEffects,
                borderEnabled = decorationEnabled && borderEnabled,
                preset = preset,
                metadataSettings = resolvedPhotoFrameMetadataSettings(
                    metadataSettings,
                    preset,
                ).withoutLocationFields(),
                showLocationFields = false,
                debugBrandLabel = if (com.ztransfer.BuildConfig.DEBUG) {
                    "Debug: " + (currentDebugBrand ?: "Original") + "  \u21bb"
                } else null,
                onCycleDebugBrand = if (com.ztransfer.BuildConfig.DEBUG) ({
                    debugBrandIndex = if (debugBrandIndex + 1 < debugBrands.size) debugBrandIndex + 1 else -1
                }) else null,
                watermark = currentEditorWatermark,
                watermarkContentSource = watermarkDraft,
                isPro = isPro,
                hapticsEnabled = state.hapticsEnabled,
                onBorderEnabledChanged = { enabled ->
                    borderEnabled = enabled
                    decorationEnabled = enabled || (isPro && watermarkDraft.enabled)
                },
                onPresetChanged = { selected ->
                    preset = selected
                    favoriteFrameEffects.firstOrNull { it.framePreset == selected }?.let { favorite ->
                        metadataSettings = metadataSettings + (selected to
                            resolvedPhotoFrameMetadataSettings(metadataSettings, selected)
                                .copy(widthPercent = favorite.frameWidthPercent, backgroundBlurPercent = favorite.backgroundBlurPercent, backgroundMaskPercent = favorite.backgroundMaskPercent))
                    }
                },
                onMetadataSettingsChanged = { updated ->
                    favoriteFrameEffects = favoriteFrameEffects.map {
                        if (it.framePreset == preset) it.copy(frameWidthPercent = updated.widthPercent, backgroundBlurPercent = updated.backgroundBlurPercent, backgroundMaskPercent = updated.backgroundMaskPercent) else it
                    }
                    val normalized = normalizePhotoFrameMetadataSettings(updated)
                        .withoutLocationFields()
                    metadataSettings = if (
                        normalized == defaultPhotoFrameMetadataSettings(preset)
                    ) {
                        metadataSettings - preset
                    } else {
                        metadataSettings + (preset to normalized)
                    }
                },
                onWatermarkChanged = { updated ->
                    if (isPro) {
                        watermarkDraft = mergeWatermarkEditKeepingPreferredPosition(
                            preferred = watermarkDraft,
                            edited = updated,
                        )
                        decorationEnabled = borderEnabled || updated.enabled
                    }
                },
                onFavoriteWatermarkApplied = { favoriteWatermark ->
                    if (isPro) {
                        watermarkDraft = favoriteWatermark.copy(enabled = favoriteWatermark.enabled && currentVisibleModules.showsPhotoEffect(PhotoEffectModule.WATERMARK))
                        decorationEnabled = borderEnabled || watermarkDraft.enabled
                    }
                },
                onWatermarkPositionChanged = { position ->
                    if (isPro) watermarkDraft = watermarkDraft.copy(position = position)
                },
                onWatermarkTextCommitted = { text ->
                    if (isPro) watermarkDraft = watermarkDraft.copy(text = text)
                },
                imageImporting = watermarkImageImporting,
                onFavoriteToggled = { favoritePreset, favoriteWatermark ->
                    favoriteFrameEffects = if (
                        favoriteFrameEffects.any { it.framePreset == favoritePreset }
                    ) {
                        favoriteFrameEffects.filterNot { it.framePreset == favoritePreset }
                    } else {
                        favoriteFrameEffects + FavoriteFrameWatermarkEffect.capture(
                            favoritePreset,
                            favoriteWatermark,
                            resolvedPhotoFrameMetadataSettings(metadataSettings, favoritePreset).widthPercent,
                            resolvedPhotoFrameMetadataSettings(metadataSettings, favoritePreset).backgroundBlurPercent,
                            resolvedPhotoFrameMetadataSettings(metadataSettings, favoritePreset).backgroundMaskPercent,
                        )
                    }
                },
                onFavoriteUpdated = { favoritePreset, favoriteWatermark ->
                    favoriteFrameEffects = favoriteFrameEffects.map { favorite ->
                        if (favorite.framePreset == favoritePreset) {
                            FavoriteFrameWatermarkEffect.capture(
                                favoritePreset,
                                favoriteWatermark,
                                resolvedPhotoFrameMetadataSettings(metadataSettings, favoritePreset).widthPercent,
                                resolvedPhotoFrameMetadataSettings(metadataSettings, favoritePreset).backgroundBlurPercent,
                                resolvedPhotoFrameMetadataSettings(metadataSettings, favoritePreset).backgroundMaskPercent,
                            )
                        } else {
                            favorite
                        }
                    }
                },
                onFavoriteImageMissing = {
                    showHint(watermarkFavoriteImageMissingText)
                },
                onProRequired = { showHint(watermarkProOnlyText) },
                onImageRequested = {
                    if (isPro && !watermarkImageImporting) {
                        watermarkImagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                },
            )
        }
    }

    val navigationSideInsets = WindowInsets.navigationControls.only(WindowInsetsSides.Horizontal)
    val navigationBottomInset = WindowInsets.navigationControls.only(WindowInsetsSides.Bottom)
    val topPadding = metrics.topBarTopPadding(portraitExtra = 16.dp, includeDisplayCutout = !sideBySide)
    val topCutoutInset = WindowInsets.displayCutout.only(WindowInsetsSides.Top)
    val landscapeScrollInsets = topCutoutInset.union(navigationBottomInset)
    val rightCutout = if (sideBySide) landscapeSideCutout(LandscapeCutoutEdge.RIGHT) else null
    val rightEdgePadding = if (rightCutout != null) {
        navigationSideInsets.union(WindowInsets.waterfall).asPaddingValues()
            .calculateRightPadding(LocalLayoutDirection.current).coerceAtLeast(10.dp)
    } else {
        0.dp
    }
    val rightControlInset = ((rightCutout?.inset ?: 0.dp) - rightEdgePadding).coerceAtLeast(0.dp)
    val foregroundInsets = when {
        rightCutout != null -> landscapeListInsets().only(WindowInsetsSides.Left)
            .union(WindowInsets(right = rightEdgePadding))
            .union(WindowInsets.displayCutout.only(WindowInsetsSides.Bottom))
        sideBySide -> navigationSideInsets.union(
            WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        )
        else -> navigationSideInsets
    }
    // In landscape, extra spacing moves with the controls and the scroll viewport starts at the edge.
    Box(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(foregroundInsets)
                .padding(top = if (sideBySide) 0.dp else topPadding),
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = if (sideBySide) metrics.settingsEffectsSideBySideMaxWidth else 680.dp)
                    .fillMaxSize()
                    .align(Alignment.TopCenter)
                    .clearFocusOnBackgroundTap(enabled = true) {
                        focusManager.clearFocus()
                    }
                    .then(
                        if (sideBySide) {
                            Modifier
                                .windowInsetsPadding(WindowInsets(right = 10.dp))
                                .absolutePadding(left = if (rightCutout == null) 14.dp else 0.dp)
                        } else {
                            Modifier
                                .verticalScroll(controlsScrollState)
                                .windowInsetsPadding(navigationBottomInset)
                                .padding(start = 20.dp, end = 20.dp, bottom = 16.dp)
                        },
                    ),
            ) {
                val headerRow: @Composable () -> Unit = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlassButton(
                            onClick = { photoNp3Draft.cancelPending(); onNavigateUp() },
                            modifier = Modifier.size(38.dp),
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowUp,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = colors.onBackground,
                                modifier = Modifier.size(23.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.local_photo_effects_entry),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        PhotoEffectModuleButton(
                            onClick = { showModuleMenu = true },
                            modifier = Modifier.size(38.dp).onGloballyPositioned { moduleMenuAnchor = it.boundsInRoot() },
                        )
                        Spacer(Modifier.width(8.dp))
                        TipLightbulbButton(
                            onClick = {
                                viewModel.markLocalPhotoEffectsHelpViewed()
                                showPhotoEffectsInfo = true
                            },
                            contentDescription = stringResource(R.string.photo_effects_info_title),
                            attention = !state.localPhotoEffectsHelpViewed,
                            modifier = Modifier
                                .size(38.dp)
                                .onGloballyPositioned {
                                    photoEffectsInfoAnchorBounds = it.boundsInRoot()
                                },
                        )
                    }
                }

                if (sideBySide) {
                    // 横屏预览占用独立的一列，选图、生成和错误详情随右侧操作区滚动。
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val gap = 12.dp
                        val columnWidth = (maxWidth - gap - rightControlInset).coerceAtLeast(0.dp)
                        val rightWidth = (columnWidth * 0.44f).coerceAtLeast(
                            minOf(272.dp, columnWidth * 0.64f),
                        )
                        val leftWidth = (columnWidth - rightWidth).coerceAtMost(600.dp)
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            previewPagerSlot(
                                true,
                                Modifier
                                    .width(leftWidth)
                                    .fillMaxHeight()
                                    .windowInsetsPadding(topCutoutInset)
                                    .padding(top = topPadding, bottom = 8.dp),
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    // Keep every control inside the same edge while the column scrolls.
                                    .absolutePadding(right = rightControlInset)
                                    .verticalScroll(controlsScrollState)
                                    .windowInsetsPadding(landscapeScrollInsets)
                                    .padding(top = topPadding),
                            ) {
                                headerRow()
                                Spacer(Modifier.height(10.dp))
                                batchActionSlot()
                                Spacer(Modifier.height(10.dp))
                                controlsSlot()
                                Spacer(Modifier.height(18.dp))
                            }
                        }
                    }
                } else {
                    headerRow()
                    Spacer(Modifier.height(14.dp))
                    previewPagerSlot(false, Modifier)
                    Spacer(Modifier.height(10.dp))
                    batchActionSlot()
                    Spacer(Modifier.height(10.dp))
                    controlsSlot()
                    Spacer(Modifier.height(18.dp))
                }
            }
            AnimatedVisibility(
                visible = hintVisible,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(navigationBottomInset)
                    .padding(bottom = 28.dp),
            ) {
                GlassHintSurface(
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Text(
                        text = hintText,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onBackground,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                }
            }
            if (showModuleMenu) {
                PhotoEffectModuleMenu(visibleModules, moduleMenuAnchor,
                    isPro = isPro,
                    onChange = { mask ->
                        applyModuleVisibility(mask)
                        settingsPreferences.saveModules(mask)
                        localModules = mask
                    },
                    onDismiss = { showModuleMenu = false },
                    hapticsEnabled = state.hapticsEnabled,
                    parentTopInset = pageTopInset,
                )
            }
            if (showPhotoEffectsInfo) {
                PhotoEffectsInfoBubble(
                    anchorBounds = photoEffectsInfoAnchorBounds,
                    onDismiss = { showPhotoEffectsInfo = false },
                    description = stringResource(R.string.local_photo_effects_info_description),
                    gestureHint = stringResource(R.string.local_photo_effects_gesture_hint),
                    extraHints = listOf(
                        stringResource(R.string.local_photo_effects_exif_hint),
                        stringResource(R.string.local_photo_same_folder_hint),
                    ),
                    parentTopInset = pageTopInset,
                )
            }
        }
        expandedEffectsPreview?.let { preview ->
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

}
