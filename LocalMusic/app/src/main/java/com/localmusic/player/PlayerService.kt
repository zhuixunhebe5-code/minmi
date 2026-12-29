package com.localmusic.player

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.localmusic.App
import com.localmusic.R
import com.localmusic.data.Song
import com.localmusic.ui.PlayerActivity

/**
 * 后台播放服务：前台服务 + 通知栏控制 + 锁屏 MediaSession。
 * 单例队列，支持 顺序播放 / 列表循环 / 单曲循环。
 */
class PlayerService : Service(), MediaPlayer.OnCompletionListener {

    companion object {
        const val MODE_SEQUENCE = 0
        const val MODE_ALL = 1
        const val MODE_ONE = 2

        const val ACTION_PLAY_LIST = "com.localmusic.action.PLAY_LIST"
        const val ACTION_TOGGLE = "com.localmusic.action.TOGGLE"
        const val ACTION_NEXT = "com.localmusic.action.NEXT"
        const val ACTION_PREV = "com.localmusic.action.PREV"
        const val ACTION_CYCLE_MODE = "com.localmusic.action.CYCLE_MODE"
        const val ACTION_SEEK = "com.localmusic.action.SEEK"
        const val ACTION_STOP = "com.localmusic.action.STOP"

        const val EXTRA_SONGS = "extra_songs"
        const val EXTRA_INDEX = "extra_index"
        const val EXTRA_POSITION = "extra_position"

        private const val NOTIF_ID = 1001
        private const val REQ_TOGGLE = 11
        private const val REQ_NEXT = 12
        private const val REQ_PREV = 13
        private const val REQ_OPEN = 14

        fun play(context: Context, songs: List<Song>, index: Int) {
            if (songs.isEmpty()) return
            val intent = Intent(context, PlayerService::class.java)
                .setAction(ACTION_PLAY_LIST)
                .putParcelableArrayListExtra(EXTRA_SONGS, ArrayList(songs))
                .putExtra(EXTRA_INDEX, index)
            ContextCompat.startForegroundService(context, intent)
        }

        fun command(context: Context, action: String, position: Int? = null) {
            val intent = Intent(context, PlayerService::class.java).setAction(action)
            if (position != null) intent.putExtra(EXTRA_POSITION, position)
            ContextCompat.startForegroundService(context, intent)
        }
    }

