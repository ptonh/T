package com.phoneshare.app.tv

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 电视模式本地配置与会话（口令/密码/token 不写日志）。 */
object TvPrefs {
    private const val PREFS = "tv_prefs"
    private const val KS_ALIAS = "tv_session_key"
    private const val KEY_BASE = "base_url"
    private const val KEY_BOOT = "boot_on"
    private const val KEY_SESS = "sess_blob"
    private const val KEY_HAS_LOCAL_PASS = "has_local_pass"
    private const val KEY_LOCAL_PASS_HINT = "pass_set"
    private const val KEY_AUTH_STATE = "auth_state"

    fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun baseUrl(ctx: Context): String {
        val p = prefs(ctx)
        var u = p.getString(KEY_BASE, "") ?: ""
        if (u.isEmpty()) {
            val ap = ctx.applicationContext.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            u = ap.getString("chat_url", "") ?: ""
            if (u.isEmpty()) u = ap.getString("video_url", "") ?: ""
        }
        return u.trim().trimEnd('/')
    }

    fun setBaseUrl(ctx: Context, url: String) {
        prefs(ctx).edit().putString(KEY_BASE, url.trim().trimEnd('/')).apply()
    }

    fun bootOn(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_BOOT, false)
    fun setBootOn(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_BOOT, on).apply()
    }

    data class Session(val name: String, val token: String, val lgrant: String, val apw: String, val pass: String = "")

    fun saveSession(ctx: Context, s: Session) {
        val json = JSONObject()
            .put("name", s.name)
            .put("token", s.token)
            .put("lgrant", s.lgrant)
            .put("apw", s.apw)
            .put("pass", s.pass)
            .toString()
        val enc = encrypt(ctx, json.toByteArray(Charsets.UTF_8)) ?: return
        prefs(ctx).edit().putString(KEY_SESS, enc).apply()
    }

    fun loadSession(ctx: Context): Session? {
        val b64 = prefs(ctx).getString(KEY_SESS, null) ?: return null
        val raw = decrypt(ctx, b64) ?: return null
        return try {
            val o = JSONObject(String(raw, Charsets.UTF_8))
            Session(
                o.optString("name"),
                o.optString("token"),
                o.optString("lgrant"),
                o.optString("apw"),
                o.optString("pass")
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun clearSession(ctx: Context) {
        prefs(ctx).edit().remove(KEY_SESS).remove(KEY_AUTH_STATE).apply()
    }

    /** 登录状态：ok / pass（口令失效）/ apw（账号密码失效）。失效时停止自动重登，等用户在设置里更新。 */
    fun authState(ctx: Context): String = prefs(ctx).getString(KEY_AUTH_STATE, "ok") ?: "ok"
    fun setAuthState(ctx: Context, st: String) {
        prefs(ctx).edit().putString(KEY_AUTH_STATE, st).apply()
    }

    fun markLocalPassSet(ctx: Context) {
        prefs(ctx).edit().putBoolean(KEY_HAS_LOCAL_PASS, true).apply()
    }

    fun hasLocalPass(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_HAS_LOCAL_PASS, false)

    private fun key(ctx: Context): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        if (ks.containsAlias(KS_ALIAS)) {
            return (ks.getEntry(KS_ALIAS, null) as KeyStore.SecretKeyEntry).secretKey
        }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(
                KS_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    private fun encrypt(ctx: Context, plain: ByteArray): String? {
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key(ctx))
            val iv = c.iv
            val out = c.doFinal(plain)
            Base64.encodeToString(iv + out, Base64.NO_WRAP)
        } catch (_: Throwable) {
            null
        }
    }

    private fun decrypt(ctx: Context, b64: String): ByteArray? {
        return try {
            val all = Base64.decode(b64, Base64.NO_WRAP)
            if (all.size < 13) return null
            val iv = all.copyOfRange(0, 12)
            val ct = all.copyOfRange(12, all.size)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(ctx), GCMParameterSpec(128, iv))
            c.doFinal(ct)
        } catch (_: Throwable) {
            null
        }
    }
}
