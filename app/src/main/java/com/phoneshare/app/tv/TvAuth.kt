package com.phoneshare.app.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.phoneshare.app.Logx
import org.json.JSONObject

/**
 * 电视模式统一登录维护：所有请求都走 [request]。
 *  - 401：用已保存的 名字 + 口令 + 账号密码 重新登录（join），成功后更新 token / lgrant 并重试一次。
 *  - 403 且 code=login：用已保存的口令补验（/api/login/verify），成功后更新 lgrant 并重试一次。
 *  - 口令不对 / 账号密码不对：记为失效状态，停止自动重试（服务器对猜错有限速），并提示用户去设置更新。
 *  - 429：不重试。自动重登最多每分钟一次。
 */
object TvAuth {
    const val ST_OK = "ok"
    const val ST_PASS = "pass"
    const val ST_APW = "apw"
    private const val CH_ALERT = "tv_alert"
    private const val ALERT_ID = 44

    private val lock = Any()
    @Volatile private var lastTry = 0L

    /** 带自动恢复的请求。没有会话返回 null；其余情况返回最后一次的结果。 */
    fun request(ctx: Context, f: (TvPrefs.Session) -> TvHttpResult): TvHttpResult? {
        val app = ctx.applicationContext
        val sess = TvPrefs.loadSession(app) ?: return null
        val r = f(sess)
        val need = r.code == 401 || (r.code == 403 && TvApi.parseCode(r.body) == "login")
        if (!need) return r
        val s2 = recover(app, sess, r.code == 401) ?: return r
        return f(s2)
    }

    fun isOk(ctx: Context): Boolean = TvPrefs.authState(ctx.applicationContext) == ST_OK

    /** 用户在设置里更新口令 / 密码后调用：清除失效状态和提示，允许立即重试。 */
    fun markOk(ctx: Context) {
        val app = ctx.applicationContext
        TvPrefs.setAuthState(app, ST_OK)
        lastTry = 0L
        try {
            (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(ALERT_ID)
        } catch (_: Throwable) {}
    }

    fun stateText(ctx: Context): String? = when (TvPrefs.authState(ctx.applicationContext)) {
        ST_PASS -> "登录口令失效，请在设置中更新口令"
        ST_APW -> "账号密码失效，请在设置中更新账号密码"
        else -> null
    }

    private fun recover(app: Context, old: TvPrefs.Session, full: Boolean): TvPrefs.Session? =
        synchronized(lock) { recoverLocked(app, old, full) }

    private fun recoverLocked(app: Context, old: TvPrefs.Session, full: Boolean): TvPrefs.Session? {
        val cur = TvPrefs.loadSession(app) ?: return null
        // 别的线程已经刷新过了：直接用新的
        if (cur.token != old.token || cur.lgrant != old.lgrant) return cur
        if (TvPrefs.authState(app) != ST_OK) return null
        val now = SystemClock.elapsedRealtime()
        if (lastTry != 0L && now - lastTry < 60_000L) return null
        lastTry = now
        val base = TvPrefs.baseUrl(app)
        if (base.isEmpty()) return null
        if (cur.pass.isEmpty()) {
            fail(app, ST_PASS)
            return null
        }
        try {
            var needFull = full
            if (!full) {
                val v = TvApi.loginVerify(base, cur.pass, cur.name, cur.token, cur.lgrant)
                if (v.code in 200..299) {
                    val lg = JSONObject(v.body.ifEmpty { "{}" }).optString("lgrant")
                    val s2 = cur.copy(lgrant = lg)
                    TvPrefs.saveSession(app, s2)
                    return s2
                }
                if (v.code == 403) {
                    fail(app, ST_PASS)
                    return null
                }
                if (v.code == 401) needFull = true else return null
            }
            if (needFull) {
                val r = TvApi.join(base, cur.name, cur.pass, cur.apw, cur.token)
                if (r.code in 200..299) {
                    val o = JSONObject(r.body.ifEmpty { "{}" })
                    val tk = o.optString("token")
                    if (tk.isEmpty()) return null
                    val s2 = cur.copy(token = tk, lgrant = o.optString("lgrant"))
                    TvPrefs.saveSession(app, s2)
                    return s2
                }
                if (r.code == 403) {
                    when (TvApi.parseCode(r.body)) {
                        "pass" -> fail(app, ST_PASS)
                        "apw" -> fail(app, ST_APW)
                    }
                    return null
                }
                if (r.code == 409) {
                    fail(app, ST_APW)
                    return null
                }
            }
        } catch (e: Throwable) {
            try { Logx.add("TV重登: " + e.javaClass.simpleName) } catch (_: Throwable) {}
        }
        return null
    }

    private fun fail(app: Context, st: String) {
        TvPrefs.setAuthState(app, st)
        try { Logx.add("TV登录失效: $st") } catch (_: Throwable) {}
        postAlert(app, st)
    }

    private fun postAlert(app: Context, st: String) {
        try {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CH_ALERT, "电视登录提醒", NotificationManager.IMPORTANCE_DEFAULT))
            val pi = PendingIntent.getActivity(
                app, 1, Intent(app, TvSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val text = if (st == ST_APW) "账号密码失效，点击进入设置更新" else "登录口令失效，点击进入设置更新"
            val n = Notification.Builder(app, CH_ALERT)
                .setContentTitle("电视模式需要更新登录信息")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentIntent(pi)
                .setOngoing(true)
                .build()
            nm.notify(ALERT_ID, n)
        } catch (_: Throwable) {}
    }
}
