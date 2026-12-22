package com.magpie.yingtao.ui.screen.gateway

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.magpie.yingtao.ui.component.miuix.AppProgress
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.foundation.Image
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.magpie.yingtao.BuildConfig
import com.magpie.yingtao.core.log.LogCategory
import com.magpie.yingtao.core.log.LogEntry
import com.magpie.yingtao.core.log.LogStore
import com.magpie.yingtao.core.plugin.LoginKind
import com.magpie.yingtao.core.util.Crypto
import com.magpie.yingtao.core.plugin.ProviderRegistry
import com.magpie.yingtao.ui.screen.gateway.AccountUi
import com.magpie.yingtao.ui.LocalUiMode
import com.magpie.yingtao.ui.UiMode
import com.magpie.yingtao.ui.component.miuix.AppCard
import com.magpie.yingtao.ui.component.miuix.AppCardBody
import com.magpie.yingtao.ui.component.miuix.AppDialog
import com.magpie.yingtao.ui.component.miuix.AppPrimaryButton
import com.magpie.yingtao.ui.component.miuix.AppSecondaryButton
import com.magpie.yingtao.ui.component.miuix.AppSwitch
import com.magpie.yingtao.ui.component.miuix.AppText
import com.magpie.yingtao.ui.component.miuix.AppTextField
import com.magpie.yingtao.ui.component.miuix.AppTitle
import com.magpie.yingtao.ui.component.miuix.AppTopActions
import com.magpie.yingtao.ui.navigation3.Navigator
import com.magpie.yingtao.ui.theme.LocalEnableBlur
import com.magpie.yingtao.ui.util.BlurredBar
import com.magpie.yingtao.ui.util.rememberBlurBackdrop
import com.magpie.yingtao.ui.viewmodel.GatewayViewModel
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
fun GatewayPager(
    navigator: Navigator,
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean = true,
) {
    val vm = viewModel<GatewayViewModel>()
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val loginState by vm.loginState.collectAsStateWithLifecycle()
    val providerRevision by ProviderRegistry.revision.collectAsStateWithLifecycle()

    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }
    LaunchedEffect(providerRevision) { vm.refresh() }

    val message by vm.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(message) {
        if (message.isNotEmpty()) {
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
            vm.consumeMessage()
        }
    }

    // 浏览器登录：拿到授权地址后自动调起系统默认浏览器（每次登录会话只自动打开一次）
    var openedAuthUrl by remember { mutableStateOf("") }
    LaunchedEffect(loginState?.browserUrl) {
        val url = loginState?.browserUrl.orEmpty()
        if (url.isEmpty()) {
            openedAuthUrl = ""
        } else if (url != openedAuthUrl) {
            openedAuthUrl = url
            openInSystemBrowser(context, loginState?.providerId.orEmpty(), url)
        }
    }

    when (LocalUiMode.current) {
        UiMode.Miuix -> GatewayMiuix(
            uiState = uiState,
            onRefresh = vm::refresh,
            onRefreshUsage = vm::refreshUsage,
            onLogin = vm::startLogin,
            onLogout = vm::logout,
            onCheckin = vm::checkin,
            onWeight = vm::setWeight,
            onRouteStrategy = vm::setRouteStrategy,
            onRateLimit = vm::setRateLimitBehavior,
            onAffinity = vm::setAffinityMode,
            onProviderOption = vm::setProviderOption,
            bottomInnerPadding = bottomInnerPadding,
        )
        UiMode.Material -> GatewayMaterial(
            uiState = uiState,
            onRefresh = vm::refresh,
            onRefreshUsage = vm::refreshUsage,
            onLogin = vm::startLogin,
            onLogout = vm::logout,
            onCheckin = vm::checkin,
            onWeight = vm::setWeight,
            onRouteStrategy = vm::setRouteStrategy,
            onRateLimit = vm::setRateLimitBehavior,
            onAffinity = vm::setAffinityMode,
            onProviderOption = vm::setProviderOption,
            bottomInnerPadding = bottomInnerPadding,
        )
    }

    LoginDialog(
        state = loginState,
        onDismiss = vm::dismissLogin,
        onInputChange = vm::updateInput,
        onSubmit = vm::submitInput,
    )
}

