package com.localmusic.ui

import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.localmusic.R
import com.localmusic.data.Song
import com.localmusic.databinding.ItemSongBinding

class SongAdapter(
    private val onClick: (Int) -> Unit,
    private val onMore: (Int) -> Unit
) : RecyclerView.Adapter<SongAdapter.VH>() {

    private val items = mutableListOf<Song>()

    var playingId: Long = -1L
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    var pinnedIds: Set<Long> = emptySet()
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    var playCounts: Map<Long, Int> = emptyMap()
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    var dragStarter: ((RecyclerView.ViewHolder) -> Unit)? = null

    var dragEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    val current: List<Song> get() = items

    fun submit(list: List<Song>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun move(from: Int, to: Int) {
        if (from == to) return
        if (from !in items.indices || to !in items.indices) return
        val song = items.removeAt(from)
        items.add(to, song)
        notifyItemMoved(from, to)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemSongBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class VH(private val binding: ItemSongBinding) : RecyclerView.ViewHolder(binding.root) {

        fun bind(song: Song) {
            binding.ivCover.setBackgroundResource(UiUtil.coverFor(song.id))
            binding.tvTitle.text = song.title
            binding.tvSub.text = "${song.subtitle} · ${song.album.ifBlank { "未知专辑" }}"
            binding.tvTime.text = song.durationText
            val plays = playCounts[song.id] ?: 0
            binding.tvPlays.text = if (plays > 0) "播放 $plays 次" else ""
            binding.tvPlays.visibility = if (plays > 0) View.VISIBLE else View.GONE

            binding.ivPin.visibility =
                if (pinnedIds.contains(song.id)) View.VISIBLE else View.GONE

            val canDrag = dragEnabled && dragStarter != null
            binding.ivDrag.visibility = if (canDrag) View.VISIBLE else View.GONE
            if (canDrag) {
                binding.ivDrag.setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        dragStarter?.invoke(this)
                    }
                    false
                }
            } else {
                binding.ivDrag.setOnTouchListener(null)
            }

            val active = song.id == playingId
            binding.root.setBackgroundResource(
                if (active) R.drawable.bg_song_active else android.R.color.transparent
            )
            binding.tvTitle.setTextColor(
                binding.root.context.getColor(if (active) R.color.accent else R.color.text)
            )

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onClick(pos)
            }
            binding.btnMore.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onMore(pos)
            }
            binding.root.setOnLongClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onMore(pos)
                true
            }
        }
    }
}
