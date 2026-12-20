package com.magpie.yingtao.core.gateway

import com.magpie.yingtao.core.log.LogCategory
import com.magpie.yingtao.core.log.LogEntry
import com.magpie.yingtao.core.log.LogStore
import com.magpie.yingtao.core.plugin.ChatOutcome
import com.magpie.yingtao.core.plugin.ModelInfo
import com.magpie.yingtao.core.plugin.ProviderRegistry
import com.magpie.yingtao.core.plugin.UpstreamException
import com.magpie.yingtao.core.plugin.UpstreamProvider
import com.magpie.yingtao.core.store.gatewaySettings
import com.magpie.yingtao.core.util.Crypto
import com.magpie.yingtao.core.util.arrOrNull
import com.magpie.yingtao.core.util.objOrNull
import com.magpie.yingtao.core.util.objects
import com.magpie.yingtao.core.util.parseJsonObject
import com.magpie.yingtao.core.util.str
import com.magpie.yingtao.core.util.strOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/**
 * 本地 HTTP 网关（原生 Kotlin 实现）。
 * 兼容 OpenAI Chat Completions / Anthropic Messages / 模型列表，并把请求路由到各上游插件。
 */
class GatewayServer {
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pool = Executors.newCachedThreadPool()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _startedAt = MutableStateFlow(0L)
    val startedAt: StateFlow<Long> = _startedAt.asStateFlow()

    private val _activeConnections = MutableStateFlow(0)
    val activeConnections: StateFlow<Int> = _activeConnections.asStateFlow()

    private val modelCache = HashMap<String, Pair<Long, List<ModelInfo>>>()
    private val modelCacheLock = Any()

    val address: String
        get() = "127.0.0.1:${gatewaySettings.port}"

