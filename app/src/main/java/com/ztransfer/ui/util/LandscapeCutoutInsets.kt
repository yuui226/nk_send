package com.ztransfer.ui.util

import android.content.res.Configuration
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

@Composable
internal fun landscapeCutoutInsets(orientation: Int = LocalConfiguration.current.orientation): WindowInsets =
    if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
        WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
    } else {
        WindowInsets(0, 0, 0, 0)
    }

/** Shared horizontal content bounds for the album and transfer queue. */
@Composable
internal fun landscapeListInsets(): WindowInsets {
    val orientation = LocalConfiguration.current.orientation
    val cutout = landscapeCutoutInsets(orientation)
    if (orientation != Configuration.ORIENTATION_LANDSCAPE) return cutout

    return cutout
        .union(WindowInsets.navigationControls.only(WindowInsetsSides.Right))
        .union(WindowInsets(right = 16.dp))
}
