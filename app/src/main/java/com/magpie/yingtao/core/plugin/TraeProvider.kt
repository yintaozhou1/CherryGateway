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
import com.magpie.yingtao.core.util.truthy
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * Trae CN / Trae Global 上游提供方，从 @magpie-community/opencode-trae-auth 0.2.82 原生移植。
 */
class TraeProvider(override val id: String) : UpstreamProvider {

    private val isCn = id == "trae-cn"
    override val name = if (isCn) "Trae CN" else "Trae Global"
    override val version = "0.2.82"
    override val iconRes: Int = com.magpie.yingtao.R.drawable.ic_provider_trae_cn
    override val description = if (isCn) {
        "Trae CN（trae.cn）个人与企业账号模型，免费档可用，支持浏览器登录与设备绑定续期。"
    } else {
        "Trae 国际版（trae.ai）模型，免费档可用，支持 SG/US 区域与浏览器登录。"
    }

    override val loginMethods = listOf(
        LoginMethod("browser", "浏览器登录", "在系统浏览器中打开 $name 授权页并自动完成登录", LoginKind.BROWSER),
        LoginMethod("browser_enterprise", "企业账号登录", "在系统浏览器中打开企业控制台授权页登录企业席位", LoginKind.BROWSER),
        LoginMethod("token", "回调 / Token", "粘贴授权回调链接或包含 token 的 JSON", LoginKind.TOKEN, needsInput = true, inputHint = "粘贴回调链接或 JSON"),
    )

    private data class Hosts(
        val web: String,
        val auth: String,
        val api: String,
        val us: String?,
        val pay: String,
        val usPay: String?,
        val console: String,
        val consoleHost: String,
        val billing: String?,
    )

    private val hosts = if (isCn) Hosts(
        web = "https://www.trae.cn",
        auth = "https://api.trae.cn",
        api = "https://trae-api-cn.mchost.guru",
        us = null,
        pay = "https://api.trae.cn",
        usPay = null,
        console = "https://console.enterprise.trae.cn",
        consoleHost = "console.enterprise.trae.cn",
        billing = "https://api5-normal.mchost.guru",
    ) else Hosts(
        web = "https://www.trae.ai",
        auth = "https://growsg-normal.trae.ai",
        api = "https://coresg-normal.trae.ai",
        us = "https://coreva-normal.trae.ai",
        pay = "https://api-sg-central.trae.ai",
        usPay = "https://api-us-east.trae.ai",
        console = "https://console.enterprise.trae.ai",
        consoleHost = "console.enterprise.trae.ai",
        billing = null,
    )

    private val clientId = "ono9krqynydwx5"
    private val appVersion = if (isCn) "3.3.65" else "3.5.51"
    private val pluginVersion = if (isCn) "2.3.24254" else "2.3.62834"
    private val defaultIdeVersion = "0.1.69"
    private val defaultIdeVersionCode = "20260917"
    private val appId = "6eefa01c-1036-4c7e-9ca5-d891f63bfcd8"
    private val deviceBrand = "ASUS TUF Gaming A15 FA507RM_FA507RM"
    private val functions = listOf(
        "chat_v3", "solo_work_lite", "solo_agent", "solo_agent_lite", "solo_coder", "builder_v3", "builder",
    )
    private val fallbackCn = listOf(
        ModelInfo("glm-5.2", "GLM-5.2", 200_000, 32_000),
        ModelInfo("glm-5", "GLM-5", 128_000, 0),
        ModelInfo("kimi-k2.6", "Kimi K2.6", 256_000, 0, vision = true),
        ModelInfo("qwen-3.7-plus", "Qwen 3.7 Plus", 128_000, 0, vision = true),
        ModelInfo("DeepSeek-V4-Pro", "DeepSeek V4 Pro", 128_000, 0),
        ModelInfo("DeepSeek-V4-Flash", "DeepSeek V4 Flash", 128_000, 0),
    )
    private val fallbackGlobal = listOf(
        ModelInfo("gpt-5.4", "GPT-5.4", 128_000, 0),
        ModelInfo("gemini-3-flash", "Gemini 3 Flash", 1_000_000, 0),
        ModelInfo("kimi-k2.5", "Kimi K2.5", 256_000, 0),
        ModelInfo("minimax-m2", "MiniMax M2", 128_000, 0),
        ModelInfo("deepseek-v3.2", "DeepSeek V3.2", 128_000, 0),
    )

    private val refreshMutex = Mutex()
    // 最近一次目录读取选中的上游条目（用于聊天请求的 function / model_name / 倍率档位）
    private val liveEntries = ConcurrentHashMap<String, JSONObject>()
    private val catalogCache = ConcurrentHashMap<String, Pair<Long, List<ModelInfo>>>()
    private val planCache = ConcurrentHashMap<String, Pair<Long, Int?>>()
    private val sessionSalt: String by lazy {
        AccountStore.state(id, "session_salt").ifEmpty {
            val salt = Crypto.hex(16)
            AccountStore.setState(id, "session_salt", salt)
            salt
        }
    }

    // ---------------------------------------------------------------- accounts

    override fun accounts(): List<AccountInfo> = AccountStore.list(id).map { a ->
        AccountInfo(
            providerId = id,
            accountId = a.str("accountId"),
            displayName = a.str("displayName").ifEmpty { a.str("accountId") },
            uid = a.str("uid"),
            loginType = if (a.str("host").contains("console.enterprise")) "enterprise" else "oauth",
            detail = if (a.str("host").contains("console.enterprise")) "企业席位" else "个人账号",
            expiresAt = a.optLong("expires", 0),
        )
    }

    override suspend fun logout(accountId: String) {
        AccountStore.remove(id, accountId)
    }

    private fun defaultAccount(): JSONObject? =
        AccountStore.list(id).firstOrNull { it.str("access").isNotEmpty() }

    // ---------------------------------------------------------------- login

    data class Device(val deviceId: String, val machineId: String)

    fun newDevice(): Device = if (isCn) {
        Device(Crypto.randomDigits(15), Crypto.hex(32))
    } else {
        Device(Crypto.randomDigits(19), Crypto.hex(16))
    }

    fun buildAuthorizeUrl(device: Device, callbackUrl: String, enterprise: Boolean): String {
        val base = if (enterprise) hosts.console else hosts.web
        val params = linkedMapOf(
            "login_version" to "1",
            "auth_from" to "solo",
            "login_channel" to "native_ide",
            "plugin_version" to pluginVersion,
            "auth_type" to "local",
            "client_id" to clientId,
            "redirect" to "0",
            "login_trace_id" to Crypto.randomUuid(),
            "auth_callback_url" to callbackUrl,
            "machine_id" to device.machineId,
            "device_id" to device.deviceId,
            "x_device_id" to device.deviceId,
            "x_machine_id" to device.machineId,
            "x_device_brand" to deviceBrand,
            "x_device_type" to "windows",
            "x_os_version" to "Windows 10 Pro",
            "x_env" to "",
            "x_app_version" to appVersion,
            "x_app_type" to "stable",
            "hide_saas_login" to "false",
        )
        val query = params.entries.joinToString("&") { (k, v) ->
            "$k=" + java.net.URLEncoder.encode(v, "UTF-8")
        }
        return "$base/authorization?$query"
    }

    /** 解析回调 query 参数并完成令牌交换，返回账号 JSON。 */
    suspend fun handleCallback(params: Map<String, String>, device: Device, enterprise: Boolean): JSONObject {
        val error = params["error"].orEmpty()
        if (error.isNotEmpty()) {
            throw UpstreamException(400, (params["error_description"] ?: "").ifEmpty { error }, "authentication_error")
        }
        val userJwt = parseJsonObject(params["userJwt"]) ?: JSONObject()
        val userInfo = parseJsonObject(params["userInfo"]) ?: JSONObject()
        var access = (userJwt.strOrNull("Token") ?: userJwt.strOrNull("token") ?: "").trim()
        var refresh = (userJwt.strOrNull("RefreshToken") ?: userJwt.strOrNull("refreshToken")
            ?: params["refreshToken"] ?: "").trim()
        if (access.isEmpty() && refresh.isEmpty()) {
            throw UpstreamException(400, "回调缺少 token", "authentication_error")
        }
        var uid = (userInfo.strOrNull("UserID") ?: userInfo.strOrNull("userId") ?: params["userId"] ?: "").trim()
        var name = (userInfo.strOrNull("ScreenName") ?: userInfo.strOrNull("screenName") ?: "").trim()
        var region = ""
        if (!isCn) {
            region = (userInfo.strOrNull("region") ?: userInfo.strOrNull("aiRegion") ?: userInfo.strOrNull("AIRegion") ?: "").trim()
        }
        var host = listOfNotNull(
            params["host"], userInfo.strOrNull("Host"),
            if (enterprise) params["consoleHost"] else null,
            if (enterprise) hosts.consoleHost else null,
        ).firstNotNullOfOrNull { validHost(it) } ?: if (enterprise) hosts.consoleHost else ""
        var api = host
        val authHost = listOfNotNull(params["authHost"], params["auth_host"], userInfo.strOrNull("AuthHost"), userInfo.strOrNull("authHost"))
            .firstOrNull { it.isNotBlank() }?.let { validAuthHost(it) } ?: ""
        var expires = whenOf(userJwt.opt("TokenExpireAt") ?: userJwt.opt("tokenExpireAt")) ?: Jwt.expiryMs(access)
        var refreshExpiresAt = endOf(userJwt.opt("RefreshExpireAt") ?: userJwt.opt("refreshExpireAt") ?: params["refreshExpireAt"])
        // 只有 refresh 时先用普通交换
        if (access.isEmpty() && refresh.isNotEmpty()) {
            val ex = exchangeToken(refresh, authHost)
            access = ex.str("access")
            if (ex.str("refresh").isNotEmpty()) refresh = ex.str("refresh")
            if (ex.str("uid").isNotEmpty()) uid = ex.str("uid")
            if (ex.str("name").isNotEmpty()) name = ex.str("name")
            if (ex.str("api").isNotEmpty() && host.isEmpty()) { host = ex.str("api"); api = host }
            if (ex.optLong("expires", 0) > 0) expires = ex.optLong("expires", 0)
            if (ex.str("refresh").isNotEmpty() && ex.optLong("refreshExpiresAt", 0) > 0) refreshExpiresAt = ex.optLong("refreshExpiresAt", 0)
        }
        if (access.isEmpty() || refresh.isEmpty()) {
            throw UpstreamException(400, "授权回调缺少 token 或 refreshToken", "authentication_error")
        }
        val account = JSONObject()
            .put("access", access)
            .put("refresh", refresh)
            .put("expires", if (expires > 0) expires else System.currentTimeMillis() + 24 * 3600_000L)
            .put("refreshExpiresAt", refreshExpiresAt)
            .put("refreshLead", refreshLeadFor(refreshExpiresAt))
            .put("refreshEndSettled", false)
            .put("uid", uid)
            .put("name", name)
            .put("accountId", name.ifEmpty { uid.ifEmpty { name } })
            .put("displayName", name.ifEmpty { uid })
            .put("clientId", clientId)
            .put("deviceId", device.deviceId)
            .put("machineId", device.machineId)
            .put("host", host)
            .put("api", api)
            .put("authHost", authHost)
            .put("region", region)
            .put("consoleChat", true)
        // CN 个人账号尝试设备绑定交换（失败保留已有登录）
        if (isCn && !enterprise) {
            runCatching {
                ensureDeviceKey(account)
                val bound = deviceBoundExchange(account)
                account.put("access", bound.str("access"))
                if (bound.str("refresh").isNotEmpty()) account.put("refresh", bound.str("refresh"))
                if (bound.optLong("expires", 0) > 0) account.put("expires", bound.optLong("expires", 0))
                if (bound.str("devicePublicKey").isNotEmpty()) {
                    account.put("devicePublicKey", bound.str("devicePublicKey"))
                    account.put("devicePrivateKey", bound.str("devicePrivateKey"))
                }
            }
        }
        return account
    }

