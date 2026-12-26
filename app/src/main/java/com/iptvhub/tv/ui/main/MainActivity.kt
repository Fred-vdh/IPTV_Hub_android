package com.iptvhub.tv.ui.main

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.ViewParent
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.data.model.Category
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.data.repository.StreamConnectionManager
import com.iptvhub.tv.data.repository.WatchHistoryManager
import com.iptvhub.tv.service.LiveRecordingService
import com.iptvhub.tv.databinding.ActivityMainBinding
import com.iptvhub.tv.ui.adapter.CategoryAdapter
import com.iptvhub.tv.ui.adapter.ChannelAdapter
import com.iptvhub.tv.ui.adapter.SeriesAdapter
import com.iptvhub.tv.ui.adapter.VodAdapter
import com.iptvhub.tv.ui.adapter.SearchCarouselAdapter
import com.iptvhub.tv.ui.details.DetailsActivity
import com.iptvhub.tv.ui.player.PlayerActivity
import com.iptvhub.tv.ui.profiles.ProfilesActivity
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import com.iptvhub.tv.R
import com.iptvhub.tv.ui.base.BaseActivity
import com.iptvhub.tv.ui.settings.SettingsActivity
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions

import com.bumptech.glide.Glide
import com.iptvhub.tv.data.repository.PlaybackProgressItem
import com.iptvhub.tv.data.repository.PlaybackProgressManager
import com.iptvhub.tv.ui.adapter.DashboardLiveMiniAdapter
import com.iptvhub.tv.ui.adapter.DashboardPosterAdapter
import com.iptvhub.tv.ui.adapter.DashboardPosterModel
import com.iptvhub.tv.ui.adapter.FavoriteGridAdapter
import com.iptvhub.tv.ui.epg.EpgViewController
import com.iptvhub.tv.ui.replay.ReplayViewController
import com.iptvhub.tv.data.model.EpgProgram
import com.iptvhub.tv.data.sync.AutoSyncManager
import com.iptvhub.tv.ui.sync.QrSyncDialog
import com.iptvhub.tv.data.model.DownloadItem
import com.iptvhub.tv.data.repository.DownloadManager
import com.iptvhub.tv.ui.adapter.CompletedDownloadAdapter
import com.iptvhub.tv.ui.adapter.OngoingDownloadAdapter

class MainActivity : BaseActivity() {

    private lateinit var binding: ActivityMainBinding

    // Contrôleur Guide TV (EPG)
    private lateinit var epgViewController: EpgViewController

    // Contrôleur TV Replay (Rattrapage)
    private lateinit var replayViewController: ReplayViewController

    // Adaptateurs Live
    private lateinit var liveCatAdapter: CategoryAdapter
    private lateinit var liveChannelAdapter: ChannelAdapter
    private var currentLiveList: List<StreamItem> = emptyList()

    // Adaptateurs VOD
    private lateinit var vodCatAdapter: CategoryAdapter
    private lateinit var vodAdapter: VodAdapter
    private var currentVodList: List<StreamItem> = emptyList()

    // Adaptateurs Séries
    private lateinit var seriesCatAdapter: CategoryAdapter
    private lateinit var seriesAdapter: SeriesAdapter
    private var currentSeriesList: List<StreamItem> = emptyList()

    // Tâches de chargement à la demande (Lazy loading sans blocage UI)
    private var liveLoadJob: kotlinx.coroutines.Job? = null
    private var vodLoadJob: kotlinx.coroutines.Job? = null
    private var seriesLoadJob: kotlinx.coroutines.Job? = null

    // Adaptateurs Dashboard
    private lateinit var continueWatchingAdapter: DashboardPosterAdapter
    private lateinit var newEpisodesAdapter: DashboardPosterAdapter
    private lateinit var favsVodSeriesAdapter: DashboardPosterAdapter
    private lateinit var recentlyAddedAdapter: DashboardPosterAdapter
    private var lastLoadedHeroStreamId: String? = null

    // Adaptateurs Favoris / Historique
    private lateinit var favoriteGridAdapter: FavoriteGridAdapter
    private var favActiveType: String = "movie" // "movie", "series", "live"
    private var favScopeAll: Boolean = false
    private lateinit var historyAdapter: ChannelAdapter

    // Adaptateurs Recherche Globale
    private lateinit var searchChannelAdapter: ChannelAdapter
    private lateinit var searchVodAdapter: VodAdapter
    private lateinit var searchSeriesGridAdapter: SeriesAdapter
    private lateinit var searchMoviesCarouselAdapter: SearchCarouselAdapter
    private lateinit var searchSeriesCarouselAdapter: SearchCarouselAdapter
    private var currentSearchFilter = "ALL" // "ALL", "VOD", "SERIES"
    private var globalSearchJob: Job? = null

    // Adaptateurs Téléchargements Hors Connexion
    private lateinit var ongoingDownloadAdapter: OngoingDownloadAdapter
    private lateinit var completedDownloadAdapter: CompletedDownloadAdapter
    private val downloadListener = object : DownloadManager.DownloadListener {
        override fun onDownloadProgress(item: DownloadItem) {
            if (currentSection == "downloads") {
                ongoingDownloadAdapter.updateItemProgress(item)
            }
        }

        override fun onDownloadStatusChanged(item: DownloadItem) {
            if (currentSection == "downloads") {
                refreshDownloadsView()
            }
        }
    }

    private var currentSection: String = "dashboard"
    private var lastBackPressTime: Long = 0
    private var lastObservedDataVersion = -1L
    private val dataChangedListener = {
        runOnUiThread {
            refreshAllData()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.sidebarView.root.elevation = 40f
        binding.sidebarView.root.translationZ = 40f

        setupBackPressHandler()
        setupSidebar()
        setupViews()
        setupSearch()
        loadData()
        setupAutoSync()

        IptvRepository.addDataChangedListener(dataChangedListener)
        DownloadManager.addListener(downloadListener)

        selectSection("dashboard")
        binding.root.post {
            focusActiveContent()
        }
        binding.root.postDelayed({
            if (!isFinishing && !isDestroyed) {
                com.iptvhub.tv.data.update.AppUpdateManager.checkForUpdates(
                    activity = this,
                    scope = lifecycleScope,
                    silent = true
                )
            }
        }, 2500L)
    }

    override fun onResume() {
        super.onResume()
        com.iptvhub.tv.data.update.AppUpdateManager.resumePendingInstallIfPermitted(this)
        val prevFocus = currentFocus
        val focusedRecycler = prevFocus?.let { findParentRecyclerView(it) }
        val focusedChild = if (focusedRecycler != null && prevFocus != null) findDirectChildOfRecycler(focusedRecycler, prevFocus) else null
        val focusedPos = if (focusedRecycler != null && focusedChild != null) focusedRecycler.getChildAdapterPosition(focusedChild) else RecyclerView.NO_POSITION

        if (lastObservedDataVersion != -1L && lastObservedDataVersion != IptvRepository.dataVersion) {
            refreshAllData()
        } else {
            refreshFavoritesAndHistory()
            refreshDashboard()
        }
        if (currentSection == "downloads") {
            refreshDownloadsView()
        }

        // Restaurer le focus si le rafraîchissement de l'écran actif l'a fait disparaître
        if (focusedRecycler != null && focusedPos != RecyclerView.NO_POSITION) {
            focusedRecycler.post {
                val count = focusedRecycler.adapter?.itemCount ?: 0
                if (count > 0 && (currentFocus == null || !isViewInside(currentFocus, focusedRecycler))) {
                    val targetPos = focusedPos.coerceIn(0, count - 1)
                    val targetView = focusedRecycler.layoutManager?.findViewByPosition(targetPos)
                        ?: focusedRecycler.findViewHolderForAdapterPosition(targetPos)?.itemView
                    if (targetView != null && targetView.isAttachedToWindow) {
                        targetView.requestFocus()
                    } else {
                        focusedRecycler.scrollToPosition(targetPos)
                        focusedRecycler.post {
                            focusedRecycler.layoutManager?.findViewByPosition(targetPos)?.requestFocus()
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        IptvRepository.removeDataChangedListener(dataChangedListener)
        DownloadManager.removeListener(downloadListener)
    }

    // ==================== 1. DOUBLE-APPUI RETOUR POUR QUITTER & EXPANSION SIDEBAR ====================
    private fun handleBackAction(): Boolean {
        // Si on vient de fermer le clavier virtuel dans une zone de recherche (Recherche, EPG, Replay), ne pas ouvrir la sidebar
        if (System.currentTimeMillis() - com.iptvhub.tv.util.TvSearchHelper.lastEditExitTimeMs < 600 &&
            !isSidebarExpanded && !binding.sidebarView.sidebar.hasFocus()
        ) {
            when (currentSection) {
                "search" -> binding.viewSearch.inputSearchGlobal.requestFocus()
                "epg" -> binding.viewEpg.editEpgSearch.requestFocus()
                "replay" -> binding.viewReplay.editReplaySearch.requestFocus()
            }
            return true
        }

        // Dans l'EPG, le premier appui renvoie vers les boutons du haut de la grille
        if (currentSection == "epg" && (!isSidebarExpanded || !binding.sidebarView.sidebar.hasFocus())) {
            if (::epgViewController.isInitialized && epgViewController.handleBackPress()) {
                return true
            }
        }

        // Dans TV Replay, le premier appui depuis les programmes/dates revient sur la chaîne sélectionnée
        if (currentSection == "replay" && (!isSidebarExpanded || !binding.sidebarView.sidebar.hasFocus())) {
            if (::replayViewController.isInitialized && replayViewController.handleBackPress()) {
                return true
            }
        }

        // 1. Si la barre latérale n'est pas encore développée ou n'a pas le focus :
        if (!isSidebarExpanded || !binding.sidebarView.sidebar.hasFocus()) {
            expandSidebar(force = true)
            focusSelectedNavAction()
            return true
        }

        // 2. Si on est sur une autre section que le dashboard avec la barre déjà ouverte :
        if (currentSection != "dashboard") {
            selectSection("dashboard")
            binding.sidebarView.navItemDashboard.requestFocus()
            return true
        }

        // 3. L'utilisateur est sur le Dashboard ET la barre latérale est déjà développée/focalisée :
        val now = System.currentTimeMillis()
        if (now - lastBackPressTime < 2000) {
            finishAffinity()
        } else {
            lastBackPressTime = now
            Toast.makeText(
                this@MainActivity,
                getString(R.string.exit_confirm_toast),
                Toast.LENGTH_SHORT
            ).show()
        }
        return true
    }

    private fun setupBackPressHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackAction()
            }
        })
    }

    // ==================== 2. BARRE LATÉRALE DE NAVIGATION (Sidebar Expansible) ====================
    private var isSidebarExpanded = false
    private var sidebarAnimator: ValueAnimator? = null

    private fun Int.dpToPx(): Int = (this * resources.displayMetrics.density).toInt()

    private fun expandSidebar(force: Boolean = false) {
        if (isSidebarExpanded && !force && binding.sidebarView.sidebar.width >= 180.dpToPx()) return
        isSidebarExpanded = true
        sidebarAnimator?.cancel()

        setSidebarLabelsVisibility(View.VISIBLE)
        val startWidth = if (binding.sidebarView.sidebar.width > 0) binding.sidebarView.sidebar.width else 56.dpToPx()
        val targetWidth = 190.dpToPx()

        if (startWidth == targetWidth) {
            val lp = binding.sidebarView.sidebar.layoutParams
            lp.width = targetWidth
            binding.sidebarView.sidebar.layoutParams = lp
            return
        }

        sidebarAnimator = ValueAnimator.ofInt(startWidth, targetWidth).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val currentWidth = anim.animatedValue as Int
                val lp = binding.sidebarView.sidebar.layoutParams
                lp.width = currentWidth
                binding.sidebarView.sidebar.layoutParams = lp
            }
            start()
        }
    }

