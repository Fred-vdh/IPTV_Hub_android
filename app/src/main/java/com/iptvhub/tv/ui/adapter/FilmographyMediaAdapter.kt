package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.databinding.ItemSimilarMovieBinding
import com.iptvhub.tv.util.ImageUtils

class FilmographyMediaAdapter(
    private var items: List<StreamItem>,
    private val onItemClick: (StreamItem) -> Unit
) : RecyclerView.Adapter<FilmographyMediaAdapter.MediaViewHolder>() {

    companion object {
        private val REGEX_YEAR = Regex("""\((\d{4})\)""")
    }

    var onItemFocused: ((position: Int) -> Unit)? = null
    var onKeyUp: (() -> Boolean)? = null
    var onKeyDown: (() -> Boolean)? = null

    inner class MediaViewHolder(val binding: ItemSimilarMovieBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: StreamItem) {
            binding.root.animate().cancel()
            val focused = binding.root.hasFocus()
            binding.root.scaleX = if (focused) 1.08f else 1.0f
            binding.root.scaleY = if (focused) 1.08f else 1.0f
            binding.root.elevation = if (focused) 10f else 2f

            val context = binding.root.context
            binding.txtTitle.text = item.name

            val isSeries = item.streamType == "series"
            val typeLabel = if (isSeries) context.getString(R.string.artist_series_badge) else context.getString(R.string.artist_movie_badge)

            val year = item.year.ifBlank {
                REGEX_YEAR.find(item.name)?.groupValues?.get(1) ?: ""
            }
            binding.txtYear.text = if (year.isNotBlank()) "$year • $typeLabel" else typeLabel

            if (item.rating.isNotBlank()) {
                binding.txtRating.visibility = View.VISIBLE
                binding.txtRating.text = "★ ${item.rating}"
            } else {
                binding.txtRating.visibility = View.GONE
            }

            val displayDate = com.iptvhub.tv.util.LocaleHelper.formatFullDate(year)
            if (displayDate.isNotBlank()) {
                binding.txtDateBadge.visibility = View.VISIBLE
                binding.txtDateBadge.text = displayDate
            } else {
                binding.txtDateBadge.visibility = View.GONE
            }

            val fallbackRes = if (isSeries) R.drawable.ic_series else R.drawable.ic_ref_movie
            ImageUtils.loadPoster(binding.imgPoster, item.streamIcon, fallbackRes, width = 240, height = 360)

            binding.root.setOnFocusChangeListener { view, hasFocus ->
                if (hasFocus) {
                    view.animate()
                        .scaleX(1.08f)
                        .scaleY(1.08f)
                        .setDuration(120)
                        .start()
                    view.elevation = 10f
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        onItemFocused?.invoke(pos)
                    }
                } else {
                    view.animate()
                        .scaleX(1.0f)
                        .scaleY(1.0f)
                        .setDuration(120)
                        .start()
                    view.elevation = 2f
                }
            }

            binding.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    val pos = bindingAdapterPosition
                    when (keyCode) {
                        android.view.KeyEvent.KEYCODE_DPAD_LEFT -> pos == 0
                        android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> pos == items.size - 1
                        android.view.KeyEvent.KEYCODE_DPAD_UP -> onKeyUp?.invoke() ?: true
                        android.view.KeyEvent.KEYCODE_DPAD_DOWN -> onKeyDown?.invoke() ?: true
                        else -> false
                    }
                } else false
            }

            binding.root.setOnClickListener {
                onItemClick(item)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MediaViewHolder {
        val b = ItemSimilarMovieBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return MediaViewHolder(b)
    }

    override fun onBindViewHolder(holder: MediaViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    fun updateItems(newItems: List<StreamItem>) {
        items = newItems
        notifyDataSetChanged()
    }
}
