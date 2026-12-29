package com.localmusic.ui

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.localmusic.R
import com.localmusic.data.MusicCache
import com.localmusic.data.Song
import com.localmusic.data.Store
import com.localmusic.databinding.ActivityFolderBinding
import com.localmusic.player.PlaybackHub

class FolderActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_NAME = "folder_name"
    }

    private lateinit var binding: ActivityFolderBinding
    private lateinit var adapter: SongAdapter

    private val folderName: String by lazy {
        intent.getStringExtra(EXTRA_NAME).orEmpty()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFolderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.tvTitle.text = folderName
        binding.btnBack.setOnClickListener { finish() }
        binding.btnRemove.setOnClickListener { confirmDeleteFolder() }

        adapter = SongAdapter(
            onClick = { pos ->
                val list = adapter.current
                if (pos in list.indices) SongActions.play(this, list, pos)
            },
            onMore = { pos ->
                adapter.current.getOrNull(pos)?.let { song ->
                    SongActions.showSheet(this, song) { loadSongs() }
                }
            }
        )
        binding.rvSongs.layoutManager = LinearLayoutManager(this)
        binding.rvSongs.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        loadSongs()
    }

    private fun loadSongs() {
        MusicCache.ensure(this, Store.minSeconds(this) * 1000) { all ->
            val ids = Store.folderIds(this, folderName)
            val pinned = Store.pinnedIds(this)
            val list = all.filter { ids.contains(it.id) }
                .sortedByDescending { if (pinned.contains(it.id)) 1 else 0 }
            adapter.pinnedIds = pinned
            adapter.submit(list)
            adapter.playingId = PlaybackHub.state.song?.id ?: -1L
            val minutes = list.sumOf { it.duration } / 60000
            binding.tvMeta.text = "${list.size} 首 · $minutes 分钟"
            binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            binding.rvSongs.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun confirmDeleteFolder() {
        AlertDialog.Builder(this)
            .setTitle("删除文件夹")
            .setMessage("只会删除这个分组，手机里的音频文件不会被删除。")
            .setPositiveButton("删除") { _, _ ->
                Store.deleteFolder(this, folderName)
                finish()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
