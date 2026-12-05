package com.ztransfer.ui.util

import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.view.RoundedCorner
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.waterfall
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.offset
import kotlin.math.ceil
import kotlin.math.sqrt

private val EmptyInsets = WindowInsets(0, 0, 0, 0)

private data class WindowDisplayGeometry(
    val cutoutInsets: WindowInsets = EmptyInsets,
    val leftCutout: Rect? = null,
    val roundedCorners: WindowInsets = EmptyInsets,
)

private val LocalWindowDisplayGeometry = compositionLocalOf { WindowDisplayGeometry() }

/** Inset each axis by the diagonal intersection of a circular screen corner. */
internal fun roundedCornerClearance(radius: Int): Int =
    ceil(radius * (1.0 - sqrt(0.5))).toInt()

@RequiresApi(Build.VERSION_CODES.S)
private fun View.readRoundedCornerInsets(): WindowInsets {
    val insets = rootWindowInsets ?: return EmptyInsets
    val topLeft = roundedCornerClearance(insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0)
    val topRight = roundedCornerClearance(insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0)
    val bottomLeft = roundedCornerClearance(insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius ?: 0)
    val bottomRight = roundedCornerClearance(insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius ?: 0)
    return WindowInsets(
        left = maxOf(topLeft, bottomLeft),
        top = maxOf(topLeft, topRight),
        right = maxOf(topRight, bottomRight),
        bottom = maxOf(bottomLeft, bottomRight),
    )
}

private fun View.readDisplayGeometry(): WindowDisplayGeometry {
    val roundedCorners = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) readRoundedCornerInsets() else EmptyInsets
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return WindowDisplayGeometry(roundedCorners = roundedCorners)
    val cutout = rootWindowInsets?.displayCutout ?: return WindowDisplayGeometry(roundedCorners = roundedCorners)
    val width = rootView.width
    val left = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        cutout.boundingRectLeft.takeUnless { it.isEmpty }
    } else {
        cutout.boundingRects.firstOrNull { it.left <= 0 && it.right <= cutout.safeInsetLeft }
    }
    val right = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        cutout.boundingRectRight.takeUnless { it.isEmpty }
    } else {
        cutout.boundingRects.firstOrNull { width > 0 && it.right >= width && it.left >= width - cutout.safeInsetRight }
    }
    return WindowDisplayGeometry(
        cutoutInsets = WindowInsets(
            left = maxOf(cutout.safeInsetLeft, left?.right ?: 0),
            top = cutout.safeInsetTop,
            right = maxOf(cutout.safeInsetRight, right?.let { width - it.left } ?: 0),
            bottom = cutout.safeInsetBottom,
        ),
        leftCutout = left,
        roundedCorners = roundedCorners,
    )
}

/** Observe the owning window without replacing Compose's insets listener. */
@Composable
internal fun ProvideWindowDisplayGeometry(content: @Composable () -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
        content()
        return
    }
    val view = LocalView.current
    val geometry = remember(view) { mutableStateOf(view.readDisplayGeometry()) }
    DisposableEffect(view) {
        val observer = view.viewTreeObserver
        val listener = ViewTreeObserver.OnGlobalLayoutListener { geometry.value = view.readDisplayGeometry() }
        observer.addOnGlobalLayoutListener(listener)
        listener.onGlobalLayout()
        onDispose { if (observer.isAlive) observer.removeOnGlobalLayoutListener(listener) }
    }
    CompositionLocalProvider(LocalWindowDisplayGeometry provides geometry.value, content = content)
}

@Composable
internal fun windowDisplayInsets(): WindowInsets = WindowInsets.displayCutout
    .union(LocalWindowDisplayGeometry.current.cutoutInsets)
    .union(WindowInsets.waterfall)

@Composable
internal fun windowControlDisplayInsets(): WindowInsets =
    windowDisplayInsets().union(windowRoundedCornerInsets())

@Composable
internal fun windowRoundedCornerInsets(): WindowInsets = LocalWindowDisplayGeometry.current.roundedCorners

@Composable
internal fun landscapeSideInsets(
    orientation: Int = LocalConfiguration.current.orientation,
): WindowInsets {
    if (orientation != Configuration.ORIENTATION_LANDSCAPE) return EmptyInsets
    return windowDisplayInsets().union(WindowInsets.navigationControls).only(WindowInsetsSides.Horizontal)
}

/** Foreground controls clear the reported hardware edges in the current orientation. */
@Composable
internal fun landscapeControlInsets(orientation: Int = LocalConfiguration.current.orientation): WindowInsets {
    return if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
        windowControlDisplayInsets().union(WindowInsets.navigationControls).only(WindowInsetsSides.Horizontal)
    } else {
        EmptyInsets
    }
}

internal class LandscapeSideCutout(val inset: Dp, val bounds: Rect?)

/** Uses Android's physical edge rectangle. Waterfall insets remain separate from camera holes. */
@Composable
internal fun landscapeLeftCutout(): LandscapeSideCutout? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P ||
        LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    ) return null
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val geometry = LocalWindowDisplayGeometry.current
    val cutout = WindowInsets.displayCutout.union(geometry.cutoutInsets)
    val waterfall = WindowInsets.waterfall
    val inset = cutout.getLeft(density, direction)
    val waterfallInset = waterfall.getLeft(density, direction)
    if (inset <= waterfallInset) return null
    val bounds = geometry.leftCutout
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
