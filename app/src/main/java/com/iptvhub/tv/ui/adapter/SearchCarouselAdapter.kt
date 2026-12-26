package com.iptvhub.tv.ui.adapter

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.databinding.ItemSearchPosterBinding

class SearchCarouselAdapter(
    private var items: List<StreamItem>,
    private val onKeyNav: ((position: Int, keyCode: Int) -> Boolean)? = null,
    private val onItemClick: (StreamItem) -> Unit
) : RecyclerView.Adapter<SearchCarouselAdapter.SearchCarouselViewHolder>() {

    inner class SearchCarouselViewHolder(val binding: ItemSearchPosterBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: StreamItem) {
            binding.txtTitle.text = item.name

            // Sous-titre unifié : "Série" ou "Film"
            binding.txtSubtitle.text = if (item.streamType == "series") "Série" else "Film"

            // Badge Note en haut à droite
            if (item.rating.isNotBlank()) {
                binding.txtRating.visibility = View.VISIBLE
                binding.txtRating.text = "★ ${item.rating}"
            } else {
                binding.txtRating.visibility = View.GONE
            }

            // Badge Date en bas à gauche sur l'affiche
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

            // Image de jaquette
            val defaultIcon = if (item.streamType == "series") R.drawable.ic_ref_video_library else R.drawable.ic_ref_movie
            com.iptvhub.tv.util.ImageUtils.loadPoster(binding.imgPoster, item.streamIcon, defaultIcon)


            // Zoom & élévation au focus D-Pad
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

            binding.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && onKeyNav != null) {
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        return@setOnKeyListener onKeyNav.invoke(pos, keyCode)
                    }
                }
                false
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SearchCarouselViewHolder {
        val binding = ItemSearchPosterBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return SearchCarouselViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SearchCarouselViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    fun getItems(): List<StreamItem> = items

    fun updateData(newItems: List<StreamItem>) {
        items = newItems
        notifyDataSetChanged()
    }
}
