package com.localmusic.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.localmusic.R
import com.localmusic.data.MusicCache
import com.localmusic.data.Song
import com.localmusic.data.Store
import com.localmusic.databinding.ActivityHiddenBinding
import java.io.File

/** 已隐藏的音乐：可恢复显示，也可直接删除手机里的文件 */
class HiddenActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHiddenBinding
    private val items = mutableListOf<Song>()
    private lateinit var adapter: HiddenAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHiddenBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnRestoreAll.setOnClickListener { confirmRestoreAll() }

        adapter = HiddenAdapter()
        binding.rvHidden.layoutManager = LinearLayoutManager(this)
        binding.rvHidden.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        items.clear()
        items.addAll(Store.hiddenSongs(this))
        adapter.notifyDataSetChanged()
        val empty = items.isEmpty()
        binding.tvEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        binding.rvHidden.visibility = if (empty) View.GONE else View.VISIBLE
        binding.btnRestoreAll.visibility = if (empty) View.GONE else View.VISIBLE
    }

    private fun confirmRestoreAll() {
        Store.restoreAllHidden(this)
        MusicCache.clear()
        reload()
        Toast.makeText(this, R.string.hidden_restored, Toast.LENGTH_SHORT).show()
    }

    private fun restore(song: Song) {
        Store.restoreHidden(this, song.id)
        MusicCache.clear()
        reload()
        Toast.makeText(this, R.string.hidden_restored, Toast.LENGTH_SHORT).show()
    }

    private fun confirmDelete(song: Song) {
        AlertDialog.Builder(this)
            .setTitle(R.string.hidden_delete_title)
            .setMessage(getString(R.string.hidden_delete_msg, song.title))
            .setPositiveButton(R.string.hidden_delete) { _, _ ->
                if (SongActions.deleteFile(this, song)) {
                    reload()
                    Toast.makeText(this, R.string.hidden_delete_done, Toast.LENGTH_SHORT).show()
                } else if (!File(song.path).exists() && song.path.isNotBlank()) {
                    // 文件已经不在了，只清理隐藏记录
                    Store.removeHidden(this, song.id)
                    reload()
                    Toast.makeText(this, R.string.hidden_delete_done, Toast.LENGTH_SHORT).show()
                } else {
                    reload()
                    askAllFilesAccess()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 删除失败时引导开启「所有文件访问权限」 */
    private fun askAllFilesAccess() {
        AlertDialog.Builder(this)
            .setTitle(R.string.hidden_delete_failed)
            .setMessage(R.string.hidden_delete_denied)
            .setPositiveButton("去开启") { _, _ ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:$packageName")
                            )
                        )
                    }.onFailure {
                        startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private inner class HiddenAdapter : RecyclerView.Adapter<HiddenAdapter.VH>() {

        inner class VH(val view: View) : RecyclerView.ViewHolder(view) {
            val cover: ImageView = view.findViewById(R.id.ivCover)
            val title: TextView = view.findViewById(R.id.tvTitle)
            val sub: TextView = view.findViewById(R.id.tvSub)
            val restore: TextView = view.findViewById(R.id.btnRestore)
            val delete: TextView = view.findViewById(R.id.btnDelete)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_hidden, parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val song = items[position]
            holder.cover.setBackgroundResource(UiUtil.coverFor(song.id))
            holder.title.text = song.title
            holder.sub.text = "${song.subtitle} · ${song.durationText}"
            holder.restore.setOnClickListener { restore(song) }
            holder.delete.setOnClickListener { confirmDelete(song) }
        }

        override fun getItemCount(): Int = items.size
    }
}
