package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.PlaybackProgressItem
import com.iptvhub.tv.databinding.ItemDashboardPosterBinding

sealed class DashboardPosterModel {
    data class ProgressMedia(val progress: PlaybackProgressItem) : DashboardPosterModel()
    data class RegularStream(
        val stream: StreamItem,
        val subtitleInfo: String = "",
        val hasNewEpisodes: Boolean = false
    ) : DashboardPosterModel()
}

class DashboardPosterAdapter(
    private var items: List<DashboardPosterModel>,
    private val onReachEnd: (() -> Unit)? = null,
    private val onItemClick: (DashboardPosterModel) -> Unit
) : RecyclerView.Adapter<DashboardPosterAdapter.PosterViewHolder>() {

    fun updateData(newItems: List<DashboardPosterModel>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PosterViewHolder {
        val binding = ItemDashboardPosterBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return PosterViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PosterViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class PosterViewHolder(private val binding: ItemDashboardPosterBinding) :
        RecyclerView.ViewHolder(binding.root) {

        init {
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    onItemClick(items[pos])
                }
            }
            binding.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                        val pos = bindingAdapterPosition
                        if (pos == items.size - 1 && onReachEnd != null) {
                            onReachEnd.invoke()
                            return@setOnKeyListener true
                        }
                    }
                }
                false
            }
            binding.root.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.scaleX = 1.04f
                    v.scaleY = 1.04f
                    v.elevation = 16f
                    v.translationZ = 16f
                    v.parent?.requestChildFocus(v, v)
                } else {
                    v.scaleX = 1.0f
                    v.scaleY = 1.0f
                    v.elevation = 0f
                    v.translationZ = 0f
                }
            }
        }

        fun bind(model: DashboardPosterModel) {
            when (model) {
                is DashboardPosterModel.ProgressMedia -> {
                    val p = model.progress
                    binding.txtPosterTitle.text = p.seriesName ?: p.streamName

                    if (p.isCompleted && p.isSeries) {
                        val nextLabel = binding.root.context.getString(R.string.txt_next_episode_available)
                        val epInfo = if (!p.episodeText.isNullOrBlank()) "${p.episodeText} · " else ""
                        binding.txtPosterSubtitle.text = "$epInfo$nextLabel"
                        binding.progressPoster.visibility = View.GONE
                        binding.badgeQuality.visibility = View.GONE
                    } else {
                        val epText = if (!p.episodeText.isNullOrBlank()) "${p.episodeText} · " else ""
                        binding.txtPosterSubtitle.text = "$epText${p.percentage}%"
                        binding.progressPoster.visibility = View.VISIBLE
                        binding.progressPoster.progress = p.percentage
                        binding.badgeQuality.visibility = View.GONE
                    }
                    binding.badgeNewEpisodes.visibility = View.GONE
                    binding.badgeDate.visibility = View.GONE

                    com.iptvhub.tv.util.ImageUtils.loadPoster(
                        binding.imgPoster,
                        p.posterUrl,
                        R.drawable.bg_poster_placeholder
                    )
                }
                is DashboardPosterModel.RegularStream -> {
                    val s = model.stream
                    binding.txtPosterTitle.text = s.name
                    val typeLabel = when (s.streamType) {
                        "series" -> binding.root.context.getString(R.string.label_series)
                        "movie", "vod" -> binding.root.context.getString(R.string.label_movie)
                        else -> binding.root.context.getString(R.string.txt_live_tv)
                    }
                    val info = if (model.subtitleInfo.isNotBlank()) model.subtitleInfo else typeLabel
                    binding.txtPosterSubtitle.text = info

                    binding.progressPoster.visibility = View.GONE

                    // Badge Date en bas à gauche de l'affiche
                    val rawDate = s.year.ifBlank {
                        Regex("""\((\d{4})\)""").find(s.name)?.groupValues?.get(1) ?: ""
                    }
                    val displayDate = com.iptvhub.tv.util.LocaleHelper.formatFullDate(rawDate)
                    if (displayDate.isNotBlank()) {
                        binding.badgeDate.visibility = View.VISIBLE
                        binding.badgeDate.text = displayDate
                    } else {
                        binding.badgeDate.visibility = View.GONE
                    }

                    // Badge nouveaux épisodes pour les séries favorites
                    binding.badgeNewEpisodes.visibility = if (model.hasNewEpisodes) View.VISIBLE else View.GONE

                    // Détection du tag qualité dans le nom
                    val nameUpper = s.name.uppercase()
                    val qTag = when {
                        nameUpper.contains("4K") || nameUpper.contains("UHD") -> "4K"
                        nameUpper.contains("VFF") -> "VFF"
                        nameUpper.contains("VFQ") -> "VFQ"
                        nameUpper.contains("MULTI") -> "MULTI"
                        nameUpper.contains("FHD") -> "FHD"
                        else -> ""
                    }
                    if (qTag.isNotEmpty() && !model.hasNewEpisodes) {
                        binding.badgeQuality.text = qTag
                        binding.badgeQuality.visibility = View.VISIBLE
                    } else {
                        binding.badgeQuality.visibility = View.GONE
                    }

                    com.iptvhub.tv.util.ImageUtils.loadPoster(
                        binding.imgPoster,
                        s.streamIcon,
                        R.drawable.bg_poster_placeholder
                    )
                }
            }
        }
    }
}
