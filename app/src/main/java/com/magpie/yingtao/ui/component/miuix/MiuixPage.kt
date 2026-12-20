package com.magpie.yingtao.ui.component.miuix

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magpie.yingtao.ui.LocalUiMode
import com.magpie.yingtao.ui.UiMode
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 跨 Miuix / Material 的统一卡片。 */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    when (LocalUiMode.current) {
        UiMode.Miuix -> {
            if (onClick != null) {
                Card(modifier = modifier.fillMaxWidth(), onClick = onClick, content = { content() })
            } else {
                Card(modifier = modifier.fillMaxWidth(), content = { content() })
            }
        }
        UiMode.Material -> {
            Surface(
                modifier = modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 1.dp,
                onClick = onClick ?: {},
                enabled = onClick != null,
            ) {
                Column(modifier = Modifier.padding(14.dp)) { content() }
            }
        }
    }
}

/** 卡片内的行内容器。 */
@Composable
fun AppCardBody(content: @Composable () -> Unit) {
    when (LocalUiMode.current) {
        UiMode.Miuix -> Column(modifier = Modifier.padding(14.dp)) { content() }
        UiMode.Material -> Column { content() }
    }
}

@Composable
fun AppTitle(text: String, modifier: Modifier = Modifier, color: Color? = null) {
    when (LocalUiMode.current) {
        UiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = color ?: MiuixTheme.colorScheme.onBackground,
        )
        UiMode.Material -> Text(
            text = text,
            modifier = modifier,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = color ?: MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun AppText(
    text: String,
    modifier: Modifier = Modifier,
    size: Int = 13,
    color: Color? = null,
    maxLines: Int = Int.MAX_VALUE,
    bold: Boolean = false,
) {
    when (LocalUiMode.current) {
        UiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            fontSize = size.sp,
            color = color ?: MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        )
        UiMode.Material -> Text(
            text = text,
            modifier = modifier,
            fontSize = size.sp,
            color = color ?: MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
fun AppPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    when (LocalUiMode.current) {
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Button(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
        ) {
            if (icon != null) {
                Icon(icon, null, modifier = Modifier.size(18.dp), tint = MiuixTheme.colorScheme.onPrimary)
                Spacer(Modifier.width(6.dp))
            }
            MiuixText(text = text, color = MiuixTheme.colorScheme.onPrimary, fontWeight = FontWeight.Medium)
        }
        UiMode.Material -> androidx.compose.material3.Button(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
        ) {
            if (icon != null) {
                Icon(icon, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(text)
        }
    }
}

@Composable
fun AppSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    when (LocalUiMode.current) {
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.TextButton(
            text = text,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
        )
        UiMode.Material -> androidx.compose.material3.OutlinedButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
        ) {
            if (icon != null) {
                Icon(icon, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(text)
        }
    }
}

@Composable
fun AppIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
) {
    when (LocalUiMode.current) {
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.IconButton(onClick = onClick, modifier = modifier) {
            top.yukonga.miuix.kmp.basic.Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint ?: MiuixTheme.colorScheme.onBackground,
            )
        }
        UiMode.Material -> IconButton(onClick = onClick, modifier = modifier) {
            Icon(icon, contentDescription, tint = tint ?: MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    when (LocalUiMode.current) {
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
        )
        UiMode.Material -> androidx.compose.material3.Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
        )
    }
}

@Composable
fun AppCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    when (LocalUiMode.current) {
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Checkbox(
            state = androidx.compose.ui.state.ToggleableState(checked),
            onClick = { onCheckedChange(!checked) },
            modifier = modifier,
            enabled = enabled,
        )
        UiMode.Material -> androidx.compose.material3.Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
        )
    }
}

@Composable
fun AppProgress(value: Float?, modifier: Modifier = Modifier) {
    when (LocalUiMode.current) {
        UiMode.Miuix -> {
            if (value != null) {
                top.yukonga.miuix.kmp.basic.LinearProgressIndicator(progress = value.coerceIn(0f, 1f), modifier = modifier)
            } else {
                top.yukonga.miuix.kmp.basic.LinearProgressIndicator(modifier = modifier)
            }
        }
        UiMode.Material -> {
            if (value != null) {
                androidx.compose.material3.LinearProgressIndicator(progress = { value.coerceIn(0f, 1f) }, modifier = modifier)
            } else {
                androidx.compose.material3.LinearProgressIndicator(modifier = modifier)
            }
        }
    }
}

/** 页头按钮栏（标题 + 右侧操作）。 */
@Composable
fun AppTopActions(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

val AppGreen = Color(0xFF34C759)
val AppRed = Color(0xFFFF3B30)
val AppOrange = Color(0xFFFF9500)