    fun parseManualToken(raw: String, device: Device): JSONObject {
        val text = raw.trim()
        val obj = parseJsonObject(text)
        if (obj != null) {
            val access = (obj.strOrNull("access") ?: obj.strOrNull("token") ?: obj.strOrNull("access_token") ?: "").trim()
            val refresh = (obj.strOrNull("refresh") ?: obj.strOrNull("refreshToken") ?: obj.strOrNull("refresh_token") ?: "").trim()
            if (access.isEmpty() && refresh.isEmpty()) {
                throw UpstreamException(400, "JSON 中缺少 token", "invalid_request_error")
            }
            val claims = Jwt.claims(access)
            val uid = obj.str("uid").trim().ifEmpty { claims?.str("sub").orEmpty() }
            val name = obj.str("name").trim()
            return JSONObject()
                .put("access", access).put("refresh", refresh)
                .put("expires", obj.longOrNull("expires") ?: Jwt.expiryMs(access).let { if (it > 0) it else System.currentTimeMillis() + 24 * 3600_000L })
                .put("refreshExpiresAt", obj.longOrNull("refreshExpiresAt") ?: 0)
                .put("refreshLead", 24 * 3600_000L)
                .put("refreshEndSettled", false)
                .put("uid", uid).put("name", name)
                .put("accountId", name.ifEmpty { uid })
                .put("displayName", name.ifEmpty { uid })
                .put("clientId", clientId)
                .put("deviceId", device.deviceId).put("machineId", device.machineId)
                .put("host", obj.str("host")).put("api", obj.str("api")).put("authHost", obj.str("authHost"))
                .put("region", obj.str("region")).put("consoleChat", true)
        }
        // 纯 access token（JWT 形状）直接保存
        if (text.split(".").size == 3 && !text.contains("://") && !text.contains("?")) {
            val claims = Jwt.claims(text)
            val uid = claims?.str("sub").orEmpty()
            return JSONObject()
                .put("access", text).put("refresh", "")
                .put("expires", Jwt.expiryMs(text).let { if (it > 0) it else System.currentTimeMillis() + 24 * 3600_000L })
                .put("refreshExpiresAt", 0)
                .put("refreshLead", 24 * 3600_000L)
                .put("refreshEndSettled", false)
                .put("uid", uid).put("name", "")
                .put("accountId", uid.ifEmpty { "trae-token" })
                .put("displayName", uid.ifEmpty { "Trae Token" })
                .put("clientId", clientId)
                .put("deviceId", device.deviceId).put("machineId", device.machineId)
                .put("host", "").put("api", "").put("authHost", "")
                .put("region", "").put("consoleChat", true)
        }
        throw UpstreamException(400, "无效的回调链接或 JSON", "invalid_request_error")
    }

    suspend fun completeManual(raw: String, device: Device): JSONObject {
        val text = raw.trim()
        val uri = runCatching { java.net.URI(text) }.getOrNull()
        if (uri != null && (text.startsWith("http://") || text.startsWith("https://") || text.contains("?"))) {
            return handleCallback(parseQuery(uri.rawQuery), device, enterprise = false)
        }
        return parseManualToken(raw, device)
    }

    override fun saveAccount(account: JSONObject) {
        AccountStore.save(id, account)
    }

