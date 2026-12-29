package com.localmusic.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * 把在线音频下载到手机「音乐/本地音乐」目录。
 * Android 10+ 通过 MediaStore 写入，无需存储权限；Android 9 及以下写入公共目录并触发媒体扫描。
 */
object Downloader {

    fun download(
        context: Context,
        url: String,
        fileName: String,
        referer: String? = null,
        onProgress: (Int) -> Unit,
        onFinish: (Boolean, String) -> Unit
    ) {
        val appContext = context.applicationContext
        var connection: HttpURLConnection? = null
        try {
            val parsed = URL(url)
            if (parsed.protocol != "http" && parsed.protocol != "https") {
                onFinish(false, "只支持 http/https 链接")
                return
            }

            connection = (parsed.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android) LocalMusic/1.0")
                if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
            }

            val code = connection.responseCode
            if (code !in 200..299) {
                onFinish(false, "下载失败：HTTP $code")
                return
            }
            val total = connection.contentLengthLong

            val safeName = sanitize(fileName, url)
            val mime = mimeOf(safeName)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveWithMediaStore(appContext, connection, safeName, mime, total, onProgress, onFinish)
            } else {
                saveToPublicDir(appContext, connection, safeName, total, onProgress, onFinish)
            }
        } catch (e: Exception) {
            onFinish(false, "下载失败：${e.message ?: "网络异常"}")
        } finally {
            connection?.disconnect()
        }
    }

    private fun saveWithMediaStore(
        context: Context,
        connection: HttpURLConnection,
        fileName: String,
        mime: String,
        total: Long,
        onProgress: (Int) -> Unit,
        onFinish: (Boolean, String) -> Unit
    ) {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.TITLE, fileName.substringBeforeLast('.'))
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(
                MediaStore.Audio.Media.RELATIVE_PATH,
                Environment.DIRECTORY_MUSIC + "/本地音乐"
            )
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            onFinish(false, "无法创建媒体条目")
            return
        }

        try {
            resolver.openOutputStream(uri)?.use { output ->
                connection.inputStream.use { input ->
                    copy(input, output, total, onProgress)
                }
            } ?: throw IllegalStateException("无法写入文件")

            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            onFinish(true, "已保存到 音乐/本地音乐")
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            onFinish(false, "下载失败：${e.message ?: "写入异常"}")
        }
    }

    private fun saveToPublicDir(
        context: Context,
        connection: HttpURLConnection,
        fileName: String,
        total: Long,
        onProgress: (Int) -> Unit,
        onFinish: (Boolean, String) -> Unit
    ) {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            "本地音乐"
        )
        if (!dir.exists() && !dir.mkdirs()) {
            onFinish(false, "无法创建音乐目录")
            return
        }
        val file = File(dir, fileName)
        try {
            FileOutputStream(file).use { output ->
                connection.inputStream.use { input ->
                    copy(input, output, total, onProgress)
                }
            }
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null, null)
            onFinish(true, "已保存到 ${file.absolutePath}")
        } catch (e: Exception) {
            runCatching { file.delete() }
            onFinish(false, "下载失败：${e.message ?: "写入异常"}")
        }
    }

    private fun copy(input: InputStream, output: OutputStream, total: Long, onProgress: (Int) -> Unit) {
        val buffer = ByteArray(64 * 1024)
        var copied = 0L
        var lastPercent = -1
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            copied += read
            if (total > 0) {
                val percent = (copied * 100 / total).toInt().coerceIn(0, 100)
                if (percent != lastPercent) {
                    lastPercent = percent
                    onProgress(percent)
                }
            }
        }
        output.flush()
    }

    private fun sanitize(fileName: String, url: String): String {
        var name = fileName.substringBefore('?').replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (!name.contains('.')) {
            val fromUrl = url.substringAfterLast('/').substringBefore('?')
            val ext = fromUrl.substringAfterLast('.', "")
            name = "$name.${ext.ifBlank { "mp3" }}"
        }
        return name.ifBlank { "audio_" + System.currentTimeMillis() + ".mp3" }
    }

    private fun mimeOf(name: String): String = when (name.substringAfterLast('.').lowercase()) {
        "mp3" -> "audio/mpeg"
        "m4a", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        else -> "audio/*"
    }

    fun fileNameFromUrl(url: String): String {
        val raw = url.substringAfterLast('/').substringBefore('?')
        val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        return sanitize(decoded, url)
    }
}
