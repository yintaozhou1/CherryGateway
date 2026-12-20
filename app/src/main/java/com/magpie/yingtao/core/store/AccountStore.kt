package com.magpie.yingtao.core.store

import android.content.Context
import com.magpie.yingtao.templateApp
import org.json.JSONArray
import org.json.JSONObject

/**
 * 账号与凭证持久化。
 * 每个 provider 一个 JSON 数组，存放在应用私有 SharedPreferences 中；
 * 凭证只保存在本机，不参与备份（android:allowBackup=false 在 manifest 中设置）。
 */
object AccountStore {
    private val prefs by lazy {
        templateApp.getSharedPreferences("plugin_accounts", Context.MODE_PRIVATE)
    }

    @Synchronized
    fun list(providerId: String): List<JSONObject> {
        val raw = prefs.getString(providerId, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @Synchronized
    fun get(providerId: String, accountId: String): JSONObject? =
        list(providerId).firstOrNull { it.optString("accountId") == accountId }

    @Synchronized
    fun save(providerId: String, account: JSONObject) {
        val id = account.optString("accountId")
        val cur = list(providerId).toMutableList()
        val idx = cur.indexOfFirst { it.optString("accountId") == id }
        if (idx >= 0) cur[idx] = account else cur.add(account)
        write(providerId, cur)
    }

    @Synchronized
    fun remove(providerId: String, accountId: String) {
        val cur = list(providerId).filter { it.optString("accountId") != accountId }
        write(providerId, cur)
    }

    private fun write(providerId: String, list: List<JSONObject>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs.edit().putString(providerId, arr.toString()).apply()
    }

    /** 全局本地状态（如会话 salt、配额缓存）。 */
    fun state(providerId: String, key: String, default: String = ""): String =
        prefs.getString("state:$providerId:$key", default) ?: default

    fun setState(providerId: String, key: String, value: String) {
        prefs.edit().putString("state:$providerId:$key", value).apply()
    }
}
