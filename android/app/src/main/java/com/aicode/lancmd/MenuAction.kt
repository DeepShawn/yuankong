package com.aicode.lancmd

import androidx.compose.ui.graphics.vector.ImageVector

internal data class MenuAction(
    val text: String,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val onClick: () -> Unit
)
