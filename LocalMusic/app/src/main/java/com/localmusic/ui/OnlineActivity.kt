package com.localmusic.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.localmusic.R
import com.localmusic.data.Downloader
import com.localmusic.data.MusicCache
import com.localmusic.data.OnlineSource
import com.localmusic.databinding.ActivityOnlineBinding
import java.util.concurrent.Executors

/**
 * 在线音乐：搜索 Internet Archive 公共/CC 授权音频，或粘贴音频直链下载到本地。
 */
class OnlineActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnlineBinding
    private lateinit var adapter: OnlineAdapter
    private val executor = Executors.newSingleThreadExecutor()
    private var pendingAction: (() -> Unit)? = null

    private val storagePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingAction
        pendingAction = null
        if (granted) action?.invoke() else toast("没有存储权限，无法保存文件")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOnlineBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        adapter = OnlineAdapter { track -> requestDownload(track) }
        binding.rvResults.layoutManager = LinearLayoutManager(this)
        binding.rvResults.adapter = adapter

        binding.btnSearch.setOnClickListener { submit() }
        binding.etQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                submit()
                true
            } else {
                false
            }
        }
    }

    private fun submit() {
        val input = binding.etQuery.text.toString().trim()
        if (input.isEmpty()) {
            toast("请输入关键词或音频链接")
            return
        }
        if (input.startsWith("http://") || input.startsWith("https://")) {
            downloadDirectLink(input)
        } else {
            search(input)
        }
    }

    private fun search(query: String) {
        binding.progress.visibility = View.VISIBLE
        binding.tvEmpty.visibility = View.GONE
        binding.tvEmpty.text = getString(R.string.online_empty)

        executor.execute {
            val result = runCatching { OnlineSource.search(query) }
            runOnUiThread {
                binding.progress.visibility = View.GONE
                result.onSuccess { list ->
                    adapter.submit(list)
                    if (list.isEmpty()) {
                        binding.tvEmpty.visibility = View.VISIBLE
                        binding.tvEmpty.text = getString(R.string.online_no_result)
                    }
                }.onFailure { error ->
                    binding.tvEmpty.visibility = View.VISIBLE
                    binding.tvEmpty.text = "搜索失败：${error.message ?: "网络异常"}\n（该曲库需要能访问 archive.org）"
                }
            }
        }
    }

    private fun requestDownload(track: OnlineSource.Track) {
        adapter.setStatus(track.id, "解析中…")
        executor.execute {
            val resolved = runCatching { OnlineSource.resolve(track) }.getOrNull()
            if (resolved == null) {
                runOnUiThread {
                    adapter.setStatus(track.id, "解析失败")
                    toast("没有找到可下载的音频文件")
                }
                return@execute
            }
            startDownload(resolved.url, resolved.fileName, track)
        }
    }

    private fun downloadDirectLink(url: String) {
        val name = Downloader.fileNameFromUrl(url)
        startDownload(url, name, null)
    }

    private fun startDownload(url: String, fileName: String, track: OnlineSource.Track?) {
        withStoragePermission {
            executor.execute {
                Downloader.download(
                    context = this,
                    url = url,
                    fileName = fileName,
                    onProgress = { percent ->
                        runOnUiThread {
                            track?.let { adapter.setStatus(it.id, "下载中 $percent%") }
                        }
                    },
                    onFinish = { ok, message ->
                        runOnUiThread {
                            if (track != null) {
                                adapter.setStatus(track.id, if (ok) "已下载" else "失败")
                            }
                            if (ok) MusicCache.clear()
                            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                        }
                    }
                )
            }
        }
    }

    private fun withStoragePermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            action()
            return
        }
        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            pendingAction = action
            storagePermission.launch(permission)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
