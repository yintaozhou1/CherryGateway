package com.magpie.yingtao.ui.screen.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magpie.yingtao.core.gateway.gatewayServer
import com.magpie.yingtao.core.log.LogStore
import com.magpie.yingtao.core.plugin.ProviderRegistry
import com.magpie.yingtao.core.service.GatewayService
import com.magpie.yingtao.core.store.gatewaySettings
import com.magpie.yingtao.ui.LocalUiMode
import com.magpie.yingtao.ui.UiMode
import com.magpie.yingtao.ui.component.miuix.AppCard
import com.magpie.yingtao.ui.component.miuix.AppCardBody
import com.magpie.yingtao.ui.component.miuix.AppIconButton
import com.magpie.yingtao.ui.component.miuix.AppPrimaryButton
import com.magpie.yingtao.ui.component.miuix.AppText
import com.magpie.yingtao.ui.component.miuix.AppTitle
import com.magpie.yingtao.ui.navigation3.Navigator
import com.magpie.yingtao.ui.theme.LocalEnableBlur
import com.magpie.yingtao.ui.util.BlurredBar
import com.magpie.yingtao.ui.util.rememberBlurBackdrop
import kotlinx.coroutines.delay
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
fun HomePager(
    navigator: Navigator,
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean = true,
) {
    val context = LocalContext.current
    val running by gatewayServer.running.collectAsStateWithLifecycle()
    val startedAt by gatewayServer.startedAt.collectAsStateWithLifecycle()
    val version by gatewaySettings.version.collectAsStateWithLifecycle()
    val providerRevision by ProviderRegistry.revision.collectAsStateWithLifecycle()
    val logs by LogStore.logs.collectAsStateWithLifecycle()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    LaunchedEffect(isCurrentPage) {
        if (isCurrentPage) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1000)
            }
        }
    }

    val currentRunMs = if (running && startedAt > 0) now - startedAt else 0
    val totalRunMs = gatewaySettings.totalRunMs + currentRunMs
    val total = gatewaySettings.totalRequests
    val success = gatewaySettings.successRequests
    val successRate = if (total > 0) success * 100.0 / total else 0.0
    val keyEnabled = gatewaySettings.keyEnabled
    val localKey = gatewaySettings.localKey
    val accountCount = ProviderRegistry.providers.sumOf { it.accounts().size }
    // 读取以触发状态刷新
    val _unused = version + providerRevision + logs.size

    val onToggle = {
        if (running) {
            GatewayService.stop(context)
        } else {
            GatewayService.start(context)
        }
    }

    when (LocalUiMode.current) {
        UiMode.Miuix -> HomeMiuix(
            running = running,
            totalRunMs = totalRunMs,
            successRate = successRate,
            totalRequests = total,
            successRequests = success,
            address = gatewayServer.address,
            keyEnabled = keyEnabled,
            localKey = localKey,
            accountCount = accountCount,
            onToggle = onToggle,
            onCopy = { text -> copyToClipboard(context, text) },
            bottomInnerPadding = bottomInnerPadding,
        )
        UiMode.Material -> HomeMaterial(
            running = running,
            totalRunMs = totalRunMs,
            successRate = successRate,
            totalRequests = total,
            successRequests = success,
            address = gatewayServer.address,
            keyEnabled = keyEnabled,
            localKey = localKey,
            accountCount = accountCount,
            onToggle = onToggle,
            onCopy = { text -> copyToClipboard(context, text) },
            bottomInnerPadding = bottomInnerPadding,
        )
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("樱桃网关", text))
}

