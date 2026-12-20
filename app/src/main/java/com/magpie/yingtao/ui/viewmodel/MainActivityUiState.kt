package com.magpie.yingtao.ui.viewmodel

import androidx.compose.runtime.Immutable
import com.magpie.yingtao.ui.UiMode
import com.magpie.yingtao.ui.theme.AppSettings

@Immutable
data class MainActivityUiState(
    val appSettings: AppSettings,
    val pageScale: Float,
    val enableBlur: Boolean,
    val enableFloatingBottomBar: Boolean,
    val enableFloatingBottomBarBlur: Boolean,
    val enableSwipeDismiss: Boolean,
    val pagerInterceptionMode: Int,
    val uiMode: UiMode,
)
