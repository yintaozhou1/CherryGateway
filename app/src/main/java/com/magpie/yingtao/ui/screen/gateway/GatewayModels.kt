package com.magpie.yingtao.ui.screen.gateway

import androidx.compose.runtime.Immutable
import com.magpie.yingtao.core.plugin.AccountInfo
import com.magpie.yingtao.core.plugin.LoginMethod
import com.magpie.yingtao.core.plugin.ModelInfo

@Immutable
data class AccountUi(
    val info: AccountInfo,
    val usage: com.magpie.yingtao.core.plugin.UsageInfo? = null,
    val checkin: com.magpie.yingtao.core.plugin.CheckinResult? = null,
    val checkinAt: Long = 0,
    val weight: Int = 1,
)

@Immutable
data class ProviderOptionUi(
    val key: String,
    val label: String,
    val description: String,
    val enabled: Boolean,
)

@Immutable
data class ProviderUi(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val accounts: List<AccountUi>,
    val loginMethods: List<LoginMethod>,
    val iconRes: Int = 0,
    val options: List<ProviderOptionUi> = emptyList(),
)

@Immutable
data class GatewayUiState(
    val providers: List<ProviderUi> = emptyList(),
    val routeStrategy: String = "",
    val rateLimitBehavior: String = "last",
    val affinityMode: String = "",
    val loadingUsage: Boolean = false,
    val showRoutingDialog: Boolean = false,
    val showAffinityDialog: Boolean = false,
)

@Immutable
data class LoginDialogState(
    val providerId: String,
    val providerName: String,
    val method: LoginMethod,
    val browserUrl: String = "",
    val instructions: String = "",
    val waiting: Boolean = false,
    val error: String = "",
    val input: String = "",
)

@Immutable
data class ModelUi(
    val providerId: String,
    val providerName: String,
    val model: ModelInfo,
    val ref: String,
) {
    val displayRate: String
        get() = when {
            model.rate == null -> "倍率未知"
            model.rateWas != null -> "${fmt(model.rate)}x（原 ${fmt(model.rateWas)}x）"
            model.rate == 0.0 -> "免费"
            else -> "${fmt(model.rate)}x"
        }

    private fun fmt(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString() else "%.2f".format(v)
}

@Immutable
data class ModelUiState(
    val loading: Boolean = false,
    val models: List<ModelUi> = emptyList(),
    val whitelistEnabled: Boolean = false,
    val whitelist: Set<String> = emptySet(),
    val error: String = "",
    val accountsByProvider: Map<String, List<AccountInfo>> = emptyMap(),
    val expandedProviders: Set<String> = emptySet(),
)
