package com.localmusic.ui

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.localmusic.R
import com.localmusic.data.MusicCache
import com.localmusic.databinding.ActivityRecordBinding
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 麦克风录音，保存到「音乐/本地音乐/录音」，结束后自动入库 */
class RecordActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRecordBinding
    private var recorder: MediaRecorder? = null
    private var pfd: ParcelFileDescriptor? = null
    private var pendingUri: Uri? = null
    private var pendingFile: File? = null
    private var pendingName: String = ""
    private var recording = false
    private var startedAt = 0L

    private val bars = mutableListOf<View>()

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            if (!recording) return
            updateLevels()
            handler.postDelayed(this, 100)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.RECORD_AUDIO] != false &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) startRecording()
        else toast(getString(R.string.record_need_permission))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRecordBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnRecord.setOnClickListener {
            if (recording) stopRecording() else ensurePermission()
        }
        buildLevelBars()
    }

    private fun buildLevelBars() {
        val density = resources.displayMetrics.density
        repeat(9) { index ->
            val bar = View(this)
            val params = LinearLayout.LayoutParams(
                (6 * density).toInt(),
                (6 * density).toInt()
            ).apply { marginStart = (4 * density).toInt(); marginEnd = (4 * density).toInt() }
            bar.layoutParams = params
            bar.setBackgroundResource(R.drawable.bg_level_bar)
            bar.alpha = 0.7f
            binding.levelRow.gravity = Gravity.CENTER or Gravity.BOTTOM
            binding.levelRow.addView(bar)
            bars.add(bar)
        }
    }

    private fun ensurePermission() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (needed.isEmpty()) startRecording() else permissionLauncher.launch(needed.toTypedArray())
    }

    private fun startRecording() {
        if (recording) return
        if (!prepareOutput()) {
            toast("无法创建录音文件")
            return
        }

        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        try {
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(44100)
            rec.setAudioEncodingBitRate(128000)
            val descriptor = pfd
            if (descriptor != null) {
                rec.setOutputFile(descriptor.fileDescriptor)
            } else {
                rec.setOutputFile(pendingFile!!.absolutePath)
            }
            rec.prepare()
            rec.start()

            recorder = rec
            recording = true
            startedAt = SystemClock.elapsedRealtime()

            binding.btnRecord.setImageResource(R.drawable.ic_stop)
            binding.tvStatus.text = getString(R.string.record_recording)
            binding.tvTimer.setTextColor(getColor(R.color.danger))
            binding.tvTimer.text = "00:00"
            handler.post(ticker)
        } catch (e: Exception) {
            releaseRecorder()
            discardPending()
            toast("录音启动失败：${e.message ?: "未知错误"}")
        }
    }

    private fun stopRecording() {
        if (!recording) return
        recording = false
        handler.removeCallbacks(ticker)

        val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
        var stopped = true
        runCatching { recorder?.stop() }.onFailure { stopped = false }
        releaseRecorder()

        if (!stopped || seconds < 1) {
            discardPending()
            toast("录音时间太短，已放弃")
        } else {
            pendingUri?.let { uri ->
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }
                runCatching { contentResolver.update(uri, values, null, null) }
            }
            pendingFile?.let { file ->
                MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), null, null)
            }
            MusicCache.clear()
            toast(getString(R.string.record_saved, pendingName))
        }

        pendingUri = null
        pendingFile = null
        resetUi()
    }

    private fun prepareOutput(): Boolean {
        val name = "录音_" +
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date()) + ".m4a"
        pendingName = name

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                put(MediaStore.Audio.Media.TITLE, name.substringBeforeLast('.'))
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/本地音乐/录音")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                values
            ) ?: return false
            val descriptor = contentResolver.openFileDescriptor(uri, "rw") ?: run {
                runCatching { contentResolver.delete(uri, null, null) }
                return false
            }
            pendingUri = uri
            pfd = descriptor
            return true
        }

        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            "本地音乐/录音"
        )
        if (!dir.exists() && !dir.mkdirs()) return false
        pendingFile = File(dir, name)
        return true
    }

    private fun discardPending() {
        pendingUri?.let { uri -> runCatching { contentResolver.delete(uri, null, null) } }
        pendingFile?.let { file -> runCatching { file.delete() } }
        pendingUri = null
        pendingFile = null
    }

    private fun releaseRecorder() {
        runCatching { recorder?.release() }
        recorder = null
        runCatching { pfd?.close() }
        pfd = null
    }

    private fun updateLevels() {
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        binding.tvTimer.text = formatTime(elapsed)

        val amplitude = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
        val level = (amplitude / 32767f).coerceIn(0f, 1f)
        val density = resources.displayMetrics.density
        val center = (bars.size - 1) / 2f

        bars.forEachIndexed { index, bar ->
            val distance = kotlin.math.abs(index - center) / (bars.size / 1.8f)
            val factor = (level * (1f - distance * 0.7f)).coerceIn(0.05f, 1f)
            val height = ((6 + 36 * factor) * density).toInt()
            bar.layoutParams = bar.layoutParams.apply { this.height = height }
        }
    }

    private fun resetUi() {
        binding.btnRecord.setImageResource(R.drawable.ic_mic)
        binding.tvStatus.text = getString(R.string.record_start_hint)
        binding.tvTimer.setTextColor(getColor(R.color.text))
        binding.tvTimer.text = "00:00"
        val density = resources.displayMetrics.density
        bars.forEach { bar ->
            bar.layoutParams = bar.layoutParams.apply { height = (6 * density).toInt() }
        }
    }

    private fun formatTime(ms: Long): String {
        val total = ms / 1000
        return "%02d:%02d".format(total / 60, total % 60)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onStop() {
        super.onStop()
        if (recording) stopRecording()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        releaseRecorder()
        super.onDestroy()
    }
}
