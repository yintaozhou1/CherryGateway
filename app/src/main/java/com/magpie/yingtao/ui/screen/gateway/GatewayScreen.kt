package com.magpie.yingtao.ui.screen.gateway

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.viewinterop.AndroidView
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
            bottomInnerPadding = bottomInnerPadding,
        )
    }

    LoginDialog(
        state = loginState,
        onDismiss = vm::dismissLogin,
        onInputChange = vm::updateInput,
        onSubmit = vm::submitInput,
        onCallbackUrl = vm::completeBrowserCallback,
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
                    ProviderCard(p, onLogin, onLogout, onCheckin, onWeight, Modifier.padding(top = 12.dp))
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
                ProviderCard(p, onLogin, onLogout, onCheckin, onWeight, Modifier.padding(top = 12.dp))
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
    onCallbackUrl: (String) -> Unit,
) {
    val s = state ?: return
    val isBrowser = s.method.kind == LoginKind.BROWSER
    if (isBrowser && s.browserUrl.isNotEmpty()) {
        BrowserLoginDialog(
            state = s,
            providerId = s.providerId,
            onDismiss = onDismiss,
            onInputChange = onInputChange,
            onSubmit = onSubmit,
            onCallbackUrl = onCallbackUrl,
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
 * 网页登录对话框：优先在应用内 WebView 加载登录页；
 * 若页面无法渲染（白屏/加载失败）或站点限制 WebView，可点“用系统浏览器打开”，
 * 授权完成后由本地环回回调服务器或 WorkBuddy state 轮询自动完成登录，
 * 也支持手动粘贴回调链接兜底。
 */
@Composable
private fun BrowserLoginDialog(
    state: LoginDialogState,
    providerId: String,
    onDismiss: () -> Unit,
    onInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onCallbackUrl: (String) -> Unit,
) {
    val context = LocalContext.current
    val uiMode = LocalUiMode.current
    val bg = if (uiMode == UiMode.Miuix) MiuixTheme.colorScheme.surface else MaterialTheme.colorScheme.surface
    var progress by remember { mutableStateOf(0) }
    var pageError by remember { mutableStateOf("") }
    var renderBlank by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableStateOf(0) }
    var currentUrl by remember { mutableStateOf("") }
    val openUrl = currentUrl.ifEmpty { state.browserUrl }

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
                        AppText(state.instructions, size = 12, maxLines = 2)
                    }
                }
                AppSecondaryButton(text = "关闭", onClick = onDismiss)
            }
            if (progress in 1..99) {
                Spacer(Modifier.height(4.dp))
                AppProgress(value = progress / 100f, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White),
            ) {
                key(reloadKey) {
                    WebLoginView(
                        url = state.browserUrl,
                        providerId = providerId,
                        onCallback = onCallbackUrl,
                        onProgress = { progress = it },
                        onError = { pageError = it },
                        onRenderCheck = { ok -> renderBlank = !ok },
                        onUrlChange = { currentUrl = it },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (renderBlank && pageError.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xF2FFFFFF))
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AppText("该登录页未能在应用内 WebView 正常渲染", size = 13, bold = true)
                        AppText("可先点「重新加载」，仍无法渲染时改用系统浏览器完成授权，完成后会自动返回应用", size = 12)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppSecondaryButton(
                                text = "重新加载",
                                onClick = {
                                    renderBlank = false
                                    pageError = ""
                                    reloadKey += 1
                                },
                                modifier = Modifier.weight(1f),
                            )
                            AppPrimaryButton(
                                text = "用系统浏览器打开",
                                onClick = { openExternalBrowser(context, openUrl) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                if (pageError.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xCCFFFFFF))
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AppText("网页加载失败：$pageError", size = 12, color = Color(0xFFE05A4F))
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppSecondaryButton(
                                text = "重新加载",
                                onClick = {
                                    renderBlank = false
                                    pageError = ""
                                    reloadKey += 1
                                },
                                modifier = Modifier.weight(1f),
                            )
                            AppSecondaryButton(
                                text = "用系统浏览器打开",
                                onClick = { openExternalBrowser(context, openUrl) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (state.waiting) {
                AppText("等待授权完成…", size = 12, color = Color(0xFF2E9E44))
            }
            if (state.error.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                AppText(state.error, size = 12, color = Color(0xFFE05A4F))
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppTextField(
                    value = state.input,
                    onValueChange = onInputChange,
                    label = "回调链接（若已跳转请粘贴此处）",
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                AppSecondaryButton(
                    text = "提交",
                    onClick = onSubmit,
                    enabled = state.input.isNotBlank(),
                )
            }
            Spacer(Modifier.height(6.dp))
            AppSecondaryButton(
                text = "用系统浏览器打开",
                onClick = { openExternalBrowser(context, openUrl) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebLoginView(
    url: String,
    providerId: String,
    onCallback: (String) -> Unit,
    onProgress: (Int) -> Unit = {},
    onError: (String) -> Unit = {},
    onRenderCheck: (Boolean) -> Unit = {},
    onUrlChange: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnCallback by rememberUpdatedState(onCallback)
    val currentOnProgress by rememberUpdatedState(onProgress)
    val currentOnError by rememberUpdatedState(onError)
    val currentOnRenderCheck by rememberUpdatedState(onRenderCheck)
    val currentOnUrlChange by rememberUpdatedState(onUrlChange)
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
            }
            webViewRef = null
        }
    }
    key(url) {
        AndroidView(
            modifier = modifier,
            factory = {
                WebView(context).apply {
                    setBackgroundColor(android.graphics.Color.WHITE)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.javaScriptCanOpenWindowsAutomatically = true
                    settings.setSupportMultipleWindows(false)
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.builtInZoomControls = false
                    settings.displayZoomControls = false
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
                    settings.allowContentAccess = true
                    settings.allowFileAccess = false
                    // 使用系统 WebView 默认 UA：对照测试表明默认 UA 可正常渲染两站登录页，
                    // 强行改写 UA 会与 navigator.userAgentData 不一致，反而可能触发风控/指纹脚本异常。
                    if (com.magpie.yingtao.BuildConfig.DEBUG) {
                        WebView.setWebContentsDebuggingEnabled(true)
                    }
                    runCatching {
                        val pkg = androidx.webkit.WebViewCompat.getCurrentWebViewPackage(context)
                        webLog(
                            providerId,
                            "WebView 环境",
                            "provider=${pkg?.packageName ?: "?"} ${pkg?.versionName ?: "?"} · UA=${settings.userAgentString}",
                            0,
                            LogCategory.SYSTEM,
                        )
                    }
                    val wv = this
                    android.webkit.CookieManager.getInstance().apply {
                        setAcceptCookie(true)
                        setAcceptThirdPartyCookies(wv, true)
                    }
                    webChromeClient = object : android.webkit.WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            currentOnProgress(newProgress)
                        }

                        override fun onConsoleMessage(msg: android.webkit.ConsoleMessage?): Boolean {
                            if (msg == null) return true
                            val text = msg.message().orEmpty()
                            val level = msg.messageLevel()
                            if (com.magpie.yingtao.BuildConfig.DEBUG) {
                                android.util.Log.d(
                                    "CherryWebView",
                                    "[$level] $text (${msg.sourceId()}:${msg.lineNumber()})",
                                )
                            }
                            // 错误级别或 preload/chunk 相关日志写入应用日志，便于排查登录页空白
                            if (level == android.webkit.ConsoleMessage.MessageLevel.ERROR ||
                                text.contains("preload", ignoreCase = true) ||
                                text.contains("ChunkLoad", ignoreCase = true) ||
                                text.contains("vite:preloadError", ignoreCase = true)
                            ) {
                                webLog(providerId, "控制台", "${sanitizeLog(text)} (${sanitizeSource(msg.sourceId())}:${msg.lineNumber()})", 500)
                            }
                            return true
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val u = request?.url?.toString() ?: return false
                            if (request?.isForMainFrame == true && isAuthCallbackUrl(u, providerId)) {
                                currentOnCallback(u)
                                return true
                            }
                            return false
                        }

                        @Deprecated("Deprecated in Java")
                        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                            if (url != null && isAuthCallbackUrl(url, providerId)) {
                                currentOnCallback(url)
                                return true
                            }
                            return false
                        }

                        override fun onPageStarted(view: WebView?, startedUrl: String?, favicon: android.graphics.Bitmap?) {
                            currentOnError("")
                            if (!startedUrl.isNullOrEmpty()) currentOnUrlChange(startedUrl)
                            webLog(providerId, "打开页面", sanitizeSource(startedUrl), 0, LogCategory.SYSTEM)
                        }

                        override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                            currentOnProgress(100)
                            // 页面渲染探测：等待一段时间后检查正文是否为空，为空则提示改用系统浏览器
                            val w = view ?: return
                            w.postDelayed({
                                if (!w.isAttachedToWindow) return@postDelayed
                                val probe = when (providerId) {
                                    "workbuddy", "workbuddy-ai" ->
                                        "(function(){try{var p=document.querySelector('.wb-login-v3__panel');" +
                                            "if(p){var r=p.getBoundingClientRect();if(r.width>0&&r.height>0)return 'ok';}" +
                                            "var i=document.querySelector('input');" +
                                            "if(i){var r=i.getBoundingClientRect();if(r.width>0&&r.height>0)return 'ok';}" +
                                            "return 'blank';}catch(e){return 'blank';}})()"
                                    "trae-cn", "trae-global" ->
                                        "(function(){try{" +
                                            "if(location.hostname.indexOf('doubao')>=0)return 'ok';" +
                                            "if(location.pathname.indexOf('/login')>=0)return 'ok';" +
                                            "var i=document.querySelector('input,button');" +
                                            "if(i){var r=i.getBoundingClientRect();if(r.width>0&&r.height>0)return 'ok';}" +
                                            "return 'blank';}catch(e){return 'blank';}})()"
                                    else ->
                                        "(function(){try{var r=document.querySelector('#root,#app');" +
                                            "if(!r)return 'blank';" +
                                            "var t=(r.innerText||'').trim();" +
                                            "return t.length>0?'ok':'blank';}catch(e){return 'blank';}})()"
                                }
                                w.evaluateJavascript(probe) { value ->
                                    val state = value?.trim()?.trim('"') ?: ""
                                    currentOnRenderCheck(state == "ok")
                                }
                            }, 5000)
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: android.webkit.WebResourceError?,
                        ) {
                            if (request?.isForMainFrame == true) {
                                currentOnError(error?.description?.toString() ?: "网络错误")
                            }
                            webLog(
                                providerId,
                                if (request?.isForMainFrame == true) "加载失败" else "子资源失败",
                                "${sanitizeSource(request?.url?.toString())} ${error?.description ?: ""} (${error?.errorCode ?: 0})",
                                0,
                                LogCategory.ERROR,
                            )
                        }

                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: android.webkit.RenderProcessGoneDetail?,
                        ): Boolean {
                            currentOnError("页面渲染进程异常退出，请重试或用系统浏览器打开")
                            return true
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: android.webkit.WebResourceResponse?,
                        ) {
                            val code = errorResponse?.statusCode ?: 0
                            if (request?.isForMainFrame == true && code >= 400) currentOnError("HTTP $code")
                            if (code >= 400) {
                                webLog(
                                    providerId,
                                    if (request?.isForMainFrame == true) "HTTP 错误" else "子资源 HTTP 错误",
                                    "${sanitizeSource(request?.url?.toString())} HTTP $code",
                                    0,
                                    LogCategory.ERROR,
                                )
                            }
                        }
                    }
                    loadUrl(url)
                }.also { webViewRef = it }
            },
            update = { },
        )
    }
}

