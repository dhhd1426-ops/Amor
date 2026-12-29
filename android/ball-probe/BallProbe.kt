package com.fuguang.lueying

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.io.File

/** 只在模拟器测试的包里有：从外面叫一声，摆出语音页的各种样子，把状态写进 files/ball.txt。 */
class BallProbe : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        BallLook.tough = true
        val v = i.getStringExtra("v").orEmpty()
        when (i.getStringExtra("op")) {
            "open" -> { Talk.init(c); Talk.start() }
            "close" -> Talk.close()
            "say" -> Talk.partial = v
            "mute" -> Talk.toggleMute()
            "bg" -> BallTone.set(androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(v)))
        }
        File(c.filesDir, "ball.txt").writeText("开 ${Talk.open} 铺 ${Talk.shown} 底 ${Integer.toHexString(BallTone.bg.hashCode())} 深 ${BallTone.dark} · ${BallLook.stat} · 坏 ${BallLook.bad}")
    }
}
