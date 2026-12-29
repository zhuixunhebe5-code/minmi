package com.localmusic.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.localmusic.databinding.ItemFolderBinding

class FolderAdapter(
    private val onClick: (String) -> Unit
) : RecyclerView.Adapter<FolderAdapter.VH>() {

    data class Item(val name: String, val count: Int, val durationMs: Long)

    private val items = mutableListOf<Item>()

    fun submit(list: List<Item>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemFolderBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class VH(private val binding: ItemFolderBinding) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: Item) {
            binding.ivCover.setBackgroundResource(
                UiUtil.coverFor(item.name.hashCode().toLong())
            )
            binding.tvName.text = item.name
            val minutes = item.durationMs / 60000
            binding.tvMeta.text = "${item.count} 首 · ${minutes} 分钟"
            binding.root.setOnClickListener { onClick(item.name) }
        }
    }
}
