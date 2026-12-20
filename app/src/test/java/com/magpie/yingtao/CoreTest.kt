package com.magpie.yingtao

import com.magpie.yingtao.core.util.Crypto
import com.magpie.yingtao.core.util.Jwt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    @Test
    fun raccoonSessionIdMatchesSpecSample() {
        // 规格样例：account 7615755 + 首条文本 你好 ⇒ 071cd3d9-5b3e-44ee-9d88-5eb5f1afac39
        val hash = Crypto.sha256("raccoon-session|7615755\u0000你好".toByteArray(Charsets.UTF_8))
        assertEquals("071cd3d9-5b3e-44ee-9d88-5eb5f1afac39", Crypto.uuidV4FromHash(hash))
    }

    @Test
    fun jwtHexUidConversion() {
        assertEquals("7615755", Jwt.hexToDecimal("74350b"))
        assertEquals("7615755", Jwt.hexToDecimal("0x74350b"))
        assertEquals("", Jwt.hexToDecimal("not-hex"))
    }

    @Test
    fun stripBearerRemovesPrefix() {
        assertEquals("abc.def.ghi", Jwt.stripBearer("Bearer abc.def.ghi"))
        assertEquals("abc", Jwt.stripBearer("  abc  "))
    }

    @Test
    fun aesCfbProducesBase64IvPlusCiphertext() {
        val enc = Crypto.aesCfbEncrypt("13800138000", "senseraccoon2023")
        val raw = java.util.Base64.getDecoder().decode(enc)
        assertTrue(raw.size > 16)
        // 用同一 IV 解密应还原明文
        val iv = raw.copyOfRange(0, 16)
        val cipher = javax.crypto.Cipher.getInstance("AES/CFB128/NoPadding")
        cipher.init(
            javax.crypto.Cipher.DECRYPT_MODE,
            javax.crypto.spec.SecretKeySpec("senseraccoon2023".toByteArray(), "AES"),
            javax.crypto.spec.IvParameterSpec(iv),
        )
        assertEquals("13800138000", String(cipher.doFinal(raw.copyOfRange(16, raw.size))))
    }

    @Test
    fun randomKeyLength() {
        val digits = Crypto.randomDigits(15)
        assertEquals(15, digits.length)
        assertTrue(digits[0] != '0')
    }
}