@Composable
private fun GatewayMiuix(
    uiState: GatewayUiState,
    onRefresh: () -> Unit,
    onRefreshUsage: () -> Unit,
    onLogin: (String, com.magpie.yingtao.core.plugin.LoginMethod) -> Unit,
    onLogout: (String, String) -> Unit,
    onCheckin: (String, String) -> Unit,
    onWeight: (String, String, Int) -> Unit,
    onRouteStrategy: (String) -> Unit,
    onRateLimit: (String) -> Unit,
    onAffinity: (String) -> Unit,
    onProviderOption: (String, String, Boolean) -> Unit,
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
                    title = "网关插件",
                    scrollBehavior = scrollBehavior,
                )
            }
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(horizontal = 12.dp),
                contentPadding = innerPadding,
                overscrollEffect = null,
            ) {
                item {
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        AppText("已移植的上游插件，点击登录后可使用对应账号的模型", size = 12)
                    }
                }
                item {
                    RoutingCard(
                        strategy = uiState.routeStrategy,
                        rateLimit = uiState.rateLimitBehavior,
                        loadingUsage = uiState.loadingUsage,
                        onRefreshUsage = onRefreshUsage,
                        onRouteStrategy = onRouteStrategy,
                        onRateLimit = onRateLimit,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                item {
                    AffinityCard(
                        mode = uiState.affinityMode,
                        onAffinity = onAffinity,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                items(uiState.providers, key = { it.id }) { p ->
                    ProviderCard(p, onLogin, onLogout, onCheckin, onWeight, onProviderOption, Modifier.padding(top = 12.dp))
                }
                item { Spacer(Modifier.height(bottomInnerPadding + 12.dp)) }
            }
        }
    }
}

