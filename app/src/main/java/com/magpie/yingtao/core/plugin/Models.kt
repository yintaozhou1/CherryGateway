package com.magpie.yingtao.core.plugin

/** 模型能力描述（插件上游模型目录的统一模型）。 */
data class ModelInfo(
    val id: String,
    val name: String,
    val contextWindow: Long = 0,
    val maxOutput: Long = 0,
    val vision: Boolean = false,
    val reasoning: Boolean = false,
    val tools: Boolean = true,
    val rate: Double? = null,
    val rateWas: Double? = null,
    val free: Boolean = false,
    val efforts: List<String> = emptyList(),
    val defaultEffort: String? = null,
    val extra: Map<String, String> = emptyMap(),
)

data class AccountInfo(
    val providerId: String,
    val accountId: String,
    val displayName: String,
    val uid: String = "",
    val loginType: String = "oauth",
    val detail: String = "",
    val plan: String = "",
    val balance: String = "",
    val expiresAt: Long = 0,
)

data class CheckinResult(
    val outcome: String = "inactive",
    val message: String = "",
    val credit: Long = 0,
    val streak: Long = 0,
)

data class LoginMethod(
    val id: String,
    val label: String,
    val description: String,
    val kind: LoginKind,
    val needsInput: Boolean = false,
    val inputHint: String = "",
)

/** 插件选项（上游 magpie 插件的 option：默认开启，可关闭）。 */
data class ProviderOption(
    val key: String,
    val label: String,
    val description: String,
    val default: Boolean = true,
)

enum class LoginKind { BROWSER, API_KEY, TOKEN, PASSWORD, PHONE_PASSWORD, PASTE_CALLBACK }

data class LoginStartResult(
    val url: String,
    val instructions: String,
    val mode: String = "auto",
)

data class UsageWindow(
    val name: String,
    val usedPercent: Double? = null,
    val display: String = "",
    val resetAt: Long? = null,
    val amount: Double? = null,
    val limit: Double? = null,
    val runsOutAt: Long? = null,
    val runsOut: Double? = null,
    val free: Boolean = false,
    val aside: Boolean = false,
)

data class UsageInfo(
    val plan: String = "",
    val balance: String = "",
    val windows: List<UsageWindow> = emptyList(),
)

/** 插件抽象：WorkBuddy / Raccoon / Trae 等上游提供方。 */
interface UpstreamProvider {
    val id: String
    val name: String
    val version: String
    val description: String
    val iconRes: Int
    val loginMethods: List<LoginMethod>

    /** 插件级选项（在网关页按插件展示，默认开启，可单独关闭）。 */
    val options: List<ProviderOption> get() = emptyList()

    fun accounts(): List<AccountInfo>
    suspend fun models(accountId: String? = null): List<ModelInfo>
    suspend fun usage(accountId: String): UsageInfo?
    suspend fun checkin(accountId: String): CheckinResult = CheckinResult("inactive", "该插件不支持签到")
    suspend fun logout(accountId: String)
    fun saveAccount(account: org.json.JSONObject)

    /**
     * 执行一次聊天请求。
     * @param request 已规范化的 OpenAI Chat Completions 请求 JSON
     * @param onDelta 流式增量回调（原生 OpenAI chat.completion.chunk JSON 对象）
     * @param accountId 指定账号（空为默认第一个账号）
     * @return 最终 usage（若上游返回）与 finish_reason
     */
    suspend fun chat(
        request: org.json.JSONObject,
        accountId: String? = null,
        onDelta: suspend (org.json.JSONObject) -> Unit,
    ): ChatOutcome

    /** 模型是否支持该请求（可选校验）。 */
    fun supportsModel(modelId: String): Boolean = true
}

data class ChatOutcome(
    val finishReason: String = "stop",
    val promptTokens: Long = 0,
    val completionTokens: Long = 0,
    val totalTokens: Long = 0,
    val cachedTokens: Long = 0,
    val reasoningTokens: Long = 0,
    val firstTokenMs: Long = 0,
)

class UpstreamException(
    val status: Int,
    message: String,
    val errorType: String = "api_error",
    val code: Any? = null,
) : Exception(message)
