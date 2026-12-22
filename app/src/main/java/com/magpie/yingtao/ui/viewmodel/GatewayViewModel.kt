package com.magpie.yingtao.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magpie.yingtao.core.plugin.LoginMethod
import com.magpie.yingtao.core.plugin.ProviderRegistry
import com.magpie.yingtao.core.plugin.RaccoonProvider
import com.magpie.yingtao.core.plugin.TraeProvider
import com.magpie.yingtao.core.plugin.UpstreamException
import com.magpie.yingtao.core.plugin.WorkBuddyProvider
import com.magpie.yingtao.core.net.LoopbackCallbackServer
import com.magpie.yingtao.core.service.LoginWaitService
import com.magpie.yingtao.templateApp
import com.magpie.yingtao.core.plugin.CheckinResult
import com.magpie.yingtao.core.plugin.LoginKind
import com.magpie.yingtao.core.plugin.UsageInfo
import com.magpie.yingtao.core.gateway.RoutingEngine
import com.magpie.yingtao.core.store.gatewaySettings
import com.magpie.yingtao.ui.screen.gateway.AccountUi
import com.magpie.yingtao.ui.screen.gateway.GatewayUiState
import com.magpie.yingtao.ui.screen.gateway.LoginDialogState
import com.magpie.yingtao.ui.screen.gateway.ProviderOptionUi
import com.magpie.yingtao.ui.screen.gateway.ProviderUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class GatewayViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(GatewayUiState())
    val uiState: StateFlow<GatewayUiState> = _uiState.asStateFlow()

    private val _loginState = MutableStateFlow<LoginDialogState?>(null)
    val loginState: StateFlow<LoginDialogState?> = _loginState.asStateFlow()

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    private var loginJob: Job? = null
    private var pendingRaccoonState: String = ""
    private var pendingTraeDevice: TraeProvider.Device? = null
    private var pendingTraeEnterprise: Boolean = false
    private val usageCache = HashMap<String, UsageInfo?>()
    private val checkinCache = HashMap<String, Pair<CheckinResult, Long>>()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                ProviderRegistry.providers.map { p ->
                    val accounts = p.accounts().map { acc ->
                        AccountUi(
                            info = acc,
                            usage = usageCache["${p.id}|${acc.accountId}"],
                            checkin = checkinCache["${p.id}|${acc.accountId}"]?.first,
                            checkinAt = checkinCache["${p.id}|${acc.accountId}"]?.second ?: 0,
                            weight = gatewaySettings.routeWeights().optInt("${p.id}|${acc.accountId}", 1).coerceAtLeast(1),
                        )
                    }
                    ProviderUi(
                        id = p.id, name = p.name, version = p.version,
                        description = p.description, accounts = accounts,
                        loginMethods = p.loginMethods, iconRes = p.iconRes,
                        options = p.options.map { opt ->
                            ProviderOptionUi(
                                key = opt.key,
                                label = opt.label,
                                description = opt.description,
                                enabled = gatewaySettings.providerOption(p.id, opt.key, opt.default),
                            )
                        },
                    )
                }
            }
            _uiState.value = GatewayUiState(
                providers = list,
                routeStrategy = gatewaySettings.routeStrategy,
                rateLimitBehavior = gatewaySettings.rateLimitBehavior,
                affinityMode = gatewaySettings.affinityMode,
            )
        }
    }

    /** 刷新所有已登录账号的额度与统计信息。 */
    fun refreshUsage() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(loadingUsage = true)
            withContext(Dispatchers.IO) {
                for (p in ProviderRegistry.providers) {
                    for (acc in p.accounts()) {
                        val info = runCatching { p.usage(acc.accountId) }.getOrNull()
                        usageCache["${p.id}|${acc.accountId}"] = info
                        if (info != null) {
                            val main = info.windows.filter { !it.aside }.maxByOrNull { it.usedPercent ?: -1.0 }
                            RoutingEngine.putUsage(
                                p.id, acc.accountId,
                                RoutingEngine.UsageSnapshot(
                                    usedPercent = main?.usedPercent,
                                    resetAt = main?.resetAt,
                                    free = info.windows.any { it.free } || main?.free == true,
                                    plan = info.plan,
                                ),
                            )
                        }
                    }
                }
            }
            _uiState.value = _uiState.value.copy(loadingUsage = false)
            refresh()
        }
    }

    fun checkin(providerId: String, accountId: String) {
        val provider = ProviderRegistry.byId(providerId) ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { provider.checkin(accountId) }.getOrElse { CheckinResult("failed", it.message ?: "签到失败") }
            }
            checkinCache["$providerId|$accountId"] = result to System.currentTimeMillis()
            _message.value = when (result.outcome) {
                "claimed" -> "签到成功" + if (result.credit > 0) " +${result.credit}" else ""
                "done" -> "今日已签到" + if (result.credit > 0) "（+${result.credit}）" else ""
                "ineligible" -> "无法签到：${result.message}"
                "inactive" -> "未开启签到：${result.message}"
                "captcha" -> result.message
                else -> "签到失败：${result.message}"
            }
            refresh()
        }
    }

    fun setRouteStrategy(strategy: String) {
        gatewaySettings.routeStrategy = strategy
        _uiState.value = _uiState.value.copy(routeStrategy = strategy)
        RoutingEngine.clearAllRuntime()
    }

    fun setRateLimitBehavior(behavior: String) {
        gatewaySettings.rateLimitBehavior = behavior
        _uiState.value = _uiState.value.copy(rateLimitBehavior = behavior)
    }

    fun setAffinityMode(mode: String) {
        gatewaySettings.affinityMode = mode
        _uiState.value = _uiState.value.copy(affinityMode = mode)
    }

    fun setWeight(providerId: String, accountId: String, weight: Int) {
        RoutingEngine.setWeight(providerId, accountId, weight)
        refresh()
    }

    /** 切换插件选项（如「隐去 DeepSeek Harness 的名字」）。 */
    fun setProviderOption(providerId: String, key: String, enabled: Boolean) {
        gatewaySettings.setProviderOption(providerId, key, enabled)
        refresh()
    }

    fun consumeMessage(): String {
        val m = _message.value
        _message.value = ""
        return m
    }

    fun startLogin(providerId: String, method: LoginMethod) {
        val provider = ProviderRegistry.byId(providerId) ?: return
        loginJob?.cancel()
        when (provider) {
            is WorkBuddyProvider -> {
                when (method.id) {
                    "browser" -> {
                        _loginState.value = LoginDialogState(
                            providerId, provider.name, method,
                            instructions = "正在创建登录会话…",
                            waiting = true,
                        )
                        loginJob = viewModelScope.launch {
                            try {
                                LoginWaitService.start(templateApp)
                                val state = provider.startBrowserLogin()
                                _loginState.value = LoginDialogState(
                                    providerId, provider.name, method,
                                    browserUrl = state.authUrl,
                                    instructions = "已调起系统浏览器，请在浏览器中完成 $provider.name 登录授权，完成后会自动接续。",
                                    waiting = true,
                                )
                                val account = provider.waitBrowserLogin(state.state)
                                provider.saveAccount(account)
                                ProviderRegistry.notifyChanged()
                                LoginWaitService.stop(templateApp)
                                _loginState.value = null
                                _message.value = "登录成功"
                                refresh()
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                LoginWaitService.stop(templateApp)
                                throw e
                            } catch (e: Exception) {
                                LoginWaitService.stop(templateApp)
                                _loginState.value = _loginState.value?.copy(
                                    waiting = false,
                                    error = e.message ?: "登录失败",
                                )
                            }
                        }
                    }
                    "apikey" -> {
                        _loginState.value = LoginDialogState(providerId, provider.name, method, instructions = "粘贴 WorkBuddy API Key（提交时会向上游校验有效性）")
                    }
                    "token" -> {
                        _loginState.value = LoginDialogState(providerId, provider.name, method, instructions = "粘贴 WorkBuddy 凭证 JSON（支持 {auth,account}、accessToken/refreshToken、数组或嵌套对象，自动提取）")
                    }
                }
            }
            is RaccoonProvider -> {
                when (method.id) {
                    "browser" -> {
                        _loginState.value = LoginDialogState(
                            providerId, provider.name, method,
                            instructions = "正在准备登录地址…",
                            waiting = true,
                        )
                        loginJob = viewModelScope.launch {
                            try {
                                LoginWaitService.start(templateApp)
                                val state = provider.newState()
                                pendingRaccoonState = state
                                LoopbackCallbackServer.stop()
                                val port = LoopbackCallbackServer.start()
                                val redirect = "http://127.0.0.1:$port/auth/callback"
                                val url = provider.buildAuthorizeUrl(state, redirect)
                                _loginState.value = LoginDialogState(
                                    providerId, provider.name, method,
                                    browserUrl = url,
                                    instructions = "已调起系统浏览器，请在浏览器中完成商汤小浣熊授权，完成后会自动回调。",
                                    waiting = true,
                                )
                                val callback = LoopbackCallbackServer.await()
                                if (callback == null) {
                                    throw UpstreamException(408, "登录超时，请重新发起", "authentication_error")
                                }
                                val params = parseUrlParams(callback.url)
                                val code = params["code"].orEmpty()
                                if (code.isEmpty()) throw UpstreamException(400, "回调缺少授权码", "invalid_request_error")
                                val st = params["state"].orEmpty()
                                if (pendingRaccoonState.isNotEmpty() && st.isNotEmpty() && st != pendingRaccoonState) {
                                    throw UpstreamException(400, "回调 state 不匹配，请重新登录", "invalid_request_error")
                                }
                                val account = withContext(Dispatchers.IO) { provider.exchangeCode(code) }
                                provider.saveAccount(account)
                                ProviderRegistry.notifyChanged()
                                LoopbackCallbackServer.stop()
                                LoginWaitService.stop(templateApp)
                                _loginState.value = null
                                _message.value = "登录成功"
                                refresh()
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                LoopbackCallbackServer.stop()
                                LoginWaitService.stop(templateApp)
                                throw e
                            } catch (e: Exception) {
                                LoopbackCallbackServer.stop()
                                LoginWaitService.stop(templateApp)
                                _loginState.value = _loginState.value?.copy(waiting = false, error = e.message ?: "登录失败")
                            }
                        }
                    }
                    "token" -> {
                        _loginState.value = LoginDialogState(providerId, provider.name, method, instructions = "粘贴 Token、JSON 或回调链接")
                    }
                    "password" -> {
                        _loginState.value = LoginDialogState(providerId, provider.name, method, instructions = "输入 手机号|密码，例如 13800138000|密码")
                    }
                }
            }
            is TraeProvider -> {
                if (method.id == "browser" || method.id == "browser_enterprise") {
                    val device = provider.newDevice()
                    pendingTraeDevice = device
                    pendingTraeEnterprise = method.id == "browser_enterprise"
                    LoginWaitService.start(templateApp)
                    LoopbackCallbackServer.stop()
                    val port = LoopbackCallbackServer.start()
                    val url = provider.buildAuthorizeUrl(device, "http://127.0.0.1:$port/authorize", enterprise = method.id == "browser_enterprise")
                    _loginState.value = LoginDialogState(
                        providerId, provider.name, method,
                        browserUrl = url,
                        instructions = "已调起系统浏览器，请在浏览器中完成 Trae 授权，完成后会自动回调。",
                        waiting = true,
                    )
                    loginJob = viewModelScope.launch {
                        try {
                            val callback = LoopbackCallbackServer.await()
                                ?: throw UpstreamException(408, "登录超时，请重新发起", "authentication_error")
                            val params = parseUrlParams(callback.url)
                            val account = withContext(Dispatchers.IO) {
                                provider.handleCallback(params, device, pendingTraeEnterprise)
                            }
                            provider.saveAccount(account)
                            ProviderRegistry.notifyChanged()
                            LoopbackCallbackServer.stop()
                            LoginWaitService.stop(templateApp)
                            _loginState.value = null
                            _message.value = "登录成功"
                            refresh()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            LoopbackCallbackServer.stop()
                            LoginWaitService.stop(templateApp)
                            throw e
                        } catch (e: Exception) {
                            LoopbackCallbackServer.stop()
                            LoginWaitService.stop(templateApp)
                            _loginState.value = _loginState.value?.copy(waiting = false, error = e.message ?: "登录失败")
                        }
                    }
                } else {
                    _loginState.value = LoginDialogState(providerId, provider.name, method, instructions = "粘贴回调链接或包含 token 的 JSON")
                }
            }
        }
    }

    fun updateInput(text: String) {
        _loginState.value = _loginState.value?.copy(input = text, error = "")
    }

    /** 手动粘贴回调链接（127.0.0.1 环回或 office-raccoon://）时完成登录。 */
    private fun completeBrowserCallback(url: String) {
        val state = _loginState.value ?: return
        val provider = ProviderRegistry.byId(state.providerId) ?: return
        loginJob?.cancel()
        loginJob = viewModelScope.launch {
            try {
                val account: JSONObject = withContext(Dispatchers.IO) {
                    when (provider) {
                        is RaccoonProvider -> {
                            val params = parseUrlParams(url)
                            val code = params["code"].orEmpty()
                            if (code.isEmpty()) throw UpstreamException(400, "回调缺少授权码", "invalid_request_error")
                            val st = params["state"].orEmpty()
                            if (pendingRaccoonState.isNotEmpty() && st.isNotEmpty() && st != pendingRaccoonState) {
                                throw UpstreamException(400, "回调 state 不匹配，请重新登录", "invalid_request_error")
                            }
                            provider.exchangeCode(code)
                        }
                        is TraeProvider -> {
                            val params = parseUrlParams(url)
                            provider.handleCallback(params, pendingTraeDevice ?: provider.newDevice(), pendingTraeEnterprise)
                        }
                        else -> throw UpstreamException(400, "当前插件不支持网页回调", "invalid_request_error")
                    }
                }
                provider.saveAccount(account)
                ProviderRegistry.notifyChanged()
                LoopbackCallbackServer.stop()
                LoginWaitService.stop(templateApp)
                _loginState.value = null
                _message.value = "登录成功"
                refresh()
            } catch (e: Exception) {
                _loginState.value = _loginState.value?.copy(waiting = false, error = e.message ?: "登录失败")
            }
        }
    }

    private fun parseUrlParams(url: String): Map<String, String> {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            val i = pair.indexOf('=')
            val k = if (i >= 0) pair.substring(0, i) else pair
            val v = if (i >= 0) pair.substring(i + 1) else ""
            val dk = java.net.URLDecoder.decode(k, "UTF-8")
            val dv = java.net.URLDecoder.decode(v, "UTF-8")
            if (!out.containsKey(dk)) out[dk] = dv
        }
        return out
    }

    fun submitInput() {
        val state = _loginState.value ?: return
        val provider = ProviderRegistry.byId(state.providerId) ?: return
        val input = state.input.trim()
        if (input.isEmpty() && state.method.kind == com.magpie.yingtao.core.plugin.LoginKind.BROWSER) return
        if (state.method.kind == com.magpie.yingtao.core.plugin.LoginKind.BROWSER &&
            state.browserUrl.isNotEmpty() &&
            (input.startsWith("http://127.0.0.1") || input.startsWith("http://localhost") ||
                input.startsWith("office-raccoon://") || input.contains("/auth/callback"))
        ) {
            completeBrowserCallback(input)
            return
        }
        loginJob?.cancel()
        loginJob = viewModelScope.launch {
            try {
                val account: JSONObject = withContext(Dispatchers.IO) {
                    when (provider) {
                        is WorkBuddyProvider -> when (state.method.id) {
                            "apikey" -> provider.apiKeyLogin(input)
                            "token" -> provider.importCredential(input)
                            else -> throw UpstreamException(400, "当前登录方式不支持输入", "invalid_request_error")
                        }
                        is RaccoonProvider -> when (state.method.id) {
                            "password" -> provider.passwordLogin(input)
                            else -> provider.parseManualInput(input)
                        }
                        is TraeProvider -> provider.completeManual(input, provider.newDevice())
                        else -> throw UpstreamException(400, "不支持的插件", "invalid_request_error")
                    }
                }
                provider.saveAccount(account)
                ProviderRegistry.notifyChanged()
                _loginState.value = null
                _message.value = "登录成功"
                refresh()
            } catch (e: Exception) {
                _loginState.value = _loginState.value?.copy(error = e.message ?: "登录失败")
            }
        }
    }

    fun dismissLogin() {
        loginJob?.cancel()
        LoopbackCallbackServer.stop()
        LoginWaitService.stop(templateApp)
        _loginState.value = null
    }

    fun logout(providerId: String, accountId: String) {
        val provider = ProviderRegistry.byId(providerId) ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { provider.logout(accountId) }
            ProviderRegistry.notifyChanged()
            refresh()
        }
    }
}
