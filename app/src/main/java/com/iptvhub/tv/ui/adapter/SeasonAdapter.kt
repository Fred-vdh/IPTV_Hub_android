package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import android.view.KeyEvent
import com.iptvhub.tv.data.model.SeriesSeasonInfo
import com.iptvhub.tv.databinding.ItemSeasonBinding

class SeasonAdapter(
    private var seasons: List<SeriesSeasonInfo>,
    private var completedSeasons: Set<Int> = emptySet(),
    private val onSeasonSelected: (SeriesSeasonInfo) -> Unit
) : RecyclerView.Adapter<SeasonAdapter.SeasonViewHolder>() {

    private var selectedIndex = 0
    var onSeasonFocused: (() -> Unit)? = null
    var onSeasonKeyUp: (() -> Boolean)? = null
    var onSeasonKeyDown: (() -> Boolean)? = null

    fun getSelectedIndex(): Int = selectedIndex

    inner class SeasonViewHolder(val binding: ItemSeasonBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(season: SeriesSeasonInfo, position: Int) {
            binding.root.animate().cancel()
            val scale = if (binding.root.hasFocus()) 1.05f else 1.0f
            binding.root.scaleX = scale
            binding.root.scaleY = scale

            binding.txtSeasonName.text = season.name
            binding.root.isSelected = (position == selectedIndex)

            // Badge "✓ VU" visible si tous les épisodes de la saison sont vus
            val isCompleted = completedSeasons.contains(season.seasonNumber)
            binding.badgeSeasonWatched.visibility = if (isCompleted) View.VISIBLE else View.GONE

            binding.root.setOnFocusChangeListener { view, hasFocus ->
                if (hasFocus) {
                    view.animate().scaleX(1.05f).scaleY(1.05f).setDuration(120).start()
                    onSeasonFocused?.invoke()
                } else {
                    view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                }
            }

            binding.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val pos = bindingAdapterPosition
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> onSeasonKeyUp?.invoke() ?: false
                        KeyEvent.KEYCODE_DPAD_DOWN -> onSeasonKeyDown?.invoke() ?: false
                        KeyEvent.KEYCODE_DPAD_LEFT -> pos == 0
                        KeyEvent.KEYCODE_DPAD_RIGHT -> pos == seasons.size - 1
                        else -> false
                    }
                } else false
            }

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val prev = selectedIndex
                selectedIndex = pos
                if (prev != selectedIndex && prev in seasons.indices) {
                    notifyItemChanged(prev, "selection")
                }
                binding.root.isSelected = true
                onSeasonSelected(season)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SeasonViewHolder {
        val binding = ItemSeasonBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return SeasonViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SeasonViewHolder, position: Int) {
        holder.bind(seasons[position], position)
    }

    override fun onBindViewHolder(holder: SeasonViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty()) {
            val season = seasons.getOrNull(position) ?: return
            holder.binding.root.isSelected = (position == selectedIndex)
            holder.binding.badgeSeasonWatched.visibility =
                if (completedSeasons.contains(season.seasonNumber)) View.VISIBLE else View.GONE
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun getItemCount(): Int = seasons.size

    fun updateData(newSeasons: List<SeriesSeasonInfo>, completed: Set<Int> = emptySet(), defaultIndex: Int = 0) {
        seasons = newSeasons
        completedSeasons = completed
        selectedIndex = defaultIndex.coerceIn(0, (newSeasons.size - 1).coerceAtLeast(0))
        notifyDataSetChanged()
    }

    fun setCompletedSeasons(completed: Set<Int>) {
        completedSeasons = completed
        if (seasons.isNotEmpty()) {
            notifyItemRangeChanged(0, seasons.size, "completed")
        }
    }
}
