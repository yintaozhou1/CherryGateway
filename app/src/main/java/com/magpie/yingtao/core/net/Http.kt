package com.magpie.yingtao.core.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 上游 HTTP 客户端。
 * - plain：普通 JSON 接口（连接 20s、读取 60s）
 * - stream：SSE 流式聊天（读取不设超时，由调用方取消）
 */
object Http {
    val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    val plain: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val stream: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun jsonBody(text: String): RequestBody = text.toRequestBody(JSON_TYPE)

    suspend fun execute(call: Call): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation {
            runCatching { call.cancel() }
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isActive) return
                if (call.isCanceled()) cont.resumeWithException(CancellationException("cancelled"))
                else cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (!cont.isActive) {
                    runCatching { response.close() }
                    return
                }
                cont.resume(response) { _, _, _ -> runCatching { response.close() } }
            }
        })
    }

    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        client: OkHttpClient = plain,
    ): HttpResp {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> builder.header(k, v) }
        return send(client, builder.build())
    }

    suspend fun postJson(
        url: String,
        body: String = "{}",
        headers: Map<String, String> = emptyMap(),
        client: OkHttpClient = plain,
    ): HttpResp {
        val builder = Request.Builder().url(url).post(body.toRequestBody(JSON_TYPE))
        headers.forEach { (k, v) -> builder.header(k, v) }
        return send(client, builder.build())
    }

    suspend fun send(client: OkHttpClient, request: Request): HttpResp {
        execute(client.newCall(request)).use { resp ->
            val text = resp.body.string()
            return HttpResp(resp.code, resp.headers, text, resp.message)
        }
    }
}

data class HttpResp(
    val code: Int,
    val headers: Headers,
    val body: String,
    val message: String = "",
) {
    val ok: Boolean get() = code in 200..299
    val contentType: String get() = headers["Content-Type"] ?: ""
    fun header(name: String): String? = headers[name]
}

class HttpFailure(val code: Int, message: String) : Exception(message)
