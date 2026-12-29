package com.localmusic

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "音乐播放",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "显示当前播放的歌曲与播放控制"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

            val capture = NotificationChannel(
                CAPTURE_CHANNEL_ID,
                "系统内录",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "录制手机播放声音时的状态提示" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(capture)
        }
    }

    companion object {
        const val CHANNEL_ID = "playback"
        const val CAPTURE_CHANNEL_ID = "capture"
    }
}
