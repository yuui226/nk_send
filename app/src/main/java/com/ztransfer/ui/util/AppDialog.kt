package com.ztransfer.ui.util

import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.view.Window
import android.view.WindowInsets as PlatformWindowInsets
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal fun Window.applyNavigationBarLayout(edgeToEdge: Boolean) {
    // DecorView and WindowManager each decide whether system insets shrink the window.
    if (edgeToEdge) {
        WindowCompat.setDecorFitsSystemWindows(this, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val params = attributes
            val cutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (params.layoutInDisplayCutoutMode != cutoutMode) {
                params.layoutInDisplayCutoutMode = cutoutMode
                attributes = params
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val params = attributes
            val bars = PlatformWindowInsets.Type.statusBars() or PlatformWindowInsets.Type.navigationBars()
            val fitTypes = params.fitInsetsTypes and bars.inv()
            if (fitTypes != params.fitInsetsTypes) {
                params.setFitInsetsTypes(fitTypes)
                attributes = params
            }
        }
    }
    val drawBarBackgrounds = WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
    setFlags(drawBarBackgrounds, drawBarBackgrounds or WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
    navigationBarColor = Color.TRANSPARENT
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        navigationBarDividerColor = Color.TRANSPARENT
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        isNavigationBarContrastEnforced = false
    }
}

internal fun Window.applyStatusBarVisibility(orientation: Int, decorFitsSystemWindows: Boolean = false) {
    val controller = WindowCompat.getInsetsController(this, decorView)
    val statusBars = WindowInsetsCompat.Type.statusBars()
    val landscape = orientation == Configuration.ORIENTATION_LANDSCAPE
    if (decorFitsSystemWindows && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        // Floating dialogs keep their platform bounds. Fit portrait status bars by size
        // even while they are still animating, and release the inset as soon as we rotate.
        val params = attributes
        val statusInset = PlatformWindowInsets.Type.statusBars()
        val fitTypes = if (landscape) params.fitInsetsTypes and statusInset.inv()
            else params.fitInsetsTypes or statusInset
        if (fitTypes != params.fitInsetsTypes || !params.isFitInsetsIgnoringVisibility) {
            params.setFitInsetsTypes(fitTypes)
            params.setFitInsetsIgnoringVisibility(true)
            attributes = params
        }
    }
    if (landscape) {
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(statusBars)
    } else {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        controller.show(statusBars)
    }
}

/** Independent dialogs share the activity's system bar appearance. */
@Composable
internal fun AppDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    val orientation = LocalConfiguration.current.orientation
    Dialog(onDismissRequest, properties) {
        val window = (LocalView.current.parent as DialogWindowProvider).window
        DisposableEffect(window, orientation, properties.decorFitsSystemWindows) {
            window.applyNavigationBarLayout(edgeToEdge = !properties.decorFitsSystemWindows)
            window.applyStatusBarVisibility(orientation, properties.decorFitsSystemWindows)
            onDispose { }
        }
        content()
    }
}
