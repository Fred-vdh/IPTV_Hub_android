package com.iptvhub.tv.ui.details

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.SeriesDetailResponse
import com.iptvhub.tv.data.model.SeriesEpisodeItem
import com.iptvhub.tv.data.model.SeriesSeasonInfo
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PlaybackProgressManager
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.databinding.ActivityDetailsBinding
import android.graphics.Color
import androidx.appcompat.app.AlertDialog
import com.iptvhub.tv.data.model.DownloadItem
import com.iptvhub.tv.data.model.DownloadStatus
import com.iptvhub.tv.data.repository.DownloadManager
import com.iptvhub.tv.data.repository.StreamConnectionManager
import com.iptvhub.tv.ui.adapter.EpisodeAdapter
import com.iptvhub.tv.ui.adapter.SeasonAdapter
import com.iptvhub.tv.ui.adapter.SimilarMoviesAdapter
import com.iptvhub.tv.ui.base.BaseActivity
import com.iptvhub.tv.ui.player.PlayerActivity
import kotlinx.coroutines.launch

class DetailsActivity : BaseActivity() {

    private lateinit var binding: ActivityDetailsBinding
    private lateinit var seasonAdapter: SeasonAdapter
    private lateinit var episodeAdapter: EpisodeAdapter

    private var seriesDetails: SeriesDetailResponse? = null
    private var itemType: String = "movie"
    private var itemId: String = ""
    private var itemName: String = ""
    private var itemIcon: String? = null
    private var streamUrl: String = ""
    private var rating: String = ""
    private var year: String = ""
    private var containerExt: String = "mp4"

    private var currentSeasonNum: Int = 1
    private var trailerUrl: String? = null

    // Pour les séries : mémoriser l'épisode prioritaire pour le bouton "Lancer / Reprendre"
    private var targetSeriesEpisode: SeriesEpisodeItem? = null
    private var targetSeriesSeasonNum: Int = 1
    private var targetResumePosMs: Long = 0L
    private var currentBackdropUrl: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDetailsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        itemType = intent.getStringExtra("ITEM_TYPE") ?: "movie"
        itemId = intent.getStringExtra("ITEM_ID") ?: ""
        itemName = intent.getStringExtra("ITEM_NAME") ?: ""
        itemIcon = intent.getStringExtra("ITEM_ICON")
        streamUrl = intent.getStringExtra("STREAM_URL") ?: ""
        rating = intent.getStringExtra("ITEM_RATING") ?: ""
        year = intent.getStringExtra("ITEM_YEAR") ?: ""
        containerExt = intent.getStringExtra("CONTAINER_EXT") ?: "mp4"

