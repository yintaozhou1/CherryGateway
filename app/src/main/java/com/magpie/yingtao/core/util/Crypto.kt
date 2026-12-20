package com.magpie.yingtao.core.util

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object Crypto {
    private val random = SecureRandom()

    fun randomBytes(n: Int): ByteArray {
        val b = ByteArray(n)
        random.nextBytes(b)
        return b
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun hex(n: Int): String = hex(randomBytes(n))

    fun randomDigits(n: Int): String {
        val sb = StringBuilder(n)
        for (i in 0 until n) {
            val digit = if (i == 0) 1 + random.nextInt(9) else random.nextInt(10)
            sb.append(digit)
        }
        return sb.toString()
    }

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun sha256Hex(text: String): String = hex(sha256(text.toByteArray(Charsets.UTF_8)))

    fun base64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)

    fun base64Decode(text: String): ByteArray = java.util.Base64.getDecoder().decode(text)

    fun base64UrlDecode(text: String): ByteArray {
        val t = text.replace('-', '+').replace('_', '/')
        val pad = (4 - t.length % 4) % 4
        return java.util.Base64.getDecoder().decode(t + "=".repeat(pad))
    }

    /** AES-CFB128 加密，无填充，返回 Base64(IV || ciphertext)。用于小浣熊密码登录。 */
    fun aesCfbEncrypt(value: String, key: String): String {
        val keyBytes = key.toByteArray(Charsets.UTF_8)
        val iv = randomBytes(16)
        val cipher = Cipher.getInstance("AES/CFB128/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return base64(iv + ct)
    }

    fun randomUuid(): String {
        val b = randomBytes(16)
        b[6] = ((b[6].toInt() and 0x0f) or 0x40).toByte()
        b[8] = ((b[8].toInt() and 0x3f) or 0x80).toByte()
        return formatUuid(b)
    }

    /** 将 16 字节格式化为小写 UUID 字符串。 */
    fun formatUuid(bytes: ByteArray): String {
        val h = hex(bytes)
        return "${h.substring(0, 8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-${h.substring(16, 20)}-${h.substring(20, 32)}"
    }

    /** 由 SHA-256 前 16 字节生成 UUIDv4 形状的确定性标识。 */
    fun uuidV4FromHash(hash: ByteArray): String {
        val b = hash.copyOf(16)
        b[6] = ((b[6].toInt() and 0x0f) or 0x40).toByte()
        b[8] = ((b[8].toInt() and 0x3f) or 0x80).toByte()
        return formatUuid(b)
    }
}
