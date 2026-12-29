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
        val pinned = Store.isPinned(activity, song.id)
        binding.tvPinLabel.text = activity.getString(
            if (pinned) R.string.act_unpin else R.string.act_pin
        )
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

    /**
     * 重命名：
     * 1) 媒体库条目优先改 DISPLAY_NAME（自己创建的录音/下载文件可直接改文件名，且 ID 不变）
     * 2) 改不了文件名时退化为只改标题
     * 3) 文件系统里的文件（file://）直接重命名文件
     */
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
                val actualName = queryDisplayName(context, uri) ?: newFileName
                val parent = song.path.substringBeforeLast('/', "")
                return song.copy(
                    title = newTitle,
                    path = if (parent.isBlank()) song.path else "$parent/$actualName"
                )
            }

            // 没有改文件名的权限，至少改显示标题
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
        val extension = oldPath.substringAfterLast('/', "")
            .substringAfterLast('.', "")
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