    private fun validHost(raw: String?): String? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty()) return null
        val withScheme = if (Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE).containsMatchIn(t)) t else "https://$t"
        val u = runCatching { java.net.URI(withScheme) }.getOrNull() ?: return null
        if (u.scheme != "https" || u.userInfo != null || u.port != -1) return null
        val host = u.host?.lowercase() ?: return null
        val allowed = listOf("trae.cn", "trae.ai", "mchost.guru").any { host == it || host.endsWith(".$it") }
        if (!allowed) return null
        val path = u.path.orEmpty().trimEnd('/')
        return "${u.scheme}://$host$path"
    }

    private fun validAuthHost(raw: String): String {
        val v = validHost(raw) ?: return ""
        val host = runCatching { java.net.URI(v).host?.lowercase().orEmpty() }.getOrDefault("")
        val webRoot = runCatching { java.net.URI(hosts.web).host.lowercase() }.getOrDefault("")
        val root = webRoot.substringAfter('.')
        return if (host == webRoot || host.endsWith(".$root")) v else ""
    }

    private fun whenOf(v: Any?): Long? {
        if (v == null || v == JSONObject.NULL) return null
        val n = when (v) {
            is Number -> v.toDouble()
            is String -> v.trim().toDoubleOrNull()
            else -> null
        }
        if (n != null && n.isFinite() && n > 0) return if (n < 1e11) (n * 1000).toLong() else n.toLong()
        if (v is String && v.isNotBlank()) {
            return runCatching { java.time.Instant.parse(v).toEpochMilli() }.getOrNull()
                ?: runCatching { java.time.OffsetDateTime.parse(v).toInstant().toEpochMilli() }.getOrNull()
        }
        return null
    }

    private fun endOf(v: Any?): Long {
        val t = whenOf(v) ?: return 0
        return if (t > System.currentTimeMillis()) t else 0
    }

    private fun refreshLeadFor(refreshExpiresAt: Long): Long {
        if (refreshExpiresAt <= 0) return 24 * 3600_000L
        val left = refreshExpiresAt - System.currentTimeMillis()
        if (left <= 0) return 24 * 3600_000L
        return minOf(24 * 3600_000L, left / 2)
    }

    // ---------------------------------------------------------------- exchange

    private suspend fun exchangeToken(refresh: String, authHost: String): JSONObject {
        val base = authHost.ifEmpty { hosts.auth }
        val body = JSONObject()
            .put("ClientID", clientId)
            .put("RefreshToken", refresh)
            .put("ClientSecret", "-")
            .put("UserID", "")
        val resp = Http.postJson(
            "$base/cloudide/api/v3/trae/oauth/ExchangeToken",
            body.toString(),
            mapOf("Content-Type" to "application/json"),
        )
        val payload = parseJsonObject(resp.body) ?: JSONObject()
        if (!resp.ok) throw UpstreamException(if (resp.code in listOf(400, 401, 403)) 401 else 502, "Trae 令牌交换失败 (HTTP ${resp.code})", "authentication_error")
        val r = payload.objOrNull("Result") ?: payload.objOrNull("result") ?: payload
        val token = (r.strOrNull("Token") ?: r.strOrNull("token") ?: "").trim()
        if (token.isEmpty()) throw UpstreamException(401, "Trae 令牌交换未返回 token", "authentication_error")
        val newRefresh = (r.strOrNull("RefreshToken") ?: r.strOrNull("refreshToken") ?: "").trim().ifEmpty { refresh }
        val expires = whenOf(r.opt("TokenExpireAt") ?: r.opt("tokenExpireAt")) ?: Jwt.expiryMs(token)
        val refreshExpiresAt = endOf(r.opt("RefreshExpireAt") ?: r.opt("refreshExpireAt"))
        val info = r.objOrNull("UserInfo") ?: parseJsonObject(r.optString("UserInfo", "")) ?: JSONObject()
        val uid = (info.strOrNull("UserID") ?: info.strOrNull("userId") ?: r.strOrNull("UserID") ?: "").trim()
        val name = (info.strOrNull("ScreenName") ?: info.strOrNull("screenName") ?: "").trim()
        val api = validHost(info.strOrNull("Host") ?: r.strOrNull("Host")) ?: ""
        val region = (info.strOrNull("region") ?: info.strOrNull("aiRegion") ?: "").trim()
        return JSONObject()
            .put("access", token)
            .put("refresh", newRefresh)
            .put("expires", expires)
            .put("refreshExpiresAt", refreshExpiresAt)
            .put("uid", uid)
            .put("name", name)
            .put("api", api)
            .put("region", region)
    }

    // ---------------------------------------------------------------- device key

    private fun ensureDeviceKey(account: JSONObject): KeyPair {
        val pub = account.str("devicePublicKey")
        val priv = account.str("devicePrivateKey")
        if (pub.isNotEmpty() && priv.isNotEmpty()) {
            runCatching {
                val kf = KeyFactory.getInstance("EC")
                val publicKey = kf.generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(pub)))
                val privateKey = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(priv)))
                return KeyPair(publicKey, privateKey)
            }
        }
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"))
        val kp = gen.generateKeyPair()
        account.put("devicePublicKey", Base64.getEncoder().encodeToString(kp.public.encoded))
        account.put("devicePrivateKey", Base64.getEncoder().encodeToString(kp.private.encoded))
        return kp
    }

    private fun pem(type: String, encoded: ByteArray): String {
        val b64 = Base64.getEncoder().encodeToString(encoded)
        return "-----BEGIN $type-----\n" + b64.chunked(64).joinToString("\n") + "\n-----END $type-----"
    }

    private suspend fun deviceBoundExchange(account: JSONObject): JSONObject {
        val kp = ensureDeviceKey(account)
        val privateKey = kp.private as PrivateKey
        val clients = listOf(
            Triple("en1oxy7wnw8j9n", "SOLO_PC", "0.1.64"),
            Triple("ono9krqynydwx5", "IDE_PC", "3.3.99"),
        )
        val authBase = account.str("authHost").ifEmpty { hosts.auth }
        var lastError: Exception? = null
        for ((cid, platformCode, version) in clients) {
            try {
                val path = "/trae/api/v3/oauth/ExchangeToken"
                val timestamp = System.currentTimeMillis() / 1000
                val nonce = Crypto.hex(16)
                val refresh = account.str("refresh")
                val signText = listOf("POST", path, cid, refresh, timestamp.toString(), nonce).joinToString("\n")
                val sig = Signature.getInstance("SHA256withECDSA")
                sig.initSign(privateKey)
                sig.update(signText.toByteArray(Charsets.UTF_8))
                val signature = Base64.getEncoder().encodeToString(sig.sign())
                val deviceInfo = JSONObject()
                    .put("DeviceID", account.str("deviceId"))
                    .put("MachineID", account.str("machineId"))
                    .put("PlatformCode", platformCode)
                    .put("DeviceType", "PC")
                    .put("DeviceName", "")
                    .put("DeviceModel", "")
                    .put("ClientVersion", version)
                    .put("DevicePublicKey", pem("PUBLIC KEY", kp.public.encoded))
                    .put("DeviceBrand", deviceBrand)
                    .put("DeviceCPU", "AMD")
                    .put("OSInfo", "Windows")
                    .put("OSVersion", "10.0.22631")
                val body = JSONObject()
                    .put("ClientID", cid)
                    .put("ClientSecret", "")
                    .put("RefreshToken", refresh)
                    .put("DeviceInfo", deviceInfo)
                    .put("DeviceProof", JSONObject().put("Timestamp", timestamp).put("Nonce", nonce).put("Signature", signature))
                    .put("IDEVersion", version)
                val headers = mutableMapOf("Content-Type" to "application/json")
                if (account.str("access").isNotEmpty()) headers["Authorization"] = "Cloud-IDE-JWT ${account.str("access")}"
                val resp = Http.postJson("$authBase$path", body.toString(), headers)
                if (!resp.ok) throw UpstreamException(resp.code, "Trae 设备绑定交换失败 (HTTP ${resp.code})", "authentication_error")
                val payload = parseJsonObject(resp.body) ?: JSONObject()
                val r = payload.objOrNull("Result") ?: payload.objOrNull("result") ?: JSONObject()
                val token = (r.strOrNull("Token") ?: r.strOrNull("token") ?: "").trim()
                if (token.isEmpty()) throw UpstreamException(401, "Trae 设备绑定交换未返回 token", "authentication_error")
                val newRefresh = (r.strOrNull("RefreshToken") ?: r.strOrNull("refreshToken") ?: "").trim()
                val expires = whenOf(r.opt("TokenExpireAt") ?: r.opt("tokenExpireAt")) ?: Jwt.expiryMs(token)
                return JSONObject()
                    .put("access", token)
                    .put("refresh", newRefresh.ifEmpty { refresh })
                    .put("expires", expires)
                    .put("refreshExpiresAt", endOf(r.opt("RefreshExpireAt") ?: r.opt("refreshExpireAt")))
                    .put("devicePublicKey", account.str("devicePublicKey"))
                    .put("devicePrivateKey", account.str("devicePrivateKey"))
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: UpstreamException(401, "Trae 令牌交换失败", "authentication_error")
    }

    // ---------------------------------------------------------------- refresh

    private fun isStale(a: JSONObject): Boolean {
        val exp = a.optLong("expires", 0).takeIf { it > 0 } ?: Jwt.expiryMs(a.str("access"))
        return exp > 0 && System.currentTimeMillis() >= exp - 120_000
    }

    private fun needsRefreshTokenRenew(a: JSONObject): Boolean {
        val rexp = a.optLong("refreshExpiresAt", 0)
        if (rexp <= 0 || a.optBoolean("refreshEndSettled", false)) return false
        val lead = a.optLong("refreshLead", 24 * 3600_000L).takeIf { it > 0 } ?: 24 * 3600_000L
        return System.currentTimeMillis() >= rexp - lead
    }

    private suspend fun currentAccount(accountId: String?): JSONObject {
        val stored = (accountId?.let { AccountStore.get(id, it) } ?: defaultAccount())
            ?: throw UpstreamException(401, "未登录 $name", "authentication_error")
        if (stored.str("refresh").isEmpty()) {
            if (!isStale(stored)) return stored
            throw UpstreamException(401, "$name 登录已过期，请重新登录", "authentication_error")
        }
        if (!isStale(stored) && !needsRefreshTokenRenew(stored)) return stored
        return refreshMutex.withLock {
            val latest = AccountStore.get(id, stored.str("accountId")) ?: stored
            if (!isStale(latest) && !needsRefreshTokenRenew(latest)) return@withLock latest
            val next = try {
                renew(latest)
            } catch (e: Exception) {
                if (latest.str("access").isNotEmpty() && !isStale(latest)) return@withLock latest
                throw e
            }
            AccountStore.save(id, next)
            next
        }
    }

    private suspend fun renew(a: JSONObject): JSONObject {
        val oldRefresh = a.str("refresh")
        val result: JSONObject = if (isCn && !a.str("host").contains("console.enterprise")) {
            val bound = runCatching { deviceBoundExchange(a) }.getOrNull()
            if (bound != null) {
                bound
            } else {
                exchangeToken(oldRefresh, a.str("authHost"))
            }
        } else {
            exchangeToken(oldRefresh, a.str("authHost"))
        }
        val next = a.deepCopy()
        next.put("access", result.str("access"))
        if (result.str("refresh").isNotEmpty()) next.put("refresh", result.str("refresh"))
        next.put("expires", result.optLong("expires", 0).takeIf { it > 0 } ?: a.optLong("expires", 0))
        if (result.optLong("refreshExpiresAt", 0) > 0) {
            next.put("refreshExpiresAt", result.optLong("refreshExpiresAt", 0))
            next.put("refreshLead", refreshLeadFor(result.optLong("refreshExpiresAt", 0)))
        } else if (result.str("refresh") != oldRefresh) {
            next.remove("refreshExpiresAt")
        }
        if (result.str("devicePublicKey").isNotEmpty()) {
            next.put("devicePublicKey", result.str("devicePublicKey"))
            next.put("devicePrivateKey", result.str("devicePrivateKey"))
        }
        // 同 refresh 且到期未后移 -> refreshEndSettled
        val sameRefresh = next.str("refresh") == oldRefresh
        val newExp = result.optLong("refreshExpiresAt", 0)
        if (sameRefresh && newExp > 0 && newExp <= a.optLong("refreshExpiresAt", 0)) {
            next.put("refreshEndSettled", true)
        } else if (!sameRefresh) {
            next.put("refreshEndSettled", false)
        }
        return next
    }

    // ---------------------------------------------------------------- headers

    private fun ideHeaders(a: JSONObject, accept: String = "application/json", ideClient: Boolean = false): MutableMap<String, String> {
        val access = a.str("access")
        val version = if (ideClient) "3.4.30" else defaultIdeVersion
        val versionCode = if (ideClient) "20261201" else defaultIdeVersionCode
        return mutableMapOf(
            "Content-Type" to "application/json",
            "Authorization" to "Cloud-IDE-JWT $access",
            "X-Cloudide-Token" to access,
            "x-ide-token" to access,
            "x-uid" to a.str("uid"),
            "x-app-id" to appId,
            "x-device-id" to a.str("deviceId"),
            "x-machine-id" to a.str("machineId"),
            "x-request-id" to Crypto.randomUuid(),
            "x-app-version" to version,
            "x-ide-version" to version,
            "x-app-version-code" to versionCode,
            "x-ide-version-code" to versionCode,
            "x-ide-version-type" to "stable",
            "x-device-cpu" to "AMD",
            "x-device-brand" to deviceBrand,
            "x-device-type" to "windows",
            "x-os-version" to "Windows 10",
            "x-system-type" to "Windows",
            "Accept" to accept,
        )
    }

    private fun modelHost(a: JSONObject): String {
        val api = validHost(a.str("api"))
        val host = api?.let { runCatching { java.net.URI(it).host?.lowercase().orEmpty() }.getOrDefault("") } ?: ""
        val isConsole = host == hosts.consoleHost
        if (isConsole) {
            return if (a.optBoolean("consoleChat", true)) hosts.console else hosts.api
        }
        if (api != null) {
            if (!isCn) {
                if (host.contains("coreva") || Regex("api-us(?:[-.]|$)").containsMatchIn(host)) return hosts.us ?: hosts.api
                if (host.contains("coresg")) return api
                if (host.endsWith(".trae.ai") && !host.startsWith("www.") && !host.startsWith("api-") && !host.startsWith("api.") && !host.startsWith("grow")) return api
                return hosts.api
            }
            val cnValid = host == "mchost.guru" || host.endsWith(".mchost.guru") || host.startsWith("trae-api-") ||
                (host.endsWith(".trae.cn") && !host.startsWith("www.") && !host.startsWith("api.") && !host.startsWith("grow"))
            if (cnValid) return api
        }
        return hosts.api
    }

    private fun payHost(a: JSONObject): String {
        if (isCn) return hosts.pay
        val region = a.str("region").uppercase()
        val api = a.str("api")
        return if (Regex("^US(?:[-_ ]|$)").containsMatchIn(region) || api.contains("api-us")) {
            hosts.usPay ?: hosts.pay
        } else hosts.pay
    }

    // ---------------------------------------------------------------- models

    override suspend fun models(accountId: String?): List<ModelInfo> {
        val account = runCatching { currentAccount(accountId) }.getOrNull()
            ?: return fallbackModels()
        val who = account.str("uid").ifEmpty { account.str("name") }.ifEmpty { id }
        catalogCache[who]?.let { (at, list) ->
            if (System.currentTimeMillis() - at < 5 * 60_000L) return list
        }
        return try {
            val list = fetchCatalog(account)
            if (list.isNotEmpty()) catalogCache[who] = System.currentTimeMillis() to list
            list.ifEmpty { fallbackModels() }
        } catch (e: Exception) {
            if (e is UpstreamException && e.status == 401) throw e
            fallbackModels()
        }
    }

    private fun isEnterpriseAccount(a: JSONObject): Boolean {
        val h = a.str("host").lowercase()
        if (h.contains(hosts.consoleHost)) return true
        if (h.isEmpty()) {
            val claims = Jwt.claims(a.str("access"))
            val scope = claims?.strOrNull("scope") ?: claims?.objOrNull("data")?.strOrNull("scope")
            if (scope.equals("saas", ignoreCase = true)) return true
        }
        return false
    }

    private fun enterpriseModel(m: JSONObject): Boolean = m.optInt("config_source", 0) == 2

    private fun devModel(m: JSONObject): JSONObject? =
        m.arrOrNull("model_detail_list")?.objects()?.firstOrNull { it.str("model_name").endsWith("__dev") }

    private fun enterpriseDetail(m: JSONObject): JSONObject? =
        devModel(m) ?: m.arrOrNull("model_detail_list")?.objects()?.firstOrNull { it.str("model_name").isNotEmpty() }

    private fun seesOf(m: JSONObject): Boolean? {
        val a = m.opt("multimodal")
        if (a is Boolean) return a
        val d = m.objOrNull("display_config")?.opt("multimodal")
        if (d is Boolean) return d
        return null
    }

    private fun levelsOf(m: JSONObject): List<String>? {
        val cfg = m.objOrNull("reasoning_effort_config") ?: return emptyList()
        val opts = cfg.arrOrNull("options") ?: return emptyList()
        val map = mapOf("light" to "low", "medium" to "medium", "high" to "high", "extra_high" to "xhigh", "max" to "max")
        val known = ArrayList<String>()
        for (i in 0 until opts.length()) {
            val v = opts.opt(i)?.toString() ?: continue
            map[v]?.let { if (it !in known) known.add(it) }
        }
        return when {
            known.isNotEmpty() -> known
            opts.length() > 0 -> null
            else -> emptyList()
        }
    }

    private fun offered(levels: List<String>?): List<String> {
        val l = levels ?: return emptyList()
        return if (l.contains("xhigh") && !l.contains("max")) l + "max" else l
    }

    private fun topsAtXhigh(levels: List<String>?): Boolean =
        levels != null && levels.contains("xhigh") && !levels.contains("max")

    /** 把请求的 effort 映射成 Trae 的 reasoning_effort 名称；模型不支持时返回 null。 */
    private fun effortOf(levels: List<String>?, effort: String?): String? {
        if (effort.isNullOrEmpty() || levels == null) return null
        val e = effort.lowercase()
        val mine = when (e) {
            "low", "medium", "high", "xhigh", "max" -> e
            "light" -> "low"
            "extra_high" -> "xhigh"
            else -> null
        } ?: return null
        if (mine == "max" && topsAtXhigh(levels)) return "extra_high"
        if (mine !in levels) return null
        return when (mine) {
            "low" -> "light"
            "xhigh" -> "extra_high"
            else -> mine
        }
    }

    private fun chatModel(m: JSONObject): Boolean {
        val id = m.str("config_name")
        if (id.isEmpty()) return false
        if (m.str("usage").isNotEmpty() && m.str("usage") != "chat_completion") return false
        if (m.has("config_switch") && m.optBoolean("config_switch", true) == false) return false
        if (enterpriseModel(m)) {
            if (m.optBoolean("status", true) == false) return false
            if (!isCn && m.optBoolean("is_invisible_to_user", false)) return false
            return true
        }
        if (Regex("^custom_model", RegexOption.IGNORE_CASE).containsMatchIn(id)) return false
        if (m.optBoolean("is_custom_model", false) || m.objOrNull("display_config")?.optBoolean("is_custom_model", false) == true) return false
        if (!isCn && m.optBoolean("is_invisible_to_user", false)) return false
        return true
    }

    private fun nameOf(m: JSONObject): String =
        m.objOrNull("display_config")?.str("display_name")?.ifEmpty { null }
            ?: m.strOrNull("display_name")?.ifEmpty { null }
            ?: m.strOrNull("display_model_name")?.ifEmpty { null }
            ?: m.str("config_name")

    private fun identitiesOf(m: JSONObject): List<Int>? {
        var cfg = m.opt("display_contact_config") ?: return null
        if (cfg is String) cfg = parseJsonObject(cfg) ?: return null
        val obj = cfg as? JSONObject ?: return null
        val arr = obj.objOrNull("access")?.objOrNull("data")?.arrOrNull("identity_list") ?: return null
        val ids = ArrayList<Int>()
        for (i in 0 until arr.length()) {
            val n = arr.opt(i)?.toString()?.toDoubleOrNull()?.toInt() ?: continue
            ids.add(n)
        }
        return ids.ifEmpty { null }
    }

    private fun traeRateOf(m: JSONObject, now: Long = System.currentTimeMillis()): Pair<Double?, Double?> {
        val raw = m.opt("display_contact_config") ?: return null to null
        val cfg = (if (raw is String) parseJsonObject(raw) else raw as? JSONObject) ?: return null to null
        fun num(v: Any?): Double? = when (v) {
            null -> null
            is Number -> v.toDouble().takeIf { it.isFinite() }
            is String -> if (v.isEmpty()) null else v.toDoubleOrNull()?.takeIf { it.isFinite() }
            else -> null
        }
        val activity = cfg.objOrNull("activity_discount")
        val offPeak = activity?.objOrNull("data")?.objOrNull("off_peak")
        val windows = offPeak?.arrOrNull("time_windows")?.objects() ?: emptyList()
        val consumption = cfg.objOrNull("consumption_rate")
        var rate: Double? = if (consumption?.optBoolean("enable", true) == false) null
        else num(consumption?.objOrNull("data")?.opt("rate"))
        val discount = cfg.objOrNull("discount")
        if (discount?.optBoolean("enable", false) == true) {
            num(discount.objOrNull("data")?.opt("consumption_rate"))?.let { rate = it }
        }
        val was = num(activity?.objOrNull("data")?.objOrNull("current")?.opt("before_consumption_rate"))
            ?: num(offPeak?.opt("before_consumption_rate"))
            ?: num(discount?.objOrNull("data")?.opt("original_consumption_rate"))
        if (activity?.optBoolean("enable", false) == true && windows.isNotEmpty()) {
            val zone = offPeak?.str("time_zone")?.takeIf { it.isNotEmpty() } ?: "Asia/Shanghai"
            val inWin = inWindows(windows, zone, now)
            val v = if (inWin) num(offPeak?.opt("after_consumption_rate")) ?: rate
            else num(offPeak?.opt("before_consumption_rate")) ?: rate
            rate = v
        }
        return rate to (if (rate != null && was != null && was > rate) was else null)
    }

    private fun inWindows(windows: List<JSONObject>, timeZone: String, now: Long): Boolean {
        val cal = Calendar.getInstance(TimeZone.getTimeZone(timeZone))
        cal.timeInMillis = now
        val wd = cal.get(Calendar.DAY_OF_WEEK)
        val weekday = if (wd == Calendar.SUNDAY) 7 else wd - 1
        val mins = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        for (w in windows) {
            val days = w.arrOrNull("weekdays") ?: continue
            var hasDay = false
            for (i in 0 until days.length()) {
                val d = days.opt(i)?.toString()?.toDoubleOrNull()?.toInt()
                if (d == weekday) hasDay = true
            }
            if (!hasDay) continue
            val start = w.opt("start_minute")?.toString()?.toDoubleOrNull() ?: continue
            val end = w.opt("end_minute")?.toString()?.toDoubleOrNull() ?: continue
            if (mins >= start && mins < end) return true
        }
        return false
    }

    private fun maxModel(entries: List<JSONObject>): JSONObject? {
        val at = entries.firstOrNull { m ->
            m.arrOrNull("model_detail_list")?.objects()?.any { it.str("model_name").endsWith("__max") } == true
        } ?: return null
        val detail = at.arrOrNull("model_detail_list")?.objects()?.firstOrNull { it.str("model_name").endsWith("__max") } ?: return null
        fun first(key: String): Long {
            for (m in listOf(at) + entries) {
                val v = m.objOrNull("context_window_tokens")?.longOrNull(key) ?: 0
                if (v > 0) return v
            }
            return 0
        }
        val window = first("max")
        val dev = first("dev")
        if (window <= dev) return null
        return JSONObject()
            .put("name", detail.str("model_name"))
            .put("most", detail.longOrNull("max_tokens") ?: 0)
            .put("window", window)
            .put("entry", at)
    }

    private suspend fun batchLists(a: JSONObject, base: String, ideClient: Boolean): Map<String, List<JSONObject>>? {
        val resp = Http.postJson("$base/api/ide/v1/batch_get_detail_param", batchBody(), ideHeaders(a, ideClient = ideClient))
        if (resp.code == 401) throw UpstreamException(401, "Trae 登录已过期", "authentication_error")
        if (!resp.ok) throw UpstreamException(resp.code, "Trae 模型目录读取失败 (HTTP ${resp.code})")
        val payload = parseJsonObject(resp.body) ?: return null
        val configs = payload.arrOrNull("function_configs") ?: payload.objOrNull("data")?.arrOrNull("function_configs") ?: return null
        val out = LinkedHashMap<String, MutableList<JSONObject>>()
        for (g in configs.objects()) {
            val fn = g.str("function")
            if (fn !in functions) continue
            val list = g.arrOrNull("config_info_list") ?: continue
            val target = out.getOrPut(fn) { ArrayList() }
            for (m in list.objects()) if (m.str("config_name").isNotEmpty()) target.add(m)
        }
        return if (out.values.any { it.isNotEmpty() }) out else null
    }

    private suspend fun singleList(a: JSONObject, base: String, fn: String): List<JSONObject>? {
        val resp = Http.postJson("$base/api/ide/v1/get_detail_param", singleBody(fn), ideHeaders(a))
        if (resp.code == 401) throw UpstreamException(401, "Trae 登录已过期", "authentication_error")
        if (!resp.ok) return null
        val payload = parseJsonObject(resp.body) ?: return null
        val list = payload.arrOrNull("config_info_list") ?: payload.objOrNull("data")?.arrOrNull("config_info_list") ?: return null
        return list.objects().filter { it.str("config_name").isNotEmpty() }
    }

    private suspend fun fetchCatalog(a: JSONObject): List<ModelInfo> {
        val base = modelHost(a)
        val enterprise = isEnterpriseAccount(a)
        val useIdeClient = isCn && !enterprise
        var mine: Map<String, List<JSONObject>>? = null
        var ideLists: Map<String, List<JSONObject>>? = null
        coroutineScope {
            val mineJob = async {
                runCatching { batchLists(a, base, false) }.getOrElse { e ->
                    if (e is UpstreamException && e.status == 401) throw e
                    null
                }
            }
            val ideJob = async {
                if (useIdeClient) runCatching { batchLists(a, base, true) }.getOrNull() else null
            }
            mine = mineJob.await()
            ideLists = ideJob.await()
        }
        val lists = LinkedHashMap<String, MutableList<JSONObject>>()
        if (mine != null) {
            mine!!.forEach { (fn, l) -> lists.getOrPut(fn) { ArrayList() }.addAll(l) }
        } else {
            // 单项回退：并发读取每个 function
            val got = coroutineScope {
                functions.map { fn -> async { fn to runCatching { singleList(a, base, fn) }.getOrElse { e -> if (e is UpstreamException && e.status == 401) throw e; null } } }.awaitAll()
            }
            for ((fn, l) in got) if (l != null) lists.getOrPut(fn) { ArrayList() }.addAll(l)
        }
        if (lists.values.all { it.isEmpty() }) throw UpstreamException(502, "Trae 模型目录为空")
        // CN 额外请求 ideClient 版本目录，补上只有 3.4.x IDE 才有的模型
        val ideOnly = HashSet<String>()
        val ide = ideLists
        if (ide != null) {
            val own = lists.values.flatten().map { it.str("config_name") }.toSet()
            for (fn in functions) {
                val extra = (ide[fn] ?: emptyList()).filter { it.str("config_name") !in own }
                if (extra.isEmpty()) continue
                lists.getOrPut(fn) { ArrayList() }.addAll(extra)
                extra.forEach { ideOnly.add(it.str("config_name")) }
            }
        }
        // 计算每个模型的名称众数（用于选条目）
        val allEntries = ArrayList<Pair<String, JSONObject>>()
        for (fn in functions) for (m in lists[fn] ?: emptyList()) if (chatModel(m)) allEntries.add(fn to m)
        val presets = allEntries.filter { !enterpriseModel(it.second) }.map { it.second.str("config_name") }.toSet()
        fun keyOf(m: JSONObject): String {
            if (enterpriseModel(m) && m.str("config_name") in presets) {
                val provider = m.str("provider").ifEmpty { enterpriseDetail(m)?.str("provider").orEmpty() }.trim().ifEmpty { "enterprise" }
                return "$provider//${m.str("config_name")}"
            }
            return m.str("config_name")
        }
        val names = HashMap<String, MutableMap<String, Int>>()
        for ((_, m) in allEntries) {
            val id = keyOf(m)
            val by = names.getOrPut(id) { LinkedHashMap() }
            val n = nameOf(m)
            by[n] = (by[n] ?: 0) + 1
        }
        val agreed = HashMap<String, String>()
        for ((id, by) in names) {
            val top = by.values.maxOrNull() ?: 0
            val most = by.entries.filter { it.value == top }
            agreed[id] = if (most.size == 1) most[0].key else ""
        }
        fun misnamed(fn: String, m: JSONObject): Boolean {
            val id = keyOf(m)
            val name = nameOf(m)
            if ((names[id]?.size ?: 0) <= 1) return false
            return (lists[fn] ?: emptyList()).any { o -> chatModel(o) && keyOf(o) != id && nameOf(o) == name }
        }
        fun worth(fn: String, m: JSONObject): Int {
            val dev = if (devModel(m) != null) 2 else 0
            val mis = if (misnamed(fn, m)) 0 else 1
            val agree = if (nameOf(m) == agreed[keyOf(m)]) 1 else 0
            val lv = if ((levelsOf(m)?.size ?: 0) > 0) 1 else 0
            return (dev + mis + agree) * 2 + lv
        }
        val chosen = LinkedHashMap<String, Pair<String, JSONObject>>()
        for ((fn, m) in allEntries) {
            val id = keyOf(m)
            val prev = chosen[id]
            if (prev == null || worth(fn, m) > worth(prev.first, prev.second)) chosen[id] = fn to m
        }
        // CN 个人账号按套餐身份过滤（identity_list 不含当前套餐的模型）
        val identity: Int? = if (isCn && !enterprise) runCatching { accountIdentity(a) }.getOrNull() else null
        val now = System.currentTimeMillis()
        val out = ArrayList<ModelInfo>()
        val seen = HashSet<String>()
        val who = a.str("uid").ifEmpty { a.str("name") }.ifEmpty { id }
        for ((id, pair) in chosen) {
            val (fn, m) = pair
            if (identity != null && !enterpriseModel(m)) {
                val ids = identitiesOf(m)
                if (ids != null && identity !in ids) continue
            }
            if (!seen.add(id)) continue
            val info = buildModelInfo(id, fn, m, base, now, ideOnly.contains(m.str("config_name")))
            out.add(info)
            liveEntries["$who|$id"] = JSONObject()
                .put("id", id).put("function", fn).put("config_name", m.str("config_name"))
                .put("model_name", devModel(m)?.str("model_name") ?: "")
                .put("ideClient", ideOnly.contains(m.str("config_name")))
                .put("levels", (levelsOf(m) ?: emptyList()).joinToString(","))
                .put("multimodal", seesOf(m)?.toString() ?: "")
                .put("entry", m)
            // Max 变体
            val entries = ArrayList<JSONObject>()
            entries.add(m)
            for (f in functions) for (o in lists[f] ?: emptyList()) {
                if (o !== m && chatModel(o) && keyOf(o) == id) entries.add(o)
            }
            val max = maxModel(entries)
            if (max != null && !seen.contains("$id-max")) {
                val maxName = max.str("name")
                val maxMost = max.optLong("most", 0)
                val maxWindow = max.optLong("window", 0)
                val maxEntry = max.objOrNull("entry") ?: m
                var maxFn = fn
                for (f in functions) {
                    if ((lists[f] ?: emptyList()).any { it === maxEntry }) { maxFn = f; break }
                }
                val baseInfo = info
                out.add(
                    baseInfo.copy(
                        id = "$id-max",
                        name = "${baseInfo.name} (Max)",
                        contextWindow = maxWindow,
                        maxOutput = if (maxMost > 0) maxMost else baseInfo.maxOutput,
                        extra = baseInfo.extra + mapOf(
                            "function" to maxFn,
                            "config_name" to maxEntry.str("config_name"),
                            "model_name" to maxName,
                            "maxBase" to id,
                            "maxWindow" to maxWindow.toString(),
                        ),
                    )
                )
                seen.add("$id-max")
                liveEntries["$who|$id-max"] = JSONObject()
                    .put("id", "$id-max").put("function", maxFn).put("config_name", maxEntry.str("config_name"))
                    .put("model_name", maxName).put("maxBase", id).put("maxWindow", maxWindow).put("entry", maxEntry)
            }
        }
        return out
    }

    private suspend fun accountIdentity(a: JSONObject): Int? {
        val who = a.str("uid").ifEmpty { a.str("name") }.ifEmpty { id }
        planCache[who]?.let { (at, v) -> if (System.currentTimeMillis() - at < 10 * 60_000L) return v }
        val resp = Http.postJson(
            "${hosts.pay}/trae/api/v2/pay/ide_user_ent_usage",
            JSONObject().put("require_usage", true).put("req_source", 0).toString(),
            ideHeaders(a),
        )
        if (!resp.ok) return null
        val p = parseJsonObject(resp.body) ?: return null
        val packs = p.arrOrNull("user_entitlement_pack_list")?.objects() ?: return null
        val plans = listOf(100 to 100, 6 to 3, 4 to 2, 1 to 1, 8 to 5, 0 to 0)
        val held = packs.filter { it != null && !it.optBoolean("is_hide", false) }.mapNotNull { pack ->
            val type = pack.objOrNull("entitlement_base_info")?.optInt("product_type", -1) ?: -1
            val idx = plans.indexOfFirst { it.first == type }
            if (idx < 0) null else Triple(idx, pack.objOrNull("entitlement_base_info")?.longOrNull("start_time") ?: 0L, plans[idx].second)
        }.sortedWith(compareBy<Triple<Int, Long, Int>> { it.first }.thenByDescending { it.second })
        val identity = held.firstOrNull()?.third ?: 0
        planCache[who] = System.currentTimeMillis() to identity
        return identity
    }

    private fun buildModelInfo(id: String, fn: String, m: JSONObject, base: String, now: Long, ideOnly: Boolean): ModelInfo {
        val display = m.objOrNull("display_config")
        val name = nameOf(m).ifEmpty { id }
        val cw = m.objOrNull("context_window_tokens")
        val csz = m.objOrNull("context_window_size")
        val devCtx = cw?.longOrNull("dev") ?: 0
        val maxCtx = cw?.longOrNull("max") ?: 0
        val sizeMax = csz?.opt("max")?.let { v ->
            when (v) {
                is JSONArray -> v.opt(0)?.toString()?.toDoubleOrNull()?.toLong() ?: 0
                is Number -> v.toLong()
                else -> 0
            }
        } ?: 0L
        var context = when {
            devCtx > 0 -> devCtx
            sizeMax > 0 -> sizeMax
            maxCtx > 0 -> maxCtx
            else -> m.longOrNull("prompt_max_tokens") ?: 0
        }
        if (context <= 0) context = 128_000
        val widened = setOf(
            "deepseek-v4.1-flash", "deepseek-v4-flash", "glm-5.4", "glm-5.3", "glm-5.3-flash",
            "glm-5.3-flashx", "glm-5.2", "doubao-seed-2.1-pro", "doubao-seed-evolving",
        )
        if (isCn && maxCtx > context && id.lowercase() in widened) context = maxCtx
        val detail = if (enterpriseModel(m)) enterpriseDetail(m) else devModel(m)
        val output = detail?.longOrNull("max_tokens") ?: 0
        val vision = seesOf(m) ?: false
        val levels = levelsOf(m)
        val efforts = offered(levels)
        val (rate, rateWas) = traeRateOf(m, now)
        return ModelInfo(
            id = id,
            name = name,
            contextWindow = context,
            maxOutput = output,
            vision = vision,
            reasoning = true,
            tools = true,
            rate = rate,
            rateWas = rateWas,
            free = false,
            efforts = efforts,
            extra = buildMap {
                put("function", fn)
                put("config_name", m.str("config_name"))
                put("model_name", detail?.str("model_name") ?: "")
                put("levels", (levels ?: emptyList()).joinToString(","))
                put("provider", m.str("provider").ifEmpty { detail?.str("provider").orEmpty() })
                put("configSource", m.str("config_source"))
                put("isCustom", if (enterpriseModel(m)) "true" else "false")
                put("promptMax", (detail?.longOrNull("prompt_max_tokens") ?: 0).toString())
                put("multimodal", (seesOf(m)?.toString() ?: ""))
                put("ideOnly", if (ideOnly) "true" else "false")
                put("most", (detail?.longOrNull("max_tokens") ?: 0).toString())
            },
        )
    }

    private fun batchBody(): String = JSONObject()
        .put("functions", JSONArray(functions))
        .put("agent_type", "")
        .put("current_config_info", JSONObject().put("config_name", "").put("is_custom_model", false))
        .put("mode_type", 0)
        .put("access_type", 0)
        .put("ab_force_vids", "")
        .put("ab_autotest_advanced_mode", 0)
        .put("show_custom_model", true)
        .toString()

    private fun singleBody(fn: String): String = JSONObject()
        .put("function", fn)
        .put("config_names", JSONObject.NULL)
        .put("need_prompt", false)
        .put("current_config_info", JSONObject.NULL)
        .put("poly_prompt", true)
        .put("mode_type", JSONObject.NULL)
        .put("agent_type", JSONObject.NULL)
        .toString()

    private fun fallbackModels(): List<ModelInfo> = if (isCn) fallbackCn else fallbackGlobal

    // ---------------------------------------------------------------- usage

    override suspend fun usage(accountId: String): UsageInfo? {
        return try {
            val a = currentAccount(accountId)
            val ent = isEnterpriseAccount(a)
            when {
                isCn && ent -> enterpriseUsage(a)
                isCn -> cnCreditsUsage(a)
                else -> globalDollarUsage(a)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun whenOfMs(v: Any?): Long {
        if (v == null || v == JSONObject.NULL) return 0
        val n = when (v) {
            is Number -> v.toDouble()
            is String -> v.trim().toDoubleOrNull()
            else -> null
        }
        if (n != null && n.isFinite() && n > 0) return if (n < 1e11) (n * 1000).toLong() else n.toLong()
        if (v is String && v.isNotBlank()) {
            return runCatching { java.time.Instant.parse(v).toEpochMilli() }.getOrNull()
                ?: runCatching { java.time.OffsetDateTime.parse(v).toInstant().toEpochMilli() }.getOrNull() ?: 0
        }
        return 0
    }

    private suspend fun cnCreditsUsage(a: JSONObject): UsageInfo? {
        val resp = Http.postJson(
            "${hosts.pay}/trae/api/v2/pay/ide_user_ent_usage",
            JSONObject().put("require_usage", true).put("req_source", 0).toString(),
            ideHeaders(a),
        )
        if (!resp.ok) return null
        val p = parseJsonObject(resp.body) ?: return null
        val plan = if (p.optBoolean("is_credits_billing", false)) "Credits" else "Free"
        val packs = p.arrOrNull("user_entitlement_pack_list")?.objects() ?: emptyList()
        val now = System.currentTimeMillis()
        var limit = 0.0; var used = 0.0; var unlimited = false
        var soonest = 0L; var lapsing = 0.0; var free = false; var live = false
        for (pack in packs) {
            val info = pack.objOrNull("entitlement_base_info") ?: JSONObject()
            val lim = info.objOrNull("quota")?.doubleOrNull("credits_limit") ?: continue
            val u = pack.objOrNull("usage")?.doubleOrNull("credits_amount") ?: 0.0
            if (lim == -1.0) unlimited = true else if (lim >= 0) limit += lim
            if (u > 0) used += u
            val end = whenOfMs(info.opt("end_time") ?: info.opt("expire_time") ?: pack.opt("end_time"))
            val left = lim == -1.0 || (lim > 0 && u < lim)
            if (left && !(end > 0 && end <= now)) live = true
            if (!(end > now && left)) continue
            if (lim > 0 && info.has("charge_amount") && !info.isNull("charge_amount") && info.doubleOrNull("charge_amount") == 0.0) {
                val pt = info.optInt("product_type", -1)
                if (pt != 1 && pt != 2 && pt != 3 && pt != 5 && pt != 100) free = true
            }
            val rest = if (lim == -1.0) 0.0 else maxOf(0.0, lim - maxOf(0.0, u))
            if (soonest == 0L || end < soonest) { soonest = end; lapsing = rest }
            else if (end == soonest) lapsing += rest
        }
        val windows = ArrayList<UsageWindow>()
        if (unlimited) {
            windows.add(UsageWindow("Credits", null, "不限量"))
        } else if (limit > 0) {
            val w = UsageWindow(
                name = "Credits",
                usedPercent = (used * 100 / limit).coerceIn(0.0, 100.0),
                display = "${fmt(used)} / ${fmt(limit)}",
                amount = used,
                limit = limit,
                runsOutAt = if (soonest > 0) soonest else null,
                runsOut = if (lapsing > 0) lapsing else null,
                free = free,
            )
            windows.add(w)
        }
        return UsageInfo(plan = plan, windows = windows)
    }

    private suspend fun globalDollarUsage(a: JSONObject): UsageInfo? {
        val resp = Http.postJson(
            "${payHost(a)}/trae/api/v1/pay/user_current_entitlement_list",
            "{}",
            ideHeaders(a),
        )
        if (!resp.ok) return null
        val p = parseJsonObject(resp.body) ?: return null
        val packs = p.arrOrNull("user_entitlement_pack_list")?.objects() ?: emptyList()
        val pack = packs.firstOrNull { it.objOrNull("usage") != null || it.objOrNull("entitlement_base_info")?.objOrNull("quota") != null }
            ?: return null
        val quota = pack.objOrNull("entitlement_base_info")?.objOrNull("quota") ?: return null
        val limit = (quota.doubleOrNull("basic_usage_limit") ?: 0.0) + (quota.doubleOrNull("bonus_usage_limit") ?: 0.0)
        val used = (pack.objOrNull("usage")?.doubleOrNull("basic_usage_amount") ?: 0.0) +
            (pack.objOrNull("usage")?.doubleOrNull("bonus_usage_amount") ?: 0.0)
        val plan = pack.objOrNull("entitlement_base_info")?.str("display_desc").orEmpty().ifEmpty { "Free" }
        val until = whenOfMs(pack.objOrNull("entitlement_base_info")?.opt("end_time"))
        val windows = if (limit > 0) {
            listOf(
                UsageWindow(
                    name = "Dollar Usage",
                    usedPercent = (used * 100 / limit).coerceIn(0.0, 100.0),
                    display = "$${"%.2f".format(used)} / $${"%.2f".format(limit)}",
                    amount = used,
                    limit = limit,
                    runsOutAt = if (until > 0) until else null,
                )
            )
        } else emptyList()
        return UsageInfo(plan = plan, windows = windows)
    }

    private suspend fun enterpriseUsage(a: JSONObject): UsageInfo? {
        val headers = ideHeaders(a)
        val quotaResp = Http.postJson("${hosts.console}/trae/gtm/tob/api/v1/config/get_personal_quota", "{}", headers)
        if (!quotaResp.ok) return null
        val qp = parseJsonObject(quotaResp.body) ?: return null
        val quota = qp.objOrNull("user_model_quota") ?: return null
        val spend = runCatching {
            Http.postJson("${hosts.console}/trae/gtm/tob/api/v1/config/get_user_model_usage", "{}", headers)
        }.getOrNull()?.let { if (it.ok) parseJsonObject(it.body) else null }
        val core = runCatching {
            Http.postJson("${hosts.console}/trae/gtm/tob/api/v1/config/get_personal_core_data", "{}", headers)
        }.getOrNull()?.let { if (it.ok) parseJsonObject(it.body) else null }
        val windows = ArrayList<UsageWindow>()
        val seatRaw = quota.opt("seat_pool_currency_quota")
        if (seatRaw != null && seatRaw != JSONObject.NULL && seatRaw.toString().isNotEmpty()) {
            val q = seatRaw.toString().toDoubleOrNull()
            if (q != null) {
                if (q < 0 || q >= 1e9) {
                    windows.add(UsageWindow("Seat Usage", null, "不限量"))
                } else if (q > 0) {
                    val uid = quota.str("user_id")
                    var used: Double? = 0.0
                    val list = spend?.arrOrNull("user_usage_list")?.objects()
                    if (list == null) used = null else {
                        val ids = list.map { it.str("user_id") }.filter { it.isNotEmpty() }.toSet()
                        val seats = when {
                            ids.isEmpty() -> list
                            uid.isNotEmpty() -> list.filter { it.str("user_id") == uid }
                            ids.size == 1 -> list.filter { it.str("user_id") == ids.first() }
                            else -> null
                        }
                        if (seats == null) used = null else {
                            var sum = 0.0
                            for (s in seats) {
                                s.objOrNull("in_seat_detail")?.arrOrNull("chat_usage_details")?.objects()?.forEach { d ->
                                    d.doubleOrNull("total_cost_currency")?.takeIf { it > 0 }?.let { sum += it }
                                }
                            }
                            used = sum
                        }
                    }
                    val reset = whenOfMs(core?.objOrNull("Data")?.opt("ResetTime"))
                    windows.add(
                        UsageWindow(
                            name = "Seat Usage",
                            usedPercent = used?.let { (it * 100 / q).coerceIn(0.0, 100.0) },
                            display = if (used == null) "? / ¥${"%.2f".format(q)}" else "¥${"%.2f".format(used)} / ¥${"%.2f".format(q)}",
                            amount = used,
                            limit = q,
                            resetAt = if (reset > 0) reset else null,
                        )
                    )
                }
            }
        }
        val paygo = quota.doubleOrNull("paygo_currency_quota")
        if (paygo != null && paygo > 0 && paygo < 1e9) {
            val usedRaw = core?.objOrNull("Data")?.opt("PayAsYouGoUsed")
            val used = usedRaw?.toString()?.toDoubleOrNull()?.takeIf { it >= 0 }
            windows.add(
                UsageWindow(
                    name = "Pay-as-you-go",
                    usedPercent = used?.let { (it * 100 / paygo).coerceIn(0.0, 100.0) },
                    display = if (used == null) "? / ¥${"%.2f".format(paygo)}" else "¥${"%.2f".format(used)} / ¥${"%.2f".format(paygo)}",
                    amount = used,
                    limit = paygo,
                )
            )
        }
        return UsageInfo(plan = "Enterprise", windows = windows)
    }

    /** Trae CN 每日签到；Global 无签到。 */
    override suspend fun checkin(accountId: String): CheckinResult {
        if (!isCn) return CheckinResult("inactive", "Trae Global 没有每日签到")
        return try {
            val a = currentAccount(accountId)
            val headers = ugHeaders(a)
            val status = Http.postJson("${hosts.auth}/trae/api/v2/ug/checkin_credits/status", JSONObject().put("req_source", 1).toString(), headers)
            val sp = parseJsonObject(status.body) ?: JSONObject()
            if (!status.ok || (sp.opt("code") != null && sp.opt("code").toString() != "0")) {
                return CheckinResult("failed", sp.str("message").ifEmpty { "查询签到状态失败 (HTTP ${status.code})" })
            }
            if (sp.optBoolean("checked_in", false)) {
                return CheckinResult("done", "今日已签到", credit = sp.opt("credits")?.toString()?.toLongOrNull() ?: 0)
            }
            if (!sp.optBoolean("enable", false)) return CheckinResult("inactive", "当前账号未开启签到")
            val claim = Http.postJson("${hosts.auth}/trae/api/v2/ug/checkin_credits/claim", JSONObject().put("req_source", 1).toString(), headers)
            val cp = parseJsonObject(claim.body) ?: JSONObject()
            val code = cp.opt("code")?.toString().orEmpty()
            if (code == "9095") return CheckinResult("ineligible", cp.str("message").ifEmpty { "今日已签到" })
            if (code == "9074") return CheckinResult("ineligible", cp.str("message").ifEmpty { "设备今日无法签到" })
            if (claim.code == 401 || code == "1001") return CheckinResult("failed", cp.str("message").ifEmpty { "登录已过期" })
            if (!claim.ok || (code.isNotEmpty() && code != "0")) {
                return CheckinResult("failed", cp.str("message").ifEmpty { "签到失败 (HTTP ${claim.code})" })
            }
            // 回读状态确认
            val back = Http.postJson("${hosts.auth}/trae/api/v2/ug/checkin_credits/status", JSONObject().put("req_source", 1).toString(), headers)
            val bp = parseJsonObject(back.body) ?: JSONObject()
            if (!back.ok || !bp.optBoolean("checked_in", false)) {
                return CheckinResult("ineligible", bp.str("message").ifEmpty { "签到未生效，请稍后再试" })
            }
            val credit = cp.opt("credits")?.toString()?.toLongOrNull()
                ?: cp.opt("extra_credits")?.toString()?.toLongOrNull()
                ?: bp.opt("credits")?.toString()?.toLongOrNull() ?: 0
            CheckinResult("claimed", "签到成功", credit = credit)
        } catch (e: Exception) {
            CheckinResult("failed", e.message ?: "签到失败")
        }
    }

    private fun ugHeaders(a: JSONObject): Map<String, String> {
        val access = a.str("access")
        return mapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json",
            "Authorization" to "Cloud-IDE-JWT $access",
            "x-device-id" to a.str("deviceId"),
            "x-device-brand" to deviceBrand,
            "x-device-type" to "Windows",
            "x-os-version" to "10.0.22631",
            "x-app-version" to "0.1.69",
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) TRAE-SOLO-CN/0.1.69 Chrome/120.0.6099.291 Electron/28.2.10 Safari/537.36",
        )
    }

    private fun fmt(v: Double): String = if (v == v.toLong().toDouble()) v.toLong().toString() else "%.2f".format(v)

    // ---------------------------------------------------------------- chat

    override suspend fun chat(
        request: JSONObject,
        accountId: String?,
        onDelta: suspend (JSONObject) -> Unit,
    ): ChatOutcome {
        val account = currentAccount(accountId)
        val model = request.str("model")
        val messages = request.arrOrNull("messages")
            ?: throw UpstreamException(400, "only chat completions are served", "invalid_request_error")
        val who = account.str("uid").ifEmpty { account.str("name") }.ifEmpty { id }
        var live = liveEntries["$who|$model"]
        if (live == null) {
            // 目录尚未读取（如刚登录直接调用）：先拉取一次目录
            runCatching { fetchCatalog(account) }
            live = liveEntries["$who|$model"]
        }
        val fn = live?.str("function")?.ifEmpty { null } ?: functions.first()
        val configName = live?.str("config_name")?.ifEmpty { null } ?: model.removeSuffix("-max")
        val modelName = live?.str("model_name").orEmpty()
        val maxBase = live?.str("maxBase").orEmpty()
        val maxWindow = live?.optLong("maxWindow", 0) ?: 0
        val levels = live?.str("levels")?.takeIf { it.isNotEmpty() }?.split(',')
        val sees = live?.str("multimodal")?.let { if (it == "true") true else if (it == "false") false else null }
        val entry = live?.objOrNull("entry")
        val isEnt = entry != null && enterpriseModel(entry)
        val stream = request.optBoolean("stream", false)
        val converted = convertMessages(messages, sees)
        val sessionId = deriveSession(request, account)
        val requestId = Crypto.randomUuid()
        val body = buildChatBody(
            request, fn, configName, modelName, converted, sessionId, requestId,
            levels, sees, entry, isEnt, maxBase, maxWindow,
        )
        val host = modelHost(account)
        val headers = ideHeaders(account, "text/event-stream", ideClient = live?.optBoolean("ideClient", false) ?: false)
        headers["X-Request-ID"] = headers["x-request-id"] ?: Crypto.randomUuid()
        val resp = Http.postJson("$host/api/agent/v3/llm_utils_chat", body.toString(), headers, Http.stream)
        if (!resp.ok) throw mapError(resp, model)
        val id = "chatcmpl-" + Crypto.hex(12)
        val created = System.currentTimeMillis() / 1000
        val out = ChatOutcomeHolder()
        if (stream) {
            streamGateway(resp, model, id, created, onDelta, out)
        } else {
            aggregateGateway(resp, model, id, created, onDelta, out)
        }
        return out.toOutcome()
    }

    private class ChatOutcomeHolder {
        var finish = "stop"
        var prompt = 0L
        var completion = 0L
        var total = 0L
        var cached = 0L
        var reasoning = 0L
        fun toOutcome() = ChatOutcome(finish, prompt, completion, total, cached, reasoning)
    }

    private fun convertMessages(messages: JSONArray, sees: Boolean?): JSONArray {
        val out = JSONArray()
        val vision = sees ?: true
        for (i in 0 until messages.length()) {
            val m = messages.optJSONObject(i) ?: continue
            var role = m.str("role")
            if (role == "developer") role = "system"
            if (role != "system" && role != "assistant" && role != "tool") role = "user"
            val content = m.opt("content")
            val parts = JSONArray()
            when (content) {
                is String -> if (content.isNotEmpty()) parts.put(JSONObject().put("type", "text").put("text", content))
                is JSONArray -> {
                    for (j in 0 until content.length()) {
                        val part = content.opt(j)
                        when (part) {
                            is String -> if (part.isNotEmpty()) parts.put(JSONObject().put("type", "text").put("text", part))
                            is JSONObject -> {
                                when (part.str("type")) {
                                    "text", "input_text" -> {
                                        val t = part.str("text")
                                        if (t.isNotEmpty()) parts.put(JSONObject().put("type", "text").put("text", t))
                                    }
                                    "image_url", "input_image" -> {
                                        val iu = part.opt("image_url")
                                        val url = when (iu) {
                                            is String -> iu
                                            is JSONObject -> iu.str("url").ifEmpty { iu.str("image_url") }
                                            else -> part.str("url")
                                        }
                                        if (url.isNotEmpty()) {
                                            if (vision) parts.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", url)))
                                            else parts.put(JSONObject().put("type", "text").put("text", "[an image, which this model can't see]"))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val toolCalls = m.arrOrNull("tool_calls")
            val msg = JSONObject().put("role", role)
            if (role == "tool") {
                msg.put("tool_call_id", m.str("tool_call_id"))
            }
            if (role == "assistant" && toolCalls != null && toolCalls.length() > 0) {
                val calls = JSONArray()
                for (j in 0 until toolCalls.length()) {
                    val tc = toolCalls.optJSONObject(j) ?: continue
                    val fn = tc.objOrNull("function") ?: continue
                    val name = fn.str("name").trim()
                    if (name.isEmpty()) continue
                    calls.put(
                        JSONObject().put("id", tc.str("id").ifEmpty { "call_$j" }).put("type", "function")
                            .put("function_call", JSONObject().put("name", name).put("arguments", fn.str("arguments").ifEmpty { "{}" }))
                    )
                }
                if (calls.length() > 0) msg.put("tool_calls", calls)
            }
            if (parts.length() > 0) msg.put("content", parts)
            else if (role == "assistant" && msg.has("tool_calls")) msg.put("content", JSONObject.NULL)
            else if (role == "tool") msg.put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "(no output)")))
            else msg.put("content", JSONArray())
            if (role != "tool" && role != "assistant" && parts.length() == 0) continue
            out.put(msg)
        }
        return out
    }

    private fun buildChatBody(
        request: JSONObject,
        fn: String,
        configName: String,
        modelName: String,
        messages: JSONArray,
        sessionId: String,
        requestId: String,
        levels: List<String>?,
        sees: Boolean?,
        entry: JSONObject?,
        isEnterprise: Boolean,
        maxBase: String,
        maxWindow: Long,
    ): JSONObject {
        val body = JSONObject()
            .put("messages", messages)
            .put("function", fn)
            .put("config_name", configName)
            .put("model", configName)
            .put("stream", true)
            .put("request_id", requestId)
            .put("session_id", sessionId)
            .put("conversation_id", sessionId)
        if (modelName.isNotEmpty()) body.put("model_name", modelName)
        val effort = request.strOrNull("reasoning_effort") ?: request.strOrNull("reasoningEffort")
        effortOf(levels, effort)?.let { body.put("reasoning_effort", it) }
        // max_tokens：按上游 __dev 的 max_tokens 上限裁剪；未指定时发送上限
        val most = if (isEnterprise) {
            (entry?.let { enterpriseDetail(it)?.longOrNull("max_tokens") } ?: 0).toLong()
        } else {
            (entry?.let { devModel(it)?.longOrNull("max_tokens") } ?: 0).toLong()
        }
        val asked = request.longOrNull("max_completion_tokens") ?: request.longOrNull("max_tokens")
        if (asked != null && asked > 0) {
            body.put("max_tokens", if (most > 0) minOf(asked, most) else asked)
        } else if (most > 0) {
            body.put("max_tokens", most)
        }
        if (maxWindow > 0) {
            body.put("user_message_context", JSONObject().put("model_info",
                JSONObject().put("prompt_max_tokens", maxWindow - (body.longOrNull("max_tokens") ?: 0))))
        }
        if (isEnterprise && entry != null) {
            body.put("config_source", 2)
            body.put("is_custom_model", true)
            val provider = entry.str("provider").ifEmpty { enterpriseDetail(entry)?.str("provider").orEmpty() }
            if (provider.isNotEmpty()) body.put("provider", provider)
        }
        request.optDouble("temperature")?.let { if (!it.isNaN()) body.put("temperature", it) }
        val tools = request.arrOrNull("tools")
        val toolChoice = request.strOrNull("tool_choice")
        if (tools != null && tools.length() > 0 && toolChoice != "none") {
            val outTools = JSONArray()
            for (i in 0 until tools.length()) {
                val t = tools.optJSONObject(i) ?: continue
                val f = t.objOrNull("function") ?: t
                val name = f.str("name")
                if (name.isEmpty()) continue
                val params = f.opt("parameters")
                val paramsStr = when (params) {
                    is String -> params
                    is JSONObject -> params.toString()
                    else -> "{}"
                }
                outTools.put(
                    JSONObject().put("type", "function").put(
                        "function",
                        JSONObject().put("name", name).put("description", f.str("description")).put("parameters", paramsStr)
                    )
                )
            }
            if (outTools.length() > 0) {
                body.put("tools", outTools)
                if (!toolChoice.isNullOrEmpty()) body.put("tool_choice", toolChoice)
            }
            val parallel = request.opt("parallel_tool_calls")
            if (parallel is Boolean) body.put("parallel_tool_calls", parallel)
        }
        return body
    }

    private fun deriveSession(request: JSONObject, account: JSONObject): String {
        val accountKey = account.str("uid").ifEmpty { account.str("name") }.trim()
        val messages = request.arrOrNull("messages")
        var text = ""
        if (messages != null) {
            val first = messages.objects().firstOrNull { it.str("role") == "user" }
            if (first != null) text = contentText(first.opt("content")).trim()
        }
        if (text.isEmpty()) return Crypto.randomUuid()
        val key = "magpie-trae-first|$accountKey|$text"
        val hash = Crypto.sha256("$sessionSalt|$key".toByteArray(Charsets.UTF_8))
        return Crypto.uuidV4FromHash(hash)
    }

    private fun contentText(content: Any?): String = when (content) {
        is String -> content
        is JSONArray -> (0 until content.length()).joinToString("\n") { i ->
            val p = content.opt(i)
            when (p) {
                is String -> p
                is JSONObject -> if (p.str("type") in listOf("text", "input_text", "")) p.str("text") else ""
                else -> ""
            }
        }
        else -> ""
    }

    private fun eventName(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        val snake = s.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2")
        return snake.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').lowercase()
    }

    private suspend fun streamGateway(
        resp: HttpResp,
        requestedModel: String,
        id: String,
        created: Long,
        onDelta: suspend (JSONObject) -> Unit,
        out: ChatOutcomeHolder,
    ) {
        val reader = SseReader(resp.body.byteInputStream())
        var sentRole = false
        var fullText = StringBuilder()
        val textBuffer = StringBuilder()
        try {
            while (true) {
                val ev = reader.next() ?: break
                val data = ev.data.trim()
                if (data.isEmpty()) continue
                if (data == "[DONE]") break
                val obj = parseJsonObject(data)
                if (obj == null) continue
                var event = eventName(ev.event)
                if (event.isEmpty()) event = eventName(obj.str("event").ifEmpty { obj.str("type") })
                val d = obj
                val deltaObj = d.objOrNull("delta")
                // 错误
                val isAnswerEvent = event in setOf("", "output", "message", "delta", "content", "text", "answer", "chunk", "output_delta", "message_delta")
                if (event == "error" || (!isAnswerEvent && d.truthy("code") && d.str("message").isNotEmpty() &&
                            d.str("response").isEmpty() && d.str("content").isEmpty())) {
                    val msg = d.str("message").ifEmpty { "Trae returned an error" }
                    throw UpstreamException(502, msg, "api_error")
                }
                if (event == "token_usage") {
                    applyUsage(d.objOrNull("usage") ?: d, out)
                    continue
                }
                if (event in setOf("done", "response_done", "stream_done")) {
                    d.objOrNull("usage")?.let { applyUsage(it, out) }
                    val fr = finishOf(d)
                    if (fr.isNotEmpty()) out.finish = fr
                    break
                }
                if (!isAnswerEvent) continue
                if (!sentRole) {
                    sentRole = true
                    onDelta(chunk(id, created, requestedModel, JSONObject().put("role", "assistant").put("content", "")))
                }
                // reasoning
                val reasoning = firstNonEmptyString(
                    d.strOrNull("reasoning_content"), d.strOrNull("reasoning"),
                    deltaObj?.strOrNull("reasoning_content"), deltaObj?.strOrNull("reasoning"),
                )
                if (reasoning != null) {
                    onDelta(chunk(id, created, requestedModel, JSONObject().put("reasoning_content", reasoning)))
                }
                // text
                val text = firstString(
                    d.strOrNull("response"), d.strOrNull("content"),
                    deltaObj?.strOrNull("content"), (d.opt("delta") as? String),
                )
                if (text != null && !text.startsWith("Building prompt:") && !text.startsWith("Completed building prompt")) {
                    if (text.isNotEmpty()) {
                        fullText.append(text)
                        onDelta(chunk(id, created, requestedModel, JSONObject().put("content", text)))
                    }
                }
                // tool calls
                d.arrOrNull("tool_calls")?.let { tcs ->
                    val deltaCalls = JSONArray()
                    for (i in 0 until tcs.length()) {
                        val tc = tcs.optJSONObject(i) ?: continue
                        val f = tc.objOrNull("function") ?: tc.objOrNull("function_call") ?: tc
                        val name = (f.strOrNull("name") ?: tc.strOrNull("tool_name") ?: "").trim()
                        if (name.isEmpty()) continue
                        val args = when (val a = f.opt("arguments") ?: f.opt("args") ?: tc.opt("params") ?: tc.opt("input") ?: tc.opt("parameters")) {
                            null -> ""
                            is String -> a
                            else -> a.toString()
                        }
                        val callId = tc.str("id").ifEmpty { tc.str("tool_call_id") }
                        deltaCalls.put(
                            JSONObject().put("index", i)
                                .put("id", callId.ifEmpty { "call_" + Crypto.hex(12) })
                                .put("type", "function")
                                .put("function", JSONObject().put("name", name).put("arguments", args))
                        )
                    }
                    if (deltaCalls.length() > 0) {
                        onDelta(chunk(id, created, requestedModel, JSONObject().put("tool_calls", deltaCalls)))
                        if (out.finish == "stop") out.finish = "tool_calls"
                    }
                }
                d.objOrNull("usage")?.let { applyUsage(it, out) }
                val fr = finishOf(d)
                if (fr.isNotEmpty()) out.finish = fr
            }
        } finally {
            reader.close()
        }
        if (out.finish == "stop" && fullText.isEmpty()) out.finish = "stop"
        onDelta(
            JSONObject().put("id", id).put("object", "chat.completion.chunk").put("created", created)
                .put("model", requestedModel)
                .put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject()).put("finish_reason", out.finish)))
        )
        if (out.prompt > 0 || out.completion > 0) {
            onDelta(
                JSONObject().put("id", id).put("object", "chat.completion.chunk").put("created", created)
                    .put("model", requestedModel).put("choices", JSONArray())
                    .put("usage", JSONObject().put("prompt_tokens", out.prompt).put("completion_tokens", out.completion)
                        .put("total_tokens", out.total)
                        .put("prompt_tokens_details", JSONObject().put("cached_tokens", out.cached)))
            )
        }
    }

    private suspend fun aggregateGateway(
        resp: HttpResp,
        requestedModel: String,
        id: String,
        created: Long,
        onDelta: suspend (JSONObject) -> Unit,
        out: ChatOutcomeHolder,
    ) {
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val calls = ArrayList<JSONObject>()
        val reader = SseReader(resp.body.byteInputStream())
        try {
            while (true) {
                val ev = reader.next() ?: break
                val data = ev.data.trim()
                if (data.isEmpty()) continue
                if (data == "[DONE]") break
                val d = parseJsonObject(data) ?: continue
                var event = eventName(ev.event)
                if (event.isEmpty()) event = eventName(d.str("event").ifEmpty { d.str("type") })
                val deltaObj = d.objOrNull("delta")
                val isAnswer = event in setOf("", "output", "message", "delta", "content", "text", "answer", "chunk", "output_delta", "message_delta")
                if (event == "error") throw UpstreamException(502, d.str("message").ifEmpty { "Trae returned an error" }, "api_error")
                if (event == "token_usage") { applyUsage(d.objOrNull("usage") ?: d, out); continue }
                if (event in setOf("done", "response_done", "stream_done")) {
                    d.objOrNull("usage")?.let { applyUsage(it, out) }
                    val fr = finishOf(d)
                    if (fr.isNotEmpty()) out.finish = fr
                    break
                }
                if (!isAnswer) continue
                firstNonEmptyString(d.strOrNull("reasoning_content"), d.strOrNull("reasoning"), deltaObj?.strOrNull("reasoning_content"), deltaObj?.strOrNull("reasoning"))
                    ?.let { reasoning.append(it) }
                firstString(d.strOrNull("response"), d.strOrNull("content"), deltaObj?.strOrNull("content"), d.opt("delta") as? String)
                    ?.let { if (it.isNotEmpty() && !it.startsWith("Building prompt:") && !it.startsWith("Completed building prompt")) text.append(it) }
                d.arrOrNull("tool_calls")?.objects()?.forEach { tc ->
                    val f = tc.objOrNull("function") ?: tc.objOrNull("function_call") ?: tc
                    val name = (f.strOrNull("name") ?: tc.strOrNull("tool_name") ?: "").trim()
                    if (name.isEmpty()) return@forEach
                    val args = when (val a = f.opt("arguments") ?: f.opt("args") ?: tc.opt("params") ?: tc.opt("input") ?: tc.opt("parameters")) {
                        null -> "{}"
                        is String -> a
                        else -> a.toString()
                    }
                    calls.add(
                        JSONObject().put("id", tc.str("id").ifEmpty { "call_" + Crypto.hex(12) }).put("type", "function")
                            .put("function", JSONObject().put("name", name).put("arguments", args))
                    )
                }
                d.objOrNull("usage")?.let { applyUsage(it, out) }
                val fr = finishOf(d)
                if (fr.isNotEmpty()) out.finish = fr
            }
        } finally {
            reader.close()
        }
        val message = JSONObject().put("role", "assistant")
        message.put("content", if (text.isNotEmpty()) text.toString() else if (calls.isNotEmpty()) JSONObject.NULL else "")
        if (reasoning.isNotEmpty()) message.put("reasoning_content", reasoning.toString())
        if (calls.isNotEmpty()) {
            val arr = JSONArray()
            calls.forEach { arr.put(it) }
            message.put("tool_calls", arr)
            if (out.finish == "stop") out.finish = "tool_calls"
        }
        onDelta(
            JSONObject().put("id", id).put("object", "chat.completion.chunk").put("created", created)
                .put("model", requestedModel)
                .put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", message).put("finish_reason", out.finish)))
                .apply {
                    if (out.prompt > 0 || out.completion > 0) {
                        put("usage", JSONObject().put("prompt_tokens", out.prompt).put("completion_tokens", out.completion)
                            .put("total_tokens", out.total)
                            .put("prompt_tokens_details", JSONObject().put("cached_tokens", out.cached)))
                    }
                }
        )
    }

    private fun applyUsage(u: JSONObject, out: ChatOutcomeHolder) {
        val prompt = u.longOrNull("prompt_tokens") ?: u.longOrNull("input_tokens")
            ?: u.longOrNull("promptTokens") ?: u.longOrNull("inputTokens") ?: 0
        val completion = u.longOrNull("completion_tokens") ?: u.longOrNull("output_tokens")
            ?: u.longOrNull("completionTokens") ?: u.longOrNull("outputTokens") ?: 0
        if (prompt == 0L && completion == 0L) return
        val total = u.longOrNull("total_tokens") ?: u.longOrNull("totalTokens") ?: (prompt + completion)
        val cached = u.objOrNull("prompt_tokens_details")?.longOrNull("cached_tokens")
            ?: u.objOrNull("input_tokens_details")?.longOrNull("cached_tokens")
            ?: u.longOrNull("prompt_cache_hit_tokens") ?: u.longOrNull("cached_tokens") ?: 0
        out.prompt = prompt
        out.completion = completion
        out.total = if (total > 0) total else prompt + completion
        out.cached = cached
        out.reasoning = u.longOrNull("reasoning_tokens")
            ?: u.objOrNull("completion_tokens_details")?.longOrNull("reasoning_tokens") ?: 0
    }

    private fun finishOf(d: JSONObject): String {
        val raw = (d.strOrNull("finish_reason") ?: d.strOrNull("stop_reason") ?: d.strOrNull("finishReason") ?: "").lowercase()
        return when (raw) {
            "length", "max_tokens", "max_output_tokens", "max_length" -> "length"
            "content_filter", "sensitive" -> "content_filter"
            "stop" -> "stop"
            "tool_calls", "tool_use" -> "tool_calls"
            else -> ""
        }
    }

    private fun firstNonEmptyString(vararg vals: String?): String? =
        vals.firstOrNull { !it.isNullOrEmpty() }

    private fun firstString(vararg vals: String?): String? {
        for (v in vals) if (v != null) return v
        return null
    }

    private fun chunk(id: String, created: Long, model: String, delta: JSONObject): JSONObject =
        JSONObject().put("id", id).put("object", "chat.completion.chunk").put("created", created)
            .put("model", model)
            .put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", delta).put("finish_reason", JSONObject.NULL)))

    private fun mapError(resp: HttpResp, model: String): UpstreamException {
        val payload = parseJsonObject(resp.body)
        val err = payload?.objOrNull("error")
        val code = err?.opt("code") ?: payload?.opt("code")
        val msg = (err?.str("message") ?: payload?.str("message") ?: payload?.str("msg") ?: "")
            .ifEmpty { resp.body.take(300).ifEmpty { "HTTP ${resp.code}" } }
        val codeStr = code?.toString().orEmpty()
        val authExpired = resp.code == 401 || codeStr == "1001" || (!isCn && codeStr == "20101") ||
            (resp.code == 403 && Regex("未登录|无效|token|jwt|unauthori|invalid", RegexOption.IGNORE_CASE).containsMatchIn(msg))
        return when {
            authExpired -> UpstreamException(401, "Trae 登录已过期：$msg", "authentication_error")
            codeStr in setOf("4008", "4011") || resp.code == 429 || resp.code == 403 -> UpstreamException(429, msg, "rate_limit_error", code)
            else -> UpstreamException(resp.code.coerceAtLeast(400), msg, "api_error", code)
        }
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
