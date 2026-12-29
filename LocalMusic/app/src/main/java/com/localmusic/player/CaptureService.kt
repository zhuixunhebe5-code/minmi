package com.localmusic.player

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaScannerConnection
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.localmusic.App
import com.localmusic.R
import com.localmusic.data.CaptureState
import com.localmusic.data.MusicCache
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 系统播放声音内录：MediaProjection + AudioPlaybackCapture -> WAV。
 * Android 14+ 要求先以 mediaProjection 类型进入前台服务，再取 MediaProjection。
 */
class CaptureService : Service() {

    companion object {
        const val ACTION_START = "com.localmusic.capture.START"
        const val ACTION_STOP = "com.localmusic.capture.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        const val EXTRA_NAME = "name"

        private const val NOTIF_ID = 2001
        private const val SAMPLE_RATE = 44100
        private const val CHANNELS = 2

        fun start(context: Context, resultCode: Int, data: Intent, name: String) {
            val intent = Intent(context, CaptureService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_DATA, data)
                .putExtra(EXTRA_NAME, name)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, CaptureService::class.java).setAction(ACTION_STOP)
            ContextCompat.startForegroundService(context, intent)
        }
    }

    private var projection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var worker: Thread? = null
    private var tempFile: File? = null

    @Volatile
    private var finishing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startCapture(intent)
            ACTION_STOP -> finishCapture()
        }
        return START_NOT_STICKY
    }

    private fun startCapture(intent: Intent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            CaptureState.error = "系统内录需要 Android 10 及以上"
            stopSelf()
            return
        }
        ensureForeground()

        val name = intent.getStringExtra(EXTRA_NAME)
            ?: "系统录音_${System.currentTimeMillis()}.wav"
        val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)
        if (data == null) {
            CaptureState.error = "录制授权失效，请重试"
            finishAndStop()
            return
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val manager = getSystemService(MediaProjectionManager::class.java)
        projection = runCatching { manager.getMediaProjection(resultCode, data) }.getOrNull()
        if (projection == null) {
            CaptureState.error = "无法建立录制通道"
            finishAndStop()
            return
        }
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                finishCapture()
            }
        }, Handler(Looper.getMainLooper()))

        val config = AudioPlaybackCaptureConfiguration.Builder(projection!!)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()

        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = if (minBuffer > 0) minBuffer * 4 else 32768

        val record = runCatching {
            AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setAudioPlaybackCaptureConfig(config)
                .build()
        }.getOrNull()

        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            CaptureState.error = "录制初始化失败（可能是系统限制）"
            finishAndStop()
            return
        }

        audioRecord = record
        val file = File(cacheDir, name)
        tempFile = file

        CaptureState.savedName = null
        CaptureState.error = null
        CaptureState.pendingName = name
        CaptureState.startedAt = SystemClock.elapsedRealtime()
        CaptureState.recording = true

        worker = Thread {
            try {
                FileOutputStream(file).use { output ->
                    output.write(ByteArray(44)) // WAV 头占位
                    val buffer = ByteArray(bufferSize)
                    record.startRecording()
                    while (!finishing && CaptureState.recording) {
                        val read = record.read(buffer, 0, buffer.size)
                        if (read > 0) output.write(buffer, 0, read)
                    }
                    output.flush()
                }
                patchWavHeader(file)
            } catch (e: Exception) {
                CaptureState.error = "录制中断：${e.message ?: "未知错误"}"
            } finally {
                runCatching { record.stop() }
                runCatching { record.release() }
                audioRecord = null
            }
        }.also { it.start() }
    }

    private fun finishCapture() {
        if (finishing) return
        finishing = true

        runCatching { audioRecord?.stop() }
        worker?.let { runCatching { it.join(2000) } }
        worker = null
        runCatching { projection?.stop() }
        projection = null

        CaptureState.recording = false

        val file = tempFile
        tempFile = null
        if (file != null && file.length() > 44) {
            val saved = saveToMusic(file, file.name)
            if (saved) {
                CaptureState.savedName = file.name
                MusicCache.clear()
            } else {
                CaptureState.error = "保存失败：无法写入音乐目录"
            }
            runCatching { file.delete() }
        } else {
            CaptureState.error = "录音时间太短"
            runCatching { file?.delete() }
        }

        runCatching { stopForeground(true) }
        stopSelf()
    }

    private fun finishAndStop() {
        runCatching { stopForeground(true) }
        stopSelf()
    }

    /** 把缓存里的 WAV 写入「音乐/本地音乐/录音」 */
    private fun saveToMusic(source: File, name: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                    put(MediaStore.Audio.Media.TITLE, name.substringBeforeLast('.'))
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/本地音乐/录音")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val uri: Uri = contentResolver.insert(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    values
                ) ?: return false

                contentResolver.openOutputStream(uri)?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: return false

                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                true
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    "本地音乐/录音"
                )
                if (!dir.exists() && !dir.mkdirs()) return false
                val target = File(dir, name)
                source.inputStream().use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
                MediaScannerConnection.scanFile(this, arrayOf(target.absolutePath), null, null)
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun patchWavHeader(file: File) {
        val dataSize = (file.length() - 44).coerceAtLeast(0).toInt()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1) // PCM
        header.putShort(CHANNELS.toShort())
        header.putInt(SAMPLE_RATE)
        header.putInt(SAMPLE_RATE * CHANNELS * 2)
        header.putShort((CHANNELS * 2).toShort())
        header.putShort(16)
        header.put("data".toByteArray())
        header.putInt(dataSize)
        java.io.RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header.array())
        }
    }

    private fun ensureForeground() {
        val openIntent = PendingIntent.getActivity(
            this,
            31,
            Intent(this, com.localmusic.ui.RecordActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, App.CAPTURE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("正在录制手机播放的声音")
            .setContentText("点按返回录音页面停止并保存")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                R.drawable.ic_stop,
                "停止",
                PendingIntent.getService(
                    this,
                    32,
                    Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    override fun onDestroy() {
        if (!finishing) {
            finishing = true
            runCatching { audioRecord?.stop() }
            runCatching { projection?.stop() }
            CaptureState.recording = false
        }
        super.onDestroy()
    }
}
