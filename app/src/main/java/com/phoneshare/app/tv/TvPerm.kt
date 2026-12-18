package com.phoneshare.app.tv

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/** 来电显示相关权限：状态检查、跳转授权页、首次引导。 */
object TvPerm {
    fun overlayOk(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    fun notifOk(ctx: Context): Boolean = try {
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled()
    } catch (_: Throwable) { true }

    fun fullScreenOk(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        return try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).canUseFullScreenIntent()
        } catch (_: Throwable) { true }
    }

    fun missing(ctx: Context): List<String> {
        val m = ArrayList<String>()
        if (!notifOk(ctx)) m.add("通知")
        if (!overlayOk(ctx)) m.add("悬浮窗")
        if (!fullScreenOk(ctx)) m.add("全屏通知")
        return m
    }

    private fun safeStart(act: Activity, i: Intent) {
        try { act.startActivity(i) } catch (_: Throwable) {
            try {
                act.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.packageName))
                )
            } catch (_: Throwable) { TvUi.toast(act, "无法打开系统设置页，请手动授权") }
        }
    }

    fun openOverlay(act: Activity) = safeStart(
        act, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + act.packageName))
    )

    fun openNotif(act: Activity) = safeStart(
        act, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, act.packageName)
    )

    fun openFullScreen(act: Activity) {
        if (Build.VERSION.SDK_INT >= 34) {
            safeStart(
                act, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + act.packageName))
            )
        }
    }

    /** 首次进入主页时，如果来电权限没开，弹一次引导。 */
    fun promptOnce(act: Activity) {
        val p = TvPrefs.prefs(act)
        if (p.getBoolean("perm_prompted", false)) return
        val miss = missing(act)
        p.edit().putBoolean("perm_prompted", true).apply()
        if (miss.isEmpty()) return
        AlertDialog.Builder(act)
            .setTitle("需要开启来电显示权限")
            .setMessage("以下权限未开启，来电时可能无法盖到其他画面前面：" + miss.joinToString("、") + "。可以在「设置」里逐项开启。")
            .setPositiveButton("去开启") { _, _ ->
                when {
                    !notifOk(act) -> openNotif(act)
                    !overlayOk(act) -> openOverlay(act)
                    else -> openFullScreen(act)
                }
            }
            .setNegativeButton("以后再说", null)
            .show()
    }
}
