package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.databinding.ItemDashboardLiveMiniBinding

class DashboardLiveMiniAdapter(
    private var channels: List<StreamItem>,
    private val onReachEnd: (() -> Unit)? = null,
    private val onChannelClick: (StreamItem) -> Unit
) : RecyclerView.Adapter<DashboardLiveMiniAdapter.LiveMiniViewHolder>() {

    fun updateData(newChannels: List<StreamItem>) {
        channels = newChannels
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LiveMiniViewHolder {
        val binding = ItemDashboardLiveMiniBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return LiveMiniViewHolder(binding)
    }

    override fun onBindViewHolder(holder: LiveMiniViewHolder, position: Int) {
        holder.bind(channels[position])
    }

    override fun getItemCount(): Int = channels.size

    inner class LiveMiniViewHolder(private val binding: ItemDashboardLiveMiniBinding) :
        RecyclerView.ViewHolder(binding.root) {

        init {
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    onChannelClick(channels[pos])
                }
            }
            binding.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                        val pos = bindingAdapterPosition
                        if (pos == channels.size - 1 && onReachEnd != null) {
                            onReachEnd.invoke()
                            return@setOnKeyListener true
                        }
                    }
                }
                false
            }
            binding.root.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.scaleX = 1.03f
                    v.scaleY = 1.03f
                    v.elevation = 6f
                    v.parent?.requestChildFocus(v, v)
                } else {
                    v.scaleX = 1.0f
                    v.scaleY = 1.0f
                    v.elevation = 0f
                }
            }
        }

        fun bind(channel: StreamItem) {
            binding.txtLiveName.text = channel.name
            binding.txtLiveCategory.text = com.iptvhub.tv.data.repository.IptvRepository.getCategoryName(channel.categoryId, channel.streamType)

            com.iptvhub.tv.util.ImageUtils.loadChannelLogo(binding.imgLiveLogo, channel.streamIcon, R.drawable.logo)

        }
    }
}
