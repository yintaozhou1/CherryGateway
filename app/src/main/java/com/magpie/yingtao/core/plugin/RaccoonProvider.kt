package com.magpie.yingtao.core.plugin

import com.magpie.yingtao.core.net.Http
import com.magpie.yingtao.core.net.HttpResp
import com.magpie.yingtao.core.store.AccountStore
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 商汤小浣熊（Raccoon）上游提供方，从 @magpie-community/opencode-raccoon-auth 0.1.37 原生移植。
 */
class RaccoonProvider : UpstreamProvider {
    override val id = "raccoon"
    override val name = "商汤小浣熊"
    override val version = "0.1.37"
    override val iconRes: Int = com.magpie.yingtao.R.drawable.ic_provider_raccoon
    override val description =
        "商汤小浣熊（xiaohuanxiong.com）模型目录、积分余额与每日签到，支持浏览器登录、回调/Token 与手机号密码登录。"

    override val loginMethods = listOf(
        LoginMethod("browser", "浏览器授权登录", "在应用内 WebView 完成小浣熊授权，自动返回", LoginKind.BROWSER),
        LoginMethod("token", "Token / 回调链接", "粘贴 access_token、JSON 或 office-raccoon://auth/callback 链接", LoginKind.TOKEN, needsInput = true, inputHint = "粘贴 Token 或回调链接"),
        LoginMethod("password", "手机号 + 密码", "手机号与密码登录（不保存密码，无 refresh token）", LoginKind.PASSWORD, needsInput = true, inputHint = "手机号|密码"),
    )

    private val mainOrigin get() = SITE
    private val authBase get() = "$mainOrigin/api/web/auth/v1"
    private val llmBase get() = "$mainOrigin/api/web/llm/v2"

    private val refreshMutex = Mutex()
    private val refreshing = ConcurrentHashMap<String, Any>()

    private data class CachedCatalog(val at: Long, val models: List<ModelInfo>)
    @Volatile private var catalogCache: CachedCatalog? = null

    companion object {
        private const val SITE = "https://www.xiaohuanxiong.com"
        private const val EARLY_MS = 60_000L
        private const val CATALOG_TTL_MS = 10 * 60_000L
        private const val RESTRICTED_CODE = 200109
        private const val RESTRICTED_REST_S = 3 * 3600
        private const val PASSWORD_KEY = "senseraccoon2023"
        private val FLASH_68 = setOf("sn-sensenova-6-8-flash-lite", "sn-sensenova-6-8-flash", "sn-sensenova-6-8-flash-p")
        private val NATION_CODES = listOf("+852", "+853", "+86", "+81")
    }

    // ---------------------------------------------------------------- accounts

    override fun accounts(): List<AccountInfo> = AccountStore.list(id).map { a ->
        AccountInfo(
            providerId = id,
            accountId = a.str("accountId"),
            displayName = a.str("cardName").ifEmpty { a.str("accountId") },
            uid = a.str("uid"),
            loginType = if (a.str("source") == "desktop") "desktop" else "oauth",
            detail = if (a.str("refresh").isNotEmpty()) "支持自动续期" else "仅 access token",
            expiresAt = a.optLong("expires", 0),
        )
    }

    override suspend fun logout(accountId: String) {
        AccountStore.remove(id, accountId)
    }

    private fun defaultAccount(): JSONObject? =
        AccountStore.list(id).firstOrNull { it.str("access").isNotEmpty() }

    // ---------------------------------------------------------------- login

    fun buildAuthorizeUrl(state: String, redirect: String): String {
        val q = "login_source=desktop&appname=" + java.net.URLEncoder.encode("办公小浣熊客户端", "UTF-8") +
            "&state=$state&desktop_callback=loopback&redirect=" + java.net.URLEncoder.encode(redirect, "UTF-8")
        return "$mainOrigin/code/authorize?$q"
    }

    fun newState(): String = Crypto.hex(32)

    /** 用回调中的 code 换取 token，并返回账号 JSON（未保存）。 */
    suspend fun exchangeCode(code: String): JSONObject {
        val resp = Http.postJson(
            "$authBase/login_with_authorization_code",
            JSONObject().put("authorization_code", code).toString(),
            mapOf("Accept" to "application/json"),
        )
        val payload = parseJsonObject(resp.body) ?: JSONObject()
        if (payload.opt("code") == 200035) {
            throw UpstreamException(400, "授权码已失效，请重新发起网页登录", "invalid_request_error")
        }
        val data = payload.objOrNull("data") ?: JSONObject()
        val access = Jwt.stripBearer(data.str("access_token"))
        val refresh = Jwt.stripBearer(data.str("refresh_token"))
        if (!resp.ok || access.isEmpty() || refresh.isEmpty()) {
            throw UpstreamException(resp.code, vendorError(payload, "换取凭证失败 (HTTP ${resp.code})"), "authentication_error")
        }
        return buildAccount(access, refresh)
    }