    private var player: MediaPlayer? = null
    private val queue = mutableListOf<Song>()
    private var index = -1
    private var mode = MODE_SEQUENCE
    private var session: MediaSessionCompat? = null
    private var foregroundStarted = false

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            publish()
            if (isPlaying) handler.postDelayed(this, 500)
        }
    }

    private val isPlaying: Boolean
        get() = runCatching { player?.isPlaying == true }.getOrDefault(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        session = MediaSessionCompat(this, "LocalMusic").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = resume()
                override fun onPause() = pause()
                override fun onSkipToNext() = changeTrack(1, false)
                override fun onSkipToPrevious() = changeTrack(-1, false)
                override fun onSeekTo(pos: Long) {
                    player?.seekTo(pos.toInt())
                    publish()
                }

                override fun onStop() = stopSelf()
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            stopPlayback()
            return START_NOT_STICKY
        }

        when (action) {
            ACTION_PLAY_LIST -> {
                val songs = intent.getParcelableArrayListExtra<Song>(EXTRA_SONGS).orEmpty()
                val startIndex = intent.getIntExtra(EXTRA_INDEX, 0)
                if (songs.isNotEmpty()) {
                    queue.clear()
                    queue.addAll(songs)
                    index = startIndex.coerceIn(0, queue.lastIndex)
                    openCurrent(true)
                }
            }

            ACTION_TOGGLE -> if (isPlaying) pause() else resume()
            ACTION_NEXT -> changeTrack(1, false)
            ACTION_PREV -> changeTrack(-1, false)
            ACTION_CYCLE_MODE -> {
                mode = (mode + 1) % 3
                publish()
                refreshNotification()
            }

            ACTION_SEEK -> {
                player?.seekTo(intent.getIntExtra(EXTRA_POSITION, 0))
                publish()
            }
        }

        ensureForeground()

        if (queue.isEmpty()) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    // ---------------- 播放控制 ----------------

    private fun openCurrent(autoPlay: Boolean) {
        val song = queue.getOrNull(index) ?: return
        val mp = player ?: MediaPlayer().also { created ->
            created.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            created.setOnCompletionListener(this)
            created.setOnErrorListener { _, _, _ ->
                changeTrack(1, true)
                true
            }
            player = created
        }

        runCatching {
            mp.reset()
            mp.setDataSource(this, Uri.parse(song.uri))
            mp.prepare()
            if (autoPlay) mp.start()
        }

        if (autoPlay) startTicker() else handler.removeCallbacks(ticker)
        updateMetadata(song)
        publish()
        refreshNotification()
    }

    private fun resume() {
        val mp = player ?: return
        runCatching { mp.start() }
        startTicker()
        publish()
        refreshNotification()
    }

    private fun pause() {
        runCatching { player?.pause() }
        handler.removeCallbacks(ticker)
        publish()
        refreshNotification()
    }

    private fun changeTrack(delta: Int, autoPlay: Boolean) {
        if (queue.isEmpty()) return
        val continuePlay = autoPlay || isPlaying
        index = (index + delta + queue.size) % queue.size
        openCurrent(continuePlay)
    }

    private fun startTicker() {
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onCompletion(mp: MediaPlayer?) {
        when (mode) {
            MODE_ONE -> {
                runCatching {
                    mp?.seekTo(0)
                    mp?.start()
                }
                publish()
            }

            MODE_SEQUENCE -> {
                if (index >= queue.lastIndex) {
                    runCatching {
                        mp?.seekTo(0)
                        mp?.pause()
                    }
                    handler.removeCallbacks(ticker)
                    publish()
                    refreshNotification()
                } else {
                    changeTrack(1, true)
                }
            }

            else -> changeTrack(1, true)
        }
    }

    // ---------------- 状态同步 ----------------

    private fun publish() {
        val song = queue.getOrNull(index)
        val state = PlaybackHub.State(
            song = song,
            playing = isPlaying,
            position = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0),
            duration = runCatching { player?.duration ?: 0 }.getOrDefault(0)
                .takeIf { it > 0 } ?: (song?.duration?.toInt() ?: 0),
            mode = mode
        )
        PlaybackHub.publish(state)

        val playbackState = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackStateCompat.ACTION_SEEK_TO
            )
            .setState(
                if (state.playing) PlaybackStateCompat.STATE_PLAYING
                else PlaybackStateCompat.STATE_PAUSED,
                state.position.toLong(),
                if (state.playing) 1f else 0f
            )
            .build()
        session?.setPlaybackState(playbackState)
    }

    private fun updateMetadata(song: Song) {
        session?.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, song.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, song.artist)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, song.duration)
                .build()
        )
    }

    // ---------------- 通知 ----------------

    private fun ensureForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
        foregroundStarted = true
    }

    private fun refreshNotification() {
        if (!foregroundStarted) return
        runCatching {
            NotificationManagerCompat.from(this).notify(NOTIF_ID, buildNotification())
        }
    }

    private fun buildNotification(): Notification {
        val song = queue.getOrNull(index)
        val openIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN,
            Intent(this, PlayerActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, App.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music)
            .setContentTitle(song?.title ?: "咸鱼音乐")
            .setContentText(song?.artist ?: "未在播放")
            .setContentIntent(openIntent)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(R.drawable.ic_prev, "上一首", actionIntent(ACTION_PREV, REQ_PREV))
            .addAction(
                if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                "播放/暂停",
                actionIntent(ACTION_TOGGLE, REQ_TOGGLE)
            )
            .addAction(R.drawable.ic_next, "下一首", actionIntent(ACTION_NEXT, REQ_NEXT))
            .setStyle(
                MediaStyle()
                    .setShowActionsInCompactView(0, 1, 2)
                    .setMediaSession(session?.sessionToken)
            )

        return builder.build()
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PlayerService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    // ---------------- 生命周期 ----------------

    private fun stopPlayback() {
        handler.removeCallbacks(ticker)
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        queue.clear()
        index = -1
        PlaybackHub.clear()
        session?.isActive = false
        stopForeground(true)
        foregroundStarted = false
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        runCatching { player?.release() }
        player = null
        session?.release()
        session = null
        PlaybackHub.clear()
        super.onDestroy()
    }
}
