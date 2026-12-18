package com.phoneshare.app.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.KeyEvent
import android.graphics.Color
import android.widget.LinearLayout
import android.widget.TextView
import com.phoneshare.app.Logx
import org.json.JSONArray
import org.json.JSONObject

class TvHomeActivity : Activity() {
    private lateinit var listBox: LinearLayout
    private lateinit var reqHint: TextView
    private lateinit var warn: TextView
    private var friends: List<Friend> = emptyList()
    private var reqCount = 0

    data class Friend(val roomId: Long, val title: String, val peer: String)

    private val roomsRx = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            reload()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val (sv, root) = TvUi.rootScroll(this)
        root.addView(TvUi.title(this, "好友"))
        warn = TextView(this)
        warn.setTextColor(Color.parseColor("#FFAB40"))
        warn.textSize = 18f
        warn.visibility = android.view.View.GONE
        root.addView(warn)
        reqHint = TvUi.hint(this, "好友申请：0（菜单键打开设置，右上角按钮打开申请）")
        root.addView(reqHint)
        root.addView(TvUi.button(this, "好友申请") {
            startActivity(Intent(this, TvRequestsActivity::class.java))
        })
        listBox = LinearLayout(this)
        listBox.orientation = LinearLayout.VERTICAL
        root.addView(listBox)
        root.addView(TvUi.hint(this, "确定=呼叫　菜单=设置　返回=退出电视模式界面"))
        setContentView(sv)
        TvSyncService.start(this)
        reload()
    }

    override fun onResume() {
        super.onResume()
        try {
            TvUi.registerLocal(this, roomsRx, IntentFilter(TvSyncService.ACTION_ROOMS_CHANGED))
        } catch (_: Throwable) {}
        val ws = TvAuth.stateText(this)
        if (ws != null) {
            warn.text = ws + "（按菜单键进入设置）"
            warn.visibility = android.view.View.VISIBLE
        } else {
            warn.visibility = android.view.View.GONE
        }
        TvPerm.promptOnce(this)
        reload()
    }

    override fun onPause() {
        try { unregisterReceiver(roomsRx) } catch (_: Throwable) {}
        super.onPause()
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            startActivity(Intent(this, TvSettingsActivity::class.java))
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun reload() {
        Thread({
            try {
                val base = TvPrefs.baseUrl(this)
                val r = TvAuth.request(this) { s -> TvApi.rooms(base, s) } ?: return@Thread
                if (r.code !in 200..299) {
                    runOnUiThread { TvUi.toast(this, "加载好友失败") }
                    return@Thread
                }
                val o = JSONObject(r.body)
                val rooms = o.optJSONArray("rooms") ?: JSONArray()
                val list = ArrayList<Friend>()
                for (i in 0 until rooms.length()) {
                    val it = rooms.getJSONObject(i)
                    val id = it.optLong("id")
                    val kind = it.optString("kind")
                    if (id <= 1 || kind == "public") continue
                    if (it.optInt("bye", 0) == 1) continue
                    val peer = it.optString("peer")
                    val alias = it.optString("alias")
                    val title = if (alias.isNotEmpty()) alias else peer
                    list.add(Friend(id, title, peer))
                }
                val reqIn = o.optJSONArray("reqIn") ?: JSONArray()
                friends = list
                reqCount = reqIn.length()
                runOnUiThread { bindList() }
            } catch (e: Throwable) {
                try { Logx.add("TV好友: " + e.javaClass.simpleName) } catch (_: Throwable) {}
            }
        }, "tv-rooms").start()
    }

    private fun bindList() {
        reqHint.text = "好友申请：$reqCount"
        listBox.removeAllViews()
        if (friends.isEmpty()) {
            listBox.addView(TvUi.hint(this, "暂无好友"))
            return
        }
        for (f in friends) {
            listBox.addView(TvUi.button(this, f.title) { pickCall(f) })
        }
        listBox.getChildAt(0)?.requestFocus()
    }

    private fun pickCall(f: Friend) {
        val items = arrayOf("视频", "语音")
        AlertDialog.Builder(this)
            .setTitle("呼叫 ${f.title}")
            .setItems(items) { _, which ->
                val voice = which == 1
                startCall(f.roomId, voice)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun startCall(roomId: Long, voice: Boolean) {
        Thread({
            try {
                val base = TvPrefs.baseUrl(this)
                val r = TvAuth.request(this) { s -> TvApi.callStart(base, s, roomId, voice) } ?: return@Thread
                if (r.code == 429) {
                    runOnUiThread { TvUi.toast(this, "请稍后再试") }
                    return@Thread
                }
                if (r.code == 403 && TvApi.parseCode(r.body) == "bye") {
                    runOnUiThread { TvUi.toast(this, "对方已删除你") }
                    return@Thread
                }
                if (r.code == 409) {
                    runOnUiThread { TvUi.toast(this, "对方忙或你有未处理来电") }
                    return@Thread
                }
                if (r.code !in 200..299) {
                    runOnUiThread { TvUi.toast(this, "呼叫失败") }
                    return@Thread
                }
                val o = JSONObject(r.body)
                val url = o.optString("url")
                val id = o.optString("id")
                if (url.isEmpty()) {
                    runOnUiThread { TvUi.toast(this, "无通话地址") }
                    return@Thread
                }
                runOnUiThread {
                    val i = Intent(this, TvCallActivity::class.java)
                    i.putExtra("url", url)
                    i.putExtra("call_id", id)
                    i.putExtra("voice", voice)
                    startActivity(i)
                }
            } catch (e: Throwable) {
                runOnUiThread { TvUi.toast(this, "呼叫异常") }
            }
        }, "tv-call").start()
    }
}
