package com.magpie.yingtao.ui.component.miuix

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import top.yukonga.miuix.kmp.basic.TextField

/**
 * 统一输入框：Miuix 风格使用 Miuix TextField，Material 风格使用 OutlinedTextField。
 */
@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    enabled: Boolean = true,
) {
    val visual = if (password) PasswordVisualTransformation() else VisualTransformation.None
    when (com.magpie.yingtao.ui.LocalUiMode.current) {
        com.magpie.yingtao.ui.UiMode.Miuix -> {
            TextField(
                value = value,
                onValueChange = onValueChange,
                label = label,
                modifier = modifier.fillMaxWidth(),
                singleLine = singleLine,
                enabled = enabled,
                visualTransformation = visual,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            )
        }
        com.magpie.yingtao.ui.UiMode.Material -> {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { androidx.compose.material3.Text(label) },
                placeholder = if (placeholder.isNotEmpty()) ({ androidx.compose.material3.Text(placeholder) }) else null,
                modifier = modifier.fillMaxWidth(),
                singleLine = singleLine,
                enabled = enabled,
                visualTransformation = visual,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            )
        }
    }
}
