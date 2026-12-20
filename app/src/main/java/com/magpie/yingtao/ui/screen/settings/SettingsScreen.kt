package com.magpie.yingtao.ui.screen.settings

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.magpie.yingtao.core.float.FloatingWindowManager
import com.magpie.yingtao.core.service.GatewayService
import com.magpie.yingtao.core.store.gatewaySettings
import com.magpie.yingtao.ui.LocalUiMode
import com.magpie.yingtao.ui.UiMode
import com.magpie.yingtao.ui.component.miuix.AppCard
import com.magpie.yingtao.ui.component.miuix.AppCardBody
import com.magpie.yingtao.ui.component.miuix.AppDialog
import com.magpie.yingtao.ui.component.miuix.AppSecondaryButton
import com.magpie.yingtao.ui.component.miuix.AppSwitch
import com.magpie.yingtao.ui.component.miuix.AppText
import com.magpie.yingtao.ui.component.miuix.AppTextField
import com.magpie.yingtao.ui.component.miuix.AppTitle
import com.magpie.yingtao.ui.navigation3.Navigator
import com.magpie.yingtao.ui.navigation3.Route
import com.magpie.yingtao.ui.theme.LocalEnableBlur
import com.magpie.yingtao.ui.util.BlurredBar
import com.magpie.yingtao.ui.util.rememberBlurBackdrop
import com.magpie.yingtao.ui.viewmodel.SettingsViewModel
import com.magpie.yingtao.permission.PermissionManager
import kotlin.random.Random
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
fun SettingPager(
    navigator: Navigator,
    bottomInnerPadding: Dp,
) {
    val viewModel = viewModel<SettingsViewModel>()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permissionManager = remember(context) { PermissionManager(context) }
    val permissionState by permissionManager.state.collectAsStateWithLifecycle()
    val version by gatewaySettings.version.collectAsStateWithLifecycle()

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        permissionManager.refresh()
        onPauseOrDispose { }
    }

    val actions = SettingsScreenActions(
        onSetCheckUpdate = viewModel::setCheckUpdate,
        onOpenTheme = { navigator.push(Route.ColorPalette) },
        onSetUiModeIndex = { index ->
            viewModel.setUiMode(if (index == 0) UiMode.Miuix.value else UiMode.Material.value)
        },
        onOpenAbout = { navigator.push(Route.About) },
    )

    val _unused = version
    val baseUiState = uiState

    val content: @Composable (androidx.compose.foundation.layout.PaddingValues) -> Unit = { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 12.dp),
            contentPadding = padding,
        ) {
            item {
                SettingsContent(
                    uiState = baseUiState,
                    actions = actions,
                    permissionManager = permissionManager,
                    permissionState = permissionState,
                    bottomInnerPadding = bottomInnerPadding,
                )
            }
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
                        TopAppBar(color = barColor, title = "设置", scrollBehavior = scrollBehavior)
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
                        title = { Text("设置", fontWeight = FontWeight.SemiBold) },
                        windowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    )
                },
                contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
            ) { innerPadding ->
                content(innerPadding)
            }
        }
    }
}

