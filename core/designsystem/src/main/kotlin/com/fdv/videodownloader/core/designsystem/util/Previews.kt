package com.fdv.videodownloader.core.designsystem.util

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.fdv.videodownloader.core.designsystem.theme.FdvTheme

/** Light + dark preview on a 360dp wide phone. */
@Preview(name = "Light", showBackground = true, widthDp = 360, heightDp = 640)
@Preview(
    name = "Dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 640,
    uiMode = Configuration.UI_MODE_NIGHT_YES or Configuration.UI_MODE_TYPE_NORMAL,
)
annotation class FdvPreviews

/** Theme + background for previews. */
@Composable
fun FdvPreviewSurface(content: @Composable () -> Unit) {
    FdvTheme {
        Surface(color = MaterialTheme.colorScheme.background, content = content)
    }
}
