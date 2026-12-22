package com.magpie.yingtao.core.store

import android.content.Context
import android.content.SharedPreferences
import com.magpie.yingtao.templateApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 网关与功能设置（SharedPreferences 持久化）。 */
class GatewaySettings {
    private val prefs: SharedPreferences by lazy {
        templateApp.getSharedPreferences("gateway_settings", Context.MODE_PRIVATE)
    }

    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    private fun changed() {
        _version.value = _version.value + 1
    }

    var port: Int
        get() = prefs.getInt("port", 7799).coerceIn(1024, 65535)
        set(v) { prefs.edit().putInt("port", v.coerceIn(1024, 65535)).apply(); changed() }

    var keyEnabled: Boolean
        get() = prefs.getBoolean("key_enabled", false)
        set(v) { prefs.edit().putBoolean("key_enabled", v).apply(); changed() }

    var localKey: String
        get() = prefs.getString("local_key", "yingtao") ?: "yingtao"
        set(v) { prefs.edit().putString("local_key", v.take(32)).apply(); changed() }

    var logEnabled: Boolean
        get() = prefs.getBoolean("log_enabled", true)
        set(v) { prefs.edit().putBoolean("log_enabled", v).apply(); changed() }

    var logRetentionDays: Int
        get() = prefs.getInt("log_retention_days", 7).coerceIn(1, 365)
        set(v) { prefs.edit().putInt("log_retention_days", v.coerceIn(1, 365)).apply(); changed() }

    var floatingWindow: Boolean
        get() = prefs.getBoolean("floating_window", false)
        set(v) { prefs.edit().putBoolean("floating_window", v).apply(); changed() }

    var autoStart: Boolean
        get() = prefs.getBoolean("auto_start", false)
        set(v) { prefs.edit().putBoolean("auto_start", v).apply(); changed() }

    var routeStrategy: String
        get() = prefs.getString("route_strategy", "") ?: ""
        set(v) { prefs.edit().putString("route_strategy", v).apply(); changed() }

    /** 被限流（429）时的处理：last=排到最后（默认，等价 magpie restLast），keep=保持原位。 */
    var rateLimitBehavior: String
        get() = prefs.getString("rate_limit_behavior", "last") ?: "last"
        set(v) { prefs.edit().putString("rate_limit_behavior", v).apply(); changed() }

    /** 会话保持：auto（默认）/ session / turn / off / strict。 */
    var affinityMode: String
        get() = prefs.getString("affinity_mode", "") ?: ""
        set(v) { prefs.edit().putString("affinity_mode", v).apply(); changed() }

    /** 按权重策略的账号权重表（JSON：{"provider|account": weight}）。 */
    fun routeWeights(): org.json.JSONObject {
        val raw = prefs.getString("route_weights", null)
        if (raw.isNullOrEmpty()) return org.json.JSONObject()
        return try { org.json.JSONObject(raw) } catch (_: Throwable) { org.json.JSONObject() }
    }

    fun setRouteWeights(json: String) {
        prefs.edit().putString("route_weights", json).apply(); changed()
    }

    var totalRequests: Long
        get() = prefs.getLong("total_requests", 0)
        set(v) { prefs.edit().putLong("total_requests", v).apply() }

    var successRequests: Long
        get() = prefs.getLong("success_requests", 0)
        set(v) { prefs.edit().putLong("success_requests", v).apply() }

    var totalRunMs: Long
        get() = prefs.getLong("total_run_ms", 0)
        set(v) { prefs.edit().putLong("total_run_ms", v).apply() }

    fun whitelist(): Set<String> =
        prefs.getStringSet("model_whitelist", emptySet())?.toSet() ?: emptySet()

    fun setWhitelist(set: Set<String>) {
        prefs.edit().putStringSet("model_whitelist", set).apply(); changed()
    }

    fun whitelistEnabled(): Boolean = prefs.getBoolean("whitelist_enabled", false)
    fun setWhitelistEnabled(v: Boolean) {
        prefs.edit().putBoolean("whitelist_enabled", v).apply(); changed()
    }

    /** 插件选项表（JSON：{"providerId": {"optionKey": true}}）。 */
    private fun allProviderOptions(): org.json.JSONObject {
        val raw = prefs.getString("provider_options", null)
        if (raw.isNullOrEmpty()) return org.json.JSONObject()
        return try { org.json.JSONObject(raw) } catch (_: Throwable) { org.json.JSONObject() }
    }

    /** 读取插件选项；未设置过时用默认值。 */
    fun providerOption(providerId: String, key: String, default: Boolean): Boolean {
        val one = allProviderOptions().optJSONObject(providerId) ?: return default
        return if (one.has(key)) one.optBoolean(key, default) else default
    }

    /** 写入插件选项。 */
    fun setProviderOption(providerId: String, key: String, value: Boolean) {
        val all = allProviderOptions()
        val one = all.optJSONObject(providerId) ?: org.json.JSONObject()
        one.put(key, value)
        all.put(providerId, one)
        prefs.edit().putString("provider_options", all.toString()).apply()
        changed()
    }
}

val gatewaySettings: GatewaySettings by lazy { GatewaySettings() }
