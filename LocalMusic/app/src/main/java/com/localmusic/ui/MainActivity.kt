package com.localmusic.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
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
    private lateinit var dragHelper: ItemTouchHelper
    private lateinit var folderAdapter: FolderAdapter

    private var allSongs: List<Song> = emptyList()
    private var currentTab = 0
    private var recentSort = false
    private var query = ""
    private var lastAllFilesState = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasAudioPermission()) {
            startScan()
        } else {
            showEmpty(getString(R.string.permission_needed), true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        adapter = SongAdapter(
            onClick = { pos ->
                val list = adapter.current
                if (pos in list.indices) playFrom(list, pos)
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

        binding.btnRescan.setOnClickListener { startScan() }
        binding.btnGrant.setOnClickListener { requestPermissions() }
        binding.btnOnline.setOnClickListener {
            startActivity(Intent(this, OnlineActivity::class.java))
        }
        binding.rowOnline.setOnClickListener {
            startActivity(Intent(this, OnlineActivity::class.java))
        }
        binding.rowAllFiles.setOnClickListener {
            if (hasAllFilesAccess()) {
                Toast.makeText(this, "已获得所有文件访问权限", Toast.LENGTH_SHORT).show()
            } else {
                requestAllFilesAccess()
            }
        }
        binding.btnRecord.setOnClickListener {
            startActivity(Intent(this, RecordActivity::class.java))
        }
        binding.rowRecord.setOnClickListener {
            startActivity(Intent(this, RecordActivity::class.java))
        }

        binding.chipAll.setOnClickListener { selectRecent(false) }
        binding.chipRecent.setOnClickListener { selectRecent(true) }
        binding.chipHidden.setOnClickListener {
            startActivity(Intent(this, HiddenActivity::class.java))
        }

        binding.tabSongs.setOnClickListener { switchTab(0) }
        binding.tabFolders.setOnClickListener { switchTab(1) }
        binding.tabSettings.setOnClickListener { switchTab(2) }

        binding.rowHidden.setOnClickListener {
            startActivity(Intent(this, HiddenActivity::class.java))
        }
        binding.rowMinDuration.setOnClickListener { chooseMinDuration() }
        binding.rowRescan.setOnClickListener { startScan() }
        binding.folderNew.setOnClickListener {
            SongActions.promptCreateFolder(this) { name ->
                if (name != null) {
                    refreshFolders()
                    Toast.makeText(this, "已创建「$name」", Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.etSearch.doAfterTextChanged { text ->
            query = text?.toString().orEmpty()
            binding.btnClear.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
            applyFilter()
        }
        binding.btnClear.setOnClickListener { binding.etSearch.setText("") }

        binding.miniPlayer.miniPlay.setOnClickListener {
            PlayerService.command(this, PlayerService.ACTION_TOGGLE)
        }
        binding.miniPlayer.miniNext.setOnClickListener {
            PlayerService.command(this, PlayerService.ACTION_NEXT)
        }
        binding.miniPlayer.root.setOnClickListener {
            startActivity(Intent(this, PlayerActivity::class.java))
        }

        // 沿用上次扫描的数据库，有缓存就不再自动扫描
        MusicCache.load(this)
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
            showEmpty(getString(R.string.permission_needed), true)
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
        // 从系统设置返回时，若刚授予「所有文件访问权限」则重新全盘扫描
        val granted = hasAllFilesAccess()
        if (granted && !lastAllFilesState && MusicCache.scanned) {
            lastAllFilesState = granted
            startScan()
            return
        }
        lastAllFilesState = granted

        if (MusicCache.scanned) {
            allSongs = MusicCache.songs
            applyFilter()
        } else if (hasAudioPermission() && !MusicCache.scanning) {
            // 下载了新歌或缓存被清空时自动重扫
            startScan()
        }
        refreshFolders()
        updateSettings()
    }

    // ---------------- 权限与扫描 ----------------

    private fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, audioPermission()) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestPermissions() {
        val permissions = mutableListOf(audioPermission())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(permissions.toTypedArray())
    }

    private fun startScan() {
        if (!hasAudioPermission()) {
            showEmpty(getString(R.string.permission_needed), true)
            return
        }
        binding.tvScanInfo.text = getString(R.string.scanning)
        if (adapter.itemCount == 0) showEmpty(getString(R.string.scanning), false)

        val minSeconds = Store.minSeconds(this).toInt()
        MusicCache.rescan(
            context = this,
            minMs = minSeconds * 1000L,
            onProgress = { scanned, found ->
                binding.tvScanInfo.text = getString(R.string.scan_progress, scanned, found)
            }
        ) { list ->
            allSongs = list
            applyFilter()
            refreshFolders()
            updateSettings()
            binding.tvScanInfo.text = getString(R.string.scan_done, list.size, minSeconds)
        }
        maybeAskAllFiles()
    }

    private fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }

    private fun requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Toast.makeText(this, "当前系统版本无需该权限", Toast.LENGTH_SHORT).show()
            return
        }
        val appIntent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:$packageName")
        )
        val opened = runCatching { startActivity(appIntent) }.isSuccess
        if (!opened) {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        }
    }

    private fun maybeAskAllFiles() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (hasAllFilesAccess()) return
        val prefs = getSharedPreferences("ui_state", MODE_PRIVATE)
        if (prefs.getBoolean("all_files_asked", false)) return
        prefs.edit().putBoolean("all_files_asked", true).apply()

        AlertDialog.Builder(this)
            .setTitle(R.string.all_files_dialog_title)
            .setMessage(R.string.all_files_dialog_msg)
            .setPositiveButton(R.string.all_files_go) { _, _ -> requestAllFilesAccess() }
            .setNegativeButton(R.string.all_files_later, null)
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

        if (query.isNotBlank()) {
            val q = query.trim()
            list = list.filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.artist.contains(q, ignoreCase = true) ||
                    it.album.contains(q, ignoreCase = true)
            }
        }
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
        adapter.dragEnabled = query.isBlank() && !recentSort
        adapter.submit(list)
        adapter.playingId = PlaybackHub.state.song?.id ?: -1L

        binding.chipAll.text = "全部 $visibleTotal"
        binding.chipHidden.text = "已隐藏 ${hidden.size}"
        binding.tvScanInfo.text = if (allSongs.isEmpty()) {
            getString(R.string.scanning)
        } else {
            "已扫描 ${allSongs.size} 首 · 时长 ≥ ${Store.minSeconds(this)} 秒"
        }

        if (list.isEmpty() && currentTab == 0) {
            val msg = if (allSongs.isEmpty()) {
                getString(R.string.scan_empty, Store.minSeconds(this).toInt())
            } else {
                "没有匹配的歌曲"
            }
            showEmpty(msg, allSongs.isEmpty())
        } else {
            binding.emptyView.visibility = View.GONE
        }
    }

    private fun showEmpty(text: String, showGrant: Boolean) {
        binding.emptyView.visibility = View.VISIBLE
        binding.tvEmpty.text = text
        binding.btnGrant.visibility = if (showGrant) View.VISIBLE else View.GONE
    }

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
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                adapter.move(from, to)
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

    private fun playFrom(list: List<Song>, index: Int) {
        PlayerService.play(this, list, index)
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    private fun afterSongChanged() {
        if (MusicCache.scanned) allSongs = MusicCache.songs
        applyFilter()
        refreshFolders()
        updateSettings()
    }

    // ---------------- 文件夹 / 设置 ----------------

    private fun switchTab(tab: Int) {
        currentTab = tab
        val songsTab = tab == 0
        binding.rvSongs.visibility = if (songsTab) View.VISIBLE else View.GONE
        if (!songsTab) binding.emptyView.visibility = View.GONE
        binding.pageFolders.visibility = if (tab == 1) View.VISIBLE else View.GONE
        binding.pageSettings.visibility = if (tab == 2) View.VISIBLE else View.GONE
        binding.searchBox.visibility = if (songsTab) View.VISIBLE else View.GONE
        (binding.chipRow.parent as View).visibility = if (songsTab) View.VISIBLE else View.GONE

        val active = getColor(R.color.accent)
        val inactive = getColor(R.color.muted)
        binding.ivTabSongs.imageTintList = ColorStateList.valueOf(if (tab == 0) active else inactive)
        binding.ivTabFolders.imageTintList = ColorStateList.valueOf(if (tab == 1) active else inactive)
        binding.ivTabSettings.imageTintList = ColorStateList.valueOf(if (tab == 2) active else inactive)
        binding.tvTabSongs.setTextColor(if (tab == 0) active else inactive)
        binding.tvTabFolders.setTextColor(if (tab == 1) active else inactive)
        binding.tvTabSettings.setTextColor(if (tab == 2) active else inactive)

        if (songsTab) applyFilter()
        if (tab == 1) refreshFolders()
        if (tab == 2) updateSettings()
    }

    private fun refreshFolders() {
        val items = Store.folders(this).map { folder ->
            val songs = allSongs.filter { folder.ids.contains(it.id) }
            FolderAdapter.Item(folder.name, songs.size, songs.sumOf { it.duration })
        }.sortedByDescending { it.count }
        folderAdapter.submit(items)
        binding.tvFolderEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openFolder(name: String) {
        startActivity(
            Intent(this, FolderActivity::class.java)
                .putExtra(FolderActivity.EXTRA_NAME, name)
        )
    }

    private fun updateSettings() {
        binding.tvHiddenCount.text = getString(R.string.set_hidden_count, Store.hiddenCount(this))
        val min = Store.minSeconds(this)
        binding.tvMinDuration.text = "$min 秒"
        binding.tvMinDurationDesc.text = getString(R.string.set_min_duration_desc, min.toInt())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            binding.rowAllFiles.visibility = View.VISIBLE
            val granted = hasAllFilesAccess()
            binding.tvAllFilesStatus.text = getString(
                if (granted) R.string.all_files_granted else R.string.all_files_not_granted
            )
            binding.tvAllFilesStatus.setTextColor(
                getColor(if (granted) R.color.ok else R.color.accent)
            )
        } else {
            binding.rowAllFiles.visibility = View.GONE
        }
    }

    private fun chooseMinDuration() {
        val labels = arrayOf("20 秒", "30 秒", "45 秒", "60 秒")
        val values = longArrayOf(20, 30, 45, 60)
        val checked = values.indexOf(Store.minSeconds(this)).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.set_min_duration)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                Store.setMinSeconds(this, values[which])
                dialog.dismiss()
                updateSettings()
                startScan()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------- 播放状态 ----------------

    override fun onState(state: PlaybackHub.State) {
        val song = state.song
        val mini = binding.miniPlayer
        mini.root.visibility = if (song == null) View.GONE else View.VISIBLE
        if (song == null) {
            adapter.playingId = -1L
            return
        }
        mini.miniTitle.text = song.title
        mini.miniArtist.text = song.subtitle
        mini.miniCover.setBackgroundResource(UiUtil.coverFor(song.id))
        mini.miniPlay.setImageResource(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play)
        mini.miniRepeat.visibility =
            if (state.mode == PlayerService.MODE_ONE) View.VISIBLE else View.GONE
        mini.miniProgress.progress =
            if (state.duration > 0) (state.position * 100 / state.duration).coerceIn(0, 100) else 0
        adapter.playingId = song.id
    }
}