        setupUI()
        loadDetails()
    }

    private fun setupUI() {
        // Titre
        binding.txtTitle.text = itemName

        // Badges par défaut
        binding.tagYear.text = year.ifBlank { "2024" }
        binding.tagGenre.text = if (itemType == "movie") "Film" else "Série TV"
        binding.tagDuration.visibility = View.GONE

        if (rating.isNotBlank()) {
            binding.txtRating.visibility = View.VISIBLE
            binding.txtRating.text = "★ $rating"
        } else {
            binding.txtRating.visibility = View.GONE
        }

        // Poster et Backdrop initial
        if (!itemIcon.isNullOrBlank()) {
            val defRes = if (itemType == "movie") R.drawable.ic_ref_movie else R.drawable.ic_ref_video_library
            com.iptvhub.tv.util.ImageUtils.loadPoster(binding.imgPoster, itemIcon, defRes, width = 400, height = 600)
            com.iptvhub.tv.util.ImageUtils.loadBackdrop(binding.imgBackdrop, itemIcon)
        }


        // Favoris
        updateFavoriteButton()
        binding.btnFavorite.setOnClickListener {
            if (PreferencesManager.isFavorite(itemId)) {
                PreferencesManager.removeFavoriteItem(itemId)
            } else {
                PreferencesManager.addFavoriteItem(
                    com.iptvhub.tv.data.model.StreamItem(
                        id = itemId,
                        name = itemName,
                        streamType = itemType,
                        streamIcon = itemIcon,
                        streamUrl = streamUrl,
                        rating = rating,
                        year = year,
                        containerExtension = containerExt,
                        isFavorite = true
                    )
                )
            }
            updateFavoriteButton()
        }
        binding.btnFavorite.setOnKeyListener { v, keyCode, event ->
            handleActionDpad(v, keyCode, event)
        }

        // Alignement du scroll et retour en haut de page lors du focus sur les boutons de la bannière
        val onBannerFocused: (View, Boolean) -> Unit = { _, hasFocus ->
            if (hasFocus) binding.scrollDetails.smoothScrollTo(0, 0)
        }
        binding.btnCast.setOnFocusChangeListener(onBannerFocused)
        binding.btnDirector.setOnFocusChangeListener(onBannerFocused)
        binding.btnPlay.setOnFocusChangeListener(onBannerFocused)
        binding.btnFavorite.setOnFocusChangeListener(onBannerFocused)
        binding.btnDownload.setOnFocusChangeListener(onBannerFocused)
        binding.btnRestart.setOnFocusChangeListener(onBannerFocused)

        setupCastAndDirectorKeys()
        setupDownloadButton()
        DownloadManager.addListener(downloadListener)

        if (itemType == "movie") {
            binding.seriesSection.visibility = View.GONE
            setupMoviePlayButton(requestInitialFocus = true)
            val initialCatId = intent.getStringExtra("CATEGORY_ID") ?: ""
            setupSimilarMovies(initialCatId, itemId)
        } else {
            binding.seriesSection.visibility = View.VISIBLE
            binding.similarMoviesSection.visibility = View.GONE
            binding.txtPlayLabel.text = getString(R.string.details_play)

            (binding.recyclerSeasons.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
            (binding.recyclerEpisodes.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false

            seasonAdapter = SeasonAdapter(
                seasons = emptyList(),
                completedSeasons = emptySet()
            ) { season ->
                loadEpisodesForSeason(season.seasonNumber)
            }
            seasonAdapter.onSeasonFocused = {
                val density = resources.displayMetrics.density
                val targetY = (binding.seriesSection.top - (20 * density).toInt()).coerceAtLeast(0)
                binding.scrollDetails.smoothScrollTo(0, targetY)
            }
            seasonAdapter.onSeasonKeyUp = {
                if (binding.trailerSection.visibility == View.VISIBLE) {
                    binding.btnPlayTrailer.requestFocus()
                } else {
                    binding.btnPlay.requestFocus()
                }
                true
            }
            seasonAdapter.onSeasonKeyDown = {
                focusFirstEpisode()
                true
            }
            binding.recyclerSeasons.adapter = seasonAdapter

            binding.recyclerEpisodes.layoutManager = androidx.recyclerview.widget.GridLayoutManager(this, 4)
            episodeAdapter = EpisodeAdapter(
                episodes = emptyList(),
                seriesName = itemName,
                seasonNum = currentSeasonNum,
                fallbackPoster = itemIcon,
                seriesId = itemId,
                onEpisodeClick = { episode, resumePositionMs ->
                    launchEpisodePlayer(episode, currentSeasonNum, resumePositionMs)
                },
                onEpisodeToggleWatched = { _ ->
                    seasonAdapter.setCompletedSeasons(computeCompletedSeasons())
                    updateSeriesPlayButtonTarget()
                }
            )
            episodeAdapter.onEpisodeRowZeroKeyUp = {
                focusSelectedSeason()
            }
            binding.btnRetrySeries.setOnClickListener {
                loadDetails()
            }
            binding.btnRetrySeries.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    val density = resources.displayMetrics.density
                    val targetY = (binding.seriesSection.top - (20 * density).toInt()).coerceAtLeast(0)
                    binding.scrollDetails.smoothScrollTo(0, targetY)
                }
            }
            binding.btnRetrySeries.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (binding.trailerSection.visibility == View.VISIBLE) {
                                binding.btnPlayTrailer.requestFocus()
                            } else {
                                binding.btnPlay.requestFocus()
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> true
                        else -> false
                    }
                } else false
            }

            // Défilement coordonné de toute la page (bandeau héros inclus) d'après la position réelle de la vignette
            episodeAdapter.onEpisodeFocused = { pos, view ->
                val row = pos / 4
                val density = resources.displayMetrics.density
                val seriesTop = binding.seriesSection.top
                if (row == 0) {
                    val targetY = (seriesTop - (12 * density).toInt()).coerceAtLeast(0)
                    binding.scrollDetails.smoothScrollTo(0, targetY)
                } else {
                    val recyclerTop = binding.recyclerEpisodes.top
                    val rowScrollY = (seriesTop + recyclerTop + view.top - (70 * density).toInt())
                    binding.scrollDetails.smoothScrollTo(0, rowScrollY.coerceAtLeast(0))
                }
            }

            binding.recyclerEpisodes.adapter = episodeAdapter

            binding.btnPlay.setOnClickListener {
                targetSeriesEpisode?.let { ep ->
                    launchEpisodePlayer(ep, targetSeriesSeasonNum, targetResumePosMs)
                }
            }
            binding.btnPlay.setOnKeyListener { v, keyCode, event ->
                handleActionDpad(v, keyCode, event)
            }

            binding.btnPlay.requestFocus()
        }
    }

    private fun setupMoviePlayButton(requestInitialFocus: Boolean = false) {
        val client = IptvRepository.getOrInitClient()
        val effectiveStreamUrl = if (streamUrl.isNotBlank()) streamUrl else client.buildVodStreamUrl(itemId, containerExt)

        val prog = PlaybackProgressManager.getProgress(effectiveStreamUrl)
        val hasResume = prog != null && prog.positionMs > 5000 && !prog.isCompleted
        if (hasResume) {
            binding.txtPlayLabel.text = getString(R.string.details_resume_percent, prog!!.percentage)
            binding.btnPlay.setOnClickListener {
                launchMoviePlayer(effectiveStreamUrl, prog.positionMs)
            }
            binding.btnRestart.visibility = View.VISIBLE
            binding.btnRestart.setOnClickListener {
                launchMoviePlayer(effectiveStreamUrl, 0L)
            }
            binding.btnRestart.setOnKeyListener { v, keyCode, event ->
                handleActionDpad(v, keyCode, event)
            }
        } else {
            binding.txtPlayLabel.text = getString(R.string.details_play)
            binding.btnPlay.setOnClickListener {
                launchMoviePlayer(effectiveStreamUrl, 0L)
            }
            binding.btnRestart.visibility = View.GONE
        }

        binding.btnPlay.setOnKeyListener { v, keyCode, event ->
            handleActionDpad(v, keyCode, event)
        }
        if (requestInitialFocus) {
            binding.btnPlay.requestFocus()
        }
    }

    private fun launchMoviePlayer(url: String, resumeMs: Long) {
        StreamConnectionManager.checkPlaybackConflict(this, null) {
            val intent = Intent(this, PlayerActivity::class.java).apply {
                putExtra("STREAM_URL", url)
                putExtra("STREAM_NAME", itemName)
                putExtra("STREAM_ICON", itemIcon)
                putExtra("STREAM_TYPE", "movie")
                putExtra("STREAM_ID", itemId)
                putExtra("START_POSITION", resumeMs)
            }
            startActivity(intent)
        }
    }

    private fun launchEpisodePlayer(episode: SeriesEpisodeItem, seasonNumber: Int, resumePositionMs: Long) {
        StreamConnectionManager.checkPlaybackConflict(this, null) {
            // Supprimer la série des nouveaux épisodes dès le début de lecture
            PreferencesManager.markSeriesNewEpisodesDismissed(itemId)
            PreferencesManager.markSeriesNewEpisodesDismissed(itemName)

            val client = IptvRepository.getOrInitClient()
            val epUrl = client.buildEpisodeStreamUrl(episode.id, episode.containerExtension)
            val epTitle = "${itemName} - S${seasonNumber}E${episode.episodeNum} : ${episode.title}"
            val intent = Intent(this, PlayerActivity::class.java).apply {
                putExtra("STREAM_URL", epUrl)
                putExtra("STREAM_NAME", epTitle)
                putExtra("STREAM_ICON", itemIcon) // Affiche officielle 2:3 de la série
                putExtra("STREAM_TYPE", "series")
                putExtra("STREAM_ID", episode.id)
                putExtra("SERIES_ID", itemId)
                putExtra("SERIES_NAME", itemName)
                putExtra("EPISODE_TEXT", "S%02d:E%02d".format(seasonNumber, episode.episodeNum))
                putExtra("START_POSITION", resumePositionMs)
            }
            startActivity(intent)
        }
    }

    override fun onResume() {
        super.onResume()
        if (itemType == "series" && ::episodeAdapter.isInitialized) {
            val focusedEpView = binding.recyclerEpisodes.focusedChild
            val focusedEpPos = if (focusedEpView != null) binding.recyclerEpisodes.getChildAdapterPosition(focusedEpView) else androidx.recyclerview.widget.RecyclerView.NO_POSITION
            episodeAdapter.notifyDataSetChanged()
            seasonAdapter.setCompletedSeasons(computeCompletedSeasons())
            updateSeriesPlayButtonTarget()
            if (focusedEpPos != androidx.recyclerview.widget.RecyclerView.NO_POSITION && focusedEpPos < episodeAdapter.itemCount) {
                binding.recyclerEpisodes.post {
                    binding.recyclerEpisodes.findViewHolderForAdapterPosition(focusedEpPos)?.itemView?.requestFocus()
                }
            }
        } else if (itemType == "movie") {
            setupMoviePlayButton(requestInitialFocus = false)
        }
    }

    private fun updateFavoriteButton() {
        val isFav = PreferencesManager.isFavorite(itemId)
        binding.txtFavoriteLabel.text = if (isFav) "Retirer des favoris" else "Ajouter aux favoris"
        binding.iconFavorite.setImageResource(if (isFav) R.drawable.ic_ref_favorite else R.drawable.ic_ref_favorite)
        binding.iconFavorite.setColorFilter(if (isFav) android.graphics.Color.parseColor("#EF4444") else android.graphics.Color.parseColor("#CBD5E1"))
    }

    private fun loadDetails() {
        val client = IptvRepository.getOrInitClient()

        if (itemType == "series") {
            binding.layoutSeriesLoading.visibility = View.VISIBLE
            binding.layoutSeriesError.visibility = View.GONE
            binding.txtSeasonsHeader.visibility = View.GONE
            binding.recyclerSeasons.visibility = View.GONE
            binding.txtEpisodesTitle.visibility = View.GONE
            binding.recyclerEpisodes.visibility = View.GONE
        }

        lifecycleScope.launch {
            try {
                if (itemType == "movie") {
                    val vodInfoResp = client.getVodInfo(itemId)
                    val info = vodInfoResp.info
                    if (info != null) {
                        // Backdrop panoramique
                        extractBackdropUrl(info.backdropPath, info.movieImage)?.let { bgUrl ->
                            com.iptvhub.tv.util.ImageUtils.loadBackdrop(binding.imgBackdrop, bgUrl)
                        }

                        // Poster
                        if (!info.movieImage.isNullOrBlank()) {
                            com.iptvhub.tv.util.ImageUtils.loadPoster(binding.imgPoster, info.movieImage, R.drawable.ic_ref_movie, width = 400, height = 600)
                        }


                        // Synopsis (limité à 3 lignes max par le layout)
                        if (!info.plot.isNullOrBlank()) {
                            binding.txtPlot.text = cleanHtml(info.plot)
                        }

                        // Durée
                        val durationMin = if ((info.durationSecs ?: 0) > 0) {
                            (info.durationSecs ?: 0) / 60
                        } else {
                            parseDurationStrToMinutes(info.duration)
                        }
                        if (durationMin > 0) {
                            binding.tagDuration.visibility = View.VISIBLE
                            val h = durationMin / 60
                            val m = durationMin % 60
                            binding.tagDuration.text = if (h > 0) "${h}h ${m}m" else "${m} min"
                        }

                        // Genre & Année
                        if (!info.genre.isNullOrBlank()) {
                            binding.tagGenre.text = cleanHtml(info.genre)
                        }
                        if (!info.releaseDate.isNullOrBlank()) {
                            val yearExtracted = info.releaseDate.take(4)
                            if (yearExtracted.toIntOrNull() != null) {
                                binding.tagYear.text = yearExtracted
                            }
                        }

                        // Note IMDb
                        if (!info.rating.isNullOrBlank()) {
                            binding.txtRating.visibility = View.VISIBLE
                            binding.txtRating.text = "★ ${info.rating}"
                        }

                        // Métadonnées : Distribution & Réalisateur sur 2 lignes distinctes avec boutons
                        bindMetadata(info.cast, info.director)

                        // Bande-annonce (cadre dédié style Windows)
                        setupTrailerSection(info.youtubeTrailer)

                        // Films similaires (carrousel horizontal)
                        if (binding.recyclerSimilarMovies.adapter == null) {
                            val catId = intent.getStringExtra("CATEGORY_ID") ?: ""
                            setupSimilarMovies(catId, itemId)
                        }

                        // Récupération de l'extension réelle (ex: mkv, mp4) et configuration finale du bouton lecture
                        val movieData = vodInfoResp.movieData
                        if (!movieData?.containerExtension.isNullOrBlank()) {
                            containerExt = movieData!!.containerExtension
                        }
                        setupMoviePlayButton(requestInitialFocus = (currentFocus == null))
                    }
                } else {
                    var effectiveSeriesId = itemId
                    var seriesResp = client.getSeriesInfo(effectiveSeriesId)

                    // Si getSeriesInfo ne renvoie rien (ex : itemId était un ID d'épisode ou série non résolue au tout démarrage)
                    if (seriesResp.seasons.isNullOrEmpty() && seriesResp.info == null) {
                        val sClean = itemName
                            .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
                            .replace(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}.*""", RegexOption.IGNORE_CASE), "")
                            .replace(Regex("""\s*\(\d{4}\)"""), "")
                            .trim().lowercase()

                        var pool = IptvRepository.seriesList
                        // Si l'application vient d'être lancée et que la liste globale des séries n'est pas encore en mémoire
                        if (pool.isEmpty()) {
                            try {
                                val fetched = client.getSeries()
                                if (fetched.isNotEmpty()) {
                                    IptvRepository.setSeriesListRaw(fetched)
                                    pool = IptvRepository.seriesList
                                }
                            } catch (e: Exception) {
                                android.util.Log.e("DetailsActivity", "Erreur fallback client.getSeries", e)
                            }
                        }

                        val matched = pool.firstOrNull {
                            it.id == effectiveSeriesId
                        } ?: pool.firstOrNull {
                            val itClean = it.name.trim().lowercase()
                                .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
                                .replace(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}.*""", RegexOption.IGNORE_CASE), "")
                                .replace(Regex("""\s*\(\d{4}\)"""), "")
                                .trim()
                            itClean == sClean || itClean.contains(sClean) || sClean.contains(itClean)
                        }

                        if (matched != null) {
                            effectiveSeriesId = matched.id
                            itemId = matched.id
                            seriesResp = client.getSeriesInfo(effectiveSeriesId)
                            PlaybackProgressManager.updateSeriesId(itemName, matched.id)
                        }
                    }
                    seriesDetails = seriesResp

                    val info = seriesResp.info
                    if (info != null) {
                        // Titre épuré si fourni par l'API
                        if (!info.name.isNullOrBlank() && (itemName.contains(Regex("""S\d{1,2}E\d{1,2}""")) || binding.txtTitle.text.isNullOrBlank())) {
                            binding.txtTitle.text = cleanHtml(info.name)
                        }

                        // Backdrop
                        extractBackdropUrl(info.backdropPath, info.cover)?.let { bgUrl ->
                            currentBackdropUrl = bgUrl
                            com.iptvhub.tv.util.ImageUtils.loadBackdrop(binding.imgBackdrop, bgUrl)
                        }

                        // Poster
                        if (!info.cover.isNullOrBlank()) {
                            val normCover = com.iptvhub.tv.util.ImageUtils.normalizeImageUrl(info.cover)
                            itemIcon = normCover
                            com.iptvhub.tv.util.ImageUtils.loadPoster(binding.imgPoster, normCover, R.drawable.ic_ref_video_library, width = 400, height = 600)
                            // Mettre à jour l'affiche officielle dans la progression enregistrée
                            PlaybackProgressManager.updateSeriesPoster(itemId, itemName, normCover)
                            // Mettre à jour dans IptvRepository.seriesList
                            IptvRepository.seriesList.firstOrNull {
                                it.id == itemId || it.name.equals(itemName, ignoreCase = true)
                            }?.streamIcon = normCover
                        }

                        // Synopsis (limité à 3 lignes max par le layout)
                        if (!info.plot.isNullOrBlank()) {
                            binding.txtPlot.text = cleanHtml(info.plot)
                        }

                        // Genre & Année
                        if (!info.genre.isNullOrBlank()) {
                            binding.tagGenre.text = cleanHtml(info.genre)
                        }
                        if (!info.releaseDate.isNullOrBlank()) {
                            val yearExtracted = info.releaseDate.take(4)
                            if (yearExtracted.toIntOrNull() != null) {
                                binding.tagYear.text = yearExtracted
                            }
                        }

                        // Durée moyenne d'épisode
                        val epRunTime = info.episodeRunTime?.trim() ?: ""
                        if (epRunTime.isNotBlank()) {
                            binding.tagDuration.visibility = View.VISIBLE
                            binding.tagDuration.text = "${epRunTime} min/ep"
                        }

                        // Note IMDb
                        if (!info.rating.isNullOrBlank()) {
                            binding.txtRating.visibility = View.VISIBLE
                            binding.txtRating.text = "★ ${info.rating}"
                        }

                        // Métadonnées : Distribution & Réalisateur sur 2 lignes distinctes avec boutons
                        bindMetadata(info.cast, info.director)

                        // Bande-annonce (cadre dédié style Windows)
                        setupTrailerSection(info.youtubeTrailer)
                    }

                    val seasons = seriesResp.seasons?.filter { s ->
                        val eps = seriesResp.episodes?.get(s.seasonNumber.toString())
                        !eps.isNullOrEmpty()
                    } ?: emptyList()

                    binding.layoutSeriesLoading.visibility = View.GONE

                    if (seasons.isNotEmpty()) {
                        binding.layoutSeriesError.visibility = View.GONE
                        binding.txtSeasonsHeader.visibility = View.VISIBLE
                        binding.recyclerSeasons.visibility = View.VISIBLE
                        binding.txtEpisodesTitle.visibility = View.VISIBLE
                        binding.recyclerEpisodes.visibility = View.VISIBLE

                        // Déterminer la saison et l'épisode cible (reprise ou premier non vu)
                        updateSeriesPlayButtonTarget()

                        val initialSeasonNum = targetSeriesSeasonNum.takeIf { sNum ->
                            seasons.any { it.seasonNumber == sNum }
                        } ?: seasons.first().seasonNumber

                        currentSeasonNum = initialSeasonNum
                        val initialIdx = seasons.indexOfFirst { it.seasonNumber == initialSeasonNum }.coerceAtLeast(0)

                        seasonAdapter.updateData(seasons, computeCompletedSeasons(), initialIdx)
                        loadEpisodesForSeason(currentSeasonNum)
                        if (initialIdx > 0) {
                            binding.recyclerSeasons.scrollToPosition(initialIdx)
                        }

                        // Focus initial en partant du haut de la bannière (sans voler le focus si déjà placé)
                        if (currentFocus == null) {
                            binding.root.post {
                                if (currentFocus == null) {
                                    focusTopBannerButton()
                                }
                            }
                        }
                    } else {
                        binding.layoutSeriesError.visibility = View.VISIBLE
                        binding.txtSeasonsHeader.visibility = View.GONE
                        binding.recyclerSeasons.visibility = View.GONE
                        binding.txtEpisodesTitle.visibility = View.GONE
                        binding.recyclerEpisodes.visibility = View.GONE
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("DetailsActivity", "Erreur lors du chargement des détails", e)
                if (itemType == "series") {
                    binding.layoutSeriesLoading.visibility = View.GONE
                    binding.layoutSeriesError.visibility = View.VISIBLE
                    binding.txtSeasonsHeader.visibility = View.GONE
                    binding.recyclerSeasons.visibility = View.GONE
                    binding.txtEpisodesTitle.visibility = View.GONE
                    binding.recyclerEpisodes.visibility = View.GONE
                }
            }
        }
    }

    private fun parseArtists(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val plain = cleanHtml(raw)
        return plain.split(Regex("[,;/|•\n\r]"))
            .map { it.trim().removeSurrounding("\"").removeSurrounding("'") }
            .filter { it.isNotBlank() && it.length > 1 }
            .distinct()
    }

    private fun openFilmography(artistName: String, isDirector: Boolean) {
        val intent = Intent(this, ArtistFilmographyActivity::class.java).apply {
            putExtra(ArtistFilmographyActivity.EXTRA_ARTIST_NAME, artistName)
            putExtra(ArtistFilmographyActivity.EXTRA_IS_DIRECTOR, isDirector)
            putExtra(ArtistFilmographyActivity.EXTRA_ORIGIN_ID, itemId)
            putExtra(ArtistFilmographyActivity.EXTRA_ORIGIN_NAME, itemName)
            putExtra(ArtistFilmographyActivity.EXTRA_ORIGIN_TYPE, itemType)
            putExtra(ArtistFilmographyActivity.EXTRA_ORIGIN_ICON, itemIcon)
            putExtra(ArtistFilmographyActivity.EXTRA_ORIGIN_YEAR, year)
            putExtra(ArtistFilmographyActivity.EXTRA_ORIGIN_RATING, rating)
            putExtra(ArtistFilmographyActivity.EXTRA_ORIGIN_URL, streamUrl)
            putExtra(ArtistFilmographyActivity.EXTRA_ORIGIN_CONTAINER, containerExt)
        }
        startActivity(intent)
    }

    private fun bindMetadata(cast: String?, director: String?) {
        val cleanCast = cast?.takeIf { it.isNotBlank() }
        val cleanDir = director?.takeIf { it.isNotBlank() }

        if (cleanCast != null) {
            val castList = parseArtists(cleanCast)
            binding.layoutCast.visibility = View.VISIBLE
            binding.txtCast.text = cleanHtml(cleanCast)
            binding.btnCast.setOnClickListener {
                if (castList.isEmpty()) {
                    Toast.makeText(this, getString(R.string.artist_no_info, cleanCast), Toast.LENGTH_SHORT).show()
                } else if (castList.size == 1) {
                    openFilmography(castList.first(), isDirector = false)
                } else {
                    ArtistSelectDialog(
                        context = this,
                        title = getString(R.string.artist_dialog_select_cast),
                        artists = castList
                    ) { selectedArtist ->
                        openFilmography(selectedArtist, isDirector = false)
                    }.show()
                }
            }
        } else {
            binding.layoutCast.visibility = View.GONE
        }

        if (cleanDir != null) {
            val dirList = parseArtists(cleanDir)
            binding.layoutDirector.visibility = View.VISIBLE
            binding.txtDirector.text = cleanHtml(cleanDir)
            binding.btnDirector.setOnClickListener {
                if (dirList.isEmpty()) {
                    Toast.makeText(this, getString(R.string.artist_no_info, cleanDir), Toast.LENGTH_SHORT).show()
                } else if (dirList.size == 1) {
                    openFilmography(dirList.first(), isDirector = true)
                } else {
                    ArtistSelectDialog(
                        context = this,
                        title = getString(R.string.artist_dialog_select_director),
                        artists = dirList
                    ) { selectedDir ->
                        openFilmography(selectedDir, isDirector = true)
                    }.show()
                }
            }
        } else {
            binding.layoutDirector.visibility = View.GONE
        }
    }

    private fun computeCompletedSeasons(): Set<Int> {
        val episodesMap = seriesDetails?.episodes ?: return emptySet()
        val completed = mutableSetOf<Int>()
        for ((sKey, epList) in episodesMap) {
            val sNum = sKey.toIntOrNull() ?: continue
            if (epList.isEmpty()) continue
            val allWatched = epList.all { ep ->
                val prog = PlaybackProgressManager.getEpisodeProgress(
                    episodeId = ep.id,
                    seriesName = itemName,
                    seasonNum = sNum,
                    episodeNum = ep.episodeNum
                )
                prog != null && (prog.isCompleted || (prog.durationMs > 0 && (prog.positionMs.toDouble() / prog.durationMs) >= 0.88))
            }
            if (allWatched) {
                completed.add(sNum)
            }
        }
        return completed
    }

    private fun loadEpisodesForSeason(seasonNumber: Int) {
        currentSeasonNum = seasonNumber
        val episodesMap = seriesDetails?.episodes ?: return
        val epList = episodesMap[seasonNumber.toString()] ?: emptyList()
        episodeAdapter.updateData(
            newEpisodes = epList,
            newSeriesName = itemName,
            newSeasonNum = seasonNumber,
            newSeriesBackdrop = currentBackdropUrl,
            newFallbackPoster = seriesDetails?.info?.cover ?: itemIcon,
            newSeriesId = itemId
        )
    }

    private fun updateSeriesPlayButtonTarget() {
        val episodesMap = seriesDetails?.episodes ?: return
        val seasons = seriesDetails?.seasons ?: emptyList()

        var inProgressEp: SeriesEpisodeItem? = null
        var inProgressSeasonNum = 1
        var inProgressPos = 0L

        var firstUnwatchedEp: SeriesEpisodeItem? = null
        var firstUnwatchedSeasonNum = 1

        var fallbackFirstEp: SeriesEpisodeItem? = null
        var fallbackFirstSeasonNum = 1

        // Parcourir toutes les saisons et tous les épisodes pour trouver le meilleur point de départ
        for (season in seasons) {
            val sNum = season.seasonNumber
            val epList = episodesMap[sNum.toString()] ?: continue
            for (ep in epList) {
                if (fallbackFirstEp == null) {
                    fallbackFirstEp = ep
                    fallbackFirstSeasonNum = sNum
                }

                val prog = PlaybackProgressManager.getEpisodeProgress(
                    episodeId = ep.id,
                    seriesName = itemName,
                    seasonNum = sNum,
                    episodeNum = ep.episodeNum
                )

                if (prog != null && prog.positionMs > 5000 && !prog.isCompleted) {
                    inProgressEp = ep
                    inProgressSeasonNum = sNum
                    inProgressPos = prog.positionMs
                    break
                }

                val isWatched = prog != null && (prog.isCompleted || (prog.durationMs > 0 && (prog.positionMs.toDouble() / prog.durationMs) >= 0.88))
                if (!isWatched && firstUnwatchedEp == null) {
                    firstUnwatchedEp = ep
                    firstUnwatchedSeasonNum = sNum
                }
            }
            if (inProgressEp != null) break
        }

        if (inProgressEp != null) {
            targetSeriesEpisode = inProgressEp
            targetSeriesSeasonNum = inProgressSeasonNum
            targetResumePosMs = inProgressPos
            binding.txtPlayLabel.text = getString(R.string.details_resume_episode, inProgressSeasonNum, inProgressEp.episodeNum)
        } else if (firstUnwatchedEp != null) {
            targetSeriesEpisode = firstUnwatchedEp
            targetSeriesSeasonNum = firstUnwatchedSeasonNum
            targetResumePosMs = 0L
            binding.txtPlayLabel.text = getString(R.string.details_play_episode, firstUnwatchedSeasonNum, firstUnwatchedEp.episodeNum)
        } else if (fallbackFirstEp != null) {
            targetSeriesEpisode = fallbackFirstEp
            targetSeriesSeasonNum = fallbackFirstSeasonNum
            targetResumePosMs = 0L
            binding.txtPlayLabel.text = getString(R.string.details_play_episode, fallbackFirstSeasonNum, fallbackFirstEp.episodeNum)
        }
    }

    private fun playTrailer() {
        val url = trailerUrl ?: return
        try {
            val intent = if (url.startsWith("http://") || url.startsWith("https://")) {
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$url"))
            }
            startActivity(intent)
        } catch (e: Exception) {
        }
    }

    private fun extractBackdropUrl(backdropPath: Any?, fallback: String?): String? {
        val raw = if (backdropPath is String && backdropPath.isNotBlank()) {
            backdropPath
        } else if (backdropPath is List<*> && backdropPath.isNotEmpty()) {
            backdropPath.firstOrNull()?.toString()?.takeIf { it.isNotBlank() }
        } else {
            fallback?.takeIf { it.isNotBlank() }
        }
        return com.iptvhub.tv.util.ImageUtils.normalizeImageUrl(raw)
    }

    private fun parseDurationStrToMinutes(durationStr: String?): Long {
        if (durationStr.isNullOrBlank()) return 0L
        val parts = durationStr.split(":")
        return if (parts.size >= 2) {
            val h = parts[0].toLongOrNull() ?: 0L
            val m = parts[1].toLongOrNull() ?: 0L
            h * 60 + m
        } else {
            durationStr.filter { it.isDigit() }.toLongOrNull() ?: 0L
        }
    }

    private fun cleanHtml(text: String?): String {
        if (text.isNullOrBlank()) return ""
        return androidx.core.text.HtmlCompat.fromHtml(
            text,
            androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY
        ).toString().trim()
    }

    private fun setupTrailerSection(rawTrailer: String?) {
        trailerUrl = rawTrailer?.takeIf { it.isNotBlank() }
        if (trailerUrl.isNullOrBlank()) {
            binding.trailerSection.visibility = View.GONE
            return
        }

        binding.trailerSection.visibility = View.VISIBLE
        binding.txtTrailerTitle.text = "${itemName} • ${getString(R.string.details_trailer)}"

        val ytId = extractYouTubeId(trailerUrl)
        if (!ytId.isNullOrBlank()) {
            val thumbUrl = "https://img.youtube.com/vi/$ytId/hqdefault.jpg"
            com.iptvhub.tv.util.ImageUtils.loadThumbnail(binding.imgTrailerThumb, thumbUrl, R.drawable.ic_ref_movie)
        } else if (!itemIcon.isNullOrBlank()) {
            com.iptvhub.tv.util.ImageUtils.loadThumbnail(binding.imgTrailerThumb, itemIcon, R.drawable.ic_ref_movie)
        }


        val handleTrailerNav = { v: View, keyCode: Int, event: KeyEvent ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (v.id == R.id.btnPlayTrailer) {
                            binding.btnDownload.requestFocus()
                        } else {
                            binding.btnPlay.requestFocus()
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (itemType == "series") {
                            if (!focusSelectedSeason() && binding.layoutSeriesError.visibility == View.VISIBLE) {
                                binding.btnRetrySeries.requestFocus()
                            }
                            true
                        } else {
                            if (binding.similarMoviesSection.visibility == View.VISIBLE) {
                                binding.recyclerSimilarMovies.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                                    ?: binding.recyclerSimilarMovies.getChildAt(0)?.requestFocus()
                            }
                            true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (v.id == R.id.cardTrailerThumb) {
                            binding.btnPlayTrailer.requestFocus()
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (v.id == R.id.btnPlayTrailer) {
                            binding.cardTrailerThumb.requestFocus()
                        }
                        true
                    }
                    else -> false
                }
            } else false
        }

        binding.btnPlayTrailer.setOnClickListener {
            playTrailer()
        }
        binding.btnPlayTrailer.setOnKeyListener(handleTrailerNav)

        binding.cardTrailerThumb.setOnClickListener {
            playTrailer()
        }
        binding.cardTrailerThumb.setOnKeyListener(handleTrailerNav)

        val onTrailerFocused: (View, Boolean) -> Unit = { _, hasFocus ->
            if (hasFocus) {
                val density = resources.displayMetrics.density
                val targetY = (binding.trailerSection.top - (20 * density).toInt()).coerceAtLeast(0)
                binding.scrollDetails.smoothScrollTo(0, targetY)
            }
        }
        binding.btnPlayTrailer.setOnFocusChangeListener(onTrailerFocused)
        binding.cardTrailerThumb.setOnFocusChangeListener(onTrailerFocused)
    }

    private fun setupSimilarMovies(categoryId: String, currentMovieId: String) {
        val allMovies = IptvRepository.vodStreams
        if (allMovies.isEmpty()) {
            binding.similarMoviesSection.visibility = View.GONE
            return
        }

        val currentMovie = allMovies.firstOrNull { it.id == currentMovieId || it.name.equals(itemName, ignoreCase = true) }
        val effectiveCatId = if (categoryId.isNotBlank()) categoryId else (currentMovie?.categoryId ?: "")

        var similar = if (effectiveCatId.isNotBlank()) {
            allMovies.filter { it.categoryId == effectiveCatId && it.id != currentMovieId }
        } else {
            emptyList()
        }

        if (similar.size < 3) {
            val otherMovies = allMovies.filter { it.id != currentMovieId && !similar.contains(it) }.take(30)
            similar = (similar + otherMovies).take(30)
        } else {
            similar = similar.take(30)
        }

        if (similar.isEmpty()) {
            binding.similarMoviesSection.visibility = View.GONE
            return
        }

        binding.similarMoviesSection.visibility = View.VISIBLE

        val catName = IptvRepository.vodCategories.firstOrNull { it.id == effectiveCatId }?.name
        binding.txtSimilarTitle.text = if (!catName.isNullOrBlank() && !catName.contains("Tous", ignoreCase = true)) {
            getString(R.string.details_similar_in_category, catName)
        } else {
            getString(R.string.details_similar_movies)
        }

        val adapter = SimilarMoviesAdapter(similar) { movie ->
            val intent = Intent(this, DetailsActivity::class.java).apply {
                putExtra("ITEM_TYPE", "movie")
                putExtra("ITEM_ID", movie.id)
                putExtra("ITEM_NAME", movie.name)
                putExtra("ITEM_ICON", movie.streamIcon)
                putExtra("STREAM_URL", movie.streamUrl)
                putExtra("ITEM_RATING", movie.rating)
                putExtra("ITEM_YEAR", movie.year)
                putExtra("CONTAINER_EXT", movie.containerExtension)
                putExtra("CATEGORY_ID", movie.categoryId)
            }
            startActivity(intent)
        }

        adapter.onItemFocused = { _ ->
            val density = resources.displayMetrics.density
            val targetY = (binding.similarMoviesSection.top - (20 * density).toInt()).coerceAtLeast(0)
            binding.scrollDetails.smoothScrollTo(0, targetY)
        }
        adapter.onItemKeyUp = {
            if (binding.trailerSection.visibility == View.VISIBLE) {
                binding.btnPlayTrailer.requestFocus()
            } else {
                binding.btnPlay.requestFocus()
            }
        }

        binding.recyclerSimilarMovies.adapter = adapter
    }

    private fun extractYouTubeId(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val clean = raw.trim()
        return when {
            clean.contains("v=") -> clean.substringAfter("v=").substringBefore("&")
            clean.contains("youtu.be/") -> clean.substringAfter("youtu.be/").substringBefore("?").substringBefore("&")
            clean.contains("embed/") -> clean.substringAfter("embed/").substringBefore("?").substringBefore("&")
            clean.length in 8..15 && !clean.contains("/") -> clean
            else -> null
        }
    }

    // ==================== TÉLÉCHARGEMENTS HORS CONNEXION ====================

    private val downloadListener = object : DownloadManager.DownloadListener {
        override fun onDownloadProgress(item: DownloadItem) {
            if (item.streamId == itemId || item.id.startsWith("series_${itemId}_")) {
                updateDownloadButton()
            }
        }

        override fun onDownloadStatusChanged(item: DownloadItem) {
            if (item.streamId == itemId || item.id.startsWith("series_${itemId}_")) {
                updateDownloadButton()
            }
        }
    }

    private fun setupDownloadButton() {
        updateDownloadButton()

        binding.btnDownload.setOnClickListener {
            if (itemType == "movie") {
                handleMovieDownloadClick()
            } else {
                handleSeriesDownloadClick()
            }
        }

        binding.btnDownload.setOnKeyListener { v, keyCode, event ->
            handleActionDpad(v, keyCode, event)
        }
    }

    private fun handleActionDpad(v: View, keyCode: Int, event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (binding.layoutDirector.visibility == View.VISIBLE) {
                        binding.btnDirector.requestFocus()
                        return true
                    } else if (binding.layoutCast.visibility == View.VISIBLE) {
                        binding.btnCast.requestFocus()
                        return true
                    } else {
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (itemType == "series") {
                        if (binding.trailerSection.visibility == View.VISIBLE) {
                            if (v.id == R.id.btnDownload || v.id == R.id.btnRestart) {
                                binding.btnPlayTrailer.requestFocus()
                            } else {
                                binding.cardTrailerThumb.requestFocus()
                            }
                        } else if (!focusSelectedSeason() && binding.layoutSeriesError.visibility == View.VISIBLE) {
                            binding.btnRetrySeries.requestFocus()
                        }
                        return true
                    } else {
                        if (binding.trailerSection.visibility == View.VISIBLE) {
                            if (v.id == R.id.btnDownload || v.id == R.id.btnRestart) {
                                binding.btnPlayTrailer.requestFocus()
                            } else {
                                binding.cardTrailerThumb.requestFocus()
                            }
                        } else if (binding.similarMoviesSection.visibility == View.VISIBLE) {
                            binding.recyclerSimilarMovies.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                                ?: binding.recyclerSimilarMovies.getChildAt(0)?.requestFocus()
                        }
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    when (v.id) {
                        R.id.btnPlay -> {
                            binding.btnFavorite.requestFocus()
                            return true
                        }
                        R.id.btnFavorite -> {
                            binding.btnDownload.requestFocus()
                            return true
                        }
                        R.id.btnDownload -> {
                            if (binding.btnRestart.visibility == View.VISIBLE) {
                                binding.btnRestart.requestFocus()
                            }
                            return true
                        }
                        R.id.btnRestart -> {
                            return true
                        }
                        else -> return false
                    }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    when (v.id) {
                        R.id.btnRestart -> {
                            binding.btnDownload.requestFocus()
                            return true
                        }
                        R.id.btnDownload -> {
                            binding.btnFavorite.requestFocus()
                            return true
                        }
                        R.id.btnFavorite -> {
                            binding.btnPlay.requestFocus()
                            return true
                        }
                        R.id.btnPlay -> {
                            return true
                        }
                        else -> return false
                    }
                }
            }
        }
        return false
    }

    private fun setupCastAndDirectorKeys() {
        binding.btnCast.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (binding.layoutDirector.visibility == View.VISIBLE) {
                            binding.btnDirector.requestFocus()
                        } else {
                            binding.btnPlay.requestFocus()
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            } else false
        }

        binding.btnDirector.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (binding.layoutCast.visibility == View.VISIBLE) {
                            binding.btnCast.requestFocus()
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        binding.btnPlay.requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            } else false
        }
    }

    private fun focusSelectedSeason(): Boolean {
        if (binding.seriesSection.visibility != View.VISIBLE || binding.recyclerSeasons.visibility != View.VISIBLE) {
            return false
        }
        val selIdx = if (::seasonAdapter.isInitialized) {
            seasonAdapter.getSelectedIndex().coerceAtLeast(0)
        } else 0
        binding.recyclerSeasons.scrollToPosition(selIdx)
        val viewHolder = binding.recyclerSeasons.findViewHolderForAdapterPosition(selIdx)
        if (viewHolder != null) {
            viewHolder.itemView.requestFocus()
            return true
        } else {
            binding.recyclerSeasons.post {
                val vh = binding.recyclerSeasons.findViewHolderForAdapterPosition(selIdx)
                    ?: binding.recyclerSeasons.findViewHolderForAdapterPosition(0)
                vh?.itemView?.requestFocus() ?: binding.recyclerSeasons.getChildAt(0)?.requestFocus()
            }
            return true
        }
    }

    private fun focusFirstEpisode(): Boolean {
        if (binding.seriesSection.visibility != View.VISIBLE || binding.recyclerEpisodes.visibility != View.VISIBLE) {
            return false
        }
        if (!::episodeAdapter.isInitialized || episodeAdapter.itemCount == 0) {
            return false
        }
        binding.recyclerEpisodes.scrollToPosition(0)
        val viewHolder = binding.recyclerEpisodes.findViewHolderForAdapterPosition(0)
        if (viewHolder != null) {
            viewHolder.itemView.requestFocus()
            return true
        } else {
            binding.recyclerEpisodes.post {
                val vh = binding.recyclerEpisodes.findViewHolderForAdapterPosition(0)
                vh?.itemView?.requestFocus() ?: binding.recyclerEpisodes.getChildAt(0)?.requestFocus()
            }
            return true
        }
    }

    private fun focusTopBannerButton() {
        if (binding.layoutCast.visibility == View.VISIBLE) {
            binding.btnCast.requestFocus()
        } else if (binding.layoutDirector.visibility == View.VISIBLE) {
            binding.btnDirector.requestFocus()
        } else {
            binding.btnPlay.requestFocus()
        }
        binding.scrollDetails.smoothScrollTo(0, 0)
    }

    private fun updateDownloadButton() {
        if (itemType == "movie") {
            val isDone = DownloadManager.isDownloaded(itemId)
            val isDownloading = DownloadManager.isDownloading(itemId)
            val dlItem = DownloadManager.getDownloadByStreamId(itemId)

            if (isDone) {
                binding.iconDownload.setImageResource(R.drawable.ic_download_done)
                binding.iconDownload.setColorFilter(Color.parseColor("#34D399"))
                binding.txtDownloadLabel.text = getString(R.string.btn_downloaded)
                binding.txtDownloadLabel.setTextColor(Color.parseColor("#34D399"))
            } else if (dlItem != null && (dlItem.status == DownloadStatus.DOWNLOADING || dlItem.status == DownloadStatus.QUEUED)) {
                binding.iconDownload.setImageResource(R.drawable.ic_download)
                binding.iconDownload.setColorFilter(Color.parseColor("#38BDF8"))
                binding.txtDownloadLabel.text = getString(R.string.btn_downloading, dlItem.progressPercent)
                binding.txtDownloadLabel.setTextColor(Color.parseColor("#38BDF8"))
            } else if (dlItem != null && dlItem.status == DownloadStatus.PAUSED) {
                binding.iconDownload.setImageResource(R.drawable.ic_ref_play_arrow)
                binding.iconDownload.setColorFilter(Color.parseColor("#94A3B8"))
                binding.txtDownloadLabel.text = "Reprendre (${dlItem.progressPercent}%)"
                binding.txtDownloadLabel.setTextColor(Color.parseColor("#94A3B8"))
            } else if (dlItem != null && dlItem.status == DownloadStatus.ERROR) {
                binding.iconDownload.setImageResource(R.drawable.ic_ref_replay)
                binding.iconDownload.setColorFilter(Color.parseColor("#EF4444"))
                binding.txtDownloadLabel.text = "Relancer (${dlItem.progressPercent}%)"
                binding.txtDownloadLabel.setTextColor(Color.parseColor("#EF4444"))
            } else {
                binding.iconDownload.setImageResource(R.drawable.ic_download)
                binding.iconDownload.setColorFilter(Color.parseColor("#CBD5E1"))
                binding.txtDownloadLabel.text = getString(R.string.btn_download)
                binding.txtDownloadLabel.setTextColor(Color.parseColor("#CBD5E1"))
            }
        } else {
            // Séries : Compter les épisodes enregistrés / en cours
            val seriesDownloads = DownloadManager.getAllDownloads().filter { it.id.startsWith("series_${itemId}_") }
            val doneCount = seriesDownloads.count { it.status == DownloadStatus.COMPLETED }
            val downloadingCount = seriesDownloads.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
            val pausedOrErrorCount = seriesDownloads.count { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.ERROR }

            if (downloadingCount > 0) {
                binding.iconDownload.setImageResource(R.drawable.ic_download)
                binding.iconDownload.setColorFilter(Color.parseColor("#38BDF8"))
                binding.txtDownloadLabel.text = "Enregistrement ($downloadingCount)"
                binding.txtDownloadLabel.setTextColor(Color.parseColor("#38BDF8"))
            } else if (pausedOrErrorCount > 0) {
                binding.iconDownload.setImageResource(R.drawable.ic_ref_replay)
                binding.iconDownload.setColorFilter(Color.parseColor("#F59E0B"))
                binding.txtDownloadLabel.text = "En pause ($pausedOrErrorCount)"
                binding.txtDownloadLabel.setTextColor(Color.parseColor("#F59E0B"))
            } else if (doneCount > 0) {
                binding.iconDownload.setImageResource(R.drawable.ic_download_done)
                binding.iconDownload.setColorFilter(Color.parseColor("#34D399"))
                binding.txtDownloadLabel.text = "Enregistré ($doneCount)"
                binding.txtDownloadLabel.setTextColor(Color.parseColor("#34D399"))
            } else {
                binding.iconDownload.setImageResource(R.drawable.ic_download)
                binding.iconDownload.setColorFilter(Color.parseColor("#CBD5E1"))
                binding.txtDownloadLabel.text = getString(R.string.btn_download)
                binding.txtDownloadLabel.setTextColor(Color.parseColor("#CBD5E1"))
            }
        }
    }

    private fun handleMovieDownloadClick() {
        if (DownloadManager.isDownloaded(itemId)) {
            val item = DownloadManager.getDownloadByStreamId(itemId) ?: return
            val options = arrayOf("Lire la vidéo hors ligne", "Supprimer l'enregistrement")
            AlertDialog.Builder(this)
                .setTitle(itemName)
                .setItems(options) { _, which ->
                    if (which == 0) {
                        val file = java.io.File(item.localFilePath)
                        if (file.exists()) {
                            val intent = Intent(this, PlayerActivity::class.java).apply {
                                putExtra("STREAM_URL", Uri.fromFile(file).toString())
                                putExtra("STREAM_NAME", itemName)
                                putExtra("STREAM_ICON", itemIcon)
                                putExtra("STREAM_TYPE", "movie")
                                putExtra("STREAM_ID", itemId)
                                putExtra("START_POSITION", 0L)
                            }
                            startActivity(intent)
                        } else {
                            Toast.makeText(this, "Fichier introuvable sur le disque", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        DownloadManager.deleteDownload(item.id)
                        updateDownloadButton()
                        Toast.makeText(this, getString(R.string.toast_download_deleted, itemName), Toast.LENGTH_SHORT).show()
                    }
                }
                .show()
            return
        }

        if (DownloadManager.isDownloading(itemId)) {
            val item = DownloadManager.getDownloadByStreamId(itemId)
            if (item != null && (item.status == DownloadStatus.PAUSED || item.status == DownloadStatus.ERROR)) {
                DownloadManager.resumeDownload(item.id)
                Toast.makeText(this, "Reprise du téléchargement...", Toast.LENGTH_SHORT).show()
                updateDownloadButton()
                return
            }
            Toast.makeText(this, "Téléchargement déjà en cours...", Toast.LENGTH_SHORT).show()
            return
        }

        val client = IptvRepository.getOrInitClient()
        val effectiveStreamUrl = if (streamUrl.isNotBlank()) streamUrl else client.buildVodStreamUrl(itemId, containerExt)

        val dlItem = DownloadItem(
            id = "movie_$itemId",
            streamId = itemId,
            title = itemName,
            subTitle = "",
            posterUrl = itemIcon,
            streamUrl = effectiveStreamUrl,
            streamType = "movie",
            containerExtension = if (containerExt.isNotBlank()) containerExt else "mp4"
        )
        DownloadManager.enqueueDownload(dlItem)
        Toast.makeText(this, getString(R.string.toast_download_started, itemName), Toast.LENGTH_SHORT).show()
        updateDownloadButton()
    }

    private fun handleSeriesDownloadClick() {
        val episodesMap = seriesDetails?.episodes
        if (episodesMap.isNullOrEmpty()) {
            Toast.makeText(this, "Chargement des épisodes en cours...", Toast.LENGTH_SHORT).show()
            return
        }

        val curSeasonKey = currentSeasonNum.toString()
        val curEpisodes = episodesMap[curSeasonKey] ?: emptyList()

        val options = arrayOf(
            getString(R.string.dialog_download_season_all, currentSeasonNum, curEpisodes.size),
            getString(R.string.dialog_download_choose_episodes)
        )

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.dialog_series_download_title))
            .setItems(options) { _, which ->
                if (which == 0) {
                    downloadEpisodes(curEpisodes, currentSeasonNum)
                } else {
                    showEpisodeDownloadPicker(curEpisodes, currentSeasonNum)
                }
            }
            .show()
    }

    private fun showEpisodeDownloadPicker(episodes: List<SeriesEpisodeItem>, seasonNum: Int) {
        if (episodes.isEmpty()) {
            Toast.makeText(this, "Aucun épisode disponible dans cette saison", Toast.LENGTH_SHORT).show()
            return
        }
        val names = episodes.map { "Épisode ${it.episodeNum} : ${it.title}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Saison $seasonNum — Choisir un épisode")
            .setItems(names) { _, which ->
                val selected = episodes[which]
                downloadEpisodes(listOf(selected), seasonNum)
            }
            .show()
    }

    private fun downloadEpisodes(episodes: List<SeriesEpisodeItem>, seasonNum: Int) {
        val client = IptvRepository.getOrInitClient()
        var count = 0
        for (ep in episodes) {
            val uniqueId = "series_${itemId}_s${seasonNum}_e${ep.id}"
            if (DownloadManager.isDownloaded(ep.id) || DownloadManager.isDownloading(ep.id)) {
                continue
            }
            val epUrl = client.buildEpisodeStreamUrl(ep.id, ep.containerExtension)
            val epThumb = ep.info?.movieImage ?: itemIcon
            val dlItem = DownloadItem(
                id = uniqueId,
                streamId = ep.id,
                title = itemName,
                subTitle = "S%02dE%02d - %s".format(seasonNum, ep.episodeNum, ep.title),
                posterUrl = epThumb,
                streamUrl = epUrl,
                streamType = "series",
                seasonNumber = seasonNum,
                episodeNumber = ep.episodeNum,
                containerExtension = if (!ep.containerExtension.isNullOrBlank()) ep.containerExtension else "mp4"
            )
            DownloadManager.enqueueDownload(dlItem)
            count++
        }

        if (count > 0) {
            Toast.makeText(this, "$count épisode(s) ajouté(s) aux téléchargements", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, getString(R.string.toast_download_already_exists), Toast.LENGTH_SHORT).show()
        }
        updateDownloadButton()
    }

    override fun onDestroy() {
        super.onDestroy()
        DownloadManager.removeListener(downloadListener)
    }
}

