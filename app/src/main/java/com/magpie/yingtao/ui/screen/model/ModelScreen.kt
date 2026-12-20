package com.magpie.yingtao.ui.screen.model

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.magpie.yingtao.core.plugin.ProviderRegistry
import com.magpie.yingtao.ui.LocalUiMode
import com.magpie.yingtao.ui.UiMode
import com.magpie.yingtao.ui.component.miuix.AppCard
import com.magpie.yingtao.ui.component.miuix.AppCardBody
import com.magpie.yingtao.ui.component.miuix.AppCheckbox
import com.magpie.yingtao.ui.component.miuix.AppPrimaryButton
import com.magpie.yingtao.ui.component.miuix.AppSecondaryButton
import com.magpie.yingtao.ui.component.miuix.AppSwitch
import com.magpie.yingtao.ui.component.miuix.AppText
import com.magpie.yingtao.ui.component.miuix.AppTitle
import com.magpie.yingtao.ui.navigation3.Navigator
import com.magpie.yingtao.ui.screen.gateway.ModelUi
import com.magpie.yingtao.ui.screen.gateway.ModelUiState
import com.magpie.yingtao.ui.theme.LocalEnableBlur
import com.magpie.yingtao.ui.util.BlurredBar
import com.magpie.yingtao.ui.util.rememberBlurBackdrop
import com.magpie.yingtao.ui.viewmodel.ModelViewModel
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
fun ModelPager(
    navigator: Navigator,
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean = true,
) {
    val vm = viewModel<ModelViewModel>()
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val providerRevision by ProviderRegistry.revision.collectAsStateWithLifecycle()

    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }
    LaunchedEffect(providerRevision) { vm.refresh() }

    when (LocalUiMode.current) {
        UiMode.Miuix -> ModelMiuix(
            uiState = uiState,
            onRefresh = vm::refresh,
            onToggleWhitelist = vm::toggleWhitelist,
            onWhitelistEnabled = vm::setWhitelistEnabled,
            onSelectAll = vm::selectAll,
            onInvert = vm::invertSelection,
            onClear = vm::clearSelection,
            onToggleProvider = vm::toggleProviderExpanded,
            bottomInnerPadding = bottomInnerPadding,
        )
        UiMode.Material -> ModelMaterial(
            uiState = uiState,
            onRefresh = vm::refresh,
            onToggleWhitelist = vm::toggleWhitelist,
            onWhitelistEnabled = vm::setWhitelistEnabled,
            onSelectAll = vm::selectAll,
            onInvert = vm::invertSelection,
            onClear = vm::clearSelection,
            onToggleProvider = vm::toggleProviderExpanded,
            bottomInnerPadding = bottomInnerPadding,
        )
    }
}

