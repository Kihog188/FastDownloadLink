package com.fdv.videodownloader.core.designsystem.theme

import androidx.compose.ui.unit.dp

/** Spacing tokens, 4dp grid. Screen horizontal margin = space4. */
object FdvSpacing {
    val space1 = 4.dp
    val space2 = 8.dp
    val space3 = 12.dp
    val space4 = 16.dp
    val space6 = 24.dp
    val space8 = 32.dp
}

/** Fixed sizes. Heights are minimums so font scale up to 200% still fits. */
object FdvSize {
    val linkFieldHeight = 56.dp
    val primaryButtonHeight = 48.dp
    val textButtonHeight = 40.dp
    val sheetRowHeight = 56.dp
    val settingRowHeight = 56.dp
    val settingRowWithValueHeight = 72.dp
    val noticeRowHeight = 56.dp
    val checkRowHeight = 56.dp
    val sheetGroupTitleHeight = 40.dp
    val menuItemHeight = 48.dp
    val menuMinWidth = 168.dp
    val listThumbnailWidth = 80.dp
    val listThumbnailHeight = 45.dp
    val trailingColumnWidth = 48.dp
    val progressHeight = 4.dp
    val spinnerSize = 20.dp
    val spinnerStroke = 2.dp
    val skeletonLineRadius = 4.dp
    val menuShadow = 2.dp
}

/** Shared alphas. */
object FdvAlpha {
    const val disabled = 0.38f
    const val skeletonLow = 0.5f
}
