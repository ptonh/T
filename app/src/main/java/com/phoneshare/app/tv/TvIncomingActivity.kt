package com.phoneshare.app.tv

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.TextView
import org.json.JSONObject

/**
 * 来电页：只负责显示和按键，铃声由 TvSyncService 统一播放。
 * singleTop：同一个来电重复启动只会走 onNewIntent，不会重建。默认焦点在「拒绝」。
 */
class TvIncomingActivity : Activity() {
    private var callId = ""
    private var voice = false
    @Volatile private var done = false
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var titleView: TextView

    private val goneRx = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // 对方取消 / 别处已处理 / 超时：直接关掉来电页
            if (!done) {
                done = true
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 27) {
            try { setShowWhenLocked(true); setTurnScreenOn(true) } catch (_: Throwable) {}
        }
        readIntent(intent)
        val (sv, root) = TvUi.rootScroll(this)
        titleView = TvUi.title(this, titleText())
        root.addView(titleView)
        root.addView(TvUi.hint(this, "30 秒无操作将自动拒绝"))
        val btnReject = TvUi.button(this, "拒绝") { reject() }
        val btnAccept = TvUi.button(this, "接听") { accept() }
        root.addView(btnReject)
        root.addView(btnAccept)
        setContentView(sv)
        btnReject.requestFocus()
        TvUi.registerLocal(this, goneRx, IntentFilter(TvSyncService.ACTION_INCOMING_GONE))
        handler.postDelayed({ if (!done) reject() }, 30_000L)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent == null) return
        setIntent(intent)
        val old = callId
        readIntent(intent)
        if (old != callId) titleView.text = titleText()
    }

    private fun readIntent(i: Intent) {
        callId = i.getStringExtra("call_id") ?: ""
        voice = i.getBooleanExtra("voice", false)
    }

    private fun titleText(): String = if (voice) "语音来电" else "视频来电"

    override fun onDestroy() {
        done = true
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(goneRx) } catch (_: Throwable) {}
        super.onDestroy()
    }

    private fun accept() {
        if (done) return
        done = true
        val id = callId
        val isVoice = voice
        TvSyncService.userHandled(id)
        Thread({
            var url = ""
            var code = 0
            try {
                val base = TvPrefs.baseUrl(this)
                val r = TvAuth.request(this) { s -> TvApi.callAccept(base, s, id) }
                if (r != null) {
                    code = r.code
                    if (r.code in 200..299) url = JSONObject(r.body.ifEmpty { "{}" }).optString("url")
                }
            } catch (_: Throwable) {}
            handler.post {
                if (url.isNotEmpty()) {
                    val i = Intent(this, TvCallActivity::class.java)
                    i.putExtra("url", url)
                    i.putExtra("call_id", id)
                    i.putExtra("voice", isVoice)
                    startActivity(i)
                } else if (code == 409) {
                    TvUi.toast(this, "来电已失效")
                } else {
                    TvUi.toast(this, "接听失败")
                }
                finish()
            }
        }, "tv-accept").start()
    }

    private fun reject() {
        if (done) return
        done = true
        val id = callId
        TvSyncService.userHandled(id)
        Thread({
            try {
                val base = TvPrefs.baseUrl(this)
                TvAuth.request(this) { s -> TvApi.callEnd(base, s, id) }
            } catch (_: Throwable) {}
        }, "tv-reject").start()
        finish()
    }
}