    /** 手动输入回调链接 / JSON / 裸 token。返回账号 JSON（未保存）。 */
    suspend fun parseManualInput(raw: String): JSONObject {
        val text = raw.trim()
        if (text.isEmpty()) throw UpstreamException(400, "请输入回调链接或 Token", "invalid_request_error")
        if (text.startsWith("{")) {
            val obj = parseJsonObject(text)
                ?: throw UpstreamException(400, "无效的 JSON", "invalid_request_error")
            val access = Jwt.stripBearer(obj.strOrNull("access_token") ?: obj.strOrNull("accessToken"))
            val refresh = Jwt.stripBearer(obj.strOrNull("refresh_token") ?: obj.strOrNull("refreshToken"))
            if (access.isEmpty()) throw UpstreamException(400, "JSON 中缺少 access_token", "invalid_request_error")
            return buildAccount(access, refresh)
        }
        if (text.split(".").size == 3 && !text.contains("://")) {
            return buildAccount(Jwt.stripBearer(text), "")
        }
        val uri = try { java.net.URI(text) } catch (_: Throwable) {
            throw UpstreamException(400, "无效的回调链接或 Token 格式", "invalid_request_error")
        }
        val params = parseQuery(uri.rawQuery)
        val code = params["code"]?.trim().orEmpty()
        if (code.isEmpty()) throw UpstreamException(400, "回调链接中缺少授权码 code", "invalid_request_error")
        return exchangeCode(code)
    }

    /** 手机号 + 密码登录。raw 形如 "13800138000|password"。 */
    suspend fun passwordLogin(raw: String): JSONObject {
        val idx = raw.indexOf('|')
        if (idx <= 0) throw UpstreamException(400, "请输入 手机号|密码", "invalid_request_error")
        val phoneRaw = raw.substring(0, idx)
        val password = raw.substring(idx + 1)
        val (nation, phone) = splitPhone(phoneRaw)
        if (password.isEmpty()) throw UpstreamException(400, "密码不能为空", "invalid_request_error")
        val body = JSONObject()
            .put("nation_code", nation)
            .put("phone", Crypto.aesCfbEncrypt(phone, PASSWORD_KEY))
            .put("password", Crypto.aesCfbEncrypt(password, PASSWORD_KEY))
        val resp = Http.postJson(
            "$mainOrigin/api/iam/v1/auth/login/password/phone",
            body.toString(),
            mapOf(
                "Accept" to "application/json",
                "Origin" to mainOrigin,
                "Referer" to "$mainOrigin/login",
            ),
        )
        val payload = parseJsonObject(resp.body) ?: JSONObject()
        val data = payload.objOrNull("data") ?: JSONObject()
        val access = Jwt.stripBearer(data.str("access_token"))
        if (!resp.ok || access.isEmpty()) {
            throw UpstreamException(resp.code, vendorError(payload, "手机号密码登录失败 (HTTP ${resp.code})"), "authentication_error")
        }
        return buildAccount(access, Jwt.stripBearer(data.str("refresh_token")))
    }

    private fun splitPhone(raw: String): Pair<String, String> {
        val text = raw.trim().replace(Regex("[\\s-]"), "")
        if (!text.startsWith("+")) {
            if (!text.matches(Regex("^\\d{6,15}$"))) throw UpstreamException(400, "手机号格式不正确", "invalid_request_error")
            return "+86" to text
        }
        for (code in NATION_CODES) {
            if (text.startsWith(code)) {
                val phone = text.substring(code.length)
                if (!phone.matches(Regex("^\\d{6,15}$"))) throw UpstreamException(400, "手机号格式不正确", "invalid_request_error")
                return code to phone
            }
        }
        throw UpstreamException(400, "商汤小浣熊的密码登录只支持 ${NATION_CODES.joinToString(" / ")}，不支持 $text", "invalid_request_error")
    }

    override fun saveAccount(account: JSONObject) {
        AccountStore.save(id, account)
    }

    private suspend fun buildAccount(access: String, refresh: String): JSONObject {
        val claims = Jwt.claims(access)
        val uid = extractUid(claims)
        val name = claims?.str("name")?.trim().orEmpty()
        val expires = Jwt.expiryMs(access)
        val phone = maskPhone(accountPhoneOf(access))
        val accountId = name.ifEmpty { if (uid.isNotEmpty()) "Raccoon-$uid" else name.orEmpty().ifEmpty { "商汤小浣熊" } }
        return JSONObject()
            .put("access", access)
            .put("refresh", refresh)
            .put("expires", expires)
            .put("uid", uid)
            .put("name", name)
            .put("accountId", accountId)
            .apply {
                if (phone.isNotEmpty()) {
                    put("phone", phone)
                    put("cardName", phone)
                }
            }
    }

