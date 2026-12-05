package com.ztransfer.ui.util

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

private val EmptyStatusBarInsets = WindowInsets(0, 0, 0, 0)

internal fun layoutStatusBarInsets(isLandscape: Boolean, portraitInsets: WindowInsets): WindowInsets =
    if (isLandscape) EmptyStatusBarInsets else portraitInsets.only(WindowInsetsSides.Top)

/** Use the destination layout during rotation, independently of the system bar animation. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun layoutStatusBarInsets(isLandscape: Boolean): WindowInsets =
    layoutStatusBarInsets(isLandscape, WindowInsets.statusBarsIgnoringVisibility)

@Composable
internal fun portraitSystemBarInsets(isLandscape: Boolean): WindowInsets =
    layoutStatusBarInsets(isLandscape)
        .union(WindowInsets.captionBar.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        .union(WindowInsets.navigationControls.only(WindowInsetsSides.Horizontal))

/** Clearance for system navigation and a physical bottom cutout. Page viewports stay full-size. */
@OptIn(ExperimentalLayoutApi::class)
internal val WindowInsets.Companion.navigationControls: WindowInsets
    @Composable get() = navigationBarsIgnoringVisibility
        .union(mandatorySystemGestures.only(WindowInsetsSides.Bottom))
        .union(tappableElement.only(WindowInsetsSides.Bottom))
        .union(displayCutout.only(WindowInsetsSides.Bottom))

@Composable
internal fun Modifier.navigationControlsPadding(): Modifier =
    windowInsetsPadding(WindowInsets.navigationControls)
