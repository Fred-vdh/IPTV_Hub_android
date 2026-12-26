package com.iptvhub.tv.ui.adapter

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.databinding.ItemReplayChannelBinding

class ReplayChannelAdapter(
    private var channels: List<StreamItem> = emptyList(),
    private val onChannelClick: (StreamItem, Int) -> Unit
) : RecyclerView.Adapter<ReplayChannelAdapter.ViewHolder>() {

    var onDpadUpAtTop: (() -> Unit)? = null

    var selectedIndex: Int = 0
        private set

    fun updateData(newChannels: List<StreamItem>) {
        channels = newChannels
        if (selectedIndex >= newChannels.size) {
            selectedIndex = (newChannels.size - 1).coerceAtLeast(0)
        }
        notifyDataSetChanged()
    }

    fun setSelectedIndex(index: Int) {
        val prev = selectedIndex
        selectedIndex = index.coerceIn(0, (channels.size - 1).coerceAtLeast(0))
        if (prev != selectedIndex) {
            notifyItemChanged(prev, "selection")
            notifyItemChanged(selectedIndex, "selection")
        }
    }

    fun getSelectedChannel(): StreamItem? = channels.getOrNull(selectedIndex)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemReplayChannelBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(channels[position], position)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains("selection")) {
            holder.updateSelected(position == selectedIndex)
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun getItemCount(): Int = channels.size

    inner class ViewHolder(private val binding: ItemReplayChannelBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun updateSelected(selected: Boolean) {
            binding.rowReplayChannel.isSelected = selected
        }

        fun bind(channel: StreamItem, position: Int) {
            binding.txtReplayChannelName.text = channel.name

            val durDays = if (channel.tvArchiveDuration > 0) channel.tvArchiveDuration else 7
            binding.badgeReplayDuration.text = "${durDays}j"

            com.iptvhub.tv.util.ImageUtils.loadChannelLogo(binding.imgReplayChannelLogo, channel.streamIcon, R.drawable.ic_ref_live_tv)

            binding.rowReplayChannel.isSelected = (position == selectedIndex)

            if (position == 0) {
                binding.rowReplayChannel.nextFocusUpId = R.id.editReplaySearch
            } else {
                binding.rowReplayChannel.nextFocusUpId = View.NO_ID
            }

            binding.rowReplayChannel.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                setSelectedIndex(pos)
                onChannelClick(channel, pos)
            }

            binding.rowReplayChannel.setOnKeyListener { _, keyCode, event ->
                val pos = bindingAdapterPosition
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP && pos == 0) {
                    onDpadUpAtTop?.invoke()
                    return@setOnKeyListener true
                }
                false
            }
        }
    }
}
