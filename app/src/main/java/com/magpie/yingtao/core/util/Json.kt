package com.magpie.yingtao.core.util

import org.json.JSONArray
import org.json.JSONObject

fun JSONObject.str(key: String): String = optString(key, "")

fun JSONObject.strOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    val v = opt(key)
    return if (v is String) v else null
}

fun JSONObject.longOrNull(key: String): Long? {
    if (!has(key) || isNull(key)) return null
    return when (val v = opt(key)) {
        is Number -> v.toLong()
        is String -> v.trim().toLongOrNull()
        else -> null
    }
}

fun JSONObject.doubleOrNull(key: String): Double? {
    if (!has(key) || isNull(key)) return null
    return when (val v = opt(key)) {
        is Number -> v.toDouble()
        is String -> v.trim().toDoubleOrNull()
        else -> null
    }
}

fun JSONObject.objOrNull(key: String): JSONObject? {
    if (!has(key) || isNull(key)) return null
    return optJSONObject(key)
}

fun JSONObject.arrOrNull(key: String): JSONArray? {
    if (!has(key) || isNull(key)) return null
    return optJSONArray(key)
}

fun JSONObject.boolOrNull(key: String): Boolean? {
    if (!has(key) || isNull(key)) return null
    return when (val v = opt(key)) {
        is Boolean -> v
        is String -> when (v.trim().lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }
        else -> null
    }
}

fun JSONObject.truthy(key: String): Boolean {
    if (!has(key) || isNull(key)) return false
    return when (val v = opt(key)) {
        is Boolean -> v
        is Number -> v.toDouble() != 0.0
        is String -> v.isNotEmpty()
        else -> true
    }
}

fun parseJsonObject(text: String?): JSONObject? {
    if (text.isNullOrBlank()) return null
    return try {
        JSONObject(text)
    } catch (_: Throwable) {
        null
    }
}

fun parseJsonArray(text: String?): JSONArray? {
    if (text.isNullOrBlank()) return null
    return try {
        JSONArray(text)
    } catch (_: Throwable) {
        null
    }
}

fun JSONArray.objects(): List<JSONObject> {
    val out = ArrayList<JSONObject>(length())
    for (i in 0 until length()) {
        optJSONObject(i)?.let { out.add(it) }
    }
    return out
}

fun JSONObject.putNotNull(key: String, value: Any?): JSONObject {
    if (value != null) put(key, value)
    return this
}

/** 对 JSON 对象做深拷贝（JSON 往返）。 */
fun JSONObject.deepCopy(): JSONObject = JSONObject(toString())

/** 删除值为 null 的键。 */
fun JSONObject.removeNulls(): JSONObject {
    val keys = keys().asSequence().toList()
    for (k in keys) {
        if (isNull(k)) remove(k)
    }
    return this
}
