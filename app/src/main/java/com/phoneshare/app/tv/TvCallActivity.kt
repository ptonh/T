package com.phoneshare.app.tv

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/**
 * 通话页：全屏 WebView 打开服务端返回的通话地址。
 *  - 先处理麦克风 / 摄像头权限，处理完（无论允许还是拒绝）再加载页面。
 *  - WebView 只对与通话地址同源的页面授予已获系统授权的资源。
 *  - 每 4 秒心跳；挂断 / 结束后不再排下一次心跳。
 */
class TvCallActivity : Activity() {
    private var callId = ""
    private var url = ""
    private var voice = false
    private var allowHost = ""
    private var loaded = false
    @Volatile private var ended = false
    private var web: WebView? = null
    private val handler = Handler(Looper.getMainLooper())

    private val hb = Runnable { hbTick() }

    private fun hbTick() {
        if (ended) return
        Thread({
            val msg: String? = try { hbOnce() } catch (_: Throwable) { null }
            handler.post {
                if (!ended) {
                    if (msg != null) hangupUi(msg) else handler.postDelayed(hb, 4000L)
                }
            }
        }, "tv-hb").start()
    }

    /** 返回非空表示通话已结束（给出提示语）；返回 null 表示继续。 */
    private fun hbOnce(): String? {
        val base = TvPrefs.baseUrl(this)
        val r = TvAuth.request(this) { s -> TvApi.callHb(base, s, callId) } ?: return null
        if (r.code == 404) return "通话已结束"
        if (r.code in 200..299) {
            val o = JSONObject(r.body.ifEmpty { "{}" })
            if (o.optString("st") == "done") {
                return when (o.optString("why")) {
                    "rej" -> "对方已拒绝"
                    "cancel" -> "通话已取消"
                    "miss" -> "对方没有接听"
                    "lost" -> "没能接通"
                    "cut" -> "连接中断"
                    else -> "通话已结束"
                }
            }
        }
        return null
    }

    private fun granted(p: String): Boolean =
        Build.VERSION.SDK_INT < 23 || checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun hasCamera(): Boolean = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        callId = intent.getStringExtra("call_id") ?: ""
        url = intent.getStringExtra("url") ?: ""
        val uri = try { Uri.parse(url) } catch (_: Throwable) { null }
        allowHost = uri?.host ?: ""
        voice = intent.getBooleanExtra("voice", false) || uri?.getQueryParameter("cam") == "0"

        val w = WebView(this)
        web = w
        val ws = w.settings
        ws.javaScriptEnabled = true
        ws.domStorageEnabled = true
        ws.mediaPlaybackRequiresUserGesture = false
        w.webViewClient = WebViewClient()
        w.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                runOnUiThread {
                    val host = request.origin?.host ?: ""
                    if (allowHost.isEmpty() || host != allowHost) {
                        request.deny()
                    } else {
                        val ok = ArrayList<String>()
                        for (res in request.resources) {
                            if (res == PermissionRequest.RESOURCE_AUDIO_CAPTURE && granted(Manifest.permission.RECORD_AUDIO)) ok.add(res)
                            else if (res == PermissionRequest.RESOURCE_VIDEO_CAPTURE && granted(Manifest.permission.CAMERA)) ok.add(res)
                        }
                        if (ok.isEmpty()) request.deny() else request.grant(ok.toTypedArray())
                    }
                }
            }
        }
        setContentView(w)
        if (url.isEmpty()) {
            TvUi.toast(this, "无通话地址")
            finish()
            return
        }
        if (!voice && !hasCamera()) {
            TvUi.toast(this, "未检测到摄像头，将只看和听对方")
        }
        // 先处理权限，处理完再加载页面
        val need = ArrayList<String>()
        if (!granted(Manifest.permission.RECORD_AUDIO)) need.add(Manifest.permission.RECORD_AUDIO)
        if (!voice && hasCamera() && !granted(Manifest.permission.CAMERA)) need.add(Manifest.permission.CAMERA)
        if (need.isEmpty()) {
            loadCall()
        } else {
            try {
                requestPermissions(need.toTypedArray(), REQ_PERMS)
            } catch (_: Throwable) {
                loadCall()
            }
        }
        handler.postDelayed(hb, 4000L)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        var denied = false
        for (g in grantResults) if (g != PackageManager.PERMISSION_GRANTED) denied = true
        if (denied) TvUi.toast(this, "权限未授权，通话中可能没有声音或画面，可按返回键挂断")
        loadCall()
    }

    private fun loadCall() {
        if (loaded || ended) return
        loaded = true
        web?.loadUrl(url)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            AlertDialog.Builder(this)
                .setTitle("挂断？")
                .setPositiveButton("挂断") { _, _ -> endCall() }
                .setNegativeButton("取消", null)
                .show()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun endCall() {
        Thread({
            try {
                val base = TvPrefs.baseUrl(this)
                TvAuth.request(this) { s -> TvApi.callEnd(base, s, callId) }
            } catch (_: Throwable) {}
            handler.post { hangupUi("通话已结束") }
        }, "tv-end").start()
    }

    private fun hangupUi(msg: String) {
        if (ended) return
        ended = true
        handler.removeCallbacksAndMessages(null)
        try { TvUi.toast(this, msg) } catch (_: Throwable) {}
        try { web?.loadUrl("about:blank") } catch (_: Throwable) {}
        finish()
    }

    override fun onDestroy() {
        ended = true
        handler.removeCallbacksAndMessages(null)
        try { web?.destroy() } catch (_: Throwable) {}
        web = null
        super.onDestroy()
    }

    companion object {
        private const val REQ_PERMS = 91
    }
}
