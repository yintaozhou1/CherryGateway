package com.magpie.yingtao.core.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket

/**
 * 本地环回回调服务器：监听 127.0.0.1 的随机端口，
 * 接收浏览器登录完成后的 OAuth 回调（如 /auth/callback、/authorize），
 * 供系统浏览器 / 应用内 WebView 登录流程自动完成授权。
 */
object LoopbackCallbackServer {
    data class Callback(val path: String, val query: String) {
        val url: String get() = "http://127.0.0.1/callback$path" + if (query.isNotEmpty()) "?$query" else ""
    }

    private var serverSocket: ServerSocket? = null
    private var port: Int = 0
    private var waiter: CompletableDeferred<Callback>? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var acceptJob: Job? = null

    @Synchronized
    fun start(): Int {
        if (serverSocket != null && port > 0) return port
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        serverSocket = socket
        port = socket.localPort
        waiter = CompletableDeferred()
        acceptJob = scope.launch {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching { handle(client) }
            }
        }
        return port
    }

    private fun handle(client: java.net.Socket) {
        client.use { socket ->
            socket.soTimeout = 5000
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val headerBytes = ByteArrayOutputStream()
            var last4 = 0
            while (true) {
                val b = input.read()
                if (b < 0) break
                headerBytes.write(b)
                last4 = (last4 shl 8) or b
                if (last4 == 0x0D0A0D0A) break
                if (headerBytes.size() > 32 * 1024) break
            }
            val lines = headerBytes.toString(Charsets.UTF_8.name()).split("\r\n")
            val requestLine = lines.firstOrNull() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val target = parts[1]
            val path = target.substringBefore('?')
            val query = target.substringAfter('?', "")
            val ok = path == "/auth/callback" || path == "/authorize" || path == "/callback" || query.contains("code=") || query.contains("userJwt=")
            val body = if (ok) {
                "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                    "<title>登录成功</title></head><body style=\"font-family:sans-serif;text-align:center;padding:48px 20px\">" +
                    "<h2>登录成功</h2><p>可以关闭此页面并返回樱桃网关。</p></body></html>"
            } else {
                "<!doctype html><html><head><meta charset=\"utf-8\"></head><body><h2>404</h2></body></html>"
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            val resp = buildString {
                append("HTTP/1.1 ${if (ok) "200 OK" else "404 Not Found"}\r\n")
                append("Content-Type: text/html; charset=utf-8\r\n")
                append("Content-Length: ${bytes.size}\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(resp.toByteArray(Charsets.UTF_8))
            output.write(bytes)
            output.flush()
            if (ok) {
                waiter?.let { if (!it.isCompleted) it.complete(Callback(path, query)) }
            }
        }
    }

    /** 等待回调（最多 timeoutMs 毫秒），返回完整回调 URL；超时返回 null。 */
    suspend fun await(timeoutMs: Long = 10 * 60_000L): Callback? {
        val w = waiter ?: return null
        return withTimeoutOrNull(timeoutMs) { w.await() }
    }

    @Synchronized
    fun stop() {
        runCatching { acceptJob?.cancel() }
        runCatching { serverSocket?.close() }
        acceptJob = null
        serverSocket = null
        port = 0
        waiter = null
    }
}
