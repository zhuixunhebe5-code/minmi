package com.localmusic.player

import android.app.Notification
import android.app.Service
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.localmusic.App
import com.localmusic.R
import com.localmusic.data.Song
import com.localmusic.ui.PlayerActivity

/** 后台播放服务：MediaPlayer + 前台通知 */
class PlayerService : Service() {

    companion object {
        const val ACTION_PLAY_LIST = "com.localmusic.play.list"
        const val ACTION_TOGGLE = "com.localmusic.play.toggle"
        const val ACTION_NEXT = "com.localmusic.play.next"
        const val ACTION_PREV = "com.localmusic.play.prev"
        const val ACTION_SEEK = "com.localmusic.play.seek"
        const val ACTION_CYCLE_MODE = "com.localmusic.play.mode"
        const val ACTION_STOP = "com.localmusic.play.stop"

        const val EXTRA_POSITION = "position"

        const val MODE_SEQUENCE = 0
        const val MODE_ALL = 1
        const val MODE_ONE = 2

        private const val NOTIF_ID = 1001

        /** 队列通过内存传递，避免大对象走 Intent */
        var pendingQueue: List<Song> = emptyList()
        var pendingIndex: Int = 0

        fun play(context: Context, list: List<Song>, index: Int) {
            if (list.isEmpty()) return
            pendingQueue = list
            pendingIndex = index.coerceIn(0, list.size - 1)
            val intent = Intent(context, PlayerService::class.java).setAction(ACTION_PLAY_LIST)
            ContextCompat.startForegroundService(context, intent)
        }

        fun command(context: Context, action: String, position: Int = 0) {
            val intent = Intent(context, PlayerService::class.java)
                .setAction(action)
                .putExtra(EXTRA_POSITION, position)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }
    }

    private var player: MediaPlayer? = null
    private val queue = mutableListOf<Song>()
    private var index = 0
    private var mode = MODE_SEQUENCE
    private var prepared = false
    private val handler = Handler(Looper.getMainLooper())

    private val ticker = object : Runnable {
        override fun run() {
            val media = player ?: return
            if (prepared) {
                val position = runCatching { media.currentPosition }.getOrDefault(0)
                val duration = runCatching { media.duration }.getOrDefault(0)
                PlaybackHub.update { it.copy(position = position, duration = duration) }
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundCompat(buildNotification())
        handler.post(ticker)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_LIST -> {
                val list = pendingQueue
                if (list.isNotEmpty()) {
                    queue.clear()
                    queue.addAll(list)
                    index = pendingIndex.coerceIn(0, list.size - 1)
                    startCurrent(autoPlay = true)
                }
            }

            ACTION_TOGGLE -> toggle()
            ACTION_NEXT -> next(autoPlay = true)
            ACTION_PREV -> previous()
            ACTION_SEEK -> {
                val position = intent.getIntExtra(EXTRA_POSITION, 0)
                runCatching { player?.seekTo(position) }
            }

            ACTION_CYCLE_MODE -> {
                mode = (mode + 1) % 3
                PlaybackHub.update { it.copy(mode = mode) }
                refreshNotification()
            }

            ACTION_STOP -> {
                stopPlayback()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    private fun toggle() {
        val media = player ?: return
        if (!prepared) return
        if (media.isPlaying) {
            media.pause()
            PlaybackHub.update { it.copy(playing = false) }
        } else {
            media.start()
            PlaybackHub.update { it.copy(playing = true) }
        }
        refreshNotification()
    }

    private fun startCurrent(autoPlay: Boolean) {
        val song = queue.getOrNull(index) ?: return
        runCatching { player?.release() }
        prepared = false

        val media = MediaPlayer()
        player = media
        media.setAudioAttributes(
            android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        try {
            if (song.uri.startsWith("content://")) {
                media.setDataSource(this, Uri.parse(song.uri))
            } else {
                media.setDataSource(song.path)
            }
            media.setOnPreparedListener { mp ->
                prepared = true
                if (autoPlay) mp.start()
                val duration = runCatching { mp.duration }.getOrDefault(song.duration.toInt())
                PlaybackHub.update { state ->
                    state.copy(
                        song = song,
                        playing = autoPlay,
                        duration = duration,
                        mode = mode
                    )
                }
                refreshNotification()
            }
            media.setOnCompletionListener { onCompleted() }
            media.setOnErrorListener { _, _, _ ->
                prepared = false
                next(autoPlay = true, fromError = true)
                true
            }
            media.prepareAsync()
            PlaybackHub.update { it.copy(song = song, position = 0, duration = song.duration.toInt(), mode = mode) }
        } catch (e: Exception) {
            prepared = false
            next(autoPlay = true, fromError = true)
        }
        startForegroundCompat(buildNotification())
    }

    private fun onCompleted() {
        when (mode) {
            MODE_ONE -> {
                runCatching {
                    player?.seekTo(0)
                    player?.start()
                }
                PlaybackHub.update { it.copy(playing = true, position = 0) }
            }

            else -> next(autoPlay = true)
        }
    }

    private fun next(autoPlay: Boolean, fromError: Boolean = false) {
        if (queue.isEmpty()) return
        if (index + 1 >= queue.size) {
            if (mode == MODE_ALL) {
                index = 0
            } else if (fromError) {
                // 出错的最后一首，直接结束
                PlaybackHub.update { it.copy(playing = false) }
                return
            } else {
                PlaybackHub.update { it.copy(playing = false, position = 0) }
                return
            }
        } else {
            index += 1
        }
        startCurrent(autoPlay)
    }

    private fun previous() {
        if (queue.isEmpty()) return
        if (index > 0) {
            index -= 1
        } else if (mode == MODE_ALL) {
            index = queue.size - 1
        }
        startCurrent(autoPlay = true)
    }

    private fun stopPlayback() {
        handler.removeCallbacks(ticker)
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        prepared = false
        PlaybackHub.reset()
        runCatching { stopForeground(true) }
    }

    private fun refreshNotification() {
        val notification = buildNotification()
        val manager = getSystemService(android.app.NotificationManager::class.java)
        manager.notify(NOTIF_ID, notification)
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val song = queue.getOrNull(index)
        val playing = PlaybackHub.state.playing

        fun action(action: String, icon: Int, title: String, code: Int): PendingIntent =
            PendingIntent.getService(
                this,
                code,
                Intent(this, PlayerService::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        val openIntent = PendingIntent.getActivity(
            this,
            21,
            Intent(this, PlayerActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, App.PLAYBACK_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music)
            .setContentTitle(song?.title ?: getString(R.string.app_name))
            .setContentText(song?.subtitle ?: getString(R.string.player_none))
            .setContentIntent(openIntent)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addAction(R.drawable.ic_prev, "上一首", action(ACTION_PREV, R.drawable.ic_prev, "prev", 11))
            .addAction(
                if (playing) R.drawable.ic_pause else R.drawable.ic_play,
                if (playing) "暂停" else "播放",
                action(ACTION_TOGGLE, R.drawable.ic_play, "toggle", 12)
            )
            .addAction(R.drawable.ic_next, "下一首", action(ACTION_NEXT, R.drawable.ic_next, "next", 13))
            .build()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        runCatching { player?.release() }
        player = null
        super.onDestroy()
    }
}
