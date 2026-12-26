package com.iptvhub.tv.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.iptvhub.tv.R
import android.os.SystemClock
import android.view.KeyEvent
import com.iptvhub.tv.data.model.SeriesEpisodeItem
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PlaybackProgressManager
import com.iptvhub.tv.databinding.ItemEpisodeBinding
import com.iptvhub.tv.util.ImageUtils

class EpisodeAdapter(
    private var episodes: List<SeriesEpisodeItem>,
    private var seriesName: String = "",
    private var seasonNum: Int = 1,
    private var seriesBackdrop: String? = null,
    private var fallbackPoster: String? = null,
    var seriesId: String? = null,
    private val onEpisodeClick: (SeriesEpisodeItem, Long) -> Unit,
    private val onEpisodeToggleWatched: ((SeriesEpisodeItem) -> Unit)? = null
) : RecyclerView.Adapter<EpisodeAdapter.EpisodeViewHolder>() {

    var onEpisodeFocused: ((position: Int, view: View) -> Unit)? = null
    var onEpisodeRowZeroKeyUp: (() -> Boolean)? = null

    inner class EpisodeViewHolder(val binding: ItemEpisodeBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(episode: SeriesEpisodeItem) {
            // Numéro sur la vignette
            binding.txtEpNumber.text = episode.episodeNum.toString()

            // Titre propre formaté "1. Titre de l'épisode" sur UNE SEULE ligne
            val rawTitle = episode.title.trim()
            val prefix = "${episode.episodeNum}."
            val cleanTitle = if (rawTitle.startsWith(prefix) || rawTitle.startsWith("${episode.episodeNum} -")) {
                rawTitle
            } else if (rawTitle.isNotBlank()) {
                "$prefix $rawTitle"
            } else {
                "Épisode ${episode.episodeNum}"
            }
            binding.txtEpTitle.text = cleanTitle

            // Synopsis court : toujours visible sur 2 lignes pour garantir une hauteur identique à toutes les vignettes
            val plot = episode.info?.plot?.trim()
            binding.txtEpPlot.visibility = View.VISIBLE
            binding.txtEpPlot.text = if (!plot.isNullOrBlank()) plot else ""

            // Durée de l'épisode
            val dur = episode.info?.duration?.trim() ?: ""
            binding.txtEpDuration.visibility = View.VISIBLE
            binding.txtEpDuration.text = if (dur.isNotBlank()) dur else ""

            // Vignette 16:9 avec chaîne de fallback Glide
            val primaryThumb = ImageUtils.normalizeImageUrl(episode.info?.movieImage)
            val backdropThumb = ImageUtils.normalizeImageUrl(seriesBackdrop)
            val posterThumb = ImageUtils.normalizeImageUrl(fallbackPoster)

            val context = binding.root.context

            val tertiaryRequest = if (!posterThumb.isNullOrBlank()) {
                Glide.with(context)
                    .load(com.iptvhub.tv.util.ImageUtils.normalizeImageUrl(posterThumb))
                    .override(480, 270)
                    .centerCrop()
                    .format(com.bumptech.glide.load.DecodeFormat.PREFER_RGB_565)
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE)
                    .error(R.drawable.bg_hero_poster_placeholder)
            } else null

            val secondaryRequest = if (!backdropThumb.isNullOrBlank()) {
                val req = Glide.with(context)
                    .load(com.iptvhub.tv.util.ImageUtils.normalizeImageUrl(backdropThumb))
                    .override(480, 270)
                    .centerCrop()
                    .format(com.bumptech.glide.load.DecodeFormat.PREFER_RGB_565)
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE)
                if (tertiaryRequest != null) req.error(tertiaryRequest) else req.error(R.drawable.bg_hero_poster_placeholder)
            } else tertiaryRequest

            val mainRequest = if (!primaryThumb.isNullOrBlank()) {
                val req = Glide.with(context)
                    .load(com.iptvhub.tv.util.ImageUtils.normalizeImageUrl(primaryThumb))
                    .override(480, 270)
                    .centerCrop()
                    .format(com.bumptech.glide.load.DecodeFormat.PREFER_RGB_565)
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE)
                if (secondaryRequest != null) req.error(secondaryRequest) else req.error(R.drawable.bg_hero_poster_placeholder)
            } else secondaryRequest


            if (mainRequest != null) {
                mainRequest
                    .transition(DrawableTransitionOptions.withCrossFade(150))
                    .placeholder(R.drawable.bg_hero_poster_placeholder)
                    .into(binding.imgEpisodeThumb)
            } else {
                binding.imgEpisodeThumb.setImageResource(R.drawable.bg_hero_poster_placeholder)
            }

            // Statut de lecture et barre de progression
            val prog = PlaybackProgressManager.getEpisodeProgress(
                episodeId = episode.id,
                seriesName = seriesName,
                seasonNum = seasonNum,
                episodeNum = episode.episodeNum
            )

            var resumePosMs = 0L
            val isCompleted = prog != null && (prog.isCompleted || (prog.durationMs > 0 && (prog.positionMs.toDouble() / prog.durationMs) >= 0.88))
            val isInProgress = prog != null && !isCompleted && prog.positionMs > 5000

            if (isCompleted) {
                // Épisode complété / VU : Badge VU + Barre de progression verte à 100%
                binding.badgeEpisodeStatus.visibility = View.VISIBLE
                binding.badgeEpisodeStatus.text = context.getString(R.string.details_watched_badge)
                binding.badgeEpisodeStatus.setBackgroundResource(R.drawable.bg_badge_watched)
                binding.badgeEpisodeStatus.setTextColor(Color.parseColor("#34D399"))

                binding.progressEpisode.visibility = View.VISIBLE
                binding.progressEpisode.progress = 100
                binding.progressEpisode.progressDrawable = ContextCompat.getDrawable(
                    context, R.drawable.progress_episode_watched
                )
            } else if (isInProgress) {
                // Épisode en cours : Badge de pourcentage + Barre de progression bleue
                resumePosMs = prog!!.positionMs
                binding.badgeEpisodeStatus.visibility = View.VISIBLE
                binding.badgeEpisodeStatus.text = "▶ ${prog.percentage}%"
                binding.badgeEpisodeStatus.setBackgroundResource(R.drawable.bg_badge_in_progress)
                binding.badgeEpisodeStatus.setTextColor(Color.parseColor("#38BDF8"))

                binding.progressEpisode.visibility = View.VISIBLE
                binding.progressEpisode.progress = prog.percentage
                binding.progressEpisode.progressDrawable = ContextCompat.getDrawable(
                    context, R.drawable.progress_poster_bar
                )
            } else {
                // Épisode non commencé
                binding.badgeEpisodeStatus.visibility = View.GONE
                binding.progressEpisode.visibility = View.GONE
            }

            binding.root.animate().cancel()
            val curScale = if (binding.root.hasFocus()) 1.025f else 1.0f
            binding.root.scaleX = curScale
            binding.root.scaleY = curScale

            val executeToggle = {
                binding.root.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                val seriesPoster = fallbackPoster ?: IptvRepository.seriesList.firstOrNull {
                    it.name.equals(seriesName, ignoreCase = true)
                }?.streamIcon
                val isNowWatched = PlaybackProgressManager.toggleEpisodeWatched(
                    episodeId = episode.id,
                    seriesName = seriesName,
                    seasonNum = seasonNum,
                    episodeNum = episode.episodeNum,
                    episodeTitle = episode.title,
                    posterUrl = seriesPoster,
                    seriesId = seriesId
                )
                resumePosMs = 0L
                updateWatchedStatus(isNowWatched)
                onEpisodeToggleWatched?.invoke(episode)
                val cleanTitleText = cleanTitle
                val toastText = if (isNowWatched) {
                    "✓ $cleanTitleText marqué comme vu"
                } else {
                    "$cleanTitleText marqué comme non vu"
                }
                android.widget.Toast.makeText(binding.root.context, toastText, android.widget.Toast.LENGTH_SHORT).show()
            }

            binding.root.isLongClickable = true

            // Variables de suivi d'appui télécommande pour ce ViewHolder
            var okDownTime = 0L
            var okLongPressFired = false
            val longPressDelayMs = android.view.ViewConfiguration.getLongPressTimeout().toLong().coerceAtLeast(450L)

            val longPressRunnable = Runnable {
                if (!okLongPressFired && binding.root.hasFocus()) {
                    okLongPressFired = true
                    executeToggle()
                }
            }

            // Focus TV élégant avec léger zoom et notification pour défilement coordonné
            binding.root.setOnFocusChangeListener { view, hasFocus ->
                if (hasFocus) {
                    view.animate().scaleX(1.025f).scaleY(1.025f).setDuration(100).start()
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        onEpisodeFocused?.invoke(pos, view)
                    }
                } else {
                    view.removeCallbacks(longPressRunnable)
                    okLongPressFired = false
                    view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start()
                }
            }

            // Gestion unifiée de la télécommande (OK / DPAD_CENTER / ENTER / BUTTON_A et MENU)
            binding.root.setOnKeyListener { v, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val pos = bindingAdapterPosition
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (pos in 0..3) {
                                val handled = onEpisodeRowZeroKeyUp?.invoke() ?: false
                                if (handled) return@setOnKeyListener true
                            }
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (pos != RecyclerView.NO_POSITION && pos % 4 == 0) {
                                return@setOnKeyListener true
                            }
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (pos != RecyclerView.NO_POSITION && (pos % 4 == 3 || pos == episodes.size - 1)) {
                                return@setOnKeyListener true
                            }
                        }
                    }
                }

                val isOkKey = (keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                        keyCode == KeyEvent.KEYCODE_ENTER ||
                        keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                        keyCode == KeyEvent.KEYCODE_BUTTON_A)

                if (isOkKey) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (event.repeatCount == 0) {
                            okDownTime = SystemClock.uptimeMillis()
                            okLongPressFired = false
                            v.removeCallbacks(longPressRunnable)
                            v.postDelayed(longPressRunnable, longPressDelayMs)
                        } else if (event.repeatCount >= 1) {
                            if (!okLongPressFired) {
                                v.removeCallbacks(longPressRunnable)
                                okLongPressFired = true
                                executeToggle()
                            }
                        }
                        return@setOnKeyListener true
                    } else if (event.action == KeyEvent.ACTION_UP) {
                        v.removeCallbacks(longPressRunnable)
                        if (!event.isCanceled && !okLongPressFired && okDownTime > 0L) {
                            val elapsed = SystemClock.uptimeMillis() - okDownTime
                            if (elapsed >= longPressDelayMs) {
                                executeToggle()
                            } else {
                                onEpisodeClick(episode, resumePosMs)
                            }
                        }
                        okDownTime = 0L
                        okLongPressFired = false
                        return@setOnKeyListener true
                    }
                } else if (keyCode == KeyEvent.KEYCODE_MENU) {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                        executeToggle()
                        return@setOnKeyListener true
                    }
                    return@setOnKeyListener true
                }
                false
            }

            // Clic tactile / souris
            binding.root.setOnClickListener {
                onEpisodeClick(episode, resumePosMs)
            }

            // Clic long tactile / souris
            binding.root.setOnLongClickListener {
                executeToggle()
                true
            }
        }

        fun updateWatchedStatus(isWatched: Boolean) {
            val context = binding.root.context
            if (isWatched) {
                binding.badgeEpisodeStatus.visibility = View.VISIBLE
                binding.badgeEpisodeStatus.text = context.getString(R.string.details_watched_badge)
                binding.badgeEpisodeStatus.setBackgroundResource(R.drawable.bg_badge_watched)
                binding.badgeEpisodeStatus.setTextColor(Color.parseColor("#34D399"))

                binding.progressEpisode.visibility = View.VISIBLE
                binding.progressEpisode.progress = 100
                binding.progressEpisode.progressDrawable = ContextCompat.getDrawable(
                    context, R.drawable.progress_episode_watched
                )
            } else {
                binding.badgeEpisodeStatus.visibility = View.GONE
                binding.progressEpisode.visibility = View.GONE
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EpisodeViewHolder {
        val binding = ItemEpisodeBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return EpisodeViewHolder(binding)
    }

    override fun onBindViewHolder(holder: EpisodeViewHolder, position: Int) {
        holder.bind(episodes[position])
    }

    override fun getItemCount(): Int = episodes.size

    fun getEpisodeAt(position: Int): SeriesEpisodeItem? = episodes.getOrNull(position)

    fun toggleWatched(holder: EpisodeViewHolder, position: Int): Boolean {
        val ep = episodes.getOrNull(position) ?: return false
        val seriesPoster = fallbackPoster ?: IptvRepository.seriesList.firstOrNull {
            it.name.equals(seriesName, ignoreCase = true)
        }?.streamIcon
        val isNowWatched = PlaybackProgressManager.toggleEpisodeWatched(
            episodeId = ep.id,
            seriesName = seriesName,
            seasonNum = seasonNum,
            episodeNum = ep.episodeNum,
            episodeTitle = ep.title,
            posterUrl = seriesPoster,
            seriesId = seriesId
        )
        holder.updateWatchedStatus(isNowWatched)
        onEpisodeToggleWatched?.invoke(ep)
        return isNowWatched
    }

    fun updateData(
        newEpisodes: List<SeriesEpisodeItem>,
        newSeriesName: String = "",
        newSeasonNum: Int = 0,
        newSeriesBackdrop: String? = null,
        newFallbackPoster: String? = null,
        newSeriesId: String? = null
    ) {
        episodes = newEpisodes
        if (newSeriesName.isNotBlank()) seriesName = newSeriesName
        if (newSeasonNum > 0) seasonNum = newSeasonNum
        if (!newSeriesBackdrop.isNullOrBlank()) seriesBackdrop = newSeriesBackdrop
        if (!newFallbackPoster.isNullOrBlank()) fallbackPoster = newFallbackPoster
        if (!newSeriesId.isNullOrBlank()) seriesId = newSeriesId
        notifyDataSetChanged()
    }
}
