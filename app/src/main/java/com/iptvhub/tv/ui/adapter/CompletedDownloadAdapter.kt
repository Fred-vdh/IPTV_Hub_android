package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.DownloadItem
import com.iptvhub.tv.databinding.ItemDownloadCompletedBinding
import com.iptvhub.tv.util.ImageUtils

class CompletedDownloadAdapter(
    private var items: List<DownloadItem>,
    private val onItemClick: (DownloadItem) -> Unit,
    private val onDeleteClick: (DownloadItem) -> Unit
) : RecyclerView.Adapter<CompletedDownloadAdapter.ViewHolder>() {

    fun updateItems(newItems: List<DownloadItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemDownloadCompletedBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(val binding: ItemDownloadCompletedBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DownloadItem) {
            binding.txtTitle.text = item.title

            val sub = if (item.subTitle.isNotBlank()) {
                "${item.subTitle} • ${item.containerExtension.uppercase()}"
            } else {
                val typeName = when (item.streamType) {
                    "series" -> "Série"
                    "live" -> "Enregistrement"
                    else -> "Film"
                }
                "$typeName • ${item.containerExtension.uppercase()}"
            }
            binding.txtSubtitle.text = sub
            binding.txtFileSize.text = item.getFormattedSize()

            val placeholderRes = when (item.streamType) {
                "series" -> R.drawable.ic_ref_video_library
                "live" -> R.drawable.ic_ref_live_tv
                else -> R.drawable.ic_ref_movie
            }
            ImageUtils.loadPoster(
                binding.imgPoster,
                item.posterUrl,
                placeholderRes
            )

            var lastFocusTime = 0L
            binding.cardCompletedDownload.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    lastFocusTime = android.os.SystemClock.uptimeMillis()
                }
            }

            binding.cardCompletedDownload.setOnClickListener {
                if (android.os.SystemClock.uptimeMillis() - lastFocusTime < 350L) {
                    return@setOnClickListener
                }
                onItemClick(item)
            }

            binding.cardCompletedDownload.setOnLongClickListener {
                onDeleteClick(item)
                true
            }

            binding.btnDelete.setOnClickListener {
                onDeleteClick(item)
            }
        }
    }
}