@Composable
private fun HomeMiuix(
    running: Boolean,
    totalRunMs: Long,
    successRate: Double,
    totalRequests: Long,
    successRequests: Long,
    address: String,
    keyEnabled: Boolean,
    localKey: String,
    accountCount: Int,
    onToggle: () -> Unit,
    onCopy: (String) -> Unit,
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
                    title = "樱桃网关",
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
                    HomeContent(
                        running, totalRunMs, successRate, totalRequests, successRequests,
                        address, keyEnabled, localKey, accountCount, onToggle, onCopy, bottomInnerPadding,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeMaterial(
    running: Boolean,
    totalRunMs: Long,
    successRate: Double,
    totalRequests: Long,
    successRequests: Long,
    address: String,
    keyEnabled: Boolean,
    localKey: String,
    accountCount: Int,
    onToggle: () -> Unit,
    onCopy: (String) -> Unit,
    bottomInnerPadding: Dp,
) {
    MaterialScaffold(
        topBar = {
            MaterialTopAppBar(
                title = { Text("樱桃网关", fontWeight = FontWeight.SemiBold) },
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
                HomeContent(
                    running, totalRunMs, successRate, totalRequests, successRequests,
                    address, keyEnabled, localKey, accountCount, onToggle, onCopy, bottomInnerPadding,
                )
            }
        }
    }
}

@Composable
private fun HomeContent(
    running: Boolean,
    totalRunMs: Long,
    successRate: Double,
    totalRequests: Long,
    successRequests: Long,
    address: String,
    keyEnabled: Boolean,
    localKey: String,
    accountCount: Int,
    onToggle: () -> Unit,
    onCopy: (String) -> Unit,
    bottomInnerPadding: Dp,
) {
    Column(
        modifier = Modifier.padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 状态卡片
        AppCard {
            AppCardBody {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        AppTitle(if (running) "网关运行中" else "网关已停止")
                        Spacer(Modifier.height(4.dp))
                        AppText(
                            text = if (running) "本地服务正常，可被同机应用访问" else "点击下方按钮启动本地网关",
                            color = if (running) Color(0xFF2E9E44) else Color(0xFFE05A4F),
                        )
                    }
                    AppPrimaryButton(
                        text = if (running) "停止" else "启动",
                        icon = if (running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        onClick = onToggle,
                    )
                }
            }
        }

        // 统计卡片
        AppCard {
            AppCardBody {
                AppTitle("运行统计")
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatBlock("累计运行时长", formatDuration(totalRunMs), Modifier.weight(1f))
                    StatBlock("成功率", if (totalRequests > 0) "%.1f%%".format(successRate) else "--", Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatBlock("总请求", totalRequests.toString(), Modifier.weight(1f))
                    StatBlock("成功 / 已登录账号", "$successRequests / $accountCount", Modifier.weight(1f))
                }
            }
        }

        // 接入信息
        AppCard {
            AppCardBody {
                AppTitle("接入信息")
                Spacer(Modifier.height(10.dp))
                InfoRow("接入地址", "http://$address", { onCopy("http://$address") })
                Spacer(Modifier.height(8.dp))
                InfoRow("API 密钥", if (keyEnabled) localKey else "未启用", if (keyEnabled) ({ onCopy(localKey) }) else null)
                Spacer(Modifier.height(10.dp))
                AppText("OpenAI 兼容：http://$address/v1", size = 12)
                AppText("Anthropic 兼容：http://$address/v1/messages", size = 12)
            }
        }

        Spacer(Modifier.height(bottomInnerPadding))
    }
}

@Composable
private fun StatBlock(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        AppText(label, size = 12)
        Spacer(Modifier.height(2.dp))
        when (LocalUiMode.current) {
            UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Text(
                text = value, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onBackground,
            )
            UiMode.Material -> Text(
                text = value, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String, onCopy: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            AppText(label, size = 12)
            when (LocalUiMode.current) {
                UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Text(
                    text = value, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onBackground,
                )
                UiMode.Material -> Text(
                    text = value, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (onCopy != null) {
            AppIconButton(
                icon = Icons.Rounded.ContentCopy,
                contentDescription = "复制$label",
                onClick = onCopy,
            )
        }
    }
}

fun formatDuration(ms: Long): String {
    if (ms <= 0) return "0秒"
    val totalSeconds = ms / 1000
    val days = totalSeconds / 86400
    val hours = (totalSeconds % 86400) / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return buildString {
        if (days > 0) append("${days}天 ")
        if (hours > 0) append("${hours}小时 ")
        if (minutes > 0) append("${minutes}分 ")
        append("${seconds}秒")
    }
}