@Composable
private fun SettingsContent(
    uiState: SettingsUiState,
    actions: SettingsScreenActions,
    permissionManager: PermissionManager,
    permissionState: com.magpie.yingtao.permission.PermissionState,
    bottomInnerPadding: Dp,
) {
    val context = LocalContext.current
    val version by gatewaySettings.version.collectAsStateWithLifecycle()
    var portText by rememberSaveable { mutableStateOf(gatewaySettings.port.toString()) }
    var keyText by rememberSaveable { mutableStateOf(gatewaySettings.localKey) }
    var showKeyDialog by remember { mutableStateOf(false) }
    var showRetentionDialog by remember { mutableStateOf(false) }
    var retentionText by rememberSaveable { mutableStateOf(gatewaySettings.logRetentionDays.toString()) }
    val _v = version

    Column(
        modifier = Modifier.padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 网关设置
        AppCard {
            AppCardBody {
                AppTitle("网关设置")
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppTextField(
                        value = portText,
                        onValueChange = { t ->
                            val digits = t.filter { it.isDigit() }.take(5)
                            portText = digits
                            digits.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { gatewaySettings.port = it }
                        },
                        label = "网关端口（1024-65535）",
                        keyboardType = KeyboardType.Number,
                        modifier = Modifier.weight(1f),
                    )
                }
                AppText("修改端口后需停止并重新启动网关生效", size = 11)
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        AppTitle("本地密钥")
                        AppText("7 位字符，请求需携带 Authorization: Bearer <密钥>", size = 12)
                    }
                    AppSwitch(
                        checked = gatewaySettings.keyEnabled,
                        onCheckedChange = { gatewaySettings.keyEnabled = it },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppTextField(
                        value = keyText,
                        onValueChange = { t ->
                            val v = t.take(7)
                            keyText = v
                            gatewaySettings.localKey = v
                        },
                        label = "密钥内容（7 位）",
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    AppSecondaryButton(
                        text = "随机",
                        icon = Icons.Rounded.Refresh,
                        onClick = {
                            val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
                            val v = (1..7).map { chars[Random.nextInt(chars.length)] }.joinToString("")
                            keyText = v
                            gatewaySettings.localKey = v
                        },
                    )
                }
            }
        }

        // 日志设置
        AppCard {
            AppCardBody {
                AppTitle("日志设置")
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        AppTitle("记录日志")
                        AppText("关闭后不再记录新的调用与错误日志", size = 12)
                    }
                    AppSwitch(
                        checked = gatewaySettings.logEnabled,
                        onCheckedChange = { gatewaySettings.logEnabled = it },
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        AppTitle("最长保留天数")
                        AppText("当前保留 ${gatewaySettings.logRetentionDays} 天", size = 12)
                    }
                    AppSecondaryButton("修改", onClick = { showRetentionDialog = true })
                }
            }
        }

        // 后台与悬浮窗
        AppCard {
            AppCardBody {
                AppTitle("后台与悬浮窗")
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        AppTitle("悬浮窗")
                        AppText("悬浮显示本地网关地址与端口", size = 12)
                    }
                    AppSwitch(
                        checked = gatewaySettings.floatingWindow,
                        onCheckedChange = { enabled ->
                            gatewaySettings.floatingWindow = enabled
                            if (enabled) {
                                if (!permissionState.overlay) {
                                    runCatching {
                                        context.startActivity(permissionManager.overlaySettingsIntent())
                                    }
                                } else {
                                    FloatingWindowManager.show(context)
                                }
                            } else {
                                FloatingWindowManager.hide()
                            }
                        },
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        AppTitle("开机自启网关")
                        AppText("应用启动时自动启动本地网关", size = 12)
                    }
                    AppSwitch(
                        checked = gatewaySettings.autoStart,
                        onCheckedChange = { gatewaySettings.autoStart = it },
                    )
                }
                Spacer(Modifier.height(10.dp))
                AppTitle("防杀后台优化")
                Spacer(Modifier.height(6.dp))
                AppText("通知权限：${if (permissionState.notification) "已授权" else "未授权"}", size = 12)
                AppText("电池无限制：${if (permissionState.batteryWhitelist) "已设置" else "未设置"}", size = 12)
                AppText("悬浮窗权限：${if (permissionState.overlay) "已授权" else "未授权"}", size = 12)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppSecondaryButton("通知设置", onClick = {
                        runCatching { context.startActivity(permissionManager.notificationSettingsIntent()) }
                    })
                    AppSecondaryButton("电池无限制", onClick = {
                        runCatching { context.startActivity(permissionManager.batteryWhitelistIntent()) }
                    })
                    AppSecondaryButton("悬浮窗权限", onClick = {
                        runCatching { context.startActivity(permissionManager.overlaySettingsIntent()) }
                    })
                }
            }
        }

        // 主题与界面
        AppCard {
            AppCardBody {
                AppTitle("主题与界面")
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        AppTitle("界面风格")
                        AppText("当前：${if (uiState.uiMode == UiMode.Material.value) "Material" else "Miuix"}", size = 12)
                    }
                    AppSecondaryButton(
                        text = "切换",
                        onClick = {
                            actions.onSetUiModeIndex(if (uiState.uiMode == UiMode.Material.value) 0 else 1)
                        },
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        AppTitle("主题设置")
                        AppText("颜色模式、强调色、模糊与底栏", size = 12)
                    }
                    AppSecondaryButton(
                        text = "打开",
                        icon = Icons.Rounded.Palette,
                        onClick = actions.onOpenTheme,
                    )
                }
            }
        }

        // 其他
        AppCard {
            AppCardBody {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        AppTitle("检查更新")
                        AppText("打开应用时检查新版本", size = 12)
                    }
                    AppSwitch(checked = uiState.checkUpdate, onCheckedChange = actions.onSetCheckUpdate)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        AppTitle("关于樱桃网关")
                        AppText("版本、开源许可与插件信息", size = 12)
                    }
                    AppSecondaryButton("关于", onClick = actions.onOpenAbout)
                }
            }
        }

        Spacer(Modifier.height(bottomInnerPadding + 12.dp))
    }

    AppDialog(
        show = showKeyDialog,
        title = "本地密钥",
        onDismissRequest = { showKeyDialog = false },
        confirmText = "确定",
        onConfirm = { gatewaySettings.localKey = keyText.take(7); showKeyDialog = false },
    ) {
        AppTextField(value = keyText, onValueChange = { keyText = it.take(7) }, label = "密钥（7 位）")
    }

    AppDialog(
        show = showRetentionDialog,
        title = "日志最长保留天数",
        onDismissRequest = { showRetentionDialog = false },
        confirmText = "确定",
        onConfirm = {
            retentionText.toIntOrNull()?.takeIf { it in 1..365 }?.let {
                gatewaySettings.logRetentionDays = it
                com.magpie.yingtao.core.log.LogStore.pruneNow()
            }
            showRetentionDialog = false
        },
    ) {
        AppTextField(
            value = retentionText,
            onValueChange = { retentionText = it.filter { c -> c.isDigit() }.take(3) },
            label = "天数（1-365）",
            keyboardType = KeyboardType.Number,
        )
    }
}

