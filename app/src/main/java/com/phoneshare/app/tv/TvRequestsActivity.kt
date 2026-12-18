package com.phoneshare.app.tv

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.LinearLayout
import com.phoneshare.app.Logx
import org.json.JSONArray
import org.json.JSONObject

class TvRequestsActivity : Activity() {
    private lateinit var box: LinearLayout

    data class Req(val id: Long, val from: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val (sv, root) = TvUi.rootScroll(this)
        root.addView(TvUi.title(this, "好友申请"))
        box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        root.addView(box)
        root.addView(TvUi.button(this, "返回") { finish() })
        setContentView(sv)
        load()
    }

    private fun load() {
        Thread({
            try {
                val base = TvPrefs.baseUrl(this)
                val r = TvAuth.request(this) { s -> TvApi.rooms(base, s) } ?: return@Thread
                if (r.code !in 200..299) return@Thread
                val reqIn = JSONObject(r.body).optJSONArray("reqIn") ?: JSONArray()
                val list = ArrayList<Req>()
                for (i in 0 until reqIn.length()) {
                    val it = reqIn.getJSONObject(i)
                    list.add(Req(it.optLong("id"), it.optString("from")))
                }
                runOnUiThread { bind(list) }
            } catch (e: Throwable) {
                try { Logx.add("TV申请: " + e.javaClass.simpleName) } catch (_: Throwable) {}
            }
        }, "tv-req").start()
    }

    private fun bind(list: List<Req>) {
        box.removeAllViews()
        if (list.isEmpty()) {
            box.addView(TvUi.hint(this, "暂无申请"))
            return
        }
        for (q in list) {
            box.addView(TvUi.button(this, "来自 ${q.from}") {
                AlertDialog.Builder(this)
                    .setTitle("处理申请")
                    .setItems(arrayOf("同意", "拒绝")) { _, which ->
                        resp(q.id, if (which == 0) 1 else 0)
                    }
                    .setNegativeButton("取消", null)
                    .show()
            })
        }
        box.getChildAt(0)?.requestFocus()
    }

    private fun resp(id: Long, accept: Int) {
        Thread({
            try {
                val base = TvPrefs.baseUrl(this)
                val r = TvAuth.request(this) { s -> TvApi.friendResp(base, s, id, accept) } ?: return@Thread
                runOnUiThread {
                    if (r.code == 404) TvUi.toast(this, "申请已处理")
                    else if (r.code in 200..299) TvUi.toast(this, "已提交")
                    else TvUi.toast(this, "失败")
                    load()
                }
            } catch (_: Throwable) {
                runOnUiThread { TvUi.toast(this, "失败") }
            }
        }, "tv-resp").start()
    }
}
