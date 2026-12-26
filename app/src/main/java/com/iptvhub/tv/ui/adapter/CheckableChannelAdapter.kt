package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.databinding.ItemChannelCheckableBinding

class CheckableChannelAdapter(
    private var channels: List<StreamItem>,
    private val isChannelIncluded: (StreamItem) -> Boolean,
    private val onToggleChannel: (StreamItem) -> Boolean
) : RecyclerView.Adapter<CheckableChannelAdapter.ChannelViewHolder>() {

    inner class ChannelViewHolder(val binding: ItemChannelCheckableBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(channel: StreamItem) {
            binding.txtChannelName.text = channel.name
            binding.txtCategoryName.text = channel.categoryId.ifBlank { "Direct" }

            val included = isChannelIncluded(channel)
            updateIncludedUI(included)

            binding.root.setOnClickListener {
                val nowIncluded = onToggleChannel(channel)
                updateIncludedUI(nowIncluded)
            }
        }

        private fun updateIncludedUI(included: Boolean) {
            if (included) {
                binding.iconCheck.visibility = View.VISIBLE
                binding.badgeIncluded.visibility = View.VISIBLE
                binding.boxCheck.setBackgroundResource(com.iptvhub.tv.R.drawable.bg_playlist_conn_badge)
            } else {
                binding.iconCheck.visibility = View.GONE
                binding.badgeIncluded.visibility = View.GONE
                binding.boxCheck.setBackgroundResource(com.iptvhub.tv.R.drawable.bg_playlist_exp_badge)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
        val binding = ItemChannelCheckableBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ChannelViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
        holder.bind(channels[position])
    }

    override fun getItemCount(): Int = channels.size

    fun updateData(newChannels: List<StreamItem>) {
        channels = newChannels
        notifyDataSetChanged()
    }
}
