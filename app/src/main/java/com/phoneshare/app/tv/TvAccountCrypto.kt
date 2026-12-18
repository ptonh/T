package com.phoneshare.app.tv

import android.util.Base64
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 口令解锁内置账号密文：PBKDF2-HMAC-SHA256（120000 次）+ AES-GCM。
 * 密文可放 assets/tv_account.b64；格式 JSON：
 * { "v":1, "salt":"b64", "iv":"b64", "ct":"b64" } 明文 JSON：{ "name","apw" }
 */
object TvAccountCrypto {
    private const val ITER = 120_000
    private const val KEY_LEN = 256

    fun unlock(pass: CharArray, blobJson: String): Pair<String, String>? {
        return try {
            val o = JSONObject(blobJson)
            val salt = Base64.decode(o.getString("salt"), Base64.NO_WRAP)
            val iv = Base64.decode(o.getString("iv"), Base64.NO_WRAP)
            val ct = Base64.decode(o.getString("ct"), Base64.NO_WRAP)
            val skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val key = skf.generateSecret(PBEKeySpec(pass, salt, ITER, KEY_LEN)).encoded
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            val plain = c.doFinal(ct)
            val j = JSONObject(String(plain, Charsets.UTF_8))
            val name = j.getString("name")
            val apw = j.getString("apw")
            if (name.isEmpty()) null else name to apw
        } catch (_: Throwable) {
            null
        }
    }

    /** 生成密文（仅供打包前在开发机生成，不在电视运行时使用）。 */
    fun seal(pass: CharArray, name: String, apw: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val key = skf.generateSecret(PBEKeySpec(pass, salt, ITER, KEY_LEN)).encoded
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        val iv = c.iv
        val ct = c.doFinal(JSONObject().put("name", name).put("apw", apw).toString().toByteArray(Charsets.UTF_8))
        return JSONObject()
            .put("v", 1)
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            .put("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
            .toString()
    }
}
