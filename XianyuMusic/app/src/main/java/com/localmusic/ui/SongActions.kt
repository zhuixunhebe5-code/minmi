package com.localmusic.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.MediaStore
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.localmusic.R
import com.localmusic.data.MusicCache
import com.localmusic.data.Song
import com.localmusic.data.Store
import com.localmusic.databinding.DialogSongSheetBinding
import com.localmusic.player.PlayerService
import java.io.File

/** 歌曲通用操作：播放、置顶、加入文件夹、重命名、隐藏、查看信息 */
object SongActions {

    fun play(context: Context, songs: List<Song>, index: Int) {
        if (songs.isEmpty()) return
        PlayerService.play(context, songs, index)
        val intent = Intent(context, PlayerActivity::class.java)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun showSheet(activity: Activity, song: Song, onChanged: () -> Unit) {
        val binding = DialogSongSheetBinding.inflate(activity.layoutInflater)
        val dialog = BottomSheetDialog(activity)
        dialog.setContentView(binding.root)

        binding.tvTitle.text = song.title
        binding.tvSub.text = "${song.subtitle} · ${song.durationText}"

        binding.rowPlay.setOnClickListener {
            dialog.dismiss()
            play(activity, listOf(song), 0)
        }

        val pinned = Store.isPinned(activity, song.id)
        binding.tvPinLabel.text =
            activity.getString(if (pinned) R.string.act_unpin else R.string.act_pin)
        binding.rowPin.setOnClickListener {
            dialog.dismiss()
            val nowPinned = Store.togglePin(activity, song.id)
            Toast.makeText(
                activity,
                if (nowPinned) R.string.pin_done else R.string.pin_removed,
                Toast.LENGTH_SHORT
            ).show()
            onChanged()
        }

        binding.rowFolder.setOnClickListener {
            dialog.dismiss()
            pickFolders(activity, song, onChanged)
        }

        binding.rowRename.setOnClickListener {
            dialog.dismiss()
            rename(activity, song, onChanged)
        }

        binding.rowHide.setOnClickListener {
            dialog.dismiss()
            Store.hide(activity, song)
            Toast.makeText(activity, getString(activity, R.string.act_hide), Toast.LENGTH_SHORT).show()
            onChanged()
        }

        binding.rowInfo.setOnClickListener {
            dialog.dismiss()
            showInfo(activity, song)
        }

        dialog.show()
    }

    private fun getString(activity: Activity, res: Int): String = activity.getString(res)

    fun hide(activity: Activity, song: Song, onChanged: () -> Unit) {
        Store.hide(activity, song)
        Toast.makeText(activity, R.string.act_hide, Toast.LENGTH_SHORT).show()
        onChanged()
    }

    fun showInfo(activity: Activity, song: Song) {
        val text = buildString {
            appendLine("名称：${song.title}")
            appendLine("歌手：${song.subtitle}")
            appendLine("专辑：${song.album.ifBlank { "未知" }}")
            appendLine("时长：${song.durationText}")
            appendLine("大小：${song.size / 1024 / 1024} MB")
            appendLine("路径：${song.path}")
            append("URI：${song.uri}")
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.act_info)
            .setMessage(text)
            .setPositiveButton("关闭", null)
            .show()
    }

    fun pickFolders(activity: Activity, song: Song, onChanged: () -> Unit) {
        val folders = Store.folders(activity)
        if (folders.isEmpty()) {
            promptCreateFolder(activity) { name ->
                if (name != null) {
                    Store.addToFolder(activity, name, listOf(song.id))
                    onChanged()
                }
            }
            return
        }

        val names = folders.map { it.name }.toTypedArray()
        val checked = folders.map { it.ids.contains(song.id) }.toBooleanArray()

        AlertDialog.Builder(activity)
            .setTitle(R.string.folder_pick_title)
            .setMultiChoiceItems(names, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton(R.string.folder_done) { _, _ ->
                names.forEachIndexed { i, name ->
                    if (checked[i]) {
                        Store.addToFolder(activity, name, listOf(song.id))
                    } else {
                        Store.removeFromFolder(activity, name, song.id)
                    }
                }
                onChanged()
            }
            .setNeutralButton(R.string.folder_new) { _, _ ->
                promptCreateFolder(activity) { name ->
                    if (name != null) {
                        Store.addToFolder(activity, name, listOf(song.id))
                        onChanged()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    fun promptCreateFolder(activity: Activity, onCreated: (String?) -> Unit) {
        val input = EditText(activity).apply {
            hint = activity.getString(R.string.folder_name_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
            setTextColor(activity.getColor(R.color.text))
            setHintTextColor(activity.getColor(R.color.muted))
        }
        val container = FrameLayout(activity).apply {
            setPadding(56, 24, 56, 0)
            addView(input)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.folder_new)
            .setView(container)
            .setPositiveButton("确定") { _, _ ->
                val name = input.text.toString().trim()
                when {
                    name.isEmpty() -> onCreated(null)
                    Store.createFolder(activity, name) -> {
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.folder_created, name),
                            Toast.LENGTH_SHORT
                        ).show()
                        onCreated(name)
                    }
                    else -> {
                        Toast.makeText(activity, "已存在同名文件夹", Toast.LENGTH_SHORT).show()
                        onCreated(null)
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    fun rename(activity: Activity, song: Song, onChanged: () -> Unit) {
        val input = EditText(activity).apply {
            setText(song.title)
            setSelection(song.title.length)
            hint = activity.getString(R.string.rename_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
            setTextColor(activity.getColor(R.color.text))
            setHintTextColor(activity.getColor(R.color.muted))
        }
        val container = FrameLayout(activity).apply {
            setPadding(56, 24, 56, 0)
            addView(input)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.rename_title)
            .setView(container)
            .setPositiveButton("确定") { _, _ ->
                val newTitle = input.text.toString().trim()
                if (newTitle.isEmpty()) {
                    Toast.makeText(activity, R.string.rename_empty, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (newTitle == song.title) return@setPositiveButton

                val updated = performRename(activity, song, newTitle)
                if (updated == null) {
                    Toast.makeText(activity, R.string.rename_failed, Toast.LENGTH_SHORT).show()
                } else {
                    Store.setTitleOverride(activity, song.id, newTitle)
                    MusicCache.patch(song.id) { updated }
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.rename_done, newTitle),
                        Toast.LENGTH_SHORT
                    ).show()
                    onChanged()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun performRename(context: Context, song: Song, newTitle: String): Song? {
        if (song.uri.startsWith("content://")) {
            val uri = Uri.parse(song.uri)
            val newFileName = buildFileName(newTitle, song.path)
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.TITLE, newTitle)
                put(MediaStore.Audio.Media.DISPLAY_NAME, newFileName)
            }
            val renamed = runCatching {
                context.contentResolver.update(uri, values, null, null)
            }.getOrDefault(0)
            if (renamed > 0) {
                val actual = queryDisplayName(context, uri) ?: newFileName
                val parent = song.path.substringBeforeLast('/', "")
                return song.copy(
                    title = newTitle,
                    path = if (parent.isBlank()) song.path else "$parent/$actual"
                )
            }
            val titleOnly = runCatching {
                context.contentResolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Audio.Media.TITLE, newTitle) },
                    null,
                    null
                )
            }.getOrDefault(0)
            if (titleOnly > 0) {
                Toast.makeText(context, R.string.rename_title_only, Toast.LENGTH_LONG).show()
                return song.copy(title = newTitle)
            }
            return null
        }

        val file = File(song.path)
        if (!file.exists()) return null
        val target = File(file.parentFile, buildFileName(newTitle, song.path))
        if (target.exists()) {
            Toast.makeText(context, R.string.rename_exists, Toast.LENGTH_SHORT).show()
            return null
        }
        if (!file.renameTo(target)) return null
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), null, null)
        return song.copy(
            title = newTitle,
            path = target.absolutePath,
            uri = Uri.fromFile(target).toString()
        )
    }

    private fun buildFileName(newTitle: String, oldPath: String): String {
        val extension = oldPath.substringAfterLast('/', "").substringAfterLast('.', "")
        return if (extension.isBlank()) newTitle else "$newTitle.$extension"
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(MediaStore.Audio.Media.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()

    /** 真正删除手机里的文件，返回是否成功 */
    fun deleteFile(context: Context, song: Song): Boolean {
        var deleted = false
        if (song.uri.startsWith("content://")) {
            deleted = runCatching {
                context.contentResolver.delete(Uri.parse(song.uri), null, null) > 0
            }.getOrDefault(false)
        }
        if (!deleted && song.path.isNotBlank()) {
            val file = File(song.path)
            deleted = runCatching { file.exists() && file.delete() }.getOrDefault(false)
            if (deleted) {
                MediaScannerConnection.scanFile(context, arrayOf(song.path), null, null)
            }
        }
        if (deleted) {
            Store.removeHidden(context, song.id)
            MusicCache.remove(song.id)
        }
        return deleted
    }
}
