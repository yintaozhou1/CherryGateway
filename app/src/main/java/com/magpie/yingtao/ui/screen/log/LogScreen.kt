package com.magpie.yingtao.ui.screen.log

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magpie.yingtao.core.log.LogCategory
import com.magpie.yingtao.core.log.LogEntry
import com.magpie.yingtao.core.log.LogStore
import com.magpie.yingtao.core.store.gatewaySettings
import com.magpie.yingtao.ui.LocalUiMode
import com.magpie.yingtao.ui.UiMode
import com.magpie.yingtao.ui.component.miuix.AppCard
import com.magpie.yingtao.ui.component.miuix.AppCardBody
import com.magpie.yingtao.ui.component.miuix.AppDialog
import com.magpie.yingtao.ui.component.miuix.AppIconButton
import com.magpie.yingtao.ui.component.miuix.AppSecondaryButton
import com.magpie.yingtao.ui.component.miuix.AppText
import com.magpie.yingtao.ui.component.miuix.AppTextField
import com.magpie.yingtao.ui.component.miuix.AppTitle
import com.magpie.yingtao.ui.navigation3.Navigator
import com.magpie.yingtao.ui.theme.LocalEnableBlur
import com.magpie.yingtao.ui.util.BlurredBar
import com.magpie.yingtao.ui.util.rememberBlurBackdrop
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import androidx.compose.material3.Scaffold as MaterialScaffold
import androidx.compose.material3.TopAppBar as MaterialTopAppBar

@Composable
fun LogPager(
    navigator: Navigator,
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean = true,
) {
    val logs by LogStore.logs.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf("all") }
    var search by rememberSaveable { mutableStateOf("") }
    var showClearConfirm by remember { mutableStateOf(false) }

    val filtered = remember(logs, filter, search) {
        logs.asReversed().filter { e ->
            val catOk = when (filter) {
                "call" -> e.category == LogCategory.CALL
                "error" -> e.category == LogCategory.ERROR
                "system" -> e.category == LogCategory.SYSTEM
                else -> true
            }
            val searchOk = search.isBlank() ||
                e.title.contains(search, true) || e.message.contains(search, true) ||
                e.model.contains(search, true) || e.provider.contains(search, true)
            catOk && searchOk
        }
    }

    val content: @Composable (androidx.compose.foundation.layout.PaddingValues) -> Unit = { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 12.dp),
            contentPadding = padding,
        ) {
            item {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    AppTextField(
                        value = search,
                        onValueChange = { search = it },
                        label = "搜索日志",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip("全部", filter == "all") { filter = "all" }
                        FilterChip("调用", filter == "call") { filter = "call" }
                        FilterChip("错误", filter == "error") { filter = "error" }
                        FilterChip("系统", filter == "system") { filter = "system" }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppText("共 ${filtered.size} 条日志 · 保留 ${gatewaySettings.logRetentionDays} 天", size = 12)
                        Spacer(Modifier.weight(1f))
                        AppSecondaryButton("清空", onClick = { showClearConfirm = true }, icon = Icons.Rounded.Delete)
                    }
                }
            }
            if (filtered.isEmpty()) {
                item {
                    AppText(
                        "暂无日志" + if (!gatewaySettings.logEnabled) "（日志记录已关闭）" else "",
                        modifier = Modifier.padding(top = 24.dp),
                        size = 13,
                    )
                }
            }
            items(filtered, key = { it.id }) { entry ->
                LogRow(entry, Modifier.padding(top = 10.dp))
            }
            item { Spacer(Modifier.height(bottomInnerPadding + 12.dp)) }
        }
    }

    when (LocalUiMode.current) {
        UiMode.Miuix -> {
            val scrollBehavior = MiuixScrollBehavior()
            val enableBlur = LocalEnableBlur.current
            val backdrop = rememberBlurBackdrop(enableBlur)
            val barColor = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface
            Scaffold(
                topBar = {
                    BlurredBar(backdrop) {
                        TopAppBar(color = barColor, title = "日志", scrollBehavior = scrollBehavior)
                    }
                },
                popupHost = { },
                contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Horizontal),
            ) { innerPadding ->
                Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
                    Box(modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)) {
                        content(innerPadding)
                    }
                }
            }
        }
        UiMode.Material -> {
            MaterialScaffold(
                topBar = {
                    MaterialTopAppBar(
                        title = { Text("日志", fontWeight = FontWeight.SemiBold) },
                        windowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    )
                },
                contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
            ) { innerPadding ->
                content(innerPadding)
            }
        }
    }

    AppDialog(
        show = showClearConfirm,
        title = "清空日志",
        onDismissRequest = { showClearConfirm = false },
        confirmText = "清空",
        onConfirm = {
            LogStore.clear()
            showClearConfirm = false
        },
    ) {
        AppText("确定要清空所有日志吗？此操作不可撤销。", size = 13)
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    when (LocalUiMode.current) {
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.TextButton(
            text = label,
            onClick = onClick,
            colors = if (selected) top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary()
            else top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColors(),
        )
        UiMode.Material -> androidx.compose.material3.FilterChip(
            selected = selected,
            onClick = onClick,
            label = { Text(label) },
        )
    }
}

private val timeFormat = ThreadLocal.withInitial { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }

@Composable
private fun LogRow(entry: LogEntry, modifier: Modifier = Modifier) {
    val catColor = when (entry.category) {
        LogCategory.CALL -> Color(0xFF2E9E44)
        LogCategory.ERROR -> Color(0xFFE05A4F)
        LogCategory.SYSTEM -> Color(0xFF3B82F6)
    }
    AppCard(modifier = modifier) {
        AppCardBody {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppText(
                    text = entry.category.label,
                    size = 11,
                    color = catColor,
                    bold = true,
                )
                Spacer(Modifier.weight(1f))
                AppText(timeFormat.get()!!.format(Date(entry.time)), size = 11)
            }
            Spacer(Modifier.height(4.dp))
            AppText(entry.title, size = 14, color = null, bold = true)
            if (entry.message.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                AppText(entry.message, size = 12, maxLines = 6)
            }
            if (entry.category == LogCategory.CALL) {
                Spacer(Modifier.height(6.dp))
                AppText(
                    "首字 ${entry.firstTokenMs}ms · 总耗时 ${entry.totalMs}ms · TPS ${"%.1f".format(entry.tps)}",
                    size = 11,
                )
                AppText(
                    "输入 ${entry.promptTokens} · 输出 ${entry.completionTokens} · 缓存 ${entry.cachedTokens} · 命中率 ${"%.1f".format(entry.cacheHitRate)}%",
                    size = 11,
                )
                if (entry.provider.isNotEmpty()) {
                    AppText("插件 ${entry.provider} · 模型 ${entry.model} · HTTP ${entry.status}", size = 11)
                }
            } else if (entry.status > 0) {
                AppText("HTTP ${entry.status} · 总耗时 ${entry.totalMs}ms", size = 11)
            }
        }
    }
}
