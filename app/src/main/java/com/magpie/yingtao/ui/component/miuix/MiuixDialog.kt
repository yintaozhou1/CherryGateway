package com.magpie.yingtao.ui.component.miuix

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.magpie.yingtao.ui.LocalUiMode
import com.magpie.yingtao.ui.UiMode
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 统一弹窗：Miuix 风格下使用 WindowDialog，Material 风格下使用 AlertDialog。
 * 保证内容可滚动、按钮底部对齐，避免长内容穿模。
 */
@Composable
fun AppDialog(
    show: Boolean,
    title: String,
    onDismissRequest: () -> Unit,
    confirmText: String = stringResource(android.R.string.ok),
    dismissText: String = stringResource(android.R.string.cancel),
    onConfirm: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
    showDismiss: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!show) return
    val handleDismiss = {
        onDismiss?.invoke()
        onDismissRequest()
    }
    when (LocalUiMode.current) {
        UiMode.Miuix -> {
            WindowDialog(
                show = show,
                title = title,
                onDismissRequest = handleDismiss,
                content = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 420.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            content = content,
                        )
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 16.dp),
                        ) {
                            if (showDismiss) {
                                MiuixTextButton(
                                    text = dismissText,
                                    onClick = handleDismiss,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(16.dp))
                            }
                            if (onConfirm != null) {
                                MiuixTextButton(
                                    text = confirmText,
                                    onClick = onConfirm,
                                    enabled = confirmEnabled,
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                )
                            }
                        }
                    }
                },
            )
        }
        UiMode.Material -> {
            AlertDialog(
                onDismissRequest = handleDismiss,
                title = { Text(title, fontWeight = FontWeight.SemiBold) },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = content,
                    )
                },
                confirmButton = {
                    if (onConfirm != null) {
                        TextButton(onClick = onConfirm, enabled = confirmEnabled) { Text(confirmText) }
                    }
                },
                dismissButton = {
                    if (showDismiss) {
                        TextButton(onClick = handleDismiss) { Text(dismissText) }
                    }
                },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )
        }
    }
}