    fun start() {
        if (_running.value) return
        val port = gatewaySettings.port
        try {
            val socket = ServerSocket()
            socket.reuseAddress = true
            socket.bind(java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
            serverSocket = socket
            _startedAt.value = System.currentTimeMillis()
            _running.value = true
            acceptJob = scope.launch {
                acceptLoop(socket)
            }
            addSystemLog("网关已启动，监听 $address")
        } catch (e: Exception) {
            addSystemLog("网关启动失败：${e.message}", LogCategory.ERROR)
            _running.value = false
        }
    }

    fun stop() {
        if (!_running.value) return
        runCatching { acceptJob?.cancel() }
        runCatching { serverSocket?.close() }
        serverSocket = null
        _running.value = false
        val run = if (_startedAt.value > 0) System.currentTimeMillis() - _startedAt.value else 0
        gatewaySettings.totalRunMs = gatewaySettings.totalRunMs + run
        _startedAt.value = 0
        addSystemLog("网关已停止")
    }

    private suspend fun acceptLoop(socket: ServerSocket) {
        while (_running.value) {
            val client = try {
                socket.accept()
            } catch (_: Exception) {
                break
            }
            scope.launch { handleClient(client) }
        }
    }

    private suspend fun handleClient(socket: Socket) {
        _activeConnections.value = _activeConnections.value + 1
        try {
            socket.soTimeout = 30_000
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val req = readRequest(input) ?: return
            route(req, output)
            output.flush()
        } catch (_: Exception) {
        } finally {
            runCatching { socket.close() }
            _activeConnections.value = (_activeConnections.value - 1).coerceAtLeast(0)
        }
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private fun readRequest(input: InputStream): HttpRequest? {
        val headerBytes = ByteArrayOutputStream()
        var last4 = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            headerBytes.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) break
            if (headerBytes.size() > 64 * 1024) return null
        }
        val headerText = headerBytes.toString(Charsets.UTF_8.name())
        val lines = headerText.split("\r\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val parts = lines[0].split(" ")
        if (parts.size < 2) return null
        val method = parts[0]
        val path = parts[1].substringBefore('?')
        val headers = HashMap<String, String>()
        for (line in lines.drop(1)) {
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        val body = if (contentLength > 0) {
            val buf = ByteArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val n = input.read(buf, read, contentLength - read)
                if (n < 0) break
                read += n
            }
            String(buf, 0, read, Charsets.UTF_8)
        } else ""
        return HttpRequest(method, path, headers, body)
    }

    private fun writeResponse(
        output: OutputStream,
        status: Int,
        contentType: String,
        body: String,
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 $status ${statusText(status)}\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(head.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun writeJson(output: OutputStream, status: Int, obj: Any) {
        writeResponse(output, status, "application/json; charset=utf-8", obj.toString())
    }

    private fun writeError(output: OutputStream, status: Int, message: String, type: String = "api_error", code: Any? = null) {
        writeJson(
            output, status,
            JSONObject().put(
                "error",
                JSONObject().put("message", message).put("type", type).put("code", code ?: JSONObject.NULL)
            )
        )
    }

    private fun statusText(code: Int): String = when (code) {
        200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"
        404 -> "Not Found"; 405 -> "Method Not Allowed"; 429 -> "Too Many Requests"
        500 -> "Internal Server Error"; 502 -> "Bad Gateway"; 503 -> "Service Unavailable"
        else -> "OK"
    }

    private suspend fun route(req: HttpRequest, output: OutputStream) {
        val path = req.path
        if (req.method == "OPTIONS") {
            writeResponse(output, 204, "text/plain", "")
            return
        }
        if (path == "/" || path == "/health") {
            writeJson(output, 200, JSONObject().put("status", "ok").put("gateway", "樱桃网关").put("running", _running.value))
            return
        }
        if (path == "/v1/models" && req.method == "GET") {
            handleModels(req, output)
            return
        }
        if ((path == "/v1/chat/completions" || path == "/v1/messages") && req.method == "POST") {
            handleChat(req, output, anthropic = path == "/v1/messages")
            return
        }
        if (path.startsWith("/v1/")) {
            writeError(output, 404, "Not Found: $path", "invalid_request_error")
            return
        }
        writeError(output, 404, "Not Found", "invalid_request_error")
    }

    private fun checkAuth(req: HttpRequest): Boolean {
        if (!gatewaySettings.keyEnabled) return true
        val key = gatewaySettings.localKey
        val auth = req.headers["authorization"].orEmpty()
        val bearer = auth.removePrefix("Bearer ").removePrefix("bearer ").trim()
        val xApiKey = req.headers["x-api-key"].orEmpty().trim()
        return bearer == key || xApiKey == key
    }

    private suspend fun handleModels(req: HttpRequest, output: OutputStream) {
        if (!checkAuth(req)) {
            writeError(output, 401, "Invalid API key", "authentication_error")
            return
        }
        val data = JSONArray()
        val whiteOn = gatewaySettings.whitelistEnabled()
        val white = gatewaySettings.whitelist()
        for (provider in ProviderRegistry.providers) {
            val models = modelsFor(provider)
            for (m in models) {
                if (whiteOn && "${provider.id}/${m.id}" !in white) continue
                data.put(
                    JSONObject()
                        .put("id", "${provider.id}/${m.id}")
                        .put("object", "model")
                        .put("created", 0)
                        .put("owned_by", provider.id)
                        .put("name", m.name)
                        .put("provider", provider.name)
                        .put("context_window", m.contextWindow)
                        .put("max_output", m.maxOutput)
                        .put("vision", m.vision)
                        .put("reasoning", m.reasoning)
                        .put("rate", m.rate ?: JSONObject.NULL)
                )
            }
        }
        writeJson(output, 200, JSONObject().put("object", "list").put("data", data))
    }

    private suspend fun modelsFor(provider: UpstreamProvider): List<ModelInfo> {
        synchronized(modelCacheLock) {
            modelCache[provider.id]?.let { (at, list) ->
                if (System.currentTimeMillis() - at < 60_000) return list
            }
        }
        val list = runCatching { provider.models(null) }.getOrDefault(emptyList())
        synchronized(modelCacheLock) { modelCache[provider.id] = System.currentTimeMillis() to list }
        return list
    }

    private suspend fun handleChat(req: HttpRequest, output: OutputStream, anthropic: Boolean) {
        if (!checkAuth(req)) {
            writeError(output, 401, "Invalid API key", "authentication_error")
            return
        }
        val start = System.currentTimeMillis()
        val body = parseJsonObject(req.body)
        if (body == null) {
            writeError(output, 400, "Invalid JSON body", "invalid_request_error")
            return
        }
        val modelRef = body.str("model")
        if (modelRef.isEmpty()) {
            writeError(output, 400, "model is required", "invalid_request_error")
            return
        }
        val (providerId, modelId) = splitModelRef(modelRef)
        val provider = ProviderRegistry.byId(providerId)
        if (provider == null) {
            writeError(output, 404, "Unknown provider: $providerId", "invalid_request_error")
            return
        }
        // 模型白名单
        if (gatewaySettings.whitelistEnabled()) {
            val white = gatewaySettings.whitelist()
            if (modelRef !in white && "$providerId/$modelId" !in white) {
                writeError(output, 403, "模型 $modelRef 不在白名单中", "permission_error")
                return
            }
        }
        val openaiRequest = if (anthropic) anthropicToOpenAi(body, modelRef) else body
        openaiRequest.put("model", modelId)
        val stream = openaiRequest.optBoolean("stream", false)
        gatewaySettings.totalRequests = gatewaySettings.totalRequests + 1
        val id = "chatcmpl-" + Crypto.hex(12)
        val created = System.currentTimeMillis() / 1000

        // 多账号路由：按策略与会话保持排定账号顺序
        val accounts = provider.accounts()
        val convKey = RoutingEngine.conversationKey(req.headers, openaiRequest.arrOrNull("messages"))
        val turn = RoutingEngine.turnCount(openaiRequest.arrOrNull("messages"))
        val orderedAccounts = if (accounts.size > 1) {
            RoutingEngine.order(provider, accounts, modelId, convKey, turn)
        } else accounts.map { it.accountId }
        val candidates: List<String?> = if (orderedAccounts.isEmpty()) listOf(null) else orderedAccounts
        // 后台刷新额度（不阻塞本次请求）
        if (accounts.size > 1) {
            scope.launch {
                accounts.forEach { acc -> RoutingEngine.refreshUsage(provider, acc.accountId) }
            }
        }
        var usedAccount: String? = null
        var firstTokenAt = 0L
        var contentChars = 0
        var headSent = false
        val chunks = ArrayList<JSONObject>()
        var outcome = ChatOutcome()
        var lastError: UpstreamException? = null
        try {
            for (candidate in candidates) {
                try {
                    outcome = provider.chat(openaiRequest, candidate) { delta ->
                        usedAccount = candidate
                        if (firstTokenAt == 0L) firstTokenAt = System.currentTimeMillis()
                        val choices = delta.arrOrNull("choices")
                        if (choices != null && choices.length() > 0) {
                            val d = choices.optJSONObject(0)?.objOrNull("delta")
                            d?.str("content")?.let { contentChars += it.length }
                            d?.str("reasoning_content")?.let { contentChars += it.length }
                        }
                        if (stream) {
                            if (!headSent) {
                                headSent = true
                                if (anthropic) writeAnthropicSseHead(output, id, modelRef) else writeSseHead(output)
                            }
                            if (!anthropic) writeSseChunk(output, delta) else writeAnthropicSseChunk(output, delta, id)
                        } else {
                            chunks.add(delta)
                        }
                    }
                    if (candidate != null) {
                        RoutingEngine.markSuccess(providerId, candidate)
                        RoutingEngine.recordOutcome(providerId, candidate, outcome.completionTokens, firstTokenAt - start, System.currentTimeMillis() - start)
                        RoutingEngine.noteTurn("${providerId}/$modelId", convKey, turn)
                        RoutingEngine.recordAffinity(
                            "${providerId}/$modelId", convKey, candidate, outcome.cachedTokens, outcome.promptTokens, turn,
                        )
                    }
                    lastError = null
                    break
                } catch (e: UpstreamException) {
                    lastError = e
                    if (candidate != null && (e.status == 429 || e.status == 401 || e.status == 403 || e.status >= 500)) {
                        RoutingEngine.markFailure(providerId, candidate, e.status, modelId)
                    }
                    // 已经输出到客户端后不再切换账号
                    if (headSent) throw e
                    // 401/403/429/5xx 切换到下一个账号；其他 4xx 直接返回
                    val retryable = e.status == 401 || e.status == 403 || e.status == 429 || e.status >= 500
                    if (!retryable || candidate == candidates.last()) throw e
                }
            }
            if (lastError != null) throw lastError!!
            val total = System.currentTimeMillis() - start
            val firstTokenMs = if (firstTokenAt > 0) firstTokenAt - start else 0
            val tps = if (total > 0 && outcome.completionTokens > 0) outcome.completionTokens * 1000.0 / total else 0.0
            val cacheHit = if (outcome.promptTokens > 0) outcome.cachedTokens * 100.0 / outcome.promptTokens else 0.0
            gatewaySettings.successRequests = gatewaySettings.successRequests + 1
            LogStore.add(
                LogEntry(
                    id = Crypto.randomUuid(), time = System.currentTimeMillis(), category = LogCategory.CALL,
                    title = "调用 $modelRef", message = "finish=${outcome.finishReason}",
                    provider = providerId, model = modelId, status = 200,
                    firstTokenMs = firstTokenMs, totalMs = total, tps = tps,
                    promptTokens = outcome.promptTokens, completionTokens = outcome.completionTokens,
                    cachedTokens = outcome.cachedTokens, cacheHitRate = cacheHit,
                )
            )
            if (stream) {
                if (!headSent) {
                    headSent = true
                    if (anthropic) writeAnthropicSseHead(output, id, modelRef) else writeSseHead(output)
                }
                if (!anthropic) {
                    writeSseChunk(output, usageChunk(id, created, modelRef, outcome))
                    output.write("data: [DONE]\n\n".toByteArray(Charsets.UTF_8))
                } else {
                    writeAnthropicSseFinal(output, id, modelRef, outcome)
                }
                output.flush()
            } else {
                if (!anthropic) {
                    writeJson(output, 200, aggregateOpenAi(id, created, modelRef, chunks, outcome))
                } else {
                    writeJson(output, 200, aggregateAnthropic(id, modelRef, chunks, outcome))
                }
            }
        } catch (e: UpstreamException) {
            val total = System.currentTimeMillis() - start
            gatewaySettings.totalRequests = gatewaySettings.totalRequests
            LogStore.add(
                LogEntry(
                    id = Crypto.randomUuid(), time = System.currentTimeMillis(), category = LogCategory.ERROR,
                    title = "调用失败 $modelRef", message = e.message ?: "unknown",
                    provider = providerId, model = modelId, status = e.status,
                    totalMs = total,
                )
            )
            if (stream && headSent) {
                // 已经开始输出，只能以 SSE 错误事件收尾
                if (!anthropic) {
                    writeSseChunk(
                        output,
                        JSONObject().put("error", JSONObject().put("message", e.message ?: "error").put("type", e.errorType))
                    )
                    output.write("data: [DONE]\n\n".toByteArray(Charsets.UTF_8))
                } else {
                    writeAnthropicSseError(output, e.message ?: "error")
                }
                output.flush()
            } else {
                writeError(output, e.status, e.message ?: "upstream error", e.errorType, e.code)
            }
        } catch (e: Exception) {
            val total = System.currentTimeMillis() - start
            LogStore.add(
                LogEntry(
                    id = Crypto.randomUuid(), time = System.currentTimeMillis(), category = LogCategory.ERROR,
                    title = "调用异常 $modelRef", message = e.message ?: e.javaClass.simpleName,
                    provider = providerId, model = modelId, status = 500, totalMs = total,
                )
            )
            writeError(output, 500, e.message ?: "Internal error", "api_error")
        }
    }

    private fun splitModelRef(ref: String): Pair<String, String> {
        val idx = ref.indexOf('/')
        if (idx <= 0) return "" to ref
        return ref.substring(0, idx) to ref.substring(idx + 1)
    }

    private fun writeSseHead(output: OutputStream) {
        val head = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/event-stream; charset=utf-8\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(head.toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun writeAnthropicSseHead(output: OutputStream, id: String, model: String) {
        val head = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/event-stream; charset=utf-8\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(head.toByteArray(Charsets.UTF_8))
        emitAnthropicEvent(
            output, "message_start",
            JSONObject().put("type", "message_start").put(
                "message",
                JSONObject().put("id", id).put("type", "message").put("role", "assistant")
                    .put("model", model).put("content", JSONArray())
                    .put("stop_reason", JSONObject.NULL)
                    .put("usage", JSONObject().put("input_tokens", 0).put("output_tokens", 0))
            )
        )
        emitAnthropicEvent(
            output, "content_block_start",
            JSONObject().put("type", "content_block_start").put("index", 0)
                .put("content_block", JSONObject().put("type", "text").put("text", ""))
        )
        output.flush()
    }

    private fun writeSseChunk(output: OutputStream, chunk: JSONObject) {
        output.write("data: ${chunk.toString()}\n\n".toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun usageChunk(id: String, created: Long, model: String, o: ChatOutcome): JSONObject {
        return JSONObject()
            .put("id", id).put("object", "chat.completion.chunk").put("created", created).put("model", model)
            .put("choices", JSONArray())
            .put(
                "usage",
                JSONObject()
                    .put("prompt_tokens", o.promptTokens)
                    .put("completion_tokens", o.completionTokens)
                    .put("total_tokens", o.totalTokens)
                    .put("prompt_tokens_details", JSONObject().put("cached_tokens", o.cachedTokens))
                    .put("completion_tokens_details", JSONObject().put("reasoning_tokens", o.reasoningTokens))
            )
    }

    private fun aggregateOpenAi(
        id: String,
        created: Long,
        model: String,
        chunks: List<JSONObject>,
        outcome: ChatOutcome,
    ): JSONObject {
        val content = StringBuilder()
        val reasoning = StringBuilder()
        val toolCalls = LinkedHashMap<Int, JSONObject>()
        var finish = outcome.finishReason
        for (c in chunks) {
            val choice = c.arrOrNull("choices")?.optJSONObject(0) ?: continue
            val delta = choice.objOrNull("delta") ?: continue
            delta.strOrNull("content")?.let { content.append(it) }
            delta.strOrNull("reasoning_content")?.let { reasoning.append(it) }
            delta.arrOrNull("tool_calls")?.objects()?.forEach { tc ->
                val idx = tc.optInt("index", 0)
                val cur = toolCalls.getOrPut(idx) {
                    JSONObject().put("id", tc.str("id")).put("type", "function")
                        .put("function", JSONObject().put("name", "").put("arguments", ""))
                }
                val fn = tc.objOrNull("function")
                if (fn != null) {
                    val curFn = cur.objOrNull("function")!!
                    if (fn.str("name").isNotEmpty()) curFn.put("name", fn.str("name"))
                    if (fn.str("arguments").isNotEmpty()) curFn.put("arguments", curFn.str("arguments") + fn.str("arguments"))
                }
            }
            choice.strOrNull("finish_reason")?.takeIf { it.isNotEmpty() }?.let { finish = it }
        }
        val message = JSONObject().put("role", "assistant")
        message.put("content", if (content.isNotEmpty()) content.toString() else if (toolCalls.isNotEmpty()) JSONObject.NULL else "")
        if (reasoning.isNotEmpty()) message.put("reasoning_content", reasoning.toString())
        if (toolCalls.isNotEmpty()) {
            val arr = JSONArray()
            toolCalls.toSortedMap().values.forEach { arr.put(it) }
            message.put("tool_calls", arr)
        }
        return JSONObject()
            .put("id", id).put("object", "chat.completion").put("created", created).put("model", model)
            .put("choices", JSONArray().put(JSONObject().put("index", 0).put("message", message).put("finish_reason", finish)))
            .put(
                "usage",
                JSONObject()
                    .put("prompt_tokens", outcome.promptTokens)
                    .put("completion_tokens", outcome.completionTokens)
                    .put("total_tokens", outcome.totalTokens)
                    .put("prompt_tokens_details", JSONObject().put("cached_tokens", outcome.cachedTokens))
                    .put("completion_tokens_details", JSONObject().put("reasoning_tokens", outcome.reasoningTokens))
            )
    }

    // ---------------------------------------------------------------- Anthropic 兼容

    private fun anthropicToOpenAi(body: JSONObject, modelRef: String): JSONObject {
        val out = JSONObject()
        out.put("model", modelRef)
        out.put("stream", body.optBoolean("stream", false))
        body.optInt("max_tokens", 0).takeIf { it > 0 }?.let { out.put("max_tokens", it) }
        body.optDouble("temperature", Double.NaN).takeIf { !it.isNaN() }?.let { out.put("temperature", it) }
        val messages = JSONArray()
        body.opt("system")?.let { sys ->
            val text = when (sys) {
                is String -> sys
                is JSONArray -> (0 until sys.length()).joinToString("\n") { sys.optJSONObject(it)?.str("text") ?: "" }
                else -> ""
            }
            if (text.isNotEmpty()) messages.put(JSONObject().put("role", "system").put("content", text))
        }
        body.arrOrNull("messages")?.objects()?.forEach { m ->
            val role = m.str("role")
            val content = m.opt("content")
            val text = when (content) {
                is String -> content
                is JSONArray -> (0 until content.length()).joinToString("") { i ->
                    val p = content.optJSONObject(i) ?: return@joinToString ""
                    when (p.str("type")) {
                        "text" -> p.str("text")
                        "tool_result" -> p.str("content")
                        else -> ""
                    }
                }
                else -> ""
            }
            messages.put(JSONObject().put("role", role).put("content", text))
        }
        out.put("messages", messages)
        body.arrOrNull("tools")?.let { tools ->
            val arr = JSONArray()
            tools.objects().forEach { t ->
                arr.put(
                    JSONObject().put("type", "function").put(
                        "function",
                        JSONObject().put("name", t.str("name")).put("description", t.str("description"))
                            .put("parameters", t.objOrNull("input_schema") ?: JSONObject())
                    )
                )
            }
            if (arr.length() > 0) out.put("tools", arr)
        }
        return out
    }

    private fun writeAnthropicSseChunk(output: OutputStream, chunk: JSONObject, id: String) {
        val choice = chunk.arrOrNull("choices")?.optJSONObject(0) ?: return
        val delta = choice.objOrNull("delta") ?: return
        val content = delta.strOrNull("content")
        if (!content.isNullOrEmpty()) {
            emitAnthropicEvent(
                output, "content_block_delta",
                JSONObject().put("type", "content_block_delta").put("index", 0)
                    .put("delta", JSONObject().put("type", "text_delta").put("text", content))
            )
        }
        val reasoning = delta.strOrNull("reasoning_content")
        if (!reasoning.isNullOrEmpty()) {
            emitAnthropicEvent(
                output, "content_block_delta",
                JSONObject().put("type", "content_block_delta").put("index", 1)
                    .put("delta", JSONObject().put("type", "thinking_delta").put("thinking", reasoning))
            )
        }
    }

    private fun emitAnthropicEvent(output: OutputStream, event: String, data: JSONObject) {
        output.write("event: $event\ndata: $data\n\n".toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun writeAnthropicSseFinal(output: OutputStream, id: String, model: String, o: ChatOutcome) {
        val stopReason = when (o.finishReason) {
            "length" -> "max_tokens"
            "tool_calls" -> "tool_use"
            else -> "end_turn"
        }
        emitAnthropicEvent(
            output, "message_delta",
            JSONObject().put("type", "message_delta")
                .put("delta", JSONObject().put("stop_reason", stopReason))
                .put("usage", JSONObject().put("output_tokens", o.completionTokens))
        )
        emitAnthropicEvent(output, "message_stop", JSONObject().put("type", "message_stop"))
    }

    private fun writeAnthropicSseError(output: OutputStream, message: String) {
        emitAnthropicEvent(
            output, "error",
            JSONObject().put("type", "error")
                .put("error", JSONObject().put("type", "api_error").put("message", message))
        )
    }

    private fun aggregateAnthropic(id: String, model: String, chunks: List<JSONObject>, o: ChatOutcome): JSONObject {
        val content = StringBuilder()
        val reasoning = StringBuilder()
        for (c in chunks) {
            val d = c.arrOrNull("choices")?.optJSONObject(0)?.objOrNull("delta") ?: continue
            d.strOrNull("content")?.let { content.append(it) }
            d.strOrNull("reasoning_content")?.let { reasoning.append(it) }
        }
        val blocks = JSONArray()
        if (reasoning.isNotEmpty()) blocks.put(JSONObject().put("type", "thinking").put("thinking", reasoning.toString()))
        blocks.put(JSONObject().put("type", "text").put("text", content.toString()))
        val stopReason = when (o.finishReason) {
            "length" -> "max_tokens"
            "tool_calls" -> "tool_use"
            else -> "end_turn"
        }
        return JSONObject()
            .put("id", id).put("type", "message").put("role", "assistant").put("model", model)
            .put("content", blocks)
            .put("stop_reason", stopReason)
            .put("usage", JSONObject().put("input_tokens", o.promptTokens).put("output_tokens", o.completionTokens))
    }

    private fun addSystemLog(message: String, category: LogCategory = LogCategory.SYSTEM) {
        LogStore.add(
            LogEntry(
                id = Crypto.randomUuid(),
                time = System.currentTimeMillis(),
                category = category,
                title = if (category == LogCategory.ERROR) "系统错误" else "系统",
                message = message,
            )
        )
    }

    fun destroy() {
        stop()
        runCatching { scope.cancel() }
        runCatching { pool.shutdownNow() }
    }
}

val gatewayServer: GatewayServer by lazy { GatewayServer() }
