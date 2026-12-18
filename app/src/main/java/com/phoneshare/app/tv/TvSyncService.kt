package com.phoneshare.app.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.phoneshare.app.Logx

/**
 * 电视模式：保持登录并轻量轮询 /api/sync 发现来电与好友变更。不带 x-dev。
 *  - 响铃由本服务统一负责（来电页只负责显示和按键），同一个来电只弹一次。
 *  - 来电同时发一条全屏通知，作为后台起界面被系统拦住时的备用。
 *  - 前台服务类型用 specialUse（dataSync 在 Android 15 有时长限制）。
 */
class TvSyncService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var lastRv = ""

    // 响铃状态：只在主线程修改
    @Volatile private var ringId = ""
    @Volatile private var ringSince = 0L
    private var ring: Ringtone? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        inst = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startFg()
        if (!running) {
            running = true
            handler.post(loop)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        stopRinging(false)
        if (inst === this) inst = null
        super.onDestroy()
    }

    private val loop = object : Runnable {
        override fun run() {
            if (!running) return
            Thread({
                try {
                    pollOnce()
                } catch (e: Throwable) {
                    try { Logx.add("TV同步: " + e.javaClass.simpleName) } catch (_: Throwable) {}
                }
                handler.postDelayed(this@loop, 3000L)
            }, "tv-sync").start()
        }
    }

    private fun pollOnce() {
        // 口令 / 账号密码失效时不再请求（服务器对猜错有限速），等用户在设置里更新
        if (!TvAuth.isOk(this)) return
        val base = TvPrefs.baseUrl(this)
        if (base.isEmpty()) return
        val r = TvAuth.request(this) { s -> TvApi.syncLight(base, s) } ?: return
        if (r.code !in 200..299) return
        val rv = r.headers["x-rv"] ?: ""
        if (rv.isNotEmpty() && rv != lastRv) {
            lastRv = rv
            try { Logx.add("TV同步: 好友版本变化") } catch (_: Throwable) {}
            sendBroadcast(Intent(ACTION_ROOMS_CHANGED).setPackage(packageName))
        }
        handleCall(r.headers["x-call"] ?: "")
    }

    /** x-call 格式：id.状态.角色.房间.是否连通.是否语音；状态=ring 且 角色=i 才是来电。 */
    private fun handleCall(call: String) {
        var id = ""
        var voice = false
        val p = call.split('.')
        if (p.size >= 6 && p[1] == "ring" && p[2] == "i") {
            id = p[0]
            voice = p[5] == "1"
        }
        if (id.isNotEmpty() && id != dismissedCallId) {
            if (ringId != id) {
                handler.post { startRinging(id, voice) }
            } else if (SystemClock.elapsedRealtime() - ringSince > RING_TIMEOUT_MS) {
                rejectTimeout(id)
            }
        } else if (ringId.isNotEmpty()) {
            // 对方取消 / 别处已处理 / 已接听：停铃、撤通知、关来电页
            handler.post { stopRinging(true) }
        }
    }

    private fun startRinging(id: String, voice: Boolean) {
        if (ringId == id) return
        ringId = id
        ringSince = SystemClock.elapsedRealtime()
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val rt = RingtoneManager.getRingtone(this, uri)
            try {
                rt.audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            } catch (_: Throwable) {}
            if (Build.VERSION.SDK_INT >= 28) rt.isLooping = true
            rt.play()
            ring = rt
        } catch (e: Throwable) {
            try { Logx.add("TV铃声失败 " + e.javaClass.simpleName) } catch (_: Throwable) {}
        }
        val pi = incomingPendingIntent(id, voice)
        postCallNotification(voice, pi)
        try {
            startActivity(incomingIntent(id, voice))
        } catch (e: Throwable) {
            try { Logx.add("TV来电界面被拦，依赖全屏通知: " + e.javaClass.simpleName) } catch (_: Throwable) {}
        }
    }

    private fun stopRinging(notifyUi: Boolean) {
        try { ring?.stop() } catch (_: Throwable) {}
        ring = null
        try {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_CALL)
        } catch (_: Throwable) {}
        val had = ringId.isNotEmpty()
        ringId = ""
        if (notifyUi && had) {
            sendBroadcast(Intent(ACTION_INCOMING_GONE).setPackage(packageName))
        }
    }

    private fun rejectTimeout(id: String) {
        dismissedCallId = id
        Thread({
            try {
                TvAuth.request(this) { s -> TvApi.callEnd(TvPrefs.baseUrl(this), s, id) }
            } catch (_: Throwable) {}
        }, "tv-ring-timeout").start()
        handler.post { stopRinging(true) }
    }

    private fun incomingIntent(id: String, voice: Boolean): Intent =
        Intent(this, TvIncomingActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("call_id", id)
            .putExtra("voice", voice)

    private fun incomingPendingIntent(id: String, voice: Boolean): PendingIntent =
        PendingIntent.getActivity(
            this, 2, incomingIntent(id, voice),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun postCallNotification(voice: Boolean, pi: PendingIntent) {
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CH_CALL, "电视来电", NotificationManager.IMPORTANCE_HIGH)
            ch.setSound(null, null)          // 铃声由服务统一播放，避免重复响
            ch.enableVibration(true)
            nm.createNotificationChannel(ch)
            val n = Notification.Builder(this, CH_CALL)
                .setContentTitle(if (voice) "语音来电" else "视频来电")
                .setContentText("点击进入来电界面")
                .setSmallIcon(android.R.drawable.ic_menu_call)
                .setCategory(Notification.CATEGORY_CALL)
                .setOngoing(true)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true)
                .build()
            nm.notify(NOTIF_CALL, n)
        } catch (e: Throwable) {
            try { Logx.add("TV来电通知失败 " + e.javaClass.simpleName) } catch (_: Throwable) {}
        }
    }

    private fun startFg() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH, "电视在线", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, TvActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CH)
            .setContentTitle("电视模式在线")
            .setContentText("正在等待来电与好友更新")
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(42, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(42, n)
            }
        } catch (e: Throwable) {
            try { Logx.add("TV前台服务启动失败 " + e.javaClass.simpleName + " " + (e.message ?: "").take(60)) } catch (_: Throwable) {}
        }
    }

    companion object {
        const val CH = "tv_sync"
        const val CH_CALL = "tv_call"
        const val NOTIF_CALL = 43
        const val RING_TIMEOUT_MS = 30_000L
        const val ACTION_ROOMS_CHANGED = "com.phoneshare.app.tv.ROOMS_CHANGED"
        const val ACTION_INCOMING_GONE = "com.phoneshare.app.tv.INCOMING_GONE"

        /** 用户已处理（接听 / 拒绝）的来电 id：同一个 id 不再弹出。 */
        @Volatile var dismissedCallId = ""
        @Volatile private var inst: TvSyncService? = null

        /** 来电页在用户接听 / 拒绝后调用：立刻停铃、撤通知。 */
        fun userHandled(id: String) {
            dismissedCallId = id
            val s = inst ?: return
            s.handler.post { s.stopRinging(false) }
        }

        fun start(ctx: Context) {
            val i = Intent(ctx, TvSyncService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
            else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, TvSyncService::class.java))
        }
    }
}
