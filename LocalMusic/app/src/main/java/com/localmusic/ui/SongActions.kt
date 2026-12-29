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

/** 歌曲的通用操作：播放、加入文件夹、隐藏、查看信息 */
object SongActions {

    fun play(context: Context, songs: List<Song>, index: Int) {
        if (songs.isEmpty()) return
        PlayerService.play(context, songs, index)
        val intent = Intent(context, PlayerActivity::class.java)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun showSheet(activity: Activity, song: Song, onChanged: () -> Unit) {
        val dialog = BottomSheetDialog(activity)
        val binding = DialogSongSheetBinding.inflate(activity.layoutInflater)
        dialog.setContentView(binding.root)

        binding.ivCover.setBackgroundResource(UiUtil.coverFor(song.id))
        binding.tvTitle.text = song.title
        binding.tvSub.text = "${song.subtitle} · ${song.durationText}"
        binding.tvPath.text = song.path

        binding.rowPlay.setOnClickListener {
            dialog.dismiss()
            play(activity, listOf(song), 0)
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
            hide(activity, song, onChanged)
        }
        binding.rowInfo.setOnClickListener {
            dialog.dismiss()
            showInfo(activity, song)
        }
        dialog.show()
    }

    fun hide(activity: Activity, song: Song, onChanged: () -> Unit) {
        Store.hide(activity, song)
        Toast.makeText(
            activity,
            "已隐藏「${song.title}」，可在 设置 → 已隐藏 中恢复",
            Toast.LENGTH_SHORT
        ).show()
        onChanged()
    }

    fun pickFolders(activity: Activity, song: Song, onChanged: () -> Unit) {
        val folders = Store.folders(activity)
        if (folders.isEmpty()) {
            promptCreateFolder(activity) { name ->
                if (name != null) {
                    Store.addToFolder(activity, name, listOf(song.id))
                    Toast.makeText(activity, "已加入「$name」", Toast.LENGTH_SHORT).show()
                    onChanged()
                }
            }
            return
        }

        val names = folders.map { it.name }.toTypedArray()
        val checked = folders.map { it.ids.contains(song.id) }.toBooleanArray()

        AlertDialog.Builder(activity)
            .setTitle(R.string.folder_pick_title)
            .setMultiChoiceItems(names, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton(R.string.folder_done) { _, _ ->
                names.forEachIndexed { i, name ->
                    if (checked[i]) {
                        Store.addToFolder(activity, name, listOf(song.id))
                    } else {
                        Store.removeFromFolder(activity, name, song.id)
                    }
                }
                Toast.makeText(activity, "文件夹已更新", Toast.LENGTH_SHORT).show()
                onChanged()
            }
            .setNeutralButton(R.string.folder_new) { _, _ ->
                promptCreateFolder(activity) { name ->
                    if (name != null) {
                        Store.addToFolder(activity, name, listOf(song.id))
                        Toast.makeText(activity, "已加入「$name」", Toast.LENGTH_SHORT).show()
                        onChanged()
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

    /** 媒体库条目改标题；文件系统扫到的文件直接改文件名 */
    private fun performRename(context: Context, song: Song, newTitle: String): Song? {
        if (song.uri.startsWith("content://")) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.TITLE, newTitle)
            }
            val changed = runCatching {
                context.contentResolver.update(Uri.parse(song.uri), values, null, null)
            }.getOrDefault(0)
            return if (changed > 0) song.copy(title = newTitle) else null
        }

        val file = File(song.path)
        if (!file.exists()) return null
        val extension = file.extension
        val target = File(
            file.parentFile,
            if (extension.isBlank()) newTitle else "$newTitle.$extension"
        )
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

    fun promptCreateFolder(activity: Activity, onCreated: (String?) -> Unit) {        val input = EditText(activity).apply {
            hint = "文件夹名称"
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
            .setPositiveButton("创建") { _, _ ->
                val name = input.text.toString().trim()
                when {
                    name.isEmpty() -> {
                        Toast.makeText(activity, "名称不能为空", Toast.LENGTH_SHORT).show()
                        onCreated(null)
                    }

                    !Store.createFolder(activity, name) -> {
                        Toast.makeText(activity, "文件夹已存在", Toast.LENGTH_SHORT).show()
                        onCreated(null)
                    }

                    else -> onCreated(name)
                }
            }
            .setNegativeButton("取消") { _, _ -> onCreated(null) }
            .show()
    }

    fun showInfo(activity: Activity, song: Song) {
        val message = buildString {
            appendLine("标题：${song.title}")
            appendLine("歌手：${song.artist}")
            appendLine("专辑：${song.album.ifBlank { "未知" }}")
            appendLine("时长：${song.durationText}")
            appendLine("大小：${UiUtil.sizeText(song.size)}")
            append("路径：${song.path}")
        }
        AlertDialog.Builder(activity)
            .setTitle("文件信息")
            .setMessage(message)
            .setPositiveButton("知道了", null)
            .show()
    }
}