    private fun extractUid(claims: JSONObject?): String {
        if (claims == null) return ""
        for (k in listOf("sid", "iss")) {
            val dec = Jwt.hexToDecimal(claims.strOrNull(k))
            if (dec.isNotEmpty()) return dec
        }
        for (k in listOf("sub", "id", "user_id")) {
            val s = claims.strOrNull(k)?.trim().orEmpty()
            if (s.isNotEmpty()) return s
        }
        return ""
    }

    private fun maskPhone(raw: String): String {
        var digits = raw.replace(Regex("\\D"), "")
        if (digits.startsWith("0086") && digits.length - 4 >= 7) digits = digits.substring(4)
        else if (digits.startsWith("86") && digits.length - 2 >= 7) digits = digits.substring(2)
        if (digits.length < 11) return ""
        return "${digits.substring(0, 3)}****${digits.substring(digits.length - 4)}"
    }

    private suspend fun accountPhoneOf(access: String): String {
        val token = Jwt.stripBearer(access)
        if (token.isEmpty()) return ""
        return try {
            val resp = Http.get(
                "$mainOrigin/api/web/auth/v1/user_info",
                mapOf("Accept" to "application/json", "Authorization" to "Bearer $token"),
            )
            if (!resp.ok) "" else parseJsonObject(resp.body)?.objOrNull("data")?.str("phone") ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    // ---------------------------------------------------------------- refresh

    private fun isStale(a: JSONObject, margin: Long = EARLY_MS): Boolean {
        val exp = a.optLong("expires", 0).takeIf { it > 0 } ?: Jwt.expiryMs(a.str("access"))
        return exp > 0 && System.currentTimeMillis() >= exp - margin
    }

    /** 返回可用的账号（必要时单飞刷新并写回）。 */
    private suspend fun currentAccount(accountId: String?): JSONObject {
        val stored = (accountId?.let { AccountStore.get(id, it) } ?: defaultAccount())
            ?: throw UpstreamException(401, "未登录商汤小浣熊", "authentication_error")
        if (stored.str("source") == "desktop") {
            if (!isStale(stored, EARLY_MS)) return stored
            throw UpstreamException(401, "商汤小浣熊桌面端登录态已过期，请重新登录", "authentication_error")
        }
        val refresh = stored.str("refresh")
        if (refresh.isEmpty()) {
            if (stored.str("access").isNotEmpty() && !isStale(stored, 0)) return stored
            throw UpstreamException(401, "登录态已过期且无 refresh_token，请重新登录", "authentication_error")
        }
        if (!isStale(stored, EARLY_MS)) return stored
        return refreshMutex.withLock {
            val latest = AccountStore.get(id, stored.str("accountId")) ?: stored
            if (!isStale(latest, EARLY_MS)) return@withLock latest
            val next = doRefresh(latest.str("refresh"))
            val merged = latest.deepCopy()
            merged.put("access", next.str("access"))
            if (next.str("refresh").isNotEmpty()) merged.put("refresh", next.str("refresh"))
            merged.put("expires", next.optLong("expires", 0))
            if (next.str("uid").isNotEmpty()) merged.put("uid", next.str("uid"))
            if (next.str("name").isNotEmpty()) merged.put("name", next.str("name"))
            AccountStore.save(id, merged)
            merged
        }
    }

    private suspend fun doRefresh(refreshToken: String): JSONObject {
        val resp = Http.postJson(
            "$authBase/refresh",
            JSONObject().put("refresh_token", refreshToken).toString(),
            mapOf("Accept" to "application/json"),
        )
        val payload = parseJsonObject(resp.body) ?: JSONObject()
        if (!resp.ok) {
            val msg = vendorError(payload, "HTTP ${resp.code}")
            throw UpstreamException(if (resp.code in 400..499) 401 else 502, "商汤小浣熊刷新 Token 失败: $msg", "authentication_error")
        }
        val data = payload.objOrNull("data") ?: JSONObject()
        val access = Jwt.stripBearer(data.str("access_token"))
        if (access.isEmpty()) {
            throw UpstreamException(401, "商汤小浣熊刷新 Token 失败: 未返回新 Token", "authentication_error")
        }
        val newRefresh = Jwt.stripBearer(data.str("refresh_token")).ifEmpty { refreshToken }
        val claims = Jwt.claims(access)
        return JSONObject()
            .put("access", access)
            .put("refresh", newRefresh)
            .put("expires", Jwt.expiryMs(access))
            .put("uid", extractUid(claims))
            .put("name", claims?.str("name")?.trim().orEmpty())
    }

    // ---------------------------------------------------------------- models

    override suspend fun models(accountId: String?): List<ModelInfo> {
        val now = System.currentTimeMillis()
        catalogCache?.let {
            if (now - it.at < CATALOG_TTL_MS) return it.models
        }
        return try {
            val account = runCatching { currentAccount(accountId) }.getOrNull()
            val headers = mutableMapOf("Accept" to "application/json")
            account?.str("access")?.takeIf { it.isNotEmpty() }?.let {
                headers["Authorization"] = "Bearer ${Jwt.stripBearer(it)}"
            }
            val resp = Http.get("$llmBase/model_catalog", headers)
            if (!resp.ok) throw UpstreamException(resp.code, "HTTP ${resp.code}")
            val payload = parseJsonObject(resp.body) ?: throw UpstreamException(502, "invalid catalog")
            val list = parseCatalog(payload)
            if (list.isEmpty()) throw UpstreamException(502, "empty catalog")
            catalogCache = CachedCatalog(now, list)
            list
        } catch (e: Exception) {
            if (e is UpstreamException && e.status == 401) throw e
            fallbackModels()
        }
    }

    private fun parseCatalog(payload: JSONObject): List<ModelInfo> {
        val root = payload.objOrNull("data") ?: payload
        val out = ArrayList<ModelInfo>()
        val seen = HashSet<String>()
        val categories = root.arrOrNull("categories")
        if (categories != null) {
            for (ci in 0 until categories.length()) {
                val cat = categories.optJSONObject(ci) ?: continue
                val models = cat.arrOrNull("models") ?: continue
                for (m in models.objects()) {
                    val id = (m.strOrNull("name") ?: m.strOrNull("model_name") ?: "").trim()
                    if (id.isEmpty() || !seen.add(id)) continue
                    val description = m.str("description").trim()
                    val displayName = m.str("display_name").trim()
                        .ifEmpty { if (description.isNotEmpty() && description.length <= 64) description else id }
                    val tags = m.arrOrNull("tags")?.let { arr ->
                        (0 until arr.length()).map { arr.opt(it)?.toString()?.trim()?.lowercase().orEmpty() }
                    } ?: emptyList()
                    val vision = tags.any { it == "vision" || it == "image" || it == "image-understanding" }
                    val params = m.objOrNull("params")
                    val context = firstPositive(m, params, listOf("context_window", "contextWindow")) ?: 200_000L
                    val output = firstPositive(m, params, listOf("max_tokens", "maxTokens")) ?: 64_000L
                    val baseRate = numOf(m.opt("billing_multiplier"))
                    val effRate = numOf(m.opt("billing_effective_multiplier"))
                    val rate = effRate ?: baseRate
                    val rateWas = if (baseRate != null && effRate != null && effRate < baseRate) baseRate else null
                    val rawThinking = params?.opt("raccoon_thinking")
                    val thinkingObj = rawThinking as? JSONObject
                    val levels = thinkingObj?.arrOrNull("display_levels")?.let { arr ->
                        arr.objects().mapNotNull { lv ->
                            val v = (lv.opt("value") ?: lv.opt("level"))?.toString()?.trim()
                            if (v.isNullOrEmpty()) null else ThinkingLevel(v, lv.optString("label", "").trim())
                        }
                    } ?: emptyList()
                    val canDisable = thinkingObj?.optBoolean("can_disable", false) == true
                    val supported = if (thinkingObj != null) thinkingObj.optBoolean("supported", false) else true
                    out.add(
                        ModelInfo(
                            id = id,
                            name = displayName,
                            contextWindow = context,
                            maxOutput = output,
                            vision = vision,
                            reasoning = supported,
                            tools = true,
                            rate = rate,
                            rateWas = rateWas,
                            free = rate == 0.0,
                            efforts = levels.map { it.value },
                            extra = buildMap {
                                put("levels", JSONArray().apply {
                                    levels.forEach { put(JSONObject().put("value", it.value).put("label", it.label)) }
                                }.toString())
                                put("canDisable", canDisable.toString())
                                put("defaultLevel", thinkingObj?.str("default_level")?.trim().orEmpty())
                            },
                        )
                    )
                }
            }
        }
        if (!seen.contains("raccoon-chat-ml-5-5")) {
            out.add(ModelInfo(id = "raccoon-chat-ml-5-5", name = "Raccoon Chat (默认)", contextWindow = 180_000, maxOutput = 80_000, reasoning = true, rate = 1.0))
        }
        return out
    }

    private data class ThinkingLevel(val value: String, val label: String)

    private fun firstPositive(obj: JSONObject, params: JSONObject?, keys: List<String>): Long? {
        for (k in keys) {
            val v = obj.opt(k)
            if (v != null && v != JSONObject.NULL) {
                val n = numOf(v)
                return if (n != null && n > 0) n.toLong() else null
            }
        }
        if (params != null) {
            for (k in keys) {
                val v = params.opt(k)
                if (v != null && v != JSONObject.NULL) {
                    val n = numOf(v)
                    return if (n != null && n > 0) n.toLong() else null
                }
            }
        }
        return null
    }

    private fun numOf(v: Any?): Double? {
        if (v == null || v == JSONObject.NULL) return null
        val n = when (v) {
            is Number -> v.toDouble()
            is String -> if (v.trim().isEmpty()) null else v.trim().toDoubleOrNull()
            else -> null
        } ?: return null
        return if (n.isFinite() && n >= 0) n else null
    }

    private fun fallbackModels(): List<ModelInfo> = listOf(
        ModelInfo("raccoon-8c4485", "Raccoon-Work", 1_000_000, 100_000, true, true, rate = 1.0),
        ModelInfo("raccoon-19b265", "Raccoon-Work-260817-A", 1_000_000, 100_000, false, true, rate = 1.0),
        ModelInfo("raccoon-405a1c", "Raccoon-Work-260817-B", 1_000_000, 100_000, false, false, rate = 1.0),
        ModelInfo("sn-sensenova-6-8-flash", "SenseNova-6.8-Flash", 256_000, 63_999, true, true, rate = 0.0, rateWas = 0.5, free = true),
        ModelInfo("sn-sensenova-6-8-flash-lite", "SenseNova-6.8-Flash-Lite", 256_000, 63_999, true, true, rate = 0.0, rateWas = 0.5, free = true),
        ModelInfo("sn-glm-5-3", "GLM-5-3", 1_000_000, 100_000, true, true, rate = 0.75),
        ModelInfo("sn-kimi-k3", "Kimi-K3", 1_000_000, 100_000, true, true, rate = 1.0),
        ModelInfo("sn-glm-5-3-flash", "GLM-5-3-Flash", 1_000_000, 100_000, false, true, rate = 0.2),
        ModelInfo("sn-deepseek-v4-1-flash", "DeepSeek-V4.1-Flash", 1_000_000, 100_000, false, true, rate = 0.25),
        ModelInfo("raccoon-chat-ml-5-5", "Raccoon Chat (默认)", 180_000, 80_000, false, true, rate = 1.0),
    )

    // ---------------------------------------------------------------- usage

    override suspend fun usage(accountId: String): UsageInfo? {
        return try {
            val a = currentAccount(accountId)
            val token = a.str("access")
            val headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer ${Jwt.stripBearer(token)}")
            var balance = ""
            val balanceResp = Http.get("$mainOrigin/api/web/points/v1/balance", headers)
            if (balanceResp.ok) {
                val data = apiData(balanceResp.body)
                val avail = data?.longOrNull("available_points")
                if (avail != null) balance = "$avail 积分"
            }
            if (balance.isEmpty()) {
                val infoResp = Http.get("$mainOrigin/api/web/office/v3/setting_info", headers)
                if (infoResp.ok) {
                    val avail = apiData(infoResp.body)?.longOrNull("available_points")
                    if (avail != null) balance = "$avail 积分"
                }
            }
            var plan = ""
            val entResp = Http.get("$mainOrigin/api/web/auth/v1/entitlement_info", headers)
            if (entResp.ok) {
                val ent = apiData(entResp.body)
                val office = ent?.objOrNull("office") ?: ent?.objOrNull("code")
                val pro = office?.optBoolean("pro_enable", false) == true
                val planType = office?.objOrNull("active_plan")?.str("type").orEmpty().ifEmpty { office?.str("plan_type").orEmpty() }
                plan = if (pro) planType.ifEmpty { "Pro" } else "Free"
            }
            UsageInfo(plan = plan, balance = balance, windows = windowsFor(token, balance))
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun windowsFor(token: String, balance: String): List<UsageWindow> {
        return try {
            val headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer ${Jwt.stripBearer(token)}")
            var avail = 0.0
            var daily: Double? = null
            val balanceResp = Http.get("$mainOrigin/api/web/points/v1/balance", headers)
            if (balanceResp.ok) {
                val data = apiData(balanceResp.body)
                avail = data?.doubleOrNull("available_points") ?: 0.0
                daily = data?.doubleOrNull("daily_points")
            }
            if (avail == 0.0 && daily == null) {
                val infoResp = Http.get("$mainOrigin/api/web/office/v3/setting_info", headers)
                if (infoResp.ok) avail = apiData(infoResp.body)?.doubleOrNull("available_points") ?: 0.0
            }
            val out = ArrayList<UsageWindow>()
            if (daily != null && daily > 0) {
                val limit = maxOf(2100.0, daily)
                val used = (limit - daily).coerceAtLeast(0.0)
                out.add(
                    UsageWindow(
                        name = "Daily pool",
                        usedPercent = if (limit > 0) used * 100 / limit else null,
                        display = "${used.toLong()} / ${limit.toLong()}",
                        amount = used,
                        limit = limit,
                        aside = true,
                    )
                )
            }
            if (avail > 0) {
                out.add(UsageWindow(name = "Credits", display = "${avail.toLong()} credits", amount = null, limit = null))
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** 每日签到：调用 setting_info 触发发放并返回结果。 */
    override suspend fun checkin(accountId: String): CheckinResult {
        return try {
            val a = currentAccount(accountId)
            val token = a.str("access")
            val headers = mapOf(
                "Accept" to "application/json",
                "Authorization" to "Bearer ${Jwt.stripBearer(token)}",
                "X-Client-Platform" to "desktop-windows",
                "X-Client-Version" to "v1.0.0",
                "X-Raccoon-Language" to "zh",
            )
            val resp = Http.get("$mainOrigin/api/web/office/v3/setting_info", headers)
            if (!resp.ok) return CheckinResult("failed", "查询签到状态失败 (HTTP ${resp.code})")
            val data = apiData(resp.body)
            val claim = data?.objOrNull("daily_point_claim")
            if (claim != null && claim.optBoolean("enabled", false)) {
                when (claim.str("status")) {
                    "claimable" -> return CheckinResult("captcha", "今日积分需在小浣熊客户端或网页版手动领取（需验证码）")
                    "claimed" -> return CheckinResult("done", "今日每日积分已领取")
                }
            }
            val avail = data?.longOrNull("available_points") ?: 0
            // 查看今日是否已有每日发放
            val billsResp = Http.get("$mainOrigin/api/web/points/v2/bills?type=income&paging.limit=20", headers)
            if (billsResp.ok) {
                val items = apiData(billsResp.body)?.arrOrNull("items")?.objects() ?: emptyList()
                val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
                    timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai")
                }.format(java.util.Date())
                val hasDaily = items.any {
                    it.str("biz_type") == "daily_grant" && it.str("created_at").take(10) == today
                }
                if (hasDaily) return CheckinResult("done", "今日已签到", credit = 300)
                val newGrant = items.firstOrNull { it.str("biz_type") == "daily_grant" && it.str("created_at").take(10) == today }
                if (newGrant != null) return CheckinResult("claimed", "签到成功", credit = newGrant.longOrNull("points") ?: 300)
            }
            CheckinResult("inactive", "今日每日积分未入账（当前可用 $avail 积分）")
        } catch (e: Exception) {
            CheckinResult("failed", e.message ?: "签到失败")
        }
    }

    // ---------------------------------------------------------------- chat

    override suspend fun chat(
        request: JSONObject,
        accountId: String?,
        onDelta: suspend (JSONObject) -> Unit,
    ): ChatOutcome {
        val requestedModel = request.str("model")
        val account = try {
            currentAccount(accountId)
        } catch (e: UpstreamException) {
            throw e
        }
        val body = prepareBody(request, requestedModel)
        val access = account.str("access")
        val sessionId = deriveSession(request, account)
        val userTurns = countUserTurns(request)
        val headers = chatHeaders(access, sessionId, userTurns)
        val stream = request.optBoolean("stream", false)
        val resp = Http.postJson("$llmBase/chat/completions", body.toString(), headers, Http.stream)
        if (!resp.ok) {
            throw mapError(resp, requestedModel)
        }
        val id = "chatcmpl-" + Crypto.hex(12)
        val created = System.currentTimeMillis() / 1000
        val outcome = ChatOutcome()
        if (stream) {
            val reader = SseReader(resp.body.byteInputStream())
            var finish = "stop"
            var usage: JSONObject? = null
            try {
                while (true) {
                    val ev = reader.next() ?: break
                    val data = ev.data.trim()
                    if (data.isEmpty()) continue
                    if (data == "[DONE]") break
                    val obj = parseJsonObject(data) ?: continue
                    val err = obj.objOrNull("error")
                    if (err != null) {
                        throw UpstreamException(502, err.str("message").ifEmpty { "upstream error" }, "api_error")
                    }
                    if (obj.has("model")) obj.put("model", requestedModel)
                    val choices = obj.arrOrNull("choices")
                    if (choices != null && choices.length() > 0) {
                        val fr = choices.optJSONObject(0)?.strOrNull("finish_reason")
                        if (!fr.isNullOrEmpty()) finish = fr
                    }
                    obj.objOrNull("usage")?.let { usage = it }
                    onDelta(obj)
                }
            } finally {
                reader.close()
            }
            val u = usage
            return ChatOutcome(
                finishReason = finish,
                promptTokens = u?.longOrNull("prompt_tokens") ?: 0,
                completionTokens = u?.longOrNull("completion_tokens") ?: 0,
                totalTokens = u?.longOrNull("total_tokens") ?: ((u?.longOrNull("prompt_tokens") ?: 0) + (u?.longOrNull("completion_tokens") ?: 0)),
                cachedTokens = u?.objOrNull("prompt_tokens_details")?.longOrNull("cached_tokens") ?: 0,
                reasoningTokens = u?.objOrNull("completion_tokens_details")?.longOrNull("reasoning_tokens") ?: 0,
            )
        } else {
            val obj = parseJsonObject(resp.body) ?: throw UpstreamException(502, "invalid response", "api_error")
            if (obj.has("model")) obj.put("model", requestedModel)
            val choice = obj.arrOrNull("choices")?.optJSONObject(0)
                ?: throw UpstreamException(502, "no choices", "api_error")
            val message = choice.objOrNull("message") ?: JSONObject()
            val delta = JSONObject()
            message.strOrNull("content")?.let { if (it.isNotEmpty()) delta.put("content", it) }
            (message.strOrNull("reasoning_content") ?: message.strOrNull("reasoning"))?.let {
                if (it.isNotEmpty()) delta.put("reasoning_content", it)
            }
            message.arrOrNull("tool_calls")?.let { if (it.length() > 0) delta.put("tool_calls", it) }
            if (delta.length() > 0) {
                onDelta(
                    JSONObject()
                        .put("id", id)
                        .put("object", "chat.completion.chunk")
                        .put("created", created)
                        .put("model", requestedModel)
                        .put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", delta).put("finish_reason", JSONObject.NULL)))
                )
            }
            val usage = obj.objOrNull("usage")
            val finish = choice.strOrNull("finish_reason") ?: "stop"
            onDelta(
                JSONObject()
                    .put("id", id)
                    .put("object", "chat.completion.chunk")
                    .put("created", created)
                    .put("model", requestedModel)
                    .put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject()).put("finish_reason", finish)))
                    .apply { if (usage != null) put("usage", usage) }
            )
            return ChatOutcome(
                finishReason = finish,
                promptTokens = usage?.longOrNull("prompt_tokens") ?: 0,
                completionTokens = usage?.longOrNull("completion_tokens") ?: 0,
                totalTokens = usage?.longOrNull("total_tokens") ?: 0,
                cachedTokens = usage?.objOrNull("prompt_tokens_details")?.longOrNull("cached_tokens") ?: 0,
                reasoningTokens = usage?.objOrNull("completion_tokens_details")?.longOrNull("reasoning_tokens") ?: 0,
            )
        }
    }

    private fun prepareBody(request: JSONObject, requestedModel: String): JSONObject {
        val body = request.deepCopy()
        // 工具参数无 type 时补 object schema
        val tools = body.arrOrNull("tools")
        if (tools != null) {
            for (i in 0 until tools.length()) {
                val tool = tools.optJSONObject(i) ?: continue
                val fn = tool.objOrNull("function") ?: continue
                val params = fn.objOrNull("parameters") ?: continue
                if (!params.has("type")) {
                    params.put("type", "object")
                    if (!params.has("properties")) params.put("properties", JSONObject())
                }
            }
        }
        // Flash 6.8 双 reasoning 兼容
        val shortId = requestedModel.substringAfterLast('/').lowercase()
        if (shortId in FLASH_68) {
            val messages = body.arrOrNull("messages")
            if (messages != null) {
                for (i in 0 until messages.length()) {
                    val msg = messages.optJSONObject(i) ?: continue
                    if (msg.str("role") == "assistant" && msg.has("reasoning") && msg.has("reasoning_content")) {
                        msg.remove("reasoning")
                    }
                }
            }
        }
        // reasoning_effort -> raccoon_thinking_level
        applyThinking(body, requestedModel)
        return body
    }

    private fun applyThinking(body: JSONObject, requestedModel: String) {
        val catalog = catalogCache?.models ?: return
        val wanted = normalizeModelKey(requestedModel)
        val info = catalog.firstOrNull { normalizeModelKey(it.id) == wanted } ?: return
        val levelsJson = info.extra["levels"]
        val levels: List<ThinkingLevel> = try {
            val arr = levelsJson?.let { JSONArray(it) }
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                ThinkingLevel(o.str("value"), o.str("label"))
            }
        } catch (_: Throwable) { emptyList() }
        if (levels.isEmpty()) return
        if (!body.has("reasoning_effort")) return
        val effortRaw = body.opt("reasoning_effort")?.toString()?.trim()?.lowercase().orEmpty()
        body.remove("reasoning_effort")
        val canDisable = info.extra["canDisable"] == "true"
        if (effortRaw == "off" || effortRaw == "none") {
            if (canDisable) body.remove("raccoon_thinking_level")
            return
        }
        val sorted = levels.sortedBy { levelNumber(it.value) }
        // 精确匹配
        val exact = sorted.firstOrNull { it.value.lowercase() == effortRaw || it.label.lowercase() == effortRaw }
        if (exact != null) {
            body.put("raccoon_thinking_level", exact.value)
            return
        }
        val target = when (effortRaw) {
            "minimal" -> 1
            "low" -> 2
            "medium" -> 3
            "high" -> 4
            "max", "xhigh" -> 5
            else -> 0
        }
        if (target == 0) return
        val allNumeric = sorted.all { levelNumber(it.value) > 0 }
        val picked = if (allNumeric) {
            sorted.firstOrNull { levelNumber(it.value) >= target } ?: sorted.last()
        } else {
            val idx = Math.round((sorted.size - 1) * (target - 1) / 4.0).toInt().coerceIn(0, sorted.size - 1)
            sorted[idx]
        }
        body.put("raccoon_thinking_level", picked.value)
    }

    private fun normalizeModelKey(model: String): String =
        model.trim().substringAfterLast('/').trim().lowercase().removeSuffix("-p")

    private fun levelNumber(value: String): Int =
        Regex("^level[_-]?(\\d+)$", RegexOption.IGNORE_CASE).find(value)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun deriveSession(request: JSONObject, account: JSONObject): String {
        val accountKey = account.str("uid").ifEmpty { account.str("accountId") }
        val messages = request.arrOrNull("messages") ?: return ""
        val firstUser = messages.objects().firstOrNull { it.str("role") == "user" } ?: return ""
        val text = contentText(firstUser.opt("content")).trim()
        if (accountKey.isEmpty() || text.isEmpty()) return ""
        val hash = Crypto.sha256("raccoon-session|$accountKey\u0000$text".toByteArray(Charsets.UTF_8))
        return Crypto.uuidV4FromHash(hash)
    }

    private fun contentText(content: Any?): String {
        return when (content) {
            is String -> content
            is JSONArray -> (0 until content.length()).joinToString("") { i ->
                when (val part = content.opt(i)) {
                    is JSONObject -> part.strOrNull("text") ?: ""
                    is String -> part
                    else -> ""
                }
            }
            else -> ""
        }
    }

    private fun countUserTurns(request: JSONObject): Int {
        val messages = request.arrOrNull("messages") ?: return 0
        var n = 0
        for (m in messages.objects()) if (m.str("role") == "user") n++
        return n
    }

    private fun chatHeaders(access: String, sessionId: String, turns: Int): Map<String, String> {
        val h = mutableMapOf(
            "Accept" to "application/json",
            "Content-Type" to "application/json",
            "User-Agent" to "AsyncOpenAI/Python 2.8.0",
            "X-Stainless-Lang" to "python",
            "X-Stainless-Package-Version" to "2.8.0",
            "X-Stainless-OS" to "Windows",
            "X-Stainless-Arch" to "x64",
            "X-Stainless-Runtime" to "CPython",
            "X-Stainless-Runtime-Version" to "3.12.13",
            "X-Stainless-Async" to "async:asyncio",
            "x-stainless-retry-count" to "0",
            "x-stainless-read-timeout" to "1200.0",
            "x-client-name" to "@raccoon/office-desktop",
            "x-client-platform" to "desktop-windows-x64",
            "x-client-version" to "v1.3.0",
            "x-client-os-version" to "10.0.26100",
            "x-client-channel" to "official",
            "Authorization" to "Bearer ${Jwt.stripBearer(access)}",
            "X-RACCOON-Call-Kind" to "session_turn",
        )
        if (sessionId.isNotEmpty()) {
            h["X-RACCOON-Session-ID"] = sessionId
            if (turns > 0) h["X-RACCOON-Turn-ID"] = "$sessionId-turn-$turns"
        }
        return h
    }

    private fun mapError(resp: HttpResp, model: String): UpstreamException {
        val payload = parseJsonObject(resp.body)
        val text = resp.body
        if (resp.code == 429 && (payload?.opt("code")?.toString() == RESTRICTED_CODE.toString() ||
                payload?.objOrNull("error")?.opt("code")?.toString() == RESTRICTED_CODE.toString() ||
                text.contains("[$RESTRICTED_CODE]"))) {
            val msg = vendorError(payload ?: JSONObject(), "商汤小浣熊已临时限制这个账号")
            return UpstreamException(429, "$msg（这个账号暂停使用 3 小时）", "raccoon_restricted", RESTRICTED_CODE)
        }
        val msg = vendorError(payload ?: JSONObject(), if (text.isBlank()) "HTTP ${resp.code}" else text.take(300))
        return when {
            resp.code == 401 -> UpstreamException(401, msg, "authentication_error")
            resp.code == 429 -> UpstreamException(429, msg, "rate_limit_error")
            else -> UpstreamException(resp.code.coerceAtLeast(400), msg, "api_error")
        }
    }

    private fun apiData(body: String): JSONObject? {
        val payload = parseJsonObject(body) ?: return null
        return payload.objOrNull("data") ?: payload
    }

    private fun vendorError(payload: JSONObject, fallback: String): String {
        for (k in listOf("details", "message", "msg")) {
            val s = payload.strOrNull(k)?.trim()
            if (!s.isNullOrEmpty()) return s
        }
        payload.objOrNull("error")?.strOrNull("message")?.trim()?.let { if (it.isNotEmpty()) return it }
        return fallback
    }

    private fun parseQuery(query: String?): Map<String, String> {
        if (query.isNullOrEmpty()) return emptyMap()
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
}
