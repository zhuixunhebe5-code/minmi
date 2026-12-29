package com.localmusic.ui

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.localmusic.R
import com.localmusic.data.Store
import com.localmusic.databinding.ActivityHiddenBinding

class HiddenActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHiddenBinding
    private lateinit var adapter: HiddenAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHiddenBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnRestoreAll.setOnClickListener { confirmRestoreAll() }

        adapter = HiddenAdapter { song ->
            Store.restore(this, song.id)
            load()
        }
        binding.rvSongs.layoutManager = LinearLayoutManager(this)
        binding.rvSongs.adapter = adapter

        load()
    }

    private fun load() {
        val list = Store.hiddenSongs(this).sortedBy { it.title }
        adapter.submit(list)

        binding.tvHint.text = getString(R.string.hidden_hint, list.size)
        binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        binding.rvSongs.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        binding.btnRestoreAll.visibility = if (list.isEmpty()) View.INVISIBLE else View.VISIBLE
    }

    private fun confirmRestoreAll() {
        AlertDialog.Builder(this)
            .setTitle(R.string.hidden_restore_all)
            .setMessage("恢复后这些歌曲会重新出现在音乐列表中。")
            .setPositiveButton("恢复") { _, _ ->
                Store.restoreAll(this)
                load()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
