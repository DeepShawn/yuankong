package com.aicode.lancmd

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector

/** Flavor-owned surfaces share the activity state and the existing navigation actions. */
internal interface VariantUi {
    @Composable fun Theme(dark: Boolean, content: @Composable () -> Unit)
    @Composable fun Home(activity: MainActivity)
    @Composable fun Header(title: String, back: (() -> Unit)?, actions: @Composable () -> Unit)
    @Composable fun Section(title: String?, modifier: Modifier, content: @Composable ColumnScope.() -> Unit)
    @Composable fun Row(title: String, summary: String?, enabled: Boolean, icon: ImageVector?, onClick: () -> Unit)
}
