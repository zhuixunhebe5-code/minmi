package com.localmusic.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.localmusic.data.Song
import com.localmusic.databinding.ItemHiddenBinding

class HiddenAdapter(
    private val onRestore: (Song) -> Unit
) : RecyclerView.Adapter<HiddenAdapter.VH>() {

    private val items = mutableListOf<Song>()

    fun submit(list: List<Song>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemHiddenBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class VH(private val binding: ItemHiddenBinding) : RecyclerView.ViewHolder(binding.root) {

        fun bind(song: Song) {
            binding.tvTitle.text = song.title
            binding.tvSub.text = "${song.subtitle} · ${song.durationText}"
            binding.btnRestore.setOnClickListener { onRestore(song) }
        }
    }
}
