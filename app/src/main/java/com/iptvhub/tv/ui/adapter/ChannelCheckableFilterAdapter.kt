package com.iptvhub.tv.ui.adapter

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.databinding.ItemFilterChannelCheckableBinding

class ChannelCheckableFilterAdapter(
    private var channels: List<StreamItem>,
    private val isChannelActive: (StreamItem) -> Boolean,
    private val onToggleChannel: (StreamItem) -> Boolean,
    private val onNavigateBackToCategories: (() -> Unit)? = null
) : RecyclerView.Adapter<ChannelCheckableFilterAdapter.ChannelFilterViewHolder>() {

    inner class ChannelFilterViewHolder(val binding: ItemFilterChannelCheckableBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(channel: StreamItem) {
            binding.txtChannelName.text = channel.name

            val active = isChannelActive(channel)
            updateActiveUI(active)

            // Logo
            com.iptvhub.tv.util.ImageUtils.loadChannelLogo(binding.imgChannelLogo, channel.streamIcon, R.drawable.ic_ref_live_tv)


            binding.root.setOnClickListener {
                val nowActive = onToggleChannel(channel)
                updateActiveUI(nowActive)
            }

            binding.root.setOnKeyListener { view, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val rv = view.parent as? RecyclerView
                    val lm = rv?.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
                    val pos = bindingAdapterPosition
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (onNavigateBackToCategories != null) {
                                onNavigateBackToCategories.invoke()
                                true
                            } else false
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (rv != null && lm != null && pos != RecyclerView.NO_POSITION) {
                                val nextPos = pos + 1
                                if (nextPos >= itemCount) return@setOnKeyListener true
                                val nextView = lm.findViewByPosition(nextPos)
                                val bottomLimit = rv.height - rv.paddingBottom
                                if (nextView != null && nextView.top >= rv.paddingTop && nextView.bottom <= bottomLimit) {
                                    nextView.requestFocus()
                                } else {
                                    rv.scrollToPosition(nextPos)
                                    rv.post {
                                        lm.findViewByPosition(nextPos)?.requestFocus()
                                    }
                                }
                                true
                            } else false
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (rv != null && lm != null && pos != RecyclerView.NO_POSITION) {
                                if (pos == 0) return@setOnKeyListener false
                                val prevPos = pos - 1
                                val prevView = lm.findViewByPosition(prevPos)
                                val bottomLimit = rv.height - rv.paddingBottom
                                if (prevView != null && prevView.top >= rv.paddingTop && prevView.bottom <= bottomLimit) {
                                    prevView.requestFocus()
                                } else {
                                    rv.scrollToPosition(prevPos)
                                    rv.post {
                                        lm.findViewByPosition(prevPos)?.requestFocus()
                                    }
                                }
                                true
                            } else false
                        }
                        else -> false
                    }
                } else false
            }
        }

        private fun updateActiveUI(active: Boolean) {
            if (active) {
                binding.imgChannelCheck.visibility = View.VISIBLE
                binding.badgeChannelHidden.visibility = View.GONE
                binding.txtChannelName.alpha = 1.0f
                binding.boxCheckChannel.setBackgroundResource(R.drawable.bg_playlist_conn_badge)
            } else {
                binding.imgChannelCheck.visibility = View.GONE
                binding.badgeChannelHidden.visibility = View.VISIBLE
                binding.txtChannelName.alpha = 0.5f
                binding.boxCheckChannel.setBackgroundResource(R.drawable.bg_playlist_exp_badge)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelFilterViewHolder {
        val binding = ItemFilterChannelCheckableBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ChannelFilterViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ChannelFilterViewHolder, position: Int) {
        holder.bind(channels[position])
    }

    override fun getItemCount(): Int = channels.size

    fun updateData(newChannels: List<StreamItem>) {
        channels = newChannels
        notifyDataSetChanged()
    }
}
