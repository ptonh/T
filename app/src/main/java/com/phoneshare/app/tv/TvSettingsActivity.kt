package com.phoneshare.app.tv

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import org.json.JSONObject

class TvSettingsActivity : Activity() {
    private lateinit var tvNotif: TextView
    private lateinit var tvOverlay: TextView
    private lateinit var tvFull: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val (sv, root) = TvUi.rootScroll(this)
        root.addView(TvUi.title(this, "设置"))
        root.addView(TvUi.hint(this, "服务器登录口令由管理员在后台改；此处只更新本机保存的口令/账号密码"))
        val st = TvAuth.stateText(this)
        if (st != null) {
            val w = TextView(this)
            w.text = st
            w.textSize = 18f
            w.setTextColor(0xFFFFAB40.toInt())
            root.addView(w)
        }

        val etBase = EditText(this)
        etBase.hint = "服务器地址"
        etBase.setText(TvPrefs.baseUrl(this))
        etBase.setTextColor(0xFFFFFFFF.toInt())
        root.addView(etBase)

        val etOld = EditText(this)
        etOld.hint = "原账号密码（若已设置）"
        etOld.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        etOld.setTextColor(0xFFFFFFFF.toInt())
        root.addView(etOld)
        val etNew = EditText(this)
        etNew.hint = "新账号密码"
        etNew.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        etNew.setTextColor(0xFFFFFFFF.toInt())
        root.addView(etNew)
        root.addView(TvUi.button(this, "保存账号密码到服务器") {
            val oldPw = etOld.text.toString()
            val newPw = etNew.text.toString()
            val baseIn = etBase.text.toString().trim()
            Thread({
                try {
                    if (TvPrefs.loadSession(this) == null) {
                        runOnUiThread { TvUi.toast(this, "尚未登录") }
                    } else {
                        val base = baseIn.ifEmpty { TvPrefs.baseUrl(this) }
                        TvPrefs.setBaseUrl(this, base)
                        val r = TvAuth.request(this) { s -> TvApi.accountPwSet(base, s, oldPw, newPw) }
                        val okRes = r != null && r.code in 200..299
                        if (okRes) {
                            val cur = TvPrefs.loadSession(this)
                            if (cur != null) TvPrefs.saveSession(this, cur.copy(apw = newPw))
                            TvAuth.markOk(this)
                        }
                        runOnUiThread { TvUi.toast(this, if (okRes) "账号密码已更新" else "更新失败") }
                    }
                } catch (e: Throwable) {
                    runOnUiThread { TvUi.toast(this, "更新异常") }
                }
            }, "tv-pw").start()
        })

        // 账号密码在服务器上被别处改过：只更新本机保存的那一份
        val etApwLocal = EditText(this)
        etApwLocal.hint = "更新本机保存的账号密码（不改服务器）"
        etApwLocal.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        etApwLocal.setTextColor(0xFFFFFFFF.toInt())
        root.addView(etApwLocal)
        root.addView(TvUi.button(this, "保存本机账号密码") {
            val p = etApwLocal.text.toString()
            val cur = TvPrefs.loadSession(this)
            if (p.isEmpty()) {
                TvUi.toast(this, "密码为空")
            } else if (cur == null) {
                TvUi.toast(this, "尚未登录")
            } else {
                TvPrefs.saveSession(this, cur.copy(apw = p))
                TvAuth.markOk(this)
                TvSyncService.start(this)
                TvUi.toast(this, "本机账号密码已更新")
            }
        })

        val etPass = EditText(this)
        etPass.hint = "更新本机保存的登录口令"
        etPass.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        etPass.setTextColor(0xFFFFFFFF.toInt())
        root.addView(etPass)
        root.addView(TvUi.button(this, "保存本机口令") {
            val p = etPass.text.toString()
            val cur = TvPrefs.loadSession(this)
            if (p.isEmpty()) {
                TvUi.toast(this, "口令为空")
            } else if (cur == null) {
                TvUi.toast(this, "尚未登录，请返回登录页输入口令")
            } else {
                // 口令跟会话一起加密保存，失效后据此自动重登
                TvPrefs.saveSession(this, cur.copy(pass = p))
                TvPrefs.markLocalPassSet(this)
                TvAuth.markOk(this)
                TvSyncService.start(this)
                TvUi.toast(this, "本机口令已更新（仅本地）")
            }
        })

        val etBlob = EditText(this)
        etBlob.hint = "导入账号密文 JSON（开发用）"
        etBlob.setTextColor(0xFFFFFFFF.toInt())
        root.addView(etBlob)
        root.addView(TvUi.button(this, "保存账号密文到本机") {
            val b = etBlob.text.toString().trim()
            val okFmt = try {
                val o = JSONObject(b)
                o.has("salt") && o.has("iv") && o.has("ct")
            } catch (_: Throwable) { false }
            if (!okFmt) {
                TvUi.toast(this, "密文格式不对")
            } else {
                TvPrefs.prefs(this).edit().putString("account_blob", b).apply()
                TvUi.toast(this, "密文已保存")
            }
        })

        // ---- 来电显示权限 ----
        root.addView(TvUi.title(this, "来电显示权限"))
        root.addView(TvUi.hint(this, "三项都开启，来电才能盖到其他应用前面；未开的项会用通知兜底"))
        tvNotif = permRow(root, "通知") { TvPerm.openNotif(this) }
        tvOverlay = permRow(root, "悬浮窗") { TvPerm.openOverlay(this) }
        tvFull = permRow(root, "全屏通知（Android 14 以上）") { TvPerm.openFullScreen(this) }

        val cb = CheckBox(this)
        cb.text = "开机自启电视在线服务"
        cb.isChecked = TvPrefs.bootOn(this)
        cb.setTextColor(0xFFFFFFFF.toInt())
        cb.setOnCheckedChangeListener { _, on -> TvPrefs.setBootOn(this, on) }
        root.addView(cb)

        root.addView(TvUi.button(this, "退出登录") {
            TvPrefs.clearSession(this)
            TvSyncService.stop(this)
            TvAuth.markOk(this)
            TvUi.toast(this, "已退出")
            finish()
        })
        root.addView(TvUi.button(this, "返回") { finish() })
        setContentView(sv)
    }

    private fun permRow(root: android.widget.LinearLayout, name: String, open: () -> Unit): TextView {
        val t = TextView(this)
        t.textSize = 16f
        t.tag = name
        root.addView(t)
        root.addView(TvUi.button(this, "打开「$name」授权页") { open() })
        return t
    }

    override fun onResume() {
        super.onResume()
        refreshPerm()
    }

    private fun refreshPerm() {
        fun line(name: String, ok: Boolean): String = name + "：" + (if (ok) "已开启" else "未开启")
        fun paint(t: TextView, name: String, ok: Boolean) {
            t.text = line(name, ok)
            t.setTextColor(if (ok) 0xFF81C784.toInt() else 0xFFFF8A80.toInt())
        }
        paint(tvNotif, "通知", TvPerm.notifOk(this))
        paint(tvOverlay, "悬浮窗", TvPerm.overlayOk(this))
        paint(tvFull, "全屏通知", TvPerm.fullScreenOk(this))
    }
}
