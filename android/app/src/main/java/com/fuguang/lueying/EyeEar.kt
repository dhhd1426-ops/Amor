package com.fuguang.lueying

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import kotlin.concurrent.thread

/**
 * 桌面沙眼认「重要的人」：来通知时看标题里有没有他写下的名字，有就变爱心。
 * 只在手里比一下，不存、不记、不外传。没写名字、没开这个玩法时什么都不看。
 */
class EyeEar : NotificationListenerService() {
    override fun onNotificationPosted(s: StatusBarNotification?) {
        val n = s?.notification ?: return
        if (!DeskEye.on || !DeskEye.plays("消息") || DeskEye.people.isBlank() || s.packageName == packageName) return
        if (s.isOngoing || n.flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_FOREGROUND_SERVICE) != 0) return
        val who = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_CONVERSATION_TITLE).joinToString("\n") { n.extras.getCharSequence(it)?.toString().orEmpty() }
        DeskEye.news(DeskEye.people.split(',', '，', '、', ' ').any { it.isNotBlank() && who.contains(it.trim()) })
    }

    companion object {
        fun can(ctx: Context) = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        /** 有授权进程就直接开上，没有就去系统设置里开。 */
        fun ask(ctx: Context) {
            val me = ComponentName(ctx, EyeEar::class.java).flattenToString(); val app = ctx.applicationContext
            fun page() { runCatching { app.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            if (!DuoGate.ready) { page(); return }
            thread(name = "eye-ear") { runCatching { DuoSh.shell("cmd notification allow_listener $me") }; Thread.sleep(300); android.os.Handler(app.mainLooper).post { if (can(app)) DeskEye.refresh() else page() } }
        }
    }
}
