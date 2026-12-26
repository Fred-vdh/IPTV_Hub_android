package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.databinding.ItemSimilarMovieBinding

class SimilarMoviesAdapter(
    private var items: List<StreamItem>,
    private val onItemClick: (StreamItem) -> Unit
) : RecyclerView.Adapter<SimilarMoviesAdapter.SimilarMovieViewHolder>() {

    var onItemFocused: ((position: Int) -> Unit)? = null
    var onItemKeyUp: (() -> Boolean)? = null

    inner class SimilarMovieViewHolder(val binding: ItemSimilarMovieBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: StreamItem) {
            binding.root.animate().cancel()
            val focused = binding.root.hasFocus()
            binding.root.scaleX = if (focused) 1.05f else 1.0f
            binding.root.scaleY = if (focused) 1.05f else 1.0f
            binding.root.elevation = if (focused) 12f else 2f
            binding.root.translationZ = if (focused) 12f else 0f

            binding.txtTitle.text = item.name

            // Sous-titre Année • Film
            val year = item.year.ifBlank {
                Regex("""\((\d{4})\)""").find(item.name)?.groupValues?.get(1) ?: ""
            }
            binding.txtYear.text = if (year.isNotBlank()) "$year • Film" else "Film"

            // Badge Note en haut à droite
            if (item.rating.isNotBlank()) {
                binding.txtRating.visibility = View.VISIBLE
                binding.txtRating.text = "★ ${item.rating}"
            } else {
                binding.txtRating.visibility = View.GONE
            }

            // Badge Date sur l'affiche si disponible
            val displayDate = com.iptvhub.tv.util.LocaleHelper.formatFullDate(year)
            if (displayDate.isNotBlank()) {
                binding.txtDateBadge.visibility = View.VISIBLE
                binding.txtDateBadge.text = displayDate
            } else {
                binding.txtDateBadge.visibility = View.GONE
            }

            com.iptvhub.tv.util.ImageUtils.loadPoster(binding.imgPoster, item.streamIcon, R.drawable.ic_ref_movie)

            // Animation au focus D-Pad TV
            binding.root.setOnFocusChangeListener { view, hasFocus ->
                if (hasFocus) {
                    view.elevation = 12f
                    view.translationZ = 12f
                    view.animate().scaleX(1.05f).scaleY(1.05f).setDuration(120).start()
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        onItemFocused?.invoke(pos)
                    }
                } else {
                    view.elevation = 2f
                    view.translationZ = 0f
                    view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                }
            }

            binding.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    val pos = bindingAdapterPosition
                    when (keyCode) {
                        android.view.KeyEvent.KEYCODE_DPAD_UP -> onItemKeyUp?.invoke() ?: false
                        android.view.KeyEvent.KEYCODE_DPAD_LEFT -> pos == 0
                        android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> pos == items.size - 1
                        android.view.KeyEvent.KEYCODE_DPAD_DOWN -> true
                        else -> false
                    }
                } else false
            }

            binding.root.setOnClickListener {
                onItemClick(item)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SimilarMovieViewHolder {
        val binding = ItemSimilarMovieBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return SimilarMovieViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SimilarMovieViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    fun updateData(newItems: List<StreamItem>) {
        items = newItems
        notifyDataSetChanged()
    }
}
