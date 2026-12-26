package com.iptvhub.tv.ui.details

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.iptvhub.tv.R
import com.iptvhub.tv.data.api.TmdbClient
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.databinding.ActivityArtistFilmographyBinding
import com.iptvhub.tv.ui.adapter.FilmographyMediaAdapter
import com.iptvhub.tv.util.ImageUtils
import kotlinx.coroutines.launch
import java.util.Locale

class ArtistFilmographyActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ARTIST_NAME = "EXTRA_ARTIST_NAME"
        const val EXTRA_IS_DIRECTOR = "EXTRA_IS_DIRECTOR"
        const val EXTRA_ORIGIN_ID = "EXTRA_ORIGIN_ID"
        const val EXTRA_ORIGIN_NAME = "EXTRA_ORIGIN_NAME"
        const val EXTRA_ORIGIN_TYPE = "EXTRA_ORIGIN_TYPE"
        const val EXTRA_ORIGIN_ICON = "EXTRA_ORIGIN_ICON"
        const val EXTRA_ORIGIN_YEAR = "EXTRA_ORIGIN_YEAR"
        const val EXTRA_ORIGIN_RATING = "EXTRA_ORIGIN_RATING"
        const val EXTRA_ORIGIN_URL = "EXTRA_ORIGIN_URL"
        const val EXTRA_ORIGIN_CONTAINER = "EXTRA_ORIGIN_CONTAINER"
    }

    private lateinit var binding: ActivityArtistFilmographyBinding
    private var artistName: String = ""
    private var isDirector: Boolean = false
    private var originId: String? = null
    private var originName: String? = null
    private var originType: String? = null
    private var originIcon: String? = null
    private var originYear: String? = null
    private var originRating: String? = null
    private var originUrl: String? = null
    private var originContainer: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityArtistFilmographyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        artistName = intent.getStringExtra(EXTRA_ARTIST_NAME)?.trim() ?: ""
        isDirector = intent.getBooleanExtra(EXTRA_IS_DIRECTOR, false)
        originId = intent.getStringExtra(EXTRA_ORIGIN_ID)
        originName = intent.getStringExtra(EXTRA_ORIGIN_NAME)
        originType = intent.getStringExtra(EXTRA_ORIGIN_TYPE)
        originIcon = intent.getStringExtra(EXTRA_ORIGIN_ICON)
        originYear = intent.getStringExtra(EXTRA_ORIGIN_YEAR)
        originRating = intent.getStringExtra(EXTRA_ORIGIN_RATING)
        originUrl = intent.getStringExtra(EXTRA_ORIGIN_URL)
        originContainer = intent.getStringExtra(EXTRA_ORIGIN_CONTAINER)

        setupUI()
        loadArtistData()
    }

    private fun setupUI() {
        val pageTitle = if (artistName.isNotBlank()) {
            getString(R.string.artist_filmography_of, artistName)
        } else {
            getString(R.string.artist_filmography_title)
        }
        binding.txtPageTitle.text = pageTitle
        binding.txtArtistName.text = artistName.ifBlank { getString(R.string.artist_filmography_title) }

        binding.txtRoleBadge.text = if (isDirector) {
            getString(R.string.artist_role_director)
        } else {
            getString(R.string.artist_role_actor)
        }
    }

    private fun loadArtistData() {
        if (artistName.isBlank()) {
            binding.layoutLoading.visibility = View.GONE
            binding.layoutEmpty.visibility = View.VISIBLE
            return
        }

        binding.layoutLoading.visibility = View.VISIBLE
        binding.layoutEmpty.visibility = View.GONE
        binding.layoutMoviesSection.visibility = View.GONE
        binding.layoutSeriesSection.visibility = View.GONE
        binding.layoutDirectedSection.visibility = View.GONE

        val langTag = Locale.getDefault().toLanguageTag().ifBlank { "fr-FR" }

        lifecycleScope.launch {
            try {
                // 1. Recherche rapide de la personne sur TMDB
                val person = TmdbClient.searchPerson(artistName, langTag)

                if (person != null && person.id > 0) {
                    // Chargement immédiat de la photo de profil avec mise en cache
                    val photoUrl = person.profilePath?.let { ImageUtils.normalizeImageUrl(it) }
                    if (!photoUrl.isNullOrBlank()) {
                        Glide.with(this@ArtistFilmographyActivity)
                            .load(photoUrl)
                            .override(300, 300)
                            .centerCrop()
                            .format(com.bumptech.glide.load.DecodeFormat.PREFER_RGB_565)
                            .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                            .placeholder(R.drawable.ic_ref_account_circle)
                            .error(R.drawable.ic_ref_account_circle)
                            .into(binding.imgArtistPhoto)
                    }

                    // 2. Récupération des détails et crédits complets
                    val details = TmdbClient.getPersonDetailsAndCredits(person.id, langTag)

                    // Affichage immédiat de la biographie si présente
                    val bio = details?.biography?.trim()
                    if (!bio.isNullOrBlank()) {
                        binding.txtArtistBio.text = bio
                        binding.txtArtistBio.visibility = View.VISIBLE
                    } else {
                        binding.txtArtistBio.visibility = View.GONE
                    }

                    // 3. Croisement ultra-rapide des crédits avec la bibliothèque en tâche de fond (0-15 ms)
                    val credits = details?.combinedCredits
                    val matched = if (credits != null) {
                        TmdbClient.matchCreditsWithLibrary(credits)
                    } else {
                        TmdbClient.MatchedFilmography()
                    }

                    displayResults(matched)
                } else {
                    displayResults(TmdbClient.MatchedFilmography())
                }
            } catch (e: Exception) {
                displayResults(TmdbClient.MatchedFilmography())
            }
        }
    }

    private fun displayResults(matched: TmdbClient.MatchedFilmography) {
        binding.layoutLoading.visibility = View.GONE

        val moviesList = matched.movies.toMutableList()
        val seriesList = matched.series.toMutableList()
        val directedList = matched.directed.toMutableList()

        // Si l'utilisateur vient d'une œuvre précise (ex: Spin City), s'assurer qu'elle est systématiquement présente
        if (!originId.isNullOrBlank() && !originName.isNullOrBlank()) {
            val allIds = (moviesList + seriesList + directedList).map { it.id }.toSet()
            if (!allIds.contains(originId)) {
                val originItem = StreamItem(
                    id = originId!!,
                    name = originName!!,
                    streamIcon = originIcon,
                    streamUrl = originUrl ?: "",
                    streamType = originType ?: "series",
                    year = originYear ?: "",
                    rating = originRating ?: "",
                    containerExtension = originContainer ?: "mp4"
                )
                if (isDirector) {
                    directedList.add(0, originItem)
                } else if (originType == "movie") {
                    moviesList.add(0, originItem)
                } else {
                    seriesList.add(0, originItem)
                }
            }
        }

        val totalCount = moviesList.size + seriesList.size + directedList.size

        if (totalCount == 0) {
            binding.layoutEmpty.visibility = View.VISIBLE
            binding.txtCatalogSummary.visibility = View.GONE
            binding.txtEmptyMessage.text = getString(R.string.artist_no_content_found)
            binding.layoutMoviesSection.visibility = View.GONE
            binding.layoutSeriesSection.visibility = View.GONE
            binding.layoutDirectedSection.visibility = View.GONE
            return
        }

        binding.layoutEmpty.visibility = View.GONE

        // Réorganiser visuellement l'ordre des sections si la fiche a été ouverte pour un réalisateur / créateur
        val container = binding.layoutMoviesSection.parent as? android.view.ViewGroup
        if (isDirector && container != null) {
            val directedIdx = container.indexOfChild(binding.layoutDirectedSection)
            val moviesIdx = container.indexOfChild(binding.layoutMoviesSection)
            if (directedIdx > moviesIdx) {
                container.removeView(binding.layoutDirectedSection)
                container.addView(binding.layoutDirectedSection, moviesIdx)
            }
        }

        val summaryParts = mutableListOf<String>()
        if (moviesList.isNotEmpty()) {
            summaryParts.add(getString(R.string.artist_count_movies, moviesList.size))
        }
        if (seriesList.isNotEmpty()) {
            summaryParts.add(getString(R.string.artist_count_series, seriesList.size))
        }
        if (directedList.isNotEmpty()) {
            summaryParts.add(getString(R.string.artist_count_directed, directedList.size))
        }

        binding.txtCatalogSummary.visibility = View.VISIBLE
        binding.txtCatalogSummary.text = getString(R.string.artist_summary_suffix, summaryParts.joinToString(" • "))

        // Ordre visuel réel des sections visibles
        val visibleSections = mutableListOf<Triple<View, androidx.recyclerview.widget.RecyclerView, FilmographyMediaAdapter>>()

        var directedAdapter: FilmographyMediaAdapter? = null
        if (directedList.isNotEmpty()) {
            binding.layoutDirectedSection.visibility = View.VISIBLE
            binding.txtDirectedTitle.text = getString(R.string.artist_section_directed, directedList.size)
            directedAdapter = FilmographyMediaAdapter(directedList) { item ->
                openMediaDetails(item)
            }
            binding.recyclerDirected.adapter = directedAdapter
        } else {
            binding.layoutDirectedSection.visibility = View.GONE
        }

        var movieAdapter: FilmographyMediaAdapter? = null
        if (moviesList.isNotEmpty()) {
            binding.layoutMoviesSection.visibility = View.VISIBLE
            binding.txtMoviesTitle.text = getString(R.string.artist_section_movies, moviesList.size)
            movieAdapter = FilmographyMediaAdapter(moviesList) { item ->
                openMediaDetails(item)
            }
            binding.recyclerMovies.adapter = movieAdapter
        } else {
            binding.layoutMoviesSection.visibility = View.GONE
        }

        var seriesAdapter: FilmographyMediaAdapter? = null
        if (seriesList.isNotEmpty()) {
            binding.layoutSeriesSection.visibility = View.VISIBLE
            binding.txtSeriesTitle.text = getString(R.string.artist_section_series, seriesList.size)
            seriesAdapter = FilmographyMediaAdapter(seriesList) { item ->
                openMediaDetails(item)
            }
            binding.recyclerSeries.adapter = seriesAdapter
        } else {
            binding.layoutSeriesSection.visibility = View.GONE
        }

        if (isDirector) {
            directedAdapter?.let { visibleSections.add(Triple(binding.layoutDirectedSection, binding.recyclerDirected, it)) }
            movieAdapter?.let { visibleSections.add(Triple(binding.layoutMoviesSection, binding.recyclerMovies, it)) }
            seriesAdapter?.let { visibleSections.add(Triple(binding.layoutSeriesSection, binding.recyclerSeries, it)) }
        } else {
            movieAdapter?.let { visibleSections.add(Triple(binding.layoutMoviesSection, binding.recyclerMovies, it)) }
            seriesAdapter?.let { visibleSections.add(Triple(binding.layoutSeriesSection, binding.recyclerSeries, it)) }
            directedAdapter?.let { visibleSections.add(Triple(binding.layoutDirectedSection, binding.recyclerDirected, it)) }
        }

        val density = resources.displayMetrics.density
        val focusRecyclerFirstVisible: (androidx.recyclerview.widget.RecyclerView) -> Unit = { rv ->
            val lm = rv.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
            val firstVis = lm?.findFirstCompletelyVisibleItemPosition()?.takeIf { it >= 0 }
                ?: lm?.findFirstVisibleItemPosition()?.takeIf { it >= 0 }
                ?: 0
            val target = rv.layoutManager?.findViewByPosition(firstVis)
                ?: rv.findViewHolderForAdapterPosition(firstVis)?.itemView
            if (target != null && target.isAttachedToWindow) {
                target.requestFocus()
            } else {
                rv.scrollToPosition(0)
                rv.post {
                    (rv.layoutManager?.findViewByPosition(0) ?: rv.getChildAt(0))?.requestFocus()
                }
            }
        }

        visibleSections.forEachIndexed { idx, (sectionView, _, adapter) ->
            adapter.onItemFocused = { _ ->
                if (idx == 0) {
                    binding.scrollFilmography.smoothScrollTo(0, 0)
                } else {
                    val targetY = (sectionView.top - (16 * density).toInt()).coerceAtLeast(0)
                    binding.scrollFilmography.smoothScrollTo(0, targetY)
                }
            }
            adapter.onKeyUp = {
                if (idx > 0) {
                    focusRecyclerFirstVisible(visibleSections[idx - 1].second)
                } else {
                    binding.scrollFilmography.smoothScrollTo(0, 0)
                }
                true
            }
            adapter.onKeyDown = {
                if (idx < visibleSections.size - 1) {
                    focusRecyclerFirstVisible(visibleSections[idx + 1].second)
                }
                true
            }
        }

        // Donner le focus D-pad au premier média de la première section visible
        val firstRv = visibleSections.firstOrNull()?.second
        firstRv?.post {
            val child = firstRv.layoutManager?.findViewByPosition(0) ?: firstRv.getChildAt(0)
            if (child != null) {
                child.requestFocus()
            } else {
                firstRv.post {
                    (firstRv.layoutManager?.findViewByPosition(0) ?: firstRv.getChildAt(0))?.requestFocus()
                }
            }
        }
    }

    private fun openMediaDetails(item: StreamItem) {
        val intent = Intent(this, DetailsActivity::class.java).apply {
            putExtra("ITEM_TYPE", item.streamType)
            putExtra("ITEM_ID", item.id)
            putExtra("ITEM_NAME", item.name)
            putExtra("ITEM_ICON", item.streamIcon)
            putExtra("STREAM_URL", item.streamUrl)
            putExtra("ITEM_RATING", item.rating)
            putExtra("ITEM_YEAR", item.year)
            putExtra("CONTAINER_EXT", item.containerExtension)
            putExtra("CATEGORY_ID", item.categoryId)
        }
        startActivity(intent)
    }
}
