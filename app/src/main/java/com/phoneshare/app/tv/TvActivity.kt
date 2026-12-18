package com.phoneshare.app.tv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import com.phoneshare.app.Logx
import org.json.JSONObject

/**
 * 电视模式入口：只输入口令 → 用内置账号登录；也可以再填账号名和账号密码，用指定账号登录；已有会话则进主页。
 */
class TvActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val sess = TvPrefs.loadSession(this)
        if (sess != null && sess.token.isNotEmpty()) {
            startActivity(Intent(this, TvHomeActivity::class.java))
            finish()
            return
        }
        showLogin()
    }

    private fun showLogin() {
        val (sv, root) = TvUi.rootScroll(this)
        root.addView(TvUi.title(this, "电视模式登录"))
        root.addView(TvUi.hint(this, "只输入口令：使用内置账号登录。也可以再填账号名和账号密码，用指定的账号登录（账号名不存在时，服务器会按聊天的规则新建）"))
        val et = EditText(this)
        et.hint = "口令"
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        et.setTextColor(0xFFFFFFFF.toInt())
        et.setHintTextColor(0xFF90A4AE.toInt())
        root.addView(et)
        val etName = EditText(this)
        etName.hint = "账号名（可留空，留空使用内置账号）"
        etName.inputType = InputType.TYPE_CLASS_TEXT
        etName.setTextColor(0xFFFFFFFF.toInt())
        etName.setHintTextColor(0xFF90A4AE.toInt())
        root.addView(etName)
        val etApw = EditText(this)
        etApw.hint = "账号密码（填了账号名才需要）"
        etApw.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        etApw.setTextColor(0xFFFFFFFF.toInt())
        etApw.setHintTextColor(0xFF90A4AE.toInt())
        root.addView(etApw)
        val etBase = EditText(this)
        etBase.hint = "服务器地址（可留空用已保存）"
        etBase.setText(TvPrefs.baseUrl(this))
        etBase.setTextColor(0xFFFFFFFF.toInt())
        etBase.setHintTextColor(0xFF90A4AE.toInt())
        root.addView(etBase)
        root.addView(TvUi.button(this, "确定") {
            val pass = et.text.toString()
            if (pass.isEmpty()) {
                TvUi.toast(this, "请输入口令")
                return@button
            }
            // 账号名和账号密码要么都填（用指定账号），要么都留空（用内置账号）
            val nameIn = etName.text.toString().trim()
            val apwIn = etApw.text.toString()
            if (nameIn.isEmpty() != apwIn.isEmpty()) {
                TvUi.toast(this, "账号名和账号密码要一起填，或都留空使用内置账号")
                return@button
            }
            val baseIn = etBase.text.toString().trim()
            if (baseIn.isNotEmpty()) TvPrefs.setBaseUrl(this, baseIn)
            val base = TvPrefs.baseUrl(this)
            if (base.isEmpty()) {
                TvUi.toast(this, "请填写服务器地址")
                return@button
            }
            Thread({
                try {
                    doLogin(pass, if (nameIn.isEmpty()) null else nameIn, if (nameIn.isEmpty()) null else apwIn)
                } catch (e: Throwable) {
                    runOnUiThread {
                        TvUi.toast(this, "登录失败")
                        try { Logx.add("TV登录: " + e.javaClass.simpleName) } catch (_: Throwable) {}
                    }
                }
            }, "tv-login").start()
        })
        root.addView(TvUi.hint(this, "首次使用或需要更换账号：粘贴账号密文后点导入（由开发机工具生成）"))
        val etBlob = EditText(this)
        etBlob.hint = "账号密文 JSON"
        etBlob.setTextColor(0xFFFFFFFF.toInt())
        etBlob.setHintTextColor(0xFF90A4AE.toInt())
        root.addView(etBlob)
        root.addView(TvUi.button(this, "导入账号密文") {
            val b = etBlob.text.toString().trim()
            val okFmt = try {
                val o = JSONObject(b)
                o.has("salt") && o.has("iv") && o.has("ct")
            } catch (_: Throwable) { false }
            if (!okFmt) {
                TvUi.toast(this, "密文格式不对")
                return@button
            }
            TvPrefs.prefs(this).edit().putString("account_blob", b).apply()
            etBlob.setText("")
            TvUi.toast(this, "密文已导入，请输入口令登录")
        })
        setContentView(sv)
        et.requestFocus()
    }

    /** manualName / manualApw 都不为空：用手填的账号登录；都为空：用内置账号（口令解开密文）。 */
    private fun doLogin(pass: String, manualName: String?, manualApw: String?) {
        val base = TvPrefs.baseUrl(this)
        val name: String
        val apw: String
        if (manualName != null && manualApw != null) {
            name = manualName
            apw = manualApw
        } else {
            // 导入的密文优先；没有再用打包内置的
            var blob = (TvPrefs.prefs(this).getString("account_blob", "") ?: "").trim()
            if (blob.isEmpty()) {
                blob = try {
                    assets.open("tv_account.b64").bufferedReader().use { it.readText() }.trim()
                } catch (_: Throwable) { "" }
            }
            if (blob.isEmpty()) {
                runOnUiThread { TvUi.toast(this, "没有内置账号密文：请在本页填账号名和账号密码，或先在下方导入密文") }
                return
            }
            val unlocked = TvAccountCrypto.unlock(pass.toCharArray(), blob)
            if (unlocked == null) {
                runOnUiThread { TvUi.toast(this, "口令不对") }
                return
            }
            name = unlocked.first
            apw = unlocked.second
        }
        val oldTok = TvPrefs.loadSession(this)?.token ?: ""
        val r = TvApi.join(base, name, pass, apw, oldTok)
        if (r.code == 429) {
            runOnUiThread { TvUi.toast(this, "请稍后再试") }
            return
        }
        if (r.code == 403) {
            val code = TvApi.parseCode(r.body)
            runOnUiThread {
                when (code) {
                    "pass" -> TvUi.toast(this, "口令不对")
                    "apw" -> TvUi.toast(this, "账号密码不对")
                    else -> TvUi.toast(this, "登录被拒绝")
                }
            }
            return
        }
        if (r.code == 409) {
            runOnUiThread { TvUi.toast(this, "名字已被占用，或该账号没有设置账号密码") }
            return
        }
        if (r.code !in 200..299) {
            runOnUiThread { TvUi.toast(this, "登录失败 HTTP ${r.code}") }
            return
        }
        val o = JSONObject(r.body)
        val token = o.optString("token")
        val lgrant = o.optString("lgrant")
        if (token.isEmpty()) {
            runOnUiThread { TvUi.toast(this, "登录返回无 token") }
            return
        }
        // 口令也一起加密保存（Keystore），token / lgrant 失效时用它自动重登
        TvPrefs.saveSession(this, TvPrefs.Session(name, token, lgrant, apw, pass))
        TvPrefs.markLocalPassSet(this)
        TvAuth.markOk(this)
        TvSyncService.start(this)
        runOnUiThread {
            startActivity(Intent(this, TvHomeActivity::class.java))
            finish()
        }
    }
}
