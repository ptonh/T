package com.phoneshare.app.tv

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Build
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

object TvUi {
    fun focusBg(): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(0xFF1565C0.toInt())
        d.cornerRadius = 8f
        return d
    }

    fun normalBg(): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(0xFF263238.toInt())
        d.cornerRadius = 8f
        return d
    }

    fun button(act: Activity, text: String, onClick: () -> Unit): Button {
        val b = Button(act)
        b.text = text
        b.isAllCaps = false
        b.setTextColor(Color.WHITE)
        b.textSize = 18f
        b.background = normalBg()
        b.setPadding(28, 18, 28, 18)
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = 12
        b.layoutParams = lp
        b.setOnFocusChangeListener { v, has ->
            v.background = if (has) focusBg() else normalBg()
        }
        b.setOnClickListener { onClick() }
        return b
    }

    fun title(act: Activity, text: String): TextView {
        val t = TextView(act)
        t.text = text
        t.setTextColor(Color.WHITE)
        t.textSize = 26f
        t.setPadding(0, 0, 0, 16)
        return t
    }

    fun hint(act: Activity, text: String): TextView {
        val t = TextView(act)
        t.text = text
        t.setTextColor(0xFFB0BEC5.toInt())
        t.textSize = 14f
        return t
    }

    /** 注册只收本应用广播的接收器（Android 13+ 必须声明不导出，否则 targetSdk 34 会抛异常）。 */
    fun registerLocal(ctx: Context, rx: BroadcastReceiver, f: IntentFilter) {
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED)
        else ctx.registerReceiver(rx, f)
    }

    fun toast(act: Activity, msg: String) {
        Toast.makeText(act, msg, Toast.LENGTH_SHORT).show()
    }

    fun rootScroll(act: Activity): Pair<ScrollView, LinearLayout> {
        val root = LinearLayout(act)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(0xFF102027.toInt())
        root.setPadding(48, 36, 48, 36)
        val sv = ScrollView(act)
        sv.addView(root)
        sv.setBackgroundColor(0xFF102027.toInt())
        return sv to root
    }
}
