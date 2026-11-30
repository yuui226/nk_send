package com.ztransfer.ui.screen

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RotateLeft
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ztransfer.R
import com.ztransfer.ui.theme.AppTheme

/** Shared glass rotation control for full-screen and effect previews. */
@Composable
internal fun PreviewRotationButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 44.dp,
    enabled: Boolean = true,
) {
    val colors = AppTheme.colors
    GlassButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(buttonSize),
        shape = CircleShape,
        contentPadding = PaddingValues(buttonSize / 4f),
        showOutline = false,
        enforceMinimumTouchTarget = false,
    ) {
        Icon(
            imageVector = Icons.Default.RotateLeft,
            contentDescription = stringResource(R.string.cd_rotate_photo),
            tint = colors.accentBlue,
            modifier = Modifier.size(buttonSize / 2f),
        )
    }
}
