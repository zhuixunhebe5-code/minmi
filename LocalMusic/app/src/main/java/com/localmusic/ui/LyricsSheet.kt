package com.localmusic.ui

import android.app.Activity
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.localmusic.R
import com.localmusic.data.LyricsSource
import com.localmusic.data.LyricsStore
import com.localmusic.data.Song
import com.localmusic.databinding.DialogLyricsBinding
import com.localmusic.player.PlaybackHub

/**
 * 歌词面板：优先本地同名 .lrc，其次缓存，最后在线搜索。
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

        fun fetchOnline(artist: String, title: String) {
            binding.tvLyricsMeta.text = activity.getString(R.string.lyrics_loading)
            Thread {
                val result = LyricsSource.fetch(artist, title)
                handler.post {
                    if (result == null) {
                        showEmpty()
                    } else {
                        LyricsStore.save(activity, song.id, result.raw, result.source)
                        render(result)
                    }
                }
            }.start()
        }

        // 1) 缓存 2) 本地同名歌词 3) 在线搜索
        val cached = LyricsStore.load(activity, song.id)
        when {
            cached != null -> render(cached)
            else -> {
                val local = LyricsSource.local(song)
                if (local != null) {
                    LyricsStore.save(activity, song.id, local.raw, local.source)
                    render(local)
                } else {
                    fetchOnline(song.artist, song.title)
                }
            }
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
                    // 手动输入：前半段当作歌手、后半段当作歌名时匹配率更高
                    val parts = keyword.split(Regex("\\s+"), limit = 2)
                    val artist = if (parts.size > 1) parts[0] else ""
                    val title = parts.last()
                    fetchOnline(artist, title)
                }
                .setNeutralButton("恢复自动") { _, _ ->
                    LyricsStore.clear(activity, song.id)
                    fetchOnline(song.artist, song.title)
                }
                .setNegativeButton("取消", null)
                .show()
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
