package com.magpie.yingtao.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magpie.yingtao.core.plugin.ProviderRegistry
import com.magpie.yingtao.core.store.gatewaySettings
import com.magpie.yingtao.ui.screen.gateway.ModelUi
import com.magpie.yingtao.ui.screen.gateway.ModelUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ModelViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(ModelUiState())
    val uiState: StateFlow<ModelUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        _uiState.value = _uiState.value.copy(loading = true, error = "")
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                ProviderRegistry.providers.map { p ->
                    async {
                        val accounts = p.accounts()
                        val models = runCatching { p.models(null) }.getOrDefault(emptyList())
                        Triple(p, accounts, models)
                    }
                }.awaitAll()
            }
            val list = ArrayList<ModelUi>()
            val accountsMap = HashMap<String, List<com.magpie.yingtao.core.plugin.AccountInfo>>()
            for ((p, accounts, models) in result) {
                accountsMap[p.id] = accounts
                for (m in models) {
                    list.add(ModelUi(p.id, p.name, m, "${p.id}/${m.id}"))
                }
            }
            _uiState.value = _uiState.value.copy(
                loading = false,
                models = list,
                whitelistEnabled = gatewaySettings.whitelistEnabled(),
                whitelist = gatewaySettings.whitelist(),
                accountsByProvider = accountsMap,
            )
        }
    }

    fun toggleProviderExpanded(providerId: String) {
        val cur = _uiState.value.expandedProviders.toMutableSet()
        if (!cur.add(providerId)) cur.remove(providerId)
        _uiState.value = _uiState.value.copy(expandedProviders = cur)
    }

    fun setWhitelistEnabled(v: Boolean) {
        gatewaySettings.setWhitelistEnabled(v)
        _uiState.value = _uiState.value.copy(whitelistEnabled = v)
    }

    fun toggleWhitelist(ref: String) {
        val cur = gatewaySettings.whitelist().toMutableSet()
        if (!cur.add(ref)) cur.remove(ref)
        gatewaySettings.setWhitelist(cur)
        _uiState.value = _uiState.value.copy(whitelist = cur)
    }

    private fun refsOf(providerId: String): Set<String> =
        _uiState.value.models.filter { it.providerId == providerId }.map { it.ref }.toSet()

    /** 全选指定插件的模型。 */
    fun selectAll(providerId: String) {
        val cur = gatewaySettings.whitelist().toMutableSet()
        cur.addAll(refsOf(providerId))
        gatewaySettings.setWhitelist(cur)
        _uiState.value = _uiState.value.copy(whitelist = cur)
    }

    /** 反选指定插件的模型。 */
    fun invertSelection(providerId: String) {
        val refs = refsOf(providerId)
        val cur = gatewaySettings.whitelist().toMutableSet()
        for (r in refs) {
            if (!cur.remove(r)) cur.add(r)
        }
        gatewaySettings.setWhitelist(cur)
        _uiState.value = _uiState.value.copy(whitelist = cur)
    }

    /** 清空指定插件的模型选择。 */
    fun clearSelection(providerId: String) {
        val refs = refsOf(providerId)
        val cur = gatewaySettings.whitelist().toMutableSet()
        cur.removeAll(refs)
        gatewaySettings.setWhitelist(cur)
        _uiState.value = _uiState.value.copy(whitelist = cur)
    }
}
