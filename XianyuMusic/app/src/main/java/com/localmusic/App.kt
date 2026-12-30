package com.localmusic

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class App : Application() {

    companion object {
        const val PLAYBACK_CHANNEL_ID = "playback"
        const val CAPTURE_CHANNEL_ID = "capture"
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(
                    PLAYBACK_CHANNEL_ID,
                    "播放控制",
                    NotificationManager.IMPORTANCE_LOW
                ).apply { description = "后台播放时的控制条" }
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    CAPTURE_CHANNEL_ID,
                    "系统内录",
                    NotificationManager.IMPORTANCE_LOW
                ).apply { description = "录制手机播放声音时的状态提示" }
            )
        }
    }
}