/** 将 WebView 事件写入应用日志（脱敏：去掉查询参数与片段，避免记录 state/token）。 */
private fun webLog(
    providerId: String,
    title: String,
    message: String,
    status: Int = 0,
    category: LogCategory = LogCategory.ERROR,
) {
    runCatching {
        LogStore.add(
            LogEntry(
                id = Crypto.randomUuid(),
                time = System.currentTimeMillis(),
                category = category,
                title = "WebView · $title",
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

private fun sanitizeLog(text: String): String =
    text.replace(Regex("(?i)(state|code|token|loginSessionId)=[^&\\s]+"), "$1=***").take(300)

private fun isAuthCallbackUrl(url: String, providerId: String): Boolean {
    val lower = url.lowercase()
    if (lower.startsWith("office-raccoon://")) return true
    if (providerId == "raccoon" || providerId == "trae-cn" || providerId == "trae-global") {
        if (lower.startsWith("http://127.0.0.1") || lower.startsWith("http://localhost")) return true
    }
    if ((providerId == "raccoon" || providerId == "trae-cn" || providerId == "trae-global") &&
        lower.contains("/auth/callback") && lower.contains("code=")
    ) return true
    return false
}

private fun openExternalBrowser(context: android.content.Context, url: String) {
    val uri = android.net.Uri.parse(url)
    val launched = runCatching {
        val customTabs = androidx.browser.customtabs.CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setUrlBarHidingEnabled(false)
            .build()
        customTabs.intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        customTabs.launchUrl(context, uri)
        true
    }.getOrDefault(false)
    if (launched) return
    val fallback = runCatching {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                .addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.getOrDefault(false)
    if (!fallback) {
        android.widget.Toast.makeText(context, "未找到可用浏览器，请手动复制链接打开", android.widget.Toast.LENGTH_LONG).show()
    }
}
