package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.databinding.ItemSeriesBinding

class SeriesAdapter(
    private var seriesList: List<StreamItem>,
    private val onSeriesClick: (StreamItem) -> Unit
) : RecyclerView.Adapter<SeriesAdapter.SeriesViewHolder>() {

    inner class SeriesViewHolder(val binding: ItemSeriesBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(series: StreamItem) {
            binding.txtSeriesTitle.text = series.name

            // Sous-titre unifié
            binding.txtSeriesYear.text = binding.root.context.getString(R.string.label_series)

            // Badge Date en bas à gauche de l'affiche
            val rawDate = series.year.ifBlank {
                Regex("""\((\d{4})\)""").find(series.name)?.groupValues?.get(1) ?: ""
            }
            val displayDate = com.iptvhub.tv.util.LocaleHelper.formatFullDate(rawDate)
            if (displayDate.isNotBlank()) {
                binding.txtSeriesDateBadge.visibility = View.VISIBLE
                binding.txtSeriesDateBadge.text = displayDate
            } else {
                binding.txtSeriesDateBadge.visibility = View.GONE
            }

            // Badge Note en haut à droite
            if (series.rating.isNotBlank()) {
                binding.txtRating.visibility = View.VISIBLE
                binding.txtRating.text = "★ ${series.rating}"
            } else {
                binding.txtRating.visibility = View.GONE
            }

            com.iptvhub.tv.util.ImageUtils.loadPoster(binding.imgPoster, series.streamIcon, R.drawable.ic_ref_video_library)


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
                onSeriesClick(series)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SeriesViewHolder {
        val binding = ItemSeriesBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return SeriesViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SeriesViewHolder, position: Int) {
        holder.bind(seriesList[position])
    }

    override fun getItemCount(): Int = seriesList.size

    fun updateData(newSeries: List<StreamItem>) {
        seriesList = newSeries
        notifyDataSetChanged()
    }
}
