package com.localmusic.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import com.localmusic.R
import com.localmusic.data.Song
import com.localmusic.databinding.ActivityPlayerBinding
import com.localmusic.player.PlaybackHub
import com.localmusic.player.PlayerService

class PlayerActivity : AppCompatActivity(), PlaybackHub.Listener {

    private lateinit var binding: ActivityPlayerBinding
    private var song: Song? = null
    private var dragging = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnPlay.setOnClickListener {
            PlayerService.command(this, PlayerService.ACTION_TOGGLE)
        }
        binding.btnPrev.setOnClickListener {
            PlayerService.command(this, PlayerService.ACTION_PREV)
        }
        binding.btnNext.setOnClickListener {
            PlayerService.command(this, PlayerService.ACTION_NEXT)
        }
        binding.btnRepeat.setOnClickListener { cycleMode() }
        binding.modeChip.setOnClickListener { cycleMode() }

        binding.btnMore.setOnClickListener {
            song?.let { s -> SongActions.showSheet(this, s) { } }
        }
        binding.actFolder.setOnClickListener {
            song?.let { s -> SongActions.pickFolders(this, s) { } }
        }
        binding.actLyrics.setOnClickListener {
            song?.let { s -> LyricsSheet.show(this, s) }
        }
        binding.actHide.setOnClickListener {
            val s = song ?: return@setOnClickListener
            SongActions.hide(this, s) { }
            finish()
        }
        binding.actInfo.setOnClickListener {
            song?.let { s -> SongActions.showInfo(this, s) }
        }

        binding.seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val duration = PlaybackHub.state.duration
                    binding.tvPos.text = Song.formatDuration(duration.toLong() * progress / 1000)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                dragging = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                dragging = false
                val duration = PlaybackHub.state.duration
                val target = duration.toLong() * (seekBar?.progress ?: 0) / 1000
                PlayerService.command(this@PlayerActivity, PlayerService.ACTION_SEEK, target.toInt())
            }
        })
    }

    private fun cycleMode() {
        PlayerService.command(this, PlayerService.ACTION_CYCLE_MODE)
    }

    override fun onStart() {
        super.onStart()
        PlaybackHub.addListener(this)
    }

    override fun onStop() {
        super.onStop()
        PlaybackHub.removeListener(this)
    }

    override fun onState(state: PlaybackHub.State) {
        val current = state.song ?: run {
            binding.tvTitle.text = "未在播放"
            binding.tvArtist.text = "从列表中选择一首歌开始播放"
            return
        }
        song = current

        binding.tvTitle.text = current.title
        binding.tvArtist.text = "${current.subtitle} · ${current.album.ifBlank { "未知专辑" }}"
        binding.ivArt.setBackgroundResource(UiUtil.coverFor(current.id))
        binding.btnPlay.setImageResource(
            if (state.playing) R.drawable.ic_pause else R.drawable.ic_play
        )

        val duration = state.duration.coerceAtLeast(0)
        if (!dragging) {
            val position = state.position.coerceIn(0, duration)
            binding.seek.progress =
                if (duration > 0) (position.toLong() * 1000 / duration).toInt() else 0
            binding.tvPos.text = Song.formatDuration(position.toLong())
            binding.tvDur.text = Song.formatDuration(duration.toLong())
        }

        val modeIcon = when (state.mode) {
            PlayerService.MODE_ONE -> R.drawable.ic_repeat_one
            else -> R.drawable.ic_repeat
        }
        val modeText = when (state.mode) {
            PlayerService.MODE_ONE -> getString(R.string.repeat_one)
            PlayerService.MODE_ALL -> getString(R.string.repeat_all)
            else -> getString(R.string.repeat_off)
        }
        binding.ivMode.setImageResource(modeIcon)
        binding.btnRepeat.setImageResource(modeIcon)
        binding.tvMode.text = modeText

        val active = state.mode != PlayerService.MODE_SEQUENCE
        val tint = ColorStateList.valueOf(getColor(if (active) R.color.accent else R.color.muted))
        binding.btnRepeat.imageTintList = tint
        binding.modeChip.alpha = if (active) 1f else 0.55f
    }
}
