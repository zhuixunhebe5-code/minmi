package com.localmusic.ui

import android.app.Activity
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.localmusic.R
import com.localmusic.data.LyricsSource
import com.localmusic.data.LyricsStore
import com.localmusic.data.Song
import com.localmusic.databinding.DialogLyricsBinding
import com.localmusic.player.PlaybackHub

/**
 * 歌词面板：优先本地同名 .lrc，其次缓存，最后走百度曲库搜索（失败回退 lyrics.ovh）。
 * 有 LRC 时间戳时按播放进度高亮并自动滚动。
 */
object LyricsSheet {

    fun show(activity: Activity, song: Song) {
        val binding = DialogLyricsBinding.inflate(activity.layoutInflater)
        val dialog = BottomSheetDialog(activity)
        dialog.setContentView(binding.root)

        binding.tvLyricsTitle.text = song.title
        binding.tvLyricsMeta.text = activity.getString(R.string.lyrics_loading)

        val handler = Handler(Looper.getMainLooper())
        val lineViews = mutableListOf<TextView>()
        var lyrics: LyricsSource.Lyrics? = null
        var lastHighlight = -2

        fun highlight() {
            val current = lyrics ?: return
            if (!current.timed) return
            val position = PlaybackHub.state.position.toLong()
            val index = current.indexAt(position)
            if (index == lastHighlight) return
            lastHighlight = index
            lineViews.forEachIndexed { i, view ->
                val active = i == index
                view.setTextColor(
                    activity.getColor(if (active) R.color.accent else R.color.text_dim)
                )
                view.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                view.alpha = if (active) 1f else 0.7f
            }
            lineViews.getOrNull(index)?.let { view ->
                val target = (view.top - binding.scrollLyrics.height / 2 + view.height / 2)
                    .coerceAtLeast(0)
                binding.scrollLyrics.smoothScrollTo(0, target)
            }
        }

        fun render(result: LyricsSource.Lyrics) {
            lyrics = result
            lastHighlight = -2
            binding.tvLyricsMeta.text = result.source
            binding.lyricsContainer.removeAllViews()
            lineViews.clear()
            result.lines.forEach { line ->
                val view = TextView(activity).apply {
                    text = line.text
                    textSize = 13.5f
                    setTextColor(activity.getColor(R.color.text_dim))
                    setPadding(0, 9, 0, 9)
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                binding.lyricsContainer.addView(view)
                lineViews.add(view)
            }
            highlight()
        }

        fun showEmpty() {
            lyrics = null
            binding.tvLyricsMeta.text = activity.getString(R.string.lyrics_not_found)
            binding.lyricsContainer.removeAllViews()
            val view = TextView(activity).apply {
                text = activity.getString(R.string.lyrics_not_found_hint)
                textSize = 13f
                setTextColor(activity.getColor(R.color.muted))
                gravity = Gravity.CENTER
                setPadding(0, 40, 0, 40)
            }
            binding.lyricsContainer.addView(view)
        }

        fun useResult(result: LyricsSource.Lyrics) {
            LyricsStore.save(activity, song.id, result.raw, result.source)
            render(result)
        }

        /** 按「歌手 歌名」自动搜索：先百度，再 lyrics.ovh */
        fun fetchAuto() {
            binding.tvLyricsMeta.text = activity.getString(R.string.lyrics_loading)
            val keyword = listOf(song.artist, song.title)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            Thread {
                val result = LyricsSource.search(keyword)
                handler.post { if (result == null) showEmpty() else useResult(result) }
            }.start()
        }

        /** 按用户输入的关键词搜索，百度命中多条时让用户挑 */
        fun fetchKeyword(keyword: String) {
            binding.tvLyricsMeta.text = activity.getString(R.string.lyrics_loading)
            Thread {
                val candidates = LyricsSource.searchBaidu(keyword)
                if (candidates.isEmpty()) {
                    val result = LyricsSource.search(keyword)
                    handler.post { if (result == null) showEmpty() else useResult(result) }
                    return@Thread
                }
                if (candidates.size == 1) {
                    val result = LyricsSource.fetchBaidu(candidates.first().songId)
                    handler.post {
                        if (result == null) showEmpty() else useResult(result)
                    }
                    return@Thread
                }
                handler.post {
                    binding.tvLyricsMeta.text = activity.getString(R.string.lyrics_pick)
                    val labels = candidates.map { it.label }.toTypedArray()
                    AlertDialog.Builder(activity)
                        .setTitle(R.string.lyrics_pick_title)
                        .setItems(labels) { _, which ->
                            val picked = candidates[which]
                            binding.tvLyricsMeta.text = activity.getString(R.string.lyrics_loading)
                            Thread {
                                val result = LyricsSource.fetchBaidu(picked.songId)
                                handler.post {
                                    if (result == null) showEmpty() else useResult(result)
                                }
                            }.start()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
            }.start()
        }

        // 1) 缓存 2) 本地同名歌词 3) 在线搜索
        val cached = LyricsStore.load(activity, song.id)
        val local = if (cached == null) LyricsSource.local(song) else null
        when {
            cached != null -> render(cached)
            local != null -> useResult(local)
            else -> fetchAuto()
        }

        binding.btnSearchLyrics.setOnClickListener {
            val input = EditText(activity).apply {
                setText(
                    listOf(song.artist, song.title)
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                )
                setSelection(text.length)
                hint = activity.getString(R.string.lyrics_search_hint)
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
                .setTitle(R.string.lyrics_search)
                .setView(container)
                .setPositiveButton("搜索") { _, _ ->
                    val keyword = input.text.toString().trim()
                    if (keyword.isEmpty()) return@setPositiveButton
                    fetchKeyword(keyword)
                }
                .setNeutralButton("恢复自动") { _, _ ->
                    LyricsStore.clear(activity, song.id)
                    fetchAuto()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        binding.btnSaveLyrics.setOnClickListener {
            val current = lyrics ?: run {
                Toast.makeText(activity, R.string.lyrics_none_to_save, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val songPath = song.path
            if (songPath.isBlank()) {
                Toast.makeText(activity, R.string.lyrics_save_failed, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Thread {
                val name = LyricsSource.saveBeside(song, current)
                handler.post {
                    val message = if (name == null) {
                        activity.getString(R.string.lyrics_save_failed)
                    } else {
                        activity.getString(R.string.lyrics_saved, name)
                    }
                    Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
                }
            }.start()
        }

        binding.btnCloseLyrics.setOnClickListener { dialog.dismiss() }

        val ticker = object : Runnable {
            override fun run() {
                highlight()
                handler.postDelayed(this, 400)
            }
        }
        handler.post(ticker)
        dialog.setOnDismissListener {
            handler.removeCallbacks(ticker)
            handler.removeCallbacksAndMessages(null)
        }
        dialog.show()
    }
}