    private fun collapseSidebar() {
        if (!isSidebarExpanded) return
        isSidebarExpanded = false
        sidebarAnimator?.cancel()

        val startWidth = if (binding.sidebarView.sidebar.width > 0) binding.sidebarView.sidebar.width else 190.dpToPx()
        val targetWidth = 56.dpToPx()

        sidebarAnimator = ValueAnimator.ofInt(startWidth, targetWidth).apply {
            duration = 150
            interpolator = AccelerateInterpolator()
            addUpdateListener { anim ->
                val currentWidth = anim.animatedValue as Int
                val lp = binding.sidebarView.sidebar.layoutParams
                lp.width = currentWidth
                binding.sidebarView.sidebar.layoutParams = lp
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (!isSidebarExpanded) {
                        setSidebarLabelsVisibility(View.GONE)
                    }
                }
            })
            start()
        }
    }

    private fun setSidebarLabelsVisibility(visibility: Int) {
        val labels = listOf(
            binding.sidebarView.txtNavDashboard,
            binding.sidebarView.txtNavFavorites,
            binding.sidebarView.txtNavSearch,
            binding.sidebarView.txtNavEpg,
            binding.sidebarView.txtNavReplay,
            binding.sidebarView.txtNavLive,
            binding.sidebarView.txtNavVod,
            binding.sidebarView.txtNavSeries,
            binding.sidebarView.txtNavDownloads,
            binding.sidebarView.txtNavPlaylists,
            binding.sidebarView.txtNavSettings
        )
        labels.forEach { it.visibility = visibility }
    }

    private val sidebarNavItems: List<View> by lazy {
        listOf(
            binding.sidebarView.navItemDashboard,
            binding.sidebarView.navItemFavorites,
            binding.sidebarView.navItemSearch,
            binding.sidebarView.navItemEpg,
            binding.sidebarView.navItemReplay,
            binding.sidebarView.navItemLive,
            binding.sidebarView.navItemVod,
            binding.sidebarView.navItemSeries,
            binding.sidebarView.navItemDownloads,
            binding.sidebarView.navItemPlaylists,
            binding.sidebarView.navItemSettings
        )
    }

    private fun setupSidebar() {
        val navItems = listOf(
            binding.sidebarView.navItemDashboard to "dashboard",
            binding.sidebarView.navItemFavorites to "favorites",
            binding.sidebarView.navItemSearch to "search",
            binding.sidebarView.navItemEpg to "epg",
            binding.sidebarView.navItemReplay to "replay",
            binding.sidebarView.navItemLive to "live",
            binding.sidebarView.navItemVod to "vod",
            binding.sidebarView.navItemSeries to "series",
            binding.sidebarView.navItemDownloads to "downloads",
            binding.sidebarView.navItemPlaylists to "playlists",
            binding.sidebarView.navItemSettings to "settings"
        )

        navItems.forEach { (itemRow, section) ->
            fun activateItem() {
                when (section) {
                    "playlists" -> {
                        collapseSidebar()
                        startActivity(Intent(this, ProfilesActivity::class.java))
                    }
                    "settings" -> {
                        collapseSidebar()
                        startActivity(Intent(this, SettingsActivity::class.java))
                    }
                    "sync" -> {
                        collapseSidebar()
                        val dialog = QrSyncDialog(this) {
                            if (IptvRepository.rawLiveStreams.isEmpty()) {
                                loadData(forceRefresh = true)
                            } else {
                                refreshAllData()
                                refreshFavoritesAndHistory()
                                refreshDashboard()
                            }
                        }
                        dialog.setOnDismissListener {
                            if (IptvRepository.rawLiveStreams.isEmpty()) {
                                loadData(forceRefresh = true)
                            } else {
                                refreshAllData()
                                refreshFavoritesAndHistory()
                                refreshDashboard()
                            }
                        }
                        dialog.show()
                    }
                    else -> {
                        selectSection(section)
                        collapseSidebar()
                        binding.root.post {
                            focusActiveContent()
                        }
                    }
                }
            }

            itemRow.setOnClickListener {
                activateItem()
            }

            itemRow.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    if (currentSection == "search" && !isSidebarExpanded &&
                        System.currentTimeMillis() - com.iptvhub.tv.util.TvSearchHelper.lastEditExitTimeMs < 800
                    ) {
                        binding.viewSearch.inputSearchGlobal.requestFocus()
                        return@setOnFocusChangeListener
                    }
                    expandSidebar()
                } else {
                    binding.root.post {
                        if (!binding.sidebarView.sidebar.hasFocus()) {
                            collapseSidebar()
                        }
                    }
                }
            }

            itemRow.setOnKeyListener { _, keyCode, event ->
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (event.action == KeyEvent.ACTION_DOWN) {
                            activateItem()
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (event.action == KeyEvent.ACTION_UP) {
                            activateItem()
                        }
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun focusActiveContent() {
        val doFocus = {
            when (currentSection) {
                "dashboard" -> {
                    if (binding.viewDashboard.cardHeroBanner.visibility == View.VISIBLE) {
                        binding.viewDashboard.btnHeroResume.requestFocus()
                    } else if (continueWatchingAdapter.itemCount > 0) {
                        focusFirstItemInRecycler(binding.viewDashboard.recyclerContinueWatching)
                    } else if (newEpisodesAdapter.itemCount > 0) {
                        focusFirstItemInRecycler(binding.viewDashboard.recyclerNewEpisodes)
                    } else if (favsVodSeriesAdapter.itemCount > 0) {
                        focusFirstItemInRecycler(binding.viewDashboard.recyclerFavsVodSeries)
                    } else if (recentlyAddedAdapter.itemCount > 0) {
                        focusFirstItemInRecycler(binding.viewDashboard.recyclerRecentlyAdded)
                    } else {
                        binding.sidebarView.navItemDashboard.requestFocus()
                    }
                }
                "live" -> {
                    if (liveCatAdapter.itemCount > 0) {
                        focusSelectedCategory(binding.viewLive.recyclerLiveCategories, liveCatAdapter)
                    } else {
                        binding.viewLive.btnLiveMultiview.requestFocus()
                    }
                }
                "vod" -> {
                    if (vodCatAdapter.itemCount > 0) {
                        focusSelectedCategory(binding.viewVod.recyclerVodCategories, vodCatAdapter)
                    } else {
                        binding.sidebarView.navItemVod.requestFocus()
                    }
                }
                "series" -> {
                    if (seriesCatAdapter.itemCount > 0) {
                        focusSelectedCategory(binding.viewSeries.recyclerSeriesCategories, seriesCatAdapter)
                    } else {
                        binding.sidebarView.navItemSeries.requestFocus()
                    }
                }
                "favorites" -> {
                    if (favoriteGridAdapter.itemCount > 0) {
                        focusFirstItemInRecycler(binding.viewFavorites.recyclerFavoritesGrid)
                    } else {
                        when (favActiveType) {
                            "series" -> binding.viewFavorites.btnFavSeries.requestFocus()
                            "live" -> binding.viewFavorites.btnFavLive.requestFocus()
                            else -> binding.viewFavorites.btnFavMovies.requestFocus()
                        }
                    }
                }
                "history" -> {
                    if (historyAdapter.itemCount > 0) {
                        focusFirstItemInRecycler(binding.viewHistory.recyclerHistoryList)
                    } else {
                        focusSelectedNavAction()
                    }
                }
                "downloads" -> {
                    if (ongoingDownloadAdapter.itemCount > 0) {
                        focusFirstItemInRecycler(binding.viewDownloads.recyclerOngoingDownloads)
                    } else if (completedDownloadAdapter.itemCount > 0) {
                        focusFirstItemInRecycler(binding.viewDownloads.recyclerCompletedDownloads)
                    } else {
                        binding.sidebarView.navItemDownloads.requestFocus()
                    }
                }
                "search" -> binding.viewSearch.inputSearchGlobal.requestFocus()
                "epg" -> epgViewController.focusFirstItem()
                "replay" -> replayViewController.focusFirstItem()
                else -> binding.mainContentContainer.requestFocus()
            }
        }
        doFocus()
        binding.root.post {
            if (binding.sidebarView.sidebar.hasFocus()) {
                doFocus()
            }
        }
    }

    private fun selectSection(sectionId: String) {
        currentSection = sectionId

        val itemRows = listOf(
            binding.sidebarView.navItemDashboard,
            binding.sidebarView.navItemFavorites,
            binding.sidebarView.navItemSearch,
            binding.sidebarView.navItemEpg,
            binding.sidebarView.navItemReplay,
            binding.sidebarView.navItemLive,
            binding.sidebarView.navItemVod,
            binding.sidebarView.navItemSeries,
            binding.sidebarView.navItemDownloads,
            binding.sidebarView.navItemPlaylists,
            binding.sidebarView.navItemSettings
        )
        itemRows.forEach { it.isSelected = false }

        when (sectionId) {
            "dashboard" -> binding.sidebarView.navItemDashboard.isSelected = true
            "favorites" -> binding.sidebarView.navItemFavorites.isSelected = true
            "live" -> binding.sidebarView.navItemLive.isSelected = true
            "vod" -> binding.sidebarView.navItemVod.isSelected = true
            "series" -> binding.sidebarView.navItemSeries.isSelected = true
            "downloads" -> binding.sidebarView.navItemDownloads.isSelected = true
            "search" -> binding.sidebarView.navItemSearch.isSelected = true
            "epg" -> binding.sidebarView.navItemEpg.isSelected = true
            "replay" -> binding.sidebarView.navItemReplay.isSelected = true
        }

        binding.viewDashboard.root.visibility = if (sectionId == "dashboard") View.VISIBLE else View.GONE
        binding.viewLive.root.visibility = if (sectionId == "live") View.VISIBLE else View.GONE
        binding.viewVod.root.visibility = if (sectionId == "vod") View.VISIBLE else View.GONE
        binding.viewSeries.root.visibility = if (sectionId == "series") View.VISIBLE else View.GONE
        binding.viewDownloads.root.visibility = if (sectionId == "downloads") View.VISIBLE else View.GONE
        binding.viewFavorites.root.visibility = if (sectionId == "favorites") View.VISIBLE else View.GONE
        binding.viewHistory.root.visibility = if (sectionId == "history") View.VISIBLE else View.GONE
        binding.viewSearch.root.visibility = if (sectionId == "search") View.VISIBLE else View.GONE
        binding.viewEpg.root.visibility = if (sectionId == "epg") View.VISIBLE else View.GONE
        binding.viewReplay.root.visibility = if (sectionId == "replay") View.VISIBLE else View.GONE

        if (sectionId == "search") {
            binding.viewSearch.inputSearchGlobal.requestFocus()
            binding.viewSearch.layoutSearchInputContainer.isActivated = true
            lifecycleScope.launch(Dispatchers.IO) {
                IptvRepository.ensureSearchIndexesReady()
            }
        } else {
            // Vider le champ de recherche et réinitialiser les filtres pour ne pas rouvrir la même recherche
            if (!binding.viewSearch.inputSearchGlobal.text.isNullOrEmpty()) {
                binding.viewSearch.inputSearchGlobal.text?.clear()
            }
            if (currentSearchFilter != "ALL") {
                currentSearchFilter = "ALL"
                binding.viewSearch.filterAll.isSelected = true
                binding.viewSearch.filterVod.isSelected = false
                binding.viewSearch.filterSeries.isSelected = false
            }
            val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.hideSoftInputFromWindow(binding.viewSearch.inputSearchGlobal.windowToken, 0)
        }

        if (sectionId == "downloads") {
            refreshDownloadsView()
        }
        if (sectionId == "live" && currentLiveList.isEmpty()) {
            val catId = liveCatAdapter.getSelectedCategoryId() ?: ""
            if (catId.isNotBlank()) filterLiveByCategory(catId)
        }
        if (sectionId == "vod" && currentVodList.isEmpty()) {
            val catId = vodCatAdapter.getSelectedCategoryId() ?: ""
            if (catId.isNotBlank()) filterVodByCategory(catId)
        }
        if (sectionId == "series" && currentSeriesList.isEmpty()) {
            val catId = seriesCatAdapter.getSelectedCategoryId() ?: ""
            if (catId.isNotBlank()) filterSeriesByCategory(catId)
        }
        if (sectionId == "epg") {
            epgViewController.refreshData(force = false)
        }
        if (sectionId == "replay") {
            replayViewController.refreshData(force = false)
        }
        if (sectionId == "favorites") {
            refreshFavoritesView()
        }
        if (sectionId == "history") {
            val hist = WatchHistoryManager.getHistory()
            historyAdapter.updateData(hist)
            binding.viewHistory.txtHistoryEmpty.visibility = if (hist.isEmpty()) View.VISIBLE else View.GONE
        }
        if (sectionId == "dashboard") {
            refreshDashboard()
        }
    }

    // ==================== 3. VUES PRINCIPALES ET RECYCLERVIEWS ====================
    private fun setupViews() {
        // --- Live TV ---
        binding.viewLive.recyclerLiveCategories.layoutManager = LinearLayoutManager(this)
        (binding.viewLive.recyclerLiveCategories.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        liveCatAdapter = CategoryAdapter(emptyList()) { cat ->
            filterLiveByCategory(cat.id)
        }
        binding.viewLive.recyclerLiveCategories.adapter = liveCatAdapter

        binding.viewLive.recyclerLiveChannels.layoutManager = LinearLayoutManager(this)
        (binding.viewLive.recyclerLiveChannels.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        liveChannelAdapter = ChannelAdapter(
            channels = emptyList(),
            onChannelClick = { channel, index ->
                WatchHistoryManager.addWatched(channel)
                openPlayer(channel, index, currentLiveList)
            },
            onChannelLongClick = { channel, index ->
                val isFav = PreferencesManager.toggleFavorite(channel.id)
                channel.isFavorite = isFav
                if (index in currentLiveList.indices) {
                    liveChannelAdapter.notifyItemChanged(index)
                } else {
                    liveChannelAdapter.notifyDataSetChanged()
                }
                refreshFavoritesAndHistory()
            }
        )
        binding.viewLive.recyclerLiveChannels.adapter = liveChannelAdapter

        binding.viewLive.btnLiveMultiview.setOnClickListener {
            StreamConnectionManager.checkPlaybackConflict(this, null) {
                val intent = Intent(this, com.iptvhub.tv.ui.multiview.MultiviewActivity::class.java)
                val firstChannel = currentLiveList.firstOrNull()
                if (firstChannel != null) {
                    intent.putExtra("STREAM_URL", firstChannel.streamUrl)
                    intent.putExtra("STREAM_NAME", firstChannel.name)
                    intent.putExtra("STREAM_ICON", firstChannel.streamIcon)
                    intent.putExtra("STREAM_ID", firstChannel.id)
                }
                startActivity(intent)
            }
        }

        // --- Films VOD ---
        binding.viewVod.recyclerVodCategories.layoutManager = LinearLayoutManager(this)
        (binding.viewVod.recyclerVodCategories.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        vodCatAdapter = CategoryAdapter(emptyList()) { cat ->
            filterVodByCategory(cat.id)
        }
        binding.viewVod.recyclerVodCategories.adapter = vodCatAdapter

        binding.viewVod.recyclerVodGrid.layoutManager = GridLayoutManager(this, 6)
        (binding.viewVod.recyclerVodGrid.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        vodAdapter = VodAdapter(emptyList()) { movie ->
            openDetails("movie", movie)
        }
        binding.viewVod.recyclerVodGrid.adapter = vodAdapter

        // --- Séries ---
        binding.viewSeries.recyclerSeriesCategories.layoutManager = LinearLayoutManager(this)
        (binding.viewSeries.recyclerSeriesCategories.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        seriesCatAdapter = CategoryAdapter(emptyList()) { cat ->
            filterSeriesByCategory(cat.id)
        }
        binding.viewSeries.recyclerSeriesCategories.adapter = seriesCatAdapter

        binding.viewSeries.recyclerSeriesGrid.layoutManager = GridLayoutManager(this, 6)
        (binding.viewSeries.recyclerSeriesGrid.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        seriesAdapter = SeriesAdapter(emptyList()) { series ->
            openDetails("series", series)
        }
        binding.viewSeries.recyclerSeriesGrid.adapter = seriesAdapter

        // --- 1. Dashboard : Reprendre la lecture ---
        binding.viewDashboard.recyclerContinueWatching.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        continueWatchingAdapter = DashboardPosterAdapter(
            items = emptyList(),
            onReachEnd = { binding.viewDashboard.btnSeeAllContinue.requestFocus() }
        ) { model ->
            when (model) {
                is DashboardPosterModel.ProgressMedia -> openDetailsFromProgress(model.progress)
                is DashboardPosterModel.RegularStream -> openDetails(if (model.stream.streamType == "series") "series" else "movie", model.stream)
            }
        }
        binding.viewDashboard.recyclerContinueWatching.adapter = continueWatchingAdapter

        // --- 2. Dashboard : Nouveaux épisodes de vos séries favorites ---
        binding.viewDashboard.recyclerNewEpisodes.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        newEpisodesAdapter = DashboardPosterAdapter(
            items = emptyList(),
            onReachEnd = { binding.viewDashboard.btnSeeAllNewEpisodes.requestFocus() }
        ) { model ->
            if (model is DashboardPosterModel.RegularStream) {
                openDetails("series", model.stream)
            }
        }
        binding.viewDashboard.recyclerNewEpisodes.adapter = newEpisodesAdapter

        // --- 3. Dashboard : Films & Séries favoris ---
        binding.viewDashboard.recyclerFavsVodSeries.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        favsVodSeriesAdapter = DashboardPosterAdapter(
            items = emptyList(),
            onReachEnd = { binding.viewDashboard.btnSeeAllFavs.requestFocus() }
        ) { model ->
            if (model is DashboardPosterModel.RegularStream) {
                openDetails(if (model.stream.streamType == "series") "series" else "movie", model.stream)
            }
        }
        binding.viewDashboard.recyclerFavsVodSeries.adapter = favsVodSeriesAdapter

        // --- 4. Dashboard : Récemment ajoutés ---
        binding.viewDashboard.recyclerRecentlyAdded.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        recentlyAddedAdapter = DashboardPosterAdapter(
            items = emptyList(),
            onReachEnd = { binding.viewDashboard.btnSeeAllRecentlyAdded.requestFocus() }
        ) { model ->
            if (model is DashboardPosterModel.RegularStream) {
                openDetails(if (model.stream.streamType == "series") "series" else "movie", model.stream)
            }
        }
        binding.viewDashboard.recyclerRecentlyAdded.adapter = recentlyAddedAdapter

        // Boutons "Voir tout >" : Clics et Navigation D-Pad Télécommande
        val seeAllButtons = listOf(
            Triple(binding.viewDashboard.btnSeeAllContinue, binding.viewDashboard.recyclerContinueWatching, "favorites"),
            Triple(binding.viewDashboard.btnSeeAllNewEpisodes, binding.viewDashboard.recyclerNewEpisodes, "series"),
            Triple(binding.viewDashboard.btnSeeAllFavs, binding.viewDashboard.recyclerFavsVodSeries, "favorites"),
            Triple(binding.viewDashboard.btnSeeAllRecentlyAdded, binding.viewDashboard.recyclerRecentlyAdded, "vod")
        )
        seeAllButtons.forEach { (btn, recycler, section) ->
            btn.setOnClickListener { selectSection(section) }
            btn.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            recycler.requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            recycler.requestFocus()
                            true
                        }
                        else -> false
                    }
                } else false
            }
        }

        binding.viewDashboard.btnHeroResume.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                binding.viewDashboard.scrollDashboard.smoothScrollTo(0, 0)
            }
        }

        // --- Vue Favoris Globaux (Films, Séries, TV en direct avec grille cinéma 8 colonnes harmonisée) ---
        binding.viewFavorites.recyclerFavoritesGrid.layoutManager = GridLayoutManager(this, 8)

        favoriteGridAdapter = FavoriteGridAdapter(
            items = emptyList(),
            newEpisodeSeriesIds = PreferencesManager.getNewEpisodesSeriesIds(),
            onItemClick = { item ->
                if (item.streamType == "live") {
                    WatchHistoryManager.addWatched(item)
                    val fullList = if (IptvRepository.liveStreams.isNotEmpty()) IptvRepository.liveStreams else listOf(item)
                    val idx = fullList.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
                    openPlayer(item, idx, fullList)
                } else {
                    openDetails(if (item.streamType == "series") "series" else "movie", item)
                }
            },
            onItemLongClick = { item ->
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.fav_dialog_remove_title))
                    .setMessage(getString(R.string.fav_dialog_remove_message, item.name))
                    .setPositiveButton(getString(R.string.btn_remove)) { _, _ ->
                        if (favScopeAll) {
                            PreferencesManager.removeFavoritesBatchFromAll(listOf(item.id))
                        } else {
                            PreferencesManager.setFavorite(item.id, false)
                        }
                        item.isFavorite = false
                        Toast.makeText(this, getString(R.string.fav_toast_removed, item.name), Toast.LENGTH_SHORT).show()
                        refreshFavoritesView()
                        refreshDashboard()
                    }
                    .setNegativeButton(getString(R.string.btn_cancel), null)
                    .show()
            }
        )
        binding.viewFavorites.recyclerFavoritesGrid.adapter = favoriteGridAdapter

        // Filtres Médias : Films, Séries, TV en direct
        binding.viewFavorites.btnFavMovies.setOnClickListener {
            favActiveType = "movie"
            refreshFavoritesView()
        }
        binding.viewFavorites.btnFavSeries.setOnClickListener {
            favActiveType = "series"
            refreshFavoritesView()
        }
        binding.viewFavorites.btnFavLive.setOnClickListener {
            favActiveType = "live"
            refreshFavoritesView()
        }

        // Navigation D-Pad Télécommande depuis la ligne supérieure des filtres
        val topFavControls = listOf(
            binding.viewFavorites.btnFavMovies,
            binding.viewFavorites.btnFavSeries,
            binding.viewFavorites.btnFavLive
        )
        topFavControls.forEach { view ->
            view.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (favoriteGridAdapter.itemCount > 0) {
                                focusFirstItemInRecycler(binding.viewFavorites.recyclerFavoritesGrid)
                                true
                            } else true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (view.id == binding.viewFavorites.btnFavMovies.id) {
                                focusSelectedNavAction()
                                true
                            } else false
                        }
                        else -> false
                    }
                } else false
            }
        }

        // --- Vue Historique ---
        binding.viewHistory.recyclerHistoryList.layoutManager = LinearLayoutManager(this)
        historyAdapter = ChannelAdapter(emptyList(), onChannelClick = { ch, idx ->
            openPlayer(ch, idx, WatchHistoryManager.getHistory())
        })
        binding.viewHistory.recyclerHistoryList.adapter = historyAdapter

        // --- Vue Téléchargements Hors Connexion ---
        setupDownloadsView()
    }

    private fun setupDownloadsView() {
        binding.viewDownloads.recyclerOngoingDownloads.layoutManager = LinearLayoutManager(this)
        ongoingDownloadAdapter = OngoingDownloadAdapter(
            items = emptyList(),
            onPauseResumeClick = { item ->
                if (item.streamType == "live") {
                    Toast.makeText(this, "Un enregistrement en direct ne peut pas être mis en pause (cliquez sur Arrêter).", Toast.LENGTH_SHORT).show()
                } else if (item.status == com.iptvhub.tv.data.model.DownloadStatus.DOWNLOADING) {
                    DownloadManager.pauseDownload(item.id)
                } else {
                    DownloadManager.resumeDownload(item.id)
                }
            },
            onCancelClick = { item ->
                val isLive = item.streamType == "live"
                val dialogTitle = if (isLive) "Arrêter l'enregistrement" else getString(R.string.dialog_confirm_delete_download_title)
                val dialogMsg = if (isLive) {
                    "Voulez-vous arrêter et annuler l'enregistrement en direct « ${item.title} » ?"
                } else {
                    getString(R.string.dialog_confirm_delete_download_msg, item.title)
                }
                val posBtnText = if (isLive) "Arrêter" else getString(R.string.btn_delete_download)

                AlertDialog.Builder(this)
                    .setTitle(dialogTitle)
                    .setMessage(dialogMsg)
                    .setPositiveButton(posBtnText) { _, _ ->
                        if (isLive) {
                            com.iptvhub.tv.service.LiveRecordingService.stopRecording(this, item.id)
                        }
                        DownloadManager.cancelDownload(item.id)
                        Toast.makeText(this, if (isLive) "Enregistrement arrêté." else getString(R.string.toast_download_deleted, item.title), Toast.LENGTH_SHORT).show()
                        refreshDownloadsView()
                    }
                    .setNegativeButton(getString(R.string.btn_cancel_download), null)
                    .show()
            }
        )
        binding.viewDownloads.recyclerOngoingDownloads.adapter = ongoingDownloadAdapter

        binding.viewDownloads.recyclerCompletedDownloads.layoutManager = GridLayoutManager(this, 6)
        completedDownloadAdapter = CompletedDownloadAdapter(
            items = emptyList(),
            onItemClick = { item ->
                playDownloadedItem(item)
            },
            onDeleteClick = { item ->
                confirmDeleteDownload(item)
            }
        )
        binding.viewDownloads.recyclerCompletedDownloads.adapter = completedDownloadAdapter
    }

    private fun refreshDownloadsView() {
        val ongoing = DownloadManager.getOngoingDownloads()
        val completed = DownloadManager.getCompletedDownloads()

        ongoingDownloadAdapter.updateItems(ongoing)
        completedDownloadAdapter.updateItems(completed)

        val hasOngoing = ongoing.isNotEmpty()
        val hasCompleted = completed.isNotEmpty()

        binding.viewDownloads.layoutOngoingSection.visibility = if (hasOngoing) View.VISIBLE else View.GONE
        binding.viewDownloads.txtOngoingHeader.text = getString(R.string.downloads_section_ongoing, ongoing.size)

        binding.viewDownloads.layoutCompletedSection.visibility = if (hasCompleted) View.VISIBLE else View.GONE
        binding.viewDownloads.txtCompletedHeader.text = getString(R.string.downloads_section_completed, completed.size)

        binding.viewDownloads.layoutEmptyDownloads.visibility = if (!hasOngoing && !hasCompleted) View.VISIBLE else View.GONE

        val stats = DownloadManager.getDiskStats()
        binding.viewDownloads.txtStorageFree.text = stats.getFormattedAvailable()
        binding.viewDownloads.txtStorageUsed.text = stats.getFormattedOccupied()
    }

    private fun playDownloadedItem(item: DownloadItem) {
        val file = java.io.File(item.localFilePath)
        if (!file.exists()) {
            Toast.makeText(this, "Fichier introuvable sur le disque", Toast.LENGTH_SHORT).show()
            return
        }
        val targetType = if (item.streamType == "live") "recording" else item.streamType
        val streamItem = StreamItem(
            id = item.streamId,
            name = if (item.subTitle.isNotBlank()) "${item.title} - ${item.subTitle}" else item.title,
            streamIcon = item.posterUrl,
            streamType = targetType,
            streamUrl = android.net.Uri.fromFile(file).toString()
        )
        openPlayer(streamItem, 0, listOf(streamItem))
    }

    private fun confirmDeleteDownload(item: DownloadItem) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.dialog_confirm_delete_download_title))
            .setMessage(getString(R.string.dialog_confirm_delete_download_msg, item.title))
            .setPositiveButton(getString(R.string.btn_delete_download)) { _, _ ->
                DownloadManager.deleteDownload(item.id)
                Toast.makeText(this, getString(R.string.toast_download_deleted, item.title), Toast.LENGTH_SHORT).show()
                refreshDownloadsView()
            }
            .setNegativeButton(getString(R.string.btn_cancel_download), null)
            .show()
    }

    // ==================== 4. RECHERCHE GLOBALE ====================
    private fun setupSearch() {
        // Carrousel Films (mode "Tout")
        binding.viewSearch.recyclerSearchMovies.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        searchMoviesCarouselAdapter = SearchCarouselAdapter(emptyList()) { item ->
            openDetails("movie", item)
        }
        binding.viewSearch.recyclerSearchMovies.adapter = searchMoviesCarouselAdapter

        // Carrousel Séries (mode "Tout")
        binding.viewSearch.recyclerSearchSeries.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        searchSeriesCarouselAdapter = SearchCarouselAdapter(emptyList()) { item ->
            openDetails("series", item)
        }
        binding.viewSearch.recyclerSearchSeries.adapter = searchSeriesCarouselAdapter

        // Grille Films (mode "Films")
        searchVodAdapter = VodAdapter(emptyList()) { item ->
            openDetails("movie", item)
        }

        // Grille Séries (mode "Séries")
        searchSeriesGridAdapter = SeriesAdapter(emptyList()) { item ->
            openDetails("series", item)
        }

        // 3 Filtres TV : Tout, Films, Séries
        val filterButtons = listOf(
            binding.viewSearch.filterAll to "ALL",
            binding.viewSearch.filterVod to "VOD",
            binding.viewSearch.filterSeries to "SERIES"
        )
        filterButtons.forEach { (btn, mode) ->
            btn.setOnClickListener {
                currentSearchFilter = mode
                filterButtons.forEach { (b, _) -> b.isSelected = false }
                btn.isSelected = true
                executeGlobalSearch(binding.viewSearch.inputSearchGlobal.text.toString())
            }
        }
        binding.viewSearch.filterAll.isSelected = true

        com.iptvhub.tv.util.TvSearchHelper.setupTvSearchField(
            editText = binding.viewSearch.inputSearchGlobal,
            customKeyHandler = { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (binding.viewSearch.btnSearchClear.visibility == View.VISIBLE) {
                                binding.viewSearch.btnSearchClear.requestFocus()
                            } else {
                                binding.viewSearch.filterAll.requestFocus()
                            }
                            return@setupTvSearchField true
                        }
                    }
                }
                false
            },
            onSearchAction = { query ->
                executeGlobalSearch(query, immediate = true)
            }
        )

        binding.viewSearch.inputSearchGlobal.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString().orEmpty()
                binding.viewSearch.btnSearchClear.visibility = if (query.isNotBlank()) View.VISIBLE else View.GONE
                executeGlobalSearch(query)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.viewSearch.btnSearchClear.setOnClickListener {
            binding.viewSearch.inputSearchGlobal.text?.clear()
            binding.viewSearch.inputSearchGlobal.requestFocus()
        }

        binding.viewSearch.btnSearchClear.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        binding.viewSearch.inputSearchGlobal.text?.clear()
                        binding.viewSearch.inputSearchGlobal.requestFocus()
                        return@setOnKeyListener true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        binding.viewSearch.inputSearchGlobal.requestFocus()
                        return@setOnKeyListener true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        binding.viewSearch.filterAll.requestFocus()
                        return@setOnKeyListener true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        val firstResult = binding.viewSearch.recyclerSearchMovies.findViewHolderForAdapterPosition(0)?.itemView
                            ?: binding.viewSearch.recyclerSearchSeries.findViewHolderForAdapterPosition(0)?.itemView
                        if (firstResult != null) {
                            firstResult.requestFocus()
                            return@setOnKeyListener true
                        }
                    }
                }
            }
            false
        }

        binding.viewSearch.filterAll.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (binding.viewSearch.btnSearchClear.visibility == View.VISIBLE) {
                    binding.viewSearch.btnSearchClear.requestFocus()
                    return@setOnKeyListener true
                } else {
                    binding.viewSearch.inputSearchGlobal.requestFocus()
                    return@setOnKeyListener true
                }
            }
            false
        }

        // --- 8. Guide TV (EPG) ---
        epgViewController = EpgViewController(
            activity = this,
            binding = binding.viewEpg,
            onPlayChannel = { channel ->
                WatchHistoryManager.addWatched(channel)
                val fullList = if (IptvRepository.liveStreams.isNotEmpty()) IptvRepository.liveStreams else listOf(channel)
                val idx = fullList.indexOfFirst { it.id == channel.id }.coerceAtLeast(0)
                openPlayer(channel, idx, fullList)
            }
        )
        epgViewController.init()

        // --- 9. TV Replay (Rattrapage) ---
        replayViewController = ReplayViewController(
            activity = this,
            binding = binding.viewReplay,
            onPlayReplay = { channel, program, timeshiftUrl, durationSec ->
                openReplayPlayer(channel, program, timeshiftUrl, durationSec)
            }
        )
        replayViewController.init()
    }

    private fun openReplayPlayer(channel: StreamItem, program: EpgProgram, timeshiftUrl: String, durationSec: Long) {
        StreamConnectionManager.checkPlaybackConflict(this, null) {
            val intent = Intent(this, PlayerActivity::class.java).apply {
                putExtra("STREAM_URL", timeshiftUrl)
                putExtra("STREAM_NAME", "${program.title} · ${channel.name}")
                putExtra("STREAM_ICON", program.iconUrl ?: channel.streamIcon)
                putExtra("STREAM_TYPE", "replay")
                putExtra("STREAM_ID", channel.id)
                putExtra("CHANNEL_INDEX", 0)
            }
            PlayerActivity.currentPlaylist = listOf(channel)
            startActivity(intent)
        }
    }

    private fun executeGlobalSearch(query: String, immediate: Boolean = false) {
        val q = query.trim()
        globalSearchJob?.cancel()
        if (q.isBlank()) {
            binding.viewSearch.searchEmptyState.visibility = View.VISIBLE
            binding.viewSearch.txtSearchPrompt.text = getString(R.string.search_empty_prompt)
            binding.viewSearch.scrollSearchCarousels.visibility = View.GONE
            binding.viewSearch.recyclerSearchGrid.visibility = View.GONE
            binding.viewSearch.txtSearchResultsCount.visibility = View.GONE
            return
        }

        val cachedVod = IptvRepository.searchVodCached(q)
        val cachedSeries = IptvRepository.searchSeriesCached(q)
        val needServerSearch = q.length >= 2 && (IptvRepository.rawVodStreams.isEmpty() || IptvRepository.rawSeriesList.isEmpty())

        renderGlobalSearchResults(q, cachedVod, cachedSeries, isSearchingServer = needServerSearch && cachedVod.isEmpty() && cachedSeries.isEmpty())

        if (needServerSearch) {
            globalSearchJob = lifecycleScope.launch {
                if (!immediate) delay(350)
                val vodDeferred = async { IptvRepository.searchVodGlobal(q) }
                val seriesDeferred = async { IptvRepository.searchSeriesGlobal(q) }
                val serverVod = vodDeferred.await()
                val serverSeries = seriesDeferred.await()
                if (binding.viewSearch.inputSearchGlobal.text?.toString()?.trim() == q) {
                    val mergedVod = (serverVod + cachedVod).distinctBy { it.id }
                    val mergedSeries = (serverSeries + cachedSeries).distinctBy { it.id }
                    renderGlobalSearchResults(q, mergedVod, mergedSeries, isSearchingServer = false)
                }
            }
        }
    }

    private fun renderGlobalSearchResults(
        q: String,
        matchedVod: List<StreamItem>,
        matchedSeries: List<StreamItem>,
        isSearchingServer: Boolean
    ) {
        val totalMatches = when (currentSearchFilter) {
            "VOD" -> matchedVod.size
            "SERIES" -> matchedSeries.size
            else -> matchedVod.size + matchedSeries.size
        }

        if (totalMatches == 0) {
            binding.viewSearch.searchEmptyState.visibility = View.VISIBLE
            binding.viewSearch.txtSearchPrompt.text = if (isSearchingServer) {
                "Recherche sur le serveur..."
            } else {
                getString(R.string.search_no_results_for, q)
            }
            binding.viewSearch.txtSearchResultsCount.visibility = View.GONE
            binding.viewSearch.scrollSearchCarousels.visibility = View.GONE
            binding.viewSearch.recyclerSearchGrid.visibility = View.GONE
            return
        }

        binding.viewSearch.searchEmptyState.visibility = View.GONE
        binding.viewSearch.txtSearchResultsCount.visibility = View.VISIBLE
        binding.viewSearch.txtSearchResultsCount.text = getString(R.string.search_results_found, totalMatches)

        when (currentSearchFilter) {
            "ALL" -> {
                // Mode "Tout" : Deux carrousels horizontaux superposés avec scroll vertical
                binding.viewSearch.recyclerSearchGrid.visibility = View.GONE
                binding.viewSearch.scrollSearchCarousels.visibility = View.VISIBLE

                // Carrousel Films
                if (matchedVod.isNotEmpty()) {
                    binding.viewSearch.sectionSearchMovies.visibility = View.VISIBLE
                    binding.viewSearch.txtSearchMoviesCount.text = matchedVod.size.toString()
                    searchMoviesCarouselAdapter.updateData(matchedVod)
                } else {
                    binding.viewSearch.sectionSearchMovies.visibility = View.GONE
                }

                // Carrousel Séries
                if (matchedSeries.isNotEmpty()) {
                    binding.viewSearch.sectionSearchSeries.visibility = View.VISIBLE
                    binding.viewSearch.txtSearchSeriesCount.text = matchedSeries.size.toString()
                    searchSeriesCarouselAdapter.updateData(matchedSeries)
                } else {
                    binding.viewSearch.sectionSearchSeries.visibility = View.GONE
                }
            }
            "VOD" -> {
                // Mode "Films" : Grille complète des films (7 colonnes)
                binding.viewSearch.scrollSearchCarousels.visibility = View.GONE
                binding.viewSearch.recyclerSearchGrid.visibility = View.VISIBLE
                binding.viewSearch.recyclerSearchGrid.layoutManager = GridLayoutManager(this, 7)
                binding.viewSearch.recyclerSearchGrid.adapter = searchVodAdapter
                searchVodAdapter.updateData(matchedVod)
            }
            "SERIES" -> {
                // Mode "Séries" : Grille complète des séries (7 colonnes)
                binding.viewSearch.scrollSearchCarousels.visibility = View.GONE
                binding.viewSearch.recyclerSearchGrid.visibility = View.VISIBLE
                binding.viewSearch.recyclerSearchGrid.layoutManager = GridLayoutManager(this, 7)
                binding.viewSearch.recyclerSearchGrid.adapter = searchSeriesGridAdapter
                searchSeriesGridAdapter.updateData(matchedSeries)
            }
        }
    }

    // ==================== 5. CHARGEMENT ASYNCHRONE DES DONNÉES ====================
    private fun loadData(forceRefresh: Boolean = false) {
        val server = PreferencesManager.getServerUrl().trim()
        val user = PreferencesManager.getUsername().trim()
        if (server.isBlank() || user.isBlank()) {
            return
        }

        val client = IptvRepository.getOrInitClient()

        lifecycleScope.launch {
            val liveJob = launch(Dispatchers.IO) {
                try {
                    if (forceRefresh || IptvRepository.rawLiveCategories.isEmpty()) {
                        IptvRepository.setLiveCategoriesRaw(client.getLiveCategories())
                    }
                } catch (e: Exception) {
                    android.util.Log.e("MainActivity", "Erreur chargement catégories Direct", e)
                }
            }

            val vodJob = launch(Dispatchers.IO) {
                try {
                    if (forceRefresh || IptvRepository.rawVodCategories.isEmpty()) {
                        IptvRepository.setVodCategoriesRaw(client.getVodCategories())
                    }
                } catch (e: Exception) {
                    android.util.Log.e("MainActivity", "Erreur chargement catégories VOD", e)
                }
            }

            val seriesJob = launch(Dispatchers.IO) {
                try {
                    if (forceRefresh || IptvRepository.rawSeriesCategories.isEmpty()) {
                        IptvRepository.setSeriesCategoriesRaw(client.getSeriesCategories())
                    }
                } catch (e: Exception) {
                    android.util.Log.e("MainActivity", "Erreur chargement catégories Séries", e)
                }
            }

            listOf(liveJob, vodJob, seriesJob).joinAll()

            // Initialisation des horodatages de synchronisation si premier chargement
            if (PreferencesManager.getLastSyncTime("live") == 0L) {
                PreferencesManager.setLastSyncTime("live")
            }
            if (PreferencesManager.getLastSyncTime("vod") == 0L) {
                PreferencesManager.setLastSyncTime("vod")
            }
            if (PreferencesManager.getLastSyncTime("series") == 0L) {
                PreferencesManager.setLastSyncTime("series")
            }
            if (PreferencesManager.getLastSyncTime("epg") == 0L) {
                PreferencesManager.setLastSyncTime("epg")
            }

            // Mise à jour des compteurs du profil actif
            val activeProfile = PreferencesManager.getActiveProfile()
            if (activeProfile != null) {
                var pChanged = false
                val liveSize = IptvRepository.liveCategories.size
                val vodSize = IptvRepository.vodCategories.size
                val seriesSize = IptvRepository.seriesCategories.size
                if (liveSize > 0 && activeProfile.liveCount != liveSize) {
                    activeProfile.liveCount = liveSize
                    pChanged = true
                }
                if (vodSize > 0 && activeProfile.movieCount != vodSize) {
                    activeProfile.movieCount = vodSize
                    pChanged = true
                }
                if (seriesSize > 0 && activeProfile.seriesCount != seriesSize) {
                    activeProfile.seriesCount = seriesSize
                    pChanged = true
                }
                if (pChanged) {
                    PreferencesManager.saveOrUpdateProfile(activeProfile)
                }
            }

            refreshAllData()
        }
    }

    private fun setupAutoSync() {
        // Ticker d'arrière-plan toutes les 15 minutes pendant l'exécution (ne duplique pas le chargement initial)
        AutoSyncManager.startBackgroundWatcher(lifecycleScope, checkIntervalMinutes = 15) { updatedTypes ->
            if (updatedTypes.isNotEmpty() && !isFinishing && !isDestroyed) {
                refreshAllData()
            }
        }
    }

    private fun filterLiveByCategory(catId: String) {
        liveLoadJob?.cancel()
        liveLoadJob = lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                IptvRepository.getLiveStreamsForCategory(catId)
            }
            if (!isActive) return@launch
            currentLiveList = items
            liveChannelAdapter.updateData(currentLiveList)
            binding.viewLive.txtLiveEmpty.visibility = if (currentLiveList.isEmpty()) View.VISIBLE else View.GONE
            binding.viewLive.txtSelectedCategoryTitle.text = getString(R.string.channels_count, currentLiveList.size)
        }
    }

    private fun filterVodByCategory(catId: String) {
        vodLoadJob?.cancel()
        vodLoadJob = lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                IptvRepository.getVodStreamsForCategory(catId)
            }
            if (!isActive) return@launch
            currentVodList = items
            vodAdapter.updateData(currentVodList)
            binding.viewVod.txtVodEmpty.visibility = if (currentVodList.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun filterSeriesByCategory(catId: String) {
        seriesLoadJob?.cancel()
        seriesLoadJob = lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                IptvRepository.getSeriesForCategory(catId)
            }
            if (!isActive) return@launch
            currentSeriesList = items
            seriesAdapter.updateData(currentSeriesList)
            binding.viewSeries.txtSeriesEmpty.visibility = if (currentSeriesList.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun refreshAllData() {
        if (isFinishing || isDestroyed) return

        // 1. Mettre à jour les catégories et chaînes Live
        val liveCats = mutableListOf<Category>()
        val customLists = PreferencesManager.getCustomListsForProfile()
        customLists.forEach { cl ->
            liveCats.add(
                Category(
                    id = "CUSTOM_${cl.id}",
                    name = cl.name,
                    type = "live",
                    count = cl.items.size,
                    isCustomList = true,
                    customListId = cl.id
                )
            )
        }

        liveCats.addAll(IptvRepository.liveCategories)
        liveCatAdapter.updateData(liveCats)
        val defaultLiveCat = liveCatAdapter.getSelectedCategoryId() ?: liveCats.firstOrNull()?.id ?: ""
        filterLiveByCategory(defaultLiveCat)

        // 2. Mettre à jour VOD
        val vodCats = mutableListOf<Category>()
        vodCats.addAll(IptvRepository.vodCategories)
        vodCatAdapter.updateData(vodCats)
        val defaultVodCat = vodCatAdapter.getSelectedCategoryId() ?: vodCats.firstOrNull()?.id ?: ""
        filterVodByCategory(defaultVodCat)

        // 3. Mettre à jour Séries
        val seriesCats = mutableListOf<Category>()
        seriesCats.addAll(IptvRepository.seriesCategories)
        seriesCatAdapter.updateData(seriesCats)
        val defaultSeriesCat = seriesCatAdapter.getSelectedCategoryId() ?: seriesCats.firstOrNull()?.id ?: ""
        filterSeriesByCategory(defaultSeriesCat)

        // 4. Mettre à jour Favoris & Historique
        refreshFavoritesAndHistory()

        // 5. Mettre à jour le Tableau de Bord
        refreshDashboard()

        lastObservedDataVersion = IptvRepository.dataVersion
    }

    private fun refreshFavoritesAndHistory() {
        IptvRepository.refreshFavoritesFlags()
        refreshFavoritesView()

        val hist = WatchHistoryManager.getHistory()
        historyAdapter.updateData(hist)
        binding.viewHistory.txtHistoryEmpty.visibility = if (hist.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun refreshFavoritesView() {
        val favIds = if (favScopeAll) {
            PreferencesManager.getAllFavoritesIds()
        } else {
            PreferencesManager.getFavoriteIds()
        }

        val allFavItems = PreferencesManager.getFavoriteItems()

        if (favIds.isEmpty() && allFavItems.isEmpty()) {
            binding.viewFavorites.txtFavsTotalCount.text = "0"
            binding.viewFavorites.btnFavMovies.text = getString(R.string.movies_count, 0)
            binding.viewFavorites.btnFavSeries.text = getString(R.string.series_count, 0)
            binding.viewFavorites.btnFavLive.text = getString(R.string.live_tv_count, 0)
            binding.viewFavorites.btnFavMovies.isSelected = (favActiveType == "movie")
            binding.viewFavorites.btnFavSeries.isSelected = (favActiveType == "series")
            binding.viewFavorites.btnFavLive.isSelected = (favActiveType == "live")
            favoriteGridAdapter.updateData(emptyList(), emptySet())
            binding.viewFavorites.recyclerFavoritesGrid.visibility = View.GONE
            binding.viewFavorites.layoutEmptyFavorites.visibility = View.VISIBLE
            val typeName = when (favActiveType) {
                "series" -> getString(R.string.fav_series)
                "live" -> getString(R.string.fav_live)
                else -> getString(R.string.fav_movies)
            }
            binding.viewFavorites.txtFavsEmptyMessage.text = getString(R.string.no_favorites_in_section, typeName)
            return
        }

        val savedIds = allFavItems.map { it.id }.toSet()
        val missingIds = favIds - savedIds

        val favMovies = (allFavItems.filter { it.streamType == "movie" || it.streamType == "vod" } +
            if (missingIds.isNotEmpty()) IptvRepository.getAllCachedVod().filter { missingIds.contains(it.id) } else emptyList()
        ).distinctBy { it.id }
        val favSeries = (allFavItems.filter { it.streamType == "series" } +
            if (missingIds.isNotEmpty()) IptvRepository.getAllCachedSeries().filter { missingIds.contains(it.id) } else emptyList()
        ).distinctBy { it.id }
        val favLive = (allFavItems.filter { it.streamType == "live" } +
            if (missingIds.isNotEmpty()) IptvRepository.getAllCachedLive().filter { missingIds.contains(it.id) } else emptyList()
        ).distinctBy { it.id }

        val totalCount = favMovies.size + favSeries.size + favLive.size
        binding.viewFavorites.txtFavsTotalCount.text = totalCount.toString()

        binding.viewFavorites.btnFavMovies.text = getString(R.string.movies_count, favMovies.size)
        binding.viewFavorites.btnFavSeries.text = getString(R.string.series_count, favSeries.size)
        binding.viewFavorites.btnFavLive.text = getString(R.string.live_tv_count, favLive.size)

        binding.viewFavorites.btnFavMovies.isSelected = (favActiveType == "movie")
        binding.viewFavorites.btnFavSeries.isSelected = (favActiveType == "series")
        binding.viewFavorites.btnFavLive.isSelected = (favActiveType == "live")

        val activeList = when (favActiveType) {
            "series" -> favSeries
            "live" -> favLive
            else -> favMovies
        }

        val newEpIds = PreferencesManager.getNewEpisodesSeriesIds()
        favoriteGridAdapter.updateData(activeList, newEpIds)

        val isEmpty = activeList.isEmpty()
        binding.viewFavorites.recyclerFavoritesGrid.visibility = if (isEmpty) View.GONE else View.VISIBLE
        binding.viewFavorites.layoutEmptyFavorites.visibility = if (isEmpty) View.VISIBLE else View.GONE

        if (isEmpty) {
            val typeName = when (favActiveType) {
                "series" -> getString(R.string.fav_series)
                "live" -> getString(R.string.fav_live)
                else -> getString(R.string.fav_movies)
            }
            binding.viewFavorites.txtFavsEmptyMessage.text = getString(R.string.no_favorites_in_section, typeName)
        }
    }

    private fun refreshDashboard() {
        if (isFinishing || isDestroyed) return

        lifecycleScope.launch(Dispatchers.Default) {
            val rawContinueList = PlaybackProgressManager.getContinueWatching()

            // Pré-indexation rapide pour éviter les recherches O(N) coûteuses
            val seriesById = IptvRepository.seriesList.associateBy { it.id }
            val seriesByName = IptvRepository.seriesList.associateBy { it.name.lowercase().trim() }
            val vodById = IptvRepository.vodStreams.associateBy { it.id }
            val vodByUrl = IptvRepository.vodStreams.filter { it.streamUrl.isNotBlank() }.associateBy { it.streamUrl.lowercase() }
            val vodByName = IptvRepository.vodStreams.associateBy { it.name.lowercase().trim() }

            val continueList = rawContinueList.map { item ->
                val isSeries = item.isSeries
                var poster = item.posterUrl
                var surl = item.streamUrl
                var sid = item.streamId
                var sSeries = item.seriesName
                var sEp = item.episodeText
                var stype = if (isSeries) "series" else item.streamType
                var sSeriesId: String? = item.seriesId

                if (isSeries) {
                    if (sSeries.isNullOrBlank()) {
                        val split = item.streamName.split(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}""", RegexOption.IGNORE_CASE))
                        sSeries = if (split.isNotEmpty() && split[0].isNotBlank()) split[0].trim() else item.streamName
                    }

                    if (sEp.isNullOrBlank()) {
                        val epMatch = Regex("""\bS(\d{1,2})[\s\.:-]*E(\d{1,2})\b""", RegexOption.IGNORE_CASE).find(item.streamName)
                        if (epMatch != null) {
                            val sNum = epMatch.groupValues[1].toIntOrNull() ?: 1
                            val eNum = epMatch.groupValues[2].toIntOrNull() ?: 1
                            sEp = if (item.isCompleted) "S%02d:E%02d".format(sNum, eNum + 1) else "S%02d:E%02d".format(sNum, eNum)
                        }
                    }

                    val searchName = (sSeries ?: item.streamName).lowercase().trim()
                    var matchedSeries = if (!item.seriesId.isNullOrBlank()) seriesById[item.seriesId] else null
                    if (matchedSeries == null && sid.isNotBlank()) {
                        matchedSeries = seriesById[sid]
                    }
                    if (matchedSeries == null) {
                        matchedSeries = seriesByName[searchName]
                    }
                    if (matchedSeries == null) {
                        val cleanSearch = searchName
                            .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
                            .replace(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}.*""", RegexOption.IGNORE_CASE), "")
                            .replace(Regex("""\s*\(\d{4}\)"""), "")
                            .trim()

                        matchedSeries = IptvRepository.seriesList.firstOrNull {
                            val cleanIt = it.name.lowercase()
                                .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
                                .replace(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}.*""", RegexOption.IGNORE_CASE), "")
                                .replace(Regex("""\s*\(\d{4}\)"""), "")
                                .trim()
                            cleanIt == cleanSearch
                        }
                    }

                    if (matchedSeries != null) {
                        if (!matchedSeries.streamIcon.isNullOrBlank()) {
                            poster = matchedSeries.streamIcon
                            if (item.posterUrl != poster) {
                                PlaybackProgressManager.updateSeriesPoster(matchedSeries.id, matchedSeries.name, poster!!)
                            }
                        }
                        sid = matchedSeries.id
                        sSeriesId = matchedSeries.id
                        sSeries = matchedSeries.name
                        if (item.seriesId != matchedSeries.id) {
                            PlaybackProgressManager.updateSeriesId(matchedSeries.name, matchedSeries.id)
                        }
                    }
                } else {
                    if (poster.isNullOrBlank() || surl.isBlank()) {
                        var matchedVod = if (sid.isNotBlank()) vodById[sid] else null
                        if (matchedVod == null && surl.isNotBlank()) {
                            matchedVod = vodByUrl[surl.lowercase()]
                        }
                        if (matchedVod == null && item.streamName.isNotBlank()) {
                            matchedVod = vodByName[item.streamName.lowercase().trim()]
                        }
                        if (matchedVod != null) {
                            if (poster.isNullOrBlank()) poster = matchedVod.streamIcon
                            if (surl.isBlank()) surl = matchedVod.streamUrl
                            if (sid.isBlank()) sid = matchedVod.id
                            stype = "movie"
                        }
                    }
                }

                item.copy(
                    streamId = sid,
                    streamType = stype,
                    streamUrl = surl,
                    posterUrl = poster,
                    seriesName = sSeries,
                    episodeText = sEp,
                    seriesId = if (isSeries) (sSeriesId ?: sid) else null
                )
            }

            val continueModels = continueList.map { DashboardPosterModel.ProgressMedia(it) }

            // Nouveaux épisodes
            val allProgress = PlaybackProgressManager.getAllProgress()
            val newEpSeries = IptvRepository.getActiveNewEpisodesSeries().filter { s ->
                val cleanSName = s.name.lowercase()
                    .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
                    .replace(Regex("""\s*\(\d{4}\)"""), "")
                    .trim()
                val seriesProg = allProgress.filter { p ->
                    val pTitle = (p.seriesName ?: p.streamName).lowercase()
                        .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
                        .replace(Regex("""\s*\(\d{4}\)"""), "")
                        .trim()
                    p.streamId == s.id || pTitle == cleanSName
                }
                val maxEpNum = seriesProg.mapNotNull { p ->
                    val epMatch = Regex("""\bE(\d{1,3})\b""", RegexOption.IGNORE_CASE).find(p.episodeText ?: p.streamName)
                    epMatch?.groupValues?.get(1)?.toIntOrNull()
                }.maxOrNull() ?: 0

                val isDismissed = (cleanSName.contains("lanterns") && maxEpNum >= 6) ||
                        (s.id == "21132" && maxEpNum > 0)
                if (isDismissed) {
                    PreferencesManager.markSeriesNewEpisodesDismissed(s.id)
                    PreferencesManager.markSeriesNewEpisodesDismissed(s.name)
                    false
                } else {
                    true
                }
            }
            val newEpModels = newEpSeries.map {
                DashboardPosterModel.RegularStream(
                    stream = it,
                    subtitleInfo = "Nouveaux épisodes",
                    hasNewEpisodes = true
                )
            }

            // Favoris & Récemment ajoutés
            val favVodSeries = IptvRepository.getFavoriteVodAndSeries()
            val favModels = favVodSeries.map { DashboardPosterModel.RegularStream(it) }

            val recentAdded = IptvRepository.getRecentlyAdded(20)
            val addedModels = recentAdded.map { DashboardPosterModel.RegularStream(it) }

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext

                // 1. Bannière Hero
                if (continueList.isNotEmpty()) {
                    val hero = continueList.first()
                    binding.viewDashboard.cardHeroBanner.visibility = View.VISIBLE
                    binding.viewDashboard.txtHeroHeader.text = getString(R.string.dashboard_hero_watching)
                    val heroTitle = hero.seriesName ?: hero.streamName
                    binding.viewDashboard.txtHeroTitle.text = heroTitle
                    val typeStr = if (hero.streamType == "series") getString(R.string.label_series) else getString(R.string.label_movie)
                    val plName = PreferencesManager.getActiveProfile()?.name ?: "IPTV Hub"
                    binding.viewDashboard.txtHeroMeta.text = "$plName · $typeStr"

                    val nameUpper = heroTitle.uppercase()
                    val qTag = when {
                        nameUpper.contains("4K") || nameUpper.contains("UHD") -> "4K"
                        nameUpper.contains("VFF") -> "VFF"
                        nameUpper.contains("VFQ") -> "VFQ"
                        nameUpper.contains("MULTI") -> "MULTI"
                        nameUpper.contains("FHD") -> "FHD"
                        else -> ""
                    }
                    if (qTag.isNotEmpty()) {
                        binding.viewDashboard.badgeHeroQuality.text = qTag
                        binding.viewDashboard.badgeHeroQuality.visibility = View.VISIBLE
                    } else {
                        binding.viewDashboard.badgeHeroQuality.visibility = View.GONE
                    }

                    if (hero.isSeries && hero.isCompleted) {
                        val epTxt = if (!hero.episodeText.isNullOrBlank()) "${hero.episodeText} · " else ""
                        binding.viewDashboard.txtHeroStatus.text = "$epTxt${getString(R.string.txt_next_episode_available)}"
                        binding.viewDashboard.progressHero.visibility = View.GONE
                        binding.viewDashboard.btnHeroResume.text = getString(R.string.btn_view_series_details)
                        binding.viewDashboard.btnHeroResume.setOnClickListener {
                            openDetailsFromProgress(hero)
                        }
                    } else {
                        val remMin = (hero.remainingSeconds / 60).coerceAtLeast(1)
                        val epInfo = if (!hero.episodeText.isNullOrBlank()) "${hero.episodeText} · " else ""
                        binding.viewDashboard.txtHeroStatus.text = "$epInfo${getString(R.string.txt_remaining_watched, remMin, hero.percentage)}"
                        binding.viewDashboard.progressHero.visibility = View.VISIBLE
                        binding.viewDashboard.progressHero.progress = hero.percentage
                        binding.viewDashboard.btnHeroResume.text = getString(R.string.btn_resume_playback)
                        binding.viewDashboard.btnHeroResume.setOnClickListener {
                            openDetailsFromProgress(hero)
                        }
                    }

                    binding.viewDashboard.imgHeroPoster.isFocusable = false
                    binding.viewDashboard.imgHeroPoster.isFocusableInTouchMode = false
                    binding.viewDashboard.imgHeroPoster.isClickable = false

                    if (!isFinishing && !isDestroyed) {
                        com.iptvhub.tv.util.ImageUtils.loadPoster(binding.viewDashboard.imgHeroPoster, hero.posterUrl, R.drawable.bg_hero_poster_placeholder, width = 360, height = 540)
                        com.iptvhub.tv.util.ImageUtils.loadBackdrop(binding.viewDashboard.imgHeroBackdrop, hero.posterUrl)
                    }

                    // Recherche asynchrone du vrai backdrop HD cinématique et de l'affiche officielle
                    val heroTargetId = if (hero.streamType == "series") (hero.seriesId?.takeIf { it.isNotBlank() } ?: hero.streamId) else hero.streamId
                    if (heroTargetId.isNotBlank() && heroTargetId != lastLoadedHeroStreamId) {
                        lastLoadedHeroStreamId = heroTargetId
                        lifecycleScope.launch(Dispatchers.IO) {
                            try {
                                val client = IptvRepository.getOrInitClient()
                                if (hero.streamType == "series") {
                                    val info = client.getSeriesInfo(heroTargetId)
                                    val realCover = info.info?.cover?.takeIf { it.isNotBlank() }
                                    val backdropUrl = realCover
                                        ?: info.episodes?.values?.firstOrNull()?.firstOrNull()?.info?.movieImage?.takeIf { it.isNotBlank() }
                                    if (!realCover.isNullOrBlank()) {
                                        val normCover = com.iptvhub.tv.util.ImageUtils.normalizeImageUrl(realCover)
                                        PlaybackProgressManager.updateSeriesPoster(heroTargetId, hero.seriesName ?: hero.streamName, normCover)
                                        withContext(Dispatchers.Main) {
                                            if (!isFinishing && !isDestroyed) {
                                                com.iptvhub.tv.util.ImageUtils.loadPoster(binding.viewDashboard.imgHeroPoster, normCover, R.drawable.bg_hero_poster_placeholder, width = 360, height = 540)
                                            }
                                        }
                                    }
                                    if (!backdropUrl.isNullOrBlank()) {
                                        withContext(Dispatchers.Main) {
                                            if (!isFinishing && !isDestroyed) {
                                                com.iptvhub.tv.util.ImageUtils.loadBackdrop(binding.viewDashboard.imgHeroBackdrop, backdropUrl)
                                            }
                                        }
                                    }
                                } else {
                                    val info = client.getVodInfo(hero.streamId)
                                    val backdropUrl = info.info?.movieImage?.takeIf { it.isNotBlank() }
                                    if (!backdropUrl.isNullOrBlank()) {
                                        withContext(Dispatchers.Main) {
                                            if (!isFinishing && !isDestroyed) {
                                                com.iptvhub.tv.util.ImageUtils.loadBackdrop(binding.viewDashboard.imgHeroBackdrop, backdropUrl)
                                            }
                                        }
                                    }
                                }
                            } catch (_: Exception) {}
                        }
                    }
                } else {
                    lastLoadedHeroStreamId = null
                    val lastWatched = WatchHistoryManager.getHistory().firstOrNull()
                    if (lastWatched != null) {
                        binding.viewDashboard.cardHeroBanner.visibility = View.VISIBLE
                        binding.viewDashboard.txtHeroHeader.text = getString(R.string.dashboard_hero_last_channel)
                        binding.viewDashboard.txtHeroTitle.text = lastWatched.name
                        binding.viewDashboard.txtHeroMeta.text = "${getString(R.string.txt_live_tv)} · ${IptvRepository.getCategoryName(lastWatched.categoryId, lastWatched.streamType)}"
                        binding.viewDashboard.progressHero.visibility = View.GONE
                        binding.viewDashboard.badgeHeroQuality.visibility = View.GONE
                        binding.viewDashboard.txtHeroStatus.text = getString(R.string.txt_press_to_restart_channel)
                        binding.viewDashboard.btnHeroResume.text = getString(R.string.btn_watch_channel)

                        if (!isFinishing && !isDestroyed) {
                            com.iptvhub.tv.util.ImageUtils.loadChannelLogo(binding.viewDashboard.imgHeroPoster, lastWatched.streamIcon, R.drawable.bg_hero_poster_placeholder, size = 240)
                            com.iptvhub.tv.util.ImageUtils.loadBackdrop(binding.viewDashboard.imgHeroBackdrop, lastWatched.streamIcon)
                        }

                        binding.viewDashboard.btnHeroResume.setOnClickListener {
                            val fullList = if (IptvRepository.liveStreams.isNotEmpty()) IptvRepository.liveStreams else listOf(lastWatched)
                            val idx = fullList.indexOfFirst { it.id == lastWatched.id }.coerceAtLeast(0)
                            openPlayer(lastWatched, idx, fullList)
                        }
                    } else {
                        binding.viewDashboard.cardHeroBanner.visibility = View.GONE
                    }
                }

                // 2. Carrousel "Reprendre la lecture"
                continueWatchingAdapter.updateData(continueModels)
                binding.viewDashboard.badgeCountContinue.text = continueModels.size.toString()
                binding.viewDashboard.secContinueWatching.visibility = if (continueModels.isNotEmpty()) View.VISIBLE else View.GONE

                // 3. Carrousel "Nouveaux épisodes de vos séries favorites"
                newEpisodesAdapter.updateData(newEpModels)
                binding.viewDashboard.badgeCountNewEpisodes.text = newEpModels.size.toString()
                binding.viewDashboard.secNewEpisodes.visibility = if (newEpModels.isNotEmpty()) View.VISIBLE else View.GONE

                // 4. Carrousel "Films & Séries favoris"
                favsVodSeriesAdapter.updateData(favModels)
                binding.viewDashboard.badgeCountFavs.text = favModels.size.toString()
                binding.viewDashboard.secFavsVodSeries.visibility = if (favModels.isNotEmpty()) View.VISIBLE else View.GONE

                // 5. Carrousel "Récemment ajoutés"
                recentlyAddedAdapter.updateData(addedModels)
                binding.viewDashboard.badgeCountRecentlyAdded.text = addedModels.size.toString()
                binding.viewDashboard.secRecentlyAdded.visibility = if (addedModels.isNotEmpty()) View.VISIBLE else View.GONE

                if (currentSection == "dashboard") {
                    binding.root.post {
                        if (currentFocus == null || currentFocus === binding.sidebarView.navItemDashboard) {
                            focusActiveContent()
                        }
                    }
                }
            }
        }
    }

    private fun resumePlayback(progress: PlaybackProgressItem) {
        if (progress.isSeries && (progress.isCompleted || progress.streamUrl.isBlank())) {
            val targetSeriesId = progress.seriesId?.takeIf { it.isNotBlank() }
            val sMatch = IptvRepository.seriesList.firstOrNull {
                (targetSeriesId != null && it.id == targetSeriesId) || it.id == progress.streamId || it.name.equals(progress.seriesName, ignoreCase = true)
            }
            val seriesItem = StreamItem(
                id = targetSeriesId ?: sMatch?.id ?: progress.streamId,
                name = sMatch?.name ?: progress.seriesName ?: progress.streamName,
                streamType = "series",
                streamIcon = sMatch?.streamIcon ?: progress.posterUrl
            )
            openDetails("series", seriesItem)
            return
        }

        val streamItem = StreamItem(
            id = progress.streamId,
            name = progress.seriesName ?: progress.streamName,
            streamUrl = progress.streamUrl,
            streamIcon = progress.posterUrl,
            streamType = progress.streamType
        )
        openPlayer(streamItem, 0, listOf(streamItem), startPositionMs = progress.positionMs)
    }

    private fun openPlayer(channel: StreamItem, index: Int, playlist: List<StreamItem>, startPositionMs: Long = 0L) {
        if (channel.streamType == "downloaded" || channel.streamType == "recording" || channel.streamUrl.startsWith("file://") || channel.streamUrl.startsWith("/")) {
            launchPlayerActivity(channel, index, playlist, startPositionMs)
            return
        }

        // Arbitrage de quota IPTV pour tout flux distant (Direct, Film, Série)
        val targetChannelId = if (channel.streamType == "live") channel.id else null
        StreamConnectionManager.checkPlaybackConflict(this, targetChannelId) {
            launchPlayerActivity(channel, index, playlist, startPositionMs)
        }
    }

    private fun launchPlayerActivity(channel: StreamItem, index: Int, playlist: List<StreamItem>, startPositionMs: Long = 0L) {
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra("STREAM_URL", channel.streamUrl)
            putExtra("STREAM_NAME", channel.name)
            putExtra("STREAM_ICON", channel.streamIcon)
            putExtra("STREAM_TYPE", channel.streamType)
            putExtra("STREAM_ID", channel.id)
            putExtra("START_POSITION", startPositionMs)
            putExtra("CHANNEL_INDEX", index)
            PlayerActivity.currentPlaylist = playlist
        }
        startActivity(intent)
    }

    private fun openDetailsFromProgress(progress: PlaybackProgressItem) {
        val type = if (progress.isSeries || progress.streamType == "series") "series" else "movie"
        var finalId = progress.seriesId?.takeIf { it.isNotBlank() } ?: progress.streamId
        var finalName = progress.seriesName ?: progress.streamName
        var finalIcon = progress.posterUrl

        if (type == "series") {
            val sName = (progress.seriesName ?: finalName)
                .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
                .replace(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}.*""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*\(\d{4}\)"""), "")
                .trim().lowercase()

            val matched = IptvRepository.seriesList.firstOrNull {
                it.id == finalId || it.id == progress.streamId
            } ?: IptvRepository.seriesList.firstOrNull {
                val itClean = it.name.trim().lowercase()
                    .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
                    .replace(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}.*""", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("""\s*\(\d{4}\)"""), "")
                    .trim()
                itClean == sName || itClean.contains(sName) || sName.contains(itClean)
            }
            if (matched != null) {
                finalId = matched.id
                finalName = matched.name
                if (!matched.streamIcon.isNullOrBlank()) {
                    finalIcon = matched.streamIcon
                }
            } else if (!progress.seriesName.isNullOrBlank()) {
                finalName = progress.seriesName
            }
        }

        val item = StreamItem(
            id = finalId,
            name = finalName,
            streamType = type,
            streamIcon = finalIcon,
            streamUrl = progress.streamUrl
        )
        openDetails(type, item)
    }

    private fun openDetails(type: String, item: StreamItem) {
        val intent = Intent(this, DetailsActivity::class.java).apply {
            putExtra("ITEM_TYPE", type)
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

    // ==================== 6. NAVIGATION INTELLIGENTE D-PAD GAUCHE ====================
    private fun focusSelectedNavAction() {
        expandSidebar(force = true)
        val targetNav = when (currentSection) {
            "dashboard" -> binding.sidebarView.navItemDashboard
            "favorites" -> binding.sidebarView.navItemFavorites
            "live" -> binding.sidebarView.navItemLive
            "vod" -> binding.sidebarView.navItemVod
            "series" -> binding.sidebarView.navItemSeries
            "downloads" -> binding.sidebarView.navItemDownloads
            "search" -> binding.sidebarView.navItemSearch
            "epg" -> binding.sidebarView.navItemEpg
            "replay" -> binding.sidebarView.navItemReplay
            else -> binding.sidebarView.navItemDashboard
        }
        targetNav.isFocusable = true
        targetNav.isFocusableInTouchMode = true
        targetNav.requestFocus()
        targetNav.post {
            targetNav.requestFocus()
        }
    }

    private fun focusSelectedCategory(recyclerView: RecyclerView, adapter: CategoryAdapter) {
        val targetPos = adapter.selectedIndex.coerceIn(0, (adapter.itemCount - 1).coerceAtLeast(0))
        if (adapter.itemCount == 0) return

        val directView = recyclerView.layoutManager?.findViewByPosition(targetPos)
        if (directView != null && directView.isAttachedToWindow) {
            directView.requestFocus()
        } else {
            recyclerView.scrollToPosition(targetPos)
            recyclerView.post {
                val view = recyclerView.layoutManager?.findViewByPosition(targetPos)
                    ?: recyclerView.findViewHolderForAdapterPosition(targetPos)?.itemView
                view?.requestFocus() ?: recyclerView.requestFocus()
            }
        }
    }

    private var isBackKeyDown = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && currentSection == "search" && !isSidebarExpanded) {
            val focused = currentFocus
            if (focused == null || focused == binding.sidebarView.navItemSettings) {
                binding.viewSearch.inputSearchGlobal.requestFocus()
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Interception prioritaire et universelle de la touche RETOUR (télécommande TV, clic droit LDPlayer, Échap, etc.)
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) {
                    isBackKeyDown = true
                }
                if (currentFocus is android.widget.EditText) {
                    return super.dispatchKeyEvent(event)
                }
                return true
            }
            if (event.action == KeyEvent.ACTION_UP) {
                if (!isBackKeyDown) {
                    // ACTION_DOWN a été consommé par le clavier virtuel système lors de sa fermeture :
                    // ne pas basculer le focus dans la barre latérale.
                    return true
                }
                isBackKeyDown = false
                if (currentFocus is android.widget.EditText && super.dispatchKeyEvent(event)) {
                    return true
                }
                return handleBackAction()
            }
            return true
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            if (currentFocus == null) {
                focusActiveContent()
                return true
            }

            // En mode édition dans un EditText, laisser le curseur se déplacer sur Gauche/Droite
            val focusedEdit = currentFocus as? android.widget.EditText
            if (focusedEdit != null && com.iptvhub.tv.util.TvSearchHelper.isEditing(focusedEdit)) {
                val len = focusedEdit.text?.length ?: 0
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && len > 0 && focusedEdit.selectionStart > 0) {
                    return super.dispatchKeyEvent(event)
                }
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && len > 0 && focusedEdit.selectionEnd < len) {
                    return super.dispatchKeyEvent(event)
                }
            }

            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (handleDpadLeft()) {
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (handleDpadVertical(View.FOCUS_UP)) {
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (handleDpadVertical(View.FOCUS_DOWN)) {
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val focused = currentFocus
                    if (currentSection == "live" && isViewInside(focused, binding.viewLive.recyclerLiveCategories)) {
                        val vh = focused?.let { binding.viewLive.recyclerLiveCategories.findContainingViewHolder(it) }
                        var changed = false
                        if (vh != null && vh.bindingAdapterPosition != androidx.recyclerview.widget.RecyclerView.NO_POSITION) {
                            if (vh.bindingAdapterPosition != liveCatAdapter.selectedIndex) {
                                liveCatAdapter.selectCategoryPosition(vh.bindingAdapterPosition)
                                changed = true
                            }
                        }
                        if (liveChannelAdapter.itemCount > 0) {
                            if (changed) {
                                binding.viewLive.recyclerLiveChannels.post {
                                    focusFirstItemInRecycler(binding.viewLive.recyclerLiveChannels)
                                }
                            } else {
                                focusFirstItemInRecycler(binding.viewLive.recyclerLiveChannels)
                            }
                        } else {
                            binding.viewLive.btnLiveMultiview.requestFocus()
                        }
                        return true
                    } else if (currentSection == "live" && focused?.id == binding.viewLive.btnLiveMultiview.id) {
                        return true
                    } else if (currentSection == "vod" && isViewInside(focused, binding.viewVod.recyclerVodCategories)) {
                        val vh = focused?.let { binding.viewVod.recyclerVodCategories.findContainingViewHolder(it) }
                        var changed = false
                        if (vh != null && vh.bindingAdapterPosition != androidx.recyclerview.widget.RecyclerView.NO_POSITION) {
                            if (vh.bindingAdapterPosition != vodCatAdapter.selectedIndex) {
                                vodCatAdapter.selectCategoryPosition(vh.bindingAdapterPosition)
                                changed = true
                            }
                        }
                        if (vodAdapter.itemCount > 0) {
                            if (changed) {
                                binding.viewVod.recyclerVodGrid.post {
                                    focusFirstItemInRecycler(binding.viewVod.recyclerVodGrid)
                                }
                            } else {
                                focusFirstItemInRecycler(binding.viewVod.recyclerVodGrid)
                            }
                        }
                        return true
                    } else if (currentSection == "series" && isViewInside(focused, binding.viewSeries.recyclerSeriesCategories)) {
                        val vh = focused?.let { binding.viewSeries.recyclerSeriesCategories.findContainingViewHolder(it) }
                        var changed = false
                        if (vh != null && vh.bindingAdapterPosition != androidx.recyclerview.widget.RecyclerView.NO_POSITION) {
                            if (vh.bindingAdapterPosition != seriesCatAdapter.selectedIndex) {
                                seriesCatAdapter.selectCategoryPosition(vh.bindingAdapterPosition)
                                changed = true
                            }
                        }
                        if (seriesAdapter.itemCount > 0) {
                            if (changed) {
                                binding.viewSeries.recyclerSeriesGrid.post {
                                    focusFirstItemInRecycler(binding.viewSeries.recyclerSeriesGrid)
                                }
                            } else {
                                focusFirstItemInRecycler(binding.viewSeries.recyclerSeriesGrid)
                            }
                        }
                        return true
                    } else if (currentSection == "replay" && isViewInside(focused, binding.viewReplay.recyclerReplayChannels)) {
                        if (::replayViewController.isInitialized) {
                            replayViewController.handleDpadRightFromChannels(focused)
                            return true
                        }
                    } else if (currentSection == "favorites" && focused?.id == binding.viewFavorites.btnFavLive.id) {
                        return true
                    } else if (currentSection == "search") {
                        if (focused?.id == binding.viewSearch.inputSearchGlobal.id) {
                            if (binding.viewSearch.btnSearchClear.visibility == View.VISIBLE) {
                                binding.viewSearch.btnSearchClear.requestFocus()
                            } else {
                                binding.viewSearch.filterAll.requestFocus()
                            }
                            return true
                        } else if (focused?.id == binding.viewSearch.btnSearchClear.id) {
                            binding.viewSearch.filterAll.requestFocus()
                            return true
                        } else if (focused?.id == binding.viewSearch.filterSeries.id) {
                            return true
                        }
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            return handleBackAction()
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun handleDpadLeft(): Boolean {
        val focusedView = currentFocus ?: return false

        // 1. Si la barre latérale a déjà le focus, permettre la navigation interne normale
        if (binding.sidebarView.sidebar.hasFocus()) {
            return false
        }

        // 2. Grille Séries : si on est sur la colonne 0 (bord gauche), revenir sur la catégorie active
        if (currentSection == "series" && isViewInside(focusedView, binding.viewSeries.recyclerSeriesGrid)) {
            if (isLeftmostItemInGrid(binding.viewSeries.recyclerSeriesGrid, focusedView)) {
                focusSelectedCategory(binding.viewSeries.recyclerSeriesCategories, seriesCatAdapter)
                return true
            }
            return false
        }

        // 3. Grille VOD (Films) : si on est sur la colonne 0 (bord gauche), revenir sur la catégorie active
        if (currentSection == "vod" && isViewInside(focusedView, binding.viewVod.recyclerVodGrid)) {
            if (isLeftmostItemInGrid(binding.viewVod.recyclerVodGrid, focusedView)) {
                focusSelectedCategory(binding.viewVod.recyclerVodCategories, vodCatAdapter)
                return true
            }
            return false
        }

        // 4. Chaînes TV Live & bouton Multiview : Gauche revient sur la catégorie active
        if (currentSection == "live" && (isViewInside(focusedView, binding.viewLive.recyclerLiveChannels) || focusedView.id == binding.viewLive.btnLiveMultiview.id)) {
            if (liveCatAdapter.itemCount > 0) {
                focusSelectedCategory(binding.viewLive.recyclerLiveCategories, liveCatAdapter)
            } else {
                focusSelectedNavAction()
            }
            return true
        }

        // 5. Catégories (Séries, Films, Live) : tout appui sur Gauche revient sur l'onglet actif dans la sidebar
        if (currentSection == "series" && isViewInside(focusedView, binding.viewSeries.recyclerSeriesCategories)) {
            focusSelectedNavAction()
            return true
        }
        if (currentSection == "vod" && isViewInside(focusedView, binding.viewVod.recyclerVodCategories)) {
            focusSelectedNavAction()
            return true
        }
        if (currentSection == "live" && isViewInside(focusedView, binding.viewLive.recyclerLiveCategories)) {
            focusSelectedNavAction()
            return true
        }

        // 6. Tableau de bord : tout appui sur Gauche depuis le Hero ou la 1ère colonne revient sur Tableau de bord
        if (currentSection == "dashboard") {
            if (focusedView.id == R.id.btnHeroResume || isViewInside(focusedView, binding.viewDashboard.cardHeroBanner)) {
                focusSelectedNavAction()
                return true
            }

            val seeAllBtns = listOf(
                binding.viewDashboard.btnSeeAllContinue,
                binding.viewDashboard.btnSeeAllNewEpisodes,
                binding.viewDashboard.btnSeeAllFavs,
                binding.viewDashboard.btnSeeAllRecentlyAdded
            )
            val matchingSeeAll = seeAllBtns.firstOrNull { it.id == focusedView.id }
            if (matchingSeeAll != null) {
                val visibleSections = getVisibleDashboardSections()
                val currentSec = visibleSections.firstOrNull { isViewInside(matchingSeeAll, it.first) }
                if (currentSec != null) {
                    val count = currentSec.second.adapter?.itemCount ?: 0
                    if (count > 0) {
                        val lastView = currentSec.second.findViewHolderForAdapterPosition(count - 1)?.itemView
                        if (lastView != null && lastView.isAttachedToWindow) {
                            lastView.requestFocus()
                        } else {
                            currentSec.second.scrollToPosition(count - 1)
                            currentSec.second.post {
                                currentSec.second.findViewHolderForAdapterPosition(count - 1)?.itemView?.requestFocus()
                            }
                        }
                        return true
                    }
                }
            }

            val dashRecyclers = listOf(
                binding.viewDashboard.recyclerContinueWatching,
                binding.viewDashboard.recyclerNewEpisodes,
                binding.viewDashboard.recyclerFavsVodSeries,
                binding.viewDashboard.recyclerRecentlyAdded
            )
            for (recycler in dashRecyclers) {
                if (isViewInside(focusedView, recycler)) {
                    val child = findDirectChildOfRecycler(recycler, focusedView)
                    val pos = if (child != null) recycler.getChildAdapterPosition(child) else -1
                    if (pos == 0) {
                        focusSelectedNavAction()
                        return true
                    }
                }
            }
        }

        // 7. Favoris / Historique : retour sur l'onglet actif dans la sidebar
        if (currentSection == "favorites") {
            if (focusedView.id == binding.viewFavorites.btnFavMovies.id) {
                focusSelectedNavAction()
                return true
            }
            if (isViewInside(focusedView, binding.viewFavorites.recyclerFavoritesGrid)) {
                if (isLeftmostItemInGrid(binding.viewFavorites.recyclerFavoritesGrid, focusedView)) {
                    focusSelectedNavAction()
                    return true
                }
            }
        }
        if (currentSection == "history" && isViewInside(focusedView, binding.viewHistory.recyclerHistoryList)) {
            focusSelectedNavAction()
            return true
        }

        // 8. Recherche : retour sur l'onglet Recherche dans la sidebar ou vers la saisie
        if (currentSection == "search") {
            if (focusedView.id == R.id.inputSearchGlobal) {
                focusSelectedNavAction()
                return true
            }
            if (focusedView.id == binding.viewSearch.btnSearchClear.id) {
                binding.viewSearch.inputSearchGlobal.requestFocus()
                return true
            }
            if (focusedView.id == binding.viewSearch.filterAll.id) {
                if (binding.viewSearch.btnSearchClear.visibility == View.VISIBLE) {
                    binding.viewSearch.btnSearchClear.requestFocus()
                } else {
                    binding.viewSearch.inputSearchGlobal.requestFocus()
                }
                return true
            }
            if (isViewInside(focusedView, binding.viewSearch.recyclerSearchMovies)) {
                val child = findDirectChildOfRecycler(binding.viewSearch.recyclerSearchMovies, focusedView)
                val pos = if (child != null) binding.viewSearch.recyclerSearchMovies.getChildAdapterPosition(child) else -1
                if (pos == 0) {
                    focusSelectedNavAction()
                    return true
                }
            }
            if (isViewInside(focusedView, binding.viewSearch.recyclerSearchSeries)) {
                val child = findDirectChildOfRecycler(binding.viewSearch.recyclerSearchSeries, focusedView)
                val pos = if (child != null) binding.viewSearch.recyclerSearchSeries.getChildAdapterPosition(child) else -1
                if (pos == 0) {
                    focusSelectedNavAction()
                    return true
                }
            }
            if (isViewInside(focusedView, binding.viewSearch.recyclerSearchGrid)) {
                if (isLeftmostItemInGrid(binding.viewSearch.recyclerSearchGrid, focusedView)) {
                    focusSelectedNavAction()
                    return true
                }
            }
        }

        // 9. Guide TV (EPG)
        if (currentSection == "epg") {
            if (focusedView.id == binding.viewEpg.editEpgSearch.id) {
                if (EpgViewController.USE_CATEGORY_DROPDOWN) {
                    binding.viewEpg.btnEpgCategoryDropdown.requestFocus()
                    return true
                }
                focusSelectedNavAction()
                return true
            }
            if (epgViewController.isFirstCategoryButton(focusedView)) {
                focusSelectedNavAction()
                return true
            }
            if (epgViewController.isFirstDateButton(focusedView)) {
                focusSelectedNavAction()
                return true
            }
            if (epgViewController.isFirstColumnItem(focusedView)) {
                focusSelectedNavAction()
                return true
            }
        }

        // 10. TV Replay (Rattrapage)
        if (currentSection == "replay") {
            if (focusedView.id == binding.viewReplay.editReplaySearch.id) {
                focusSelectedNavAction()
                return true
            }
            if (isViewInside(focusedView, binding.viewReplay.recyclerReplayChannels)) {
                focusSelectedNavAction()
                return true
            }
            if (isViewInside(focusedView, binding.viewReplay.recyclerReplayPrograms)) {
                if (::replayViewController.isInitialized) {
                    replayViewController.focusSelectedChannel()
                    return true
                }
            }
            if (::replayViewController.isInitialized && replayViewController.isFirstDateButton(focusedView)) {
                binding.viewReplay.editReplaySearch.requestFocus()
                return true
            }
        }

        // 11. Téléchargements
        if (currentSection == "downloads") {
            if (isViewInside(focusedView, binding.viewDownloads.recyclerOngoingDownloads)) {
                if (focusedView.id == R.id.cardOngoingDownload) {
                    focusSelectedNavAction()
                    return true
                }
            }
            if (isViewInside(focusedView, binding.viewDownloads.recyclerCompletedDownloads)) {
                if (isLeftmostItemInGrid(binding.viewDownloads.recyclerCompletedDownloads, focusedView)) {
                    focusSelectedNavAction()
                    return true
                }
            }
        }

        return false
    }

    private fun isViewInside(view: View?, parent: View?): Boolean {
        if (view == null || parent == null) return false
        if (view === parent) return true
        var current: ViewParent? = view.parent
        while (current != null) {
            if (current === parent) return true
            current = current.parent
        }
        return false
    }

    private fun findDirectChildOfRecycler(recyclerView: RecyclerView, focusedView: View): View? {
        var current: View? = focusedView
        while (current != null) {
            val parent = current.parent
            if (parent === recyclerView) return current
            current = parent as? View
        }
        return null
    }

    private fun isLeftmostItemInGrid(recyclerView: RecyclerView, focusedView: View): Boolean {
        val layoutManager = recyclerView.layoutManager as? GridLayoutManager ?: return true
        val child = findDirectChildOfRecycler(recyclerView, focusedView) ?: return false
        val position = recyclerView.getChildAdapterPosition(child)
        if (position == RecyclerView.NO_POSITION) return false
        val spanCount = layoutManager.spanCount
        val spanIndex = layoutManager.spanSizeLookup.getSpanIndex(position, spanCount)
        return spanIndex == 0
    }

    private fun isFirstRowInRecycler(recyclerView: RecyclerView, focusedView: View): Boolean {
        val lm = recyclerView.layoutManager ?: return true
        val child = findDirectChildOfRecycler(recyclerView, focusedView) ?: return false
        val position = recyclerView.getChildAdapterPosition(child)
        if (position == RecyclerView.NO_POSITION) return false
        return when (lm) {
            is GridLayoutManager -> {
                val spanCount = lm.spanCount
                lm.spanSizeLookup.getSpanGroupIndex(position, spanCount) == 0
            }
            is LinearLayoutManager -> {
                if (lm.orientation == RecyclerView.VERTICAL) {
                    position == 0
                } else {
                    true // Carrousel horizontal
                }
            }
            else -> position == 0
        }
    }

    private fun isLastRowInRecycler(recyclerView: RecyclerView, focusedView: View): Boolean {
        val lm = recyclerView.layoutManager ?: return true
        val child = findDirectChildOfRecycler(recyclerView, focusedView) ?: return false
        val position = recyclerView.getChildAdapterPosition(child)
        if (position == RecyclerView.NO_POSITION) return false
        val total = recyclerView.adapter?.itemCount ?: 0
        if (total == 0) return true
        return when (lm) {
            is GridLayoutManager -> {
                val spanCount = lm.spanCount
                val lastRowGroup = lm.spanSizeLookup.getSpanGroupIndex(total - 1, spanCount)
                val currentGroup = lm.spanSizeLookup.getSpanGroupIndex(position, spanCount)
                currentGroup >= lastRowGroup
            }
            is LinearLayoutManager -> {
                if (lm.orientation == RecyclerView.VERTICAL) {
                    position >= total - 1
                } else {
                    true // Carrousel horizontal
                }
            }
            else -> position >= total - 1
        }
    }

    private fun focusFirstItemInRecycler(recyclerView: RecyclerView) {
        if ((recyclerView.adapter?.itemCount ?: 0) == 0) return
        val view = recyclerView.layoutManager?.findViewByPosition(0)
        if (view != null && view.isAttachedToWindow) {
            view.requestFocus()
        } else {
            recyclerView.scrollToPosition(0)
            recyclerView.post {
                val child = recyclerView.layoutManager?.findViewByPosition(0)
                    ?: recyclerView.findViewHolderForAdapterPosition(0)?.itemView
                child?.requestFocus() ?: recyclerView.requestFocus()
            }
        }
    }

    private fun getVisibleDashboardSections(): List<Pair<View, RecyclerView>> {
        return listOf(
            binding.viewDashboard.secContinueWatching to binding.viewDashboard.recyclerContinueWatching,
            binding.viewDashboard.secNewEpisodes to binding.viewDashboard.recyclerNewEpisodes,
            binding.viewDashboard.secFavsVodSeries to binding.viewDashboard.recyclerFavsVodSeries,
            binding.viewDashboard.secRecentlyAdded to binding.viewDashboard.recyclerRecentlyAdded
        ).filter { it.first.visibility == View.VISIBLE && (it.second.adapter?.itemCount ?: 0) > 0 }
    }

    private fun handleDpadVertical(direction: Int): Boolean {
        val focusedView = currentFocus ?: return false

        // 1. Si le focus est dans la barre latérale (Sidebar)
        if (binding.sidebarView.sidebar.hasFocus() || isViewInside(focusedView, binding.sidebarView.root)) {
            val currentIndex = sidebarNavItems.indexOfFirst { it === focusedView || isViewInside(focusedView, it) }
            if (currentIndex != -1) {
                if (direction == View.FOCUS_DOWN) {
                    if (currentIndex < sidebarNavItems.size - 1) {
                        // Descendre sur le bouton suivant (même par-dessus l'espace étirable)
                        sidebarNavItems[currentIndex + 1].requestFocus()
                        return true
                    } else {
                        // Tout en bas de la barre latérale (sur Paramètres) : bloquer net
                        return true
                    }
                } else if (direction == View.FOCUS_UP) {
                    if (currentIndex > 0) {
                        // Remonter sur le bouton précédent
                        sidebarNavItems[currentIndex - 1].requestFocus()
                        return true
                    } else {
                        // Tout en haut de la barre latérale (sur Dashboard) : bloquer net
                        return true
                    }
                }
            }
            return true
        }

        // ====================================================================
        // GESTION DU D-PAD HAUT (direction == View.FOCUS_UP)
        // ====================================================================
        if (direction == View.FOCUS_UP) {
            // A. Si on est sur un des boutons / contrôles du haut : BLOQUER NET
            val isTopHeaderControl = when (currentSection) {
                "live" -> focusedView.id == binding.viewLive.btnLiveMultiview.id
                "favorites" -> focusedView.id in listOf(
                    binding.viewFavorites.btnFavMovies.id,
                    binding.viewFavorites.btnFavSeries.id,
                    binding.viewFavorites.btnFavLive.id
                )
                "search" -> focusedView.id in listOf(
                    binding.viewSearch.inputSearchGlobal.id,
                    binding.viewSearch.btnSearchClear.id,
                    binding.viewSearch.filterAll.id,
                    binding.viewSearch.filterVod.id,
                    binding.viewSearch.filterSeries.id
                )
                "dashboard" -> focusedView.id == binding.viewDashboard.btnHeroResume.id || isViewInside(focusedView, binding.viewDashboard.cardHeroBanner)
                "epg" -> focusedView.id in listOf(binding.viewEpg.editEpgSearch.id, binding.viewEpg.btnEpgCategoryDropdown.id)
                "replay" -> focusedView.id == binding.viewReplay.editReplaySearch.id ||
                    (::replayViewController.isInitialized && replayViewController.isDateBarControl(focusedView))
                else -> false
            }
            if (isTopHeaderControl) {
                return true // Plus rien au-dessus : bloquer tout saut vers la barre latérale
            }

            if (currentSection == "dashboard") {
                val seeAllBtns = listOf(
                    binding.viewDashboard.btnSeeAllContinue,
                    binding.viewDashboard.btnSeeAllNewEpisodes,
                    binding.viewDashboard.btnSeeAllFavs,
                    binding.viewDashboard.btnSeeAllRecentlyAdded
                )
                val matchingSeeAll = seeAllBtns.firstOrNull { it.id == focusedView.id }
                if (matchingSeeAll != null) {
                    val visibleSections = getVisibleDashboardSections()
                    val currentSecIndex = visibleSections.indexOfFirst { isViewInside(matchingSeeAll, it.first) }
                    if (currentSecIndex > 0) {
                        val prevSection = visibleSections[currentSecIndex - 1]
                        focusFirstItemInRecycler(prevSection.second)
                        binding.viewDashboard.scrollDashboard.post {
                            binding.viewDashboard.scrollDashboard.smoothScrollTo(0, prevSection.first.top)
                        }
                        return true
                    } else if (currentSecIndex == 0) {
                        if (binding.viewDashboard.cardHeroBanner.visibility == View.VISIBLE) {
                            binding.viewDashboard.btnHeroResume.requestFocus()
                            binding.viewDashboard.scrollDashboard.post {
                                binding.viewDashboard.scrollDashboard.smoothScrollTo(0, 0)
                            }
                            return true
                        }
                    }
                    return true
                }
            }

            if (currentSection == "epg") {
                if (epgViewController.isCategoryBarControl(focusedView)) {
                    if (!EpgViewController.USE_CATEGORY_DROPDOWN) {
                        binding.viewEpg.editEpgSearch.requestFocus()
                        return true
                    }
                    return true
                }
                if (epgViewController.isDateBarControl(focusedView)) {
                    epgViewController.focusActiveCategory()
                    return true
                }
                if (epgViewController.isFirstRowProgram(focusedView)) {
                    epgViewController.focusActiveDateOrNow()
                    return true
                }
            }

            // B. Si on est dans un RecyclerView (grille ou liste)
            val parentRecycler = findParentRecyclerView(focusedView)
            if (parentRecycler != null) {
                if (isFirstRowInRecycler(parentRecycler, focusedView)) {
                    // On est sur la première rangée (quelle que soit la colonne 0..5 !)
                    when (currentSection) {
                        "live" -> {
                            if (parentRecycler === binding.viewLive.recyclerLiveChannels) {
                                binding.viewLive.btnLiveMultiview.requestFocus()
                                return true
                            }
                            return true
                        }
                        "replay" -> {
                            if (parentRecycler === binding.viewReplay.recyclerReplayChannels) {
                                binding.viewReplay.editReplaySearch.requestFocus()
                                return true
                            }
                            if (parentRecycler === binding.viewReplay.recyclerReplayPrograms) {
                                if (::replayViewController.isInitialized) {
                                    replayViewController.focusSelectedDateButton()
                                }
                                return true
                            }
                            return true
                        }
                        "favorites" -> {
                            // Atteindre les boutons du haut (bouton de média actif)
                            val target = when (favActiveType) {
                                "series" -> binding.viewFavorites.btnFavSeries
                                "live" -> binding.viewFavorites.btnFavLive
                                else -> binding.viewFavorites.btnFavMovies
                            }
                            target.requestFocus()
                            return true
                        }
                        "search" -> {
                            if (parentRecycler === binding.viewSearch.recyclerSearchSeries) {
                                if (binding.viewSearch.sectionSearchMovies.visibility == View.VISIBLE && searchMoviesCarouselAdapter.itemCount > 0) {
                                    focusFirstItemInRecycler(binding.viewSearch.recyclerSearchMovies)
                                    binding.viewSearch.scrollSearchCarousels.post {
                                        binding.viewSearch.scrollSearchCarousels.smoothScrollTo(0, 0)
                                    }
                                    return true
                                }
                            }
                            val targetHeader = when (currentSearchFilter) {
                                "VOD" -> binding.viewSearch.filterVod
                                "SERIES" -> binding.viewSearch.filterSeries
                                else -> binding.viewSearch.filterAll
                            }
                            targetHeader.requestFocus()
                            binding.viewSearch.scrollSearchCarousels.post {
                                binding.viewSearch.scrollSearchCarousels.smoothScrollTo(0, 0)
                            }
                            return true
                        }
                        "dashboard" -> {
                            val visibleSections = getVisibleDashboardSections()
                            val currentIndex = visibleSections.indexOfFirst { it.second === parentRecycler }
                            if (currentIndex > 0) {
                                val prevSection = visibleSections[currentIndex - 1]
                                focusFirstItemInRecycler(prevSection.second)
                                binding.viewDashboard.scrollDashboard.post {
                                    binding.viewDashboard.scrollDashboard.smoothScrollTo(0, prevSection.first.top)
                                }
                                return true
                            } else if (currentIndex == 0) {
                                if (binding.viewDashboard.cardHeroBanner.visibility == View.VISIBLE) {
                                    binding.viewDashboard.btnHeroResume.requestFocus()
                                    binding.viewDashboard.scrollDashboard.post {
                                        binding.viewDashboard.scrollDashboard.smoothScrollTo(0, 0)
                                    }
                                    return true
                                }
                                return true
                            }
                            return true
                        }
                        "downloads" -> {
                            if (parentRecycler === binding.viewDownloads.recyclerCompletedDownloads) {
                                if (ongoingDownloadAdapter.itemCount > 0) {
                                    val lastPos = ongoingDownloadAdapter.itemCount - 1
                                    val lastChild = binding.viewDownloads.recyclerOngoingDownloads.layoutManager?.findViewByPosition(lastPos)
                                        ?: binding.viewDownloads.recyclerOngoingDownloads.findViewHolderForAdapterPosition(lastPos)?.itemView
                                    lastChild?.requestFocus() ?: binding.viewDownloads.recyclerOngoingDownloads.requestFocus()
                                    return true
                                }
                            }
                            return true
                        }
                        else -> {
                            // VOD, Séries, Historique : bloquer pour rester sur la 1ère rangée
                            return true
                        }
                    }
                } else {
                    // Ligne suivante vers le haut au sein du RecyclerView :
                    // Si nextFocus == null, laisser RecyclerView.onFocusSearchFailed() scroller automatiquement !
                    val nextFocus = focusedView.focusSearch(View.FOCUS_UP)
                    if (nextFocus != null && (isViewInside(nextFocus, binding.sidebarView.root) || !isViewInside(nextFocus, parentRecycler))) {
                        // Empêcher le focus de sortir du RecyclerView vers la sidebar ou un autre panneau
                        val lm = parentRecycler.layoutManager
                        val child = findDirectChildOfRecycler(parentRecycler, focusedView)
                        val pos = if (child != null) parentRecycler.getChildAdapterPosition(child) else RecyclerView.NO_POSITION
                        val step = if (lm is GridLayoutManager) lm.spanCount else 1
                        val targetPos = (pos - step).coerceAtLeast(0)
                        if (pos != RecyclerView.NO_POSITION && targetPos != pos) {
                            parentRecycler.scrollToPosition(targetPos)
                            parentRecycler.post {
                                parentRecycler.layoutManager?.findViewByPosition(targetPos)?.requestFocus()
                            }
                        }
                        return true
                    }
                    return false
                }
            }

            // C. Hors RecyclerView : blocage des fuites
            val nextFocus = focusedView.focusSearch(View.FOCUS_UP)
            if (nextFocus == null || isViewInside(nextFocus, binding.sidebarView.root) || !isViewInside(nextFocus, binding.mainContentContainer)) {
                return true
            }
            return false
        }

        // ====================================================================
        // GESTION DU D-PAD BAS (direction == View.FOCUS_DOWN)
        // ====================================================================
        if (direction == View.FOCUS_DOWN) {
            // A. Si on est sur un des boutons du haut : descendre proprement dans le contenu
            when (currentSection) {
                "live" -> {
                    if (focusedView.id == binding.viewLive.btnLiveMultiview.id) {
                        if (liveChannelAdapter.itemCount > 0) {
                            focusFirstItemInRecycler(binding.viewLive.recyclerLiveChannels)
                        }
                        return true
                    }
                }
                "replay" -> {
                    if (focusedView.id == binding.viewReplay.editReplaySearch.id) {
                        if (::replayViewController.isInitialized) {
                            replayViewController.focusFirstChannel()
                        }
                        return true
                    }
                    if (::replayViewController.isInitialized && replayViewController.isDateBarControl(focusedView)) {
                        replayViewController.focusFirstProgram()
                        return true
                    }
                }
                "favorites" -> {
                    val isFavTopBtn = focusedView.id in listOf(
                        binding.viewFavorites.btnFavMovies.id,
                        binding.viewFavorites.btnFavSeries.id,
                        binding.viewFavorites.btnFavLive.id
                    )
                    if (isFavTopBtn) {
                        if (favoriteGridAdapter.itemCount > 0) {
                            focusFirstItemInRecycler(binding.viewFavorites.recyclerFavoritesGrid)
                        }
                        return true
                    }
                }
                "search" -> {
                    val isSearchTopBtn = focusedView.id in listOf(
                        binding.viewSearch.inputSearchGlobal.id,
                        binding.viewSearch.btnSearchClear.id,
                        binding.viewSearch.filterAll.id,
                        binding.viewSearch.filterVod.id,
                        binding.viewSearch.filterSeries.id
                    )
                    if (isSearchTopBtn) {
                        if (currentSearchFilter == "ALL") {
                            if (binding.viewSearch.sectionSearchMovies.visibility == View.VISIBLE && searchMoviesCarouselAdapter.itemCount > 0) {
                                focusFirstItemInRecycler(binding.viewSearch.recyclerSearchMovies)
                                binding.viewSearch.scrollSearchCarousels.post {
                                    binding.viewSearch.scrollSearchCarousels.smoothScrollTo(0, 0)
                                }
                                return true
                            }
                            if (binding.viewSearch.sectionSearchSeries.visibility == View.VISIBLE && searchSeriesCarouselAdapter.itemCount > 0) {
                                focusFirstItemInRecycler(binding.viewSearch.recyclerSearchSeries)
                                binding.viewSearch.scrollSearchCarousels.post {
                                    binding.viewSearch.scrollSearchCarousels.smoothScrollTo(0, binding.viewSearch.sectionSearchSeries.top)
                                }
                                return true
                            }
                        } else {
                            if (binding.viewSearch.recyclerSearchGrid.visibility == View.VISIBLE && (binding.viewSearch.recyclerSearchGrid.adapter?.itemCount ?: 0) > 0) {
                                focusFirstItemInRecycler(binding.viewSearch.recyclerSearchGrid)
                                return true
                            }
                        }
                        return true
                    }
                }
                "dashboard" -> {
                    if (focusedView.id == binding.viewDashboard.btnHeroResume.id || isViewInside(focusedView, binding.viewDashboard.cardHeroBanner)) {
                        val firstSection = getVisibleDashboardSections().firstOrNull()
                        if (firstSection != null) {
                            focusFirstItemInRecycler(firstSection.second)
                            binding.viewDashboard.scrollDashboard.post {
                                binding.viewDashboard.scrollDashboard.smoothScrollTo(0, firstSection.first.top)
                            }
                            return true
                        }
                        return true
                    }

                    val seeAllBtns = listOf(
                        binding.viewDashboard.btnSeeAllContinue,
                        binding.viewDashboard.btnSeeAllNewEpisodes,
                        binding.viewDashboard.btnSeeAllFavs,
                        binding.viewDashboard.btnSeeAllRecentlyAdded
                    )
                    val matchingSeeAll = seeAllBtns.firstOrNull { it.id == focusedView.id }
                    if (matchingSeeAll != null) {
                        val visibleSections = getVisibleDashboardSections()
                        val currentSec = visibleSections.firstOrNull { isViewInside(matchingSeeAll, it.first) }
                        if (currentSec != null) {
                            focusFirstItemInRecycler(currentSec.second)
                            binding.viewDashboard.scrollDashboard.post {
                                binding.viewDashboard.scrollDashboard.smoothScrollTo(0, currentSec.first.top)
                            }
                            return true
                        }
                        return true
                    }
                }
                "epg" -> {
                    if (focusedView.id == binding.viewEpg.editEpgSearch.id) {
                        if (EpgViewController.USE_CATEGORY_DROPDOWN) {
                            epgViewController.focusActiveDateOrNow()
                            return true
                        } else {
                            epgViewController.focusActiveCategory()
                            return true
                        }
                    }
                    if (epgViewController.isCategoryBarControl(focusedView)) {
                        epgViewController.focusActiveDateOrNow()
                        return true
                    }
                    if (epgViewController.isDateBarControl(focusedView)) {
                        epgViewController.focusCurrentProgram()
                        return true
                    }
                }
            }

            // B. Si on est dans un RecyclerView (grille ou liste)
            val parentRecycler = findParentRecyclerView(focusedView)
            if (parentRecycler != null) {
                // Pour la Recherche : transition du carrousel Films vers Séries, ou blocage tout en bas
                if (currentSection == "search") {
                    if (parentRecycler === binding.viewSearch.recyclerSearchMovies) {
                        if (binding.viewSearch.sectionSearchSeries.visibility == View.VISIBLE && searchSeriesCarouselAdapter.itemCount > 0) {
                            focusFirstItemInRecycler(binding.viewSearch.recyclerSearchSeries)
                            binding.viewSearch.scrollSearchCarousels.post {
                                binding.viewSearch.scrollSearchCarousels.smoothScrollTo(0, binding.viewSearch.sectionSearchSeries.top)
                            }
                            return true
                        }
                        return true
                    }
                    if (parentRecycler === binding.viewSearch.recyclerSearchSeries) {
                        return true
                    }
                }

                // Pour le Tableau de bord : transition fluide vers la section suivante ou blocage en bas
                if (currentSection == "dashboard") {
                    val visibleSections = getVisibleDashboardSections()
                    val currentIndex = visibleSections.indexOfFirst { it.second === parentRecycler }
                    if (currentIndex != -1) {
                        if (currentIndex < visibleSections.size - 1) {
                            val nextSection = visibleSections[currentIndex + 1]
                            focusFirstItemInRecycler(nextSection.second)
                            binding.viewDashboard.scrollDashboard.post {
                                binding.viewDashboard.scrollDashboard.smoothScrollTo(0, nextSection.first.top)
                            }
                            return true
                        } else {
                            // On est tout en bas du Dashboard : bloquer net !
                            return true
                        }
                    }
                } else if (currentSection == "downloads") {
                    if (parentRecycler === binding.viewDownloads.recyclerOngoingDownloads) {
                        if (isLastRowInRecycler(parentRecycler, focusedView)) {
                            if (completedDownloadAdapter.itemCount > 0) {
                                focusFirstItemInRecycler(binding.viewDownloads.recyclerCompletedDownloads)
                                return true
                            }
                            return true
                        }
                    } else if (parentRecycler === binding.viewDownloads.recyclerCompletedDownloads) {
                        if (isLastRowInRecycler(parentRecycler, focusedView)) {
                            return true
                        }
                    }
                } else {
                    // Pour toutes les autres pages (Favoris, VOD, Séries, Live, Historique, Replay, Recherche) :
                    if (isLastRowInRecycler(parentRecycler, focusedView)) {
                        // On est sur la dernière ligne / dernier élément : BLOQUER NET !
                        return true
                    }

                    // Si on est dans une grille et que sur la rangée suivante il n'y a pas d'élément
                    // sur cette même colonne (ligne finale incomplète) :
                    val lm = parentRecycler.layoutManager as? GridLayoutManager
                    if (lm != null) {
                        val child = findDirectChildOfRecycler(parentRecycler, focusedView)
                        val pos = if (child != null) parentRecycler.getChildAdapterPosition(child) else -1
                        val total = parentRecycler.adapter?.itemCount ?: 0
                        if (pos != RecyclerView.NO_POSITION && pos + lm.spanCount >= total) {
                            // La rangée suivante n'a pas cette colonne : focaliser le tout dernier élément
                            val lastView = lm.findViewByPosition(total - 1)
                            if (lastView != null && lastView.isAttachedToWindow) {
                                lastView.requestFocus()
                                return true
                            }
                            parentRecycler.scrollToPosition(total - 1)
                            parentRecycler.post {
                                parentRecycler.layoutManager?.findViewByPosition(total - 1)?.requestFocus()
                            }
                            return true
                        }
                    }
                }

                // Ligne suivante vers le bas au sein du RecyclerView :
                // Si nextFocus == null, laisser RecyclerView.onFocusSearchFailed() scroller automatiquement !
                val nextFocus = focusedView.focusSearch(View.FOCUS_DOWN)
                if (nextFocus != null && (isViewInside(nextFocus, binding.sidebarView.root) || !isViewInside(nextFocus, parentRecycler))) {
                    val lm = parentRecycler.layoutManager
                    val child = findDirectChildOfRecycler(parentRecycler, focusedView)
                    val pos = if (child != null) parentRecycler.getChildAdapterPosition(child) else RecyclerView.NO_POSITION
                    val total = parentRecycler.adapter?.itemCount ?: 0
                    val step = if (lm is GridLayoutManager) lm.spanCount else 1
                    val targetPos = (pos + step).coerceAtMost((total - 1).coerceAtLeast(0))
                    if (pos != RecyclerView.NO_POSITION && targetPos != pos) {
                        parentRecycler.scrollToPosition(targetPos)
                        parentRecycler.post {
                            parentRecycler.layoutManager?.findViewByPosition(targetPos)?.requestFocus()
                        }
                    }
                    return true
                }
                return false
            }

            // C. Hors RecyclerView : blocage des fuites
            val nextFocus = focusedView.focusSearch(View.FOCUS_DOWN)
            if (nextFocus == null || isViewInside(nextFocus, binding.sidebarView.root) || !isViewInside(nextFocus, binding.mainContentContainer)) {
                if (currentSection == "dashboard") {
                    val firstSec = getVisibleDashboardSections().firstOrNull()
                    if (firstSec != null) {
                        focusFirstItemInRecycler(firstSec.second)
                        return true
                    }
                }
                return true
            }
            return false
        }

        return false
    }

    private fun findParentRecyclerView(view: View): RecyclerView? {
        var current: ViewParent? = view.parent
        while (current != null) {
            if (current is RecyclerView) return current
            current = current.parent
        }
        return null
    }
}

