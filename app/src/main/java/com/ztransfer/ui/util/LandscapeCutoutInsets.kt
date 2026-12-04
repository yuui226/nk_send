package com.ztransfer.ui.util

import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.waterfall
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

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
        .union(WindowInsets.waterfall.only(WindowInsetsSides.Horizontal))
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

internal enum class LandscapeCutoutEdge { LEFT, RIGHT }

internal class LandscapeSideCutout(val inset: Dp, val bounds: Rect?) {
    fun overlapsHeight(coordinates: LayoutCoordinates): Boolean {
        val rectangle = bounds ?: return true
        val top = coordinates.positionInWindow().y
        return top < rectangle.bottom && top + coordinates.size.height > rectangle.top
    }
}

/** Uses Android's physical edge rectangle. Waterfall insets remain separate from camera holes. */
@Composable
internal fun landscapeSideCutout(edge: LandscapeCutoutEdge): LandscapeSideCutout? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P ||
        LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    ) return null
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val cutout = WindowInsets.displayCutout
    val waterfall = WindowInsets.waterfall
    val view = LocalView.current
    val windowWidth = view.rootView.width
    val platform = view.rootWindowInsets?.displayCutout
    val left = edge == LandscapeCutoutEdge.LEFT
    val reportedInset = if (left) {
        maxOf(cutout.getLeft(density, direction), platform?.safeInsetLeft ?: 0)
    } else {
        maxOf(cutout.getRight(density, direction), platform?.safeInsetRight ?: 0)
    }
    val waterfallInset = if (left) waterfall.getLeft(density, direction) else waterfall.getRight(density, direction)
    val bounds = when {
        platform == null -> null
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
            (if (left) platform.boundingRectLeft else platform.boundingRectRight).takeUnless { it.isEmpty }
        else -> platform.boundingRects.firstOrNull {
            if (left) it.left <= 0 && it.right <= reportedInset
            else windowWidth > 0 && it.right >= windowWidth && it.left >= windowWidth - reportedInset
        }
    }
    val rectangleInset = bounds?.let { if (left) it.right else windowWidth - it.left } ?: 0
    val inset = maxOf(reportedInset, rectangleInset)
    if (inset <= waterfallInset) return null

    return remember(inset, density, bounds) {
        LandscapeSideCutout(with(density) { inset.toDp() }, bounds)
    }
}

/** Keeps the resting page size and expands the pager's own drawing and scrolling viewport. */
internal data class HorizontalPagerEdges(val left: Int = 0, val right: Int = 0) {
    val expanded: Boolean get() = left != 0 || right != 0

    @Composable
    fun contentPadding(): PaddingValues = with(LocalDensity.current) {
        PaddingValues.Absolute(left = left.toDp(), right = right.toDp())
    }

    fun viewportExpansion(): Modifier = if (expanded) {
        val extraWidth = left + right
        Modifier.layout { measurable, constraints ->
            val viewport = measurable.measure(constraints.offset(horizontal = extraWidth))
            layout(viewport.width - extraWidth, viewport.height) {
                viewport.place(-left, 0)
            }
        }
    } else {
        Modifier
    }
}
