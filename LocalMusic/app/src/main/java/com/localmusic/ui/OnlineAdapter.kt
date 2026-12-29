package com.localmusic.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.localmusic.data.OnlineSource
import com.localmusic.databinding.ItemOnlineBinding

class OnlineAdapter(
    private val onDownload: (OnlineSource.Track) -> Unit
) : RecyclerView.Adapter<OnlineAdapter.VH>() {

    data class Row(val track: OnlineSource.Track, var status: String = "")

    private val rows = mutableListOf<Row>()

    fun submit(list: List<OnlineSource.Track>) {
        rows.clear()
        rows.addAll(list.map { Row(it) })
        notifyDataSetChanged()
    }

    fun setStatus(id: String, status: String) {
        val index = rows.indexOfFirst { it.track.id == id }
        if (index >= 0) {
            rows[index].status = status
            notifyItemChanged(index)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemOnlineBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(rows[position])

    override fun getItemCount(): Int = rows.size

    inner class VH(private val binding: ItemOnlineBinding) : RecyclerView.ViewHolder(binding.root) {

        fun bind(row: Row) {
            binding.ivCover.setBackgroundResource(UiUtil.coverFor(row.track.id.hashCode().toLong()))
            binding.tvTitle.text = row.track.title
            binding.tvSub.text = row.track.creator
            binding.tvStatus.text = row.status

            val busy = row.status == "解析中…" || row.status.startsWith("下载中")
            binding.btnDownload.alpha = if (busy) 0.4f else 1f
            binding.btnDownload.setOnClickListener {
                if (!busy) onDownload(row.track)
            }
        }
    }
}
