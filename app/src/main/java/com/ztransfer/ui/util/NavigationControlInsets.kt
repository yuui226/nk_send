package com.ztransfer.ui.util

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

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
