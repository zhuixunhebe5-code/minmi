package com.localmusic.ui

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.media.MediaScannerConnection
import android.media.projection.MediaProjectionManager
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
import com.localmusic.data.CaptureState
import com.localmusic.data.MusicCache
import com.localmusic.databinding.ActivityRecordBinding
import com.localmusic.player.CaptureService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 录音页：中间大圆钮开始 / 结束，两种音源（系统播放声音 / 麦克风）。
 */
class RecordActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRecordBinding
    private val handler = Handler(Looper.getMainLooper())
    private val bars = mutableListOf<View>()

    private var recorder: MediaRecorder? = null
    private var pfd: ParcelFileDescriptor? = null
    private var pendingUri: Uri? = null
    private var pendingFile: File? = null
    private var pendingName: String = ""
    private var recordingMic = false
    private var startedAt = 0L

    private var systemMode = true
    private var systemRecording = false
    private var pendingGrant: (() -> Unit)? = null

    private val projectionManager: MediaProjectionManager by lazy {
        getSystemService(MediaProjectionManager::class.java)
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!recordingMic) return
            binding.tvTimer.text = formatTime(SystemClock.elapsedRealtime() - startedAt)
            updateLevels()
            handler.postDelayed(this, 100)
        }
    }

    private val watcher = object : Runnable {
        override fun run() {
            if (CaptureState.recording) {
                binding.tvTimer.text =
                    formatTime(SystemClock.elapsedRealtime() - CaptureState.startedAt)
                handler.postDelayed(this, 100)
                return
            }
            if (systemRecording) {
                systemRecording = false
                CaptureState.savedName?.let {
                    toast(getString(R.string.record_saved, it))
                    MusicCache.clear()
                }
                CaptureState.error?.let { toast(it) }
                resetUi()
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val action = pendingGrant
        pendingGrant = null
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            action?.invoke()
        } else {
            toast(getString(R.string.record_need_permission))
        }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            CaptureState.reset()
            CaptureService.start(this, result.resultCode, data, buildSystemName())
            systemRecording = true
            binding.btnRecord.setBackgroundResource(R.drawable.bg_record_stop)
            binding.ivRecordIcon.setImageResource(R.drawable.ic_stop)
            binding.tvStatus.text = getString(R.string.record_system_recording)
            binding.tvTimer.setTextColor(getColor(R.color.danger))
            binding.tvTimer.text = "00:00"
            handler.post(watcher)
        } else {
            toast(getString(R.string.record_projection_denied))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRecordBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnRecord.setOnClickListener {
            when {
                systemRecording -> CaptureService.stop(this)
                recordingMic -> stopMicRecording()
                else -> startRecord()
            }
        }

        binding.sourceSystem.setOnClickListener { selectSource(true) }
        binding.sourceMic.setOnClickListener { selectSource(false) }
        selectSource(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)

        buildLevelBars()
    }

    override fun onResume() {
        super.onResume()
        if (CaptureState.recording && !systemRecording) {
            systemRecording = true
            binding.btnRecord.setBackgroundResource(R.drawable.bg_record_stop)
            binding.ivRecordIcon.setImageResource(R.drawable.ic_stop)
            binding.tvStatus.text = getString(R.string.record_system_recording)
            binding.tvTimer.setTextColor(getColor(R.color.danger))
            handler.post(watcher)
        }
    }

    // ---------------- 音源 ----------------

    private fun selectSource(system: Boolean) {
        if (recordingMic || systemRecording) {
            toast("请先结束当前录音")
            return
        }
        if (system && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            toast(getString(R.string.record_need_android10))
            return
        }
        systemMode = system
        binding.sourceSystem.setBackgroundResource(
            if (system) R.drawable.bg_chip_active else R.drawable.bg_chip
        )
        binding.sourceSystem.setTextColor(getColor(if (system) R.color.white else R.color.text_dim))
        binding.sourceMic.setBackgroundResource(
            if (!system) R.drawable.bg_chip_active else R.drawable.bg_chip
        )
        binding.sourceMic.setTextColor(getColor(if (!system) R.color.white else R.color.text_dim))
        binding.tvStatus.text = getString(
            if (system) R.string.record_system_hint else R.string.record_start_hint
        )
    }

    private fun startRecord() {
        ensurePermission {
            if (systemMode) {
                CaptureState.reset()
                runCatching {
                    projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
                }.onFailure { toast("无法发起录制授权：${it.message}") }
            } else {
                startMicRecording()
            }
        }
    }

    private fun ensurePermission(onGranted: () -> Unit) {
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
        if (needed.isEmpty()) {
            onGranted()
        } else {
            pendingGrant = onGranted
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    // ---------------- 麦克风 ----------------

    private fun startMicRecording() {
        if (recordingMic) return
        if (!prepareMicOutput()) {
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
            recordingMic = true
            startedAt = SystemClock.elapsedRealtime()
            binding.btnRecord.setBackgroundResource(R.drawable.bg_record_stop)
            binding.ivRecordIcon.setImageResource(R.drawable.ic_stop)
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

    private fun stopMicRecording() {
        if (!recordingMic) return
        recordingMic = false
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
                runCatching {
                    contentResolver.update(
                        uri,
                        ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
                        null,
                        null
                    )
                }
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

    private fun prepareMicOutput(): Boolean {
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

    private fun buildSystemName(): String =
        "系统录音_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date()) + ".wav"

    // ---------------- 界面 ----------------

    private fun buildLevelBars() {
        val density = resources.displayMetrics.density
        binding.levelRow.gravity = Gravity.CENTER or Gravity.BOTTOM
        repeat(11) {
            val bar = View(this)
            bar.layoutParams = LinearLayout.LayoutParams(
                (5 * density).toInt(),
                (6 * density).toInt()
            ).apply {
                marginStart = (3 * density).toInt()
                marginEnd = (3 * density).toInt()
            }
            bar.setBackgroundResource(R.drawable.bg_level_bar)
            bar.alpha = 0.75f
            binding.levelRow.addView(bar)
            bars.add(bar)
        }
    }

    private fun updateLevels() {
        val amplitude = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
        val level = (amplitude / 32767f).coerceIn(0f, 1f)
        val density = resources.displayMetrics.density
        val center = (bars.size - 1) / 2f
        bars.forEachIndexed { index, bar ->
            val distance = kotlin.math.abs(index - center) / (bars.size / 1.8f)
            val factor = (level * (1f - distance * 0.7f)).coerceIn(0.06f, 1f)
            val height = ((6 + 34 * factor) * density).toInt()
            bar.layoutParams = bar.layoutParams.apply { this.height = height }
        }
    }

    private fun resetUi() {
        binding.btnRecord.setBackgroundResource(R.drawable.bg_record_circle)
        binding.ivRecordIcon.setImageResource(R.drawable.ic_mic)
        binding.tvStatus.text = getString(
            if (systemMode) R.string.record_system_hint else R.string.record_start_hint
        )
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

    override fun onStop() {
        super.onStop()
        if (recordingMic) stopMicRecording()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(watcher)
        releaseRecorder()
        super.onDestroy()
    }
}
