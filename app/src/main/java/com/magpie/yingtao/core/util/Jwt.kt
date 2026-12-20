package com.magpie.yingtao.core.util

import org.json.JSONObject
import java.math.BigInteger

object Jwt {
    fun stripBearer(value: String?): String =
        (value ?: "").trim().replace(Regex("^Bearer\\s+", RegexOption.IGNORE_CASE), "").trim()

    fun claims(token: String?): JSONObject? {
        val raw = stripBearer(token)
        val parts = raw.split(".")
        if (parts.size < 2 || parts[1].isEmpty()) return null
        return try {
            JSONObject(String(Crypto.base64UrlDecode(parts[1]), Charsets.UTF_8))
        } catch (_: Throwable) {
            null
        }
    }

    fun expiryMs(token: String?): Long {
        val exp = claims(token)?.opt("exp") ?: return 0
        val n = when (exp) {
            is Number -> exp.toDouble()
            is String -> exp.trim().toDoubleOrNull() ?: 0.0
            else -> 0.0
        }
        return if (n.isFinite() && n > 0) (n * 1000).toLong() else 0
    }

    fun issuedAtMs(token: String?): Long {
        val iat = claims(token)?.opt("iat") ?: return 0
        val n = when (iat) {
            is Number -> iat.toDouble()
            is String -> iat.trim().toDoubleOrNull() ?: 0.0
            else -> 0.0
        }
        return if (n.isFinite() && n > 0) (n * 1000).toLong() else 0
    }

    /** 将十六进制字符串（可带 0x）转为十进制字符串，用于小浣熊 uid。 */
    fun hexToDecimal(value: String?): String {
        val raw = (value ?: "").trim().replace(Regex("^0x", RegexOption.IGNORE_CASE), "")
        if (raw.isEmpty() || !raw.matches(Regex("[0-9a-fA-F]+"))) return ""
        return try {
            BigInteger(raw, 16).toString(10)
        } catch (_: Throwable) {
            ""
        }
    }
}
