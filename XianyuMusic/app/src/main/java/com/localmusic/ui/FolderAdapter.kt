package com.localmusic.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.localmusic.R
import com.localmusic.data.Song
import com.localmusic.data.Store
import com.localmusic.databinding.ItemFolderBinding

class FolderAdapter(private val onClick: (String) -> Unit) :
    RecyclerView.Adapter<FolderAdapter.VH>() {

    private val items = mutableListOf<Pair<Store.Folder, List<Song>>>()

    fun submit(list: List<Pair<Store.Folder, List<Song>>>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemFolderBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val (folder, songs) = items[position]
        holder.bind(folder, songs)
    }

    override fun getItemCount(): Int = items.size

    inner class VH(private val binding: ItemFolderBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(folder: Store.Folder, songs: List<Song>) {
            binding.tvName.text = folder.name
            val minutes = songs.sumOf { it.duration } / 60000
            binding.tvMeta.text = binding.root.context.getString(
                R.string.folder_meta, songs.size, minutes
            )
            binding.root.setOnClickListener { onClick(folder.name) }
        }
    }
}