@Composable
private fun GatewayMaterial(
    uiState: GatewayUiState,
    onRefresh: () -> Unit,
    onRefreshUsage: () -> Unit,
    onLogin: (String, com.magpie.yingtao.core.plugin.LoginMethod) -> Unit,
    onLogout: (String, String) -> Unit,
    onCheckin: (String, String) -> Unit,
    onWeight: (String, String, Int) -> Unit,
    onRouteStrategy: (String) -> Unit,
    onRateLimit: (String) -> Unit,
    onAffinity: (String) -> Unit,
    onProviderOption: (String, String, Boolean) -> Unit,
    bottomInnerPadding: Dp,
) {
    MaterialScaffold(
        topBar = {
            MaterialTopAppBar(
                title = { Text("网关插件", fontWeight = FontWeight.SemiBold) },
                windowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
        },
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 12.dp),
            contentPadding = innerPadding,
        ) {
            item {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    AppText("已移植的上游插件，点击登录后可使用对应账号的模型", size = 12)
                }
            }
            item {
                RoutingCard(
                    strategy = uiState.routeStrategy,
                    rateLimit = uiState.rateLimitBehavior,
                    loadingUsage = uiState.loadingUsage,
                    onRefreshUsage = onRefreshUsage,
                    onRouteStrategy = onRouteStrategy,
                    onRateLimit = onRateLimit,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            item {
                AffinityCard(
                    mode = uiState.affinityMode,
                    onAffinity = onAffinity,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            items(uiState.providers, key = { it.id }) { p ->
                ProviderCard(p, onLogin, onLogout, onCheckin, onWeight, onProviderOption, Modifier.padding(top = 12.dp))
            }
            item { Spacer(Modifier.height(bottomInnerPadding + 12.dp)) }
        }
    }
}

@Composable
private fun ProviderCard(
    provider: ProviderUi,
    onLogin: (String, com.magpie.yingtao.core.plugin.LoginMethod) -> Unit,
    onLogout: (String, String) -> Unit,
    onCheckin: (String, String) -> Unit,
    onWeight: (String, String, Int) -> Unit,
    onProviderOption: (String, String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    AppCard(modifier = modifier, onClick = { expanded = !expanded }) {
        AppCardBody {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (provider.iconRes != 0) {
                            Image(
                                painter = painterResource(provider.iconRes),
                                contentDescription = provider.name,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        AppTitle(provider.name)
                        AppText("  v${provider.version}", size = 12)
                    }
                    Spacer(Modifier.height(4.dp))
                    AppText(provider.description, size = 12, maxLines = if (expanded) Int.MAX_VALUE else 2)
                }
            }
            Spacer(Modifier.height(10.dp))
            AppText(
                text = if (provider.accounts.isEmpty()) "未登录" else "已登录 ${provider.accounts.size} 个账号",
                size = 12,
                color = if (provider.accounts.isEmpty()) Color(0xFFE05A4F) else Color(0xFF2E9E44),
            )
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                provider.accounts.forEach { acc ->
                    AccountBlock(provider.id, acc, onLogout, onCheckin, onWeight)
                    Spacer(Modifier.height(8.dp))
                }
                Spacer(Modifier.height(4.dp))
                AppTitle("登录方式")
                Spacer(Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    provider.loginMethods.forEach { method ->
                        AppSecondaryButton(
                            text = method.label,
                            onClick = { onLogin(provider.id, method) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (provider.options.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    AppTitle("插件选项")
                    Spacer(Modifier.height(6.dp))
                    provider.options.forEach { option ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                AppText(option.label, size = 13)
                                AppText(option.description, size = 11)
                            }
                            Spacer(Modifier.width(8.dp))
                            AppSwitch(
                                checked = option.enabled,
                                onCheckedChange = { onProviderOption(provider.id, option.key, it) },
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountBlock(
    providerId: String,
    acc: AccountUi,
    onLogout: (String, String) -> Unit,
    onCheckin: (String, String) -> Unit,
    onWeight: (String, String, Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                AppText(acc.info.displayName.ifEmpty { acc.info.accountId }, size = 14, color = null, bold = true)
                AppText(acc.info.detail, size = 12)
            }
            AppSecondaryButton(
                text = "退出",
                onClick = { onLogout(providerId, acc.info.accountId) },
                icon = Icons.Rounded.Logout,
            )
        }
        // 套餐与额度
        val usage = acc.usage
        if (usage != null) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppText("套餐：${usage.plan.ifEmpty { "未知" }}", size = 12)
                if (usage.balance.isNotEmpty()) {
                    AppText("  ·  余额：${usage.balance}", size = 12)
                }
            }
            usage.windows.forEach { w ->
                Spacer(Modifier.height(4.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppText(w.name, size = 12, bold = true)
                        Spacer(Modifier.weight(1f))
                        AppText(w.display.ifEmpty { "—" }, size = 12)
                    }
                    if (w.usedPercent != null) {
                        Spacer(Modifier.height(2.dp))
                        AppProgress(
                            value = (w.usedPercent / 100.0).toFloat().coerceIn(0f, 1f),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    val resetText = w.resetAt?.let { formatTime(it) }.orEmpty()
                    if (resetText.isNotEmpty()) {
                        AppText("重置：$resetText", size = 11)
                    }
                }
            }
        } else {
            Spacer(Modifier.height(2.dp))
            AppText("额度未刷新（点上方「刷新额度」）", size = 11)
        }
        // 签到
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val ck = acc.checkin
            val ckText = when (ck?.outcome) {
                "claimed" -> "已签到" + if (ck.credit > 0) " +${ck.credit}" else ""
                "done" -> "今日已签到"
                "ineligible" -> "不可签到"
                "inactive" -> "未开启签到"
                "captcha" -> "需验证码领取"
                "failed" -> "签到失败"
                else -> "未查询"
            }
            val ckColor = when (ck?.outcome) {
                "claimed", "done" -> Color(0xFF2E9E44)
                "failed" -> Color(0xFFE05A4F)
                else -> null
            }
            AppText("签到：$ckText", size = 12, color = ckColor)
            Spacer(Modifier.weight(1f))
            AppSecondaryButton(text = "签到", onClick = { onCheckin(providerId, acc.info.accountId) })
        }
        if (acc.checkin != null && acc.checkin.message.isNotEmpty()) {
            AppText("回执：${acc.checkin.message}", size = 11)
        }
        // 权重（仅按权重策略显示）
        if (acc.weight > 1) {
            AppText("路由权重：${acc.weight}", size = 11)
        }
    }
}

@Composable
private fun RoutingCard(
    strategy: String,
    rateLimit: String,
    loadingUsage: Boolean,
    onRefreshUsage: () -> Unit,
    onRouteStrategy: (String) -> Unit,
    onRateLimit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strategies = listOf(
        "" to "额度优先",
        "order" to "按顺序",
        "drain" to "用完再换",
        "pace-drain" to "到期前逐个用完",
        "rotate" to "轮流",
        "usage" to "用量少的优先",
        "pace" to "到期前用完",
        "weight" to "按权重",
        "free" to "免费优先",
        "fast" to "速度优先",
    )
    var showStrategy by remember { mutableStateOf(false) }
    var showRateLimit by remember { mutableStateOf(false) }
    AppCard(modifier = modifier) {
        AppCardBody {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppTitle("多账号路由")
                Spacer(Modifier.weight(1f))
                AppSecondaryButton(
                    text = if (loadingUsage) "刷新中…" else "刷新额度",
                    onClick = onRefreshUsage,
                    enabled = !loadingUsage,
                )
            }
            Spacer(Modifier.height(8.dp))
            AppText("路由策略：${com.magpie.yingtao.core.gateway.RoutingEngine.strategyLabel(strategy)}", size = 13, bold = true)
            Spacer(Modifier.height(6.dp))
            AppSecondaryButton(text = "选择路由策略", onClick = { showStrategy = true })
            Spacer(Modifier.height(8.dp))
            AppText(
                "被限流时：${if (rateLimit == "keep") "保持原位" else "排到最后"}",
                size = 13,
                bold = true,
            )
            Spacer(Modifier.height(6.dp))
            AppSecondaryButton(text = "选择限流处理", onClick = { showRateLimit = true })
        }
    }
    if (showStrategy) {
        SelectionDialog(
            title = "路由策略",
            options = strategies,
            selected = strategy,
            onSelect = { onRouteStrategy(it); showStrategy = false },
            onDismiss = { showStrategy = false },
        )
    }
    if (showRateLimit) {
        SelectionDialog(
            title = "被限流（429）时",
            options = listOf("last" to "排到最后", "keep" to "保持原位"),
            selected = rateLimit,
            onSelect = { onRateLimit(it); showRateLimit = false },
            onDismiss = { showRateLimit = false },
        )
    }
}

@Composable
private fun AffinityCard(
    mode: String,
    onAffinity: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val modes = listOf(
        "" to "自动（当前选中）",
        "session" to "整个会话",
        "turn" to "一轮之内",
        "off" to "关闭",
        "strict" to "严格",
    )
    var show by remember { mutableStateOf(false) }
    AppCard(modifier = modifier) {
        AppCardBody {
            AppTitle("会话保持")
            Spacer(Modifier.height(6.dp))
            AppText("当前：${com.magpie.yingtao.core.gateway.RoutingEngine.affinityLabel(mode)}", size = 13, bold = true)
            Spacer(Modifier.height(6.dp))
            AppSecondaryButton(text = "选择会话保持模式", onClick = { show = true })
        }
    }
    if (show) {
        SelectionDialog(
            title = "会话保持",
            options = modes,
            selected = mode,
            onSelect = { onAffinity(it); show = false },
            onDismiss = { show = false },
        )
    }
}

@Composable
private fun SelectionDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AppDialog(
        show = true,
        title = title,
        onDismissRequest = onDismiss,
        showDismiss = true,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, label) ->
                AppSecondaryButton(
                    text = if (value == selected) "✓ $label" else label,
                    onClick = { onSelect(value) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    if (ms <= 0) return ""
    val now = System.currentTimeMillis()
    val diff = ms - now
    return if (diff <= 0) "已到期"
    else {
        val mins = diff / 60_000
        when {
            mins < 60 -> "${mins} 分钟后"
            mins < 1440 -> "${mins / 60} 小时后"
            else -> "${mins / 1440} 天后"
        }
    }
}

@Composable
private fun LoginDialog(
    state: LoginDialogState?,
    onDismiss: () -> Unit,
    onInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val s = state ?: return
    val isBrowser = s.method.kind == LoginKind.BROWSER
    if (isBrowser && s.browserUrl.isNotEmpty()) {
        BrowserLoginDialog(
            state = s,
            onDismiss = onDismiss,
            onInputChange = onInputChange,
            onSubmit = onSubmit,
        )
        return
    }
    val needsInput = s.method.needsInput
    AppDialog(
        show = true,
        title = "${s.providerName} · ${s.method.label}",
        onDismissRequest = onDismiss,
        onConfirm = if (needsInput) ({ onSubmit() }) else null,
        confirmText = "登录",
        showDismiss = true,
    ) {
        if (s.instructions.isNotEmpty()) {
            AppText(s.instructions, size = 13)
        }
        if (needsInput) {
            Spacer(Modifier.height(8.dp))
            AppTextField(
                value = s.input,
                onValueChange = onInputChange,
                label = s.method.inputHint,
                singleLine = false,
            )
        }
        if (s.error.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            AppText(s.error, size = 12, color = Color(0xFFE05A4F))
        }
    }
}

/**
 * 系统浏览器登录对话框：
 * 授权页不再在应用内渲染，统一调起系统默认浏览器打开；
 * 授权完成后由本地环回回调服务器（Trae / 小浣熊）或上游 state 轮询（WorkBuddy）自动接续，
 * 也支持手动粘贴回调链接兜底。
 */
@Composable
private fun BrowserLoginDialog(
    state: LoginDialogState,
    onDismiss: () -> Unit,
    onInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val context = LocalContext.current
    val uiMode = LocalUiMode.current
    val bg = if (uiMode == UiMode.Miuix) MiuixTheme.colorScheme.surface else MaterialTheme.colorScheme.surface
    val url = state.browserUrl
    // 仅 Trae / 小浣熊 走回调链接接回环回服务器；WorkBuddy 由上游 state 轮询接续
    val supportsCallbackLink = state.providerId == "raccoon" ||
        state.providerId == "trae-cn" || state.providerId == "trae-global"

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(bg)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    AppTitle("${state.providerName} · ${state.method.label}")
                    if (state.instructions.isNotEmpty()) {
                        AppText(state.instructions, size = 12, maxLines = 3)
                    }
                }
                AppSecondaryButton(text = "关闭", onClick = onDismiss)
            }
            Spacer(Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x14808080))
                    .padding(12.dp),
            ) {
                AppText("登录地址（系统浏览器打开）", size = 12, bold = true)
                Spacer(Modifier.height(4.dp))
                AppText(url, size = 11, maxLines = 5)
                Spacer(Modifier.height(10.dp))
                AppPrimaryButton(
                    text = "打开系统浏览器",
                    onClick = { openInSystemBrowser(context, state.providerId, url) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = url.isNotEmpty(),
                )
                Spacer(Modifier.height(6.dp))
                AppSecondaryButton(
                    text = "复制登录链接",
                    onClick = { copyToClipboard(context, url) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = url.isNotEmpty(),
                )
            }
            Spacer(Modifier.height(10.dp))
            if (state.waiting) {
                AppText(
                    "已在系统浏览器中打开登录页，完成授权后会自动接续；授权完成后请切回本应用。",
                    size = 12,
                    color = Color(0xFF2E9E44),
                )
            }
            if (state.error.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                AppText(state.error, size = 12, color = Color(0xFFE05A4F))
            }
            if (supportsCallbackLink) {
                Spacer(Modifier.height(10.dp))
                AppText("若浏览器未能自动接续，可把回调链接粘贴到下方完成登录。", size = 12)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppTextField(
                        value = state.input,
                        onValueChange = onInputChange,
                        label = "回调链接",
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    AppSecondaryButton(
                        text = "提交",
                        onClick = onSubmit,
                        enabled = state.input.isNotBlank(),
                    )
                }
            }
        }
    }
}

/** 记录浏览器登录日志（脱敏：去掉查询参数与片段，避免记录 state/token）。 */
private fun browserLog(
    providerId: String,
    title: String,
    message: String,
    status: Int = 0,
    category: LogCategory = LogCategory.SYSTEM,
) {
    runCatching {
        LogStore.add(
            LogEntry(
                id = Crypto.randomUuid(),
                time = System.currentTimeMillis(),
                category = category,
                title = "浏览器登录 · $title",
                message = message.take(500),
                provider = providerId,
                status = status,
            )
        )
    }
}

private fun sanitizeSource(url: String?): String {
    if (url.isNullOrEmpty()) return ""
    return runCatching {
        val u = android.net.Uri.parse(url)
        val host = u.host ?: ""
        val path = u.path ?: ""
        if (host.isEmpty()) url.substringBefore('?').take(160) else "$host$path"
    }.getOrDefault(url.substringBefore('?').take(160))
}

/**
 * 用系统默认浏览器打开授权页：
 * 优先 ACTION_VIEW（由系统默认浏览器接管 http/https），
 * 失败回退 Chrome Custom Tabs，再失败则复制链接提示用户手动打开。
 */
private fun openInSystemBrowser(context: android.content.Context, providerId: String, url: String) {
    if (url.isBlank()) return
    val uri = android.net.Uri.parse(url)
    val opened = runCatching {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                .addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.getOrDefault(false)
    if (opened) {
        browserLog(providerId, "打开授权页", sanitizeSource(url))
        return
    }
    val tabs = runCatching {
        androidx.browser.customtabs.CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setUrlBarHidingEnabled(false)
            .build()
            .apply { intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
            .launchUrl(context, uri)
        true
    }.getOrDefault(false)
    if (tabs) {
        browserLog(providerId, "打开授权页（Custom Tabs）", sanitizeSource(url))
        return
    }
    copyToClipboard(context, url)
    android.widget.Toast.makeText(
        context,
        "未找到可用浏览器，登录链接已复制，请粘贴到浏览器打开",
        android.widget.Toast.LENGTH_LONG,
    ).show()
}

/** 复制文本到剪贴板并提示。 */
private fun copyToClipboard(context: android.content.Context, text: String) {
    val ok = runCatching {
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("CherryGateway", text))
        true
    }.getOrDefault(false)
    android.widget.Toast.makeText(
        context,
        if (ok) "已复制到剪贴板" else "复制失败",
        android.widget.Toast.LENGTH_SHORT,
    ).show()
}
