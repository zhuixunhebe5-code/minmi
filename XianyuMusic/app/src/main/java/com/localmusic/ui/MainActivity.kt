package com.localmusic.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.localmusic.R
import com.localmusic.data.MusicCache
import com.localmusic.data.Song
import com.localmusic.data.Store
import com.localmusic.databinding.ActivityMainBinding
import com.localmusic.player.PlaybackHub
import com.localmusic.player.PlayerService

class MainActivity : AppCompatActivity(), PlaybackHub.Listener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: SongAdapter
    private lateinit var folderAdapter: FolderAdapter
    private lateinit var dragHelper: ItemTouchHelper

    private var allSongs: List<Song> = emptyList()
    private var recentSort = false
    private var currentTab = 0
    private var lastAllFilesState = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted[audioPermission()] == true) {
            startScan()
        } else {
            showEmpty(getString(R.string.scan_need_permission), true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        adapter = SongAdapter(
            onClick = { pos ->
                val list = adapter.current
                if (pos in list.indices) SongActions.play(this, list, pos)
            },
            onMore = { pos ->
                adapter.current.getOrNull(pos)?.let { song ->
                    SongActions.showSheet(this, song) { afterSongChanged() }
                }
            }
        )
        binding.rvSongs.layoutManager = LinearLayoutManager(this)
        binding.rvSongs.adapter = adapter
        setupDragSort()

        folderAdapter = FolderAdapter { name -> openFolder(name) }
        binding.rvFolders.layoutManager = LinearLayoutManager(this)
        binding.rvFolders.adapter = folderAdapter

        binding.btnGrant.setOnClickListener { requestPermissions() }
        binding.btnRescan.setOnClickListener { startScan() }
        binding.btnNewFolder.setOnClickListener {
            SongActions.promptCreateFolder(this) { name ->
                if (name != null) {
                    Toast.makeText(this, getString(R.string.folder_created, name), Toast.LENGTH_SHORT).show()
                    refreshFolders()
                }
            }
        }

        binding.chipAll.setOnClickListener { selectRecent(false) }
        binding.chipRecent.setOnClickListener { selectRecent(true) }

        binding.tabSongs.setOnClickListener { switchTab(0) }
        binding.tabFolders.setOnClickListener { switchTab(1) }
        binding.tabSettings.setOnClickListener { switchTab(2) }

        binding.miniPlayer.miniPlay.setOnClickListener {
            PlayerService.command(this, PlayerService.ACTION_TOGGLE)
        }
        binding.miniPlayer.miniNext.setOnClickListener {
            PlayerService.command(this, PlayerService.ACTION_NEXT)
        }
        binding.miniPlayer.root.setOnClickListener {
            startActivity(Intent(this, PlayerActivity::class.java))
        }

        binding.rowRecord.setOnClickListener {
            startActivity(Intent(this, RecordActivity::class.java))
        }
        binding.rowHidden.setOnClickListener {
            startActivity(Intent(this, HiddenActivity::class.java))
        }
        binding.rowRescan.setOnClickListener { startScan() }
        binding.rowMinDuration.setOnClickListener { chooseMinDuration() }
        binding.rowAllFiles.setOnClickListener { openAllFilesSettings() }

        switchTab(0)

        MusicCache.load(this)
        lastAllFilesState = hasAllFilesAccess()
        if (hasAudioPermission()) {
            if (MusicCache.scanned) {
                allSongs = MusicCache.songs
                applyFilter()
                refreshFolders()
                updateSettings()
            } else {
                startScan()
            }
        } else {
            showEmpty(getString(R.string.scan_need_permission), true)
            requestPermissions()
        }
    }

    override fun onStart() {
        super.onStart()
        PlaybackHub.addListener(this)
    }

    override fun onStop() {
        super.onStop()
        PlaybackHub.removeListener(this)
    }

    override fun onResume() {
        super.onResume()
        val allFiles = hasAllFilesAccess()
        if (allFiles && !lastAllFilesState && MusicCache.scanned) {
            lastAllFilesState = allFiles
            startScan()
            return
        }
        lastAllFilesState = allFiles

        if (MusicCache.scanned) {
            allSongs = MusicCache.songs
            applyFilter()
        } else if (hasAudioPermission() && !MusicCache.scanning) {
            startScan()
        }
        refreshFolders()
        updateSettings()
    }

    // ---------------- 权限 ----------------

    private fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, audioPermission()) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }

    private fun requestPermissions() {
        val permissions = mutableListOf(audioPermission())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(permissions.toTypedArray())
    }

    private fun openAllFilesSettings() {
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
        } else {
            requestPermissions()
        }
    }

    // ---------------- 扫描 ----------------

    private fun startScan() {
        if (!hasAudioPermission()) {
            showEmpty(getString(R.string.scan_need_permission), true)
            requestPermissions()
            return
        }
        binding.tvScanInfo.text = getString(R.string.scanning)
        if (adapter.itemCount == 0) showEmpty(getString(R.string.scanning), false)

        val minMs = Store.minSeconds(this) * 1000L
        MusicCache.rescan(
            context = this,
            minMs = minMs,
            onProgress = { checked, found ->
                binding.tvScanInfo.text = getString(R.string.scan_progress, checked, found)
            }
        ) { list ->
            allSongs = list
            applyFilter()
            refreshFolders()
            updateSettings()
        }
    }

    private fun chooseMinDuration() {
        val values = longArrayOf(20, 30, 45, 60)
        val labels = values.map { "$it 秒" }.toTypedArray()
        val current = Store.minSeconds(this)
        val checked = values.indexOfFirst { it == current }.coerceAtLeast(0)
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.set_min_duration)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                Store.setMinSeconds(this, values[which])
                MusicCache.clear()
                dialog.dismiss()
                updateSettings()
                startScan()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------- 列表 ----------------

    private fun selectRecent(recent: Boolean) {
        recentSort = recent
        binding.chipAll.setBackgroundResource(if (recent) R.drawable.bg_chip else R.drawable.bg_chip_active)
        binding.chipAll.setTextColor(getColor(if (recent) R.color.text_dim else R.color.white))
        binding.chipRecent.setBackgroundResource(if (recent) R.drawable.bg_chip_active else R.drawable.bg_chip)
        binding.chipRecent.setTextColor(getColor(if (recent) R.color.white else R.color.text_dim))
        applyFilter()
    }

    private fun applyFilter() {
        val hidden = Store.hiddenIds(this)
        var list = allSongs.filterNot { hidden.contains(it.id) }
        val visibleTotal = list.size

        if (recentSort) list = list.sortedByDescending { it.dateAdded }

        val pinned = Store.pinnedIds(this)
        val orderIndex = Store.savedOrder(this)
            .withIndex()
            .associate { (index, id) -> id to index }
        if (orderIndex.isNotEmpty()) {
            list = list.sortedBy { orderIndex[it.id] ?: Int.MAX_VALUE }
        }
        list = list.sortedBy { if (pinned.contains(it.id)) 0 else 1 }

        adapter.pinnedIds = pinned
        adapter.dragEnabled = !recentSort
        adapter.submit(list)
        adapter.playingId = PlaybackHub.state.song?.id ?: -1L

        binding.chipAll.text = getString(R.string.chip_all, visibleTotal)

        binding.tvScanInfo.text = if (allSongs.isEmpty()) {
            getString(R.string.scanning)
        } else {
            getString(R.string.scan_info, visibleTotal, hidden.size)
        }

        val empty = list.isEmpty()
        binding.emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        binding.rvSongs.visibility = if (empty) View.GONE else View.VISIBLE
        if (empty) {
            binding.tvEmpty.text = getString(R.string.scan_empty, Store.minSeconds(this).toInt())
        }
    }

    private fun showEmpty(text: String, needGrant: Boolean) {
        binding.emptyView.visibility = View.VISIBLE
        binding.rvSongs.visibility = View.GONE
        binding.tvEmpty.text = text
        binding.btnGrant.visibility = if (needGrant) View.VISIBLE else View.GONE
    }

    private fun afterSongChanged() {
        if (MusicCache.scanned) allSongs = MusicCache.songs
        applyFilter()
        refreshFolders()
        updateSettings()
    }

    // ---------------- 拖拽排序 ----------------

    private fun setupDragSort() {
        adapter.dragStarter = { holder -> dragHelper.startDrag(holder) }
        dragHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                adapter.move(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)
                return true
            }

            override fun isLongPressDragEnabled(): Boolean = false

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                Store.saveOrder(this@MainActivity, adapter.current.map { it.id })
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit
        })
        dragHelper.attachToRecyclerView(binding.rvSongs)
    }

    // ---------------- 文件夹 / 设置 ----------------

    private fun switchTab(tab: Int) {
        currentTab = tab
        binding.pageSongs.visibility = if (tab == 0) View.VISIBLE else View.GONE
        binding.pageFolders.visibility = if (tab == 1) View.VISIBLE else View.GONE
        binding.pageSettings.visibility = if (tab == 2) View.VISIBLE else View.GONE

        val tintActive = getColor(R.color.accent)
        val tintIdle = getColor(R.color.muted_deep)
        binding.songsLabel.setTextColor(if (tab == 0) tintActive else tintIdle)
        binding.foldersLabel.setTextColor(if (tab == 1) tintActive else tintIdle)
        binding.settingsLabel.setTextColor(if (tab == 2) tintActive else tintIdle)
        binding.songsIcon.imageTintList =
            android.content.res.ColorStateList.valueOf(if (tab == 0) tintActive else tintIdle)
        binding.foldersIcon.imageTintList =
            android.content.res.ColorStateList.valueOf(if (tab == 1) tintActive else tintIdle)
        binding.settingsIcon.imageTintList =
            android.content.res.ColorStateList.valueOf(if (tab == 2) tintActive else tintIdle)

        if (tab == 1) refreshFolders()
        if (tab == 2) updateSettings()
    }

    private fun refreshFolders() {
        val folders = Store.folders(this)
        val data = folders.map { folder ->
            folder to MusicCache.songs.filter { folder.ids.contains(it.id) }
        }
        folderAdapter.submit(data)
        binding.tvFolderEmpty.visibility = if (data.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateSettings() {
        binding.tvMinDurationValue.text = "${Store.minSeconds(this)} 秒"
        binding.tvHiddenCount.text = getString(R.string.set_hidden_count, Store.hiddenCount(this))
        binding.tvAllFilesStatus.text = if (hasAllFilesAccess()) {
            getString(R.string.set_all_files_granted)
        } else {
            getString(R.string.set_all_files_denied)
        }
        binding.tvAllFilesStatus.setTextColor(
            getColor(if (hasAllFilesAccess()) R.color.ok else R.color.muted)
        )
    }

    private fun openFolder(name: String) {
        startActivity(
            Intent(this, FolderActivity::class.java).putExtra(FolderActivity.EXTRA_NAME, name)
        )
    }

    // ---------------- 播放状态 ----------------

    override fun onState(state: PlaybackHub.State) {
        adapter.playingId = state.song?.id ?: -1L
        val song = state.song
        if (song == null) {
            binding.miniPlayer.root.visibility = View.GONE
            return
        }
        binding.miniPlayer.root.visibility = View.VISIBLE
        binding.miniPlayer.miniTitle.text = song.title
        binding.miniPlayer.miniSub.text = song.subtitle
        binding.miniPlayer.miniPlay.setImageResource(
            if (state.playing) R.drawable.ic_pause else R.drawable.ic_play
        )
    }
}
