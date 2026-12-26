package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.EpgProgram
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.EpgRepository
import com.iptvhub.tv.databinding.ItemChannelBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ChannelAdapter(
    private var channels: List<StreamItem>,
    private val onChannelClick: (StreamItem, Int) -> Unit,
    private val onChannelLongClick: ((StreamItem, Int) -> Unit)? = null
) : RecyclerView.Adapter<ChannelAdapter.ChannelViewHolder>() {

    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    inner class ChannelViewHolder(val binding: ItemChannelBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(channel: StreamItem, position: Int) {
            binding.txtChannelName.text = channel.name

            // 1. Informations du programme EPG et barre de progression
            bindEpgInfo(channel)

            binding.imgFav.visibility = if (channel.isFavorite) View.VISIBLE else View.GONE
            binding.imgFav.setImageResource(R.drawable.ic_ref_star)

            // 2. Chargement du logo avec ImageUtils optimisé
            com.iptvhub.tv.util.ImageUtils.loadChannelLogo(binding.imgLogo, channel.streamIcon, R.drawable.ic_ref_live_tv)


            // 3. Focus TV sans déformation / sans débordement de fenêtre
            binding.cardChannel.isSelected = binding.root.hasFocus()
            binding.root.setOnFocusChangeListener { _, hasFocus ->
                binding.cardChannel.isSelected = hasFocus
            }

            binding.root.setOnClickListener {
                onChannelClick(channel, bindingAdapterPosition)
            }

            binding.root.setOnLongClickListener {
                onChannelLongClick?.invoke(channel, bindingAdapterPosition)
                true
            }
        }

        private fun bindEpgInfo(channel: StreamItem) {
            val cachedProg = EpgRepository.getCurrentProgram(channel.id)
            if (cachedProg != null) {
                applyEpgProgram(cachedProg)
            } else {
                // Créneau de secours immédiat
                val fallbackList = EpgRepository.generateFallbackPrograms(channel, Date())
                val nowSec = System.currentTimeMillis() / 1000
                val fallback = fallbackList.firstOrNull { nowSec in it.startTimestamp..it.stopTimestamp }
                    ?: fallbackList.firstOrNull()

                if (fallback != null) {
                    val title = channel.currentEpgTitle.ifBlank { fallback.title }
                    applyEpgProgram(fallback.copy(title = title))
                } else {
                    binding.txtEpgCurrent.text = channel.currentEpgTitle.ifBlank { "En direct" }
                    binding.layoutEpgProgress.visibility = View.GONE
                }

                // Chargement asynchrone en arrière-plan si pas encore en cache
                val currentChannelId = channel.id
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val programs = EpgRepository.getEpgForChannel(channel)
                        val updatedNow = System.currentTimeMillis() / 1000
                        val liveProg = programs.firstOrNull { updatedNow in it.startTimestamp..it.stopTimestamp }
                            ?: programs.firstOrNull { it.isCurrent() }

                        if (liveProg != null) {
                            withContext(Dispatchers.Main) {
                                if (bindingAdapterPosition != RecyclerView.NO_POSITION &&
                                    channels.getOrNull(bindingAdapterPosition)?.id == currentChannelId
                                ) {
                                    applyEpgProgram(liveProg)
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
        }

        private fun applyEpgProgram(prog: EpgProgram) {
            binding.txtEpgCurrent.text = prog.title.ifBlank { "En direct" }

            val startStr = if (prog.startTimestamp > 0) {
                timeFormat.format(Date(prog.startTimestamp * 1000))
            } else {
                prog.startTime.takeLast(5).ifBlank { "--:--" }
            }

            val endStr = if (prog.stopTimestamp > 0) {
                timeFormat.format(Date(prog.stopTimestamp * 1000))
            } else {
                prog.endTime.takeLast(5).ifBlank { "--:--" }
            }

            binding.txtEpgStart.text = startStr
            binding.txtEpgEnd.text = endStr
            binding.progressEpg.progress = prog.progressPercentage()
            binding.layoutEpgProgress.visibility = View.VISIBLE
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
        val binding = ItemChannelBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ChannelViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
        holder.bind(channels[position], position)
    }

    override fun getItemCount(): Int = channels.size

    fun updateData(newChannels: List<StreamItem>) {
        channels = newChannels
        notifyDataSetChanged()
    }
}
