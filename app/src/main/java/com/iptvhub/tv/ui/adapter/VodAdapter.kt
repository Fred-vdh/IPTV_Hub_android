package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.databinding.ItemVodBinding

class VodAdapter(
    private var movies: List<StreamItem>,
    private val onMovieClick: (StreamItem) -> Unit
) : RecyclerView.Adapter<VodAdapter.VodViewHolder>() {

    inner class VodViewHolder(val binding: ItemVodBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(movie: StreamItem) {
            binding.txtVodTitle.text = movie.name

            // Sous-titre unifié
            binding.txtVodYear.text = if (movie.streamType == "series") "Série" else "Film"

            // Badge Date en bas à gauche de l'affiche
            val rawDate = movie.year.ifBlank {
                Regex("""\((\d{4})\)""").find(movie.name)?.groupValues?.get(1) ?: ""
            }
            val displayDate = com.iptvhub.tv.util.LocaleHelper.formatFullDate(rawDate)
            if (displayDate.isNotBlank()) {
                binding.txtVodDateBadge.visibility = View.VISIBLE
                binding.txtVodDateBadge.text = displayDate
            } else {
                binding.txtVodDateBadge.visibility = View.GONE
            }

            // Badge Note en haut à droite
            if (movie.rating.isNotBlank()) {
                binding.txtRating.visibility = View.VISIBLE
                binding.txtRating.text = "★ ${movie.rating}"
            } else {
                binding.txtRating.visibility = View.GONE
            }

            val defaultIcon = if (movie.streamType == "series") R.drawable.ic_ref_video_library else R.drawable.ic_ref_movie
            com.iptvhub.tv.util.ImageUtils.loadPoster(binding.imgPoster, movie.streamIcon, defaultIcon)


            // Zoom au focus D-pad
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
                onMovieClick(movie)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VodViewHolder {
        val binding = ItemVodBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VodViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VodViewHolder, position: Int) {
        holder.bind(movies[position])
    }

    override fun getItemCount(): Int = movies.size

    fun updateData(newMovies: List<StreamItem>) {
        movies = newMovies
        notifyDataSetChanged()
    }
}
