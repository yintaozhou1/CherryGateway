package com.magpie.yingtao.core.plugin

import com.magpie.yingtao.core.net.Http
import com.magpie.yingtao.core.net.HttpResp
import com.magpie.yingtao.core.store.AccountStore
import com.magpie.yingtao.core.store.gatewaySettings
import com.magpie.yingtao.core.util.Crypto
import com.magpie.yingtao.core.util.Jwt
import com.magpie.yingtao.core.util.SseReader
import com.magpie.yingtao.core.util.arrOrNull
import com.magpie.yingtao.core.util.boolOrNull
import com.magpie.yingtao.core.util.deepCopy
import com.magpie.yingtao.core.util.doubleOrNull
import com.magpie.yingtao.core.util.longOrNull
import com.magpie.yingtao.core.util.objOrNull
import com.magpie.yingtao.core.util.objects
import com.magpie.yingtao.core.util.parseJsonObject
import com.magpie.yingtao.core.util.str
import com.magpie.yingtao.core.util.strOrNull
import com.magpie.yingtao.core.util.truthy
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * WorkBuddy / WorkBuddy AI 上游提供方，从 @magpie-community/opencode-workbuddy-auth 0.2.78 原生移植。
 */
class WorkBuddyProvider(
    override val id: String,
    override val name: String,
    val site: Site,
) : UpstreamProvider {

    data class Site(
        val id: String,
        val name: String,
        val origin: String,
        val platform: String,
        val appVersion: String,
        val cliVersion: String,
        val appName: String,
        val keysUrl: String,
        val acceptLanguage: String,
    )

    companion object {
        val SITES = listOf(
            Site(
                id = "workbuddy",
                name = "WorkBuddy",
                origin = "https://copilot.tencent.com",
                platform = "workbuddy",
                appVersion = "5.13.2",
                cliVersion = "2.185.0",
                appName = "WorkBuddy",
                keysUrl = "https://www.workbuddy.cn/profile/keys",
                acceptLanguage = "zh",
            ),
            Site(
                id = "workbuddy-ai",
                name = "WorkBuddy AI",
                origin = "https://www.workbuddy.ai",
                platform = "workbuddy-ai",
                appVersion = "5.12.5",
                cliVersion = "2.181.0",
                appName = "workbuddy-ai",
                keysUrl = "https://www.workbuddy.ai/profile/keys",
                acceptLanguage = "en",
            ),
        )

        private val CLOUD_HOSTED = listOf(
            Regex("^[a-z0-9-]+\\.sso\\.copilot\\.tencent\\.com$"),
            Regex("^[a-z0-9-]+\\.copilot\\.qq\\.com$"),
            Regex("^[a-z0-9-]+\\.sso\\.codebuddy\\.cn$"),
        )
        private const val EARLY_MS = 60_000L
        private val LONG_LIVED_MS = 10 * 24 * 3600_000L
        private const val CATALOG_TTL_MS = 60_000L
        private val FALLBACK_CN = listOf(
            FbModel("auto", "Auto", 168_000, emptyList(), 0),
            FbModel("hy4-preview-f", "Hy4 preview", 1_000_000, listOf("high"), 0),
            FbModel("hy3", "Hy3", 192_000, listOf("low", "high"), 0),
            FbModel("hy3-x", "Hy3-X", 192_000, listOf("low", "high"), 0),
            FbModel("deepseek-v4.1-flash", "Deepseek-V4.1-Flash", 1_000_000, listOf("none", "low", "high", "max"), 128_000),
            FbModel("glm-5.3", "GLM-5.3", 1_000_000, listOf("low", "high", "max"), 0),
            FbModel("glm-5.3-flash", "GLM-5.3-Flash", 1_000_000, listOf("low", "high", "max"), 131_072),
            FbModel("glm-5.2", "GLM-5.2", 1_000_000, listOf("high", "xhigh"), 0),
            FbModel("glm-5.1", "GLM-5.1", 200_000, emptyList(), 0),
            FbModel("glm-5v-turbo", "GLM-5v-Turbo", 200_000, emptyList(), 0),
            FbModel("minimax-m3", "MiniMax-M3", 512_000, emptyList(), 0),
            FbModel("kimi-k3-1", "Kimi-K3", 1_000_000, listOf("low", "high", "xhigh"), 0),
            FbModel("kimi-k2.7", "Kimi-K2.7-Code", 256_000, emptyList(), 0),
            FbModel("kimi-k2.6", "Kimi-K2.6", 256_000, emptyList(), 0),
            FbModel("deepseek-v4-pro", "Deepseek-V4-Pro", 1_000_000, listOf("none", "high", "xhigh"), 128_000),
        )
        private val FALLBACK_AI = listOf(
            FbModel("default-model", "Default", 176_000, emptyList(), 24_000),
            FbModel("fast-model", "Fast", 200_000, emptyList(), 32_000),
            FbModel("balanced-model", "Balanced", 256_000, emptyList(), 0),
            FbModel("primary-model", "Primary", 272_000, emptyList(), 72_000),
            FbModel("deep-model", "Deep", 176_000, emptyList(), 0),
            FbModel("gpt-5.5", "GPT-5.5", 1_000_000, emptyList(), 0),
            FbModel("gpt-5.4", "GPT-5.4", 272_000, emptyList(), 0),
            FbModel("gpt-5.3-codex", "GPT-5.3-Codex", 272_000, emptyList(), 0),
            FbModel("gemini-3.1-pro", "Gemini-3.1-Pro", 400_000, emptyList(), 0),
            FbModel("gemini-3.5-flash", "Gemini-3.5-Flash", 1_000_000, emptyList(), 65_536),
            FbModel("glm-5.3", "GLM-5.3", 1_000_000, listOf("low", "high", "max"), 0),
            FbModel("glm-5.2", "GLM-5.2", 1_000_000, listOf("high", "xhigh"), 48_000),
            FbModel("hy3", "Hy3", 192_000, listOf("low", "high"), 64_000),
            FbModel("kimi-k3", "Kimi-K3", 1_000_000, emptyList(), 32_000),
            FbModel("kimi-k2.6", "Kimi-K2.6", 256_000, emptyList(), 0),
            FbModel("minimax-m3", "MiniMax-M3", 512_000, emptyList(), 0),
        )
    }

    private data class FbModel(val id: String, val name: String, val context: Long, val efforts: List<String>, val output: Long)

    override val version = "0.2.78"
    override val iconRes: Int = com.magpie.yingtao.R.drawable.ic_provider_workbuddy
    override val description: String = if (id == "workbuddy") {
        "WorkBuddy（腾讯 CodeBuddy 桌面智能体）中国版：账号登录、模型目录、积分与签到。"
    } else {
        "WorkBuddy AI 国际版：账号登录、模型目录与对话。"
    }

    override val loginMethods = listOf(
        LoginMethod("browser", "浏览器登录", "在系统浏览器中打开 $name 官方登录页并自动完成授权", LoginKind.BROWSER),
        LoginMethod("apikey", "API Key", "在 ${site.keysUrl} 创建的 API Key", LoginKind.API_KEY, needsInput = true, inputHint = "粘贴 API Key"),
        LoginMethod("token", "导入凭证 JSON", "粘贴包含 accessToken/refreshToken 的 JSON", LoginKind.TOKEN, needsInput = true, inputHint = "粘贴 JSON"),
    )

    override val options = listOf(
        ProviderOption(
            key = DshNameHider.OPTION_KEY,
            label = "隐去 DeepSeek Harness 的名字",
            description = "把 DeepSeek Harness 的名字从发给 $name 的内容里去掉：开头那句，以及说明它源码目录和 Web GUI 的几行。路径、命令和工具保持不变。",
        )
    )

    private val refreshMutex = Mutex()
    private val catalogCache = ConcurrentHashMap<String, Pair<Long, List<ModelInfo>>>()

    // ---------------------------------------------------------------- accounts

    override fun accounts(): List<AccountInfo> = AccountStore.list(id).map { a ->
        AccountInfo(
            providerId = id,
            accountId = a.str("accountId"),
            displayName = a.str("displayName").ifEmpty { a.str("accountId") },
            uid = a.str("uid"),
            loginType = when (a.str("source")) {
                "key" -> "api_key"
                "desktop" -> "desktop"
                else -> "oauth"
            },
            detail = when {
                a.str("source") == "key" -> "API Key 登录"
                a.str("enterpriseName").isNotEmpty() -> "企业：${a.str("enterpriseName")}"
                a.str("refresh").isNotEmpty() -> "支持自动续期"
                else -> "仅 access token"
            },
            expiresAt = a.optLong("expires", 0),
        )
    }

    override suspend fun logout(accountId: String) {
        AccountStore.remove(id, accountId)
    }

    private fun defaultAccount(): JSONObject? =
        AccountStore.list(id).firstOrNull { it.str("access").isNotEmpty() || it.str("key").isNotEmpty() }

    // ---------------------------------------------------------------- login

    data class BrowserLoginState(val state: String, val authUrl: String, val loginSessionId: String)

    suspend fun startBrowserLogin(): BrowserLoginState {
        val resp = Http.postJson(
            "${site.origin}/v2/plugin/auth/state?platform=${site.platform}",
            "{}",
            mapOf(
                "Accept" to "application/json",
                "User-Agent" to "WorkBuddy/${site.appVersion}",
                "X-No-Authorization" to "true",
                "X-No-User-Id" to "true",
                "X-No-Enterprise-Id" to "true",
                "X-No-Department-Info" to "true",
            ),
        )
        val data = callData(resp) ?: throw UpstreamException(resp.code, "创建登录会话失败", "authentication_error")
        val state = data.str("state").trim()
        val authUrl = data.str("authUrl").trim()
        if (state.isEmpty() || authUrl.isEmpty()) {
            throw UpstreamException(502, "登录会话响应缺少 state/authUrl", "authentication_error")
        }
        val loginSessionId = Crypto.hex(16)
        val sep = if (authUrl.contains('?')) '&' else '?'
        val url = authUrl + sep + "version=" + java.net.URLEncoder.encode(site.appVersion, "UTF-8") +
            "&loginSessionId=$loginSessionId"
        return BrowserLoginState(state, url, loginSessionId)
    }

    /** 轮询等待浏览器授权完成，返回账号 JSON。超时 10 分钟（用户需切到浏览器完成登录）。 */
    suspend fun waitBrowserLogin(state: String): JSONObject {
        val deadline = System.currentTimeMillis() + 10 * 60_000
        var netFailures = 0
        var token: String? = null
        var tokenData: JSONObject? = null
        while (System.currentTimeMillis() < deadline) {
            if (token == null) {
                val r = try {
                    Http.get(
                        "${site.origin}/v2/plugin/auth/token?state=${enc(state)}",
                        mapOf("Accept" to "application/json", "User-Agent" to "WorkBuddy/${site.appVersion}"),
                    )
                } catch (e: Exception) {
                    if (++netFailures >= 3) throw UpstreamException(502, "网络错误：${e.message}", "api_error")
                    delay(1000); continue
                }
                netFailures = 0
                val payload = parseJsonObject(r.body)
                val code = payload?.opt("code")?.toString()?.toIntOrNull()
                val data = payload?.objOrNull("data")
                if (r.ok && code != 11217 && data != null && data.length() > 0) {
                    val access = data.str("accessToken")
                    if (access.isEmpty()) {
                        throw UpstreamException(502, "WorkBuddy 未返回 accessToken", "authentication_error")
                    }
                    token = access
                    tokenData = data
                } else if (r.ok && data != null && data.length() > 0 && code != 11217) {
                    throw UpstreamException(502, "WorkBuddy 登录响应无效", "authentication_error")
                }
            }
            if (token != null) {
                val r = try {
                    Http.get(
                        "${site.origin}/v2/plugin/login/account?state=${enc(state)}",
                        mapOf(
                            "Accept" to "application/json",
                            "User-Agent" to "WorkBuddy/${site.appVersion}",
                            "Authorization" to "Bearer $token",
                            "X-Domain" to site.origin.substringAfter("://"),
                            "X-No-User-Id" to "true",
                            "X-No-Enterprise-Id" to "true",
                        ),
                    )
                } catch (e: Exception) {
                    if (++netFailures >= 3) throw UpstreamException(502, "网络错误：${e.message}", "api_error")
                    delay(1000); continue
                }
                netFailures = 0
                val payload = parseJsonObject(r.body)
                val code = payload?.opt("code")?.toString()?.toIntOrNull()
                val data = payload?.objOrNull("data")
                if (r.ok && code != 12151 && data != null && data.length() > 0) {
                    return buildAccountFromLogin(token, tokenData ?: JSONObject(), data)
                }
            }
            delay(1000)
        }
        throw UpstreamException(408, "WorkBuddy 登录超时", "authentication_error")
    }

    private suspend fun buildAccountFromLogin(access: String, tokenData: JSONObject, who: JSONObject): JSONObject {
        val refresh = tokenData.str("refreshToken")
        val expires = mergeExpires(tokenData, 0)
        val refreshExpiresAt = mergeRefreshExpires(tokenData, refresh, 0)
        val domain = tokenData.str("domain")
        val tokenType = tokenData.str("tokenType")
        val uid = who.str("uid")
        var enterpriseId = who.str("enterpriseId").trim()
        var enterpriseName = who.str("enterpriseName").trim()
        val type = who.str("type").trim().lowercase()
        if (enterpriseId.isEmpty() && type.isNotEmpty() && type != "personal") {
            val listed = runCatching { listAccounts(access, domain, enterpriseId) }.getOrNull()
            if (listed != null) {
                val candidates = listed.filter { it.str("uid") == uid && it.str("enterpriseId").isNotBlank() }
                val picked = candidates.firstOrNull { it.str("type") == type }
                    ?: candidates.firstOrNull { it.truthy("lastLogin") }
                    ?: candidates.singleOrNull()
                if (picked != null) {
                    enterpriseId = picked.str("enterpriseId").trim()
                    enterpriseName = picked.str("enterpriseName").trim()
                }
            }
        } else if (enterpriseId.isNotEmpty() && enterpriseName.isEmpty()) {
            val listed = runCatching { listAccounts(access, domain, enterpriseId) }.getOrNull()
            enterpriseName = listed?.firstOrNull {
                it.str("uid") == uid && it.str("enterpriseId").trim() == enterpriseId
            }?.str("enterpriseName")?.trim().orEmpty()
        }
        val nickname = who.str("nickname").trim()
        val phone = who.str("phoneNumber").trim()
        val baseName = nickname.ifEmpty { phone }.ifEmpty { uid }
        val displayName = when {
            enterpriseName.isNotEmpty() -> "$baseName · $enterpriseName"
            enterpriseId.isNotEmpty() -> "$baseName · enterprise ${enterpriseId.takeLast(6)}"
            baseName.isNotEmpty() -> baseName
            else -> name
        }
        val accountId = if (enterpriseId.isNotEmpty()) "$uid@$enterpriseId" else uid
        return JSONObject()
            .put("access", access)
            .put("refresh", refresh)
            .put("expires", expires)
            .put("refreshExpiresAt", refreshExpiresAt)
            .put("domain", domain)
            .put("tokenType", tokenType)
            .put("uid", uid)
            .put("enterpriseId", enterpriseId)
            .put("enterpriseName", enterpriseName)
            .put("displayName", displayName)
            .put("accountId", accountId)
            .put("source", "oauth")
    }

    private suspend fun listAccounts(access: String, domain: String, enterpriseId: String): List<JSONObject> {
        val headers = mutableMapOf(
            "Accept" to "application/json",
            "User-Agent" to "WorkBuddy/${site.appVersion}",
            "Authorization" to "Bearer $access",
            "X-Domain" to domain.ifEmpty { site.origin.substringAfter("://") },
        )
        if (enterpriseId.isNotEmpty()) {
            headers["X-Enterprise-Id"] = enterpriseId
            headers["X-Tenant-Id"] = enterpriseId
        }
        val resp = Http.get("${endpoint(domain)}/v2/plugin/accounts", headers)
        val data = callData(resp) ?: return emptyList()
        return data.arrOrNull("accounts")?.objects() ?: emptyList()
    }

    /** API Key 登录：先调用上游接口校验 Key，无效则拒绝保存。 */
    suspend fun apiKeyLogin(rawKey: String): JSONObject {
        val key = rawKey.trim()
        if (key.isEmpty()) throw UpstreamException(400, "API Key 不能为空", "invalid_request_error")
        val suffix = key.takeLast(8)
        val uid = "anonymous_$suffix"
        val candidate = JSONObject()
            .put("key", key)
            .put("access", key)
            .put("refresh", "")
            .put("expires", 0)
            .put("domain", "")
            .put("uid", uid)
            .put("enterpriseId", "")
            .put("enterpriseName", "")
            .put("displayName", "API Key ${key.take(6)}…${suffix}")
            .put("accountId", "$uid@key")
            .put("source", "key")
        // 校验 Key 是否有效：ck_/pt_ 用 /v3/config，其余用 /v2/chat/completions 的认证层校验
        val resp = if (Regex("^(ck_|pt_)").containsMatchIn(key)) {
            Http.get("${site.origin}/v3/config", signHeaders(candidate))
        } else {
            Http.postJson("${site.origin}/v2/chat/completions", "{}", signHeaders(candidate))
        }
        val bodyText = resp.body
        val invalid = resp.code == 401 || resp.code == 403 ||
            bodyText.contains("invalid_credentials", ignoreCase = true) ||
            bodyText.contains("Invalid API Key", ignoreCase = true)
        if (invalid) {
            throw UpstreamException(401, "API Key 无效或已过期，请检查后重试", "authentication_error")
        }
        if (!resp.ok && resp.code !in listOf(400, 404, 422)) {
            throw UpstreamException(resp.code, "API Key 校验失败 (HTTP ${resp.code})", "api_error")
        }
        return candidate
    }

    /** 导入凭证 JSON（兼容桌面 {auth,account}、扁平字段、数组/映射嵌套，最多 4 层）。 */
    suspend fun importCredential(raw: String): JSONObject {
        val root = try {
            JSONObject(raw.trim())
        } catch (_: Throwable) {
            try {
                val arr = org.json.JSONArray(raw.trim())
                JSONObject().put("_list", arr)
            } catch (_: Throwable) {
                throw UpstreamException(400, "无效的 JSON", "invalid_request_error")
            }
        }
        val found = findSignIn(root, 0)
            ?: throw UpstreamException(400, "未找到 WorkBuddy 凭证（accessToken/refreshToken）", "invalid_request_error")
        if (found.has("sealed")) {
            throw UpstreamException(
                400,
                "该凭证已加密（WorkBuddy 5.6 及以上），无法导入，请使用浏览器登录",
                "invalid_request_error",
            )
        }
        var account = found.objOrNull("account") ?: JSONObject()
        val domain = account.str("domain").trim()
        // 跨站点检查
        val lower = domain.lowercase()
        if (lower.isNotEmpty()) {
            val cn = Regex("(^|\\.)(codebuddy\\.cn|tencent\\.com|qq\\.com)$").containsMatchIn(lower)
            val ai = Regex("(^|\\.)workbuddy\\.ai$").containsMatchIn(lower)
            if (id == "workbuddy-ai" && cn) throw UpstreamException(400, "这是 WorkBuddy 中国版的凭证，请在 WorkBuddy 下导入", "invalid_request_error")
            if (id == "workbuddy" && ai) throw UpstreamException(400, "这是 WorkBuddy AI 的凭证，请在 WorkBuddy AI 下导入", "invalid_request_error")
        }
        // 有 refresh 时先刷新（刷新会轮换 refresh token）
        if (isRefreshable(account)) {
            account = try {
                doRefresh(account)
            } catch (e: Exception) {
                throw UpstreamException(401, "凭证刷新失败：${e.message}", "authentication_error")
            }
        } else if (account.str("access").isEmpty() || isStale(account)) {
            throw UpstreamException(400, "凭证已过期，请重新登录后再导入", "authentication_error")
        }
        // 缺少 uid 时向账号列表查询
        if (account.str("uid").isEmpty()) {
            val listed = listAccounts(account.str("access"), account.str("domain"), account.str("enterpriseId"))
                .filter { it.str("uid").isNotEmpty() }
            val ent = account.str("enterpriseId")
            val pick = if (ent.isNotEmpty()) listed.filter { it.str("enterpriseId").trim() == ent } else listed.filter { it.truthy("lastLogin") }
            val who = pick.singleOrNull() ?: listed.singleOrNull()
                ?: throw UpstreamException(400, "无法确定该凭证对应的账号", "authentication_error")
            account.put("uid", who.str("uid").trim())
            val name = who.str("nickname").trim().ifEmpty { who.str("phoneNumber").trim() }.ifEmpty { who.str("uid") }
            if (account.str("displayName").isEmpty()) account.put("displayName", name)
        }
        val uid = account.str("uid").trim()
        val ent = account.str("enterpriseId").trim()
        account.put("accountId", if (ent.isNotEmpty()) "$uid@$ent" else uid.ifEmpty { "imported" })
        if (account.str("displayName").isEmpty()) account.put("displayName", uid.ifEmpty { "WorkBuddy" })
        return account
    }

    private fun findSignIn(obj: JSONObject, depth: Int): JSONObject? {
        if (depth > 4) return null
        val auth = obj.objOrNull("auth")
        if (auth != null && (auth.has("accessToken") || auth.has("refreshToken"))) {
            if (isSealed(auth.opt("accessToken")) || isSealed(auth.opt("refreshToken"))) {
                return JSONObject().put("sealed", true)
            }
            val acct = obj.objOrNull("account")
            val now = System.currentTimeMillis()
            val a = JSONObject()
                .put("access", auth.str("accessToken").trim())
                .put("refresh", auth.str("refreshToken").trim())
                .put("expires", atMs(auth.opt("expiresAt"), auth.opt("expiresIn"), now))
                .put("refreshExpiresAt", atMs(auth.opt("refreshExpiresAt"), auth.opt("refreshExpiresIn"), now))
                .put("domain", auth.str("domain").trim())
                .put("tokenType", auth.str("tokenType").trim())
                .put("uid", acct?.str("uid")?.trim().orEmpty())
                .put("enterpriseId", acct?.str("enterpriseId")?.trim().orEmpty())
                .put("enterpriseName", acct?.str("enterpriseName")?.trim().orEmpty())
                .put("displayName", acct?.str("nickname")?.trim().orEmpty().ifEmpty { acct?.str("phoneNumber")?.trim().orEmpty() })
                .put("source", "oauth")
            return JSONObject().put("account", a)
        }
        val accessRaw = obj.opt("access") ?: obj.opt("accessToken") ?: obj.opt("access_token")
        val refreshRaw = obj.opt("refresh") ?: obj.opt("refreshToken") ?: obj.opt("refresh_token")
        if (isSealed(accessRaw) || isSealed(refreshRaw)) return JSONObject().put("sealed", true)
        val access = accessRaw?.toString()?.trim().orEmpty()
        val refresh = refreshRaw?.toString()?.trim().orEmpty()
        if (access.isNotEmpty() || refresh.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val uid = obj.str("uid").trim()
            val a = JSONObject()
                .put("access", access)
                .put("refresh", refresh)
                .put("expires", atMs(obj.opt("expires") ?: obj.opt("expiresAt"), obj.opt("expiresIn") ?: obj.opt("expires_in"), now))
                .put("refreshExpiresAt", atMs(obj.opt("refreshExpiresAt"), obj.opt("refreshExpiresIn") ?: obj.opt("refresh_expires_in"), now))
                .put("domain", obj.str("domain").trim())
                .put("tokenType", obj.str("tokenType").ifEmpty { obj.str("token_type") })
                .put("uid", uid)
                .put("enterpriseId", obj.str("enterpriseId").trim())
                .put("enterpriseName", "")
                .put("displayName", obj.str("nickname").trim().ifEmpty { obj.str("accountId").trim() })
                .put("source", "oauth")
            return JSONObject().put("account", a)
        }
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            when (val v = obj.opt(k)) {
                is JSONObject -> findSignIn(v, depth + 1)?.let { return it }
                is JSONArray -> {
                    for (i in 0 until v.length()) {
                        val item = v.optJSONObject(i) ?: continue
                        findSignIn(item, depth + 1)?.let { return it }
                    }
                }
            }
        }
        return null
    }

    private fun isSealed(v: Any?): Boolean = v is JSONObject && v.truthy("\$wbEncrypted")

    private fun atMs(at: Any?, inSec: Any?, now: Long): Long {
        val a = at?.toString()?.toDoubleOrNull() ?: 0.0
        if (a > 0) return a.toLong()
        val s = inSec?.toString()?.toDoubleOrNull() ?: 0.0
        return if (s > 0) now + (s * 1000).toLong() else 0
    }

    override fun saveAccount(account: JSONObject) {
        AccountStore.save(id, account)
    }

    // ---------------------------------------------------------------- token helpers

    private fun mergeExpires(data: JSONObject, old: Long): Long {
        val at = data.longOrNull("expiresAt") ?: 0
        if (at > 0) return at
        val sec = data.longOrNull("expiresIn") ?: 0
        if (sec > 0) return System.currentTimeMillis() + sec * 1000
        return old
    }

    private fun mergeRefreshExpires(data: JSONObject, refresh: String, old: Long): Long {
        val at = data.longOrNull("refreshExpiresAt") ?: 0
        if (at > 0) return at
        val sec = data.longOrNull("refreshExpiresIn") ?: 0
        if (sec > 0) return System.currentTimeMillis() + sec * 1000
        if (refresh.isNotEmpty()) {
            val exp = Jwt.expiryMs(refresh)
            return exp
        }
        return old
    }

    private fun domainOf(a: JSONObject): String = a.str("domain").ifEmpty { site.origin.substringAfter("://") }

    private fun endpoint(domain: String): String {
        val d = domain.trim().lowercase()
        val ioa = d == "tencent.sso.copilot.tencent.com" || d == "tencent.sso.codebuddy.cn"
        if (!ioa && d.isNotEmpty() && CLOUD_HOSTED.any { it.matches(d) }) return "https://$d"
        return site.origin
    }

    private fun isKey(a: JSONObject): Boolean = a.str("source") == "key"

    private fun isRefreshable(a: JSONObject): Boolean {
        if (isKey(a)) return false
        val refresh = a.str("refresh")
        if (refresh.isEmpty()) return false
        val exp = a.optLong("refreshExpiresAt", 0)
        return exp <= 0 || System.currentTimeMillis() < exp
    }

    private fun isStale(a: JSONObject): Boolean {
        val exp = a.optLong("expires", 0)
        return exp > 0 && System.currentTimeMillis() >= exp - EARLY_MS
    }

    private fun needsLongLivedRenew(a: JSONObject): Boolean {
        if (isKey(a) || !isRefreshable(a)) return false
        val exp = a.optLong("expires", 0)
        if (exp <= 0) return false
        val iat = Jwt.issuedAtMs(a.str("access"))
        val jwtExp = Jwt.expiryMs(a.str("access"))
        if (iat <= 0 || jwtExp <= iat) return false
        if (jwtExp - iat < 20 * 24 * 3600_000L) return false
        val left = exp - System.currentTimeMillis()
        val age = (System.currentTimeMillis() - iat).coerceAtLeast(0)
        return left <= LONG_LIVED_MS || age >= 24 * 3600_000L
    }

    private suspend fun currentAccount(accountId: String?): JSONObject {
        val stored = (accountId?.let { AccountStore.get(id, it) } ?: defaultAccount())
            ?: throw UpstreamException(401, "未登录 $name", "authentication_error")
        if (isKey(stored)) return stored
        val refreshable = isRefreshable(stored)
        val needRefresh = isStale(stored) || needsLongLivedRenew(stored)
        if (!refreshable || !needRefresh) return stored
        return refreshMutex.withLock {
            val latest = AccountStore.get(id, stored.str("accountId")) ?: stored
            if (!isRefreshable(latest)) return@withLock latest
            if (!isStale(latest) && !needsLongLivedRenew(latest)) return@withLock latest
            try {
                val next = doRefresh(latest)
                AccountStore.save(id, next)
                next
            } catch (e: Exception) {
                // 提前续期失败时保留旧 token（未到期仍可用）
                if (latest.str("access").isNotEmpty()) latest else throw e
            }
        }
    }

    private suspend fun doRefresh(a: JSONObject): JSONObject {
        val refresh = a.str("refresh")
        val domain = a.str("domain")
        val headers = mutableMapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json",
            "User-Agent" to "WorkBuddy/${site.appVersion}",
            "X-Refresh-Token" to refresh,
            "X-Auth-Refresh-Source" to "plugin",
            "X-Domain" to domainOf(a),
        )
        if (a.str("enterpriseId").isNotEmpty()) {
            headers["X-Enterprise-Id"] = a.str("enterpriseId")
            headers["X-Tenant-Id"] = a.str("enterpriseId")
        }
        val resp = Http.postJson("${endpoint(domain)}/v2/plugin/auth/token/refresh", "{}", headers)
        val data = callData(resp) ?: throw UpstreamException(
            if (resp.code == 401) 401 else 502,
            "WorkBuddy 刷新 Token 失败 (HTTP ${resp.code})",
            "authentication_error",
        )
        val access = data.str("accessToken")
        if (access.isEmpty()) {
            throw UpstreamException(401, "WorkBuddy gave no refreshed token", "authentication_error")
        }
        val next = a.deepCopy()
        next.put("access", access)
        val newRefresh = data.str("refreshToken")
        if (newRefresh.isNotEmpty()) next.put("refresh", newRefresh)
        val newDomain = data.str("domain")
        if (newDomain.isNotEmpty()) next.put("domain", newDomain)
        val tokenType = data.str("tokenType")
        if (tokenType.isNotEmpty()) next.put("tokenType", tokenType)
        next.put("expires", mergeExpires(data, a.optLong("expires", 0)))
        val effRefresh = if (newRefresh.isNotEmpty()) newRefresh else refresh
        val rexp = mergeRefreshExpires(data, effRefresh, a.optLong("refreshExpiresAt", 0))
        if (rexp > 0) next.put("refreshExpiresAt", rexp) else next.remove("refreshExpiresAt")
        return next
    }

    // ---------------------------------------------------------------- signing

    private fun signHeaders(a: JSONObject, extra: Map<String, String> = emptyMap()): MutableMap<String, String> {
        val key = isKey(a)
        val headers = mutableMapOf(
            "Authorization" to "Bearer ${if (key) a.str("key") else a.str("access")}",
            "X-User-Id" to a.str("uid"),
            "X-Product" to "SaaS",
            "X-IDE-Type" to "WorkBuddy",
            "User-Agent" to "WorkBuddy/${site.appVersion} ${site.appName}/${site.appVersion} CLI/${site.cliVersion}",
            "X-Requested-With" to "XMLHttpRequest",
            "X-Agent-Intent" to "craft",
            "X-Agent-Purpose" to "conversation",
            "X-IDE-Name" to "WorkBuddy",
            "X-IDE-Version" to site.appVersion,
            "Accept" to "application/json",
            "Content-Type" to "application/json",
        )
        if (key) {
            headers["X-API-Key"] = a.str("key")
        } else {
            headers["X-Domain"] = domainOf(a)
        }
        val ent = a.str("enterpriseId")
        if (ent.isNotEmpty()) {
            headers["X-Enterprise-Id"] = ent
            headers["X-Tenant-Id"] = ent
        }
        headers.putAll(extra)
        return headers
    }

    // ---------------------------------------------------------------- models

    override suspend fun models(accountId: String?): List<ModelInfo> {
        val account = runCatching { currentAccount(accountId) }.getOrNull()
            ?: return fallbackModels()
        val key = account.str("accountId")
        catalogCache[key]?.let { (at, list) ->
            if (System.currentTimeMillis() - at < CATALOG_TTL_MS) return list
        }
        val list = try {
            fetchCatalog(account)
        } catch (e: Exception) {
            if (e is UpstreamException && e.status == 401) throw e
            fallbackModels()
        }
        if (list.isNotEmpty()) catalogCache[key] = System.currentTimeMillis() to list
        return list
    }

    private suspend fun fetchCatalog(a: JSONObject): List<ModelInfo> {
        val remote = !isKey(a) || Regex("^(ck_|pt_)").containsMatchIn(a.str("key"))
        if (!remote) return fallbackModels()
        val resp = Http.get("${endpoint(a.str("domain"))}/v3/config", signHeaders(a))
        if (!resp.ok) throw UpstreamException(resp.code, "模型目录读取失败 (HTTP ${resp.code})")
        val payload = parseJsonObject(resp.body)
        val data = payload?.objOrNull("data") ?: return emptyList()
        val modelsById = HashMap<String, JSONObject>()
        data.arrOrNull("models")?.objects()?.forEach { modelsById[it.str("id")] = it }
        val promotions = data.arrOrNull("modelPromotions")?.objects() ?: emptyList()
        val ordered = ArrayList<String>()
        data.arrOrNull("agents")?.objects()?.filter { it.str("name") == "cli" }?.forEach { agent ->
            agent.arrOrNull("models")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i, "")
                    if (id.isNotEmpty() && !ordered.contains(id)) ordered.add(id)
                }
            }
        }
        val out = ArrayList<ModelInfo>()
        val seen = HashSet<String>()
        for (mid in ordered) {
            val m = modelsById[mid] ?: JSONObject().put("id", mid).put("name", mid)
            seen.add(mid)
            out.add(toModelInfo(m, promotions))
        }
        // 企业自定义模型
        if (a.str("enterpriseId").isNotEmpty()) {
            val entResp = runCatching {
                Http.get(
                    "${endpoint(a.str("domain"))}/console/enterprises/${enc(a.str("enterpriseId").trim())}/config/models",
                    signHeaders(a),
                )
            }.getOrNull()
            if (entResp != null && entResp.ok) {
                val entData = parseJsonObject(entResp.body)?.optJSONArray("data")
                entData?.objects()?.forEach { m ->
                    val mid = m.str("id")
                    if (mid.startsWith("custom:") && seen.add(mid)) out.add(toModelInfo(m, promotions))
                }
            }
        }
        return out.ifEmpty { fallbackModels() }
    }

    private fun toModelInfo(m: JSONObject, promotions: List<JSONObject>): ModelInfo {
        val id = m.str("id")
        val displayName = m.str("name").ifEmpty { id }
        val context = m.longOrNull("maxInputTokens") ?: 0
        val output = m.longOrNull("maxOutputTokens") ?: 0
        var vision = m.optBoolean("supportsImages", false)
        if (id == "workbuddy-ai" && (id == "glm-5.3" || id == "glm-5.2")) vision = false
        val reasoning = m.objOrNull("reasoning")
        var efforts = reasoning?.arrOrNull("supportedEfforts")?.let { arr ->
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotEmpty() }
        } ?: emptyList()
        if (efforts.isEmpty() && m.optBoolean("supportsReasoning", false)) {
            val base = listOf("low", "high", "max") + listOfNotNull(reasoning?.str("effort")?.takeIf { it.isNotEmpty() })
            efforts = listOf("low", "medium", "high", "xhigh", "max").filter { it in base }
        }
        val defaultEffort = reasoning?.str("defaultEffort")?.takeIf { it.isNotEmpty() } ?: reasoning?.str("effort")?.takeIf { it.isNotEmpty() }
        val baseRate = parseCredits(m.opt("credits"))
        var rate = baseRate
        var rateWas: Double? = null
        // 折扣促销
        for (p in promotions) {
            if (p.str("kind") != "discount") continue
            val ids = p.arrOrNull("modelIds") ?: continue
            var hit = false
            for (i in 0 until ids.length()) if (ids.optString(i) == id) hit = true
            if (!hit || p.optBoolean("enabled", true) == false) continue
            val discount = p.objOrNull("discount") ?: continue
            val discounted = parseCredits(discount.opt("discountedCredits"))
            val factor = discount.doubleOrNull("factor")
            val candidate = discounted ?: if (factor != null && baseRate != null) factor * baseRate else null
            if (candidate != null && (rate == null || candidate < rate!!)) {
                if (baseRate != null && candidate < baseRate) rateWas = baseRate
                rate = candidate
            }
        }
        return ModelInfo(
            id = id,
            name = displayName,
            contextWindow = context,
            maxOutput = output,
            vision = vision,
            reasoning = efforts.isNotEmpty() || m.optBoolean("supportsReasoning", false),
            tools = true,
            rate = rate,
            rateWas = rateWas,
            free = rate == 0.0,
            efforts = efforts,
            defaultEffort = defaultEffort?.takeIf { it in efforts },
        )
    }

    private fun parseCredits(v: Any?): Double? {
        if (v == null || v == JSONObject.NULL) return null
        if (v is Number) return v.toDouble().takeIf { it.isFinite() && it >= 0 }
        if (v !is String) return null
        var s = v.trim().lowercase()
        s = s.removeSuffix(" credits").removeSuffix(" credit").trim()
        s = s.removePrefix("x").removeSuffix("x").trim()
        val n = s.toDoubleOrNull() ?: return null
        return if (n.isFinite() && n >= 0) n else null
    }

    private fun fallbackModels(): List<ModelInfo> {
        val src = if (id == "workbuddy") FALLBACK_CN else FALLBACK_AI
        return src.map { m ->
            ModelInfo(
                id = m.id,
                name = m.name,
                contextWindow = m.context,
                maxOutput = m.output,
                vision = true,
                reasoning = m.efforts.isNotEmpty(),
                tools = true,
                efforts = m.efforts,
                defaultEffort = null,
            )
        }
    }

    // ---------------------------------------------------------------- usage

    override suspend fun usage(accountId: String): UsageInfo? {
        return try {
            val a = currentAccount(accountId)
            if (isKey(a)) return null
            val resp = meter(a, "/billing/meter/get-user-resource-summary", mapOf("Accept-Language" to site.acceptLanguage))
            val data = resp ?: return null
            val windows = ArrayList<UsageWindow>()
            // 与上游 kindsOf/usageOf 一致：CreditGroups 优先，其次 Packages 按 PackageCode 分类
            val planCodes = setOf("002", "005", "003", "023", "026", "027", "043", "035", "039", "040")
            fun isPlanCode(code: String): Boolean = code in planCodes || (id == "workbuddy" && code == "008")
            var planTotal = 0.0; var planUsed = 0.0
            var extraTotal = 0.0; var extraUsed = 0.0
            var prepaidLeft = 0.0; var prepaidBags = 0
            val groups = data.arrOrNull("CreditGroups")?.objects()?.filter {
                it.has("CycleTotalCapacity") && it.strOrNull("CycleTotalCapacity") != ""
            } ?: emptyList()
            for (g in groups) {
                val total = g.doubleOrNull("CycleTotalCapacity") ?: continue
                val used = g.doubleOrNull("CycleUsedCapacity") ?: 0.0
                if (g.str("Kind") == "plan_base") { planTotal += total; planUsed += used }
                else { extraTotal += total; extraUsed += used }
            }
            if (groups.isEmpty()) {
                data.arrOrNull("Packages")?.objects()?.forEach { p ->
                    if (p.has("CycleTotalCapacity") && p.strOrNull("CycleTotalCapacity") != "") {
                        val total = p.doubleOrNull("CycleTotalCapacity") ?: return@forEach
                        val used = p.doubleOrNull("CycleUsedCapacity") ?: 0.0
                        val code = p.str("PackageCode").removePrefix("TCACA_code_").substringBefore('_')
                        if (isPlanCode(code)) { planTotal += total; planUsed += used }
                        else { extraTotal += total; extraUsed += used }
                    } else if (p.has("CycleRemainCapacity") && p.strOrNull("CycleRemainCapacity") != "") {
                        prepaidLeft += p.doubleOrNull("CycleRemainCapacity") ?: 0.0
                        prepaidBags++
                    }
                }
            } else {
                data.arrOrNull("Packages")?.objects()?.forEach { p ->
                    if (!(p.has("CycleTotalCapacity") && p.strOrNull("CycleTotalCapacity") != "") &&
                        p.has("CycleRemainCapacity") && p.strOrNull("CycleRemainCapacity") != "") {
                        prepaidLeft += p.doubleOrNull("CycleRemainCapacity") ?: 0.0
                        prepaidBags++
                    }
                }
            }
            fun win(name: String, used: Double, total: Double, aside: Boolean = false) = UsageWindow(
                name = name,
                usedPercent = if (total > 0) used * 100 / total else null,
                display = "${fmtNum(used)} / ${fmtNum(total)}",
                amount = used,
                limit = total,
                aside = aside,
            )
            if (planTotal > 0 && extraTotal > 0) {
                val credits = win("Credits", planUsed, planTotal, aside = true)
                val extra = win("Extra credits", extraUsed, extraTotal, aside = true)
                windows.add(credits)
                windows.add(extra)
                windows.add(win("Total credits", planUsed + extraUsed, planTotal + extraTotal))
            } else if (planTotal + extraTotal > 0) {
                windows.add(win("Credits", planUsed + extraUsed, planTotal + extraTotal))
            }
            if (prepaidBags > 0 && (planTotal + extraTotal == 0.0 || prepaidLeft > 0)) {
                windows.add(UsageWindow(name = "Prepaid credits", display = "${fmtNum(prepaidLeft)} credits", amount = null, limit = null))
            }
            // 企业用量回退
            if (windows.isEmpty()) {
                val ent = runCatching { meter(a, "/billing/meter/get-enterprise-user-usage") }.getOrNull()
                if (ent != null) {
                    val credit = ent.doubleOrNull("credit") ?: 0.0
                    val limit = ent.doubleOrNull("limitNum") ?: 0.0
                    if (limit > 0) windows.add(win("Credits", credit, limit))
                }
            }
            val plan = data.str("plan").ifEmpty {
                if (data.optBoolean("IsPaidUser", false)) "Pro" else "Free plan"
            }
            UsageInfo(plan = plan, windows = windows)
        } catch (_: Throwable) {
            null
        }
    }

    /** 每日签到：先查状态，未签到则领取。 */
    override suspend fun checkin(accountId: String): CheckinResult {
        val a = currentAccount(accountId)
        if (isKey(a)) return CheckinResult("ineligible", "API Key 账号不支持签到")
        val status = try {
            meter(a, "/v2/billing/meter/checkin-activity-status")
        } catch (e: Exception) {
            return CheckinResult("failed", e.message ?: "查询签到状态失败")
        } ?: return CheckinResult("failed", "签到状态返回为空")
        if (!status.optBoolean("active", false)) {
            return CheckinResult("inactive", "当前账号未开启签到活动")
        }
        val checked = status.opt("today_checked_in") ?: status.opt("todayCheckedIn")
        if (checked == true || checked?.toString() == "true") {
            val credit = (status.opt("today_credit") ?: status.opt("daily_credit"))?.toString()?.toLongOrNull() ?: 0
            return CheckinResult("done", "今日已签到", credit = credit)
        }
        // 领取，5xx/10000 重试两次
        var lastErr = ""
        for (attempt in 0..2) {
            try {
                val got = meter(a, "/v2/billing/meter/daily-checkin") ?: return CheckinResult("failed", "签到返回为空")
                val credit = got.opt("credit")?.toString()?.toLongOrNull() ?: 0
                val streak = got.opt("streak_days")?.toString()?.toLongOrNull() ?: 0
                val msg = got.str("message").ifEmpty { "签到成功" }
                return CheckinResult("claimed", msg, credit, streak)
            } catch (e: UpstreamException) {
                if (e.code?.toString() == "1001") return CheckinResult("done", "今日已签到")
                if (e.code?.toString() == "1002") return CheckinResult("ineligible", e.message ?: "不符合签到条件")
                if (e.code?.toString() == "1003") return CheckinResult("inactive", e.message ?: "签到未开启")
                lastErr = e.message ?: "签到失败"
                val transient = e.status >= 500 || e.code?.toString() == "10000"
                if (!transient || attempt == 2) break
                kotlinx.coroutines.delay(if (attempt == 0) 2000L else 4000L)
            }
        }
        return CheckinResult("failed", lastErr)
    }

    /** 调 meter 接口，返回 data 对象（HTTP 非 2xx 或业务 code 非 0 抛 UpstreamException）。 */
    private suspend fun meter(a: JSONObject, path: String, extraHeaders: Map<String, String> = emptyMap()): JSONObject? {
        val checkin = path == "/v2/billing/meter/checkin-activity-status" || path == "/v2/billing/meter/daily-checkin"
        val ua = if (checkin) checkinUserAgent() else "WorkBuddy/${site.appVersion}"
        val headers = mutableMapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json",
            "User-Agent" to ua,
            "Authorization" to "Bearer ${a.str("access")}",
            "X-User-Id" to a.str("uid"),
            "X-Domain" to domainOf(a),
            "X-Product" to "SaaS",
            "X-IDE-Type" to "WorkBuddy",
        )
        headers.putAll(extraHeaders)
        if (a.str("enterpriseId").isNotEmpty()) {
            headers["X-Enterprise-Id"] = a.str("enterpriseId")
            headers["X-Tenant-Id"] = a.str("enterpriseId")
        }
        val resp = Http.postJson("${endpoint(a.str("domain"))}$path", "{}", headers)
        val payload = parseJsonObject(resp.body)
        val code = payload?.opt("code")?.toString()
        if (!resp.ok) {
            val msg = (payload?.strOrNull("msg") ?: "").ifEmpty { (payload?.strOrNull("message") ?: "").ifEmpty { (payload?.objOrNull("error")?.strOrNull("message") ?: "").ifEmpty { "HTTP ${resp.code}" } } }
            throw UpstreamException(resp.code, msg, if (resp.code == 401) "authentication_error" else "api_error", payload?.opt("code"))
        }
        if (!code.isNullOrEmpty() && code != "0") {
            throw UpstreamException(400, (payload?.strOrNull("msg") ?: "").ifEmpty { "error $code" }, "api_error", payload?.opt("code"))
        }
        return payload?.objOrNull("data") ?: payload
    }

    private fun checkinUserAgent(): String {
        val e = if (id == "workbuddy") "WorkBuddy/${site.appVersion} Chrome/138.0.7204.251 Electron/37.10.3"
        else "WorkBuddyAI/${site.appVersion} workbuddy-ai/${site.appVersion} Chrome/138.0.7204.251 Electron/37.10.3"
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) $e Safari/537.36"
    }

    private fun fmtNum(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString() else "%.2f".format(v)

    // ---------------------------------------------------------------- chat

    override suspend fun chat(
        request: JSONObject,
        accountId: String?,
        onDelta: suspend (JSONObject) -> Unit,
    ): ChatOutcome {
        val account = currentAccount(accountId)
        val model = request.str("model")
        val messages = request.arrOrNull("messages")
            ?: throw UpstreamException(400, "messages must be an array", "invalid_request_error")
        val isAnthropic = id == "workbuddy" && model.startsWith("claude-", ignoreCase = true)
        val body = if (isAnthropic) toAnthropicBody(request, model) else prepareChatBody(request, model)
        body.put("model", model)
        body.put("stream", true)
        // 隐去 DeepSeek Harness 的名字（默认开启，可在插件选项里关闭）
        if (gatewaySettings.providerOption(id, DshNameHider.OPTION_KEY, true)) {
            DshNameHider.hide(body)
        }
        val extraHeaders = mutableMapOf<String, String>()
        if (isAnthropic) {
            extraHeaders["Accept"] = "application/json"
        } else {
            extraHeaders["X-Agent-Type"] = "main"
            extraHeaders["X-Agent-Runtime"] = "local-agent"
            extraHeaders["X-Stainless-Retry-Count"] = "0"
            extraHeaders["X-Stainless-Timeout"] = "1200"
            extraHeaders["X-Stainless-Lang"] = "js"
            extraHeaders["X-Stainless-Package-Version"] = "7.39.0"
            extraHeaders["X-Stainless-OS"] = "Android"
            extraHeaders["X-Stainless-Arch"] = "arm64"
            extraHeaders["X-Stainless-Runtime"] = "node"
            extraHeaders["X-Stainless-Runtime-Version"] = "v22.21.1"
            if (!model.startsWith("custom:") && !model.startsWith("custom-local:")) {
                extraHeaders["X-Private-Data"] = "true"
            } else {
                extraHeaders.remove("X-Agent-Intent")
            }
        }
        val url = if (isAnthropic) "${endpoint(account.str("domain"))}/v1/messages"
        else "${endpoint(account.str("domain"))}/v2/chat/completions"
        val headers = signHeaders(account, extraHeaders)
        val resp = Http.postJson(url, body.toString(), headers, Http.stream)
        if (!resp.ok) throw mapError(resp, model)
        return if (isAnthropic) {
            parseAnthropicStream(resp, model, onDelta)
        } else {
            parseChatStream(resp, model, onDelta)
        }
    }

    /** 将 OpenAI Chat 请求转换为 Anthropic Messages 请求（WorkBuddy 中国版 Claude 模型）。 */
    private fun toAnthropicBody(request: JSONObject, model: String): JSONObject {
        val body = JSONObject()
        val messages = JSONArray()
        val systemTexts = ArrayList<String>()
        request.arrOrNull("messages")?.objects()?.forEach { m ->
            val role = m.str("role")
            val content = m.opt("content")
            val text = when (content) {
                is String -> content
                is JSONArray -> (0 until content.length()).joinToString("") { i ->
                    val part = content.optJSONObject(i) ?: return@joinToString ""
                    when (part.str("type")) {
                        "text", "input_text" -> part.str("text")
                        else -> ""
                    }
                }
                else -> ""
            }
            when (role) {
                "system", "developer" -> if (text.isNotEmpty()) systemTexts.add(text)
                "assistant", "user" -> messages.put(JSONObject().put("role", role).put("content", text))
            }
        }
        if (systemTexts.isNotEmpty()) {
            body.put("system", JSONArray().put(JSONObject().put("type", "text").put("text", systemTexts.joinToString("\n"))))
        }
        body.put("messages", messages)
        val maxTokens = request.longOrNull("max_completion_tokens") ?: request.longOrNull("max_tokens")
        body.put("max_tokens", maxTokens?.takeIf { it > 0 } ?: 4096)
        request.optDouble("temperature")?.let { if (!it.isNaN()) body.put("temperature", it) }
        request.strOrNull("reasoning_effort")?.takeIf { it.isNotEmpty() }?.let { effort ->
            if (effort != "none" && effort != "off") {
                body.put("thinking", JSONObject().put("type", "adaptive"))
                body.put("output_config", JSONObject().put("effort", if (effort == "xhigh") "max" else effort))
            }
        }
        val tools = request.arrOrNull("tools")
        if (tools != null && tools.length() > 0) {
            val arr = JSONArray()
            for (i in 0 until tools.length()) {
                val t = tools.optJSONObject(i) ?: continue
                val f = t.objOrNull("function") ?: t
                val name = f.str("name")
                if (name.isEmpty()) continue
                arr.put(
                    JSONObject().put("name", name).put("description", f.str("description"))
                        .put("input_schema", f.objOrNull("parameters") ?: JSONObject().put("type", "object").put("properties", JSONObject()))
                )
            }
            if (arr.length() > 0) body.put("tools", arr)
        }
        return body
    }

    private fun prepareChatBody(request: JSONObject, model: String): JSONObject {
        val body = request.deepCopy()
        val messages = body.arrOrNull("messages")
        if (messages != null && messages.length() > 0) {
            for (i in 0 until messages.length()) {
                val msg = messages.optJSONObject(i) ?: continue
                val role = msg.str("role")
                if (role == "developer") msg.put("role", "system")
                if (role == "assistant") {
                    // 保留 reasoning，删除别名
                    val reasoning = msg.str("reasoning").ifEmpty {
                        msg.str("reasoning_content").ifEmpty {
                            msg.arrOrNull("reasoning_details")?.objects()?.mapNotNull { d ->
                                d.str("text").ifEmpty { d.str("summary").ifEmpty { null } }
                            }?.joinToString("") ?: ""
                        }
                    }
                    if (reasoning.isNotEmpty()) msg.put("reasoning", reasoning)
                    msg.remove("reasoning_content")
                    msg.remove("reasoning_details")
                }
                normalizeContent(msg)
            }
            if (messages.optJSONObject(0)?.str("role") != "system") {
                messages.put(0, JSONObject().put("role", "system").put("content", "You are a helpful assistant."))
            }
        }
        // max_completion_tokens -> max_tokens
        if (body.has("max_completion_tokens")) {
            if (!body.has("max_tokens")) body.put("max_tokens", body.opt("max_completion_tokens"))
            body.remove("max_completion_tokens")
        }
        // reasoning.effort -> reasoning_effort（仅当显式存在）
        val reasoningObj = body.objOrNull("reasoning")
        if (!body.has("reasoning_effort") && reasoningObj != null) {
            val effort = reasoningObj.str("effort")
            if (effort.isNotEmpty()) body.put("reasoning_effort", effort)
            body.remove("reasoning")
        }
        body.put("stream", true)
        body.put("stream_options", JSONObject().put("include_usage", true))
        return body
    }

    private fun normalizeContent(msg: JSONObject) {
        val content = msg.opt("content")
        if (content !is JSONArray) return
        val out = JSONArray()
        for (i in 0 until content.length()) {
            val part = content.opt(i)
            when (part) {
                is String -> out.put(JSONObject().put("type", "text").put("text", part))
                is JSONObject -> {
                    val type = part.str("type")
                    when (type) {
                        "text", "image_url" -> out.put(part)
                        "input_text", "output_text" -> out.put(JSONObject().put("type", "text").put("text", part.str("text")))
                        "input_image" -> {
                            val iu = part.opt("image_url")
                            when (iu) {
                                is String -> if (iu.isNotEmpty()) out.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", iu)))
                                is JSONObject -> out.put(JSONObject().put("type", "image_url").put("image_url", iu))
                                else -> {
                                    val url = part.str("url")
                                    if (url.isNotEmpty()) out.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", url)))
                                    else out.put(JSONObject().put("type", "text").put("text", "[attachment: image]"))
                                }
                            }
                        }
                        "file", "input_file", "document" -> out.put(JSONObject().put("type", "text").put("text", filePlaceholder(part)))
                        "input_audio", "audio" -> out.put(JSONObject().put("type", "text").put("text", "[attachment: audio]"))
                        else -> out.put(JSONObject().put("type", "text").put("text", "[unsupported content: ${type.ifEmpty { "unknown" }}]"))
                    }
                }
            }
        }
        if (out.length() > 0) msg.put("content", out)
    }

    private fun filePlaceholder(part: JSONObject): String {
        val f = part.objOrNull("file") ?: part
        val name = f.str("filename").ifEmpty { f.str("name") }.ifEmpty { part.str("filename") }.ifEmpty { part.str("title") }
        val mime = f.str("mime_type").ifEmpty { f.str("media_type") }.ifEmpty { part.str("mime_type") }
        val id = f.str("file_id").ifEmpty { part.str("file_id") }
        return buildString {
            append("[attachment:")
            if (name.isNotEmpty()) append(" $name")
            if (mime.isNotEmpty()) append(" ($mime)")
            if (id.isNotEmpty()) append(" file_id=$id")
            append("]")
        }
    }

    private suspend fun parseChatStream(resp: HttpResp, requestedModel: String, onDelta: suspend (JSONObject) -> Unit): ChatOutcome {
        val reader = SseReader(resp.body.byteInputStream())
        var prompt = 0L; var completion = 0L; var total = 0L; var cached = 0L; var reasoningTokens = 0L
        var finish = "stop"
        var first = true
        try {
            while (true) {
                val ev = reader.next() ?: break
                val data = ev.data.trim()
                if (data.isEmpty()) continue
                if (data == "[DONE]") break
                val obj = parseJsonObject(data) ?: continue
                obj.objOrNull("error")?.let { err ->
                    throw UpstreamException(502, err.str("message").ifEmpty { "upstream error" }, err.str("type").ifEmpty { "api_error" })
                }
                if (obj.has("model")) obj.put("model", requestedModel)
                obj.objOrNull("usage")?.let { u ->
                    prompt = u.longOrNull("prompt_tokens") ?: prompt
                    completion = u.longOrNull("completion_tokens") ?: completion
                    total = u.longOrNull("total_tokens")?.takeIf { it > 0 } ?: (prompt + completion)
                    cached = u.objOrNull("prompt_tokens_details")?.longOrNull("cached_tokens") ?: cached
                    reasoningTokens = u.objOrNull("completion_tokens_details")?.longOrNull("reasoning_tokens") ?: reasoningTokens
                }
                val choices = obj.arrOrNull("choices")
                if (choices != null && choices.length() > 0) {
                    val c0 = choices.optJSONObject(0)
                    c0?.strOrNull("finish_reason")?.takeIf { it.isNotEmpty() }?.let { finish = it }
                }
                if (first) { first = false }
                onDelta(obj)
            }
        } finally {
            reader.close()
        }
        return ChatOutcome(finish, prompt, completion, total, cached, reasoningTokens)
    }

    private suspend fun parseAnthropicStream(resp: HttpResp, requestedModel: String, onDelta: suspend (JSONObject) -> Unit): ChatOutcome {
        val reader = SseReader(resp.body.byteInputStream())
        var prompt = 0L; var completion = 0L; var cached = 0L; var cacheWrite = 0L
        var finish = "stop"
        val id = "chatcmpl-" + Crypto.hex(12)
        val created = System.currentTimeMillis() / 1000
        val blockTypes = HashMap<Int, String>()
        try {
            while (true) {
                val ev = reader.next() ?: break
                val data = ev.data.trim()
                if (data.isEmpty()) continue
                if (data == "[DONE]") break
                val obj = parseJsonObject(data) ?: continue
                val type = obj.str("type").ifEmpty { ev.event }
                when (type) {
                    "message_start" -> {
                        val usage = obj.objOrNull("message")?.objOrNull("usage")
                        prompt = usage?.longOrNull("input_tokens") ?: prompt
                        cached = usage?.longOrNull("cache_read_input_tokens") ?: cached
                        cacheWrite = usage?.longOrNull("cache_creation_input_tokens") ?: cacheWrite
                    }
                    "content_block_start" -> {
                        val idx = obj.optInt("index", 0)
                        val block = obj.objOrNull("content_block") ?: JSONObject()
                        val btype = block.str("type")
                        blockTypes[idx] = btype
                        if (btype == "tool_use") {
                            val delta = JSONObject().put("tool_calls", JSONArray().put(
                                JSONObject().put("index", idx)
                                    .put("id", block.str("id"))
                                    .put("type", "function")
                                    .put("function", JSONObject().put("name", block.str("name")).put("arguments", ""))
                            ))
                            onDelta(chunk(id, created, requestedModel, delta))
                        }
                    }
                    "content_block_delta" -> {
                        val idx = obj.optInt("index", 0)
                        val deltaObj = obj.objOrNull("delta") ?: JSONObject()
                        when (deltaObj.str("type")) {
                            "text_delta" -> {
                                val t = deltaObj.str("text")
                                if (t.isNotEmpty()) onDelta(chunk(id, created, requestedModel, JSONObject().put("content", t)))
                            }
                            "thinking_delta" -> {
                                val t = deltaObj.str("thinking")
                                if (t.isNotEmpty()) onDelta(chunk(id, created, requestedModel, JSONObject().put("reasoning_content", t)))
                            }
                            "input_json_delta" -> {
                                val pj = deltaObj.str("partial_json")
                                if (pj.isNotEmpty()) {
                                    val delta = JSONObject().put("tool_calls", JSONArray().put(
                                        JSONObject().put("index", idx)
                                            .put("function", JSONObject().put("arguments", pj))
                                    ))
                                    onDelta(chunk(id, created, requestedModel, delta))
                                }
                            }
                        }
                    }
                    "message_delta" -> {
                        val deltaObj = obj.objOrNull("delta")
                        deltaObj?.strOrNull("stop_reason")?.takeIf { it.isNotEmpty() }?.let {
                            finish = when (it) {
                                "end_turn", "stop_sequence" -> "stop"
                                "max_tokens" -> "length"
                                "tool_use" -> "tool_calls"
                                else -> it
                            }
                        }
                        val usage = obj.objOrNull("usage")
                        completion = usage?.longOrNull("output_tokens") ?: completion
                    }
                    "error" -> {
                        val err = obj.objOrNull("error")
                        throw UpstreamException(502, err?.str("message")?.ifEmpty { "upstream error" } ?: "upstream error", "api_error")
                    }
                }
            }
        } finally {
            reader.close()
        }
        onDelta(
            JSONObject().put("id", id).put("object", "chat.completion.chunk").put("created", created)
                .put("model", requestedModel)
                .put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject()).put("finish_reason", finish)))
                .put("usage", JSONObject().put("prompt_tokens", prompt).put("completion_tokens", completion)
                    .put("total_tokens", prompt + completion)
                    .put("prompt_tokens_details", JSONObject().put("cached_tokens", cached))
                    .put("cache_write_tokens", cacheWrite))
        )
        return ChatOutcome(finish, prompt, completion, prompt + completion, cached)
    }

    private fun chunk(id: String, created: Long, model: String, delta: JSONObject): JSONObject =
        JSONObject().put("id", id).put("object", "chat.completion.chunk").put("created", created)
            .put("model", model)
            .put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", delta).put("finish_reason", JSONObject.NULL)))

    private fun mapError(resp: HttpResp, model: String): UpstreamException {
        val payload = parseJsonObject(resp.body)
        val err = payload?.objOrNull("error")
        val code = err?.opt("code") ?: payload?.opt("code")
        val msg = err?.str("message")?.takeIf { it.isNotEmpty() }
            ?: payload?.str("msg")?.takeIf { it.isNotEmpty() }
            ?: resp.body.take(300).ifEmpty { "HTTP ${resp.code}" }
        return when {
            resp.code == 401 -> UpstreamException(401, "WorkBuddy 登录已过期：$msg", "authentication_error")
            resp.code == 429 || code?.toString() == "14018" -> UpstreamException(429, msg, "rate_limit_error", code)
            code?.toString() == "11128" -> UpstreamException(403, msg, "permission_error", code)
            else -> UpstreamException(resp.code.coerceAtLeast(400), msg, "api_error", code)
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun callData(resp: HttpResp): JSONObject? {
        val payload = parseJsonObject(resp.body) ?: return null
        val code = payload.opt("code")
        if (resp.ok) {
            if (code != null && code != JSONObject.NULL && code.toString() != "0") return null
            return payload.objOrNull("data")
        }
        return null
    }

    private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
}
