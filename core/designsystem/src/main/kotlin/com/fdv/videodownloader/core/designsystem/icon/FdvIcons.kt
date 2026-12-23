package com.fdv.videodownloader.core.designsystem.icon

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The only icons allowed in the app. Do not add others.
 * Filled variants are only for the selected bottom-bar item.
 */
object FdvIcons {
    val Home: ImageVector get() = Icons.Filled.Home
    val HomeOutlined: ImageVector get() = Icons.Outlined.Home
    val Settings: ImageVector get() = Icons.Filled.Settings
    val SettingsOutlined: ImageVector get() = Icons.Outlined.Settings
    val Close: ImageVector get() = Icons.Filled.Close
    val MoreVert: ImageVector get() = Icons.Filled.MoreVert
    val ArrowBack: ImageVector get() = Icons.AutoMirrored.Filled.ArrowBack

    /** material-icons-core has no "download"; same glyph as the notification small icon. */
    val Download: ImageVector by lazy {
        icon("Download", "M5,20h14v-2H5V20zM19,9h-4V3H9v6H5l7,7L19,9z")
    }

    /** Outlined "download": hollow arrow over a baseline. */
    val DownloadOutlined: ImageVector by lazy {
        icon(
            "DownloadOutlined",
            "M19,9h-4V3H9v6H5l7,7L19,9zM11,11V5h2v6h1.17L12,13.17L9.83,11H11zM5,18h14v2H5V18z",
        )
    }

    private fun icon(name: String, pathData: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = addPathNodes(pathData),
            fill = SolidColor(Color.Black),
        ).build()
}
