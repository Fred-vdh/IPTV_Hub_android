package com.iptvhub.tv.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.databinding.ItemFavoriteCardBinding

class FavoriteGridAdapter(
    private var items: List<StreamItem>,
    private var newEpisodeSeriesIds: Set<String> = emptySet(),
    private val onItemClick: (StreamItem) -> Unit,
    private val onItemLongClick: (StreamItem) -> Unit
) : RecyclerView.Adapter<FavoriteGridAdapter.FavoriteViewHolder>() {

    inner class FavoriteViewHolder(val binding: ItemFavoriteCardBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: StreamItem) {
            // 1. Titre
            binding.txtTitle.text = item.name

            // 2. Sous-titre unifié (sans date)
            val catName = IptvRepository.getCategoryName(item.categoryId, item.streamType)
            val typeStr = when (item.streamType) {
                "live" -> binding.root.context.getString(R.string.txt_live_tv)
                "series" -> binding.root.context.getString(R.string.label_series)
                else -> binding.root.context.getString(R.string.label_movie)
            }
            binding.txtSubtitle.text = "$typeStr · $catName"

            // Badge Date en bas à gauche de l'affiche
            val rawDate = item.year.ifBlank {
                Regex("""\((\d{4})\)""").find(item.name)?.groupValues?.get(1) ?: ""
            }
            val displayDate = com.iptvhub.tv.util.LocaleHelper.formatFullDate(rawDate)
            if (displayDate.isNotBlank()) {
                binding.txtDateBadge.visibility = View.VISIBLE
                binding.txtDateBadge.text = displayDate
            } else {
                binding.txtDateBadge.visibility = View.GONE
            }

            // 3. Badges supérieurs
            if (item.streamType == "live") {
                binding.txtBadgeRight.text = binding.root.context.getString(R.string.player_live)
                binding.txtBadgeRight.setBackgroundResource(R.drawable.bg_badge_overlay)
                binding.txtBadgeRight.setTextColor(Color.parseColor("#EF4444"))
                binding.txtBadgeRight.visibility = View.VISIBLE
            } else if (item.rating.isNotBlank()) {
                binding.txtBadgeRight.text = "★ ${item.rating}"
                binding.txtBadgeRight.setBackgroundResource(R.drawable.bg_badge_overlay)
                binding.txtBadgeRight.setTextColor(ContextCompat.getColor(binding.root.context, R.color.accent_gold))
                binding.txtBadgeRight.visibility = View.VISIBLE
            } else {
                val nameUpper = item.name.uppercase()
                val qTag = when {
                    nameUpper.contains("4K") || nameUpper.contains("UHD") -> "4K"
                    nameUpper.contains("VFF") -> "VFF"
                    nameUpper.contains("VFQ") -> "VFQ"
                    nameUpper.contains("MULTI") -> "MULTI"
                    nameUpper.contains("FHD") -> "FHD"
                    else -> ""
                }
                if (qTag.isNotEmpty()) {
                    binding.txtBadgeRight.text = qTag
                    binding.txtBadgeRight.setBackgroundResource(R.drawable.bg_card_normal)
                    binding.txtBadgeRight.setTextColor(ContextCompat.getColor(binding.root.context, R.color.accent_cyan))
                    binding.txtBadgeRight.visibility = View.VISIBLE
                } else {
                    binding.txtBadgeRight.visibility = View.GONE
                }
            }

            // 4. Badge Nouveaux Épisodes
            val isNew = item.streamType == "series" && isSeriesWithNewEpisodes(item)
            binding.badgeNewEpisodes.visibility = if (isNew) View.VISIBLE else View.GONE

            // 5. Image / Poster
            val placeholderRes = when (item.streamType) {
                "live" -> R.drawable.ic_ref_live_tv
                "series" -> R.drawable.ic_ref_video_library
                else -> R.drawable.ic_ref_movie
            }

            if (item.streamType == "live") {
                com.iptvhub.tv.util.ImageUtils.loadChannelLogo(binding.imgPoster, item.streamIcon, placeholderRes)
            } else {
                com.iptvhub.tv.util.ImageUtils.loadPoster(binding.imgPoster, item.streamIcon, placeholderRes)
            }


            // 6. Focus télécommande D-pad (élévation Z pour passer au premier plan)
            binding.root.setOnFocusChangeListener { view, hasFocus ->
                if (hasFocus) {
                    view.elevation = 16f
                    view.translationZ = 16f
                    view.animate().scaleX(1.04f).scaleY(1.04f).setDuration(120).start()
                } else {
                    view.elevation = 2f
                    view.translationZ = 0f
                    view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                }
            }

            binding.root.setOnClickListener {
                onItemClick(item)
            }

            binding.root.setOnLongClickListener {
                onItemLongClick(item)
                true
            }
        }

        private fun isSeriesWithNewEpisodes(item: StreamItem): Boolean {
            if (newEpisodeSeriesIds.isEmpty()) return false
            val sId = item.id
            val sName = item.name.trim().lowercase()
            val cleanName = sName.replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "").trim()
            return newEpisodeSeriesIds.contains(sId) ||
                    newEpisodeSeriesIds.contains(sName) ||
                    newEpisodeSeriesIds.contains(cleanName) ||
                    newEpisodeSeriesIds.any { nid ->
                        val cleanNid = nid.replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "").trim()
                        cleanName.contains(cleanNid) || cleanNid.contains(cleanName)
                    }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FavoriteViewHolder {
        val binding = ItemFavoriteCardBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return FavoriteViewHolder(binding)
    }

    override fun onBindViewHolder(holder: FavoriteViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    fun getItems(): List<StreamItem> = items

    fun updateData(newItems: List<StreamItem>, newEpIds: Set<String> = newEpisodeSeriesIds) {
        items = newItems
        newEpisodeSeriesIds = newEpIds
        notifyDataSetChanged()
    }
}
