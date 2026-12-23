package com.fdv.videodownloader.core.designsystem.component

import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.fdv.videodownloader.core.designsystem.theme.FdvAlpha
import com.fdv.videodownloader.core.designsystem.theme.FdvSize

/**
 * 4dp linear progress (design-system.md 5.5): rounded ends, `primary` on `surfaceContainerHighest`,
 * no gap and no stop indicator. [progress] null = indeterminate ("Processing").
 * The determinate bar exposes progressBarRangeInfo, so TalkBack reads the percentage.
 */
@Composable
fun FdvLinearProgress(
    progress: Float?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val barModifier = modifier
        .fillMaxWidth()
        .height(FdvSize.progressHeight)
    if (progress == null) {
        LinearProgressIndicator(
            modifier = barModifier,
            color = colors.primary,
            trackColor = colors.surfaceContainerHighest,
            strokeCap = StrokeCap.Round,
            gapSize = 0.dp, // verify-api: material3 >= 1.3.0
        )
    } else {
        val clamped = progress.coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { clamped },
            modifier = barModifier,
            color = colors.primary,
            trackColor = colors.surfaceContainerHighest,
            strokeCap = StrokeCap.Round,
            gapSize = 0.dp, // verify-api: material3 >= 1.3.0
            drawStopIndicator = {},
        )
    }
}

/** 20dp spinner, 2dp stroke. Only for the engine update (Settings, Home error, failed download row). */
@Composable
fun FdvSpinner(modifier: Modifier = Modifier) {
    CircularProgressIndicator(
        modifier = modifier.size(FdvSize.spinnerSize),
        color = MaterialTheme.colorScheme.primary,
        strokeWidth = FdvSize.spinnerStroke,
    )
}

/**
 * Skeleton block in `surfaceContainerHigh`, pulsing alpha 1.0 <-> 0.5 over 1000ms.
 * Stays at alpha 1.0 when the user turned system animations off.
 */
@Composable
fun FdvSkeletonBlock(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(FdvSize.skeletonLineRadius),
) {
    val context = LocalContext.current
    val animationsOff = remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val color = MaterialTheme.colorScheme.surfaceContainerHigh
    if (animationsOff) {
        Box(modifier.background(color, shape))
    } else {
        val transition = rememberInfiniteTransition(label = "skeleton")
        val alpha = transition.animateFloat(
            initialValue = 1f,
            targetValue = FdvAlpha.skeletonLow,
            animationSpec = infiniteRepeatable(tween(durationMillis = 500), RepeatMode.Reverse),
            label = "skeletonAlpha",
        )
        Box(
            modifier
                .graphicsLayer { this.alpha = alpha.value }
                .background(color, shape),
        )
    }
}

/**
 * Thumbnail container: `surfaceContainerHigh` placeholder, clipped to [shape]. Image (Coil) goes in [content];
 * when there is no image the block stays plain, without any icon.
 */
@Composable
fun FdvThumbnail(
    shape: Shape,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    content: @Composable () -> Unit = {},
) {
    Box(
        modifier = modifier
            .graphicsLayer {
                this.shape = shape
                clip = true
                alpha = if (dimmed) FdvAlpha.disabled else 1f
            }
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        content()
    }
}
