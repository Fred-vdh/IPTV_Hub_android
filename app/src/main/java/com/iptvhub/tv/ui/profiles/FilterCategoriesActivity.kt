package com.iptvhub.tv.ui.profiles

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.R
import com.iptvhub.tv.data.api.XtreamApiClient
import com.iptvhub.tv.data.model.Category
import com.iptvhub.tv.data.model.PlaylistProfile
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.databinding.ActivityFilterCategoriesBinding
import com.iptvhub.tv.ui.adapter.CategoryCheckableAdapter
import com.iptvhub.tv.ui.adapter.ChannelCheckableFilterAdapter
import com.iptvhub.tv.ui.base.BaseActivity
import com.iptvhub.tv.util.TvSearchHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FilterCategoriesActivity : BaseActivity() {

    private lateinit var binding: ActivityFilterCategoriesBinding

    private var profileId: String = ""
    private var profile: PlaylistProfile? = null

    // "live", "movie", "series"
    private var currentType: String = "live"

    private var allCategories: List<Category> = emptyList()
    private var filteredCategories: List<Category> = emptyList()

    // Uniquement utilisé pour le Direct TV (live)
    private var allLiveStreams: List<StreamItem> = emptyList()
    private var currentCategoryLiveStreams: List<StreamItem> = emptyList()
    private var filteredCategoryLiveStreams: List<StreamItem> = emptyList()

    private var selectedCategory: Category? = null

    private lateinit var categoryAdapter: CategoryCheckableAdapter
    private lateinit var channelAdapter: ChannelCheckableFilterAdapter

    companion object {
        const val EXTRA_PROFILE_ID = "EXTRA_PROFILE_ID"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFilterCategoriesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        profileId = intent.getStringExtra(EXTRA_PROFILE_ID).orEmpty()
        val allProfiles = PreferencesManager.getAllProfiles()
        profile = allProfiles.find { it.id == profileId } ?: PreferencesManager.getActiveProfile()
        if (profile == null) {
            finish()
            return
        }
        profileId = profile!!.id

        setupUI()
        setupBackNavigation()
        switchType("live")
    }

    private fun setupUI() {
        val profName = profile?.name.orEmpty()
        binding.txtHeaderSubtitle.text = if (profName.isNotBlank()) {
            "${getString(R.string.filter_categories_desc)} • $profName"
        } else {
            getString(R.string.filter_categories_desc)
        }

        // Sélecteur de type
        binding.btnTypeLive.setOnClickListener { switchType("live") }
        binding.btnTypeVod.setOnClickListener { switchType("movie") }
        binding.btnTypeSeries.setOnClickListener { switchType("series") }

        // Configuration RecyclerView Catégories
        binding.recyclerCategories.layoutManager = LinearLayoutManager(this)
        (binding.recyclerCategories.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false

        categoryAdapter = CategoryCheckableAdapter(
            categories = emptyList(),
            isCategoryActive = { cat ->
                !PreferencesManager.isGroupDisabled(currentType, cat.name, profileId)
            },
            onToggleCategory = { cat ->
                val currentlyActive = !PreferencesManager.isGroupDisabled(currentType, cat.name, profileId)
                val newActive = !currentlyActive

                PreferencesManager.setGroupDisabled(currentType, cat.name, !newActive, profileId)

                // En Direct TV, si on active ou masque la catégorie, on synchronise aussi ses chaînes
                if (currentType == "live") {
                    val catChannels = allLiveStreams.filter { it.categoryId == cat.id }
                    if (catChannels.isNotEmpty()) {
                        PreferencesManager.setChannelsBatchDisabled(catChannels, !newActive, profileId)
                    }
                    if (selectedCategory?.id == cat.id) {
                        channelAdapter.notifyDataSetChanged()
                        updateChannelsCountHeader()
                    }
                }

                if (isCurrentActiveProfile()) {
                    IptvRepository.applyFilters()
                }
                updateCategoriesCountHeader()
                newActive
            },
            onCategoryFocused = { cat ->
                if (currentType == "live") {
                    displayCategoryChannels(cat)
                }
            },
            onNavigateToChannels = {
                if (currentType == "live") {
                    if (filteredCategoryLiveStreams.isNotEmpty()) {
                        binding.recyclerChannels.scrollToPosition(0)
                        binding.recyclerChannels.post {
                            val v = binding.recyclerChannels.layoutManager?.findViewByPosition(0)
                            if (v != null) {
                                v.requestFocus()
                            } else {
                                binding.recyclerChannels.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                                    ?: binding.editSearchChannel.requestFocus()
                            }
                        }
                    } else {
                        binding.editSearchChannel.requestFocus()
                    }
                }
            }
        )
        binding.recyclerCategories.adapter = categoryAdapter

        // Boutons Tout afficher / Tout masquer des catégories
        binding.btnSelectAllCats.setOnClickListener {
            val names = filteredCategories.map { it.name }
            PreferencesManager.setAllGroupsDisabled(currentType, names, false, profileId)

            if (currentType == "live") {
                PreferencesManager.setChannelsBatchDisabled(allLiveStreams, false, profileId)
                channelAdapter.notifyDataSetChanged()
                updateChannelsCountHeader()
            }

            if (isCurrentActiveProfile()) {
                IptvRepository.applyFilters()
            }
            categoryAdapter.notifyDataSetChanged()
            updateCategoriesCountHeader()
        }

        binding.btnDeselectAllCats.setOnClickListener {
            val names = filteredCategories.map { it.name }
            PreferencesManager.setAllGroupsDisabled(currentType, names, true, profileId)

            if (currentType == "live") {
                PreferencesManager.setChannelsBatchDisabled(allLiveStreams, true, profileId)
                channelAdapter.notifyDataSetChanged()
                updateChannelsCountHeader()
            }

            if (isCurrentActiveProfile()) {
                IptvRepository.applyFilters()
            }
            categoryAdapter.notifyDataSetChanged()
            updateCategoriesCountHeader()
        }

        // Recherche de catégorie
        TvSearchHelper.setupTvSearchField(binding.editSearchCategory) { q ->
            applyCategorySearch(q)
        }
        binding.editSearchCategory.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyCategorySearch(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        // Configuration RecyclerView Chaînes (Uniquement Direct TV)
        binding.recyclerChannels.layoutManager = LinearLayoutManager(this)
        (binding.recyclerChannels.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false

        channelAdapter = ChannelCheckableFilterAdapter(
            channels = emptyList(),
            isChannelActive = { channel ->
                !PreferencesManager.isChannelDisabled(channel.id, channel.name, profileId)
            },
            onToggleChannel = { channel ->
                val currentlyActive = !PreferencesManager.isChannelDisabled(channel.id, channel.name, profileId)
                val newActive = !currentlyActive

                PreferencesManager.setChannelDisabled(channel.id, channel.name, !newActive, profileId)

                // Si on réactive individuellement une chaîne et que sa catégorie parente était masquée, on réactive la catégorie
                val currentCat = selectedCategory
                if (newActive && currentCat != null && PreferencesManager.isGroupDisabled("live", currentCat.name, profileId)) {
                    PreferencesManager.setGroupDisabled("live", currentCat.name, false, profileId)
                    categoryAdapter.notifyDataSetChanged()
                    updateCategoriesCountHeader()
                }

                if (isCurrentActiveProfile()) {
                    IptvRepository.applyFilters()
                }
                updateChannelsCountHeader()
                newActive
            },
            onNavigateBackToCategories = {
                val pos = categoryAdapter.getSelectedPosition().coerceAtLeast(0)
                binding.recyclerCategories.scrollToPosition(pos)
                binding.recyclerCategories.post {
                    val v = binding.recyclerCategories.layoutManager?.findViewByPosition(pos)
                    if (v != null) {
                        v.requestFocus()
                    } else {
                        binding.recyclerCategories.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus()
                            ?: binding.recyclerCategories.getChildAt(0)?.requestFocus()
                    }
                }
            }
        )
        binding.recyclerChannels.adapter = channelAdapter

        // Boutons Tout afficher / Tout masquer des chaînes
        binding.btnSelectAllChannels.setOnClickListener {
            PreferencesManager.setChannelsBatchDisabled(filteredCategoryLiveStreams, false, profileId)
            val currentCat = selectedCategory
            if (currentCat != null && PreferencesManager.isGroupDisabled("live", currentCat.name, profileId)) {
                PreferencesManager.setGroupDisabled("live", currentCat.name, false, profileId)
                categoryAdapter.notifyDataSetChanged()
                updateCategoriesCountHeader()
            }
            if (isCurrentActiveProfile()) {
                IptvRepository.applyFilters()
            }
            channelAdapter.notifyDataSetChanged()
            updateChannelsCountHeader()
        }

        binding.btnDeselectAllChannels.setOnClickListener {
            PreferencesManager.setChannelsBatchDisabled(filteredCategoryLiveStreams, true, profileId)
            if (isCurrentActiveProfile()) {
                IptvRepository.applyFilters()
            }
            channelAdapter.notifyDataSetChanged()
            updateChannelsCountHeader()
        }

        // Recherche de chaîne
        TvSearchHelper.setupTvSearchField(binding.editSearchChannel) { q ->
            applyChannelSearch(q)
        }
        binding.editSearchChannel.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyChannelSearch(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Si on est en direct TV et que le volet droit a le focus, on revient sur le volet gauche
                val rightPaneFocused = (currentType == "live") && (
                        binding.paneChannels.hasFocus() ||
                        binding.recyclerChannels.hasFocus() ||
                        binding.editSearchChannel.hasFocus() ||
                        binding.btnSelectAllChannels.hasFocus() ||
                        binding.btnDeselectAllChannels.hasFocus()
                )

                if (rightPaneFocused) {
                    val pos = categoryAdapter.getSelectedPosition()
                    val v = binding.recyclerCategories.layoutManager?.findViewByPosition(pos)
                    if (v != null) {
                        v.requestFocus()
                    } else {
                        val holder = binding.recyclerCategories.findViewHolderForAdapterPosition(pos)
                        holder?.itemView?.requestFocus() ?: binding.recyclerCategories.requestFocus()
                    }
                } else {
                    // Sauvegarde et sortie
                    if (isCurrentActiveProfile()) {
                        IptvRepository.applyFilters()
                        IptvRepository.notifyDataChanged()
                    }
                    Toast.makeText(this@FilterCategoriesActivity, R.string.toast_filters_saved, Toast.LENGTH_SHORT).show()
                    isEnabled = false
                    finish()
                }
            }
        })
    }

    private fun isCurrentActiveProfile(): Boolean {
        return PreferencesManager.getActiveProfile()?.id == profileId
    }

    private fun switchType(type: String) {
        currentType = type
        updateTypeSelectorUI()
        updateLayoutForType(type)
        loadDataForType(type)
    }

    private fun updateTypeSelectorUI() {
        val selectedColor = ContextCompat.getColor(this, android.R.color.white)
        val unselectedColor = ContextCompat.getColor(this, R.color.text_secondary)

        binding.btnTypeLive.isSelected = (currentType == "live")
        binding.btnTypeLive.setTextColor(if (currentType == "live") selectedColor else unselectedColor)
        binding.btnTypeLive.alpha = if (currentType == "live") 1.0f else 0.7f

        binding.btnTypeVod.isSelected = (currentType == "movie")
        binding.btnTypeVod.setTextColor(if (currentType == "movie") selectedColor else unselectedColor)
        binding.btnTypeVod.alpha = if (currentType == "movie") 1.0f else 0.7f

        binding.btnTypeSeries.isSelected = (currentType == "series")
        binding.btnTypeSeries.setTextColor(if (currentType == "series") selectedColor else unselectedColor)
        binding.btnTypeSeries.alpha = if (currentType == "series") 1.0f else 0.7f
    }

    private fun updateLayoutForType(type: String) {
        val density = resources.displayMetrics.density

        if (type == "live") {
            // Mode Direct TV : 2 volets (Catégories à gauche 420dp + Chaînes individuelles à droite)
            binding.paneChannels.visibility = View.VISIBLE
            val lp = LinearLayout.LayoutParams((420 * density).toInt(), ViewGroup.LayoutParams.MATCH_PARENT)
            binding.paneCategories.layoutParams = lp
            binding.recyclerCategories.layoutManager = LinearLayoutManager(this)
        } else {
            // Mode VOD (Films ou Séries) : Volet chaînes masqué, Catégories en 1 seule colonne verticale de largeur mesurée (640dp) et centrée
            binding.paneChannels.visibility = View.GONE
            val lp = LinearLayout.LayoutParams((640 * density).toInt(), ViewGroup.LayoutParams.MATCH_PARENT)
            binding.paneCategories.layoutParams = lp
            binding.recyclerCategories.layoutManager = LinearLayoutManager(this)
        }
        val activeTabId = when (type) {
            "live" -> R.id.btnTypeLive
            "movie" -> R.id.btnTypeVod
            else -> R.id.btnTypeSeries
        }
        binding.btnSelectAllCats.nextFocusUpId = activeTabId
        binding.btnDeselectAllCats.nextFocusUpId = activeTabId
        binding.btnSelectAllChannels.nextFocusUpId = activeTabId
        binding.btnDeselectAllChannels.nextFocusUpId = activeTabId
    }

    private fun loadDataForType(type: String) {
        binding.progressLoading.visibility = View.VISIBLE
        binding.txtEmptyChannels.visibility = View.GONE
        binding.editSearchCategory.setText("")
        binding.editSearchChannel.setText("")

        lifecycleScope.launch {
            try {
                val targetProfile = profile ?: return@launch
                val isCurrent = isCurrentActiveProfile()

                val cats: List<Category>

                when (type) {
                    "live" -> {
                        // En Live : on charge les catégories ET les chaînes
                        val streams: List<StreamItem>
                        if (isCurrent && IptvRepository.rawLiveCategories.isNotEmpty()) {
                            cats = IptvRepository.rawLiveCategories
                            streams = IptvRepository.rawLiveStreams
                        } else {
                            val client = XtreamApiClient(targetProfile.serverUrl, targetProfile.username, targetProfile.password)
                            cats = withContext(Dispatchers.IO) { try { client.getLiveCategories() } catch (e: Exception) { emptyList() } }
                            streams = withContext(Dispatchers.IO) { try { client.getLiveStreams() } catch (e: Exception) { emptyList() } }
                        }
                        allLiveStreams = streams

                        // Calculer le décompte par catégorie
                        val counts = HashMap<String, Int>(cats.size)
                        allLiveStreams.forEach { s ->
                            counts[s.categoryId] = (counts[s.categoryId] ?: 0) + 1
                        }
                        allCategories = cats.map { cat -> cat.copy(count = counts[cat.id] ?: 0) }
                    }
                    "movie" -> {
                        // En VOD Films : uniquement les catégories, pas de liste de films individuels !
                        allLiveStreams = emptyList()
                        currentCategoryLiveStreams = emptyList()
                        filteredCategoryLiveStreams = emptyList()

                        if (isCurrent && IptvRepository.rawVodCategories.isNotEmpty()) {
                            cats = IptvRepository.rawVodCategories
                        } else {
                            val client = XtreamApiClient(targetProfile.serverUrl, targetProfile.username, targetProfile.password)
                            cats = withContext(Dispatchers.IO) { try { client.getVodCategories() } catch (e: Exception) { emptyList() } }
                        }

                        // Compte si disponible en cache RAM
                        if (isCurrent && IptvRepository.rawVodStreams.isNotEmpty()) {
                            val counts = HashMap<String, Int>(cats.size)
                            IptvRepository.rawVodStreams.forEach { s -> counts[s.categoryId] = (counts[s.categoryId] ?: 0) + 1 }
                            allCategories = cats.map { cat -> cat.copy(count = counts[cat.id] ?: 0) }
                        } else {
                            allCategories = cats
                        }
                    }
                    else -> { // "series"
                        // En Séries : uniquement les catégories, pas de liste de séries individuelles !
                        allLiveStreams = emptyList()
                        currentCategoryLiveStreams = emptyList()
                        filteredCategoryLiveStreams = emptyList()

                        if (isCurrent && IptvRepository.rawSeriesCategories.isNotEmpty()) {
                            cats = IptvRepository.rawSeriesCategories
                        } else {
                            val client = XtreamApiClient(targetProfile.serverUrl, targetProfile.username, targetProfile.password)
                            cats = withContext(Dispatchers.IO) { try { client.getSeriesCategories() } catch (e: Exception) { emptyList() } }
                        }

                        // Compte si disponible en cache RAM
                        if (isCurrent && IptvRepository.rawSeriesList.isNotEmpty()) {
                            val counts = HashMap<String, Int>(cats.size)
                            IptvRepository.rawSeriesList.forEach { s -> counts[s.categoryId] = (counts[s.categoryId] ?: 0) + 1 }
                            allCategories = cats.map { cat -> cat.copy(count = counts[cat.id] ?: 0) }
                        } else {
                            allCategories = cats
                        }
                    }
                }

                filteredCategories = allCategories
                categoryAdapter.updateData(filteredCategories, resetSelection = true)
                updateCategoriesCountHeader()

                // Si en Live, charger le volet de droite pour la première catégorie
                if (type == "live") {
                    if (filteredCategories.isNotEmpty()) {
                        displayCategoryChannels(filteredCategories[0])
                    } else {
                        currentCategoryLiveStreams = emptyList()
                        filteredCategoryLiveStreams = emptyList()
                        channelAdapter.updateData(emptyList())
                        binding.txtEmptyChannels.visibility = View.VISIBLE
                        binding.txtSelectedCategoryHeader.text = ""
                    }
                }

                if (currentFocus == null) {
                    focusFirstCategory()
                }

            } catch (e: Exception) {
                binding.txtEmptyChannels.text = e.localizedMessage ?: "Erreur"
                binding.txtEmptyChannels.visibility = View.VISIBLE
            } finally {
                binding.progressLoading.visibility = View.GONE
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && currentFocus == null) {
            focusFirstCategory()
        }
    }

    private fun focusFirstCategory() {
        binding.recyclerCategories.postDelayed({
            if (!isFinishing && !isDestroyed) {
                binding.recyclerCategories.scrollToPosition(0)
                val firstView = binding.recyclerCategories.layoutManager?.findViewByPosition(0)
                if (firstView != null) {
                    firstView.requestFocus()
                } else {
                    val holder = binding.recyclerCategories.findViewHolderForAdapterPosition(0)
                    holder?.itemView?.requestFocus()
                }
            }
        }, 150)
    }

    private fun displayCategoryChannels(category: Category) {
        selectedCategory = category
        currentCategoryLiveStreams = allLiveStreams.filter { it.categoryId == category.id }
        filteredCategoryLiveStreams = currentCategoryLiveStreams

        channelAdapter.updateData(filteredCategoryLiveStreams)
        binding.recyclerChannels.scrollToPosition(0)
        updateChannelsCountHeader()

        binding.txtEmptyChannels.visibility = if (filteredCategoryLiveStreams.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateCategoriesCountHeader() {
        val total = filteredCategories.size
        val activeCount = filteredCategories.count { !PreferencesManager.isGroupDisabled(currentType, it.name, profileId) }
        binding.txtCategoriesCount.text = getString(R.string.filter_categories_count, activeCount, total)
    }

    private fun updateChannelsCountHeader() {
        val catName = selectedCategory?.name.orEmpty()
        val total = currentCategoryLiveStreams.size
        val activeCount = currentCategoryLiveStreams.count { !PreferencesManager.isChannelDisabled(it.id, it.name, profileId) }
        binding.txtSelectedCategoryHeader.text = "$catName • ${getString(R.string.filter_channels_count, activeCount, total)}"
    }

    private fun applyCategorySearch(query: String) {
        val q = query.trim()
        filteredCategories = if (q.isBlank()) {
            allCategories
        } else {
            allCategories.filter { it.name.contains(q, ignoreCase = true) }
        }
        categoryAdapter.updateData(filteredCategories, resetSelection = true)
        updateCategoriesCountHeader()

        if (currentType == "live") {
            if (filteredCategories.isNotEmpty()) {
                displayCategoryChannels(filteredCategories[0])
            } else {
                displayCategoryChannels(Category(id = "none", name = ""))
            }
        }
    }

    private fun applyChannelSearch(query: String) {
        val q = query.trim()
        filteredCategoryLiveStreams = if (q.isBlank()) {
            currentCategoryLiveStreams
        } else {
            currentCategoryLiveStreams.filter { it.name.contains(q, ignoreCase = true) }
        }
        channelAdapter.updateData(filteredCategoryLiveStreams)
        updateChannelsCountHeader()
        binding.txtEmptyChannels.visibility = if (filteredCategoryLiveStreams.isEmpty()) View.VISIBLE else View.GONE
    }
}