@Composable
private fun ModelContent(
    uiState: ModelUiState,
    onRefresh: () -> Unit,
    onToggleWhitelist: (String) -> Unit,
    onWhitelistEnabled: (Boolean) -> Unit,
    onSelectAll: (String) -> Unit,
    onInvert: (String) -> Unit,
    onClear: (String) -> Unit,
    onToggleProvider: (String) -> Unit,
    bottomInnerPadding: Dp,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxHeight()
            .padding(horizontal = 12.dp),
        contentPadding = contentPadding,
    ) {
        item {
            // 账号分类概览
            AppCard(modifier = Modifier.padding(top = 8.dp)) {
                AppCardBody {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppTitle("已登录账号")
                        Spacer(Modifier.weight(1f))
                        AppSecondaryButton("刷新", onRefresh)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (uiState.accountsByProvider.values.all { it.isEmpty() }) {
                        AppText("暂无已登录账号，请到「网关」页面登录插件。", size = 12)
                    } else {
                        uiState.accountsByProvider.forEach { (pid, accounts) ->
                            if (accounts.isNotEmpty()) {
                                val pname = ProviderRegistry.byId(pid)?.name ?: pid
                                AppText("$pname：${accounts.size} 个账号", size = 12)
                            }
                        }
                    }
                }
            }
        }
        item {
            // 白名单设置
            AppCard(modifier = Modifier.padding(top = 12.dp)) {
                AppCardBody {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            AppTitle("模型白名单")
                            AppText("启用后仅白名单内的模型可被网关调用", size = 12)
                        }
                        AppSwitch(checked = uiState.whitelistEnabled, onCheckedChange = onWhitelistEnabled)
                    }
                    Spacer(Modifier.height(6.dp))
                    AppText("模型勾选按插件独立管理：展开插件分组后可执行全选 / 反选 / 清空", size = 11)
                }
            }
        }
        if (uiState.loading) {
            item {
                AppText("正在加载模型…", modifier = Modifier.padding(top = 16.dp), size = 13)
            }
        }
        if (uiState.models.isEmpty() && !uiState.loading) {
            item {
                AppText("暂无可用模型", modifier = Modifier.padding(top = 16.dp), size = 13)
            }
        }
        val grouped = uiState.models.groupBy { it.providerId }
        grouped.forEach { (providerId, models) ->
            val expanded = providerId in uiState.expandedProviders
            item(key = "header-$providerId") {
                ProviderHeader(
                    providerId = providerId,
                    count = models.size,
                    selectedCount = models.count { it.ref in uiState.whitelist },
                    expanded = expanded,
                    onToggle = { onToggleProvider(providerId) },
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            if (expanded) {
                item(key = "actions-$providerId") {
                    Row(
                        modifier = Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppSecondaryButton("全选", { onSelectAll(providerId) })
                        AppSecondaryButton("反选", { onInvert(providerId) })
                        AppSecondaryButton("清空", { onClear(providerId) })
                    }
                }
                items(models, key = { it.ref }) { m ->
                    ModelRow(
                        model = m,
                        selected = m.ref in uiState.whitelist,
                        onToggle = { onToggleWhitelist(m.ref) },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
        item { Spacer(Modifier.height(bottomInnerPadding + 12.dp)) }
    }
}

@Composable
private fun ProviderHeader(
    providerId: String,
    count: Int,
    selectedCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val provider = ProviderRegistry.byId(providerId)
    AppCard(modifier = modifier, onClick = onToggle) {
        AppCardBody {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (provider != null && provider.iconRes != 0) {
                    Image(
                        painter = painterResource(provider.iconRes),
                        contentDescription = provider.name,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    AppTitle(provider?.name ?: providerId)
                    AppText(
                        "$count 个模型" + if (selectedCount > 0) " · 已选 $selectedCount" else "",
                        size = 12,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = if (LocalUiMode.current == UiMode.Miuix) MiuixTheme.colorScheme.onSurfaceVariantSummary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ModelRow(
    model: ModelUi,
    selected: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AppCard(modifier = modifier, onClick = onToggle) {
        AppCardBody {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppCheckbox(checked = selected, onCheckedChange = { onToggle() })
                Column(modifier = Modifier.weight(1f).padding(start = 6.dp)) {
                    AppText(model.model.name.ifEmpty { model.model.id }, size = 14, color = null, bold = true)
                    AppText(model.model.id, size = 11)
                    Spacer(Modifier.height(2.dp))
                    AppText(
                        "上下文 ${formatTokens(model.model.contextWindow)} · 输出 ${formatTokens(model.model.maxOutput)}" +
                            (if (model.model.vision) " · 视觉" else "") +
                            (if (model.model.reasoning) " · 推理" else ""),
                        size = 11,
                    )
                }
                AppText(
                    text = model.displayRate,
                    size = 12,
                    color = if (model.model.free) Color(0xFF2E9E44) else null,
                    bold = true,
                )
            }
        }
    }
}

private fun formatTokens(n: Long): String = when {
    n <= 0 -> "未知"
    n >= 1_000_000 -> "${n / 1_000_000}M"
    n >= 1_000 -> "${n / 1_000}K"
    else -> n.toString()
}

@Composable
private fun ModelMiuix(
    uiState: ModelUiState,
    onRefresh: () -> Unit,
    onToggleWhitelist: (String) -> Unit,
    onWhitelistEnabled: (Boolean) -> Unit,
    onSelectAll: (String) -> Unit,
    onInvert: (String) -> Unit,
    onClear: (String) -> Unit,
    onToggleProvider: (String) -> Unit,
    bottomInnerPadding: Dp,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)
    val barColor = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface
    Scaffold(
        topBar = {
            BlurredBar(backdrop) {
                TopAppBar(
                    color = barColor,
                    title = "模型",
                    scrollBehavior = scrollBehavior,
                )
            }
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            Box(modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)) {
                ModelContent(
                    uiState, onRefresh, onToggleWhitelist, onWhitelistEnabled, onSelectAll, onInvert, onClear,
                    onToggleProvider, bottomInnerPadding, innerPadding,
                )
            }
        }
    }
}

@Composable
private fun ModelMaterial(
    uiState: ModelUiState,
    onRefresh: () -> Unit,
    onToggleWhitelist: (String) -> Unit,
    onWhitelistEnabled: (Boolean) -> Unit,
    onSelectAll: (String) -> Unit,
    onInvert: (String) -> Unit,
    onClear: (String) -> Unit,
    onToggleProvider: (String) -> Unit,
    bottomInnerPadding: Dp,
) {
    MaterialScaffold(
        topBar = {
            MaterialTopAppBar(
                title = { Text("模型", fontWeight = FontWeight.SemiBold) },
                windowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
        },
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        ModelContent(
            uiState, onRefresh, onToggleWhitelist, onWhitelistEnabled, onSelectAll, onInvert, onClear,
            onToggleProvider, bottomInnerPadding, innerPadding,
        )
    }
}
