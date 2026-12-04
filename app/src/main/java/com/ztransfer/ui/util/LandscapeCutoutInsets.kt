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

@Composable
internal fun landscapeSideInsets(
    orientation: Int = LocalConfiguration.current.orientation,
): WindowInsets {
    val cutout = landscapeCutoutInsets(orientation)
    if (orientation != Configuration.ORIENTATION_LANDSCAPE) return cutout

    return cutout.union(WindowInsets.navigationControls.only(WindowInsetsSides.Horizontal))
}

/** Both landscape directions reserve the same minimum space for the rounded corners. */
@Composable
internal fun landscapeListInsets(): WindowInsets {
    val orientation = LocalConfiguration.current.orientation
    val sides = landscapeSideInsets(orientation)
    return if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
        sides.union(WindowInsets(left = 16.dp, right = 16.dp))
    } else {
        sides
    }
}
